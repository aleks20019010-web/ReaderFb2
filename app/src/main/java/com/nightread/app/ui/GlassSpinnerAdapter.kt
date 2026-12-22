package com.nightread.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.nightread.app.R

/**
 * Shared glassmorphic Spinner adapter for NightRead.
 * Keeps dropdown rows translucent over the frosted glass popup, highlights the
 * selected option with a frosted gold pill, and supports optional color swatches
 * and custom font previews.
 */
class GlassSpinnerAdapter<T>(
    context: Context,
    objects: List<T>,
    private val swatchColorProvider: ((Int) -> Int?)? = null,
    private val typefaceProvider: ((T) -> Typeface?)? = null
) : ArrayAdapter<T>(context, R.layout.spinner_item, objects) {

    var textColor: Int = Color.parseColor("#F1F5F9")
    var unselectedTextColor: Int = Color.parseColor("#94A3B8")
    var selectedTextColor: Int = Color.WHITE
    var activeAccentColor: Int = Color.parseColor("#E5C07B")
    var selectedFillColor: Int = Color.parseColor("#26E5C07B") // 15% translucent gold fill
    var selectedStrokeColor: Int = Color.parseColor("#99E5C07B") // 60% opacity gold border
    var rippleColor: Int = Color.parseColor("#2AE5C07B")
    var spinnerRef: Spinner? = null

    init {
        setDropDownViewResource(R.layout.spinner_dropdown_item)
    }

    private fun applySwatch(tv: TextView, position: Int) {
        val color = swatchColorProvider?.invoke(position)
        if (color != null) {
            val density = tv.resources.displayMetrics.density
            val sizePx = (14 * density).toInt()
            val strokePx = (1.2f * density).toInt().coerceAtLeast(1)
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(sizePx, sizePx)
                setColor(color)
                setStroke(strokePx, Color.parseColor("#55FFFFFF"))
            }
            tv.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null)
            tv.compoundDrawablePadding = (10 * density).toInt()
        } else {
            tv.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null)
        }
    }

    private fun createRowBackground(context: Context, isSelected: Boolean): Drawable {
        val density = context.resources.displayMetrics.density
        val radiusPx = 8f * density
        val strokeWidthPx = (1f * density).toInt().coerceAtLeast(1)

        val content = if (isSelected) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(selectedFillColor)
                setStroke(strokeWidthPx, selectedStrokeColor)
            }
        } else {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(Color.TRANSPARENT)
            }
        }

        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.WHITE)
        }

        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = super.getView(position, convertView, parent)
        if (view is TextView) {
            view.setTextColor(textColor)
            view.background = ColorDrawable(Color.TRANSPARENT)
            val baseTf = getItem(position)?.let { typefaceProvider?.invoke(it) } ?: Typeface.DEFAULT
            view.typeface = baseTf
            applySwatch(view, position)
        }
        return view
    }

    override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
        // 1. Strip OEM (e.g. MIUI/HyperOS neon magenta) and Material selector completely from the dropdown ListView
        (parent as? android.widget.AbsListView)?.apply {
            selector = ColorDrawable(Color.TRANSPARENT)
            setDrawSelectorOnTop(false)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        (parent as? android.widget.ListView)?.apply {
            divider = null
            dividerHeight = 0
        }

        val view = super.getDropDownView(position, convertView, parent)
        if (view is TextView) {
            val selectedPos = spinnerRef?.selectedItemPosition
                ?: (parent as? android.widget.AdapterView<*>)?.selectedItemPosition
                ?: -1
            val isSelected = selectedPos == position

            // 2. High contrast styling: Pure white bold text on frosted translucent gold pill, soft slate for unselected
            view.setTextColor(if (isSelected) selectedTextColor else unselectedTextColor)
            view.background = createRowBackground(view.context, isSelected)

            val baseTf = getItem(position)?.let { typefaceProvider?.invoke(it) } ?: Typeface.DEFAULT
            view.typeface = if (isSelected) {
                Typeface.create(baseTf, Typeface.BOLD)
            } else {
                baseTf
            }

            // Ensure proper inner padding is preserved after setting dynamic background
            val density = view.resources.displayMetrics.density
            val hPad = (14 * density).toInt()
            val vPad = (10 * density).toInt()
            view.setPaddingRelative(hPad, vPad, hPad, vPad)

            applySwatch(view, position)
        }
        return view
    }

    companion object {
        fun applyGlassSpinnerStyle(spinner: Spinner) {
            val ctx = spinner.context
            spinner.backgroundTintList = null
            ViewCompat.setBackgroundTintList(spinner, null)
            ContextCompat.getDrawable(ctx, R.drawable.bg_glass_spinner)?.mutate()?.let {
                spinner.background = it
            }
            ContextCompat.getDrawable(ctx, R.drawable.bg_glass_dropdown_popup)?.mutate()?.let {
                spinner.setPopupBackgroundDrawable(it)
            }
        }

        fun <T> attach(
            spinner: Spinner,
            items: List<T>,
            swatchColorProvider: ((Int) -> Int?)? = null,
            typefaceProvider: ((T) -> Typeface?)? = null
        ): GlassSpinnerAdapter<T> {
            applyGlassSpinnerStyle(spinner)
            val adapter = GlassSpinnerAdapter(
                context = spinner.context,
                objects = items,
                swatchColorProvider = swatchColorProvider,
                typefaceProvider = typefaceProvider
            ).apply {
                spinnerRef = spinner
            }
            spinner.adapter = adapter
            return adapter
        }
    }
}
