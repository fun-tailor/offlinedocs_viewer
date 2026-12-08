package com.swan.offlinedocs.web

import android.webkit.MimeTypeMap

object MimeTypes {
    private val explicit = mapOf(
        "html" to "text/html",
        "htm" to "text/html",
        "css" to "text/css",
        "js" to "text/javascript",
        "mjs" to "text/javascript",
        "json" to "application/json",
        "map" to "application/json",
        "svg" to "image/svg+xml",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "ico" to "image/x-icon",
        "woff" to "font/woff",
        "woff2" to "font/woff2",
        "ttf" to "font/ttf",
        "otf" to "font/otf",
        "txt" to "text/plain",
        "xml" to "application/xml",
        "pdf" to "application/pdf",
        "wasm" to "application/wasm",
        "md" to "text/markdown"
    )

    fun of(path: String): String {
        val fileName = path.substringAfterLast('/')
        val extension = fileName.substringAfterLast('.', "").lowercase()
        explicit[extension]?.let { return it }
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
    }

    fun encodingOf(mimeType: String): String? = when {
        mimeType.startsWith("text/") -> "utf-8"
        mimeType.endsWith("+json") -> "utf-8"
        mimeType.endsWith("+xml") -> "utf-8"
        mimeType == "application/json" -> "utf-8"
        mimeType == "application/xml" -> "utf-8"
        mimeType == "application/javascript" -> "utf-8"
        else -> null
    }
}
