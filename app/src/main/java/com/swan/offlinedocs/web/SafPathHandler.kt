package com.swan.offlinedocs.web

import android.content.ContentResolver
import android.net.Uri
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader

class SafPathHandler(
    private val files: Map<String, String>,
    private val resolver: ContentResolver
) : WebViewAssetLoader.PathHandler {

    override fun handle(path: String): WebResourceResponse {
        var relativePath = path.trimStart('/')
        if (relativePath.isEmpty() || relativePath.endsWith('/')) {
            relativePath += "index.html"
        }

        val documentUri = files[relativePath] ?: return notFound()

        return try {
            val stream = resolver.openInputStream(Uri.parse(documentUri))
            if (stream == null) {
                notFound()
            } else {
                val mime = MimeTypes.of(relativePath)
                val encoding = MimeTypes.encodingOf(mime)
                val contentType = if (encoding != null) {
                    "$mime; charset=$encoding"
                } else {
                    mime
                }
                WebResourceResponse(
                    mime,
                    encoding,
                    200,
                    "OK",
                    mapOf(
                        "Content-Type" to contentType,
                        "Cache-Control" to "no-store"
                    ),
                    stream
                )
            }
        } catch (_: Exception) {
            notFound()
        }
    }

    private fun notFound(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        404,
        "Not Found",
        emptyMap(),
        null
    )
}
