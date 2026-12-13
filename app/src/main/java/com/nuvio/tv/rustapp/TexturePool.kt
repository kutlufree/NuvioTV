package com.nuvio.tv.rustapp

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

class TexturePool(
    private val context: Context,
    private val glView: GLSurfaceView
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingFetch = ConcurrentHashMap.newKeySet<String>()
    private val uploadQueue = ConcurrentLinkedQueue<Pair<String, Bitmap>>()
    private val uploaded = object : LinkedHashMap<String, Int>(96, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean {
            if (size > 96 && eldest != null) {
                val texId = eldest.value
                GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
                RustBridge.setTex(eldest.key, 0)
                return true
            }
            return false
        }
    }

    fun prefetch(url: String?, isBackdrop: Boolean = false) {
        val u = url?.trim()?.takeIf { it.isNotBlank() } ?: return
        if (uploaded.containsKey(u) || !pendingFetch.add(u)) return
        val w = if (isBackdrop) 854 else 260
        val h = if (isBackdrop) 480 else 390
        scope.launch {
            val req = ImageRequest.Builder(context)
                .data(u)
                .size(w, h)
                .allowHardware(false)
                .build()
            val bmp = (SingletonImageLoader.get(context).execute(req) as? SuccessResult)?.image?.toBitmap()
            if (bmp != null && !bmp.isRecycled) {
                uploadQueue.add(u to bmp)
                glView.requestRender()
            } else {
                pendingFetch.remove(u)
            }
        }
    }

    fun onContextRecreated() {
        uploaded.clear()
        pendingFetch.clear()
    }

    /** GL thread icinden her karede en fazla 2 gorsel yukler (takilmasiz 60fps). */
    fun pumpUploadsOnGlThread(): Boolean {
        var count = 0
        while (count < 2) {
            val item = uploadQueue.poll() ?: break
            val (url, bmp) = item
            pendingFetch.remove(url)
            if (bmp.isRecycled || uploaded.containsKey(url)) continue
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            val texId = ids[0]
            if (texId != 0) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                uploaded[url] = texId
                RustBridge.setTex(url, texId)
            }
            count++
        }
        return !uploadQueue.isEmpty()
    }
}
