package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*
import android.opengl.*
import android.text.*
import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.SingletonImageLoader
import coil3.request.*
import coil3.toBitmap
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private class GridView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var title = ""
    private var items: List<Item> = emptyList()
    private var sel = 0
    private var last = 0L
    private var lastTitle = ""
    private var lastInfoKey = ""
    private var lastBackUrl: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val images = object : LinkedHashMap<String, Bitmap>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 48
    }
    private val loading = HashSet<String>()
    private val textures = IntArray(16)
    private val shown = arrayOfNulls<Any>(16)

    init {
        Fonts.load(context)
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onDetachedFromWindow() { scope.cancel(); super.onDetachedFromWindow() }

    fun onReenter() { queueEvent { lastTitle = ""; lastInfoKey = ""; lastBackUrl = null; shown.fill(null); draw() } }

    fun submit(name: String, list: List<Item>) {
        val same = name == title && list.map { it.key } == items.map { it.key }
        title = name; items = list
        if (same) return
        sel = 0; lastTitle = ""; lastInfoKey = ""; lastBackUrl = null; shown.fill(null)
        queueEvent { draw() }
    }

    private fun upload(slot: Int, b: Bitmap) {
        if (textures[slot] != 0) GLES20.glDeleteTextures(1, textures, slot)
        GLES20.glGenTextures(1, textures, slot); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[slot])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0); b.recycle()
        Native.pageTex(slot, textures[slot])
    }

    private fun image(url: String?, w: Int, h: Int): Bitmap? {
        if (url == null) return null
        val key = "$url@$w"
        images[key]?.let { return it }
        if (loading.add(key)) scope.launch(Dispatchers.IO) {
            val q = ImageRequest.Builder(context).data(url).size(w, h).allowHardware(false).build()
            val src = (SingletonImageLoader.get(context).execute(q) as? SuccessResult)?.image?.toBitmap() ?: return@launch
            queueEvent { loading.remove(key); images[key] = src; draw() }
        }
        return null
    }

    private fun cover(c: Canvas, src: Bitmap, box: RectF) {
        val s = maxOf(box.width() / src.width, box.height() / src.height)
        val w = src.width * s; val h = src.height * s
        c.save(); c.clipRect(box)
        c.drawBitmap(src, null, RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun draw() {
        val m = items.getOrNull(sel) ?: return
        if (lastTitle != title) {
            lastTitle = title
            val hdr = Bitmap.createBitmap(700, 70, Bitmap.Config.ARGB_8888)
            Canvas(hdr).drawText("‹   $title", 0f, 52f, paint(44f, bold = true))
            upload(0, hdr)
        }
        val back = image(m.wide ?: m.poster, 660, 500)
        val backSig = "${m.key}|${back != null}"
        if (lastBackUrl != backSig) {
            lastBackUrl = backSig
            val bgBmp = Bitmap.createBitmap(660, 500, Bitmap.Config.ARGB_8888)
            val c = Canvas(bgBmp)
            if (back != null) {
                cover(c, back, RectF(0f, 0f, 660f, 500f))
                val fade = Paint()
                fade.shader = LinearGradient(0f, 0f, 240f, 0f, 0xFF060A18.toInt(), 0, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, 240f, 500f, fade)
                fade.shader = LinearGradient(0f, 280f, 0f, 500f, 0, 0xFF060A18.toInt(), Shader.TileMode.CLAMP); c.drawRect(0f, 280f, 660f, 500f, fade)
            }
            upload(1, bgBmp)
        }
        val logo = image(m.logo, 460, 160)
        val infoSig = "${m.key}|${logo != null}"
        if (lastInfoKey != infoSig) {
            lastInfoKey = infoSig
            val infoBmp = Bitmap.createBitmap(560, 460, Bitmap.Config.ARGB_8888)
            val c = Canvas(infoBmp)
            if (logo != null) {
                val s = minOf(460f / logo.width, 150f / logo.height)
                c.drawBitmap(logo, null, RectF(0f, 155f - logo.height * s, logo.width * s, 155f), Paint(Paint.FILTER_BITMAP_FLAG))
            } else {
                c.drawText(TextUtils.ellipsize(m.title, paint(46f, bold = true), 540f, TextUtils.TruncateAt.END).toString(), 0f, 140f, paint(46f, bold = true))
            }
            var x = 0f
            m.rating?.let {
                val text = "${(it * 10).toInt()}%"
                val p = paint(26f, 0xFF4ADE80.toInt(), true)
                c.drawText(text, x, 208f, p); x += p.measureText(text) + 20f
            }
            c.drawText(m.info, x, 208f, paint(25f))
            c.translate(0f, 238f)
            StaticLayout.Builder.obtain(m.desc, 0, m.desc.length, paint(23f, 0xFFE0E0E6.toInt()), 540)
                .setMaxLines(6).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(4f, 1f).build().draw(c)
            upload(14, infoBmp)
        }
        val first = maxOf(sel / 4 - 1, 0) * 4
        for (n in 0 until 12) {
            val item = items.getOrNull(first + n)
            val art = item?.let { image(it.poster, 272, 385) }
            val want: Any? = art ?: item?.key
            if (shown[2 + n] == want && want != null) continue
            shown[2 + n] = want
            val card = Bitmap.createBitmap(272, 385, Bitmap.Config.ARGB_8888)
            if (item != null) {
                val t = Canvas(card); t.drawColor(0xFF101730.toInt())
                if (art != null) cover(t, art, RectF(0f, 0f, 272f, 385f))
                else t.drawText(TextUtils.ellipsize(item.title, paint(24f), 240f, TextUtils.TruncateAt.END).toString(), 16f, 196f, paint(24f))
            }
            upload(2 + n, card)
        }
        Native.page(200 + minOf(maxOf(items.size - first, 0), 12), sel - first)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); textures.fill(0); shown.fill(null); lastTitle = ""; lastInfoKey = ""; lastBackUrl = null }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw() }
    override fun onDrawFrame(gl: GL10?) { val now = System.nanoTime(); Native.frame(((now - last) / 1e9f).coerceIn(0f, .05f)); last = now }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val next = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (sel % 4 > 0) sel - 1 else sel
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel % 4 < 3) sel + 1 else sel
            KeyEvent.KEYCODE_DPAD_UP -> if (sel >= 4) sel - 4 else sel
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel / 4 < items.lastIndex / 4) sel + 4 else sel
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { if (event.repeatCount == 0) items.getOrNull(sel)?.open?.invoke(); return true }
            else -> return super.onKeyDown(code, event)
        }
        sel = next.coerceIn(0, maxOf(items.lastIndex, 0)); queueEvent { draw() }; return true
    }
}

@Composable
internal fun RustGrid(title: String, items: List<Item>) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = remember { GridView(context) }
    DisposableEffect(lifecycleOwner, view) {
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_RESUME) { view.visibility = View.VISIBLE; view.onResume(); view.onReenter() }
            else if (ev == Lifecycle.Event.ON_PAUSE) view.onPause()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { view.apply { post { requestFocus() } } },
        update = { it.submit(title, items) },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}
