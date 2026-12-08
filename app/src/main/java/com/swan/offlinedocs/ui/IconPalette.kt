package com.swan.offlinedocs.ui

object IconPalette {
    val colors = intArrayOf(
        0xFFE53935.toInt(), // red
        0xFF1E88E5.toInt(), // blue
        0xFF43A047.toInt(), // green
        0xFFF9A825.toInt(), // amber
        0xFF8E24AA.toInt(), // purple
        0xFF00897B.toInt(), // teal
        0xFFD81B60.toInt(), // pink
        0xFF3949AB.toInt()  // indigo
    )

    fun colorAt(index: Int): Int = colors[Math.floorMod(index, colors.size)]

    fun defaultIndex(title: String): Int =
        Math.floorMod(title.hashCode(), colors.size)

    fun colorForTitle(title: String): Int = colorAt(defaultIndex(title))

    fun initialOf(title: String): String {
        val first = title.trim().firstOrNull() ?: return "?"
        return if (Character.isLetterOrDigit(first)) first.uppercaseChar().toString() else "?"
    }
}
