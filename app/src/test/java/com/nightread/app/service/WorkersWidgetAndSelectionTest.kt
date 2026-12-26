package com.nightread.app.service

import android.appwidget.AppWidgetManager
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nightread.app.R
import com.nightread.app.data.AutoSyncStatus
import com.nightread.app.data.BookEntity
import com.nightread.app.data.KaraDavConfig
import com.nightread.app.data.KaraDavManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.SyncOutboxManager
import com.nightread.app.data.SyncSettingsManager
import com.nightread.app.data.YandexDiskManager
import com.nightread.app.ui.BookAdapter
import com.nightread.app.ui.BookSelectionHelper
import com.nightread.app.ui.ContinueReadingWidgetProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Answers
import org.mockito.Mockito
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
class WorkersWidgetAndSelectionTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        runCatching {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        SyncOutboxManager.clearAll(context)
        SyncSettingsManager.setSyncing(context, false)
        SyncSettingsManager.setAutoProgressPushEnabled(context, true)
        SyncSettingsManager.setAutoSyncStatus(context, AutoSyncStatus.IDLE)
        SettingsManager.setAutoSyncEnabled(context, false)
        SettingsManager.setKaraDavAutoSyncEnabled(context, false)
        YandexDiskManager.clearToken(context)
        KaraDavManager.clearConfig(context)
        context.getSharedPreferences("silent_prefetch_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After
    fun tearDown() {
        SyncOutboxManager.clearAll(context)
        SyncSettingsManager.setSyncing(context, false)
        YandexDiskManager.clearToken(context)
        KaraDavManager.clearConfig(context)
    }

    private fun mockParams(
        input: Data = Data.EMPTY,
        attemptCount: Int = 0
    ): WorkerParameters {
        val params = Mockito.mock(WorkerParameters::class.java, Answers.RETURNS_DEEP_STUBS)
        whenever(params.id).thenReturn(UUID.randomUUID())
        whenever(params.inputData).thenReturn(input)
        whenever(params.runAttemptCount).thenReturn(attemptCount)
        whenever(params.backgroundExecutor).thenReturn(Executor { command -> command.run() })
        return params
    }

    // -------------------------------------------------------------------------
    // AutoSyncWorker
    // -------------------------------------------------------------------------

    @Test
    fun autoSyncWorker_returnsSuccessWithoutProvidersAndClearsStaleSyncFlag(): Unit = runBlocking {
        SyncSettingsManager.setSyncing(context, true)
        val worker = AutoSyncWorker(context, mockParams(workDataOf(SyncWorker.KEY_SYNC_PROVIDER to SyncWorker.PROVIDER_ALL)))

        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        assertFalse("Stale isSyncing flag should be cleared", SyncSettingsManager.isSyncing(context))

        val fgInfo = worker.getForegroundInfo()
        assertEquals(2003, fgInfo.notificationId)
        assertNotNull(fgInfo.notification)
    }

    // -------------------------------------------------------------------------
    // ProgressSyncWorker
    // -------------------------------------------------------------------------

    @Test
    fun progressSyncWorker_handlesDisabledNoProviderSyncingAndEmptyOutbox(): Unit = runBlocking {
        val worker = ProgressSyncWorker(context, mockParams())

        SyncSettingsManager.setAutoProgressPushEnabled(context, false)
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(AutoSyncStatus.DISABLED, SyncSettingsManager.getAutoSyncStatusEvent(context).status)

        SyncSettingsManager.setAutoProgressPushEnabled(context, true)
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(AutoSyncStatus.IDLE, SyncSettingsManager.getAutoSyncStatusEvent(context).status)

        KaraDavManager.saveConfig(context, KaraDavConfig(serverUrl = "http://127.0.0.1:8080/webdav"))
        SyncSettingsManager.setSyncing(context, true)
        assertEquals(ListenableWorker.Result.retry(), worker.doWork())
        assertEquals(AutoSyncStatus.DEFERRED, SyncSettingsManager.getAutoSyncStatusEvent(context).status)

        SyncSettingsManager.setSyncing(context, false)
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
    }

    @Test
    fun progressSyncWorker_scheduleProgressSyncEnqueuesOutboxAndRespectsGuards() {
        ProgressSyncWorker.scheduleProgressSync(context, "", 100)
        assertFalse(SyncOutboxManager.hasPending(context))

        ProgressSyncWorker.scheduleProgressSync(context, "book_sha_1", 0)
        assertFalse(SyncOutboxManager.hasPending(context))

        ProgressSyncWorker.scheduleProgressSync(context, "book_sha_1", 250, timestamp = 1_000L)
        assertTrue(SyncOutboxManager.hasPending(context))
        assertEquals(1, SyncOutboxManager.getPendingCount(context))

        ProgressSyncWorker.schedulePendingSync(context, delaySeconds = 1L)
        assertTrue(SyncOutboxManager.hasPending(context))
    }

    // -------------------------------------------------------------------------
    // SilentBookPrefetchWorker
    // -------------------------------------------------------------------------

    @Test
    fun silentBookPrefetchWorker_handlesEmptyLibraryAndCooldownScheduling(): Unit = runBlocking {
        val worker = SilentBookPrefetchWorker(context, mockParams(workDataOf("series_only" to true)))
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)

        SilentBookPrefetchWorker.schedulePeriodic(context)
        SilentBookPrefetchWorker.scheduleNextSeriesVolumePrefetch(context)
        val prefs = context.getSharedPreferences("silent_prefetch_prefs", Context.MODE_PRIVATE)
        val firstTs = prefs.getLong("last_series_trigger_ms", 0L)
        assertTrue(firstTs > 0L)

        // Second immediate call must honor 6-hour cooldown and keep timestamp unchanged
        SilentBookPrefetchWorker.scheduleNextSeriesVolumePrefetch(context)
        assertEquals(firstTs, prefs.getLong("last_series_trigger_ms", 0L))
    }

    // -------------------------------------------------------------------------
    // ContinueReadingWidgetProvider
    // -------------------------------------------------------------------------

    @Test
    fun continueReadingWidgetProvider_handlesEmptyWidgetUpdateSafely() {
        val provider = ContinueReadingWidgetProvider()
        assertNotNull(provider)
        assertNotNull(AppWidgetManager.getInstance(context))
        // No widgets registered: should safely return without launching updates or crashing
        ContinueReadingWidgetProvider.updateAllWidgets(context)
    }

    // -------------------------------------------------------------------------
    // BookSelectionHelper
    // -------------------------------------------------------------------------

    @Test
    fun bookSelectionHelper_togglesHeaderTitleButtonsAndBackPress() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.setTheme(R.style.Theme_NightRead)

        val headerView = LayoutInflater.from(activity).inflate(R.layout.layout_glass_header, null, false)
        val tvTitle = headerView.findViewById<TextView>(R.id.header_title)
        val btnLeft = headerView.findViewById<View>(R.id.header_btn_left)

        val books = listOf(
            BookEntity(sha1 = "s1", title = "Книга 1", author = "Автор 1"),
            BookEntity(sha1 = "s2", title = "Книга 2", author = "Автор 2")
        )
        val adapter = BookAdapter(books = books, onOpenBook = { _, _ -> })
        var normalLeftClicked = false

        val helper = BookSelectionHelper(
            context = activity,
            activity = activity,
            glassHeader = headerView,
            adapter = adapter,
            lifecycleOwner = activity,
            backPressedDispatcher = activity.onBackPressedDispatcher,
            normalTitle = "Библиотека",
            normalLeftIconRes = R.drawable.ic_action_menu,
            onNormalLeftClick = { normalLeftClicked = true }
        )

        assertEquals("Библиотека", tvTitle.text.toString())
        helper.updateNormalTitle("Все книги")
        assertEquals("Все книги", tvTitle.text.toString())

        btnLeft.performClick()
        assertTrue(normalLeftClicked)

        adapter.enterSelectionMode(books.first())
        assertEquals("Выбрано: 1", tvTitle.text.toString())

        helper.updateNormalTitle("Новая библиотека")
        // Title must stay in selection count format while selection mode is active
        assertEquals("Выбрано: 1", tvTitle.text.toString())

        adapter.toggleSelectAll()
        assertEquals("Выбрано: 2", tvTitle.text.toString())

        activity.onBackPressedDispatcher.onBackPressed()
        assertFalse(adapter.isSelectionMode)
        assertEquals("Новая библиотека", tvTitle.text.toString())
    }
}
