package com.nightread.app.ui

import android.content.Context
import android.content.Intent
import android.text.InputType
import android.widget.LinearLayout
import android.widget.TextView
import com.nightread.app.R
import com.nightread.app.data.CloudProgressSyncHelper
import com.nightread.app.data.NoteColorHelper
import com.nightread.app.data.NoteEntity
import com.nightread.app.data.NoteManager
import com.nightread.app.data.SyncBackendFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object NoteActionDialogs {

    fun showEditNoteDialog(
        context: Context,
        scope: CoroutineScope,
        note: NoteEntity,
        onUpdated: () -> Unit = {}
    ) {
        val density = context.resources.displayMetrics.density
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val quote = note.selectedText.trim()
        if (quote.isNotEmpty()) {
            val tvQuote = TextView(context).apply {
                text = "«$quote»"
                setTextColor(GlassDialogHelper.GOLD)
                textSize = 13f
                maxLines = 3
                setPadding(0, 0, 0, (10 * density).toInt())
            }
            container.addView(tvQuote)
        }

        var selectedColor = NoteColorHelper.normalizeColor(note.color)
        val colorLabel = TextView(context).apply {
            text = "Цвет метки"
            setTextColor(GlassDialogHelper.TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, 0, 0, (4 * density).toInt())
        }
        container.addView(colorLabel)

        val colorRow = NoteColorHelper.buildColorPickerRow(
            context = context,
            initialColor = selectedColor,
            swatchSizeDp = 26
        ) { chosen ->
            selectedColor = chosen
        }.apply {
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        container.addView(colorRow)

        val input = GlassDialogHelper.makeInput(
            context = context,
            initialText = note.noteText,
            hint = "Текст заметки",
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            singleLine = false,
            minLines = 3,
            maxLines = 6
        )
        container.addView(input)

        GlassDialogHelper.showDialog(
            context = context,
            title = "Редактировать заметку",
            iconRes = R.drawable.ic_note,
            contentView = container,
            positiveText = "Сохранить",
            positiveAutoDismiss = false,
            onPositive = { dlg ->
                val updatedText = input.text.toString().trim()
                if (updatedText.isEmpty()) {
                    CustomToast.show(context, "Заметка не может быть пустой")
                    return@showDialog
                }
                scope.launch(Dispatchers.IO) {
                    NoteManager(context).updateNote(note.id, updatedText, selectedColor)
                    syncNotesSilently(context, note.bookId)
                    withContext(Dispatchers.Main) {
                        CustomToast.show(context, "Заметка обновлена")
                        onUpdated()
                    }
                }
                dlg.dismiss()
            },
            negativeText = "Отмена"
        )
    }

    fun confirmAndDeleteNote(
        context: Context,
        scope: CoroutineScope,
        note: NoteEntity,
        onCancelled: () -> Unit = {},
        onDeleted: () -> Unit = {}
    ) {
        val quotePreview = note.selectedText.trim().take(60)
        val message = if (quotePreview.isNotEmpty()) {
            "Удалить заметку к фрагменту «$quotePreview»?"
        } else {
            "Вы действительно хотите удалить эту заметку?"
        }

        GlassDialogHelper.showDialog(
            context = context,
            title = "Удалить заметку?",
            message = message,
            iconRes = R.drawable.ic_action_delete,
            iconTint = GlassDialogHelper.DANGER,
            positiveText = "Удалить",
            positiveDestructive = true,
            onPositive = {
                scope.launch(Dispatchers.IO) {
                    NoteManager(context).deleteNote(note.id)
                    syncNotesSilently(context, note.bookId)
                    withContext(Dispatchers.Main) {
                        CustomToast.show(context, "Заметка удалена")
                        onDeleted()
                    }
                }
            },
            negativeText = "Отмена",
            onNegative = { onCancelled() },
            onCancel = { onCancelled() }
        )
    }

    fun shareNote(context: Context, note: NoteEntity) {
        val quote = note.selectedText.trim()
        val body = note.noteText.trim()
        val shareText = buildString {
            append("Заметка из книги \"${note.bookTitle}\"")
            if (quote.isNotEmpty()) {
                append("\n\n«$quote»")
            }
            if (body.isNotEmpty()) {
                append("\n\n$body")
            }
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Заметка из книги")
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        context.startActivity(Intent.createChooser(intent, "Поделиться заметкой"))
    }

    private suspend fun syncNotesSilently(context: Context, targetBookSha1: String? = null) {
        val appCtx = context.applicationContext
        val backends = runCatching { SyncBackendFactory.getConfiguredBackends(appCtx) }.getOrDefault(emptyList())
        for (backend in backends) {
            if (backend.hasNetworkConnection(appCtx)) {
                runCatching {
                    CloudProgressSyncHelper.syncNotesWithBackend(appCtx, backend, targetBookSha1 = targetBookSha1)
                }
            }
        }
        com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appCtx)
    }
}
