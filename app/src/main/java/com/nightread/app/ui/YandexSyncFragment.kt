package com.nightread.app.ui

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.format.Formatter
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.CloudProgressSyncHelper
import com.nightread.app.data.DiscoveredWebDavServer
import com.nightread.app.data.KaraDavConfig
import com.nightread.app.data.KaraDavDiscoveryHelper
import com.nightread.app.data.KaraDavManager
import com.nightread.app.data.KaraDavSyncBackend
import com.nightread.app.data.PositionHistoryManager
import com.nightread.app.data.ReadingPositionAnchorHelper
import com.nightread.app.data.SafeProgressManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.SyncBackendFactory
import com.nightread.app.data.SyncCancellationManager
import com.nightread.app.data.SyncErrorHandler
import com.nightread.app.data.SyncNetworkChecker
import com.nightread.app.data.SyncProvider
import com.nightread.app.data.SyncSettingsManager
import com.nightread.app.data.YandexDiskManager
import com.nightread.app.data.YandexSyncState
import com.nightread.app.service.SyncWorker
import com.nightread.app.ui.theme.MyApplicationTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Экран синхронизации книг, заметок и прогресса чтения.
 * Поддерживает Яндекс Диск и KaraDAV (WebDAV).
 */
class YandexSyncFragment : Fragment() {

    companion object {
        private const val TAG = "YandexSyncFragment"

        fun newInstance(): YandexSyncFragment = YandexSyncFragment()
    }

    private lateinit var btnMenu: ImageButton
    private lateinit var btnProviderYandex: MaterialButton
    private lateinit var btnProviderKaraDav: MaterialButton

    // Yandex Disk views
    private lateinit var cardConnection: View
    private lateinit var statusValue: TextView
    private lateinit var layoutStorage: LinearLayout
    private lateinit var txtUsername: TextView
    private lateinit var txtStorage: TextView
    private lateinit var progressStorage: ProgressBar
    private lateinit var btnConnect: Button
    private lateinit var btnDisconnect: Button

    // KaraDAV views
    private lateinit var cardKaraDavConnection: View
    private lateinit var karaDavStatusValue: TextView
    private lateinit var layoutKaraDavInfo: LinearLayout
    private lateinit var txtKaraDavUrl: TextView
    private lateinit var txtKaraDavAuth: TextView
    private lateinit var btnKaraDavConfigure: Button
    private lateinit var btnKaraDavTest: Button
    private lateinit var btnKaraDavDisconnect: Button

    // Sync controls views
    private lateinit var cardSync: View
    private lateinit var txtSyncParamsDesc: TextView
    private lateinit var txtSyncFolder: TextView
    private lateinit var btnSelectFolder: Button
    private lateinit var switchProgressAndNotesOnly: SwitchCompat
    private lateinit var switchAutoProgressPush: SwitchCompat
    private lateinit var layoutAutoSyncStatus: View
    private lateinit var viewAutoSyncDot: View
    private lateinit var txtAutoSyncStatus: TextView
    private lateinit var btnSyncNow: Button
    private lateinit var btnSyncBoth: Button

    private lateinit var txtLocalDownloadFolder: TextView
    private lateinit var btnSelectLocalFolder: Button

    // Progress views
    private lateinit var layoutSyncProgress: LinearLayout
    private lateinit var txtSyncStatus: TextView
    private lateinit var progressSync: ProgressBar
    private lateinit var txtSyncProgressCount: TextView
    private lateinit var txtRemainingTime: TextView
    private lateinit var txtSyncStatsDetail: TextView
    private lateinit var btnCancelSync: Button

    private lateinit var layoutIndividualProgress: LinearLayout
    private lateinit var txtCurrentFileName: TextView
    private lateinit var progressIndividual: ProgressBar
    private lateinit var txtIndividualProgressCount: TextView

    private lateinit var composeSyncAnimation: ComposeView
    private lateinit var txtLastSync: TextView

    private var selectedProvider: SyncProvider = SyncProvider.YANDEX_DISK
    private var pendingSyncMode: String = SyncWorker.PROVIDER_YANDEX

    private var duplicatesDialogShowing = false
    private var duplicatesDialog: AlertDialog? = null
    private var activeDialog: AlertDialog? = null
    private var progressPullJob: kotlinx.coroutines.Job? = null
    private var yandexInfoJob: kotlinx.coroutines.Job? = null
    private var pendingConflictsCard: LinearLayout? = null
    private var txtPendingConflictsTitle: TextView? = null

    private val authLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (!isAdded) return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            CustomToast.show(ctx, "Авторизация прошла успешно!")
            updateUi()
        }
    }

    private val selectLocalFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val ctx = requireContext()
            try {
                val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                ctx.contentResolver.takePersistableUriPermission(uri, takeFlags)
                SyncSettingsManager.setDownloadFolderUri(ctx, uri.toString())
                updateLocalFolderDisplay()
                CustomToast.show(ctx, "Локальная папка успешно изменена!")
            } catch (e: Exception) {
                Log.e(TAG, "Error taking persistable permission for uri: $uri", e)
                CustomToast.show(ctx, "Не удалось получить доступ к папке. Попробуйте другую.")
            }
        }
    }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            context?.let { ctx ->
                CustomToast.show(ctx, "Разрешение отклонено. Синхронизация запустится без уведомлений.")
            }
        }
        startForegroundSync(pendingSyncMode)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_sync, container, false)
        GalaxyBgHelper.applyBackground(view)

        btnMenu = view.findViewById(R.id.header_btn_left)
        view.findViewById<TextView>(R.id.header_title)?.text = getString(R.string.drawer_sync)

        btnProviderYandex = view.findViewById(R.id.btnProviderYandex)
        btnProviderKaraDav = view.findViewById(R.id.btnProviderKaraDav)

        cardConnection = view.findViewById(R.id.cardConnection)
        statusValue = view.findViewById(R.id.statusValue)
        layoutStorage = view.findViewById(R.id.layoutStorage)
        txtUsername = view.findViewById(R.id.txtUsername)
        txtStorage = view.findViewById(R.id.txtStorage)
        progressStorage = view.findViewById(R.id.progressStorage)
        btnConnect = view.findViewById(R.id.btnConnect)
        btnDisconnect = view.findViewById(R.id.btnDisconnect)

        cardKaraDavConnection = view.findViewById(R.id.cardKaraDavConnection)
        karaDavStatusValue = view.findViewById(R.id.karaDavStatusValue)
        layoutKaraDavInfo = view.findViewById(R.id.layoutKaraDavInfo)
        txtKaraDavUrl = view.findViewById(R.id.txtKaraDavUrl)
        txtKaraDavAuth = view.findViewById(R.id.txtKaraDavAuth)
        btnKaraDavConfigure = view.findViewById(R.id.btnKaraDavConfigure)
        btnKaraDavTest = view.findViewById(R.id.btnKaraDavTest)
        btnKaraDavDisconnect = view.findViewById(R.id.btnKaraDavDisconnect)

        cardSync = view.findViewById(R.id.cardSync)
        txtSyncParamsDesc = view.findViewById(R.id.txtSyncParamsDesc)
        switchProgressAndNotesOnly = view.findViewById(R.id.switchProgressAndNotesOnly)
        switchAutoProgressPush = view.findViewById(R.id.switchAutoProgressPush)
        layoutAutoSyncStatus = view.findViewById(R.id.layoutAutoSyncStatus)
        viewAutoSyncDot = view.findViewById(R.id.viewAutoSyncDot)
        txtAutoSyncStatus = view.findViewById(R.id.txtAutoSyncStatus)
        btnSyncNow = view.findViewById(R.id.btnSyncNow)
        btnSyncBoth = view.findViewById(R.id.btnSyncBoth)
        txtSyncFolder = view.findViewById(R.id.txtSyncFolder)
        btnSelectFolder = view.findViewById(R.id.btnSelectFolder)

        txtLocalDownloadFolder = view.findViewById(R.id.txtLocalDownloadFolder)
        btnSelectLocalFolder = view.findViewById(R.id.btnSelectLocalFolder)

        layoutSyncProgress = view.findViewById(R.id.layoutSyncProgress)
        txtSyncStatus = view.findViewById(R.id.txtSyncStatus)
        progressSync = view.findViewById(R.id.progressSync)
        txtSyncProgressCount = view.findViewById(R.id.txtSyncProgressCount)
        txtRemainingTime = view.findViewById(R.id.txtRemainingTime)
        txtSyncStatsDetail = view.findViewById(R.id.txtSyncStatsDetail)
        btnCancelSync = view.findViewById(R.id.btnCancelSync)

        layoutIndividualProgress = view.findViewById(R.id.layoutIndividualProgress)
        txtCurrentFileName = view.findViewById(R.id.txtCurrentFileName)
        progressIndividual = view.findViewById(R.id.progressIndividual)
        txtIndividualProgressCount = view.findViewById(R.id.txtIndividualProgressCount)

        composeSyncAnimation = view.findViewById(R.id.composeSyncAnimation)
        composeSyncAnimation.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MyApplicationTheme {
                    val syncState by YandexSyncState.state.collectAsStateWithLifecycle()
                    SyncAnimationScreen(syncState)
                }
            }
        }

        txtLastSync = view.findViewById(R.id.txtLastSync)
        setupPendingConflictsCard(view.context, txtLastSync)

        selectedProvider = SyncSettingsManager.getSelectedProvider(requireContext())

        switchProgressAndNotesOnly.isChecked = SyncSettingsManager.isSyncProgressAndNotesOnly(requireContext())
        switchProgressAndNotesOnly.setOnCheckedChangeListener { _, isChecked ->
            SyncSettingsManager.setSyncProgressAndNotesOnly(requireContext(), isChecked)
        }

        val switchSyncProfileAndTts = view.findViewById<SwitchCompat>(R.id.switchSyncProfileAndTts)
        switchSyncProfileAndTts.isChecked = SyncSettingsManager.isSyncProfileAndTtsEnabled(requireContext())
        switchSyncProfileAndTts.setOnCheckedChangeListener { _, isChecked ->
            SyncSettingsManager.setSyncProfileAndTtsEnabled(requireContext(), isChecked)
        }

        val switchSyncReadingStats = view.findViewById<SwitchCompat>(R.id.switchSyncReadingStats)
        switchSyncReadingStats.isChecked = SyncSettingsManager.isSyncReadingStatsEnabled(requireContext())
        switchSyncReadingStats.setOnCheckedChangeListener { _, isChecked ->
            SyncSettingsManager.setSyncReadingStatsEnabled(requireContext(), isChecked)
        }

        switchAutoProgressPush.isChecked = SyncSettingsManager.isAutoProgressPushEnabled(requireContext())
        updateAutoSyncStatusUi(SyncSettingsManager.getAutoSyncStatusEvent(requireContext()))
        switchAutoProgressPush.setOnCheckedChangeListener { _, isChecked ->
            SyncSettingsManager.setAutoProgressPushEnabled(requireContext(), isChecked)
        }
        layoutAutoSyncStatus.setOnClickListener {
            showOutboxQueueDialog()
        }

        btnMenu.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }

        btnProviderYandex.setOnClickListener {
            selectedProvider = SyncProvider.YANDEX_DISK
            SyncSettingsManager.setSelectedProvider(requireContext(), selectedProvider)
            updateUi()
        }

        btnProviderKaraDav.setOnClickListener {
            selectedProvider = SyncProvider.KARADAV
            SyncSettingsManager.setSelectedProvider(requireContext(), selectedProvider)
            updateUi()
        }

        btnConnect.setOnClickListener {
            val intent = Intent(requireContext(), YandexAuthActivity::class.java)
            authLauncher.launch(intent)
        }

        btnDisconnect.setOnClickListener {
            YandexDiskManager.clearToken(requireContext())
            CustomToast.show(requireContext(), "Вы успешно вышли из аккаунта Яндекс")
            updateUi()
        }

        btnKaraDavConfigure.setOnClickListener {
            showKaraDavConfigDialog()
        }

        btnKaraDavTest.setOnClickListener {
            testSavedKaraDavConnection()
        }

        btnKaraDavDisconnect.setOnClickListener {
            KaraDavManager.clearConfig(requireContext())
            CustomToast.show(requireContext(), "Подключение KaraDAV отключено")
            updateUi()
        }

        btnSelectFolder.setOnClickListener {
            when (selectedProvider) {
                SyncProvider.KARADAV -> showKaraDavFolderDialog()
                SyncProvider.YANDEX_DISK -> showYandexFolderSelectionDialog()
            }
        }

        btnSelectLocalFolder.setOnClickListener {
            selectLocalFolderLauncher.launch(null)
        }

        btnSyncNow.setOnClickListener {
            if (YandexSyncState.state.value.isRunning) {
                cancelForegroundSync()
            } else {
                startSyncWithPermissionsCheck(syncWorkerModeFor(selectedProvider))
            }
        }

        btnSyncBoth.setOnClickListener {
            startSyncWithPermissionsCheck(SyncWorker.PROVIDER_ALL)
        }

        btnCancelSync.setOnClickListener {
            cancelForegroundSync()
        }

        return view
    }

    private fun syncWorkerModeFor(provider: SyncProvider): String = when (provider) {
        SyncProvider.YANDEX_DISK -> SyncWorker.PROVIDER_YANDEX
        SyncProvider.KARADAV -> SyncWorker.PROVIDER_KARADAV
    }

    private fun isAnySyncWorkerActive(workManager: androidx.work.WorkManager): Boolean {
        val manualInfos = workManager.getWorkInfosForUniqueWork("YandexSyncUniqueWork").get()
        val yandexAutoInfos = workManager.getWorkInfosForUniqueWork("YandexAutoSyncWork").get()
        val yandexImmInfos = workManager.getWorkInfosForUniqueWork("YandexAutoSyncImmediateWork").get()
        val karaDavAutoInfos = workManager.getWorkInfosForUniqueWork("KaraDavAutoSyncWork").get()
        val karaDavImmInfos = workManager.getWorkInfosForUniqueWork("KaraDavAutoSyncImmediateWork").get()
        return manualInfos.any {
            it.state == androidx.work.WorkInfo.State.RUNNING ||
                it.state == androidx.work.WorkInfo.State.ENQUEUED
        } || yandexAutoInfos.any {
            it.state == androidx.work.WorkInfo.State.RUNNING
        } || yandexImmInfos.any {
            it.state == androidx.work.WorkInfo.State.RUNNING
        } || karaDavAutoInfos.any {
            it.state == androidx.work.WorkInfo.State.RUNNING
        } || karaDavImmInfos.any {
            it.state == androidx.work.WorkInfo.State.RUNNING
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val context = requireContext().applicationContext
        val workManager = androidx.work.WorkManager.getInstance(context)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val isWorkerActive = withContext(Dispatchers.IO) {
                    isAnySyncWorkerActive(workManager)
                }
                if (!isWorkerActive) {
                    if (SyncSettingsManager.isSyncing(context) || YandexSyncState.state.value.isRunning) {
                        Log.w("SYNC_FRAGMENT_ERROR", "Resetting stale sync state on load.")
                        SyncSettingsManager.setSyncing(context, false)
                        SyncCancellationManager.reset()
                        YandexSyncState.reset()
                    }
                }
            } catch (e: Exception) {
                Log.e("SYNC_FRAGMENT_ERROR", "Error checking WorkManager state", e)
            }
            observeSyncState()
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            updateUi()
            val ctx = context?.applicationContext ?: return
            if (SyncSettingsManager.isSyncing(ctx) || YandexSyncState.state.value.isRunning) {
                return
            }
            progressPullJob?.cancel()
            progressPullJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                PositionHistoryManager.refreshPendingConflictsCount(ctx)
                if (SyncSettingsManager.isSyncing(ctx) || YandexSyncState.state.value.isRunning) {
                    return@launch
                }
                val isWorkerActive = try {
                    isAnySyncWorkerActive(androidx.work.WorkManager.getInstance(ctx))
                } catch (_: Exception) {
                    false
                }
                if (isWorkerActive || SyncCancellationManager.isCancelled()) {
                    return@launch
                }
                val activeBackend = SyncBackendFactory.create(ctx, selectedProvider)
                if (activeBackend.isConfigured(ctx)) {
                    CloudProgressSyncHelper.downloadProgressFromBackend(ctx, activeBackend)
                    PositionHistoryManager.refreshPendingConflictsCount(ctx)
                }
            }
        } catch (e: Exception) {
            Log.e("SYNC_FRAGMENT_ERROR", "Error inside onResume updateUi", e)
        }
    }

    override fun onPause() {
        super.onPause()
        progressPullJob?.cancel()
        progressPullJob = null
    }

    private fun updateUi() {
        if (!isAdded) return
        val ctx = context ?: return

        val yandexAuthorized = YandexDiskManager.isAuthorized(ctx)
        val karaDavConfigured = KaraDavManager.isConfigured(ctx)

        updateProviderTabsUi(yandexAuthorized, karaDavConfigured)

        cardConnection.visibility = View.GONE
        cardKaraDavConnection.visibility = View.GONE

        when (selectedProvider) {
            SyncProvider.YANDEX_DISK -> {
                cardConnection.visibility = View.VISIBLE
                updateYandexCardUi(ctx, yandexAuthorized)
            }
            SyncProvider.KARADAV -> {
                cardKaraDavConnection.visibility = View.VISIBLE
                updateKaraDavCardUi(ctx, karaDavConfigured)
            }
        }

        val activeConfigured = when (selectedProvider) {
            SyncProvider.YANDEX_DISK -> yandexAuthorized
            SyncProvider.KARADAV -> karaDavConfigured
        }
        val isRunning = YandexSyncState.state.value.isRunning

        if (activeConfigured || isRunning) {
            cardSync.visibility = View.VISIBLE
            when (selectedProvider) {
                SyncProvider.KARADAV -> {
                    txtSyncParamsDesc.text = getString(R.string.sync_karadav_params_desc)
                    txtSyncFolder.text = getString(R.string.sync_folder_prefix, KaraDavManager.getSyncFolder(ctx))
                    if (!isRunning) {
                        btnSyncNow.text = getString(R.string.sync_btn_sync_karadav)
                    }
                }
                SyncProvider.YANDEX_DISK -> {
                    txtSyncParamsDesc.text = getString(R.string.sync_params_desc)
                    txtSyncFolder.text = getString(R.string.sync_folder_prefix, YandexDiskManager.getSyncFolder(ctx))
                    if (!isRunning) {
                        btnSyncNow.text = getString(R.string.sync_btn_sync_yandex)
                    }
                }
            }

            val configuredCount = listOf(yandexAuthorized, karaDavConfigured).count { it }
            btnSyncBoth.visibility = if (configuredCount >= 2 && !isRunning) {
                View.VISIBLE
            } else {
                View.GONE
            }

            refreshLastSyncTime()
            updatePendingConflictsCardUi(PositionHistoryManager.refreshPendingConflictsCount(ctx))
        } else {
            cardSync.visibility = View.GONE
            layoutSyncProgress.visibility = View.GONE
        }

        updateLocalFolderDisplay()
    }

    private fun updateProviderTabsUi(
        yandexAuthorized: Boolean,
        karaDavConfigured: Boolean
    ) {
        val goldColor = Color.parseColor("#E5C07B")
        val darkText = Color.parseColor("#12141A")
        val inactiveBg = ContextCompat.getColor(requireContext(), R.color.accent_light)
        val inactiveText = ContextCompat.getColor(requireContext(), R.color.text_secondary)

        fun styleTab(button: MaterialButton, titleRes: Int, configured: Boolean, selected: Boolean) {
            val base = getString(titleRes)
            button.text = if (configured) "$base ✓" else base
            if (selected) {
                button.backgroundTintList = ColorStateList.valueOf(goldColor)
                button.setTextColor(darkText)
            } else {
                button.backgroundTintList = ColorStateList.valueOf(inactiveBg)
                button.setTextColor(inactiveText)
            }
        }

        styleTab(btnProviderYandex, R.string.sync_provider_yandex, yandexAuthorized, selectedProvider == SyncProvider.YANDEX_DISK)
        styleTab(btnProviderKaraDav, R.string.sync_provider_karadav, karaDavConfigured, selectedProvider == SyncProvider.KARADAV)
    }

    private fun updateYandexCardUi(ctx: android.content.Context, authorized: Boolean) {
        if (authorized) {
            statusValue.text = getString(R.string.sync_status_connected)
            statusValue.setTextColor(Color.parseColor("#E5C07B"))
            btnConnect.visibility = View.GONE
            btnDisconnect.visibility = View.VISIBLE
            layoutStorage.visibility = View.VISIBLE
            txtUsername.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            txtStorage.visibility = View.VISIBLE
            progressStorage.visibility = View.VISIBLE

            yandexInfoJob?.cancel()
            yandexInfoJob = viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val info = YandexDiskManager.getDiskInfo(ctx)
                    if (!isAdded) return@launch
                    statusValue.text = getString(R.string.sync_status_connected)
                    statusValue.setTextColor(Color.parseColor("#E5C07B"))
                    txtUsername.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                    txtStorage.visibility = View.VISIBLE
                    progressStorage.visibility = View.VISIBLE

                    val userName = info.user?.displayName ?: info.user?.login ?: getString(R.string.unknown_title)
                    txtUsername.text = getString(R.string.sync_user_prefix, userName)

                    val usedStr = Formatter.formatFileSize(ctx, info.usedSpace)
                    val totalStr = Formatter.formatFileSize(ctx, info.totalSpace)
                    txtStorage.text = getString(R.string.sync_storage_format, usedStr, totalStr)

                    val percent = if (info.totalSpace > 0) {
                        ((info.usedSpace.toDouble() / info.totalSpace) * 100).toInt()
                    } else {
                        0
                    }
                    progressStorage.progress = percent
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("SYNC_FRAGMENT_ERROR", "Error loading disk info in updateUi", e)
                    if (!isAdded) return@launch
                    if (!YandexDiskManager.isAuthorized(ctx)) {
                        CustomToast.show(ctx, "Сессия Яндекс Диска истекла, войдите заново")
                        updateUi()
                        return@launch
                    }
                    statusValue.text = "Нет связи"
                    statusValue.setTextColor(Color.parseColor("#EF5350"))
                    val friendly = com.nightread.app.data.SyncErrorHandler.getUserFriendlyMessage(e)
                    val vpnActive = SyncNetworkChecker(ctx).isVpnActive()
                    val vpnSuffix = if (vpnActive && !friendly.contains("VPN", ignoreCase = true)) {
                        "\nВозможно, мешает активный VPN."
                    } else {
                        ""
                    }
                    txtUsername.text = "Ошибка: $friendly$vpnSuffix"
                    txtUsername.setTextColor(Color.parseColor("#EF5350"))
                    txtStorage.visibility = View.GONE
                    progressStorage.visibility = View.GONE
                }
            }
        } else {
            yandexInfoJob?.cancel()
            yandexInfoJob = null
            statusValue.text = getString(R.string.sync_status_not_authorized)
            statusValue.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            btnConnect.visibility = View.VISIBLE
            btnDisconnect.visibility = View.GONE
            layoutStorage.visibility = View.GONE
        }
    }

    private fun updateKaraDavCardUi(ctx: android.content.Context, configured: Boolean) {
        val config = KaraDavManager.getConfig(ctx)
        if (configured) {
            karaDavStatusValue.text = getString(R.string.sync_status_connected)
            karaDavStatusValue.setTextColor(Color.parseColor("#E5C07B"))
            layoutKaraDavInfo.visibility = View.VISIBLE
            txtKaraDavUrl.text = getString(R.string.sync_karadav_server_prefix, config.serverUrl)
            txtKaraDavAuth.text = if (config.username.isNotBlank()) {
                getString(R.string.sync_karadav_auth_user, config.username)
            } else {
                getString(R.string.sync_karadav_auth_anonymous)
            }
            btnKaraDavConfigure.text = getString(R.string.sync_karadav_btn_edit)
            btnKaraDavTest.visibility = View.VISIBLE
            btnKaraDavDisconnect.visibility = View.VISIBLE
        } else {
            karaDavStatusValue.text = getString(R.string.sync_status_not_configured)
            karaDavStatusValue.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            layoutKaraDavInfo.visibility = View.GONE
            btnKaraDavConfigure.text = getString(R.string.sync_karadav_btn_configure)
            btnKaraDavTest.visibility = View.GONE
            btnKaraDavDisconnect.visibility = View.GONE
        }
    }

    private fun refreshLastSyncTime() {
        if (!isAdded) return
        val ctx = context ?: return
        val lastSync = when (selectedProvider) {
            SyncProvider.KARADAV -> KaraDavManager.getLastSyncTimestamp(ctx)
            SyncProvider.YANDEX_DISK -> YandexDiskManager.getLastSyncTimestamp(ctx)
        }
        if (lastSync > 0L) {
            val sdf = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault())
            txtLastSync.text = getString(R.string.sync_last_time_format, sdf.format(Date(lastSync)))
        } else {
            txtLastSync.text = getString(R.string.sync_last_time_never)
        }
    }

    private fun showKaraDavConfigDialog() {
        val ctx = context ?: return
        val current = KaraDavManager.getConfig(ctx)
        val density = resources.displayMetrics.density
        val smallGap = (10 * density).toInt()

        val textSecondary = GlassDialogHelper.TEXT_SECONDARY
        val goldColor = GlassDialogHelper.GOLD

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun addFieldLabel(label: String, topMargin: Int = smallGap): TextView {
            return TextView(ctx).apply {
                text = label
                textSize = 12f
                setTextColor(textSecondary)
                setPadding(0, topMargin, 0, (4 * density).toInt())
            }.also { container.addView(it) }
        }

        fun makeInput(initialValue: String, hintText: String, inputTypeFlags: Int = InputType.TYPE_CLASS_TEXT): EditText {
            return GlassDialogHelper.makeInput(
                context = ctx,
                initialText = initialValue,
                hint = hintText,
                inputTypeFlags = inputTypeFlags,
                singleLine = true
            ).also { container.addView(it) }
        }

        addFieldLabel("Адрес сервера KaraDAV (URL)", topMargin = 0)
        val etUrl = makeInput(
            initialValue = current.serverUrl,
            hintText = "http://192.168.1.100:8080",
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        TextView(ctx).apply {
            text = "Укажите IP и порт ПК в домашней сети Wi-Fi/LAN или нажмите «Найти сервер»"
            textSize = 11f
            setTextColor(textSecondary)
            setPadding(0, (4 * density).toInt(), 0, 0)
        }.also { container.addView(it) }

        val btnDiscover = MaterialButton(
            ctx,
            null,
            com.google.android.material.R.attr.borderlessButtonStyle
        ).apply {
            text = "Найти сервер в сети"
            isAllCaps = false
            setTextColor(goldColor)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setPadding(0, (2 * density).toInt(), 0, (2 * density).toInt())
        }
        container.addView(btnDiscover)

        val txtDiscoverStatus = TextView(ctx).apply {
            textSize = 12f
            setTextColor(textSecondary)
            visibility = View.GONE
            setPadding(0, 0, 0, (4 * density).toInt())
        }
        container.addView(txtDiscoverStatus)

        val discoveredListContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, 0, 0, (4 * density).toInt())
        }
        container.addView(discoveredListContainer)

        addFieldLabel("Папка на сервере")
        val etFolder = makeInput(
            initialValue = current.syncFolder.ifBlank { "/Books" },
            hintText = "/Books"
        )

        addFieldLabel("Логин (если требуется)")
        val etUser = makeInput(
            initialValue = current.username,
            hintText = "Оставьте пустым для анонимного доступа"
        )

        addFieldLabel("Пароль (если требуется)")
        val etPass = makeInput(
            initialValue = current.password,
            hintText = "Пароль",
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )

        val cbInsecureSsl = CheckBox(ctx).apply {
            text = "Разрешить самоподписанный HTTPS (SSL)"
            isChecked = current.allowInsecureSsl
            setPadding(0, smallGap, 0, 0)
        }.also { GlassDialogHelper.styleCheckBox(it) }
        container.addView(cbInsecureSsl)

        val txtTestResult = TextView(ctx).apply {
            textSize = 13f
            visibility = View.GONE
            setPadding(0, smallGap, 0, (4 * density).toInt())
        }
        container.addView(txtTestResult)

        val btnTest = MaterialButton(
            ctx,
            null,
            com.google.android.material.R.attr.borderlessButtonStyle
        ).apply {
            text = getString(R.string.sync_karadav_btn_test)
            isAllCaps = false
            setTextColor(goldColor)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        }
        container.addView(btnTest)

        val scrollView = NestedScrollView(ctx).apply {
            addView(container)
        }
        scrollView.post {
            val maxH = (ctx.resources.displayMetrics.heightPixels * 0.56f).toInt()
            if (scrollView.height > maxH) {
                scrollView.layoutParams = scrollView.layoutParams.apply { height = maxH }
            }
        }

        fun collectConfig(): KaraDavConfig {
            return KaraDavConfig(
                serverUrl = etUrl.text.toString().trim(),
                username = etUser.text.toString().trim(),
                password = etPass.text.toString(),
                syncFolder = etFolder.text.toString().trim().ifEmpty { "/Books" },
                allowInsecureSsl = cbInsecureSsl.isChecked
            )
        }

        var discoveryJob: Job? = null
        val foundServers = mutableListOf<DiscoveredWebDavServer>()
        var userPickedServer = false

        fun applyDiscoveredServer(server: DiscoveredWebDavServer) {
            etUrl.setText(server.url)
            etUrl.setSelection(server.url.length)
            txtDiscoverStatus.visibility = View.VISIBLE
            txtDiscoverStatus.setTextColor(GlassDialogHelper.SUCCESS)
            val authHint = if (server.requiresAuth) " (нужен логин/пароль)" else ""
            val httpsHint = if (server.isHttps) " • проверьте SSL при необходимости" else ""
            txtDiscoverStatus.text = "Подставлен адрес: ${server.url}$authHint$httpsHint"
        }

        fun rebuildDiscoveredList() {
            discoveredListContainer.removeAllViews()
            if (foundServers.size <= 1) {
                discoveredListContainer.visibility = View.GONE
                return
            }
            discoveredListContainer.visibility = View.VISIBLE
            TextView(ctx).apply {
                text = "Найденные серверы (нажмите для выбора):"
                textSize = 11f
                setTextColor(textSecondary)
                setPadding(0, (2 * density).toInt(), 0, (4 * density).toInt())
            }.also { discoveredListContainer.addView(it) }

            for (server in foundServers) {
                val authTag = if (server.requiresAuth) " • авторизация" else ""
                MaterialButton(
                    ctx,
                    null,
                    com.google.android.material.R.attr.borderlessButtonStyle
                ).apply {
                    text = "${server.name}\n${server.url}$authTag"
                    isAllCaps = false
                    textSize = 12f
                    gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                    setTextColor(goldColor)
                    backgroundTintList = ColorStateList.valueOf(Color.argb(36, 229, 192, 123))
                    cornerRadius = (10 * density).toInt()
                    setPadding(
                        (12 * density).toInt(),
                        (8 * density).toInt(),
                        (12 * density).toInt(),
                        (8 * density).toInt()
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = (6 * density).toInt()
                    }
                    setOnClickListener {
                        userPickedServer = true
                        applyDiscoveredServer(server)
                    }
                }.also { discoveredListContainer.addView(it) }
            }
        }

        fun stopDiscovery(resetLabel: Boolean = true) {
            discoveryJob?.cancel()
            discoveryJob = null
            if (resetLabel) {
                btnDiscover.text = "Найти сервер в сети"
            }
        }

        fun startDiscovery(autoFillFirstIfEmpty: Boolean) {
            stopDiscovery(resetLabel = false)
            if (!SyncNetworkChecker(ctx).isLocalOrInternetConnected()) {
                txtDiscoverStatus.visibility = View.VISIBLE
                txtDiscoverStatus.setTextColor(GlassDialogHelper.DANGER)
                txtDiscoverStatus.text = "Подключитесь к Wi-Fi или локальной сети для поиска"
                btnDiscover.text = "Найти сервер в сети"
                return
            }
            foundServers.clear()
            discoveredListContainer.removeAllViews()
            discoveredListContainer.visibility = View.GONE
            txtDiscoverStatus.visibility = View.VISIBLE
            txtDiscoverStatus.setTextColor(textSecondary)
            txtDiscoverStatus.text = "Поиск WebDAV-серверов в локальной сети..."
            btnDiscover.text = "Остановить поиск"
            userPickedServer = false
            var autoFilledConfirmed = false

            discoveryJob = viewLifecycleOwner.lifecycleScope.launch {
                val results = KaraDavDiscoveryHelper.discoverServers(
                    context = ctx,
                    onServerFound = { server ->
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Main) {
                            if (!isAdded || discoveryJob == null) return@launch
                            if (foundServers.none { it.url.equals(server.url, ignoreCase = true) }) {
                                foundServers.add(server)
                                rebuildDiscoveredList()
                                if (!autoFilledConfirmed && !userPickedServer && server.isConfirmedDav && etUrl.text.isNullOrBlank()) {
                                    autoFilledConfirmed = true
                                    applyDiscoveredServer(server)
                                } else {
                                    txtDiscoverStatus.visibility = View.VISIBLE
                                    txtDiscoverStatus.setTextColor(GlassDialogHelper.SUCCESS)
                                    txtDiscoverStatus.text = "Найдено серверов: ${foundServers.size} (поиск продолжается...)"
                                }
                            }
                        }
                    }
                )
                if (!isAdded) return@launch
                discoveryJob = null
                btnDiscover.text = "Найти сервер в сети"
                if (results.isEmpty()) {
                    txtDiscoverStatus.visibility = View.VISIBLE
                    txtDiscoverStatus.setTextColor(textSecondary)
                    txtDiscoverStatus.text = "Серверы не найдены. Убедитесь, что KaraDAV запущен и телефон в той же сети Wi-Fi."
                } else {
                    foundServers.clear()
                    foundServers.addAll(results)
                    rebuildDiscoveredList()
                    val best = results.first()
                    if (!userPickedServer && (etUrl.text.isNullOrBlank() || (autoFillFirstIfEmpty && best.isConfirmedDav) || (results.size == 1 && best.isConfirmedDav))) {
                        applyDiscoveredServer(best)
                    } else if (results.size > 1) {
                        txtDiscoverStatus.visibility = View.VISIBLE
                        txtDiscoverStatus.setTextColor(GlassDialogHelper.SUCCESS)
                        txtDiscoverStatus.text = "Найдено серверов: ${results.size}. Выберите нужный ниже."
                    }
                }
            }
        }

        btnDiscover.setOnClickListener {
            if (discoveryJob != null) {
                stopDiscovery()
                txtDiscoverStatus.visibility = View.VISIBLE
                txtDiscoverStatus.setTextColor(textSecondary)
                txtDiscoverStatus.text = if (foundServers.isEmpty()) "Поиск остановлен" else "Найдено серверов: ${foundServers.size}"
            } else {
                startDiscovery(autoFillFirstIfEmpty = true)
            }
        }

        btnTest.setOnClickListener {
            stopDiscovery()
            val testCfg = collectConfig()
            txtTestResult.visibility = View.VISIBLE
            txtTestResult.setTextColor(textSecondary)
            txtTestResult.text = "Проверка подключения..."
            btnTest.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                val res = KaraDavManager.testConnection(testCfg, ctx)
                if (!isAdded) return@launch
                btnTest.isEnabled = true
                txtTestResult.text = res.message
                txtTestResult.setTextColor(
                    if (res.success) GlassDialogHelper.SUCCESS else GlassDialogHelper.DANGER
                )
            }
        }

        activeDialog?.dismiss()
        val dialog = GlassDialogHelper.showDialog(
            context = ctx,
            title = "Настройка KaraDAV (WebDAV)",
            iconRes = R.drawable.ic_cloud_sync,
            contentView = scrollView,
            wrapContentInCard = true,
            positiveText = "Сохранить",
            positiveAutoDismiss = false,
            onPositive = { dlg ->
                stopDiscovery()
                val cfg = collectConfig()
                val normalizedUrl = KaraDavManager.normalizeServerUrl(cfg.serverUrl)
                if (normalizedUrl.isBlank()) {
                    txtTestResult.visibility = View.VISIBLE
                    txtTestResult.setTextColor(GlassDialogHelper.DANGER)
                    txtTestResult.text = "Введите адрес сервера KaraDAV"
                    return@showDialog
                }
                KaraDavManager.saveConfig(ctx, cfg)
                if (SettingsManager.isKaraDavAutoSyncEnabled(ctx)) {
                    com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                        context = ctx,
                        forceReplace = true,
                        targetProvider = SyncProvider.KARADAV,
                        resetFromUserChange = false
                    )
                }
                CustomToast.show(ctx, "Настройки KaraDAV сохранены")
                dlg.dismiss()
                updateUi()
            },
            negativeText = "Отмена"
        )
        dialog.setOnDismissListener {
            stopDiscovery(resetLabel = false)
        }
        activeDialog = dialog

        if (current.serverUrl.isBlank()) {
            startDiscovery(autoFillFirstIfEmpty = true)
        }
    }

    private fun testSavedKaraDavConnection() {
        val ctx = context ?: return
        val cfg = KaraDavManager.getConfig(ctx)
        if (!cfg.isConfigured) {
            showKaraDavConfigDialog()
            return
        }
        if (!SyncNetworkChecker(ctx).isLocalOrInternetConnected()) {
            CustomToast.show(ctx, "Нет подключения к сети Wi-Fi / LAN")
            return
        }
        btnKaraDavTest.isEnabled = false
        btnKaraDavTest.text = "Проверка..."
        viewLifecycleOwner.lifecycleScope.launch {
            val res = KaraDavManager.testConnection(cfg, ctx)
            if (!isAdded) return@launch
            btnKaraDavTest.isEnabled = true
            btnKaraDavTest.text = getString(R.string.sync_karadav_btn_test)
            CustomToast.show(ctx, res.message)
        }
    }

    private fun startSyncWithPermissionsCheck(providerMode: String) {
        pendingSyncMode = providerMode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    requireContext(),
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                startForegroundSync(providerMode)
            } else {
                requestNotificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            startForegroundSync(providerMode)
        }
    }

    private fun startForegroundSync(providerMode: String) {
        val ctx = context ?: return
        val appCtx = ctx.applicationContext
        progressPullJob?.cancel()
        progressPullJob = null

        if (YandexSyncState.state.value.isRunning) {
            CustomToast.show(ctx, "Синхронизация уже выполняется!")
            return
        }

        if (SyncSettingsManager.isSyncing(appCtx)) {
            viewLifecycleOwner.lifecycleScope.launch {
                val isActuallyActive = withContext(Dispatchers.IO) {
                    try {
                        isAnySyncWorkerActive(androidx.work.WorkManager.getInstance(appCtx))
                    } catch (_: Exception) {
                        false
                    }
                }
                if (!isAdded) return@launch
                if (isActuallyActive) {
                    CustomToast.show(appCtx, "Синхронизация уже выполняется!")
                    return@launch
                }
                SyncSettingsManager.setSyncing(appCtx, false)
                SyncCancellationManager.reset()
                launchForegroundSyncWorker(appCtx, providerMode)
            }
            return
        }

        launchForegroundSyncWorker(appCtx, providerMode)
    }

    private fun launchForegroundSyncWorker(ctx: android.content.Context, providerMode: String) {
        try {
            if (YandexSyncState.state.value.isRunning) {
                CustomToast.show(ctx, "Синхронизация уже выполняется!")
                return
            }

            val networkChecker = SyncNetworkChecker(ctx)
            when (providerMode) {
                SyncWorker.PROVIDER_YANDEX -> {
                    if (!YandexDiskManager.isAuthorized(ctx)) {
                        CustomToast.show(ctx, "Ошибка: Авторизуйтесь на Яндекс Диске")
                        return
                    }
                    if (!networkChecker.isConnected()) {
                        CustomToast.show(ctx, "Отсутствует подключение к интернету")
                        return
                    }
                }
                SyncWorker.PROVIDER_KARADAV -> {
                    if (!KaraDavManager.isConfigured(ctx)) {
                        CustomToast.show(ctx, "Настройте подключение к KaraDAV")
                        return
                    }
                    if (!networkChecker.isLocalOrInternetConnected()) {
                        CustomToast.show(ctx, "Нет подключения к домашней сети (Wi-Fi / LAN)")
                        return
                    }
                }
                SyncWorker.PROVIDER_ALL -> {
                    val configured = SyncBackendFactory.getConfiguredBackends(ctx)
                    if (configured.isEmpty()) {
                        CustomToast.show(ctx, "Подключите хотя бы один источник синхронизации")
                        return
                    }
                    if (configured.none { it.hasNetworkConnection(ctx) }) {
                        CustomToast.show(ctx, "Отсутствует подключение к сети")
                        return
                    }
                }
            }

            val titleLabel = when (providerMode) {
                SyncWorker.PROVIDER_KARADAV -> "KaraDAV"
                SyncWorker.PROVIDER_ALL -> "Все облака"
                else -> "Яндекс Диск"
            }

            SyncCancellationManager.reset()
            YandexSyncState.update {
                it.copy(
                    isRunning = true,
                    stage = YandexSyncState.Stage.PREPARING,
                    statusText = "Запуск синхронизации ($titleLabel)...",
                    finished = false,
                    error = null,
                    providerTitle = titleLabel
                )
            }

            val inputData = androidx.work.workDataOf(SyncWorker.KEY_SYNC_PROVIDER to providerMode)
            val workRequest = androidx.work.OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(inputData)
                .addTag("YandexSyncWork")
                .build()

            androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork(
                "YandexSyncUniqueWork",
                androidx.work.ExistingWorkPolicy.REPLACE,
                workRequest
            )
            CustomToast.show(ctx, "Синхронизация ($titleLabel) запущена")
        } catch (e: Throwable) {
            Log.e("SYNC_UI", "Error starting sync", e)
            CustomToast.show(ctx, "Ошибка при запуске синхронизации")
            YandexSyncState.update {
                it.copy(
                    isRunning = false,
                    stage = YandexSyncState.Stage.ERROR,
                    statusText = e.localizedMessage ?: "Ошибка при запуске",
                    finished = true,
                    error = e.localizedMessage
                )
            }
        }
    }

    private fun cancelForegroundSync() {
        val ctx = requireContext().applicationContext
        progressPullJob?.cancel()
        progressPullJob = null
        SyncCancellationManager.setCancelled(true)
        YandexSyncState.duplicateResolution?.complete(emptyList())
        YandexSyncState.update {
            if (it.isRunning) {
                it.copy(statusText = "Отмена синхронизации...")
            } else {
                it
            }
        }

        val wm = androidx.work.WorkManager.getInstance(ctx)
        wm.cancelUniqueWork("YandexSyncUniqueWork")
        wm.cancelUniqueWork("YandexAutoSyncImmediateWork")
        wm.cancelUniqueWork("KaraDavAutoSyncImmediateWork")
        wm.cancelAllWorkByTag("YandexSyncWork")
        // Re-ensure future scheduled auto-sync jobs remain armed
        if (SettingsManager.isAnyAutoSyncEnabled(ctx)) {
            com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(ctx, forceReplace = false)
        }
        CustomToast.show(ctx, "Запрос на отмену отправлен")

        // Detached supervised IO scope so cleanup completes even if user navigates away immediately
        com.nightread.app.util.AppScopes.io.launch {
            var active = true
            repeat(12) {
                kotlinx.coroutines.delay(250)
                active = try {
                    isAnySyncWorkerActive(wm)
                } catch (e: Exception) {
                    android.util.Log.w("YandexSyncFragment", "Failed checking active sync workers during cancel", e)
                    false
                }
                if (!active) return@repeat
            }
            if (!active && (YandexSyncState.state.value.isRunning || SyncSettingsManager.isSyncing(ctx))) {
                SyncSettingsManager.setSyncing(ctx, false)
                SyncCancellationManager.reset()
                YandexSyncState.update {
                    it.copy(
                        isRunning = false,
                        stage = YandexSyncState.Stage.IDLE,
                        statusText = "Синхронизация отменена",
                        finished = true,
                        success = false,
                        error = "Синхронизация отменена"
                    )
                }
            }
        }
    }

    private fun updateAutoSyncStatusUi(event: com.nightread.app.data.AutoSyncStatusEvent) {
        if (!isAdded || !::txtAutoSyncStatus.isInitialized || !::viewAutoSyncDot.isInitialized) return
        val dotColor: Int
        val label: String
        when (event.status) {
            com.nightread.app.data.AutoSyncStatus.SYNCING -> {
                dotColor = GlassDialogHelper.GOLD
                label = getString(R.string.sync_auto_status_syncing)
            }
            com.nightread.app.data.AutoSyncStatus.PENDING -> {
                dotColor = GlassDialogHelper.GOLD
                label = getString(R.string.sync_auto_status_pending)
            }
            com.nightread.app.data.AutoSyncStatus.SUCCESS -> {
                dotColor = GlassDialogHelper.SUCCESS
                val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                val timeStr = if (event.timestampMs > 0L) fmt.format(java.util.Date(event.timestampMs)) else "--:--"
                label = getString(R.string.sync_auto_status_success, timeStr)
            }
            com.nightread.app.data.AutoSyncStatus.DEFERRED -> {
                dotColor = GlassDialogHelper.WARNING
                label = getString(R.string.sync_auto_status_deferred)
            }
            com.nightread.app.data.AutoSyncStatus.DISABLED -> {
                dotColor = Color.parseColor("#667085")
                label = getString(R.string.sync_auto_status_disabled)
            }
            com.nightread.app.data.AutoSyncStatus.IDLE -> {
                dotColor = Color.parseColor("#667085")
                label = getString(R.string.sync_auto_status_idle)
            }
        }
        val outboxCount = context?.let { com.nightread.app.data.SyncOutboxManager.getPendingCount(it) } ?: 0
        val hasQueueBadge = outboxCount > 0 &&
            event.status != com.nightread.app.data.AutoSyncStatus.SYNCING &&
            event.status != com.nightread.app.data.AutoSyncStatus.DISABLED
        val displayLabel = if (hasQueueBadge) {
            "$label · ${getString(R.string.sync_auto_status_outbox, outboxCount)} ›"
        } else {
            label
        }
        viewAutoSyncDot.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(dotColor)
        }
        txtAutoSyncStatus.text = displayLabel
        txtAutoSyncStatus.setTextColor(
            if (hasQueueBadge) GlassDialogHelper.GOLD
            else androidx.core.content.ContextCompat.getColor(requireContext(), R.color.text_secondary)
        )
    }

    private fun showOutboxQueueDialog() {
        val ctx = context ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        viewLifecycleOwner.lifecycleScope.launch {
            val (summary, titlesBySha1) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val s = com.nightread.app.data.SyncOutboxManager.getOutboxSummary(ctx)
                val map = runCatching {
                    com.nightread.app.data.AppDatabase.getDatabase(ctx).bookDao().getAllBooksSync()
                        .associate { it.sha1 to it.title }
                }.getOrDefault(emptyMap())
                s to map
            }
            if (!isAdded) return@launch

            val timeFmt = java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault())
            val hasItems = summary.totalCount > 0

            val listContainer = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
            }

            fun addQueueRow(title: String, subtitle: String, accentColor: Int) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                        cornerRadius = 10f * density
                        setColor(Color.parseColor("#14FFFFFF"))
                        setStroke(dp(1), Color.parseColor("#22FFFFFF"))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = dp(8)
                    }
                }
                val tvTitle = TextView(ctx).apply {
                    text = title
                    setTextColor(accentColor)
                    textSize = 13.5f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val tvSub = TextView(ctx).apply {
                    text = subtitle
                    setTextColor(GlassDialogHelper.TEXT_SECONDARY)
                    textSize = 11.5f
                    setPadding(0, dp(2), 0, 0)
                }
                row.addView(tvTitle)
                row.addView(tvSub)
                listContainer.addView(row)
            }

            if (summary.notesDirty) {
                val timePart = if (summary.notesDirtyTs > 0L) " · ${timeFmt.format(java.util.Date(summary.notesDirtyTs))}" else ""
                addQueueRow(
                    getString(R.string.sync_outbox_notes_item),
                    "${getString(R.string.sync_outbox_dirty_desc)}$timePart",
                    GlassDialogHelper.GOLD
                )
            }
            if (summary.bookmarksDirty) {
                val timePart = if (summary.bookmarksDirtyTs > 0L) " · ${timeFmt.format(java.util.Date(summary.bookmarksDirtyTs))}" else ""
                addQueueRow(
                    getString(R.string.sync_outbox_bookmarks_item),
                    "${getString(R.string.sync_outbox_dirty_desc)}$timePart",
                    GlassDialogHelper.GOLD
                )
            }
            if (summary.profileDirty) {
                val timePart = if (summary.profileDirtyTs > 0L) " · ${timeFmt.format(java.util.Date(summary.profileDirtyTs))}" else ""
                addQueueRow(
                    "Профиль и настройки чтения",
                    "${getString(R.string.sync_outbox_dirty_desc)}$timePart",
                    GlassDialogHelper.GOLD
                )
            }
            if (summary.libraryFlagsDirty) {
                val timePart = if (summary.libraryFlagsDirtyTs > 0L) " · ${timeFmt.format(java.util.Date(summary.libraryFlagsDirtyTs))}" else ""
                addQueueRow(
                    "Избранное и списки книг",
                    "${getString(R.string.sync_outbox_dirty_desc)}$timePart",
                    GlassDialogHelper.GOLD
                )
            }
            if (summary.ttsDictionaryDirty) {
                val timePart = if (summary.ttsDictionaryDirtyTs > 0L) " · ${timeFmt.format(java.util.Date(summary.ttsDictionaryDirtyTs))}" else ""
                addQueueRow(
                    "Словарь произношения TTS",
                    "${getString(R.string.sync_outbox_dirty_desc)}$timePart",
                    GlassDialogHelper.GOLD
                )
            }
            if (summary.readingStatsDirty) {
                val timePart = if (summary.readingStatsDirtyTs > 0L) " · ${timeFmt.format(java.util.Date(summary.readingStatsDirtyTs))}" else ""
                addQueueRow(
                    "Статистика чтения",
                    "${getString(R.string.sync_outbox_dirty_desc)}$timePart",
                    GlassDialogHelper.GOLD
                )
            }
            summary.progressEntries.forEach { entry ->
                val title = titlesBySha1[entry.sha1]?.takeIf { it.isNotBlank() }
                    ?: "Книга (${entry.sha1.take(8)}…)"
                val details = buildString {
                    append("Позиция: ${entry.charOffset} симв.")
                    if (entry.timestamp > 0L) {
                        append(" · ${timeFmt.format(java.util.Date(entry.timestamp))}")
                    }
                    if (entry.attempts > 0) {
                        append("\nПопыток: ${entry.attempts}")
                        if (!entry.lastError.isNullOrBlank()) {
                            append(" · ${entry.lastError}")
                        }
                    }
                }
                addQueueRow(title, details, GlassDialogHelper.TEXT_PRIMARY)
            }

            val contentView: android.view.View? = if (hasItems) {
                androidx.core.widget.NestedScrollView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    addView(listContainer)
                }
            } else null

            activeDialog?.dismiss()
            activeDialog = GlassDialogHelper.showDialog(
                context = ctx,
                title = getString(R.string.sync_outbox_title),
                message = if (hasItems) null else getString(R.string.sync_outbox_empty),
                iconRes = R.drawable.ic_cloud_sync,
                iconTint = GlassDialogHelper.GOLD,
                contentView = contentView,
                positiveText = if (hasItems) getString(R.string.sync_outbox_send_now) else getString(R.string.sync_outbox_close),
                onPositive = {
                    if (hasItems) {
                        val hasProvider = YandexDiskManager.isAuthorized(ctx) || KaraDavManager.isConfigured(ctx)
                        if (!hasProvider) {
                            CustomToast.show(ctx, getString(R.string.sync_outbox_no_provider_toast))
                        } else {
                            com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(ctx, delaySeconds = 0L)
                            CustomToast.show(ctx, getString(R.string.sync_outbox_scheduled_toast))
                        }
                    }
                },
                negativeText = if (hasItems) getString(R.string.sync_outbox_close) else null,
                neutralText = if (hasItems) getString(R.string.sync_outbox_clear) else null,
                onNeutral = {
                    GlassDialogHelper.showDialog(
                        context = ctx,
                        title = getString(R.string.sync_outbox_clear_title),
                        message = getString(R.string.sync_outbox_clear_message),
                        iconRes = R.drawable.ic_action_delete,
                        iconTint = GlassDialogHelper.DANGER,
                        positiveText = getString(R.string.sync_outbox_clear),
                        positiveDestructive = true,
                        onPositive = {
                            com.nightread.app.data.SyncOutboxManager.clearAll(ctx)
                            updateAutoSyncStatusUi(SyncSettingsManager.autoSyncStatusFlow.value)
                            CustomToast.show(ctx, getString(R.string.sync_outbox_cleared_toast))
                        },
                        negativeText = getString(R.string.sync_outbox_close)
                    )
                }
            )
        }
    }

    private fun observeSyncState() {
        viewLifecycleOwner.lifecycleScope.launch {
            SyncSettingsManager.autoSyncStatusFlow.collectLatest { event ->
                if (!isAdded) return@collectLatest
                updateAutoSyncStatusUi(event)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            com.nightread.app.data.SyncOutboxManager.pendingCountFlow.collectLatest {
                if (!isAdded) return@collectLatest
                updateAutoSyncStatusUi(SyncSettingsManager.autoSyncStatusFlow.value)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            PositionHistoryManager.pendingConflictsCountFlow.collectLatest { count ->
                if (!isAdded) return@collectLatest
                updatePendingConflictsCardUi(count)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            YandexSyncState.state.collectLatest { state ->
                if (!isAdded) return@collectLatest
                val ctx = context ?: return@collectLatest

                if (!state.duplicatesToResolve.isNullOrEmpty()) {
                    if (!duplicatesDialogShowing) {
                        duplicatesDialogShowing = true
                        showDuplicatesResolutionDialog(state.duplicatesToResolve)
                    }
                } else {
                    if (duplicatesDialogShowing) {
                        duplicatesDialog?.dismiss()
                        duplicatesDialogShowing = false
                    }
                }

                if (state.isRunning) {
                    cardSync.visibility = View.VISIBLE
                    layoutSyncProgress.visibility = View.VISIBLE
                    btnSyncNow.visibility = View.GONE
                    btnSyncNow.isEnabled = false
                    btnSyncBoth.visibility = View.GONE
                    btnSelectFolder.isEnabled = false
                    btnSelectLocalFolder.isEnabled = false
                    btnProviderYandex.isEnabled = false
                    btnProviderKaraDav.isEnabled = false
                    switchProgressAndNotesOnly.isEnabled = false
                    switchAutoProgressPush.isEnabled = false

                    txtSyncStatus.text = state.statusText

                    if (state.stage == YandexSyncState.Stage.PREPARING || (state.stage == YandexSyncState.Stage.SCANNING && state.total == 0)) {
                        progressSync.isIndeterminate = true
                        txtSyncProgressCount.text = ""
                    } else {
                        progressSync.isIndeterminate = false
                        progressSync.max = state.total
                        progressSync.progress = state.completed
                        txtSyncProgressCount.text = "${state.completed} / ${state.total} (${state.percent}%)"
                    }

                    if (state.currentFileName != null) {
                        layoutIndividualProgress.visibility = View.VISIBLE
                        txtCurrentFileName.text = "Файл: ${state.currentFileName}"

                        val filePercent = if (state.currentFileTotalBytes > 0) {
                            ((state.currentFileBytesTransferred * 100) / state.currentFileTotalBytes).toInt()
                        } else {
                            0
                        }
                        progressIndividual.max = 100
                        progressIndividual.progress = filePercent

                        val transferredStr = Formatter.formatFileSize(ctx, state.currentFileBytesTransferred)
                        val totalStr = Formatter.formatFileSize(ctx, state.currentFileTotalBytes)
                        txtIndividualProgressCount.text = "$transferredStr из $totalStr ($filePercent%)"
                    } else {
                        layoutIndividualProgress.visibility = View.GONE
                    }

                    if (state.remainingTimeSeconds >= 0L) {
                        val timeStr = if (state.remainingTimeSeconds < 60L) {
                            "Меньше минуты"
                        } else {
                            val mins = state.remainingTimeSeconds / 60
                            val secs = state.remainingTimeSeconds % 60
                            if (secs > 0) "${mins} мин ${secs} сек" else "${mins} мин"
                        }
                        txtRemainingTime.text = "Оставшееся время: $timeStr"
                        txtRemainingTime.visibility = View.VISIBLE
                    } else {
                        txtRemainingTime.text = if (state.stage == YandexSyncState.Stage.PROGRESS_SYNC) {
                            "Обмен прогрессом и заметками..."
                        } else {
                            "Оставшееся время: Расчёт..."
                        }
                        txtRemainingTime.visibility = View.VISIBLE
                    }

                    txtSyncStatsDetail.text = if (SyncSettingsManager.isSyncProgressAndNotesOnly(ctx)) {
                        "Режим: прогресс чтения и заметки"
                    } else {
                        "Скачано: ${state.downloadedCount} книг | Загружено: ${state.uploadedCount} книг"
                    }
                    txtSyncStatsDetail.visibility = View.VISIBLE
                    btnCancelSync.visibility = View.VISIBLE
                } else {
                    if (state.finished) {
                        if (state.success) {
                            showSyncCompleteDialog(ctx, state)
                        } else {
                            val errorMsg = state.error ?: "Неизвестная ошибка во время синхронизации."
                            if (errorMsg != "Синхронизация отменена") {
                                CustomToast.show(ctx, errorMsg)
                            }
                        }
                        YandexSyncState.reset()
                    }

                    btnSyncNow.visibility = View.VISIBLE
                    btnSyncNow.isEnabled = true
                    btnSyncNow.alpha = 1.0f
                    btnSyncNow.setOnClickListener {
                        startSyncWithPermissionsCheck(syncWorkerModeFor(selectedProvider))
                    }
                    btnSelectFolder.isEnabled = true
                    btnSelectLocalFolder.isEnabled = true
                    btnProviderYandex.isEnabled = true
                    btnProviderKaraDav.isEnabled = true
                    switchProgressAndNotesOnly.isEnabled = true
                    switchAutoProgressPush.isEnabled = true
                    layoutSyncProgress.visibility = View.GONE
                    updateUi()
                }
            }
        }
    }

    private fun setupPendingConflictsCard(ctx: android.content.Context, anchorBelow: TextView) {
        val parent = anchorBelow.parent as? LinearLayout ?: return
        val index = parent.indexOfChild(anchorBelow)
        if (index < 0) return
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(Color.parseColor("#2A221C12"))
                setStroke(dp(1), Color.parseColor("#88E5C07B"))
            }

            val titleTv = TextView(ctx).apply {
                text = "Конфликты прогресса: 0"
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(GlassDialogHelper.GOLD)
            }
            txtPendingConflictsTitle = titleTv
            addView(titleTv)

            val descTv = TextView(ctx).apply {
                text = "Есть расхождения позиций между устройствами или облаками"
                textSize = 12f
                setTextColor(GlassDialogHelper.TEXT_SECONDARY)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(3)
                }
            }
            addView(descTv)

            val btnResolve = MaterialButton(ctx).apply {
                text = "Выбрать позиции"
                isAllCaps = false
                textSize = 13f
                setTextColor(Color.parseColor("#12141A"))
                backgroundTintList = ColorStateList.valueOf(GlassDialogHelper.GOLD)
                cornerRadius = dp(10)
                setOnClickListener { openPendingConflictsResolver() }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                }
            }
            addView(btnResolve)
        }

        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(10)
            bottomMargin = dp(12)
        }
        parent.addView(card, index, params)
        pendingConflictsCard = card
        updatePendingConflictsCardUi(PositionHistoryManager.refreshPendingConflictsCount(ctx))
    }

    private fun updatePendingConflictsCardUi(count: Int) {
        val card = pendingConflictsCard ?: return
        if (count > 0) {
            card.visibility = View.VISIBLE
            txtPendingConflictsTitle?.text = "Конфликты прогресса: $count"
        } else {
            card.visibility = View.GONE
        }
    }

    private fun openPendingConflictsResolver() {
        val ctx = context ?: return
        val appCtx = ctx.applicationContext
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val allPending = PositionHistoryManager.getAllPendingCloudConflicts(appCtx)
            if (allPending.isEmpty()) {
                withContext(Dispatchers.Main) {
                    if (isAdded) {
                        updatePendingConflictsCardUi(0)
                        CustomToast.show(ctx, "Нет неразрешённых конфликтов")
                    }
                }
                return@launch
            }
            val queue = ArrayDeque<Pair<com.nightread.app.data.BookEntity, CloudProgressSyncHelper.CloudBookProgressCheck>>()
            for (pending in allPending) {
                val pair = CloudProgressSyncHelper.buildConflictCheckForPending(appCtx, pending)
                if (pair == null) {
                    PositionHistoryManager.clearPendingCloudConflict(appCtx, pending.sha1)
                } else {
                    queue.addLast(pair)
                }
            }
            val remaining = queue.size
            withContext(Dispatchers.Main) {
                if (!isAdded) return@withContext
                updatePendingConflictsCardUi(remaining)
                if (queue.isEmpty()) {
                    CustomToast.show(ctx, "Все устаревшие конфликты очищены")
                } else {
                    showNextPendingConflict(queue)
                }
            }
        }
    }

    private fun showNextPendingConflict(
        queue: ArrayDeque<Pair<com.nightread.app.data.BookEntity, CloudProgressSyncHelper.CloudBookProgressCheck>>
    ) {
        if (!isAdded) return
        val ctx = context ?: return
        val appCtx = ctx.applicationContext
        val next = queue.removeFirstOrNull()
        if (next == null) {
            updatePendingConflictsCardUi(PositionHistoryManager.refreshPendingConflictsCount(appCtx))
            CustomToast.show(ctx, "Все конфликты обработаны")
            return
        }
        val (book, check) = next
        val sha1 = book.sha1

        CloudConflictDialogHelper.showConflictDialog(
            context = ctx,
            sha1 = sha1,
            bookText = "",
            check = check,
            bookTitle = book.title,
            onApplyPosition = { offset, page, totalChars, ts, anchor, pct ->
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    if (check.localOffset > 0) {
                        PositionHistoryManager.recordPoint(
                            context = appCtx,
                            sha1 = sha1,
                            charOffset = check.localOffset,
                            page = check.localPage,
                            totalChars = totalChars,
                            anchorSnippet = check.localAnchorSnippet,
                            reason = "before_cloud",
                            timestamp = check.localTimestamp.takeIf { it > 0L } ?: ts
                        )
                    }
                    PositionHistoryManager.clearPendingCloudConflict(appCtx, sha1)
                    if (anchor.isNotBlank()) {
                        ReadingPositionAnchorHelper.saveLastAnchorSnippet(appCtx, sha1, anchor)
                    }
                    val db = AppDatabase.getDatabase(appCtx)
                    db.bookDao().updateProgressAndPage(
                        sha1 = sha1,
                        charOffset = offset,
                        pageIndex = page,
                        totalChars = totalChars,
                        timestamp = ts
                    )
                    appCtx.getSharedPreferences("reader_prefs", android.content.Context.MODE_PRIVATE).edit()
                        .putInt("book_page_$sha1", page)
                        .putInt("book_char_offset_$sha1", offset)
                        .putLong("book_last_timestamp_$sha1", ts)
                        .apply()
                    runCatching {
                        SafeProgressManager.getInstance(appCtx).saveProgressWithTimestamp(
                            bookId = sha1,
                            pageIndex = page,
                            totalPages = 0,
                            textOffset = offset,
                            timestamp = ts
                        )
                    }
                    SyncSettingsManager.markProgressPushed(appCtx, sha1, offset, ts)
                    val pushed = runCatching {
                        CloudProgressSyncHelper.pushProgressToConfiguredBackends(
                            context = appCtx,
                            sha1 = sha1,
                            progressChar = offset,
                            respectGlobalCancel = false,
                            forceOverwriteRemote = true
                        )
                    }.getOrDefault(false)
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        val suffix = if (pushed) " · отправлено в облака" else ""
                        CustomToast.show(ctx, "«${book.title}»: выбрано $pct%$suffix")
                        showNextPendingConflict(queue)
                    }
                }
            },
            onKeepLocal = {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    PositionHistoryManager.recordPoint(
                        context = appCtx,
                        sha1 = sha1,
                        charOffset = check.cloudOffset,
                        page = check.cloudPage,
                        totalChars = check.cloudTotalChars,
                        anchorSnippet = check.cloudAnchorSnippet,
                        reason = "cloud_skipped",
                        timestamp = check.cloudTimestamp,
                        deviceName = check.deviceName
                    )
                    SyncSettingsManager.recordDismissedCloudConflict(
                        appCtx,
                        sha1,
                        check.cloudTimestamp,
                        check.cloudOffset
                    )
                    for (alt in check.alternateOptions) {
                        PositionHistoryManager.recordPoint(
                            context = appCtx,
                            sha1 = sha1,
                            charOffset = alt.charOffset,
                            page = alt.page,
                            totalChars = alt.totalChars,
                            anchorSnippet = alt.anchorSnippet,
                            reason = "cloud_skipped",
                            timestamp = alt.lastReadTime,
                            deviceName = alt.deviceName
                        )
                        SyncSettingsManager.recordDismissedCloudConflict(
                            appCtx,
                            sha1,
                            alt.lastReadTime,
                            alt.charOffset
                        )
                    }
                    PositionHistoryManager.clearPendingCloudConflict(appCtx, sha1)
                    val localNow = System.currentTimeMillis()
                    val db = AppDatabase.getDatabase(appCtx)
                    db.bookDao().updateProgressAndPage(
                        sha1 = sha1,
                        charOffset = check.localOffset,
                        pageIndex = check.localPage,
                        totalChars = book.totalCharacters.takeIf { it > 0 } ?: check.cloudTotalChars,
                        timestamp = localNow
                    )
                    SyncSettingsManager.markProgressPushed(appCtx, sha1, check.localOffset, localNow)
                    val pushed = runCatching {
                        CloudProgressSyncHelper.pushProgressToConfiguredBackends(
                            context = appCtx,
                            sha1 = sha1,
                            progressChar = check.localOffset,
                            respectGlobalCancel = false,
                            forceOverwriteRemote = true
                        )
                    }.getOrDefault(false)
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        val suffix = if (pushed) " · отправлено в облака" else ""
                        CustomToast.show(ctx, "«${book.title}»: оставлено ${check.localPercent}%$suffix")
                        showNextPendingConflict(queue)
                    }
                }
            }
        )
    }

    private fun showDuplicatesResolutionDialog(groups: List<com.nightread.app.data.DuplicateGroup>) {
        val ctx = requireContext()
        duplicatesDialog?.dismiss()

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val scrollView = NestedScrollView(ctx).apply {
            addView(container)
        }
        scrollView.post {
            val maxH = (ctx.resources.displayMetrics.heightPixels * 0.45f).toInt()
            if (scrollView.height > maxH) {
                scrollView.layoutParams = scrollView.layoutParams.apply { height = maxH }
            }
        }

        val checkedPaths = mutableMapOf<String, CheckBox>()

        for ((idx, group) in groups.withIndex()) {
            val groupHeader = TextView(ctx).apply {
                text = "Книга: ${group.title}"
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(GlassDialogHelper.GOLD)
                val topMargin = if (idx == 0) 0 else (12 * resources.displayMetrics.density).toInt()
                val bottomMargin = (2 * resources.displayMetrics.density).toInt()
                setPadding(0, topMargin, 0, bottomMargin)
            }
            container.addView(groupHeader)

            val shaText = TextView(ctx).apply {
                text = "SHA-1: ${group.sha1.take(10)}..."
                textSize = 12f
                setTextColor(GlassDialogHelper.TEXT_SECONDARY)
                setPadding(0, 0, 0, (4 * resources.displayMetrics.density).toInt())
            }
            container.addView(shaText)

            for (file in group.files) {
                val checkBox = CheckBox(ctx).apply {
                    val sizeStr = Formatter.formatFileSize(ctx, file.size)
                    val label = if (file.isRecommended) " [Основной]" else " [Дубликат]"
                    val fileName = File(file.filePath).name
                    text = "$fileName ($sizeStr)$label"
                    isChecked = !file.isRecommended
                    if (file.isRecommended) {
                        setTypeface(null, android.graphics.Typeface.ITALIC)
                    }
                }.also { GlassDialogHelper.styleCheckBox(it) }
                checkedPaths[file.filePath] = checkBox
                container.addView(checkBox)
            }
        }

        val d = GlassDialogHelper.showDialog(
            context = ctx,
            title = "Обнаружены дубликаты книг",
            iconRes = R.drawable.ic_action_checklist,
            contentView = scrollView,
            wrapContentInCard = true,
            cancelable = false,
            positiveText = "Удалить выбранные",
            positiveDestructive = true,
            onPositive = {
                val pathsToDelete = checkedPaths.filter { it.value.isChecked }.keys.toList()
                YandexSyncState.duplicateResolution?.complete(pathsToDelete)
                duplicatesDialogShowing = false
            },
            negativeText = "Отмена",
            onNegative = {
                YandexSyncState.duplicateResolution?.complete(emptyList())
                duplicatesDialogShowing = false
            },
            onCancel = {
                YandexSyncState.duplicateResolution?.complete(emptyList())
                duplicatesDialogShowing = false
            }
        )
        duplicatesDialog = d
    }

    override fun onDestroyView() {
        super.onDestroyView()
        progressPullJob?.cancel()
        progressPullJob = null
        yandexInfoJob?.cancel()
        yandexInfoJob = null
        duplicatesDialog?.dismiss()
        duplicatesDialog = null
        activeDialog?.dismiss()
        activeDialog = null
    }

    private fun showSyncCompleteDialog(
        ctx: android.content.Context,
        state: YandexSyncState
    ) {
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_sync_complete, null)
        val tvProvider = dialogView.findViewById<TextView>(R.id.tvSyncCompleteProvider)
        val tvNote = dialogView.findViewById<TextView>(R.id.tvSyncCompleteNote)
        val layoutStats = dialogView.findViewById<View>(R.id.layoutSyncCompleteStats)
        val tvDownloaded = dialogView.findViewById<TextView>(R.id.tvDownloadedCount)
        val tvUploaded = dialogView.findViewById<TextView>(R.id.tvUploadedCount)
        val btnOk = dialogView.findViewById<MaterialButton>(R.id.btnSyncCompleteOk)

        tvProvider.text = state.providerTitle.ifBlank { "Яндекс Диск" }

        val progressOnlySummary = SyncSettingsManager.isSyncProgressAndNotesOnly(ctx) &&
            state.downloadedCount == 0 && state.uploadedCount == 0
        if (progressOnlySummary) {
            tvNote.visibility = View.VISIBLE
            layoutStats.visibility = View.GONE
        } else {
            tvNote.visibility = View.GONE
            layoutStats.visibility = View.VISIBLE
            tvDownloaded.text = state.downloadedCount.toString()
            tvUploaded.text = state.uploadedCount.toString()
        }

        activeDialog?.dismiss()
        val dialog = AlertDialog.Builder(ctx)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        btnOk.setOnClickListener { dialog.dismiss() }

        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setDimAmount(0.50f)
            window.setWindowAnimations(R.style.NightReadDialogAnimation)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.attributes = window.attributes.apply {
                        blurBehindRadius = 24
                    }
                }
            }
        }

        dialog.setOnDismissListener {
            if (activeDialog === dialog) {
                activeDialog = null
            }
        }

        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        activeDialog = dialog
    }

    private fun showYandexFolderSelectionDialog() {
        val ctx = requireContext()
        if (!SyncNetworkChecker(ctx).isConnected()) {
            CustomToast.show(ctx, "Отсутствует подключение к интернету")
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val pd = GlassDialogHelper.showProgressDialog(ctx, "Загрузка папок...")

            var fetchError: Exception? = null
            val folders = try {
                withContext(Dispatchers.IO) {
                    try {
                        YandexDiskManager.getFolders(ctx, "/", throwOnError = true)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fetchError = e
                        emptyList()
                    }
                }
            } finally {
                if (pd.isShowing) {
                    runCatching { pd.dismiss() }
                }
            }
            if (!isAdded) return@launch

            if (fetchError != null) {
                CustomToast.show(ctx, com.nightread.app.data.SyncErrorHandler.getUserFriendlyMessage(fetchError!!))
                if (!YandexDiskManager.isAuthorized(ctx)) {
                    updateUi()
                }
                return@launch
            }

            val folderNames = folders.map { it.name }.toMutableList()
            folderNames.add(0, "/")

            activeDialog?.dismiss()
            val d = GlassDialogHelper.showItemsDialog(
                context = ctx,
                title = "Папка на Яндекс Диске",
                items = folderNames,
                iconRes = R.drawable.ic_cloud_sync,
                onSelected = { which ->
                    val selectedPath = if (which == 0) "/" else folders[which - 1].path
                    YandexDiskManager.setSyncFolder(ctx, selectedPath)
                    updateUi()
                }
            )
            activeDialog = d
        }
    }

    private fun showKaraDavFolderDialog() {
        val ctx = requireContext()
        if (!SyncNetworkChecker(ctx).isLocalOrInternetConnected()) {
            CustomToast.show(ctx, "Нет подключения к домашней сети (Wi-Fi / LAN)")
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val pd = GlassDialogHelper.showProgressDialog(ctx, "Чтение папок KaraDAV...")

            var fetchError: Exception? = null
            val folders = try {
                withContext(Dispatchers.IO) {
                    try {
                        KaraDavSyncBackend(ctx).listFolders(ctx, "/", throwOnError = true)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fetchError = e
                        emptyList()
                    }
                }
            } finally {
                if (pd.isShowing) {
                    runCatching { pd.dismiss() }
                }
            }
            if (!isAdded) return@launch

            if (fetchError != null) {
                CustomToast.show(ctx, com.nightread.app.data.SyncErrorHandler.getUserFriendlyMessage(fetchError!!))
                return@launch
            }

            val folderPaths = folders.map { it.path }.toMutableList()
            if (!folderPaths.contains("/")) folderPaths.add(0, "/")

            activeDialog?.dismiss()
            val d = GlassDialogHelper.showItemsDialog(
                context = ctx,
                title = "Папка на сервере KaraDAV",
                items = folderPaths,
                iconRes = R.drawable.ic_cloud_sync,
                onSelected = { which ->
                    KaraDavManager.setSyncFolder(ctx, folderPaths[which])
                    updateUi()
                },
                neutralText = "Указать путь вручную",
                onNeutral = {
                    showManualKaraDavFolderInputDialog()
                }
            )
            activeDialog = d
        }
    }

    private fun showManualKaraDavFolderInputDialog() {
        val ctx = requireContext()
        val input = GlassDialogHelper.makeInput(
            context = ctx,
            initialText = KaraDavManager.getSyncFolder(ctx),
            hint = "/Books",
            singleLine = true
        )
        activeDialog?.dismiss()
        val d = GlassDialogHelper.showDialog(
            context = ctx,
            title = "Путь к папке на KaraDAV",
            iconRes = R.drawable.ic_cloud_sync,
            contentView = input,
            positiveText = "Сохранить",
            onPositive = {
                val raw = input.text.toString().trim().ifEmpty { "/Books" }
                KaraDavManager.setSyncFolder(ctx, raw)
                updateUi()
            },
            negativeText = "Отмена"
        )
        activeDialog = d
    }

    private fun updateLocalFolderDisplay() {
        if (!isAdded) return
        val ctx = context ?: return
        val displayName = SyncSettingsManager.getDownloadFolderDisplayName(ctx)
        txtLocalDownloadFolder.text = displayName

        if (SyncSettingsManager.getDownloadFolderUri(ctx) != null) {
            if (!SyncSettingsManager.isFolderAccessible(ctx)) {
                txtLocalDownloadFolder.setTextColor(0xFFFF4D4D.toInt())
                CustomToast.show(ctx, "Выбранная папка недоступна. Выберите папку заново.")
            } else {
                txtLocalDownloadFolder.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            }
        } else {
            txtLocalDownloadFolder.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
        }
    }
}
