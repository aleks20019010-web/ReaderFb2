package com.nightread.app.ui

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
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

    private lateinit var layoutWeekChart: LinearLayout
    private lateinit var cardTopAuthors: View
    private lateinit var layoutTopAuthors: LinearLayout
    private lateinit var cardTopSeries: View
    private lateinit var layoutTopSeries: LinearLayout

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

        layoutWeekChart = view.findViewById(R.id.layoutWeekChart)
        cardTopAuthors = view.findViewById(R.id.cardTopAuthors)
        layoutTopAuthors = view.findViewById(R.id.layoutTopAuthors)
        cardTopSeries = view.findViewById(R.id.cardTopSeries)
        layoutTopSeries = view.findViewById(R.id.layoutTopSeries)

        btnEditDailyGoal.setOnClickListener { showGoalPickerDialog() }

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
}
