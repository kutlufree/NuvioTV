package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*
import android.opengl.*
import android.text.*
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import coil3.SingletonImageLoader
import coil3.request.*
import coil3.toBitmap
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal class Item(val key: String, val title: String, val poster: String?, val wide: String?, val desc: String,
    val open: () -> Unit, val hold: (() -> Unit)?, val menu: List<Pair<String, () -> Unit>>,
    val logo: String? = null, val rating: Float? = null, val info: String = "", val genre: String? = null)
private class Line(val name: String, val items: List<Item>, val hero: Boolean = false, val chips: Boolean = false)

object Native {
    var homeActive by mutableStateOf(false)
    var nav: (String) -> Unit = {}
    var filter: (String?) -> Unit = {}
    @JvmStatic external fun menu(count: Int)
    @JvmStatic external fun page(count: Int, sel: Int)
    @JvmStatic external fun pageTex(slot: Int, id: Int)
    val available = runCatching { System.loadLibrary("nuviorust") }.isSuccess
    @JvmStatic external fun init()
    @JvmStatic external fun resize(w: Int, h: Int)
    @JvmStatic external fun row(row: Int, count: Int)
    @JvmStatic external fun tex(row: Int, col: Int, kind: Int, id: Int)
    @JvmStatic external fun key(dir: Int): Int
    @JvmStatic external fun frame(dt: Float)
}

private class HomeView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var rows: List<Line> = emptyList()
    private var signature = emptyList<String>()
    private var tab = -1
    private var menu: List<Pair<String, () -> Unit>> = emptyList()
    private var menuSel = 0
    private var held = false
    private var pressed = false
    private val fixed = ArrayList<Int>()
    private var row = 0
    private var col = 0
    private var last = 0L
    private val scope = MainScope()
    // yalnızca GL iş parçacığında kullanılır
    private val cache = LinkedHashMap<String, Pair<Int, IntArray>>(64, .75f, true)
    private val pending = HashSet<String>()

    init {
        Fonts.load(context)
        android.util.Log.i("RustHome", "nuvio rust ekrani acildi")
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun submit(next: List<Line>) {
        rows = next
        val sig = next.map { l -> l.name + l.items.joinToString { it.key } }
        if (sig == signature) return
        signature = sig
        row = 0; col = 0
        queueEvent { rebuild() }
    }

    private fun rebuild() {
        cache.values.forEach { GLES20.glDeleteTextures(1, intArrayOf(it.first), 0) }
        cache.clear(); pending.clear()
        rows.forEachIndexed { i, r -> Native.row(i, if (r.hero) -r.items.size else if (r.chips) 1000 + r.items.size else r.items.size) }
        fixed.forEach { GLES20.glDeleteTextures(1, intArrayOf(it), 0) }
        fixed.clear()
        listOf("", "Home", "Movies", "TV Shows", "Watchlist", "☁", "⚙").forEachIndexed { n, s ->
            val b = label(s, 200, 60, if (n >= 5) 34f else 25f)
            if (n == 0) Canvas(b).apply {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4f }
                drawCircle(97f, 27f, 10f, p); drawLine(104f, 34f, 113f, 43f, p)
            }
            fixed += texture(0, n, 4, b)
        }
        Native.pageTex(17, texture(0, 0, 9, label("View Details", 274, 79, 28f)).also { fixed += it })
        load(0, 0)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); cache.clear(); pending.clear() }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); if (rows.isNotEmpty()) rebuild() }
    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        Native.frame(((now - last) / 1e9f).coerceIn(0f, .05f))
        last = now
    }

    private fun load(focusRow: Int, focusCol: Int) {
        for (i in maxOf(focusRow - 1, 0)..minOf(focusRow + 2, rows.lastIndex)) {
            val r = rows[i]
            if (r.chips) {
                r.items.forEachIndexed { j, m -> put("c$j", i, j, 0) { label(m.title, 258, 116, 28f) } }
                continue
            }
            val c = if (i == focusRow) focusCol else 0
            if (r.hero) {
                r.items.forEachIndexed { j, m ->
                    later("h$j", i, j, 1, m.wide, 1280, 585) { it?.let { b -> heroArt(crop(b, 1280, 585)) } }
                    later("hi$j", i, j, 2, m.logo, 420, 140) { heroText(m, it) }
                }
                continue
            }
            put("t$i", i, 0, 3) { text(r.name, "", 800, 50, 32f) }
            for (j in maxOf(c - 2, 0)..minOf(c + 7, r.items.lastIndex)) {
                val m = r.items[j]
                if (m.poster == null) put("p$i:$j", i, j, 0) { label(m.title, 315, 504, 30f) }
                else later("p$i:$j", i, j, 0, m.poster, 315, 504) { it?.let { b -> crop(b, 315, 504) } }
                if (j in c - 1..c + 1 && m.wide != null) {
                    later("w$i:$j", i, j, 1, m.wide, 872, 504) { it?.let { b -> wideArt(crop(b, 872, 504), m) } }
                    later("i$i:$j", i, j, 2, null, 1, 1) { infoText(m) }
                }
            }
        }
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
        setShadowLayer(6f, 0f, 2f, 0xAA000000.toInt())
    }

    private fun paragraph(c: Canvas, s: String, w: Int, y: Float, size: Float) {
        if (s.isEmpty()) return
        c.save(); c.translate(0f, y)
        StaticLayout.Builder.obtain(s, 0, s.length, paint(size, 0xFFE8E8EE.toInt()), w)
            .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(4f, 1f).build().draw(c)
        c.restore()
    }

    private fun metaLine(c: Canvas, m: Item, y: Float, size: Float) {
        var x = 0f
        m.rating?.let {
            val p = paint(size, 0xFF4ADE80.toInt(), true)
            val s = "${(it * 10).toInt()}%"
            c.drawText(s, x, y, p); x += p.measureText(s) + 14f
        }
        c.drawText(m.info, x, y, paint(size))
    }

    private fun infoText(m: Item): Bitmap {
        val out = Bitmap.createBitmap(900, 170, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        metaLine(c, m, 30f, 27f)
        paragraph(c, m.desc, 920.coerceAtMost(900), 48f, 25f)
        return out
    }

    private fun heroText(m: Item, logo: Bitmap?): Bitmap {
        val out = Bitmap.createBitmap(800, 410, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        if (logo != null) {
            val s = minOf(420f / logo.width, 140f / logo.height)
            c.drawBitmap(logo, null, RectF(0f, 190f - logo.height * s, logo.width * s, 190f), Paint(Paint.FILTER_BITMAP_FLAG))
        } else c.drawText(TextUtils.ellipsize(m.title, paint(56f, bold = true), 700f, TextUtils.TruncateAt.END).toString(), 0f, 180f, paint(56f, bold = true))
        metaLine(c, m, 245f, 28f)
        paragraph(c, m.desc, 700, 280f, 28f)
        return out
    }

    private fun heroArt(out: Bitmap): Bitmap {
        val shade = Paint().apply { shader = LinearGradient(128f, 0f, 900f, 0f, 0xE6000000.toInt(), 0, Shader.TileMode.CLAMP) }
        Canvas(out).drawRect(0f, 0f, 1280f, 585f, shade)
        return out
    }

    /** Geniş kart: altta karartma ve film logosu. */
    private fun wideArt(out: Bitmap, m: Item): Bitmap {
        val c = Canvas(out)
        val shade = Paint().apply { shader = LinearGradient(0f, 300f, 0f, 504f, 0, 0xCC000000.toInt(), Shader.TileMode.CLAMP) }
        c.drawRect(0f, 300f, 872f, 504f, shade)
        c.drawText(TextUtils.ellipsize(m.title.uppercase(), paint(36f, bold = true), 800f, TextUtils.TruncateAt.END).toString(), 28f, 474f, paint(36f, bold = true))
        return out
    }

    private fun later(key: String, i: Int, j: Int, kind: Int, url: String?, w: Int, h: Int, make: (Bitmap?) -> Bitmap?) {
        if (cache[key] != null || !pending.add(key)) return
        val snapshot = signature
        scope.launch(Dispatchers.IO) {
            val src = url?.let {
                val request = ImageRequest.Builder(context).data(it).size(w, h).allowHardware(false).build()
                (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
            }
            val out = make(src)
            queueEvent {
                pending.remove(key)
                if (out != null && snapshot === signature) upload(key, i, j, kind, out)
            }
        }
    }

    private fun label(s: String, w: Int, h: Int, size: Float = 28f): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val p = paint(size, bold = true).apply { textAlign = Paint.Align.CENTER }
        Canvas(out).drawText(s, w / 2f, h / 2f + size * .35f, p)
        return out
    }

    private fun texture(i: Int, j: Int, kind: Int, b: Bitmap): Int {
        val id = IntArray(1)
        GLES20.glGenTextures(1, id, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        b.recycle()
        if (kind != 9) Native.tex(i, j, kind, id[0])
        return id[0]
    }

    private fun upload(key: String, i: Int, j: Int, kind: Int, b: Bitmap) {
        cache[key] = texture(i, j, kind, b) to intArrayOf(i, j, kind)
        while (cache.size > 70) {
            val old = cache.entries.iterator().next()
            val (tex, at) = old.value
            Native.tex(at[0], at[1], at[2], 0)
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            cache.remove(old.key)
        }
    }

    private fun put(key: String, i: Int, j: Int, kind: Int, make: () -> Bitmap) {
        if (cache[key] == null) upload(key, i, j, kind, make())
    }

    private fun crop(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
        val dw = src.width * scale
        val dh = src.height * scale
        Canvas(out).drawBitmap(src, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun text(title: String, body: String, w: Int, h: Int, size: Float): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = size; typeface = Typeface.create(Fonts.face, Typeface.BOLD) }
        canvas.drawText(TextUtils.ellipsize(title, paint, w.toFloat(), TextUtils.TruncateAt.END).toString(), 0f, size, paint)
        if (body.isNotEmpty()) {
            paint.textSize = size * .8f
            paint.typeface = Fonts.face
            paint.color = 0xFFB8B8C0.toInt()
            canvas.translate(0f, size * 1.5f)
            StaticLayout.Builder.obtain(body, 0, body.length, paint, w).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build().draw(canvas)
        }
        return out
    }

    private var lastMove = 0L

    private fun current() = rows.getOrNull(row)?.items?.getOrNull(col)

    private fun showMenu(list: List<Pair<String, () -> Unit>>) {
        menu = list
        menuSel = 0
        queueEvent {
            list.forEachIndexed { n, e -> fixed += texture(0, n, 5, label(e.first, 480, 80)) }
            Native.menu(list.size)
        }
    }

    private fun isOk(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        if (isOk(code)) {
            if (event.repeatCount == 0) { pressed = true; held = false }
            else if (pressed && !held && menu.isEmpty() && tab < 0) {
                held = true
                current()?.let { item -> if (item.menu.isNotEmpty()) showMenu(item.menu) else item.hold?.invoke() }
            }
            return true
        }
        if (code == KeyEvent.KEYCODE_BACK && menu.isNotEmpty()) {
            menu = emptyList()
            Native.menu(0)
            return true
        }
        val dir = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> 0
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            KeyEvent.KEYCODE_DPAD_LEFT -> 2
            KeyEvent.KEYCODE_DPAD_RIGHT -> 3
            else -> return super.onKeyDown(code, event)
        }
        // basılı tutunca kartlar tek tek geçsin
        if (event.repeatCount > 0 && event.eventTime - lastMove < 190) return true
        lastMove = event.eventTime
        val focus = Native.key(dir)
        when {
            focus >= 1_000_000 -> menuSel = focus - 1_000_000
            focus <= -100 -> tab = -100 - focus
            focus < 0 -> return true
            else -> {
                tab = -1
                row = focus / 1000; col = focus % 1000
                val r = row; val c = col
                queueEvent { load(r, c) }
            }
        }
        return true
    }

    override fun onKeyUp(code: Int, event: KeyEvent): Boolean {
        if (!isOk(code)) return super.onKeyUp(code, event)
        if (!pressed) return true
        pressed = false
        if (held) return true
        if (menu.isNotEmpty()) {
            val action = menu.getOrNull(menuSel)?.second
            menu = emptyList()
            Native.menu(0)
            action?.invoke()
        } else if (tab >= 0) {
            when (tab) {
                0 -> Native.nav("search")
                1 -> Native.filter(null)
                2 -> Native.filter("movie")
                3 -> Native.filter("series")
                4 -> Native.nav("library")
                5 -> Native.nav("addon_manager")
                else -> Native.nav("settings")
            }
        } else current()?.open?.invoke()
        return true
    }
}

@Composable
fun RustHome(
    rows: List<CatalogRow>,
    watching: List<ContinueWatchingItem>,
    onOpen: (String, String, String) -> Unit,
    onHold: (MetaPreview, String) -> Unit,
    onResume: (ContinueWatchingItem) -> Unit,
    onRestart: (ContinueWatchingItem) -> Unit,
    onRemove: (String, Int?, Int?, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var more by remember { mutableStateOf<String?>(null) }
    var type by remember { mutableStateOf<String?>(null) }
    SideEffect { Native.filter = { type = it; more = null } }
    BackHandler(enabled = more != null) { more = null }
    val shown = rows.filter { r -> type == null || r.items.firstOrNull()?.apiType == type }
    if (rows.isNotEmpty() && rows.first().addonId != "library") SearchSeed.rows = rows
    val resumeLine = Line("İzlemeye devam et", watching.map { w ->
        when (w) {
            is ContinueWatchingItem.InProgress -> w.progress.let { p ->
                Item("cw" + p.contentId + p.season + p.episode, p.name, p.poster, p.backdrop, w.episodeDescription.orEmpty(),
                    { onResume(w) }, null, listOf(
                        "Devam et" to { onResume(w) },
                        "Baştan oynat" to { onRestart(w) },
                        "Listeden kaldır" to { onRemove(p.contentId, p.season, p.episode, false) }))
            }
            is ContinueWatchingItem.NextUp -> w.info.let { n ->
                Item("nu" + n.videoId, n.name, n.poster, n.backdrop, n.episodeDescription.orEmpty(),
                    { onResume(w) }, null, listOf(
                        "Oynat" to { onResume(w) },
                        "Listeden kaldır" to { onRemove(n.contentId, n.season, n.episode, true) }))
            }
        }
    })
    val lines = (listOf(resumeLine) + shown.map { r ->
        val id = r.catalogName + r.items.firstOrNull()?.apiType
        val cards = r.items.take(if (more == id) 70 else 20).map { m ->
            val head = listOfNotNull(m.imdbRating?.let { "★ $it" }, m.releaseInfo, m.genres.firstOrNull()).joinToString(" · ")
            Item(m.id, m.name, m.poster, m.backdropUrl ?: m.poster, m.description.orEmpty(),
                { onOpen(m.id, m.apiType, r.addonBaseUrl) }, { onHold(m, r.addonBaseUrl) }, emptyList(),
                m.logo, m.imdbRating, listOfNotNull(m.releaseInfo, m.genres.firstOrNull()).joinToString("  "), m.genres.firstOrNull())
        }
        val all = Item("more:" + id, "Tümünü gör", null, null, "", { more = id }, null, emptyList())
        Line(r.catalogName, if (more == id) cards else cards + all)
    }).filter { it.items.isNotEmpty() }.take(12).let { all ->
        val first = shown.firstOrNull { it.items.isNotEmpty() }
        if (first == null) all else {
        val genres = all.flatMap { it.items }.mapNotNull { it.genre }.distinct().take(10)
        val chips = Line("", genres.map { g -> Item("g:$g", g, null, null, "", { more = "g:$g" }, null, emptyList()) }, chips = true)
        val hero = Line("", all.first { it.name == first.catalogName }.items.take(6), true)
        listOfNotNull(hero, chips.takeIf { genres.isNotEmpty() }) + all
        }
    }
    val open = shown.firstOrNull { it.catalogName + it.items.firstOrNull()?.apiType == more }
    val grid = open?.let { r ->
        lines.firstOrNull { l -> !l.hero && !l.chips && l.items.firstOrNull()?.key == r.items.firstOrNull()?.id && l.items.lastOrNull()?.key?.startsWith("more:") == false }
            ?.items?.chunked(6)?.mapIndexed { n, part -> Line(if (n == 0) r.catalogName else "", part) }
    }
    DisposableEffect(Unit) {
        Native.homeActive = true
        onDispose { Native.homeActive = false }
    }
    val full = open?.let { o -> lines.firstOrNull { l -> !l.hero && !l.chips && l.items.firstOrNull()?.key == o.items.firstOrNull()?.id && l.items.lastOrNull()?.key?.startsWith("more:") == false } }
    if (full != null) {
        RustGrid(full.name, full.items)
        return
    }
    AndroidView(
        modifier = modifier,
        factory = { HomeView(it).apply { post { requestFocus() } } },
        update = { it.submit(grid ?: more?.takeIf { m -> m.startsWith("g:") }?.let { m ->
            lines.filter { !it.hero && !it.chips }.flatMap { it.items }.filter { "g:" + it.genre == m }.distinctBy { it.key }
                .chunked(6).mapIndexed { n, part -> Line(if (n == 0) m.drop(2) else "", part) }
        } ?: lines) },
        onRelease = { it.onPause() }
    )
}
