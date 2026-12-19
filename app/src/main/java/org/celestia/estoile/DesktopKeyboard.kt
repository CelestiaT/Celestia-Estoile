package org.celestia.estoile

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** US evdev layout for the nested Wayland seat. Modifiers apply to one chord. */
internal class DesktopKeyboard(context: Context, private val key: (Int, Boolean) -> Unit) :
    LinearLayout(context) {
    private val modifiers = linkedSetOf<Int>()
    private val labels = mutableListOf<() -> Unit>()
    private val density = resources.displayMetrics.density

    private fun row() = LinearLayout(context).also { addView(it, LayoutParams(-1, 0, 1f)) }

    private fun LinearLayout.cap(code: Int, normal: String, shifted: String = normal, units: Float = 1f) {
        val modifier = code == 42 || code == 29 || code == 56
        val button = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = if (normal.length > 1) 15f else 19f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 550, false)
            setTextColor(0xfffff0f4.toInt())
            fun keyShape(color: Int) = GradientDrawable().apply {
                cornerRadius = 10 * density
                setColor(color)
            }
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), keyShape(0xff836677.toInt()))
                addState(intArrayOf(android.R.attr.state_selected), keyShape(0xff8d4661.toInt()))
                addState(intArrayOf(), keyShape(if (normal.length > 1) 0xff332838.toInt() else 0xff473b4b.toInt()))
            }
            labels.add {
                text = if (42 in modifiers) shifted else normal
                isSelected = code in modifiers
            }
            setOnClickListener {
                if (modifier) {
                    if (!modifiers.add(code)) modifiers.remove(code)
                } else {
                    modifiers.forEach { key(it, true) }
                    key(code, true)
                    key(code, false)
                    modifiers.toList().asReversed().forEach { key(it, false) }
                    modifiers.clear()
                }
                refreshKeys()
            }
        }
        val gap = (2 * density).toInt()
        addView(button, LayoutParams(0, -1, units).apply { setMargins(gap, gap, gap, gap) })
    }

    private fun LinearLayout.characters(first: Int, normal: String, shifted: String) {
        normal.forEachIndexed { index, c -> cap(first + index, c.toString(), shifted[index].toString()) }
    }

    private fun refreshKeys() = labels.forEach { it() }

    fun reset() {
        modifiers.clear()
        refreshKeys()
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(0xff1e1824.toInt())
        val pad = (5 * density).toInt()
        setPadding(pad, pad, pad, pad)
        row().apply {
            cap(1, "Esc")
            characters(2, "1234567890-=", "!@#\$%^&*()_+")
            cap(14, "⌫", units = 1.6f)
        }
        row().apply {
            cap(15, "Tab", units = 1.4f)
            characters(16, "qwertyuiop[]", "QWERTYUIOP{}")
            cap(43, "\\", "|")
        }
        row().apply {
            cap(29, "Ctrl", units = 1.6f)
            characters(30, "asdfghjkl;'", "ASDFGHJKL:\"")
            cap(28, "Enter", units = 1.9f)
        }
        row().apply {
            cap(42, "Shift", units = 2f)
            characters(44, "zxcvbnm,./", "ZXCVBNM<>?")
            cap(103, "↑")
            cap(111, "Del")
        }
        row().apply {
            cap(56, "Alt")
            cap(41, "`", "~")
            cap(57, "Space", units = 6f)
            cap(102, "Home")
            cap(107, "End")
            cap(105, "←")
            cap(108, "↓")
            cap(106, "→")
        }
        reset()
    }
}
