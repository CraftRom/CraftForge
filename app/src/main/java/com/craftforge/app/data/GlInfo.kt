package com.craftforge.app.data

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20

data class GlInfo(val renderer: String, val vendor: String, val version: String, val shading: String?, val maxTexture: Int?, val compression: String?)

/**
 * Модель GPU знає лише сам драйвер (`GL_RENDERER`), а властивості на кшталт `ro.hardware.egl` містять
 * тільки назву бібліотеки. Тому створюємо невидимий контекст OpenGL ES і питаємо в драйвера.
 */
object GlInfoReader {

    fun read(): GlInfo? {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == null || display == EGL14.EGL_NO_DISPLAY) return null
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null

        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val configAttributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        if (!EGL14.eglChooseConfig(display, configAttributes, 0, configs, 0, 1, count, 0) || count[0] == 0) return null

        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
        )
        try {
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER)?.trim().orEmpty()
            if (renderer.isEmpty()) return null
            val maxTexture = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexture, 0)
            val extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty().split(' ').toSet()
            return GlInfo(
                shading = GLES20.glGetString(GLES20.GL_SHADING_LANGUAGE_VERSION),
                maxTexture = maxTexture[0].takeIf { it > 0 },
                compression = listOfNotNull(
                    "ASTC LDR".takeIf { "GL_KHR_texture_compression_astc_ldr" in extensions },
                    "ETC1".takeIf { "GL_OES_compressed_ETC1_RGB8_texture" in extensions },
                    "S3TC".takeIf { "GL_EXT_texture_compression_s3tc" in extensions },
                    "PVRTC".takeIf { "GL_IMG_texture_compression_pvrtc" in extensions }
                ).joinToString(" · ").ifEmpty { null },
                renderer = renderer,
                vendor = GLES20.glGetString(GLES20.GL_VENDOR)?.trim().orEmpty(),
                version = GLES20.glGetString(GLES20.GL_VERSION)?.trim().orEmpty()
            )
        } finally {
            // eglTerminate не викликаємо: дисплей спільний з інтерфейсом застосунку.
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }
}
