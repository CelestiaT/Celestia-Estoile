import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

ApplicationWindow {
    id: sky
    width: 1280
    height: 800
    visibility: Window.FullScreen
    visible: true
    title: "Celestia · 天光"
    property bool night: true
    font.family: "WenQuanYi Micro Hei"
    Component.onCompleted: console.log("Estoile ready", Qt.platform.pluginName, width, height)
    background: Rectangle {
        gradient: Gradient {
            GradientStop { position: 0; color: sky.night ? "#0a1235" : "#3885b2" }
            GradientStop { position: 0.51; color: sky.night ? "#414c94" : "#95cedc" }
            GradientStop { position: 0.79; color: sky.night ? "#df939e" : "#ffddae" }
            GradientStop { position: 1; color: sky.night ? "#624e90" : "#ffb583" }
        }
    }
    Repeater {
        model: sky.night ? 160 : 0
        Rectangle {
            required property int index
            x: ((index * 913 + index * index * 19) % 1277)
            y: (index * 307 + index * index * 11) % 413
            width: index % 7 === 0 ? 3 : 1.6
            height: width
            radius: 2
            color: "#fffbea"
            opacity: 0.35 + (index % 6) / 10
        }
    }
    Item {
        x: 946; y: 238
        Repeater {
            model: 6
            Rectangle {
                required property int index
                width: 198 + index * 34
                height: width; radius: width / 2
                x: -radius; y: -radius
                color: sky.night ? "#fef5ce" : "#fff4ae"
                opacity: index === 0 ? 1 : 0.06
            }
        }
    }
    Canvas {
        id: terrain
        anchors.fill: parent
        property bool dark: sky.night
        onDarkChanged: requestPaint()
        onPaint: {
            var ctx = getContext("2d")
            ctx.clearRect(0, 0, width, height)
            var palette = dark ? ["#8276a4","#514d83","#303763","#18254b","#101934"]
                               : ["#91b7bb","#6799a7","#487988","#275767","#14394a"]
            for (var j=0; j<5; j++) {
                ctx.fillStyle = palette[j]
                ctx.beginPath()
                ctx.moveTo(0,height)
                for (var i=0; i<=width+4; i+=4) {
                    var u = i / width
                    var ridge = 65*Math.sin(6*u+j*0.9) + 32*Math.sin(15*u-j*1.3)
                              + 11*Math.sin(49*u+j) + 5*Math.cos(116*u+j) + 2*Math.sin(303*u+j)
                    ctx.lineTo(i, 460 + j*60 + ridge*(1-j*0.14))
                }
                ctx.lineTo(width,height)
                ctx.closePath()
                ctx.fill()
            }
        }
    }
    ColumnLayout {
        x: 90; y: 95; spacing: 14
        Label { text: "CELESTIA   /   ESTOILE"; font.letterSpacing: 4; font.pixelSize: 18; color: "#ffffff" }
        Label { text: sky.night ? "星夜" : "晴昼"; font.pixelSize: 82; color: "#ffffff" }
        Label { text: "Debian 13    ·    Qt Quick    ·    Wayland"; font.pixelSize: 23; color: "#ffffff" }
    }
    Button {
        id: toggle
        x: 90; y: 615; width: 246; height: 82
        text: sky.night ? "切换至白昼" : "切换至星夜"
        contentItem: Row {
            spacing: 14
            leftPadding: 32
            Image {
                anchors.verticalCenter: parent.verticalCenter
                source: "file:///usr/share/icons/breeze/applets/48/weather-clear" + (sky.night ? "" : "-night") + ".svg"
                sourceSize.width: 36; sourceSize.height: 36
                onStatusChanged: if (status === Image.Ready) console.log("Estoile icon", source)
            }
            Text {
                anchors.verticalCenter: parent.verticalCenter
                text: toggle.text; font.family: sky.font.family
                font.pixelSize: 26; color: "#101934"
            }
        }
        background: Rectangle { color: toggle.down ? "#a4d8e9" : "#fff8e7"; radius: 41 }
        onClicked: {
            sky.night = !sky.night
            console.log("Estoile scene", sky.night ? "night" : "day")
        }
    }
}
