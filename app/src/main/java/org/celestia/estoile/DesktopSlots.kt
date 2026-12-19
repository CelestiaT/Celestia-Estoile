package org.celestia.estoile

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest

/** Debug Sid generations. The regular M3 launcher never reads this selection. */
internal object DesktopSlots {
    const val EXTRA = "sidSlot"
    private val id = Regex("desktop[.][a-zA-Z0-9]{8}")
    data class State(val active: String = "", val previous: String = "", val booting: String = "") {
        // Never automatically retry a generation that died before the health check.
        val recommended get() = if (booting == active) previous else active
    }

    fun enabled(context: Context) = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun record(context: Context) = AtomicFile(File(context.filesDir, "sid-selection"))

    @Synchronized fun read(context: Context): State {
        val file = record(context)
        if (!file.baseFile.exists()) return State()
        val rows = file.readFully().decodeToString().lines()
        // With a damaged record, offer a manual selection without recommending a root.
        if (rows.size != 3 || rows.any { it.isNotEmpty() && !id.matches(it) }) return State()
        return State(rows[0], rows[1], rows[2])
    }

    private fun save(context: Context, state: State) {
        val file = record(context)
        val stream = file.startWrite()
        try {
            stream.write(listOf(state.active, state.previous, state.booting).joinToString("\n").toByteArray())
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (e: Throwable) {
            file.failWrite(stream)
            throw e
        }
    }

    // Called only inside WaylandBridge.exclusive on the display worker.
    @Synchronized fun begin(context: Context, target: String) {
        require(enabled(context) && id.matches(target))
        val root = PlasmaProfile.root(context, target)
        val state = read(context)
        save(context, state.copy(booting = target))
        val buffer = ByteArray(131072)
        val entries = context.assets.open("sid-boot.sha256").bufferedReader().use { it.readLines() }
        check(entries.isNotEmpty())
        for (entry in entries) {
            val (digest, path) = entry.split("  ", limit = 2)
            val file = File(root, path)
            check(file.canonicalFile == file && file.isFile) { "Sid 启动文件缺失 · $path" }
            val sha = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    sha.update(buffer, 0, n)
                }
            }
            check(sha.digest().joinToString("") { "%02x".format(it) } == digest) { "Sid 文件校验失败 · $path" }
        }
    }

    @Synchronized fun confirm(context: Context, target: String) {
        val state = read(context)
        check(state.booting == target)
        if (state.active == target) save(context, state.copy(booting = ""))
        else save(context, State(target, state.active))
    }

    fun interrupted(context: Context, slot: String): Boolean {
        require(id.matches(slot))
        return File(context.filesDir, "m4/$slot/var/lib/estoile/pending").isFile
    }

    fun choices(context: Context): List<Pair<String, String>> {
        val state = read(context)
        val ids = File(context.filesDir, "m4").listFiles().orEmpty()
            .filter { id.matches(it.name) && File(it, ".ready").isFile }.map { it.name }.sorted()
        return ids.map { slot ->
            val title = when (slot) {
                state.booting -> "上次启动未确认 · 重试"
                state.recommended -> "启动"
                state.previous -> "回退到"
                else -> "试启动"
            }
            val note = if (interrupted(context, slot)) " · APT 待检查" else ""
            "$title $slot$note" to slot
        }.sortedWith(compareBy({ interrupted(context, it.second) }, { it.second != state.recommended }))
    }
}
