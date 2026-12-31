package com.panel.launcher.ui

import android.graphics.Typeface
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/** Clock typefaces available on every Android phone (no downloads). */
val ClockFonts: List<Pair<String, String>> = listOf(
    "default" to "Default",
    "condensed" to "Tall",
    "thin" to "Thin",
    "regular" to "Classic",
    "serif" to "Serif",
)

internal fun clockFamily(key: String): Pair<FontFamily, FontWeight> = when (key) {
    "default" -> PixelDisplay to FontWeight.Medium
    "thin" -> FontFamily(Typeface.create("sans-serif-thin", Typeface.NORMAL)) to FontWeight.Thin
    "regular" -> FontFamily(Typeface.create("sans-serif-light", Typeface.NORMAL)) to FontWeight.Light
    "serif" -> FontFamily(Typeface.create("serif", Typeface.NORMAL)) to FontWeight.Normal
    else -> FontFamily(Typeface.create("sans-serif-condensed-light", Typeface.NORMAL)) to FontWeight.Light
}
