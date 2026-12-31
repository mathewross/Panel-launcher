package com.panel.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
    /** Where it goes back to if the app didn't open after all; null while opening. */
    var landing: Landing? = null
}

/** How long the growing icon takes, and how far into it the app itself is opened (ms). */
class MorphPace(val grow: Int, val openAfter: Long, val slow: Float) {
    companion object {
        fun of(style: String) = when (style) {
            "quick" -> MorphPace(250, 110, 0.7f)
            "cinematic" -> MorphPace(640, 330, 1.7f)
            else -> MorphPace(360, 175, 1f)
        }
    }
}

/** An app whose real window Android is flying into [spot] after a swipe home. */
class ArrivingApp(
    val app: com.panel.launcher.data.AppEntry,
    val spot: Landing,
    private val landing: com.panel.launcher.GestureLanding,
) {
    /** Android has finished moving the window. */
    var landed by mutableStateOf(false)

    fun answer(surface: android.view.SurfaceControl?) = landing.answer(
        android.graphics.RectF(spot.rect.left, spot.rect.top, spot.rect.right, spot.rect.bottom), surface,
    ) { landed = true }
}

/** The icon on a surface of its own, which Android carries along with the closing window. */
@Composable
fun ArrivingIcon(arriving: ArrivingApp) {
    if (android.os.Build.VERSION.SDK_INT < 29 || !arriving.spot.own) return
    val look = LocalIconLook.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val r = arriving.spot.rect
    val w = r.width.roundToInt()
    val h = r.height.roundToInt()
    fun draw(holder: android.view.SurfaceHolder) = runCatching {
        val outline = look.shape.createOutline(Size(w.toFloat(), h.toFloat()), direction, density)
        val shape = Path().apply { addOutline(outline) }.asAndroidPath()
        val icon = arriving.app.icon.asAndroidBitmap()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
        paint.shader = android.graphics.BitmapShader(
            icon, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP,
        ).apply {
            setLocalMatrix(android.graphics.Matrix().apply { setScale(w / icon.width.toFloat(), h / icon.height.toFloat()) })
        }
        paint.colorFilter = look.filter?.asAndroidColorFilter()
        val canvas = holder.lockHardwareCanvas()
        try {
            canvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR)
            canvas.drawPath(shape, paint)
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }
    AndroidView(
        factory = { ctx ->
            android.view.SurfaceView(ctx).apply {
                setZOrderOnTop(true)
                holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
                holder.addCallback(object : android.view.SurfaceHolder.Callback2 {
                    override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                        draw(holder)
                        if (!arriving.landed) arriving.answer(surfaceControl)
                    }
                    override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) { draw(holder) }
                    override fun surfaceRedrawNeeded(holder: android.view.SurfaceHolder) { draw(holder) }
                    override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {}
                })
            }
        },
        modifier = Modifier
            .offset { IntOffset(r.left.roundToInt(), r.top.roundToInt()) }
            .size(with(density) { w.toDp() }, with(density) { h.toDp() }),
    )
}

/** [own] = its own icon; otherwise it fades out as it arrives (into a folder, say). */
class Landing(val rect: Rect, val own: Boolean)

/**
 * Draws an icon growing into a full screen (progress 1) or shrinking back to its place (0).
 * Panel draws this itself because Android only offers home-screen apps a few short, subtle
 * built-in animations. Closing is different: see [com.panel.launcher.GestureLanding].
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
