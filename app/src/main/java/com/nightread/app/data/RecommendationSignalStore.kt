package com.nightread.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

/**
 * Незаметное (без вопросов и диалогов) хранилище поведенческих сигналов:
 * - реальное время чтения по каждой книге (сессии из BookReaderActivity);
 * - сколько дней подряд/разных сессий книга провисела в топе рекомендаций без открытия.
 */
object RecommendationSignalStore {

    private const val PREFS_NAME = "recommendation_signals_prefs"
    private const val KEY_OPEN_EPOCH = "global_open_epoch"
    private const val KEY_LAST_EXPOSURE_STAMP_MS = "last_exposure_stamp_ms"
    private const val PREFIX_DUR_SEC = "dur_sec_"
    private const val PREFIX_EXP_FIRST_EPOCH = "exp_first_epoch_"
    private const val PREFIX_EXP_DAYS = "exp_days_"
    private const val PREFIX_EXP_LAST_DAY = "exp_last_day_"

    private val EXPOSURE_COOLDOWN_MS = TimeUnit.HOURS.toMillis(4)

    data class SignalSnapshot(
        val durationSecBySha1: Map<String, Int> = emptyMap(),
        val stalePenaltyBySha1: Map<String, Float> = emptyMap()
    ) {
        companion object {
            val EMPTY = SignalSnapshot()
        }
    }

    private val _signalVersion = MutableStateFlow(0)
    val signalVersion: StateFlow<Int> = _signalVersion.asStateFlow()

    fun recordBookReadingTime(context: Context, sha1: String, elapsedMs: Long) {
        if (sha1.isBlank() || elapsedMs < 5_000L) return
        val addedSec = (elapsedMs.coerceAtMost(TimeUnit.HOURS.toMillis(6)) / 1000L).toInt()
        if (addedSec <= 0) return

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = PREFIX_DUR_SEC + sha1
        val nextSec = (prefs.getInt(key, 0) + addedSec).coerceAtMost(2_000_000)
        prefs.edit().putInt(key, nextSec).apply()
        _signalVersion.value = _signalVersion.value + 1
    }

    fun recordBookOpened(context: Context, sha1: String) {
        if (sha1.isBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nextEpoch = prefs.getInt(KEY_OPEN_EPOCH, 0) + 1
        prefs.edit()
            .putInt(KEY_OPEN_EPOCH, nextEpoch)
            .remove(PREFIX_EXP_FIRST_EPOCH + sha1)
            .remove(PREFIX_EXP_DAYS + sha1)
            .remove(PREFIX_EXP_LAST_DAY + sha1)
            .apply()
        _signalVersion.value = _signalVersion.value + 1
    }

    /**
     * Фиксирует показ верхних рекомендаций (Library / Recommended), не чаще раза в 4 часа на новый день,
     * чтобы проигнорированные книги постепенно ротировались вниз без участия пользователя.
     */
    fun recordTopExposures(context: Context, topSha1s: List<String>, nowMs: Long = System.currentTimeMillis()) {
        if (topSha1s.isEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastStamp = prefs.getLong(KEY_LAST_EXPOSURE_STAMP_MS, 0L)
        if (nowMs - lastStamp < EXPOSURE_COOLDOWN_MS) return

        val dayBucket = (nowMs / TimeUnit.DAYS.toMillis(1)).toInt()
        val currentEpoch = prefs.getInt(KEY_OPEN_EPOCH, 0)
        val editor = prefs.edit().putLong(KEY_LAST_EXPOSURE_STAMP_MS, nowMs)
        var changed = false

        topSha1s.take(10).forEach { sha1 ->
            if (sha1.isNotBlank()) {
                val firstKey = PREFIX_EXP_FIRST_EPOCH + sha1
                if (!prefs.contains(firstKey)) {
                    editor.putInt(firstKey, currentEpoch)
                    changed = true
                }
                val lastDayKey = PREFIX_EXP_LAST_DAY + sha1
                val lastDay = prefs.getInt(lastDayKey, -1)
                if (lastDay != dayBucket) {
                    val daysKey = PREFIX_EXP_DAYS + sha1
                    val nextDays = (prefs.getInt(daysKey, 0) + 1).coerceAtMost(30)
                    editor.putInt(daysKey, nextDays)
                    editor.putInt(lastDayKey, dayBucket)
                    changed = true
                }
            }
        }
        editor.apply()
        if (changed) {
            _signalVersion.value = _signalVersion.value + 1
        }
    }

    fun getSnapshot(context: Context): SignalSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val all = prefs.all
        if (all.isEmpty()) return SignalSnapshot.EMPTY

        val currentEpoch = prefs.getInt(KEY_OPEN_EPOCH, 0)
        val durations = HashMap<String, Int>()
        val firstEpochs = HashMap<String, Int>()
        val expDays = HashMap<String, Int>()

        for ((key, value) in all) {
            val intVal = (value as? Number)?.toInt() ?: continue
            when {
                key.startsWith(PREFIX_DUR_SEC) -> {
                    val sha1 = key.removePrefix(PREFIX_DUR_SEC)
                    if (intVal > 0) durations[sha1] = intVal
                }
                key.startsWith(PREFIX_EXP_FIRST_EPOCH) -> {
                    firstEpochs[key.removePrefix(PREFIX_EXP_FIRST_EPOCH)] = intVal
                }
                key.startsWith(PREFIX_EXP_DAYS) -> {
                    expDays[key.removePrefix(PREFIX_EXP_DAYS)] = intVal
                }
            }
        }

        val stalePenalties = HashMap<String, Float>()
        for ((sha1, days) in expDays) {
            val firstEpoch = firstEpochs[sha1] ?: currentEpoch
            val otherOpens = (currentEpoch - firstEpoch).coerceAtLeast(0)
            // Штрафуем только если книга висела минимум 3 разных дня и пользователь открывал другие книги >= 3 раз
            if (days >= 3 && otherOpens >= 3) {
                val excess = (days - 2) + (otherOpens - 2) * 0.5f
                stalePenalties[sha1] = (0.85f + excess * 0.35f).coerceIn(0.85f, 2.8f)
            }
        }

        return SignalSnapshot(
            durationSecBySha1 = durations,
            stalePenaltyBySha1 = stalePenalties
        )
    }
}
