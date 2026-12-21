package com.nightread.app.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.FrameLayout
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
import androidx.fragment.app.DialogFragment
import com.nightread.app.R
import com.nightread.app.data.ReaderTtsManager
import com.nightread.app.data.ReadingTimeEstimator
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.TtsVoiceOption

class SettingsBottomSheet : DialogFragment() {

    private enum class SettingsPage {
        MAIN,
        THEME_LIGHT,
        TYPOGRAPHY,
        LAYOUT,
        READING,
        AUDIO_SLEEP
    }

    private var currentPage: SettingsPage = SettingsPage.MAIN
    private var rootContentView: View? = null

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

        // System Back returns from a subcategory to the main categories list first
        dialog?.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && currentPage != SettingsPage.MAIN) {
                navigateTo(SettingsPage.MAIN, view, animate = true)
                true
            } else {
                false
            }
        }

        // 1. Header Navigation Buttons
        view.findViewById<ImageButton>(R.id.btnClose).setOnClickListener {
            dismiss()
        }
        view.findViewById<ImageButton>(R.id.btnBack)?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            navigateTo(SettingsPage.MAIN, view, animate = true)
        }

        // 1b. Category Card Navigation
        view.findViewById<View>(R.id.catThemeLight)?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            navigateTo(SettingsPage.THEME_LIGHT, view, animate = true)
        }
        view.findViewById<View>(R.id.catTypography)?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            navigateTo(SettingsPage.TYPOGRAPHY, view, animate = true)
        }
        view.findViewById<View>(R.id.catLayout)?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            navigateTo(SettingsPage.LAYOUT, view, animate = true)
        }
        view.findViewById<View>(R.id.catReading)?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            navigateTo(SettingsPage.READING, view, animate = true)
        }
        view.findViewById<View>(R.id.catAudioSleep)?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            navigateTo(SettingsPage.AUDIO_SLEEP, view, animate = true)
        }

        // 2. Font Selection (Spinner)
        val fontOptions = listOf("Roboto", "Times New Roman", "Georgia", "Merriweather", "Lora", "EB Garamond", "Literata", "OpenDyslexic", "Monospace")
        val spinnerFont = view.findViewById<Spinner>(R.id.spinnerFont)
        val fontTypefaceCache = mutableMapOf<String, android.graphics.Typeface>()
        fun resolvePreviewTypeface(fontName: String): android.graphics.Typeface {
            return fontTypefaceCache.getOrPut(fontName) {
                val resId = when (fontName) {
                    "Roboto" -> R.font.roboto
                    "Merriweather" -> R.font.merriweather
                    "Lora" -> R.font.lora
                    "EB Garamond" -> R.font.eb_garamond
                    "Literata" -> R.font.literata
                    "Monospace" -> R.font.jetbrains_mono
                    else -> null
                }
                val loaded = resId?.let {
                    runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, it) }.getOrNull()
                }
                loaded ?: when (fontName) {
                    "Times New Roman", "Georgia" -> android.graphics.Typeface.SERIF
                    "Monospace" -> android.graphics.Typeface.MONOSPACE
                    else -> android.graphics.Typeface.SANS_SERIF
                }
            }
        }
        val fontAdapter = GlassSpinnerAdapter.attach(
            spinner = spinnerFont,
            items = fontOptions,
            typefaceProvider = { item -> resolvePreviewTypeface(item) }
        )
        
        val currentFont = SettingsManager.getFontFamily(context)
        val fontIdx = fontOptions.indexOf(currentFont).coerceAtLeast(0)
        spinnerFont.setSelection(fontIdx)
        spinnerFont.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selectedFont = fontOptions[position]
                if (selectedFont != SettingsManager.getFontFamily(context)) {
                    SettingsManager.setFontFamily(context, selectedFont)
                    applyThemeColors(SettingsManager.getReadingTheme(context), this@SettingsBottomSheet.requireView())
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // Quick Font Buttons Hookup
        val btnFontSans = view.findViewById<TextView>(R.id.btnFontSans)
        val btnFontSerif = view.findViewById<TextView>(R.id.btnFontSerif)
        val btnFontMono = view.findViewById<TextView>(R.id.btnFontMono)

        btnFontSans?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            if (SettingsManager.getFontFamily(context) != "Roboto") {
                SettingsManager.setFontFamily(context, "Roboto")
                val idx = fontOptions.indexOf("Roboto").coerceAtLeast(0)
                spinnerFont.setSelection(idx)
                applyThemeColors(SettingsManager.getReadingTheme(context), view)
            }
        }

        btnFontSerif?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            if (SettingsManager.getFontFamily(context) != "Georgia") {
                SettingsManager.setFontFamily(context, "Georgia")
                val idx = fontOptions.indexOf("Georgia").coerceAtLeast(0)
                spinnerFont.setSelection(idx)
                applyThemeColors(SettingsManager.getReadingTheme(context), view)
            }
        }

        btnFontMono?.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            if (SettingsManager.getFontFamily(context) != "Monospace") {
                SettingsManager.setFontFamily(context, "Monospace")
                val idx = fontOptions.indexOf("Monospace").coerceAtLeast(0)
                spinnerFont.setSelection(idx)
                applyThemeColors(SettingsManager.getReadingTheme(context), view)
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
            updateCategorySummaries(view)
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

        // 5. Theme Selection (Spinner)
        val themeKeys = listOf("light", "dark", "sepia", "sepia_contrast", "amoled")
        val themeNames = mapOf(
            "light" to "День",
            "dark" to "Ночь",
            "sepia" to "Сепия",
            "sepia_contrast" to "Сепия контраст",
            "amoled" to "Абсолютная сингулярность"
        )
        val themeDisplayNames = themeKeys.map { themeNames[it] ?: it }
        val spinnerTheme = view.findViewById<Spinner>(R.id.spinnerTheme)
        val themeSwatches = mapOf(
            "light" to Color.parseColor("#FFFFFF"),
            "dark" to Color.parseColor("#181A20"),
            "sepia" to Color.parseColor("#F4ECD8"),
            "sepia_contrast" to Color.parseColor("#E8D8B5"),
            "amoled" to Color.parseColor("#000000")
        )
        val themeAdapter = GlassSpinnerAdapter.attach(
            spinner = spinnerTheme,
            items = themeDisplayNames,
            swatchColorProvider = { pos -> themeSwatches[themeKeys.getOrNull(pos)] }
        )
        
        val currentTheme = SettingsManager.getReadingTheme(context)
        val themeIdx = themeKeys.indexOf(currentTheme).coerceAtLeast(0)
        spinnerTheme.setSelection(themeIdx)
        spinnerTheme.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selectedKey = themeKeys[position]
                if (selectedKey != SettingsManager.getReadingTheme(context)) {
                    SettingsManager.setReadingTheme(context, selectedKey)
                    applyThemeColors(selectedKey, this@SettingsBottomSheet.requireView())
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // Keep reading themes active and independent of app's auto-theme
        spinnerTheme.isEnabled = true
        spinnerTheme.alpha = 1.0f

        // 5b. Page Flip Animation Selection (Spinner)
        val animKeys = listOf("curl", "slide", "fade", "depth", "zoom", "none")
        val animNames = mapOf(
            "curl" to "3D Page Curl (изгиб листа)",
            "slide" to "Стандартный (слайд)",
            "fade" to "Fade (исчезновение)",
            "depth" to "Depth (глубина)",
            "zoom" to "Zoom Out (уменьшение)",
            "none" to "Без анимации"
        )
        val animDisplayNames = animKeys.map { animNames[it] ?: it }
        val spinnerAnimation = view.findViewById<Spinner>(R.id.spinnerAnimation)
        GlassSpinnerAdapter.attach(spinnerAnimation, animDisplayNames)

        val currentAnim = SettingsManager.getPageAnimation(context)
        val animIdx = animKeys.indexOf(currentAnim).coerceAtLeast(0)
        spinnerAnimation.setSelection(animIdx)
        spinnerAnimation.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selectedKey = animKeys[position]
                if (selectedKey != SettingsManager.getPageAnimation(context)) {
                    SettingsManager.setPageAnimation(context, selectedKey)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // 5c. Text Alignment Selection (Spinner)
        val alignKeys = listOf("justify", "left", "center", "right")
        val alignNames = mapOf(
            "justify" to "По ширине",
            "left" to "По левому краю",
            "center" to "По центру",
            "right" to "По правому краю"
        )
        val alignDisplayNames = alignKeys.map { alignNames[it] ?: it }
        val spinnerAlignment = view.findViewById<Spinner>(R.id.spinnerAlignment)
        GlassSpinnerAdapter.attach(spinnerAlignment, alignDisplayNames)

        val currentAlign = SettingsManager.getTextAlignment(context)
        val alignIdx = alignKeys.indexOf(currentAlign).coerceAtLeast(0)
        spinnerAlignment.setSelection(alignIdx)
        spinnerAlignment.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, itemView: View?, position: Int, id: Long) {
                val selectedKey = alignKeys[position]
                if (selectedKey != SettingsManager.getTextAlignment(context)) {
                    SettingsManager.setTextAlignment(context, selectedKey)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }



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
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            if (SettingsManager.getReadingTheme(context) != "light") {
                SettingsManager.setReadingTheme(context, "light")
                val idx = themeKeys.indexOf("light").coerceAtLeast(0)
                spinnerTheme.setSelection(idx)
                applyThemeColors("light", view)
            }
        }

        btnThemeSepia.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            if (SettingsManager.getReadingTheme(context) != "sepia") {
                SettingsManager.setReadingTheme(context, "sepia")
                val idx = themeKeys.indexOf("sepia").coerceAtLeast(0)
                spinnerTheme.setSelection(idx)
                applyThemeColors("sepia", view)
            }
        }

        btnThemeDark.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            if (SettingsManager.getReadingTheme(context) != "dark") {
                SettingsManager.setReadingTheme(context, "dark")
                val idx = themeKeys.indexOf("dark").coerceAtLeast(0)
                spinnerTheme.setSelection(idx)
                applyThemeColors("dark", view)
            }
        }

        // 9. Bedtime Mode Quick Preset Card Click Listener
        val cardBedtimeMode = view.findViewById<androidx.cardview.widget.CardView>(R.id.cardBedtimeMode)
        cardBedtimeMode.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            
            // Apply settings values
            SettingsManager.setReadingTheme(context, "dark")
            SettingsManager.setExtraDimEnabled(context, true)
            SettingsManager.setExtraDimIntensity(context, 30)
            SettingsManager.setSleepTimerEnabled(context, true)
            SettingsManager.setSleepTimerDuration(context, 30)
            
            // Sync local UI controls
            // Theme Spinner
            val darkIdx = themeKeys.indexOf("dark").coerceAtLeast(0)
            spinnerTheme.setSelection(darkIdx)
            applyThemeColors("dark", view)
            
            // Extra Dim Controls
            switchExtraDim.isChecked = true
            layoutExtraDimIntensity.visibility = View.VISIBLE
            tvExtraDimIntensityValue.text = "30%"
            seekBarExtraDimIntensity.progress = 30
            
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
        val spinnerTapZone = view.findViewById<Spinner>(R.id.spinnerTapZoneScheme)
        val tvTapZoneDesc = view.findViewById<TextView>(R.id.tvTapZoneDesc)
        if (spinnerTapZone != null) {
            GlassSpinnerAdapter.attach(spinnerTapZone, tapZoneLabels)
            val savedTapZoneIdx = tapZoneKeys.indexOf(SettingsManager.getTapZoneScheme(context)).coerceAtLeast(0)
            spinnerTapZone.setSelection(savedTapZoneIdx, false)
            tvTapZoneDesc?.text = tapZoneDescs.getOrElse(savedTapZoneIdx) { "" }
            spinnerTapZone.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, itemView: View?, position: Int, id: Long) {
                    val key = tapZoneKeys.getOrElse(position) { SettingsManager.TAP_ZONE_CLASSIC }
                    tvTapZoneDesc?.text = tapZoneDescs.getOrElse(position) { "" }
                    if (key != SettingsManager.getTapZoneScheme(context)) {
                        SettingsManager.setTapZoneScheme(context, key)
                        updateCategorySummaries(view)
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }



        // 11. TTS Settings (Voice, Speed, Pitch, Highlight Toggle & Color)
        val spinnerTtsVoice = view.findViewById<Spinner>(R.id.spinnerTtsVoice)
        val voiceNamesList = mutableListOf("")
        val voiceLabelsList = mutableListOf("По умолчанию")
        var isUpdatingVoiceSpinner = true
        val voiceAdapter = if (spinnerTtsVoice != null) {
            GlassSpinnerAdapter.attach(spinnerTtsVoice, voiceLabelsList)
        } else {
            GlassSpinnerAdapter(context, voiceLabelsList)
        }
        spinnerTtsVoice?.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, itemView: View?, position: Int, id: Long) {
                if (isUpdatingVoiceSpinner) return
                val chosenName = voiceNamesList.getOrNull(position) ?: ""
                if (chosenName != SettingsManager.getTtsVoiceName(context)) {
                    SettingsManager.setTtsVoiceName(context, chosenName)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        ReaderTtsManager.loadAvailableVoices(context) { voices: List<TtsVoiceOption> ->
            if (!isAdded || this@SettingsBottomSheet.view == null) return@loadAvailableVoices
            isUpdatingVoiceSpinner = true
            voiceNamesList.clear()
            voiceLabelsList.clear()
            voiceNamesList.add("")
            voiceLabelsList.add("По умолчанию")
            voices.forEach { option ->
                voiceNamesList.add(option.name)
                voiceLabelsList.add(option.label)
            }
            voiceAdapter.notifyDataSetChanged()
            val savedVoice = SettingsManager.getTtsVoiceName(context)
            val savedIdx = voiceNamesList.indexOf(savedVoice).coerceAtLeast(0)
            spinnerTtsVoice?.setSelection(savedIdx, false)
            spinnerTtsVoice?.post { isUpdatingVoiceSpinner = false }
                ?: run { isUpdatingVoiceSpinner = false }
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

        // Apply initial colors based on current theme and initialize main categories page
        applyThemeColors(currentTheme, view)
        navigateTo(SettingsPage.MAIN, view, animate = false)
    }

    override fun onDestroyView() {
        rootContentView = null
        super.onDestroyView()
    }

    private fun navigateTo(page: SettingsPage, rootView: View, animate: Boolean) {
        currentPage = page
        val pages = mapOf(
            SettingsPage.MAIN to rootView.findViewById<View>(R.id.pageMain),
            SettingsPage.THEME_LIGHT to rootView.findViewById<View>(R.id.pageThemeLight),
            SettingsPage.TYPOGRAPHY to rootView.findViewById<View>(R.id.pageTypography),
            SettingsPage.LAYOUT to rootView.findViewById<View>(R.id.pageLayout),
            SettingsPage.READING to rootView.findViewById<View>(R.id.pageReading),
            SettingsPage.AUDIO_SLEEP to rootView.findViewById<View>(R.id.pageAudioSleep)
        )

        val tvTitle = rootView.findViewById<TextView>(R.id.tvSettingsTitle)
        val btnBack = rootView.findViewById<ImageButton>(R.id.btnBack)
        val scroll = rootView.findViewById<ScrollView>(R.id.scrollSettings)

        val titleRes = when (page) {
            SettingsPage.MAIN -> R.string.drawer_settings
            SettingsPage.THEME_LIGHT -> R.string.bs_cat_theme_light
            SettingsPage.TYPOGRAPHY -> R.string.bs_cat_typography
            SettingsPage.LAYOUT -> R.string.bs_cat_layout
            SettingsPage.READING -> R.string.bs_cat_reading
            SettingsPage.AUDIO_SLEEP -> R.string.bs_cat_audio_sleep
        }
        tvTitle?.setText(titleRes)
        btnBack?.visibility = if (page == SettingsPage.MAIN) View.GONE else View.VISIBLE

        if (page == SettingsPage.MAIN) {
            updateCategorySummaries(rootView)
        }

        pages.forEach { (key, v) ->
            if (v == null) return@forEach
            if (key == page) {
                v.animate().cancel()
                if (animate) {
                    v.alpha = 0f
                    v.visibility = View.VISIBLE
                    v.animate().alpha(1f).setDuration(140L).start()
                } else {
                    v.alpha = 1f
                    v.visibility = View.VISIBLE
                }
            } else {
                v.animate().cancel()
                v.visibility = View.GONE
            }
        }
        scroll?.post { scroll.scrollTo(0, 0) }
    }

    private fun updateCategorySummaries(rootView: View) {
        val ctx = context ?: return

        // 1. Theme & Light
        val themeLabel = when (SettingsManager.getReadingTheme(ctx)) {
            "light" -> "День"
            "dark" -> "Ночь"
            "sepia" -> "Сепия"
            "sepia_contrast" -> "Сепия контраст"
            "amoled" -> "AMOLED"
            else -> "Ночь"
        }
        val themeParts = mutableListOf(themeLabel)
        if (SettingsManager.isAutoBrightnessEnabled(ctx)) themeParts.add("автояркость")
        if (SettingsManager.isExtraDimEnabled(ctx)) themeParts.add("затемн. ${SettingsManager.getExtraDimIntensity(ctx)}%")
        rootView.findViewById<TextView>(R.id.tvCatThemeLightSummary)?.text = themeParts.joinToString(" • ")

        // 2. Text & Font
        val font = SettingsManager.getFontFamily(ctx)
        val sizeSp = SettingsManager.getFontSize(ctx).toInt()
        val alignLabel = when (SettingsManager.getTextAlignment(ctx)) {
            "left" -> "слева"
            "center" -> "центр"
            "right" -> "справа"
            else -> "по ширине"
        }
        rootView.findViewById<TextView>(R.id.tvCatTypographySummary)?.text = "$font • $sizeSp sp • $alignLabel"
        rootView.findViewById<TextView>(R.id.tvQuickFontSize)?.text = "$sizeSp"

        // 3. Layout & Page
        val lineSpacing = String.format(java.util.Locale.US, "%.1f", SettingsManager.getLineSpacing(ctx))
        val margins = SettingsManager.getSideMarginsDp(ctx)
        val layoutParts = mutableListOf("интервал $lineSpacing", "поля $margins dp")
        if (SettingsManager.isHyphenationEnabled(ctx)) layoutParts.add("переносы")
        rootView.findViewById<TextView>(R.id.tvCatLayoutSummary)?.text = layoutParts.joinToString(" • ")

        // 4. Reading & Status
        val wpm = ReadingTimeEstimator.charsPerMinuteToWpm(SettingsManager.getReadingCharsPerMinute(ctx))
        val readingParts = mutableListOf(
            if (SettingsManager.isStatusBarEnabled(ctx)) "строка вкл." else "строка выкл.",
            "~$wpm сл/мин"
        )
        if (SettingsManager.isAutoScrollEnabled(ctx)) readingParts.add("автолист.")
        if (SettingsManager.getTapZoneScheme(ctx) != SettingsManager.TAP_ZONE_CLASSIC && readingParts.size < 3) {
            readingParts.add("тап-зоны")
        } else if (SettingsManager.isFootnotePopupEnabled(ctx) && readingParts.size < 3) {
            readingParts.add("сноски")
        }
        rootView.findViewById<TextView>(R.id.tvCatReadingSummary)?.text = readingParts.joinToString(" • ")

        // 5. Audio (TTS) & Sleep
        val rate = ReaderTtsManager.formatSpeedLabel(SettingsManager.getTtsSpeechRate(ctx))
        val sleepText = if (SettingsManager.isSleepTimerEnabled(ctx)) {
            "таймер ${SettingsManager.getSleepTimerDuration(ctx).coerceAtLeast(5)} мин"
        } else {
            "таймер выкл."
        }
        val audioParts = mutableListOf("TTS $rate", sleepText)
        if (SettingsManager.isTtsStopAtChapterEndEnabled(ctx)) audioParts.add("до главы")
        rootView.findViewById<TextView>(R.id.tvCatAudioSleepSummary)?.text = audioParts.joinToString(" • ")
    }

    private fun applyThemeColors(themeKey: String, rootView: View) {
        val context = requireContext()
        // Unified Modern Dark Glass + Gold palette matching Top/Bottom reader bars
        val cardBgHex = "#12141A"
        val itemBgHex = "#1C2029"
        val dividerHex = "#282D38"
        val textPrimaryHex = "#F4F5F7"
        val textSecondaryHex = "#9BA1AE"
        val accentHex = "#E5C07B"

        val cardBgColor = Color.parseColor(cardBgHex)
        val itemBgColor = Color.parseColor(itemBgHex)
        val accentColor = Color.parseColor(accentHex)
        val textPrimaryColor = Color.parseColor(textPrimaryHex)
        val textSecondaryColor = Color.parseColor(textSecondaryHex)
        val dividerColor = Color.parseColor(dividerHex)


        // 1. Root CardView background color morphing + subtle LiquidWave shimmer
        val cardRoot = rootView.findViewById<androidx.cardview.widget.CardView>(R.id.settingsCardRoot)
        cardRoot?.setCardBackgroundColor(cardBgColor)
        if (cardRoot != null && cardRoot.findViewWithTag<View>("liquid_wave_bg") == null) {
            val waveBg = LiquidWaveBackgroundView(context).apply {
                tag = "liquid_wave_bg"
                alpha = 0.22f
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            cardRoot.addView(waveBg, 0)
        }

        // Quick-access & category cards background morphing
        listOf(
            R.id.cardQuickControls,
            R.id.catThemeLight,
            R.id.catTypography,
            R.id.catLayout,
            R.id.catReading,
            R.id.catAudioSleep,
            R.id.cardBedtimeMode,
            R.id.cardReadingInfo,
            R.id.cardTtsSleepControls
        ).forEach { id ->
            rootView.findViewById<androidx.cardview.widget.CardView>(id)?.setCardBackgroundColor(itemBgColor)
        }
        val badgeBg: () -> GradientDrawable = {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * resources.displayMetrics.density
                setColor(cardBgColor)
                setStroke((1f * resources.displayMetrics.density).toInt().coerceAtLeast(1), dividerColor)
            }
        }
        listOf(
            R.id.badgeCatThemeLight,
            R.id.badgeCatTypography,
            R.id.badgeCatLayout,
            R.id.badgeCatReading,
            R.id.badgeCatAudioSleep
        ).forEach { id ->
            rootView.findViewById<FrameLayout>(id)?.background = badgeBg()
        }
        listOf(
            R.id.ivCatThemeLight,
            R.id.ivCatLayout,
            R.id.ivCatReading,
            R.id.ivCatAudioSleep
        ).forEach { id ->
            rootView.findViewById<ImageView>(id)?.imageTintList = ColorStateList.valueOf(accentColor)
        }
        rootView.findViewById<TextView>(R.id.tvCatTypographyIcon)?.setTextColor(accentColor)
        val quickBtnBg: () -> GradientDrawable = {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * resources.displayMetrics.density
                setColor(cardBgColor)
                setStroke((1f * resources.displayMetrics.density).toInt().coerceAtLeast(1), dividerColor)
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
        rootView.findViewById<TextView>(R.id.btnResetReadingPace)?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f
                setColor(cardBgColor)
                setStroke(1, dividerColor)
            }
            setTextColor(accentColor)
        }

        // 2. Primary Titles and Text Values
        listOf(
            R.id.tvSettingsTitle,
            R.id.tvCatThemeLightTitle,
            R.id.tvCatTypographyTitle,
            R.id.tvCatLayoutTitle,
            R.id.tvCatReadingTitle,
            R.id.tvCatAudioSleepTitle,
            R.id.tvFontSizeValue,
            R.id.tvFontWeightValue,
            R.id.tvSleepTimerTitle,
            R.id.tvSleepTimerValue,
            R.id.tvShakeToExtendTitle,
            R.id.tvBedtimeTitle,
            R.id.tvHapticFeedbackTitle,
            R.id.tvSilentModeTitle,
            R.id.tvAutoBrightnessTitle,
            R.id.tvExtraDimTitle,
            R.id.tvExtraDimIntensityValue,
            R.id.tvLineSpacingValue,
            R.id.tvSideMarginsValue,
            R.id.tvParagraphIndentValue,
            R.id.tvLetterSpacingValue,
            R.id.tvWordSpacingValue,
            R.id.tvHyphenationTitle,
            R.id.tvAutoScrollTitle,
            R.id.tvAutoScrollSpeedValue,
            R.id.tvTtsSpeedValue,
            R.id.tvTtsPitchValue,
            R.id.tvTtsHighlightTitle,
            R.id.tvCardReadingInfoTitle,
            R.id.tvStatusBarQuickTitle,
            R.id.tvStatusBarTimeLeftTitle,
            R.id.tvCardTtsSleepTitle,
            R.id.tvTtsFadeOutTitle,
            R.id.tvTtsStopChapterEndTitle,
            R.id.tvFootnotePopupTitle,
            R.id.tvImageZoomTitle
        ).forEach { id ->
            rootView.findViewById<TextView>(id)?.setTextColor(textPrimaryColor)
        }
        rootView.findViewById<TextView>(R.id.tvReadingPaceValue)?.setTextColor(accentColor)

        // 3. Secondary Labels, Summaries, Chevrons and Descriptions
        listOf(
            R.id.tvCatThemeLightSummary,
            R.id.tvCatTypographySummary,
            R.id.tvCatLayoutSummary,
            R.id.tvCatReadingSummary,
            R.id.tvCatAudioSleepSummary,
            R.id.tvCatThemeLightChevron,
            R.id.tvCatTypographyChevron,
            R.id.tvCatLayoutChevron,
            R.id.tvCatReadingChevron,
            R.id.tvCatAudioSleepChevron,
            R.id.tvFontLabel,
            R.id.tvFontSizeLabel,
            R.id.tvFontWeightLabel,
            R.id.tvThemeLabel,
            R.id.tvAnimationLabel,
            R.id.tvAlignmentLabel,
            R.id.tvAutoBrightnessDesc,
            R.id.tvExtraDimDesc,
            R.id.tvExtraDimIntensityLabel,
            R.id.tvLineSpacingLabel,
            R.id.tvSideMarginsLabel,
            R.id.tvParagraphIndentLabel,
            R.id.tvLetterSpacingLabel,
            R.id.tvWordSpacingLabel,
            R.id.tvHyphenationDesc,
            R.id.tvAutoScrollDesc,
            R.id.tvAutoScrollSpeedLabel,
            R.id.tvSleepTimerSectionLabel,
            R.id.tvSleepTimerDesc,
            R.id.tvSleepTimerDurationLabel,
            R.id.tvShakeToExtendDesc,
            R.id.tvBedtimeDesc,
            R.id.tvHapticFeedbackDesc,
            R.id.tvSilentModeDesc,
            R.id.tvStatusBarTimeLeftDesc,
            R.id.tvTtsSectionLabel,
            R.id.tvTtsVoiceLabel,
            R.id.tvTtsSpeedLabel,
            R.id.tvTtsPitchLabel,
            R.id.tvTtsHighlightDesc,
            R.id.tvTtsHighlightColorLabel,
            R.id.tvTtsFadeOutDesc,
            R.id.tvTtsStopChapterEndDesc,
            R.id.tvReadingMediaSectionLabel,
            R.id.tvTapZoneLabel,
            R.id.tvTapZoneDesc,
            R.id.tvFootnotePopupDesc,
            R.id.tvImageZoomDesc
        ).forEach { id ->
            rootView.findViewById<TextView>(id)?.setTextColor(textSecondaryColor)
        }

        // 4. Content Dividers
        listOf(
            R.id.dividerTop,
            R.id.dividerThemeLight,
            R.id.dividerLayoutAnim,
            R.id.dividerReadingInfoCard,
            R.id.dividerReadingMisc,
            R.id.dividerReadingTapZones,
            R.id.dividerReadingMedia,
            R.id.dividerTtsSleepCard,
            R.id.dividerSleepTimer
        ).forEach { id ->
            rootView.findViewById<View>(id)?.setBackgroundColor(dividerColor)
        }

        // 5. Navigation/Close image button tinting
        rootView.findViewById<ImageButton>(R.id.btnBack)?.imageTintList = ColorStateList.valueOf(textPrimaryColor)
        rootView.findViewById<ImageButton>(R.id.btnClose)?.imageTintList = ColorStateList.valueOf(textPrimaryColor)

        // Refresh category summaries whenever theme changes
        updateCategorySummaries(rootView)

        // 6. Font size, font weight & line spacing SeekBars coloring
        val seekBarFontSize = rootView.findViewById<SeekBar>(R.id.seekBarFontSize)
        val seekBarFontWeight = rootView.findViewById<SeekBar>(R.id.seekBarFontWeight)
        val seekBarExtraDimIntensity = rootView.findViewById<SeekBar>(R.id.seekBarExtraDimIntensity)
        val seekBarSleepTimer = rootView.findViewById<SeekBar>(R.id.seekBarSleepTimer)
        val seekBarLineSpacing = rootView.findViewById<SeekBar>(R.id.seekBarLineSpacing)
        seekBarFontSize?.progressTintList = ColorStateList.valueOf(accentColor)
        seekBarFontSize?.thumbTintList = ColorStateList.valueOf(accentColor)
        seekBarFontWeight?.progressTintList = ColorStateList.valueOf(accentColor)
        seekBarFontWeight?.thumbTintList = ColorStateList.valueOf(accentColor)
        seekBarExtraDimIntensity?.progressTintList = ColorStateList.valueOf(accentColor)
        seekBarExtraDimIntensity?.thumbTintList = ColorStateList.valueOf(accentColor)
        seekBarSleepTimer?.progressTintList = ColorStateList.valueOf(accentColor)
        seekBarSleepTimer?.thumbTintList = ColorStateList.valueOf(accentColor)
        seekBarLineSpacing?.progressTintList = ColorStateList.valueOf(accentColor)
        seekBarLineSpacing?.thumbTintList = ColorStateList.valueOf(accentColor)
        rootView.findViewById<SeekBar>(R.id.seekBarSideMargins)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
        }
        rootView.findViewById<SeekBar>(R.id.seekBarParagraphIndent)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
        }
        rootView.findViewById<SeekBar>(R.id.seekBarLetterSpacing)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
        }
        rootView.findViewById<SeekBar>(R.id.seekBarWordSpacing)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
        }
        rootView.findViewById<SeekBar>(R.id.seekBarAutoScrollSpeed)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
        }
        rootView.findViewById<SeekBar>(R.id.seekBarTtsSpeed)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
        }
        rootView.findViewById<SeekBar>(R.id.seekBarTtsPitch)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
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
            R.id.switchTtsStopChapterEnd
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

        // 9. Frosted glass styling for all Spinners & popup menus (translucent glass instead of opaque dark boxes)
        listOf(
            R.id.spinnerFont,
            R.id.spinnerTheme,
            R.id.spinnerAnimation,
            R.id.spinnerAlignment,
            R.id.spinnerTapZoneScheme,
            R.id.spinnerTtsVoice
        ).forEach { id ->
            rootView.findViewById<Spinner>(id)?.let { spinner ->
                GlassSpinnerAdapter.applyGlassSpinnerStyle(spinner)
                (spinner.adapter as? GlassSpinnerAdapter<*>)?.apply {
                    textColor = textPrimaryColor
                    activeAccentColor = accentColor
                    notifyDataSetChanged()
                }
            }
        }

        // 9c. TTS Highlight Color Swatches
        val activeTtsColor = SettingsManager.getTtsHighlightColor(context)
        val density = resources.displayMetrics.density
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


        // 10. Programmatic background and text colors for quick font switching buttons
        val currentFont = SettingsManager.getFontFamily(context)
        val isSansSelected = currentFont == "Roboto"
        val isSerifSelected = currentFont == "Georgia" || currentFont == "Times New Roman" || currentFont == "Merriweather" || currentFont == "Lora" || currentFont == "EB Garamond" || currentFont == "Literata"
        val isMonoSelected = currentFont == "Monospace"

        val btnFontSans = rootView.findViewById<TextView>(R.id.btnFontSans)
        val btnFontSerif = rootView.findViewById<TextView>(R.id.btnFontSerif)
        val btnFontMono = rootView.findViewById<TextView>(R.id.btnFontMono)

        fun createFontButtonBg(selected: Boolean): GradientDrawable {
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                if (selected) {
                    setColor(accentColor)
                } else {
                    setColor(itemBgColor)
                    setStroke(2, dividerColor)
                }
            }
        }

        btnFontSans?.background = createFontButtonBg(isSansSelected)
        btnFontSans?.setTextColor(if (isSansSelected) cardBgColor else textSecondaryColor)

        btnFontSerif?.background = createFontButtonBg(isSerifSelected)
        btnFontSerif?.setTextColor(if (isSerifSelected) cardBgColor else textSecondaryColor)

        btnFontMono?.background = createFontButtonBg(isMonoSelected)
        btnFontMono?.setTextColor(if (isMonoSelected) cardBgColor else textSecondaryColor)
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
