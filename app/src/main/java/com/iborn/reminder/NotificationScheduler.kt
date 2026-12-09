package com.iborn.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Keeps the OS alarm queue in sync with the reminders stored by the WebView.
 *
 * The JavaScript side always sends the complete list, so every sync cancels the
 * previous alarms first. The list is persisted so alarms survive a reboot
 * (see [BootReceiver]) and an app update.
 */
object NotificationScheduler {
    private const val PREFS = "reminder_notifications"
    private const val KEY_SCHEDULES = "scheduled_items"
    private const val MAX_ITEMS = 250

    @Synchronized
    fun replaceAll(context: Context, json: String) {
        val app = context.applicationContext
        cancelAlarms(app)

        val incoming = try {
            JSONArray(json)
        } catch (_: Exception) {
            JSONArray()
        }

        val kept = JSONArray()
        val limit = minOf(incoming.length(), MAX_ITEMS)
        for (index in 0 until limit) {
            val item = incoming.optJSONObject(index) ?: continue
            if (schedule(app, item)) kept.put(item)
        }
        prefs(app).edit().putString(KEY_SCHEDULES, kept.toString()).apply()
    }

    @Synchronized
    fun rescheduleSaved(context: Context) {
        val app = context.applicationContext
        val saved = prefs(app).getString(KEY_SCHEDULES, null) ?: return
        replaceAll(app, saved)
    }

    @Synchronized
    fun scheduleRepeating(
        context: Context,
        id: String,
        channel: String,
        title: String,
        body: String,
        hour: Int,
        minute: Int
    ) {
        val app = context.applicationContext
        val item = JSONObject()
            .put("id", id)
            .put("channel", channel)
            .put("title", title)
            .put("body", body)
            .put("repeatDaily", true)
            .put("hour", hour)
            .put("minute", minute)
        schedule(app, item)
    }

    fun savedCount(context: Context): Int = try {
        JSONArray(prefs(context.applicationContext).getString(KEY_SCHEDULES, "[]")).length()
    } catch (_: Exception) {
        0
    }

    /** Earliest future trigger time across the saved queue; 0 when empty.
     *  Used by the diagnostics panel to prove alarms are actually registered. */
    fun nextTriggerAt(context: Context): Long = try {
        val saved = prefs(context.applicationContext).getString(KEY_SCHEDULES, null)
        val items = if (saved == null) JSONArray() else JSONArray(saved)
        val now = System.currentTimeMillis()
        var next = 0L
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val trigger = if (item.optBoolean("repeatDaily", false)) {
                nextDailyOccurrence(item.optInt("hour", 10), item.optInt("minute", 0))
            } else {
                item.optLong("at", 0L)
            }
            if (trigger > now && (next == 0L || trigger < next)) next = trigger
        }
        next
    } catch (_: Exception) {
        0L
    }

    private fun schedule(context: Context, item: JSONObject): Boolean {
        val id = item.optString("id")
        if (id.isBlank()) return false

        val repeatDaily = item.optBoolean("repeatDaily", false)
        val hour = item.optInt("hour", 10)
        val minute = item.optInt("minute", 0)
        val now = System.currentTimeMillis()

        val triggerAt = if (repeatDaily) {
            nextDailyOccurrence(hour, minute)
        } else {
            val at = item.optLong("at", 0L)
            if (at <= now + 1000L) return false
            at
        }

        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val operation = pendingIntent(context, item)
        val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
        try {
            if (exactAllowed) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            } else {
                // Android 12+ may revoke exact alarms; an inexact alarm is a safe fallback.
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            }
        } catch (_: SecurityException) {
            return false
        }
        return true
    }

    private fun nextDailyOccurrence(hour: Int, minute: Int): Long {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        calendar.set(Calendar.MINUTE, minute.coerceIn(0, 59))
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        if (calendar.timeInMillis <= System.currentTimeMillis() + 5_000L) {
            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }
        return calendar.timeInMillis
    }

    private fun pendingIntent(context: Context, item: JSONObject): PendingIntent {
        val intent = Intent(context, NotificationReceiver::class.java).apply {
            putExtra(NotificationHelper.EXTRA_ID, item.optString("id"))
            putExtra(
                NotificationHelper.EXTRA_CHANNEL,
                item.optString("channel", NotificationHelper.CHANNEL_REMINDERS)
            )
            putExtra(NotificationHelper.EXTRA_TITLE, item.optString("title"))
            putExtra(NotificationHelper.EXTRA_BODY, item.optString("body"))
            putExtra(NotificationHelper.EXTRA_REPEAT, item.optBoolean("repeatDaily", false))
            putExtra(NotificationHelper.EXTRA_HOUR, item.optInt("hour", 10))
            putExtra(NotificationHelper.EXTRA_MINUTE, item.optInt("minute", 0))
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode(item.optString("id")),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelAlarms(context: Context) {
        val saved = prefs(context).getString(KEY_SCHEDULES, null) ?: return
        val items = try {
            JSONArray(saved)
        } catch (_: Exception) {
            JSONArray()
        }
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val id = item.optString("id")
            if (id.isBlank()) continue
            manager.cancel(pendingIntent(context, item))
        }
        prefs(context).edit().remove(KEY_SCHEDULES).apply()
    }

    private fun requestCode(id: String): Int = id.hashCode() and 0x7FFFFFFF

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
