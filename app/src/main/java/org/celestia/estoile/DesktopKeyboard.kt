package org.celestia.estoile

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Six-row US keyboard. Linux evdev codes go to the nested Wayland seat. */
internal class DesktopKeyboard(context: Context, private val key: (Int, Boolean) -> Unit) :
    LinearLayout(context) {
    private val modifiers = linkedSetOf<Int>()
    private val caps = mutableMapOf<Int, TextView>()
    private var fn = false
    private var capsLock = false
    private val navigation = mapOf(105 to 102, 106 to 107, 103 to 104, 108 to 109)
    private val gap = context.dp(2)

    private fun row(weight: Float = 1f) = LinearLayout(context).also {
        addView(it, LayoutParams(-1, 0, weight))
    }

    private fun press(code: Int) {
        when (code) {
            -1 -> fn = !fn
            29, 42, 54, 56, 97, 100, 125 -> if (!modifiers.add(code)) modifiers.remove(code)
            else -> {
                val actual = if (fn) navigation[code] ?: code else code
                modifiers.forEach { key(it, true) }
                key(actual, true)
                key(actual, false)
                if (code == 58) capsLock = !capsLock
                modifiers.toList().asReversed().forEach { key(it, false) }
                reset()
                return
            }
        }
        refresh()
    }

    private fun LinearLayout.cap(code: Int, label: String, units: Float = 1f) {
        val button = TextView(context).apply {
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
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xff393541.toInt())
            fun face(top: Int, bottom: Int) = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)
            ).apply {
                cornerRadius = context.dp(6).toFloat()
                setStroke(1, 0xffbcb8c0.toInt())
            }
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), face(0xffffb3c1.toInt(), 0xffec92a6.toInt()))
                addState(intArrayOf(android.R.attr.state_selected), face(0xffffdee5.toInt(), 0xffffb3c1.toInt()))
                addState(intArrayOf(), face(-1, 0xffe8eaed.toInt()))
            }
            elevation = context.dp(2).toFloat()
            setOnClickListener { press(code) }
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
            button.isSelected = code in modifiers || code == -1 && fn || code == 58 && capsLock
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
        modifiers.clear()
        fn = false
        refresh()
    }

    init {
        tag = "desktopKeyboard"
        orientation = VERTICAL
        isClickable = true
        setBackgroundColor(0xffdcdce0.toInt())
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
