package org.celestia.estoile

import android.content.Context
import android.net.Uri
import android.os.Build
import android.system.Os
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Release images are allowlisted by the signed APK. Never feed unverified bytes to tar. */
internal object SystemStore {
    const val NAME = "Estoile-Sid-20261218-r2-arm64.estoile"
    const val MODEL = "DBY2-W00"
    const val FINGERPRINT = "HUAWEI/DBY2-W00/HWDBY2:12/HUAWEIDBY2-W00/104.2.0.252C00:user/release-keys"
    const val BYTES = 1388551196L
    const val DIGEST = "3ef02c87217eb985df0b836cede8d7c365649cb0f952cbb0d5e60c1ece478ea6"
    const val SPACE = 7L shl 30
    val compatible get() = Build.FINGERPRINT == FINGERPRINT && "arm64-v8a" in Build.SUPPORTED_ABIS
    private val name = Regex("desktop[.][0-9a-f]{8}")
    fun systems(c: Context) = File(c.filesDir.canonicalFile, "systems")
    fun users(c: Context) = File(c.filesDir.canonicalFile, "users")
    private fun file(c: Context) = AtomicFile(File(systems(c), "current"))
    @Synchronized fun slots(c: Context): List<String> {
        val marker = file(c)
        if (!marker.baseFile.exists()) return emptyList()
        val result = marker.readFully().decodeToString().lines()
        check(result.size in 1..2 && result.all { name.matches(it) } && result.distinct() == result) {
            "系统记录异常"
        }
        return result
    }
    fun current(c: Context) = slots(c).firstOrNull()
    @Synchronized private fun publish(c: Context, selected: List<String>) {
        val atomic = file(c)
        val out = atomic.startWrite()
        try {
            out.write(selected.joinToString("\n").toByteArray())
            atomic.finishWrite(out)
        } catch (e: Throwable) {
            atomic.failWrite(out)
            throw e
        }
        check(slots(c) == selected)
    }
    fun rollback(c: Context) {
        val previous = slots(c)
        check(previous.size == 2)
        val root = PlasmaProfile.root(c, previous.last())
        DesktopSlots.verify(c, root)
        publish(c, previous.reversed())
    }

    private fun flatpak(c: Context, root: File) {
        val shell = DebianRuntime.prepare(c, false, root)
        val process = ProcessBuilder(*shell.argv.dropLast(1).toTypedArray(), "-f", "-c",
            "exec /usr/bin/flatpak remote-add --user --if-not-exists flathub /usr/local/share/estoile/flathub.flatpakrepo")
            .directory(File(shell.cwd)).redirectErrorStream(true)
            .redirectOutput(File(c.cacheDir, "install-flatpak.log"))
        process.environment().apply {
            clear()
            shell.env.forEach { put(it.substringBefore('='), it.substringAfter('=')) }
            put("XDG_RUNTIME_DIR", "/run/estoile")
        }
        val child = process.start()
        child.outputStream.close()
        try {
            check(child.waitFor(60, TimeUnit.SECONDS) && child.exitValue() == 0) { "Flathub 初始化失败" }
        } finally {
            if (child.isAlive) child.destroyForcibly()
        }
    }

    private fun unpack(c: Context, archive: File, root: File, progress: Progress) {
        // This exact GNU tar stream was built with regular files first and relative links last.
        // Pipe only the verified private copy. tar receives no storage URI or caller arguments.
        val errors = File(c.cacheDir, "install-tar.log")
        val tar = ProcessBuilder("/system/bin/tar", "-xzf", "-").directory(root)
            .redirectErrorStream(true).redirectOutput(errors).start()
        try {
            archive.inputStream().use { source ->
                tar.outputStream.use { sink ->
                    val buf = ByteArray(256 * 1024)
                    var written = 0L
                    while (true) {
                        val count = source.read(buf)
                        if (count == -1) break
                        sink.write(buf, 0, count)
                        written += count
                        progress("展开系统文件", 25 + (written * 65 / BYTES).toInt())
                    }
                }
            }
            check(tar.waitFor(120, TimeUnit.SECONDS) && tar.exitValue() == 0) {
                "系统文件解压失败 " + errors.readText().take(150)
            }
        } finally {
            if (tar.isAlive) tar.destroyForcibly().waitFor()
        }
    }

    fun partial(c: Context) = File(systems(c), ".installing").exists() ||
        File(c.filesDir, "installation/image.part").exists()

    fun install(c: Context, uri: Uri, progress: Progress) {
        check(compatible) { "系统版本与目标设备不匹配" }
        val parent = systems(c).apply { mkdirs() }
        val before = slots(c)
        val temp = File(c.filesDir, "installation").apply { mkdirs() }
        val archive = File(temp, "image.part")
        val stage = File(parent, ".installing")
        // A previous process may have stopped midway. Never clean an active or unrecognized slot.
        if (stage.exists()) DebianRuntime.discard(stage)
        archive.delete()
        check(parent.usableSpace >= SPACE) { "请至少腾出 7 GiB 空间" }
        check(before.none { File(parent, "$it/var/lib/estoile/pending").isFile }) { "请先完成上次 APT 维护" }
        if (before.size == 2) check(DesktopSlots.read(c).active == before.first()) {
            "请先成功启动当前系统，再替换备用系统"
        }
        try {
            progress("读取并校验本地镜像", 1)
            val hash = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(256 * 1024)
            var total = 0L
            checkNotNull(c.contentResolver.openInputStream(uri)).use { source ->
                FileOutputStream(archive).use { sink ->
                    while (true) {
                        val count = source.read(buffer)
                        if (count == -1) break
                        total += count
                        check(total <= BYTES) { "镜像大小不匹配，请选择 $NAME" }
                        hash.update(buffer, 0, count)
                        sink.write(buffer, 0, count)
                        progress("读取并校验本地镜像", 1 + (total * 23 / BYTES).toInt())
                    }
                    sink.fd.sync()
                }
            }
            check(total == BYTES && hash.digest().joinToString("") { "%02x".format(it) } == DIGEST) {
                "镜像不完整或版本不匹配，请选择 $NAME"
            }
            check(stage.mkdir())
            unpack(c, archive, stage, progress)
            progress("检查启动文件", 92)
            DesktopSlots.verify(c, stage)
            check(PlasmaProfile.managed(stage) && File(stage, "usr/local/bin/krita").canExecute())
            for (path in listOf("dev/shm","run/estoile","tmp","root","home/celestia"))
                File(stage, path).let { check(it.isDirectory || it.mkdirs()) }
            Os.chmod(File(stage, "run/estoile").path, 448)
            File(stage,"etc/machine-id").writeText(UUID.randomUUID().toString().replace("-", "") + "\n")
            progress("初始化独立用户目录", 95)
            val home = PlasmaProfile.home(stage)
            check(home.isDirectory || home.mkdirs())
            check(home.canonicalFile == home)
            if (before.isEmpty()) flatpak(c, stage)
            progress("启用桌面", 99)
            File(stage, ".ready").writeText(DIGEST)
            val id = "desktop." + UUID.randomUUID().toString().take(8)
            val ready = File(parent, id)
            check(!ready.exists() && stage.renameTo(ready))
            publish(c, listOf(id) + before.take(1))
            before.drop(1).forEach { old ->
                runCatching { DebianRuntime.discard(File(parent, old)) }
                    .onFailure { Log.w("EstoileInstall", "Old slot retained", it) }
            }
        } finally {
            archive.delete()
            if (stage.exists()) DebianRuntime.discard(stage)
        }
    }
}

internal typealias Progress = (String, Int) -> Unit
