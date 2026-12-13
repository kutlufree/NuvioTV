package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*
import android.opengl.*
import android.text.*
import android.view.KeyEvent
import android.view.View
import androidx.activity.compose.BackHandler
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
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import com.nuvio.tv.ui.util.localizedGenreLabel
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal class Item(
    val key: String, val title: String, val poster: String?, val wide: String?, val desc: String,
    val open: () -> Unit, val hold: (() -> Unit)?, val menu: List<Pair<String, () -> Unit>>,
    val logo: String? = null, val rating: Float? = null, val info: String = "",
    val genre: String? = null, val progress: Float = 0f, val badge: String? = null
)

private class Line(val name: String, val items: List<Item>, val hero: Boolean = false, val chips: Boolean = false)

object Native {
    var homeActive by mutableStateOf(false)
    var nav: (String) -> Unit = {}
    var filter: (String?) -> Unit = {}
    var profileName by mutableStateOf("")
    var profileColorHex by mutableStateOf("#1E88E5")
    var profileAvatarUrl by mutableStateOf<String?>(null)
    var onSwitchProfile: () -> Unit = {}

    @JvmStatic external fun menu(count: Int)
    @JvmStatic external fun page(count: Int, sel: Int)
    @JvmStatic external fun pageTex(slot: Int, id: Int)
    val available = runCatching { System.loadLibrary("nuviorust") }.isSuccess
    @JvmStatic external fun init()
    @JvmStatic external fun resize(w: Int, h: Int)
    @JvmStatic external fun row(row: Int, count: Int)
    @JvmStatic external fun tex(row: Int, col: Int, kind: Int, id: Int)
    @JvmStatic external fun key(dir: Int): Int
    @JvmStatic external fun frame(dt: Float): Int
    @JvmStatic external fun tabSlot(index: Int, cx: Float, cw: Float)
    @JvmStatic external fun tabBars(p1x: Float, p1w: Float, p2x: Float, p2w: Float, detW: Float)
    @JvmStatic external fun filterTab(tab: Int)
    @JvmStatic external fun cardMeta(row: Int, col: Int, progress: Float, hasBadge: Int)
    @JvmStatic external fun epMeta(seasonCount: Int, seasonSel: Int)
    @JvmStatic external fun streamMeta(area: Int, chipCount: Int, chipFocus: Int, chipActive: Int)
    @JvmStatic external fun chipSlot(index: Int, x: Float, w: Float, status: Int)
    @JvmStatic external fun restoreFocus(row: Int, col: Int)
    @JvmStatic external fun playerHud(flags: Int, dcnt: Int, dsel: Int, mcnt: Int, msel: Int, up: Int, dim: Float)
}

private class HomeView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var rows: List<Line> = emptyList()
    private var signature = emptyList<String>()
    private var profileSig = ""
    private var tab = -1
    private var menu: List<Pair<String, () -> Unit>> = emptyList()
    private var menuSel = 0
    private var held = false
    private var pressed = false
    private val fixed = ArrayList<Int>()
    private var avatarTex = 0
    private var detailsTex = 0
    private var row = 0
    private var col = 0
    private var last = 0L
    private val renderTick = Runnable { requestRender() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val pinned = HashMap<String, Pair<Int, IntArray>>()
    private val cache = LinkedHashMap<String, Pair<Int, IntArray>>(96, .75f, true)
    private val pending = HashSet<String>()
    private var lastMove = 0L

    private var gridTitle: String? = null
    private var gridItems: List<Item> = emptyList()
    private var gridSel = 0
    private var gridSig = ""
    private val gridTex = IntArray(15)
    private val gridShown = arrayOfNulls<Any>(15)
    private val gridImg = object : LinkedHashMap<String, Bitmap>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 48
    }
    private val gridLoading = HashSet<String>()
    private var gridLastTitle = ""
    private var gridLastInfo = ""
    private var gridLastBack = ""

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

    fun onReenter() { requestRender();
        queueEvent {
            if (gridTitle != null) drawGrid()
            else if (rows.isNotEmpty()) restoreHomeFromCache()
        }
    }

    fun submit(next: List<Line>, pName: String, pColor: String, pAvatar: String?, activeTab: Int, gTitle: String?, gItems: List<Item>?) {
        Native.filterTab(activeTab)
        val pSig = "$pName|$pColor|${pAvatar.orEmpty()}"
        if (pSig != profileSig) { profileSig = pSig; queueEvent { uploadAvatar(pName, pColor, pAvatar) } }
        val sig = next.map { l -> l.name + l.items.joinToString { it.key + it.progress + it.badge } }
        val homeChanged = sig != signature
        rows = next
        if (homeChanged) {
            val sameStructure = signature.isEmpty() || next.size == signature.size
            signature = sig
            if (sameStructure) {
                row = RustBitmapCache.savedRow.coerceIn(0, maxOf(next.lastIndex, 0))
                val maxCol = next.getOrNull(row)?.items?.lastIndex ?: 0
                col = RustBitmapCache.savedCol.coerceIn(0, maxOf(maxCol, 0))
            } else {
                row = 0; col = 0
                RustBitmapCache.savedRow = 0; RustBitmapCache.savedCol = 0
            }
        }

        if (gTitle != null && gItems != null) {
            val nGridSig = gTitle + gItems.joinToString { it.key }
            val wasGrid = gridTitle != null
            gridTitle = gTitle; gridItems = gItems
            if (!wasGrid || nGridSig != gridSig) {
                gridSig = nGridSig; gridSel = 0
                gridLastTitle = ""; gridLastInfo = ""; gridLastBack = ""; gridShown.fill(null)
            }
            queueEvent { drawGrid() }
        } else {
            val wasGrid = gridTitle != null
            gridTitle = null; gridItems = emptyList(); gridSig = ""
            if (homeChanged) queueEvent { rebuild() }
            else if (wasGrid) queueEvent { restoreHomeFromCache() }
        }
    }

    private fun restoreHomeFromCache() {
        rows.forEachIndexed { i, r ->
            Native.row(i, if (r.hero) -r.items.size else if (r.chips) 1000 + r.items.size else r.items.size)
            r.items.forEachIndexed { j, m ->
                if (m.progress > 0f || m.badge != null) Native.cardMeta(i, j, m.progress, if (m.badge != null) 1 else 0)
            }
        }
        pinned.values.forEach { (id, at) -> Native.tex(at[0], at[1], at[2], id); requestRender() }
        cache.values.forEach { (id, at) -> Native.tex(at[0], at[1], at[2], id); requestRender() }
        if (avatarTex != 0) Native.tex(0, 0, 4, avatarTex); requestRender()
        if (detailsTex != 0) Native.pageTex(17, detailsTex); requestRender()
        Native.restoreFocus(row, col)
        load(row, col)
    }

    private fun uploadAvatar(pName: String, pColor: String, pAvatar: String?) {
        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = runCatching { Color.parseColor(pColor) }.getOrDefault(0xFF1E88E5.toInt())
        c.drawCircle(48f, 48f, 48f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg })
        val ch = pName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "N"
        val tp = paint(42f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER; clearShadowLayer() }
        c.drawText(ch, 48f, 63f, tp)
        if (avatarTex != 0) GLES20.glDeleteTextures(1, intArrayOf(avatarTex), 0)
        avatarTex = texture(0, 0, 4, bmp)
        if (!pAvatar.isNullOrBlank()) {
            scope.launch(Dispatchers.IO) {
                val req = ImageRequest.Builder(context).data(pAvatar).size(96, 96).allowHardware(false).build()
                val src = (SingletonImageLoader.get(context).execute(req) as? SuccessResult)?.image?.toBitmap() ?: return@launch
                val out = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                val oc = Canvas(out)
                val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                oc.drawCircle(48f, 48f, 48f, p)
                p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
                val s = maxOf(96f / src.width, 96f / src.height)
                val dw = src.width * s; val dh = src.height * s
                oc.drawBitmap(src, null, RectF((96 - dw) / 2, (96 - dh) / 2, (96 + dw) / 2, (96 + dh) / 2), p)
                queueEvent {
                    if (avatarTex != 0) GLES20.glDeleteTextures(1, intArrayOf(avatarTex), 0)
                    avatarTex = texture(0, 0, 4, out)
                }
            }
        }
    }

    private fun rebuild() {
        pinned.values.forEach { GLES20.glDeleteTextures(1, intArrayOf(it.first), 0) }
        pinned.clear()
        cache.values.forEach { GLES20.glDeleteTextures(1, intArrayOf(it.first), 0) }
        cache.clear(); pending.clear()
        rows.forEachIndexed { i, r ->
            Native.row(i, if (r.hero) -r.items.size else if (r.chips) 1000 + r.items.size else r.items.size)
            r.items.forEachIndexed { j, m ->
                if (m.progress > 0f || m.badge != null) Native.cardMeta(i, j, m.progress, if (m.badge != null) 1 else 0)
            }
        }
        fixed.forEach { GLES20.glDeleteTextures(1, intArrayOf(it), 0) }
        fixed.clear()
        val tabLabels = listOf(
            context.getString(R.string.nav_home), context.getString(R.string.type_movie),
            context.getString(R.string.type_series), context.getString(R.string.nav_library)
        )
        val tp = paint(24f, Color.WHITE, true).apply { clearShadowLayer() }
        val widths = FloatArray(8)
        widths[0] = 72f; widths[1] = 66f
        tabLabels.forEachIndexed { idx, s -> widths[2 + idx] = (tp.measureText(s) + 46f).coerceAtLeast(88f) }
        widths[6] = 56f; widths[7] = 56f
        val p2w = 136f; val p2x = 1850f - p2w
        val p1w = widths[1] + widths[2] + widths[3] + widths[4] + widths[5] + 24f
        val p1x = p2x - 24f - p1w
        var curX = p1x + 12f
        Native.tabSlot(0, 106f, 72f)
        for (idx in 1..5) { Native.tabSlot(idx, curX + widths[idx] * 0.5f, widths[idx]); curX += widths[idx] }
        Native.tabSlot(6, p2x + 38f, 52f); Native.tabSlot(7, p2x + p2w - 38f, 52f)
        val detailsText = context.getString(R.string.cw_action_go_to_details)
        val detW = (paint(25f, Color.WHITE, true).measureText(detailsText) + 74f).coerceIn(220f, 380f)
        Native.tabBars(p1x, p1w, p2x, p2w, detW)
        fixed += texture(0, 1, 4, iconSearch())
        tabLabels.forEachIndexed { idx, s -> fixed += texture(0, 2 + idx, 4, label(s, widths[2 + idx].toInt().coerceAtLeast(200), 60, 24f)) }
        fixed += texture(0, 6, 4, iconCloud())
        fixed += texture(0, 7, 4, iconGear())
        detailsTex = texture(0, 0, 9, label(detailsText, detW.toInt(), 72, 25f)).also { fixed += it }
        Native.pageTex(17, detailsTex); requestRender()
        Native.restoreFocus(row, col)
        load(row, col)
    }

    private fun iconSearch(): Bitmap {
        val b = Bitmap.createBitmap(200, 60, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3.5f; strokeCap = Paint.Cap.ROUND }
        c.drawCircle(96f, 27f, 10f, p); c.drawLine(104f, 35f, 112f, 43f, p)
        return b
    }

    private fun iconCloud(): Bitmap {
        val b = Bitmap.createBitmap(200, 60, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val path = Path().apply {
            moveTo(91f, 39f); lineTo(111f, 39f)
            cubicTo(116f, 39f, 118f, 35f, 117f, 31f); cubicTo(116f, 28f, 113f, 26f, 110f, 27f)
            cubicTo(109f, 21f, 103f, 18f, 97f, 20f); cubicTo(93f, 21f, 91f, 25f, 91f, 28f)
            cubicTo(86f, 28f, 84f, 32f, 85f, 35f); cubicTo(86f, 38f, 88f, 39f, 91f, 39f)
        }
        c.drawPath(path, p); return b
    }

    private fun iconGear(): Bitmap {
        val b = Bitmap.createBitmap(200, 60, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f }
        c.drawCircle(100f, 30f, 6f, p)
        c.drawCircle(100f, 30f, 12f, Paint(p).apply { pathEffect = DashPathEffect(floatArrayOf(5f, 4.4f), 0f); strokeWidth = 5f })
        return b
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        Native.init(); uploads.clear(); pinned.clear(); cache.clear(); pending.clear(); gridTex.fill(0); gridShown.fill(null)
        avatarTex = 0; detailsTex = 0; profileSig = ""
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        requestRender()
        Native.resize(w, h)
        if (gridTitle != null) drawGrid() else if (rows.isNotEmpty()) rebuild()
        uploadAvatar(Native.profileName, Native.profileColorHex, Native.profileAvatarUrl)
    }

    private val uploads = ArrayDeque<() -> Unit>()

    override fun onDrawFrame(gl: GL10?) {
        uploads.removeFirstOrNull()?.invoke()
        uploads.removeFirstOrNull()?.invoke()
        last = step30(last, renderTick)
        if (uploads.isNotEmpty()) {
            removeCallbacks(renderTick)
            postOnAnimation(renderTick)
        }
    }

    private fun load(focusRow: Int, focusCol: Int) {
        for (i in maxOf(focusRow - 1, 0)..minOf(focusRow + 1, rows.lastIndex)) {
            val r = rows[i]
            if (r.chips) { r.items.forEachIndexed { j, m -> laterPinned("c$j", i, j, 0, null, 1, 1) { label(m.title, 248, 110, 26f) } }; continue }
            val c = if (i == focusRow) focusCol else 0
            if (r.hero) {
                r.items.forEachIndexed { j, m ->
                    laterPinned("h:${m.key}", i, j, 1, m.wide, 760, 350) { it?.let { b -> crop(b, 760, 350).also { art ->
                        val shade = Paint()
                        shade.shader = LinearGradient(0f, 0f, 560f, 0f, 0xE6040818.toInt(), 0x00040818, Shader.TileMode.CLAMP)
                        Canvas(art).drawRect(0f, 0f, 760f, 350f, shade)
                    } } }
                    laterPinned("hi:${m.key}", i, j, 2, m.logo, 400, 130) { heroText(m, it) }
                }
                continue
            }
            laterPinned("t$i", i, 0, 3, null, 1, 1) { text(r.name, "", 800, 46, 30f) }
            for (j in maxOf(c - 1, 0)..minOf(c + 5, r.items.lastIndex)) {
                val m = r.items[j]
                if (m.key.startsWith("more:")) {
                    later("p$i:$j", i, j, 0, null, 1, 1) { seeAllCard(m.title, 240, 376) }
                    if (j in c - 1..c + 1) later("w$i:$j", i, j, 1, null, 1, 1) { seeAllCard(m.title, 640, 360) }
                    continue
                }
                if (m.poster == null) later("p$i:$j", i, j, 0, null, 1, 1) { label(m.title, 240, 376, 24f) }
                else later("p:${m.key}", i, j, 0, m.poster, 200, 314) { it?.let { b -> posterArt(crop(b, 200, 314), m) } }
                if (j in c - 1..c + 1 && (m.wide != null || m.poster != null)) {
                    later("w:${m.key}", i, j, 1, m.wide ?: m.poster, 520, 292) { it?.let { b -> wideArt(crop(b, 520, 292), m) } }
                    later("i$i:$j", i, j, 2, null, 1, 1) { infoText(m) }
                }
            }
        }
    }

    private fun uploadGridSlot(slot: Int, b: Bitmap) {
        if (gridTex[slot] != 0) GLES20.glDeleteTextures(1, gridTex, slot)
        GLES20.glGenTextures(1, gridTex, slot)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, gridTex[slot])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        b.recycle()
        Native.pageTex(slot, gridTex[slot]); requestRender()
    }

    private fun gridImage(url: String?, w: Int, h: Int): Bitmap? {
        if (url == null) return null
        val key = "$url@$w"
        gridImg[key]?.let { return it }
        if (gridLoading.add(key)) scope.launch(Dispatchers.IO) {
            val src = RustBitmapCache.fetch(context, url, w, h) ?: return@launch
            queueEvent { gridLoading.remove(key); gridImg[key] = src; if (gridTitle != null) drawGrid() }
        }
        return null
    }

    private fun drawGrid() {
        val gTitle = gridTitle ?: return
        if (gridLastTitle != gTitle) {
            gridLastTitle = gTitle
            val hdr = Bitmap.createBitmap(700, 70, Bitmap.Config.ARGB_8888)
            Canvas(hdr).drawText("‹   $gTitle", 0f, 52f, paint(44f, bold = true))
            uploadGridSlot(0, hdr)
        }
        val m = gridItems.getOrNull(gridSel)
        if (m == null) { Native.page(200, 0); requestRender(); return }
        val back = gridImage(m.wide ?: m.poster, 780, 540)
        val backSig = "${m.key}|${back != null}"
        if (gridLastBack != backSig) {
            gridLastBack = backSig
            val bgBmp = Bitmap.createBitmap(780, 540, Bitmap.Config.ARGB_8888)
            val c = Canvas(bgBmp)
            if (back != null) {
                val box = RectF(0f, 0f, 780f, 540f)
                val s = maxOf(box.width() / back.width, box.height() / back.height)
                val dw = back.width * s; val dh = back.height * s
                c.drawBitmap(back, null, RectF(box.centerX() - dw / 2, box.centerY() - dh / 2, box.centerX() + dw / 2, box.centerY() + dh / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                fadeEdgesAlpha(bgBmp, 0.45f, 0.45f)
            }
            uploadGridSlot(1, bgBmp)
        }
        val logo = gridImage(m.logo, 460, 160)
        val infoSig = "${m.key}|${logo != null}"
        if (gridLastInfo != infoSig) {
            gridLastInfo = infoSig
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
                drawThumb(c, x, 206f, 20f); x += 25f
                val text = "${(it * 10).toInt()}%"
                val p = paint(26f, 0xFF4ADE80.toInt(), true)
                c.drawText(text, x, 208f, p); x += p.measureText(text) + 20f
            }
            c.drawText(m.info, x, 208f, paint(25f))
            c.translate(0f, 238f)
            val cleanDesc = m.desc.cleanHtml(); StaticLayout.Builder.obtain(cleanDesc, 0, cleanDesc.length, paint(23f, 0xFFE0E0E6.toInt()), 540)
                .setMaxLines(6).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(4f, 1f).build().draw(c)
            uploadGridSlot(14, infoBmp)
        }
        val first = maxOf(gridSel / 4 - 1, 0) * 4
        for (n in 0 until 12) {
            val item = gridItems.getOrNull(first + n)
            val art = item?.let { gridImage(it.poster, 272, 385) }
            val want: Any? = art ?: item?.key
            if (gridShown[2 + n] == want && want != null) continue
            gridShown[2 + n] = want
            val card = Bitmap.createBitmap(272, 385, Bitmap.Config.ARGB_8888)
            if (item != null) {
                val t = Canvas(card); t.drawColor(0xFF101730.toInt())
                if (art != null) {
                    val s = maxOf(272f / art.width, 385f / art.height)
                    val dw = art.width * s; val dh = art.height * s
                    t.drawBitmap(art, null, RectF((272 - dw) / 2, (385 - dh) / 2, (272 + dw) / 2, (385 + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                } else {
                    t.drawText(TextUtils.ellipsize(item.title, paint(24f), 240f, TextUtils.TruncateAt.END).toString(), 16f, 196f, paint(24f))
                }
            }
            uploadGridSlot(2 + n, card)
        }
        Native.page(200 + minOf(maxOf(gridItems.size - first, 0), 12), gridSel - first); requestRender()
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
        setShadowLayer(6f, 0f, 2f, 0xAA000000.toInt())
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

    private fun paragraph(c: Canvas, s: String, w: Int, y: Float, size: Float) {
        val cs = s.cleanHtml(); if (cs.isEmpty()) return
        c.save(); c.translate(0f, y)
        StaticLayout.Builder.obtain(cs, 0, cs.length, paint(size, 0xFFE8E8EE.toInt()), w)
            .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(4f, 1f).build().draw(c)
        c.restore()
    }

    private fun metaLine(c: Canvas, m: Item, y: Float, size: Float) {
        var x = 0f
        m.rating?.let {
            drawThumb(c, x, y - 2f, size * 0.78f); x += size * 0.95f
            val p = paint(size, 0xFF4ADE80.toInt(), true); val s = "${(it * 10).toInt()}%"
            c.drawText(s, x, y, p); x += p.measureText(s) + 18f
        }
        c.drawText(m.info, x, y, paint(size))
    }

    private fun infoText(m: Item): Bitmap {
        val out = Bitmap.createBitmap(900, 165, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); metaLine(c, m, 28f, 26f); paragraph(c, m.desc, 890, 48f, 24f); return out
    }

    private fun heroText(m: Item, logo: Bitmap?): Bitmap {
        val out = Bitmap.createBitmap(780, 400, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        if (logo != null) {
            val s = minOf(460f / logo.width, 150f / logo.height)
            c.drawBitmap(logo, null, RectF(0f, 190f - logo.height * s, logo.width * s, 190f), Paint(Paint.FILTER_BITMAP_FLAG))
        } else c.drawText(TextUtils.ellipsize(m.title, paint(54f, bold = true), 740f, TextUtils.TruncateAt.END).toString(), 0f, 175f, paint(54f, bold = true))
        metaLine(c, m, 240f, 26f); paragraph(c, m.desc, 720, 275f, 26f); return out
    }

    private fun drawBadge(c: Canvas, badge: String?, w: Int, h: Int) {
        if (badge.isNullOrBlank()) return
        val bp = paint(22f, Color.WHITE, true).apply { clearShadowLayer() }
        val tw = bp.measureText(badge); val box = RectF(w - tw - 42f, h - 56f, w - 16f, h - 22f)
        c.drawRoundRect(box, 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB8090D1C.toInt() })
        c.drawText(badge, box.left + 13f, box.bottom - 9f, bp)
    }

    private fun posterArt(out: Bitmap, m: Item): Bitmap { if (m.badge != null) drawBadge(Canvas(out), m.badge, out.width, out.height); return out }

    private fun wideArt(out: Bitmap, m: Item): Bitmap {
        val c = Canvas(out)
        val w = out.width.toFloat(); val hgt = out.height.toFloat()
        val shade = Paint().apply { shader = LinearGradient(0f, hgt * 0.52f, 0f, hgt, 0, 0xD8050814.toInt(), Shader.TileMode.CLAMP) }
        c.drawRect(0f, hgt * 0.52f, w, hgt, shade)
        c.drawText(TextUtils.ellipsize(m.title.uppercase(), paint(22f, bold = true), w - 48f, TextUtils.TruncateAt.END).toString(), 20f, hgt - 24f, paint(22f, bold = true))
        drawBadge(c, m.badge, out.width, out.height); return out
    }

    private fun seeAllCard(labelText: String, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(out)
        c.drawColor(0xFF0E1630.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 9f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val cx = w / 2f; val cy = h / 2f - 28f
        for (dx in floatArrayOf(-18f, 12f)) {
            val path = Path().apply { moveTo(cx + dx - 14f, cy - 26f); lineTo(cx + dx + 12f, cy); lineTo(cx + dx - 14f, cy + 26f) }
            c.drawPath(path, p)
        }
        c.drawText(labelText.uppercase(), cx, cy + 76f, paint(28f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
        return out
    }

    private fun laterPinned(key: String, i: Int, j: Int, kind: Int, url: String?, w: Int, h: Int, make: (Bitmap?) -> Bitmap?) {
        if (pinned[key] != null || !pending.add(key)) return
        val snapshot = signature
        scope.launch(Dispatchers.IO) {
            val src = RustBitmapCache.fetch(context, url, w, h)
            val out = make(src)
            queueEvent {
                pending.remove(key)
                if (out != null && snapshot === signature) uploads.add { if (snapshot === signature && pinned[key] == null) pinned[key] = texture(i, j, kind, out) to intArrayOf(i, j, kind) }; requestRender()
            }
        }
    }

    private fun putPinned(key: String, i: Int, j: Int, kind: Int, make: () -> Bitmap) {
        if (pinned[key] == null) pinned[key] = texture(i, j, kind, make()) to intArrayOf(i, j, kind)
    }

    private fun later(key: String, i: Int, j: Int, kind: Int, url: String?, w: Int, h: Int, make: (Bitmap?) -> Bitmap?) {
        if (cache[key] != null || !pending.add(key)) return
        val snapshot = signature
        scope.launch(Dispatchers.IO) {
            val src = RustBitmapCache.fetch(context, url, w, h)
            val out = make(src)
            queueEvent { pending.remove(key); if (out != null && snapshot === signature) uploads.add { if (snapshot === signature) upload(key, i, j, kind, out) }; requestRender() }
        }
    }

    private fun label(s: String, w: Int, h: Int, size: Float = 28f): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val p = paint(size, bold = true).apply { textAlign = Paint.Align.CENTER }
        Canvas(out).drawText(TextUtils.ellipsize(s, p, (w - 20).toFloat(), TextUtils.TruncateAt.END).toString(), w / 2f, h / 2f + size * .35f, p)
        return out
    }

    private fun texture(i: Int, j: Int, kind: Int, b: Bitmap): Int {
        val id = IntArray(1); GLES20.glGenTextures(1, id, 0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0); b.recycle()
        if (kind != 9) Native.tex(i, j, kind, id[0]); requestRender()
        return id[0]
    }

    private fun upload(key: String, i: Int, j: Int, kind: Int, b: Bitmap) {
        if (cache[key] != null) return
        cache[key] = texture(i, j, kind, b) to intArrayOf(i, j, kind)
        while (cache.size > 60) {
            val old = cache.entries.iterator().next(); val (tex, at) = old.value
            Native.tex(at[0], at[1], at[2], 0); requestRender(); GLES20.glDeleteTextures(1, intArrayOf(tex), 0); cache.remove(old.key)
        }
    }

    private fun put(key: String, i: Int, j: Int, kind: Int, make: () -> Bitmap) { if (cache[key] == null) upload(key, i, j, kind, make()) }

    private fun crop(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
        val dw = src.width * scale; val dh = src.height * scale
        Canvas(out).drawBitmap(src, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun text(title: String, body: String, w: Int, h: Int, size: Float): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val canvas = Canvas(out)
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = size; typeface = Typeface.create(Fonts.face, Typeface.BOLD) }
        canvas.drawText(TextUtils.ellipsize(title, p, w.toFloat(), TextUtils.TruncateAt.END).toString(), 0f, size, p)
        return out
    }

    private fun current() = rows.getOrNull(row)?.items?.getOrNull(col)

    private fun showMenu(list: List<Pair<String, () -> Unit>>) {
        menu = list; menuSel = 0
        queueEvent { list.forEachIndexed { n, e -> fixed += texture(0, n, 5, label(e.first, 480, 80)) }; Native.menu(list.size); requestRender() }
    }

    private fun isOk(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        if (gridTitle != null) {
            val next = when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (gridSel % 4 > 0) gridSel - 1 else gridSel
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (gridSel % 4 < 3) gridSel + 1 else gridSel
                KeyEvent.KEYCODE_DPAD_UP -> if (gridSel >= 4) gridSel - 4 else gridSel
                KeyEvent.KEYCODE_DPAD_DOWN -> if (gridSel / 4 < gridItems.lastIndex / 4) gridSel + 4 else gridSel
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (event.repeatCount == 0) gridItems.getOrNull(gridSel)?.open?.invoke()
                    return true
                }
                else -> return super.onKeyDown(code, event)
            }
            gridSel = next.coerceIn(0, maxOf(gridItems.lastIndex, 0)); queueEvent { drawGrid() }; return true
        }
        if (isOk(code)) {
            if (event.repeatCount == 0) { pressed = true; held = false }
            else if (pressed && !held && menu.isEmpty() && tab < 0) {
                held = true; current()?.let { item -> if (item.menu.isNotEmpty()) showMenu(item.menu) else item.hold?.invoke() }
            }
            return true
        }
        if (code == KeyEvent.KEYCODE_BACK && menu.isNotEmpty()) { menu = emptyList(); Native.menu(0); requestRender(); return true }
        val dir = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> 0; KeyEvent.KEYCODE_DPAD_DOWN -> 1
            KeyEvent.KEYCODE_DPAD_LEFT -> 2; KeyEvent.KEYCODE_DPAD_RIGHT -> 3
            else -> return super.onKeyDown(code, event)
        }
        if (event.repeatCount > 0 && event.eventTime - lastMove < 65) return true
        lastMove = event.eventTime
        val focus = Native.key(dir); requestRender()
        when {
            focus >= 1_000_000 -> menuSel = focus - 1_000_000
            focus <= -100 -> tab = -100 - focus
            focus < 0 -> return true
            else -> { tab = -1; row = focus / 1000; col = focus % 1000; RustBitmapCache.savedRow = row; RustBitmapCache.savedCol = col; val r = row; val c = col; queueEvent { load(r, c) } }
        }
        return true
    }

    override fun onKeyUp(code: Int, event: KeyEvent): Boolean {
        if (gridTitle != null) return super.onKeyUp(code, event)
        if (!isOk(code)) return super.onKeyUp(code, event)
        if (!pressed) return true
        pressed = false; if (held) return true
        if (menu.isNotEmpty()) {
            val action = menu.getOrNull(menuSel)?.second; menu = emptyList(); Native.menu(0); requestRender(); action?.invoke()
        } else if (tab >= 0) {
            when (tab) {
                0 -> Native.onSwitchProfile(); 1 -> Native.nav("search"); 2 -> Native.filter(null)
                3 -> Native.filter("movie"); 4 -> Native.filter("series"); 5 -> Native.nav("library")
                6 -> Native.nav("addon_manager"); else -> Native.nav("settings")
            }
        } else current()?.open?.invoke()
        return true
    }
}

@Composable
fun RustHome(
    rows: List<CatalogRow>, watching: List<ContinueWatchingItem>,
    onOpen: (String, String, String) -> Unit, onHold: (MetaPreview, String) -> Unit,
    onResume: (ContinueWatchingItem) -> Unit, onRestart: (ContinueWatchingItem) -> Unit,
    onRemove: (String, Int?, Int?, Boolean) -> Unit, modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var more by remember { mutableStateOf<String?>(null) }
    var type by remember { mutableStateOf<String?>(null) }
    SideEffect { Native.filter = { type = it; more = null } }
    BackHandler(enabled = more != null) { more = null }
    val shown = rows.filter { r -> type == null || r.items.firstOrNull()?.apiType == type }
    if (rows.isNotEmpty() && rows.first().addonId != "library") SearchSeed.rows = rows

    val cwTitle = context.getString(R.string.continue_watching)
    val strResume = context.getString(R.string.cw_resume)
    val strPlay = context.getString(R.string.detail_btn_play)
    val strRestart = context.getString(R.string.cw_action_start_from_beginning)
    val strRemove = context.getString(R.string.cw_action_remove)
    val strSeeAll = context.getString(R.string.action_see_all)

    val resumeLine = Line(cwTitle, watching.map { w ->
        when (w) {
            is ContinueWatchingItem.InProgress -> w.progress.let { p ->
                val frac = (p.progressPercent?.div(100f) ?: if (p.duration > 0L) p.position.toFloat() / p.duration else 0f).coerceIn(0f, 1f)
                val badge = if (p.season != null && p.episode != null) "S${p.season}:E${p.episode}" else null
                Item("cw" + p.contentId + p.season + p.episode, p.name, p.poster, p.backdrop ?: p.poster, w.episodeDescription.orEmpty(),
                    { onResume(w) }, null, listOf(strResume to { onResume(w) }, strRestart to { onRestart(w) }, strRemove to { onRemove(p.contentId, p.season, p.episode, false) }),
                    progress = frac, badge = badge)
            }
            is ContinueWatchingItem.NextUp -> w.info.let { n ->
                Item("nu" + n.videoId, n.name, n.poster, n.backdrop ?: n.poster, n.episodeDescription.orEmpty(),
                    { onResume(w) }, null, listOf(strPlay to { onResume(w) }, strRemove to { onRemove(n.contentId, n.season, n.episode, true) }),
                    badge = "S${n.season}:E${n.episode}")
            }
        }
    })

    val lines = (listOf(resumeLine) + shown.map { r ->
        val id = r.catalogName + r.items.firstOrNull()?.apiType
        val cards = r.items.take(if (more == id) 70 else 20).map { m ->
            val genreTxt = m.genres.firstOrNull()?.let { localizedGenreLabel(context, it) }
            Item(m.id, m.name, m.poster, m.backdropUrl ?: m.poster, m.description.orEmpty(),
                { onOpen(m.id, m.apiType, r.addonBaseUrl) }, { onHold(m, r.addonBaseUrl) }, emptyList(),
                m.logo, m.imdbRating, listOfNotNull(m.releaseInfo, genreTxt).joinToString("  ·  "), genreTxt)
        }
        val all = Item("more:" + id, strSeeAll, null, null, "", { more = id }, null, emptyList())
        Line(r.catalogName, if (more == id) cards else cards + all)
    }).filter { it.items.isNotEmpty() }.take(12).let { all ->
        val first = shown.firstOrNull { it.items.isNotEmpty() }
        if (first == null) all else {
            val genres = all.flatMap { it.items }.mapNotNull { it.genre }.distinct().take(12)
            val chips = Line("", genres.map { g -> Item("g:$g", g, null, null, "", { more = "g:$g" }, null, emptyList()) }, chips = true)
            val hero = Line("", all.first { it.name == first.catalogName }.items.take(6), true)
            listOfNotNull(hero, chips.takeIf { genres.isNotEmpty() }) + all
        }
    }

    val open = shown.firstOrNull { it.catalogName + it.items.firstOrNull()?.apiType == more }
    val full = open?.let { o -> lines.firstOrNull { l -> !l.hero && !l.chips && l.items.firstOrNull()?.key == o.items.firstOrNull()?.id && l.items.lastOrNull()?.key?.startsWith("more:") == false } }
    val genreGrid = more?.takeIf { it.startsWith("g:") }?.let { gm ->
        val genreName = gm.drop(2)
        genreName to lines.filter { !it.hero && !it.chips }.flatMap { it.items }.filter { it.genre == genreName && !it.key.startsWith("more:") }.distinctBy { it.key }
    }
    val gridTitle = full?.name ?: genreGrid?.first
    val gridItems = full?.items ?: genreGrid?.second

    DisposableEffect(Unit) { Native.homeActive = true; onDispose { Native.homeActive = false } }

    val activeTabIdx = when (type) { "movie" -> 3; "series" -> 4; else -> 2 }
    val homeView = remember { HomeView(context) }
    DisposableEffect(lifecycleOwner, homeView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> { homeView.visibility = View.VISIBLE; homeView.onResume(); homeView.onReenter() }
                Lifecycle.Event.ON_PAUSE -> homeView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    AndroidView(
        modifier = modifier,
        factory = { homeView.apply { if (visibility != View.VISIBLE) { visibility = View.VISIBLE; onResume(); onReenter() }; post { requestFocus() } } },
        update = { it.submit(lines, Native.profileName, Native.profileColorHex, Native.profileAvatarUrl, activeTabIdx, gridTitle, gridItems) },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}
