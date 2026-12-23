package com.nightread.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.nightread.app.R
import java.lang.ref.WeakReference
import kotlin.math.hypot
import kotlin.math.min

/**
 * Shared glassmorphic Spinner adapter for NightRead.
 *
 * Replaces Android's native Spinner dropdown popup (ListPopupWindow / DropDownListView)
 * with a lightweight frosted-glass PopupWindow backed by a ScrollView + LinearLayout.
 * This completely eliminates OEM/system neon-magenta listSelector flashes and opaque
 * highlight overlays across all spinners in SettingsBottomSheet and SettingsFragment,
 * while preserving Spinner's existing IDs, adapter API, setSelection(), and listeners.
 */
class GlassSpinnerAdapter<T>(
    context: Context,
    objects: List<T>,
    private val swatchColorProvider: ((Int) -> Int?)? = null,
    private val typefaceProvider: ((T) -> Typeface?)? = null
) : ArrayAdapter<T>(context, R.layout.spinner_item, objects) {

    var textColor: Int = Color.parseColor("#F1F5F9")
    var unselectedTextColor: Int = Color.parseColor("#CBD5E1")
    var selectedTextColor: Int = Color.WHITE
    var activeAccentColor: Int = Color.parseColor("#E5C07B")
    var selectedFillColor: Int = Color.parseColor("#26E5C07B") // 15% translucent gold
    var selectedPressedFillColor: Int = Color.parseColor("#3BE5C07B") // 23% gold on press
    var selectedStrokeColor: Int = Color.parseColor("#99E5C07B") // 60% gold border
    var selectedPressedStrokeColor: Int = Color.parseColor("#CCE5C07B") // 80% gold border on press
    var pressedFillColor: Int = Color.parseColor("#24E5C07B") // 14% warm gold on press
    var spinnerRef: Spinner? = null

    private var ownPopup: PopupWindow? = null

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

    /**
     * Pure StateListDrawable backed strictly by explicit GradientDrawables —
     * no RippleDrawable, no theme attrs (?attr/colorControlHighlight), no OEM selector tinting.
     */
    private fun createRowBackground(context: Context, isSelected: Boolean): Drawable {
        val density = context.resources.displayMetrics.density
        val radiusPx = 9f * density
        val strokeWidthPx = (1f * density).toInt().coerceAtLeast(1)

        val states = StateListDrawable()
        if (isSelected) {
            val pressed = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(selectedPressedFillColor)
                setStroke(strokeWidthPx, selectedPressedStrokeColor)
            }
            val normal = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(selectedFillColor)
                setStroke(strokeWidthPx, selectedStrokeColor)
            }
            states.addState(intArrayOf(android.R.attr.state_pressed), pressed)
            states.addState(intArrayOf(android.R.attr.state_focused), pressed)
            states.addState(intArrayOf(), normal)
        } else {
            val pressed = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(pressedFillColor)
            }
            states.addState(intArrayOf(android.R.attr.state_pressed), pressed)
            states.addState(intArrayOf(android.R.attr.state_focused), pressed)
            states.addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
        return states
    }

    private fun styleRowTextView(tv: TextView, position: Int, isSelected: Boolean) {
        val density = tv.resources.displayMetrics.density
        val hPad = (14 * density).toInt()
        val vPad = (10 * density).toInt()
        tv.minHeight = (42 * density).toInt()
        tv.gravity = Gravity.CENTER_VERTICAL
        tv.isSingleLine = true
        tv.ellipsize = TextUtils.TruncateAt.END
        tv.textSize = 14f
        tv.setTextColor(if (isSelected) selectedTextColor else unselectedTextColor)
        tv.background = createRowBackground(tv.context, isSelected)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            tv.defaultFocusHighlightEnabled = false
        }
        tv.stateListAnimator = null
        val baseTf = getItem(position)?.let { typefaceProvider?.invoke(it) } ?: Typeface.DEFAULT
        tv.typeface = if (isSelected) {
            Typeface.create(baseTf, Typeface.BOLD)
        } else {
            baseTf
        }
        tv.setPaddingRelative(hPad, vPad, hPad, vPad)
        applySwatch(tv, position)
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = super.getView(position, convertView, parent)
        if (view is TextView) {
            view.setTextColor(textColor)
            view.background = ColorDrawable(Color.TRANSPARENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                view.defaultFocusHighlightEnabled = false
            }
            val baseTf = getItem(position)?.let { typefaceProvider?.invoke(it) } ?: Typeface.DEFAULT
            view.typeface = baseTf
            applySwatch(view, position)
        }
        return view
    }

    override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
        // Fallback safety if Android accessibility or anything else ever queries native dropdown list
        (parent as? android.widget.AbsListView)?.apply {
            selector = ColorDrawable(Color.TRANSPARENT)
            setDrawSelectorOnTop(false)
            overScrollMode = View.OVER_SCROLL_NEVER
            cacheColorHint = Color.TRANSPARENT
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
            styleRowTextView(view, position, selectedPos == position)
        }
        return view
    }

    fun dismissPopup() {
        ownPopup?.let { popup ->
            if (popup.isShowing) {
                runCatching { popup.dismiss() }
            }
        }
        ownPopup = null
    }

    fun showCustomDropdown(spinner: Spinner) {
        if (count <= 0 || !spinner.isAttachedToWindow || spinner.width <= 0) return

        // Close any previously open dropdown popup across all spinners
        activePopupRef?.get()?.let { existing ->
            if (existing.isShowing) {
                runCatching { existing.dismiss() }
            }
        }
        activePopupRef = null

        val ctx = spinner.context
        val density = ctx.resources.displayMetrics.density
        val selectedPos = spinner.selectedItemPosition
        val gapPx = (4 * density).toInt()
        val marginPx = (14 * density).toInt()
        val rowGapPx = (2 * density).toInt()
        val maxPopupHeightPx = (360 * density).toInt()
        val minPopupHeightPx = (48 * density).toInt()

        val rootContainer = FrameLayout(ctx).apply {
            val popupBg = ContextCompat.getDrawable(ctx, R.drawable.bg_glass_dropdown_popup)?.mutate()
            if (popupBg != null) {
                background = popupBg
            } else {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f * density
                    setColor(Color.parseColor("#F4141C2E"))
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#94D2E0F2"))
                }
                val pad = (6 * density).toInt()
                setPadding(pad, pad, pad, pad)
            }
            clipChildren = true
            clipToPadding = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                defaultFocusHighlightEnabled = false
            }
        }

        val scrollView = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = false
            clipChildren = true
            clipToPadding = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                defaultFocusHighlightEnabled = false
            }
        }

        val rowsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            clipChildren = true
            clipToPadding = true
        }

        lateinit var popup: PopupWindow
        var selectedRowView: View? = null

        for (i in 0 until count) {
            val isSelected = i == selectedPos
            val itemText = getItem(i)?.toString() ?: ""
            val row = TextView(ctx).apply {
                text = itemText
                isClickable = true
                isFocusable = true
                styleRowTextView(this, i, isSelected)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (i > 0) topMargin = rowGapPx
                }
                setOnClickListener { clickedView ->
                    clickedView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    // Wait a tiny beat so the subtle gold press state is perceptible, then dismiss & select
                    clickedView.post {
                        if (popup.isShowing) {
                            runCatching { popup.dismiss() }
                        }
                        if (spinner.isAttachedToWindow) {
                            spinner.setSelection(i)
                        }
                    }
                }
            }
            if (isSelected) selectedRowView = row
            rowsContainer.addView(row)
        }

        scrollView.addView(rowsContainer)
        rootContainer.addView(
            scrollView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val popupWidth = spinner.width
        val widthSpec = View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        rootContainer.measure(widthSpec, heightSpec)
        val measuredHeight = rootContainer.measuredHeight

        val anchorLoc = IntArray(2)
        spinner.getLocationOnScreen(anchorLoc)
        val visibleFrame = Rect()
        spinner.rootView.getWindowVisibleDisplayFrame(visibleFrame)
        val spaceBelow = (visibleFrame.bottom - (anchorLoc[1] + spinner.height) - gapPx).coerceAtLeast(0)
        val spaceAbove = (anchorLoc[1] - visibleFrame.top - gapPx).coerceAtLeast(0)

        val showBelow = measuredHeight <= spaceBelow - marginPx || spaceBelow >= spaceAbove
        val maxAvailable = (if (showBelow) spaceBelow else spaceAbove) - marginPx
        val desiredHeight = min(measuredHeight, maxPopupHeightPx)
        val popupHeight = min(desiredHeight, maxAvailable.coerceAtLeast(minPopupHeightPx))

        popup = PopupWindow(rootContainer, popupWidth, popupHeight, true).apply {
            isOutsideTouchable = true
            isFocusable = true
            isClippingEnabled = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = 14f * density
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            animationStyle = R.style.NightReadPopupExitAnimation
            setOnDismissListener {
                if (activePopupRef?.get() === this) {
                    activePopupRef = null
                }
                if (ownPopup === this) {
                    ownPopup = null
                }
            }
        }

        ownPopup = popup
        activePopupRef = WeakReference(popup)

        rootContainer.pivotX = popupWidth * 0.5f
        rootContainer.pivotY = if (showBelow) 0f else popupHeight.toFloat()
        rootContainer.scaleX = 0.95f
        rootContainer.scaleY = 0.95f
        rootContainer.alpha = 0f
        rootContainer.translationY = if (showBelow) -6f * density else 6f * density

        val yOffset = if (showBelow) gapPx else -(spinner.height + popupHeight + gapPx)
        popup.showAsDropDown(spinner, 0, yOffset)

        rootContainer.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setInterpolator(android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f))
            .setDuration(190L)
            .start()

        selectedRowView?.let { targetRow ->
            scrollView.post {
                val targetY = (targetRow.top - (scrollView.height - targetRow.height) / 2)
                    .coerceAtLeast(0)
                scrollView.scrollTo(0, targetY)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindCustomPopup(spinner: Spinner) {
        val touchSlop = ViewConfiguration.get(spinner.context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var moved = false

        spinner.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot(event.x - downX, event.y - downY) > touchSlop) {
                        moved = true
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val inside = event.x >= 0f && event.x <= v.width &&
                        event.y >= 0f && event.y <= v.height
                    if (!moved && inside && v.isEnabled) {
                        v.playSoundEffect(SoundEffectConstants.CLICK)
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        showCustomDropdown(spinner)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    moved = false
                    true
                }
                else -> false
            }
        }

        // Prevent leaked PopupWindow if DialogFragment/Fragment closes while dropdown is open
        val previousListener = spinner.getTag(R.id.spinner_detach_listener_tag) as? View.OnAttachStateChangeListener
        previousListener?.let { spinner.removeOnAttachStateChangeListener(it) }
        val detachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                dismissPopup()
            }
        }
        spinner.setTag(R.id.spinner_detach_listener_tag, detachListener)
        spinner.addOnAttachStateChangeListener(detachListener)
    }

    companion object {
        private var activePopupRef: WeakReference<PopupWindow>? = null

        fun applyGlassSpinnerStyle(spinner: Spinner) {
            val ctx = spinner.context
            spinner.backgroundTintList = null
            ViewCompat.setBackgroundTintList(spinner, null)
            spinner.stateListAnimator = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                spinner.defaultFocusHighlightEnabled = false
            }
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
            adapter.bindCustomPopup(spinner)
            return adapter
        }
    }
}
