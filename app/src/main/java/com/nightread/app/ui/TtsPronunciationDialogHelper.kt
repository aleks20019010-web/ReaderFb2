package com.nightread.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.NestedScrollView
import com.nightread.app.R
import com.nightread.app.data.TtsPronunciationManager
import com.nightread.app.data.TtsPronunciationRule

object TtsPronunciationDialogHelper {

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun formatRuleCountLabel(count: Int): String {
        val mod10 = count % 10
        val mod100 = count % 100
        val noun = when {
            count == 0 -> "правил"
            mod10 == 1 && mod100 != 11 -> "правило"
            mod10 in 2..4 && mod100 !in 12..14 -> "правила"
            else -> "правил"
        }
        return "$count $noun • ударения, имена и термины"
    }

    fun showDictionaryDialog(
        context: Context,
        onRulesUpdated: () -> Unit = {}
    ): AlertDialog {
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val scrollView = NestedScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            addView(listContainer)
        }

        lateinit var dialogRef: AlertDialog

        fun rebuildList() {
            listContainer.removeAllViews()
            val rules = TtsPronunciationManager.getRules(context)
            if (rules.isEmpty()) {
                val tvEmpty = TextView(context).apply {
                    text = "Пока нет правил.\nДобавьте слова, имена или аббревиатуры, которые диктор читает неверно — например: «Гарри» → «Га́рри» или «А. С.» → «Александр Сергеевич»."
                    textSize = 13.5f
                    setLineSpacing(0f, 1.25f)
                    setTextColor(GlassDialogHelper.TEXT_SECONDARY)
                    gravity = Gravity.CENTER
                    setPadding(dp(context, 8), dp(context, 18), dp(context, 8), dp(context, 18))
                }
                listContainer.addView(tvEmpty)
            } else {
                rules.forEachIndexed { index, rule ->
                    val rowBg = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dpF(context, 12f)
                        setColor(if (rule.enabled) Color.parseColor("#18FFFFFF") else Color.parseColor("#0AFFFFFF"))
                        setStroke(dp(context, 1), Color.parseColor("#24FFFFFF"))
                    }
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = rowBg
                        setPadding(dp(context, 10), dp(context, 8), dp(context, 6), dp(context, 8))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (index < rules.lastIndex) bottomMargin = dp(context, 8)
                        }
                    }

                    val checkBox = CheckBox(context).apply {
                        isChecked = rule.enabled
                        buttonTintList = ColorStateList.valueOf(GlassDialogHelper.GOLD)
                        setOnClickListener {
                            TtsPronunciationManager.toggleRule(context, rule.id)
                            rebuildList()
                            onRulesUpdated()
                        }
                    }
                    row.addView(checkBox)

                    val textCol = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        isClickable = true
                        isFocusable = true
                        setPadding(dp(context, 4), dp(context, 2), dp(context, 6), dp(context, 2))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        setOnClickListener {
                            showEditRuleDialog(context, rule) {
                                rebuildList()
                                onRulesUpdated()
                            }
                        }
                    }

                    val arrowTarget = rule.replacement.ifBlank { "пропустить" }
                    val tvRule = TextView(context).apply {
                        text = "${rule.pattern}  →  $arrowTarget"
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(
                            if (rule.enabled) GlassDialogHelper.TEXT_PRIMARY else GlassDialogHelper.TEXT_SECONDARY
                        )
                    }
                    val metaParts = buildList {
                        add(if (rule.matchWholeWord) "Целое слово" else "Фрагмент")
                        add(if (rule.ignoreCase) "без регистра" else "с регистром")
                    }.joinToString(" • ")
                    val tvMeta = TextView(context).apply {
                        text = metaParts
                        textSize = 11.5f
                        setTextColor(GlassDialogHelper.TEXT_SECONDARY)
                        setPadding(0, dp(context, 2), 0, 0)
                    }
                    textCol.addView(tvRule)
                    textCol.addView(tvMeta)
                    row.addView(textCol)

                    val btnDelete = ImageButton(context).apply {
                        setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
                        imageTintList = ColorStateList.valueOf(Color.parseColor("#FF8A80"))
                        background = null
                        contentDescription = "Удалить правило"
                        setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
                        setOnClickListener {
                            TtsPronunciationManager.deleteRule(context, rule.id)
                            rebuildList()
                            onRulesUpdated()
                        }
                    }
                    row.addView(btnDelete)

                    listContainer.addView(row)
                }
            }

            scrollView.post {
                val maxH = (context.resources.displayMetrics.heightPixels * 0.44f).toInt()
                val lp = scrollView.layoutParams
                if (lp != null) {
                    if (scrollView.height > maxH) {
                        lp.height = maxH
                        scrollView.layoutParams = lp
                    } else if (rules.isEmpty() && lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        scrollView.layoutParams = lp
                    }
                }
            }
        }

        rebuildList()

        dialogRef = GlassDialogHelper.buildDialog(
            context = context,
            title = "Словарь произношения",
            message = "Заменяет слова и имена только при озвучке — текст книги на экране не меняется.",
            iconRes = R.drawable.ic_headphones,
            contentView = scrollView,
            wrapContentInCard = true,
            positiveText = "+ Добавить",
            positiveAutoDismiss = false,
            onPositive = {
                showEditRuleDialog(context, null) {
                    rebuildList()
                    onRulesUpdated()
                }
            },
            negativeText = "Готово"
        )
        dialogRef.show()
        GlassDialogHelper.applyGlassWindow(dialogRef)
        return dialogRef
    }

    fun showEditRuleDialog(
        context: Context,
        existing: TtsPronunciationRule?,
        onSaved: () -> Unit
    ): AlertDialog {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val tvPatternLabel = TextView(context).apply {
            text = "Слово или фраза в книге"
            textSize = 12.5f
            setTextColor(GlassDialogHelper.TEXT_SECONDARY)
            setPadding(0, 0, 0, dp(context, 4))
        }
        val etPattern = GlassDialogHelper.makeInput(
            context = context,
            initialText = existing?.pattern.orEmpty(),
            hint = "Например: Гарри"
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 12)
            }
        }

        val tvReplacementLabel = TextView(context).apply {
            text = "Как произносить (оставьте пустым, чтобы пропустить)"
            textSize = 12.5f
            setTextColor(GlassDialogHelper.TEXT_SECONDARY)
            setPadding(0, 0, 0, dp(context, 4))
        }
        val etReplacement = GlassDialogHelper.makeInput(
            context = context,
            initialText = existing?.replacement.orEmpty(),
            hint = "Например: Га́рри"
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 10)
            }
        }

        val cbWholeWord = CheckBox(context).apply {
            text = "Только целое слово"
            isChecked = existing?.matchWholeWord ?: true
            GlassDialogHelper.styleCheckBox(this)
        }
        val cbIgnoreCase = CheckBox(context).apply {
            text = "Не учитывать регистр"
            isChecked = existing?.ignoreCase ?: true
            GlassDialogHelper.styleCheckBox(this)
        }

        container.addView(tvPatternLabel)
        container.addView(etPattern)
        container.addView(tvReplacementLabel)
        container.addView(etReplacement)
        container.addView(cbWholeWord)
        container.addView(cbIgnoreCase)

        val dialog = GlassDialogHelper.buildDialog(
            context = context,
            title = if (existing == null) "Новое правило" else "Редактировать правило",
            iconRes = R.drawable.ic_headphones,
            contentView = container,
            wrapContentInCard = false,
            positiveText = if (existing == null) "Добавить" else "Сохранить",
            positiveAutoDismiss = false,
            onPositive = { dlg ->
                val rawPattern = etPattern.text?.toString()?.trim().orEmpty()
                if (rawPattern.isEmpty()) {
                    etPattern.error = "Введите слово или фразу"
                    etPattern.requestFocus()
                    return@buildDialog
                }
                val rule = (existing ?: TtsPronunciationRule(pattern = rawPattern, replacement = "")).copy(
                    pattern = rawPattern,
                    replacement = etReplacement.text?.toString()?.trim().orEmpty(),
                    matchWholeWord = cbWholeWord.isChecked,
                    ignoreCase = cbIgnoreCase.isChecked,
                    enabled = existing?.enabled ?: true
                )
                TtsPronunciationManager.upsertRule(context, rule)
                dlg.dismiss()
                onSaved()
            },
            negativeText = "Отмена"
        )
        dialog.show()
        GlassDialogHelper.applyGlassWindow(dialog)
        return dialog
    }
}
