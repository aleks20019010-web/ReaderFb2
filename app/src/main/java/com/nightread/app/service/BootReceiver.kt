package com.nightread.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.nightread.app.data.SettingsManager

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON" ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            runCatching {
                if (SettingsManager.isAnyAutoSyncEnabled(context)) {
                    AutoSyncScheduler.scheduleAutoSync(context, forceReplace = false)
                }
            }.onFailure { e ->
                Log.w("BootReceiver", "Failed to schedule auto-sync on $action", e)
            }
            if (action == Intent.ACTION_BOOT_COMPLETED ||
                action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                action == "android.intent.action.QUICKBOOT_POWERON" ||
                action == "com.htc.intent.action.QUICKBOOT_POWERON"
            ) {
                runCatching { AutoDiscoveryWorker.schedule(context) }
                    .onFailure { e -> Log.w("BootReceiver", "Failed to schedule AutoDiscoveryWorker on $action", e) }
                runCatching { AutoDiscoveryWorker.scheduleContentTriggered(context) }
                    .onFailure { e -> Log.w("BootReceiver", "Failed to schedule content trigger on $action", e) }
                runCatching { SilentBookPrefetchWorker.schedulePeriodic(context) }
                    .onFailure { e -> Log.w("BootReceiver", "Failed to schedule SilentBookPrefetchWorker on $action", e) }
            }
        }
    }
}
