package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract as DC
import android.system.Os
import android.view.PixelCopy
import android.view.WindowManager
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SharingTest : Instrumentation() {
    private var mode = ""
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        mode = arguments?.getString("mode") ?: "both"
        start()
    }
    override fun onStart() {
        val result = Bundle()
        try {
            exercise(result)
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("failure", e.stackTraceToString().take(1500))
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    private fun exercise(result: Bundle) {
        val ctx = targetContext
        val resolver = ctx.contentResolver
        val authority = ctx.packageName + ".documents"
        val root = PlasmaProfile.root(ctx, DesktopSlots.daily(ctx))
        val home = File(root, "home/celestia")
        val token = "Estoile-" + UUID.randomUUID()
        val share = Sharing.export(ctx)
        val roots = resolver.query(DC.buildRootsUri(authority), null, null, null, null)!!.use { it.count }
        if (mode == "off") {
            check(roots == 0 && share == null)
            check(DebianRuntime.prepare(ctx, false, root).env.none { ":/sdcard" in it })
            result.putString("sharing", "disabled")
            return
        }
        check(roots == 1 && share != null)
        val id = share.id
        fun uri(name: String) = DC.buildDocumentUri(authority, name)
        val folder = DC.createDocument(resolver, uri(id), DC.Document.MIME_TYPE_DIR, token)!!
        val dir = File(home, token)
        val name = "星光 文件.txt"
        val doc = File(dir, name)
        val sd = File(Environment.getExternalStorageDirectory(), "Download/$token")
        var media: File? = null
        var owns = false
        try {
            check(dir.isDirectory)
            val item = DC.createDocument(resolver, folder, "text/plain", name)!!
            resolver.openOutputStream(item, "wt")!!.use { it.write("Android".toByteArray()) }
            check(doc.readText() == "Android")
            check(DC.isChildDocument(resolver, folder, item))
            val copy = DC.copyDocument(resolver, item, folder)!!
            val renamed = DC.renameDocument(resolver, copy, "副本.txt")!!
            val sub = DC.createDocument(resolver, folder, DC.Document.MIME_TYPE_DIR, "child")!!
            val moved = DC.moveDocument(resolver, renamed, folder, sub)!!
            check(resolver.openInputStream(moved)!!.bufferedReader().use { it.readText() } == "Android")
            check(DC.deleteDocument(resolver, sub))
            val link = File(dir, "linked")
            val hard = File(dir, "hard")
            fun denied(path: String) {
                check(runCatching { resolver.openInputStream(uri(path))?.use { true } }.getOrNull() != true) { path }
            }
            Os.symlink(doc.path, link.path)
            try {
                denied("$id/$token/linked")
                denied("$id/$token/../$token/$name")
                denied("stale/$token/$name")
                denied("$id/.zshrc")
                resolver.query(DC.buildChildDocumentsUri(authority, "$id/$token"), null, null, null, null)!!.use { check(it.count == 1) }
            } finally { link.delete() }
            try {
                Os.link(doc.path, hard.path)
                try { denied("$id/$token/hard") } finally { hard.delete() }
                result.putString("hardlink", "rejected")
            } catch (e: android.system.ErrnoException) {
                if (e.errno !in listOf(android.system.OsConstants.EACCES, android.system.OsConstants.EPERM)) throw e
                result.putString("hardlink", "creation blocked by Android")
            }
            result.putString("provider", "CRUD, symlink, isolation OK")
            if (mode == "provider") return
            check(Sharing.granted())
            check(sd.mkdir())
            owns = true
            File(sd, name).writeText("Android")
            val activity = startActivitySync(Intent(ctx, WaylandActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("kwin", true).putExtra("plasma", true)) as WaylandActivity
            try {
                runOnMainSync { activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                SystemClock.sleep(13000)
                val ready = CountDownLatch(1)
                lateinit var process: Process
                val script = """
                    from pathlib import Path
                    home = Path.home() / "$token"
                    sd = Path("/sdcard/Download/$token")
                    for base in (home,sd):
                        doc = base / "$name"
                        assert doc.read_text() == "Android"
                        doc.write_text("Linux")
                    blob = bytes(range(256))*131072
                    (sd/"large").write_bytes(blob)
                    assert (sd/"large").read_bytes() == blob
                    print("shared OK")
                """.trimIndent()
                activity.onDesktop {
                    process = it.launch("python3", "-c", script, report = "sharing")
                    it.launch("dolphin", "/sdcard/Download/$token", report = "sharing-dolphin")
                    ready.countDown()
                }
                check(ready.await(8, TimeUnit.SECONDS))
                check(process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0) {
                    File(ctx.cacheDir, "plasma68/sharing.log").readText().takeLast(500)
                }
                check(resolver.openInputStream(item)!!.bufferedReader().use { it.readText() } == "Linux")
                check(File(sd, name).readText() == "Linux")
                check(File(sd, "large").length() == 33554432L)
                check(File(home, ".local/share/user-places.xbel").readText().contains("file:///sdcard"))
                result.putString("desktop", "HOME + /sdcard, 32 MiB OK")
                SystemClock.sleep(4500)
                fun capture(label: String) {
                    val view = activity.desktopView
                    val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                    val done = CountDownLatch(1)
                    PixelCopy.request(view, bitmap, {
                        if (it == PixelCopy.SUCCESS) done.countDown()
                    }, android.os.Handler(activity.mainLooper))
                    check(done.await(4, TimeUnit.SECONDS))
                    File(ctx.cacheDir, "plasma68/sharing-$label.png").outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                }
                capture("dolphin")
                if (mode == "apps") {
                    fun launch(name: String, vararg args: String): Process {
                        val latch = CountDownLatch(1)
                        lateinit var child: Process
                        activity.onDesktop {
                            child = it.launch(name, *args, report = "share-$name")
                            latch.countDown()
                        }
                        check(latch.await(8, TimeUnit.SECONDS))
                        return child
                    }
                    val base = "/sdcard/Download/$token"
                    // Keep disposable media out of the ROM's public gallery recycle bin.
                    val cache = requireNotNull(ctx.externalCacheDir)
                    val temp = File(cache, token)
                    check(temp.mkdir())
                    media = temp
                    val fixtures = "/sdcard/" + temp.relativeTo(Environment.getExternalStorageDirectory()).path
                    val cmd = """
                        set -e
                        cd "$base"
                        test "$(cat '$name')" = Linux
                        cd "$fixtures"
                        cp /usr/share/icons/hicolor/128x128/apps/krita.png sample.png
                        ffmpeg -nostdin -loglevel error -f lavfi -i testsrc2=s=160x90:r=12 -t 1 -c:v ffv1 sample.mkv
                        mpv --no-config --vo=null --ao=null --no-terminal sample.mkv
                        printf ok > "$base/shell-ok"
                    """.trimIndent()
                    val terminal = launch("bash", "-c",
                        "exec /usr/local/bin/ghostty --gtk-single-instance=false -e /usr/bin/zsh -ic \"\$1\"", "test", cmd)
                    check(terminal.waitFor(30, TimeUnit.SECONDS))
                    check(File(sd, "shell-ok").readText() == "ok")
                    result.putString("shell", "Ghostty Zsh, ffmpeg, mpv OK")
                    for ((app, path) in listOf("kwrite" to "$base/$name", "krita" to "$fixtures/sample.png")) {
                        launch(app, path)
                        SystemClock.sleep(if (app == "krita") 30000 else 6500)
                        capture(app)
                    }
                }
            } finally {
                runOnMainSync { activity.finish() }
                val deadline = SystemClock.uptimeMillis() + 30000
                while (!activity.isDestroyed || File(root, "run/estoile/wayland-1").exists()) {
                    check(SystemClock.uptimeMillis() < deadline) { "Plasma did not stop" }
                    SystemClock.sleep(200)
                }
            }
        } finally {
            try {
                media?.let {
                    File(it, "sample.png").delete()
                    File(it, "sample.mkv").delete()
                    check(it.delete()) { "Check test cache ${it.name}" }
                }
            } finally {
                try {
                    if (owns) {
                        for (file in listOf(name, "large", "shell-ok")) File(sd, file).delete()
                        check(sd.delete()) { "Check test directory ${sd.name}" }
                    }
                } finally {
                    check(DC.deleteDocument(resolver, folder))
                }
            }
        }
    }
}
