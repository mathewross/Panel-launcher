package com.panel.launcher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.panel.launcher.LauncherViewModel
import com.panel.launcher.data.WeatherRepository

private val Amber = Color(0xFFFFA463)

/**
 * Bedside mode: while the phone charges at night, home becomes a dim nightstand clock with
 * your alarm, tomorrow's first event and the weather. It drifts a little each minute to protect
 * the screen. Tap anywhere to go back to home (it returns the next night you charge).
 */
@Composable
fun BoxScope.BedsideOverlay(vm: LauncherViewModel, active: Boolean) {
    AnimatedVisibility(active, enter = fadeIn(), exit = fadeOut()) {
        val ctx = LocalContext.current
        val now = vm.now
        val minute = (now / 60_000).toInt()
        val driftX = ((minute % 7) - 3) * 6
        val driftY = ((minute % 5) - 2) * 8
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .pointerInput(Unit) { detectTapGestures { vm.bedsideDismissed = true } },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.offset(x = driftX.dp, y = driftY.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                RollingText(
                    Fmt.time(ctx, now),
                    androidx.compose.ui.text.TextStyle(
                        color = Amber.copy(alpha = 0.6f), fontSize = 112.sp, fontFamily = PixelDisplay,
                        fontWeight = FontWeight.Light, letterSpacing = (-4).sp,
                    ),
                )
                Text(Fmt.pattern(now, "EEEE d MMMM"), color = Amber.copy(alpha = 0.45f), fontSize = 18.sp)
                Spacer(Modifier.height(22.dp))
                vm.nextAlarm?.let {
                    Text("⏰  ${Fmt.shortTime(ctx, it)}", color = Amber.copy(alpha = 0.55f), fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                }
                val tomorrowStart = java.time.LocalDate.now().plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                vm.upNextEvents.firstOrNull { it.begin >= tomorrowStart && it.begin < tomorrowStart + 24 * 3600_000L }?.let { e ->
                    Text(
                        "Tomorrow · ${if (e.allDay) "all day" else Fmt.shortTime(ctx, e.begin)} · ${e.title}",
                        color = Amber.copy(alpha = 0.4f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                vm.weather?.let { w ->
                    Text(
                        "${WeatherRepository.emoji(w.code, w.isDay)}  ${Fmt.temp(w.tempC, vm.prefs.fahrenheit)}  ·  " +
                            "H ${Fmt.temp(w.maxC, vm.prefs.fahrenheit)}  L ${Fmt.temp(w.minC, vm.prefs.fahrenheit)}",
                        color = Amber.copy(alpha = 0.4f), fontSize = 15.sp,
                    )
                }
                Spacer(Modifier.height(36.dp))
                Text("Tap to wake", color = Amber.copy(alpha = 0.22f), fontSize = 12.sp)
            }
        }
    }
}

/**
 * Living wallpaper: colour-grades your Panel photo with the real sun where you are — warm
 * around sunrise and sunset, darker and cooler at night.
 */
fun livingWallpaperFilter(now: Long, sunrise: Long, sunset: Long): androidx.compose.ui.graphics.ColorFilter? {
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    fun at(h: Int, m: Int) = today.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    val rise = if (sunrise > 0) sunrise else at(7, 30)
    val set = if (sunset > 0) sunset else at(16, 30)
    val hour = 3_600_000f
    fun near(t: Long, width: Float) = (1f - kotlin.math.abs(now - t) / width).coerceIn(0f, 1f)
    // Golden hour: within ~50 min of sunrise/sunset.
    val golden = maxOf(near(rise, 0.85f * hour), near(set, 0.85f * hour))
    // Night: from an hour after sunset to an hour before sunrise, ramping in and out.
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
    return androidx.compose.ui.graphics.ColorFilter.colorMatrix(
        androidx.compose.ui.graphics.ColorMatrix(
            floatArrayOf(
                r, 0f, 0f, 0f, 0f,
                0f, g, 0f, 0f, 0f,
                0f, 0f, b, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
}
