// SPDX-License-Identifier: GPL-2.0-or-later
#include "inputdevice.h"
#ifdef ESTOILE_KWIN68
#include "settings.h"
#endif
#include <QCoreApplication>
#include <QSocketNotifier>
#include <QTimer>
#include <unistd.h>

namespace {
using namespace KWin;

class Pencil final : public InputDeviceTabletTool {
public:
    quint64 serialId() const override { return 1; }
    quint64 uniqueId() const override { return 1; }
    Type type() const override { return Pen; }
    QList<Capability> capabilities() const override { return {Pressure, Tilt}; }
};

// Little endian, same arm64 device. Phases are hover, down, move, up, leave.
struct Sample {
    int64_t ms;
    int32_t phase;
    float x, y, pressure, tiltX, tiltY;
};
static_assert(sizeof(Sample) == 32);

class Tablet final : public InputDevice {
    Pencil pen;
    bool enabled = true, near = false, down = false;
public:
    QString name() const override { return QStringLiteral("Celestia M-Pencil"); }
    bool isEnabled() const override { return enabled; }
    void setEnabled(bool value) override { enabled = value; }
    bool isKeyboard() const override { return false; }
    bool isPointer() const override { return false; }
    bool isTouchpad() const override { return false; }
    bool isTouch() const override { return false; }
    bool isTabletTool() const override { return true; }
    bool isTabletPad() const override { return false; }
    bool isTabletModeSwitch() const override { return false; }
    bool isLidSwitch() const override { return false; }

    void deliver(const Sample &s) {
        if (!enabled || s.phase < 0 || s.phase > 4) return;
        QPointF p(s.x, s.y);
        const auto time = std::chrono::milliseconds(s.ms);
        auto emitEvent = [&](auto signal, double pressure) {
#ifdef ESTOILE_KWIN68
            // 6.8 replaced tipNear by a slider axis for motion and tip.
            (this->*signal)(p, pressure, s.tiltX, s.tiltY, 0, 0, down, 0, &pen, time, this);
#else
            (this->*signal)(p, pressure, s.tiltX, s.tiltY, 0, 0, down, near, &pen, time, this);
#endif
        };
        auto proximity = [&] {
#ifdef ESTOILE_KWIN68
            tabletToolProximityEvent(p, s.tiltX, s.tiltY, 0, 0, near, 0, &pen, time, this);
#else
            emitEvent(&InputDevice::tabletToolProximityEvent, 0);
#endif
        };
        if (!near) {
            if (s.phase >= 3) return;
            near = true;
            proximity();
        }
        bool contact = s.phase == 1 || s.phase == 2;
        if (contact != down) {
            // KWin sends no motion on tip-up. Preserve the final Android position.
            if (!contact && s.phase == 3) emitEvent(&InputDevice::tabletToolAxisEvent, 0);
            down = contact;
            emitEvent(&InputDevice::tabletToolTipEvent, down ? s.pressure : 0);
        } else if (s.phase != 4) {
            emitEvent(&InputDevice::tabletToolAxisEvent, down ? s.pressure : 0);
        }
        if (s.phase == 4) {
            near = false;
            proximity();
        }
    }
};

void startup() {
    // ProcessBuilder gives this KWin instance a private pipe. No listening socket.
    QTimer::singleShot(0, qApp, [] {
#ifdef ESTOILE_KWIN68
        Estoile::registerDevices();
#endif
        auto reader = new QSocketNotifier(STDIN_FILENO, QSocketNotifier::Read, qApp);
        QObject::connect(reader, &QSocketNotifier::activated, reader, [reader] {
            static Tablet *tablet = nullptr;
            static Sample sample;
            static size_t used = 0;
            auto n = read(STDIN_FILENO, reinterpret_cast<char *>(&sample) + used, sizeof(sample) - used);
            if (n <= 0) {
                if (!n || errno != EINTR) reader->setEnabled(false);
                return;
            }
            used += n;
            if (used != sizeof(sample)) return;
            used = 0;
            if (!InputRedirection::s_self) return;
#ifdef ESTOILE_KWIN68
            if (sample.phase == 5) { Estoile::setInputEnabled(sample.x != 0, sample.y != 0); return; }
            if (!Estoile::mapPen(sample.phase, sample.x, sample.y, sample.pressure)) return;
#endif
            if (!tablet) {
                tablet = new Tablet;
                tablet->setParent(qApp);
                InputRedirection::s_self->addInputDevice(tablet);
            }
            tablet->deliver(sample);
        });
    });
}
Q_COREAPP_STARTUP_FUNCTION(startup)
}
