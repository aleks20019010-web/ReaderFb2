package com.nightread.app.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.cardview.widget.CardView
import androidx.fragment.app.DialogFragment
import android.transition.AutoTransition
import android.transition.TransitionManager
import com.nightread.app.R
import com.nightread.app.data.ReaderTtsManager
import com.nightread.app.data.ReadingTimeEstimator
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.TtsPronunciationManager
import com.nightread.app.data.TtsVoiceOption

class SettingsBottomSheet : DialogFragment() {

    private var rootContentView: View? = null
    private var expandedSectionIndex: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Use custom style for dialog styling (dimming, floating window, etc.)
        setStyle(STYLE_NORMAL, R.style.SettingsDialogStyle)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        // Inflate the compact XML layout
        return inflater.inflate(R.layout.bottom_sheet_settings, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val context = requireContext()
        rootContentView = view

        // Enable closing by tapping outside
        dialog?.setCanceledOnTouchOutside(true)

        // 1. Header Navigation Buttons
        view.findViewById<ImageButton>(R.id.btnClose).setOnClickListener {
            dismiss()
        }

        // Shared Glass Chip Helpers
        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)

        fun styleGlassChip(chip: View, selected: Boolean) {
            val tv = chip.findViewWithTag<TextView>("chip_label")
            chip.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 11f * density
                if (selected) {
                    setColor(Color.parseColor("#2EE5C07B"))
                    setStroke(strokePx, Color.parseColor("#E5C07B"))
                } else {
                    setColor(Color.parseColor("#CC1C253B"))
                    setStroke(strokePx, Color.parseColor("#38E5C07B"))
                }
            }
            tv?.setTextColor(Color.parseColor(if (selected) "#F3D69B" else "#CBD5E1"))
            tv?.setTypeface(tv.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }

        fun createGlassChip(
            label: String,
            swatchColor: Int? = null,
            previewTypeface: Typeface? = null
        ): LinearLayout {
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                val hPad = (12 * density).toInt()
                val vPad = (8 * density).toInt()
                setPadding(hPad, vPad, hPad, vPad)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (8 * density).toInt()
                }
            }
            if (swatchColor != null) {
                val dotSize = (12 * density).toInt()
                val dot = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                        marginEnd = (7 * density).toInt()
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(swatchColor)
                        setStroke(strokePx, Color.parseColor("#66FFFFFF"))
                    }
                }
                chip.addView(dot)
            }
            val tv = TextView(context).apply {
                tag = "chip_label"
                text = label
                textSize = 12.5f
                maxLines = 1
                if (previewTypeface != null) {
                    typeface = previewTypeface
                }
            }
            chip.addView(tv)
            return chip
        }

        fun scrollChipIntoView(hsv: HorizontalScrollView?, chip: View?) {
            if (hsv == null || chip == null) return
            hsv.post {
                val targetX = (chip.left - (hsv.width - chip.width) / 2).coerceAtLeast(0)
                hsv.smoothScrollTo(targetX, 0)
            }
        }

        // 2. Font Selection Dropdown — all 10 Cyrillic-supported fonts (9 bundled TTFs + Georgia)
        val fontOptions = listOf(
            "Merriweather",
            "Literata",
            "Lora",
            "EB Garamond",
            "PT Serif",
            "Spectral",
            "Georgia",
            "Roboto",
            "Roboto Condensed",
            "Monospace"
        )
        val fontDisplayLabels = listOf(
            "Merriweather",
            "Literata",
            "Lora",
            "EB Garamond",
            "PT Serif",
            "Spectral",
            "Georgia",
            "Roboto",
            "Roboto Condensed",
            "JetBrains Mono"
        )
        fun normalizeFontOption(raw: String): String {
            return when (raw.trim().lowercase()) {
                "merriweather" -> "Merriweather"
                "literata" -> "Literata"
                "lora" -> "Lora"
                "eb garamond", "eb_garamond", "garamond" -> "EB Garamond"
                "pt serif", "pt_serif" -> "PT Serif"
                "spectral" -> "Spectral"
                "georgia", "serif", "times new roman" -> "Georgia"
                "roboto condensed", "sans-serif-condensed" -> "Roboto Condensed"
                "roboto", "sansserif", "sans-serif", "default", "opendyslexic" -> "Roboto"
                "monospace", "jetbrains mono", "jetbrains_mono" -> "Monospace"
                else -> "Merriweather"
            }
        }
        val fontTypefaceCache = mutableMapOf<String, Typeface>()
        fun resolvePreviewTypeface(fontName: String): Typeface {
            return fontTypefaceCache.getOrPut(fontName) {
                val resId = when (fontName) {
                    "Merriweather" -> R.font.merriweather
                    "Literata" -> R.font.literata
                    "Lora" -> R.font.lora
                    "EB Garamond" -> R.font.eb_garamond
                    "PT Serif" -> R.font.pt_serif
                    "Spectral" -> R.font.spectral
                    "Roboto" -> R.font.roboto
                    "Roboto Condensed" -> R.font.roboto_condensed
                    "Monospace" -> R.font.jetbrains_mono
                    else -> 0
                }
                if (resId != 0) {
                    runCatching {
                        androidx.core.content.res.ResourcesCompat.getFont(context, resId)
                    }.getOrNull() ?: if (fontName == "Monospace") Typeface.MONOSPACE else Typeface.SERIF
                } else {
                    Typeface.SERIF
                }
            }
        }
        val spinnerFont = view.findViewById<Spinner>(R.id.spinnerFont)
        val currentFontNormalized = normalizeFontOption(SettingsManager.getFontFamily(context))
        val initialFontIdx = fontOptions.indexOf(currentFontNormalized).coerceAtLeast(0)
        var lastConfirmedFontIdx = initialFontIdx
        spinnerFont?.let { spinner ->
            GlassSpinnerAdapter.attach(
                spinner = spinner,
                items = fontDisplayLabels,
                typefaceProvider = { label ->
                    val idx = fontDisplayLabels.indexOf(label)
                    val key = fontOptions.getOrElse(idx) { "Merriweather" }
                    resolvePreviewTypeface(key)
                }
            )
            spinner.setSelection(initialFontIdx, false)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, itemView: View?, position: Int, id: Long) {
                    if (position == lastConfirmedFontIdx) return
                    lastConfirmedFontIdx = position
                    val fontKey = fontOptions.getOrNull(position) ?: return
                    if (normalizeFontOption(SettingsManager.getFontFamily(context)) != fontKey) {
                        SettingsManager.setFontFamily(context, fontKey)
                        applyThemeColors(SettingsManager.getReadingTheme(context), view)
                    }
                    refreshAccordionSummaries()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        // 3. Font Size (SeekBar + Quick Stepper Buttons on main menu)
        val tvFontSizeValue = view.findViewById<TextView>(R.id.tvFontSizeValue)
        val tvQuickFontSize = view.findViewById<TextView>(R.id.tvQuickFontSize)
        val btnQuickFontMinus = view.findViewById<TextView>(R.id.btnQuickFontMinus)
        val btnQuickFontPlus = view.findViewById<TextView>(R.id.btnQuickFontPlus)
        val seekBarFontSize = view.findViewById<SeekBar>(R.id.seekBarFontSize)
        val currentFontSize = SettingsManager.getFontSize(context).toInt().coerceIn(14, 28)
        tvFontSizeValue.text = "$currentFontSize sp"
        tvQuickFontSize?.text = "$currentFontSize"
        seekBarFontSize.progress = (currentFontSize - 14).coerceIn(0, 14)
        var lastFontSizeProgress = seekBarFontSize.progress
        fun applyFontSizeFromQuick(delta: Int, anchor: View) {
            val next = (SettingsManager.getFontSize(context).toInt() + delta).coerceIn(14, 28)
            anchor.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            SettingsManager.setFontSize(context, next.toFloat())
            tvFontSizeValue.text = "$next sp"
            tvQuickFontSize?.text = "$next"
            seekBarFontSize.progress = (next - 14).coerceIn(0, 14)
            lastFontSizeProgress = seekBarFontSize.progress
        }
        btnQuickFontMinus?.setOnClickListener { applyFontSizeFromQuick(-1, it) }
        btnQuickFontPlus?.setOnClickListener { applyFontSizeFromQuick(+1, it) }
        seekBarFontSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val newSize = progress + 14
                tvFontSizeValue.text = "$newSize sp"
                tvQuickFontSize?.text = "$newSize"
                if (fromUser) {
                    SettingsManager.setFontSize(context, newSize.toFloat())
                    if (progress != lastFontSizeProgress) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastFontSizeProgress = progress
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 4. Font Weight (SeekBar)
        val tvFontWeightValue = view.findViewById<TextView>(R.id.tvFontWeightValue)
        val seekBarFontWeight = view.findViewById<SeekBar>(R.id.seekBarFontWeight)
        
        fun getWeightLabel(weight: Int): String {
            return when (weight) {
                in 100..174 -> "Сверхтонкий ($weight)"
                in 175..249 -> "Тонкий ($weight)"
                in 250..324 -> "Лёгкий ($weight)"
                in 325..374 -> "Книжный ($weight)"
                in 375..424 -> "Обычный ($weight)"
                in 425..474 -> "Литературный ($weight)"
                in 475..524 -> "Средний ($weight)"
                in 525..574 -> "Умеренный ($weight)"
                in 575..649 -> "Полужирный ($weight)"
                in 650..749 -> "Жирный ($weight)"
                in 750..824 -> "Очень жирный ($weight)"
                else -> "Тяжёлый ($weight)"
            }
        }

        val currentWeight = SettingsManager.getFontWeightAsInt(context).coerceIn(100, 900)
        tvFontWeightValue?.text = getWeightLabel(currentWeight)
        seekBarFontWeight?.max = 80
        seekBarFontWeight?.progress = ((currentWeight - 100) / 10).coerceIn(0, 80)
        var lastHapticBucket = (seekBarFontWeight?.progress ?: 30) / 5
        seekBarFontWeight?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val weightValue = (progress * 10) + 100
                tvFontWeightValue?.text = getWeightLabel(weightValue)
                if (fromUser) {
                    SettingsManager.setFontWeight(context, weightValue.toString())
                    val bucket = progress / 5
                    if (bucket != lastHapticBucket) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastHapticBucket = bucket
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 5. Theme Selection Spinner
        val themeKeys = listOf("light", "dark", "sepia", "sepia_contrast", "amoled")
        val themeNames = mapOf(
            "light" to "День",
            "dark" to "Ночь",
            "sepia" to "Сепия",
            "sepia_contrast" to "Контраст",
            "amoled" to "AMOLED"
        )
        val themeSwatches = mapOf(
            "light" to Color.parseColor("#FFFFFF"),
            "dark" to Color.parseColor("#181A20"),
            "sepia" to Color.parseColor("#F4ECD8"),
            "sepia_contrast" to Color.parseColor("#E8D8B5"),
            "amoled" to Color.parseColor("#000000")
        )
        val themeLabels = themeKeys.map { themeNames[it] ?: it }
        val spinnerTheme = view.findViewById<Spinner>(R.id.spinnerTheme)
        val currentTheme = SettingsManager.getReadingTheme(context)
        fun selectThemeSpinner(selectedKey: String) {
            val idx = themeKeys.indexOf(selectedKey).coerceAtLeast(0)
            if (spinnerTheme != null && spinnerTheme.selectedItemPosition != idx) {
                spinnerTheme.setSelection(idx, false)
            }
        }
        var isBindingTheme = true
        spinnerTheme?.let { spinner ->
            GlassSpinnerAdapter.attach(
                spinner = spinner,
                items = themeLabels,
                swatchColorProvider = { idx -> themeSwatches[themeKeys.getOrNull(idx)] }
            )
            spinner.setSelection(themeKeys.indexOf(currentTheme).coerceAtLeast(0), false)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, itemView: View?, position: Int, id: Long) {
                    if (isBindingTheme) return
                    val key = themeKeys.getOrNull(position) ?: return
                    if (key != SettingsManager.getReadingTheme(context)) {
                        SettingsManager.setReadingTheme(context, key)
                        applyThemeColors(key, view)
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        isBindingTheme = false

        // 5b. Page Flip Animation Selection Spinner
        val animKeys = listOf("curl", "slide", "fade", "depth", "zoom", "none")
        val animNames = mapOf(
            "curl" to "3D лист",
            "slide" to "Слайд",
            "fade" to "Плавная",
            "depth" to "Глубина",
            "zoom" to "Масштаб",
            "none" to "Нет"
        )
        val animLabels = animKeys.map { animNames[it] ?: it }
        val spinnerAnimation = view.findViewById<Spinner>(R.id.spinnerAnimation)
        val currentAnim = SettingsManager.getPageAnimation(context)
        var isBindingAnimation = true
        spinnerAnimation?.let { spinner ->
            GlassSpinnerAdapter.attach(spinner = spinner, items = animLabels)
            spinner.setSelection(animKeys.indexOf(currentAnim).coerceAtLeast(0), false)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, itemView: View?, position: Int, id: Long) {
                    if (isBindingAnimation) return
                    val key = animKeys.getOrNull(position) ?: return
                    if (key != SettingsManager.getPageAnimation(context)) {
                        SettingsManager.setPageAnimation(context, key)
                        refreshAccordionSummaries()
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        isBindingAnimation = false

        // 5c. Text Alignment Selection Spinner
        val alignKeys = listOf("justify", "left", "center", "right")
        val alignNames = mapOf(
            "justify" to "По ширине",
            "left" to "По левому",
            "center" to "По центру",
            "right" to "По правому"
        )
        val alignLabels = alignKeys.map { alignNames[it] ?: it }
        val spinnerAlignment = view.findViewById<Spinner>(R.id.spinnerAlignment)
        val currentAlign = SettingsManager.getTextAlignment(context)
        var isBindingAlignment = true
        spinnerAlignment?.let { spinner ->
            GlassSpinnerAdapter.attach(spinner = spinner, items = alignLabels)
            spinner.setSelection(alignKeys.indexOf(currentAlign).coerceAtLeast(0), false)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, itemView: View?, position: Int, id: Long) {
                    if (isBindingAlignment) return
                    val key = alignKeys.getOrNull(position) ?: return
                    if (key != SettingsManager.getTextAlignment(context)) {
                        SettingsManager.setTextAlignment(context, key)
                        refreshAccordionSummaries()
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        isBindingAlignment = false



        // 7c. Auto-Brightness Switch
        val switchAutoBrightness = view.findViewById<SwitchCompat>(R.id.switchAutoBrightness)
        switchAutoBrightness?.isChecked = SettingsManager.isAutoBrightnessEnabled(context)
        switchAutoBrightness?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isAutoBrightnessEnabled(context)) {
                SettingsManager.setAutoBrightnessEnabled(context, isChecked)
                (activity as? BookReaderActivity)?.onAutoBrightnessSettingChanged(isChecked)
            }
        }

        // 7c_2. Extra Dim Switch & Intensity Hookup
        val switchExtraDim = view.findViewById<SwitchCompat>(R.id.switchExtraDim)
        val layoutExtraDimIntensity = view.findViewById<LinearLayout>(R.id.layoutExtraDimIntensity)
        val tvExtraDimIntensityValue = view.findViewById<TextView>(R.id.tvExtraDimIntensityValue)
        val seekBarExtraDimIntensity = view.findViewById<SeekBar>(R.id.seekBarExtraDimIntensity)

        val initialExtraDimEnabled = SettingsManager.isExtraDimEnabled(context)
        switchExtraDim.isChecked = initialExtraDimEnabled
        layoutExtraDimIntensity.visibility = if (initialExtraDimEnabled) View.VISIBLE else View.GONE

        val initialExtraDimIntensity = SettingsManager.getExtraDimIntensity(context)
        tvExtraDimIntensityValue.text = "$initialExtraDimIntensity%"
        seekBarExtraDimIntensity.progress = initialExtraDimIntensity

        switchExtraDim.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isExtraDimEnabled(context)) {
                SettingsManager.setExtraDimEnabled(context, isChecked)
                layoutExtraDimIntensity.visibility = if (isChecked) View.VISIBLE else View.GONE
            }
        }

        seekBarExtraDimIntensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvExtraDimIntensityValue.text = "$progress%"
                if (fromUser) {
                    SettingsManager.setExtraDimIntensity(context, progress)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 7c_3. Warm Night Filter Switch, Intensity & Presets
        val switchAmberFilter = view.findViewById<SwitchCompat>(R.id.switchAmberFilter)
        val layoutAmberFilterIntensity = view.findViewById<LinearLayout>(R.id.layoutAmberFilterIntensity)
        val tvAmberFilterIntensityValue = view.findViewById<TextView>(R.id.tvAmberFilterIntensityValue)
        val seekBarAmberFilterIntensity = view.findViewById<SeekBar>(R.id.seekBarAmberFilterIntensity)
        val btnWarmSoft = view.findViewById<TextView>(R.id.btnWarmSoft)
        val btnWarmEvening = view.findViewById<TextView>(R.id.btnWarmEvening)
        val btnWarmNight = view.findViewById<TextView>(R.id.btnWarmNight)

        fun updateWarmPresetStyles(intensity: Int) {
            val isDark = SettingsManager.getReadingTheme(context).let { it == "dark" || it == "contrast" || it == "amoled" }
            val isSepia = SettingsManager.getReadingTheme(context).let { it == "sepia" || it == "sepia_contrast" }
            val activeBg = when {
                isDark -> Color.parseColor("#E5C07B")
                isSepia -> Color.parseColor("#B87A2A")
                else -> Color.parseColor("#1D4ED8")
            }
            val activeText = if (isDark) Color.parseColor("#12141A") else Color.WHITE
            val idleBg = when {
                isDark -> Color.parseColor("#1C253B")
                isSepia -> Color.parseColor("#EFE3C8")
                else -> Color.parseColor("#F1F5F9")
            }
            val idleStroke = when {
                isDark -> Color.parseColor("#33FFFFFF")
                isSepia -> Color.parseColor("#335B4636")
                else -> Color.parseColor("#22000000")
            }
            val idleText = when {
                isDark -> Color.parseColor("#CBD2DF")
                isSepia -> Color.parseColor("#5B4636")
                else -> Color.parseColor("#475569")
            }
            fun stylePill(tv: TextView?, active: Boolean) {
                if (tv == null) return
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f
                    setColor(if (active) activeBg else idleBg)
                    if (!active) setStroke(2, idleStroke)
                }
                tv.setTextColor(if (active) activeText else idleText)
            }
            stylePill(btnWarmSoft, intensity in 15..35)
            stylePill(btnWarmEvening, intensity in 36..62)
            stylePill(btnWarmNight, intensity >= 63)
        }

        val initialAmberEnabled = SettingsManager.isAmberFilterEnabled(context)
        val initialAmberIntensity = SettingsManager.getAmberFilterIntensity(context)
        switchAmberFilter?.isChecked = initialAmberEnabled
        layoutAmberFilterIntensity?.visibility = if (initialAmberEnabled) View.VISIBLE else View.GONE
        tvAmberFilterIntensityValue?.text = "$initialAmberIntensity%"
        seekBarAmberFilterIntensity?.progress = initialAmberIntensity
        updateWarmPresetStyles(initialAmberIntensity)

        fun applyWarmPreset(value: Int) {
            SettingsManager.setAmberFilterEnabled(context, true)
            SettingsManager.setAmberFilterIntensity(context, value)
            switchAmberFilter?.isChecked = true
            layoutAmberFilterIntensity?.visibility = View.VISIBLE
            seekBarAmberFilterIntensity?.progress = value
            tvAmberFilterIntensityValue?.text = "$value%"
            updateWarmPresetStyles(value)
        }

        btnWarmSoft?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            applyWarmPreset(25)
        }
        btnWarmEvening?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            applyWarmPreset(50)
        }
        btnWarmNight?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            applyWarmPreset(75)
        }

        switchAmberFilter?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isAmberFilterEnabled(context)) {
                SettingsManager.setAmberFilterEnabled(context, isChecked)
                layoutAmberFilterIntensity?.visibility = if (isChecked) View.VISIBLE else View.GONE
                if (isChecked && SettingsManager.getAmberFilterIntensity(context) <= 0) {
                    applyWarmPreset(30)
                }
            }
        }

        seekBarAmberFilterIntensity?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvAmberFilterIntensityValue?.text = "$progress%"
                updateWarmPresetStyles(progress)
                if (fromUser) {
                    SettingsManager.setAmberFilterIntensity(context, progress)
                    if (progress == 0 && SettingsManager.isAmberFilterEnabled(context)) {
                        SettingsManager.setAmberFilterEnabled(context, false)
                    } else if (progress > 0 && !SettingsManager.isAmberFilterEnabled(context)) {
                        SettingsManager.setAmberFilterEnabled(context, true)
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 7d. Sleep Timer Switches & Seekbar Hookup
        val switchSleepTimer = view.findViewById<SwitchCompat>(R.id.switchSleepTimer)
        val layoutSleepTimerDuration = view.findViewById<LinearLayout>(R.id.layoutSleepTimerDuration)
        val tvSleepTimerValue = view.findViewById<TextView>(R.id.tvSleepTimerValue)
        val seekBarSleepTimer = view.findViewById<SeekBar>(R.id.seekBarSleepTimer)
        val switchShakeToExtend = view.findViewById<SwitchCompat>(R.id.switchShakeToExtend)
        val layoutShakeToExtend = view.findViewById<RelativeLayout>(R.id.layoutShakeToExtend)

        val initialSleepTimerEnabled = SettingsManager.isSleepTimerEnabled(context)
        switchSleepTimer.isChecked = initialSleepTimerEnabled
        layoutSleepTimerDuration.visibility = if (initialSleepTimerEnabled) View.VISIBLE else View.GONE
        layoutShakeToExtend.visibility = if (initialSleepTimerEnabled) View.VISIBLE else View.GONE

        val initialDuration = SettingsManager.getSleepTimerDuration(context).coerceAtLeast(5)
        tvSleepTimerValue.text = "$initialDuration мин"
        seekBarSleepTimer.progress = initialDuration

        switchSleepTimer.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isSleepTimerEnabled(context)) {
                SettingsManager.setSleepTimerEnabled(context, isChecked)
                layoutSleepTimerDuration.visibility = if (isChecked) View.VISIBLE else View.GONE
                layoutShakeToExtend.visibility = if (isChecked) View.VISIBLE else View.GONE
            }
        }

        seekBarSleepTimer.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val duration = progress.coerceAtLeast(5)
                tvSleepTimerValue.text = "$duration мин"
                if (fromUser) {
                    SettingsManager.setSleepTimerDuration(context, duration)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        val initialShake = SettingsManager.isShakeToExtendEnabled(context)
        switchShakeToExtend.isChecked = initialShake
        switchShakeToExtend.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isShakeToExtendEnabled(context)) {
                SettingsManager.setShakeToExtendEnabled(context, isChecked)
            }
        }

        // 7e. Line Spacing SeekBar Hookup
        val tvLineSpacingValue = view.findViewById<TextView>(R.id.tvLineSpacingValue)
        val seekBarLineSpacing = view.findViewById<SeekBar>(R.id.seekBarLineSpacing)
        
        val currentLineSpacing = SettingsManager.getLineSpacing(context)
        tvLineSpacingValue.text = String.format("%.1f", currentLineSpacing)
        seekBarLineSpacing.progress = ((currentLineSpacing - 1.0f) * 10).toInt().coerceIn(0, 10)
        var lastLineSpacingProgress = seekBarLineSpacing.progress
        
        seekBarLineSpacing.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val newSpacing = 1.0f + (progress / 10f)
                tvLineSpacingValue.text = String.format("%.1f", newSpacing)
                if (fromUser) {
                    SettingsManager.setLineSpacing(context, newSpacing)
                    if (progress != lastLineSpacingProgress) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastLineSpacingProgress = progress
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 7e_2. Side Margins SeekBar Hookup (4..40 dp)
        val tvSideMarginsValue = view.findViewById<TextView>(R.id.tvSideMarginsValue)
        val seekBarSideMargins = view.findViewById<SeekBar>(R.id.seekBarSideMargins)
        val currentMargins = SettingsManager.getSideMarginsDp(context)
        tvSideMarginsValue?.text = "$currentMargins dp"
        seekBarSideMargins?.progress = (currentMargins - 4).coerceIn(0, 36)
        var lastMarginsProgress = seekBarSideMargins?.progress ?: 8
        seekBarSideMargins?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val dpVal = (progress + 4).coerceIn(4, 40)
                tvSideMarginsValue?.text = "$dpVal dp"
                if (fromUser) {
                    SettingsManager.setSideMarginsDp(context, dpVal)
                    if (progress != lastMarginsProgress) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastMarginsProgress = progress
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 7e_3. Paragraph Indent SeekBar Hookup (0..32 dp)
        val tvParagraphIndentValue = view.findViewById<TextView>(R.id.tvParagraphIndentValue)
        val seekBarParagraphIndent = view.findViewById<SeekBar>(R.id.seekBarParagraphIndent)
        val currentIndent = SettingsManager.getParagraphIndent(context).coerceIn(0, 32)
        tvParagraphIndentValue?.text = if (currentIndent == 0) "Нет" else "$currentIndent dp"
        seekBarParagraphIndent?.progress = currentIndent
        var lastIndentProgress = currentIndent
        seekBarParagraphIndent?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val indentDp = progress.coerceIn(0, 32)
                tvParagraphIndentValue?.text = if (indentDp == 0) "Нет" else "$indentDp dp"
                if (fromUser) {
                    SettingsManager.setParagraphIndent(context, indentDp)
                    if (indentDp != lastIndentProgress) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastIndentProgress = indentDp
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 7e_3b. Letter Spacing SeekBar Hookup (-0.05..0.25 em, step 0.01)
        val tvLetterSpacingValue = view.findViewById<TextView>(R.id.tvLetterSpacingValue)
        val seekBarLetterSpacing = view.findViewById<SeekBar>(R.id.seekBarLetterSpacing)
        val currentLetterSpacing = SettingsManager.getLetterSpacing(context).coerceIn(-0.05f, 0.25f)
        tvLetterSpacingValue?.text = String.format(java.util.Locale.US, "%.2f em", currentLetterSpacing)
        seekBarLetterSpacing?.progress = kotlin.math.round((currentLetterSpacing + 0.05f) * 100f).toInt().coerceIn(0, 30)
        var lastLetterSpacingProgress = seekBarLetterSpacing?.progress ?: 5
        seekBarLetterSpacing?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val emVal = ((-0.05f + progress * 0.01f)).coerceIn(-0.05f, 0.25f)
                val rounded = kotlin.math.round(emVal * 100f) / 100f
                tvLetterSpacingValue?.text = String.format(java.util.Locale.US, "%.2f em", rounded)
                if (fromUser) {
                    SettingsManager.setLetterSpacing(context, rounded)
                    if (progress != lastLetterSpacingProgress) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastLetterSpacingProgress = progress
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 7e_3c. Word Spacing SeekBar Hookup (-0.10..0.60 em, step 0.02)
        val tvWordSpacingValue = view.findViewById<TextView>(R.id.tvWordSpacingValue)
        val seekBarWordSpacing = view.findViewById<SeekBar>(R.id.seekBarWordSpacing)
        val currentWordSpacing = SettingsManager.getWordSpacing(context).coerceIn(-0.10f, 0.60f)
        tvWordSpacingValue?.text = String.format(java.util.Locale.US, "%.2f em", currentWordSpacing)
        seekBarWordSpacing?.progress = kotlin.math.round((currentWordSpacing + 0.10f) / 0.02f).toInt().coerceIn(0, 35)
        var lastWordSpacingProgress = seekBarWordSpacing?.progress ?: 5
        seekBarWordSpacing?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val emVal = (-0.10f + progress * 0.02f).coerceIn(-0.10f, 0.60f)
                val rounded = kotlin.math.round(emVal * 100f) / 100f
                tvWordSpacingValue?.text = String.format(java.util.Locale.US, "%.2f em", rounded)
                if (fromUser) {
                    SettingsManager.setWordSpacing(context, rounded)
                    if (progress != lastWordSpacingProgress) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastWordSpacingProgress = progress
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 7e_4. Hyphenation Switch Hookup
        val switchHyphenation = view.findViewById<SwitchCompat>(R.id.switchHyphenation)
        switchHyphenation?.isChecked = SettingsManager.isHyphenationEnabled(context)
        switchHyphenation?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isHyphenationEnabled(context)) {
                SettingsManager.setHyphenationEnabled(context, isChecked)
            }
        }

        // 7e_5. Smooth Auto-Scroll Switch & Speed SeekBar Hookup (5..90 sec/page)
        val switchAutoScroll = view.findViewById<SwitchCompat>(R.id.switchAutoScroll)
        val layoutAutoScrollSpeed = view.findViewById<LinearLayout>(R.id.layoutAutoScrollSpeed)
        val tvAutoScrollSpeedValue = view.findViewById<TextView>(R.id.tvAutoScrollSpeedValue)
        val seekBarAutoScrollSpeed = view.findViewById<SeekBar>(R.id.seekBarAutoScrollSpeed)

        val initialAutoScroll = SettingsManager.isAutoScrollEnabled(context)
        switchAutoScroll?.isChecked = initialAutoScroll
        layoutAutoScrollSpeed?.visibility = if (initialAutoScroll) View.VISIBLE else View.GONE

        val initialAutoScrollSec = SettingsManager.getAutoScrollSecondsPerPage(context).coerceIn(5, 90)
        tvAutoScrollSpeedValue?.text = "$initialAutoScrollSec с"
        seekBarAutoScrollSpeed?.progress = (initialAutoScrollSec - 5).coerceIn(0, 85)
        var lastAutoScrollProgress = seekBarAutoScrollSpeed?.progress ?: 13

        switchAutoScroll?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isAutoScrollEnabled(context)) {
                SettingsManager.setAutoScrollEnabled(context, isChecked)
                layoutAutoScrollSpeed?.visibility = if (isChecked) View.VISIBLE else View.GONE
            }
        }

        seekBarAutoScrollSpeed?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val sec = (progress + 5).coerceIn(5, 90)
                tvAutoScrollSpeedValue?.text = "$sec с"
                if (fromUser) {
                    SettingsManager.setAutoScrollSecondsPerPage(context, sec)
                    if (progress != lastAutoScrollProgress) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastAutoScrollProgress = progress
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 8. Color Scheme Circle Buttons Hookup
        val btnThemeLight = view.findViewById<FrameLayout>(R.id.btnThemeLight)
        val btnThemeSepia = view.findViewById<FrameLayout>(R.id.btnThemeSepia)
        val btnThemeDark = view.findViewById<FrameLayout>(R.id.btnThemeDark)

        btnThemeSepia.visibility = View.VISIBLE

        btnThemeLight.isEnabled = true
        btnThemeLight.alpha = 1.0f
        btnThemeSepia.isEnabled = true
        btnThemeSepia.alpha = 1.0f
        btnThemeDark.isEnabled = true
        btnThemeDark.alpha = 1.0f

        btnThemeLight.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (SettingsManager.getReadingTheme(context) != "light") {
                SettingsManager.setReadingTheme(context, "light")
                applyThemeColors("light", view)
            }
            selectThemeSpinner("light")
        }

        btnThemeSepia.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (SettingsManager.getReadingTheme(context) != "sepia") {
                SettingsManager.setReadingTheme(context, "sepia")
                applyThemeColors("sepia", view)
            }
            selectThemeSpinner("sepia")
        }

        btnThemeDark.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (SettingsManager.getReadingTheme(context) != "dark") {
                SettingsManager.setReadingTheme(context, "dark")
                applyThemeColors("dark", view)
            }
            selectThemeSpinner("dark")
        }

        // 9. Bedtime Mode Quick Preset Card Click Listener
        val cardBedtimeMode = view.findViewById<androidx.cardview.widget.CardView>(R.id.cardBedtimeMode)
        cardBedtimeMode.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            
            // Apply settings values
            SettingsManager.setReadingTheme(context, "dark")
            SettingsManager.setExtraDimEnabled(context, true)
            SettingsManager.setExtraDimIntensity(context, 30)
            SettingsManager.setSleepTimerEnabled(context, true)
            SettingsManager.setSleepTimerDuration(context, 30)
            
            // Sync local UI controls
            selectThemeSpinner("dark")
            applyThemeColors("dark", view)
            
            // Extra Dim Controls
            switchExtraDim.isChecked = true
            layoutExtraDimIntensity.visibility = View.VISIBLE
            tvExtraDimIntensityValue.text = "30%"
            seekBarExtraDimIntensity.progress = 30

            // Warm Night Filter Controls
            SettingsManager.setAmberFilterEnabled(context, true)
            SettingsManager.setAmberFilterIntensity(context, 40)
            switchAmberFilter?.isChecked = true
            layoutAmberFilterIntensity?.visibility = View.VISIBLE
            tvAmberFilterIntensityValue?.text = "40%"
            seekBarAmberFilterIntensity?.progress = 40
            updateWarmPresetStyles(40)
            
            // Sleep Timer Controls
            switchSleepTimer.isChecked = true
            layoutSleepTimerDuration.visibility = View.VISIBLE
            layoutShakeToExtend.visibility = View.VISIBLE
            tvSleepTimerValue.text = "30 мин"
            seekBarSleepTimer.progress = 30
            
            // Notify user
            CustomToast.show(
                context,
                context.getString(R.string.bedtime_mode_activated),
                Toast.LENGTH_SHORT
            )
        }

        // 7f. Haptic Feedback control
        val switchHapticFeedback = view.findViewById<SwitchCompat>(R.id.switchHapticFeedback)
        switchHapticFeedback.isChecked = SettingsManager.isHapticFeedbackEnabled(context)
        switchHapticFeedback.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isHapticFeedbackEnabled(context)) {
                SettingsManager.setHapticFeedbackEnabled(context, isChecked)
                if (isChecked) {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                }
            }
        }

        // 7g. Silent Mode & Status Bar controls (inside Reading Info card)
        val switchStatusBarQuick = view.findViewById<SwitchCompat>(R.id.switchStatusBarQuick)
        val switchStatusBarTimeLeft = view.findViewById<SwitchCompat>(R.id.switchStatusBarTimeLeft)
        val tvReadingPaceValue = view.findViewById<TextView>(R.id.tvReadingPaceValue)
        val btnResetReadingPace = view.findViewById<TextView>(R.id.btnResetReadingPace)

        fun updateReadingPaceLabel() {
            val wpm = ReadingTimeEstimator.charsPerMinuteToWpm(SettingsManager.getReadingCharsPerMinute(context))
            tvReadingPaceValue?.text = context.getString(R.string.reading_pace_format, wpm)
        }
        updateReadingPaceLabel()

        switchStatusBarQuick?.isChecked = SettingsManager.isStatusBarEnabled(context)
        switchStatusBarTimeLeft?.isChecked = SettingsManager.isStatusBarShowTimeLeftEnabled(context)

        switchStatusBarQuick?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isStatusBarEnabled(context)) {
                SettingsManager.setStatusBarEnabled(context, isChecked)
            }
        }
        switchStatusBarTimeLeft?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isStatusBarShowTimeLeftEnabled(context)) {
                SettingsManager.setStatusBarShowTimeLeftEnabled(context, isChecked)
            }
        }
        btnResetReadingPace?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            SettingsManager.resetReadingCharsPerMinute(context)
            updateReadingPaceLabel()
            CustomToast.show(context, context.getString(R.string.reading_pace_reset_done), Toast.LENGTH_SHORT)
        }
        val switchSilentMode = view.findViewById<SwitchCompat>(R.id.switchSilentMode)
        switchSilentMode.isChecked = SettingsManager.isSilentModeEnabled(context)
        switchSilentMode.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isSilentModeEnabled(context)) {
                SettingsManager.setSilentModeEnabled(context, isChecked)
                if (isChecked) {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                }
            }
        }

        val switchFootnotePopup = view.findViewById<SwitchCompat>(R.id.switchFootnotePopup)
        switchFootnotePopup?.isChecked = SettingsManager.isFootnotePopupEnabled(context)
        switchFootnotePopup?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isFootnotePopupEnabled(context)) {
                SettingsManager.setFootnotePopupEnabled(context, isChecked)
            }
        }

        val switchImageZoom = view.findViewById<SwitchCompat>(R.id.switchImageZoom)
        switchImageZoom?.isChecked = SettingsManager.isImageZoomEnabled(context)
        switchImageZoom?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isImageZoomEnabled(context)) {
                SettingsManager.setImageZoomEnabled(context, isChecked)
            }
        }

        val tapZoneKeys = listOf(
            SettingsManager.TAP_ZONE_CLASSIC,
            SettingsManager.TAP_ZONE_ONE_HAND,
            SettingsManager.TAP_ZONE_NEXT_EVERYWHERE,
            SettingsManager.TAP_ZONE_DISABLED
        )
        val tapZoneLabels = listOf(
            context.getString(R.string.tap_zone_classic),
            context.getString(R.string.tap_zone_one_hand),
            context.getString(R.string.tap_zone_next_everywhere),
            context.getString(R.string.tap_zone_disabled)
        )
        val tapZoneDescs = listOf(
            context.getString(R.string.tap_zone_classic_desc),
            context.getString(R.string.tap_zone_one_hand_desc),
            context.getString(R.string.tap_zone_next_everywhere_desc),
            context.getString(R.string.tap_zone_disabled_desc)
        )
        val spinnerTapZone = view.findViewById<Spinner>(R.id.spinnerTapZone)
        val tvTapZoneDesc = view.findViewById<TextView>(R.id.tvTapZoneDesc)
        val currentTapZone = SettingsManager.getTapZoneScheme(context)
        val initialTapZoneIdx = tapZoneKeys.indexOf(currentTapZone).coerceAtLeast(0)
        tvTapZoneDesc?.text = tapZoneDescs.getOrElse(initialTapZoneIdx) { "" }
        var isBindingTapZone = true
        spinnerTapZone?.let { spinner ->
            GlassSpinnerAdapter.attach(spinner = spinner, items = tapZoneLabels)
            spinner.setSelection(initialTapZoneIdx, false)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, itemView: View?, position: Int, id: Long) {
                    val key = tapZoneKeys.getOrElse(position) { return }
                    tvTapZoneDesc?.text = tapZoneDescs.getOrElse(position) { "" }
                    if (isBindingTapZone) return
                    if (key != SettingsManager.getTapZoneScheme(context)) {
                        SettingsManager.setTapZoneScheme(context, key)
                        refreshAccordionSummaries()
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        isBindingTapZone = false

        // 11. TTS Settings (Voice Spinner, Speed, Pitch, Highlight Toggle & Color)
        val spinnerTtsVoice = view.findViewById<Spinner>(R.id.spinnerTtsVoice)
        fun bindTtsVoiceSpinner(voices: List<TtsVoiceOption>) {
            val spinner = spinnerTtsVoice ?: return
            val savedVoice = SettingsManager.getTtsVoiceName(context)
            val options = mutableListOf("" to "По умолчанию")
            voices.forEach { option -> options.add(option.name to option.label) }
            val labels = options.map { it.second }
            val activeIdx = options.indexOfFirst { it.first == savedVoice }.let { if (it >= 0) it else 0 }
            var lastConfirmedIdx = activeIdx
            GlassSpinnerAdapter.attach(spinner = spinner, items = labels)
            spinner.setSelection(activeIdx, false)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, itemView: View?, position: Int, id: Long) {
                    if (position == lastConfirmedIdx) return
                    lastConfirmedIdx = position
                    val voiceName = options.getOrNull(position)?.first ?: return
                    if (voiceName != SettingsManager.getTtsVoiceName(context)) {
                        SettingsManager.setTtsVoiceName(context, voiceName)
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        bindTtsVoiceSpinner(emptyList())

        ReaderTtsManager.loadAvailableVoices(context) { voices: List<TtsVoiceOption> ->
            if (!isAdded || this@SettingsBottomSheet.view == null) return@loadAvailableVoices
            bindTtsVoiceSpinner(voices)
        }

        val tvTtsSpeedValue = view.findViewById<TextView>(R.id.tvTtsSpeedValue)
        val seekBarTtsSpeed = view.findViewById<SeekBar>(R.id.seekBarTtsSpeed)
        val initialTtsSpeed = SettingsManager.getTtsSpeechRate(context)
        tvTtsSpeedValue?.text = ReaderTtsManager.formatSpeedLabel(initialTtsSpeed)
        seekBarTtsSpeed?.progress = kotlin.math.round((initialTtsSpeed - 0.75f) / 0.05f).toInt().coerceIn(0, 25)
        var lastTtsSpeedProgress = seekBarTtsSpeed?.progress ?: 5
        seekBarTtsSpeed?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val rate = (0.75f + progress * 0.05f).coerceIn(0.75f, 2.0f)
                tvTtsSpeedValue?.text = ReaderTtsManager.formatSpeedLabel(rate)
                if (fromUser) {
                    SettingsManager.setTtsSpeechRate(context, rate)
                    if (progress != lastTtsSpeedProgress) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastTtsSpeedProgress = progress
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        val tvTtsPitchValue = view.findViewById<TextView>(R.id.tvTtsPitchValue)
        val seekBarTtsPitch = view.findViewById<SeekBar>(R.id.seekBarTtsPitch)
        val initialTtsPitch = SettingsManager.getTtsPitch(context)
        tvTtsPitchValue?.text = ReaderTtsManager.formatPitchLabel(initialTtsPitch)
        seekBarTtsPitch?.progress = kotlin.math.round((initialTtsPitch - 0.7f) / 0.05f).toInt().coerceIn(0, 14)
        var lastTtsPitchProgress = seekBarTtsPitch?.progress ?: 6
        seekBarTtsPitch?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pitch = (0.7f + progress * 0.05f).coerceIn(0.7f, 1.4f)
                tvTtsPitchValue?.text = ReaderTtsManager.formatPitchLabel(pitch)
                if (fromUser) {
                    SettingsManager.setTtsPitch(context, pitch)
                    if (progress != lastTtsPitchProgress) {
                        seekBar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        lastTtsPitchProgress = progress
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        val switchTtsHighlight = view.findViewById<SwitchCompat>(R.id.switchTtsHighlight)
        val layoutTtsHighlightColors = view.findViewById<LinearLayout>(R.id.layoutTtsHighlightColors)
        val initialTtsHighlightEnabled = SettingsManager.isTtsHighlightEnabled(context)
        switchTtsHighlight?.isChecked = initialTtsHighlightEnabled
        layoutTtsHighlightColors?.visibility = if (initialTtsHighlightEnabled) View.VISIBLE else View.GONE
        switchTtsHighlight?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isTtsHighlightEnabled(context)) {
                SettingsManager.setTtsHighlightEnabled(context, isChecked)
                layoutTtsHighlightColors?.visibility = if (isChecked) View.VISIBLE else View.GONE
            }
        }

        val ttsColorButtons = listOf(
            "gold" to Triple(R.id.btnTtsColorGold, R.id.ringTtsColorGold, "#E5C07B"),
            "blue" to Triple(R.id.btnTtsColorBlue, R.id.ringTtsColorBlue, "#64B5F6"),
            "green" to Triple(R.id.btnTtsColorGreen, R.id.ringTtsColorGreen, "#81C784"),
            "purple" to Triple(R.id.btnTtsColorPurple, R.id.ringTtsColorPurple, "#B388FF")
        )
        ttsColorButtons.forEach { (colorKey, triple) ->
            view.findViewById<FrameLayout>(triple.first)?.setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                if (SettingsManager.getTtsHighlightColor(context) != colorKey) {
                    SettingsManager.setTtsHighlightColor(context, colorKey)
                    applyThemeColors(SettingsManager.getReadingTheme(context), view)
                }
            }
        }

        // 11b. Smart TTS Sleep Fade-Out & Stop at Chapter End Quick-Access Card
        val switchTtsFadeOut = view.findViewById<SwitchCompat>(R.id.switchTtsFadeOut)
        switchTtsFadeOut?.isChecked = SettingsManager.isTtsSleepFadeOutEnabled(context)
        switchTtsFadeOut?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isTtsSleepFadeOutEnabled(context)) {
                SettingsManager.setTtsSleepFadeOutEnabled(context, isChecked)
            }
        }

        val switchTtsStopChapterEnd = view.findViewById<SwitchCompat>(R.id.switchTtsStopChapterEnd)
        switchTtsStopChapterEnd?.isChecked = SettingsManager.isTtsStopAtChapterEndEnabled(context)
        switchTtsStopChapterEnd?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isTtsStopAtChapterEndEnabled(context)) {
                SettingsManager.setTtsStopAtChapterEndEnabled(context, isChecked)
            }
        }

        val switchTtsSmartCleanup = view.findViewById<SwitchCompat>(R.id.switchTtsSmartCleanup)
        switchTtsSmartCleanup?.isChecked = SettingsManager.isTtsSmartCleanupEnabled(context)
        switchTtsSmartCleanup?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != SettingsManager.isTtsSmartCleanupEnabled(context)) {
                SettingsManager.setTtsSmartCleanupEnabled(context, isChecked)
            }
        }

        val tvTtsPronunciationDictDesc = view.findViewById<TextView>(R.id.tvTtsPronunciationDictDesc)
        fun refreshPronunciationDictCount() {
            val enabledCount = TtsPronunciationManager.getRules(context).count { it.enabled }
            tvTtsPronunciationDictDesc?.text = TtsPronunciationDialogHelper.formatRuleCountLabel(enabledCount)
        }
        refreshPronunciationDictCount()

        view.findViewById<View>(R.id.rowTtsPronunciationDict)?.setOnClickListener {
            TtsPronunciationDialogHelper.showDictionaryDialog(context) {
                refreshPronunciationDictCount()
            }
        }

        // Apply initial colors based on current theme
        applyThemeColors(currentTheme, view)

        // Wire iOS-style main menu -> sub-screen navigation
        setupAccordionSections(view)
        refreshAccordionSummaries()
    }

    private fun setupAccordionSections(rootView: View) {
        val scrollSettings = rootView.findViewById<ScrollView>(R.id.scrollSettings)
        val container = rootView.findViewById<LinearLayout>(R.id.layoutAccordionContainer) ?: return
        val mainMenu = rootView.findViewById<View>(R.id.layoutSettingsMainMenu)
        val btnBack = rootView.findViewById<ImageButton>(R.id.btnSettingsBack)
        val tvTitle = rootView.findViewById<TextView>(R.id.tvSettingsTitle)
        val cardQuick = rootView.findViewById<View>(R.id.cardQuickControls)
        val contentColumn = rootView.findViewById<ViewGroup>(R.id.settingsContentColumn)
        val defaultTitle = getString(R.string.drawer_settings)

        data class SectionViews(
            val title: String,
            val card: CardView?,
            val header: View?,
            val content: View?
        )

        val sections = listOf(
            SectionViews(
                "Вид и свет",
                rootView.findViewById(R.id.cardSectionLight),
                rootView.findViewById(R.id.headerSectionLight),
                rootView.findViewById(R.id.contentSectionLight)
            ),
            SectionViews(
                "Текст и вёрстка",
                rootView.findViewById(R.id.cardSectionText),
                rootView.findViewById(R.id.headerSectionText),
                rootView.findViewById(R.id.contentSectionText)
            ),
            SectionViews(
                "Управление и экран",
                rootView.findViewById(R.id.cardSectionControls),
                rootView.findViewById(R.id.headerSectionControls),
                rootView.findViewById(R.id.contentSectionControls)
            ),
            SectionViews(
                "Озвучка и сон",
                rootView.findViewById(R.id.cardSectionAudio),
                rootView.findViewById(R.id.headerSectionAudio),
                rootView.findViewById(R.id.contentSectionAudio)
            )
        )

        // Consistent dark glass + muted gold border on the 4 main menu tiles
        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)
        val tileStroke = Color.parseColor("#45E5C07B")
        val tileFill = Color.parseColor("#EB182135")
        sections.forEach { s ->
            s.card?.setCardBackgroundColor(tileFill)
            s.card?.foreground = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(Color.TRANSPARENT)
                setStroke(strokePx, tileStroke)
            }
        }
        btnBack?.imageTintList = ColorStateList.valueOf(Color.parseColor("#E5C07B"))

        fun computeDialogWidth(): Int {
            val metrics = resources.displayMetrics
            val d = metrics.density
            val maxAllowed = (metrics.widthPixels - (24 * d).toInt()).coerceAtLeast(260)
            return (metrics.widthPixels * 0.72)
                .toInt()
                .coerceIn((280 * d).toInt().coerceAtMost(maxAllowed), (360 * d).toInt())
                .coerceAtMost(maxAllowed)
        }

        fun applyExactHeight() {
            val sv = scrollSettings ?: return
            val col = contentColumn ?: return
            val cardRoot = rootView.findViewById<CardView>(R.id.settingsCardRoot) ?: return
            val waveBg = cardRoot.findViewWithTag<View>("liquid_wave_bg")
            if (!isAdded || this@SettingsBottomSheet.view == null) return

            val metrics = resources.displayMetrics
            val d = metrics.density
            val dialogWidth = computeDialogWidth()
            val topOffsetPx = (60 * d).toInt()
            val bottomMarginPx = (28 * d).toInt()
            val maxTotalHeight = (metrics.heightPixels - topOffsetPx - bottomMarginPx)
                .coerceAtLeast((300 * d).toInt())

            // Measure fixed top chrome (header + divider + optional quick strip + vertical paddings)
            val innerWidth = (dialogWidth - col.paddingLeft - col.paddingRight).coerceAtLeast(1)
            val widthExact = View.MeasureSpec.makeMeasureSpec(innerWidth, View.MeasureSpec.EXACTLY)
            val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

            var fixedHeight = col.paddingTop + col.paddingBottom
            for (i in 0 until col.childCount) {
                val child = col.getChildAt(i)
                if (child === sv || child.visibility == View.GONE) continue
                val mlp = child.layoutParams as? ViewGroup.MarginLayoutParams
                val topM = mlp?.topMargin ?: 0
                val botM = mlp?.bottomMargin ?: 0
                child.measure(widthExact, unspecified)
                fixedHeight += child.measuredHeight + topM + botM
            }

            // Measure active ScrollView content directly (never trust stale post-transition heights)
            container.measure(widthExact, unspecified)
            val contentHeight = container.measuredHeight
            val maxScrollHeight = (maxTotalHeight - fixedHeight).coerceAtLeast((180 * d).toInt())
            val scrollHeight = contentHeight.coerceAtMost(maxScrollHeight)

            val svLp = sv.layoutParams
            val targetSvLpHeight = if (contentHeight > maxScrollHeight) maxScrollHeight else ViewGroup.LayoutParams.WRAP_CONTENT
            if (svLp.height != targetSvLpHeight) {
                svLp.height = targetSvLpHeight
                sv.layoutParams = svLp
            }

            val exactTotalHeight = (fixedHeight + scrollHeight).coerceAtMost(maxTotalHeight)

            // Sync waveBg, cardRoot, and floating Dialog window immediately (both grow AND shrink)
            waveBg?.let { bg ->
                val bgLp = bg.layoutParams
                if (bgLp.height != exactTotalHeight) {
                    bgLp.height = exactTotalHeight
                    bg.layoutParams = bgLp
                }
            }
            val rootLp = cardRoot.layoutParams
            if (rootLp != null && rootLp.height != exactTotalHeight) {
                rootLp.height = exactTotalHeight
                cardRoot.layoutParams = rootLp
            }
            dialog?.window?.setLayout(dialogWidth, exactTotalHeight)
        }

        val pendingResize = Runnable { applyExactHeight() }
        fun fitScrollHeight() {
            val sv = scrollSettings ?: return
            sv.removeCallbacks(pendingResize)
            sv.post(pendingResize)
        }

        fun showScreen(index: Int, animate: Boolean) {
            val wasMain = expandedSectionIndex !in sections.indices
            expandedSectionIndex = index
            val isMain = index !in sections.indices

            btnBack?.visibility = if (isMain) View.GONE else View.VISIBLE
            tvTitle?.text = if (isMain) defaultTitle else sections[index].title
            cardQuick?.visibility = if (isMain) View.VISIBLE else View.GONE
            mainMenu?.visibility = if (isMain) View.VISIBLE else View.GONE
            sections.forEachIndexed { idx, s ->
                s.content?.visibility = if (idx == index) View.VISIBLE else View.GONE
            }
            scrollSettings?.scrollTo(0, 0)
            if (isMain) {
                refreshAccordionSummaries()
            }

            // Resize background, card, and floating window synchronously so shrinking never leaves a dark tail
            applyExactHeight()

            if (animate) {
                val incoming = if (isMain) mainMenu else sections[index].content
                val shiftPx = (if (isMain && !wasMain) -18f else 18f) * density
                incoming?.animate()?.cancel()
                incoming?.alpha = 0f
                incoming?.translationX = shiftPx
                incoming?.animate()
                    ?.alpha(1f)
                    ?.translationX(0f)
                    ?.setDuration(180L)
                    ?.start()
            }
        }

        // Start on the compact iOS-style Main Menu
        showScreen(index = -1, animate = false)
        // Re-measure once dialog window has attached so exact pixel dimensions are locked in
        scrollSettings?.post { applyExactHeight() }

        sections.forEachIndexed { idx, s ->
            s.header?.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                showScreen(index = idx, animate = true)
            }
        }

        btnBack?.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            showScreen(index = -1, animate = true)
        }

        // Pressing system Back inside a sub-screen returns to Main Menu instead of closing the dialog
        dialog?.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK &&
                event.action == KeyEvent.ACTION_UP &&
                expandedSectionIndex != -1
            ) {
                showScreen(index = -1, animate = true)
                true
            } else {
                false
            }
        }

        // Re-fit exact height whenever internal controls expand/collapse (e.g. Warm Filter / Extra Dim / Sleep Timer)
        container.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if ((bottom - top) != (oldBottom - oldTop)) {
                fitScrollHeight()
            }
        }
    }

    private fun refreshAccordionSummaries() {
        val rootView = rootContentView ?: return
        val ctx = context ?: return

        // 1. Вид и свет
        val themeLabel = when (SettingsManager.getReadingTheme(ctx)) {
            "light" -> "День"
            "sepia" -> "Сепия"
            "sepia_contrast" -> "Контраст"
            "amoled" -> "AMOLED"
            else -> "Ночь"
        }
        val lightParts = mutableListOf(themeLabel)
        if (SettingsManager.isAmberFilterEnabled(ctx)) {
            lightParts.add("Тёплый ${SettingsManager.getAmberFilterIntensity(ctx)}%")
        } else if (SettingsManager.isExtraDimEnabled(ctx)) {
            lightParts.add("Затемн. ${SettingsManager.getExtraDimIntensity(ctx)}%")
        } else if (SettingsManager.isAutoBrightnessEnabled(ctx)) {
            lightParts.add("Автояркость")
        }
        rootView.findViewById<TextView>(R.id.tvSummaryLight)?.text = lightParts.joinToString(" · ")

        // 2. Текст и вёрстка
        val fontLabel = when (SettingsManager.getFontFamily(ctx).trim().lowercase()) {
            "merriweather" -> "Merriweather"
            "literata" -> "Literata"
            "lora" -> "Lora"
            "eb garamond", "eb_garamond", "garamond" -> "EB Garamond"
            "pt serif", "pt_serif" -> "PT Serif"
            "spectral" -> "Spectral"
            "roboto condensed", "sans-serif-condensed" -> "Condensed"
            "roboto", "sansserif", "sans-serif", "default", "opendyslexic" -> "Roboto"
            "monospace", "jetbrains mono", "jetbrains_mono" -> "JetBrains Mono"
            else -> "Georgia"
        }
        val sizePt = SettingsManager.getFontSize(ctx).toInt().coerceIn(14, 28)
        val alignLabel = when (SettingsManager.getTextAlignment(ctx)) {
            "left" -> "По левому"
            "center" -> "По центру"
            "right" -> "По правому"
            else -> "По ширине"
        }
        rootView.findViewById<TextView>(R.id.tvSummaryText)?.text = "$fontLabel · $sizePt sp · $alignLabel"

        // 3. Управление и экран
        val animLabel = when (SettingsManager.getPageAnimation(ctx)) {
            "curl" -> "3D лист"
            "fade" -> "Плавная"
            "depth" -> "Глубина"
            "zoom" -> "Масштаб"
            "none" -> "Без анимации"
            else -> "Слайд"
        }
        val tapLabel = when (SettingsManager.getTapZoneScheme(ctx)) {
            "one_hand" -> "Одна рука"
            "next_everywhere" -> "Везде вперёд"
            "disabled" -> "Выкл."
            else -> "Классика"
        }
        val controlParts = mutableListOf(animLabel, tapLabel)
        if (SettingsManager.isAutoScrollEnabled(ctx)) {
            controlParts.add("Автоскролл")
        }
        rootView.findViewById<TextView>(R.id.tvSummaryControls)?.text = controlParts.joinToString(" · ")

        // 4. Озвучка и сон
        val speedLabel = ReaderTtsManager.formatSpeedLabel(SettingsManager.getTtsSpeechRate(ctx))
        val sleepLabel = if (SettingsManager.isSleepTimerEnabled(ctx)) {
            "Таймер ${SettingsManager.getSleepTimerDuration(ctx)} мин"
        } else {
            "Таймер выкл."
        }
        rootView.findViewById<TextView>(R.id.tvSummaryAudio)?.text = "Скорость $speedLabel · $sleepLabel"
    }

    override fun onDestroyView() {
        rootContentView = null
        super.onDestroyView()
    }

    private fun applyThemeColors(themeKey: String, rootView: View) {
        val context = requireContext()
        // Unified Modern Dark Glass + Gold palette matching Top/Bottom reader bars
        val cardBgHex = "#F5141B2D"
        val itemBgHex = "#F21C253B"
        val dividerHex = "#33B0BEC5"
        val strokeHex = "#4DE5C07B"
        val textPrimaryHex = "#F1F5F9"
        val textSecondaryHex = "#94A3B8"
        val accentHex = "#E5C07B"

        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)
        val cardBgColor = Color.parseColor(cardBgHex)
        val itemBgColor = Color.parseColor(itemBgHex)
        val accentColor = Color.parseColor(accentHex)
        val textPrimaryColor = Color.parseColor(textPrimaryHex)
        val textSecondaryColor = Color.parseColor(textSecondaryHex)
        val dividerColor = Color.parseColor(dividerHex)
        val strokeColor = Color.parseColor(strokeHex)

        // 1. Root CardView dense frosted glass background + subtle LiquidWave shimmer
        val cardRoot = rootView.findViewById<androidx.cardview.widget.CardView>(R.id.settingsCardRoot)
        cardRoot?.setCardBackgroundColor(cardBgColor)
        cardRoot?.cardElevation = 0f
        cardRoot?.foreground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * density
            setColor(Color.TRANSPARENT)
            setStroke(strokePx, strokeColor)
        }
        if (cardRoot != null && cardRoot.findViewWithTag<View>("liquid_wave_bg") == null) {
            val waveBg = LiquidWaveBackgroundView(context).apply {
                tag = "liquid_wave_bg"
                alpha = 0.14f
                // Height is driven strictly by applyExactHeight() so waveBg never stretches or lags when collapsing
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0
                )
            }
            cardRoot.addView(waveBg, 0)
        }

        // Quick-access & category cards dense frosted glass morphing
        listOf(
            R.id.cardQuickControls,
            R.id.cardBedtimeMode
        ).forEach { id ->
            rootView.findViewById<androidx.cardview.widget.CardView>(id)?.apply {
                setCardBackgroundColor(itemBgColor)
                cardElevation = 0f
                getChildAt(0)?.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 12f * density
                    setColor(Color.TRANSPARENT)
                    setStroke(strokePx, strokeColor)
                }
            }
        }
        val quickBtnBg: () -> GradientDrawable = {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * density
                setColor(cardBgColor)
                setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
            }
        }
        rootView.findViewById<TextView>(R.id.btnQuickFontMinus)?.apply {
            background = quickBtnBg()
            setTextColor(textPrimaryColor)
        }
        rootView.findViewById<TextView>(R.id.btnQuickFontPlus)?.apply {
            background = quickBtnBg()
            setTextColor(textPrimaryColor)
        }
        rootView.findViewById<TextView>(R.id.tvQuickFontSize)?.setTextColor(accentColor)

        // 2. Primary Titles and Text Values
        listOf(
            R.id.tvSettingsTitle,
            R.id.tvFontSizeValue,
            R.id.tvFontWeightValue,
            R.id.tvBedtimeTitle,
            R.id.tvExtraDimIntensityValue,
            R.id.tvAmberFilterTitle,
            R.id.tvAmberFilterIntensityValue,
            R.id.tvLineSpacingValue,
            R.id.tvSideMarginsValue,
            R.id.tvParagraphIndentValue,
            R.id.tvLetterSpacingValue,
            R.id.tvWordSpacingValue,
            R.id.tvAutoScrollSpeedValue,
            R.id.tvTtsSpeedValue,
            R.id.tvTtsPitchValue,
            R.id.tvSleepTimerValue
        ).forEach { id ->
            rootView.findViewById<TextView>(id)?.setTextColor(textPrimaryColor)
        }
        rootView.findViewById<TextView>(R.id.tvReadingPaceValue)?.setTextColor(accentColor)

        rootView.findViewById<TextView>(R.id.btnResetReadingPace)?.setTextColor(accentColor)
        rootView.findViewById<TextView>(R.id.tvTtsPronunciationDictAction)?.setTextColor(accentColor)

        // 3. Secondary Labels and Descriptions
        listOf(
            R.id.tvFontLabel,
            R.id.tvFontDesc,
            R.id.tvFontSizeLabel,
            R.id.tvFontSizeDesc,
            R.id.tvFontWeightLabel,
            R.id.tvFontWeightDesc,
            R.id.tvThemeLabel,
            R.id.tvThemeDesc,
            R.id.tvAnimationLabel,
            R.id.tvAnimationDesc,
            R.id.tvAlignmentLabel,
            R.id.tvAlignmentDesc,
            R.id.tvAutoBrightnessDesc,
            R.id.tvExtraDimDesc,
            R.id.tvExtraDimIntensityLabel,
            R.id.tvExtraDimIntensityDesc,
            R.id.tvAmberFilterDesc,
            R.id.tvAmberFilterIntensityLabel,
            R.id.tvLineSpacingLabel,
            R.id.tvLineSpacingDesc,
            R.id.tvSideMarginsLabel,
            R.id.tvSideMarginsDesc,
            R.id.tvParagraphIndentLabel,
            R.id.tvParagraphIndentDesc,
            R.id.tvLetterSpacingLabel,
            R.id.tvLetterSpacingDesc,
            R.id.tvWordSpacingLabel,
            R.id.tvWordSpacingDesc,
            R.id.tvHyphenationDesc,
            R.id.tvStatusBarQuickDesc,
            R.id.tvFootnotePopupDesc,
            R.id.tvImageZoomDesc,
            R.id.tvAutoScrollDesc,
            R.id.tvAutoScrollSpeedDesc,
            R.id.tvTtsVoiceDesc,
            R.id.tvTtsSpeedDesc,
            R.id.tvTtsPitchDesc,
            R.id.tvBedtimeDesc,
            R.id.tvTtsHighlightDesc,
            R.id.tvTtsHighlightColorLabel,
            R.id.tvTtsHighlightColorDesc,
            R.id.tvTtsFadeOutDesc,
            R.id.tvTtsStopChapterEndDesc,
            R.id.tvTtsSmartCleanupDesc,
            R.id.tvTtsPronunciationDictDesc,
            R.id.tvSleepTimerDesc,
            R.id.tvSleepTimerDurationDesc,
            R.id.tvShakeToExtendDesc,
            R.id.tvHapticFeedbackDesc,
            R.id.tvSilentModeDesc,
            R.id.tvTapZoneDesc
        ).forEach { id ->
            rootView.findViewById<TextView>(id)?.setTextColor(textSecondaryColor)
        }

        // 4. Close image button tinting
        rootView.findViewById<ImageButton>(R.id.btnClose)?.imageTintList = ColorStateList.valueOf(textPrimaryColor)

        // 6. Preserve custom modern pill SeekBar track & thumb drawables without solid tint overrides
        listOf(
            R.id.seekBarFontSize,
            R.id.seekBarFontWeight,
            R.id.seekBarExtraDimIntensity,
            R.id.seekBarAmberFilterIntensity,
            R.id.seekBarSleepTimer,
            R.id.seekBarLineSpacing,
            R.id.seekBarSideMargins,
            R.id.seekBarParagraphIndent,
            R.id.seekBarLetterSpacing,
            R.id.seekBarWordSpacing,
            R.id.seekBarAutoScrollSpeed,
            R.id.seekBarTtsSpeed,
            R.id.seekBarTtsPitch
        ).forEach { id ->
            rootView.findViewById<SeekBar>(id)?.apply {
                progressTintList = null
                thumbTintList = null
            }
        }

        // 7. SwitchCompat coloring (gold when ON, dark slate when OFF)
        val switchTrackStates = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accentColor, Color.parseColor("#2E3440"))
        )
        val switchThumbStates = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.parseColor("#12141A"), Color.parseColor("#CBD2DF"))
        )
        listOf(
            R.id.switchHyphenation,
            R.id.switchAutoScroll,
            R.id.switchAutoBrightness,
            R.id.switchExtraDim,
            R.id.switchAmberFilter,
            R.id.switchSleepTimer,
            R.id.switchShakeToExtend,
            R.id.switchHapticFeedback,
            R.id.switchStatusBarQuick,
            R.id.switchStatusBarTimeLeft,
            R.id.switchSilentMode,
            R.id.switchFootnotePopup,
            R.id.switchImageZoom,
            R.id.switchTtsHighlight,
            R.id.switchTtsFadeOut,
            R.id.switchTtsStopChapterEnd,
            R.id.switchTtsSmartCleanup
        ).forEach { id ->
            rootView.findViewById<SwitchCompat>(id)?.apply {
                trackTintList = switchTrackStates
                thumbTintList = switchThumbStates
            }
        }



        // 8. Custom Theme Circle selection ring highlights & colors
        val ringLight = rootView.findViewById<View>(R.id.ringThemeLight)
        val ringSepia = rootView.findViewById<View>(R.id.ringThemeSepia)
        val ringDark = rootView.findViewById<View>(R.id.ringThemeDark)

        val isLightActive = themeKey == "light" || themeKey == "beige"
        val isSepiaActive = themeKey == "sepia" || themeKey == "sepia_contrast"
        val isDarkActive = themeKey == "dark" || themeKey == "contrast" || themeKey == "amoled"

        ringLight?.visibility = if (isLightActive) View.VISIBLE else View.INVISIBLE
        ringSepia?.visibility = if (isSepiaActive) View.VISIBLE else View.INVISIBLE
        ringDark?.visibility = if (isDarkActive) View.VISIBLE else View.INVISIBLE

        ringLight?.backgroundTintList = ColorStateList.valueOf(accentColor)
        ringSepia?.backgroundTintList = ColorStateList.valueOf(accentColor)
        ringDark?.backgroundTintList = ColorStateList.valueOf(accentColor)

        // 9c. TTS Highlight Color Swatches
        val activeTtsColor = SettingsManager.getTtsHighlightColor(context)
        val swatchStrokePx = (1.2f * density).toInt().coerceAtLeast(1)
        listOf(
            Triple("gold", R.id.ringTtsColorGold to R.id.dotTtsColorGold, "#E5C07B"),
            Triple("blue", R.id.ringTtsColorBlue to R.id.dotTtsColorBlue, "#64B5F6"),
            Triple("green", R.id.ringTtsColorGreen to R.id.dotTtsColorGreen, "#81C784"),
            Triple("purple", R.id.ringTtsColorPurple to R.id.dotTtsColorPurple, "#B388FF")
        ).forEach { (key, viewIds, hex) ->
            val colorInt = Color.parseColor(hex)
            val isSelected = activeTtsColor == key
            rootView.findViewById<View>(viewIds.first)?.apply {
                visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
                backgroundTintList = ColorStateList.valueOf(colorInt)
            }
            rootView.findViewById<View>(viewIds.second)?.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorInt)
                setStroke(swatchStrokePx, Color.parseColor("#55FFFFFF"))
            }
        }

        // 10. Warmth presets styling
        fun createPresetChipBg(selected: Boolean): GradientDrawable {
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 11f * density
                if (selected) {
                    setColor(Color.parseColor("#2EE5C07B"))
                    setStroke(strokePx, accentColor)
                } else {
                    setColor(itemBgColor)
                    setStroke(strokePx, dividerColor)
                }
            }
        }

        val currentWarmth = SettingsManager.getAmberFilterIntensity(context)
        val warmBtnSoft = rootView.findViewById<TextView>(R.id.btnWarmSoft)
        val warmBtnEvening = rootView.findViewById<TextView>(R.id.btnWarmEvening)
        val warmBtnNight = rootView.findViewById<TextView>(R.id.btnWarmNight)
        warmBtnSoft?.background = createPresetChipBg(currentWarmth in 15..35)
        warmBtnSoft?.setTextColor(if (currentWarmth in 15..35) Color.parseColor("#F3D69B") else textSecondaryColor)
        warmBtnEvening?.background = createPresetChipBg(currentWarmth in 36..62)
        warmBtnEvening?.setTextColor(if (currentWarmth in 36..62) Color.parseColor("#F3D69B") else textSecondaryColor)
        warmBtnNight?.background = createPresetChipBg(currentWarmth >= 63)
        warmBtnNight?.setTextColor(if (currentWarmth >= 63) Color.parseColor("#F3D69B") else textSecondaryColor)

        // Keep accordion card subtitles & active rim in sync after theme/font changes
        refreshAccordionSummaries()
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { window ->
            val metrics = resources.displayMetrics
            val density = metrics.density
            val maxAllowed = (metrics.widthPixels - (24 * density).toInt()).coerceAtLeast(260)
            val width = (metrics.widthPixels * 0.72)
                .toInt()
                .coerceIn((280 * density).toInt().coerceAtMost(maxAllowed), (360 * density).toInt())
                .coerceAtMost(maxAllowed)

            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.TOP or Gravity.END)

            // Layout parameter offsets
            val params = window.attributes
            params.x = (12 * density).toInt()
            params.y = (60 * density).toInt()
            window.attributes = params

            // Apply custom enter/exit slide animations from top-right
            window.setWindowAnimations(R.style.SettingsDialogAnimation)
        }
    }
}
