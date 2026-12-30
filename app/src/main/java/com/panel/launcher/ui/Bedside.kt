package com.panel.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.panel.launcher.data.CalEvent
import com.panel.launcher.data.Weather
import com.panel.launcher.data.WeatherRepository

private val Amber = Color(0xFFFFA463)

/**
 * The dim nightstand clock: time, alarm, tomorrow's first event and the weather. It drifts a
 * little each minute to protect the screen. Tap anywhere to leave.
 */
@Composable
fun BedsideClock(
    now: Long,
    alarm: Long?,
    tomorrow: CalEvent?,
    weather: Weather?,
    fahrenheit: Boolean,
    onWake: () -> Unit,
) {
    val ctx = LocalContext.current
    val minute = (now / 60_000).toInt()
    val driftX = ((minute % 7) - 3) * 4
    val driftY = ((minute % 5) - 2) * 8
    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { onWake() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.offset(x = driftX.dp, y = driftY.dp).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RollingText(
                Fmt.time(ctx, now),
                TextStyle(
                    color = Amber.copy(alpha = 0.6f), fontSize = 104.sp, fontFamily = PixelDisplay,
                    fontWeight = FontWeight.Light, letterSpacing = (-4).sp,
                ),
            )
            Text(Fmt.pattern(now, "EEEE d MMMM"), color = Amber.copy(alpha = 0.45f), fontSize = 18.sp)
            Spacer(Modifier.height(22.dp))
            if (alarm != null) {
                Text("⏰  ${Fmt.shortTime(ctx, alarm)}", color = Amber.copy(alpha = 0.55f), fontSize = 20.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(10.dp))
            }
            if (tomorrow != null) {
                Text(
                    "${Fmt.dayLabel(Fmt.day(tomorrow.begin), Fmt.day(now))} · " +
                        "${if (tomorrow.allDay) "all day" else Fmt.shortTime(ctx, tomorrow.begin)} · ${tomorrow.title}",
                    color = Amber.copy(alpha = 0.4f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
            }
            if (weather != null) {
                Text(
                    "${WeatherRepository.emoji(weather.code, weather.isDay)}  ${Fmt.temp(weather.tempC, fahrenheit)}  ·  " +
                        "H ${Fmt.temp(weather.maxC, fahrenheit)}  L ${Fmt.temp(weather.minC, fahrenheit)}",
                    color = Amber.copy(alpha = 0.4f), fontSize = 15.sp,
                )
            }
            Spacer(Modifier.height(36.dp))
            Text("Tap to leave", color = Amber.copy(alpha = 0.22f), fontSize = 12.sp)
        }
    }
}
