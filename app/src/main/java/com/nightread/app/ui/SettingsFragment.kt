package com.nightread.app.ui

import android.app.TimePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.SettingsManager

class SettingsFragment : Fragment() {

    private val viewModel: BookViewModel by lazy {
        ViewModelProvider(this)[BookViewModel::class.java]
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            val ctx = context ?: return@registerForActivityResult
            viewModel.importBookFromUri(it, ctx) { success, message ->
                CustomToast.show(ctx, message)
            }
        }
    }

    private val restoreBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { selectedUri ->
            val ctx = context ?: return@registerForActivityResult
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val jsonString = ctx.contentResolver.openInputStream(selectedUri)?.bufferedReader()?.use { it.readText() }
                        ?: throw java.io.IOException("Не удалось прочитать файл")
                    val (booksCount, notesCount) = com.nightread.app.data.BackupManager.restoreBackupFromJson(ctx, jsonString)
                    withContext(Dispatchers.Main) {
                        CustomToast.show(ctx, "Восстановлено: $booksCount книг, $notesCount заметок")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        CustomToast.show(ctx, "Ошибка восстановления: ${e.message}")
                    }
                }
            }
        }
    }

    private var isSelectingForNightMode = false

    private val pickBackgroundLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { selectedUri ->
            val ctx = context ?: return@registerForActivityResult
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val success = com.nightread.app.data.FileStorageHelper.saveUserBackground(ctx, selectedUri, isSelectingForNightMode)
                withContext(Dispatchers.Main) {
                    if (success) {
                        CustomToast.show(ctx, getString(R.string.settings_toast_background_updated))
                        view?.findViewById<View>(R.id.rootSettings)?.let { root ->
                            GalaxyBgHelper.applyBackground(root)
                        }
                    } else {
                        CustomToast.show(ctx, getString(R.string.settings_toast_background_error))
                    }
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.settings_fragment, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val ctx = requireContext()
        view.findViewById<StarryNightView>(R.id.starryOverlay)?.transparentBackground = true

        // Glass Header
        val glassHeader = view.findViewById<View>(R.id.glassHeader)
        glassHeader.findViewById<TextView>(R.id.header_title).text = getString(R.string.drawer_settings)
        val btnLeft = glassHeader.findViewById<ImageButton>(R.id.header_btn_left)
        btnLeft.setImageResource(R.drawable.ic_action_menu)
        btnLeft.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }



        // --- ЯЗЫК ИНТЕРФЕЙСА ---
        val spinnerLanguage = view.findViewById<Spinner>(R.id.spinnerLanguage)
        val languages = listOf(
            getString(R.string.language_russian),
            getString(R.string.language_english),
            getString(R.string.language_german)
        )
        val languageCodes = listOf("ru", "en", "de")

        val languageAdapter = ArrayAdapter(ctx, R.layout.spinner_item, languages)
        languageAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        spinnerLanguage.adapter = languageAdapter

        val currentLang = SettingsManager.getLanguage(ctx)
        val langIndex = languageCodes.indexOf(currentLang).coerceAtLeast(0)
        spinnerLanguage.setSelection(langIndex, false)

        spinnerLanguage.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                val selectedLang = languageCodes[position]
                if (SettingsManager.getLanguage(ctx) != selectedLang) {
                    SettingsManager.setLanguage(ctx, selectedLang)
                    val localeList = androidx.core.os.LocaleListCompat.forLanguageTags(selectedLang)
                    androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(localeList)
                    activity?.recreate()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // --- НАСТРОЙКИ БИБЛИОТЕКИ ---

        view.findViewById<Button>(R.id.btnScanLibrary).setOnClickListener {
            checkStoragePermissionAndScan()
        }

        view.findViewById<Button>(R.id.btnManualImport).setOnClickListener {
            importLauncher.launch(arrayOf("*/*"))
        }

        view.findViewById<Button>(R.id.btnDeleteDuplicates).setOnClickListener {
            CleanupDialogFragment().show(parentFragmentManager, "CleanupDialogFragment")
        }

        // --- СИНХРОНИЗАЦИЯ ---
        val switchAutoSync = view.findViewById<SwitchCompat>(R.id.switchAutoSync)
        switchAutoSync.isChecked = SettingsManager.isAutoSyncEnabled(ctx)
        switchAutoSync.setOnCheckedChangeListener { _, isChecked ->
            SettingsManager.setAutoSyncEnabled(ctx, isChecked)
            com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                context = ctx,
                forceReplace = true,
                targetProvider = com.nightread.app.data.SyncProvider.YANDEX_DISK,
                resetFromUserChange = true
            )
            if (isChecked) {
                if (!com.nightread.app.data.YandexDiskManager.isAuthorized(ctx)) {
                    CustomToast.show(ctx, "Автосинхронизация включена. Подключите Яндекс Диск в разделе Синхронизация")
                } else {
                    val summary = com.nightread.app.service.AutoSyncScheduler.formatNextSyncSummary(
                        ctx,
                        com.nightread.app.data.SyncProvider.YANDEX_DISK
                    )
                    if (summary != null) {
                        CustomToast.show(ctx, "Яндекс Диск: следующая синхронизация $summary")
                    }
                }
            }
        }

        val lang = SettingsManager.getLanguage(ctx)
        val periods = when (lang) {
            "en" -> listOf("1 day", "2 days", "3 days", "7 days")
            "de" -> listOf("1 Tag", "2 Tage", "3 Tage", "7 Tage")
            else -> listOf("1 день", "2 дня", "3 дня", "7 дней")
        }
        val periodValues = listOf(1, 2, 3, 7)
        val periodAdapter = ArrayAdapter(ctx, R.layout.spinner_item, periods)
        periodAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        val spinnerPeriod = view.findViewById<Spinner>(R.id.spinnerSyncPeriod)
        spinnerPeriod.adapter = periodAdapter

        val currentPeriodDays = SettingsManager.getAutoSyncIntervalDays(ctx)
        val selectionIndex = periodValues.indexOf(currentPeriodDays).coerceAtLeast(0)
        spinnerPeriod.setSelection(selectionIndex, false)

        spinnerPeriod.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                val selectedDays = periodValues[position]
                if (SettingsManager.getAutoSyncIntervalDays(ctx) != selectedDays) {
                    SettingsManager.setAutoSyncIntervalDays(ctx, selectedDays)
                    if (SettingsManager.isAutoSyncEnabled(ctx)) {
                        com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                            context = ctx,
                            forceReplace = true,
                            targetProvider = com.nightread.app.data.SyncProvider.YANDEX_DISK,
                            resetFromUserChange = true
                        )
                    }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val tvSyncTimeValue = view.findViewById<TextView>(R.id.tvSyncTimeValue)
        val currentStartTime = SettingsManager.getAutoSyncStartTime(ctx)
        tvSyncTimeValue.text = currentStartTime

        view.findViewById<View>(R.id.layoutSyncTime).setOnClickListener {
            val parts = tvSyncTimeValue.text.toString().split(":")
            val hour = parts.getOrNull(0)?.toIntOrNull() ?: 3
            val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0

            TimePickerDialog(ctx, { _, selectedHour, selectedMinute ->
                val formattedTime = String.format(java.util.Locale.US, "%02d:%02d", selectedHour, selectedMinute)
                tvSyncTimeValue.text = formattedTime
                SettingsManager.setAutoSyncStartTime(ctx, formattedTime)
                if (SettingsManager.isAutoSyncEnabled(ctx)) {
                    com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                        context = ctx,
                        forceReplace = true,
                        targetProvider = com.nightread.app.data.SyncProvider.YANDEX_DISK,
                        resetFromUserChange = true
                    )
                    val summary = com.nightread.app.service.AutoSyncScheduler.formatNextSyncSummary(
                        ctx,
                        com.nightread.app.data.SyncProvider.YANDEX_DISK
                    )
                    if (summary != null) {
                        CustomToast.show(ctx, "Яндекс Диск: следующая синхронизация $summary")
                    }
                }
            }, hour, minute, true).show()
        }

        // --- KARADAV СИНХРОНИЗАЦИЯ ---
        val switchKaraDavAutoSync = view.findViewById<SwitchCompat>(R.id.switchKaraDavAutoSync)
        switchKaraDavAutoSync.isChecked = SettingsManager.isKaraDavAutoSyncEnabled(ctx)
        switchKaraDavAutoSync.setOnCheckedChangeListener { _, isChecked ->
            SettingsManager.setKaraDavAutoSyncEnabled(ctx, isChecked)
            com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                context = ctx,
                forceReplace = true,
                targetProvider = com.nightread.app.data.SyncProvider.KARADAV,
                resetFromUserChange = true
            )
            if (isChecked) {
                if (!com.nightread.app.data.KaraDavManager.isConfigured(ctx)) {
                    CustomToast.show(ctx, "Автосинхронизация включена. Настройте KaraDAV в разделе Синхронизация")
                } else {
                    val summary = com.nightread.app.service.AutoSyncScheduler.formatNextSyncSummary(
                        ctx,
                        com.nightread.app.data.SyncProvider.KARADAV
                    )
                    if (summary != null) {
                        CustomToast.show(ctx, "KaraDAV: следующая синхронизация $summary")
                    }
                }
            }
        }

        val spinnerKaraDavPeriod = view.findViewById<Spinner>(R.id.spinnerKaraDavSyncPeriod)
        val karaDavPeriodAdapter = ArrayAdapter(ctx, R.layout.spinner_item, periods)
        karaDavPeriodAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        spinnerKaraDavPeriod.adapter = karaDavPeriodAdapter

        val currentKaraDavDays = SettingsManager.getKaraDavAutoSyncIntervalDays(ctx)
        val karaDavSelectionIndex = periodValues.indexOf(currentKaraDavDays).coerceAtLeast(0)
        spinnerKaraDavPeriod.setSelection(karaDavSelectionIndex, false)

        spinnerKaraDavPeriod.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                val selectedDays = periodValues[position]
                if (SettingsManager.getKaraDavAutoSyncIntervalDays(ctx) != selectedDays) {
                    SettingsManager.setKaraDavAutoSyncIntervalDays(ctx, selectedDays)
                    if (SettingsManager.isKaraDavAutoSyncEnabled(ctx)) {
                        com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                            context = ctx,
                            forceReplace = true,
                            targetProvider = com.nightread.app.data.SyncProvider.KARADAV,
                            resetFromUserChange = true
                        )
                    }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val tvKaraDavSyncTimeValue = view.findViewById<TextView>(R.id.tvKaraDavSyncTimeValue)
        val currentKaraDavStartTime = SettingsManager.getKaraDavAutoSyncStartTime(ctx)
        tvKaraDavSyncTimeValue.text = currentKaraDavStartTime

        view.findViewById<View>(R.id.layoutKaraDavSyncTime).setOnClickListener {
            val parts = tvKaraDavSyncTimeValue.text.toString().split(":")
            val hour = parts.getOrNull(0)?.toIntOrNull() ?: 3
            val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0

            TimePickerDialog(ctx, { _, selectedHour, selectedMinute ->
                val formattedTime = String.format(java.util.Locale.US, "%02d:%02d", selectedHour, selectedMinute)
                tvKaraDavSyncTimeValue.text = formattedTime
                SettingsManager.setKaraDavAutoSyncStartTime(ctx, formattedTime)
                if (SettingsManager.isKaraDavAutoSyncEnabled(ctx)) {
                    com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                        context = ctx,
                        forceReplace = true,
                        targetProvider = com.nightread.app.data.SyncProvider.KARADAV,
                        resetFromUserChange = true
                    )
                    val summary = com.nightread.app.service.AutoSyncScheduler.formatNextSyncSummary(
                        ctx,
                        com.nightread.app.data.SyncProvider.KARADAV
                    )
                    if (summary != null) {
                        CustomToast.show(ctx, "KaraDAV: следующая синхронизация $summary")
                    }
                }
            }, hour, minute, true).show()
        }

        // --- GOOGLE DRIVE СИНХРОНИЗАЦИЯ ---
        val switchGoogleDriveAutoSync = view.findViewById<SwitchCompat>(R.id.switchGoogleDriveAutoSync)
        switchGoogleDriveAutoSync.isChecked = SettingsManager.isGoogleDriveAutoSyncEnabled(ctx)
        switchGoogleDriveAutoSync.setOnCheckedChangeListener { _, isChecked ->
            SettingsManager.setGoogleDriveAutoSyncEnabled(ctx, isChecked)
            com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                context = ctx,
                forceReplace = true,
                targetProvider = com.nightread.app.data.SyncProvider.GOOGLE_DRIVE,
                resetFromUserChange = true
            )
            if (isChecked) {
                if (!com.nightread.app.data.GoogleDriveManager.isAuthorized(ctx)) {
                    CustomToast.show(ctx, "Автосинхронизация включена. Подключите Google Drive в разделе Синхронизация")
                } else {
                    val summary = com.nightread.app.service.AutoSyncScheduler.formatNextSyncSummary(
                        ctx,
                        com.nightread.app.data.SyncProvider.GOOGLE_DRIVE
                    )
                    if (summary != null) {
                        CustomToast.show(ctx, "Google Drive: следующая синхронизация $summary")
                    }
                }
            }
        }

        val spinnerGDrivePeriod = view.findViewById<Spinner>(R.id.spinnerGoogleDriveSyncPeriod)
        val gDrivePeriodAdapter = ArrayAdapter(ctx, R.layout.spinner_item, periods)
        gDrivePeriodAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        spinnerGDrivePeriod.adapter = gDrivePeriodAdapter

        val currentGDriveDays = SettingsManager.getGoogleDriveAutoSyncIntervalDays(ctx)
        spinnerGDrivePeriod.setSelection(periodValues.indexOf(currentGDriveDays).coerceAtLeast(0), false)
        spinnerGDrivePeriod.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                val selectedDays = periodValues[position]
                if (SettingsManager.getGoogleDriveAutoSyncIntervalDays(ctx) != selectedDays) {
                    SettingsManager.setGoogleDriveAutoSyncIntervalDays(ctx, selectedDays)
                    if (SettingsManager.isGoogleDriveAutoSyncEnabled(ctx)) {
                        com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                            context = ctx,
                            forceReplace = true,
                            targetProvider = com.nightread.app.data.SyncProvider.GOOGLE_DRIVE,
                            resetFromUserChange = true
                        )
                    }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val tvGDriveSyncTimeValue = view.findViewById<TextView>(R.id.tvGoogleDriveSyncTimeValue)
        tvGDriveSyncTimeValue.text = SettingsManager.getGoogleDriveAutoSyncStartTime(ctx)
        view.findViewById<View>(R.id.layoutGoogleDriveSyncTime).setOnClickListener {
            val parts = tvGDriveSyncTimeValue.text.toString().split(":")
            val hour = parts.getOrNull(0)?.toIntOrNull() ?: 3
            val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0

            TimePickerDialog(ctx, { _, selectedHour, selectedMinute ->
                val formattedTime = String.format(java.util.Locale.US, "%02d:%02d", selectedHour, selectedMinute)
                tvGDriveSyncTimeValue.text = formattedTime
                SettingsManager.setGoogleDriveAutoSyncStartTime(ctx, formattedTime)
                if (SettingsManager.isGoogleDriveAutoSyncEnabled(ctx)) {
                    com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                        context = ctx,
                        forceReplace = true,
                        targetProvider = com.nightread.app.data.SyncProvider.GOOGLE_DRIVE,
                        resetFromUserChange = true
                    )
                    val summary = com.nightread.app.service.AutoSyncScheduler.formatNextSyncSummary(
                        ctx,
                        com.nightread.app.data.SyncProvider.GOOGLE_DRIVE
                    )
                    if (summary != null) {
                        CustomToast.show(ctx, "Google Drive: следующая синхронизация $summary")
                    }
                }
            }, hour, minute, true).show()
        }

        // --- ONEDRIVE СИНХРОНИЗАЦИЯ ---
        val switchOneDriveAutoSync = view.findViewById<SwitchCompat>(R.id.switchOneDriveAutoSync)
        switchOneDriveAutoSync.isChecked = SettingsManager.isOneDriveAutoSyncEnabled(ctx)
        switchOneDriveAutoSync.setOnCheckedChangeListener { _, isChecked ->
            SettingsManager.setOneDriveAutoSyncEnabled(ctx, isChecked)
            com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                context = ctx,
                forceReplace = true,
                targetProvider = com.nightread.app.data.SyncProvider.ONEDRIVE,
                resetFromUserChange = true
            )
            if (isChecked) {
                if (!com.nightread.app.data.OneDriveManager.isAuthorized(ctx)) {
                    CustomToast.show(ctx, "Автосинхронизация включена. Подключите OneDrive в разделе Синхронизация")
                } else {
                    val summary = com.nightread.app.service.AutoSyncScheduler.formatNextSyncSummary(
                        ctx,
                        com.nightread.app.data.SyncProvider.ONEDRIVE
                    )
                    if (summary != null) {
                        CustomToast.show(ctx, "OneDrive: следующая синхронизация $summary")
                    }
                }
            }
        }

        val spinnerOneDrivePeriod = view.findViewById<Spinner>(R.id.spinnerOneDriveSyncPeriod)
        val oneDrivePeriodAdapter = ArrayAdapter(ctx, R.layout.spinner_item, periods)
        oneDrivePeriodAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        spinnerOneDrivePeriod.adapter = oneDrivePeriodAdapter

        val currentOneDriveDays = SettingsManager.getOneDriveAutoSyncIntervalDays(ctx)
        spinnerOneDrivePeriod.setSelection(periodValues.indexOf(currentOneDriveDays).coerceAtLeast(0), false)
        spinnerOneDrivePeriod.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                val selectedDays = periodValues[position]
                if (SettingsManager.getOneDriveAutoSyncIntervalDays(ctx) != selectedDays) {
                    SettingsManager.setOneDriveAutoSyncIntervalDays(ctx, selectedDays)
                    if (SettingsManager.isOneDriveAutoSyncEnabled(ctx)) {
                        com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                            context = ctx,
                            forceReplace = true,
                            targetProvider = com.nightread.app.data.SyncProvider.ONEDRIVE,
                            resetFromUserChange = true
                        )
                    }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val tvOneDriveSyncTimeValue = view.findViewById<TextView>(R.id.tvOneDriveSyncTimeValue)
        tvOneDriveSyncTimeValue.text = SettingsManager.getOneDriveAutoSyncStartTime(ctx)
        view.findViewById<View>(R.id.layoutOneDriveSyncTime).setOnClickListener {
            val parts = tvOneDriveSyncTimeValue.text.toString().split(":")
            val hour = parts.getOrNull(0)?.toIntOrNull() ?: 3
            val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0

            TimePickerDialog(ctx, { _, selectedHour, selectedMinute ->
                val formattedTime = String.format(java.util.Locale.US, "%02d:%02d", selectedHour, selectedMinute)
                tvOneDriveSyncTimeValue.text = formattedTime
                SettingsManager.setOneDriveAutoSyncStartTime(ctx, formattedTime)
                if (SettingsManager.isOneDriveAutoSyncEnabled(ctx)) {
                    com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                        context = ctx,
                        forceReplace = true,
                        targetProvider = com.nightread.app.data.SyncProvider.ONEDRIVE,
                        resetFromUserChange = true
                    )
                    val summary = com.nightread.app.service.AutoSyncScheduler.formatNextSyncSummary(
                        ctx,
                        com.nightread.app.data.SyncProvider.ONEDRIVE
                    )
                    if (summary != null) {
                        CustomToast.show(ctx, "OneDrive: следующая синхронизация $summary")
                    }
                }
            }, hour, minute, true).show()
        }

        // --- РЕЗЕРВНОЕ КОПИРОВАНИЕ И ОЧИСТКА ---
        view.findViewById<Button>(R.id.btnExportBackup)?.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val file = com.nightread.app.data.BackupManager.saveBackupToFile(ctx)
                    withContext(Dispatchers.Main) {
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            ctx,
                            "${ctx.packageName}.fileprovider",
                            file
                        )
                        val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(android.content.Intent.EXTRA_STREAM, uri)
                            putExtra(android.content.Intent.EXTRA_SUBJECT, "NightRead Backup")
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(android.content.Intent.createChooser(sendIntent, "Сохранить резервную копию"))
                        CustomToast.show(ctx, "Резервная копия создана")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        CustomToast.show(ctx, "Ошибка создания копии: ${e.message}")
                    }
                }
            }
        }

        view.findViewById<Button>(R.id.btnImportBackup)?.setOnClickListener {
            try {
                restoreBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            } catch (e: Exception) {
                CustomToast.show(ctx, "Не удалось открыть выбор файла: ${e.message}")
            }
        }

        view.findViewById<Button>(R.id.btnResetCache).setOnClickListener {
            viewModel.clearScanCache()
            CustomToast.show(ctx, getString(R.string.settings_toast_cache_reset))
        }

        view.findViewById<Button>(R.id.btnClearLibrary).setOnClickListener {
            AlertDialog.Builder(ctx)
                .setTitle(R.string.settings_clear_library_confirm_title)
                .setMessage(R.string.settings_clear_library_confirm_msg)
                .setPositiveButton(R.string.settings_clear_library_confirm_ok) { _, _ ->
                    viewModel.clearLibrary()
                    viewModel.cancelAllScanningTasks()
                    CustomToast.show(ctx, getString(R.string.settings_toast_library_cleared))
                }
                .setNegativeButton(R.string.settings_clear_library_confirm_cancel, null)
                .show()
        }

        view.findViewById<Button>(R.id.btnBugReport)?.setOnClickListener {
            com.nightread.app.util.BugReportHelper.showBugReportDialog(requireActivity())
        }

        view.findViewById<TextView>(R.id.tvAppVersion).text = getString(R.string.settings_app_version, com.nightread.app.BuildConfig.VERSION_NAME)
    }

    private fun checkStoragePermissionAndScan() {
        val act = activity ?: return
        val ctx = context ?: return
        com.nightread.app.util.StoragePermissionHelper.checkAndRequestStoragePermission(act) {
            viewModel.startLocalBookScan()
            CustomToast.show(ctx, getString(R.string.settings_toast_scan_started))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ctx = context ?: return
        if (com.nightread.app.util.StoragePermissionHelper.hasStoragePermission(ctx)) {
            viewModel.startLocalBookScan()
            CustomToast.show(ctx, getString(R.string.settings_toast_scan_started))
        } else {
            CustomToast.show(ctx, getString(R.string.storage_permission_denied))
        }
    }

    private fun showPickBackgroundDialog() {
        val ctx = context ?: return
        val options = arrayOf(
            getString(R.string.settings_pick_bg_dialog_light),
            getString(R.string.settings_pick_bg_dialog_dark)
        )
        AlertDialog.Builder(ctx)
            .setTitle(R.string.settings_pick_bg_dialog_title)
            .setItems(options) { _, which ->
                isSelectingForNightMode = (which == 1)
                CustomToast.show(ctx, "Рекомендуемый размер изображения: под разрешение экрана (например, 1080x1920)")
                pickBackgroundLauncher.launch("image/*")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
