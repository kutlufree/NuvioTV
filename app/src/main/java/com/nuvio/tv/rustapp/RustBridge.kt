package com.nuvio.tv.rustapp

object RustBridge {
    val loaded: Boolean = runCatching { System.loadLibrary("nuviorust") }.isSuccess

    @JvmStatic external fun initGl()
    @JvmStatic external fun resizeGl(w: Int, h: Int)
    @JvmStatic external fun loadFont(primary: ByteArray, fallback: ByteArray)
    @JvmStatic external fun frame(dt: Float): Int
    @JvmStatic external fun pushJson(json: String)
    @JvmStatic external fun setTex(key: String, texId: Int)
    @JvmStatic external fun onKey(keyCode: Int, action: Int, repeat: Int, unicode: Int): Boolean
    @JvmStatic external fun pollCommand(): String?
    @JvmStatic external fun pasteText(text: String)
}
