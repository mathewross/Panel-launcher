package com.panel.launcher.ui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The lock screen's window onto the photo: a shape on a plain background, which opens up to the
 * full photo when you unlock. The live wallpaper draws it while locked, then Panel's home screen
 * takes over part-way through. Both work from this one clock, so they always agree.
 */
object LockScene {
    /** Setting value to label. */
    val shapes = listOf(
        "none" to "None", "flower" to "Flower", "circle" to "Circle",
        "cookie" to "Cookie", "clover" to "Clover", "arch" to "Arch",
    )

    const val OPEN_MS = 800f
    private const val IDLE = Long.MIN_VALUE

    /** When the shape started opening (uptime ms), or [IDLE]. */
    @Volatile private var openedAt = IDLE

    /** Whether the shape is on the lock screen and hasn't started opening yet. */
    @Volatile var closed = false
        private set

    /** The live wallpaper is showing the shape on the lock screen. */
    fun close(now: Long) {
        // With a fingerprint, the wallpaper can appear just after unlocking began: don't start over.
        if (openedAt != IDLE && now - openedAt < 2_000L) return
        closed = true
        openedAt = IDLE
    }

    /** Unlocking: start opening, unless that's already happening. */
    fun open(now: Long, after: Long = 0L) {
        if (closed || after > 0L) openedAt = now + after
        closed = false
    }

    /** 0 = just the shape, 1 = the whole photo. */
    fun progress(now: Long): Float = when {
        closed -> 0f
        openedAt == IDLE -> 1f
        else -> {
            val t = ((now - openedAt) / OPEN_MS).coerceIn(0f, 1f)
            t * t * (3f - 2f * t)
        }
    }

    /** How the photo sits compared with home: scaled about the screen's centre, then moved. */
    class Framing(val scale: Float, val dx: Float, val dy: Float)

    val HOME = Framing(1f, 0f, 0f)

    fun centreX(w: Float) = w / 2f
    fun centreY(h: Float) = h * 0.5f
    fun radius(w: Float, h: Float) = min(w * 0.456f, h * 0.3f)

    /**
     * Fits the subject into the shape. [photo] is the photo's drawn width and height on home;
     * [subject] is left, top, right, bottom as fractions of the photo (or null for all of it).
     * [open] moves it on towards home's framing.
     */
    fun framing(w: Float, h: Float, photoW: Float, photoH: Float, subject: FloatArray?, spare: Float, open: Float): Framing {
        if (open >= 1f) return HOME
        val r = radius(w, h)
        val s = subject ?: floatArrayOf(0f, 0f, 1f, 1f)
        val need = 2f * (r + spare) // the photo must always cover the shape, tilt included
        val k = max((2f * r * 0.94f / ((s[2] - s[0]) * photoW)).coerceIn(0.7f, 1.25f), max(need / photoW, need / photoH))
        // Subject's centre, relative to the screen's centre, once scaled.
        val x = ((s[0] + s[2]) / 2f - 0.5f) * photoW * k
        val y = ((s[1] + s[3]) / 2f - 0.5f) * photoH * k
        val roomX = photoW * k / 2f - r - spare
        val roomY = photoH * k / 2f - r - spare
        val cx = centreX(w) - w / 2f
        val cy = centreY(h) - h / 2f
        val dx = (cx - x).coerceIn(cx - roomX, cx + roomX)
        val dy = (cy - y).coerceIn(cy - roomY, cy + roomY)
        if (open <= 0f) return Framing(k, dx, dy)

        // On the way, keep the photo behind every part of the growing shape that's on screen.
        val scale = k + (1f - k) * open
        val reach = grown(w, h, open) + spare
        fun hold(move: Float, middle: Float, half: Float, photo: Float): Float {
            val low = min(half, middle + reach) - photo * scale / 2f
            val high = photo * scale / 2f - min(half, reach - middle)
            return if (low > high) (low + high) / 2f else move.coerceIn(low, high)
        }
        return Framing(scale, hold(dx * (1f - open), cx, w / 2f, photoW), hold(dy * (1f - open), cy, h / 2f, photoH))
    }

    private fun grown(w: Float, h: Float, open: Float): Float {
        val r = radius(w, h)
        val cover = hypot(w / 2f, h / 2f) / (r * 0.72f)
        return r * (1f + (cover - 1f) * open.pow(1.4f))
    }

    /**
     * The shape's outline as x, y pairs. [size] 1 is its resting size (it springs in from
     * nothing); [open] grows it, turning slightly, until it's past every corner of the screen.
     */
    fun outline(kind: String, w: Float, h: Float, open: Float, size: Float = 1f): FloatArray {
        val cx = centreX(w)
        val cy = centreY(h)
        val grown = grown(w, h, open) * size
        val n = 180
        val out = FloatArray(n * 2)
        val turn = if (kind == "arch") 0f else open * 0.5f
        for (i in 0 until n) {
            val a = 2f * PI.toFloat() * i / n
            val x: Float
            val y: Float
            if (kind == "arch") {
                // A window: round at the top, gently rounded corners at the bottom.
                val c = cos(a); val s = sin(a)
                val p = if (s < 0f) 1f else 0.22f // superellipse exponent: 1 = circle
                x = 0.86f * (if (c < 0) -1f else 1f) * kotlin.math.abs(c).pow(p)
                y = (if (s < 0) -1f else 1f) * kotlin.math.abs(s).pow(p)
            } else {
                val d = when (kind) {
                    "flower" -> 0.955f + 0.045f * cos(6f * a)
                    "cookie" -> 0.97f + 0.03f * cos(12f * a)
                    "clover" -> 0.89f + 0.11f * cos(4f * a)
                    else -> 1f
                }
                // Measured from straight up, so a petal always points at the clock.
                val t = a - PI.toFloat() / 2f + turn
                x = d * cos(t)
                y = d * sin(t)
            }
            out[i * 2] = cx + x * grown
            out[i * 2 + 1] = cy + y * grown
        }
        return out
    }

    /** The plain colour round the shape: the photo's own background, slightly lifted. */
    fun surround(rgb: Int): Int {
        val r = rgb shr 16 and 255; val g = rgb shr 8 and 255; val b = rgb and 255
        val light = 0.2126f * r + 0.7152f * g + 0.0722f * b > 150f
        fun c(v: Int) = if (light) (v * 0.92f).toInt() else (v + (255 - v) * 0.075f).toInt()
        return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }

    /** Bounces a little past full size when the screen wakes. [t] 0…1. */
    fun arrive(t: Float): Float {
        val u = t.coerceIn(0f, 1f) - 1f
        return 1f + 2.2f * u * u * u + 1.2f * u * u
    }
}
