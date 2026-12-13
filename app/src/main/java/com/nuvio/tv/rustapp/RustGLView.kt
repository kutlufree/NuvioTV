package com.nuvio.tv.rustapp

import android.content.Context
import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import android.view.KeyEvent
import java.io.File
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class RustGLView(
    context: Context,
    private val onCommand: (String) -> Unit
) : GLSurfaceView(context), GLSurfaceView.Renderer {

    val texturePool = TexturePool(context, this)
    private var lastFrameNs = 0L
    private var fontLoaded = false
    private val vsyncTick = Runnable { requestRender() }

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderMediaOverlay(true)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private fun ensureFontsLoaded() {
        if (fontLoaded) return
        fontLoaded = true
        val primary = runCatching {
            context.assets.open("rustui/Montserrat.ttf").use { it.readBytes() }
        }.getOrElse { ByteArray(0) }
        val fallback = listOf(
            "/system/fonts/Roboto-Medium.ttf",
            "/system/fonts/Roboto-Regular.ttf",
            "/system/fonts/NotoSans-Regular.ttf"
        ).firstNotNullOfOrNull { p ->
            val f = File(p)
            if (f.exists() && f.canRead()) runCatching { f.readBytes() }.getOrNull() else null
        } ?: ByteArray(0)
        RustBridge.loadFont(primary, fallback)
    }

    fun pushStateJson(json: String) {
        if (!RustBridge.loaded) return
        RustBridge.pushJson(json)
        requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        if (!RustBridge.loaded) return
        ensureFontsLoaded()
        RustBridge.initGl()
        texturePool.onContextRecreated()
        lastFrameNs = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        if (!RustBridge.loaded) return
        RustBridge.resizeGl(width, height)
        requestRender()
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!RustBridge.loaded) return
        val moreUploads = texturePool.pumpUploadsOnGlThread()
        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1e9f).coerceIn(0.001f, 0.05f)
        lastFrameNs = now
        val anim = RustBridge.frame(dt) != 0
        if (anim || moreUploads) {
            removeCallbacks(vsyncTick)
            postOnAnimation(vsyncTick)
        }
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!RustBridge.loaded) return false
        val action = when (event.action) {
            KeyEvent.ACTION_DOWN -> 0
            KeyEvent.ACTION_UP -> 1
            else -> return false
        }
        val handled = RustBridge.onKey(event.keyCode, action, event.repeatCount, event.unicodeChar)
        if (handled) {
            requestRender()
            drainCommands()
        }
        return handled
    }

    fun drainCommands() {
        while (true) {
            val cmd = RustBridge.pollCommand() ?: break
            onCommand(cmd)
        }
    }
}
