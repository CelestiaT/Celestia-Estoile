package org.celestia.estoile

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Six-row US keyboard. Linux evdev codes go to the nested Wayland seat. */
internal class DesktopKeyboard(context: Context, private val key: (Int, Boolean) -> Unit) :
    LinearLayout(context) {
    // Physical cap -> evdev code chosen on down, even if Fn is lifted first.
    private val held = linkedMapOf<Int, Int>()
    private val caps = mutableMapOf<Int, TextView>()
    private val fn get() = -1 in held
    private var capsLock = false
    private val navigation = mapOf(105 to 102, 106 to 107, 103 to 104, 108 to 109)
    private val gap = context.dp(2)

    private fun row(weight: Float = 1f) = LinearLayout(context).also {
        addView(it, LayoutParams(-1, 0, weight))
    }

    private fun down(code: Int) {
        if (code in held) return
        val actual = if (fn) navigation[code] ?: code else code
        held[code] = actual
        if (actual > 0) key(actual, true)
        if (code == 58) capsLock = !capsLock
        if (code == -1 || code == 58) refresh()
    }

    private fun up(code: Int) {
        val actual = held.remove(code) ?: return
        if (actual > 0) key(actual, false)
        if (code == -1) refresh()
    }

    // Android splits simultaneous pointers among the cap views. A second
    // contact on the same cap keeps it down until the final release.
    private inner class KeyCap(context: Context, val code: Int) : TextView(context) {
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drawableHotspotChanged(event.x, event.y)
                    isPressed = true
                    down(code)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isPressed = false
                    up(code)
                }
            }
            return true
        }

        override fun performClick(): Boolean {
            if (code !in held) {
                down(code)
                up(code)
            }
            super.performClick()
            return true
        }
    }

    private fun LinearLayout.cap(code: Int, label: String, units: Float = 1f) {
        val button = KeyCap(context, code).apply {
            tag = "evdev:$code"
            gravity = Gravity.CENTER
            text = label
            contentDescription = when (code) {
                -1 -> "Fn + 方向键切换 Home、End、Page Up、Page Down"
                57 -> "空格"
                14 -> "退格"
                else -> label
            }
            includeFontPadding = false
            textSize = when {
                code in navigation -> 14f
                label.length > 1 -> 13f
                else -> 17f
            }
            typeface = Typeface.create(Typeface.DEFAULT, 600, false)
            isClickable = true
            val action = code == 28 || code == 14
            val special = code in navigation || code in setOf(-1, 1, 15, 29, 42, 54, 56, 58, 97, 100, 111, 125)
            val pressed = intArrayOf(android.R.attr.state_pressed)
            val selected = intArrayOf(android.R.attr.state_selected)
            val idle = intArrayOf()
            val dark = 0xff431624.toInt()
            setTextColor(ColorStateList(arrayOf(pressed, selected, idle),
                intArrayOf(dark, dark, if (action) 0xffffd9e1.toInt() else 0xfffaf1f6.toInt())))
            val fill = StateListDrawable().apply {
                addState(pressed, shape(0xffffb3c1, 12))
                addState(selected, shape(0xffffd9e1, 20))
                addState(idle, when {
                    action -> shape(0xff713449, 24)
                    special -> shape(0xff504154, 20)
                    else -> shape(0xff382f3e, 12)
                })
            }
            background = RippleDrawable(ColorStateList.valueOf(0x32ffffff), fill, null)
        }
        caps[code] = button
        val vertical = orientation == VERTICAL
        addView(button, LayoutParams(if (vertical) -1 else 0, if (vertical) 0 else -1, units).apply {
            setMargins(gap, gap, gap, gap)
        })
    }

    private fun LinearLayout.letters(first: Int, text: String) =
        text.forEachIndexed { i, c -> cap(first + i, c.toString()) }

    private fun refresh() {
        caps.forEach { (code, button) ->
            button.isSelected = code == 58 && capsLock
            if (code in navigation) button.text = if (fn) when (code) {
                105 -> "Home"
                106 -> "End"
                103 -> "PgUp"
                else -> "PgDn"
            } else when (code) {
                105 -> "←"
                106 -> "→"
                103 -> "↑"
                else -> "↓"
            }
        }
    }

    fun reset() {
        for (code in held.keys.toList().asReversed()) {
            caps[code]?.isPressed = false
            up(code)
        }
        refresh()
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }

    init {
        tag = "desktopKeyboard"
        orientation = VERTICAL
        isClickable = true
        setBackgroundColor(0xff201a26.toInt())
        setPadding(gap*3, gap*2, gap*3, gap*2)
        row(.65f).apply {
            cap(1, "ESC")
            for (i in 1..12) cap(if (i <= 10) 58+i else 76+i, "F$i")
            cap(111, "DEL", 1.5f)
        }
        row().apply {
            cap(41, "~\n`")
            "1234567890-=".forEachIndexed { i, c ->
                val shifted = "!@#\$%^&*()_+"[i]
                cap(i+2, "$shifted\n$c")
            }
            cap(14, "⌫", 2f)
        }
        row().apply {
            cap(15, "TAB\n⇥", 1.5f)
            letters(16, "QWERTYUIOP")
            cap(26, "{\n[")
            cap(27, "}\n]")
            cap(43, "|\n\\", 1.5f)
        }
        row().apply {
            cap(58, "CAPS\nLOCK", 2f)
            letters(30, "ASDFGHJKL")
            cap(39, ":\n;")
            cap(40, "\"\n'")
            cap(28, "ENTER\n↵", 2f)
        }
        row().apply {
            cap(42, "SHIFT", 2.5f)
            letters(44, "ZXCVBNM")
            cap(51, "<\n,")
            cap(52, ">\n.")
            cap(53, "?\n/")
            cap(54, "SHIFT", 2.5f)
        }
        row().apply {
            cap(29, "CTRL", 1.5f)
            cap(-1, "FN")
            cap(125, "WIN")
            cap(56, "ALT", 1.5f)
            cap(57, "", 6.2f)
            cap(100, "ALT", 1.5f)
            cap(97, "CTRL", 1.5f)
            for (code in listOf(105, 103, 106)) {
                val column = LinearLayout(context).apply {
                    orientation = VERTICAL
                    if (code == 103) cap(103, "↑") else addView(View(context), LayoutParams(-1, 0, 1f))
                    cap(if (code == 103) 108 else code, if (code == 103) "↓" else if (code == 105) "←" else "→")
                }
                addView(column, LayoutParams(0, -1, 1f))
            }
        }
        reset()
    }
}
