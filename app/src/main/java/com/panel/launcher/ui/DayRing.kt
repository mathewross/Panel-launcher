package com.panel.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.panel.launcher.LauncherViewModel
import com.panel.launcher.data.WeatherRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** The arc's shape: midnight at the left end, midday at the top, midnight again at the right. */
class DayArc(val cx: Float, val base: Float, val rx: Float, val ry: Float) {
    fun at(f: Float, grow: Float = 0f) =
        Offset(cx - (rx + grow) * cos(PI.toFloat() * f), base - (ry + grow) * sin(PI.toFloat() * f))

    /** Where in the day a touch falls (0…1), or null if it isn't near the arc. */
    fun touched(p: Offset, reach: Float): Float? {
        val nx = (p.x - cx) / rx
        val ny = (base - p.y) / ry
        val off = abs(hypot(nx, ny) - 1f) * minOf(rx, ry)
        return if (off > reach || base - p.y < -reach) null else follow(p)
    }

    /** The closest time to a finger that's already dragging, wherever it goes. */
    fun follow(p: Offset): Float {
        val nx = (p.x - cx) / rx
        val ny = (base - p.y) / ry
        if (ny <= 0f) return if (nx < 0f) 0f else 1f
        return (1f - atan2(ny, nx) / PI.toFloat()).coerceIn(0f, 1f)
    }

    /** Half the width free inside the arc at a height above its base. */
    fun halfWidthAt(height: Float): Float {
        val k = height / ry
        return if (k >= 1f) 0f else rx * sqrt(1f - k * k)
    }
}

/**
 * Your day as an arc around the clock: daylight glows gold, events are segments in their
 * calendar's colour, rain is dotted along the inside and the sun (or moon) marks now. Drag along
 * it to look through the day: the clock, forecast, light and weather all follow, then return.
 */
@Composable
fun DayRing(vm: LauncherViewModel, a: HeaderActions, extra: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val p = vm.prefs
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(vm.now).atZone(zone).toLocalDate()
    val start = remember(today, zone) { today.atStartOfDay(zone).toInstant().toEpochMilli() }
    val end = remember(today, zone) { today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() }
    val day by rememberUpdatedState(start to end)
    fun fraction(t: Long) = ((t - start) / (end - start).toFloat()).coerceIn(0f, 1f)

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val extraPx = with(density) { extra.roundToPx() }
        val wPx = constraints.maxWidth + extraPx
        val pad = with(density) { 12.dp.toPx() }
        val rx = wPx / 2f - pad
        val ry = minOf(rx * 0.85f, with(density) { 140.dp.toPx() })
        val arc = remember(wPx, rx, ry) { DayArc(wPx / 2f, pad + ry, rx, ry) }
        val hPx = (arc.base + pad).toInt()

        val back = remember { arrayOfNulls<Job>(1) }
        val reach = with(density) { 30.dp.toPx() }
        Box(
            Modifier
                .layout { m, c ->
                    // Drawn over the free space above the dock, but reports only its own column.
                    val pl = m.measure(Constraints.fixed(wPx, hPx))
                    layout(minOf(wPx, c.maxWidth), hPx) { pl.place(0, 0) }
                }
                .pointerInput(arc) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var f = arc.touched(down.position, reach) ?: return@awaitEachGesture
                        down.consume()
                        back[0]?.cancel()
                        var hour = -1
                        fun look(to: Float) {
                            val (s, e) = day
                            // Five-minute steps, staying within today.
                            val t = s + ((e - s - 60_000L) * to.toDouble()).toLong() / 300_000L * 300_000L
                            vm.scrubTime = t
                            val h = ((t - s) / 3_600_000L).toInt()
                            if (h != hour) {
                                if (hour >= 0) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                hour = h
                            }
                        }
                        try {
                            look(f)
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                c.consume() // so the app panel and notification swipes don't start
                                if (!c.pressed) break
                                f = arc.follow(c.position)
                                look(f)
                            }
                        } finally {
                            // Pause a moment, then run back to now.
                            back[0] = scope.launch {
                                delay(900)
                                val from = vm.scrubTime ?: return@launch
                                val run = Animatable(0f)
                                run.animateTo(1f, tween(750, easing = FastOutSlowInEasing)) {
                                    vm.scrubTime = from + ((vm.now - from) * value.toDouble()).toLong()
                                }
                                vm.scrubTime = null
                            }
                        }
                    }
                },
        ) {
            ArcDrawing(vm, arc, ::fraction, start, end)

            // ---- Clock and one line of detail, sitting inside the arc ----
            val scrub = vm.scrubTime
            val at = scrub ?: vm.now
            val (family, _) = clockFamily(p.glanceFont)
            val weight = FontWeight(p.glanceWeight.coerceIn(100, 900))
            val time = Fmt.time(ctx, at)
            val measurer = rememberTextMeasurer()
            val lineH = with(density) { 27.dp.toPx() }
            // As large as chosen, or as large as fits under the curve.
            val fs = remember(arc, p.glanceClockSize, family, weight, time.length) {
                var s = p.glanceClockSize.toFloat()
                while (s > 24f) {
                    val w = measurer.measure(
                        time.map { if (it.isDigit()) '0' else it }.joinToString(""),
                        TextStyle(fontSize = s.sp, fontFamily = family, fontWeight = weight, letterSpacing = (-0.035f * s).sp),
                        maxLines = 1, softWrap = false,
                    ).size.width
                    val top = lineH - pad + with(density) { s.sp.toPx() } * 0.92f
                    if (w / 2f + with(density) { 14.dp.toPx() } <= arc.halfWidthAt(top)) break
                    s -= 2f
                }
                s
            }
            val sub = WallpaperText.copy(color = WallpaperText.color.copy(alpha = 0.88f))
            Column(
                Modifier.align(Alignment.BottomCenter),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Rolling digits would trip over themselves while dragging.
                CompositionLocalProvider(LocalRollingDigits provides (LocalRollingDigits.current && scrub == null)) {
                    RollingText(
                        time,
                        WallpaperText.copy(
                            fontSize = fs.sp, fontFamily = family, fontWeight = weight,
                            letterSpacing = (-0.035f * fs).sp, lineHeight = (fs * 1.02f).sp,
                        ),
                        modifier = Modifier.clickable(onClick = a.clock),
                    )
                }
                val temp = if (scrub != null) vm.weather?.hourAt(scrub)?.tempC ?: vm.weather?.tempC else vm.weather?.tempC
                val weatherText = if (temp != null && (p.glanceShowWeather || scrub != null)) {
                    "${WeatherRepository.emoji(vm.sceneCode, vm.isDaylight(at))} ${Fmt.temp(temp, p.fahrenheit)}"
                } else null
                val first = if (scrub == null) Fmt.pattern(at, "EEE d MMM").takeIf { p.glanceShowDate }
                else vm.todayEvents.firstOrNull { !it.allDay && scrub >= it.begin && scrub < it.end }?.title
                Text(
                    listOfNotNull(first, weatherText).joinToString("  ·  "),
                    style = sub, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = with(density) { (arc.rx * 1.75f).toDp() })
                        .clickable(onClick = if (p.glanceShowDate) a.calendar else a.weather)
                        .padding(vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun ArcDrawing(vm: LauncherViewModel, arc: DayArc, fraction: (Long) -> Float, start: Long, end: Long) {
    val ink = WallpaperText.color
    val events = vm.todayEvents.filter { !it.allDay && it.end > start && it.begin < end }
    val weather = vm.weather
    val now = vm.now
    val scrub = vm.scrubTime
    val rise = weather?.sunrise?.takeIf { it in start until end } ?: (start + (7.5 * 3_600_000).toLong())
    val set = weather?.sunset?.takeIf { it in start until end } ?: (start + (16.5 * 3_600_000).toLong())
    Canvas(Modifier.fillMaxSize()) {
        fun part(from: Float, to: Float, grow: Float = 0f) = Path().apply {
            val steps = maxOf(2, ((to - from) * 120).toInt())
            for (k in 0..steps) {
                val o = arc.at(from + (to - from) * k / steps, grow)
                if (k == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y)
            }
        }
        fun line(width: Dp) = Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

        drawPath(part(0f, 1f), ink.copy(alpha = 0.24f), style = line(3.dp))
        // Daylight: warm at both ends, pale at midday, with a soft glow around it.
        val r = fraction(rise)
        val s = fraction(set)
        if (s > r) {
            val gold = Brush.horizontalGradient(
                listOf(Color(0xFFFF9A4D), Color(0xFFFFE9B0), Color(0xFFFF9A4D)), startX = arc.at(r).x, endX = arc.at(s).x,
            )
            drawPath(part(r, s), gold, alpha = 0.16f, style = line(13.dp))
            drawPath(part(r, s), gold, alpha = 0.9f, style = line(3.dp))
        }
        // Wet hours, dotted along the inside.
        if (weather != null) for (h in 0..23) {
            val t = start + h * 3_600_000L + 1_800_000L
            val c = weather.hourAt(t)?.code ?: continue
            if (!isRain(c) && !isSnow(c)) continue
            for (k in -1..1) drawCircle(
                if (isSnow(c)) Color.White.copy(alpha = 0.9f) else Color(0xFF7CC4FF),
                1.4.dp.toPx(), arc.at(fraction(t + k * 1_200_000L), grow = -9.dp.toPx()),
            )
        }
        events.forEach { e ->
            val f = fraction(e.begin)
            val g = maxOf(fraction(e.end), f + 0.008f).coerceAtMost(1f)
            val alpha = if (e.end <= now) 0.5f else 1f
            drawPath(part(f, g), Color.Black.copy(alpha = 0.25f * alpha), style = line(9.dp))
            drawPath(part(f, g), Color(e.color or 0xFF000000.toInt()).copy(alpha = alpha), style = line(7.dp))
        }
        fun orb(t: Long, big: Boolean) {
            val o = arc.at(fraction(t))
            val day = t in rise..set
            val colour = if (day) Color(0xFFFFE08A) else Color(0xFFDCE6FF)
            val size = if (big) 9.dp.toPx() else 6.5.dp.toPx()
            drawCircle(
                Brush.radialGradient(listOf(colour.copy(alpha = 0.75f), Color.Transparent), center = o, radius = size * 3f),
                size * 3f, o,
            )
            drawCircle(colour, size, o)
            // A crescent, by night.
            if (!day) drawCircle(Color(0xFF3C4766), size * 0.72f, o + Offset(size * 0.42f, -size * 0.28f))
        }
        if (scrub != null) {
            drawNow(arc.at(fraction(now)), ink)
            orb(scrub, big = true)
        } else orb(now, big = false)
    }
}

private fun DrawScope.drawNow(o: Offset, ink: Color) =
    drawCircle(ink.copy(alpha = 0.7f), 4.dp.toPx(), o, style = Stroke(1.5.dp.toPx()))
