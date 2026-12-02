package com.iborn.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Fires when an alarm set by [NotificationScheduler] is due. Daily reminders
 * (open price discrepancies) re-arm themselves for the next day.
 */
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(NotificationHelper.EXTRA_ID) ?: return
        val title = intent.getStringExtra(NotificationHelper.EXTRA_TITLE).orEmpty()
        val body = intent.getStringExtra(NotificationHelper.EXTRA_BODY).orEmpty()
        val channel = intent.getStringExtra(NotificationHelper.EXTRA_CHANNEL)
            ?: NotificationHelper.CHANNEL_REMINDERS

        if (title.isNotBlank()) {
            NotificationHelper.show(context, id, channel, title, body)
        }

        if (intent.getBooleanExtra(NotificationHelper.EXTRA_REPEAT, false)) {
            NotificationScheduler.scheduleRepeating(
                context = context,
                id = id,
                channel = channel,
                title = title,
                body = body,
                hour = intent.getIntExtra(NotificationHelper.EXTRA_HOUR, 10),
                minute = intent.getIntExtra(NotificationHelper.EXTRA_MINUTE, 0)
            )
        }
    }
}
