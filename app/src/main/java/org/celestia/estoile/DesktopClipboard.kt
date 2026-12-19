package org.celestia.estoile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread

internal class DesktopClipboard(private val activity: WaylandActivity, private val process: Process) {
    companion object {
        const val LIMIT = 256 * 1024
        fun prefs(ctx: Context) = ctx.getSharedPreferences("clipboard", Context.MODE_PRIVATE)
        fun enabled(ctx: Context) = prefs(ctx).getBoolean("text", false)

        fun plain(clip: ClipData?): String? {
            if (clip == null || clip.itemCount != 1 ||
                clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return null
            val item = clip.getItemAt(0)
            if (item.uri != null || item.intent != null) return null
            return item.text?.toString()?.takeIf {
                it.length in 1..LIMIT && '\u0000' !in it && it.toByteArray().size <= LIMIT
            }
        }
    }

    private val manager = activity.getSystemService(ClipboardManager::class.java)
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { refresh() }
    private data class Frame(val generation: Int, val bytes: ByteArray)
    private val pending = ArrayBlockingQueue<Frame>(1)
    private var generation = 0
    private var active = false
    private var stopped = false
    private var last: String? = null
    private val writer = thread(name = "clipboard-write") {
        try {
            DataOutputStream(process.outputStream).use { stream ->
                while (true) {
                    val frame = pending.take()
                    stream.writeInt(frame.generation)
                    stream.writeInt(frame.bytes.size)
                    stream.write(frame.bytes)
                    stream.flush()
                }
            }
        } catch (_: InterruptedException) {
        } catch (_: java.io.IOException) {
            process.destroy()
        }
    }

    init {
        thread(name = "clipboard-read") {
            try {
                DataInputStream(process.inputStream).use { stream ->
                    while (true) {
                        val id = stream.readInt()
                        val size = stream.readInt()
                        if (size !in 1..LIMIT) break
                        val bytes = ByteArray(size)
                        stream.readFully(bytes)
                        val value = try { bytes.decodeToString(throwOnInvalidSequence = true) }
                            catch (_: java.nio.charset.CharacterCodingException) { continue }
                        activity.runOnUiThread { publish(id, value) }
                    }
                }
            } catch (_: java.io.IOException) {
                // EOF when the compositor exits.
            } finally {
                activity.runOnUiThread {
                    if (!stopped && !activity.isFinishing && !activity.isDestroyed)
                        Toast.makeText(activity, "剪贴板连接已断开，重新进入桌面可重试", Toast.LENGTH_SHORT).show()
                    close()
                }
            }
        }
    }

    fun focus(want: Boolean) {
        if (stopped || want == active) return
        active = want
        if (want) {
            manager.addPrimaryClipChangedListener(listener)
            refresh(true)
        } else {
            manager.removePrimaryClipChangedListener(listener)
            queue(null)
        }
    }

    private fun queue(value: String?) {
        generation++
        pending.clear()
        pending.offer(Frame(if (active) generation else 0, value?.toByteArray() ?: byteArrayOf()))
    }

    private fun refresh(resuming: Boolean = false) {
        if (!active || !activity.hasWindowFocus()) return
        val value = runCatching { plain(manager.primaryClip) }.getOrNull()
        if (value != last) {
            last = value
            queue(value)
        } else if (resuming) queue(null)
    }

    private fun publish(id: Int, value: String) {
        if (!active || !activity.hasWindowFocus() || id != generation || value == last) return
        runCatching {
            manager.setPrimaryClip(ClipData.newPlainText("Celestia-Estoile", value))
            last = value
        }
    }

    fun close() {
        if (stopped) return
        focus(false)
        stopped = true
        writer.interrupt()
        last = null
    }
}
