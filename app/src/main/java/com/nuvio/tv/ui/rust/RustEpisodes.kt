package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*
import android.opengl.*
import android.view.KeyEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import coil3.SingletonImageLoader
import coil3.request.*
import coil3.toBitmap
import com.nuvio.tv.domain.model.Video
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Sol: dizi adı ve sezon. Sağ: küçük resimli bölüm listesi. */
private class EpisodesView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    var name = ""
    var meta = ""
    var backdrop: String? = null
    var play: (Video) -> Unit = {}
    private var all: List<Video> = emptyList()
    private var seasons: List<Int> = emptyList()
    private var season = 0
    private var sel = 0
    private var last = 0L
    private val scope = MainScope()
    private val images = HashMap<String, Bitmap>()
    private val loading = HashSet<String>()
    private val textures = IntArray(10)

    init {
        Fonts.load(context)
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        setRenderer(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun submit(videos: List<Video>) {
        if (videos.map { it.id } == all.map { it.id }) return
        all = videos
        seasons = videos.mapNotNull { it.season }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }
        season = 0; sel = 0
        queueEvent { draw() }
    }

    private fun episodes() = all.filter { it.season == seasons.getOrNull(season) }.sortedBy { it.episode }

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

    private fun paint(size: Float, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = size
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun fit(s: String, p: Paint, max: Float): String {
        if (p.measureText(s) <= max) return s
        return s.take(p.breakText(s, true, max - p.measureText("…"), null)) + "…"
    }

    private fun image(url: String?, w: Int, h: Int): Bitmap? {
        if (url == null) return null
        val key = "$url@$w"
        images[key]?.let { return it }
        if (loading.add(key)) scope.launch(Dispatchers.IO) {
            val q = ImageRequest.Builder(context).data(url).size(w * 4, h * 4).allowHardware(false).build()
            val src = (SingletonImageLoader.get(context).execute(q) as? SuccessResult)?.image?.toBitmap() ?: return@launch
            val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val dw = src.width * scale
            val dh = src.height * scale
            Canvas(out).drawBitmap(src, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
            queueEvent { images[key] = out; draw() }
        }
        return null
    }

    private fun draw() {
        val list = episodes()
        if (list.isEmpty()) return
        // küçücük resim büyütülünce bulanık arka plan olur
        image(backdrop, 24, 14)?.let { small ->
            val bg = small.copy(Bitmap.Config.ARGB_8888, true)
            Canvas(bg).drawColor(0x99000000.toInt())
            upload(0, bg)
        }
        val left = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val c = Canvas(left)
        c.drawText(fit(name, paint(58f, true), 520f), 120f, 138f, paint(58f, true))
        c.drawText(meta + "  ·  " + seasons.size + " Sezon", 120f, 207f, paint(30f))
        val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF }
        c.drawRoundRect(RectF(145f, 284f, 656f, 350f), 33f, 33f, pill)
        val number = seasons[season]
        val title = if (number == 0) "Özel Bölümler" else "$number. Sezon"
        c.drawText(title, 172f, 327f, paint(30f))
        val count = list.size.toString() + " bölüm"
        c.drawText(count, 628f - paint(30f).measureText(count), 327f, paint(30f))
        c.drawText(title, 748f, 135f, paint(56f, true))
        c.drawText(list.size.toString() + " Bölüm", 775f + paint(56f, true).measureText(title), 135f, paint(30f))
        upload(1, left)
        val first = (sel - 2).coerceIn(0, maxOf(list.size - 3, 0))
        val visible = list.drop(first).take(4)
        visible.forEachIndexed { i, v ->
            val thumb = Bitmap.createBitmap(453, 242, Bitmap.Config.ARGB_8888)
            val t = Canvas(thumb)
            val art = image(v.thumbnail ?: backdrop, 453, 242)
            if (art != null) t.drawBitmap(art, 0f, 0f, null) else t.drawColor(0xFF22222A.toInt())
            t.drawRect(10f, 10f, 62f, 62f, Paint().apply { color = 0xB0000000.toInt() })
            t.drawText(v.episode.toString(), 36f, 46f, paint(28f, true).apply { textAlign = Paint.Align.CENTER })
            upload(2 + i, thumb)
            val text = Bitmap.createBitmap(600, 200, Bitmap.Config.ARGB_8888)
            val x = Canvas(text)
            x.drawText(fit(v.title, paint(34f, true), 590f), 0f, 44f, paint(34f, true))
            x.drawText(v.released.orEmpty().take(10), 0f, 88f, paint(26f))
            upload(6 + i, text)
        }
        Native.page(100 + visible.size, sel - first)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); textures.fill(0) }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw() }
    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        Native.frame(((now - last) / 1e9f).coerceIn(0f, .05f))
        last = now
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) sel--
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < episodes().lastIndex) sel++
            KeyEvent.KEYCODE_DPAD_LEFT -> if (season > 0) { season--; sel = 0 }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (season < seasons.lastIndex) { season++; sel = 0 }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount == 0) episodes().getOrNull(sel)?.let(play)
                return true
            }
            else -> return super.onKeyDown(code, event)
        }
        queueEvent { draw() }
        return true
    }
}

@Composable
fun RustEpisodes(name: String, meta: String, backdrop: String?, videos: List<Video>, onPlay: (Video) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { EpisodesView(it).apply { post { requestFocus() } } },
        update = { it.name = name; it.meta = meta; it.backdrop = backdrop; it.play = onPlay; it.submit(videos) },
        onRelease = { it.onPause() }
    )
}
