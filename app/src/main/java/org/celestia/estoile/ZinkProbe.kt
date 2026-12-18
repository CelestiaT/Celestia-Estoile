package org.celestia.estoile

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

object ZinkProbe {
    // Share the large immutable Gallium/LLVM files between both probes. Keep
    // logs and writable cache files separate, and never rewrite a mapped DSO.
    @Synchronized
    fun libraries(context: Context): File {
        val dir = File(context.cacheDir, "gl-libs").apply { mkdirs() }
        val stamp = File(dir, ".installed")
        val apk = File(context.applicationInfo.sourceDir)
        val id = "${apk.path}:${apk.lastModified()}:${apk.length()}"
        val manifest = if (stamp.isFile) stamp.readLines() else emptyList()
        if (manifest.size > 1 && manifest.first() == id &&
            manifest.drop(1).all { File(dir,it).isFile }) return dir
        GpuProbe.extract(context, dir)
        GpuProbe.extract(context, dir, "zink.zip")
        check(File(dir,"zink-probe").setExecutable(true))
        File(dir,"turnip.json").writeText(
            """{"file_format_version":"1.0.0","ICD":{"library_path":"$dir/turnip.so","api_version":"1.4.0"}}""")
        stamp.writeText(id + "\n" + dir.listFiles()!!.filter { it.isFile && it != stamp }
            .joinToString("\n") { it.name })
        return dir
    }

    fun configure(env: MutableMap<String, String>, dir: File) {
        env.apply {
            put("__EGL_VENDOR_LIBRARY_FILENAMES", "$dir/50_mesa.json")
            put("LIBGL_DRIVERS_PATH", dir.path)
            put("MESA_LOADER_DRIVER_OVERRIDE", "zink")
            put("GALLIUM_DRIVER", "zink")
            put("LIBGL_KOPPER_DRI2", "true")
            put("MESA_SHADER_CACHE_DIR", dir.path)
            put("VK_DRIVER_FILES", "$dir/turnip.json")
        }
    }

    @Synchronized
    fun run(context: Context, report: (String) -> Unit): Bitmap {
        report("正在准备 Debian Mesa / Zink…")
        val shell = DebianRuntime.prepare(context, false)
        val root = File(context.filesDir, "trixie")
        val dir = File(context.cacheDir, "zink").apply { mkdirs() }
        val libs = libraries(context)
        val program = File(libs, "zink-probe")
        val lib = File(root, "usr/lib/aarch64-linux-gnu")
        val ld = File(lib, "ld-linux-aarch64.so.1")
        val exec = File(context.applicationInfo.nativeLibraryDir, "libddexec.so")
        val log = File(dir, "gl.log")
        val frame = File(dir, "gl.rgba")
        check(!frame.exists() || frame.delete())
        val builder = ProcessBuilder(exec.path, ld.path, ld.path, "--library-path",
            "$libs:$lib:$root/usr/lib", "--argv0", program.name, program.path)
        builder.directory(dir).redirectErrorStream(true).redirectOutput(log)
        builder.environment().apply {
            clear()
            for (entry in shell.env) put(entry.substringBefore('='), entry.substringAfter('='))
            put("DDNATV_REAL_EXE", program.path)
            put("PWD", dir.path)
            configure(this, libs)
        }
        val child = builder.start()
        child.outputStream.close()
        if (!child.waitFor(30, TimeUnit.SECONDS)) {
            child.destroyForcibly().waitFor()
            error("Zink 超时")
        }
        val result = log.readText().trim()
        check(child.exitValue() == 0 && "OpenGL RGBA8 matched" in result) {
            "Zink exit ${child.exitValue()} · ${result.takeLast(240)}"
        }
        report(result.lines().filter { it.startsWith("EGL ") || it.startsWith("OpenGL ") ||
            it.startsWith("GLSL ") || it.startsWith("Renderer:") || it.startsWith("Turnip ") }.joinToString("\n"))
        val bytes = frame.readBytes()
        val size = 256*256*4
        check(bytes.size == 3*size)
        return Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
            copyPixelsFromBuffer(ByteBuffer.wrap(bytes, 2*size, size).slice())
        }
    }
}
