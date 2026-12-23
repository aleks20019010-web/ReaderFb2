package com.nightread.app.data

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DailyReadingEntry(
    val dayKey: String,
    val label: String,
    val minutes: Int,
    val fullDateLabel: String = "",
    val hasActivity: Boolean = minutes > 0
)

data class AuthorStatEntry(
    val name: String,
    val totalBooks: Int,
    val finishedBooks: Int
)

data class SeriesStatEntry(
    val name: String,
    val totalBooks: Int,
    val finishedBooks: Int
)

data class ReadingStatsSnapshot(
    val totalBooks: Int,
    val finishedBooks: Int,
    val readingBooks: Int,
    val unreadBooks: Int,
    val overallProgressPercent: Int,
    val todayMinutes: Int,
    val dailyGoalMinutes: Int,
    val currentStreakDays: Int,
    val bestStreakDays: Int,
    val last7Days: List<DailyReadingEntry>,
    val last30Days: List<DailyReadingEntry>,
    val finishedThisYear: Int,
    val yearlyGoalBooks: Int,
    val currentYear: Int,
    val topAuthors: List<AuthorStatEntry>,
    val topSeries: List<SeriesStatEntry>,
    val totalNotesCount: Int
)

/**
 * Tracks real reading session durations, daily streaks, and daily goal in SharedPreferences
 * and aggregates library progress stats directly from Room without schema migrations.
 */
object ReadingStatsManager {
    private const val PREFS_NAME = "reading_stats_prefs"
    private const val KEY_DAILY_GOAL_MINUTES = "daily_goal_minutes"
    private const val KEY_DAILY_GOAL_UPDATED_AT = "daily_goal_updated_at"
    private const val KEY_YEARLY_GOAL_BOOKS = "yearly_goal_books"
    private const val KEY_YEARLY_GOAL_UPDATED_AT = "yearly_goal_updated_at"
    private const val KEY_STATS_LAST_UPDATED_AT = "stats_last_updated_at"
    private const val KEY_ACTIVE_DAYS = "active_reading_days"
    private const val KEY_DAY_SECONDS_PREFIX = "day_seconds_"
    private const val KEY_BEST_STREAK = "best_streak_days"
    private const val DEFAULT_GOAL_MINUTES = 30
    private const val DEFAULT_YEARLY_GOAL_BOOKS = 12
    private const val MIN_SESSION_MS = 10_000L
    private const val MAX_SINGLE_SESSION_MS = 6 * 60 * 60 * 1000L

    private fun dayKeyFor(calendar: Calendar): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return sdf.format(calendar.time)
    }

    private fun dayShortLabelFor(calendar: Calendar): String {
        return when (calendar.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "Пн"
            Calendar.TUESDAY -> "Вт"
            Calendar.WEDNESDAY -> "Ср"
            Calendar.THURSDAY -> "Чт"
            Calendar.FRIDAY -> "Пт"
            Calendar.SATURDAY -> "Сб"
            Calendar.SUNDAY -> "Вс"
            else -> ""
        }
    }

    fun getDailyGoalMinutes(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_DAILY_GOAL_MINUTES, DEFAULT_GOAL_MINUTES).coerceIn(5, 360)
    }

    fun setDailyGoalMinutes(context: Context, minutes: Int) {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val clamped = minutes.coerceIn(5, 360)
        val now = System.currentTimeMillis()
        prefs.edit()
            .putInt(KEY_DAILY_GOAL_MINUTES, clamped)
            .putLong(KEY_DAILY_GOAL_UPDATED_AT, now)
            .putLong(KEY_STATS_LAST_UPDATED_AT, now)
            .apply()
        SyncOutboxManager.markReadingStatsDirty(appCtx, now)
        runCatching {
            com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appCtx, delaySeconds = 3L)
        }
    }

    fun getYearlyGoalBooks(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_YEARLY_GOAL_BOOKS, DEFAULT_YEARLY_GOAL_BOOKS).coerceIn(1, 365)
    }

    fun setYearlyGoalBooks(context: Context, books: Int) {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val clamped = books.coerceIn(1, 365)
        val now = System.currentTimeMillis()
        prefs.edit()
            .putInt(KEY_YEARLY_GOAL_BOOKS, clamped)
            .putLong(KEY_YEARLY_GOAL_UPDATED_AT, now)
            .putLong(KEY_STATS_LAST_UPDATED_AT, now)
            .apply()
        SyncOutboxManager.markReadingStatsDirty(appCtx, now)
        runCatching {
            com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appCtx, delaySeconds = 3L)
        }
    }

    fun getLastUpdatedAt(context: Context): Long {
        val prefs = (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_STATS_LAST_UPDATED_AT, 0L)
    }

    fun recordReadingSession(context: Context, elapsedMs: Long) {
        if (elapsedMs < MIN_SESSION_MS) return
        val boundedSeconds = (elapsedMs.coerceAtMost(MAX_SINGLE_SESSION_MS) / 1000L).toInt()
        if (boundedSeconds <= 0) return

        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val todayKey = dayKeyFor(Calendar.getInstance())
        val currentSeconds = prefs.getInt(KEY_DAY_SECONDS_PREFIX + todayKey, 0)
        val activeDays = prefs.getStringSet(KEY_ACTIVE_DAYS, emptySet())?.toMutableSet() ?: mutableSetOf()
        activeDays.add(todayKey)

        val currentStreak = computeCurrentStreak(activeDays)
        val bestStreak = maxOf(prefs.getInt(KEY_BEST_STREAK, 0), currentStreak)
        val now = System.currentTimeMillis()

        prefs.edit()
            .putInt(KEY_DAY_SECONDS_PREFIX + todayKey, currentSeconds + boundedSeconds)
            .putStringSet(KEY_ACTIVE_DAYS, activeDays)
            .putInt(KEY_BEST_STREAK, bestStreak)
            .putLong(KEY_STATS_LAST_UPDATED_AT, now)
            .apply()
        SyncOutboxManager.markReadingStatsDirty(appCtx, now)
    }

    fun exportSyncPayload(context: Context): SyncReadingStatsPayload {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val daySeconds = LinkedHashMap<String, Int>()
        for ((key, value) in prefs.all) {
            if (key.startsWith(KEY_DAY_SECONDS_PREFIX) && value is Int && value > 0) {
                val day = key.removePrefix(KEY_DAY_SECONDS_PREFIX)
                if (day.isNotBlank()) daySeconds[day] = value
            }
        }
        val activeDays = prefs.getStringSet(KEY_ACTIVE_DAYS, emptySet())
            ?.filter { it.isNotBlank() }
            ?.sorted()
            ?: emptyList()
        val bestStreak = maxOf(prefs.getInt(KEY_BEST_STREAK, 0), computeCurrentStreak(activeDays.toSet()))
        val lastUpdated = prefs.getLong(KEY_STATS_LAST_UPDATED_AT, 0L)
            .takeIf { it > 0L }
            ?: if (daySeconds.isNotEmpty() || activeDays.isNotEmpty()) System.currentTimeMillis() else 0L
        return SyncReadingStatsPayload(
            version = 1,
            lastUpdated = lastUpdated,
            dailyGoalMinutes = getDailyGoalMinutes(appCtx),
            dailyGoalUpdatedAt = prefs.getLong(KEY_DAILY_GOAL_UPDATED_AT, 0L),
            yearlyGoalBooks = getYearlyGoalBooks(appCtx),
            yearlyGoalUpdatedAt = prefs.getLong(KEY_YEARLY_GOAL_UPDATED_AT, 0L),
            bestStreakDays = bestStreak,
            activeDays = activeDays,
            daySeconds = daySeconds
        )
    }

    /**
     * Monotonically merges reading stats:
     * - per-day reading seconds: max(local, remote)
     * - active days: union
     * - best streak: max
     * - daily & yearly goals: LWW by per-goal update timestamps
     * Returns Pair(localChanged, remoteNeedsUpload).
     */
    fun mergeRemotePayload(
        context: Context,
        remote: SyncReadingStatsPayload
    ): Pair<Boolean, Boolean> {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val localDaySeconds = LinkedHashMap<String, Int>()
        for ((key, value) in prefs.all) {
            if (key.startsWith(KEY_DAY_SECONDS_PREFIX) && value is Int && value > 0) {
                val day = key.removePrefix(KEY_DAY_SECONDS_PREFIX)
                if (day.isNotBlank()) localDaySeconds[day] = value
            }
        }
        val localActiveDays = prefs.getStringSet(KEY_ACTIVE_DAYS, emptySet())
            ?.filter { it.isNotBlank() }
            ?.toMutableSet()
            ?: mutableSetOf()
        val localBestStreak = prefs.getInt(KEY_BEST_STREAK, 0)
        val localDailyGoal = getDailyGoalMinutes(appCtx)
        val localDailyGoalTs = prefs.getLong(KEY_DAILY_GOAL_UPDATED_AT, 0L)
        val localYearlyGoal = getYearlyGoalBooks(appCtx)
        val localYearlyGoalTs = prefs.getLong(KEY_YEARLY_GOAL_UPDATED_AT, 0L)

        var localChanged = false
        var remoteNeedsUpload = false

        val editor = prefs.edit()
        val allDays = LinkedHashSet<String>(localDaySeconds.keys.size + remote.daySeconds.size).apply {
            addAll(localDaySeconds.keys)
            addAll(remote.daySeconds.keys)
        }
        for (day in allDays) {
            if (day.isBlank()) continue
            val localSec = localDaySeconds[day] ?: 0
            val remoteSec = (remote.daySeconds[day] ?: 0).coerceAtLeast(0)
            if (remoteSec > localSec) {
                editor.putInt(KEY_DAY_SECONDS_PREFIX + day, remoteSec)
                localChanged = true
            } else if (localSec > remoteSec) {
                remoteNeedsUpload = true
            }
        }

        val mergedActiveDays = LinkedHashSet<String>(localActiveDays)
        for (d in remote.activeDays) {
            if (d.isNotBlank() && mergedActiveDays.add(d)) {
                localChanged = true
            }
        }
        for (d in localActiveDays) {
            if (d.isNotBlank() && d !in remote.activeDays) {
                remoteNeedsUpload = true
                break
            }
        }

        val mergedStreak = maxOf(localBestStreak, remote.bestStreakDays, computeCurrentStreak(mergedActiveDays))
        if (mergedStreak > localBestStreak) {
            editor.putInt(KEY_BEST_STREAK, mergedStreak)
            localChanged = true
        }
        if (mergedStreak > remote.bestStreakDays) {
            remoteNeedsUpload = true
        }

        if (remote.dailyGoalUpdatedAt > localDailyGoalTs) {
            val clamped = remote.dailyGoalMinutes.coerceIn(5, 360)
            if (clamped != localDailyGoal || remote.dailyGoalUpdatedAt != localDailyGoalTs) {
                editor.putInt(KEY_DAILY_GOAL_MINUTES, clamped)
                editor.putLong(KEY_DAILY_GOAL_UPDATED_AT, remote.dailyGoalUpdatedAt)
                localChanged = true
            }
        } else if (localDailyGoalTs > remote.dailyGoalUpdatedAt ||
            (localDailyGoal != remote.dailyGoalMinutes.coerceIn(5, 360) && localDailyGoalTs > 0L)
        ) {
            remoteNeedsUpload = true
        }

        if (remote.yearlyGoalUpdatedAt > localYearlyGoalTs) {
            val clamped = remote.yearlyGoalBooks.coerceIn(1, 365)
            if (clamped != localYearlyGoal || remote.yearlyGoalUpdatedAt != localYearlyGoalTs) {
                editor.putInt(KEY_YEARLY_GOAL_BOOKS, clamped)
                editor.putLong(KEY_YEARLY_GOAL_UPDATED_AT, remote.yearlyGoalUpdatedAt)
                localChanged = true
            }
        } else if (localYearlyGoalTs > remote.yearlyGoalUpdatedAt ||
            (localYearlyGoal != remote.yearlyGoalBooks.coerceIn(1, 365) && localYearlyGoalTs > 0L)
        ) {
            remoteNeedsUpload = true
        }

        if (localChanged) {
            val mergedTs = maxOf(
                prefs.getLong(KEY_STATS_LAST_UPDATED_AT, 0L),
                remote.lastUpdated,
                System.currentTimeMillis()
            )
            editor.putStringSet(KEY_ACTIVE_DAYS, mergedActiveDays)
            editor.putLong(KEY_STATS_LAST_UPDATED_AT, mergedTs)
            editor.apply()
        }
        return localChanged to remoteNeedsUpload
    }

    private fun computeCurrentStreak(activeDays: Set<String>): Int {
        if (activeDays.isEmpty()) return 0
        val cal = Calendar.getInstance()
        var todayKey = dayKeyFor(cal)
        if (!activeDays.contains(todayKey)) {
            // Allow streak to continue if user read yesterday and hasn't read today yet
            cal.add(Calendar.DAY_OF_YEAR, -1)
            todayKey = dayKeyFor(cal)
            if (!activeDays.contains(todayKey)) {
                return 0
            }
        }
        var streak = 0
        while (activeDays.contains(dayKeyFor(cal))) {
            streak++
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return streak
    }

    suspend fun loadSnapshot(context: Context): ReadingStatsSnapshot {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val db = AppDatabase.getDatabase(context)
        val books = db.bookDao().getAllBooksSync()
        val notesCount = runCatching { db.noteDao().getAllNotesSync().size }.getOrDefault(0)

        var finishedCount = 0
        var readingCount = 0
        var unreadCount = 0
        var totalPctSum = 0f

        val authorMap = mutableMapOf<String, Pair<Int, Int>>() // total, finished
        val seriesMap = mutableMapOf<String, Pair<Int, Int>>() // total, finished

        val activeDays = prefs.getStringSet(KEY_ACTIVE_DAYS, emptySet())?.toMutableSet() ?: mutableSetOf()
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val currentYear = Calendar.getInstance().get(Calendar.YEAR)
        val yearCal = Calendar.getInstance()
        var finishedThisYear = 0

        for (book in books) {
            val finished = BookReadingStatus.isFinished(book)
            val reading = BookReadingStatus.isReading(book)
            when {
                finished -> finishedCount++
                reading -> readingCount++
                else -> unreadCount++
            }
            if (finished && book.lastReadTime > 0L) {
                yearCal.timeInMillis = book.lastReadTime
                if (yearCal.get(Calendar.YEAR) == currentYear) {
                    finishedThisYear++
                }
            }
            totalPctSum += if (finished) 100f else BookReadingStatus.progressPercentFloat(book)

            // Seed known historical reading days from book.lastReadTime if user has opened books previously
            if (book.lastReadTime > 0L && BookReadingStatus.hasStartedReading(book)) {
                activeDays.add(sdf.format(Date(book.lastReadTime)))
            }

            val authorName = book.author?.trim().orEmpty()
            if (authorName.isNotEmpty() && !BookDeduplicator.isUnknownAuthor(authorName)) {
                val prev = authorMap[authorName] ?: (0 to 0)
                authorMap[authorName] = (prev.first + 1) to (prev.second + if (finished) 1 else 0)
            }

            val seriesName = book.series?.trim().orEmpty()
            if (seriesName.isNotEmpty()) {
                val prev = seriesMap[seriesName] ?: (0 to 0)
                seriesMap[seriesName] = (prev.first + 1) to (prev.second + if (finished) 1 else 0)
            }
        }

        val overallPercent = if (books.isEmpty()) 0 else (totalPctSum / books.size).toInt().coerceIn(0, 100)
        val currentStreak = computeCurrentStreak(activeDays)
        val bestStreak = maxOf(prefs.getInt(KEY_BEST_STREAK, 0), currentStreak)

        val cal = Calendar.getInstance()
        val todayKey = dayKeyFor(cal)
        val todayMinutes = (prefs.getInt(KEY_DAY_SECONDS_PREFIX + todayKey, 0) / 60)

        val last7Days = mutableListOf<DailyReadingEntry>()
        for (i in 6 downTo 0) {
            val dayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -i) }
            val key = dayKeyFor(dayCal)
            val mins = prefs.getInt(KEY_DAY_SECONDS_PREFIX + key, 0) / 60
            last7Days.add(
                DailyReadingEntry(
                    dayKey = key,
                    label = dayShortLabelFor(dayCal),
                    minutes = mins
                )
            )
        }

        val fullDateFormat = SimpleDateFormat("d MMMM", Locale("ru"))
        val last30Days = mutableListOf<DailyReadingEntry>()
        for (i in 29 downTo 0) {
            val dayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -i) }
            val key = dayKeyFor(dayCal)
            val mins = prefs.getInt(KEY_DAY_SECONDS_PREFIX + key, 0) / 60
            val active = mins > 0 || activeDays.contains(key)
            last30Days.add(
                DailyReadingEntry(
                    dayKey = key,
                    label = dayCal.get(Calendar.DAY_OF_MONTH).toString(),
                    minutes = mins,
                    fullDateLabel = fullDateFormat.format(dayCal.time),
                    hasActivity = active
                )
            )
        }

        val topAuthors = authorMap.entries
            .sortedWith(compareByDescending<Map.Entry<String, Pair<Int, Int>>> { it.value.second }.thenByDescending { it.value.first })
            .take(5)
            .map { AuthorStatEntry(it.key, it.value.first, it.value.second) }

        val topSeries = seriesMap.entries
            .sortedWith(compareByDescending<Map.Entry<String, Pair<Int, Int>>> { it.value.second }.thenByDescending { it.value.first })
            .take(5)
            .map { SeriesStatEntry(it.key, it.value.first, it.value.second) }

        return ReadingStatsSnapshot(
            totalBooks = books.size,
            finishedBooks = finishedCount,
            readingBooks = readingCount,
            unreadBooks = unreadCount,
            overallProgressPercent = overallPercent,
            todayMinutes = todayMinutes,
            dailyGoalMinutes = getDailyGoalMinutes(context),
            currentStreakDays = currentStreak,
            bestStreakDays = bestStreak,
            last7Days = last7Days,
            last30Days = last30Days,
            finishedThisYear = finishedThisYear,
            yearlyGoalBooks = getYearlyGoalBooks(context),
            currentYear = currentYear,
            topAuthors = topAuthors,
            topSeries = topSeries,
            totalNotesCount = notesCount
        )
    }
}
