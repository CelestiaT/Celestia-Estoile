package org.celestia.estoile

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.*
import android.widget.*

@Suppress("DEPRECATION")
internal fun Activity.immersive() {
    window.attributes = window.attributes.apply {
        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
        window.decorView.windowInsetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    } else window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
        View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
}

internal fun Context.dp(value: Int) = (resources.displayMetrics.density * value + .5f).toInt()

internal fun View.shape(color: Long, radius: Int, stroke: Long = 0) = GradientDrawable().apply {
    setColor(color.toInt())
    cornerRadius = context.dp(radius).toFloat()
    if (stroke != 0L) setStroke(context.dp(1), stroke.toInt())
}

internal fun View.surface(color: Long, radius: Int = 28, stroke: Long = 0) {
    background = RippleDrawable(ColorStateList.valueOf(0x36ffffff), shape(color, radius, stroke), null)
    isFocusable = true
}

internal fun Context.wallpaper() = ImageView(this).apply {
    setImageResource(R.drawable.interstellar)
    scaleType = ImageView.ScaleType.CENTER_CROP
}

internal fun Context.caption(value: String, size: Int, tint: Long = 0xfffaf1f6) = TextView(this).apply {
    text = value
    textSize = size.toFloat()
    typeface = Typeface.create(Typeface.DEFAULT, if (size >= 20) 650 else 550, false)
    setTextColor(tint.toInt())
    includeFontPadding = false
}

internal fun Context.action(value: String, selected: Boolean = false, click: () -> Unit) =
    caption(value, 15, if (selected) 0xff431624 else 0xfff5e9ef).apply {
        gravity = Gravity.CENTER
        setPadding(dp(20), 0, dp(20), 0)
        minHeight = dp(48)
        surface(if (selected) 0xffffb3c1 else 0xff382f3e)
        setOnClickListener { click() }
    }

internal fun Activity.lobby(start: () -> Unit, settings: () -> Unit, shortcuts: List<Pair<String, () -> Unit>>): FrameLayout {
    val screen = FrameLayout(this)
    screen.addView(wallpaper())
    screen.addView(View(this).apply {
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xf516111e.toInt(), 0xb51b1424.toInt(), 0x15161121, 0x00151120))
    })
    screen.addView(View(this).apply {
        background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xe00c0912.toInt(), 0x00120e17, 0x00120e17))
    })
    val margin = dp(52)
    fun frame(gravity: Int, top: Int = 0, bottom: Int = 0) =
        FrameLayout.LayoutParams(-2, -2, gravity).apply { setMargins(margin, dp(top), margin, dp(bottom)) }
    screen.addView(caption("Celestia-Estoile", 22).apply {
        letterSpacing = .035f
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
    }, frame(Gravity.TOP or Gravity.START, 36))
    val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    body.addView(TextClock(this).apply {
        format24Hour = "HH:mm"
        format12Hour = "HH:mm"
        textSize = 78f
        includeFontPadding = false
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        setTextColor(Color.WHITE)
    })
    body.addView(TextClock(this).apply {
        format24Hour = "M月d日  EEEE"
        format12Hour = format24Hour
        textSize = 18f
        setTextColor(0xfff1dee8.toInt())
        setPadding(dp(4), 0, 0, dp(34))
    })
    fun account(name: String, sub: String, main: Boolean, click: () -> Unit) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(22), dp(10))
            if (main) tag = "dailyDesktop"
            surface(if (main) 0xfff9dae1 else 0xe12a2334, 40, 0x34ffffff)
            setOnClickListener { click() }
        }
        val icon = if (main) ImageView(this).apply {
            setImageResource(R.drawable.user_orbit)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = shape(0xff292333, 30)
            clipToOutline = true
        } else caption(">_", 21, 0xffffc4cb).apply {
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            background = shape(0xff514051, 30)
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(53), dp(53)))
        val names = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(10), 0)
            addView(caption(name, 21, if (main) 0xff361825 else 0xfffdf3f8).apply {
                typeface = Typeface.create(Typeface.DEFAULT, 600, false)
            })
            addView(caption(sub, 13, if (main) 0xff68434f else 0xffd6c4d2))
        }
        row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(caption("→", 25, if (main) 0xff572639 else 0xfff9d3e3))
        body.addView(row, LinearLayout.LayoutParams(dp(328), -2).apply { bottomMargin = dp(12) })
    }
    account("celestia", "Plasma 6 · Wayland", true, start)
    account("root", "配置与调试", false, settings)
    screen.addView(body, frame(Gravity.CENTER_VERTICAL or Gravity.START))
    val dock = LinearLayout(this)
    for ((label, callback) in shortcuts) {
        dock.addView(action(label, click = callback).apply { surface(0xbf302638, 26, 0x30ffffff) },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
    }
    screen.addView(dock, frame(Gravity.BOTTOM or Gravity.START, bottom = 34))
    return screen
}

internal fun Activity.splash(screen: FrameLayout) {
    val cover = FrameLayout(this).apply {
        setBackgroundColor(0xff140f19.toInt())
        isClickable = true
    }
    val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
    val logo = ImageView(this).apply { setImageResource(R.drawable.orbit); scaleType = ImageView.ScaleType.FIT_CENTER }
    group.addView(logo, LinearLayout.LayoutParams(dp(520), dp(297)))
    val title = LinearLayout(this).apply { contentDescription = "Celestia-Estoile" }
    "Celestia-Estoile".forEachIndexed { index, c ->
        title.addView(caption(c.toString(), 30, 0xfff7f1e6).apply {
            alpha = 0f
            translationY = dp(5).toFloat()
            animate().alpha(1f).translationY(0f).setDuration(160).setStartDelay(60L + index * 33).start()
        })
    }
    group.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = -dp(44) })
    cover.addView(group, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    screen.addView(cover)
    cover.animate().alpha(0f).setStartDelay(850).setDuration(300).withEndAction { screen.removeView(cover) }.start()
}
