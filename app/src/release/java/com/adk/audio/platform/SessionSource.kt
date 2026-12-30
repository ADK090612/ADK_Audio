package com.adk.audio.platform

import android.content.Context

/** Production builds use only public session notifications. */
internal object SessionSource {
    fun available(context: Context) = false
    fun read(context: Context): Map<Int, Int>? = null
}
