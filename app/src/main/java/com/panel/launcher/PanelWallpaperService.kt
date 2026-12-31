package com.panel.launcher

import android.app.KeyguardManager
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.text.TextPaint
import android.text.TextUtils
import android.view.SurfaceHolder
import com.panel.launcher.data.CalEvent
import com.panel.launcher.data.CalendarRepository
import com.panel.launcher.data.CustomWallpaper
import com.panel.launcher.data.Prefs
import com.panel.launcher.data.TiltSensor
import com.panel.launcher.data.Weather
import com.panel.launcher.data.WeatherRepository
import com.panel.launcher.data.filterUpNext
import com.panel.launcher.ui.Fmt
import com.panel.launcher.ui.LockScene
import com.panel.launcher.ui.livingWallpaperMatrix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * Panel's photo as a real Android live wallpaper, so the lock screen gets the same tilt, weather
 * and sun colouring as Panel's home screen. Android draws its own clock and notifications on top.
 * It only works while visible, and only redraws when something is actually moving.
 */
class PanelWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = PanelEngine()

    companion object {
        fun component(ctx: Context) = ComponentName(ctx, PanelWallpaperService::class.java)

        /** Whether Panel's live wallpaper is in use on the home or lock screen. */
        fun isActive(ctx: Context): Boolean = onHome(ctx) || onLockScreen(ctx)

        private fun onHome(ctx: Context) = runCatching {
            WallpaperManager.getInstance(ctx).wallpaperInfo?.packageName == ctx.packageName
        }.getOrDefault(false)

        /** Whether the lock screen shows it: set there directly, or shared with the home screen. */
        fun onLockScreen(ctx: Context): Boolean = runCatching {
            val wm = WallpaperManager.getInstance(ctx)
            val ownLockWallpaper = wm.getWallpaperId(WallpaperManager.FLAG_LOCK) >= 0
            when {
                !ownLockWallpaper -> onHome(ctx)
                Build.VERSION.SDK_INT >= 34 ->
                    wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.packageName == ctx.packageName
                else -> false // before Android 14 a separate lock wallpaper is always a still picture
            }
        }.getOrDefault(false)
    }

    private inner class PanelEngine : Engine() {
        private val ctx: Context = this@PanelWallpaperService
        private val density = resources.displayMetrics.density
        private val handler = Handler(Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val keyguard = ctx.getSystemService(KeyguardManager::class.java)
        private val tilt = TiltSensor.get(ctx)

        private var prefs = Prefs(ctx)
        private var photo: Bitmap? = null
        private var layers: com.panel.launcher.data.PhotoLayers? = null
        private var weather: Weather? = null
        private var next: CalEvent? = null
        private var showing = false
        private var width = 0
        private var height = 0
        private var infoAlpha = 0f
        private var surround = 0
        /** When the shape started springing in, as the screen woke (uptime ms). */
        private var arrivedAt = 0L
        private var lastX = 0f
        private var lastY = 0f
        private var lastMinute = -1L

        private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("google-sans-text", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        private val matrix = Matrix()
        private val framePath = android.graphics.Path()
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lightPaint = Paint().apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
        }

        private val frame = object : Runnable {
            override fun run() {
                if (!showing) return
                if (needsRedraw()) draw()
                handler.postDelayed(this, if (animating()) 8L else if (moving()) 33L else if (LockScene.closed) 100L else 1_000L)
            }
        }

        private val unlocked = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { openShape(); kick() }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(false)
            // Unlocking is a protected system broadcast; used to fade the lock-screen text away.
            androidx.core.content.ContextCompat.registerReceiver(
                ctx, unlocked, IntentFilter(Intent.ACTION_USER_PRESENT),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            // Reload whenever the photo changes in Panel (also runs once now).
            scope.launch {
                CustomWallpaper.version.collect {
                    photo = CustomWallpaper.load(ctx)
                    layers = runCatching { com.panel.launcher.data.LivingPhoto.load(ctx) }.getOrNull()
                    surround = photo?.let { LockScene.surround(com.panel.launcher.data.LivingPhoto.edgeColour(it)) } ?: 0
                    if (Build.VERSION.SDK_INT >= 27) notifyColorsChanged()
                    if (showing) closeShape()
                    draw()
                }
            }
        }

        override fun onDestroy() {
            showing = false
            handler.removeCallbacksAndMessages(null)
            tilt.stop(this)
            scope.cancel()
            runCatching { ctx.unregisterReceiver(unlocked) }
            super.onDestroy()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder?, format: Int, w: Int, h: Int) {
            super.onSurfaceChanged(holder, format, w, h)
            width = w
            height = h
            draw()
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder?) {
            super.onSurfaceRedrawNeeded(holder)
            draw()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            showing = visible
            handler.removeCallbacks(frame)
            if (!visible) { tilt.stop(this); return }
            // Settings, weather and events may have changed since we were last on screen.
            prefs = Prefs(ctx)
            weather = Weather.fromJson(prefs.weatherCache)
                ?.takeIf { System.currentTimeMillis() - it.fetchedAt < 3 * 60 * 60_000L }
            if (prefs.motionEffects) tilt.start(this)
            closeShape()
            infoAlpha = if (infoWanted()) 1f else 0f
            next = null
            if (prefs.lockInfo) scope.launch {
                next = prefs.filterUpNext(CalendarRepository.upcoming(ctx, days = 2)).firstOrNull { !it.allDay }
                draw()
            }
            draw()
            handler.post(frame)
        }

        /** Gives Android (and Panel) the photo's colours, so the lock-screen clock stays readable. */
        override fun onComputeColors(): WallpaperColors? {
            if (Build.VERSION.SDK_INT < 27) return null
            return photo?.let { WallpaperColors.fromBitmap(it) }
        }

        /** Sent by Android; the unlock signal arrives as the lock screen starts to leave. */
        override fun onCommand(action: String?, x: Int, y: Int, z: Int, extras: android.os.Bundle?, resultRequested: Boolean): android.os.Bundle? {
            if (action == "android.wallpaper.keyguardgoingaway") { openShape(); kick() }
            return super.onCommand(action, x, y, z, extras, resultRequested)
        }

        // -------------------------------------------------------------- the lock screen's shape

        private fun closeShape() {
            if (isPreview || prefs.lockShape == "none" || photo == null || keyguard?.isKeyguardLocked != true) return
            val now = SystemClock.uptimeMillis()
            val before = LockScene.closed
            LockScene.close(now)
            if (LockScene.closed && !before) arrivedAt = now
        }

        private fun openShape() {
            if (LockScene.closed) LockScene.open(SystemClock.uptimeMillis())
        }

        private fun animating(): Boolean {
            val now = SystemClock.uptimeMillis()
            return (LockScene.closed && now - arrivedAt < 600L) || (!LockScene.closed && LockScene.progress(now) < 1f)
        }

        // -------------------------------------------------------------- when to draw

        private fun kick() {
            handler.removeCallbacks(frame)
            handler.post(frame)
        }

        private fun infoWanted() = prefs.lockInfo && keyguard?.isKeyguardLocked == true
        private fun weatherKind(): Int = if (prefs.liveWeather) kindOf(weather?.code ?: -1) else 0
        private fun moving() = prefs.motionEffects || weatherKind() != 0 || fading()
        private fun fading() = abs(infoAlpha - (if (infoWanted()) 1f else 0f)) > 0.01f

        private var settled = true

        private fun needsRedraw(): Boolean {
            val t = tilt.tilt.value
            val minute = System.currentTimeMillis() / 60_000
            // In case Android didn't say it was unlocking.
            if (LockScene.closed && keyguard?.isKeyguardLocked == false) openShape()
            if (animating()) { settled = false; return true }
            if (!settled) { settled = true; return true } // one last frame, fully at rest
            return weatherKind() != 0 || fading() || minute != lastMinute ||
                abs(t.x - lastX) > 0.003f || abs(t.y - lastY) > 0.003f
        }

        // -------------------------------------------------------------- drawing

        private fun draw() {
            if (width == 0 || height == 0) return
            val holder = surfaceHolder ?: return
            if (!holder.surface.isValid) return
            val canvas = runCatching { holder.lockHardwareCanvas() }.getOrNull() ?: return
            try {
                render(canvas)
            } finally {
                runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }

        private fun render(canvas: Canvas) {
            val now = System.currentTimeMillis()
            lastMinute = now / 60_000
            val t = tilt.tilt.value
            lastX = t.x
            lastY = t.y
            val target = if (infoWanted()) 1f else 0f
            infoAlpha += (target - infoAlpha) * 0.2f

            val sun = if (prefs.livingWallpaper) {
                livingWallpaperMatrix(now, weather?.sunrise ?: 0L, weather?.sunset ?: 0L)
            } else null
            photoPaint.colorFilter = sun?.let { ColorMatrixColorFilter(ColorMatrix(it)) }

            val clock = SystemClock.uptimeMillis()
            val shaped = photo != null && prefs.lockShape != "none"
            // The preview in Android's wallpaper picker shows the shape too.
            val open = if (!shaped) 1f else if (isPreview) 0f else LockScene.progress(clock)
            val bmp = photo
            val split = layers?.takeIf { prefs.livingPhoto }
            if (bmp != null) {
                // Same framing and tilt as Panel's home screen, so unlocking doesn't jump.
                canvas.drawColor(Color.BLACK)
                val zoom = CustomWallpaper.ZOOM
                val s = max(width / bmp.width.toFloat(), height / bmp.height.toFloat()) * zoom
                val shift = minOf(18f * density, width * (zoom - 1f) / 2f)
                val framed = canvas.save()
                val f = LockScene.framing(
                    width.toFloat(), height.toFloat(), bmp.width * s, bmp.height * s, split?.subject, 18f * density, open,
                )
                canvas.translate(f.dx, f.dy)
                canvas.scale(f.scale, f.scale, width / 2f, height / 2f)
                fun place(amount: Float) {
                    matrix.setScale(s, s)
                    matrix.postTranslate(
                        (width - bmp.width * s) / 2f - t.x * shift * amount,
                        (height - bmp.height * s) / 2f + t.y * shift * amount,
                    )
                }
                if (split == null) {
                    place(com.panel.launcher.ui.FRONT_SHIFT)
                    canvas.drawBitmap(bmp, matrix, photoPaint)
                } else {
                    // Background, weather, then the people with the light on them.
                    place(com.panel.launcher.ui.BACK_SHIFT)
                    canvas.drawBitmap(split.back, matrix, photoPaint)
                    drawWeather(canvas)
                    place(com.panel.launcher.ui.FRONT_SHIFT)
                    val layer = canvas.saveLayer(null, null)
                    canvas.drawBitmap(split.front, matrix, photoPaint)
                    if (prefs.livingWallpaper) drawLight(canvas, now)
                    canvas.restoreToCount(layer)
                }
                canvas.restoreToCount(framed)
            } else {
                photoPaint.shader = LinearGradient(
                    0f, 0f, 0f, height.toFloat(), Color.rgb(38, 50, 78), Color.rgb(12, 14, 22), Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), photoPaint)
                photoPaint.shader = null
            }
            if (bmp == null || split == null) drawWeather(canvas)
            if (open < 1f) {
                val size = if (open > 0f || isPreview) 1f else LockScene.arrive((clock - arrivedAt) / 600f)
                val o = LockScene.outline(prefs.lockShape, width.toFloat(), height.toFloat(), open, size)
                framePath.rewind()
                framePath.fillType = android.graphics.Path.FillType.EVEN_ODD
                framePath.addRect(0f, 0f, width.toFloat(), height.toFloat(), android.graphics.Path.Direction.CW)
                framePath.moveTo(o[0], o[1])
                for (i in 1 until o.size / 2) framePath.lineTo(o[i * 2], o[i * 2 + 1])
                framePath.close()
                framePaint.color = surround
                framePaint.colorFilter = photoPaint.colorFilter
                canvas.drawPath(framePath, framePaint)
            }
            if (infoAlpha > 0.02f) drawInfo(canvas, now)
        }

        /** The same sun or moon light as on Panel's home screen. */
        private fun drawLight(canvas: Canvas, now: Long) {
            val l = com.panel.launcher.ui.sceneLight(now, weather?.sunrise ?: 0L, weather?.sunset ?: 0L, weather?.code ?: -1)
            val w = width.toFloat()
            val h = height.toFloat()
            fun tint(rgb: Int, a: Float) = Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), Color.red(rgb), Color.green(rgb), Color.blue(rgb))
            val x = w * l.x
            val far = if (l.x < 0.5f) w else 0f
            lightPaint.shader = LinearGradient(
                x, 0f, if (abs(far - x) < 1f) far + 1f else far, 0f,
                Color.TRANSPARENT, tint(0, l.shade * (0.4f + 1.2f * abs(l.x - 0.5f))), Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, lightPaint)
            lightPaint.shader = RadialGradient(
                x, h * l.y, h * 0.62f,
                intArrayOf(tint(l.rgb, l.glow), tint(l.rgb, l.glow * 0.35f), tint(l.rgb, 0f)), null, Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, lightPaint)
        }

        private fun kindOf(code: Int) = when (code) {
            in 51..57 -> 1            // drizzle
            in 61..67, in 80..82 -> 2 // rain
            in 71..77, 85, 86 -> 3    // snow
            45, 48 -> 4               // fog
            in 95..99 -> 5            // storm
            else -> 0
        }

        private fun rnd(i: Int, salt: Int): Float {
            var x = i * 374761393 + salt * 668265263
            x = (x xor (x ushr 13)) * 1274126177
            return ((x xor (x ushr 16)) and 0xFFFFFF) / 16777215f
        }

        private fun drawWeather(canvas: Canvas) {
            val kind = weatherKind()
            if (kind == 0) return
            val time = (SystemClock.uptimeMillis() % 3_600_000L) / 1000f
            val heavy = weather?.code in setOf(65, 67, 82, 75, 86, 97, 99)
            val w = width.toFloat()
            val h = height.toFloat()
            val tint = if (isLightAt(0.3f)) Color.rgb(58, 74, 90) else Color.WHITE
            fxPaint.shader = null
            fxPaint.color = tint
            when (kind) {
                1, 2, 5 -> {
                    val len = if (kind == 1) h * 0.018f else h * 0.035f
                    val speed = if (kind == 1) 0.55f else 1.1f
                    fxPaint.strokeWidth = if (kind == 1) 1.5f else 2.2f
                    for (i in 0 until if (kind == 1) 40 else if (heavy) 110 else 70) {
                        val y = ((time * speed * (0.7f + 0.6f * rnd(i, 1)) * h + rnd(i, 2) * h) % (h + len)) - len
                        val x = (rnd(i, 3) * w + y * 0.12f + w) % w
                        fxPaint.alpha = ((0.18f + 0.22f * rnd(i, 4)) * 255).toInt()
                        canvas.drawLine(x, y, x + len * 0.12f, y + len, fxPaint)
                    }
                }
                3 -> for (i in 0 until if (heavy) 90 else 55) {
                    val y = (time * (0.06f + 0.08f * rnd(i, 1)) * h + rnd(i, 2) * h) % h
                    val x = rnd(i, 3) * w + sin(time * (0.6f + rnd(i, 5)) + i) * w * 0.02f
                    fxPaint.alpha = ((0.35f + 0.35f * rnd(i, 6)) * 255).toInt()
                    canvas.drawCircle(x, y, 2f + 3.5f * rnd(i, 4), fxPaint)
                }
                4 -> for (i in 0 until 4) {
                    val cx = ((rnd(i, 1) * w + time * w * (0.012f + 0.01f * i)) % (w * 1.6f)) - w * 0.3f
                    val cy = h * (0.2f + 0.2f * i)
                    val r = w * (0.5f + 0.2f * rnd(i, 2))
                    fxPaint.alpha = 255
                    fxPaint.shader = RadialGradient(
                        cx, cy, r, Color.argb(32, Color.red(tint), Color.green(tint), Color.blue(tint)),
                        Color.TRANSPARENT, Shader.TileMode.CLAMP,
                    )
                    canvas.drawCircle(cx, cy, r, fxPaint)
                }
            }
        }

        /** Whether the photo is light around this height (0 = top, 1 = bottom). */
        private fun isLightAt(fraction: Float): Boolean {
            val b = photo ?: return false
            val y = (b.height * fraction).toInt().coerceIn(0, b.height - 1)
            var sum = 0f
            for (i in 1..8) {
                val c = b.getPixel(b.width * i / 9, y)
                sum += (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
            }
            return sum / 8 > 0.6f
        }

        /** Optional weather and next event, only while the phone is locked. */
        private fun drawInfo(canvas: Canvas, now: Long) {
            val lines = listOfNotNull(
                weather?.let { "${WeatherRepository.emoji(it.code, it.isDay)}  ${Fmt.temp(it.tempC, prefs.fahrenheit)}  ${WeatherRepository.describe(it.code)}" },
                next?.takeIf { it.end > now }?.let { "${it.title} · ${Fmt.relative(ctx, it, now)}" },
            )
            if (lines.isEmpty()) return
            // Below the shape, if there is one.
            val at = max(prefs.lockInfoPosition / 100f, if (LockScene.closed) 0.76f else 0f)
            val light = isLightAt(at)
            textPaint.color = if (light) Color.rgb(28, 28, 30) else Color.WHITE
            textPaint.alpha = (infoAlpha * 235).toInt().coerceIn(0, 255)
            textPaint.setShadowLayer(8f, 0f, 1f, if (light) Color.argb(120, 255, 255, 255) else Color.argb(130, 0, 0, 0))
            textPaint.textSize = 17f * resources.displayMetrics.scaledDensity
            var y = height * at
            lines.forEach { line ->
                val fitted = TextUtils.ellipsize(line, textPaint, width - 48f * density, TextUtils.TruncateAt.END)
                canvas.drawText(fitted.toString(), width / 2f, y, textPaint)
                y += textPaint.textSize * 1.5f
            }
        }
    }
}
