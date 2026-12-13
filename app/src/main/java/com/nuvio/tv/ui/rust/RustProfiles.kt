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
import com.nuvio.tv.domain.model.UserProfile
import kotlinx.coroutines.*
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal class RustProfileEntry(
    val profile: UserProfile?,
    val title: String,
    val badge: String,
    val colorHex: String,
    val avatarUrl: String?,
    val backdropUrl: String?,
    val isLocked: Boolean,
    val onClick: () -> Unit,
    val onLongPress: (() -> Unit)?
)

private class ProfilesView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var entries: List<RustProfileEntry> = emptyList()
    private var headerTitle = ""
    private var hintText = ""
    private var sig = ""
    private var lastHeaderSig = ""
    private var lastBgKey = ""
    private var sel = 0
    private var pressed = false
    private var held = false
    private var last = 0L
    private val renderTick = Runnable { requestRender() }
    private val textures = IntArray(12)
    private val rowSigs = arrayOfNulls<String>(6)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val avatars = HashMap<String, Bitmap>()
    private val loading = HashSet<String>()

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
        queueEvent { lastHeaderSig = ""; lastBgKey = ""; rowSigs.fill(null); draw() }
    }

    fun submit(title: String, hint: String, next: List<RustProfileEntry>, initialIndex: Int) {
        val nSig = "$title|$hint|" + next.joinToString { "${it.profile?.id}:${it.title}:${it.badge}:${it.avatarUrl}:${it.backdropUrl}:${it.isLocked}" }
        headerTitle = title; hintText = hint; entries = next
        if (nSig == sig) return
        val firstInit = sig.isEmpty()
        sig = nSig
        sel = if (firstInit) initialIndex.coerceIn(0, maxOf(next.lastIndex, 0))
        else sel.coerceIn(0, maxOf(next.lastIndex, 0))
        lastHeaderSig = ""; lastBgKey = ""; rowSigs.fill(null)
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
        Native.pageTex(slot, textures[slot]); requestRender()
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun loadBitmap(url: String?, w: Int, h: Int): Bitmap? {
        if (url.isNullOrBlank()) return null
        val key = "$url@${w}x$h"
        avatars[key]?.let { return it }
        if (loading.add(key)) scope.launch(Dispatchers.IO) {
            val bmp = RustBitmapCache.fetch(context, url, w, h) ?: return@launch
            queueEvent { loading.remove(key); avatars[key] = bmp; draw() }
        }
        return null
    }

    private fun fallbackBackdrop(): String? =
        SearchSeed.rows.firstOrNull { it.items.isNotEmpty() }?.items?.firstOrNull()?.let { it.backdropUrl ?: it.poster }

    private fun draw() {
        val cur = entries.getOrNull(sel)
        val bgUrl = cur?.backdropUrl ?: fallbackBackdrop()
        val bgKey = bgUrl ?: cur?.colorHex.orEmpty()
        val bgBmp = loadBitmap(bgUrl, 1280, 720)
        val fullBgKey = "$bgKey|${bgBmp != null}"
        if (fullBgKey != lastBgKey) {
            lastBgKey = fullBgKey
            if (bgBmp != null) {
                val out = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
                val s = maxOf(1280f / bgBmp.width, 720f / bgBmp.height)
                val dw = bgBmp.width * s; val dh = bgBmp.height * s
                Canvas(out).drawBitmap(bgBmp, null, RectF((1280 - dw) / 2, (720 - dh) / 2, (1280 + dw) / 2, (720 + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                upload(0, out)
            } else {
                Native.pageTex(0, 0); requestRender()
            }
        }

        val hSig = "$headerTitle|$hintText"
        if (hSig != lastHeaderSig) {
            lastHeaderSig = hSig
            val hdr = Bitmap.createBitmap(680, 170, Bitmap.Config.ARGB_8888)
            val hc = Canvas(hdr)
            val playBox = RectF(0f, 14f, 44f, 54f)
            hc.drawRoundRect(playBox, 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3B82F6.toInt() })
            val tri = Path().apply { moveTo(17f, 24f); lineTo(31f, 34f); lineTo(17f, 44f); close() }
            hc.drawPath(tri, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            hc.drawText("NUVIO TV", 60f, 44f, paint(28f, Color.WHITE, true))
            hc.drawText(TextUtils.ellipsize(headerTitle, paint(42f, bold = true), 660f, TextUtils.TruncateAt.END).toString(), 0f, 134f, paint(42f, bold = true))
            upload(1, hdr)

            val hb = Bitmap.createBitmap(820, 44, Bitmap.Config.ARGB_8888)
            Canvas(hb).drawText(TextUtils.ellipsize(hintText, paint(22f, 0xFFAEB8D6.toInt()), 800f, TextUtils.TruncateAt.END).toString(), 0f, 30f, paint(22f, 0xFFAEB8D6.toInt()))
            upload(10, hb)
        }

        val first = (sel - 2).coerceIn(0, maxOf(entries.size - 6, 0))
        val visible = entries.drop(first).take(6)
        visible.forEachIndexed { i, entry ->
            val av = loadBitmap(entry.avatarUrl, 128, 128)
            val rSig = "${entry.profile?.id}|${entry.title}|${entry.badge}|${entry.isLocked}|${av != null}"
            if (rowSigs[i] == rSig) return@forEachIndexed
            rowSigs[i] = rSig

            val card = Bitmap.createBitmap(520, 114, Bitmap.Config.ARGB_8888)
            val cc = Canvas(card)
            val avBox = RectF(18f, 17f, 98f, 97f)
            if (entry.profile == null) {
                cc.drawRoundRect(avBox, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF })
                val pp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 5f; strokeCap = Paint.Cap.ROUND }
                cc.drawLine(58f - 16f, 57f, 58f + 16f, 57f, pp)
                cc.drawLine(58f, 57f - 16f, 58f, 57f + 16f, pp)
                cc.drawText(entry.title, 122f, 67f, paint(28f, bold = true))
            } else {
                val col = runCatching { Color.parseColor(entry.colorHex) }.getOrDefault(0xFF1E88E5.toInt())
                cc.drawRoundRect(avBox, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
                if (av != null) {
                    cc.save()
                    val clipPath = Path().apply { addRoundRect(avBox, 18f, 18f, Path.Direction.CW) }
                    cc.clipPath(clipPath)
                    val s = maxOf(avBox.width() / av.width, avBox.height() / av.height)
                    val dw = av.width * s; val dh = av.height * s
                    cc.drawBitmap(av, null, RectF(avBox.centerX() - dw / 2, avBox.centerY() - dh / 2, avBox.centerX() + dw / 2, avBox.centerY() + dh / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                    cc.restore()
                } else {
                    val ch = entry.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "N"
                    cc.drawText(ch, avBox.centerX(), avBox.centerY() + 14f, paint(40f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                }
                val titleTxt = (if (entry.isLocked) "🔒 " else "") + entry.title
                if (entry.badge.isNotBlank()) {
                    cc.drawText(TextUtils.ellipsize(titleTxt, paint(29f, bold = true), 370f, TextUtils.TruncateAt.END).toString(), 122f, 52f, paint(29f, bold = true))
                    cc.drawText(entry.badge, 122f, 84f, paint(19f, 0xFFFFB300.toInt(), true))
                } else {
                    cc.drawText(TextUtils.ellipsize(titleTxt, paint(30f, bold = true), 370f, TextUtils.TruncateAt.END).toString(), 122f, 67f, paint(30f, bold = true))
                }
            }
            upload(2 + i, card)
        }
        Native.page(700 + visible.size, sel - first); requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        Native.init(); textures.fill(0); lastHeaderSig = ""; lastBgKey = ""; rowSigs.fill(null)
    }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw(); requestRender() }
    override fun onDrawFrame(gl: GL10?) { last = step30(last, renderTick) }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) { sel--; queueEvent { draw() } } else return true
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < entries.lastIndex) { sel++; queueEvent { draw() } } else return true
            KeyEvent.KEYCODE_MENU -> { entries.getOrNull(sel)?.onLongPress?.invoke(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount == 0) { pressed = true; held = false }
                else if (pressed && !held) { held = true; entries.getOrNull(sel)?.onLongPress?.invoke() }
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
            if (!held) entries.getOrNull(sel)?.onClick?.invoke()
            return true
        }
        return super.onKeyUp(code, event)
    }
}

@Composable
internal fun RustProfiles(
    title: String,
    hint: String,
    profiles: List<UserProfile>,
    activeProfileId: Int,
    canAddProfile: Boolean,
    addLabel: String,
    primaryBadge: String,
    profilePinEnabled: Map<Int, Boolean>,
    avatarUrls: Map<Int, String?>,
    backdropUrls: Map<Int, String?>,
    onSelect: (UserProfile) -> Unit,
    onLongPress: (UserProfile) -> Unit,
    onAdd: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = remember { ProfilesView(context) }

    val entries = remember(profiles, profilePinEnabled, avatarUrls, backdropUrls, canAddProfile, addLabel, primaryBadge) {
        buildList {
            profiles.forEach { p ->
                add(
                    RustProfileEntry(
                        profile = p,
                        title = p.name,
                        badge = if (p.isPrimary) "★ $primaryBadge" else "",
                        colorHex = p.avatarColorHex,
                        avatarUrl = avatarUrls[p.id],
                        backdropUrl = backdropUrls[p.id],
                        isLocked = profilePinEnabled[p.id] == true,
                        onClick = { onSelect(p) },
                        onLongPress = { onLongPress(p) }
                    )
                )
            }
            if (canAddProfile) {
                add(
                    RustProfileEntry(
                        profile = null,
                        title = addLabel,
                        badge = "",
                        colorHex = "#1E88E5",
                        avatarUrl = null,
                        backdropUrl = null,
                        isLocked = false,
                        onClick = onAdd,
                        onLongPress = null
                    )
                )
            }
        }
    }
    val initialIdx = remember(profiles, activeProfileId) {
        profiles.indexOfFirst { it.id == activeProfileId }.coerceAtLeast(0)
    }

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
        update = { it.submit(title, hint, entries, initialIdx) },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}
