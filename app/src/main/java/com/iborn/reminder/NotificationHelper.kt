package com.iborn.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Creates the notification channels and posts the reminders that the WebView
 * layer schedules. Everything is local: no push service and no network needed.
 */
object NotificationHelper {
    const val CHANNEL_REMINDERS = "reminder_items"
    const val CHANNEL_EXPIRY = "reminder_expiry"
    const val CHANNEL_PRICES = "reminder_prices"

    const val EXTRA_ID = "extra_id"
    const val EXTRA_CHANNEL = "extra_channel"
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_BODY = "extra_body"
    const val EXTRA_REPEAT = "extra_repeat_daily"
    const val EXTRA_HOUR = "extra_hour"
    const val EXTRA_MINUTE = "extra_minute"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_REMINDERS,
                "یادآورها و کارها",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "یادآورهای شخصی و کارهای روزانه در زمان تعیین‌شده"
                enableVibration(true)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_EXPIRY,
                "انقضای محصولات",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "هشدار هفت روز و یک روز پیش از تاریخ انقضا"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PRICES,
                "مغایرت قیمت",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "یادآوری روزانه مغایرت‌های قیمت باز"
            }
        )
    }

    fun canPostNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return manager.canScheduleExactAlarms()
    }

    fun show(context: Context, id: String, channelId: String, title: String, body: String) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val openApp = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            id.hashCode(),
            openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setShowWhen(true)
            .setContentIntent(contentIntent)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(id.hashCode(), notification)
    }
}
