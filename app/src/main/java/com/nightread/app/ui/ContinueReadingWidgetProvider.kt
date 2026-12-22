package com.nightread.app.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.RemoteViews
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.SafeProgressManager
import com.nightread.app.data.SyncSettingsManager
import android.util.Log
import com.nightread.app.util.AppScopes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

class ContinueReadingWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        AppScopes.io.launch {
            try {
                val views = buildRemoteViews(appContext)
                appWidgetIds.forEach { widgetId ->
                    appWidgetManager.updateAppWidget(widgetId, views)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "Failed to update widgets on broadcast", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ContinueReadingWidget"
        private const val REQUEST_CODE_WIDGET_CLICK = 4102

        fun updateAllWidgets(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val component = ComponentName(appContext, ContinueReadingWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return

            AppScopes.io.launch {
                try {
                    val views = buildRemoteViews(appContext)
                    ids.forEach { widgetId ->
                        manager.updateAppWidget(widgetId, views)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to refresh widgets", e)
                }
            }
        }

        private suspend fun buildRemoteViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_continue_reading)
            val lastSha1 = runCatching { SyncSettingsManager.getLastReadBookSha1(context) }.getOrNull()
                ?: runCatching { SafeProgressManager.getInstance(context).getLastOpenedBookId() }.getOrNull()

            val db = AppDatabase.getDatabase(context)
            val book = lastSha1?.takeIf { it.isNotBlank() }?.let {
                runCatching { db.bookDao().getBookBySha1(it) }.getOrNull()
            }

            if (book != null) {
                views.setTextViewText(R.id.widget_book_title, book.title.ifBlank { "Без названия" })
                views.setTextViewText(
                    R.id.widget_book_author,
                    book.author?.takeIf { it.isNotBlank() } ?: "Неизвестный автор"
                )

                val progressRecord = runCatching {
                    SafeProgressManager.getInstance(context).loadProgressRecord(book.sha1)
                }.getOrNull()
                val percent = when {
                    progressRecord != null && progressRecord.totalPages > 0 ->
                        (((progressRecord.pageIndex + 1).toFloat() / progressRecord.totalPages.toFloat()) * 100f)
                            .toInt().coerceIn(0, 100)
                    book.totalCharacters > 0 ->
                        ((book.currentProgressChar.toFloat() / book.totalCharacters.toFloat()) * 100f)
                            .toInt().coerceIn(0, 100)
                    else -> 0
                }
                views.setProgressBar(R.id.widget_progress_bar, 100, percent, false)
                views.setTextViewText(R.id.widget_progress_text, "$percent%")

                val coverBitmap = loadSmallCoverBitmap(book.coverPath)
                if (coverBitmap != null) {
                    views.setImageViewBitmap(R.id.widget_cover, coverBitmap)
                } else {
                    views.setImageViewResource(R.id.widget_cover, R.drawable.ic_nav_reading)
                }

                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_MAIN
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra("OPEN_BOOK_SHA1", book.sha1)
                }
                val pi = PendingIntent.getActivity(
                    context,
                    REQUEST_CODE_WIDGET_CLICK,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_root, pi)
            } else {
                views.setTextViewText(
                    R.id.widget_book_title,
                    context.getString(R.string.widget_continue_reading_empty_title)
                )
                views.setTextViewText(
                    R.id.widget_book_author,
                    context.getString(R.string.widget_continue_reading_empty_author)
                )
                views.setProgressBar(R.id.widget_progress_bar, 100, 0, false)
                views.setTextViewText(R.id.widget_progress_text, "0%")
                views.setImageViewResource(R.id.widget_cover, R.drawable.ic_nav_reading)

                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_MAIN
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                val pi = PendingIntent.getActivity(
                    context,
                    REQUEST_CODE_WIDGET_CLICK,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_root, pi)
            }

            return views
        }

        private fun loadSmallCoverBitmap(coverPath: String?): Bitmap? {
            if (coverPath.isNullOrBlank()) return null
            val file = File(coverPath)
            if (!file.exists() || !file.canRead()) return null
            return runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 240 || bounds.outHeight / sample > 340) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(file.absolutePath, opts)
            }.getOrNull()
        }
    }
}
