package com.nightread.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nightread.app.data.SettingsManager

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON" ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            if (SettingsManager.isAnyAutoSyncEnabled(context)) {
                AutoSyncScheduler.scheduleAutoSync(context, forceReplace = false)
            }
            if (action == Intent.ACTION_BOOT_COMPLETED ||
                action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                action == "android.intent.action.QUICKBOOT_POWERON" ||
                action == "com.htc.intent.action.QUICKBOOT_POWERON"
            ) {
                AutoDiscoveryWorker.schedule(context)
                AutoDiscoveryWorker.scheduleContentTriggered(context)
                SilentBookPrefetchWorker.schedulePeriodic(context)
            }
        }
    }
}
