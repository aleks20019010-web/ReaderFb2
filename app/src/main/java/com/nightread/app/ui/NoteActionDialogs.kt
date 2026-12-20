package com.nightread.app.ui

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.nightread.app.R
import com.nightread.app.data.CloudProgressSyncHelper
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
        val cardBgColor = Color.parseColor("#12141A")
        val accentColor = Color.parseColor("#E5C07B")
        val textPrimaryColor = Color.parseColor("#F4F5F7")
        val textSecondaryColor = Color.parseColor("#9BA1AE")
        val density = context.resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, (8 * density).toInt())
        }

        val quote = note.selectedText.trim()
        if (quote.isNotEmpty()) {
            val tvQuote = TextView(context).apply {
                text = "«$quote»"
                setTextColor(accentColor)
                textSize = 13f
                maxLines = 3
                setPadding(0, 0, 0, (10 * density).toInt())
            }
            container.addView(tvQuote)
        }

        val input = EditText(context).apply {
            setText(note.noteText)
            setSelection(note.noteText.length)
            hint = "Текст заметки"
            setTextColor(textPrimaryColor)
            setHintTextColor(textSecondaryColor)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 3
            maxLines = 6
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(Color.parseColor("#1C2029"))
                setStroke((1 * density).toInt(), Color.parseColor("#282D38"))
            }
            val innerPad = (12 * density).toInt()
            setPadding(innerPad, innerPad, innerPad, innerPad)
        }
        container.addView(input)

        val dialog = AlertDialog.Builder(context, R.style.SettingsDialogStyle)
            .setTitle("Редактировать заметку")
            .setView(container)
            .setPositiveButton("Сохранить") { d, _ ->
                val updatedText = input.text.toString().trim()
                if (updatedText.isEmpty()) {
                    CustomToast.show(context, "Заметка не может быть пустой")
                    return@setPositiveButton
                }
                scope.launch(Dispatchers.IO) {
                    NoteManager(context).updateNoteText(note.id, updatedText)
                    syncNotesSilently(context)
                    withContext(Dispatchers.Main) {
                        CustomToast.show(context, "Заметка обновлена")
                        onUpdated()
                    }
                }
                d.dismiss()
            }
            .setNegativeButton("Отмена") { d, _ -> d.dismiss() }
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(ColorDrawable(cardBgColor))
            dialog.applyStarryBackground()
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(accentColor)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(textSecondaryColor)
        }
        dialog.show()
    }

    fun confirmAndDeleteNote(
        context: Context,
        scope: CoroutineScope,
        note: NoteEntity,
        onCancelled: () -> Unit = {},
        onDeleted: () -> Unit = {}
    ) {
        val cardBgColor = Color.parseColor("#12141A")
        val accentColor = Color.parseColor("#E5C07B")
        val dangerColor = Color.parseColor("#E74C3C")
        val textSecondaryColor = Color.parseColor("#9BA1AE")

        val quotePreview = note.selectedText.trim().take(60)
        val message = if (quotePreview.isNotEmpty()) {
            "Удалить заметку к фрагменту «$quotePreview»?"
        } else {
            "Вы действительно хотите удалить эту заметку?"
        }

        val dialog = AlertDialog.Builder(context, R.style.SettingsDialogStyle)
            .setTitle("Удалить заметку?")
            .setMessage(message)
            .setPositiveButton("Удалить") { _, _ ->
                scope.launch(Dispatchers.IO) {
                    NoteManager(context).deleteNote(note.id)
                    syncNotesSilently(context)
                    withContext(Dispatchers.Main) {
                        CustomToast.show(context, "Заметка удалена")
                        onDeleted()
                    }
                }
            }
            .setNegativeButton("Отмена") { d, _ ->
                d.dismiss()
                onCancelled()
            }
            .setOnCancelListener { onCancelled() }
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(ColorDrawable(cardBgColor))
            dialog.applyStarryBackground()
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(dangerColor)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(textSecondaryColor)
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(accentColor)
        }
        dialog.show()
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

    private suspend fun syncNotesSilently(context: Context) {
        val appCtx = context.applicationContext
        val backends = runCatching { SyncBackendFactory.getConfiguredBackends(appCtx) }.getOrDefault(emptyList())
        for (backend in backends) {
            if (backend.hasNetworkConnection(appCtx)) {
                runCatching {
                    CloudProgressSyncHelper.syncNotesWithBackend(appCtx, backend)
                }
            }
        }
    }
}
