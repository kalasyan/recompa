package io.github.kalasyan.recompa.data

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import io.github.kalasyan.recompa.BuildConfig

/**
 * The device's GPU as its driver names it (GL_RENDERER, say "Adreno (TM) 740"), read once
 * per app version with an off-screen GL context and kept, since it never changes.
 */
object DeviceGpu {
    @Volatile private var cached: String? = null

    /** The renderer, or null when no GL context could be made. Call it off the main thread. */
    fun renderer(context: Context): String? {
        cached?.let { return it }
        val prefs = context.getSharedPreferences("device", Context.MODE_PRIVATE)
        val key = "gl_renderer_${BuildConfig.VERSION_CODE}"
        prefs.getString(key, null)?.let { return it.also { cached = it } }
        val read = read() ?: return null
        prefs.edit().putString(key, read).apply()
        cached = read
        return read
    }

    private fun read(): String? = runCatching {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglChooseConfig(
            display,
            intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE),
            0, configs, 0, 1, count, 0,
        )
        val config = configs[0] ?: return null
        val gl = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val surface = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        try {
            EGL14.eglMakeCurrent(display, surface, surface, gl)
            GLES20.glGetString(GLES20.GL_RENDERER)
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, gl)
        }
    }.getOrNull()
}
