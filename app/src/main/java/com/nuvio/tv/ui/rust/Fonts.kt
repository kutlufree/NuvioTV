package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.Typeface

/** Montserrat derlemede indirilir; yoksa TV'nin yazı tipi kullanılır. */
object Fonts {
    var face: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    fun load(context: Context) {
        runCatching { Typeface.createFromAsset(context.assets, "rustui/Montserrat.ttf") }.onSuccess { face = it }
    }
}
