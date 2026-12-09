package com.pyzip.console

import android.content.Context
import java.io.File
import java.io.FileOutputStream

/** Shared log file used by both processes. Line format: "<kind>:<text>" */
object RunLog {
    fun dir(ctx: Context): File = File(ctx.filesDir, "run").also { it.mkdirs() }

    fun append(ctx: Context, kind: Char, text: String) {
        try {
            val f = File(dir(ctx), "console.log")
            FileOutputStream(f, true).use { os ->
                for (ln in text.split("\n")) {
                    os.write("$kind:${ln.replace("\r", "")}\n".toByteArray(Charsets.UTF_8))
                }
            }
        } catch (_: Exception) {
        }
    }
}
