package com.panel.launcher

import android.app.AlarmManager
import android.app.Application
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.panel.launcher.data.AppEntry
import com.panel.launcher.data.AppRepository
import com.panel.launcher.data.CalEvent
import com.panel.launcher.data.CalendarRepository
import com.panel.launcher.data.Prefs
import com.panel.launcher.data.Weather
import com.panel.launcher.data.WeatherRepository
import com.panel.launcher.data.filterUpNext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val REQUEST_BIND_WIDGET = 7101
const val REQUEST_CONFIGURE_WIDGET = 7102

/** Marks an empty cell in the home grid. */
const val EMPTY_SLOT = "-"

/** Grid slots holding a folder are "folder:<id>". */
const val FOLDER_PREFIX = "folder:"

/** Which app a header tile should open when the user hasn't chosen one yet. */
enum class PickTarget { WEATHER, CLOCK, CALENDAR }

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    val prefs = Prefs(app)
    val repo = AppRepository(app)

    var apps by mutableStateOf<List<AppEntry>>(emptyList()); private set
    var appsByKey by mutableStateOf<Map<String, AppEntry>>(emptyMap()); private set
    var now by mutableLongStateOf(System.currentTimeMillis()); private set
    var events by mutableStateOf<List<CalEvent>>(emptyList()); private set
    var calendars by mutableStateOf<List<com.panel.launcher.data.CalendarInfo>>(emptyList()); private set

    /** Events from the calendars chosen for "Up next" (Settings › Up next calendars). */
    val upNextEvents: List<CalEvent>
        get() = prefs.filterUpNext(events)

    /** The same calendars, including what has already finished today, for the day ring. */
    val todayEvents: List<CalEvent> get() = prefs.filterUpNext(allEvents)
    private var allEvents by mutableStateOf<List<CalEvent>>(emptyList())

    /** Events for the agenda sheet: everything, unless the agenda is set to follow the same filter. */
    val agendaEvents: List<CalEvent>
        get() = if (prefs.filterAgenda) upNextEvents else events

    fun setCalendarInUpNext(id: Long, show: Boolean) {
        val key = id.toString()
        prefs.upNextHiddenCalendars =
            if (show) prefs.upNextHiddenCalendars - key else (prefs.upNextHiddenCalendars + key).distinct()
    }
    var hasCalendar by mutableStateOf(CalendarRepository.hasPermission(app)); private set
    var weather by mutableStateOf(Weather.fromJson(prefs.weatherCache)); private set
    var weatherLoading by mutableStateOf(false); private set
    var weatherError by mutableStateOf<String?>(null); private set
    var nextAlarm by mutableStateOf<Long?>(null); private set

    // The Panel wallpaper photo
    private var wallpaperBitmap: android.graphics.Bitmap? = null
    var wallpaper by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null); private set
    /** The photo split into background and people; null until it's ready (or if there's nobody). */
    var photoLayers by mutableStateOf<com.panel.launcher.ui.SceneLayers?>(null); private set
    private var layersJob: Job? = null

    /** Loads the photo's layers, making them first if this photo hasn't been split yet. */
    fun preparePhotoLayers() {
        val photo = wallpaperBitmap
        layersJob?.cancel()
        if (photo == null || !prefs.livingPhoto) { photoLayers = null; return }
        layersJob = viewModelScope.launch {
            val saved = runCatching { com.panel.launcher.data.LivingPhoto.load(ctx) }.getOrNull()
            val layers = saved ?: run {
                photoLayers = null
                if (com.panel.launcher.data.LivingPhoto.hasNoSubject(ctx)) {
                    wallpaperStatus = "No clear person or subject found, so this photo stays flat."
                    return@launch
                }
                wallpaperStatus = "Bringing your photo to life… (the first time can take a minute)"
                try {
                    com.panel.launcher.data.LivingPhoto.make(ctx, photo).also {
                        com.panel.launcher.data.CustomWallpaper.version.value++ // the live wallpaper picks it up
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    wallpaperStatus = "Couldn't separate the subject yet (Google Play services is still getting ready). Panel will try again later."
                    return@launch
                }
            }
            wallpaperStatus = if (layers == null) "No clear person or subject found, so this photo stays flat." else null
            photoLayers = layers?.let {
                com.panel.launcher.ui.SceneLayers(it.back.asImageBitmap(), it.front.asImageBitmap(), it.skyline, it.subject)
            }
        }
    }

    // ---- The scene: normally now, but the day ring can look at any time today ----

    /** The time being looked at on the day ring, or null for now. */
    var scrubTime by mutableStateOf<Long?>(null)
    val sceneTime: Long get() = scrubTime ?: now

    /** Weather being tried out from Settings, or null. */
    var previewCode by mutableStateOf<Int?>(null); private set
    /** Bumped when a preview starts, so Settings can close. */
    var previewTick by mutableStateOf(0); private set
    private var previewJob: Job? = null

    fun previewWeather(code: Int) {
        previewJob?.cancel()
        previewCode = code
        previewTick++
        previewJob = viewModelScope.launch { delay(25_000); previewCode = null }
    }

    /** How far the lock screen's shape has opened: 0 = shape only, 1 = the normal home screen. */
    var reveal by androidx.compose.runtime.mutableFloatStateOf(1f); private set
    /** Bumped when there's an opening to follow. */
    var revealTick by mutableStateOf(0); private set

    fun followReveal(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        // Home is showing, so the phone is unlocked: never leave the icons waiting.
        if (com.panel.launcher.ui.LockScene.closed) com.panel.launcher.ui.LockScene.open(now)
        reveal = com.panel.launcher.ui.LockScene.progress(now)
        if (reveal < 1f) { if (!revealing) { revealing = true; revealTick++ } } else revealing = false
        return revealing
    }
    private var revealing = false

    /** Shows the lock screen's shape on home for a moment, then opens it. */
    fun previewLockShape() {
        previewTick++
        com.panel.launcher.ui.LockScene.open(android.os.SystemClock.uptimeMillis(), after = 1_600)
        followReveal()
    }

    /** Weather code for the scene, or -1 if unknown. */
    val sceneCode: Int
        get() = previewCode ?: scrubTime?.let { weather?.hourAt(it)?.code } ?: weather?.code ?: -1

    /** How much snow has settled, 0…1. */
    var snow by mutableStateOf(0f)

    fun isDaylight(t: Long): Boolean {
        val w = weather
        if (scrubTime == null) return w?.isDay ?: true
        return if (w == null || w.sunrise == 0L || w.sunset == 0L) true else t in w.sunrise..w.sunset
    }

    var wallpaperStatus by mutableStateOf<String?>(null); private set

    /** Small blurred copy of whichever wallpaper Panel can see, for frosted-glass surfaces. */
    var glass by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null); private set
    var canReadSystemWallpaper by mutableStateOf(false); private set

    private var glassKey: String? = null

    private fun refreshGlass() {
        val allFiles = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
            android.os.Environment.isExternalStorageManager()
        val wallpaperId = runCatching {
            android.app.WallpaperManager.getInstance(ctx).getWallpaperId(android.app.WallpaperManager.FLAG_SYSTEM)
        }.getOrDefault(0)
        // Only rebuild when the wallpaper (or our access to it) actually changed.
        val key = "${System.identityHashCode(wallpaperBitmap)}-$wallpaperId-$allFiles"
        if (key == glassKey) return
        glassKey = key
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val source = wallpaperBitmap ?: if (allFiles) runCatching {
                @Suppress("MissingPermission")
                val d = android.app.WallpaperManager.getInstance(ctx).drawable
                (d as? android.graphics.drawable.BitmapDrawable)?.bitmap
                    ?: d?.let { androidx.core.graphics.drawable.DrawableCompat.wrap(it) }
                        ?.let { dr -> android.graphics.Bitmap.createBitmap(540, 1170, android.graphics.Bitmap.Config.ARGB_8888)
                            .also { b -> dr.setBounds(0, 0, 540, 1170); dr.draw(android.graphics.Canvas(b)) } }
            }.getOrNull() else null
            val blurred = source?.let { com.panel.launcher.data.GlassSource.from(it).asImageBitmap() }
            launch(kotlinx.coroutines.Dispatchers.Main) {
                canReadSystemWallpaper = allFiles
                glass = blurred
            }
        }
    }

    /** The wallpaper's main colour (Panel photo, or Android's published wallpaper colours). */
    var wallpaperAccent by mutableStateOf(androidx.compose.ui.graphics.Color(0xFF5E7CE2)); private set

    private fun refreshAccent() {
        val own = wallpaperBitmap
        val c: Int? = if (own != null) runCatching {
            // Most colourful of a few averaged regions of the photo.
            val small = android.graphics.Bitmap.createScaledBitmap(own, 8, 8, true)
            (0 until 64).map { small.getPixel(it % 8, it / 8) }
                .maxByOrNull { px -> val hsv = FloatArray(3); android.graphics.Color.colorToHSV(px, hsv); hsv[1] * hsv[2] }
        }.getOrNull() else runCatching {
            android.app.WallpaperManager.getInstance(ctx).getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)
                ?.let { (it.secondaryColor ?: it.primaryColor).toArgb() }
        }.getOrNull()
        c?.let { wallpaperAccent = androidx.compose.ui.graphics.Color(it) }
    }

    /** True when the wallpaper behind the home screen is light, so text and icons should be dark. */
    private var detectedLight by mutableStateOf(false)
    val lightWallpaper: Boolean
        get() = when (prefs.wallpaperTone) {
            "light" -> true
            "dark" -> false
            else -> detectedLight
        }
    private val wallpaperColorsListener =
        android.app.WallpaperManager.OnColorsChangedListener { _, _ -> detectWallpaperTone() }

    // ---------- Music ----------
    var nowPlaying by mutableStateOf<com.panel.launcher.data.NowPlaying?>(null); private set
    private var lastPlayingAt by mutableLongStateOf(0L)
    /** Which view the Up next box shows while music is available. */
    var showMusicTab by mutableStateOf(false)
    var hasNotificationAccess by mutableStateOf(false); private set

    /** Music controls are offered while something plays, and for 10 minutes after it pauses. */
    val musicAvailable: Boolean
        get() {
            val np = nowPlaying ?: return false
            return prefs.showMusic && (np.playing || now - lastPlayingAt < 10 * 60_000)
        }

    val media = com.panel.launcher.data.MediaRepository(app, viewModelScope) { np ->
        val wasPlaying = nowPlaying?.playing == true
        nowPlaying = np
        if (np?.playing == true) {
            lastPlayingAt = System.currentTimeMillis()
            if (!wasPlaying) showMusicTab = true // pop open when playback starts, like Niagara
        }
    }

    // ---------- Notifications (only with the user's opt-in notification access) ----------

    var notifications by mutableStateOf<Map<String, List<com.panel.launcher.data.NotifItem>>>(emptyMap()); private set

    /** What an icon shows when its app has something new: count, who it's from, and a colour. */
    data class Badge(val count: Int, val who: String, val color: androidx.compose.ui.graphics.Color)

    fun notificationsFor(pkg: String): List<com.panel.launcher.data.NotifItem> = notifications[pkg].orEmpty()

    fun badgeFor(app: AppEntry): Badge? {
        if (!prefs.showBadges) return null
        val list = notifications[app.packageName] ?: return null
        if (list.isEmpty()) return null
        val latest = list.first()
        val who = latest.title.ifBlank { latest.text }.take(18)
        return Badge(list.sumOf { it.count }.coerceAtMost(99), who, colorFor(app))
    }

    private val iconColors = HashMap<String, androidx.compose.ui.graphics.Color>()

    /** A vivid version of the icon's main colour, for its glow. */
    fun colorFor(app: AppEntry): androidx.compose.ui.graphics.Color = iconColors.getOrPut(app.key) {
        runCatching {
            val bmp = app.icon.asAndroidBitmap()
            val one = android.graphics.Bitmap.createScaledBitmap(bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false), 6, 6, true)
            var r = 0; var g = 0; var b = 0; var n = 0
            for (y in 0 until 6) for (x in 0 until 6) {
                val c = one.getPixel(x, y)
                val hsv = FloatArray(3); android.graphics.Color.colorToHSV(c, hsv)
                if (hsv[1] < 0.2f || hsv[2] < 0.25f) continue // skip white/grey/black: we want the brand colour
                r += android.graphics.Color.red(c); g += android.graphics.Color.green(c); b += android.graphics.Color.blue(c); n++
            }
            if (n == 0) androidx.compose.ui.graphics.Color(0xFF0A84FF) else {
                val hsv = FloatArray(3)
                android.graphics.Color.colorToHSV(android.graphics.Color.rgb(r / n, g / n, b / n), hsv)
                hsv[1] = (hsv[1] * 1.2f).coerceAtMost(1f); hsv[2] = hsv[2].coerceAtLeast(0.85f)
                androidx.compose.ui.graphics.Color(android.graphics.Color.HSVToColor(hsv))
            }
        }.getOrDefault(androidx.compose.ui.graphics.Color(0xFF0A84FF))
    }

    fun openNotification(item: com.panel.launcher.data.NotifItem) {
        val pi = item.contentIntent
        if (pi == null) { apps.firstOrNull { it.packageName == item.packageName }?.let { launch(it) }; return }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                val opts = android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                    android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                )
                pi.send(ctx, 0, null, null, null, null, opts.toBundle())
            } else pi.send()
        }
        launchTick++
    }

    /** Sends an inline reply through the notification's own reply action (like the shade does). */
    fun replyTo(item: com.panel.launcher.data.NotifItem, text: String): Boolean {
        val action = item.replyAction ?: return false
        val input = action.remoteInputs?.firstOrNull { it.allowFreeFormInput } ?: return false
        return runCatching {
            val intent = android.content.Intent()
            val results = android.os.Bundle().apply { putCharSequence(input.resultKey, text) }
            android.app.RemoteInput.addResultsToIntent(arrayOf(input), intent, results)
            action.actionIntent.send(ctx, 0, intent)
        }.isSuccess
    }

    fun dismissNotification(item: com.panel.launcher.data.NotifItem) = MediaListener.dismiss(item.key)

    fun openNotificationAccess(context: Context) {
        val component = android.content.ComponentName(ctx, MediaListener::class.java)
        val detail = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
        } else null
        if (detail == null || !start(context, detail)) {
            start(context, android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    // ---------- Battery / Wi-Fi / signal ----------

    var status by mutableStateOf(com.panel.launcher.data.DeviceStatus()); private set
    private val batteryReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: android.content.Intent) = refreshStatus()
    }
    private var statusListening = false

    /** Battery/charging/headphones are needed by the status row, smart chips and bedside mode. */
    private val needsStatus get() = prefs.showStatus || prefs.smartChips || prefs.bedsideMode

    private val audioDevices = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>?) = refreshStatus()
        override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>?) = refreshStatus()
    }
    private var audioListening = false

    fun refreshStatus() {
        if (!needsStatus) return
        if (!audioListening) {
            audioListening = true
            runCatching {
                ctx.getSystemService(android.media.AudioManager::class.java)
                    .registerAudioDeviceCallback(audioDevices, android.os.Handler(android.os.Looper.getMainLooper()))
            }
        }
        listenForSignal()
        if (!statusListening) {
            statusListening = true
            androidx.core.content.ContextCompat.registerReceiver(
                ctx, batteryReceiver,
                android.content.IntentFilter().apply {
                    addAction(android.content.Intent.ACTION_BATTERY_CHANGED)
                    addAction(android.net.ConnectivityManager.CONNECTIVITY_ACTION)
                    addAction(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION)
                    addAction(android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                    @Suppress("DEPRECATION")
                    addAction(android.net.wifi.WifiManager.RSSI_CHANGED_ACTION)
                    @Suppress("DEPRECATION")
                    addAction(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION)
                },
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        status = com.panel.launcher.data.DeviceStatus.read(ctx)
    }

    // Live mobile-signal updates (Android 12+), so the bars match the status bar. No permission.
    private var signalCallback: Any? = null

    private fun listenForSignal() {
        if (signalCallback != null || android.os.Build.VERSION.SDK_INT < 31) return
        runCatching {
            val tm = ctx.getSystemService(android.telephony.TelephonyManager::class.java)
            val cb = object : android.telephony.TelephonyCallback(), android.telephony.TelephonyCallback.SignalStrengthsListener {
                override fun onSignalStrengthsChanged(signalStrength: android.telephony.SignalStrength) {
                    if (needsStatus) status = status.copy(cell = signalStrength.level.coerceIn(0, 4))
                }
            }
            tm.registerTelephonyCallback(ctx.mainExecutor, cb)
            signalCallback = cb
        }
    }

    /**
     * Ring → Vibrate → Silent (or Do Not Disturb) → Ring.
     *
     * Ring and vibrate need no permission. On Pixels, when an app asks for Silent, Android turns
     * on Do Not Disturb instead of the volume panel's "Mute" (only the system can pick that).
     * So we first try a plain ringer mute; if the phone doesn't allow it, the third step is
     * honestly Do Not Disturb (needs Modes / Do Not Disturb access, which apps with
     * notification access get automatically).
     */
    fun cycleRinger() {
        val am = ctx.getSystemService(android.media.AudioManager::class.java) ?: return
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        val dndOn = nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL
        val hasAccess = nm.isNotificationPolicyAccessGranted
        fun dndOff() = runCatching {
            if (hasAccess) nm.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
        }
        val message: String = when {
            // Silent / DND → Ring
            dndOn || am.ringerMode == android.media.AudioManager.RINGER_MODE_SILENT -> {
                dndOff()
                runCatching { am.adjustStreamVolume(android.media.AudioManager.STREAM_RING, android.media.AudioManager.ADJUST_UNMUTE, 0) }
                runCatching { am.ringerMode = android.media.AudioManager.RINGER_MODE_NORMAL }
                if (nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
                    "Do Not Disturb is on from another mode — turn it off in the shade"
                else "Ring"
            }
            // Ring → Vibrate
            am.ringerMode == android.media.AudioManager.RINGER_MODE_NORMAL -> {
                runCatching { am.ringerMode = android.media.AudioManager.RINGER_MODE_VIBRATE }
                "Vibrate"
            }
            // Vibrate → true Silent if the phone allows it, otherwise Do Not Disturb
            else -> {
                runCatching { am.adjustStreamVolume(android.media.AudioManager.STREAM_RING, android.media.AudioManager.ADJUST_MUTE, 0) }
                val trulySilent = am.ringerMode == android.media.AudioManager.RINGER_MODE_SILENT &&
                    nm.currentInterruptionFilter == android.app.NotificationManager.INTERRUPTION_FILTER_ALL
                when {
                    trulySilent -> "Silent"
                    hasAccess -> {
                        runCatching { am.adjustStreamVolume(android.media.AudioManager.STREAM_RING, android.media.AudioManager.ADJUST_UNMUTE, 0) }
                        runCatching { nm.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY) }
                        "Do Not Disturb on (your phone uses this for silent)"
                    }
                    else -> {
                        runCatching { am.ringerMode = android.media.AudioManager.RINGER_MODE_NORMAL }
                        "Silent needs Do Not Disturb (Modes) access — press and hold the bell to allow it"
                    }
                }
            }
        }
        toast(message)
        status = com.panel.launcher.data.DeviceStatus.read(ctx)
    }

    fun openDndAccess(context: Context) {
        start(context, android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
    }

    // ---------- Widgets ----------

    val widgetManager: android.appwidget.AppWidgetManager = android.appwidget.AppWidgetManager.getInstance(app)
    val widgetHost = com.panel.launcher.data.PanelWidgetHost(app)

    data class PlacedWidget(val id: Int, val heightDp: Int)

    val widgets: List<PlacedWidget>
        get() = prefs.widgets.mapNotNull { s ->
            val parts = s.split(':')
            val id = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
            PlacedWidget(id, parts.getOrNull(1)?.toIntOrNull() ?: 120)
        }

    private fun saveWidgets(list: List<PlacedWidget>) {
        prefs.widgets = list.map { "${it.id}:${it.heightDp}" }
    }

    fun widgetInfo(id: Int): android.appwidget.AppWidgetProviderInfo? =
        runCatching { widgetManager.getAppWidgetInfo(id) }.getOrNull()

    /** Every widget offered by installed apps (incl. a work profile). */
    fun widgetProviders(): List<android.appwidget.AppWidgetProviderInfo> = runCatching {
        val um = ctx.getSystemService(android.os.UserManager::class.java)
        um.userProfiles.flatMap { widgetManager.getInstalledProvidersForProfile(it) }
    }.getOrDefault(emptyList())

    private class PendingWidget(val id: Int, val info: android.appwidget.AppWidgetProviderInfo, val forBottomBar: Boolean)
    private var pendingWidget: PendingWidget? = null

    /** Starts adding a widget: asks Android for permission if needed, then the widget's setup screen. */
    fun beginAddWidget(activity: android.app.Activity, info: android.appwidget.AppWidgetProviderInfo, forBottomBar: Boolean = false) {
        val id = widgetHost.allocateAppWidgetId()
        pendingWidget = PendingWidget(id, info, forBottomBar)
        val bound = runCatching { widgetManager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null) }.getOrDefault(false)
        if (bound) afterWidgetBound(activity)
        else {
            // First time only: Android asks "Allow Panel to create widgets and access their data?"
            val intent = android.content.Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQUEST_BIND_WIDGET)
        }
    }

    private fun afterWidgetBound(activity: android.app.Activity) {
        val p = pendingWidget ?: return
        if (p.info.configure != null) {
            runCatching {
                widgetHost.startAppWidgetConfigureActivityForResult(activity, p.id, 0, REQUEST_CONFIGURE_WIDGET, null)
            }.onFailure { commitWidget() }
        } else commitWidget()
    }

    /** Called by MainActivity with the results of the permission / setup screens. */
    fun onWidgetActivityResult(activity: android.app.Activity, requestCode: Int, ok: Boolean) {
        val p = pendingWidget ?: return
        when (requestCode) {
            REQUEST_BIND_WIDGET -> if (ok) afterWidgetBound(activity) else cancelWidget()
            REQUEST_CONFIGURE_WIDGET -> if (ok) commitWidget() else cancelWidget()
        }
        if (p != pendingWidget) return
    }

    private fun commitWidget() {
        val p = pendingWidget ?: return
        pendingWidget = null
        if (p.forBottomBar) {
            if (prefs.bottomWidgetId != -1) widgetHost.deleteAppWidgetId(prefs.bottomWidgetId)
            prefs.bottomWidgetId = p.id
            prefs.bottomBar = "google"
        } else {
            val density = ctx.resources.displayMetrics.density
            val h = (p.info.minHeight / density).toInt().coerceIn(56, 360)
            saveWidgets(widgets + PlacedWidget(p.id, h))
        }
    }

    private fun cancelWidget() {
        pendingWidget?.let { widgetHost.deleteAppWidgetId(it.id) }
        pendingWidget = null
    }

    fun removeWidget(id: Int) {
        widgetHost.deleteAppWidgetId(id)
        saveWidgets(widgets.filter { it.id != id })
    }

    fun resizeWidget(id: Int, byDp: Int) {
        saveWidgets(widgets.map { if (it.id == id) it.copy(heightDp = (it.heightDp + byDp).coerceIn(48, 480)) else it })
    }

    fun moveWidget(id: Int, by: Int) {
        val list = widgets.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = (i + by).coerceIn(0, list.lastIndex)
        if (i < 0 || i == j) return
        list.add(j, list.removeAt(i))
        saveWidgets(list)
    }

    /** The Google app's search bar widget, if the Google app is installed. */
    fun googleSearchWidget(): android.appwidget.AppWidgetProviderInfo? =
        widgetProviders().filter { it.provider.packageName == "com.google.android.googlequicksearchbox" }
            .sortedWith(compareBy(
                { !(it.loadLabel(ctx.packageManager)?.contains("search", ignoreCase = true) ?: false) },
                { it.minHeight },
            ))
            .firstOrNull()

    fun setBottomBar(activity: android.app.Activity, mode: String) {
        if (mode == "google") {
            if (prefs.bottomWidgetId != -1 && widgetInfo(prefs.bottomWidgetId) != null) { prefs.bottomBar = "google"; return }
            val info = googleSearchWidget()
            if (info == null) { toast("Install the Google app to use its search bar"); return }
            beginAddWidget(activity, info, forBottomBar = true)
        } else prefs.bottomBar = mode
    }

    // ---------- Google search & phone settings ----------

    private val googleApp = "com.google.android.googlequicksearchbox"

    /** Google's own search screen (the one the Pixel launcher's bar opens), with the keyboard up. */
    fun openGoogleSearch(context: Context) {
        val tries = listOf(
            android.content.Intent("android.search.action.GLOBAL_SEARCH").setPackage(googleApp),
            android.content.Intent(android.content.Intent.ACTION_WEB_SEARCH).setPackage(googleApp),
            android.content.Intent(android.content.Intent.ACTION_WEB_SEARCH),
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com")),
        )
        if (tries.none { start(context, it) }) toast("Couldn't open Google search")
        else launchTick++
    }

    /** Google Lens, straight to the camera (as other launchers' Lens shortcut does). */
    fun openLens(context: Context) {
        val tries = listOf(
            android.content.Intent()
                .setClassName(googleApp, "com.google.android.apps.search.lens.LensExportedActivity")
                .putExtra("LensHomescreenShortcut", true),
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("googleapp://lens"))
                .setPackage(googleApp),
            ctx.packageManager.getLaunchIntentForPackage("com.google.ar.lens"),
        ).filterNotNull()
        if (tries.none { start(context, it) }) toast("Google Lens isn't available — install or update the Google app")
        else launchTick++
    }

    fun openVoiceSearch(context: Context) {
        val tries = listOf(
            android.content.Intent(android.speech.RecognizerIntent.ACTION_WEB_SEARCH).setPackage(googleApp),
            android.content.Intent(android.speech.RecognizerIntent.ACTION_WEB_SEARCH),
            android.content.Intent("android.intent.action.VOICE_COMMAND"),
        )
        if (tries.none { start(context, it) }) toast("Voice search isn't available")
    }

    fun openPhoneSettings(context: Context) {
        start(context, android.content.Intent(android.provider.Settings.ACTION_SETTINGS))
    }

    // ---------- Torch ----------

    var torchOn by mutableStateOf(false); private set
    private val torchCallback = object : android.hardware.camera2.CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { torchOn = enabled }
    }
    private var torchListening = false

    /** Torch on/off. No permission is needed for the flashlight. */
    fun toggleTorch() {
        val cm = ctx.getSystemService(android.hardware.camera2.CameraManager::class.java) ?: return
        if (!torchListening) {
            torchListening = true
            runCatching { cm.registerTorchCallback(torchCallback, android.os.Handler(android.os.Looper.getMainLooper())) }
        }
        val id = runCatching {
            cm.cameraIdList.firstOrNull { id ->
                val c = cm.getCameraCharacteristics(id)
                c.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) ==
                    android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
            }
        }.getOrNull() ?: run { toast("No torch on this phone"); return }
        runCatching { cm.setTorchMode(id, !torchOn) }.onSuccess { torchOn = !torchOn }
    }

    // ---------- Backup & restore ----------

    fun exportSettings(context: Context, uri: android.net.Uri) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(prefs.exportJson().toByteArray()) }
        }.onSuccess { toast("Panel backed up") }.onFailure { toast("Couldn't save the backup") }
    }

    /** Restores a backup, then restarts Panel so everything picks it up. */
    fun importSettings(activity: android.app.Activity, uri: android.net.Uri) {
        val json = runCatching {
            activity.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        }.getOrNull()
        if (json == null || !prefs.importJson(json)) { toast("That isn't a Panel backup"); return }
        toast("Restored — restarting Panel")
        activity.packageManager.getLaunchIntentForPackage(activity.packageName)?.let {
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
            activity.startActivity(it)
        }
        activity.finish()
        Runtime.getRuntime().exit(0)
    }

    // ---------- Smart chips helpers ----------

    /**
     * Whether the clipboard holds a link copied in the last few minutes. Uses only the clip's
     * description (Android's own classification), so Android doesn't show its "pasted from
     * clipboard" notice; the text is read only when you tap the chip.
     */
    fun copiedLinkAvailable(): Boolean = runCatching {
        if (android.os.Build.VERSION.SDK_INT < 31) return false
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        val d = cm.primaryClipDescription ?: return false
        val fresh = System.currentTimeMillis() - d.timestamp < 3 * 60_000
        val conf = runCatching { d.getConfidenceScore(android.view.textclassifier.TextClassifier.TYPE_URL) }.getOrDefault(0f)
        fresh && conf > 0.5f
    }.getOrDefault(false)

    fun openCopiedLink(context: Context) {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        val url = Regex("https?://\\S+|www\\.\\S+").find(text)?.value ?: text
        if (url.isBlank()) return
        val full = if (url.startsWith("http")) url else "https://$url"
        if (!start(context, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(full)))) toast("Couldn't open that link")
    }

    fun navigateTo(context: Context, place: String) {
        val uri = android.net.Uri.parse("google.navigation:q=" + android.net.Uri.encode(place))
        if (!start(context, android.content.Intent(android.content.Intent.ACTION_VIEW, uri))) {
            start(context, android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(place))))
        }
    }

    fun openUrlIn(context: Context, url: String) {
        start(context, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
    }

    /** Opens the music app you use (Spotify if installed, else whatever handles music). */
    fun openMusic(context: Context) {
        val spotify = apps.firstOrNull { it.packageName == com.panel.launcher.data.MediaRepository.SPOTIFY_PACKAGE }
        if (spotify != null) { launch(spotify); return }
        start(context, android.content.Intent.makeMainSelectorActivity(android.content.Intent.ACTION_MAIN, android.content.Intent.CATEGORY_APP_MUSIC))
    }

    /** Bumped when the clipboard changes (so the "Open copied link" chip can appear). */
    var clipTick by mutableStateOf(0); private set
    private val clipListener = android.content.ClipboardManager.OnPrimaryClipChangedListener { clipTick++ }
    init {
        runCatching { ctx.getSystemService(android.content.ClipboardManager::class.java).addPrimaryClipChangedListener(clipListener) }
    }

    fun openMusicApp() {
        val pkg = nowPlaying?.packageName ?: return
        apps.firstOrNull { it.packageName == pkg }?.let { launch(it) }
    }

    private val appsCallback: LauncherApps.Callback
    private var calendarJob: Job? = null
    private val calendarObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refreshCalendar()
    }
    private var observingCalendar = false

    init {
        viewModelScope.launch {
            val w = com.panel.launcher.data.CustomWallpaper.load(ctx)
            wallpaperBitmap = w
            wallpaper = w?.asImageBitmap()
            detectWallpaperTone()
            preparePhotoLayers()
        }
        runCatching {
            android.app.WallpaperManager.getInstance(app)
                .addOnColorsChangedListener(wallpaperColorsListener, Handler(Looper.getMainLooper()))
        }
        refreshApps()
        appsCallback = repo.watch { refreshApps() }
        media.start()
        viewModelScope.launch {
            com.panel.launcher.data.NotificationStore.byPackage.collect { notifications = it }
        }
        hasNotificationAccess = media.hasNotificationAccess()
        viewModelScope.launch {
            var ticks = 0
            while (true) {
                now = System.currentTimeMillis()
                refreshAlarm()
                refreshStatus() // signal strength has no broadcast; check once a minute
                if (ticks++ % 5 == 0) refreshCalendar()
                if (ticks % 30 == 0) refreshWeather()
                delay(60_000 - System.currentTimeMillis() % 60_000 + 50)
            }
        }
    }

    fun onResume() {
        refreshStatus()
        resumed = true
        visible = true
        if (prefs.motionEffects) tiltSensor.start(this) else tiltSensor.stop(this)
        // Coming from the lock screen: carry on opening its shape from wherever it has got to.
        followReveal()
        resumeTick++
        now = System.currentTimeMillis()
        media.refreshMode()
        hasNotificationAccess = media.hasNotificationAccess()
        detectWallpaperTone()
        refreshAlarm()
        refreshCalendar()
        refreshWeather()
    }

    // ---------- Your own app names & hidden apps ----------

    private var rawApps: List<AppEntry> = emptyList()

    private fun labelMap(): Map<String, String> = runCatching {
        val o = org.json.JSONObject(prefs.customLabels)
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())

    /** Applies your own app names (and re-sorts) without reloading icons. */
    private fun applyLabels() {
        val names = labelMap()
        val list = rawApps.map { a -> names[a.key]?.let { a.copy(label = it) } ?: a }.sortedBy { it.label.lowercase() }
        apps = list
        appsByKey = list.associateBy { it.key }
    }

    /** Rename an app everywhere in Panel; a blank name restores the original. */
    fun renameApp(app: AppEntry, name: String) {
        val o = runCatching { org.json.JSONObject(prefs.customLabels) }.getOrDefault(org.json.JSONObject())
        if (name.isBlank()) o.remove(app.key) else o.put(app.key, name.trim())
        prefs.customLabels = o.toString()
        applyLabels()
    }

    fun originalLabel(app: AppEntry): String = rawApps.firstOrNull { it.key == app.key }?.label ?: app.label

    /** The app currently being renamed (shows the rename dialog). */
    var renaming by mutableStateOf<AppEntry?>(null)

    fun isHidden(app: AppEntry) = app.key in prefs.hiddenApps

    fun setHidden(app: AppEntry, hidden: Boolean) {
        prefs.hiddenApps = if (hidden) (prefs.hiddenApps + app.key).distinct() else prefs.hiddenApps - app.key
    }

    /** Apps shown in the app panel's list (hidden ones are left out; search still finds them). */
    val visibleApps: List<AppEntry>
        get() { val h = prefs.hiddenApps.toSet(); return if (h.isEmpty()) apps else apps.filter { it.key !in h } }

    // ---------- Smart suggestions ----------

    private fun recordLaunch(key: String) {
        val o = runCatching { org.json.JSONObject(prefs.launchStats) }.getOrDefault(org.json.JSONObject())
        val hour = java.time.LocalTime.now().hour
        val arr = o.optJSONArray(key) ?: org.json.JSONArray().apply { repeat(24) { put(0) } }
        arr.put(hour, arr.optInt(hour) + 1)
        o.put(key, arr)
        prefs.launchStats = o.toString()
    }

    /** True once Panel has seen enough launches to make time-of-day suggestions. */
    val hasSuggestionData: Boolean
        get() = prefs.smartSuggestions && runCatching {
            val o = org.json.JSONObject(prefs.launchStats)
            var total = 0
            o.keys().forEach { k -> val a = o.getJSONArray(k); for (i in 0 until a.length()) total += a.optInt(i) }
            total >= 15
        }.getOrDefault(false)

    /**
     * Apps you're likely to want now: launches at this time of day (± an hour), plus a little
     * boost for the ones you opened most recently. Falls back to plain recents.
     */
    fun suggestedApps(n: Int): List<AppEntry> {
        if (!hasSuggestionData) return recentApps(n)
        val o = runCatching { org.json.JSONObject(prefs.launchStats) }.getOrNull() ?: return recentApps(n)
        val hour = java.time.LocalTime.now().hour
        val hidden = prefs.hiddenApps.toSet()
        val recent = prefs.recentApps
        val scores = HashMap<String, Double>()
        o.keys().forEach { k ->
            if (k in hidden || k !in appsByKey) return@forEach
            val a = o.getJSONArray(k)
            fun c(h: Int) = a.optInt(((h % 24) + 24) % 24).toDouble()
            var score = 2 * c(hour) + c(hour - 1) + c(hour + 1)
            val r = recent.indexOf(k)
            if (r >= 0) score += (6 - r).coerceAtLeast(0) * 0.6
            if (score > 0) scores[k] = score
        }
        val ranked = scores.entries.sortedByDescending { it.value }.mapNotNull { appsByKey[it.key] }
        return (ranked + recentApps(n)).distinct().take(n)
    }

    fun refreshApps() {
        viewModelScope.launch {
            rawApps = repo.load(prefs.iconStyle, prefs.iconPack, prefs.softIconBackgrounds)
            applyLabels()
            val list = apps
            if (!prefs.initialized && list.isNotEmpty()) {
                prefs.initialized = true
                val dockPkgs = repo.defaultDockPackages()
                prefs.dock = dockPkgs.mapNotNull { pkg -> list.firstOrNull { it.packageName == pkg }?.key }
            }
        }
    }

    fun refreshCalendar() {
        hasCalendar = CalendarRepository.hasPermission(ctx)
        if (!hasCalendar) { events = emptyList(); allEvents = emptyList(); return }
        if (!observingCalendar) {
            runCatching {
                ctx.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, calendarObserver)
                observingCalendar = true
            }
        }
        calendarJob?.cancel()
        calendarJob = viewModelScope.launch {
            val all = CalendarRepository.upcoming(ctx, wholeDay = true)
            val at = System.currentTimeMillis()
            allEvents = all
            events = all.filter { it.end > at }
            calendars = CalendarRepository.calendars(ctx)
            runCatching { com.panel.launcher.data.NextUpNotification.refresh(ctx) }
        }
    }

    private fun refreshAlarm() {
        if (!prefs.showAlarm) { nextAlarm = null; return }
        nextAlarm = ctx.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime
    }

    /** Refreshes weather if the cached reading is older than 30 minutes (or [force]). */
    fun refreshWeather(force: Boolean = false) {
        val cached = weather
        val stale = cached == null || cached.hourlyCodes.isEmpty() || System.currentTimeMillis() - cached.fetchedAt > 30 * 60_000
        if (weatherLoading || (!force && !stale)) return
        if (!force && System.currentTimeMillis() - prefs.lastWeatherAttempt < 5 * 60_000) return
        val useCity = prefs.cityLat.isNotBlank() && prefs.cityLon.isNotBlank()
        if (!useCity && !WeatherRepository.hasLocationPermission(ctx)) return
        prefs.lastWeatherAttempt = System.currentTimeMillis()
        weatherLoading = true
        viewModelScope.launch {
            runCatching {
                val w = if (useCity) {
                    WeatherRepository.fetch(prefs.cityLat.toDouble(), prefs.cityLon.toDouble(), prefs.city)
                } else {
                    val loc = WeatherRepository.deviceLocation(ctx)
                        ?: error("Location unavailable — set a city in settings")
                    WeatherRepository.fetch(loc.latitude, loc.longitude, WeatherRepository.placeName(ctx, loc))
                }
                weather = w
                prefs.weatherCache = w.toJson()
                weatherError = null
            }.onFailure { weatherError = it.message ?: "Couldn't load weather" }
            weatherLoading = false
        }
    }

    /** Looks up a city name and switches weather to it. Returns an error message or null. */
    suspend fun setCity(name: String): String? {
        if (name.isBlank()) {
            prefs.city = ""; prefs.cityLat = ""; prefs.cityLon = ""
            refreshWeather(force = true)
            return null
        }
        val place = runCatching { WeatherRepository.geocode(name) }.getOrElse { return "Network error" }
            ?: return "Couldn't find \"$name\""
        prefs.city = place.name
        prefs.cityLat = place.lat.toString()
        prefs.cityLon = place.lon.toString()
        refreshWeather(force = true)
        return null
    }

    // ---------- Custom wallpaper ----------

    /**
     * Works out whether the wallpaper is light. Uses Panel's own photo if one is set, otherwise
     * the colour hints Android publishes for the system wallpaper (no permission needed).
     */
    fun detectWallpaperTone() {
        refreshGlass()
        refreshAccent()
        val own = wallpaperBitmap
        if (own != null) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                // Average brightness of the top half, where the boxes and clock sit.
                val small = android.graphics.Bitmap.createScaledBitmap(own, 24, 48, true)
                var sum = 0.0
                for (y in 0 until 24) for (x in 0 until 24) {
                    val c = small.getPixel(x, y)
                    sum += 0.2126 * android.graphics.Color.red(c) + 0.7152 * android.graphics.Color.green(c) +
                        0.0722 * android.graphics.Color.blue(c)
                }
                val light = sum / (24 * 24) / 255.0 > 0.62
                launch(kotlinx.coroutines.Dispatchers.Main) { detectedLight = light }
            }
            return
        }
        val colors = runCatching {
            android.app.WallpaperManager.getInstance(ctx).getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)
        }.getOrNull() ?: return
        detectedLight = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            colors.colorHints and android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        } else {
            colors.primaryColor.luminance() > 0.6f
        }
    }

    fun importWallpaper(uri: Uri) {
        layersJob?.cancel()
        viewModelScope.launch {
            wallpaperStatus = "Loading photo…"
            val bmp = runCatching { com.panel.launcher.data.CustomWallpaper.import(ctx, uri) }.getOrElse {
                wallpaperStatus = "Couldn't open that photo"
                return@launch
            }
            wallpaperBitmap = bmp
            photoLayers = null
            wallpaper = bmp.asImageBitmap()
            detectWallpaperTone()
            // Use the same photo as the phone's wallpaper so the lock screen and app transitions match.
            // (Panel's live wallpaper picks up the new photo by itself.)
            if (prefs.syncPhoneWallpaper && !PanelWallpaperService.isActive(ctx)) {
                runCatching { com.panel.launcher.data.CustomWallpaper.setAsSystemWallpaper(ctx, bmp) }
            }
            wallpaperStatus = null
            preparePhotoLayers()
        }
    }

    fun clearWallpaper() {
        layersJob?.cancel()
        photoLayers = null
        com.panel.launcher.data.CustomWallpaper.clear(ctx)
        wallpaperBitmap = null
        wallpaper = null
        wallpaperStatus = null
        detectWallpaperTone()
    }

    fun useAsSystemWallpaper() {
        val bmp = wallpaperBitmap ?: return
        if (PanelWallpaperService.isActive(ctx)) return // the live wallpaper already shows this photo
        viewModelScope.launch {
            runCatching { com.panel.launcher.data.CustomWallpaper.setAsSystemWallpaper(ctx, bmp) }
                .onSuccess { toast("Set as phone wallpaper") }
                .onFailure { toast("Couldn't set wallpaper") }
        }
    }

    // ---------- Lock screen ----------

    /** Opens Android's preview of Panel's live wallpaper, where you choose lock and/or home. */
    fun openLiveWallpaperPicker(context: Context) {
        val direct = Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, PanelWallpaperService.component(ctx))
        if (!start(context, direct) && !start(context, Intent(android.app.WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))) {
            toast("Your phone doesn't offer live wallpapers")
        }
    }

    fun setNextUpNotification(on: Boolean) {
        prefs.nextUpNotification = on
        prefs.nextUpDismissed = ""
        viewModelScope.launch { runCatching { com.panel.launcher.data.NextUpNotification.refresh(ctx) } }
    }

    // ---------- Home / dock editing ----------

    // ---------- Home grid slots & folders ----------
    //
    // Home apps are stored as grid slots in reading order. A slot holds an app key, a folder
    // token ("folder:<id>") or EMPTY_SLOT, so things can sit anywhere with gaps between.

    var folders by mutableStateOf(com.panel.launcher.data.Folders.load(prefs.foldersJson)); private set

    private fun saveFolders(map: Map<String, com.panel.launcher.data.Folder>) {
        folders = map
        prefs.foldersJson = com.panel.launcher.data.Folders.save(map)
    }

    fun folderOf(slot: String): com.panel.launcher.data.Folder? =
        if (slot.startsWith(FOLDER_PREFIX)) folders[slot.removePrefix(FOLDER_PREFIX)] else null

    fun folderApps(f: com.panel.launcher.data.Folder): List<AppEntry> = f.apps.mapNotNull { appsByKey[it] }

    /** True when a slot has something to show (an installed app, or a folder with installed apps). */
    fun occupied(slot: String?): Boolean = when {
        slot == null || slot == EMPTY_SLOT -> false
        slot.startsWith(FOLDER_PREFIX) -> folderOf(slot)?.let { folderApps(it).isNotEmpty() } == true
        else -> slot in appsByKey
    }

    fun isFavorite(app: AppEntry) =
        app.key in prefs.favorites || folders.values.any { app.key in it.apps }

    fun isDocked(app: AppEntry) = app.key in prefs.dock

    private fun placeInFirstGap(slots: MutableList<String>, item: String) {
        val gap = slots.indexOfFirst { !occupied(it) }
        if (gap >= 0) slots[gap] = item else slots += item
    }

    fun trimSlots(slots: List<String>): List<String> {
        var end = slots.size
        while (end > 0 && !occupied(slots[end - 1])) end--
        return slots.subList(0, end).toList()
    }

    /** Add to home (first free cell), or remove from home / its folder. */
    fun toggleFavorite(app: AppEntry) {
        val slots = prefs.favorites.toMutableList()
        val inFolder = folders.values.firstOrNull { app.key in it.apps }
        when {
            inFolder != null -> { removeFromFolder(inFolder.id, app.key, backToHome = false); return }
            app.key in slots -> slots[slots.indexOf(app.key)] = EMPTY_SLOT
            else -> placeInFirstGap(slots, app.key)
        }
        prefs.favorites = trimSlots(slots)
    }

    /**
     * Drop the thing from cell [from] onto cell [to]. Empty cell: move it there. App onto app:
     * make a folder. App onto folder: add it. Folder onto anything: swap. Returns the new slots.
     */
    fun dropSlot(current: List<String>, from: Int, to: Int): List<String> {
        val slots = current.toMutableList()
        while (slots.size <= maxOf(from, to)) slots += EMPTY_SLOT
        val moving = slots[from]
        val target = slots[to]
        val movingIsApp = moving in appsByKey
        when {
            !occupied(target) -> { slots[to] = moving; slots[from] = EMPTY_SLOT }
            movingIsApp && target in appsByKey -> {
                val id = System.currentTimeMillis().toString(36)
                saveFolders(folders + (id to com.panel.launcher.data.Folder(id, "Folder", listOf(target, moving))))
                slots[to] = FOLDER_PREFIX + id
                slots[from] = EMPTY_SLOT
            }
            movingIsApp && folderOf(target) != null -> {
                val f = folderOf(target)!!
                saveFolders(folders + (f.id to f.copy(apps = f.apps + moving)))
                slots[from] = EMPTY_SLOT
            }
            else -> { slots[to] = moving; slots[from] = target }
        }
        val result = trimSlots(slots)
        prefs.favorites = result
        return result
    }

    /** Puts [appKey] in folder [folderId] (or a new folder when null), taking it off the grid. */
    fun addToFolder(folderId: String?, appKey: String, newName: String = "Folder") {
        val slots = prefs.favorites.toMutableList()
        val wasAt = slots.indexOf(appKey)
        if (wasAt >= 0) slots[wasAt] = EMPTY_SLOT
        // Leave any other folder it was in.
        var map = folders.mapValues { (_, f) -> if (appKey in f.apps) f.copy(apps = f.apps - appKey) else f }
        // The folder the app left may now need tidying; the one it joined (even with just this
        // one app) is kept.
        val left = folders.values.firstOrNull { appKey in it.apps }?.id
        val target: String
        if (folderId != null && map[folderId] != null) {
            val f = map.getValue(folderId)
            map = map + (folderId to f.copy(apps = f.apps + appKey))
            target = folderId
        } else {
            val id = System.currentTimeMillis().toString(36)
            map = map + (id to com.panel.launcher.data.Folder(id, newName, listOf(appKey)))
            if (wasAt >= 0) slots[wasAt] = FOLDER_PREFIX + id else placeInFirstGap(slots, FOLDER_PREFIX + id)
            target = id
        }
        saveFolders(map)
        prefs.favorites = trimSlots(cleanupFolders(slots, dissolveSingles = setOfNotNull(left).minus(target)))
    }

    fun removeFromFolder(folderId: String, appKey: String, backToHome: Boolean = true) {
        val f = folders[folderId] ?: return
        saveFolders(folders + (folderId to f.copy(apps = f.apps - appKey)))
        val slots = prefs.favorites.toMutableList()
        if (backToHome) placeInFirstGap(slots, appKey)
        prefs.favorites = trimSlots(cleanupFolders(slots, dissolveSingles = setOf(folderId)))
    }

    fun renameFolder(folderId: String, name: String) {
        val f = folders[folderId] ?: return
        saveFolders(folders + (folderId to f.copy(name = name)))
    }

    /** Ungroup: the folder's apps go back onto the grid, starting where the folder was. */
    fun dissolveFolder(folderId: String) {
        val f = folders[folderId] ?: return
        val slots = prefs.favorites.toMutableList()
        val at = slots.indexOf(FOLDER_PREFIX + folderId)
        val apps = f.apps.filter { it in appsByKey }
        if (at >= 0) slots[at] = EMPTY_SLOT
        saveFolders(folders - folderId)
        apps.forEachIndexed { i, key -> if (i == 0 && at >= 0) slots[at] = key else placeInFirstGap(slots, key) }
        prefs.favorites = trimSlots(slots)
    }

    /** A folder with one app becomes that app; an empty one disappears. */
    /**
     * Empty folders disappear. A folder in [dissolveSingles] that's down to one app (because apps
     * were taken out of it) turns back into that app, like the Pixel launcher. A folder you made
     * with a single app stays a folder.
     */
    private fun cleanupFolders(slots: MutableList<String>, dissolveSingles: Set<String> = emptySet()): MutableList<String> {
        var map = folders
        for (i in slots.indices) {
            val f = folderOf(slots[i]) ?: continue
            val apps = f.apps.filter { it in appsByKey }
            if (apps.isEmpty() || (apps.size == 1 && f.id in dissolveSingles)) {
                slots[i] = apps.firstOrNull() ?: EMPTY_SLOT
                map = map - f.id
            }
        }
        // Drop folders that are no longer on the grid at all.
        val onGrid = slots.filter { it.startsWith(FOLDER_PREFIX) }.map { it.removePrefix(FOLDER_PREFIX) }.toSet()
        map = map.filterKeys { it in onGrid }
        if (map != folders) saveFolders(map)
        return slots
    }

    fun toggleDock(app: AppEntry) {
        prefs.dock = when {
            isDocked(app) -> prefs.dock - app.key
            prefs.dock.size >= dockLimit -> { toast("The dock holds $dockLimit apps"); prefs.dock }
            else -> prefs.dock + app.key
        }
    }

    val dockLimit: Int
        get() = if (prefs.dockPosition == com.panel.launcher.data.DockPosition.BOTTOM) 5 else 6

    fun moveFavorite(app: AppEntry, by: Int) { prefs.favorites = move(prefs.favorites, app.key, by) }
    fun moveDock(app: AppEntry, by: Int) { prefs.dock = move(prefs.dock, app.key, by) }

    private fun move(list: List<String>, key: String, by: Int): List<String> {
        val i = list.indexOf(key)
        val j = (i + by).coerceIn(0, list.lastIndex)
        if (i < 0 || i == j) return list
        return list.toMutableList().apply { add(j, removeAt(i)) }
    }

    // ---------- Actions ----------

    // ---------- Launch animation & home-screen motion ----------

    /** Where each app icon currently sits on screen, recorded as the icons are laid out. */
    val iconBounds = HashMap<String, android.graphics.Rect>()
    /** The same, for icons on the home screen itself (grid, folders, dock): where apps land. */
    val homeBounds = HashMap<String, android.graphics.Rect>()

    /** The app currently growing out of its icon, open, or landing again; null at rest. */
    var flying by mutableStateOf<com.panel.launcher.ui.FlyingApp?>(null)

    /** The app Android is flying back into its icon right now, after a swipe home. */
    var arriving by mutableStateOf<com.panel.launcher.ui.ArrivingApp?>(null)

    /** The app opened from Panel that's now covering it, so its icon can react on return. */
    var behind: AppEntry? = null

    fun onStopped() {
        // The app covers everything now; be back to normal underneath, ready to return.
        flying?.let { behind = it.app }
        flying = null
    }

    /** Swiped home: if Android asked where the closing app's icon is, answer straight away. */
    fun onSwipedHome(landing: GestureLanding?) {
        arriving = null
        if (landing == null) return
        flying = null
        behind = null
        val app = apps.firstOrNull { it.component == landing.component && it.user == landing.user }
            ?: apps.firstOrNull { it.packageName == landing.component.packageName && it.user == landing.user }
            ?: return
        val spot = landingFor(app) ?: return // not on home: Android uses its own ending
        arriving = com.panel.launcher.ui.ArrivingApp(app, spot, landing).also { it.answer(null) }
    }

    private fun android.graphics.Rect.toCompose() = androidx.compose.ui.geometry.Rect(
        left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(),
    )

    /** Where [app] should land: its own icon, else the folder holding it, else null. */
    fun landingFor(app: AppEntry): com.panel.launcher.ui.Landing? {
        val own = app.key in prefs.dock || app.key in prefs.favorites
        val key = if (own) app.key else folders.values.firstOrNull { f -> folderApps(f).any { it.key == app.key } }
            ?.let { FOLDER_PREFIX + it.id }?.takeIf { it in prefs.favorites }
        return key?.let { homeBounds[it] }?.takeIf { it.width() > 0 && it.height() > 0 }
            ?.let { com.panel.launcher.ui.Landing(it.toCompose(), own) }
    }

    /** Bumped on every app launch / every return to home, to drive the zoom animations. */
    var launchTick by mutableStateOf(0); private set
    var resumeTick by mutableStateOf(0); private set
    var resumed = false; private set

    /** Bumped whenever Panel goes into the background (an app opened, etc.). */
    var pauseTick by mutableStateOf(0); private set

    /** Whether the home screen is showing (drives live effects, which pause otherwise). */
    var visible by mutableStateOf(false); private set

    val tiltSensor = com.panel.launcher.data.TiltSensor.get(app)

    fun onPause() {
        resumed = false; pauseTick++
        visible = false
        scrubTime = null
        tiltSensor.stop(this)
    }

    private var launchJob: Job? = null

    /** Opens [app]. [fromHome]: tapped on the home screen itself, not in the app panel or a folder. */
    fun launch(app: AppEntry, fromHome: Boolean = false) {
        val bounds = (if (fromHome) homeBounds[app.key] else null) ?: iconBounds[app.key]
        arriving = null
        behind = null
        flying = if (prefs.openAnimation && bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            com.panel.launcher.ui.FlyingApp(app, bounds.toCompose(), repo.startColor(app))
        } else null
        launchTick++
        launchJob?.cancel()
        if (flying == null || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            repo.launch(app, bounds)
        } else {
            // Android ignores custom animations when a home screen opens another app, and would play
            // its own over the top of ours. So let the icon fill most of the screen first, then
            // open the app "growing" from full size, which leaves just a plain fade.
            launchJob = viewModelScope.launch {
                delay(com.panel.launcher.ui.MorphPace.of(prefs.animationStyle).openAfter)
                val screen = ctx.resources.displayMetrics
                val full = ctx.getSystemService(android.view.WindowManager::class.java).let {
                    if (android.os.Build.VERSION.SDK_INT >= 30) it.maximumWindowMetrics.bounds
                    else android.graphics.Rect(0, 0, screen.widthPixels, screen.heightPixels)
                }
                val options = android.app.ActivityOptions.makeScaleUpAnimation(
                    android.view.View(ctx), 0, 0, full.width(), full.height(),
                )
                repo.launch(app, bounds, options.toBundle())
            }
        }
        // Remember for the "Recent" row (only launches through Panel; no usage-access permission).
        prefs.recentApps = (listOf(app.key) + prefs.recentApps.filter { it != app.key }).take(12)
        recordLaunch(app.key)
    }

    /** Pulls down the notification shade, like swiping down on the Pixel launcher. */
    @android.annotation.SuppressLint("WrongConstant")
    fun expandNotifications(): Boolean = runCatching {
        val sbm = ctx.getSystemService("statusbar")
        Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sbm)
    }.isSuccess

    fun iconPacks(): List<com.panel.launcher.data.IconPacks.Pack> =
        com.panel.launcher.data.IconPacks.installed(ctx)

    fun setIconStyle(style: String, pack: String = prefs.iconPack) {
        prefs.iconStyle = style
        prefs.iconPack = pack
        refreshApps()
    }

    fun recentApps(n: Int): List<AppEntry> {
        val hidden = prefs.hiddenApps.toSet()
        return prefs.recentApps.filter { it !in hidden }.mapNotNull { appsByKey[it] }.take(n)
    }

    /** Google search for [query] (results page), or Google's search screen when blank. */
    fun searchGoogleFor(context: Context, query: String) {
        if (query.isBlank()) { openGoogleSearch(context); return }
        val tries = listOf(
            android.content.Intent(android.content.Intent.ACTION_WEB_SEARCH)
                .putExtra(android.app.SearchManager.QUERY, query).setPackage(googleApp),
            android.content.Intent(android.content.Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, query),
            android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(query))),
        )
        if (tries.none { start(context, it) }) toast("Couldn't open Google search")
    }

    fun searchPlayStoreFor(context: Context, query: String) {
        val uri = "market://search?q=" + android.net.Uri.encode(query)
        if (!start(context, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri)))) {
            start(context, android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("https://play.google.com/store/search?q=" + android.net.Uri.encode(query))))
        }
    }

    fun copyToClipboard(text: String) {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("Panel", text))
        toast("Copied $text")
    }

    /** Returns false when no app is configured and nothing sensible could be opened. */
    fun openClock(context: Context): Boolean {
        appsByKey[prefs.clockApp]?.let { launch(it); return true }
        if (start(context, Intent(AlarmClock.ACTION_SHOW_ALARMS))) return true
        ctx.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.showIntent?.let {
            runCatching { it.send(); return true }
        }
        return false
    }

    fun openCalendar(context: Context): Boolean {
        appsByKey[prefs.calendarApp]?.let { launch(it); return true }
        val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
            .appendPath(System.currentTimeMillis().toString()).build()
        return start(context, Intent(Intent.ACTION_VIEW, uri)) ||
            start(context, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))
    }

    fun openWeather(): Boolean {
        appsByKey[prefs.weatherApp]?.let { launch(it); return true }
        // Default to a known weather app if one is installed (Pixel Weather first).
        val known = listOf(
            "com.google.android.apps.weather",
            "com.samsung.android.weather",
            "com.sec.android.daemonapp",
            "com.accuweather.android",
            "com.weather.Weather",
        )
        known.firstNotNullOfOrNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
            ?.let { launch(it); return true }
        return false
    }

    fun openEvent(context: Context, e: CalEvent) {
        val intent = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
        if (!start(context, intent)) openCalendar(context)
    }

    fun newEvent(context: Context) {
        start(context, Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI))
    }

    fun start(context: Context, intent: Intent): Boolean = try {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent); true
    } catch (e: Exception) {
        false
    }

    fun openUrl(context: Context, url: String) = start(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    override fun onCleared() {
        media.stop()
        runCatching { android.app.WallpaperManager.getInstance(ctx).removeOnColorsChangedListener(wallpaperColorsListener) }
        repo.unwatch(appsCallback)
        if (observingCalendar) ctx.contentResolver.unregisterContentObserver(calendarObserver)
    }
}
