package com.nightread.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Maintains a per-book ring buffer of recent reading positions (up to 12 checkpoints)
 * plus unresolved cloud progress conflict candidates detected in background sync.
 */
object PositionHistoryManager {
    private const val PREFS_NAME = "position_history_prefs"
    private const val KEY_HISTORY_PREFIX = "history_"
    private const val KEY_CONFLICT_PREFIX = "pending_conflict_"
    private const val MAX_POINTS = 12
    private val lock = Any()

    data class PendingCloudConflict(
        val sha1: String,
        val backendName: String,
        val charOffset: Int,
        val page: Int,
        val progress: Int,
        val totalChars: Int,
        val lastReadTime: Long,
        val anchorSnippet: String,
        val deviceName: String,
        val history: List<ProgressHistoryPoint>
    )

    fun recordPoint(
        context: Context,
        sha1: String,
        charOffset: Int,
        page: Int,
        totalChars: Int,
        anchorSnippet: String = "",
        reason: String = "read",
        timestamp: Long = System.currentTimeMillis(),
        deviceName: String = SyncSettingsManager.getDeviceDisplayName()
    ) {
        if (sha1.isBlank() || (charOffset <= 0 && page <= 0)) return
        val progress = if (totalChars > 0 && charOffset > 0) {
            ((charOffset.toDouble() * 100.0) / totalChars.toDouble()).toInt().coerceIn(0, 100)
        } else 0
        val newPoint = ProgressHistoryPoint(
            charOffset = charOffset.coerceAtLeast(0),
            page = page.coerceAtLeast(0),
            progress = progress,
            totalChars = totalChars.coerceAtLeast(0),
            timestamp = if (timestamp > 0L) timestamp else System.currentTimeMillis(),
            anchorSnippet = anchorSnippet.take(80),
            deviceName = deviceName.take(48),
            reason = reason
        )
        synchronized(lock) {
            val current = readHistoryLocked(context, sha1).toMutableList()
            val newest = current.firstOrNull()
            if (newest != null) {
                val nearOffset = abs(newest.charOffset - newPoint.charOffset) < 350
                val nearTime = abs(newest.timestamp - newPoint.timestamp) < 120_000L
                val sameReason = newest.reason == newPoint.reason
                if (nearOffset && (nearTime || sameReason)) {
                    // Refresh newest point in-place instead of spamming ring buffer
                    current[0] = newPoint.copy(
                        anchorSnippet = newPoint.anchorSnippet.ifBlank { newest.anchorSnippet }
                    )
                    writeHistoryLocked(context, sha1, current)
                    return
                }
            }
            current.add(0, newPoint)
            val trimmed = deduplicateAndSort(current)
            writeHistoryLocked(context, sha1, trimmed)
        }
    }

    fun mergeWithCloudHistory(
        context: Context,
        sha1: String,
        cloudPoints: List<ProgressHistoryPoint>
    ): List<ProgressHistoryPoint> {
        if (sha1.isBlank()) return emptyList()
        synchronized(lock) {
            val current = readHistoryLocked(context, sha1)
            if (cloudPoints.isEmpty()) return current
            val combined = deduplicateAndSort(current + cloudPoints)
            writeHistoryLocked(context, sha1, combined)
            return combined
        }
    }

    fun getHistoryForBook(context: Context, sha1: String): List<ProgressHistoryPoint> {
        if (sha1.isBlank()) return emptyList()
        synchronized(lock) {
            return readHistoryLocked(context, sha1)
        }
    }

    fun savePendingCloudConflict(context: Context, sha1: String, backendName: String, payload: BookProgressPayload) {
        if (sha1.isBlank()) return
        synchronized(lock) {
            val obj = JSONObject().apply {
                put("sha1", sha1)
                put("backendName", backendName)
                put("charOffset", payload.charOffset)
                put("page", payload.page)
                put("progress", payload.progress)
                put("totalChars", payload.totalChars)
                put("lastReadTime", payload.lastReadTime)
                put("anchorSnippet", payload.anchorSnippet)
                put("deviceName", payload.deviceName)
                put("history", encodeHistoryArray(payload.history))
            }
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CONFLICT_PREFIX + sha1, obj.toString())
                .apply()
        }
    }

    fun getPendingCloudConflict(context: Context, sha1: String): PendingCloudConflict? {
        if (sha1.isBlank()) return null
        synchronized(lock) {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_CONFLICT_PREFIX + sha1, null)
                ?: return null
            return runCatching {
                val obj = JSONObject(raw)
                PendingCloudConflict(
                    sha1 = sha1,
                    backendName = obj.optString("backendName", "Облако"),
                    charOffset = obj.optInt("charOffset", 0),
                    page = obj.optInt("page", 0),
                    progress = obj.optInt("progress", 0),
                    totalChars = obj.optInt("totalChars", 0),
                    lastReadTime = obj.optLong("lastReadTime", 0L),
                    anchorSnippet = obj.optString("anchorSnippet", ""),
                    deviceName = obj.optString("deviceName", ""),
                    history = decodeHistoryArray(obj.optJSONArray("history"))
                )
            }.getOrNull()
        }
    }

    fun clearPendingCloudConflict(context: Context, sha1: String) {
        if (sha1.isBlank()) return
        synchronized(lock) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_CONFLICT_PREFIX + sha1)
                .apply()
        }
    }

    private fun deduplicateAndSort(points: List<ProgressHistoryPoint>): List<ProgressHistoryPoint> {
        val sorted = points
            .filter { it.charOffset > 0 || it.page > 0 }
            .sortedWith(compareByDescending<ProgressHistoryPoint> { it.timestamp }.thenByDescending { it.charOffset })
        val result = ArrayList<ProgressHistoryPoint>(MAX_POINTS)
        for (pt in sorted) {
            val dup = result.any { existing ->
                abs(existing.charOffset - pt.charOffset) < 180 &&
                    abs(existing.timestamp - pt.timestamp) < 60_000L
            }
            if (!dup) {
                result.add(pt)
                if (result.size >= MAX_POINTS) break
            }
        }
        return result
    }

    private fun readHistoryLocked(context: Context, sha1: String): List<ProgressHistoryPoint> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY_PREFIX + sha1, null)
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { decodeHistoryArray(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    private fun writeHistoryLocked(context: Context, sha1: String, points: List<ProgressHistoryPoint>) {
        val arr = encodeHistoryArray(points.take(MAX_POINTS))
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY_PREFIX + sha1, arr.toString())
            .apply()
    }

    private fun encodeHistoryArray(points: List<ProgressHistoryPoint>): JSONArray {
        val arr = JSONArray()
        for (pt in points) {
            arr.put(
                JSONObject().apply {
                    put("charOffset", pt.charOffset)
                    put("page", pt.page)
                    put("progress", pt.progress)
                    put("totalChars", pt.totalChars)
                    put("timestamp", pt.timestamp)
                    put("anchorSnippet", pt.anchorSnippet)
                    put("deviceName", pt.deviceName)
                    put("reason", pt.reason)
                }
            )
        }
        return arr
    }

    private fun decodeHistoryArray(arr: JSONArray?): List<ProgressHistoryPoint> {
        if (arr == null) return emptyList()
        val list = ArrayList<ProgressHistoryPoint>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            list.add(
                ProgressHistoryPoint(
                    charOffset = obj.optInt("charOffset", 0),
                    page = obj.optInt("page", 0),
                    progress = obj.optInt("progress", 0),
                    totalChars = obj.optInt("totalChars", 0),
                    timestamp = obj.optLong("timestamp", 0L),
                    anchorSnippet = obj.optString("anchorSnippet", ""),
                    deviceName = obj.optString("deviceName", ""),
                    reason = obj.optString("reason", "read")
                )
            )
        }
        return list.sortedByDescending { it.timestamp }
    }
}
