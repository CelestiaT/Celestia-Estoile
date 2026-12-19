package org.celestia.estoile

import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.KeyEvent.*

/** Keep physical key positions intact so KWin owns the layout and auto-repeat. */
internal class HardwareKeyboard(private val send: (Int, Boolean) -> Unit) :
    InputManager.InputDeviceListener {
    var rightCtrlAsMeta = false
    private val held = linkedMapOf<Int, MutableSet<Int>>()

    fun menuChord(event: KeyEvent): Boolean {
        val keys = held[event.deviceId].orEmpty()
        return (event.isCtrlPressed || 29 in keys || 97 in keys) &&
            (event.isAltPressed || 56 in keys || 100 in keys)
    }

    fun dispatch(event: KeyEvent): Boolean {
        if (event.action != ACTION_DOWN && event.action != ACTION_UP) return false
        if (!event.isFromSource(InputDevice.SOURCE_KEYBOARD) || event.isFromSource(InputDevice.SOURCE_GAMEPAD))
            return false
        val raw = evdev(event) ?: return false
        val code = if (rightCtrlAsMeta && raw == 97) 125 else raw
        val id = event.deviceId
        if (event.action == ACTION_DOWN) {
            val keys = held.getOrPut(id) { linkedSetOf() }
            if (event.repeatCount == 0 && keys.add(code) && held.none { it.key != id && code in it.value })
                send(code, true)
        } else {
            val keys = held[id] ?: return true
            if (keys.remove(code) && held.values.none { code in it }) send(code, false)
            if (keys.isEmpty()) held.remove(id)
        }
        return true
    }

    fun releaseAll() {
        held.values.flatten().distinct().asReversed().forEach { send(it, false) }
        held.clear()
    }

    override fun onInputDeviceRemoved(deviceId: Int) {
        held.remove(deviceId)?.toList()?.asReversed()?.forEach { code ->
            if (held.values.none { code in it }) send(code, false)
        }
    }
    override fun onInputDeviceAdded(deviceId: Int) = Unit
    override fun onInputDeviceChanged(deviceId: Int) = Unit

    private val letters = intArrayOf(30,48,46,32,18,33,34,35,23,36,37,38,50,49,24,25,16,19,31,20,22,47,17,45,21,44)
    private val keypad = intArrayOf(82,79,80,81,75,76,77,71,72,73)

    private fun evdev(event: KeyEvent): Int? {
        val scan = event.scanCode
        val key = event.keyCode
        // Some keyboards report Esc as Android Back. Keep genuine Android
        // navigation, volume, power, and mouse side buttons on the host.
        if (key == KEYCODE_BACK) return if (scan == 1) 1 else null
        if (event.isSystem && key !in KEYCODE_DPAD_UP..KEYCODE_DPAD_CENTER) return null
        if (event.deviceId > 0 && (scan in 1..83 || scan in 86..111 ||
                scan in 117..119 || scan in 121..127 || scan in 183..194)) return scan
        // Virtual devices and some Bluetooth firmware omit the evdev scan code.
        return when (key) {
            in KEYCODE_A..KEYCODE_Z -> letters[key - KEYCODE_A]
            in KEYCODE_1..KEYCODE_9 -> key - KEYCODE_1 + 2
            KEYCODE_0 -> 11
            in KEYCODE_F1..KEYCODE_F10 -> key - KEYCODE_F1 + 59
            KEYCODE_F11 -> 87
            KEYCODE_F12 -> 88
            in KEYCODE_NUMPAD_0..KEYCODE_NUMPAD_9 -> keypad[key - KEYCODE_NUMPAD_0]
            KEYCODE_ESCAPE -> 1
            KEYCODE_MINUS -> 12
            KEYCODE_EQUALS -> 13
            KEYCODE_DEL -> 14
            KEYCODE_TAB -> 15
            KEYCODE_LEFT_BRACKET -> 26
            KEYCODE_RIGHT_BRACKET -> 27
            KEYCODE_ENTER, KEYCODE_DPAD_CENTER -> 28
            KEYCODE_CTRL_LEFT -> 29
            KEYCODE_SEMICOLON -> 39
            KEYCODE_APOSTROPHE -> 40
            KEYCODE_GRAVE -> 41
            KEYCODE_SHIFT_LEFT -> 42
            KEYCODE_BACKSLASH -> 43
            KEYCODE_COMMA -> 51
            KEYCODE_PERIOD -> 52
            KEYCODE_SLASH -> 53
            KEYCODE_SHIFT_RIGHT -> 54
            KEYCODE_NUMPAD_MULTIPLY -> 55
            KEYCODE_ALT_LEFT -> 56
            KEYCODE_SPACE -> 57
            KEYCODE_CAPS_LOCK -> 58
            KEYCODE_NUM_LOCK -> 69
            KEYCODE_SCROLL_LOCK -> 70
            KEYCODE_NUMPAD_SUBTRACT -> 74
            KEYCODE_NUMPAD_ADD -> 78
            KEYCODE_NUMPAD_DOT -> 83
            KEYCODE_NUMPAD_ENTER -> 96
            KEYCODE_CTRL_RIGHT -> 97
            KEYCODE_NUMPAD_DIVIDE -> 98
            KEYCODE_SYSRQ -> 99
            KEYCODE_ALT_RIGHT -> 100
            KEYCODE_MOVE_HOME -> 102
            KEYCODE_DPAD_UP -> 103
            KEYCODE_PAGE_UP -> 104
            KEYCODE_DPAD_LEFT -> 105
            KEYCODE_DPAD_RIGHT -> 106
            KEYCODE_MOVE_END -> 107
            KEYCODE_DPAD_DOWN -> 108
            KEYCODE_PAGE_DOWN -> 109
            KEYCODE_INSERT -> 110
            KEYCODE_FORWARD_DEL -> 111
            KEYCODE_NUMPAD_EQUALS -> 117
            KEYCODE_BREAK -> 119
            KEYCODE_META_LEFT -> 125
            KEYCODE_META_RIGHT -> 126
            else -> null
        }
    }
}
