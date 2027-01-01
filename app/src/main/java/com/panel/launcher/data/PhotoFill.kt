package com.panel.launcher.data

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Plain pixel maths for splitting a photo into layers (no Android classes, so it's easy to test). */
object PhotoFill {
    /** Grows the covered area of [mask] (0…1, row by row) by [r] pixels, giving 0 or 1. */
    fun grow(mask: FloatArray, w: Int, h: Int, r: Int, from: Float = 0.04f): FloatArray {
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var hit = false
            var dy = -r
            while (dy <= r && !hit) {
                val yy = y + dy
                if (yy in 0 until h) for (xx in maxOf(0, x - r)..minOf(w - 1, x + r)) {
                    if (mask[yy * w + xx] > from) { hit = true; break }
                }
                dy++
            }
            out[y * w + x] = if (hit) 1f else 0f
        }
        return out
    }

    /**
     * Imagines what's behind the covered pixels: averages the visible surroundings at coarser and
     * coarser scales, then fills the hole back in from those, giving a smooth continuation.
     */
    fun behind(rgb: IntArray, covered: FloatArray, w: Int, h: Int): IntArray {
        class Level(val w: Int, val h: Int) {
            val c = Array(3) { FloatArray(w * h) }
            val weight = FloatArray(w * h)
        }
        val base = Level(w, h)
        for (i in 0 until w * h) {
            val a = 1f - covered[i].coerceIn(0f, 1f)
            base.weight[i] = a
            for (k in 0..2) base.c[k][i] = ((rgb[i] shr (16 - 8 * k)) and 0xFF).toFloat()
        }
        val levels = mutableListOf(base)
        while (levels.last().let { it.w > 1 || it.h > 1 }) {
            val p = levels.last()
            val n = Level((p.w + 1) / 2, (p.h + 1) / 2)
            for (y in 0 until n.h) for (x in 0 until n.w) {
                var sum = 0f
                val acc = FloatArray(3)
                for (yy in y * 2..minOf(p.h - 1, y * 2 + 1)) for (xx in x * 2..minOf(p.w - 1, x * 2 + 1)) {
                    val j = yy * p.w + xx
                    sum += p.weight[j]
                    for (k in 0..2) acc[k] += p.c[k][j] * p.weight[j]
                }
                val i = y * n.w + x
                n.weight[i] = minOf(1f, sum)
                for (k in 0..2) n.c[k][i] = if (sum > 0f) acc[k] / sum else 0f
            }
            levels += n
        }
        for (l in levels.size - 2 downTo 0) {
            val fine = levels[l]
            val coarse = levels[l + 1]
            for (y in 0 until fine.h) for (x in 0 until fine.w) {
                val i = y * fine.w + x
                val a = fine.weight[i]
                if (a >= 1f) continue
                // Smoothly read the coarser level.
                val fx = ((x + 0.5f) / 2f - 0.5f).coerceIn(0f, coarse.w - 1f)
                val fy = ((y + 0.5f) / 2f - 0.5f).coerceIn(0f, coarse.h - 1f)
                val x0 = fx.toInt(); val y0 = fy.toInt()
                val x1 = minOf(x0 + 1, coarse.w - 1); val y1 = minOf(y0 + 1, coarse.h - 1)
                val tx = fx - x0; val ty = fy - y0
                for (k in 0..2) {
                    val c = coarse.c[k]
                    val top = c[y0 * coarse.w + x0] * (1 - tx) + c[y0 * coarse.w + x1] * tx
                    val bottom = c[y1 * coarse.w + x0] * (1 - tx) + c[y1 * coarse.w + x1] * tx
                    fine.c[k][i] = fine.c[k][i] * a + (top * (1 - ty) + bottom * ty) * (1 - a)
                }
                fine.weight[i] = 1f
            }
        }
        return IntArray(w * h) { i ->
            fun ch(k: Int) = (base.c[k][i] + 0.5f).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (ch(0) shl 16) or (ch(1) shl 8) or ch(2)
        }
    }

    /** Left, top, right and bottom of the subject, as fractions of the photo; null if it's empty. */
    fun bounds(mask: FloatArray, w: Int, h: Int): FloatArray? {
        // Ignore stray specks: a row or column counts once a fair bit of it is covered.
        val cols = (0 until w).filter { x -> (0 until h).count { mask[it * w + x] > 0.5f } > h * 0.02f }
        val rows = (0 until h).filter { y -> (0 until w).count { mask[y * w + it] > 0.5f } > w * 0.02f }
        if (cols.isEmpty() || rows.isEmpty()) return null
        return floatArrayOf(cols.first() / w.toFloat(), rows.first() / h.toFloat(), (cols.last() + 1f) / w, (rows.last() + 1f) / h)
    }

    /**
     * The upper outline of the subject, as [n] heights from left to right (0 = top of the photo,
     * 1 = bottom), or -1 where there's nothing. Rain splashes and snow settles along it.
     */
    fun skyline(mask: FloatArray, w: Int, h: Int, n: Int): FloatArray = FloatArray(n) { i ->
        val x = ((i + 0.5f) * w / n).toInt().coerceIn(0, w - 1)
        val y = (0 until h).firstOrNull { mask[it * w + x] > 0.5f }
        if (y == null) return@FloatArray -1f
        // Where the edge really crosses between this pixel and the one above, not just which pixel.
        val here = mask[y * w + x]
        val above = if (y > 0) mask[(y - 1) * w + x] else here
        val part = if (here > above) (here - 0.5f) / (here - above) else 0f
        (y + 0.5f - part).coerceAtLeast(0f) / h
    }

    /** A bank of snow: a smooth line to rest on ([y]) and how deep it is there (0…1), at each [x]. */
    class Drift(val x: FloatArray, val y: FloatArray, val depth: FloatArray)

    /**
     * Where snow settles along a [skyline], in the units of a [width] x [height] photo. Hair and
     * pixel steps are smoothed away, and each bank thins out gradually as the outline gets steep.
     */
    fun drifts(skyline: FloatArray, width: Float, height: Float): List<Drift> {
        val step = width / skyline.size
        val out = mutableListOf<Drift>()
        var i = 0
        while (i < skyline.size) {
            if (skyline[i] < 0f) { i++; continue }
            // One unbroken stretch: stop where the outline jumps from one person to another.
            val from = i++
            while (i < skyline.size && skyline[i] >= 0f && abs(skyline[i] - skyline[i - 1]) * height < step * 5f) i++
            val n = i - from
            if (n < 8) continue
            val y = blur(FloatArray(n) { skyline[from + it] * height }, 3f)
            val flat = FloatArray(n) { k ->
                val a = maxOf(0, k - 1)
                val b = minOf(n - 1, k + 1)
                val slope = abs(y[b] - y[a]) / ((b - a) * step)
                val t = ((1.7f - slope) / 1.3f).coerceIn(0f, 1f)
                val ends = (minOf(k, n - 1 - k) / 7f).coerceIn(0f, 1f)
                t * t * (3f - 2f * t) * ends
            }
            val depth = blur(flat, 2.5f)
            // Pick out each separate bank.
            var k = 0
            while (k < n) {
                if (depth[k] < 0.03f) { k++; continue }
                val start = k
                while (k < n && depth[k] >= 0.03f) k++
                val size = k - start
                if (size < 8 || (start until k).maxOf { depth[it] } < 0.3f) continue
                out += Drift(
                    FloatArray(size) { (from + start + it + 0.5f) * step },
                    FloatArray(size) { y[start + it] },
                    FloatArray(size) {
                        // Meets the outline at both ends, and is a little uneven in between.
                        val edge = (minOf(it, size - 1 - it) / 5f).coerceIn(0f, 1f)
                        val lumps = 0.84f + 0.16f * sin(it * 0.45f) * sin(it * 0.19f + 1f)
                        // An even layer that only thins near its ends, rather than a peak.
                        sqrt(depth[start + it]) * edge * (2f - edge) * lumps
                    },
                )
            }
        }
        return out
    }

    /**
     * Loose flakes caught in the hair under [d]: x, y, radius and strength for
     * each, in multiples of [unit] from the resting line. Always the same flakes for the same bank.
     */
    fun flakes(d: Drift, unit: Float): FloatArray {
        val random = java.util.Random(d.x.size * 31L + d.x[0].toLong())
        val each = 10
        val out = FloatArray(d.x.size * each * 4)
        var o = 0
        for (k in d.x.indices) for (j in 0 until each) {
            val gap = if (k + 1 < d.x.size) d.x[k + 1] - d.x[k] else 0f
            val t = random.nextFloat()
            // Mostly close to the snow, thinning out further down.
            val down = random.nextFloat() * random.nextFloat() * 2f
            out[o++] = d.x[k] + gap * t
            out[o++] = d.y[k] + down * unit * d.depth[k]
            out[o++] = (0.06f + 0.11f * random.nextFloat()) * unit
            out[o++] = d.depth[k] * (1f - down / 2.2f).coerceIn(0f, 1f) * 0.85f
        }
        return out
    }

    /** Gaussian smoothing that doesn't pull the ends in. */
    private fun blur(v: FloatArray, sigma: Float): FloatArray {
        val r = (sigma * 3f).toInt()
        return FloatArray(v.size) { i ->
            var sum = 0f
            var total = 0f
            // The same reach on both sides, so a slope keeps its height right up to the end.
            val reach = minOf(r, i, v.size - 1 - i)
            for (d in -reach..reach) {
                val w = exp(-d * d / (2f * sigma * sigma))
                sum += v[i + d] * w
                total += w
            }
            sum / total
        }
    }
}
