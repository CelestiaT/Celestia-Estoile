package org.celestia.estoile

import android.graphics.Bitmap
import android.hardware.HardwareBuffer
import android.net.LocalServerSocket
import android.opengl.EGL14
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object DmaFrame {
    init { System.loadLibrary("estoiledma") }
    private external fun vulkanFlags(): Int

    fun androidVulkan(): String {
        val flags = vulkanFlags()
        if (flags < 0) return "Android Vulkan unknown"
        return "Android Vulkan DMA-BUF=${flags and 1} FD=${(flags shr 1) and 1} AHB=${(flags shr 2) and 1}"
    }
    private external fun readPixels(fd: Int, offset: Int, stride: Int, size: Int, target: HardwareBuffer): Int

    external fun bindTexture(target: HardwareBuffer): Int
    private external fun prepareTarget(target: HardwareBuffer): Int

    fun sendPool(server: LocalServerSocket, buffers: MutableList<HardwareBuffer>) {
        val usage = HardwareBuffer.USAGE_CPU_WRITE_OFTEN or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
            HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
        repeat(3) { slot ->
            val buffer = HardwareBuffer.create(1280, 800, HardwareBuffer.RGBA_8888, 1, usage)
            buffers.add(buffer)
            val fd = prepareTarget(buffer)
            check(fd >= 0) { "AHB prepare $fd" }
            ParcelFileDescriptor.adoptFd(fd).use { descriptor ->
                check(WaylandBridge.registerSlot(slot, fd) == 0)
                accept(server, 5000).use { peer ->
                    peer.setFileDescriptorsForSend(arrayOf(descriptor.fileDescriptor))
                    peer.outputStream.write('A'.code)
                }
            }
        }
    }

    fun direct(builder: ProcessBuilder, server: LocalServerSocket, verify: (Bitmap, Int) -> Unit): Bitmap {
        val usage = HardwareBuffer.USAGE_CPU_WRITE_OFTEN or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
            HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
        HardwareBuffer.create(1280, 800, HardwareBuffer.RGBA_8888, 1, usage).use { target ->
            val fd = prepareTarget(target)
            check(fd >= 0) { "AHB prepare $fd" }
            ParcelFileDescriptor.adoptFd(fd).use { descriptor ->
                val child = builder.start()
                try {
                    accept(server, 5000).use { peer ->
                        peer.setFileDescriptorsForSend(arrayOf(descriptor.fileDescriptor))
                        peer.outputStream.write('A'.code)
                        peer.setFileDescriptorsForSend(null)
                        peer.soTimeout = 8000
                        repeat(3) { index ->
                            check(peer.inputStream.read() == index) { "AHB frame $index" }
                            // The producer cannot reuse the allocation until readback finishes.
                            val view = checkNotNull(Bitmap.wrapHardwareBuffer(target, null))
                            try {
                                verify(view, index)
                            } finally {
                                view.recycle()
                            }
                            peer.outputStream.write(index)
                        }
                    }
                    check(child.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) { "AHB timeout" }
                    check(child.exitValue() == 0) { "AHB import exit ${child.exitValue()}" }
                } finally {
                    if (child.isAlive) child.destroyForcibly().waitFor()
                }
            }
            return checkNotNull(Bitmap.wrapHardwareBuffer(target, null))
        }
    }

    private fun accept(server: LocalServerSocket, timeout: Int): android.net.LocalSocket {
        val pending = StructPollfd().apply {
            fd = server.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        check(Os.poll(arrayOf(pending), timeout) == 1) { "DMA-BUF 接收超时" }
        val peer = server.accept()
        try {
            check(peer.peerCredentials.uid == android.os.Process.myUid())
            peer.soTimeout = 1500
            return peer
        } catch (e: Exception) {
            peer.close()
            throw e
        }
    }

    fun receive(server: LocalServerSocket): Bitmap {
        check(android.os.Build.VERSION.SDK_INT >= 30) { "HardwareBuffer 预览需要 Android 11+" }
        accept(server, 1500).use { peer ->
            val bytes = ByteArray(48)
            val stream = DataInputStream(peer.inputStream)
            val count = stream.read(bytes)
            check(count > 0)
            val handles = checkNotNull(peer.ancillaryFileDescriptors)
            try {
                check(handles.size == 1)
                stream.readFully(bytes, count, bytes.size-count)
                val meta = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                // Width, height, VK_FORMAT_R8G8B8A8_UNORM, offset, row pitch, allocation.
                check(meta.long == 256L && meta.long == 256L && meta.long == 37L)
                val offset = Math.toIntExact(meta.long)
                val stride = Math.toIntExact(meta.long)
                val size = Math.toIntExact(meta.long)
                val usage = HardwareBuffer.USAGE_CPU_WRITE_RARELY or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE
                HardwareBuffer.create(256, 256, HardwareBuffer.RGBA_8888, 1, usage).use { target ->
                    ParcelFileDescriptor.dup(handles.single()).use { file ->
                        val rc = readPixels(file.fd, offset, stride, size, target)
                        check(rc == 0) { "DMA-BUF Android 读取错误 $rc" }
                    }
                    return checkNotNull(Bitmap.wrapHardwareBuffer(target, null))
                }
            } finally {
                handles.forEach { Os.close(it) }
            }
        }
    }

    fun eglImport(): String {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (!EGL14.eglInitialize(display, null, 0, null, 0)) return "unknown"
        try {
            val extensions = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS) ?: return "unknown"
            return if ("EGL_EXT_image_dma_buf_import" in extensions.split(' ')) "yes" else "no"
        } finally {
            EGL14.eglTerminate(display)
        }
    }
}
