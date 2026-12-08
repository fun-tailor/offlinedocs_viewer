package com.swan.offlinedocs.data

data class DocLibrary(
    val id: String,
    val name: String,
    val files: Map<String, String>
)
