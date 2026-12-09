package com.pyzip.console

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

object ZipUtil {
    private const val MAX_TOTAL = 200L * 1024 * 1024

    /** Extracts a zip into [dest]. Blocks zip-slip. Flattens a single top-level folder. */
    fun extract(input: InputStream, dest: File) {
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        val canon = tmp.canonicalPath
        var total = 0L
        try {
            ZipInputStream(BufferedInputStream(input)).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    val name = e.name.replace('\\', '/')
                    if (!name.startsWith("__MACOSX/")) {
                        val out = File(tmp, name)
                        if (!out.canonicalPath.startsWith(canon + File.separator)) {
                            throw SecurityException("Blocked unsafe path in zip: $name")
                        }
                        if (e.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { os ->
                                val buf = ByteArray(8192)
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n < 0) break
                                    total += n
                                    if (total > MAX_TOTAL) throw IOException("Zip is too large")
                                    os.write(buf, 0, n)
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
            val kids = tmp.listFiles()?.filter { it.name != "__MACOSX" } ?: emptyList()
            val root = if (kids.size == 1 && kids[0].isDirectory) kids[0] else tmp
            dest.deleteRecursively()
            if (!root.renameTo(dest)) throw IOException("Could not move extracted files")
        } finally {
            tmp.deleteRecursively()
        }
    }
}
