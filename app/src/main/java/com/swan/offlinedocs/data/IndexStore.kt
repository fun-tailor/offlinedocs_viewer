package com.swan.offlinedocs.data

import android.content.Context
import java.io.File

object IndexStore {
    private const val FILE_NAME = "index.json"

    fun save(context: Context, index: LibraryIndex) {
        val target = File(context.filesDir, FILE_NAME)
        val temp = File(context.filesDir, "$FILE_NAME.tmp")
        val bytes = index.toJsonString().toByteArray(Charsets.UTF_8)

        temp.outputStream().use { it.write(bytes) }
        if (target.exists() && !target.delete()) {
            temp.delete()
            error("无法替换旧索引文件")
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    fun load(context: Context): LibraryIndex? {
        return try {
            val file = File(context.filesDir, FILE_NAME)
            if (!file.exists()) null else LibraryIndex.fromJson(file.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }
}
