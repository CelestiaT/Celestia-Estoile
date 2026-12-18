// SPDX-License-Identifier: GPL-2.0-or-later
// Nested Wayland has no libinput Connection. Export the two built-in devices
// on KWin's own bus connection without adding another source of input events.
#include "settings.h"
#include <QCoreApplication>
#include <QDBusArgument>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusMetaType>
#include <QDBusVirtualObject>
#include <QEasingCurve>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRectF>
#include <QSaveFile>
#include <cmath>

namespace Estoile {
namespace {
const QString path = "/org/kde/KWin/InputDevice";
const QString manager = "org.kde.KWin.InputDeviceManager";
const QString device = "org.kde.KWin.InputDevice";
const QString touch = "estoile_touch", pen = "estoile_mpencil";
const QRectF full(0, 0, 1, 1);
const QString linear = "0,0;1,1;";

QVariantMap defaults(bool stylus) {
    QVariantMap props{{"enabled", true}, {"outputName", QString()}};
    if (stylus) props.insert(QVariantMap{
        {"pressureCurve", linear}, {"inputArea", full}, {"outputArea", full},
        {"tabletToolIsRelative", false}, {"mapToWorkspace", false}});
    return props;
}

bool parseCurve(QString text, QEasingCurve &curve) {
    if (text.size() > 128 || !text.endsWith(';')) return false;
    text.chop(1);
    const auto points = text.split(';');
    if (points.size() != 2) return false;
    QPointF controls[2];
    for (int i = 0; i < 2; ++i) {
        const auto pair = points[i].split(',');
        if (pair.size() != 2) return false;
        bool a, b;
        double x = pair[0].toDouble(&a), y = pair[1].toDouble(&b);
        if (!a || !b || !(x >= 0 && x <= 1 && y >= 0 && y <= 1)) return false;
        controls[i] = {x, y};
    }
    curve = QEasingCurve();
    if (controls[0].x() != controls[0].y() || controls[1].x() != controls[1].y()) {
        curve.setType(QEasingCurve::BezierSpline);
        curve.addCubicBezierSegment(controls[0], controls[1], {1, 1});
    }
    return true;
}

bool valid(const QString &key, const QVariant &value, const QVariant &expected) {
    if (!expected.isValid() || expected.metaType() != value.metaType()) return false;
    if (key == "pressureCurve") {
        QEasingCurve curve;
        return parseCurve(value.toString(), curve);
    }
    if (key == "outputName") return value.toString().isEmpty() || value == "WL-0";
    if (value.typeId() == QMetaType::QRectF) {
        auto r = value.toRectF();
        return r.isValid() && full.contains(r) && r.width() >= .001 && r.height() >= .001;
    }
    return true;
}

class Devices final : public QDBusVirtualObject {
    const QString file = qEnvironmentVariable("ESTOILE_INPUT_FILE");
    QMap<QString,QVariantMap> state{{touch, defaults(false)}, {pen, defaults(true)}};

    QVariantMap properties(const QString &id) const {
        if (id.isEmpty()) return {{"devicesSysNames", QStringList{touch, pen}}};
        const bool stylus = id == pen;
        auto props = state.value(id);
        props.insert(QVariantMap{
            {"sysName", id}, {"deviceGroupId", id}, {"enabledByDefault", true},
            {"name", stylus ? "Celestia M-Pencil" : "Celestia Touchscreen"},
            {"touch", !stylus}, {"tabletTool", stylus}, {"tabletPad", false},
            {"isVirtual", false}, {"keyboard", false}, {"pointer", false}, {"touchpad", false},
            {"size", QSizeF(qEnvironmentVariable("ESTOILE_MM_W").toDouble(),
                            qEnvironmentVariable("ESTOILE_MM_H").toDouble())},
            {"supportsCalibrationMatrix", false}, {"supportsLeftHanded", false},
            {"supportsOutputArea", stylus}, {"supportsInputArea", stylus},
            {"defaultInputArea", full}, {"defaultOutputArea", full},
            {"defaultMapToWorkspace", false}, {"defaultPressureCurve", linear},
            {"supportsPressureRange", false}, {"tabletPadButtonCount", 0u},
            {"tabletPadDialCount", 0u}, {"tabletPadRingCount", 0u}});
        return props;
    }

    bool save() const {
        QJsonObject root;
        for (auto [id, props] : state.asKeyValueRange()) {
            QJsonObject obj;
            for (auto [key, value] : props.asKeyValueRange()) {
                if (value.typeId() == QMetaType::QRectF) {
                    auto r = value.toRectF();
                    obj[key] = QJsonArray{r.x(), r.y(), r.width(), r.height()};
                } else obj[key] = QJsonValue::fromVariant(value);
            }
            root[id] = obj;
        }
        QSaveFile out(file);
        auto bytes = QJsonDocument(root).toJson(QJsonDocument::Compact);
        return out.open(QIODevice::WriteOnly) && out.write(bytes) == bytes.size() && out.commit();
    }

    void notify(const QString &id, const QVariantMap &changes) {
        auto signal = QDBusMessage::createSignal(path + "/" + id, "org.freedesktop.DBus.Properties", "PropertiesChanged");
        QDBusConnection::sessionBus().send(signal << device << changes << QStringList{});
    }

public:
    QEasingCurve curve;
    const double width = qEnvironmentVariableIntValue("ESTOILE_LOGICAL_WIDTH");
    const double height = qEnvironmentVariableIntValue("ESTOILE_LOGICAL_HEIGHT");
    const QVariantMap &stylus() const { return state.constFind(pen).value(); }

    Devices() : QDBusVirtualObject(qApp) {
        QFile in(file);
        if (!in.open(QIODevice::ReadOnly)) return;
        const auto root = QJsonDocument::fromJson(in.read(8192)).object();
        for (auto [id, props] : state.asKeyValueRange()) {
            const auto obj = root[id].toObject();
            for (auto [key, current] : props.asKeyValueRange()) {
                auto v = obj[key].toVariant();
                if (current.typeId() == QMetaType::QRectF) {
                    auto a = obj[key].toArray();
                    if (a.size() != 4) continue;
                    v = QRectF(a[0].toDouble(-1), a[1].toDouble(-1), a[2].toDouble(), a[3].toDouble());
                }
                if (valid(key, v, current)) current = v;
            }
        }
        parseCurve(stylus().value("pressureCurve").toString(), curve);
    }

    void setEnabled(bool finger, bool pencil) {
        auto old = state;
        state[touch]["enabled"] = finger;
        state[pen]["enabled"] = pencil;
        if (!save()) { state = old; qWarning("Cannot restore input settings"); return; }
        for (auto id : {touch, pen}) notify(id, {{"enabled", state[id]["enabled"]}});
    }

    QString introspect(const QString &p) const override {
        bool top = p == path;
        QString xml = "<interface name=\"" + (top ? manager : device) + "\">";
        auto id = top ? QString() : p.section('/', -1);
        if (top) {
            for (auto method : {"ListTouch", "ListPointers", "ListKeyboards"})
                xml += QString("<method name=\"%1\"><arg direction=\"out\" type=\"as\"/></method>").arg(method);
            for (auto name : {"deviceAdded", "deviceRemoved"})
                xml += QString("<signal name=\"%1\"><arg type=\"s\"/></signal>").arg(name);
        }
        auto props = properties(id);
        for (auto [key, value] : props.asKeyValueRange())
            xml += QString("<property name=\"%1\" type=\"%2\" access=\"%3\"/>")
                .arg(key, QDBusMetaType::typeToSignature(value.metaType()), state.value(id).contains(key) ? "readwrite" : "read");
        return xml + "</interface>";
    }

    bool handleMessage(const QDBusMessage &m, const QDBusConnection &bus) override {
        auto reply = [&](QVariantList args) { return bus.send(m.createReply(args)); };
        auto error = [&](const QString &reason) { return bus.send(m.createErrorReply(QDBusError::InvalidArgs, reason)); };
        const bool top = m.path() == path;
        const auto id = top ? QString() : m.path().mid(path.size()+1);
        if (!top && !state.contains(id)) return false;
        if (top && m.interface() == manager && m.arguments().isEmpty()) {
            if (m.member() == "ListTouch") return reply({QStringList{touch}});
            if (m.member() == "ListPointers" || m.member() == "ListKeyboards") return reply({QStringList{}});
        }
        if (m.interface() != "org.freedesktop.DBus.Properties") return false;
        const auto args = m.arguments();
        if (args.value(0).toString() != (top ? manager : device)) return error("Unknown interface");
        const auto props = properties(id);
        if (m.member() == "GetAll") return reply({props});
        const auto key = args.value(1).toString();
        if (!props.contains(key)) return error("Unknown property " + key);
        if (m.member() == "Get") return reply({QVariant::fromValue(QDBusVariant(props[key]))});
        if (m.member() != "Set" || m.signature() != "ssv") return false;
        auto value = args[2].value<QDBusVariant>().variant();
        auto old = state.value(id).value(key);
        if (old.typeId() == QMetaType::QRectF && value.metaType() == QMetaType::fromType<QDBusArgument>()) {
            if (value.value<QDBusArgument>().currentSignature() != "(dddd)") return error("Expected QRectF");
            value = qdbus_cast<QRectF>(value);
        }
        if (!valid(key, value, old)) return error("Invalid or read-only property " + key);
        if (value != old) {
            state[id][key] = value;
            if (!save()) {
                state[id][key] = old;
                return bus.send(m.createErrorReply(QDBusError::Failed, "Cannot save input settings"));
            }
            if (key == "pressureCurve") parseCurve(value.toString(), curve);
            notify(id, {{key, value}});
        }
        return reply({});
    }
};
Devices *devices;
}

void registerDevices() {
    devices = new Devices;
    if (!QDBusConnection::sessionBus().registerVirtualObject(path, devices, QDBusConnection::SubPath))
        qWarning("Could not register nested input devices");
}

void setInputEnabled(bool finger, bool pencil) { devices->setEnabled(finger, pencil); }

bool mapPen(int phase, float &x, float &y, float &pressure) {
    // Finish a stroke even when settings change while the tip is down.
    static bool active = false, accepted = false, haveCursor = false;
    static QPointF last, cursor;
    auto &props = devices->stylus();
    bool first = !active;
    if (first) accepted = props.value("enabled").toBool();
    active = phase != 4;
    if (!accepted) return false;
    const double w = devices->width, h = devices->height;
    const QPointF raw(x, y);
    if (props.value("tabletToolIsRelative").toBool()) {
        if (!haveCursor) cursor = raw;
        else if (!first) cursor += raw - last;
    } else {
        const auto src = props.value("inputArea").toRectF(), dst = props.value("outputArea").toRectF();
        auto map = [](double pos, double extent, double start, double length, double offset, double span) {
            return extent * (offset + span * qBound(0., (pos/extent - start)/length, 1.));
        };
        cursor = {map(x,w,src.x(),src.width(),dst.x(),dst.width()),
                  map(y,h,src.y(),src.height(),dst.y(),dst.height())};
    }
    haveCursor = true;
    last = raw;
    cursor = {qBound(0., cursor.x(), w-1), qBound(0., cursor.y(), h-1)};
    x = cursor.x();
    y = cursor.y();
    pressure = devices->curve.valueForProgress(pressure);
    return true;
}
}
