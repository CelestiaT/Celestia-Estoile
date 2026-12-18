package org.celestia.estoile

import android.content.Context
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** The optional M3a extension is transferred via run-as, never loaded from shared storage. */
internal object QuickImage {
    fun unpack(root: File, input: InputStream) {
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val file = File(root, entry.name)
                require(file.canonicalFile.startsWith(root.canonicalFile))
                file.parentFile!!.mkdirs()
                file.outputStream().buffered().use { zip.copyTo(it) }
                if (entry.name.startsWith("usr/bin/")) check(file.setExecutable(true, true))
            }
        }
    }

    fun prepare(context: Context): File {
        val (digest, bytes) = context.assets.open("quick.sha256").bufferedReader().use {
            it.readLine().split(' ')
        }
        val parent = File(context.filesDir, "m3").apply { mkdirs() }
        val root = File(parent, "v1-" + digest.take(16))
        if (root.isDirectory) return root
        val archive = File(parent, "$digest.zip")
        check(archive.isFile) { "请先运行 tools/install-quick.sh 导入 Qt 镜像" }
        val hash = MessageDigest.getInstance("SHA-256")
        archive.inputStream().use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        check(hash.digest().joinToString("") { "%02x".format(it) } == digest) { "Qt 镜像校验失败" }
        check(parent.usableSpace > bytes.toLong() + 512L * 1024 * 1024) { "安装 Qt 测试环境的空间不足" }
        val stage = File(parent, ".stage")
        if (stage.exists()) DebianRuntime.discard(stage)
        DebianRuntime.install(context, stage)
        unpack(stage, context.assets.open("kwin.zip"))
        unpack(stage, archive.inputStream())
        check(File(stage, "usr/bin/estoile-quick").canExecute())
        check(File(stage, "usr/share/estoile/Sky.qml").length() > 0)
        check(stage.renameTo(root)) { "无法启用 Qt 测试环境" }
        return root
    }
}
