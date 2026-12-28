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
                    val result = com.nightread.app.data.BackupManager.restoreBackupFromJson(ctx, jsonString)
                    withContext(Dispatchers.Main) {
                        val msg = if (result.bookmarksRestored > 0) {
                            "Восстановлено: ${result.booksRestored} книг, ${result.notesRestored} заметок, ${result.bookmarksRestored} закладок"
                        } else {
                            "Восстановлено: ${result.booksRestored} книг, ${result.notesRestored} заметок"
                        }
                        CustomToast.show(ctx, msg)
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
                        activity?.findViewById<View>(R.id.starry_bg)?.let { bg ->
                            GalaxyBgHelper.applyBackground(bg)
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

        // Glass Header
        val glassHeader = view.findViewById<View>(R.id.glassHeader)
        glassHeader.findViewById<TextView>(R.id.header_title).text = getString(R.string.drawer_settings)
        val btnLeft = glassHeader.findViewById<ImageButton>(R.id.header_btn_left)
        btnLeft.setImageResource(R.drawable.ic_action_menu)
        btnLeft.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }



        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)

        fun <T> bindSegmentedChips(
            container: LinearLayout?,
            items: List<Pair<T, String>>,
            selectedValue: T,
            onSelect: (T) -> Unit
        ) {
            if (container == null) return
            container.removeAllViews()
            val chipViews = mutableMapOf<T, TextView>()
            fun updateSelection(active: T) {
                chipViews.forEach { (value, tv) ->
                    val isSelected = value == active
                    tv.background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                        cornerRadius = 11f * density
                        if (isSelected) {
                            setColor(android.graphics.Color.parseColor("#2EE5C07B"))
                            setStroke(strokePx, android.graphics.Color.parseColor("#E5C07B"))
                        } else {
                            setColor(android.graphics.Color.parseColor("#CC1C253B"))
                            setStroke(strokePx, android.graphics.Color.parseColor("#38E5C07B"))
                        }
                    }
                    tv.setTextColor(
                        android.graphics.Color.parseColor(if (isSelected) "#F3D69B" else "#CBD5E1")
                    )
                    tv.setTypeface(
                        tv.typeface,
                        if (isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
                    )
                }
            }
            items.forEachIndexed { idx, (value, label) ->
                val tv = TextView(ctx).apply {
                    text = label
                    textSize = 13f
                    gravity = android.view.Gravity.CENTER
                    maxLines = 1
                    isClickable = true
                    isFocusable = true
                    setPadding(0, (10 * density).toInt(), 0, (10 * density).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        if (idx < items.lastIndex) marginEnd = (8 * density).toInt()
                    }
                    setOnClickListener {
                        it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                        updateSelection(value)
                        onSelect(value)
                    }
                }
                chipViews[value] = tv
                container.addView(tv)
            }
            updateSelection(selectedValue)
        }

        // --- ЯЗЫК ИНТЕРФЕЙСА ---
        val languageItems = listOf(
            "ru" to getString(R.string.language_russian),
            "en" to getString(R.string.language_english),
            "de" to getString(R.string.language_german)
        )
        val currentLang = SettingsManager.getLanguage(ctx)
        bindSegmentedChips(
            container = view.findViewById(R.id.chipGroupLanguage),
            items = languageItems,
            selectedValue = currentLang
        ) { selectedLang ->
            if (SettingsManager.getLanguage(ctx) != selectedLang) {
                SettingsManager.setLanguage(ctx, selectedLang)
                val localeList = androidx.core.os.LocaleListCompat.forLanguageTags(selectedLang)
                androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(localeList)
                activity?.recreate()
            }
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

        // --- ЯНДЕКС ДИСК СИНХРОНИЗАЦИЯ ---
        val tvYandexStatus = view.findViewById<TextView>(R.id.tvYandexAutoSyncStatus)
        val tvKaraDavStatus = view.findViewById<TextView>(R.id.tvKaraDavAutoSyncStatus)

        fun refreshAutoSyncStatuses() {
            updateProviderAutoSyncStatus(
                ctx = ctx,
                view = tvYandexStatus,
                provider = com.nightread.app.data.SyncProvider.YANDEX_DISK
            )
            updateProviderAutoSyncStatus(
                ctx = ctx,
                view = tvKaraDavStatus,
                provider = com.nightread.app.data.SyncProvider.KARADAV
            )
        }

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
            refreshAutoSyncStatuses()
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
        val periodItems = when (lang) {
            "en" -> listOf(1 to "1 day", 2 to "2 days", 3 to "3 days", 7 to "7 days")
            "de" -> listOf(1 to "1 Tag", 2 to "2 Tage", 3 to "3 Tage", 7 to "7 Tage")
            else -> listOf(1 to "1 дн.", 2 to "2 дн.", 3 to "3 дн.", 7 to "7 дн.")
        }
        val currentPeriodDays = SettingsManager.getAutoSyncIntervalDays(ctx)
        bindSegmentedChips(
            container = view.findViewById(R.id.chipGroupSyncPeriod),
            items = periodItems,
            selectedValue = currentPeriodDays
        ) { selectedDays ->
            if (SettingsManager.getAutoSyncIntervalDays(ctx) != selectedDays) {
                SettingsManager.setAutoSyncIntervalDays(ctx, selectedDays)
                if (SettingsManager.isAutoSyncEnabled(ctx)) {
                    com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                        context = ctx,
                        forceReplace = true,
                        targetProvider = com.nightread.app.data.SyncProvider.YANDEX_DISK,
                        resetFromUserChange = true
                    )
                    refreshAutoSyncStatuses()
                }
            }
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
                    refreshAutoSyncStatuses()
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
            refreshAutoSyncStatuses()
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

        val currentKaraDavDays = SettingsManager.getKaraDavAutoSyncIntervalDays(ctx)
        bindSegmentedChips(
            container = view.findViewById(R.id.chipGroupKaraDavSyncPeriod),
            items = periodItems,
            selectedValue = currentKaraDavDays
        ) { selectedDays ->
            if (SettingsManager.getKaraDavAutoSyncIntervalDays(ctx) != selectedDays) {
                SettingsManager.setKaraDavAutoSyncIntervalDays(ctx, selectedDays)
                if (SettingsManager.isKaraDavAutoSyncEnabled(ctx)) {
                    com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(
                        context = ctx,
                        forceReplace = true,
                        targetProvider = com.nightread.app.data.SyncProvider.KARADAV,
                        resetFromUserChange = true
                    )
                    refreshAutoSyncStatuses()
                }
            }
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
                    refreshAutoSyncStatuses()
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

        refreshAutoSyncStatuses()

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
            GlassDialogHelper.showDialog(
                context = ctx,
                title = getString(R.string.settings_clear_library_confirm_title),
                message = getString(R.string.settings_clear_library_confirm_msg),
                iconRes = R.drawable.ic_action_delete,
                iconTint = GlassDialogHelper.DANGER,
                positiveText = getString(R.string.settings_clear_library_confirm_ok),
                positiveDestructive = true,
                onPositive = {
                    viewModel.clearLibrary()
                    viewModel.cancelAllScanningTasks()
                    CustomToast.show(ctx, getString(R.string.settings_toast_library_cleared))
                },
                negativeText = getString(R.string.settings_clear_library_confirm_cancel)
            )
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
        val options = listOf(
            getString(R.string.settings_pick_bg_dialog_light),
            getString(R.string.settings_pick_bg_dialog_dark)
        )
        GlassDialogHelper.showItemsDialog(
            context = ctx,
            title = getString(R.string.settings_pick_bg_dialog_title),
            items = options,
            iconRes = R.drawable.ic_action_theme,
            onSelected = { which ->
                isSelectingForNightMode = (which == 1)
                CustomToast.show(ctx, "Рекомендуемый размер изображения: под разрешение экрана (например, 1080x1920)")
                pickBackgroundLauncher.launch("image/*")
            },
            negativeText = getString(android.R.string.cancel)
        )
    }

    override fun onResume() {
        super.onResume()
        val ctx = context ?: return
        val root = view ?: return
        updateProviderAutoSyncStatus(
            ctx = ctx,
            view = root.findViewById(R.id.tvYandexAutoSyncStatus),
            provider = com.nightread.app.data.SyncProvider.YANDEX_DISK
        )
        updateProviderAutoSyncStatus(
            ctx = ctx,
            view = root.findViewById(R.id.tvKaraDavAutoSyncStatus),
            provider = com.nightread.app.data.SyncProvider.KARADAV
        )
    }

    private fun updateProviderAutoSyncStatus(
        ctx: android.content.Context,
        view: TextView?,
        provider: com.nightread.app.data.SyncProvider
    ) {
        if (view == null) return
        val isEnabled = when (provider) {
            com.nightread.app.data.SyncProvider.YANDEX_DISK -> SettingsManager.isAutoSyncEnabled(ctx)
            com.nightread.app.data.SyncProvider.KARADAV -> SettingsManager.isKaraDavAutoSyncEnabled(ctx)
        }
        if (!isEnabled) {
            view.visibility = View.GONE
            return
        }
        val isConfigured = when (provider) {
            com.nightread.app.data.SyncProvider.YANDEX_DISK -> com.nightread.app.data.YandexDiskManager.isAuthorized(ctx)
            com.nightread.app.data.SyncProvider.KARADAV -> com.nightread.app.data.KaraDavManager.isConfigured(ctx)
        }
        if (!isConfigured) {
            view.text = when (provider) {
                com.nightread.app.data.SyncProvider.YANDEX_DISK -> "Не подключён Яндекс Диск"
                com.nightread.app.data.SyncProvider.KARADAV -> "Сервер KaraDAV не настроен"
            }
            view.setTextColor(android.graphics.Color.parseColor("#E5A855"))
            view.visibility = View.VISIBLE
            return
        }
        val lines = mutableListOf<String>()
        com.nightread.app.service.AutoSyncScheduler.formatNextSyncSummary(ctx, provider)?.let {
            lines.add("Следующий запуск: $it")
        }
        com.nightread.app.service.AutoSyncScheduler.formatLastSyncSummary(ctx, provider)?.let {
            lines.add(it)
        }
        if (lines.isEmpty()) {
            view.visibility = View.GONE
        } else {
            view.text = lines.joinToString(" • ")
            view.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.accent))
            view.visibility = View.VISIBLE
        }
    }
}
