package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*

/** Montserrat derlemede indirilir; yoksa TV'nin yazı tipi kullanılır. */
object Fonts {
    var face: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    fun load(context: Context) {
        runCatching { Typeface.createFromAsset(context.assets, "rustui/Montserrat.ttf") }.onSuccess { face = it }
    }
}

internal fun String.cleanHtml(): String {
    if (!contains('&')) return this
    return replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
}

internal fun fadeEdgesAlpha(bmp: Bitmap, leftFadeRatio: Float = 0.45f, bottomFadeRatio: Float = 0.42f) {
    val c = Canvas(bmp)
    val w = bmp.width.toFloat()
    val h = bmp.height.toFloat()
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    if (leftFadeRatio > 0f) {
        p.shader = LinearGradient(0f, 0f, w * leftFadeRatio, 0f, 0x00000000, 0xFFFFFFFF.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
    }
    if (bottomFadeRatio > 0f) {
        p.shader = LinearGradient(0f, h * (1f - bottomFadeRatio), 0f, h, 0xFFFFFFFF.toInt(), 0x00000000, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
    }
}

internal fun android.opengl.GLSurfaceView.force720p() {
    holder.setFixedSize(1280, 720)
}

internal fun android.opengl.GLSurfaceView.step30(lastNs: Long, tick: Runnable): Long {
    val now = System.nanoTime()
    val dt = if (lastNs == 0L) 0.016f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 0.033f)
    if (Native.frame(dt) != 0) {
        removeCallbacks(tick)
        postOnAnimation(tick)
    }
    return now
}
