import QtQuick
import QtQuick.Controls

Sky {
    Button {
        id: closeButton
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.margins: 26
        width: 132; height: 58
        contentItem: Text {
            text: "返回桌面"
            font.pixelSize: 20
            color: "#ffffff"
            horizontalAlignment: Text.AlignHCenter
            verticalAlignment: Text.AlignVCenter
        }
        background: Rectangle { color: closeButton.down ? "#63769b" : "#bd122239"; radius: 29 }
        onClicked: Qt.quit()
    }
}
