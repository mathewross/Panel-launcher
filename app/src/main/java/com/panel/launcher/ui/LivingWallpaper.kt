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
