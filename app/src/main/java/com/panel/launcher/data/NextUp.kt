package com.panel.launcher.data

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import com.panel.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Picks what you can do about an event: join its video call, or go to its address. */
object EventActions {
    private val MEETING = Regex(
        "(https?://)?(meet\\.google\\.com|[a-z0-9.-]*zoom\\.us|teams\\.microsoft\\.com|teams\\.live\\.com)/[^\\s<>\"]+",
        RegexOption.IGNORE_CASE,
    )
    private val ONLINE = Regex("https?://|teams meeting|zoom meeting|google meet|^online$|^virtual$", RegexOption.IGNORE_CASE)

    fun meetingLink(e: CalEvent): String? =
        MEETING.find(listOfNotNull(e.location, e.description).joinToString(" "))?.value
            ?.let { if (it.startsWith("http", ignoreCase = true)) it else "https://$it" }

    /** The event's address, unless its location is just "Microsoft Teams Meeting" or a web link. */
    fun place(e: CalEvent): String? = e.location?.takeIf { it.isNotBlank() && !ONLINE.containsMatchIn(it) }
}

/** The events you've chosen to see in "Up next" (same filter everywhere). */
fun Prefs.filterUpNext(events: List<CalEvent>): List<CalEvent> {
    val hidden = upNextHiddenCalendars.toSet()
    val allDay = upNextAllDay
    return events.filter { (allDay || !it.allDay) && it.calendarId.toString() !in hidden }
}

/**
 * Optional silent notification for your next event, from an hour before it starts until ten
 * minutes after, with a live countdown and a Join or Navigate button. It follows the phone's own
 * "sensitive notifications on lock screen" setting. Uses inexact alarms (no extra permission).
 */
object NextUpNotification {
    private const val CHANNEL = "next_up"
    private const val ID = 41
    private const val LEAD = 60 * 60_000L
    private const val LINGER = 10 * 60_000L
    private const val RECHECK = 6 * 60 * 60_000L
    const val ACTION_CHECK = "com.panel.launcher.NEXT_UP_CHECK"
    const val ACTION_DISMISSED = "com.panel.launcher.NEXT_UP_DISMISSED"
    const val EXTRA_KEY = "key"

    fun hasPermission(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Shows, updates or removes the notification, then schedules the next check. */
    suspend fun refresh(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val prefs = Prefs(ctx)
        if (!prefs.nextUpNotification || !hasPermission(ctx) || !CalendarRepository.hasPermission(ctx)) {
            nm.cancel(ID)
            ctx.getSystemService(AlarmManager::class.java).cancel(checkIntent(ctx))
            return
        }
        val now = System.currentTimeMillis()
        val events = prefs.filterUpNext(CalendarRepository.upcoming(ctx, days = 2))
            .filter { !it.allDay && it.begin + LINGER > now }
        val current = events.firstOrNull { it.begin - LEAD <= now && key(it) != prefs.nextUpDismissed }
        if (current != null) post(ctx, nm, current, now) else nm.cancel(ID)

        val nextChange = events.flatMap { listOf(it.begin - LEAD, it.begin + LINGER) }
            .filter { it > now }.minOrNull() ?: Long.MAX_VALUE
        ctx.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP, minOf(nextChange, now + RECHECK), checkIntent(ctx),
        )
    }

    private fun key(e: CalEvent) = "${e.id}_${e.begin}"

    private fun checkIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 1, Intent(ctx, NextUpReceiver::class.java).setAction(ACTION_CHECK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun post(ctx: Context, nm: NotificationManager, e: CalEvent, now: Long) {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Next up", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Your next calendar event, from an hour before"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        fun open(code: Int, intent: Intent) = PendingIntent.getActivity(
            ctx, code, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val view = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
        val dismissed = PendingIntent.getBroadcast(
            ctx, 2,
            Intent(ctx, NextUpReceiver::class.java).setAction(ACTION_DISMISSED).putExtra(EXTRA_KEY, key(e)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val time = com.panel.launcher.ui.Fmt.eventRange(ctx, e)
        val icon = Icon.createWithResource(ctx, R.drawable.ic_next_up)
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(icon)
            .setContentTitle(e.title)
            .setContentText(listOfNotNull(time, EventActions.place(e)).joinToString(" · "))
            .setColor(e.color)
            .setCategory(Notification.CATEGORY_EVENT)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(
                Notification.Builder(ctx, CHANNEL).setSmallIcon(icon)
                    .setContentTitle("Next event").setContentText(time).build(),
            )
            .setOnlyAlertOnce(true)
            .setWhen(e.begin)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setTimeoutAfter((e.begin + LINGER - now).coerceAtLeast(1_000L))
            .setContentIntent(open(10, view))
            .setDeleteIntent(dismissed)
        val link = EventActions.meetingLink(e)
        val place = EventActions.place(e)
        if (link != null) {
            b.addAction(Notification.Action.Builder(icon, "Join", open(11, Intent(Intent.ACTION_VIEW, Uri.parse(link)))).build())
        }
        if (place != null) {
            val maps = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place)))
            b.addAction(Notification.Action.Builder(icon, "Navigate", open(12, maps)).build())
        }
        nm.notify(ID, b.build())
    }
}

/** Wakes briefly to update the next-up notification, or remembers that you swiped it away. */
class NextUpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.action == NextUpNotification.ACTION_DISMISSED) {
            Prefs(app).nextUpDismissed = intent.getStringExtra(NextUpNotification.EXTRA_KEY).orEmpty()
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                runCatching { NextUpNotification.refresh(app) }
            } finally {
                pending.finish()
            }
        }
    }
}
