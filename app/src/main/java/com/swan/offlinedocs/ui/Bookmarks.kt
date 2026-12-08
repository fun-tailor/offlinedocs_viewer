package com.swan.offlinedocs.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Bookmark(
    val libId: String,
    val path: String,
    val title: String,
    /** ARGB 颜色；[IconPalette.AUTO] 表示按标题自动取色。 */
    val color: Int = IconPalette.AUTO
)

enum class BookmarkSaveResult {
    ADDED,
    UPDATED
}

object Bookmarks {
    private const val PREFS_NAME = "prefs"
    private const val KEY_BOOKMARKS = "bookmarks"

    @Synchronized
    fun list(context: Context): List<Bookmark> {
        val raw = prefs(context).getString(KEY_BOOKMARKS, null)
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<Bookmark>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val libId = item.optString("libId")
                val path = item.optString("path")
                if (libId.isBlank() || path.isBlank()) continue
                val title = item.optString("title", path).ifBlank { path }
                val color = IconPalette.decodeStoredColor(
                    item.optLong("color", -1L),
                    item.has("color")
                )
                result.add(Bookmark(libId, path, title, color))
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun save(context: Context, bookmark: Bookmark): BookmarkSaveResult {
        val current = list(context).toMutableList()
        val index = current.indexOfFirst {
            it.libId == bookmark.libId && it.path == bookmark.path
        }

        return if (index >= 0) {
            current[index] = bookmark
            saveAll(context, current)
            BookmarkSaveResult.UPDATED
        } else {
            current.add(bookmark)
            saveAll(context, current)
            BookmarkSaveResult.ADDED
        }
    }

    @Synchronized
    fun remove(context: Context, bookmark: Bookmark) {
        val next = list(context).filterNot {
            it.libId == bookmark.libId && it.path == bookmark.path
        }
        saveAll(context, next)
    }

    @Synchronized
    fun find(context: Context, libId: String, path: String): Bookmark? =
        list(context).firstOrNull { it.libId == libId && it.path == path }

    private fun saveAll(context: Context, bookmarks: List<Bookmark>) {
        val array = JSONArray()
        bookmarks.forEach { bookmark ->
            array.put(
                JSONObject().apply {
                    put("libId", bookmark.libId)
                    put("path", bookmark.path)
                    put("title", bookmark.title)
                    if (bookmark.color != IconPalette.AUTO) {
                        // 用无符号值保存，避免白色 0xFFFFFFFF 被当成 -1。
                        put("color", bookmark.color.toLong() and 0xFFFFFFFFL)
                    }
                }
            )
        }
        prefs(context).edit().putString(KEY_BOOKMARKS, array.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
