package org.celestia.estoile

import android.content.Context
import android.graphics.Bitmap
import android.net.LocalServerSocket
import java.security.MessageDigest
import java.util.UUID
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

object GpuProbe {
    fun extract(context: Context, dir: File, asset: String = "vulkan.zip") {
        ZipInputStream(context.assets.open(asset).buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if ('/' in entry.name) continue
                val dest = File(dir, entry.name)
                require(dest.canonicalFile.parentFile == dir.canonicalFile)
                dest.outputStream().buffered().use { zip.copyTo(it) }
            }
        }
    }

    @Synchronized
    fun run(context: Context, report: (String) -> Unit): Bitmap {
        val shell = DebianRuntime.prepare(context, false)
        val root = File(context.filesDir, "trixie")
        val dir = File(context.cacheDir, "vulkan").apply { mkdirs() }
        extract(context, dir)
        val program = File(dir, "gpu-probe")
        check(program.setExecutable(true))
        val exec = File(context.applicationInfo.nativeLibraryDir, "libddexec.so")
        val lib = File(root, "usr/lib/aarch64-linux-gnu")
        val ld = File(lib, "ld-linux-aarch64.so.1")
        val frame = File(dir, "frame.rgba")
        fun execute(builder: ProcessBuilder, log: File): Boolean {
            val process = builder.redirectOutput(log).start()
            process.outputStream.close()
            if (process.waitFor(20, TimeUnit.SECONDS)) {
                if (process.exitValue() == 0) return true
                val detail = log.readText().trim()
                if (log.name == "debian.log" && "Failed to detect any valid GPUs" in detail) {
                    report("原版驱动未找到 GPU，继续测试 KGSL 驱动")
                } else {
                    report("退出码 ${process.exitValue()} · " + detail.takeLast(110))
                }
            } else {
                process.destroyForcibly()
                check(process.waitFor(2, TimeUnit.SECONDS)) { "GPU 进程未退出" }
                report("超时")
            }
            return false
        }
        for (driver in listOf("debian", "turnip")) {
            report(if (driver == "debian") "Debian Mesa 25.0.7" else "DD-Turnip 0.3.4")
            val icd = File(dir, "$driver.json")
            icd.writeText("""{"file_format_version":"1.0.0","ICD":{"library_path":"$dir/$driver.so","api_version":"1.4.0"}}""")
            val log = File(dir, "$driver.log")
            check(!frame.exists() || frame.delete())
            val builder = ProcessBuilder(exec.path,ld.path,ld.path,"--library-path","$dir:$lib:$root/usr/lib",
                "--argv0",program.name,program.path)
            builder.directory(dir).redirectErrorStream(true)
            builder.environment().apply {
                clear()
                for (entry in shell.env) put(entry.substringBefore('='),entry.substringAfter('='))
                put("DDNATV_REAL_EXE",program.path)
                put("PWD",dir.path)
                put("VK_DRIVER_FILES",icd.path)
                put("VK_LOADER_DEBUG","error,warn")
            }
            if (!execute(builder, log)) continue
            report(log.readText().trim().takeLast(450))
            check(frame.length() == 256L * 256 * 4)
            val dma = File(dir, "dmabuf.log")
            builder.command().add("--dmabuf")
            val name = "estoile-${UUID.randomUUID()}"
            builder.environment()["ESTOILE_FRAME_SOCKET"] = name
            val preview = LocalServerSocket(name).use { server ->
                check(execute(builder, dma)) { "DMA-BUF 导出或传输失败" }
                report(dma.readLines().last())
                DmaFrame.receive(server)
            }
            // Force independent GPU readback from the actual hardware preview for validation.
            fun readback(bitmap: Bitmap): ByteArray {
                val copy = checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false))
                val received = ByteArray(copy.byteCount)
                copy.copyPixelsToBuffer(ByteBuffer.wrap(received))
                copy.recycle()
                return received
            }
            val reference = frame.readBytes()
            val received = readback(preview)
            check(received.contentEquals(reference)) { "DMA-BUF 像素不匹配" }
            File(dir, "received.rgba").writeBytes(received)
            report("Android DMA-BUF matched · AHB · EGL import ${DmaFrame.eglImport()}")
            report(DmaFrame.androidVulkan())
            val directLog = File(dir, "direct.log")
            val directFrame = File(dir, "direct.rgba")
            val hashes = File(dir, "direct.sha256")
            check(!hashes.exists() || hashes.delete())
            check(!directFrame.exists() || directFrame.delete())
            val directName = "estoile-${UUID.randomUUID()}"
            builder.environment()["ESTOILE_FRAME_SOCKET"] = directName
            builder.command()[builder.command().lastIndex] = "--ahb"
            builder.redirectOutput(directLog)
            try {
                val direct = LocalServerSocket(directName).use { server ->
                    DmaFrame.direct(builder, server) { bitmap, index ->
                        val pixels = readback(bitmap)
                        val tile = reference.clone()
                        for (i in tile.indices step 4) {
                            tile[i] = (tile[i].toInt() xor (index * 85)).toByte()
                        }
                        val expected = ByteArray(1280*800*4)
                        for (y in 0 until 800) {
                            val start = (y % 256)*1024
                            for (x in 0 until 5) {
                                tile.copyInto(expected, (y*5+x)*1024, start, start+1024)
                            }
                        }
                        check(expected.contentEquals(pixels)) { "AHB frame $index 像素不匹配" }
                        hashes.appendBytes(MessageDigest.getInstance("SHA-256").digest(pixels))
                        if (index == 2) directFrame.writeBytes(pixels)
                    }
                }
                report("Turnip → AHB direct matched · 1280 × 800 × 3")
                return direct
            } catch (e: Exception) {
                report("AHB 兼容模式 · ${e.message}")
                return preview
            }
        }
        error("没有通过像素校验的 Turnip 驱动")
    }
}
