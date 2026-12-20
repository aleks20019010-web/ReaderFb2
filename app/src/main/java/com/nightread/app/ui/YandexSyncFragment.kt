package com.nightread.app.ui

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.CloudProgressSyncHelper
import com.nightread.app.data.GoogleDriveManager
import com.nightread.app.data.KaraDavConfig
import com.nightread.app.data.KaraDavManager
import com.nightread.app.data.KaraDavSyncBackend
import com.nightread.app.data.OneDriveManager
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Экран синхронизации книг, заметок и прогресса чтения.
 * Поддерживает Яндекс Диск, KaraDAV (WebDAV), Google Drive и Microsoft OneDrive.
 */
class YandexSyncFragment : Fragment() {

    companion object {
        private const val TAG = "YandexSyncFragment"

        fun newInstance(): YandexSyncFragment = YandexSyncFragment()
    }

    private lateinit var btnMenu: ImageButton
    private lateinit var btnProviderYandex: MaterialButton
    private lateinit var btnProviderKaraDav: MaterialButton
    private lateinit var btnProviderGoogleDrive: MaterialButton
    private lateinit var btnProviderOneDrive: MaterialButton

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

    // Google Drive views
    private lateinit var cardGoogleDriveConnection: View
    private lateinit var gDriveStatusValue: TextView
    private lateinit var layoutGDriveStorage: LinearLayout
    private lateinit var txtGDriveUsername: TextView
    private lateinit var txtGDriveStorage: TextView
    private lateinit var progressGDriveStorage: ProgressBar
    private lateinit var btnGDriveConnect: Button
    private lateinit var btnGDriveDisconnect: Button

    // OneDrive views
    private lateinit var cardOneDriveConnection: View
    private lateinit var oneDriveStatusValue: TextView
    private lateinit var layoutOneDriveStorage: LinearLayout
    private lateinit var txtOneDriveUsername: TextView
    private lateinit var txtOneDriveStorage: TextView
    private lateinit var progressOneDriveStorage: ProgressBar
    private lateinit var btnOneDriveConnect: Button
    private lateinit var btnOneDriveDisconnect: Button

    // Sync controls views
    private lateinit var cardSync: View
    private lateinit var txtSyncParamsDesc: TextView
    private lateinit var txtSyncFolder: TextView
    private lateinit var btnSelectFolder: Button
    private lateinit var switchProgressAndNotesOnly: SwitchCompat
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
    private var gDriveInfoJob: kotlinx.coroutines.Job? = null
    private var oneDriveInfoJob: kotlinx.coroutines.Job? = null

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
        btnProviderGoogleDrive = view.findViewById(R.id.btnProviderGoogleDrive)
        btnProviderOneDrive = view.findViewById(R.id.btnProviderOneDrive)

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

        cardGoogleDriveConnection = view.findViewById(R.id.cardGoogleDriveConnection)
        gDriveStatusValue = view.findViewById(R.id.gDriveStatusValue)
        layoutGDriveStorage = view.findViewById(R.id.layoutGDriveStorage)
        txtGDriveUsername = view.findViewById(R.id.txtGDriveUsername)
        txtGDriveStorage = view.findViewById(R.id.txtGDriveStorage)
        progressGDriveStorage = view.findViewById(R.id.progressGDriveStorage)
        btnGDriveConnect = view.findViewById(R.id.btnGDriveConnect)
        btnGDriveDisconnect = view.findViewById(R.id.btnGDriveDisconnect)

        cardOneDriveConnection = view.findViewById(R.id.cardOneDriveConnection)
        oneDriveStatusValue = view.findViewById(R.id.oneDriveStatusValue)
        layoutOneDriveStorage = view.findViewById(R.id.layoutOneDriveStorage)
        txtOneDriveUsername = view.findViewById(R.id.txtOneDriveUsername)
        txtOneDriveStorage = view.findViewById(R.id.txtOneDriveStorage)
        progressOneDriveStorage = view.findViewById(R.id.progressOneDriveStorage)
        btnOneDriveConnect = view.findViewById(R.id.btnOneDriveConnect)
        btnOneDriveDisconnect = view.findViewById(R.id.btnOneDriveDisconnect)

        cardSync = view.findViewById(R.id.cardSync)
        txtSyncParamsDesc = view.findViewById(R.id.txtSyncParamsDesc)
        switchProgressAndNotesOnly = view.findViewById(R.id.switchProgressAndNotesOnly)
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

        selectedProvider = SyncSettingsManager.getSelectedProvider(requireContext())

        switchProgressAndNotesOnly.isChecked = SyncSettingsManager.isSyncProgressAndNotesOnly(requireContext())
        switchProgressAndNotesOnly.setOnCheckedChangeListener { _, isChecked ->
            SyncSettingsManager.setSyncProgressAndNotesOnly(requireContext(), isChecked)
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

        btnProviderGoogleDrive.setOnClickListener {
            selectedProvider = SyncProvider.GOOGLE_DRIVE
            SyncSettingsManager.setSelectedProvider(requireContext(), selectedProvider)
            updateUi()
        }

        btnProviderOneDrive.setOnClickListener {
            selectedProvider = SyncProvider.ONEDRIVE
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

        btnGDriveConnect.setOnClickListener {
            val intent = Intent(requireContext(), CloudAuthActivity::class.java).apply {
                putExtra(CloudAuthActivity.EXTRA_PROVIDER_ID, SyncProvider.GOOGLE_DRIVE.id)
            }
            authLauncher.launch(intent)
        }

        btnGDriveDisconnect.setOnClickListener {
            GoogleDriveManager.clearAuth(requireContext())
            CustomToast.show(requireContext(), "Вы вышли из аккаунта Google Drive")
            updateUi()
        }

        btnOneDriveConnect.setOnClickListener {
            val intent = Intent(requireContext(), CloudAuthActivity::class.java).apply {
                putExtra(CloudAuthActivity.EXTRA_PROVIDER_ID, SyncProvider.ONEDRIVE.id)
            }
            authLauncher.launch(intent)
        }

        btnOneDriveDisconnect.setOnClickListener {
            OneDriveManager.clearAuth(requireContext())
            CustomToast.show(requireContext(), "Вы вышли из аккаунта OneDrive")
            updateUi()
        }

        btnSelectFolder.setOnClickListener {
            when (selectedProvider) {
                SyncProvider.KARADAV -> showKaraDavFolderDialog()
                SyncProvider.YANDEX_DISK -> showYandexFolderSelectionDialog()
                SyncProvider.GOOGLE_DRIVE -> showCloudFolderSelectionDialog(SyncProvider.GOOGLE_DRIVE)
                SyncProvider.ONEDRIVE -> showCloudFolderSelectionDialog(SyncProvider.ONEDRIVE)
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
        SyncProvider.GOOGLE_DRIVE -> SyncWorker.PROVIDER_GDRIVE
        SyncProvider.ONEDRIVE -> SyncWorker.PROVIDER_ONEDRIVE
    }

    private fun isAnySyncWorkerActive(workManager: androidx.work.WorkManager): Boolean {
        val manualInfos = workManager.getWorkInfosForUniqueWork("YandexSyncUniqueWork").get()
        val yandexAutoInfos = workManager.getWorkInfosForUniqueWork("YandexAutoSyncWork").get()
        val karaDavAutoInfos = workManager.getWorkInfosForUniqueWork("KaraDavAutoSyncWork").get()
        val gDriveAutoInfos = workManager.getWorkInfosForUniqueWork("GoogleDriveAutoSyncWork").get()
        val oneDriveAutoInfos = workManager.getWorkInfosForUniqueWork("OneDriveAutoSyncWork").get()
        return manualInfos.any {
            it.state == androidx.work.WorkInfo.State.RUNNING ||
                it.state == androidx.work.WorkInfo.State.ENQUEUED
        } || yandexAutoInfos.any {
            it.state == androidx.work.WorkInfo.State.RUNNING
        } || karaDavAutoInfos.any {
            it.state == androidx.work.WorkInfo.State.RUNNING
        } || gDriveAutoInfos.any {
            it.state == androidx.work.WorkInfo.State.RUNNING
        } || oneDriveAutoInfos.any {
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
        val gDriveAuthorized = GoogleDriveManager.isAuthorized(ctx)
        val oneDriveAuthorized = OneDriveManager.isAuthorized(ctx)

        updateProviderTabsUi(yandexAuthorized, karaDavConfigured, gDriveAuthorized, oneDriveAuthorized)

        cardConnection.visibility = View.GONE
        cardKaraDavConnection.visibility = View.GONE
        cardGoogleDriveConnection.visibility = View.GONE
        cardOneDriveConnection.visibility = View.GONE

        when (selectedProvider) {
            SyncProvider.YANDEX_DISK -> {
                cardConnection.visibility = View.VISIBLE
                updateYandexCardUi(ctx, yandexAuthorized)
            }
            SyncProvider.KARADAV -> {
                cardKaraDavConnection.visibility = View.VISIBLE
                updateKaraDavCardUi(ctx, karaDavConfigured)
            }
            SyncProvider.GOOGLE_DRIVE -> {
                cardGoogleDriveConnection.visibility = View.VISIBLE
                updateGoogleDriveCardUi(ctx, gDriveAuthorized)
            }
            SyncProvider.ONEDRIVE -> {
                cardOneDriveConnection.visibility = View.VISIBLE
                updateOneDriveCardUi(ctx, oneDriveAuthorized)
            }
        }

        val activeConfigured = when (selectedProvider) {
            SyncProvider.YANDEX_DISK -> yandexAuthorized
            SyncProvider.KARADAV -> karaDavConfigured
            SyncProvider.GOOGLE_DRIVE -> gDriveAuthorized
            SyncProvider.ONEDRIVE -> oneDriveAuthorized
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
                SyncProvider.GOOGLE_DRIVE -> {
                    txtSyncParamsDesc.text = getString(R.string.sync_gdrive_params_desc)
                    txtSyncFolder.text = getString(R.string.sync_folder_prefix, GoogleDriveManager.getSyncFolder(ctx))
                    if (!isRunning) {
                        btnSyncNow.text = getString(R.string.sync_btn_sync_gdrive)
                    }
                }
                SyncProvider.ONEDRIVE -> {
                    txtSyncParamsDesc.text = getString(R.string.sync_onedrive_params_desc)
                    txtSyncFolder.text = getString(R.string.sync_folder_prefix, OneDriveManager.getSyncFolder(ctx))
                    if (!isRunning) {
                        btnSyncNow.text = getString(R.string.sync_btn_sync_onedrive)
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

            val configuredCount = listOf(yandexAuthorized, karaDavConfigured, gDriveAuthorized, oneDriveAuthorized).count { it }
            btnSyncBoth.visibility = if (configuredCount >= 2 && !isRunning) {
                View.VISIBLE
            } else {
                View.GONE
            }

            refreshLastSyncTime()
        } else {
            cardSync.visibility = View.GONE
            layoutSyncProgress.visibility = View.GONE
        }

        updateLocalFolderDisplay()
    }

    private fun updateProviderTabsUi(
        yandexAuthorized: Boolean,
        karaDavConfigured: Boolean,
        gDriveAuthorized: Boolean,
        oneDriveAuthorized: Boolean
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
        styleTab(btnProviderGoogleDrive, R.string.sync_provider_gdrive, gDriveAuthorized, selectedProvider == SyncProvider.GOOGLE_DRIVE)
        styleTab(btnProviderOneDrive, R.string.sync_provider_onedrive, oneDriveAuthorized, selectedProvider == SyncProvider.ONEDRIVE)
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

    private fun updateGoogleDriveCardUi(ctx: android.content.Context, authorized: Boolean) {
        if (authorized) {
            gDriveStatusValue.text = getString(R.string.sync_status_connected)
            gDriveStatusValue.setTextColor(Color.parseColor("#E5C07B"))
            btnGDriveConnect.visibility = View.GONE
            btnGDriveDisconnect.visibility = View.VISIBLE
            layoutGDriveStorage.visibility = View.VISIBLE
            txtGDriveUsername.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            txtGDriveStorage.visibility = View.VISIBLE
            progressGDriveStorage.visibility = View.VISIBLE

            gDriveInfoJob?.cancel()
            gDriveInfoJob = viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val info = GoogleDriveManager.getAccountInfo(ctx)
                    if (!isAdded) return@launch
                    gDriveStatusValue.text = getString(R.string.sync_status_connected)
                    gDriveStatusValue.setTextColor(Color.parseColor("#E5C07B"))
                    txtGDriveUsername.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                    val display = if (info.email.isNotBlank() && info.email != info.displayName) {
                        "${info.displayName} (${info.email})"
                    } else {
                        info.displayName
                    }
                    txtGDriveUsername.text = getString(R.string.sync_user_prefix, display)
                    if (info.totalBytes > 0L) {
                        val usedStr = Formatter.formatFileSize(ctx, info.usedBytes)
                        val totalStr = Formatter.formatFileSize(ctx, info.totalBytes)
                        txtGDriveStorage.text = getString(R.string.sync_storage_format, usedStr, totalStr)
                        progressGDriveStorage.progress = ((info.usedBytes.toDouble() / info.totalBytes) * 100).toInt().coerceIn(0, 100)
                        txtGDriveStorage.visibility = View.VISIBLE
                        progressGDriveStorage.visibility = View.VISIBLE
                    } else {
                        txtGDriveStorage.visibility = View.GONE
                        progressGDriveStorage.visibility = View.GONE
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isAdded) return@launch
                    if (e.message?.contains("401") == true) {
                        GoogleDriveManager.clearAuth(ctx)
                        CustomToast.show(ctx, "Сессия Google Drive истекла, войдите заново")
                        updateUi()
                        return@launch
                    }
                    gDriveStatusValue.text = "Нет связи"
                    gDriveStatusValue.setTextColor(Color.parseColor("#EF5350"))
                    txtGDriveUsername.text = "Ошибка: ${SyncErrorHandler.getUserFriendlyMessage(e)}"
                    txtGDriveUsername.setTextColor(Color.parseColor("#EF5350"))
                    txtGDriveStorage.visibility = View.GONE
                    progressGDriveStorage.visibility = View.GONE
                }
            }
        } else {
            gDriveInfoJob?.cancel()
            gDriveInfoJob = null
            gDriveStatusValue.text = getString(R.string.sync_status_not_authorized)
            gDriveStatusValue.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            btnGDriveConnect.visibility = View.VISIBLE
            btnGDriveDisconnect.visibility = View.GONE
            layoutGDriveStorage.visibility = View.GONE
        }
    }

    private fun updateOneDriveCardUi(ctx: android.content.Context, authorized: Boolean) {
        if (authorized) {
            oneDriveStatusValue.text = getString(R.string.sync_status_connected)
            oneDriveStatusValue.setTextColor(Color.parseColor("#E5C07B"))
            btnOneDriveConnect.visibility = View.GONE
            btnOneDriveDisconnect.visibility = View.VISIBLE
            layoutOneDriveStorage.visibility = View.VISIBLE
            txtOneDriveUsername.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            txtOneDriveStorage.visibility = View.VISIBLE
            progressOneDriveStorage.visibility = View.VISIBLE

            oneDriveInfoJob?.cancel()
            oneDriveInfoJob = viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val info = OneDriveManager.getAccountInfo(ctx)
                    if (!isAdded) return@launch
                    oneDriveStatusValue.text = getString(R.string.sync_status_connected)
                    oneDriveStatusValue.setTextColor(Color.parseColor("#E5C07B"))
                    txtOneDriveUsername.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                    val display = if (info.email.isNotBlank() && info.email != info.displayName) {
                        "${info.displayName} (${info.email})"
                    } else {
                        info.displayName
                    }
                    txtOneDriveUsername.text = getString(R.string.sync_user_prefix, display)
                    if (info.totalBytes > 0L) {
                        val usedStr = Formatter.formatFileSize(ctx, info.usedBytes)
                        val totalStr = Formatter.formatFileSize(ctx, info.totalBytes)
                        txtOneDriveStorage.text = getString(R.string.sync_storage_format, usedStr, totalStr)
                        progressOneDriveStorage.progress = ((info.usedBytes.toDouble() / info.totalBytes) * 100).toInt().coerceIn(0, 100)
                        txtOneDriveStorage.visibility = View.VISIBLE
                        progressOneDriveStorage.visibility = View.VISIBLE
                    } else {
                        txtOneDriveStorage.visibility = View.GONE
                        progressOneDriveStorage.visibility = View.GONE
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isAdded) return@launch
                    if (e.message?.contains("401") == true) {
                        OneDriveManager.clearAuth(ctx)
                        CustomToast.show(ctx, "Сессия OneDrive истекла, войдите заново")
                        updateUi()
                        return@launch
                    }
                    oneDriveStatusValue.text = "Нет связи"
                    oneDriveStatusValue.setTextColor(Color.parseColor("#EF5350"))
                    txtOneDriveUsername.text = "Ошибка: ${SyncErrorHandler.getUserFriendlyMessage(e)}"
                    txtOneDriveUsername.setTextColor(Color.parseColor("#EF5350"))
                    txtOneDriveStorage.visibility = View.GONE
                    progressOneDriveStorage.visibility = View.GONE
                }
            }
        } else {
            oneDriveInfoJob?.cancel()
            oneDriveInfoJob = null
            oneDriveStatusValue.text = getString(R.string.sync_status_not_authorized)
            oneDriveStatusValue.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            btnOneDriveConnect.visibility = View.VISIBLE
            btnOneDriveDisconnect.visibility = View.GONE
            layoutOneDriveStorage.visibility = View.GONE
        }
    }

    private fun refreshLastSyncTime() {
        if (!isAdded) return
        val ctx = context ?: return
        val lastSync = when (selectedProvider) {
            SyncProvider.KARADAV -> KaraDavManager.getLastSyncTimestamp(ctx)
            SyncProvider.GOOGLE_DRIVE -> GoogleDriveManager.getLastSyncTimestamp(ctx)
            SyncProvider.ONEDRIVE -> OneDriveManager.getLastSyncTimestamp(ctx)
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
        val pad = (16 * density).toInt()
        val smallGap = (10 * density).toInt()

        val textPrimary = ContextCompat.getColor(ctx, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(ctx, R.color.text_secondary)
        val goldColor = Color.parseColor("#E5C07B")

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        fun addFieldLabel(label: String): TextView {
            return TextView(ctx).apply {
                text = label
                textSize = 12f
                setTextColor(textSecondary)
                setPadding(0, smallGap, 0, (4 * density).toInt())
            }.also { container.addView(it) }
        }

        fun makeInput(initialValue: String, hintText: String, inputTypeFlags: Int = InputType.TYPE_CLASS_TEXT): EditText {
            return EditText(ctx).apply {
                setText(initialValue)
                hint = hintText
                inputType = inputTypeFlags
                setTextColor(textPrimary)
                setHintTextColor(textSecondary)
                textSize = 15f
                setSingleLine(true)
            }.also { container.addView(it) }
        }

        addFieldLabel("Адрес сервера KaraDAV (URL)")
        val etUrl = makeInput(
            initialValue = current.serverUrl,
            hintText = "http://192.168.1.100:8080",
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        TextView(ctx).apply {
            text = "Укажите IP и порт ПК в домашней сети Wi-Fi/LAN"
            textSize = 11f
            setTextColor(textSecondary)
        }.also { container.addView(it) }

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
            setTextColor(textPrimary)
            buttonTintList = ColorStateList.valueOf(goldColor)
            setPadding(0, smallGap, 0, 0)
        }
        container.addView(cbInsecureSsl)

        val txtTestResult = TextView(ctx).apply {
            textSize = 13f
            visibility = View.GONE
            setPadding(0, smallGap, 0, smallGap / 2)
        }
        container.addView(txtTestResult)

        val btnTest = Button(ctx).apply {
            text = getString(R.string.sync_karadav_btn_test)
            setTextColor(goldColor)
            setBackgroundColor(Color.TRANSPARENT)
        }
        container.addView(btnTest)

        val scrollView = NestedScrollView(ctx).apply {
            addView(container)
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

        btnTest.setOnClickListener {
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
                    if (res.success) Color.parseColor("#81C784") else Color.parseColor("#EF5350")
                )
            }
        }

        activeDialog?.dismiss()
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("Настройка KaraDAV (WebDAV)")
            .setView(scrollView)
            .setPositiveButton("Сохранить", null)
            .setNegativeButton("Отмена", null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                val cfg = collectConfig()
                val normalizedUrl = KaraDavManager.normalizeServerUrl(cfg.serverUrl)
                if (normalizedUrl.isBlank()) {
                    txtTestResult.visibility = View.VISIBLE
                    txtTestResult.setTextColor(Color.parseColor("#EF5350"))
                    txtTestResult.text = "Введите адрес сервера KaraDAV"
                    return@setOnClickListener
                }
                KaraDavManager.saveConfig(ctx, cfg)
                CustomToast.show(ctx, "Настройки KaraDAV сохранены")
                dialog.dismiss()
                updateUi()
            }
        }

        dialog.applyStarryBackground()
        dialog.show()
        activeDialog = dialog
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
                SyncWorker.PROVIDER_GDRIVE -> {
                    if (!GoogleDriveManager.isAuthorized(ctx)) {
                        CustomToast.show(ctx, "Ошибка: Авторизуйтесь в Google Drive")
                        return
                    }
                    if (!networkChecker.isConnected()) {
                        CustomToast.show(ctx, "Отсутствует подключение к интернету")
                        return
                    }
                }
                SyncWorker.PROVIDER_ONEDRIVE -> {
                    if (!OneDriveManager.isAuthorized(ctx)) {
                        CustomToast.show(ctx, "Ошибка: Авторизуйтесь в OneDrive")
                        return
                    }
                    if (!networkChecker.isConnected()) {
                        CustomToast.show(ctx, "Отсутствует подключение к интернету")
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
                SyncWorker.PROVIDER_GDRIVE -> "Google Drive"
                SyncWorker.PROVIDER_ONEDRIVE -> "OneDrive"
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
        wm.cancelUniqueWork("YandexAutoSyncWork")
        wm.cancelUniqueWork("KaraDavAutoSyncWork")
        wm.cancelUniqueWork("GoogleDriveAutoSyncWork")
        wm.cancelUniqueWork("OneDriveAutoSyncWork")
        wm.cancelAllWorkByTag("YandexSyncWork")
        CustomToast.show(ctx, "Запрос на отмену отправлен")

        // Detached IO scope so cleanup completes even if user navigates away immediately
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            var active = true
            repeat(12) {
                kotlinx.coroutines.delay(250)
                active = try {
                    isAnySyncWorkerActive(wm)
                } catch (_: Exception) {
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

    private fun observeSyncState() {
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
                    btnSyncNow.text = "Отмена"
                    btnSyncNow.isEnabled = true
                    btnSyncNow.setOnClickListener {
                        cancelForegroundSync()
                    }
                    btnSyncBoth.visibility = View.GONE
                    btnSelectFolder.isEnabled = false
                    btnSelectLocalFolder.isEnabled = false
                    btnProviderYandex.isEnabled = false
                    btnProviderKaraDav.isEnabled = false
                    btnProviderGoogleDrive.isEnabled = false
                    btnProviderOneDrive.isEnabled = false
                    switchProgressAndNotesOnly.isEnabled = false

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
                            val targetLabel = state.providerTitle.ifBlank { "облаком" }
                            val summaryMessage = if (SyncSettingsManager.isSyncProgressAndNotesOnly(ctx) &&
                                state.downloadedCount == 0 && state.uploadedCount == 0
                            ) {
                                "Синхронизация ($targetLabel) успешно выполнена!\n\nПрогресс чтения и заметки обновлены."
                            } else {
                                "Синхронизация ($targetLabel) успешно выполнена!\n\n" +
                                    "Скачано новых книг: ${state.downloadedCount}\n" +
                                    "Загружено книг: ${state.uploadedCount}"
                            }
                            val syncDialog = MaterialAlertDialogBuilder(ctx)
                                .setTitle("Синхронизация завершена")
                                .setMessage(summaryMessage)
                                .setPositiveButton("Отлично", null)
                                .create()
                            syncDialog.applyStarryBackground()
                            syncDialog.show()
                        } else {
                            val errorMsg = state.error ?: "Неизвестная ошибка во время синхронизации."
                            if (errorMsg != "Синхронизация отменена") {
                                CustomToast.show(ctx, errorMsg)
                            }
                        }
                        YandexSyncState.reset()
                    }

                    btnSyncNow.isEnabled = true
                    btnSyncNow.alpha = 1.0f
                    btnSyncNow.setOnClickListener {
                        startSyncWithPermissionsCheck(syncWorkerModeFor(selectedProvider))
                    }
                    btnSelectFolder.isEnabled = true
                    btnSelectLocalFolder.isEnabled = true
                    btnProviderYandex.isEnabled = true
                    btnProviderKaraDav.isEnabled = true
                    btnProviderGoogleDrive.isEnabled = true
                    btnProviderOneDrive.isEnabled = true
                    switchProgressAndNotesOnly.isEnabled = true
                    layoutSyncProgress.visibility = View.GONE
                    updateUi()
                }
            }
        }
    }

    private fun showDuplicatesResolutionDialog(groups: List<com.nightread.app.data.DuplicateGroup>) {
        val ctx = requireContext()
        duplicatesDialog?.dismiss()

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }

        val scrollView = NestedScrollView(ctx).apply {
            addView(container)
        }

        val checkedPaths = mutableMapOf<String, CheckBox>()

        for (group in groups) {
            val groupHeader = TextView(ctx).apply {
                text = "Книга: ${group.title}"
                textSize = 16f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.accent))
                val topMargin = (12 * resources.displayMetrics.density).toInt()
                val bottomMargin = (4 * resources.displayMetrics.density).toInt()
                setPadding(0, topMargin, 0, bottomMargin)
            }
            container.addView(groupHeader)

            val shaText = TextView(ctx).apply {
                text = "SHA-1: ${group.sha1.take(10)}..."
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.text_sync_secondary))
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
                    setTextColor(ContextCompat.getColor(ctx, R.color.text_sync_primary))
                    if (file.isRecommended) {
                        setTypeface(null, android.graphics.Typeface.ITALIC)
                    }
                }
                checkedPaths[file.filePath] = checkBox
                container.addView(checkBox)
            }
        }

        val d = MaterialAlertDialogBuilder(ctx)
            .setTitle("Обнаружены дубликаты книг")
            .setView(scrollView)
            .setCancelable(false)
            .setPositiveButton("Удалить выбранные") { _, _ ->
                val pathsToDelete = checkedPaths.filter { it.value.isChecked }.keys.toList()
                YandexSyncState.duplicateResolution?.complete(pathsToDelete)
                duplicatesDialogShowing = false
            }
            .setNegativeButton("Отмена") { dialog, _ ->
                YandexSyncState.duplicateResolution?.complete(emptyList())
                duplicatesDialogShowing = false
                dialog.dismiss()
            }
            .setOnCancelListener {
                YandexSyncState.duplicateResolution?.complete(emptyList())
                duplicatesDialogShowing = false
            }
            .create()
        d.applyStarryBackground()
        d.show()
        duplicatesDialog = d
    }

    override fun onDestroyView() {
        super.onDestroyView()
        progressPullJob?.cancel()
        progressPullJob = null
        yandexInfoJob?.cancel()
        yandexInfoJob = null
        gDriveInfoJob?.cancel()
        gDriveInfoJob = null
        oneDriveInfoJob?.cancel()
        oneDriveInfoJob = null
        duplicatesDialog?.dismiss()
        duplicatesDialog = null
        activeDialog?.dismiss()
        activeDialog = null
    }

    private fun showCloudFolderSelectionDialog(provider: SyncProvider) {
        val ctx = requireContext()
        if (!SyncNetworkChecker(ctx).isConnected()) {
            CustomToast.show(ctx, "Отсутствует подключение к интернету")
            return
        }
        val backend = SyncBackendFactory.create(ctx, provider)
        viewLifecycleOwner.lifecycleScope.launch {
            val pd = android.app.ProgressDialog(ctx).apply {
                setMessage("Загрузка папок ${backend.displayName}...")
                setCancelable(false)
                show()
                applyStarryBackground()
            }

            var fetchError: Exception? = null
            val folders = try {
                withContext(Dispatchers.IO) {
                    try {
                        backend.listFolders(ctx, "/", throwOnError = true)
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
                CustomToast.show(ctx, SyncErrorHandler.getUserFriendlyMessage(fetchError!!))
                if (fetchError?.message?.contains("401") == true) {
                    if (provider == SyncProvider.GOOGLE_DRIVE) GoogleDriveManager.clearAuth(ctx)
                    if (provider == SyncProvider.ONEDRIVE) OneDriveManager.clearAuth(ctx)
                    updateUi()
                }
                return@launch
            }

            val paths = folders.map { it.path }.toMutableList()
            if (!paths.contains("/Books")) paths.add(0, "/Books")
            if (!paths.contains("/")) paths.add(0, "/")

            activeDialog?.dismiss()
            val d = MaterialAlertDialogBuilder(ctx)
                .setTitle("Папка в ${backend.displayName}")
                .setItems(paths.toTypedArray()) { _, which ->
                    backend.setSyncFolder(ctx, paths[which])
                    updateUi()
                }
                .setNeutralButton("Указать путь вручную") { _, _ ->
                    showManualCloudFolderInputDialog(provider)
                }
                .setNegativeButton("Отмена", null)
                .create()
            d.applyStarryBackground()
            d.show()
            activeDialog = d
        }
    }

    private fun showManualCloudFolderInputDialog(provider: SyncProvider) {
        val ctx = requireContext()
        val backend = SyncBackendFactory.create(ctx, provider)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val input = EditText(ctx).apply {
            setText(backend.getSyncFolder(ctx))
            hint = "/Books"
            setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            setSingleLine(true)
        }
        val wrapper = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
            addView(input)
        }
        activeDialog?.dismiss()
        val d = MaterialAlertDialogBuilder(ctx)
            .setTitle("Путь к папке в ${backend.displayName}")
            .setView(wrapper)
            .setPositiveButton("Сохранить") { _, _ ->
                val raw = input.text.toString().trim().ifEmpty { "/Books" }
                backend.setSyncFolder(ctx, raw)
                updateUi()
            }
            .setNegativeButton("Отмена", null)
            .create()
        d.applyStarryBackground()
        d.show()
        activeDialog = d
    }

    private fun showYandexFolderSelectionDialog() {
        val ctx = requireContext()
        if (!SyncNetworkChecker(ctx).isConnected()) {
            CustomToast.show(ctx, "Отсутствует подключение к интернету")
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val pd = android.app.ProgressDialog(ctx).apply {
                setMessage("Загрузка папок...")
                setCancelable(false)
                show()
                applyStarryBackground()
            }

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
            val d = MaterialAlertDialogBuilder(ctx)
                .setTitle("Выберите папку на Яндекс Диске")
                .setItems(folderNames.toTypedArray()) { _, which ->
                    val selectedPath = if (which == 0) "/" else folders[which - 1].path
                    YandexDiskManager.setSyncFolder(ctx, selectedPath)
                    updateUi()
                }
                .setNegativeButton("Отмена", null)
                .create()
            d.applyStarryBackground()
            d.show()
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
            val pd = android.app.ProgressDialog(ctx).apply {
                setMessage("Чтение папок KaraDAV...")
                setCancelable(false)
                show()
                applyStarryBackground()
            }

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

            val labels = folderPaths.toTypedArray()

            activeDialog?.dismiss()
            val d = MaterialAlertDialogBuilder(ctx)
                .setTitle("Папка на сервере KaraDAV")
                .setItems(labels) { _, which ->
                    KaraDavManager.setSyncFolder(ctx, folderPaths[which])
                    updateUi()
                }
                .setNeutralButton("Указать путь вручную") { _, _ ->
                    showManualKaraDavFolderInputDialog()
                }
                .setNegativeButton("Отмена", null)
                .create()
            d.applyStarryBackground()
            d.show()
            activeDialog = d
        }
    }

    private fun showManualKaraDavFolderInputDialog() {
        val ctx = requireContext()
        val pad = (16 * resources.displayMetrics.density).toInt()
        val input = EditText(ctx).apply {
            setText(KaraDavManager.getSyncFolder(ctx))
            hint = "/Books"
            setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            setSingleLine(true)
        }
        val wrapper = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
            addView(input)
        }
        activeDialog?.dismiss()
        val d = MaterialAlertDialogBuilder(ctx)
            .setTitle("Путь к папке на KaraDAV")
            .setView(wrapper)
            .setPositiveButton("Сохранить") { _, _ ->
                val raw = input.text.toString().trim().ifEmpty { "/Books" }
                KaraDavManager.setSyncFolder(ctx, raw)
                updateUi()
            }
            .setNegativeButton("Отмена", null)
            .create()
        d.applyStarryBackground()
        d.show()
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
