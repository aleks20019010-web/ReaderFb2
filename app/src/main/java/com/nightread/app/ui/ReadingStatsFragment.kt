package com.nightread.app.ui

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.DailyReadingEntry
import com.nightread.app.data.ReadingStatsManager
import com.nightread.app.data.ReadingStatsSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReadingStatsFragment : Fragment() {

    private lateinit var tvTotalBooks: TextView
    private lateinit var tvFinishedBooks: TextView
    private lateinit var tvReadingBooks: TextView
    private lateinit var tvOverallPercent: TextView
    private lateinit var pbOverall: ProgressBar
    private lateinit var tvNotesCount: TextView

    private lateinit var tvTodayGoal: TextView
    private lateinit var pbDailyGoal: ProgressBar
    private lateinit var tvStreakCurrent: TextView
    private lateinit var tvStreakBest: TextView
    private lateinit var btnEditDailyGoal: MaterialButton

    private lateinit var tvYearlyGoalTitle: TextView
    private lateinit var tvYearlyGoal: TextView
    private lateinit var tvYearlyGoalPercent: TextView
    private lateinit var pbYearlyGoal: ProgressBar
    private lateinit var tvYearlyGoalSub: TextView
    private lateinit var btnEditYearlyGoal: MaterialButton

    private lateinit var layoutWeekChart: LinearLayout
    private lateinit var tvHeatmapSummary: TextView
    private lateinit var layoutHeatmapGrid: LinearLayout
    private lateinit var tvHeatmapDetail: TextView
    private lateinit var layoutHeatmapLegend: LinearLayout

    private lateinit var cardTopAuthors: View
    private lateinit var layoutTopAuthors: LinearLayout
    private lateinit var cardTopSeries: View
    private lateinit var layoutTopSeries: LinearLayout

    private var selectedHeatmapKey: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_stats, container, false)
        GalaxyBgHelper.applyBackground(view)

        view.findViewById<ImageButton>(R.id.header_btn_left)?.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }
        view.findViewById<TextView>(R.id.header_title)?.text = getString(R.string.drawer_stats)

        tvTotalBooks = view.findViewById(R.id.tvStatTotalBooks)
        tvFinishedBooks = view.findViewById(R.id.tvStatFinishedBooks)
        tvReadingBooks = view.findViewById(R.id.tvStatReadingBooks)
        tvOverallPercent = view.findViewById(R.id.tvStatOverallPercent)
        pbOverall = view.findViewById(R.id.pbStatOverall)
        tvNotesCount = view.findViewById(R.id.tvStatNotesCount)

        tvTodayGoal = view.findViewById(R.id.tvStatTodayGoal)
        pbDailyGoal = view.findViewById(R.id.pbStatDailyGoal)
        tvStreakCurrent = view.findViewById(R.id.tvStatStreakCurrent)
        tvStreakBest = view.findViewById(R.id.tvStatStreakBest)
        btnEditDailyGoal = view.findViewById(R.id.btnEditDailyGoal)

        tvYearlyGoalTitle = view.findViewById(R.id.tvStatYearlyGoalTitle)
        tvYearlyGoal = view.findViewById(R.id.tvStatYearlyGoal)
        tvYearlyGoalPercent = view.findViewById(R.id.tvStatYearlyGoalPercent)
        pbYearlyGoal = view.findViewById(R.id.pbStatYearlyGoal)
        tvYearlyGoalSub = view.findViewById(R.id.tvStatYearlyGoalSub)
        btnEditYearlyGoal = view.findViewById(R.id.btnEditYearlyGoal)

        layoutWeekChart = view.findViewById(R.id.layoutWeekChart)
        tvHeatmapSummary = view.findViewById(R.id.tvStatHeatmapSummary)
        layoutHeatmapGrid = view.findViewById(R.id.layoutHeatmapGrid)
        tvHeatmapDetail = view.findViewById(R.id.tvStatHeatmapDetail)
        layoutHeatmapLegend = view.findViewById(R.id.layoutHeatmapLegend)

        cardTopAuthors = view.findViewById(R.id.cardTopAuthors)
        layoutTopAuthors = view.findViewById(R.id.layoutTopAuthors)
        cardTopSeries = view.findViewById(R.id.cardTopSeries)
        layoutTopSeries = view.findViewById(R.id.layoutTopSeries)

        btnEditDailyGoal.setOnClickListener { showGoalPickerDialog() }
        btnEditYearlyGoal.setOnClickListener { showYearlyGoalPickerDialog() }

        return view
    }

    override fun onResume() {
        super.onResume()
        loadAndRenderStats()
    }

    private fun loadAndRenderStats() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                ReadingStatsManager.loadSnapshot(ctx.applicationContext)
            }
            if (!isAdded) return@launch
            renderSnapshot(snapshot)
        }
    }

    private fun renderSnapshot(stats: ReadingStatsSnapshot) {
        val ctx = context ?: return
        val density = resources.displayMetrics.density

        tvTotalBooks.text = stats.totalBooks.toString()
        tvFinishedBooks.text = stats.finishedBooks.toString()
        tvReadingBooks.text = stats.readingBooks.toString()
        tvOverallPercent.text = "${stats.overallProgressPercent}%"
        pbOverall.progress = stats.overallProgressPercent
        tvNotesCount.text = "Сохранено заметок: ${stats.totalNotesCount}"

        tvTodayGoal.text = "Сегодня: ${stats.todayMinutes} из ${stats.dailyGoalMinutes} мин"
        val goalPct = if (stats.dailyGoalMinutes > 0) {
            ((stats.todayMinutes * 100f) / stats.dailyGoalMinutes.toFloat()).toInt().coerceIn(0, 100)
        } else 0
        pbDailyGoal.progress = goalPct
        tvStreakCurrent.text = "${stats.currentStreakDays} дн."
        tvStreakBest.text = "${stats.bestStreakDays} дн."

        // Yearly books goal
        tvYearlyGoalTitle.text = "${getString(R.string.stats_yearly_goal_title)} ${stats.currentYear}"
        val yearlyTarget = stats.yearlyGoalBooks.coerceAtLeast(1)
        val yearlyPct = ((stats.finishedThisYear * 100f) / yearlyTarget.toFloat()).toInt().coerceIn(0, 100)
        tvYearlyGoal.text = "Прочитано: ${stats.finishedThisYear} из ${stats.yearlyGoalBooks} книг"
        tvYearlyGoalPercent.text = "$yearlyPct%"
        pbYearlyGoal.progress = yearlyPct
        val yearlyRemaining = (stats.yearlyGoalBooks - stats.finishedThisYear).coerceAtLeast(0)
        val subText = when {
            stats.finishedThisYear >= stats.yearlyGoalBooks ->
                "Цель на ${stats.currentYear} год выполнена!"
            stats.finishedBooks > stats.finishedThisYear ->
                "Осталось книг до цели: $yearlyRemaining · Всего прочитано: ${stats.finishedBooks}"
            else ->
                "Осталось книг до цели: $yearlyRemaining"
        }
        tvYearlyGoalSub.visibility = View.VISIBLE
        tvYearlyGoalSub.text = subText
        tvYearlyGoalSub.setTextColor(
            if (stats.finishedThisYear >= stats.yearlyGoalBooks) GlassDialogHelper.GOLD
            else ContextCompat.getColor(ctx, R.color.text_secondary)
        )

        // 7-day activity chart
        layoutWeekChart.removeAllViews()
        val maxMins = maxOf(stats.dailyGoalMinutes, stats.last7Days.maxOfOrNull { it.minutes } ?: 1, 1)
        val maxBarHeightPx = (78 * density).toInt()
        val minBarHeightPx = (6 * density).toInt()

        stats.last7Days.forEachIndexed { index, entry ->
            val isToday = index == stats.last7Days.lastIndex
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1f
                )
            }

            val tvMins = TextView(ctx).apply {
                text = if (entry.minutes > 0) "${entry.minutes}" else ""
                textSize = 10f
                setTextColor(if (isToday) GlassDialogHelper.GOLD else GlassDialogHelper.TEXT_SECONDARY)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, (4 * density).toInt())
            }

            val barHeight = if (entry.minutes <= 0) {
                minBarHeightPx
            } else {
                ((entry.minutes.toFloat() / maxMins.toFloat()) * maxBarHeightPx).toInt().coerceIn(minBarHeightPx, maxBarHeightPx)
            }
            val barColor = when {
                entry.minutes >= stats.dailyGoalMinutes -> GlassDialogHelper.SUCCESS
                entry.minutes > 0 -> GlassDialogHelper.GOLD
                else -> Color.parseColor("#2BFFFFFF")
            }

            val barView = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams((20 * density).toInt(), barHeight)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 6f * density
                    setColor(barColor)
                }
            }

            val tvDay = TextView(ctx).apply {
                text = entry.label
                textSize = 11f
                setTypeface(null, if (isToday) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (isToday) GlassDialogHelper.TEXT_PRIMARY else GlassDialogHelper.TEXT_SECONDARY)
                setPadding(0, (6 * density).toInt(), 0, 0)
            }

            col.addView(tvMins)
            col.addView(barView)
            col.addView(tvDay)
            layoutWeekChart.addView(col)
        }

        // 30-day activity heatmap (5 rows x 6 cols)
        renderHeatmap(stats)

        // Top Authors
        if (stats.topAuthors.isEmpty()) {
            cardTopAuthors.visibility = View.GONE
        } else {
            cardTopAuthors.visibility = View.VISIBLE
            layoutTopAuthors.removeAllViews()
            stats.topAuthors.forEachIndexed { idx, entry ->
                addStatRow(
                    parent = layoutTopAuthors,
                    title = entry.name,
                    badge = "${entry.finishedBooks} / ${entry.totalBooks}",
                    showDivider = idx < stats.topAuthors.lastIndex
                )
            }
        }

        // Top Series
        if (stats.topSeries.isEmpty()) {
            cardTopSeries.visibility = View.GONE
        } else {
            cardTopSeries.visibility = View.VISIBLE
            layoutTopSeries.removeAllViews()
            stats.topSeries.forEachIndexed { idx, entry ->
                addStatRow(
                    parent = layoutTopSeries,
                    title = entry.name,
                    badge = "${entry.finishedBooks} / ${entry.totalBooks}",
                    showDivider = idx < stats.topSeries.lastIndex
                )
            }
        }
    }

    private fun renderHeatmap(stats: ReadingStatsSnapshot) {
        val ctx = context ?: return
        val density = resources.displayMetrics.density
        val entries = stats.last30Days
        val activeDaysCount = entries.count { it.hasActivity }
        val totalMinutes = entries.sumOf { it.minutes }
        val timeLabel = if (totalMinutes >= 60) {
            val h = totalMinutes / 60
            val m = totalMinutes % 60
            if (m > 0) " · $h ч $m м" else " · $h ч"
        } else if (totalMinutes > 0) {
            " · $totalMinutes мин"
        } else ""
        tvHeatmapSummary.text = "$activeDaysCount/30 дн.$timeLabel"

        val goal = stats.dailyGoalMinutes.coerceAtLeast(1)
        val cellGap = (6 * density).toInt()
        val cellHeight = (36 * density).toInt()

        val palette = intArrayOf(
            Color.parseColor("#1AFFFFFF"), // none
            Color.parseColor("#33E5C07B"), // fallback activity
            Color.parseColor("#5CE5C07B"), // < 50%
            Color.parseColor("#A6E5C07B"), // 50-99%
            Color.parseColor("#FFE5C07B")  // >= 100%
        )

        fun colorForEntry(entry: DailyReadingEntry): Int {
            return when {
                entry.minutes >= goal -> palette[4]
                entry.minutes >= (goal * 0.5f) -> palette[3]
                entry.minutes > 0 -> palette[2]
                entry.hasActivity -> palette[1]
                else -> palette[0]
            }
        }

        fun formatDetail(entry: DailyReadingEntry): String {
            return when {
                entry.minutes >= goal -> "${entry.fullDateLabel} · ${entry.minutes} мин (цель выполнена)"
                entry.minutes > 0 -> "${entry.fullDateLabel} · ${entry.minutes} из $goal мин"
                entry.hasActivity -> "${entry.fullDateLabel} · отмечена активность"
                else -> "${entry.fullDateLabel} · нет активности"
            }
        }

        if (selectedHeatmapKey == null && entries.isNotEmpty()) {
            selectedHeatmapKey = entries.last().dayKey
        }
        val selectedEntry = entries.firstOrNull { it.dayKey == selectedHeatmapKey } ?: entries.lastOrNull()
        if (selectedEntry != null) {
            tvHeatmapDetail.text = formatDetail(selectedEntry)
        }

        layoutHeatmapGrid.removeAllViews()
        val cols = 6
        val rows = 5
        for (r in 0 until rows) {
            val rowLayout = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (r < rows - 1) bottomMargin = cellGap
                }
            }
            for (c in 0 until cols) {
                val idx = r * cols + c
                val entry = entries.getOrNull(idx) ?: continue
                val isToday = idx == entries.lastIndex
                val isSelected = entry.dayKey == selectedHeatmapKey
                val cellColor = colorForEntry(entry)
                val goalMet = entry.minutes >= goal

                val cell = TextView(ctx).apply {
                    text = entry.label
                    gravity = Gravity.CENTER
                    textSize = 11f
                    setTypeface(null, if (isToday || isSelected || goalMet) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(
                        when {
                            goalMet -> Color.parseColor("#12141A")
                            entry.minutes >= (goal * 0.5f) -> Color.parseColor("#12141A")
                            isToday || isSelected -> Color.parseColor("#EAECEF")
                            else -> Color.parseColor("#B5BCC7")
                        }
                    )
                    layoutParams = LinearLayout.LayoutParams(0, cellHeight, 1f).apply {
                        if (c < cols - 1) marginEnd = cellGap
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 8f * density
                        setColor(cellColor)
                        when {
                            isSelected -> setStroke((1.8f * density).toInt().coerceAtLeast(2), Color.parseColor("#FFFFFFFF"))
                            isToday -> setStroke((1.4f * density).toInt().coerceAtLeast(1), GlassDialogHelper.GOLD)
                            else -> setStroke((0.6f * density).toInt().coerceAtLeast(1), Color.parseColor("#1FFFFFFF"))
                        }
                    }
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        selectedHeatmapKey = entry.dayKey
                        renderHeatmap(stats)
                    }
                }
                rowLayout.addView(cell)
            }
            layoutHeatmapGrid.addView(rowLayout)
        }

        // Legend
        layoutHeatmapLegend.removeAllViews()
        val tvLess = TextView(ctx).apply {
            text = getString(R.string.stats_heatmap_legend_less)
            textSize = 10f
            setTextColor(GlassDialogHelper.TEXT_SECONDARY)
            setPadding(0, 0, (4 * density).toInt(), 0)
        }
        layoutHeatmapLegend.addView(tvLess)
        val swatchSize = (9 * density).toInt()
        palette.forEachIndexed { idx, color ->
            val swatch = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply {
                    marginEnd = if (idx < palette.lastIndex) (3 * density).toInt() else (4 * density).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 2.5f * density
                    setColor(color)
                }
            }
            layoutHeatmapLegend.addView(swatch)
        }
        val tvMore = TextView(ctx).apply {
            text = getString(R.string.stats_heatmap_legend_more)
            textSize = 10f
            setTextColor(GlassDialogHelper.TEXT_SECONDARY)
        }
        layoutHeatmapLegend.addView(tvMore)
    }

    private fun addStatRow(parent: LinearLayout, title: String, badge: String, showDivider: Boolean) {
        val ctx = context ?: return
        val density = resources.displayMetrics.density
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
        }
        val tvTitle = TextView(ctx).apply {
            text = title
            textSize = 14f
            setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        }
        val tvBadge = TextView(ctx).apply {
            text = badge
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(GlassDialogHelper.GOLD)
            setPadding((10 * density).toInt(), 0, 0, 0)
        }
        row.addView(tvTitle)
        row.addView(tvBadge)
        parent.addView(row)

        if (showDivider) {
            parent.addView(
                View(ctx).apply {
                    setBackgroundColor(ContextCompat.getColor(ctx, R.color.divider))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
                }
            )
        }
    }

    private fun showGoalPickerDialog() {
        val ctx = context ?: return
        val goals = listOf(15, 30, 45, 60, 90)
        val labels = goals.map { "$it минут в день" }
        GlassDialogHelper.showItemsDialog(
            context = ctx,
            title = "Дневная цель чтения",
            items = labels,
            iconRes = R.drawable.ic_stats,
            onSelected = { idx ->
                ReadingStatsManager.setDailyGoalMinutes(ctx, goals[idx])
                loadAndRenderStats()
            }
        )
    }

    private fun showYearlyGoalPickerDialog() {
        val ctx = context ?: return
        val presets = listOf(6, 12, 24, 36, 52)
        val labels = presets.map { "$it книг в год" } + "Указать своё число…"
        GlassDialogHelper.showItemsDialog(
            context = ctx,
            title = "Годовая цель по книгам",
            items = labels,
            iconRes = R.drawable.ic_stats,
            onSelected = { idx ->
                if (idx < presets.size) {
                    ReadingStatsManager.setYearlyGoalBooks(ctx, presets[idx])
                    loadAndRenderStats()
                } else {
                    val current = ReadingStatsManager.getYearlyGoalBooks(ctx)
                    val input = GlassDialogHelper.makeInput(
                        context = ctx,
                        initialText = current.toString(),
                        hint = "Например, 20",
                        inputTypeFlags = InputType.TYPE_CLASS_NUMBER,
                        singleLine = true
                    )
                    GlassDialogHelper.showDialog(
                        context = ctx,
                        title = "Своя цель на год",
                        message = "Сколько книг планируете прочитать за год (1–365)?",
                        iconRes = R.drawable.ic_stats,
                        contentView = input,
                        positiveText = "Сохранить",
                        onPositive = {
                            val parsed = input.text.toString().trim().toIntOrNull()
                            if (parsed == null || parsed !in 1..365) {
                                CustomToast.show(ctx, "Введите число от 1 до 365")
                            } else {
                                ReadingStatsManager.setYearlyGoalBooks(ctx, parsed)
                                loadAndRenderStats()
                            }
                        },
                        negativeText = "Отмена"
                    )
                }
            }
        )
    }
}
