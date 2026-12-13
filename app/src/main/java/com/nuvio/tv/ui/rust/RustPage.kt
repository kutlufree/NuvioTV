package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*
import android.opengl.*
import android.text.*
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import coil3.SingletonImageLoader
import coil3.request.*
import coil3.toBitmap
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private class PageData(val backdrop: String?, val title: String, val body: String, val items: List<Pair<String, () -> Unit>>, val logo: String? = null)

private class PageView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var data = PageData(null, "", "", emptyList())
    private var signature = ""
    private var sel = 0
    private var bg: Bitmap? = null
    private val textures = IntArray(10)
    private var logo: Bitmap? = null
    private var last = 0L
    private val renderTick = Runnable { requestRender() }
    private val scope = MainScope()

    init {
        Fonts.load(context)
        force720p()
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun submit(next: PageData) {
        data = next
        val sig = next.backdrop + next.title + next.body + next.items.joinToString { it.first }
        if (sig == signature) return
        signature = sig
        sel = sel.coerceIn(0, maxOf(next.items.lastIndex, 0))
        logo = null
        queueEvent { draw() }
        next.logo?.let { address ->
            scope.launch(Dispatchers.IO) {
                val q = ImageRequest.Builder(context).data(address).size(600, 300).allowHardware(false).build()
                val art = (SingletonImageLoader.get(context).execute(q) as? SuccessResult)?.image?.toBitmap() ?: return@launch
                queueEvent { if (sig == signature) { logo = art; draw() } }
            }
        }
        val url = next.backdrop ?: return
        scope.launch(Dispatchers.IO) {
            val r = ImageRequest.Builder(context).data(url).size(1280, 720).allowHardware(false).build()
            val src = (SingletonImageLoader.get(context).execute(r) as? SuccessResult)?.image?.toBitmap() ?: return@launch
            val out = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawBitmap(src, null, Rect(0, 0, 1280, 720), Paint(Paint.FILTER_BITMAP_FLAG))
            val shade = Paint().apply { shader = LinearGradient(0f, 0f, 1280f, 0f, 0xF2000000.toInt(), 0x33000000, Shader.TileMode.CLAMP) }
            c.drawRect(0f, 0f, 1280f, 720f, shade)
            queueEvent { bg = out; upload(0, out) }
        }
    }

    private fun upload(slot: Int, b: Bitmap) {
        if (textures[slot] != 0) GLES20.glDeleteTextures(1, textures, slot)
        GLES20.glGenTextures(1, textures, slot)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[slot])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        Native.pageTex(slot, textures[slot]); requestRender()
    }

    private fun text(w: Int, h: Int, title: String, body: String, size: Float): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = size; typeface = Typeface.create(Fonts.face, Typeface.BOLD) }
        val art = if (body.isNotEmpty()) logo else null
        if (art != null) {
            val s = minOf(460f / art.width, 200f / art.height)
            c.drawBitmap(art, null, RectF(20f, 210f - art.height * s, 20f + art.width * s, 210f), Paint(Paint.FILTER_BITMAP_FLAG))
        } else c.drawText(TextUtils.ellipsize(title, p, w - 40f, TextUtils.TruncateAt.END).toString(), 20f, if (body.isEmpty()) size + 12f else 190f, p)
        if (body.isNotEmpty()) {
            p.textSize = 30f
            p.typeface = Fonts.face
            val head = body.substringBefore('\n')
            var x = 20f
            head.split("  ").filter { it.isNotBlank() }.forEach { part ->
                p.color = if (part.endsWith("%")) 0xFF4ADE80.toInt() else Color.WHITE
                c.drawText(part, x, 265f, p)
                x += p.measureText(part) + 28f
            }
            p.color = Color.WHITE
            val rest = body.substringAfter('\n', "")
            c.translate(20f, 295f)
            StaticLayout.Builder.obtain(rest, 0, rest.length, p, 960).setMaxLines(6).setEllipsize(TextUtils.TruncateAt.END).build().draw(c)
        }
        return out
    }

    /** En fazla 7 satır görünür; liste seçimle birlikte kayar. */
    private fun draw() {
        val first = (sel - 3).coerceIn(0, maxOf(data.items.size - 5, 0))
        val visible = data.items.drop(first).take(5)
        upload(1, text(1100, 500, data.title, data.body, 60f))
        visible.forEachIndexed { i, item -> upload(2 + i, text(900, 70, item.first, "", 30f)) }
        Native.page(visible.size, sel - first); requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); textures.fill(0) }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); bg?.let { upload(0, it) }; draw(); requestRender() }
    override fun onDrawFrame(gl: GL10?) { last = step30(last, renderTick) }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) { sel--; queueEvent { draw() } }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < data.items.lastIndex) { sel++; queueEvent { draw() } }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (event.repeatCount == 0) data.items.getOrNull(sel)?.second?.invoke()
            else -> return super.onKeyDown(code, event)
        }
        return true
    }
}

@Composable
fun RustPage(backdrop: String?, title: String, body: String, items: List<Pair<String, () -> Unit>>, modifier: Modifier = Modifier, logo: String? = null) {
    AndroidView(
        modifier = modifier,
        factory = { PageView(it).apply { post { requestFocus() } } },
        update = { it.submit(PageData(backdrop, title, body, items, logo)) },
        onRelease = { it.onPause() }
    )
}
