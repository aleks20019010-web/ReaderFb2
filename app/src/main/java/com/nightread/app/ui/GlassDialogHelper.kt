package com.nightread.app.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.button.MaterialButton
import com.nightread.app.R

/**
 * Shared builder for NightRead's frosted dark glassmorphic dialogs.
 * Mirrors the palette and window styling of dialog_sync_complete.xml.
 */
object GlassDialogHelper {

    val GOLD = Color.parseColor("#E5C07B")
    val DARK_ON_GOLD = Color.parseColor("#12141A")
    val TEXT_PRIMARY = Color.parseColor("#EAECEF")
    val TEXT_SECONDARY = Color.parseColor("#9AA4B2")
    val DANGER = Color.parseColor("#D94A4A")
    val SUCCESS = Color.parseColor("#81C784")
    val WARNING = Color.parseColor("#FFB74D")
    val GLASS_BUTTON_BG = Color.parseColor("#1AFFFFFF")
    val GLASS_BUTTON_STROKE = Color.parseColor("#2EFFFFFF")
    val GLASS_INPUT_BG = Color.parseColor("#260D121F")
    val GLASS_INPUT_STROKE = Color.parseColor("#33FFFFFF")
    val DIVIDER_COLOR = Color.parseColor("#1FFFFFFF")

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    /**
     * Applies transparent window background, dim backdrop, API 31+ blur-behind,
     * and full-width layout to any dialog whose root view carries bg_dialog_glass.
     */
    fun applyGlassWindow(
        dialog: Dialog,
        dimAmount: Float = 0.50f,
        blurRadius: Int = 24
    ) {
        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setDimAmount(dimAmount)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.attributes = window.attributes.apply {
                        blurBehindRadius = blurRadius
                    }
                }
            }
            window.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window.setWindowAnimations(R.style.NightReadDialogAnimation)
        }
    }

    fun makeInput(
        context: Context,
        initialText: String = "",
        hint: String = "",
        inputTypeFlags: Int = InputType.TYPE_CLASS_TEXT,
        singleLine: Boolean = true,
        minLines: Int = 1,
        maxLines: Int = if (singleLine) 1 else 6
    ): EditText {
        val padH = dp(context, 14)
        val padV = dp(context, 12)
        return EditText(context).apply {
            setText(initialText)
            if (initialText.isNotEmpty()) {
                setSelection(initialText.length)
            }
            this.hint = hint
            inputType = inputTypeFlags
            isSingleLine = singleLine
            if (!singleLine) {
                this.minLines = minLines
                this.maxLines = maxLines
                gravity = Gravity.TOP or Gravity.START
            }
            setTextColor(TEXT_PRIMARY)
            setHintTextColor(TEXT_SECONDARY)
            textSize = 15f
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(context, 12f)
                setColor(GLASS_INPUT_BG)
                setStroke(dp(context, 1), GLASS_INPUT_STROKE)
            }
            setPadding(padH, padV, padH, padV)
        }
    }

    fun styleCheckBox(checkBox: CheckBox) {
        checkBox.setTextColor(TEXT_PRIMARY)
        checkBox.buttonTintList = ColorStateList.valueOf(GOLD)
        checkBox.textSize = 14f
    }

    private fun makePrimaryButton(
        context: Context,
        label: String,
        destructive: Boolean
    ): MaterialButton {
        return MaterialButton(context).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            cornerRadius = dp(context, 12)
            backgroundTintList = ColorStateList.valueOf(if (destructive) DANGER else GOLD)
            setTextColor(if (destructive) Color.WHITE else DARK_ON_GOLD)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(context, 46)
            minimumHeight = dp(context, 46)
            strokeWidth = 0
            elevation = 0f
            stateListAnimator = null
            setPadding(dp(context, 16), 0, dp(context, 16), 0)
        }
    }

    private fun makeSecondaryButton(context: Context, label: String): MaterialButton {
        return MaterialButton(context).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setTypeface(null, Typeface.NORMAL)
            cornerRadius = dp(context, 12)
            backgroundTintList = ColorStateList.valueOf(GLASS_BUTTON_BG)
            setTextColor(TEXT_PRIMARY)
            strokeColor = ColorStateList.valueOf(GLASS_BUTTON_STROKE)
            strokeWidth = dp(context, 1)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(context, 46)
            minimumHeight = dp(context, 46)
            elevation = 0f
            stateListAnimator = null
            setPadding(dp(context, 16), 0, dp(context, 16), 0)
        }
    }

    private fun makeTextActionButton(context: Context, label: String): MaterialButton {
        return MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = label
            isAllCaps = false
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(GOLD)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(context, 40)
            minimumHeight = dp(context, 40)
            setPadding(dp(context, 12), 0, dp(context, 12), 0)
        }
    }

    /**
     * Creates a frosted dark glass AlertDialog without showing it yet,
     * allowing custom dismiss/button listeners.
     */
    fun buildDialog(
        context: Context,
        title: String? = null,
        message: String? = null,
        @DrawableRes iconRes: Int = 0,
        iconTint: Int = GOLD,
        contentView: View? = null,
        wrapContentInCard: Boolean = false,
        positiveText: String? = null,
        positiveDestructive: Boolean = false,
        positiveAutoDismiss: Boolean = true,
        onPositive: ((AlertDialog) -> Unit)? = null,
        negativeText: String? = null,
        onNegative: ((AlertDialog) -> Unit)? = null,
        neutralText: String? = null,
        onNeutral: ((AlertDialog) -> Unit)? = null,
        cancelable: Boolean = true,
        onCancel: (() -> Unit)? = null,
        centerHeader: Boolean = iconRes != 0,
        scrollableMessage: Boolean = true
    ): AlertDialog {
        val outer = FrameLayout(context).apply {
            setPadding(dp(context, 22), dp(context, 12), dp(context, 22), dp(context, 12))
        }

        val glassCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(context, R.drawable.bg_dialog_glass)
            setPadding(dp(context, 22), dp(context, 22), dp(context, 22), dp(context, 20))
            gravity = if (centerHeader) Gravity.CENTER_HORIZONTAL else Gravity.START
        }

        if (iconRes != 0) {
            val badge = FrameLayout(context).apply {
                background = ContextCompat.getDrawable(context, R.drawable.bg_dialog_icon_badge)
                layoutParams = LinearLayout.LayoutParams(dp(context, 52), dp(context, 52)).apply {
                    bottomMargin = dp(context, 14)
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            val iv = ImageView(context).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(iconTint)
                layoutParams = FrameLayout.LayoutParams(dp(context, 26), dp(context, 26), Gravity.CENTER)
            }
            badge.addView(iv)
            glassCard.addView(badge)
        }

        if (!title.isNullOrBlank()) {
            val tvTitle = TextView(context).apply {
                text = title
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                setTextColor(TEXT_PRIMARY)
                gravity = if (centerHeader) Gravity.CENTER else Gravity.START
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = if (!message.isNullOrBlank() || contentView != null) dp(context, 10) else dp(context, 18)
                }
            }
            glassCard.addView(tvTitle)
        }

        if (!message.isNullOrBlank()) {
            val tvMessage = TextView(context).apply {
                text = message
                textSize = 14f
                setLineSpacing(0f, 1.22f)
                setTextColor(TEXT_SECONDARY)
                gravity = if (centerHeader && contentView == null) Gravity.CENTER else Gravity.START
            }
            val msgTarget: View = if (scrollableMessage && message.length > 180) {
                NestedScrollView(context).apply {
                    isVerticalScrollBarEnabled = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = if (contentView != null) dp(context, 12) else dp(context, 18)
                    }
                    addView(tvMessage)
                    // Constrain tall dictionary/search text cleanly
                    post {
                        val maxH = (context.resources.displayMetrics.heightPixels * 0.45f).toInt()
                        if (height > maxH) {
                            layoutParams = layoutParams.apply { height = maxH }
                        }
                    }
                }
            } else {
                tvMessage.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = if (contentView != null) dp(context, 12) else dp(context, 18)
                    }
                }
            }
            glassCard.addView(msgTarget)
        }

        if (contentView != null) {
            val contentTarget: View = if (wrapContentInCard) {
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = ContextCompat.getDrawable(context, R.drawable.bg_dialog_stats)
                    setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
                    addView(
                        contentView,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    )
                }
            } else {
                contentView
            }
            glassCard.addView(
                contentTarget,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(context, 18)
                }
            )
        }

        val dialog = AlertDialog.Builder(context)
            .setView(outer)
            .setCancelable(cancelable)
            .create()

        if (onCancel != null) {
            dialog.setOnCancelListener { onCancel() }
        }

        if (!neutralText.isNullOrBlank()) {
            val btnNeutral = makeTextActionButton(context, neutralText).apply {
                setOnClickListener {
                    onNeutral?.invoke(dialog)
                    dialog.dismiss()
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(context, 8)
                }
            }
            glassCard.addView(btnNeutral)
        }

        if (!negativeText.isNullOrBlank() || !positiveText.isNullOrBlank()) {
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }

            if (!negativeText.isNullOrBlank()) {
                val btnNeg = makeSecondaryButton(context, negativeText).apply {
                    setOnClickListener {
                        onNegative?.invoke(dialog)
                        dialog.dismiss()
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        if (!positiveText.isNullOrBlank()) marginEnd = dp(context, 10)
                    }
                }
                btnRow.addView(btnNeg)
            }

            if (!positiveText.isNullOrBlank()) {
                val btnPos = makePrimaryButton(context, positiveText, positiveDestructive).apply {
                    setOnClickListener {
                        onPositive?.invoke(dialog)
                        if (positiveAutoDismiss) {
                            dialog.dismiss()
                        }
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                }
                btnRow.addView(btnPos)
            }

            glassCard.addView(btnRow)
        }

        outer.addView(
            glassCard,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        return dialog
    }

    fun showDialog(
        context: Context,
        title: String? = null,
        message: String? = null,
        @DrawableRes iconRes: Int = 0,
        iconTint: Int = GOLD,
        contentView: View? = null,
        wrapContentInCard: Boolean = false,
        positiveText: String? = null,
        positiveDestructive: Boolean = false,
        positiveAutoDismiss: Boolean = true,
        onPositive: ((AlertDialog) -> Unit)? = null,
        negativeText: String? = null,
        onNegative: ((AlertDialog) -> Unit)? = null,
        neutralText: String? = null,
        onNeutral: ((AlertDialog) -> Unit)? = null,
        cancelable: Boolean = true,
        onCancel: (() -> Unit)? = null,
        centerHeader: Boolean = iconRes != 0
    ): AlertDialog {
        val dialog = buildDialog(
            context = context,
            title = title,
            message = message,
            iconRes = iconRes,
            iconTint = iconTint,
            contentView = contentView,
            wrapContentInCard = wrapContentInCard,
            positiveText = positiveText,
            positiveDestructive = positiveDestructive,
            positiveAutoDismiss = positiveAutoDismiss,
            onPositive = onPositive,
            negativeText = negativeText,
            onNegative = onNegative,
            neutralText = neutralText,
            onNeutral = onNeutral,
            cancelable = cancelable,
            onCancel = onCancel,
            centerHeader = centerHeader
        )
        dialog.show()
        applyGlassWindow(dialog)
        return dialog
    }

    /**
     * Shows a frosted dark glass list picker dialog (for cloud folders, background choices, etc.).
     */
    fun showItemsDialog(
        context: Context,
        title: String,
        items: List<String>,
        @DrawableRes iconRes: Int = 0,
        onSelected: (Int) -> Unit,
        neutralText: String? = null,
        onNeutral: (() -> Unit)? = null,
        negativeText: String = "Отмена"
    ): AlertDialog {
        val listLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val scrollView = NestedScrollView(context).apply {
            addView(listLayout)
        }

        var dialogRef: AlertDialog? = null

        items.forEachIndexed { index, label ->
            val rowRipple = RippleDrawable(
                ColorStateList.valueOf(Color.parseColor("#26E5C07B")),
                null,
                GradientDrawable().apply {
                    cornerRadius = dpF(context, 10f)
                    setColor(Color.WHITE)
                }
            )
            val tv = TextView(context).apply {
                text = label
                textSize = 15f
                setTextColor(TEXT_PRIMARY)
                background = rowRipple
                isClickable = true
                isFocusable = true
                setPadding(dp(context, 12), dp(context, 13), dp(context, 12), dp(context, 13))
                setOnClickListener {
                    dialogRef?.dismiss()
                    onSelected(index)
                }
            }
            listLayout.addView(tv)
            if (index < items.lastIndex) {
                val divider = View(context).apply {
                    setBackgroundColor(DIVIDER_COLOR)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        1
                    )
                }
                listLayout.addView(divider)
            }
        }

        scrollView.post {
            val maxH = (context.resources.displayMetrics.heightPixels * 0.45f).toInt()
            if (scrollView.height > maxH) {
                scrollView.layoutParams = scrollView.layoutParams.apply { height = maxH }
            }
        }

        val dialog = buildDialog(
            context = context,
            title = title,
            iconRes = iconRes,
            contentView = scrollView,
            wrapContentInCard = true,
            neutralText = neutralText,
            onNeutral = onNeutral?.let { cb -> { _: AlertDialog -> cb() } },
            negativeText = negativeText,
            centerHeader = iconRes != 0
        )
        dialogRef = dialog
        dialog.show()
        applyGlassWindow(dialog)
        return dialog
    }

    /**
     * Shows a compact frosted dark glass progress dialog replacing android.app.ProgressDialog.
     */
    fun showProgressDialog(context: Context, message: String): AlertDialog {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
        }
        val spinner = ProgressBar(context).apply {
            indeterminateTintList = ColorStateList.valueOf(GOLD)
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply {
                marginEnd = dp(context, 16)
            }
        }
        val tv = TextView(context).apply {
            text = message
            textSize = 15f
            setTextColor(TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(spinner)
        row.addView(tv)

        val dialog = buildDialog(
            context = context,
            contentView = row,
            cancelable = false,
            centerHeader = false
        )
        // Tighten bottom margin when there are no buttons
        (row.layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = 0
        dialog.show()
        applyGlassWindow(dialog)
        return dialog
    }
}
