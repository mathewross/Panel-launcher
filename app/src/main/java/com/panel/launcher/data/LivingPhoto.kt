package com.panel.launcher.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max

/** The wallpaper photo split in two, so weather can fall between the background and the people. */
class PhotoLayers(
    /** The photo with its subject removed and the gap filled in. */
    val back: Bitmap,
    /** Just the subject, on a transparent background, the same size as the photo. */
    val front: Bitmap,
    /** The subject's upper outline; see [PhotoFill.skyline]. */
    val skyline: FloatArray,
    /** Where the subject is; see [PhotoFill.bounds]. */
    val subject: FloatArray?,
)

/**
 * Splits the Panel photo into layers, entirely on the phone. Home and the live wallpaper share one
 * copy in memory.
 */
object LivingPhoto {
    private const val CELL = 8 // the gap is filled in at an eighth of the photo's size
    const val SAMPLES = 180

    private fun frontFile(ctx: Context) = File(ctx.filesDir, "photo_front.png")
    private fun backFile(ctx: Context) = File(ctx.filesDir, "photo_back.jpg")
    private fun noneFile(ctx: Context) = File(ctx.filesDir, "photo_no_subject")

    private val lock = Mutex()
    private var cached: PhotoLayers? = null

    fun clear(ctx: Context) {
        cached = null
        frontFile(ctx).delete(); backFile(ctx).delete(); noneFile(ctx).delete()
    }

    /** Whether this photo has been looked at already and has no clear subject. */
    fun hasNoSubject(ctx: Context) = noneFile(ctx).exists()

    /** The saved layers, or null if they haven't been made yet. */
    suspend fun load(ctx: Context): PhotoLayers? = lock.withLock {
        cached ?: withContext(Dispatchers.IO) {
            if (!frontFile(ctx).exists() || !backFile(ctx).exists()) return@withContext null
            val front = BitmapFactory.decodeFile(frontFile(ctx).path) ?: return@withContext null
            val back = BitmapFactory.decodeFile(backFile(ctx).path) ?: return@withContext null
            val (mask, w, h) = maskOf(front)
            PhotoLayers(back, front, PhotoFill.skyline(mask, w, h, SAMPLES), PhotoFill.bounds(mask, w, h))
        }?.also { cached = it }
    }

    /**
     * Cuts out the subject and fills in behind it. Null if there's no clear subject; throws if the
     * cut-out model isn't available yet.
     */
    suspend fun make(ctx: Context, photo: Bitmap): PhotoLayers? {
        val front = cutOut(photo)
        val layers = withContext(Dispatchers.Default) {
            if (front == null) return@withContext null
            val (mask, w, h) = maskOf(front)
            val share = mask.count { it > 0.5f } / mask.size.toFloat()
            if (share < 0.01f || share > 0.9f) return@withContext null
            PhotoLayers(fillBehind(photo, mask, w, h), front, PhotoFill.skyline(mask, w, h, SAMPLES), PhotoFill.bounds(mask, w, h))
        }
        lock.withLock {
            withContext(Dispatchers.IO) {
                if (layers == null) noneFile(ctx).createNewFile() else {
                    frontFile(ctx).outputStream().use { layers.front.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    backFile(ctx).outputStream().use { layers.back.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                }
            }
            cached = layers
        }
        return layers
    }

    /** The photo's background colour: the middle value along its top and upper sides. */
    fun edgeColour(photo: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(photo, 24, 48, true)
        val px = (0 until 24).map { small.getPixel(it, 1) } +
            (0 until 24).flatMap { listOf(small.getPixel(0, it), small.getPixel(23, it)) }
        fun mid(part: (Int) -> Int) = px.map(part).sorted()[px.size / 2]
        return Color.rgb(mid(Color::red), mid(Color::green), mid(Color::blue))
    }

    private fun maskOf(front: Bitmap): Triple<FloatArray, Int, Int> {
        val w = max(1, front.width / CELL)
        val h = max(1, front.height / CELL)
        val small = Bitmap.createScaledBitmap(front, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        return Triple(FloatArray(w * h) { Color.alpha(px[it]) / 255f }, w, h)
    }

    private fun fillBehind(photo: Bitmap, mask: FloatArray, w: Int, h: Int): Bitmap {
        val small = Bitmap.createScaledBitmap(photo, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        val covered = PhotoFill.grow(mask, w, h, 1)
        val fill = Bitmap.createBitmap(PhotoFill.behind(px, covered, w, h), w, h, Bitmap.Config.ARGB_8888)
        val hole = Bitmap.createBitmap(IntArray(w * h) { if (covered[it] > 0f) Color.BLACK else 0 }, w, h, Bitmap.Config.ARGB_8888)
        val out = photo.copy(Bitmap.Config.ARGB_8888, true)
        val all = Rect(0, 0, out.width, out.height)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        Canvas(out).apply {
            // Only the hole is replaced (with a soft edge); the rest of the photo stays sharp.
            val layer = saveLayer(null, null)
            drawBitmap(fill, null, all, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            drawBitmap(hole, null, all, paint)
            restoreToCount(layer)
        }
        return out
    }

    /** The subject at the photo's full size, or null if there isn't one. */
    private suspend fun cutOut(photo: Bitmap): Bitmap? = withContext(Dispatchers.Default) {
        val scale = 1280f / max(photo.width, photo.height)
        val input = if (scale < 1f) {
            Bitmap.createScaledBitmap(photo, (photo.width * scale).toInt(), (photo.height * scale).toInt(), true)
        } else photo
        val segmenter = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundBitmap().build())
        try {
            // The model comes from Google Play services; the first use may wait for its download.
            var problem: Throwable? = null
            repeat(12) {
                val result = runCatching { segmenter.process(InputImage.fromBitmap(input, 0)).await() }
                if (result.isSuccess) {
                    val fg = result.getOrNull()?.foregroundBitmap ?: return@withContext null
                    return@withContext if (fg.width == photo.width && fg.height == photo.height) fg
                    else Bitmap.createScaledBitmap(fg, photo.width, photo.height, true)
                }
                problem = result.exceptionOrNull()
                delay(5000)
            }
            throw problem ?: IllegalStateException("Cut-out model unavailable")
        } finally {
            segmenter.close()
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resumeWithException(it) }
    }
}
