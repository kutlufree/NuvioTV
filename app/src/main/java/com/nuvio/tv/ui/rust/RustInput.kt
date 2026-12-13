package com.nuvio.tv.ui.rust

import android.content.ClipboardManager
import android.content.Context
import android.graphics.*
import android.opengl.*
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.graphics.PixelFormat
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal class RustInputReq(
    val title: String,
    val initial: String = "",
    val isPassword: Boolean = false,
    val onDone: (String) -> Unit
)

internal object RustInputBus {
    var active by mutableStateOf<RustInputReq?>(null)
}

internal fun askText(
    context: Context,
    title: String,
    initial: String = "",
    isPassword: Boolean = false,
    onText: (String) -> Unit
) {
    RustInputBus.active = RustInputReq(title, initial, isPassword, onText)
}

private class RustInputView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    var onCancel: () -> Unit = {}
    var onSubmit: (String) -> Unit = {}

    private var title = ""
    private var value = ""
    private var password = false
    private var caps = false
    private var symbols = false
    private var row = 1
    private var col = 0
    private var last = 0L
    private val renderTick = Runnable { requestRender() }
    private var texId = 0
    private var lastSig = ""

    private val quickKeys = listOf("Tamam ✓", "Yapıştır", "https://", ".json", "Sil ⌫", "Temizle", "İptal ✕")

    init {
        Fonts.load(context)
        force720p()
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun open(req: RustInputReq) {
        title = req.title
        value = req.initial
        password = req.isPassword
        caps = false
        symbols = false
        row = 1
        col = 0
        lastSig = ""
        visibility = View.VISIBLE
        onResume()
        post { requestFocus() }
        queueEvent { draw() }
    }

    private fun rows(): List<List<String>> {
        val r1 = if (symbols) listOf("!", "@", "#", "$", "%", "&", "*", "(", ")", "=") else listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        val r2 = if (symbols) listOf("-", "_", "/", ":", ".", ",", "?", "+", "~", "\\") else listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
        val r3 = if (symbols) listOf("[", "]", "{", "}", "<", ">", "|", ";", "'", "\"") else listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "@")
        val r4 = listOf(if (caps) "abc" else "ABC", if (symbols) "ABC" else "#+=", "z", "x", "c", "v", "b", "n", "m", ".", "Boşluk", "⌫")
        fun case(l: List<String>) = if (caps && !symbols) l.map { it.uppercase() } else l
        return listOf(quickKeys, r1, case(r2), case(r3), case(r4))
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; textSize = size
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun draw() {
        val grid = rows()
        row = row.coerceIn(0, grid.lastIndex)
        col = col.coerceIn(0, grid[row].lastIndex)
        val sig = "$title|$value|$password|$caps|$symbols|$row|$col"
        if (sig == lastSig) {
            Native.pageTex(0, texId)
            Native.page(900, 0)
            requestRender()
            return
        }
        lastSig = sig

        val b = Bitmap.createBitmap(1480, 820, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)

        // Cam kart arka planı
        c.drawRoundRect(RectF(8f, 8f, 1472f, 812f), 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF00B1124.toInt() })
        c.drawRoundRect(RectF(8f, 8f, 1472f, 812f), 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x38FFFFFF; style = Paint.Style.STROKE; strokeWidth = 2.5f })

        // Başlık
        c.drawText(TextUtils.ellipsize(title, paint(34f, bold = true), 1380f, TextUtils.TruncateAt.END).toString(), 52f, 68f, paint(34f, Color.WHITE, true))
        c.drawText("D-Pad veya telefon/fiziksel klavye ile yazın · Geri: İptal", 1428f, 64f, paint(20f, 0xFF9FB0D8.toInt()).apply { textAlign = Paint.Align.RIGHT })

        // Giriş kutusu
        val box = RectF(52f, 98f, 1428f, 186f)
        c.drawRoundRect(box, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF141D38.toInt() })
        c.drawRoundRect(box, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF60A5FA.toInt(); style = Paint.Style.STROKE; strokeWidth = 2.5f })
        val shown = if (password) "•".repeat(value.length) else value
        val display = if (shown.isEmpty()) "Yazmaya başlayın…" else "$shown|"
        val tp = paint(30f, if (shown.isEmpty()) 0xFF7D8BB0.toInt() else Color.WHITE, true)
        c.drawText(TextUtils.ellipsize(display, tp, 1320f, TextUtils.TruncateAt.START).toString(), 80f, 152f, tp)

        // Tuş satırları
        var y = 220f
        grid.forEachIndexed { rIdx, keys ->
            val kh = if (rIdx == 0) 68f else 94f
            val gap = 12f
            val availW = 1376f - gap * (keys.size - 1)
            val kw = availW / keys.size
            var x = 52f
            keys.forEachIndexed { cIdx, key ->
                val foc = rIdx == row && cIdx == col
                val isPrimary = rIdx == 0 && cIdx == 0
                val isCancel = rIdx == 0 && cIdx == keys.lastIndex
                val bg = when {
                    foc -> Color.WHITE
                    isPrimary -> 0xFF2563EB.toInt()
                    isCancel -> 0x33EF4444
                    rIdx == 0 -> 0x26FFFFFF
                    else -> 0xFF172242.toInt()
                }
                val fg = if (foc) 0xFF0A0F20.toInt() else Color.WHITE
                c.drawRoundRect(RectF(x, y, x + kw, y + kh), 16f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg })
                if (foc) {
                    c.drawRoundRect(RectF(x, y, x + kw, y + kh), 16f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF60A5FA.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f })
                }
                val fontSize = when {
                    rIdx == 0 -> 21f
                    key.length > 2 -> 21f
                    else -> 29f
                }
                val kp = paint(fontSize, fg, true).apply { textAlign = Paint.Align.CENTER }
                c.drawText(TextUtils.ellipsize(key, kp, kw - 10f, TextUtils.TruncateAt.END).toString(), x + kw / 2f, y + kh / 2f + fontSize * 0.34f, kp)
                x += kw + gap
            }
            y += kh + 16f
        }

        if (texId != 0) GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0); texId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        b.recycle()
        Native.pageTex(0, texId)
        Native.page(900, 0)
        requestRender()
    }

    private fun activateKey(key: String) {
        when (key) {
            "Tamam ✓" -> onSubmit(value.trim())
            "İptal ✕" -> onCancel()
            "Temizle" -> value = ""
            "Sil ⌫", "⌫" -> if (value.isNotEmpty()) value = value.dropLast(1)
            "Boşluk" -> value += " "
            "ABC", "abc" -> caps = !caps
            "#+=" -> symbols = !symbols
            "Yapıştır" -> {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                if (!clip.isNullOrEmpty()) value += clip
            }
            else -> value += key
        }
        queueEvent { draw() }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); texId = 0; lastSig = "" }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw(); requestRender() }
    override fun onDrawFrame(gl: GL10?) { last = step30(last, renderTick) }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val grid = rows()
        when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> return true
            KeyEvent.KEYCODE_DPAD_UP -> { if (row > 0) row--; col = col.coerceIn(0, grid[row].lastIndex); queueEvent { draw() }; return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (row < grid.lastIndex) row++; col = col.coerceIn(0, grid[row].lastIndex); queueEvent { draw() }; return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (col > 0) col-- else col = grid[row].lastIndex; queueEvent { draw() }; return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (col < grid[row].lastIndex) col++ else col = 0; queueEvent { draw() }; return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.repeatCount == 0) {
                    if (event.device?.keyboardType == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC && code == KeyEvent.KEYCODE_ENTER) {
                        onSubmit(value.trim())
                    } else {
                        activateKey(grid[row][col])
                    }
                }
                return true
            }
            KeyEvent.KEYCODE_DEL -> {
                if (value.isNotEmpty()) { value = value.dropLast(1); queueEvent { draw() } }
                return true
            }
            else -> {
                val uc = event.unicodeChar
                if (uc >= 32) {
                    value += uc.toChar()
                    queueEvent { draw() }
                    return true
                }
                return super.onKeyDown(code, event)
            }
        }
    }

    override fun onKeyUp(code: Int, event: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            onCancel()
            return true
        }
        return super.onKeyUp(code, event)
    }
}

@Composable
fun RustInputHost() {
    val req = RustInputBus.active ?: return
    val context = LocalContext.current
    BackHandler { RustInputBus.active = null }
    val view = remember { RustInputView(context) }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { view },
        update = {
            it.onCancel = { RustInputBus.active = null }
            it.onSubmit = { text ->
                RustInputBus.active = null
                if (text.isNotEmpty()) req.onDone(text)
            }
            it.open(req)
        },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}
