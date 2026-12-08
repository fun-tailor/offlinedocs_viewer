package com.swan.offlinedocs.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable

object IconPalette {
    /** 未指定颜色（“不选”）。 */
    const val AUTO = 0

    /** 未选颜色时统一使用的淡灰色。 */
    const val NEUTRAL = 0xFFE8EAED.toInt()

    /** 当前调色板（不再包含白色，“不选”由单独的虚线色块表示）。 */
    val colors = intArrayOf(
        0xFFE53935.toInt(), // red
        0xFFFB8C00.toInt(), // orange
        0xFFF9A825.toInt(), // amber
        0xFF43A047.toInt(), // green
        0xFF00897B.toInt(), // teal
        0xFF1E88E5.toInt(), // blue
        0xFF3949AB.toInt(), // indigo
        0xFF8E24AA.toInt(), // purple
        0xFFD81B60.toInt(), // pink
        0xFF6D4C41.toInt(), // brown
        0xFF757575.toInt(), // gray
        0xFF546E7A.toInt(), // blue gray
        0xFF212121.toInt()  // black
    )

    /** 旧版本 JSON 保存的是下标，用这份固定顺序解码，避免调色板调整后错位。 */
    private val legacyColors = intArrayOf(
        0xFFE53935.toInt(),
        0xFFFB8C00.toInt(),
        0xFFF9A825.toInt(),
        0xFF43A047.toInt(),
        0xFF00897B.toInt(),
        0xFF1E88E5.toInt(),
        0xFF3949AB.toInt(),
        0xFF8E24AA.toInt(),
        0xFFD81B60.toInt(),
        0xFF6D4C41.toInt(),
        0xFF757575.toInt(),
        0xFF546E7A.toInt(),
        0xFF212121.toInt(),
        0xFFFFFFFF.toInt()
    )

    fun colorAt(index: Int): Int = colors[Math.floorMod(index, colors.size)]

    fun defaultIndex(title: String): Int =
        Math.floorMod(title.hashCode(), colors.size)

    fun colorForTitle(title: String): Int = colorAt(defaultIndex(title))

    /** 把存储值转换成实际要画的颜色；“不选”统一为淡灰色。 */
    fun displayColor(stored: Int): Int = if (stored == AUTO) NEUTRAL else stored

    /**
     * 兼容旧版本：旧 JSON 的 color 保存的是调色板下标（0..legacyColors.size-1），
     * 新版本保存的是 ARGB 值。缺省或 -1 表示“不选”。
     */
    fun decodeStoredColor(raw: Long, hasValue: Boolean): Int {
        if (!hasValue || raw < 0) return AUTO
        if (raw < legacyColors.size) {
            return legacyColors[raw.toInt()]
        }
        return raw.toInt()
    }

    fun isLight(color: Int): Boolean = Color.luminance(color) > 0.8f

    fun contentColor(background: Int): Int =
        if (Color.luminance(background) > 0.55f) Color.BLACK else Color.WHITE

    /** 统一的图标底色；浅色额外加一圈细边，白色 icon 才不会和背景融在一起。 */
    fun iconBackground(
        color: Int,
        cornerRadiusPx: Float,
        density: Float
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = cornerRadiusPx
        setColor(color)
        if (isLight(color)) {
            val stroke = (density * 1f).toInt().coerceAtLeast(1)
            setStroke(stroke, 0x33808080)
        }
    }

    fun initialOf(title: String): String {
        val first = title.trim().firstOrNull() ?: return "?"
        return if (Character.isLetterOrDigit(first)) first.uppercaseChar().toString() else "?"
    }
}
