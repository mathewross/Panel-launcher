package com.panel.launcher

import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.addCallback
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.panel.launcher.data.CalEvent
import com.panel.launcher.data.CalendarRepository
import com.panel.launcher.data.Prefs
import com.panel.launcher.data.Weather
import com.panel.launcher.data.filterUpNext
import com.panel.launcher.ui.BedsideClock
import com.panel.launcher.ui.PanelTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** Shared rules for bedside mode. */
object Bedside {
    /** Left for tonight; comes back after the phone is unplugged and charged again. */
    var dismissed by mutableStateOf(false)

    fun isNight(now: Long): Boolean {
        val hour = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).hour
        return hour >= 21 || hour < 7
    }

    fun isCharging(ctx: Context): Boolean =
        (ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
}

/**
 * Nightstand clock, shown from the home screen while charging at night. It may stay visible over
 * the lock screen, so it's a separate screen that contains nothing but the clock: leaving it
 * while the phone is locked can only ever lead to the lock screen. The phone stays locked.
 */
class BedsideActivity : ComponentActivity() {
    companion object {
        /** Opened from Settings: show it at any time, and don't count leaving as "done for tonight". */
        const val EXTRA_PREVIEW = "preview"
    }

    private val preview get() = intent?.getBooleanExtra(EXTRA_PREVIEW, false) == true
    private lateinit var prefs: Prefs
    private var now by mutableLongStateOf(System.currentTimeMillis())
    private var alarm by mutableStateOf<Long?>(null)
    private var tomorrow by mutableStateOf<CalEvent?>(null)
    private var weather by mutableStateOf<Weather?>(null)
    private var locked by mutableStateOf(false)

    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            Bedside.dismissed = false // ready for next time
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
        if (prefs.bedsideKeepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 0.02f }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        ContextCompat.registerReceiver(
            this, unplugged, IntentFilter(Intent.ACTION_POWER_DISCONNECTED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onBackPressedDispatcher.addCallback(this) { leave() }
        lifecycleScope.launch {
            while (true) {
                refresh()
                if (!preview && (!Bedside.isNight(now) || !Bedside.isCharging(this@BedsideActivity))) { finish(); break }
                delay(60_000 - System.currentTimeMillis() % 60_000 + 50)
            }
        }
        setContent {
            PanelTheme(pixelFont = prefs.pixelFont) {
                BedsideClock(
                    now = now,
                    alarm = alarm,
                    // Your calendar stays private while the phone is locked, unless you've allowed it.
                    tomorrow = tomorrow.takeIf { !locked || prefs.lockInfo },
                    weather = weather,
                    fahrenheit = prefs.fahrenheit,
                    onWake = ::leave,
                )
            }
        }
    }

    private suspend fun refresh() {
        now = System.currentTimeMillis()
        locked = isLocked()
        alarm = getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime
        weather = Weather.fromJson(prefs.weatherCache)?.takeIf { now - it.fetchedAt < 6 * 60 * 60_000L }
        // The first event of the coming day.
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone)
        val morning = (if (today.hour >= 21) today.toLocalDate().plusDays(1) else today.toLocalDate())
            .atStartOfDay(zone)
        val from = morning.toInstant().toEpochMilli()
        val to = morning.plusDays(1).toInstant().toEpochMilli()
        tomorrow = prefs.filterUpNext(CalendarRepository.upcoming(this, days = 2))
            .firstOrNull { it.begin in from until to && it.end > now }
    }

    private fun isLocked() = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    override fun onResume() {
        super.onResume()
        now = System.currentTimeMillis()
        locked = isLocked()
    }

    override fun onStop() {
        super.onStop()
        // The screen is going off or the phone is locking: hide the event before it can show again.
        locked = true
    }

    /** Home button (or opening something else) also counts as leaving for tonight. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!preview) Bedside.dismissed = true
        finish()
    }

    private fun leave() {
        if (!preview) Bedside.dismissed = true
        finish()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(unplugged) }
        super.onDestroy()
    }
}
