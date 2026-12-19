package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import java.io.File

/** Exercise the real Wayland bridge without depending on an Android display.
 * Only the app's own KWin framebuffer is captured. */
class PlasmaTest : Instrumentation() {
    private var preview = false
    private var penTest = false
    private var devices: String? = null
    private var apps = false
    private var graphics: String? = null
    private var painting = false
    private var scaleTest = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        preview = arguments?.getString("preview") == "68"
        if (preview) graphics = arguments?.getString("graphics")
        penTest = preview && arguments?.getString("pen") == "yes"
        if (preview) devices = arguments?.getString("devices")
        painting = preview && arguments?.getString("apps") == "krita"
        apps = arguments?.getString("apps") == "yes"
        scaleTest = arguments?.getString("scale") == "yes"
        require(graphics in listOf(null, "opengl", "software", "vulkan"))
        start()
    }

    override fun onStart() {
        if (preview) startActivitySync(android.content.Intent(targetContext, MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val result = Bundle()
        try {
            WaylandBridge.exclusive { exercise(result) }
            finish(Activity.RESULT_OK, result)
        } catch (error: Throwable) {
            result.putString("failure", error.stackTraceToString().take(1200))
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    private fun exercise(result: Bundle) {
        val dir = File(targetContext.cacheDir, if (preview) "plasma68" else "plasma").apply { mkdirs() }
        val w = PlasmaProfile.DEFAULT_WIDTH
        val h = w * 5 / 8
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
        if (devices == "yes" || penTest || painting) {
            File(PlasmaProfile.root(targetContext, true), "home/celestia/.config/estoile-input-test.json").delete()
        }
        KWinSession(targetContext, false, true, w, preview, if (preview && scaleTest) 150 else 120, tracePen = penTest, isolatedInput = devices != null || penTest || painting,
            gpuClients = preview && (graphics?.let { it != "software" } ?: PlasmaProfile.vulkan(targetContext)), graphicsTest = graphics).use { session ->
            session.run { kwin, _ ->
                if (graphics != null) WaylandBridge.auditFrames(true)
                var frames = 0
                var baseline: IntArray? = null
                val strip = IntArray(1600 * 80)
                var sampled = 0
                var changed = 0
                fun pump(ms: Long) {
                    val end = SystemClock.uptimeMillis() + ms
                    while (SystemClock.uptimeMillis() < end) {
                        check(kwin.isAlive) { "KWin exit ${kwin.exitValue()}" }
                        session.tick()
                        val frame = WaylandBridge.step(bitmap, SystemClock.uptimeMillis().toInt(), 12)
                        check(frame >= 0)
                        if (frame == 1 && frames++ == 0) session.requestSupportInfo()
                        if (frame == 1) baseline?.let {
                            bitmap.getPixels(strip, 0, 1600, 120, 120, 1600, 80)
                            sampled++
                            if (!it.contentEquals(strip)) changed++
                        }
                    }
                }
                fun capture(name: String) {
                    File(dir, "$name.png").outputStream().use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                fun tap(x: Int, y: Int) {
                    session.input(0, x, y, 0, SystemClock.uptimeMillis().toInt())
                    pump(80)
                    session.input(2, x, y, 0, SystemClock.uptimeMillis().toInt())
                    pump(2200)
                }
                pump(12500)
                check(frames > 0)
                val names = session.sessionNames()
                for (service in listOf("org.kde.KWin", "org.kde.plasmashell", "org.kde.ActivityManager", "org.kde.kded6")) {
                    check("\"$service\"" in names) { "Missing $service" }
                }
                if (graphics != null) {
                    fun key(code: Int) {
                        session.input(7, 0, 0, code, SystemClock.uptimeMillis().toInt())
                        pump(60)
                        session.input(8, 0, 0, code, SystemClock.uptimeMillis().toInt())
                        pump(900)
                    }
                    capture("$graphics-base")
                    repeat(2) { i ->
                        key(125)
                        capture("$graphics-menu$i")
                        key(1)
                        session.launch("gdbus", "call", "--session", "--dest", "org.kde.LogoutPrompt",
                            "--object-path", "/LogoutPrompt", "--method", "org.kde.LogoutPrompt.promptLogout", report = "prompt")
                        try {
                            pump(1800)
                            capture("$graphics-logout$i")
                        } finally {
                            key(1)
                        }
                    }
                    val late = WaylandBridge.auditFrames(false)
                    result.putInt("lateFrames", late)
                    check(late == 0) { "DMA-BUF changed before release in $late frames" }
                    val renderer = File(dir, "plasmashell.log").readText()
                    if (graphics == "vulkan") {
                        check("backend Vulkan" in renderer && "Turnip Adreno (TM) 660" in renderer) { "Unexpected Vulkan device" }
                    }
                    // Detect a blank Qt client even when the compositor and cursor work.
                    val colors = HashSet<Int>()
                    for (y in 0 until h step 16) for (x in 0 until w step 16) colors.add(bitmap.getPixel(x, y))
                    check(colors.size > 256) { "Desktop appears blank after closing prompt" }
                    result.putInt("frames", frames)
                    return@run
                }
                if (devices != null) {
                    val base = "/org/kde/KWin/InputDevice"
                    val iface = "org.kde.KWin.InputDevice"
                    val props = "org.freedesktop.DBus.Properties"
                    val pen = "$base/estoile_mpencil"
                    fun call(path: String, method: String, vararg args: String): String {
                        val p = session.launch("gdbus", "call", "--session", "--dest", "org.kde.KWin",
                            "--object-path", path, "--method", method, *args)
                        repeat(40) { if (p.isAlive) pump(100) }
                        val response = File(dir, "gdbus.log").readText()
                        check(!p.isAlive && p.exitValue() == 0) { response }
                        return response
                    }
                    check("estoile_touch" in call(base, "org.kde.KWin.InputDeviceManager.ListTouch"))
                    check("estoile_mpencil" in call(base, "$props.Get", "org.kde.KWin.InputDeviceManager", "devicesSysNames"))
                    if (devices == "yes") {
                        session.launch("systemsettings", "kcm_touchscreen", report = "touchscreen")
                        pump(4000)
                        capture("touchscreen")
                        if (!scaleTest) {
                            // Centered default English KCM at 1920x1200.
                            tap(1061, 361)
                            tap(1377, 891)
                            capture("touch-disabled")
                            check(!session.inputEnabled()[0]) { "Touchscreen Apply did not disable touch" }
                            session.setInputEnabled(true, true)
                            pump(400)
                        }
                        session.launch("systemsettings", "kcm_tablet", report = "tablet")
                        pump(3800)
                        capture("tablet")
                        if (!scaleTest) {
                            tap(1095, 344)
                            capture("stylus")
                        }
                        call("$base/estoile_touch", "$props.Set", iface, "enabled", "<false>")
                        check(!session.inputEnabled()[0])
                        call(pen, "$props.Set", iface, "enabled", "<false>")
                        check(!session.inputEnabled()[1])
                        session.setInputEnabled(true, true)
                        pump(400)
                        check(session.inputEnabled().all { it })
                        call(pen, "$props.Set", iface, "pressureCurve", "<'0,1;1,1;'>")
                        call(pen, "$props.Set", iface, "inputArea", "<(0.0,0.0,0.5,1.0)>")
                        call(pen, "$props.Set", iface, "outputArea", "<(0.5,0.0,0.5,1.0)>")
                    }
                    check("0,1;1,1;" in call(pen, "$props.Get", iface, "pressureCurve"))
                }
                if (penTest || devices != null) {
                    check(session.togglePenTarget())
                    pump(2200)
                    val log = File(dir, "estoile-target.log")
                    val logical = if (scaleTest) 1536 else 1920
                    check("configured ${logical}x${logical*5/8}" in log.readText()) { log.readText().takeLast(500) }
                    fun replay() = PenInput(session::writePen).replay(android.graphics.Rect(0, 0, w, h), w, h)
                    if (devices != null) {
                        session.setInputEnabled(false, false)
                        pump(400)
                        tap(w/2, h/2)
                        replay()
                        pump(400)
                        check(log.readLines().none { it.startsWith("touch ") || it.startsWith("pen ") })
                        session.setInputEnabled(true, true)
                        pump(400)
                        tap(w/2, h/2)
                        check("touch ${logical/2} ${logical*5/16}" in log.readText()) { log.readText().takeLast(400) }
                    }
                    replay()
                    pump(1200)
                    check("pen out" in log.readText()) { log.readText().takeLast(500) }
                    if (devices != null) {
                        val first = log.readLines().first { it.matches(Regex("pen [0-9]+ 1 .*")) }.split(" ")
                        check(first[3].toInt() == logical * 3 / 4 && first[5].toInt() > 8192) { first }
                    }
                    capture("pen")
                    check(!session.togglePenTarget())
                    pump(1000)
                    result.putInt("frames", frames)
                    return@run
                }
                if (scaleTest) {
                    fun apply(value: Float) {
                        val change = session.launch("kscreen-doctor", "output.WL-0.scale.$value")
                        pump(3000)
                        check(!change.isAlive && change.exitValue() == 0)
                        check(kotlin.math.abs(session.scale - value) < 0.001f) {
                            "Expected $value, read ${session.scale}"
                        }
                    }
                    val original = session.scale
                    try {
                        if (preview) check(original == 1.25f) { "Actual scale $original" }
                        else apply(if (original == 1.25f) 1.1f else 1.25f)
                        capture("scaled")
                        if (preview) {
                            bitmap.getPixels(strip, 0, 1600, 120, 120, 1600, 80)
                            baseline = strip.copyOf()
                        }
                        // Cross a clean wallpaper with the software cursor, then park it
                        // outside the comparison area. Old positions must be repainted.
                        for (i in 0..30) {
                            session.input(4, 450 + i * 32, 370 + i * 10, 0, SystemClock.uptimeMillis().toInt())
                            pump(60)
                        }
                        session.input(4, 1700, 940, 0, SystemClock.uptimeMillis().toInt())
                        pump(600)
                        baseline = null
                        result.putInt("motionFrames", sampled)
                        result.putInt("backgroundChanges", changed)
                        capture("cursor")

                        tap(40, h - 35)
                        capture("scaled-menu")
                        tap(40, h - 35)
                        val settings = session.launch("systemsettings")
                        pump(3800)
                        check(settings.isAlive)
                        capture("list-top")
                        fun touch(kind: Int, y: Int) {
                            session.input(kind, 610, y, 0, SystemClock.uptimeMillis().toInt())
                            pump(35)
                        }
                        val startY = if (preview) 675 else 790
                        touch(0, startY)
                        for (i in 1..25) touch(1, startY - i * 14)
                        touch(2, startY - 350)
                        pump(1700)
                        capture("list-end")
                        settings.destroy()
                        pump(900)
                    } finally {
                        if (!preview) apply(original)
                    }
                    if (preview) {
                        check(sampled > 5 && changed == 0)
                        result.putInt("frames", frames)
                        return@run
                    }
                    result.putFloat("restored", session.scale)
                }
                val scale = session.scale
                fun px(logical: Int) = (logical * scale).toInt()
                capture("desktop")
                tap(40, h - 35)
                capture("menu")
                if (painting) {
                    tap(w - 120, 140)
                    val tmp = File(PlasmaProfile.root(targetContext, true), "tmp")
                    val picture = File.createTempFile("estoile-paint-", ".png", tmp)
                    try {
                        picture.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        val painter = session.launch("krita", "/tmp/${picture.name}")
                        val tools = session.launch("bash", "-c", """
                            cd ~
                            getent passwd celestia
                            export ESTOILE_GUEST_CWD=1
                            /usr/bin/pwd
                            ncdu -o - Desktop | head -c 150
                            echo
                            curl --max-time 10 -sSI https://example.org/
                            echo curl=$?
                            git --version
                            echo git=$?
                            wget -T 10 -t 1 --spider https://example.org/
                        """.trimIndent(), report = "tools")
                        for (step in 1..5) {
                            pump(10000)
                            capture("paint$step")
                            check(painter.isAlive) { File(dir, "krita.log").readText().takeLast(500) }
                        }
                        check(!tools.isAlive)
                        PenInput(session::writePen).replay(android.graphics.Rect(0, 0, w, h), w, h)
                        pump(1500)
                        check(painter.isAlive)
                        capture("paint-stroke")
                        for ((kind, code) in listOf(7 to 29, 7 to 44, 8 to 44, 8 to 29)) {
                            session.input(kind, 0, 0, code, SystemClock.uptimeMillis().toInt())
                            pump(80)
                        }
                        pump(700)
                        capture("paint-undo")
                        result.putInt("frames", frames)
                    } finally {
                        picture.delete()
                    }
                    return@run
                }
                if (preview && apps) {
                    tap(w - 120, 140)
                    val tmp = File(PlasmaProfile.root(targetContext, true), "tmp")
                    val text = File.createTempFile("estoile-check-", ".py", tmp)
                    val picture = File.createTempFile("estoile-check-", ".png", tmp)
                    val html = File.createTempFile("estoile-check-", ".html", tmp)
                    try {
                        text.writeText("print('Celestia-Estoile 星光')\n")
                        html.writeText("<title>Estoile</title><h1>Firefox on Plasma 6.8</h1>")
                        picture.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        fun open(label: String, vararg args: String, wait: Long = 4300) {
                            session.launch("kioclient", "exec", *args, report = "open-$label")
                            pump(wait)
                            capture(label)
                        }
                        open("kwrite", "/tmp/${text.name}")
                        open("dolphin", "/home/celestia")
                        open("gwenview", "/tmp/${picture.name}")
                        open("ghostty", "/usr/local/share/applications/com.mitchellh.ghostty.desktop", wait = 5500)
                        for (code in listOf(25, 17, 32, 28)) for (kind in 7..8) {
                            session.input(kind, 0, 0, code, SystemClock.uptimeMillis().toInt())
                            pump(90)
                        }
                        pump(800)
                        capture("shell")
                        open("firefox", "/tmp/${html.name}", wait = 13000)
                        open("krita", "/usr/share/applications/org.kde.krita.desktop", wait = 45000)
                        result.putString("services", session.sessionNames().lineSequence().filter {
                            listOf("kwrite", "dolphin", "ghostty", "gwenview", "krita", "mozilla").any(it::contains)
                        }.joinToString())
                    } finally {
                        text.delete()
                        picture.delete()
                        html.delete()
                    }
                    result.putInt("frames", frames)
                    return@run
                }
                if (preview) {
                    check(WaylandBridge.bufferType() == 2)
                    tap(w - 120, 140)
                    val test = File(PlasmaProfile.root(targetContext, true), "tmp/Input.qml")
                    test.writeText("""
                        import QtQuick
                        Window {
                            visible: true
                            visibility: Window.FullScreen
                            color: "#305080"
                            TextInput {
                                anchors.fill: parent
                                font.pixelSize: 48
                                color: "white"
                                onTextChanged: console.log("typed", text.length)
                            }
                        }
                    """.trimIndent())
                    val input = session.launch("qml6", "/tmp/Input.qml")
                    pump(2400)
                    check(input.isAlive)
                    tap(w / 2, 225)
                    pump(5200)
                    capture("keyboard")
                    session.launch("dbus-send", "--session", "--print-reply","--dest=org.kde.KWin",
                        "/VirtualKeyboard","org.freedesktop.DBus.Properties.GetAll",
                        "string:org.kde.kwin.VirtualKeyboard", report = "keyboard")
                    tap(100, 830)
                    tap(290, 830)
                    capture("typed")
                    input.destroy()
                    test.delete()
                    check("typed " in File(dir, "qml6.log").readText()) { "Plasma Keyboard did not type" }
                    result.putInt("frames", frames)
                    return@run
                }
                tap(px(120), h - px(475))
                capture("apps")
                tap(40, h - 35)
                tap(px(106), h - 35)
                pump(2000)
                capture("sky")
                tap(px(213), px(655))
                capture("day")
                tap(w - px(93), px(55))
                capture("returned")
                val log = File(dir, "plasmashell.log").readText()
                check("Estoile ready wayland" in log && "Estoile scene day" in log) { "Sky interaction failed" }
                if (apps) {
                    val sample = File.createTempFile("estoile-check-", ".py",
                        File(PlasmaProfile.root(targetContext), "tmp"))
                    sample.writeText("print('星光')\n")
                    try {
                        session.launch("kioclient", "exec", "/tmp/${sample.name}")
                        pump(4500)
                        capture("editor")
                        for (name in listOf("dolphin", "systemsettings", "firefox-esr")) {
                            if (name == "firefox-esr") {
                                session.launch(name, "--no-remote", "--private-window", "https://example.org/")
                            } else session.launch(name)
                            pump(if (name == "firefox-esr") 14500 else 4500)
                            capture(name)
                        }
                        fun type(vararg keys: Int) {
                            for (code in keys) for (kind in 7..8) {
                                session.input(kind, 0, 0, code, SystemClock.uptimeMillis().toInt())
                                pump(70)
                            }
                        }
                        tap(40, h - 35)
                        type(34, 35, 24, 31, 20, 20, 21) // ghostty
                        pump(1200)
                        type(28)
                        pump(4500)
                        type(25, 17, 32, 28) // pwd, Enter
                        pump(1000)
                        capture("ghostty")
                        val running = session.sessionNames()
                        check("com.mitchellh.ghostty" in running) { "Ghostty did not stay open" }
                        result.putString("services", running.lineSequence()
                            .filter { "kwrite" in it || "dolphin" in it || "systemsettings" in it }
                            .joinToString())
                    } finally {
                        sample.delete()
                    }
                }
                result.putInt("frames", frames)
            }
        }
    }
}
