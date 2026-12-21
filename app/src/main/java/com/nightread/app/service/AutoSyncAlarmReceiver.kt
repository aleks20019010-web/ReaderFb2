package com.nightread.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.nightread.app.data.SyncProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Приёмник точных/Doze-устойчивых будильников AlarmManager для запуска автосинхронизации строго по расписанию.
 */
class AutoSyncAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID)
        val provider = SyncProvider.fromId(providerId)
        val appCtx = context.applicationContext
        val pendingResult = goAsync()
        Log.d("AutoSyncAlarmReceiver", "Alarm triggered for auto-sync provider=${provider.id}")
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                AutoSyncScheduler.triggerImmediateAutoSyncFromAlarm(appCtx, provider)
            } catch (e: Exception) {
                Log.e("AutoSyncAlarmReceiver", "Failed to handle auto-sync alarm for ${provider.id}", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_PROVIDER_ID = "extra_provider_id"
    }
}
