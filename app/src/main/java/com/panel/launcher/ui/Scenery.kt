package com.panel.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.panel.launcher.LauncherViewModel
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** How far the background and the people shift with the tilt; the difference is the depth. */
const val BACK_SHIFT = 0.5f
const val FRONT_SHIFT = 1f

fun isSnow(code: Int) = code in 71..77 || code == 85 || code == 86
fun isRain(code: Int) = code in 51..67 || code in 80..82 || code in 95..99

/**
 * Everything behind the icons. With a Panel photo, from back to front: the background, the
 * weather, then the people, with the sun or moon falling across them, rain splashing on them and
 * snow settling. Kept apart from the rest of home because it redraws constantly.
 */
@Composable
fun Scenery(
    vm: LauncherViewModel,
    active: Boolean,
    light: Boolean,
    parallaxScale: Float,
    depth: () -> Float,
    zoom: () -> Float,
    homeAlpha: () -> Float,
) {
    val tilt = LocalTilt.current
    val density = LocalDensity.current
    val shiftPx = with(density) { 18.dp.toPx() }
    val blurPx = with(density) { 24.dp.toPx() }
    val at = vm.sceneTime
    val code = vm.sceneCode
    val sunrise = vm.weather?.sunrise ?: 0L
    val sunset = vm.weather?.sunset ?: 0L
    val filter = if (vm.prefs.livingWallpaper) livingWallpaperFilter(at, sunrise, sunset) else null
    val sun = if (vm.prefs.livingWallpaper) sceneLight(at, sunrise, sunset, code) else null
    val layers = if (vm.prefs.livingPhoto) vm.photoLayers else null
    val weatherOn = vm.prefs.liveWeather && code >= 0

    // Snow settles slowly while it falls, and melts when it stops.
    val snowing = weatherOn && isSnow(code)
    LaunchedEffect(snowing, active) {
        if (!active) return@LaunchedEffect
        val perSecond = if (snowing) (if (vm.previewCode != null) 1f / 12f else 1f / 90f) else -1f / 15f
        while (if (snowing) vm.snow < 1f else vm.snow > 0f) {
            kotlinx.coroutines.delay(100)
            vm.snow = (vm.snow + perSecond / 10f).coerceIn(0f, 1f)
        }
    }

    // Unlocking: the lock screen's shape opens up into the home screen.
    LaunchedEffect(vm.revealTick) { while (vm.followReveal()) withFrameNanos { } }
    val shape = vm.prefs.lockShape
    val photo = vm.wallpaper
    val surround = remember(photo) {
        photo?.let { Color(LockScene.surround(com.panel.launcher.data.LivingPhoto.edgeColour(it.asAndroidBitmap()))) }
    }

    fun GraphicsLayerScope.shift(amount: Float) {
        val t = tilt()
        // Never further than the zoom covers, or black shows at the edge.
        val most = minOf(shiftPx, size.width * (parallaxScale - 1f) / 2f) * amount
        translationX = -t.x * most
        translationY = t.y * most
    }

    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val d = depth()
            // Moves a little with the home zoom, but never gets smaller than the screen.
            val s = maxOf(1f, 1f + (zoom() - 1f) * 0.35f) * (1f + 0.04f * d) * parallaxScale
            val open = vm.reveal
            if (open < 1f && photo != null) {
                val fit = maxOf(size.width / photo.width, size.height / photo.height) * parallaxScale
                val f = LockScene.framing(size.width, size.height, photo.width * fit, photo.height * fit, layers?.subject, shiftPx, open)
                scaleX = s * f.scale; scaleY = s * f.scale
                translationX = f.dx; translationY = f.dy
            } else { scaleX = s; scaleY = s }
            renderEffect = if (android.os.Build.VERSION.SDK_INT >= 31 && d > 0.01f && vm.wallpaper != null) {
                androidx.compose.ui.graphics.BlurEffect(blurPx * d, blurPx * d, androidx.compose.ui.graphics.TileMode.Clamp)
            } else null
        },
    ) {
        (layers?.back ?: vm.wallpaper)?.let {
            Image(
                it, null, contentScale = ContentScale.Crop, colorFilter = filter,
                modifier = Modifier.fillMaxSize().graphicsLayer { shift(if (layers != null) BACK_SHIFT else FRONT_SHIFT) },
            )
        }
        if (weatherOn) {
            WeatherEffects(
                code, active = active, tint = if (light) Color(0xFF3A4A5A) else Color.White,
                modifier = Modifier.graphicsLayer { alpha = homeAlpha() },
            )
        }
        if (layers != null) {
            Image(
                layers.front, null, contentScale = ContentScale.Crop, colorFilter = filter,
                modifier = Modifier.fillMaxSize()
                    .graphicsLayer { shift(FRONT_SHIFT); compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        if (sun == null) return@drawWithContent
                        // Light only where the people are (SrcAtop), brightest on the side facing it.
                        val from = Offset(size.width * sun.x, size.height * sun.y)
                        val colour = Color(0xFF000000.toInt() or sun.rgb)
                        val far = if (sun.x < 0.5f) size.width else 0f
                        drawRect(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = sun.shade * (0.4f + 1.2f * abs(sun.x - 0.5f)))),
                                startX = from.x, endX = if (abs(far - from.x) < 1f) far + 1f else far,
                            ),
                            blendMode = BlendMode.SrcAtop,
                        )
                        drawRect(
                            Brush.radialGradient(
                                listOf(colour.copy(alpha = sun.glow), colour.copy(alpha = sun.glow * 0.35f), Color.Transparent),
                                center = from, radius = size.height * 0.62f,
                            ),
                            blendMode = BlendMode.SrcAtop,
                        )
                    },
            )
            if (weatherOn || vm.snow > 0f) {
                Landing(vm, layers, raining = weatherOn && isRain(code), active = active, modifier = Modifier.graphicsLayer { shift(FRONT_SHIFT) })
            }
        }
    }
    if (surround != null) Canvas(Modifier.fillMaxSize()) {
        val open = vm.reveal
        if (open >= 1f || shape == "none") return@Canvas
        val o = LockScene.outline(shape, size.width, size.height, open)
        val frame = Path().apply {
            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
            addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
            moveTo(o[0], o[1])
            for (i in 1 until o.size / 2) lineTo(o[i * 2], o[i * 2 + 1])
            close()
        }
        drawPath(frame, surround, colorFilter = filter)
    }
}

/** Rain splashing on, and snow resting on, the upper outline of the people in the photo. */
@Composable
private fun Landing(vm: LauncherViewModel, layers: SceneLayers, raining: Boolean, active: Boolean, modifier: Modifier) {
    val time = remember { mutableLongStateOf(0L) }
    LaunchedEffect(raining, active) {
        if (!raining || !active) return@LaunchedEffect
        val start = withFrameNanos { it } - time.longValue
        while (true) withFrameNanos { time.longValue = it - start }
    }
    val drifts = remember(layers) {
        com.panel.launcher.data.PhotoFill.drifts(layers.skyline, layers.front.width.toFloat(), layers.front.height.toFloat())
    }
    // Worked out once per size, not on every frame.
    val loose = remember(drifts) { LooseFlakes() }
    Canvas(modifier.fillMaxSize()) {
        val line = layers.skyline
        val n = line.size
        val iw = layers.front.width.toFloat()
        val ih = layers.front.height.toFloat()
        // The same centre crop as the photo.
        val s = max(size.width / iw, size.height / ih)
        val ox = (size.width - iw * s) / 2f
        val oy = (size.height - ih * s) / 2f
        val step = iw * s / n
        fun x(i: Int) = ox + (i + 0.5f) * step
        fun y(i: Int) = oy + line[i] * ih * s
        /** 1 where the outline is flat enough to land on, 0 where it's steep or empty. */
        fun flat(i: Int): Float {
            if (i < 1 || i > n - 2 || line[i] < 0f || line[i - 1] < 0f || line[i + 1] < 0f) return 0f
            val slope = abs(y(i + 1) - y(i - 1)) / (2f * step)
            return (1.4f - slope).coerceIn(0f, 1f)
        }

        if (raining) {
            val t = time.longValue / 1_000_000_000f
            val reach = 9.dp.toPx()
            for (k in 0 until 26) {
                val period = 0.45f + 0.35f * hash(k, 21)
                val turn = t / period + hash(k, 22)
                val round = floor(turn).toInt()
                val age = turn - round
                val i = (hash(k + round * 31, 23) * n).toInt().coerceIn(0, n - 1)
                if (flat(i) < 0.35f || y(i) <= 0f) continue
                // Three droplets hop up and fall back.
                for (j in -1..1) {
                    val dx = (j + 0.4f * (hash(k + round, 24 + j) - 0.5f)) * reach * age
                    val dy = -reach * (1.1f - 0.3f * abs(j)) * 4f * age * (1f - age) * 0.8f
                    drawCircle(Color.White.copy(alpha = 0.6f * (1f - age)), 1.1.dp.toPx() * (1f - 0.4f * age), Offset(x(i) + dx, y(i) + dy))
                }
            }
        }

        val snow = vm.snow
        if (snow > 0f) {
            val deep = 7.dp.toPx() * snow
            fun bank(d: com.panel.launcher.data.PhotoFill.Drift, over: Float, under: Float) = Path().apply {
                val last = d.x.size - 1
                fun px(k: Int) = ox + d.x[k] * s
                fun top(k: Int) = oy + d.y[k] * s - over * d.depth[k]
                fun bottom(k: Int) = oy + d.y[k] * s + under * minOf(1f, d.depth[k] * 2f)
                // Curves through the midpoints, so there are no corners anywhere.
                moveTo(px(0), top(0))
                for (k in 1 until last) quadraticBezierTo(px(k), top(k), (px(k) + px(k + 1)) / 2f, (top(k) + top(k + 1)) / 2f)
                lineTo(px(last), top(last))
                lineTo(px(last), bottom(last))
                for (k in last - 1 downTo 1) quadraticBezierTo(px(k), bottom(k), (px(k) + px(k - 1)) / 2f, (bottom(k) + bottom(k - 1)) / 2f)
                lineTo(px(0), bottom(0))
                close()
            }
            val unit = 7.dp.toPx() / s
            if (loose.unit != unit) {
                loose.unit = unit
                loose.flakes = drifts.map { com.panel.launcher.data.PhotoFill.flakes(it, unit) }
            }
            drifts.forEachIndexed { at, d ->
                drawPath(bank(d, deep, 0.8.dp.toPx() * snow), Color(0xFFF6F9FF).copy(alpha = 0.95f))
                val f = loose.flakes[at]
                for (k in f.indices step 4) drawCircle(
                    Color(0xFFF6F9FF).copy(alpha = (f[k + 3] * snow).coerceIn(0f, 1f)),
                    f[k + 2] * s, Offset(ox + f[k] * s, oy + f[k + 1] * s),
                )
            }
        }
    }
}

private class LooseFlakes {
    var unit = 0f
    var flakes: List<FloatArray> = emptyList()
}

/** Snow resting on top of a rounded bar. Goes before the bar's own background. */
fun Modifier.snowCap(vm: LauncherViewModel): Modifier = drawWithContent {
    drawContent()
    val snow = vm.snow
    if (snow <= 0f || !vm.prefs.liveWeather) return@drawWithContent
    val r = size.height / 2f
    val from = r * 0.35f
    val to = size.width - from
    fun edge(x: Float): Float {
        val inset = max(0f, max(r - x, x - (size.width - r)))
        return r - sqrt(max(0f, r * r - inset * inset))
    }
    val steps = 60
    val path = Path().apply {
        moveTo(from, edge(from))
        for (k in 0..steps) {
            val x = from + (to - from) * k / steps
            val ends = minOf(1f, k / 9f, (steps - k) / 9f)
            val lumps = 0.78f + 0.22f * sin(k * 0.5f) * sin(k * 0.17f + 2f)
            lineTo(x, edge(x) - 8.dp.toPx() * snow * ends * lumps)
        }
        for (k in steps downTo 0) {
            val x = from + (to - from) * k / steps
            lineTo(x, edge(x) + 2.5.dp.toPx() * snow)
        }
        close()
    }
    drawPath(path, Color(0xFFF7FAFF).copy(alpha = 0.94f))
}

/** [com.panel.launcher.data.PhotoLayers], ready for Compose. */
class SceneLayers(
    val back: androidx.compose.ui.graphics.ImageBitmap,
    val front: androidx.compose.ui.graphics.ImageBitmap,
    val skyline: FloatArray,
    val subject: FloatArray?,
)

