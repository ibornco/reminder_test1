package com.iborn.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Android drops all alarms on reboot and replaces the package on update, so the
 * saved schedule has to be registered again.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                NotificationHelper.ensureChannels(context)
                NotificationScheduler.rescheduleSaved(context)
            }
        }
    }
}
