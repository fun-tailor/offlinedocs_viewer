package com.swan.offlinedocs.data

import org.json.JSONArray
import org.json.JSONObject

data class LibraryIndex(
    val treeUri: String,
    val rootName: String,
    val libraries: List<DocLibrary>
) {
    fun toJson(): JSONObject {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("treeUri", treeUri)
        root.put("rootName", rootName)

        val libraryArray = JSONArray()
        libraries.forEach { library ->
            val fileObject = JSONObject()
            library.files.forEach { (path, uri) -> fileObject.put(path, uri) }
            libraryArray.put(
                JSONObject().apply {
                    put("id", library.id)
                    put("name", library.name)
                    put("files", fileObject)
                }
            )
        }
        root.put("libraries", libraryArray)
        return root
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        const val VERSION = 1

        fun fromJson(text: String): LibraryIndex? = runCatching {
            val root = JSONObject(text)
            if (root.optInt("version", VERSION) != VERSION) return@runCatching null

            val treeUri = root.optString("treeUri")
            if (treeUri.isBlank()) return@runCatching null
            val rootName = root.optString("rootName", "docs").ifBlank { "docs" }

            val libraryArray = root.optJSONArray("libraries") ?: JSONArray()
            val libraries = ArrayList<DocLibrary>(libraryArray.length())
            for (i in 0 until libraryArray.length()) {
                val libraryObject = libraryArray.optJSONObject(i) ?: continue
                val id = libraryObject.optString("id")
                if (id.isBlank()) continue
                val name = libraryObject.optString("name", id).ifBlank { id }

                val fileObject = libraryObject.optJSONObject("files") ?: JSONObject()
                val files = HashMap<String, String>(fileObject.length())
                val keys = fileObject.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = fileObject.optString(key)
                    if (key.isNotBlank() && value.isNotBlank()) files[key] = value
                }
                libraries.add(DocLibrary(id, name, files))
            }

            LibraryIndex(treeUri, rootName, libraries)
        }.getOrNull()
    }
}
