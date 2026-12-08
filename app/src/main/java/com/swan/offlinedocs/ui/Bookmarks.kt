package com.swan.offlinedocs.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Bookmark(
    val libId: String,
    val path: String,
    val title: String,
    val colorIndex: Int = -1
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
                val colorIndex = item.optInt("color", -1)
                result.add(Bookmark(libId, path, title, colorIndex))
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

    private fun saveAll(context: Context, bookmarks: List<Bookmark>) {
        val array = JSONArray()
        bookmarks.forEach { bookmark ->
            array.put(
                JSONObject().apply {
                    put("libId", bookmark.libId)
                    put("path", bookmark.path)
                    put("title", bookmark.title)
                    if (bookmark.colorIndex >= 0) put("color", bookmark.colorIndex)
                }
            )
        }
        prefs(context).edit().putString(KEY_BOOKMARKS, array.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
