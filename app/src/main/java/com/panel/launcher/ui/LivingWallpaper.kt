package com.panel.launcher.ui

import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import kotlin.math.abs

/**
 * Living wallpaper: colours your Panel photo with the real sun where you are — warm around
 * sunrise and sunset, darker and cooler at night. Null when no change is needed (daytime).
 * Shared by the home screen and the live wallpaper, so both always match.
 */
fun livingWallpaperMatrix(now: Long, sunrise: Long, sunset: Long): FloatArray? {
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    // Keep only the time of day, so a forecast from yesterday can't make today look like night.
    fun onToday(t: Long, h: Int, m: Int): Long {
        val time = if (t > 0) java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalTime() else java.time.LocalTime.of(h, m)
        return today.atTime(time).atZone(zone).toInstant().toEpochMilli()
    }
    val rise = onToday(sunrise, 7, 30)
    val set = onToday(sunset, 16, 30)
    val hour = 3_600_000f
    fun near(t: Long) = (1f - abs(now - t) / (0.85f * hour)).coerceIn(0f, 1f)
    val golden = maxOf(near(rise), near(set))
    val night = when {
        now > set -> ((now - set) / hour - 0.25f).coerceIn(0f, 1f)
        now < rise -> ((rise - now) / hour - 0.25f).coerceIn(0f, 1f)
        else -> 0f
    }
    if (golden < 0.02f && night < 0.02f) return null
    val dim = 1f - 0.24f * night
    val r = (1f + 0.10f * golden - 0.10f * night) * dim
    val g = (1f + 0.01f * golden - 0.05f * night) * dim
    val b = (1f - 0.14f * golden + 0.04f * night) * dim
    return floatArrayOf(
        r, 0f, 0f, 0f, 0f,
        0f, g, 0f, 0f, 0f,
        0f, 0f, b, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )
}

fun livingWallpaperFilter(now: Long, sunrise: Long, sunset: Long): ColorFilter? =
    livingWallpaperMatrix(now, sunrise, sunset)?.let { ColorFilter.colorMatrix(ColorMatrix(it)) }

/** Where the sun or moon's light falls from. Positions are fractions of the screen. */
class SceneLight(
    val x: Float,
    val y: Float,
    val rgb: Int,
    /** Strength of the light itself, and of the shade on the far side. */
    val glow: Float,
    val shade: Float,
)

/**
 * The light on the people in the photo: it rises on the left, crosses overhead and sets on the
 * right, warm when low and pale at midday, with a faint blue moon at night. Clouds soften it.
 */
fun sceneLight(now: Long, sunrise: Long, sunset: Long, code: Int): SceneLight {
    val zone = java.time.ZoneId.systemDefault()
    fun hourOf(t: Long, fallback: Float): Float =
        if (t <= 0) fallback
        else java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalTime().toSecondOfDay() / 3600f
    val h = hourOf(now, 12f)
    val rise = hourOf(sunrise, 7.5f)
    val set = hourOf(sunset, 16.5f).coerceAtLeast(rise + 1f)
    val clear = when (code) { 0, 1 -> 1f; 2 -> 0.8f; -1 -> 0.8f; else -> 0.45f }
    if (h in rise..set) {
        val u = (h - rise) / (set - rise)
        val height = kotlin.math.sin(Math.PI.toFloat() * u)
        // From deep orange near the horizon to pale yellow overhead.
        fun mix(a: Int, b: Int) = (a + (b - a) * height).toInt()
        val rgb = (255 shl 16) or (mix(150, 246) shl 8) or mix(70, 222)
        // Grows just after sunrise and dies away just before sunset, rather than switching.
        val soft = (minOf(u, 1f - u) * 14f).coerceIn(0f, 1f)
        return SceneLight(u, 0.62f - 0.5f * height, rgb, (0.42f - 0.24f * height) * clear * soft, (0.34f - 0.2f * height) * clear * soft)
    }
    val length = 24f - (set - rise)
    val u = (if (h > set) h - set else h + 24f - set) / length
    // Fade in after sunset and out before sunrise, so the light never jumps.
    val fade = (minOf(u, 1f - u) * 8f).coerceIn(0f, 1f)
    return SceneLight(u, 0.25f, 0x9DB8FF, 0.16f * clear * fade, 0.28f * fade)
}
