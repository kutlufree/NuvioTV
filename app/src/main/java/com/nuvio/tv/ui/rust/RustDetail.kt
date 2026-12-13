package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*
import android.opengl.*
import android.text.*
import android.view.KeyEvent
import android.view.View
import androidx.activity.compose.BackHandler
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
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.util.localizedGenreLabel
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private class DetailData(
    val id: String, val title: String, val backdrop: String?, val logo: String?,
    val rating: Float?, val year: String?, val genres: String?, val ageRating: String?,
    val runtime: String?, val desc: String, val castLine: String,
    val items: List<Triple<String, () -> Unit, (() -> Unit)?>>
)

private class DetailView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var data: DetailData? = null
    private var sig = ""
    private var mediaSig = ""
    private var sel = 0
    private var pressed = false
    private var held = false
    private var bgBmp: Bitmap? = null
    private var logoBmp: Bitmap? = null
    private val textures = IntArray(12)
    private var last = 0L
    private val renderTick = Runnable { requestRender() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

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

    fun onReenter() { requestRender(); queueEvent { bgBmp?.let { upload(0, it, false) }; draw() } }

    fun submit(next: DetailData) {
        val nextMediaSig = "${next.id}|${next.backdrop}|${next.logo}"
        val nextSig = "$nextMediaSig|${next.items.joinToString { it.first }}|${next.desc}|${next.castLine}"
        data = next
        if (nextSig == sig) return
        sig = nextSig
        sel = sel.coerceIn(0, maxOf(next.items.lastIndex, 0))
        val mediaChanged = nextMediaSig != mediaSig
        if (mediaChanged) {
            mediaSig = nextMediaSig
            logoBmp = null; bgBmp = null
        }
        queueEvent { draw() }
        if (!mediaChanged) return

        next.logo?.let { url ->
            scope.launch(Dispatchers.IO) {
                val art = RustBitmapCache.fetch(context, url, 520, 180) ?: return@launch
                queueEvent { if (nextMediaSig == mediaSig) { logoBmp = art; draw() } }
            }
        }
        next.backdrop?.let { url ->
            scope.launch(Dispatchers.IO) {
                val src = RustBitmapCache.fetch(context, url, 1600, 1080) ?: return@launch
                val out = Bitmap.createBitmap(1600, 1080, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                val s = maxOf(1600f / src.width, 1080f / src.height)
                val dw = src.width * s; val dh = src.height * s
                c.drawBitmap(src, null, RectF((1600 - dw) / 2, (1080 - dh) / 2, (1600 + dw) / 2, (1080 + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                fadeEdgesAlpha(out, 0.38f, 0.0f)
                queueEvent { if (nextMediaSig == mediaSig) { bgBmp = out; upload(0, out, false) } }
            }
        }
    }

    private fun upload(slot: Int, b: Bitmap, recycle: Boolean = true) {
        if (textures[slot] != 0) GLES20.glDeleteTextures(1, textures, slot)
        GLES20.glGenTextures(1, textures, slot); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[slot])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        if (recycle) b.recycle()
        Native.pageTex(slot, textures[slot]); requestRender()
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; textSize = size
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
        setShadowLayer(5f, 0f, 2f, 0x96000000.toInt())
    }

    private fun drawThumb(c: Canvas, x: Float, y: Float, size: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4ADE80.toInt(); style = Paint.Style.FILL }
        c.drawRoundRect(RectF(x, y - size * 0.55f, x + size * 0.25f, y), 2f, 2f, p)
        val path = Path().apply {
            moveTo(x + size * 0.3f, y - size * 0.5f); lineTo(x + size * 0.52f, y - size * 0.92f)
            quadTo(x + size * 0.68f, y - size * 0.92f, x + size * 0.62f, y - size * 0.58f)
            lineTo(x + size * 0.92f, y - size * 0.58f); quadTo(x + size, y - size * 0.58f, x + size * 0.9f, y)
            lineTo(x + size * 0.3f, y); close()
        }
        c.drawPath(path, p)
    }

    private fun draw() {
        val d = data ?: return
        val info = Bitmap.createBitmap(860, 460, Bitmap.Config.ARGB_8888)
        val c = Canvas(info)
        val art = logoBmp
        if (art != null) {
            val s = minOf(480f / art.width, 165f / art.height)
            c.drawBitmap(art, null, RectF(0f, 170f - art.height * s, art.width * s, 170f), Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            c.drawText(TextUtils.ellipsize(d.title.cleanHtml(), paint(52f, bold = true), 840f, TextUtils.TruncateAt.END).toString(), 0f, 150f, paint(52f, bold = true))
        }

        var x = 0f; val my = 218f
        d.rating?.let {
            drawThumb(c, x, my - 2f, 22f); x += 28f
            val rt = "${(it * 10).toInt()}%"; val rp = paint(26f, 0xFF4ADE80.toInt(), true)
            c.drawText(rt, x, my, rp); x += rp.measureText(rt) + 22f
        }
        val metaItems = listOfNotNull(d.year, d.genres).joinToString("   ")
        if (metaItems.isNotBlank()) { val mp = paint(25f); c.drawText(metaItems, x, my, mp); x += mp.measureText(metaItems) + 20f }
        d.ageRating?.takeIf { it.isNotBlank() }?.let { ar ->
            val ap = paint(20f, 0xFFE8EEFF.toInt(), true).apply { clearShadowLayer() }
            val aw = ap.measureText(ar) + 20f; val box = RectF(x, my - 24f, x + aw, my + 6f)
            c.drawRoundRect(box, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22FFFFFF })
            c.drawRoundRect(box, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88FFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f })
            c.drawText(ar, box.left + 10f, my - 2f, ap); x += aw + 18f
        }
        d.runtime?.takeIf { it.isNotBlank() }?.let { rt -> c.drawText(rt, x, my, paint(25f, 0xFFC8D2EE.toInt())) }

        if (d.desc.isNotBlank()) {
            c.save(); c.translate(0f, 248f)
            val cd = d.desc.cleanHtml(); StaticLayout.Builder.obtain(cd, 0, cd.length, paint(24f, 0xFFE4E8F5.toInt()), 830)
                .setMaxLines(4).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(5f, 1f).build().draw(c)
            c.restore()
        }
        if (d.castLine.isNotBlank()) {
            c.drawText(TextUtils.ellipsize(d.castLine.cleanHtml(), paint(23f, 0xFFAEB8D6.toInt()), 830f, TextUtils.TruncateAt.END).toString(), 0f, 434f, paint(23f, 0xFFAEB8D6.toInt()))
        }
        upload(1, info)

        d.items.take(8).forEachIndexed { i, item ->
            val b = Bitmap.createBitmap(550, 60, Bitmap.Config.ARGB_8888)
            Canvas(b).drawText(TextUtils.ellipsize(item.first, paint(28f, bold = true), 520f, TextUtils.TruncateAt.END).toString(), 22f, 41f, paint(28f, bold = true).apply { clearShadowLayer() })
            upload(2 + i, b)
        }
        Native.page(400 + d.items.size.coerceAtMost(8), sel); requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); textures.fill(0) }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); bgBmp?.let { upload(0, it, false) }; draw(); requestRender() }
    override fun onDrawFrame(gl: GL10?) { last = step30(last, renderTick) }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val d = data ?: return super.onKeyDown(code, event)
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) { sel--; Native.page(400 + d.items.size.coerceAtMost(8), sel); requestRender() }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < d.items.lastIndex.coerceAtMost(7)) { sel++; Native.page(400 + d.items.size.coerceAtMost(8), sel); requestRender() }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount == 0) { pressed = true; held = false }
                else if (pressed && !held) { held = true; d.items.getOrNull(sel)?.third?.invoke() }
                return true
            }
            else -> return super.onKeyDown(code, event)
        }
        return true
    }

    override fun onKeyUp(code: Int, event: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (!pressed) return true
            pressed = false
            if (!held) data?.items?.getOrNull(sel)?.second?.invoke()
            return true
        }
        return super.onKeyUp(code, event)
    }
}

@Composable
internal fun RustDetail(
    meta: Meta, isInLibrary: Boolean, isMovieWatched: Boolean, playLabel: String, hasTrailer: Boolean,
    episodes: List<Video>, watchedEpisodes: Set<Pair<Int, Int>>, episodeProgressMap: Map<Pair<Int, Int>, WatchProgress>,
    moreLikeThis: List<MetaPreview>, onPlay: () -> Unit, onPlayEpisode: (Video) -> Unit,
    onToggleEpisodeWatched: (Video) -> Unit, onTrailer: () -> Unit, onToggleLibrary: () -> Unit,
    onLibraryLongPress: () -> Unit, onToggleMovieWatched: () -> Unit, onOpenSimilarItem: (String, String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var subScreen by remember(meta.id) { mutableStateOf(0) }
    BackHandler(enabled = subScreen != 0) { subScreen = 0 }

    val ratingStr = meta.imdbRating?.let { "${(it * 10).toInt()}%" }
    val genresTxt = meta.genres.take(2).joinToString("  ") { localizedGenreLabel(context, it) }.ifBlank { null }
    val yearStr = meta.releaseInfo?.trim()?.takeIf { it.isNotBlank() }

    if (subScreen == 1 && episodes.isNotEmpty()) {
        RustEpisodes(
            name = meta.name, meta = listOfNotNull(ratingStr, yearStr).joinToString("  ·  "),
            backdrop = meta.backdropUrl ?: meta.poster, videos = episodes,
            watchedEpisodes = watchedEpisodes, episodeProgressMap = episodeProgressMap,
            onPlay = onPlayEpisode, onToggleWatched = onToggleEpisodeWatched
        )
        return
    }
    if (subScreen == 2 && moreLikeThis.isNotEmpty()) {
        val gridItems = moreLikeThis.map { m ->
            val gTxt = m.genres.firstOrNull()?.let { localizedGenreLabel(context, it) }
            Item(m.id, m.name, m.poster, m.backdropUrl ?: m.poster, m.description.orEmpty(),
                { onOpenSimilarItem(m.id, m.apiType) }, null, emptyList(),
                m.logo, m.imdbRating, listOfNotNull(m.releaseInfo, gTxt).joinToString("  ·  "))
        }
        RustGrid("${meta.name} · ${context.getString(R.string.detail_tab_more_like_this)}", gridItems)
        return
    }

    val castTxt = if (meta.cast.isNotEmpty()) "${context.getString(R.string.detail_tab_cast)}: ${meta.cast.take(3).joinToString(", ")}" else ""
    val menu = buildList<Triple<String, () -> Unit, (() -> Unit)?>> {
        add(Triple("▶   $playLabel", onPlay, null))
        if (hasTrailer) add(Triple("▷   ${context.getString(R.string.hero_play_trailer)}", onTrailer, null))
        if (episodes.isNotEmpty()) add(Triple("▤   ${context.getString(R.string.episodes_episode)}", { subScreen = 1 }, null))
        val libLabel = context.getString(if (isInLibrary) R.string.hero_remove_from_library else R.string.hero_add_to_library)
        add(Triple((if (isInLibrary) "✓   " else "+   ") + libLabel, onToggleLibrary, onLibraryLongPress))
        if (episodes.isEmpty()) {
            val wLabel = context.getString(if (isMovieWatched) R.string.hero_mark_unwatched else R.string.hero_mark_watched)
            add(Triple((if (isMovieWatched) "✓   " else "○   ") + wLabel, onToggleMovieWatched, null))
        }
        if (moreLikeThis.isNotEmpty()) add(Triple("⊞   ${context.getString(R.string.detail_tab_more_like_this)}", { subScreen = 2 }, null))
    }

    val data = DetailData(meta.id, meta.name, meta.backdropUrl ?: meta.poster, meta.logo,
        meta.imdbRating, yearStr, genresTxt, meta.ageRating, meta.runtime, meta.description.orEmpty(), castTxt, menu)
    val view = remember(meta.id) { DetailView(context) }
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
        update = { it.submit(data) },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}
