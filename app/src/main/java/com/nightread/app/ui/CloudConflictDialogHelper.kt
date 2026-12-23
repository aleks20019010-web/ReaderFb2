package com.nightread.app.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.nightread.app.R
import com.nightread.app.data.CloudProgressSyncHelper
import com.nightread.app.data.PositionHistoryManager
import com.nightread.app.data.ProgressHistoryPoint
import com.nightread.app.data.ReadingPositionAnchorHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CloudConflictDialogHelper {

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    private fun formatTime(ts: Long): String {
        if (ts <= 0L) return "время неизвестно"
        val now = System.currentTimeMillis()
        val diffMin = (now - ts) / 60_000L
        return when {
            diffMin < 1 -> "только что"
            diffMin < 60 -> "$diffMin мин. назад"
            diffMin < 24 * 60 -> "${diffMin / 60} ч. назад"
            else -> SimpleDateFormat("d MMM, HH:mm", Locale("ru")).format(Date(ts))
        }
    }

    private fun buildComparisonCard(
        context: Context,
        title: String,
        subtitle: String,
        quote: String,
        highlightBorder: Boolean,
        badgeText: String? = null
    ): LinearLayout {
        val density = context.resources.displayMetrics.density
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(Color.parseColor("#240E1526"))
                setStroke(
                    dp(context, 1),
                    if (highlightBorder) GlassDialogHelper.GOLD else GlassDialogHelper.GLASS_BUTTON_STROKE
                )
            }

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tvLabel = TextView(context).apply {
                text = title
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (highlightBorder) GlassDialogHelper.GOLD else GlassDialogHelper.TEXT_SECONDARY)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            headerRow.addView(tvLabel)

            if (!badgeText.isNullOrBlank()) {
                val tvBadge = TextView(context).apply {
                    text = badgeText
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(GlassDialogHelper.WARNING)
                }
                headerRow.addView(tvBadge)
            }
            addView(headerRow)

            val tvMetrics = TextView(context).apply {
                text = subtitle
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(GlassDialogHelper.TEXT_PRIMARY)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(context, 4)
                }
            }
            addView(tvMetrics)

            if (quote.isNotBlank()) {
                val tvQuote = TextView(context).apply {
                    text = "«$quote»"
                    textSize = 12.5f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(GlassDialogHelper.TEXT_SECONDARY)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(context, 4)
                    }
                }
                addView(tvQuote)
            }
        }
    }

    fun showConflictDialog(
        context: Context,
        sha1: String,
        bookText: String,
        check: CloudProgressSyncHelper.CloudBookProgressCheck,
        onApplyPosition: (charOffset: Int, pageIndex: Int, totalChars: Int, timestamp: Long, anchorSnippet: String, percent: Int) -> Unit,
        onKeepLocal: () -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val localPageLabel = if (check.localPage > 0) "стр. ${check.localPage + 1} · " else ""
        val localCard = buildComparisonCard(
            context = context,
            title = "На этом устройстве",
            subtitle = "${check.localPercent}% · $localPageLabel${formatTime(check.localTimestamp)}",
            quote = check.localAnchorSnippet,
            highlightBorder = false
        )
        container.addView(
            localCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(context, 10)
            }
        )

        val cloudPageLabel = if (check.cloudPage > 0) "стр. ${check.cloudPage + 1} · " else ""
        val cloudHeader = "В облаке (${check.backendName} · ${check.deviceName})"
        val cloudCard = buildComparisonCard(
            context = context,
            title = cloudHeader,
            subtitle = "${check.cloudPercent}% · $cloudPageLabel${formatTime(check.cloudTimestamp)}",
            quote = check.cloudAnchorSnippet,
            highlightBorder = true,
            badgeText = if (check.isRegression) "Откат назад" else null
        )
        container.addView(
            cloudCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val historyPoints = check.history.ifEmpty { PositionHistoryManager.getHistoryForBook(context, sha1) }
        val title = if (check.isRegression) "Разные позиции чтения" else "Найдена позиция в облаке"

        GlassDialogHelper.showDialog(
            context = context,
            title = title,
            iconRes = R.drawable.ic_cloud_sync,
            contentView = container,
            positiveText = "Перейти (${check.cloudPercent}%)",
            onPositive = {
                val resolvedOffset = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
                    mainText = bookText,
                    expectedOffset = check.resolved?.charOffset ?: check.cloudOffset,
                    totalChars = check.resolved?.totalChars ?: check.cloudTotalChars,
                    anchorSnippet = check.cloudAnchorSnippet
                )
                val finalTotal = bookText.length.takeIf { it > 0 } ?: check.cloudTotalChars
                onApplyPosition(
                    resolvedOffset,
                    check.resolved?.pageIndex ?: check.cloudPage,
                    finalTotal,
                    check.cloudTimestamp,
                    check.cloudAnchorSnippet,
                    check.cloudPercent
                )
            },
            negativeText = "Остаться (${check.localPercent}%)",
            onNegative = { onKeepLocal() },
            neutralText = if (historyPoints.isNotEmpty()) "История позиций (${historyPoints.size})" else null,
            onNeutral = if (historyPoints.isNotEmpty()) {
                {
                    showHistoryPicker(
                        context = context,
                        sha1 = sha1,
                        bookText = bookText,
                        history = historyPoints,
                        onPointSelected = { pt ->
                            val resolvedOffset = ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
                                mainText = bookText,
                                expectedOffset = pt.charOffset,
                                totalChars = pt.totalChars,
                                anchorSnippet = pt.anchorSnippet
                            )
                            val finalTotal = bookText.length.takeIf { it > 0 } ?: pt.totalChars
                            val pct = if (finalTotal > 0 && resolvedOffset > 0) {
                                ((resolvedOffset.toDouble() * 100.0) / finalTotal.toDouble()).toInt().coerceIn(1, 100)
                            } else pt.progress
                            onApplyPosition(
                                resolvedOffset,
                                pt.page,
                                finalTotal,
                                System.currentTimeMillis(),
                                pt.anchorSnippet,
                                pct
                            )
                        }
                    )
                }
            } else null
        )
    }

    fun showHistoryPicker(
        context: Context,
        sha1: String,
        bookText: String,
        history: List<ProgressHistoryPoint> = PositionHistoryManager.getHistoryForBook(context, sha1),
        onPointSelected: (ProgressHistoryPoint) -> Unit
    ) {
        if (history.isEmpty()) {
            CustomToast.show(context, "История позиций пуста")
            return
        }
        val labels = history.map { pt ->
            val pct = if (pt.progress > 0) "${pt.progress}%" else if (pt.totalChars > 0) {
                "${((pt.charOffset.toDouble() * 100.0) / pt.totalChars).toInt().coerceIn(0, 100)}%"
            } else "0%"
            val pageStr = if (pt.page > 0) "стр. ${pt.page + 1} · " else ""
            val dev = pt.deviceName.ifBlank { "Устройство" }
            val quote = if (pt.anchorSnippet.isNotBlank()) "\n«${pt.anchorSnippet.take(52)}»" else ""
            "$pct · $pageStr${formatTime(pt.timestamp)} · $dev$quote"
        }

        GlassDialogHelper.showItemsDialog(
            context = context,
            title = "История позиций",
            items = labels,
            iconRes = R.drawable.ic_cloud_sync,
            onSelected = { idx ->
                history.getOrNull(idx)?.let(onPointSelected)
            }
        )
    }
}
