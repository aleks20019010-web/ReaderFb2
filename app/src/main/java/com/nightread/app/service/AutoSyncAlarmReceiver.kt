package com.nightread.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.nightread.app.data.SyncProvider

/**
 * Приёмник точных/Doze-устойчивых будильников AlarmManager для запуска автосинхронизации строго по расписанию.
 */
class AutoSyncAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID)
        val provider = SyncProvider.fromId(providerId)
        Log.d("AutoSyncAlarmReceiver", "Alarm triggered for auto-sync provider=${provider.id}")
        AutoSyncScheduler.triggerImmediateAutoSyncFromAlarm(context.applicationContext, provider)
    }

    companion object {
        const val EXTRA_PROVIDER_ID = "extra_provider_id"
    }
}
