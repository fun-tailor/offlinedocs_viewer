package com.swan.offlinedocs.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.swan.offlinedocs.MainActivity
import com.swan.offlinedocs.R
import org.json.JSONArray
import org.json.JSONObject

data class PinnedItem(
    val libId: String,
    val path: String,
    val title: String
)

enum class PinResult {
    ADDED,
    ALREADY_PINNED,
    FULL
}

object Shortcuts {
    const val EXTRA_LIB_ID = "com.swan.offlinedocs.extra.LIB_ID"
    const val EXTRA_PATH = "com.swan.offlinedocs.extra.PATH"

    private const val PREFS_NAME = "prefs"
    private const val KEY_PINNED = "pinned_items"
    private const val MAX_PINNED = 8

    @Synchronized
    fun pinnedItems(context: Context): List<PinnedItem> {
        val raw = prefs(context).getString(KEY_PINNED, null)
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<PinnedItem>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val libId = item.optString("libId")
                val path = item.optString("path")
                if (libId.isBlank() || path.isBlank()) continue
                val title = sanitizeTitle(item.optString("title", path), path)
                result.add(PinnedItem(libId, path, title))
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun addPinned(context: Context, item: PinnedItem): PinResult {
        val current = pinnedItems(context)
        val alreadyPinned = current.any { it.libId == item.libId && it.path == item.path }
        if (alreadyPinned) {
            val reordered = ArrayList<PinnedItem>(current.size)
            reordered.add(item)
            current.forEach {
                if (it.libId != item.libId || it.path != item.path) reordered.add(it)
            }
            savePinned(context, reordered.take(MAX_PINNED))
            return PinResult.ALREADY_PINNED
        }
        if (current.size >= MAX_PINNED) return PinResult.FULL

        val next = ArrayList<PinnedItem>(current.size + 1)
        next.add(item)
        next.addAll(current)
        savePinned(context, next)
        return PinResult.ADDED
    }

    @Synchronized
    fun removePinned(context: Context, item: PinnedItem) {
        val next = pinnedItems(context).filterNot {
            it.libId == item.libId && it.path == item.path
        }
        savePinned(context, next)
    }

    fun pinToHome(context: Context, libId: String, path: String, title: String) {
        val safeTitle = sanitizeTitle(title, path)
        val shortcut = ShortcutInfoCompat.Builder(
            context,
            "doc_" + libId.hashCode() + "_" + path.hashCode()
        )
            .setShortLabel(safeTitle.take(20))
            .setLongLabel(safeTitle)
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(
                Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra(EXTRA_LIB_ID, libId)
                    putExtra(EXTRA_PATH, path)
                }
            )
            .build()

        val supported = runCatching {
            ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        }.getOrDefault(false)

        if (!supported) {
            Toast.makeText(context, R.string.pin_unsupported, Toast.LENGTH_SHORT).show()
        }
    }

    private fun sanitizeTitle(raw: String, path: String): String {
        val fallback = path.trimEnd('/').substringAfterLast('/').ifBlank { path }
        val value = raw.trim().ifBlank { fallback }
        return if (value.startsWith("http://", true) || value.startsWith("https://", true)) {
            fallback
        } else {
            value
        }
    }

    private fun savePinned(context: Context, items: List<PinnedItem>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("libId", item.libId)
                    put("path", item.path)
                    put("title", item.title)
                }
            )
        }
        prefs(context).edit().putString(KEY_PINNED, array.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
