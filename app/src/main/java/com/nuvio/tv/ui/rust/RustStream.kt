package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*
import android.opengl.*
import android.text.*
import android.text.format.Formatter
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
import com.nuvio.tv.core.party.PartySource
import com.nuvio.tv.core.party.matches
import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.core.streams.StreamBadgeSettings
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.screens.stream.SharedStream
import com.nuvio.tv.ui.screens.stream.StreamScreenUiState
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private class StreamEntry(val stream: Stream, val header: String?, val partyLabel: String?, val isShared: Boolean)

private class StreamView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    var badgeSettings = StreamBadgeSettings()
    var onSelectAddon: (String?) -> Unit = {}
    var onRefresh: () -> Unit = {}
    var onRetry: () -> Unit = {}
    var onStreamClick: (Stream, Boolean) -> Unit = { _, _ -> }
    var onExpand: () -> Unit = {}

    private var title = ""
    private var subtitleLine = ""
    private var metaLine = ""
    private var resumeText: String? = null
    private var isLoading = true
    private var errorMsg: String? = null
    private var chips: List<Pair<String?, SourceChipStatus?>> = emptyList()
    private var selectedFilter: String? = null
    private var entries: List<StreamEntry> = emptyList()
    private var area = 1
    private var chipFoc = 1
    private var sel = 0
    private var last = 0L
    private var leftSig = ""
    private var chipSig = ""
    private var lastStatusSig = ""
    private var bgBmp: Bitmap? = null
    private var logoBmp: Bitmap? = null
    private val textures = IntArray(26)
    private val shownCards = arrayOfNulls<String>(5)
    private val shownHeaders = arrayOfNulls<String>(5)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val imgCache = HashMap<String, Bitmap>()
    private val loading = HashSet<String>()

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

    fun onReenter() {
        queueEvent {
            leftSig = ""; chipSig = ""; lastStatusSig = ""
            shownCards.fill(null); shownHeaders.fill(null)
            bgBmp?.let { upload(0, it, false) }
            draw()
        }
    }

    fun submit(
        uiState: StreamScreenUiState, res: String?, bSettings: StreamBadgeSettings,
        shared: SharedStream?, partySource: PartySource?
    ) {
        val partyLbl = context.getString(R.string.party_source)
        val list = buildList {
            if (shared != null) {
                add(StreamEntry(shared.stream, context.getString(R.string.party_shared_by, shared.hostName), partyLbl, true))
            }
            var prevGroup: String? = null
            uiState.filteredStreams.forEach { st ->
                val grp = st.addonGroupName
                val hdr = if (grp != prevGroup) grp else null
                prevGroup = grp
                add(StreamEntry(st, hdr, partyLbl.takeIf { partySource?.matches(st) == true }, false))
            }
        }
        val orderedNames = buildList {
            addAll(uiState.availableAddons)
            uiState.sourceChips.forEach { if (it.name !in this) add(it.name) }
        }
        val statusByName = uiState.sourceChips.associate { it.name to it.status }
        val newChips = buildList<Pair<String?, SourceChipStatus?>> {
            add("__refresh__" to null)
            add(null to null)
            orderedNames.forEach { n -> add(n to statusByName[n]) }
        }

        val sub = if (uiState.isEpisode && uiState.season != null && uiState.episode != null) {
            val sLabel = context.getString(R.string.stream_episode_label, uiState.season, uiState.episode)
            val epN = uiState.episodeName?.localizeEpisodeTitle(context).orEmpty()
            if (epN.isNotBlank()) "$sLabel · $epN" else sLabel
        } else {
            listOfNotNull(uiState.genres, uiState.year).joinToString(" • ")
        }
        val rt = uiState.runtime?.let { m -> if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m" }.orEmpty()
        val mLine = if (uiState.isEpisode) rt else ""

        val listChanged = list.size != entries.size ||
            list.mapIndexed { idx, e -> "${e.stream.stableKey(idx)}|${e.stream.badges.size}" } !=
            entries.mapIndexed { idx, e -> "${e.stream.stableKey(idx)}|${e.stream.badges.size}" } ||
            uiState.selectedAddonFilter != selectedFilter

        title = uiState.title; subtitleLine = sub; metaLine = mLine; resumeText = res
        isLoading = uiState.isLoading; errorMsg = uiState.error; badgeSettings = bSettings
        entries = list; selectedFilter = uiState.selectedAddonFilter; chips = newChips

        val bUrl = uiState.backdrop ?: uiState.poster
        val lUrl = uiState.logo
        val nLeftSig = "${uiState.title}|$lUrl|$bUrl|$sub|$mLine|$res"
        if (nLeftSig != leftSig) {
            leftSig = ""; logoBmp = null; bgBmp = null
            bUrl?.let { fetchImg(it, 960, 540) { b -> bgBmp = b; queueEvent { upload(0, b, false) } } }
            lUrl?.let { fetchImg(it, 460, 150) { b -> logoBmp = b; queueEvent { leftSig = ""; draw() } } }
        }

        if (listChanged) {
            sel = sel.coerceIn(0, maxOf(entries.lastIndex, 0))
            shownCards.fill(null); shownHeaders.fill(null)
            if (entries.isEmpty()) area = 0 else if (area == 0 && uiState.selectedAddonFilter == selectedFilter) area = 1
        }
        chipFoc = chips.indexOfFirst { it.first == selectedFilter }.takeIf { it >= 0 } ?: 1
        queueEvent { draw() }
    }

    private fun fetchImg(url: String, w: Int, h: Int, done: (Bitmap) -> Unit) {
        val k = "$url@$w"
        imgCache[k]?.let { done(it); return }
        if (!loading.add(k)) return
        scope.launch(Dispatchers.IO) {
            val q = ImageRequest.Builder(context).data(url).size(w, h).allowHardware(false).build()
            val src = (SingletonImageLoader.get(context).execute(q) as? SuccessResult)?.image?.toBitmap() ?: return@launch
            queueEvent { loading.remove(k); imgCache[k] = src; done(src) }
        }
    }

    private fun smallIcon(url: String?, w: Int, h: Int): Bitmap? {
        if (url.isNullOrBlank()) return null
        val k = "$url@$w"
        imgCache[k]?.let { return it }
        if (loading.add(k)) scope.launch(Dispatchers.IO) {
            val q = ImageRequest.Builder(context).data(url).size(w, h).allowHardware(false).build()
            val src = (SingletonImageLoader.get(context).execute(q) as? SuccessResult)?.image?.toBitmap() ?: return@launch
            queueEvent { loading.remove(k); imgCache[k] = src; shownCards.fill(null); draw() }
        }
        return null
    }

    private fun upload(slot: Int, b: Bitmap, recycle: Boolean = true) {
        if (textures[slot] != 0) GLES20.glDeleteTextures(1, textures, slot)
        GLES20.glGenTextures(1, textures, slot); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[slot])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        if (recycle) b.recycle()
        Native.pageTex(slot, textures[slot])
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; textSize = size
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun parseColorOr(hex: String, fallback: Int): Int =
        if (hex.isBlank()) fallback else runCatching { Color.parseColor(if (hex.startsWith("#")) hex else "#$hex") }.getOrDefault(fallback)

    private fun drawLeft() {
        val sig = "$title|$subtitleLine|$metaLine|$resumeText|${logoBmp != null}"
        if (sig == leftSig) return
        leftSig = sig
        val out = Bitmap.createBitmap(640, 620, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        var y = 20f
        val logo = logoBmp
        if (logo != null) {
            val s = minOf(460f / logo.width, 150f / logo.height)
            c.drawBitmap(logo, null, RectF(0f, y, logo.width * s, y + logo.height * s), Paint(Paint.FILTER_BITMAP_FLAG))
            y += logo.height * s + 28f
        } else {
            val sl = StaticLayout.Builder.obtain(title, 0, title.length, paint(46f, bold = true), 610).setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build()
            c.save(); c.translate(0f, y); sl.draw(c); c.restore()
            y += sl.height + 20f
        }
        if (subtitleLine.isNotBlank()) {
            val sl = StaticLayout.Builder.obtain(subtitleLine, 0, subtitleLine.length, paint(27f, 0xFFE8EEFF.toInt(), true), 610).setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build()
            c.save(); c.translate(0f, y); sl.draw(c); c.restore()
            y += sl.height + 14f
        }
        if (metaLine.isNotBlank()) {
            c.drawText(metaLine, 0f, y + 24f, paint(24f, 0xFFB0BCD8.toInt()))
            y += 42f
        }
        resumeText?.let { res ->
            val rp = paint(22f, Color.WHITE, true)
            val rw = (rp.measureText(res) + 38f).coerceAtMost(600f)
            val box = RectF(0f, y + 8f, rw, y + 52f)
            c.drawRoundRect(box, 22f, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF })
            c.drawRoundRect(box, 22f, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF; style = Paint.Style.STROKE; strokeWidth = 2f })
            c.drawText(TextUtils.ellipsize(res, rp, rw - 24f, TextUtils.TruncateAt.END).toString(), 19f, box.bottom - 13f, rp)
        }
        upload(1, out)
    }

    private fun drawBadges(c: Canvas, stream: Stream, x0: Float, y0: Float, maxW: Float) {
        var x = x0; val h = 28f
        val lbls = stream.badges.filter { it.imageURL.isBlank() && it.name.isNotBlank() && it.tagStyle == StreamBadge.STYLE_LABEL }
        val imgs = stream.badges.filter { it.imageURL.isNotBlank() }
        lbls.forEach { b ->
            val bp = paint(17f, parseColorOr(b.textColor, Color.WHITE), true)
            val bw = bp.measureText(b.name) + 18f
            if (x + bw > maxW) return
            val rect = RectF(x, y0, x + bw, y0 + h)
            c.drawRoundRect(rect, 7f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = parseColorOr(b.tagColor, 0xFF0A0C0C.toInt()) })
            if (b.borderColor.isNotBlank()) c.drawRoundRect(rect, 7f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = parseColorOr(b.borderColor, 0); style = Paint.Style.STROKE; strokeWidth = 1.5f })
            c.drawText(b.name, rect.left + 9f, rect.bottom - 7f, bp)
            x += bw + 7f
        }
        imgs.forEach { b ->
            val bmp = smallIcon(b.imageURL, 110, 40)
            if (bmp != null) {
                val iw = (bmp.width * (h / bmp.height.coerceAtLeast(1))).coerceIn(22f, 80f)
                if (x + iw > maxW) return
                val rect = RectF(x, y0, x + iw, y0 + h)
                if (b.tagColor.isNotBlank()) c.drawRoundRect(rect, 7f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = parseColorOr(b.tagColor, 0) })
                c.drawBitmap(bmp, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
                x += iw + 7f
            } else {
                val bp = paint(16f, Color.WHITE, true); val bw = bp.measureText(b.name) + 16f
                if (x + bw > maxW) return
                c.drawRoundRect(RectF(x, y0, x + bw, y0 + h), 7f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A2240.toInt() })
                c.drawText(b.name, x + 8f, y0 + 20f, bp); x += bw + 7f
            }
        }
        if (badgeSettings.showFileSizeBadges) {
            stream.behaviorHints?.videoSize?.takeIf { it > 0L }?.let { sz ->
                val txt = Formatter.formatShortFileSize(context, sz)
                val bp = paint(17f, Color.WHITE, true); val bw = bp.measureText(txt) + 18f
                if (x + bw <= maxW) {
                    c.drawRoundRect(RectF(x, y0, x + bw, y0 + h), 7f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0A0C0C.toInt() })
                    c.drawText(txt, x + 9f, y0 + 21f, bp)
                }
            }
        }
    }

    private fun draw() {
        drawLeft()
        val firstChip = maxOf(chipFoc - 4, 0)
        val visChips = chips.drop(firstChip).take(8)
        val cSig = visChips.joinToString { "${it.first}:${it.second}" } + "|$selectedFilter"
        if (cSig != chipSig) {
            chipSig = cSig
            var cx = 0f; val cp = paint(21f, Color.WHITE, true)
            visChips.forEachIndexed { i, (key, status) ->
                val label = when (key) { "__refresh__" -> "↻"; null -> context.getString(R.string.library_type_all); else -> key }
                val cw = if (key == "__refresh__") 54f else (cp.measureText(label) + (if (status != null) 46f else 34f)).coerceIn(80f, 230f)
                val b = Bitmap.createBitmap(cw.toInt(), 52, Bitmap.Config.ARGB_8888)
                Canvas(b).drawText(TextUtils.ellipsize(label, cp, cw - 20f, TextUtils.TruncateAt.END).toString(), 15f, 34f, cp)
                upload(2 + i, b)
                val stInt = when (status) { SourceChipStatus.SUCCESS -> 1; SourceChipStatus.LOADING -> 2; SourceChipStatus.ERROR -> 3; null -> 0 }
                Native.chipSlot(i, cx, cw, stInt)
                cx += cw + 12f
            }
        }
        val actIdx = chips.indexOfFirst { it.first == selectedFilter }.let { if (it >= firstChip) it - firstChip else 99 }
        Native.streamMeta(area, visChips.size, (chipFoc - firstChip).coerceIn(0, 7), actIdx)

        if (entries.isEmpty()) {
            val msg = when {
                isLoading -> context.getString(R.string.stream_finding_source)
                errorMsg != null -> errorMsg!!
                else -> context.getString(R.string.stream_no_streams)
            }
            if (lastStatusSig != msg) {
                lastStatusSig = msg
                val sb = Bitmap.createBitmap(820, 120, Bitmap.Config.ARGB_8888)
                val sc = Canvas(sb)
                sc.drawText(TextUtils.ellipsize(msg, paint(30f), 800f, TextUtils.TruncateAt.END).toString(), 410f, 70f, paint(30f).apply { textAlign = Paint.Align.CENTER })
                upload(23, sb)
            }
            Native.page(500, 0)
            return
        }

        val first = (sel - 2).coerceIn(0, maxOf(entries.size - 4, 0))
        val visible = entries.drop(first).take(5)
        val unknown = context.getString(R.string.stream_unknown)
        visible.forEachIndexed { i, entry ->
            val hSig = entry.header.orEmpty()
            if (shownHeaders[i] != hSig) {
                shownHeaders[i] = hSig
                if (hSig.isNotEmpty()) {
                    val hb = Bitmap.createBitmap(500, 26, Bitmap.Config.ARGB_8888)
                    Canvas(hb).drawText(hSig, 0f, 20f, paint(19f, 0xFF9FB0D8.toInt(), true))
                    upload(18 + i, hb)
                } else Native.pageTex(18 + i, 0)
            }

            val st = entry.stream
            val aLogo = if (badgeSettings.showAddonLogo) smallIcon(st.addonLogo, 56, 56) else null
            val cSig = "${st.stableKey(first + i)}|${st.badges.size}|${aLogo != null}|${entry.partyLabel}"
            if (shownCards[i] == cSig) return@forEachIndexed
            shownCards[i] = cSig

            val card = Bitmap.createBitmap(1044, 148, Bitmap.Config.ARGB_8888)
            val cc = Canvas(card)
            val rightReserved = if (badgeSettings.showAddonLogo) 168f else 28f
            val maxW = 1044f - rightReserved
            var y = 16f
            val hasBadges = st.badges.isNotEmpty() || (badgeSettings.showFileSizeBadges && st.behaviorHints?.videoSize != null)
            if (hasBadges && badgeSettings.badgePlacement == StreamBadgePlacement.TOP) {
                drawBadges(cc, st, 24f, y, maxW)
                y += 36f
            }
            val titleTxt = st.getDisplayNameOrNull() ?: unknown
            cc.drawText(TextUtils.ellipsize(titleTxt, paint(24f, bold = true), maxW - 30f, TextUtils.TruncateAt.END).toString(), 24f, y + 24f, paint(24f, bold = true))
            y += 34f
            val desc = st.getDisplayDescription().orEmpty().replace('\n', ' ')
            if (desc.isNotBlank() && desc != titleTxt) {
                cc.drawText(TextUtils.ellipsize(desc, paint(19f, 0xFFBAC5E2.toInt()), maxW - 30f, TextUtils.TruncateAt.END).toString(), 24f, y + 18f, paint(19f, 0xFFBAC5E2.toInt()))
                y += 28f
            }
            if (hasBadges && badgeSettings.badgePlacement == StreamBadgePlacement.BOTTOM) {
                drawBadges(cc, st, 24f, y + 4f, maxW)
            }
            if (badgeSettings.showAddonLogo) {
                val ax = 1044f - 84f
                aLogo?.let { lg ->
                    val s = minOf(48f / lg.width, 48f / lg.height)
                    val lw = lg.width * s; val lh = lg.height * s
                    cc.drawBitmap(lg, null, RectF(ax - lw / 2, 56f - lh / 2, ax + lw / 2, 56f + lh / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                }
                val ap = paint(17f, 0xFF9FB0D8.toInt()).apply { textAlign = Paint.Align.CENTER }
                cc.drawText(TextUtils.ellipsize(st.addonName, ap, 140f, TextUtils.TruncateAt.END).toString(), ax, 114f, ap)
            }
            entry.partyLabel?.let { pl ->
                val pp = paint(17f, 0xFF4ADE80.toInt(), true).apply { textAlign = Paint.Align.RIGHT }
                cc.drawText(pl, 1020f, 134f, pp)
            }
            upload(12 + i, card)
        }
        Native.page(500 + visible.size, sel - first)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); textures.fill(0); leftSig = ""; chipSig = ""; lastStatusSig = ""; shownCards.fill(null); shownHeaders.fill(null) }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); bgBmp?.let { upload(0, it, false) }; draw() }
    override fun onDrawFrame(gl: GL10?) { val now = System.nanoTime(); Native.frame(((now - last) / 1e9f).coerceIn(0f, .05f)); last = now }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (area == 1 && sel > 0) { sel--; queueEvent { draw() } }
                else if (area == 1) { area = 0; queueEvent { draw() } }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (area == 0 && entries.isNotEmpty()) { area = 1; queueEvent { draw() } }
                else if (area == 1 && sel < entries.lastIndex) {
                    sel++
                    if (sel >= entries.size - 15) onExpand()
                    queueEvent { draw() }
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (area == 0) { if (chipFoc > 0) chipFoc--; queueEvent { draw() } }
                else {
                    val idx = chips.indexOfFirst { it.first == selectedFilter }.takeIf { it >= 1 } ?: 1
                    if (idx > 1) onSelectAddon(chips[idx - 1].first)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (area == 0) { if (chipFoc < chips.lastIndex) chipFoc++; queueEvent { draw() } }
                else {
                    val idx = chips.indexOfFirst { it.first == selectedFilter }.takeIf { it >= 1 } ?: 1
                    if (idx < chips.lastIndex) onSelectAddon(chips[idx + 1].first)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount > 0) return true
                if (area == 0) {
                    val key = chips.getOrNull(chipFoc)?.first
                    if (key == "__refresh__") onRefresh() else onSelectAddon(key)
                } else if (entries.isEmpty() && errorMsg != null) {
                    onRetry()
                } else {
                    entries.getOrNull(sel)?.let { onStreamClick(it.stream, it.isShared) }
                }
                return true
            }
            else -> return super.onKeyDown(code, event)
        }
    }
}

@Composable
internal fun RustStream(
    uiState: StreamScreenUiState,
    resumeText: String?,
    streamBadgeSettings: StreamBadgeSettings,
    sharedStream: SharedStream?,
    partySource: PartySource?,
    onAddonFilterSelected: (String?) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onExpandStreams: () -> Unit,
    onStreamClick: (Stream, Boolean) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = remember { StreamView(context) }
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
        update = {
            it.onSelectAddon = onAddonFilterSelected
            it.onRefresh = onRefresh
            it.onRetry = onRetry
            it.onExpand = onExpandStreams
            it.onStreamClick = onStreamClick
            it.submit(uiState, resumeText, streamBadgeSettings, sharedStream, partySource)
        },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}
