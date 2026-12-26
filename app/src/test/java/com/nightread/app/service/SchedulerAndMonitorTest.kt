package com.nightread.app.service

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.SyncProvider
import com.nightread.app.scanner.MemoryMonitor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SchedulerAndMonitorTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        runCatching {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        context.getSharedPreferences("auto_sync_schedule_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        SettingsManager.setAutoSyncEnabled(context, false)
        SettingsManager.setKaraDavAutoSyncEnabled(context, false)
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("auto_sync_schedule_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        SettingsManager.setAutoSyncEnabled(context, false)
        SettingsManager.setKaraDavAutoSyncEnabled(context, false)
    }

    // -------------------------------------------------------------------------
    // AutoSyncScheduler
    // -------------------------------------------------------------------------

    @Test
    fun autoSyncScheduler_formatsSummariesNamesWorkAndHandlesDisabledProviders() {
        assertEquals("YandexAutoSyncWork", AutoSyncScheduler.workNameFor(SyncProvider.YANDEX_DISK))
        assertEquals("KaraDavAutoSyncWork", AutoSyncScheduler.workNameFor(SyncProvider.KARADAV))
        assertEquals("YandexAutoSyncImmediateWork", AutoSyncScheduler.immediateWorkNameFor(SyncProvider.YANDEX_DISK))
        assertEquals("KaraDavAutoSyncImmediateWork", AutoSyncScheduler.immediateWorkNameFor(SyncProvider.KARADAV))

        assertFalse(AutoSyncScheduler.isProviderEnabledAndConfigured(context, SyncProvider.YANDEX_DISK))
        assertFalse(AutoSyncScheduler.isProviderEnabledAndConfigured(context, SyncProvider.KARADAV))
        assertNull(AutoSyncScheduler.formatNextSyncSummary(context, SyncProvider.YANDEX_DISK))
        assertNull(AutoSyncScheduler.formatLastSyncSummary(context, SyncProvider.YANDEX_DISK))

        // Record success & failure outcomes and verify truncation + formatting
        val ts = 1_700_000_000_000L
        AutoSyncScheduler.recordAutoSyncOutcome(context, SyncProvider.YANDEX_DISK, true, "OK 5 книг", ts)
        val okSummary = AutoSyncScheduler.formatLastSyncSummary(context, SyncProvider.YANDEX_DISK)
        assertNotNull(okSummary)
        assertTrue(okSummary!!.startsWith("Последний:"))
        assertTrue(okSummary.contains("OK 5 книг"))

        val longError = "E".repeat(200)
        AutoSyncScheduler.recordAutoSyncOutcome(context, SyncProvider.KARADAV, false, longError, ts)
        val errSummary = AutoSyncScheduler.formatLastSyncSummary(context, SyncProvider.KARADAV)
        assertNotNull(errSummary)
        assertTrue(errSummary!!.startsWith("Ошибка ("))
        assertTrue(errSummary.length < 180)

        // Calling schedule/retry while disabled cancels cleanly without crashing
        AutoSyncScheduler.scheduleAutoSync(context, forceReplace = true)
        AutoSyncScheduler.onAutoSyncFinished(context, SyncWorker.PROVIDER_ALL, succeeded = true)
        AutoSyncScheduler.scheduleRetryAfterFailure(context, SyncProvider.YANDEX_DISK)
        AutoSyncScheduler.scheduleRetryWhenBusy(context, SyncWorker.PROVIDER_KARADAV)
    }

    // -------------------------------------------------------------------------
    // BootReceiver
    // -------------------------------------------------------------------------

    @Test
    fun bootReceiver_handlesBootTimeChangeNullAndUnrelatedIntentsSafely() {
        val receiver = BootReceiver()
        receiver.onReceive(context, null)
        receiver.onReceive(context, Intent("com.example.UNRELATED"))
        receiver.onReceive(context, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        receiver.onReceive(context, Intent(Intent.ACTION_TIME_CHANGED))
        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
    }

    // -------------------------------------------------------------------------
    // MemoryMonitor
    // -------------------------------------------------------------------------

    @Test
    fun memoryMonitor_reportsConsistentHeapMetricsAndStatusText() {
        val monitor = MemoryMonitor()
        val maxMb = monitor.getMaxMemoryMB()
        val usedMb = monitor.getUsedMemoryMB()
        val freeMb = monitor.getFreeMemoryMB()

        assertTrue(maxMb > 0L)
        assertTrue(usedMb >= 0L)
        assertTrue(freeMb >= 0L)
        assertTrue(usedMb <= maxMb)

        val status = monitor.getMemoryStatus()
        assertTrue(status.contains("MB /"))
        assertTrue(status.contains("свободно"))

        // Calling isMemoryLow() executes cleanly and returns a boolean consistent with threshold
        val isLow = monitor.isMemoryLow()
        val expectedLow = (Runtime.getRuntime().maxMemory() - (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory())) <
            Runtime.getRuntime().maxMemory() * 0.15f
        assertEquals(expectedLow, isLow)
    }
}
