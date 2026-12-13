package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*
import android.opengl.*
import android.text.*
import android.view.KeyEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import coil3.SingletonImageLoader
import coil3.request.*
import coil3.toBitmap
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** 4 sütunlu poster ızgarası, sağda seçili filmin önizlemesi. */
private class GridView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var title = ""
    private var items: List<Item> = emptyList()
    private var sel = 0
    private var last = 0L
    private val scope = MainScope()
    private val images = HashMap<String, Bitmap>()
    private val loading = HashSet<String>()
    private val textures = IntArray(16)
    private val shown = arrayOfNulls<Any>(16)

    init {
        Fonts.load(context)
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        setRenderer(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun submit(name: String, list: List<Item>) {
        val same = name == title && list.map { it.key } == items.map { it.key }
        title = name
        items = list
        if (same) return
        sel = 0
        queueEvent { draw() }
    }

    private fun upload(slot: Int, b: Bitmap) {
        if (textures[slot] != 0) GLES20.glDeleteTextures(1, textures, slot)
        GLES20.glGenTextures(1, textures, slot)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[slot])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        Native.pageTex(slot, textures[slot])
    }

    private fun image(url: String?, w: Int, h: Int): Bitmap? {
        if (url == null) return null
        val key = "$url@$w"
        images[key]?.let { return it }
        if (loading.add(key)) scope.launch(Dispatchers.IO) {
            val q = ImageRequest.Builder(context).data(url).size(w, h).allowHardware(false).build()
            val src = (SingletonImageLoader.get(context).execute(q) as? SuccessResult)?.image?.toBitmap() ?: return@launch
            queueEvent { images[key] = src; draw() }
        }
        return null
    }

    private fun cover(c: Canvas, src: Bitmap, box: RectF) {
        val s = maxOf(box.width() / src.width, box.height() / src.height)
        val w = src.width * s
        val h = src.height * s
        c.save()
        c.clipRect(box)
        c.drawBitmap(src, null, RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
    }

    private fun paint(size: Float, color: Int = Color.WHITE) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = Fonts.face
    }

    private fun draw() {
        val m = items.getOrNull(sel) ?: return
        val back = image(m.wide, 960, 540)
        val logo = image(m.logo, 460, 200)
        val panel = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val c = Canvas(panel)
        if (back != null) {
            cover(c, back, RectF(1270f, 0f, 1920f, 640f))
            val fade = Paint()
            fade.shader = LinearGradient(1270f, 0f, 1520f, 0f, Color.BLACK, 0, Shader.TileMode.CLAMP)
            c.drawRect(1270f, 0f, 1520f, 640f, fade)
            fade.shader = LinearGradient(0f, 420f, 0f, 640f, 0, Color.BLACK, Shader.TileMode.CLAMP)
            c.drawRect(1270f, 420f, 1920f, 640f, fade)
        }
        c.drawText("‹   $title", 90f, 90f, paint(50f))
        if (logo != null) {
            val s = minOf(460f / logo.width, 160f / logo.height)
            c.drawBitmap(logo, null, RectF(1390f, 640f - logo.height * s, 1390f + logo.width * s, 640f), Paint(Paint.FILTER_BITMAP_FLAG))
        } else c.drawText(TextUtils.ellipsize(m.title, paint(50f), 480f, TextUtils.TruncateAt.END).toString(), 1390f, 630f, paint(50f))
        var x = 1390f
        m.rating?.let {
            val text = "${(it * 10).toInt()}%"
            c.drawText(text, x, 700f, paint(26f, 0xFF4ADE80.toInt()))
            x += paint(26f).measureText(text) + 24f
        }
        c.drawText(m.info, x, 700f, paint(26f))
        c.translate(1390f, 730f)
        StaticLayout.Builder.obtain(m.desc, 0, m.desc.length, paint(24f, 0xFFE0E0E6.toInt()), 470)
            .setMaxLines(6).setEllipsize(TextUtils.TruncateAt.END).build().draw(c)
        upload(1, panel)
        val first = maxOf(sel / 4 - 1, 0) * 4
        for (n in 0 until 12) {
            val item = items.getOrNull(first + n)
            val art = item?.let { image(it.poster, 300, 420) }
            val want: Any? = art ?: item?.key
            if (shown[2 + n] == want && want != null) continue
            shown[2 + n] = want
            val card = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888)
            if (item != null) {
                val t = Canvas(card)
                t.drawColor(0xFF1B1B22.toInt())
                if (art != null) cover(t, art, RectF(0f, 0f, 300f, 420f))
                else t.drawText(TextUtils.ellipsize(item.title, paint(26f), 270f, TextUtils.TruncateAt.END).toString(), 15f, 215f, paint(26f))
            }
            upload(2 + n, card)
        }
        Native.page(200 + minOf(items.size - first, 12), sel - first)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); textures.fill(0); shown.fill(null) }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw() }
    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        Native.frame(((now - last) / 1e9f).coerceIn(0f, .05f))
        last = now
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val next = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (sel % 4 > 0) sel - 1 else sel
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel % 4 < 3) sel + 1 else sel
            KeyEvent.KEYCODE_DPAD_UP -> if (sel >= 4) sel - 4 else sel
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel / 4 < items.lastIndex / 4) sel + 4 else sel
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount == 0) items.getOrNull(sel)?.open?.invoke()
                return true
            }
            else -> return super.onKeyDown(code, event)
        }
        sel = next.coerceIn(0, maxOf(items.lastIndex, 0))
        queueEvent { draw() }
        return true
    }
}

@Composable
internal fun RustGrid(title: String, items: List<Item>) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { GridView(it).apply { post { requestFocus() } } },
        update = { it.submit(title, items) },
        onRelease = { it.onPause() }
    )
}
