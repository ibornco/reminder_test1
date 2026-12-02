package com.iborn.reminder

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.JavascriptInterface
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
            .put("sdk", Build.VERSION.SDK_INT)
        return status.toString()
    }

    @JavascriptInterface
    fun showTestNotification() {
        activity.runOnUiThread {
            NotificationHelper.show(
                activity,
                "test-notification",
                NotificationHelper.CHANNEL_REMINDERS,
                "اعلان آزمایشی",
                "اگر این پیام را می‌بینید، اعلان‌های Reminder درست کار می‌کنند."
            )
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

    fun dispose() {
        worker.shutdownNow()
    }
}
