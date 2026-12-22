package com.nightread.app.util

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.SyncSettingsManager
import com.nightread.app.ui.ContinueReadingWidgetProvider
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

object LauncherShortcutHelper {

    private const val TAG = "LauncherShortcutHelper"
    private const val SHORTCUT_ID_CONTINUE = "continue_reading"

    fun refresh(context: Context) {
        val appContext = context.applicationContext
        ContinueReadingWidgetProvider.updateAllWidgets(appContext)
        updateDynamicShortcut(appContext)
    }

    private fun updateDynamicShortcut(context: Context) {
        AppScopes.io.launch {
            try {
                val sha1 = SyncSettingsManager.getLastReadBookSha1(context)
                if (sha1.isNullOrBlank()) {
                    ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(SHORTCUT_ID_CONTINUE))
                    return@launch
                }
                val book = AppDatabase.getDatabase(context).bookDao().getBookBySha1(sha1) ?: run {
                    ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(SHORTCUT_ID_CONTINUE))
                    return@launch
                }

                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra("OPEN_BOOK_SHA1", book.sha1)
                }

                val shortLabel = context.getString(R.string.shortcut_continue_reading_short)
                val longLabel = book.title.ifBlank { shortLabel }.take(40)

                val shortcut = ShortcutInfoCompat.Builder(context, SHORTCUT_ID_CONTINUE)
                    .setShortLabel(shortLabel)
                    .setLongLabel(longLabel)
                    .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                    .setIntent(launchIntent)
                    .build()

                ShortcutManagerCompat.setDynamicShortcuts(context, listOf(shortcut))
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "Failed to update dynamic shortcut", e)
            }
        }
    }
}
