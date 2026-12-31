package com.panel.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** The app whose icon is currently out of its place, growing or landing (null = none). */
val LocalFlyingIcon = staticCompositionLocalOf<() -> String?> { { null } }

/** The wave that runs through the home screen when an app lands back in its icon. */
class LandingWave {
    val progress = Animatable(1f) // 1 = calm
    var origin = Offset.Zero
}

val LocalLandingWave = staticCompositionLocalOf<LandingWave?> { null }

/** Nudges this icon outward as the landing wave passes it. */
fun Modifier.landingWave(): Modifier = composed {
    val wave = LocalLandingWave.current ?: return@composed this
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    this
        .onGloballyPositioned { coords[0] = it }
        .graphicsLayer {
            val t = wave.progress.value
            val c = coords[0]
            if (t >= 1f || c == null || !c.isAttached) return@graphicsLayer
            val away = c.positionInWindow() + Offset(size.width / 2f, size.height / 2f) - wave.origin
            val distance = away.getDistance()
            if (distance < size.minDimension / 2f) return@graphicsLayer // the icon that just landed
            // A ring travelling outward; strongest near where the app landed.
            val ring = t * 900.dp.toPx()
            val width = 150.dp.toPx()
            val near = (1f - abs(distance - ring) / width).coerceIn(0f, 1f)
            val push = near * near * (3f - 2f * near) * (1f - t)
            val by = 16.dp.toPx() * push / distance
            translationX = away.x * by
            translationY = away.y * by
            scaleX = 1f - 0.07f * push
            scaleY = 1f - 0.07f * push
        }
}

/** An app on its way out of, or back into, the home screen. */
class FlyingApp(
    val app: com.panel.launcher.data.AppEntry,
    /** Where the icon was when it was tapped. */
    val from: Rect,
    /** The colour the app itself starts with, so the hand-over is seamless. */
    val color: Color,
) {
    /** Where it goes when you come back; null while opening. */
    var landing: Landing? = null
}

/** [own] = its own icon; otherwise it fades out as it arrives (into a folder, say). */
class Landing(val rect: Rect, val own: Boolean)

/**
 * Draws an icon growing into a full screen (progress 1) or shrinking back to its place (0).
 * Panel draws this itself because Android only offers home-screen apps a few short, subtle
 * built-in animations. It never takes touches, so home is usable straight away.
 */
@Composable
fun AppMorph(flying: FlyingApp, progress: () -> Float) {
    val look = LocalIconLook.current
    Canvas(Modifier.fillMaxSize()) {
        val p = progress()
        val landing = flying.landing
        val spot = landing?.rect ?: flying.from
        val fade = if (landing != null && !landing.own) (p / 0.3f).coerceIn(0f, 1f) else 1f
        fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f
        // Width leads height a little, which gives the shape its stretch. Springs overshoot 0…1.
        val w = if (p in 0f..1f) 1f - (1f - p).pow(1.5f) else p
        val left = mix(spot.left, 0f, w)
        val right = mix(spot.right, size.width, w)
        val top = mix(spot.top, 0f, p)
        val bottom = mix(spot.bottom, size.height, p)
        val card = Size((right - left).coerceAtLeast(1f), (bottom - top).coerceAtLeast(1f))

        drawRect(Color.Black, alpha = 0.35f * p.coerceIn(0f, 1f))
        val radius = mix(spot.width * 0.28f, 40.dp.toPx(), p.coerceIn(0f, 1f))
        drawRoundRect(
            flying.color, Offset(left, top), card, CornerRadius(radius),
            alpha = (p * 6f).coerceIn(0f, 1f) * fade,
        )
        val icon = mix(spot.width, 108.dp.toPx(), p).coerceIn(1f, maxOf(1f, minOf(card.width, card.height)))
        val path = Path().apply { addOutline(look.shape.createOutline(Size(icon, icon), layoutDirection, this@Canvas)) }
        translate(left + (card.width - icon) / 2f, top + (card.height - icon) / 2f) {
            clipPath(path) {
                val px = icon.roundToInt()
                drawImage(
                    flying.app.icon, dstSize = IntSize(px, px), alpha = fade,
                    colorFilter = look.filter, filterQuality = FilterQuality.Medium,
                )
            }
        }
    }
}
