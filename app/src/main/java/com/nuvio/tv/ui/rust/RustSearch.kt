package com.nuvio.tv.ui.rust

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.opengl.*
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import coil3.SingletonImageLoader
import coil3.request.*
import coil3.toBitmap
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Ana sayfanın son katalogları; arama boşken kategoriler buradan gelir. */
object SearchSeed { var rows: List<CatalogRow> = emptyList() }

private class Category(val name: String, val items: List<Pair<MetaPreview, String>>)

private class SearchView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    var query = ""
    var status = ""
    var voice: () -> Unit = {}
    var search: (String) -> Unit = {}
    var open: (String, String, String) -> Unit = { _, _, _ -> }
    private var cats: List<Category> = emptyList()
    private var signature = ""
    private var area = 2 // 0 mikrofon, 1 arama çubuğu, 2 liste, 3 ızgara
    private var cat = 0
    private var sel = 0
    private var last = 0L
    private val scope = MainScope()
    private val images = HashMap<String, Bitmap>()
    private val loading = HashSet<String>()
    private val textures = IntArray(18)
    private val shown = arrayOfNulls<Any>(18)

    init {
        Fonts.load(context)
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        setRenderer(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun submit(next: List<Category>) {
        val sig = query + status + next.joinToString { it.name + it.items.size }
        if (sig == signature) return
        signature = sig
        cats = next
        cat = 0; sel = 0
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

    private fun paint(size: Float, color: Int = Color.WHITE) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = Fonts.face
    }

    private fun poster(url: String?): Bitmap? {
        if (url == null) return null
        images[url]?.let { return it }
        if (loading.add(url)) scope.launch(Dispatchers.IO) {
            val q = ImageRequest.Builder(context).data(url).size(250, 390).allowHardware(false).build()
            val src = (SingletonImageLoader.get(context).execute(q) as? SuccessResult)?.image?.toBitmap() ?: return@launch
            val out = Bitmap.createScaledBitmap(src, 250, 390, true)
            queueEvent { images[url] = out; draw() }
        }
        return null
    }

    private fun draw() {
        // üst çubuk
        val top = Bitmap.createBitmap(1920, 170, Bitmap.Config.ARGB_8888)
        var c = Canvas(top)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
        line.color = if (area == 0) Color.WHITE else 0x66FFFFFF
        if (area == 0) c.drawCircle(108f, 88f, 45f, paint(1f, 0x33FFFFFF))
        c.drawCircle(108f, 88f, 45f, line)
        c.drawRoundRect(RectF(100f, 62f, 116f, 96f), 8f, 8f, paint(1f))
        line.color = Color.WHITE
        c.drawArc(RectF(92f, 70f, 124f, 108f), 0f, 180f, false, line)
        c.drawLine(108f, 108f, 108f, 117f, line)
        val bar = RectF(177f, 43f, 1860f, 133f)
        if (area == 1) c.drawRoundRect(bar, 45f, 45f, paint(1f, 0x22FFFFFF))
        line.color = if (area == 1) Color.WHITE else 0x55FFFFFF
        c.drawRoundRect(bar, 45f, 45f, line)
        line.color = 0xFFB0B0C0.toInt()
        c.drawCircle(228f, 85f, 14f, line)
        c.drawLine(238f, 96f, 250f, 108f, line)
        c.drawText(query.ifEmpty { "Film ve dizi ara" }, 272f, 99f, paint(32f, if (query.isEmpty()) 0xFF9A9AAE.toInt() else Color.WHITE))
        upload(0, top)
        // kategori listesi
        val list = Bitmap.createBitmap(500, 900, Bitmap.Config.ARGB_8888)
        c = Canvas(list)
        val firstCat = maxOf(cat - 9, 0)
        cats.drop(firstCat).take(11).forEachIndexed { i, item ->
            val y = i * 80f
            val on = firstCat + i == cat
            if (on) c.drawRoundRect(RectF(80f, y + 6f, 480f, y + 70f), 32f, 32f, paint(1f, if (area == 2) 0xFFEFE3F7.toInt() else 0x33FFFFFF))
            c.drawText(item.name.take(24), 108f, y + 49f, paint(28f, if (on && area == 2) 0xFF1A1030.toInt() else Color.WHITE))
        }
        if (cats.isEmpty()) c.drawText(status, 108f, 49f, paint(28f))
        upload(1, list)
        // posterler
        val items = cats.getOrNull(cat)?.items.orEmpty()
        val first = maxOf(sel / 5 - 1, 0) * 5
        for (n in 0 until 15) {
            val m = items.getOrNull(first + n)?.first
            val art = m?.let { poster(it.poster) }
            val want: Any? = art ?: m?.id
            if (textures[2 + n] != 0 && shown[2 + n] == want) continue
            shown[2 + n] = want
            val card = Bitmap.createBitmap(250, 390, Bitmap.Config.ARGB_8888)
            if (m != null) {
                val t = Canvas(card)
                if (art != null) t.drawBitmap(art, 0f, 0f, null) else {
                    t.drawColor(0xFF1B1B22.toInt())
                    t.drawText(m.name.take(16), 14f, 200f, paint(24f))
                }
            }
            upload(2 + n, card)
        }
        Native.page(300 + minOf(maxOf(items.size - first, 0), 15), if (area == 3) sel - first else 99)
    }

    private fun ask() {
        val input = EditText(context).apply { setSingleLine(); setText(query); imeOptions = EditorInfo.IME_ACTION_SEARCH }
        val dialog = AlertDialog.Builder(context).setTitle("Film veya dizi ara").setView(input).create()
        input.setOnEditorActionListener { _, _, _ ->
            val text = input.text.toString().trim()
            if (text.length >= 2) { dialog.dismiss(); search(text) }
            true
        }
        dialog.show()
        input.requestFocus()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); textures.fill(0); shown.fill(null) }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw() }
    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        Native.frame(((now - last) / 1e9f).coerceIn(0f, .05f))
        last = now
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val items = cats.getOrNull(cat)?.items.orEmpty()
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> when {
                area == 2 && cat > 0 -> { cat--; sel = 0 }
                area == 3 && sel >= 5 -> sel -= 5
                area >= 2 -> area = 1
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> when {
                area < 2 -> area = 2
                area == 2 && cat < cats.lastIndex -> { cat++; sel = 0 }
                area == 3 && sel / 5 < items.lastIndex / 5 -> sel = minOf(sel + 5, items.lastIndex)
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> when {
                area == 1 -> area = 0
                area == 3 && sel % 5 == 0 -> area = 2
                area == 3 -> sel--
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                area == 0 -> area = 1
                area == 2 && items.isNotEmpty() -> area = 3
                area == 3 && sel % 5 < 4 && sel < items.lastIndex -> sel++
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount > 0) return true
                when (area) {
                    0 -> voice()
                    1 -> ask()
                    2 -> if (items.isNotEmpty()) area = 3
                    else -> items.getOrNull(sel)?.let { (m, base) -> open(m.id, m.apiType, base) }
                }
            }
            else -> return super.onKeyDown(code, event)
        }
        queueEvent { draw() }
        return true
    }
}

private fun categories(rows: List<CatalogRow>): List<Category> {
    val full = rows.filter { it.items.isNotEmpty() }
    val named = full.map { r ->
        val kind = if (r.items.first().apiType == "movie") "Movies" else "Shows"
        Category("${r.catalogName} $kind", r.items.map { it to r.addonBaseUrl })
    }
    val all = full.flatMap { r -> r.items.map { it to r.addonBaseUrl } }.distinctBy { it.first.id }
    val genres = all.flatMap { it.first.genres }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(14)
    return named + genres.map { g -> Category(g.key, all.filter { g.key in it.first.genres }) }
}

@Composable
fun RustSearch(
    submitted: String,
    searching: Boolean,
    rows: List<CatalogRow>,
    onSearch: (String) -> Unit,
    onOpen: (String, String, String) -> Unit
) {
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!heard.isNullOrBlank()) onSearch(heard)
        }
    }
    val shownRows = if (submitted.isEmpty()) SearchSeed.rows else rows
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { SearchView(it).apply { post { requestFocus() } } },
        update = {
            it.query = submitted
            it.status = if (searching) "Aranıyor…" else "Sonuç yok"
            it.search = onSearch
            it.open = onOpen
            it.voice = {
                runCatching {
                    speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
                }
            }
            it.submit(categories(shownRows))
        },
        onRelease = { it.onPause() }
    )
}
