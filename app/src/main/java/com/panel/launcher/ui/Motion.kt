package com.panel.launcher.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import kotlin.math.PI
import kotlin.math.sin

/** Current phone tilt, -1…1 (read it only while drawing, so it never causes recomposition). */
val LocalTilt = staticCompositionLocalOf<() -> Offset> { { Offset.Zero } }

/** Whether clock digits roll over when they change. */
val LocalRollingDigits = staticCompositionLocalOf { true }

/**
 * Text whose characters roll vertically when they change, like a mechanical clock.
 * Falls back to plain text when rolling digits are turned off.
 */
@Composable
fun RollingText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    if (!LocalRollingDigits.current) {
        Text(text, style = style, maxLines = 1, softWrap = false, modifier = modifier)
        return
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        text.forEachIndexed { i, ch ->
            key(i) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = {
                        (slideInVertically(spring(dampingRatio = 0.75f, stiffness = 300f)) { it } + fadeIn()) togetherWith
                            (slideOutVertically(spring(dampingRatio = 0.75f, stiffness = 300f)) { -it } + fadeOut()) using
                            SizeTransform(clip = true)
                    },
                    label = "digit",
                ) { c -> Text(c.toString(), style = style, maxLines = 1, softWrap = false) }
            }
        }
    }
}

internal fun hash(i: Int, salt: Int): Float {
    var x = i * 374761393 + salt * 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 0xFFFFFF) / 16777215f
}

/**
 * Gentle live weather over the wallpaper: rain, drizzle, snow, fog drifting, or a storm with the
 * odd flash. Drawn from time alone (no per-drop state), and only animates while [active].
 */
@Composable
fun WeatherEffects(code: Int, active: Boolean, tint: Color, modifier: Modifier = Modifier) {
    val kind = when (code) {
        in 51..57 -> 1            // drizzle
        in 61..67, in 80..82 -> 2 // rain
        in 71..77, 85, 86 -> 3    // snow
        45, 48 -> 4               // fog
        in 95..99 -> 5            // storm
        else -> 0
    }
    if (kind == 0) return
    val heavy = code in setOf(65, 67, 82, 75, 86, 97, 99)
    val time = remember { mutableLongStateOf(0L) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        // The phone's own clock, so drops carry on where the live wallpaper had them.
        while (true) withFrameNanos { time.longValue = it % 3_600_000_000_000L }
    }
    Canvas(modifier.fillMaxSize()) {
        val t = time.longValue / 1_000_000_000f
        val w = size.width
        val h = size.height
        when (kind) {
            1, 2, 5 -> {
                val n = when { kind == 1 -> 40; heavy -> 110; else -> 70 }
                val len = if (kind == 1) h * 0.018f else h * 0.035f
                val speed = if (kind == 1) 0.55f else 1.1f
                for (i in 0 until n) {
                    val sp = speed * (0.7f + 0.6f * hash(i, 1))
                    val y = ((t * sp * h + hash(i, 2) * h) % (h + len)) - len
                    val x = (hash(i, 3) * w + y * 0.12f) % w
                    drawLine(
                        tint.copy(alpha = 0.18f + 0.22f * hash(i, 4)),
                        Offset(x, y), Offset(x + len * 0.12f, y + len),
                        strokeWidth = if (kind == 1) 1.5f else 2.2f, cap = StrokeCap.Round,
                    )
                }
                if (kind == 5) {
                    // A brief flash every few seconds.
                    val cycle = t % 7.3f
                    val flash = if (cycle < 0.12f) 0.22f else if (cycle in 0.2f..0.28f) 0.12f else 0f
                    if (flash > 0f) drawRect(Color.White.copy(alpha = flash))
                }
            }
            3 -> {
                val n = if (heavy) 90 else 55
                for (i in 0 until n) {
                    val sp = 0.06f + 0.08f * hash(i, 1)
                    val y = (t * sp * h + hash(i, 2) * h) % h
                    val x = hash(i, 3) * w + sin(t * (0.6f + hash(i, 5)) + i) * w * 0.02f
                    val r = 2f + 3.5f * hash(i, 4)
                    drawCircle(tint.copy(alpha = 0.35f + 0.35f * hash(i, 6)), radius = r, center = Offset(x, y))
                }
            }
            4 -> {
                for (i in 0 until 4) {
                    val cx = ((hash(i, 1) * w + t * w * (0.012f + 0.01f * i)) % (w * 1.6f)) - w * 0.3f
                    val cy = h * (0.2f + 0.2f * i)
                    val r = w * (0.5f + 0.2f * hash(i, 2))
                    val a = 0.10f + 0.05f * sin(t * 0.3f + i * PI.toFloat())
                    drawCircle(
                        Brush.radialGradient(listOf(tint.copy(alpha = a), Color.Transparent), center = Offset(cx, cy), radius = r),
                        radius = r, center = Offset(cx, cy),
                    )
                }
            }
        }
    }
}
