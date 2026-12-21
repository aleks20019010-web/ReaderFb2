package com.nightread.app.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.nightread.app.R
import com.nightread.app.ui.CustomToast
import com.nightread.app.ui.GlassDialogHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NoteExportHelper {

    private val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

    fun formatMarkdown(title: String, notes: List<NoteEntity>, includeBookTitlePerNote: Boolean = false): String {
        return buildString {
            append("# ")
            append(title.ifBlank { "Цитаты и заметки" })
            append("\n\n")
            append("Всего записей: ${notes.size}\n")
            append("Экспортировано: ${dateFormat.format(Date())}\n\n")
            append("---\n\n")

            notes.forEachIndexed { idx, note ->
                val tagLabel = NoteColorHelper.labelFor(note.color)
                val ts = dateFormat.format(Date(note.timestamp))
                if (includeBookTitlePerNote && note.bookTitle.isNotBlank()) {
                    append("### ${idx + 1}. ${note.bookTitle}\n")
                    append("_${ts} • Метка: ${tagLabel}_\n\n")
                } else {
                    append("### ${idx + 1}. ${ts} • Метка: ${tagLabel}\n\n")
                }
                val quote = note.selectedText.trim()
                if (quote.isNotEmpty()) {
                    quote.lines().forEach { line ->
                        append("> ${line}\n")
                    }
                    append("\n")
                }
                val body = note.noteText.trim()
                if (body.isNotEmpty()) {
                    append(body)
                    append("\n\n")
                }
                if (idx < notes.lastIndex) {
                    append("---\n\n")
                }
            }
        }
    }

    fun formatPlainText(title: String, notes: List<NoteEntity>, includeBookTitlePerNote: Boolean = false): String {
        return buildString {
            append(title.ifBlank { "Цитаты и заметки" })
            append("\n")
            append("Всего записей: ${notes.size}\n")
            append("Экспортировано: ${dateFormat.format(Date())}\n")
            append("====================================\n\n")

            notes.forEachIndexed { idx, note ->
                val tagLabel = NoteColorHelper.labelFor(note.color)
                val ts = dateFormat.format(Date(note.timestamp))
                append("${idx + 1}. ")
                if (includeBookTitlePerNote && note.bookTitle.isNotBlank()) {
                    append("${note.bookTitle} — ")
                }
                append("$ts [$tagLabel]\n")
                val quote = note.selectedText.trim()
                if (quote.isNotEmpty()) {
                    append("«$quote»\n")
                }
                val body = note.noteText.trim()
                if (body.isNotEmpty()) {
                    append("Заметка: $body\n")
                }
                append("\n")
            }
        }
    }

    fun showExportDialog(
        context: Context,
        scope: CoroutineScope,
        title: String,
        fileNameBase: String,
        notes: List<NoteEntity>,
        includeBookTitlePerNote: Boolean = false
    ) {
        if (notes.isEmpty()) {
            CustomToast.show(context, "Нет цитат для экспорта")
            return
        }

        val items = listOf(
            "Поделиться как Markdown (.md)",
            "Поделиться как текст (.txt)",
            "Отправить текстом"
        )

        GlassDialogHelper.showItemsDialog(
            context = context,
            title = "Экспорт цитат и заметок (${notes.size})",
            items = items,
            iconRes = R.drawable.ic_action_share,
            onSelected = { index ->
                when (index) {
                    0 -> exportAsFile(
                        context = context,
                        scope = scope,
                        fileNameBase = fileNameBase,
                        extension = "md",
                        mimeType = "text/markdown",
                        subject = title,
                        contentProvider = { formatMarkdown(title, notes, includeBookTitlePerNote) }
                    )
                    1 -> exportAsFile(
                        context = context,
                        scope = scope,
                        fileNameBase = fileNameBase,
                        extension = "txt",
                        mimeType = "text/plain",
                        subject = title,
                        contentProvider = { formatPlainText(title, notes, includeBookTitlePerNote) }
                    )
                    2 -> {
                        val plain = formatPlainText(title, notes, includeBookTitlePerNote)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, title)
                            putExtra(Intent.EXTRA_TEXT, plain)
                        }
                        context.startActivity(Intent.createChooser(intent, "Поделиться цитатами"))
                    }
                }
            },
            negativeText = "Отмена"
        )
    }

    private fun exportAsFile(
        context: Context,
        scope: CoroutineScope,
        fileNameBase: String,
        extension: String,
        mimeType: String,
        subject: String,
        contentProvider: () -> String
    ) {
        scope.launch(Dispatchers.IO) {
            try {
                val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
                val safeBase = fileNameBase
                    .replace(Regex("[^\\p{L}\\p{N}_\\- ]+"), "_")
                    .trim()
                    .take(50)
                    .ifBlank { "nightread_quotes" }
                val outFile = File(exportsDir, "${safeBase}_quotes.$extension")
                outFile.writeText(contentProvider(), Charsets.UTF_8)

                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    outFile
                )
                withContext(Dispatchers.Main) {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_SUBJECT, subject)
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Поделиться файлом цитат"))
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    CustomToast.show(context, "Не удалось подготовить файл для экспорта")
                }
            }
        }
    }
}
