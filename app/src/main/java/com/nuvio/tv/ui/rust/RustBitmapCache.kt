package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap

internal object RustBitmapCache {
    private val mem = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    var savedRow: Int = 0
    var savedCol: Int = 0
    var savedGridSel: Int = 0

    fun get(key: String): Bitmap? = mem.get(key)?.takeIf { !it.isRecycled }

    fun put(key: String, bmp: Bitmap) {
        if (!bmp.isRecycled) mem.put(key, bmp)
    }

    suspend fun fetch(context: Context, url: String?, w: Int, h: Int): Bitmap? {
        if (url.isNullOrBlank()) return null
        val key = "$url@${w}x$h"
        get(key)?.let { return it }
        val req = ImageRequest.Builder(context).data(url).size(w, h).allowHardware(false).build()
        val bmp = (SingletonImageLoader.get(context).execute(req) as? SuccessResult)?.image?.toBitmap() ?: return null
        put(key, bmp)
        return bmp
    }
}
