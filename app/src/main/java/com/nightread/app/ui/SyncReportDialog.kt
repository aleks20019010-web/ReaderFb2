package com.nightread.app.ui

import android.content.Context
import android.graphics.Typeface
import android.text.format.Formatter
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.nightread.app.R
import com.nightread.app.data.SyncReport
import java.io.File

/**
 * Glassmorphic summary dialog shown before starting a full cloud sync.
 * Displays file statistics, books queued for download/upload, and confirmation actions.
 */
class SyncReportDialog(
    private val context: Context,
    private val report: SyncReport,
    private val onConfirm: () -> Unit
) {

    private var dialog: AlertDialog? = null

    fun show() {
        val density = context.resources.displayMetrics.density
        val pad14 = (14 * density).toInt()
        val pad12 = (12 * density).toInt()
        val pad8 = (8 * density).toInt()
        val pad4 = (4 * density).toInt()

        val contentLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Frosted stats card
        val statsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(context, R.drawable.bg_dialog_stats)
            setPadding(pad14, pad12, pad14, pad12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = pad12
            }
        }

        val stats = listOf(
            "Книг в облаке" to "${report.booksOnDisk}",
            "Книг в библиотеке" to "${report.booksLocal}",
            "Уже синхронизировано" to "${report.duplicatesCount}",
            "Будет скачано" to "${report.toDownload.size}",
            "Будет загружено" to "${report.toUpload.size}"
        )

        for ((label, value) in stats) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, pad4, 0, pad4)
            }
            val txtLabel = TextView(context).apply {
                text = label
                textSize = 13.5f
                setTextColor(GlassDialogHelper.TEXT_SECONDARY)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val txtValue = TextView(context).apply {
                text = value
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(GlassDialogHelper.GOLD)
                gravity = Gravity.END
            }
            row.addView(txtLabel)
            row.addView(txtValue)
            statsContainer.addView(row)
        }
        contentLayout.addView(statsContainer)

        if (report.toDownload.isNotEmpty()) {
            val sectionTitle = TextView(context).apply {
                text = "Будут скачаны (${report.toDownload.size})"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(GlassDialogHelper.GOLD)
                setPadding(0, pad4, 0, pad8)
            }
            contentLayout.addView(sectionTitle)

            val downloadListLayout = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(context, R.drawable.bg_dialog_stats)
                setPadding(pad12, pad8, pad12, pad8)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = pad12
                }
            }

            val displayCount = minOf(5, report.toDownload.size)
            for (i in 0 until displayCount) {
                val cloudItem = report.toDownload[i]
                val fileName = File(cloudItem.path).name
                val sizeStr = Formatter.formatFileSize(context, cloudItem.size)
                downloadListLayout.addView(
                    TextView(context).apply {
                        text = "• $fileName ($sizeStr)"
                        textSize = 13f
                        setTextColor(GlassDialogHelper.TEXT_PRIMARY)
                        setPadding(0, pad4, 0, pad4)
                    }
                )
            }

            if (report.toDownload.size > 5) {
                downloadListLayout.addView(
                    TextView(context).apply {
                        text = "... и ещё ${report.toDownload.size - 5} книг(и)"
                        textSize = 12.5f
                        setTypeface(null, Typeface.ITALIC)
                        setTextColor(GlassDialogHelper.TEXT_SECONDARY)
                        setPadding(0, pad4, 0, pad4)
                    }
                )
            }
            contentLayout.addView(downloadListLayout)
        }

        if (report.toUpload.isNotEmpty()) {
            val sectionTitle = TextView(context).apply {
                text = "Будут загружены (${report.toUpload.size})"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(GlassDialogHelper.GOLD)
                setPadding(0, pad4, 0, pad8)
            }
            contentLayout.addView(sectionTitle)

            val uploadListLayout = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(context, R.drawable.bg_dialog_stats)
                setPadding(pad12, pad8, pad12, pad8)
            }

            val displayCount = minOf(5, report.toUpload.size)
            for (i in 0 until displayCount) {
                val book = report.toUpload[i]
                val authorStr = if (book.author.isNullOrEmpty() || book.author == "Неизвестен") "" else " — ${book.author}"
                val sizeStr = if (book.fileSize > 0) " (${Formatter.formatFileSize(context, book.fileSize)})" else ""
                uploadListLayout.addView(
                    TextView(context).apply {
                        text = "• ${book.title}$authorStr$sizeStr"
                        textSize = 13f
                        setTextColor(GlassDialogHelper.TEXT_PRIMARY)
                        setPadding(0, pad4, 0, pad4)
                    }
                )
            }

            if (report.toUpload.size > 5) {
                uploadListLayout.addView(
                    TextView(context).apply {
                        text = "... и ещё ${report.toUpload.size - 5} книг(и)"
                        textSize = 12.5f
                        setTypeface(null, Typeface.ITALIC)
                        setTextColor(GlassDialogHelper.TEXT_SECONDARY)
                        setPadding(0, pad4, 0, pad4)
                    }
                )
            }
            contentLayout.addView(uploadListLayout)
        }

        val hasPending = report.toDownload.isNotEmpty() || report.toUpload.isNotEmpty()
        if (!hasPending) {
            contentLayout.addView(
                TextView(context).apply {
                    text = "Все книги уже синхронизированы между устройством и облаком."
                    textSize = 13.5f
                    setTextColor(GlassDialogHelper.TEXT_PRIMARY)
                    gravity = Gravity.CENTER
                    setPadding(pad8, pad8, pad8, pad4)
                }
            )
        }

        val scrollView = NestedScrollView(context).apply {
            addView(contentLayout)
        }
        scrollView.post {
            val maxH = (context.resources.displayMetrics.heightPixels * 0.50f).toInt()
            if (scrollView.height > maxH) {
                scrollView.layoutParams = scrollView.layoutParams.apply { height = maxH }
            }
        }

        dialog = GlassDialogHelper.showDialog(
            context = context,
            title = "Сводка синхронизации",
            iconRes = if (hasPending) R.drawable.ic_cloud_sync else R.drawable.ic_cloud_done,
            contentView = scrollView,
            positiveText = if (hasPending) "Начать" else "Понятно",
            onPositive = {
                if (hasPending) {
                    onConfirm()
                }
            },
            negativeText = if (hasPending) "Отмена" else null
        )
    }
}
