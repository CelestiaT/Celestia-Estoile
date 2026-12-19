package org.celestia.estoile

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.*

/** Settings and confirmations share the launcher's tonal surfaces and type scale. */
internal class SettingsDialog(private val ctx: Context) {
    private val dialog = Dialog(ctx).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
    private val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val buttons = LinearLayout(ctx).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    private var title = ""
    private var message = ""
    private val accent = 0xffffb3c1.toInt()

    fun setTitle(value: String) = apply { title = value }
    fun setMessage(value: String) = apply { message = value }

    private fun row(text: String, indicator: View?, click: () -> Unit) {
        val item = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dp(54)
            setPadding(ctx.dp(16),ctx.dp(10),ctx.dp(14),ctx.dp(10))
            surface(0xff403443, 16)
            addView(ctx.caption(text,16),LinearLayout.LayoutParams(0,-2,1f))
            if (indicator != null) {
                indicator.isFocusable = false
                indicator.isClickable = false
                addView(indicator)
            }
            setOnClickListener { click() }
        }
        body.addView(item,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = ctx.dp(5) })
    }

    fun setItems(items: Array<String>, select: (Dialog, Int) -> Unit) = apply {
        items.forEachIndexed { i, text ->
            row(text,ctx.caption("›",23,0xffffc5d0)) { dialog.dismiss(); select(dialog, i) }
        }
    }

    fun setSingleChoiceItems(items: Array<String>, selected: Int, select: (Dialog, Int) -> Unit) = apply {
        items.forEachIndexed { i, text ->
            row(text, RadioButton(ctx).apply {
                isChecked = i == selected
                buttonTintList = ColorStateList.valueOf(if (isChecked) accent else 0xffbdaaba.toInt())
            }) { select(dialog, i) }
        }
    }

    fun setMultiChoiceItems(items: Array<String>, selected: BooleanArray, change: (Dialog, Int, Boolean) -> Unit) = apply {
        items.forEachIndexed { i, text ->
            val toggle = Switch(ctx).apply {
                isChecked = selected[i]
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                trackTintList = ColorStateList(states,intArrayOf(accent,0xff706474.toInt()))
                thumbTintList = ColorStateList(states,intArrayOf(0xff5b2335.toInt(),0xffd9c8d5.toInt()))
            }
            row(text,toggle) { toggle.toggle(); change(dialog,i,toggle.isChecked) }
        }
    }

    private fun button(text: String, primary: Boolean, action: ((Dialog,Int) -> Unit)?) = apply {
        val view = ctx.action(text,primary) {
            dialog.dismiss()
            action?.invoke(dialog, if (primary) android.content.DialogInterface.BUTTON_POSITIVE else android.content.DialogInterface.BUTTON_NEGATIVE)
        }
        buttons.addView(view, if (primary) buttons.childCount else 0,
            LinearLayout.LayoutParams(-2,-2).apply { marginStart = ctx.dp(6) })
    }

    fun setPositiveButton(text: String, action: (Dialog,Int) -> Unit) = button(text,true,action)
    fun setNegativeButton(text: String, action: ((Dialog,Int) -> Unit)?) = button(text,false,action)
    fun setNeutralButton(text: String, action: (Dialog,Int) -> Unit) = button(text,false,action)

    fun show(): Dialog {
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(0xff2e2533,28)
            val pad = ctx.dp(24)
            setPadding(pad,pad,pad,pad)
            if (title.isNotEmpty()) addView(ctx.caption(title,23).apply { setPadding(0,0,0,ctx.dp(18)) })
            if (message.isNotEmpty()) addView(ctx.caption(message,16,0xffe6d4e1).apply {
                setLineSpacing(ctx.dp(4).toFloat(),1f)
            })
            addView(body)
            buttons.setPadding(0,ctx.dp(16),0,0)
            addView(buttons,LinearLayout.LayoutParams(-1,-2))
        }
        dialog.setContentView(ScrollView(ctx).apply { addView(content) })
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.52f)
        }
        dialog.show()
        dialog.window?.setLayout(minOf(ctx.dp(456),ctx.resources.displayMetrics.widthPixels-ctx.dp(40)), -2)
        return dialog
    }
}
