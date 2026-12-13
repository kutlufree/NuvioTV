package com.nuvio.tv.ui.rust

import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.opengl.*
import android.text.*
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.domain.model.Addon
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal data class RustMenuItem(
    val title: String,
    val subtitle: String = "",
    val section: String? = null,
    val icon: String = "chevron",
    val toggle: Boolean? = null,
    val onClick: () -> Unit
)

private class MenuListData(
    val pageTitle: String,
    val pageSubtitle: String,
    val leftIcon: String,
    val hint: String,
    val items: List<RustMenuItem>
)

private class MenuListView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var data = MenuListData("", "", "gear", "", emptyList())
    private var sig = ""
    private var lastLeftSig = ""
    private var sel = 0
    private var last = 0L
    private val textures = IntArray(22)
    private val rowSigs = arrayOfNulls<String>(7)
    private val hdrSigs = arrayOfNulls<String>(7)

    init {
        Fonts.load(context)
        force720p()
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun onReenter() {
        queueEvent { lastLeftSig = ""; rowSigs.fill(null); hdrSigs.fill(null); draw() }
    }

    fun submit(next: MenuListData) {
        val nSig = "${next.pageTitle}|${next.pageSubtitle}|${next.leftIcon}|${next.hint}|" +
            next.items.joinToString { "${it.section}:${it.title}:${it.subtitle}:${it.icon}:${it.toggle}" }
        data = next
        if (nSig == sig) return
        val pageChanged = next.pageTitle != data.pageTitle
        sig = nSig
        sel = if (pageChanged) 0 else sel.coerceIn(0, maxOf(next.items.lastIndex, 0))
        lastLeftSig = ""
        rowSigs.fill(null)
        hdrSigs.fill(null)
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
        b.recycle()
        Native.pageTex(slot, textures[slot])
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun drawIcon(c: Canvas, kind: String, cx: Float, cy: Float, r: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; style = Paint.Style.STROKE; strokeWidth = (r * 0.14f).coerceAtLeast(2.6f)
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        when (kind) {
            "gear" -> {
                c.drawCircle(cx, cy, r * 0.34f, p)
                c.drawCircle(cx, cy, r * 0.68f, Paint(p).apply {
                    pathEffect = DashPathEffect(floatArrayOf(r * 0.28f, r * 0.22f), 0f)
                    strokeWidth = (r * 0.24f).coerceAtLeast(4f)
                })
            }
            "puzzle", "addon" -> {
                val rect = RectF(cx - r * 0.58f, cy - r * 0.45f, cx + r * 0.58f, cy + r * 0.62f)
                c.drawRoundRect(rect, r * 0.22f, r * 0.22f, p)
                c.drawCircle(cx, cy - r * 0.55f, r * 0.18f, Paint(p).apply { style = Paint.Style.FILL })
            }
            "account" -> {
                c.drawCircle(cx, cy - r * 0.22f, r * 0.26f, p)
                c.drawArc(RectF(cx - r * 0.52f, cy + r * 0.12f, cx + r * 0.52f, cy + r * 0.78f), 180f, 180f, false, p)
            }
            "profile" -> {
                c.drawCircle(cx - r * 0.22f, cy - r * 0.18f, r * 0.22f, p)
                c.drawCircle(cx + r * 0.24f, cy - r * 0.18f, r * 0.22f, p)
                c.drawArc(RectF(cx - r * 0.6f, cy + r * 0.12f, cx + r * 0.16f, cy + r * 0.7f), 180f, 180f, false, p)
                c.drawArc(RectF(cx - r * 0.16f, cy + r * 0.12f, cx + r * 0.6f, cy + r * 0.7f), 180f, 180f, false, p)
            }
            "play" -> {
                val path = Path().apply {
                    moveTo(cx - r * 0.3f, cy - r * 0.45f)
                    lineTo(cx + r * 0.45f, cy)
                    lineTo(cx - r * 0.3f, cy + r * 0.45f)
                    close()
                }
                c.drawPath(path, p)
            }
            "plus" -> {
                c.drawLine(cx - r * 0.45f, cy, cx + r * 0.45f, cy, p)
                c.drawLine(cx, cy - r * 0.45f, cx, cy + r * 0.45f, p)
            }
            "qr" -> {
                c.drawRect(cx - r * 0.5f, cy - r * 0.5f, cx - r * 0.1f, cy - r * 0.1f, p)
                c.drawRect(cx + r * 0.1f, cy - r * 0.5f, cx + r * 0.5f, cy - r * 0.1f, p)
                c.drawRect(cx - r * 0.5f, cy + r * 0.1f, cx - r * 0.1f, cy + r * 0.5f, p)
                c.drawRect(cx + r * 0.16f, cy + r * 0.16f, cx + r * 0.46f, cy + r * 0.46f, p)
            }
            "palette" -> {
                c.drawCircle(cx, cy, r * 0.58f, p)
                c.drawCircle(cx - r * 0.22f, cy - r * 0.16f, r * 0.1f, Paint(p).apply { style = Paint.Style.FILL })
                c.drawCircle(cx + r * 0.22f, cy - r * 0.16f, r * 0.1f, Paint(p).apply { style = Paint.Style.FILL })
                c.drawCircle(cx, cy + r * 0.22f, r * 0.1f, Paint(p).apply { style = Paint.Style.FILL })
            }
            "link" -> {
                c.drawRoundRect(RectF(cx - r * 0.58f, cy - r * 0.26f, cx + r * 0.08f, cy + r * 0.26f), r * 0.24f, r * 0.24f, p)
                c.drawRoundRect(RectF(cx - r * 0.08f, cy - r * 0.26f, cx + r * 0.58f, cy + r * 0.26f), r * 0.24f, r * 0.24f, p)
            }
            "trash" -> {
                c.drawLine(cx - r * 0.45f, cy - r * 0.35f, cx + r * 0.45f, cy - r * 0.35f, p)
                c.drawRect(cx - r * 0.32f, cy - r * 0.35f, cx + r * 0.32f, cy + r * 0.52f, p)
            }
            else -> {
                c.drawRoundRect(RectF(cx - r * 0.5f, cy - r * 0.4f, cx + r * 0.5f, cy + r * 0.4f), r * 0.16f, r * 0.16f, p)
                c.drawLine(cx - r * 0.25f, cy, cx + r * 0.25f, cy, p)
            }
        }
    }

    private fun draw() {
        val lSig = "${data.pageTitle}|${data.pageSubtitle}|${data.leftIcon}|${data.hint}"
        if (lSig != lastLeftSig) {
            lastLeftSig = lSig
            val left = Bitmap.createBitmap(480, 540, Bitmap.Config.ARGB_8888)
            val lc = Canvas(left)
            drawIcon(lc, data.leftIcon, 240f, 175f, 64f, 0xFFE8EEFF.toInt())
            val tp = paint(56f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER }
            lc.drawText(TextUtils.ellipsize(data.pageTitle, tp, 440f, TextUtils.TruncateAt.END).toString(), 240f, 304f, tp)
            if (data.pageSubtitle.isNotBlank()) {
                val sp = paint(24f, 0xFFAEB8D6.toInt()).apply { textAlign = Paint.Align.CENTER }
                val sl = StaticLayout.Builder.obtain(data.pageSubtitle, 0, data.pageSubtitle.length, sp, 420)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build()
                lc.save(); lc.translate(240f, 344f); sl.draw(lc); lc.restore()
            }
            upload(0, left)

            if (data.hint.isNotBlank()) {
                val hb = Bitmap.createBitmap(1160, 40, Bitmap.Config.ARGB_8888)
                Canvas(hb).drawText(data.hint, 0f, 28f, paint(22f, 0xFF9FB0D8.toInt()))
                upload(11, hb)
            } else Native.pageTex(11, 0)
        }

        val items = data.items
        val first = (sel - 3).coerceIn(0, maxOf(items.size - 7, 0))
        val visible = items.drop(first).take(7)

        for (i in 0 until 7) {
            val item = visible.getOrNull(i)
            if (item == null) {
                if (rowSigs[i] != null) { rowSigs[i] = null; Native.pageTex(2 + i, 0) }
                if (hdrSigs[i] != null) { hdrSigs[i] = null; Native.pageTex(12 + i, 0) }
                continue
            }
            val prevSection = if (first + i > 0) items[first + i - 1].section else null
            val showHdr = item.section?.takeIf { i == 0 || it != prevSection }.orEmpty()
            if (hdrSigs[i] != showHdr) {
                hdrSigs[i] = showHdr
                if (showHdr.isNotEmpty()) {
                    val hb = Bitmap.createBitmap(640, 32, Bitmap.Config.ARGB_8888)
                    Canvas(hb).drawText(showHdr.uppercase(), 0f, 24f, paint(20f, 0xFF9FB0D8.toInt(), true))
                    upload(12 + i, hb)
                } else Native.pageTex(12 + i, 0)
            }

            val focused = (first + i) == sel
            val rSig = "$focused|${item.title}|${item.subtitle}|${item.icon}|${item.toggle}"
            if (rowSigs[i] != rSig) {
                rowSigs[i] = rSig
                val rb = Bitmap.createBitmap(1210, 94, Bitmap.Config.ARGB_8888)
                val rc = Canvas(rb)
                val fg = if (focused) 0xFF14102A.toInt() else Color.WHITE
                val subColor = if (focused) 0xFF3E3860.toInt() else 0xFFB8C2E0.toInt()
                drawIcon(rc, item.icon, 52f, 47f, 20f, fg)
                val maxTextW = if (item.toggle != null) 970f else 1040f
                val tp = paint(26f, fg, true)
                if (item.subtitle.isNotBlank()) {
                    rc.drawText(TextUtils.ellipsize(item.title, tp, maxTextW, TextUtils.TruncateAt.END).toString(), 94f, 41f, tp)
                    val sp = paint(20f, subColor)
                    rc.drawText(TextUtils.ellipsize(item.subtitle, sp, maxTextW, TextUtils.TruncateAt.END).toString(), 94f, 71f, sp)
                } else {
                    rc.drawText(TextUtils.ellipsize(item.title, tp, maxTextW, TextUtils.TruncateAt.END).toString(), 94f, 56f, tp)
                }
                val tgl = item.toggle
                if (tgl != null) {
                    val tx = 1106f; val ty = 31f
                    val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = if (tgl) 0xFF4ADE80.toInt() else (if (focused) 0x4414102A else 0x44FFFFFF)
                    }
                    rc.drawRoundRect(RectF(tx, ty, tx + 62f, ty + 32f), 16f, 16f, track)
                    val kx = if (tgl) tx + 46f else tx + 16f
                    rc.drawCircle(kx, ty + 16f, 11f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
                } else {
                    val cp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = fg; style = Paint.Style.STROKE; strokeWidth = 3.2f
                        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                    }
                    val pth = Path().apply { moveTo(1148f, 39f); lineTo(1158f, 47f); lineTo(1148f, 55f) }
                    rc.drawPath(pth, cp)
                }
                upload(2 + i, rb)
            }
        }
        Native.page(600 + visible.size, sel - first)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        Native.init(); textures.fill(0); lastLeftSig = ""; rowSigs.fill(null); hdrSigs.fill(null)
    }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw() }
    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        Native.frame(((now - last) / 1e9f).coerceIn(0f, .05f))
        last = now
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val items = data.items
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) { sel--; queueEvent { draw() } } else return true
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < items.lastIndex) { sel++; queueEvent { draw() } } else return true
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount == 0) items.getOrNull(sel)?.onClick?.invoke()
                return true
            }
            else -> return super.onKeyDown(code, event)
        }
        return true
    }
}

@Composable
internal fun RustMenuScreen(
    title: String,
    subtitle: String,
    leftIcon: String,
    hint: String,
    items: List<RustMenuItem>
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = remember { MenuListView(context) }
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
        update = { it.submit(MenuListData(title, subtitle, leftIcon, hint, items)) },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}

internal fun askText(context: Context, title: String, onText: (String) -> Unit) {
    val input = EditText(context).apply {
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_DONE
    }
    val dialog = AlertDialog.Builder(context).setTitle(title).setView(input).create()
    input.setOnEditorActionListener { _, _, _ ->
        val text = input.text.toString().trim()
        dialog.dismiss()
        if (text.isNotEmpty()) onText(text)
        true
    }
    dialog.show()
    input.requestFocus()
}

@Composable
fun RustAddons(
    addons: List<Addon>,
    installing: Boolean,
    error: String?,
    onInstall: (String) -> Unit,
    onRemove: (String) -> Unit,
    onToggle: (String, Boolean) -> Unit = { _, _ -> },
    onClassic: () -> Unit
) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf<Addon?>(null) }
    BackHandler(enabled = selected != null) { selected = null }
    val addon = selected
    val items: List<RustMenuItem> = if (addon != null) {
        listOf(
            RustMenuItem(
                title = if (addon.enabled) "Eklentiyi devre dışı bırak" else "Eklentiyi etkinleştir",
                subtitle = addon.displayName,
                section = "EKLEME SEÇENEKLERİ",
                icon = "addon",
                toggle = addon.enabled
            ) {
                onToggle(addon.baseUrl, !addon.enabled)
                selected = null
            },
            RustMenuItem(
                title = "Kaldır: ${addon.displayName}",
                subtitle = "Bu eklentiyi kalıcı olarak sil",
                section = "EKLEME SEÇENEKLERİ",
                icon = "trash"
            ) {
                onRemove(addon.baseUrl)
                selected = null
            },
            RustMenuItem("Geri dön", "Listeye dön", "EKLEME SEÇENEKLERİ", "chevron") { selected = null }
        )
    } else {
        listOf(
            RustMenuItem("Adresle eklenti ekle", "Manifest URL yazarak kur", "YÖNETİM", "plus") {
                askText(context, "Manifest adresi", onInstall)
            },
            RustMenuItem("Telefondan yönet (QR) & Sırala", "QR kod ile düzenle ve gelişmiş seçenekler", "YÖNETİM", "qr", onClick = onClassic)
        ) + addons.map { a ->
            val ver = if (a.version.isNotBlank()) "v${a.version} · " else ""
            RustMenuItem(
                title = a.displayName,
                subtitle = "${ver}${a.catalogs.size} katalog",
                section = "KURULU EKLENTİLER",
                icon = "addon",
                toggle = a.enabled,
                onClick = { selected = a }
            )
        }
    }
    val status = when {
        installing -> "Ekleniyor…"
        !error.isNullOrBlank() -> error
        else -> "${addons.size} eklenti kurulu"
    }
    RustMenuScreen("Eklentiler", status, "puzzle", "Seçmek için OK · Geri için BACK", items)
}

@Composable
internal fun RustSettings(items: List<RustMenuItem>) {
    RustMenuScreen("Ayarlar", "Debrid & Nuvio Yapılandırması", "gear", "Açmak için OK · Geri için BACK", items)
}
