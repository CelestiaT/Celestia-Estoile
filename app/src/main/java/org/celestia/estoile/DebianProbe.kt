package org.celestia.estoile

import android.content.Context
import android.system.Os
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

object DebianProbe {
    private const val LIB = "usr/lib/aarch64-linux-gnu"

    @Synchronized
    fun run(context: Context, report: (String) -> Unit) {
        val root = File(context.filesDir, "probe")
        val exec = File(context.applicationInfo.nativeLibraryDir, "libddexec.so")
        check(exec.canExecute()) { "找不到 ARM64 启动器" }
        root.mkdirs()
        ZipInputStream(context.assets.open("trixie.zip")).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val file = File(root, entry.name)
                require(file.canonicalPath.startsWith(root.canonicalPath + "/"))
                file.parentFile!!.mkdirs()
                file.outputStream().use { zip.copyTo(it) }
                check(file.setExecutable(true, true))
            }
        }
        for (dir in listOf("tmp", "root", "run", "dev/shm", "home/celestia")) File(root, dir).mkdirs()
        for ((link, target) in mapOf("bin" to "usr/bin", "lib" to "usr/lib", "usr/bin/sh" to "bash")) {
            val path = File(root, link)
            if (!path.exists()) Os.symlink(target, path.path)
        }
        val ld = File(root, "$LIB/ld-linux-aarch64.so.1")
        val libc = File(root, "$LIB/libc.so.6")
        val changes = listOf(ld, libc).sumOf { ElfSeccompPatch.patchFile(it) }
        report("Debian 13 arm64  ·  glibc 兼容点 $changes")
        val hook = File(root, "usr/lib/libddnatv-hook.so")
        val log = File(context.cacheDir, "probe.log")
        fun launch(name: String, vararg args: String): String {
            val program = File(root, "usr/bin/$name")
            val builder = ProcessBuilder(listOf(exec.path, ld.path, ld.path, "--library-path",
                "$root/$LIB:$root/usr/lib", "--argv0", name, program.path) + args)
            builder.directory(root).redirectErrorStream(true).redirectOutput(log)
            builder.environment().apply {
                clear()
                put("DDNATV_ROOT", root.path)
                put("DDNATV_BINDS", "$root/dev/shm:/dev/shm")
                put("DDNATV_EXEC", exec.path)
                put("DDNATV_REAL_EXE", program.path)
                put("LD_PRELOAD", hook.path)
                put("PATH", "/usr/bin:/bin")
                put("HOME", "/root")
                put("LANG", "C")
                put("TERM", "dumb")
            }
            val process = builder.start()
            process.outputStream.close()
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                error("$name 超时")
            }
            val output = log.bufferedReader().use { it.readText().take(2048).trim() }
            check(process.exitValue() == 0) { "$name 退出码 ${process.exitValue()}\n$output" }
            report("✓ $name  $output")
            return output
        }
        launch("true")
        check(launch("bash", "--noprofile", "--norc", "-c",
            ". /etc/os-release && echo \"\$ID \$VERSION_ID\"").endsWith("debian 13"))
        check(launch("env", "-i", "PATH=/usr/bin:/bin", "/bin/bash", "-c",
            "/usr/bin/id -u").lines().last() == "0")
        check(launch("bash", "-c", "DDNATV_BECOME=app /usr/bin/id -u")
            .lines().last() == android.os.Process.myUid().toString()) { "普通用户 UID 不匹配" }
        val marker = File(root, "tmp/pipe-test")
        marker.delete()
        try {
            launch("bash", "-o", "pipefail", "-c", "printf 'ok\\n' | (read -r line && echo \"\$line\" > /tmp/pipe-test)")
            check(marker.readText().trim() == "ok") { "管道或 /tmp 写入失败" }
        } finally {
            marker.delete()
        }
        report("✓ 管道与文件写入")
        launch("estoile-probe", "kgsl")
        launch("estoile-probe")
        report("Debian 基础测试通过")
    }
}
