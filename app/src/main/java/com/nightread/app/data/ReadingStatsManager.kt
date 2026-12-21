package com.nightread.app.data

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DailyReadingEntry(
    val dayKey: String,
    val label: String,
    val minutes: Int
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
    private const val KEY_ACTIVE_DAYS = "active_reading_days"
    private const val KEY_DAY_SECONDS_PREFIX = "day_seconds_"
    private const val KEY_BEST_STREAK = "best_streak_days"
    private const val DEFAULT_GOAL_MINUTES = 30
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
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_DAILY_GOAL_MINUTES, minutes.coerceIn(5, 360)).apply()
    }

    fun recordReadingSession(context: Context, elapsedMs: Long) {
        if (elapsedMs < MIN_SESSION_MS) return
        val boundedSeconds = (elapsedMs.coerceAtMost(MAX_SINGLE_SESSION_MS) / 1000L).toInt()
        if (boundedSeconds <= 0) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val todayKey = dayKeyFor(Calendar.getInstance())
        val currentSeconds = prefs.getInt(KEY_DAY_SECONDS_PREFIX + todayKey, 0)
        val activeDays = prefs.getStringSet(KEY_ACTIVE_DAYS, emptySet())?.toMutableSet() ?: mutableSetOf()
        activeDays.add(todayKey)

        val currentStreak = computeCurrentStreak(activeDays)
        val bestStreak = maxOf(prefs.getInt(KEY_BEST_STREAK, 0), currentStreak)

        prefs.edit()
            .putInt(KEY_DAY_SECONDS_PREFIX + todayKey, currentSeconds + boundedSeconds)
            .putStringSet(KEY_ACTIVE_DAYS, activeDays)
            .putInt(KEY_BEST_STREAK, bestStreak)
            .apply()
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

        for (book in books) {
            val finished = BookReadingStatus.isFinished(book)
            val reading = BookReadingStatus.isReading(book)
            when {
                finished -> finishedCount++
                reading -> readingCount++
                else -> unreadCount++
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
            topAuthors = topAuthors,
            topSeries = topSeries,
            totalNotesCount = notesCount
        )
    }
}
