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
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private class EpisodesView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    var name = ""
    var meta = ""
    var backdrop: String? = null
    var play: (Video) -> Unit = {}
    var toggleWatched: (Video) -> Unit = {}
    var watched: Set<Pair<Int, Int>> = emptySet()
    var progressMap: Map<Pair<Int, Int>, WatchProgress> = emptyMap()

    private var all: List<Video> = emptyList()
    private var seasons: List<Int> = emptyList()
    private var season = 0
    private var sel = 0
    private var last = 0L
    private val renderTick = Runnable { requestRender() }
    private var pressed = false
    private var held = false
    private var lastHeadSig = ""
    private var lastBgUrl: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val images = object : LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 32
    }
    private val loading = HashSet<String>()
    private val textures = IntArray(20)
    private val shownEp = arrayOfNulls<String>(8)

    init {
        Fonts.load(context)
        force720p()
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onDetachedFromWindow() { scope.cancel(); super.onDetachedFromWindow() }

    fun onReenter() { requestRender(); queueEvent { lastHeadSig = ""; lastBgUrl = null; shownEp.fill(null); draw() } }

    fun submit(videos: List<Video>, wSet: Set<Pair<Int, Int>>, pMap: Map<Pair<Int, Int>, WatchProgress>) {
        val wChanged = wSet != watched || pMap.size != progressMap.size
        watched = wSet; progressMap = pMap
        if (videos.map { it.id } == all.map { it.id }) {
            if (wChanged) { shownEp.fill(null); queueEvent { draw() } }
            return
        }
        all = videos
        seasons = videos.mapNotNull { it.season }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }
        season = 0; sel = 0; lastHeadSig = ""; shownEp.fill(null)
        queueEvent { draw() }
    }

    private fun episodes() = all.filter { it.season == seasons.getOrNull(season) }.sortedBy { it.episode }

    private fun upload(slot: Int, b: Bitmap) {
        if (textures[slot] != 0) GLES20.glDeleteTextures(1, textures, slot)
        GLES20.glGenTextures(1, textures, slot); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[slot])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0); b.recycle()
        Native.pageTex(slot, textures[slot]); requestRender()
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; textSize = size
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun seasonTitle(number: Int): String =
        if (number == 0) context.getString(R.string.episodes_specials) else context.getString(R.string.episodes_season, number)

    private fun image(url: String?, w: Int, h: Int): Bitmap? {
        if (url == null) return null
        val key = "$url@$w"
        images[key]?.let { return it }
        if (loading.add(key)) scope.launch(Dispatchers.IO) {
            val src = RustBitmapCache.fetch(context, url, w * 2, h * 2) ?: return@launch
            val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val dw = src.width * scale; val dh = src.height * scale
            Canvas(out).drawBitmap(src, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
            queueEvent { loading.remove(key); images[key] = out; draw() }
        }
        return null
    }

    private fun draw() {
        val list = episodes(); if (list.isEmpty()) return
        val bg = image(backdrop, 32, 18)
        if (bg != null && lastBgUrl != backdrop) { lastBgUrl = backdrop; upload(0, bg.copy(Bitmap.Config.ARGB_8888, true)) }

        val sFirst = maxOf(season - 4, 0)
        val visSeasons = seasons.drop(sFirst).take(6)
        val headSig = "$name|$meta|$season|${list.size}|${seasons.size}"
        if (headSig != lastHeadSig) {
            lastHeadSig = headSig
            val left = Bitmap.createBitmap(540, 180, Bitmap.Config.ARGB_8888)
            val c = Canvas(left)
            c.drawText(TextUtils.ellipsize(name.cleanHtml(), paint(52f, bold = true), 520f, TextUtils.TruncateAt.END).toString(), 0f, 64f, paint(52f, bold = true))
            c.drawText(TextUtils.ellipsize(meta, paint(28f, 0xFFB8C2E0.toInt()), 520f, TextUtils.TruncateAt.END).toString(), 0f, 124f, paint(28f, 0xFFB8C2E0.toInt()))
            upload(1, left)

            visSeasons.forEachIndexed { idx, sNum ->
                val pill = Bitmap.createBitmap(520, 64, Bitmap.Config.ARGB_8888)
                val pc = Canvas(pill)
                val st = seasonTitle(sNum); val epCnt = all.count { it.season == sNum }.toString()
                pc.drawText(TextUtils.ellipsize(st, paint(28f, bold = true), 400f, TextUtils.TruncateAt.END).toString(), 28f, 42f, paint(28f, bold = true))
                val cntP = paint(26f, 0xFFC5CEE8.toInt())
                pc.drawText(epCnt, 490f - cntP.measureText(epCnt), 42f, cntP)
                upload(10 + idx, pill)
            }

            val curTitle = seasonTitle(seasons[season])
            val rightHead = Bitmap.createBitmap(820, 68, Bitmap.Config.ARGB_8888)
            val rc = Canvas(rightHead)
            rc.drawText(curTitle, 0f, 50f, paint(48f, bold = true))
            val epLabel = "${list.size} ${context.getString(R.string.episodes_episode)}"
            rc.drawText(epLabel, 24f + paint(48f, bold = true).measureText(curTitle), 48f, paint(28f, 0xFF9FB0D8.toInt()))
            upload(16, rightHead)
        }
        Native.epMeta(visSeasons.size, season - sFirst)

        val first = (sel - 2).coerceIn(0, maxOf(list.size - 3, 0))
        val visible = list.drop(first).take(4)
        visible.forEachIndexed { i, v ->
            val key = v.season to v.episode
            val p = progressMap[key]
            val isWatched = watched.contains(key) || p?.isCompleted() == true
            val frac = p?.let { (it.progressPercent?.div(100f) ?: if (it.duration > 0L) it.position.toFloat() / it.duration else 0f).coerceIn(0f, 1f) } ?: 0f
            val art = image(v.thumbnail ?: backdrop, 368, 200)
            val sig = "${v.id}|${art != null}|$isWatched|$frac"
            if (shownEp[i] == sig) return@forEachIndexed
            shownEp[i] = sig

            val thumb = Bitmap.createBitmap(368, 200, Bitmap.Config.ARGB_8888)
            val t = Canvas(thumb)
            if (art != null) t.drawBitmap(art, 0f, 0f, null) else t.drawColor(0xFF141B36.toInt())
            t.drawRoundRect(RectF(12f, 12f, 60f, 56f), 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xBA060A18.toInt() })
            t.drawText((v.episode ?: 0).toString(), 36f, 44f, paint(25f, bold = true).apply { textAlign = Paint.Align.CENTER })
            if (isWatched) {
                t.drawCircle(336f, 34f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4ADE80.toInt() })
                val ck = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF06150C.toInt(); style = Paint.Style.STROKE; strokeWidth = 4.5f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
                val path = Path().apply { moveTo(327f, 34f); lineTo(333f, 40f); lineTo(345f, 28f) }
                t.drawPath(path, ck)
            } else if (frac > 0.02f) {
                t.drawRoundRect(RectF(14f, 184f, 354f, 190f), 3f, 3f, Paint().apply { color = 0x44FFFFFF })
                t.drawRoundRect(RectF(14f, 184f, 14f + 340f * frac, 190f), 3f, 3f, Paint().apply { color = 0xFFFFFFFF.toInt() })
            }
            upload(2 + i, thumb)

            val text = Bitmap.createBitmap(700, 188, Bitmap.Config.ARGB_8888)
            val x = Canvas(text)
            val epTitle = "${v.episode ?: 0}. ${v.title.cleanHtml()}"
            x.drawText(TextUtils.ellipsize(epTitle, paint(32f, bold = true), 680f, TextUtils.TruncateAt.END).toString(), 0f, 42f, paint(32f, bold = true))
            x.drawText(v.released.orEmpty().take(10), 0f, 84f, paint(24f, 0xFF9FB0D8.toInt()))
            upload(6 + i, text)
        }
        Native.page(100 + visible.size, sel - first); requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); textures.fill(0); lastHeadSig = ""; lastBgUrl = null; shownEp.fill(null) }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw(); requestRender() }
    override fun onDrawFrame(gl: GL10?) { last = step30(last, renderTick) }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) sel--
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < episodes().lastIndex) sel++
            KeyEvent.KEYCODE_DPAD_LEFT -> if (season > 0) { season--; sel = 0; shownEp.fill(null) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (season < seasons.lastIndex) { season++; sel = 0; shownEp.fill(null) }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount == 0) { pressed = true; held = false }
                else if (pressed && !held) { held = true; episodes().getOrNull(sel)?.let(toggleWatched) }
                return true
            }
            else -> return super.onKeyDown(code, event)
        }
        queueEvent { draw() }; return true
    }

    override fun onKeyUp(code: Int, event: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (!pressed) return true
            pressed = false
            if (!held) episodes().getOrNull(sel)?.let(play)
            return true
        }
        return super.onKeyUp(code, event)
    }
}

@Composable
fun RustEpisodes(
    name: String, meta: String, backdrop: String?, videos: List<Video>,
    watchedEpisodes: Set<Pair<Int, Int>> = emptySet(),
    episodeProgressMap: Map<Pair<Int, Int>, WatchProgress> = emptyMap(),
    onPlay: (Video) -> Unit, onToggleWatched: (Video) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = remember { EpisodesView(context) }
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
        factory = { view.apply { if (visibility != View.VISIBLE) { visibility = View.VISIBLE; onResume(); onReenter() }; post { requestFocus() } } },
        update = { it.name = name; it.meta = meta; it.backdrop = backdrop; it.play = onPlay; it.toggleWatched = onToggleWatched; it.submit(videos, watchedEpisodes, episodeProgressMap) },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}
