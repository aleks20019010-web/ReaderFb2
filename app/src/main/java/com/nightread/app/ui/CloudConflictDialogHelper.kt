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
import kotlin.math.abs

object CloudConflictDialogHelper {

    private data class CandidateMetric(
        val id: String,
        val percent: Int,
        val page: Int,
        val offset: Int,
        val timestamp: Long
    )

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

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

    private fun formatTimeDiff(diffMs: Long): String {
        val absMin = abs(diffMs) / 60_000L
        return when {
            absMin < 1 -> "менее минуты"
            absMin < 60 -> "$absMin мин."
            absMin < 24 * 60 -> "${absMin / 60} ч."
            else -> "${absMin / (24 * 60)} дн."
        }
    }

    private fun buildBadgeChip(context: Context, text: String, colorInt: Int): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            this.text = text
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colorInt)
            setPadding(dp(context, 7), dp(context, 2), dp(context, 7), dp(context, 2))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * density
                setColor(Color.argb(42, Color.red(colorInt), Color.green(colorInt), Color.blue(colorInt)))
                setStroke(dp(context, 1), Color.argb(110, Color.red(colorInt), Color.green(colorInt), Color.blue(colorInt)))
            }
        }
    }

    private fun buildComparisonCard(
        context: Context,
        title: String,
        subtitle: String,
        quote: String,
        highlightBorder: Boolean,
        badges: List<Pair<String, Int>> = emptyList(),
        footerHint: String? = null,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val density = context.resources.displayMetrics.density
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(if (highlightBorder) Color.parseColor("#30282012") else Color.parseColor("#240E1526"))
                setStroke(
                    dp(context, if (highlightBorder) 2 else 1),
                    if (highlightBorder) GlassDialogHelper.GOLD else GlassDialogHelper.GLASS_BUTTON_STROKE
                )
            }
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }

            val tvLabel = TextView(context).apply {
                text = title
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (highlightBorder) GlassDialogHelper.GOLD else GlassDialogHelper.TEXT_SECONDARY)
            }
            addView(tvLabel)

            if (badges.isNotEmpty()) {
                val badgeRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(context, 6)
                    }
                }
                badges.forEachIndexed { idx, (label, colorInt) ->
                    val chip = buildBadgeChip(context, label, colorInt)
                    val lp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (idx > 0) marginStart = dp(context, 6)
                    }
                    badgeRow.addView(chip, lp)
                }
                addView(badgeRow)
            }

            val tvMetrics = TextView(context).apply {
                text = subtitle
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(GlassDialogHelper.TEXT_PRIMARY)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(context, 5)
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

            if (!footerHint.isNullOrBlank()) {
                val tvHint = TextView(context).apply {
                    text = footerHint
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(GlassDialogHelper.GOLD)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(context, 6)
                    }
                }
                addView(tvHint)
            }
        }
    }

    private fun buildSmartBadges(
        candidate: CandidateMetric,
        local: CandidateMetric,
        allCandidates: List<CandidateMetric>,
        isCloudOption: Boolean
    ): List<Pair<String, Int>> {
        val badges = mutableListOf<Pair<String, Int>>()
        val maxOffset = allCandidates.maxOf { it.offset }
        val maxTs = allCandidates.maxOf { it.timestamp }
        val minOffset = allCandidates.minOf { it.offset }

        if (candidate.offset == maxOffset && maxOffset > minOffset) {
            val runnerUp = allCandidates.filter { it.id != candidate.id }.maxByOrNull { it.offset }
            val pctDelta = if (runnerUp != null) candidate.percent - runnerUp.percent else 0
            val pageDelta = if (runnerUp != null && candidate.page > 0 && runnerUp.page > 0) {
                candidate.page - runnerUp.page
            } else 0
            val label = when {
                pctDelta >= 1 -> "Дальше (+$pctDelta%)"
                pageDelta >= 1 -> "Дальше (+$pageDelta стр.)"
                else -> "Дальше"
            }
            badges.add(label to GlassDialogHelper.GOLD)
        } else if (isCloudOption && candidate.offset < local.offset &&
            (local.percent - candidate.percent >= 1 || local.offset - candidate.offset >= 500)
        ) {
            badges.add("Откат назад" to GlassDialogHelper.WARNING)
        }

        val newerThanAllOthers = candidate.timestamp > 0L &&
            candidate.timestamp == maxTs &&
            allCandidates.any { it.id != candidate.id && candidate.timestamp - it.timestamp >= 60_000L }
        if (newerThanAllOthers) {
            badges.add("Свежее" to Color.parseColor("#7DD3FC"))
        }

        return badges
    }

    private fun buildDeltaSummary(
        local: CandidateMetric,
        cloud: CandidateMetric,
        hasAlternates: Boolean
    ): String {
        val parts = mutableListOf<String>()
        val pctDiff = cloud.percent - local.percent
        val pageDiff = if (cloud.page > 0 && local.page > 0) cloud.page - local.page else 0
        when {
            pctDiff > 0 && pageDiff > 0 -> parts.add("в облаке дальше на +$pctDiff% (+$pageDiff стр.)")
            pctDiff > 0 -> parts.add("в облаке дальше на +$pctDiff%")
            pctDiff < 0 && pageDiff < 0 -> parts.add("на устройстве дальше на +${abs(pctDiff)}% (+${abs(pageDiff)} стр.)")
            pctDiff < 0 -> parts.add("на устройстве дальше на +${abs(pctDiff)}%")
            pageDiff > 0 -> parts.add("в облаке дальше на +$pageDiff стр.")
            pageDiff < 0 -> parts.add("на устройстве дальше на +${abs(pageDiff)} стр.")
        }
        if (cloud.timestamp > 0L && local.timestamp > 0L && abs(cloud.timestamp - local.timestamp) >= 60_000L) {
            val who = if (cloud.timestamp > local.timestamp) "облако" else "устройство"
            parts.add("$who новее на ${formatTimeDiff(cloud.timestamp - local.timestamp)}")
        }
        if (hasAlternates) {
            parts.add("найдены разные позиции в двух облаках")
        }
        return if (parts.isEmpty()) "Позиции отличаются" else "Разница: ${parts.joinToString(" · ")}"
    }

    fun showConflictDialog(
        context: Context,
        sha1: String,
        bookText: String,
        check: CloudProgressSyncHelper.CloudBookProgressCheck,
        bookTitle: String? = null,
        onApplyPosition: (charOffset: Int, pageIndex: Int, totalChars: Int, timestamp: Long, anchorSnippet: String, percent: Int) -> Unit,
        onKeepLocal: () -> Unit
    ) {
        val localMetric = CandidateMetric(
            id = "local",
            percent = check.localPercent,
            page = check.localPage,
            offset = check.localOffset,
            timestamp = check.localTimestamp
        )
        val cloudMetric = CandidateMetric(
            id = "cloud",
            percent = check.cloudPercent,
            page = check.cloudPage,
            offset = check.cloudOffset,
            timestamp = check.cloudTimestamp
        )
        val altMetrics = check.alternateOptions.mapIndexed { idx, opt ->
            val pct = when {
                opt.progress > 0 -> opt.progress.coerceIn(1, 100)
                opt.totalChars > 0 && opt.charOffset > 0 ->
                    ((opt.charOffset.toDouble() * 100.0) / opt.totalChars.toDouble()).toInt().coerceIn(1, 99)
                else -> 0
            }
            CandidateMetric(
                id = "alt_$idx",
                percent = pct,
                page = opt.page,
                offset = opt.charOffset,
                timestamp = opt.lastReadTime
            )
        }
        val allMetrics = listOf(localMetric, cloudMetric) + altMetrics

        // Highlight gold ONLY when one option is genuinely both furthest ahead AND newest.
        val maxOffset = allMetrics.maxOf { it.offset }
        val maxTs = allMetrics.maxOf { it.timestamp }
        val clearWinners = allMetrics.filter { it.offset == maxOffset && (maxTs == 0L || it.timestamp == maxTs) }
        val recommendedId = if (clearWinners.size == 1) clearWinners.first().id else null

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        if (!bookTitle.isNullOrBlank()) {
            val tvBook = TextView(context).apply {
                text = bookTitle
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(GlassDialogHelper.TEXT_PRIMARY)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(context, 4)
                }
            }
            container.addView(tvBook)
        }

        val tvDelta = TextView(context).apply {
            text = buildDeltaSummary(localMetric, cloudMetric, check.alternateOptions.isNotEmpty())
            textSize = 12f
            setTextColor(GlassDialogHelper.TEXT_SECONDARY)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 10)
            }
        }
        container.addView(tvDelta)

        val localPageLabel = if (check.localPage > 0) "стр. ${check.localPage + 1} · " else ""
        val localCard = buildComparisonCard(
            context = context,
            title = "На этом устройстве",
            subtitle = "${check.localPercent}% · $localPageLabel${formatTime(check.localTimestamp)}",
            quote = check.localAnchorSnippet,
            highlightBorder = recommendedId == "local",
            badges = buildSmartBadges(localMetric, localMetric, allMetrics, isCloudOption = false)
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
            highlightBorder = recommendedId == "cloud",
            badges = buildSmartBadges(cloudMetric, localMetric, allMetrics, isCloudOption = true)
        )
        container.addView(
            cloudCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        var activeDialog: android.app.Dialog? = null

        check.alternateOptions.forEachIndexed { idx, alt ->
            val metric = altMetrics[idx]
            val altPageLabel = if (alt.page > 0) "стр. ${alt.page + 1} · " else ""
            val altHeader = "Другое облако (${alt.backendName} · ${alt.deviceName.ifBlank { "Другое устройство" }})"
            val altCard = buildComparisonCard(
                context = context,
                title = altHeader,
                subtitle = "${metric.percent}% · $altPageLabel${formatTime(alt.lastReadTime)}",
                quote = alt.anchorSnippet,
                highlightBorder = recommendedId == metric.id,
                badges = buildSmartBadges(metric, localMetric, allMetrics, isCloudOption = true),
                footerHint = "Нажмите, чтобы выбрать эту позицию (${metric.percent}%)",
                onClick = {
                    activeDialog?.dismiss()
                    val resolvedOffset = if (bookText.isNotEmpty()) {
                        ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
                            mainText = bookText,
                            expectedOffset = alt.charOffset,
                            totalChars = alt.totalChars,
                            anchorSnippet = alt.anchorSnippet
                        )
                    } else {
                        alt.charOffset
                    }
                    val finalTotal = bookText.length.takeIf { it > 0 } ?: alt.totalChars
                    onApplyPosition(
                        resolvedOffset,
                        alt.page,
                        finalTotal,
                        System.currentTimeMillis(),
                        alt.anchorSnippet,
                        metric.percent
                    )
                }
            )
            container.addView(
                altCard,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(context, 10)
                }
            )
        }

        val historyPoints = check.history.ifEmpty { PositionHistoryManager.getHistoryForBook(context, sha1) }
        val title = when {
            check.alternateOptions.isNotEmpty() -> "Конфликт между облаками"
            recommendedId == "local" || check.isRegression -> "Разные позиции чтения"
            else -> "Найдена позиция в облаке"
        }

        val applyCloudAction: () -> Unit = {
            val expectedOffset = check.resolved?.charOffset ?: check.cloudOffset
            val expectedTotal = check.resolved?.totalChars ?: check.cloudTotalChars
            val resolvedOffset = if (bookText.isNotEmpty()) {
                ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
                    mainText = bookText,
                    expectedOffset = expectedOffset,
                    totalChars = expectedTotal,
                    anchorSnippet = check.cloudAnchorSnippet
                )
            } else {
                expectedOffset
            }
            val finalTotal = bookText.length.takeIf { it > 0 } ?: check.cloudTotalChars
            onApplyPosition(
                resolvedOffset,
                check.resolved?.pageIndex ?: check.cloudPage,
                finalTotal,
                System.currentTimeMillis(),
                check.cloudAnchorSnippet,
                check.cloudPercent
            )
        }

        val localIsPrimary = recommendedId == "local"
        activeDialog = GlassDialogHelper.showDialog(
            context = context,
            title = title,
            iconRes = R.drawable.ic_cloud_sync,
            contentView = container,
            positiveText = if (localIsPrimary) "Оставить (${check.localPercent}%)" else "Перейти (${check.cloudPercent}%)",
            onPositive = { _ ->
                if (localIsPrimary) onKeepLocal() else applyCloudAction()
            },
            negativeText = if (localIsPrimary) "В облако (${check.cloudPercent}%)" else "Остаться (${check.localPercent}%)",
            onNegative = { _ ->
                if (localIsPrimary) applyCloudAction() else onKeepLocal()
            },
            neutralText = if (historyPoints.isNotEmpty()) "История позиций (${historyPoints.size})" else null,
            onNeutral = if (historyPoints.isNotEmpty()) {
                { _ ->
                    showHistoryPicker(
                        context = context,
                        sha1 = sha1,
                        bookText = bookText,
                        history = historyPoints,
                        onPointSelected = { pt ->
                            val resolvedOffset = if (bookText.isNotEmpty()) {
                                ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
                                    mainText = bookText,
                                    expectedOffset = pt.charOffset,
                                    totalChars = pt.totalChars,
                                    anchorSnippet = pt.anchorSnippet
                                )
                            } else {
                                pt.charOffset
                            }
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
