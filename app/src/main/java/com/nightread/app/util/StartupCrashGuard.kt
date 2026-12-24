package com.nightread.app.util

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.nightread.app.BuildConfig
import com.nightread.app.MainActivity
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dependency-free startup crash detector and recovery UI.
 * Deliberately avoids Room, Compose, Moshi, and custom themes so the user
 * can always see/copy the real crash stack trace and recover without reinstalling.
 */
object StartupCrashGuard {
    private const val PREFS_NAME = "crash_prefs"
    private const val KEY_LAST_CRASH = "last_crash"
    private const val KEY_LAST_CRASH_TIME = "last_crash_time"
    private const val KEY_LAST_LAUNCH_TIME = "last_launch_time"
    private const val KEY_STARTUP_CRASH_COUNT = "startup_crash_count"
    private const val KEY_SHOW_RECOVERY = "show_startup_recovery"

    private const val STARTUP_WINDOW_MS = 25_000L
    private const val HEALTHY_DELAY_MS = 8_000L

    private val handler = Handler(Looper.getMainLooper())
    private var healthyRunnable: Runnable? = null

    fun recordLaunch(context: Context) {
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putLong(KEY_LAST_LAUNCH_TIME, System.currentTimeMillis())
                .commit()
        }
    }

    fun recordCrash(context: Context, throwable: Throwable) {
        runCatching {
            val sw = StringWriter()
            val pw = PrintWriter(sw)
            throwable.printStackTrace(pw)
            val crashLog = sw.toString()

            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val launchMs = prefs.getLong(KEY_LAST_LAUNCH_TIME, 0L)
            val elapsedSinceLaunch = if (launchMs > 0L) now - launchMs else Long.MAX_VALUE
            val isStartupCrash = elapsedSinceLaunch in 0L..STARTUP_WINDOW_MS ||
                crashLog.contains("IllegalStateException: Migration didn't properly handle", ignoreCase = true) ||
                crashLog.contains("Room cannot verify the data integrity", ignoreCase = true) ||
                crashLog.contains("SQLite", ignoreCase = true)

            val prevCount = prefs.getInt(KEY_STARTUP_CRASH_COUNT, 0)
            val editor = prefs.edit()
                .putString(KEY_LAST_CRASH, crashLog.take(8000))
                .putLong(KEY_LAST_CRASH_TIME, now)
            if (isStartupCrash) {
                editor.putInt(KEY_STARTUP_CRASH_COUNT, prevCount + 1)
                editor.putBoolean(KEY_SHOW_RECOVERY, true)
            }
            editor.commit()
        }
    }

    fun shouldShowRecovery(context: Context): Boolean {
        return runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val flagged = prefs.getBoolean(KEY_SHOW_RECOVERY, false)
            val hasLog = !prefs.getString(KEY_LAST_CRASH, null).isNullOrBlank()
            flagged && hasLog
        }.getOrDefault(false)
    }

    fun scheduleHealthyCheck(context: Context) {
        val appCtx = context.applicationContext
        healthyRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            runCatching {
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit()
                    .putInt(KEY_STARTUP_CRASH_COUNT, 0)
                    .putBoolean(KEY_SHOW_RECOVERY, false)
                    .apply()
            }
        }
        healthyRunnable = r
        handler.postDelayed(r, HEALTHY_DELAY_MS)
    }

    fun clearRecoveryFlag(context: Context) {
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putInt(KEY_STARTUP_CRASH_COUNT, 0)
                .putBoolean(KEY_SHOW_RECOVERY, false)
                .commit()
        }
    }

    private fun buildFormattedReport(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawCrash = prefs.getString(KEY_LAST_CRASH, "Лог отсутствует").orEmpty()
        val crashTs = prefs.getLong(KEY_LAST_CRASH_TIME, 0L)
        val timeStr = if (crashTs > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(crashTs))
        } else {
            "unknown"
        }
        return buildString {
            append("NightRead v").append(BuildConfig.VERSION_NAME)
                .append(" (build ").append(BuildConfig.VERSION_CODE).append(")\n")
            append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                .append(" (Android ").append(Build.VERSION.RELEASE).append(", API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("Crash time: ").append(timeStr).append("\n\n")
            append(rawCrash)
        }
    }

    fun showRecoveryScreen(activity: Activity) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val reportText = buildFormattedReport(activity)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F1523"))
            setPadding(dp(18), dp(42), dp(18), dp(24))
        }

        val title = TextView(activity).apply {
            text = "Обнаружен сбой при запуске"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E5C07B"))
        }
        root.addView(title)

        val subtitle = TextView(activity).apply {
            text = "Чтобы не переустанавливать приложение, скопируйте лог ошибки и попробуйте безопасный запуск."
            textSize = 13.5f
            setTextColor(Color.parseColor("#C7D0E0"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(12)
            }
        }
        root.addView(subtitle)

        val logBoxScroll = ScrollView(activity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(Color.parseColor("#182033"))
                setStroke(dp(1), Color.parseColor("#35415C"))
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                bottomMargin = dp(14)
            }
        }
        val tvLog = TextView(activity).apply {
            text = reportText
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#F1D8D8"))
            setTextIsSelectable(true)
        }
        logBoxScroll.addView(tvLog)
        root.addView(logBoxScroll)

        fun makeButton(label: String, bgHex: String, textHex: String, onClick: () -> Unit): Button {
            return Button(activity).apply {
                text = label
                isAllCaps = false
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(textHex))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 12f * density
                    setColor(Color.parseColor(bgHex))
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(46)
                ).apply {
                    topMargin = dp(8)
                }
                setOnClickListener { onClick() }
            }
        }

        root.addView(makeButton("Скопировать лог ошибки", "#E5C07B", "#12141A") {
            runCatching {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("NightRead crash log", reportText))
                Toast.makeText(activity, "Лог скопирован в буфер обмена", Toast.LENGTH_SHORT).show()
            }
        })

        root.addView(makeButton("Открыть библиотеку (очистить кэш)", "#2B3854", "#F5F7FA") {
            clearCachesAndLastBook(activity.applicationContext)
            clearRecoveryFlag(activity.applicationContext)
            restartMain(activity, preventAutoOpen = true)
        })

        root.addView(makeButton("Повторить обычный запуск", "#232D42", "#C7D0E0") {
            clearRecoveryFlag(activity.applicationContext)
            restartMain(activity, preventAutoOpen = false)
        })

        root.addView(makeButton("Сбросить локальную базу данных", "#4A2328", "#FFB4B4") {
            AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Сбросить локальную базу?")
                .setMessage("Локальный список книг и заметок будет пересоздан. Файлы книг на телефоне и данные в Яндекс Диске / KaraDAV останутся нетронутыми.")
                .setPositiveButton("Сбросить") { _, _ ->
                    resetLocalDatabases(activity.applicationContext)
                    clearCachesAndLastBook(activity.applicationContext)
                    clearRecoveryFlag(activity.applicationContext)
                    restartMain(activity, preventAutoOpen = true)
                }
                .setNegativeButton("Отмена", null)
                .show()
        })

        activity.setContentView(root)
    }

    private fun clearCachesAndLastBook(context: Context) {
        runCatching {
            context.getSharedPreferences("sync_settings_prefs", Context.MODE_PRIVATE)
                .edit().remove("last_read_book_sha1").commit()
        }
        runCatching {
            context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
                .edit().remove("last_read_book_sha1").commit()
        }
        runCatching {
            context.getSharedPreferences("safe_reading_progress_prefs", Context.MODE_PRIVATE)
                .edit().remove("last_opened_book_id").commit()
        }
        runCatching {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".content") || file.name.startsWith("temp_")) {
                    deleteRecursively(file)
                }
            }
        }
    }

    private fun resetLocalDatabases(context: Context) {
        val dbNames = listOf("books.db", "bookmarks.db", "sync_progress.db")
        for (name in dbNames) {
            runCatching { context.deleteDatabase(name) }
            runCatching {
                val base = context.getDatabasePath(name)
                File(base.absolutePath).delete()
                File(base.absolutePath + "-wal").delete()
                File(base.absolutePath + "-shm").delete()
                File(base.absolutePath + "-journal").delete()
            }
        }
    }

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteRecursively(it) }
        }
        file.delete()
    }

    private fun restartMain(activity: Activity, preventAutoOpen: Boolean) {
        val intent = Intent(activity, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            if (preventAutoOpen) {
                putExtra("PREVENT_AUTO_OPEN", true)
            }
        }
        activity.startActivity(intent)
        activity.finish()
    }
}
