package com.roalyr.customkeyboardengine

/**
 * Pure Kotlin utility functions for color parsing and manipulation.
 * Safe for use in both Android runtime and JVM unit tests.
 */
object ColorUtils {
    /**
     * Parses a hex color string into an ARGB integer.
     * Supports:
     * - #RRGGBB (opaque)
     * - #AARRGGBB (with alpha)
     * - RRGGBB (opaque, no hash)
     * - AARRGGBB (with alpha, no hash)
     *
     * @param hex The hex string to parse.
     * @return The ARGB integer, or null if parsing fails.
     */
    fun parseHexColor(hex: String): Int? {
        if (hex.isBlank()) return null

        val cleanedHex = hex.trim().removePrefix("#")
        if (cleanedHex.length != 6 && cleanedHex.length != 8) return null
        if (!cleanedHex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null

        val value = cleanedHex.toLong(16)
        return when (cleanedHex.length) {
            6 -> (0xFF000000L or value).toInt()
            8 -> value.toInt()
            else -> null
        }
    }

    /**
     * Adjusts a color's intensity (blend with white) and brightness while preserving alpha.
     *
     * @param color Input ARGB integer color.
     * @param brightnessFactor Multiplier applied to RGB channels after blending.
     * @param intensityFactor 0f = white, 1f = original color.
     * @return Adjusted ARGB integer color.
     */
    fun adjustColor(color: Int, brightnessFactor: Float, intensityFactor: Float): Int {
        val alpha = (color ushr 24) and 0xFF
        val red = (color ushr 16) and 0xFF
        val green = (color ushr 8) and 0xFF
        val blue = color and 0xFF

        val blendedRed = (red + (255 - red) * (1f - intensityFactor)).toInt()
        val blendedGreen = (green + (255 - green) * (1f - intensityFactor)).toInt()
        val blendedBlue = (blue + (255 - blue) * (1f - intensityFactor)).toInt()

        val adjustedRed = (blendedRed * brightnessFactor).coerceIn(0f, 255f).toInt()
        val adjustedGreen = (blendedGreen * brightnessFactor).coerceIn(0f, 255f).toInt()
        val adjustedBlue = (blendedBlue * brightnessFactor).coerceIn(0f, 255f).toInt()

        return (alpha shl 24) or (adjustedRed shl 16) or (adjustedGreen shl 8) or adjustedBlue
    }
}
