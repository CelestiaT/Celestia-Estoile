package org.celestia.estoile

import android.content.Context
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import java.io.*
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Offline, user-selected, unencrypted HOME archives. Never follow guest links. */
internal object HomeArchive {
    private const val HEADER = "ESTOILE-HOME-1"
    private const val DIR = 1
    private const val FILE = 2
    private const val LINK = 3
    private const val END = 0
    private const val RESERVE = 512L * 1024 * 1024

    private fun safeTarget(home: File, link: File, target: String) =
        !File(target).isAbsolute && link.toPath().parent.resolve(target).normalize().startsWith(home.toPath())

    private fun transfer(source: InputStream, dest: OutputStream, size: Long, buf: ByteArray) {
        var left = size
        while (left > 0) {
            val count = source.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            check(count > 0) { "数据不完整" }
            dest.write(buf, 0, count)
            left -= count
        }
    }

    fun export(c: Context, uri: Uri, report: Progress) {
        val home = File(SystemStore.users(c), "celestia")
        check(home.isDirectory && home == home.canonicalFile)
        val buf = ByteArray(131072)
        val hash = MessageDigest.getInstance("SHA-256")
        val raw = checkNotNull(c.contentResolver.openOutputStream(uri,"wt"))
        val digest = DigestOutputStream(GZIPOutputStream(raw.buffered(), buf.size), hash)
        DataOutputStream(digest).use { output ->
            output.writeUTF(HEADER)
            var count = 0
            fun visit(parent: File) {
                for (item in checkNotNull(parent.listFiles())) {
                    if (parent == home && item.name == ".cache") continue
                    val info = Os.lstat(item.path)
                    val rel = item.relativeTo(home).path
                    val kind = when {
                        OsConstants.S_ISDIR(info.st_mode) -> DIR
                        OsConstants.S_ISREG(info.st_mode) -> FILE
                        OsConstants.S_ISLNK(info.st_mode) && safeTarget(home, item, Os.readlink(item.path)) -> LINK
                        else -> continue
                    }
                    check(rel.length <= 4096 && rel.count { it == '/' } < 128)
                    output.writeByte(kind)
                    output.writeUTF(rel)
                    output.writeInt(info.st_mode and 511)
                    output.writeLong(item.lastModified())
                    if (++count % 128 == 0) report("已备份 $count 项", 0)
                    when(kind) {
                        DIR -> visit(item)
                        LINK -> output.writeUTF(Os.readlink(item.path))
                        FILE -> {
                            output.writeLong(info.st_size)
                            item.inputStream().use {
                                transfer(it, output, info.st_size, buf)
                                check(it.read() == -1) { "文件正在变化，请重试" }
                            }
                        }
                    }
                }
            }
            visit(home)
            output.writeByte(END)
            digest.on(false)
            output.write(hash.digest())
        }
    }

    // Interrupted between the two renames: the last valid HOME wins.
    fun recover(c: Context) {
        val users = SystemStore.users(c)
        val home = File(users,"celestia")
        val previous = File(users,".before-restore")
        if (previous.isDirectory && !home.exists()) check(previous.renameTo(home))
    }

    fun restore(c: Context, uri: Uri, report: Progress) {
        val users = SystemStore.users(c)
        recover(c)
        val home = File(users,"celestia")
        check(home.isDirectory && home.canonicalFile == home)
        val stage = File(users,".restoring")
        val previous = File(users,".before-restore")
        if (stage.exists()) DebianRuntime.discard(stage)
        check(stage.mkdir())
        try {
            val buf = ByteArray(131072)
            val links = mutableMapOf<File,String>()
            val directories = mutableListOf<Triple<File,Int,Long>>()
            val hash = MessageDigest.getInstance("SHA-256")
            val raw = checkNotNull(c.contentResolver.openInputStream(uri))
            raw.use { source ->
                val digest = DigestInputStream(GZIPInputStream(source.buffered(),buf.size), hash)
                DataInputStream(digest).use { input ->
                    check(input.readUTF() == HEADER) { "请选择 Estoile 用户备份" }
                    var count = 0
                    while (true) {
                        val kind = input.readUnsignedByte()
                        if (kind == END) break
                        val path = input.readUTF()
                        check(path.length <= 4096 && path.count { it == '/' } < 128 &&
                            path.split('/').none { it.isEmpty() || it == "." || it == ".." } && '\u0000' !in path)
                        val item = File(stage,path)
                        check(item.parentFile!!.isDirectory && !item.exists() && item !in links)
                        val mode = input.readInt() and 511
                        val mtime = input.readLong()
                        if (++count % 128 == 0) report("正在恢复 $count 项", 0)
                        when (kind) {
                            DIR -> {
                                check(item.mkdir())
                                directories.add(Triple(item, mode, mtime))
                            }
                            FILE -> {
                                val size = input.readLong()
                                check(size >= 0 && size < stage.usableSpace - RESERVE) { "存储空间不足或备份损坏" }
                                item.outputStream().use { transfer(input,it,size,buf) }
                                Os.chmod(item.path,mode)
                                item.setLastModified(mtime)
                            }
                            LINK -> {
                                val target = input.readUTF()
                                check(safeTarget(stage,item,target))
                                links[item] = target
                            }
                            else -> error("备份格式错误")
                        }
                    }
                    digest.on(false)
                    val expected = ByteArray(32)
                    input.readFully(expected)
                    check(MessageDigest.isEqual(expected,hash.digest()) && input.read() == -1) { "备份校验失败" }
                }
            }
            for ((item,target) in links) Files.createSymbolicLink(item.toPath(),File(target).toPath())
            for ((dir,mode,mtime) in directories.asReversed()) {
                dir.setLastModified(mtime)
                Os.chmod(dir.path,mode or 448)
            }
            if (previous.exists()) DebianRuntime.discard(previous)
            Sharing.configure(c,false)
            check(home.renameTo(previous))
            if (!stage.renameTo(home)) {
                check(previous.renameTo(home))
                error("无法发布恢复目录")
            }
            runCatching { DebianRuntime.discard(previous) }
        } finally {
            if (stage.exists()) DebianRuntime.discard(stage)
        }
    }
}
