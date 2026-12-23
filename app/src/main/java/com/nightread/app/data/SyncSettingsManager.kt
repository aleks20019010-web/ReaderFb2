package com.nightread.app.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class AutoSyncStatus(val id: String) {
    IDLE("idle"),
    PENDING("pending"),
    SYNCING("syncing"),
    SUCCESS("success"),
    DEFERRED("deferred"),
    DISABLED("disabled");

    companion object {
        fun fromId(raw: String?): AutoSyncStatus =
            values().firstOrNull { it.id == raw } ?: IDLE
    }
}

data class AutoSyncStatusEvent(
    val status: AutoSyncStatus,
    val timestampMs: Long
)

object SyncSettingsManager {
    private const val PREFS_NAME = "sync_settings_prefs"
    private const val KEY_DOWNLOAD_FOLDER_URI = "download_folder_uri"
    private const val KEY_IS_SYNCING = "is_syncing"
    private const val KEY_WAS_INTERRUPTED = "was_interrupted"
    private const val KEY_SELECTED_PROVIDER = "selected_sync_provider"
    private const val KEY_PROGRESS_AND_NOTES_ONLY = "sync_progress_and_notes_only"
    private const val KEY_AUTO_PROGRESS_PUSH = "auto_progress_push_on_background"
    private const val KEY_SYNC_PROFILE_AND_TTS = "sync_profile_and_tts"
    private const val KEY_SYNC_READING_STATS = "sync_reading_stats"
    private const val KEY_DEVICE_ID = "sync_device_id"
    private const val KEY_LEGACY_META_MIGRATED_PREFIX = "legacy_meta_migrated_"
    private const val KEY_DISMISSED_CONFLICT_PREFIX = "dismissed_conflict_"
    private const val KEY_LAST_READ_BOOK_SHA1 = "last_read_book_sha1"
    private const val KEY_LAST_PUSHED_OFFSET_PREFIX = "last_pushed_offset_"
    private const val KEY_LAST_PUSHED_TS_PREFIX = "last_pushed_ts_"
    private const val KEY_AUTO_SYNC_STATUS = "auto_sync_last_status"
    private const val KEY_AUTO_SYNC_STATUS_TS = "auto_sync_last_status_ts"

    private val _autoSyncStatusFlow = MutableStateFlow(AutoSyncStatusEvent(AutoSyncStatus.IDLE, 0L))
    val autoSyncStatusFlow: StateFlow<AutoSyncStatusEvent> = _autoSyncStatusFlow.asStateFlow()

    fun getAutoSyncStatusEvent(context: Context): AutoSyncStatusEvent {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val status = if (!isAutoProgressPushEnabled(context)) {
            AutoSyncStatus.DISABLED
        } else {
            AutoSyncStatus.fromId(prefs.getString(KEY_AUTO_SYNC_STATUS, AutoSyncStatus.IDLE.id))
        }
        val ts = prefs.getLong(KEY_AUTO_SYNC_STATUS_TS, 0L)
        val event = AutoSyncStatusEvent(status, ts)
        _autoSyncStatusFlow.value = event
        return event
    }

    fun setAutoSyncStatus(context: Context, status: AutoSyncStatus, timestampMs: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_AUTO_SYNC_STATUS, status.id)
            .putLong(KEY_AUTO_SYNC_STATUS_TS, timestampMs)
            .apply()
        _autoSyncStatusFlow.value = AutoSyncStatusEvent(status, timestampMs)
    }

    fun isSyncProgressAndNotesOnly(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_PROGRESS_AND_NOTES_ONLY, true)
    }

    fun setSyncProgressAndNotesOnly(context: Context, progressAndNotesOnly: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_PROGRESS_AND_NOTES_ONLY, progressAndNotesOnly).apply()
    }

    fun isAutoProgressPushEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTO_PROGRESS_PUSH, true)
    }

    fun setAutoProgressPushEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTO_PROGRESS_PUSH, enabled).apply()
        setAutoSyncStatus(context, if (enabled) AutoSyncStatus.IDLE else AutoSyncStatus.DISABLED)
    }

    fun isSyncProfileAndTtsEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_SYNC_PROFILE_AND_TTS, true)
    }

    fun setSyncProfileAndTtsEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_SYNC_PROFILE_AND_TTS, enabled).apply()
    }

    fun isSyncReadingStatsEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_SYNC_READING_STATS, true)
    }

    fun setSyncReadingStatsEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_SYNC_READING_STATS, enabled).apply()
    }

    fun getDeviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val created = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun getDeviceDisplayName(): String {
        val manufacturer = android.os.Build.MANUFACTURER.orEmpty().trim()
        val model = android.os.Build.MODEL.orEmpty().trim()
        return when {
            model.isEmpty() && manufacturer.isEmpty() -> "Android"
            model.startsWith(manufacturer, ignoreCase = true) -> model.replaceFirstChar { it.uppercase() }
            manufacturer.isEmpty() -> model
            else -> "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
        }.take(48)
    }

    fun isLegacyMetaMigrated(context: Context, provider: SyncProvider, syncFolder: String): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = KEY_LEGACY_META_MIGRATED_PREFIX + "${provider.id}_${syncFolder.lowercase().hashCode()}"
        return prefs.getBoolean(key, false)
    }

    fun markLegacyMetaMigrated(context: Context, provider: SyncProvider, syncFolder: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = KEY_LEGACY_META_MIGRATED_PREFIX + "${provider.id}_${syncFolder.lowercase().hashCode()}"
        prefs.edit().putBoolean(key, true).apply()
    }

    fun recordDismissedCloudConflict(context: Context, sha1: String, cloudTimestamp: Long, cloudOffset: Int) {
        if (sha1.isBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_DISMISSED_CONFLICT_PREFIX + sha1, "$cloudTimestamp|$cloudOffset")
            .apply()
    }

    fun isCloudConflictDismissed(context: Context, sha1: String, cloudTimestamp: Long, cloudOffset: Int): Boolean {
        if (sha1.isBlank()) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_DISMISSED_CONFLICT_PREFIX + sha1, null) ?: return false
        return raw == "$cloudTimestamp|$cloudOffset"
    }

    fun recordLastReadBook(context: Context, sha1: String) {
        if (sha1.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_READ_BOOK_SHA1, sha1).apply()
    }

    fun getLastReadBookSha1(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LAST_READ_BOOK_SHA1, null)?.takeIf { it.isNotBlank() }
    }

    fun getLastPushedOffset(context: Context, sha1: String): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_LAST_PUSHED_OFFSET_PREFIX + sha1, -1)
    }

    fun getLastPushedTimestamp(context: Context, sha1: String): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_LAST_PUSHED_TS_PREFIX + sha1, 0L)
    }

    fun markProgressPushed(context: Context, sha1: String, charOffset: Int, timestamp: Long) {
        if (sha1.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val effectiveTs = if (timestamp > 0L) timestamp else System.currentTimeMillis()
        prefs.edit()
            .putInt(KEY_LAST_PUSHED_OFFSET_PREFIX + sha1, charOffset.coerceAtLeast(0))
            .putLong(KEY_LAST_PUSHED_TS_PREFIX + sha1, effectiveTs)
            .apply()
    }

    fun hasUnsyncedProgress(
        context: Context,
        sha1: String,
        currentOffset: Int,
        currentTimestamp: Long
    ): Boolean {
        if (sha1.isBlank() || currentOffset <= 0) return false
        val lastOffset = getLastPushedOffset(context, sha1)
        val lastTs = getLastPushedTimestamp(context, sha1)
        return currentOffset != lastOffset || (currentTimestamp > 0L && currentTimestamp > lastTs)
    }

    fun getSelectedProvider(context: Context): SyncProvider {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SELECTED_PROVIDER, SyncProvider.YANDEX_DISK.id)
        return SyncProvider.fromId(raw)
    }

    fun setSelectedProvider(context: Context, provider: SyncProvider) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_PROVIDER, provider.id).apply()
    }

    /**
     * Возвращает true, если синхронизация запущена
     */
    fun isSyncing(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_IS_SYNCING, false)
    }

    /**
     * Устанавливает флаг запущенной синхронизации
     */
    fun setSyncing(context: Context, syncing: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_IS_SYNCING, syncing).apply()
    }

    /**
     * Возвращает true, если предыдущая синхронизация была прервана из-за падения или завершения процесса
     */
    fun wasInterrupted(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_WAS_INTERRUPTED, false)
    }

    /**
     * Устанавливает флаг прерванной синхронизации
     */
    fun setInterruptedFlag(context: Context, interrupted: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_WAS_INTERRUPTED, interrupted).apply()
    }

    /**
     * Возвращает URI выбранной локальной папки в виде строки
     */
    fun getDownloadFolderUri(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_DOWNLOAD_FOLDER_URI, null)
    }

    /**
     * Сохраняет URI выбранной локальной папки
     */
    fun setDownloadFolderUri(context: Context, uriString: String?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_DOWNLOAD_FOLDER_URI, uriString).apply()
    }

    /**
     * Возвращает понятное пользователю название папки для отображения в UI
     */
    fun getDownloadFolderDisplayName(context: Context): String {
        val uriStr = getDownloadFolderUri(context) ?: return "По умолчанию (/Books)"
        return try {
            val uri = Uri.parse(uriStr)
            val docFile = DocumentFile.fromTreeUri(context, uri)
            if (docFile != null && docFile.exists()) {
                docFile.name ?: "Выбранная папка"
            } else {
                "Папка недоступна"
            }
        } catch (e: Exception) {
            "По умолчанию (/Books)"
        }
    }

    /**
     * Проверяет, доступна ли выбранная папка
     */
    fun isFolderAccessible(context: Context): Boolean {
        val uriStr = getDownloadFolderUri(context) ?: return true // По умолчанию всегда доступно
        return try {
            val uri = Uri.parse(uriStr)
            val docFile = DocumentFile.fromTreeUri(context, uri)
            docFile != null && docFile.exists() && docFile.canWrite()
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Преобразует дерево URI SAF в физический путь, если это возможно.
     * Это необходимо, так как библиотека и читалка работают со стандартными файлами (File).
     */
    fun resolveUriToPath(context: Context, uri: Uri): String? {
        try {
            val documentId = DocumentsContract.getTreeDocumentId(uri)
            if (documentId != null) {
                val parts = documentId.split(":")
                if (parts.size >= 2 && parts[0].equals("primary", ignoreCase = true)) {
                    val relativePath = parts[1]
                    val externalStorageDir = Environment.getExternalStorageDirectory()
                    val physicalFile = File(externalStorageDir, relativePath)
                    return physicalFile.absolutePath
                }
            }
        } catch (e: Exception) {
            Log.e("SyncSettingsManager", "Error resolving Uri to physical path: ${e.message}", e)
        }
        return null
    }
}
