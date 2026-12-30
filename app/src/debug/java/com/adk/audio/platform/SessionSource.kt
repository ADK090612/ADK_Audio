package com.adk.audio.platform

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process

/** Opt-in debug build only. Stream AudioService's report into a filter, with no files or logging. */
internal object SessionSource {
    fun available(context: Context) = context.checkSelfPermission("android.permission.DUMP") ==
        PackageManager.PERMISSION_GRANTED

    fun read(context: Context): Map<Int, Int>? {
        if (!available(context)) return null
        val process = ProcessBuilder("/system/bin/dumpsys", "-t", "2", "audio")
            .redirectErrorStream(true).start()
        return try {
            process.outputStream.close()
            val ids = process.inputStream.bufferedReader().useLines { rows ->
                PlaybackRows.active(rows, Process.myUid())
            }
            if (process.waitFor() == 0) ids else null
        } finally { process.destroy() }
    }
}
