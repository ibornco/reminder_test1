package com.iborn.reminder

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * JS bridge (`AndroidNotify`) used by index.html to hand the reminder schedule
 * to the OS and to show the notification permission state.
 */
class NotificationBridge(private val activity: Activity) {
    private val worker = Executors.newSingleThreadExecutor()

    @JavascriptInterface
    fun syncSchedule(json: String) {
        worker.execute {
            runCatching { NotificationScheduler.replaceAll(activity, json) }
        }
    }

    @JavascriptInterface
    fun getStatus(): String {
        val status = JSONObject()
            .put(
                "notifications",
                if (NotificationHelper.canPostNotifications(activity)) "granted" else "denied"
            )
            .put("exactAlarms", NotificationHelper.canScheduleExactAlarms(activity))
            .put("scheduled", NotificationScheduler.savedCount(activity))
            .put("nextAt", NotificationScheduler.nextTriggerAt(activity))
            .put("sdk", Build.VERSION.SDK_INT)
        return status.toString()
    }

    /** Shows overdue items immediately from JS; a safety net for alarms that
     *  never fired (Doze, OEM battery killers, revoked exact alarms). */
    @JavascriptInterface
    fun showNow(json: String) {
        worker.execute {
            runCatching {
                val app = activity.applicationContext
                if (!NotificationHelper.canPostNotifications(app)) return@runCatching
                val arr = JSONArray(json)
                val limit = minOf(arr.length(), 5)
                for (i in 0 until limit) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = item.optString("id")
                    if (id.isBlank()) continue
                    NotificationHelper.show(
                        app,
                        id,
                        item.optString("channel", NotificationHelper.CHANNEL_REMINDERS),
                        item.optString("title"),
                        item.optString("body")
                    )
                }
            }
        }
    }

    @JavascriptInterface
    fun showTestNotification() {
        activity.runOnUiThread {
            if (!NotificationHelper.canPostNotifications(activity)) {
                Toast.makeText(
                    activity,
                    "اجازه اعلان داده نشده است؛ از پنل اعلان‌ها فعالش کن.",
                    Toast.LENGTH_LONG
                ).show()
                return@runOnUiThread
            }
            NotificationHelper.show(
                activity,
                "test-notification",
                NotificationHelper.CHANNEL_REMINDERS,
                "اعلان آزمایشی",
                "اگر این پیام را می‌بینید، اعلان‌های Reminder درست کار می‌کنند."
            )
            Toast.makeText(activity, "اعلان آزمایشی ارسال شد.", Toast.LENGTH_SHORT).show()
        }
    }

    @JavascriptInterface
    fun requestPermission() {
        activity.runOnUiThread {
            (activity as? MainActivity)?.askNotificationPermission()
        }
    }

    @JavascriptInterface
    fun resyncNow() {
        worker.execute { runCatching { NotificationScheduler.rescheduleSaved(activity) } }
    }

    @JavascriptInterface
    fun openNotificationSettings() {
        activity.runOnUiThread {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            openSafely(intent)
        }
    }

    @JavascriptInterface
    fun openExactAlarmSettings() {
        activity.runOnUiThread {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@runOnUiThread
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${activity.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            openSafely(intent)
        }
    }

    private fun openSafely(intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (_: Exception) {
            try {
                activity.startActivity(
                    Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                // Nothing else to open on this device.
            }
        }
    }

    /** Re-registers the saved alarms when the app comes back to the foreground;
     *  Android can drop alarms in Doze and this keeps the queue alive. */
    fun resyncOnResume() {
        worker.execute { runCatching { NotificationScheduler.rescheduleSaved(activity) } }
    }

    fun dispose() {
        worker.shutdownNow()
    }
}
