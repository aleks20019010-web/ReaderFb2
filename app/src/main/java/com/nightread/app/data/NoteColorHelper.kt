package com.nightread.app.data

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

data class NoteColorTag(
    val key: String,
    val label: String,
    val colorInt: Int
)

object NoteColorHelper {
    val DEFAULT_COLOR: Int = 0xFFE5C07B.toInt()

    val PALETTE: List<NoteColorTag> = listOf(
        NoteColorTag("gold", "Золотой", 0xFFE5C07B.toInt()),
        NoteColorTag("blue", "Голубой", 0xFF64B5F6.toInt()),
        NoteColorTag("green", "Зелёный", 0xFF81C784.toInt()),
        NoteColorTag("pink", "Розовый", 0xFFF48FB1.toInt()),
        NoteColorTag("purple", "Фиолетовый", 0xFFB388FF.toInt())
    )

    fun resolveTag(colorInt: Int): NoteColorTag {
        PALETTE.firstOrNull { it.colorInt == colorInt }?.let { return it }
        // Match legacy yellow default to gold tag
        if (colorInt == 0 || colorInt == 0xFFFFEE58.toInt()) {
            return PALETTE.first()
        }
        val r = Color.red(colorInt)
        val g = Color.green(colorInt)
        val b = Color.blue(colorInt)
        return PALETTE.minByOrNull { tag ->
            val dr = r - Color.red(tag.colorInt)
            val dg = g - Color.green(tag.colorInt)
            val db = b - Color.blue(tag.colorInt)
            dr * dr + dg * dg + db * db
        } ?: PALETTE.first()
    }

    fun normalizeColor(colorInt: Int): Int {
        return if (colorInt == 0 || colorInt == 0xFFFFEE58.toInt()) DEFAULT_COLOR else colorInt
    }

    fun labelFor(colorInt: Int): String = resolveTag(colorInt).label

    fun buildColorPickerRow(
        context: Context,
        initialColor: Int,
        swatchSizeDp: Int = 28,
        onColorSelected: (Int) -> Unit
    ): LinearLayout {
        val density = context.resources.displayMetrics.density
        val containerSizePx = ((swatchSizeDp + 10) * density).toInt()
        val dotSizePx = (swatchSizeDp * density).toInt()
        val ringStrokePx = (2f * density).toInt().coerceAtLeast(2)
        val dotStrokePx = (1.1f * density).toInt().coerceAtLeast(1)
        val spacingPx = (6 * density).toInt()

        var selectedTag = resolveTag(initialColor)
        val rings = mutableListOf<Pair<NoteColorTag, View>>()

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun updateSelectionUi() {
            rings.forEach { (tag, ringView) ->
                ringView.visibility = if (tag.key == selectedTag.key) View.VISIBLE else View.INVISIBLE
            }
        }

        PALETTE.forEachIndexed { index, tag ->
            val frame = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(containerSizePx, containerSizePx).apply {
                    if (index < PALETTE.lastIndex) {
                        marginEnd = spacingPx
                    }
                }
                contentDescription = tag.label
                isClickable = true
                isFocusable = true
            }

            val ring = View(context).apply {
                layoutParams = FrameLayout.LayoutParams(containerSizePx, containerSizePx, Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(ringStrokePx, tag.colorInt)
                }
            }

            val dot = View(context).apply {
                layoutParams = FrameLayout.LayoutParams(dotSizePx, dotSizePx, Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(tag.colorInt)
                    setStroke(dotStrokePx, Color.parseColor("#66FFFFFF"))
                }
            }

            frame.addView(ring)
            frame.addView(dot)
            rings.add(tag to ring)

            frame.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                selectedTag = tag
                updateSelectionUi()
                onColorSelected(tag.colorInt)
            }

            row.addView(frame)
        }

        updateSelectionUi()
        return row
    }
}
