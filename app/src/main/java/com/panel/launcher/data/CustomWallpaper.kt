package com.panel.launcher.data

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/** A wallpaper photo that Panel keeps and draws itself, on home and in the live wallpaper. */
object CustomWallpaper {
    /** Bumped whenever the photo changes, so the live wallpaper reloads it. */
    val version = kotlinx.coroutines.flow.MutableStateFlow(0)

    private fun wallFile(ctx: Context) = File(ctx.filesDir, "wallpaper.jpg")

    suspend fun load(ctx: Context): Bitmap? = withContext(Dispatchers.IO) {
        // Left over from the old depth-effect clock.
        File(ctx.filesDir, "wallpaper_subject.png").delete()
        wallFile(ctx).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    }

    /** Copies the picked photo into app storage, scaled to a sensible size. */
    suspend fun import(ctx: Context, uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        val maxSide = 2400
        val source = ImageDecoder.createSource(ctx.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val scale = maxSide.toFloat() / max(w, h)
            if (scale < 1f) decoder.setTargetSize((w * scale).toInt(), (h * scale).toInt())
        }
        wallFile(ctx).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        LivingPhoto.clear(ctx)
        version.value++
        bmp
    }

    fun clear(ctx: Context) {
        wallFile(ctx).delete()
        LivingPhoto.clear(ctx)
        version.value++
    }

    /** Optionally also use the photo as the phone's own wallpaper (home + lock screen). */
    suspend fun setAsSystemWallpaper(ctx: Context, bmp: Bitmap) = withContext(Dispatchers.IO) {
        WallpaperManager.getInstance(ctx).setBitmap(
            bmp, null, true, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK,
        )
    }
}
