package org.celestia.estoile

import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.GLES30.*
import android.view.Surface

/** One worker owns EGL. Recreate the window and its texture bindings with the Surface. */
internal class PoolDisplay(private val width: Int = 0, private val height: Int = 0) : AutoCloseable {
    private val display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
    private var context = EGL_NO_CONTEXT
    private var window = EGL_NO_SURFACE
    private var config: EGLConfig? = null
    private var redBlue = -1
    private val textures = IntArray(3)

    private fun shader(type: Int, source: String): Int {
        val id = glCreateShader(type)
        glShaderSource(id, source)
        glCompileShader(id)
        val ok = IntArray(1)
        glGetShaderiv(id, GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { glGetShaderInfoLog(id) }
        return id
    }

    fun attach(surface: Surface?, buffers: List<HardwareBuffer>) {
        check(eglInitialize(display, null, 0, null, 0))
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val attrs = intArrayOf(EGL_RENDERABLE_TYPE, 0x40, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE)
        check(eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] > 0)
        context = eglCreateContext(display, configs[0], EGL_NO_CONTEXT,
            intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE), 0)
        config = configs[0]
        setWindow(surface)
        val program = glCreateProgram()
        glAttachShader(program, shader(GL_VERTEX_SHADER, """#version 300 es
            out vec2 uv;
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(p*2.0-1.0, 0.0, 1.0);
                uv = vec2(p.x, 1.0-p.y);
            }"""))
        glAttachShader(program, shader(GL_FRAGMENT_SHADER, """#version 300 es
            precision highp float;
            uniform sampler2D frame;
            in vec2 uv;
            out vec4 color;
            uniform bool swapRB;
            void main() {
                vec4 c = texture(frame, uv);
                color = vec4(swapRB ? c.bgr : c.rgb, 1.0);
            }"""))
        glLinkProgram(program)
        glGetProgramiv(program, GL_LINK_STATUS, count, 0)
        check(count[0] != 0) { glGetProgramInfoLog(program) }
        glUseProgram(program)
        redBlue = glGetUniformLocation(program, "swapRB")
        glGenTextures(textures.size, textures, 0)
        // KWin uploads into one retained texture. The AHB probe binds three.
        for (i in 0 until maxOf(1, buffers.size)) {
            glBindTexture(GL_TEXTURE_2D, textures[i])
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            if (buffers.isEmpty()) {
                glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height)
                check(glGetError() == GL_NO_ERROR)
                continue
            }
            val result = DmaFrame.bindTexture(buffers[i])
            check(result == 0 && glGetError() == GL_NO_ERROR) { "EGLImage slot $i ($result)" }
        }
    }

    // Retain the context and its pixels while the activity is backgrounded.
    fun setWindow(surface: Surface?) {
        if (window != EGL_NO_SURFACE) {
            check(eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, context))
            eglDestroySurface(display, window)
            window = EGL_NO_SURFACE
        }
        if (surface != null) {
            window = eglCreateWindowSurface(display, config, surface, intArrayOf(EGL_NONE), 0)
            check(window != EGL_NO_SURFACE) { "EGL window ${eglGetError()}" }
        }
        check(eglMakeCurrent(display, window, window, context)) { "EGL current ${eglGetError()}" }
    }

    fun draw(slot: Int, area: Rect, bottom: Int = area.top) {
        glClearColor(.03f, .055f, .098f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        glViewport(area.left, bottom, area.width(), area.height())
        glBindTexture(GL_TEXTURE_2D, textures[slot])
        if (width > 0) glUniform1i(redBlue, WaylandBridge.swapChannels())
        glDrawArrays(GL_TRIANGLES, 0, 3)
        // This probe blocks until sampling completes before wl_buffer.release.
        if (width == 0) glFinish()
        check(glGetError() == GL_NO_ERROR && eglSwapBuffers(display, window)) { "EGL swap" }
    }

    override fun close() {
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
        if (window != EGL_NO_SURFACE) eglDestroySurface(display, window)
        if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
        eglTerminate(display)
    }
}
