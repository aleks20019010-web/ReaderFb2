package com.nightread.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object SettingsManager {
    private const val PREFS_NAME = "reader_prefs"
    
    const val KEY_THEME = "theme"
    const val KEY_PREVIOUS_THEME = "previous_theme"
    const val KEY_FONT_SIZE = "font_size"
    const val KEY_FONT_FAMILY = "font_family"
    const val KEY_FONT_WEIGHT = "font_weight"
    const val KEY_HYPHENATION_ENABLED = "hyphenation_enabled"
    const val KEY_LINE_SPACING = "line_spacing"
    const val KEY_BRIGHTNESS = "brightness"
    const val KEY_PAGE_ANIMATION = "page_animation"
    const val KEY_READING_THEME = "reading_theme"
    const val KEY_APP_AUTO_THEME = "app_auto_theme"
    const val KEY_READER_AUTO_THEME = "reader_auto_theme"
    const val KEY_AUTO_THEME = "auto_theme"
    const val KEY_AUTO_LIGHT_NIGHT = "auto_light_night"
    const val KEY_AUTO_BRIGHTNESS = "auto_brightness"
    const val KEY_AMBER_FILTER_ENABLED = "amber_filter_enabled"
    const val KEY_AMBER_FILTER_INTENSITY = "amber_filter_intensity"
    const val KEY_EXTRA_DIM_ENABLED = "extra_dim_enabled"
    const val KEY_EXTRA_DIM_INTENSITY = "extra_dim_intensity"
    const val KEY_SLEEP_TIMER_ENABLED = "sleep_timer_enabled"
    const val KEY_SLEEP_TIMER_DURATION = "sleep_timer_duration"
    const val KEY_SHAKE_TO_EXTEND_ENABLED = "shake_to_extend_enabled"
    const val KEY_LAST_READ_BOOK_SHA1 = "last_read_book_sha1"
    const val KEY_IS_READING = "is_currently_reading"
    const val KEY_SHOW_ALL_FORMATS = "show_all_formats"
    const val KEY_AUTO_SYNC = "auto_sync"
    const val KEY_AUTO_SYNC_INTERVAL_DAYS = "auto_sync_interval_days"
    const val KEY_AUTO_SYNC_START_TIME = "auto_sync_start_time"
    const val KEY_HAPTIC_FEEDBACK_ENABLED = "haptic_feedback_enabled"
    const val KEY_LETTER_SPACING = "letter_spacing"
    const val KEY_WORD_SPACING = "word_spacing"
    const val KEY_PARAGRAPH_INDENT = "paragraph_indent"
    const val KEY_SILENT_MODE_ENABLED = "silent_mode_enabled"
    const val KEY_STATUS_BAR_ENABLED = "status_bar_enabled"
    const val KEY_DISTRACTION_FREE_MODE = "distraction_free_mode"
    const val KEY_SORT_OPTION = "library_sort_option"
    const val KEY_KARADAV_AUTO_SYNC = "karadav_auto_sync"
    const val KEY_KARADAV_AUTO_SYNC_INTERVAL_DAYS = "karadav_auto_sync_interval_days"
    const val KEY_KARADAV_AUTO_SYNC_START_TIME = "karadav_auto_sync_start_time"
    const val KEY_TTS_SPEECH_RATE = "tts_speech_rate"
    const val KEY_TTS_PITCH = "tts_pitch"
    const val KEY_TTS_VOICE_NAME = "tts_voice_name"
    const val KEY_TTS_HIGHLIGHT_ENABLED = "tts_highlight_enabled"
    const val KEY_TTS_HIGHLIGHT_COLOR = "tts_highlight_color"
    const val KEY_TEXT_ALIGNMENT = "saved_font_alignment"
    const val KEY_SIDE_MARGINS_DP = "side_margins_dp"
    const val KEY_AUTO_SCROLL_ENABLED = "auto_scroll_enabled"
    const val KEY_AUTO_SCROLL_SECONDS_PER_PAGE = "auto_scroll_seconds_per_page"
    const val KEY_STATUS_BAR_SHOW_TIME_LEFT = "status_bar_show_time_left"
    const val KEY_READING_CHARS_PER_MINUTE = "reading_chars_per_minute"
    const val KEY_TTS_SLEEP_FADE_OUT_ENABLED = "tts_sleep_fade_out_enabled"
    const val KEY_TTS_STOP_AT_CHAPTER_END = "tts_stop_at_chapter_end"
    const val KEY_TTS_SMART_CLEANUP_ENABLED = "tts_smart_cleanup_enabled"
    const val KEY_FOOTNOTE_POPUP_ENABLED = "footnote_popup_enabled"
    const val KEY_IMAGE_ZOOM_ENABLED = "image_zoom_enabled"
    const val KEY_LIBRARY_GROUP_SERIES = "library_group_series"
    const val KEY_LIBRARY_GRID_VIEW = "library_grid_view"
    const val KEY_TAP_ZONE_SCHEME = "reader_tap_zone_scheme"

    const val TAP_ZONE_CLASSIC = "classic"
    const val TAP_ZONE_ONE_HAND = "one_hand"
    const val TAP_ZONE_NEXT_EVERYWHERE = "next_everywhere"
    const val TAP_ZONE_DISABLED = "disabled"

    const val SORT_TITLE_ASC = "TITLE_ASC"
    const val SORT_TITLE_DESC = "TITLE_DESC"
    const val SORT_AUTHOR_ASC = "AUTHOR_ASC"
    const val SORT_AUTHOR_DESC = "AUTHOR_DESC"
    const val SORT_DATE_DESC = "DATE_DESC"
    const val SORT_DATE_ASC = "DATE_ASC"
    const val SORT_PROGRESS_DESC = "PROGRESS_DESC"
    const val SORT_PROGRESS_ASC = "PROGRESS_ASC"
    const val SORT_RECOMMENDED = "RECOMMENDED"

    private val _settingsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val settingsChanged: SharedFlow<Unit> = _settingsChanged.asSharedFlow()

    private val _ttsSettingsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val ttsSettingsChanged: SharedFlow<Unit> = _ttsSettingsChanged.asSharedFlow()

    private val _autoScrollSettingsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val autoScrollSettingsChanged: SharedFlow<Unit> = _autoScrollSettingsChanged.asSharedFlow()
    
    private var prefs: SharedPreferences? = null
    
    // Cache variables
    private var cachedTheme: String? = null
    private var cachedPrevTheme: String? = null
    private var cachedFontSize: Float? = null
    private var cachedFontFamily: String? = null
    private var cachedFontWeight: String? = null
    private var cachedLineSpacing: Float? = null
    private var cachedBrightness: Float? = null
    private var cachedPageAnimation: String? = null
    private var cachedHyphenationEnabled: Boolean? = null
    private var cachedReadingTheme: String? = null
    private var cachedUserPreferredDayTheme: String? = null
    private var cachedUserPreferredNightTheme: String? = null

    private var cachedAppAutoTheme: Boolean? = null
    private var cachedReaderAutoTheme: Boolean? = null
    private var cachedAutoTheme: Boolean? = null
    private var cachedAutoLightNight: Boolean? = null
    private var cachedAutoBrightness: Boolean? = null
    private var cachedAmberFilterEnabled: Boolean? = null
    private var cachedAmberFilterIntensity: Int? = null
    private var cachedExtraDimEnabled: Boolean? = null
    private var cachedExtraDimIntensity: Int? = null
    private var cachedSleepTimerEnabled: Boolean? = null
    private var cachedSleepTimerDuration: Int? = null
    private var cachedShakeToExtendEnabled: Boolean? = null
    private var cachedShowAllFormats: Boolean? = null
    private var cachedHapticFeedbackEnabled: Boolean? = null
    private var cachedLetterSpacing: Float? = null
    private var cachedWordSpacing: Float? = null
    private var cachedParagraphIndent: Int? = null
    private var cachedSilentModeEnabled: Boolean? = null
    private var cachedStatusBarEnabled: Boolean? = null
    private var cachedTtsSpeechRate: Float? = null
    private var cachedTtsPitch: Float? = null
    private var cachedTtsVoiceName: String? = null
    private var cachedTtsHighlightEnabled: Boolean? = null
    private var cachedTtsHighlightColor: String? = null
    private var cachedTextAlignment: String? = null
    private var cachedSideMarginsDp: Int? = null
    private var cachedStatusBarShowTimeLeft: Boolean? = null
    private var cachedReadingCharsPerMinute: Int? = null
    private var cachedTtsSleepFadeOutEnabled: Boolean? = null
    private var cachedTtsStopAtChapterEnd: Boolean? = null
    private var cachedTtsSmartCleanupEnabled: Boolean? = null
    private var cachedAutoScrollEnabled: Boolean? = null
    private var cachedAutoScrollSeconds: Int? = null
    private var cachedFootnotePopupEnabled: Boolean? = null
    private var cachedImageZoomEnabled: Boolean? = null
    private var cachedLibraryGroupSeries: Boolean? = null
    private var cachedLibraryGridView: Boolean? = null
    private var cachedTapZoneScheme: String? = null

    private const val KEY_PROFILE_MODIFIED_AT = "sync_profile_modified_at"

    @Volatile
    var isApplyingRemoteSync: Boolean = false

    fun getProfileModifiedAt(context: Context): Long {
        return getPrefs(context).getLong(KEY_PROFILE_MODIFIED_AT, 0L)
    }

    private fun touchProfileModified(context: Context) {
        if (isApplyingRemoteSync) return
        val appContext = context.applicationContext ?: context
        val now = System.currentTimeMillis()
        getPrefs(appContext).edit().putLong(KEY_PROFILE_MODIFIED_AT, now).apply()
        SyncOutboxManager.markProfileDirty(appContext, now)
        runCatching {
            com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(appContext, delaySeconds = 5L)
        }
    }

    fun exportProfileSyncPayload(context: Context, deviceName: String = SyncSettingsManager.getDeviceDisplayName()): ProfileSettingsSyncPayload {
        val updatedAt = getProfileModifiedAt(context).takeIf { it > 0L } ?: System.currentTimeMillis()
        return ProfileSettingsSyncPayload(
            version = 1,
            updatedAt = updatedAt,
            deviceName = deviceName,
            theme = getTheme(context),
            readingTheme = getReadingTheme(context),
            userPreferredDayTheme = getUserPreferredDayTheme(context),
            userPreferredNightTheme = getUserPreferredNightTheme(context),
            appAutoTheme = isAppAutoThemeEnabled(context),
            readerAutoTheme = isReaderAutoThemeEnabled(context),
            fontSize = getFontSize(context),
            fontFamily = getFontFamily(context),
            fontWeight = getFontWeight(context),
            lineSpacing = getLineSpacing(context),
            letterSpacing = getLetterSpacing(context),
            wordSpacing = getWordSpacing(context),
            paragraphIndent = getParagraphIndent(context),
            textAlignment = getTextAlignment(context),
            sideMarginsDp = getSideMarginsDp(context),
            hyphenationEnabled = isHyphenationEnabled(context),
            pageAnimation = getPageAnimation(context),
            amberFilterEnabled = isAmberFilterEnabled(context),
            amberFilterIntensity = getAmberFilterIntensity(context),
            extraDimEnabled = isExtraDimEnabled(context),
            extraDimIntensity = getExtraDimIntensity(context),
            hapticFeedbackEnabled = isHapticFeedbackEnabled(context),
            silentModeEnabled = isSilentModeEnabled(context),
            statusBarEnabled = isStatusBarEnabled(context),
            statusBarShowTimeLeft = isStatusBarShowTimeLeftEnabled(context),
            distractionFreeMode = isDistractionFreeEnabled(context),
            footnotePopupEnabled = isFootnotePopupEnabled(context),
            imageZoomEnabled = isImageZoomEnabled(context),
            tapZoneScheme = getTapZoneScheme(context),
            sleepTimerEnabled = isSleepTimerEnabled(context),
            sleepTimerDuration = getSleepTimerDuration(context),
            shakeToExtendEnabled = isShakeToExtendEnabled(context),
            autoScrollSecondsPerPage = getAutoScrollSecondsPerPage(context),
            readingCharsPerMinute = getReadingCharsPerMinute(context),
            ttsSpeechRate = getTtsSpeechRate(context),
            ttsPitch = getTtsPitch(context),
            ttsVoiceName = getTtsVoiceName(context),
            ttsHighlightEnabled = isTtsHighlightEnabled(context),
            ttsHighlightColor = getTtsHighlightColor(context),
            ttsSleepFadeOutEnabled = isTtsSleepFadeOutEnabled(context),
            ttsStopAtChapterEnd = isTtsStopAtChapterEndEnabled(context),
            ttsSmartCleanupEnabled = isTtsSmartCleanupEnabled(context),
            librarySortOption = getSortOption(context),
            libraryGroupSeries = isLibrarySeriesGroupingEnabled(context),
            libraryGridView = isLibraryGridView(context),
            showAllFormats = isShowAllFormatsEnabled(context)
        )
    }

    fun applyRemoteProfileSyncPayload(context: Context, payload: ProfileSettingsSyncPayload): Boolean {
        val localUpdated = getProfileModifiedAt(context)
        if (payload.updatedAt <= 0L || payload.updatedAt <= localUpdated) {
            return false
        }
        val appContext = context.applicationContext ?: context
        val validAlignment = when (payload.textAlignment) {
            "left", "center", "right" -> payload.textAlignment
            else -> "justify"
        }
        val validTtsColor = when (payload.ttsHighlightColor) {
            "blue", "green", "purple" -> payload.ttsHighlightColor
            else -> "gold"
        }
        val validTapScheme = when (payload.tapZoneScheme) {
            TAP_ZONE_ONE_HAND, TAP_ZONE_NEXT_EVERYWHERE, TAP_ZONE_DISABLED -> payload.tapZoneScheme
            else -> TAP_ZONE_CLASSIC
        }
        val clampedFontSize = payload.fontSize.coerceIn(10f, 40f)
        val clampedLineSpacing = payload.lineSpacing.coerceIn(0.8f, 3.0f)
        val clampedMargins = payload.sideMarginsDp.coerceIn(4, 40)
        val clampedScrollSec = payload.autoScrollSecondsPerPage.coerceIn(5, 90)
        val clampedCpm = payload.readingCharsPerMinute.coerceIn(
            ReadingTimeEstimator.MIN_CHARS_PER_MINUTE,
            ReadingTimeEstimator.MAX_CHARS_PER_MINUTE
        )
        val clampedSpeechRate = payload.ttsSpeechRate.coerceIn(0.75f, 2.0f)
        val clampedPitch = payload.ttsPitch.coerceIn(0.7f, 1.4f)

        isApplyingRemoteSync = true
        try {
            cachedTheme = payload.theme
            cachedReadingTheme = payload.readingTheme
            cachedUserPreferredDayTheme = payload.userPreferredDayTheme
            cachedUserPreferredNightTheme = payload.userPreferredNightTheme
            cachedAppAutoTheme = payload.appAutoTheme
            cachedReaderAutoTheme = payload.readerAutoTheme
            cachedFontSize = clampedFontSize
            cachedFontFamily = payload.fontFamily
            cachedFontWeight = payload.fontWeight
            cachedLineSpacing = clampedLineSpacing
            cachedLetterSpacing = payload.letterSpacing
            cachedWordSpacing = payload.wordSpacing
            cachedParagraphIndent = payload.paragraphIndent
            cachedTextAlignment = validAlignment
            cachedSideMarginsDp = clampedMargins
            cachedHyphenationEnabled = payload.hyphenationEnabled
            cachedPageAnimation = payload.pageAnimation
            cachedAmberFilterEnabled = payload.amberFilterEnabled
            cachedAmberFilterIntensity = payload.amberFilterIntensity
            cachedExtraDimEnabled = payload.extraDimEnabled
            cachedExtraDimIntensity = payload.extraDimIntensity
            cachedHapticFeedbackEnabled = payload.hapticFeedbackEnabled
            cachedSilentModeEnabled = payload.silentModeEnabled
            cachedStatusBarEnabled = payload.statusBarEnabled
            cachedStatusBarShowTimeLeft = payload.statusBarShowTimeLeft
            cachedDistractionFreeEnabled = payload.distractionFreeMode
            cachedFootnotePopupEnabled = payload.footnotePopupEnabled
            cachedImageZoomEnabled = payload.imageZoomEnabled
            cachedTapZoneScheme = validTapScheme
            cachedSleepTimerEnabled = payload.sleepTimerEnabled
            cachedSleepTimerDuration = payload.sleepTimerDuration
            cachedShakeToExtendEnabled = payload.shakeToExtendEnabled
            cachedAutoScrollSeconds = clampedScrollSec
            cachedReadingCharsPerMinute = clampedCpm
            cachedTtsSpeechRate = clampedSpeechRate
            cachedTtsPitch = clampedPitch
            cachedTtsVoiceName = payload.ttsVoiceName.trim()
            cachedTtsHighlightEnabled = payload.ttsHighlightEnabled
            cachedTtsHighlightColor = validTtsColor
            cachedTtsSleepFadeOutEnabled = payload.ttsSleepFadeOutEnabled
            cachedTtsStopAtChapterEnd = payload.ttsStopAtChapterEnd
            cachedTtsSmartCleanupEnabled = payload.ttsSmartCleanupEnabled
            cachedLibraryGroupSeries = payload.libraryGroupSeries
            cachedLibraryGridView = payload.libraryGridView
            cachedShowAllFormats = payload.showAllFormats

            getPrefs(appContext).edit()
                .putString(KEY_THEME, payload.theme)
                .putString(KEY_READING_THEME, payload.readingTheme)
                .putString("user_preferred_day_theme", payload.userPreferredDayTheme)
                .putString("user_preferred_night_theme", payload.userPreferredNightTheme)
                .putBoolean(KEY_APP_AUTO_THEME, payload.appAutoTheme)
                .putBoolean(KEY_READER_AUTO_THEME, payload.readerAutoTheme)
                .putFloat(KEY_FONT_SIZE, clampedFontSize)
                .putString(KEY_FONT_FAMILY, payload.fontFamily)
                .putString(KEY_FONT_WEIGHT, payload.fontWeight)
                .putFloat(KEY_LINE_SPACING, clampedLineSpacing)
                .putFloat(KEY_LETTER_SPACING, payload.letterSpacing)
                .putFloat(KEY_WORD_SPACING, payload.wordSpacing)
                .putInt(KEY_PARAGRAPH_INDENT, payload.paragraphIndent)
                .putString(KEY_TEXT_ALIGNMENT, validAlignment)
                .putInt(KEY_SIDE_MARGINS_DP, clampedMargins)
                .putBoolean(KEY_HYPHENATION_ENABLED, payload.hyphenationEnabled)
                .putString(KEY_PAGE_ANIMATION, payload.pageAnimation)
                .putBoolean(KEY_AMBER_FILTER_ENABLED, payload.amberFilterEnabled)
                .putInt(KEY_AMBER_FILTER_INTENSITY, payload.amberFilterIntensity)
                .putBoolean(KEY_EXTRA_DIM_ENABLED, payload.extraDimEnabled)
                .putInt(KEY_EXTRA_DIM_INTENSITY, payload.extraDimIntensity)
                .putBoolean(KEY_HAPTIC_FEEDBACK_ENABLED, payload.hapticFeedbackEnabled)
                .putBoolean(KEY_SILENT_MODE_ENABLED, payload.silentModeEnabled)
                .putBoolean(KEY_STATUS_BAR_ENABLED, payload.statusBarEnabled)
                .putBoolean(KEY_STATUS_BAR_SHOW_TIME_LEFT, payload.statusBarShowTimeLeft)
                .putBoolean(KEY_DISTRACTION_FREE_MODE, payload.distractionFreeMode)
                .putBoolean(KEY_FOOTNOTE_POPUP_ENABLED, payload.footnotePopupEnabled)
                .putBoolean(KEY_IMAGE_ZOOM_ENABLED, payload.imageZoomEnabled)
                .putString(KEY_TAP_ZONE_SCHEME, validTapScheme)
                .putBoolean(KEY_SLEEP_TIMER_ENABLED, payload.sleepTimerEnabled)
                .putInt(KEY_SLEEP_TIMER_DURATION, payload.sleepTimerDuration)
                .putBoolean(KEY_SHAKE_TO_EXTEND_ENABLED, payload.shakeToExtendEnabled)
                .putInt(KEY_AUTO_SCROLL_SECONDS_PER_PAGE, clampedScrollSec)
                .putInt(KEY_READING_CHARS_PER_MINUTE, clampedCpm)
                .putFloat(KEY_TTS_SPEECH_RATE, clampedSpeechRate)
                .putFloat(KEY_TTS_PITCH, clampedPitch)
                .putString(KEY_TTS_VOICE_NAME, payload.ttsVoiceName.trim())
                .putBoolean(KEY_TTS_HIGHLIGHT_ENABLED, payload.ttsHighlightEnabled)
                .putString(KEY_TTS_HIGHLIGHT_COLOR, validTtsColor)
                .putBoolean(KEY_TTS_SLEEP_FADE_OUT_ENABLED, payload.ttsSleepFadeOutEnabled)
                .putBoolean(KEY_TTS_STOP_AT_CHAPTER_END, payload.ttsStopAtChapterEnd)
                .putBoolean(KEY_TTS_SMART_CLEANUP_ENABLED, payload.ttsSmartCleanupEnabled)
                .putString(
                    KEY_SORT_OPTION,
                    when (payload.librarySortOption) {
                        SORT_TITLE_ASC,
                        SORT_TITLE_DESC,
                        SORT_AUTHOR_ASC,
                        SORT_AUTHOR_DESC,
                        SORT_DATE_DESC,
                        SORT_DATE_ASC,
                        SORT_PROGRESS_DESC,
                        SORT_PROGRESS_ASC,
                        SORT_RECOMMENDED -> payload.librarySortOption
                        else -> SORT_DATE_DESC
                    }
                )
                .putBoolean(KEY_LIBRARY_GROUP_SERIES, payload.libraryGroupSeries)
                .putBoolean(KEY_LIBRARY_GRID_VIEW, payload.libraryGridView)
                .putBoolean(KEY_SHOW_ALL_FORMATS, payload.showAllFormats)
                .putLong(KEY_PROFILE_MODIFIED_AT, payload.updatedAt)
                .apply()
        } finally {
            isApplyingRemoteSync = false
        }
        notifyChanged()
        notifyTtsChanged()
        notifyAutoScrollChanged()
        return true
    }

    private fun getPrefs(context: Context): SharedPreferences {
        if (prefs == null) {
            val appContext = context.applicationContext ?: context
            prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
        return prefs!!
    }

    fun notifyChanged() {
        _settingsChanged.tryEmit(Unit)
    }

    fun notifyTtsChanged() {
        _ttsSettingsChanged.tryEmit(Unit)
    }

    fun notifyAutoScrollChanged() {
        _autoScrollSettingsChanged.tryEmit(Unit)
    }

    fun isAppAutoThemeEnabled(context: Context): Boolean {
        if (cachedAppAutoTheme == null) {
            cachedAppAutoTheme = getPrefs(context).getBoolean(KEY_APP_AUTO_THEME, false)
        }
        return cachedAppAutoTheme!!
    }

    fun setAppAutoThemeEnabled(context: Context, enabled: Boolean) {
        if (cachedAppAutoTheme == enabled) return
        cachedAppAutoTheme = enabled
        getPrefs(context).edit().putBoolean(KEY_APP_AUTO_THEME, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isReaderAutoThemeEnabled(context: Context): Boolean {
        if (cachedReaderAutoTheme == null) {
            cachedReaderAutoTheme = getPrefs(context).getBoolean(KEY_READER_AUTO_THEME, false)
        }
        return cachedReaderAutoTheme!!
    }

    fun setReaderAutoThemeEnabled(context: Context, enabled: Boolean) {
        if (cachedReaderAutoTheme == enabled) return
        cachedReaderAutoTheme = enabled
        getPrefs(context).edit().putBoolean(KEY_READER_AUTO_THEME, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isAutoThemeEnabled(context: Context): Boolean = isAppAutoThemeEnabled(context)

    fun setAutoThemeEnabled(context: Context, enabled: Boolean) = setAppAutoThemeEnabled(context, enabled)

    fun isAutoLightNightEnabled(context: Context): Boolean = isReaderAutoThemeEnabled(context)

    fun setAutoLightNightEnabled(context: Context, enabled: Boolean) = setReaderAutoThemeEnabled(context, enabled)

    fun isAutoBrightnessEnabled(context: Context): Boolean {
        if (cachedAutoBrightness == null) {
            cachedAutoBrightness = getPrefs(context).getBoolean(KEY_AUTO_BRIGHTNESS, false)
        }
        return cachedAutoBrightness!!
    }

    fun setAutoBrightnessEnabled(context: Context, enabled: Boolean) {
        if (cachedAutoBrightness == enabled) return
        cachedAutoBrightness = enabled
        getPrefs(context).edit().putBoolean(KEY_AUTO_BRIGHTNESS, enabled).apply()
        notifyChanged()
    }

    fun isAmberFilterEnabled(context: Context): Boolean {
        if (cachedAmberFilterEnabled == null) {
            cachedAmberFilterEnabled = getPrefs(context).getBoolean(KEY_AMBER_FILTER_ENABLED, false)
        }
        return cachedAmberFilterEnabled!!
    }

    fun setAmberFilterEnabled(context: Context, enabled: Boolean) {
        if (cachedAmberFilterEnabled == enabled) return
        cachedAmberFilterEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_AMBER_FILTER_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getAmberFilterIntensity(context: Context): Int {
        if (cachedAmberFilterIntensity == null) {
            cachedAmberFilterIntensity = getPrefs(context).getInt(KEY_AMBER_FILTER_INTENSITY, 30)
        }
        return cachedAmberFilterIntensity!!
    }

    fun setAmberFilterIntensity(context: Context, intensity: Int) {
        if (cachedAmberFilterIntensity == intensity) return
        cachedAmberFilterIntensity = intensity
        getPrefs(context).edit().putInt(KEY_AMBER_FILTER_INTENSITY, intensity).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isSleepTimerEnabled(context: Context): Boolean {
        if (cachedSleepTimerEnabled == null) {
            cachedSleepTimerEnabled = getPrefs(context).getBoolean(KEY_SLEEP_TIMER_ENABLED, false)
        }
        return cachedSleepTimerEnabled!!
    }

    fun setSleepTimerEnabled(context: Context, enabled: Boolean) {
        if (cachedSleepTimerEnabled == enabled) return
        cachedSleepTimerEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_SLEEP_TIMER_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getSleepTimerDuration(context: Context): Int {
        if (cachedSleepTimerDuration == null) {
            cachedSleepTimerDuration = getPrefs(context).getInt(KEY_SLEEP_TIMER_DURATION, 30)
        }
        return cachedSleepTimerDuration!!
    }

    fun setSleepTimerDuration(context: Context, duration: Int) {
        if (cachedSleepTimerDuration == duration) return
        cachedSleepTimerDuration = duration
        getPrefs(context).edit().putInt(KEY_SLEEP_TIMER_DURATION, duration).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isShakeToExtendEnabled(context: Context): Boolean {
        if (cachedShakeToExtendEnabled == null) {
            cachedShakeToExtendEnabled = getPrefs(context).getBoolean(KEY_SHAKE_TO_EXTEND_ENABLED, true)
        }
        return cachedShakeToExtendEnabled!!
    }

    fun setShakeToExtendEnabled(context: Context, enabled: Boolean) {
        if (cachedShakeToExtendEnabled == enabled) return
        cachedShakeToExtendEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_SHAKE_TO_EXTEND_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isExtraDimEnabled(context: Context): Boolean {
        if (cachedExtraDimEnabled == null) {
            cachedExtraDimEnabled = getPrefs(context).getBoolean(KEY_EXTRA_DIM_ENABLED, false)
        }
        return cachedExtraDimEnabled!!
    }

    fun setExtraDimEnabled(context: Context, enabled: Boolean) {
        if (cachedExtraDimEnabled == enabled) return
        cachedExtraDimEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_EXTRA_DIM_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getExtraDimIntensity(context: Context): Int {
        if (cachedExtraDimIntensity == null) {
            cachedExtraDimIntensity = getPrefs(context).getInt(KEY_EXTRA_DIM_INTENSITY, 40)
        }
        return cachedExtraDimIntensity!!
    }

    fun setExtraDimIntensity(context: Context, intensity: Int) {
        if (cachedExtraDimIntensity == intensity) return
        cachedExtraDimIntensity = intensity
        getPrefs(context).edit().putInt(KEY_EXTRA_DIM_INTENSITY, intensity).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getTheme(context: Context): String {
        if (cachedTheme == null) {
            cachedTheme = getPrefs(context).getString(KEY_THEME, "dark") ?: "dark"
        }
        return cachedTheme!!
    }

    fun setTheme(context: Context, theme: String) {
        if (cachedTheme == theme) return
        cachedTheme = theme
        val prefs = getPrefs(context)
        if (theme != "dark") {
            cachedPrevTheme = theme
            prefs.edit().putString(KEY_PREVIOUS_THEME, theme).apply()
        }
        prefs.edit().putString(KEY_THEME, theme).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getPreviousTheme(context: Context): String {
        if (cachedPrevTheme == null) {
            cachedPrevTheme = getPrefs(context).getString(KEY_PREVIOUS_THEME, "light") ?: "light"
        }
        return cachedPrevTheme!!
    }

    fun getFontSize(context: Context): Float {
        if (cachedFontSize == null) {
            cachedFontSize = getPrefs(context).getFloat(KEY_FONT_SIZE, 18f)
        }
        return cachedFontSize!!
    }

    fun setFontSize(context: Context, size: Float) {
        if (cachedFontSize == size) return
        cachedFontSize = size
        getPrefs(context).edit().putFloat(KEY_FONT_SIZE, size).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getFontFamily(context: Context): String {
        if (cachedFontFamily == null) {
            cachedFontFamily = getPrefs(context).getString(KEY_FONT_FAMILY, "Roboto") ?: "Roboto"
        }
        return cachedFontFamily!!
    }

    fun setFontFamily(context: Context, family: String) {
        if (cachedFontFamily == family) return
        cachedFontFamily = family
        getPrefs(context).edit().putString(KEY_FONT_FAMILY, family).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getFontWeight(context: Context): String {
        if (cachedFontWeight == null) {
            cachedFontWeight = getPrefs(context).getString(KEY_FONT_WEIGHT, "400") ?: "400"
        }
        return cachedFontWeight!!
    }

    fun getFontWeightAsInt(context: Context): Int {
        val weightStr = getFontWeight(context)
        return weightStr.toIntOrNull() ?: when (weightStr) {
            "Normal" -> 400
            "Medium" -> 500
            "Bold" -> 700
            "ExtraBold" -> 800
            else -> 400
        }
    }

    fun setFontWeight(context: Context, weight: String) {
        if (cachedFontWeight == weight) return
        cachedFontWeight = weight
        getPrefs(context).edit().putString(KEY_FONT_WEIGHT, weight).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getLineSpacing(context: Context): Float {
        if (cachedLineSpacing == null) {
            cachedLineSpacing = getPrefs(context).getFloat(KEY_LINE_SPACING, 1.2f)
        }
        return cachedLineSpacing!!
    }

    fun setLineSpacing(context: Context, spacing: Float) {
        if (cachedLineSpacing == spacing) return
        cachedLineSpacing = spacing
        getPrefs(context).edit().putFloat(KEY_LINE_SPACING, spacing).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getBrightness(context: Context): Float {
        if (cachedBrightness == null) {
            cachedBrightness = getPrefs(context).getFloat(KEY_BRIGHTNESS, -1f)
        }
        return cachedBrightness!!
    }

    fun setBrightness(context: Context, brightness: Float) {
        if (cachedBrightness == brightness) return
        cachedBrightness = brightness
        getPrefs(context).edit().putFloat(KEY_BRIGHTNESS, brightness).apply()
    }

    fun getPageAnimation(context: Context): String {
        if (cachedPageAnimation == null) {
            cachedPageAnimation = getPrefs(context).getString(KEY_PAGE_ANIMATION, "slide") ?: "slide"
        }
        return cachedPageAnimation!!
    }

    fun setPageAnimation(context: Context, mode: String) {
        if (cachedPageAnimation == mode) return
        cachedPageAnimation = mode
        getPrefs(context).edit().putString(KEY_PAGE_ANIMATION, mode).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isHyphenationEnabled(context: Context): Boolean {
        if (cachedHyphenationEnabled == null) {
            cachedHyphenationEnabled = getPrefs(context).getBoolean(KEY_HYPHENATION_ENABLED, true)
        }
        return cachedHyphenationEnabled!!
    }

    fun setHyphenationEnabled(context: Context, enabled: Boolean) {
        if (cachedHyphenationEnabled == enabled) return
        cachedHyphenationEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_HYPHENATION_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getLastReadBookSha1(context: Context): String? {
        return getPrefs(context).getString(KEY_LAST_READ_BOOK_SHA1, null)
    }

    fun setLastReadBookSha1(context: Context, sha1: String?) {
        getPrefs(context).edit().putString(KEY_LAST_READ_BOOK_SHA1, sha1).apply()
    }

    fun getReadingTheme(context: Context): String {
        if (cachedReadingTheme == null) {
            cachedReadingTheme = getPrefs(context).getString(KEY_READING_THEME, "sepia") ?: "sepia"
        }
        return cachedReadingTheme!!
    }

    fun isNightTheme(theme: String): Boolean {
        return theme == "dark" || theme == "amoled" || theme == "contrast"
    }

    fun setReadingTheme(context: Context, theme: String) {
        cachedReadingTheme = theme
        cachedReaderAutoTheme = false
        cachedAppAutoTheme = false
        val editor = getPrefs(context).edit()
            .putString(KEY_READING_THEME, theme)
            .putBoolean(KEY_READER_AUTO_THEME, false)
            .putBoolean(KEY_APP_AUTO_THEME, false)
        
        if (isNightTheme(theme)) {
            cachedUserPreferredNightTheme = theme
            editor.putString("user_preferred_night_theme", theme)
        } else {
            cachedUserPreferredDayTheme = theme
            editor.putString("user_preferred_day_theme", theme)
        }
        
        editor.apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getUserPreferredDayTheme(context: Context): String {
        if (cachedUserPreferredDayTheme == null) {
            cachedUserPreferredDayTheme = getPrefs(context).getString("user_preferred_day_theme", null)
            if (cachedUserPreferredDayTheme == null) {
                val current = getPrefs(context).getString(KEY_READING_THEME, "sepia") ?: "sepia"
                cachedUserPreferredDayTheme = if (!isNightTheme(current)) current else "sepia"
            }
        }
        return cachedUserPreferredDayTheme!!
    }

    fun getUserPreferredNightTheme(context: Context): String {
        if (cachedUserPreferredNightTheme == null) {
            cachedUserPreferredNightTheme = getPrefs(context).getString("user_preferred_night_theme", null)
            if (cachedUserPreferredNightTheme == null) {
                val current = getPrefs(context).getString(KEY_READING_THEME, "dark") ?: "dark"
                cachedUserPreferredNightTheme = if (isNightTheme(current)) current else "dark"
            }
        }
        return cachedUserPreferredNightTheme!!
    }

    fun setAutoReadingTheme(context: Context, theme: String) {
        if (cachedReadingTheme == theme) return
        cachedReadingTheme = theme
        getPrefs(context).edit().putString(KEY_READING_THEME, theme).apply()
        notifyChanged()
    }



    fun isShowAllFormatsEnabled(context: Context): Boolean {
        if (cachedShowAllFormats == null) {
            cachedShowAllFormats = getPrefs(context).getBoolean(KEY_SHOW_ALL_FORMATS, false)
        }
        return cachedShowAllFormats!!
    }

    fun setShowAllFormatsEnabled(context: Context, enabled: Boolean) {
        if (cachedShowAllFormats == enabled) return
        cachedShowAllFormats = enabled
        getPrefs(context).edit().putBoolean(KEY_SHOW_ALL_FORMATS, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isCurrentlyReading(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_IS_READING, false)
    }

    fun setCurrentlyReading(context: Context, isReading: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_IS_READING, isReading).apply()
    }

    fun isAutoSyncEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_AUTO_SYNC, false)
    }

    fun setAutoSyncEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_AUTO_SYNC, enabled).apply()
        notifyChanged()
    }

    fun getAutoSyncIntervalDays(context: Context): Int {
        return getPrefs(context).getInt(KEY_AUTO_SYNC_INTERVAL_DAYS, 1)
    }

    fun setAutoSyncIntervalDays(context: Context, days: Int) {
        getPrefs(context).edit().putInt(KEY_AUTO_SYNC_INTERVAL_DAYS, days).apply()
        notifyChanged()
    }

    fun getAutoSyncStartTime(context: Context): String {
        return getPrefs(context).getString(KEY_AUTO_SYNC_START_TIME, "03:00") ?: "03:00"
    }

    fun setAutoSyncStartTime(context: Context, time: String) {
        getPrefs(context).edit().putString(KEY_AUTO_SYNC_START_TIME, time).apply()
        notifyChanged()
    }

    fun isKaraDavAutoSyncEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_KARADAV_AUTO_SYNC, false)
    }

    fun setKaraDavAutoSyncEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_KARADAV_AUTO_SYNC, enabled).apply()
        notifyChanged()
    }

    fun getKaraDavAutoSyncIntervalDays(context: Context): Int {
        return getPrefs(context).getInt(KEY_KARADAV_AUTO_SYNC_INTERVAL_DAYS, 1)
    }

    fun setKaraDavAutoSyncIntervalDays(context: Context, days: Int) {
        getPrefs(context).edit().putInt(KEY_KARADAV_AUTO_SYNC_INTERVAL_DAYS, days).apply()
        notifyChanged()
    }

    fun getKaraDavAutoSyncStartTime(context: Context): String {
        return getPrefs(context).getString(KEY_KARADAV_AUTO_SYNC_START_TIME, "03:00") ?: "03:00"
    }

    fun setKaraDavAutoSyncStartTime(context: Context, time: String) {
        getPrefs(context).edit().putString(KEY_KARADAV_AUTO_SYNC_START_TIME, time).apply()
        notifyChanged()
    }

    fun isAnyAutoSyncEnabled(context: Context): Boolean {
        return isAutoSyncEnabled(context) || isKaraDavAutoSyncEnabled(context)
    }

    private var ambientLux: Float = 100f

    fun getAmbientLux(): Float = ambientLux

    fun setAmbientLux(context: Context, lux: Float) {
        val oldBand = when {
            ambientLux < 10f -> 0
            ambientLux <= 150f -> 1
            else -> 2
        }
        val newBand = when {
            lux < 10f -> 0
            lux <= 150f -> 1
            else -> 2
        }
        ambientLux = lux
        if (oldBand != newBand) {
            notifyChanged()
        }
    }

    fun isHapticFeedbackEnabled(context: Context): Boolean {
        if (cachedHapticFeedbackEnabled == null) {
            cachedHapticFeedbackEnabled = getPrefs(context).getBoolean(KEY_HAPTIC_FEEDBACK_ENABLED, true)
        }
        return cachedHapticFeedbackEnabled!!
    }

    fun setHapticFeedbackEnabled(context: Context, enabled: Boolean) {
        if (cachedHapticFeedbackEnabled == enabled) return
        cachedHapticFeedbackEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_HAPTIC_FEEDBACK_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getLetterSpacing(context: Context): Float {
        if (cachedLetterSpacing == null) {
            cachedLetterSpacing = getPrefs(context).getFloat(KEY_LETTER_SPACING, 0.0f)
        }
        return cachedLetterSpacing!!
    }

    fun setLetterSpacing(context: Context, spacing: Float) {
        if (cachedLetterSpacing == spacing) return
        cachedLetterSpacing = spacing
        getPrefs(context).edit().putFloat(KEY_LETTER_SPACING, spacing).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getWordSpacing(context: Context): Float {
        if (cachedWordSpacing == null) {
            cachedWordSpacing = getPrefs(context).getFloat(KEY_WORD_SPACING, 0.0f)
        }
        return cachedWordSpacing!!
    }

    fun setWordSpacing(context: Context, spacing: Float) {
        if (cachedWordSpacing == spacing) return
        cachedWordSpacing = spacing
        getPrefs(context).edit().putFloat(KEY_WORD_SPACING, spacing).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getParagraphIndent(context: Context): Int {
        if (cachedParagraphIndent == null) {
            // Default 12dp indent is standard and beautiful for literature reading
            cachedParagraphIndent = getPrefs(context).getInt(KEY_PARAGRAPH_INDENT, 12)
        }
        return cachedParagraphIndent!!
    }

    fun setParagraphIndent(context: Context, indent: Int) {
        if (cachedParagraphIndent == indent) return
        cachedParagraphIndent = indent
        getPrefs(context).edit().putInt(KEY_PARAGRAPH_INDENT, indent).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isSilentModeEnabled(context: Context): Boolean {
        if (cachedSilentModeEnabled == null) {
            cachedSilentModeEnabled = getPrefs(context).getBoolean(KEY_SILENT_MODE_ENABLED, false)
        }
        return cachedSilentModeEnabled!!
    }

    fun setSilentModeEnabled(context: Context, enabled: Boolean) {
        if (cachedSilentModeEnabled == enabled) return
        cachedSilentModeEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_SILENT_MODE_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isStatusBarEnabled(context: Context): Boolean {
        if (cachedStatusBarEnabled == null) {
            cachedStatusBarEnabled = getPrefs(context).getBoolean(KEY_STATUS_BAR_ENABLED, true)
        }
        return cachedStatusBarEnabled!!
    }

    fun setStatusBarEnabled(context: Context, enabled: Boolean) {
        if (cachedStatusBarEnabled == enabled) return
        cachedStatusBarEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_STATUS_BAR_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    private var cachedDistractionFreeEnabled: Boolean? = null

    fun isDistractionFreeEnabled(context: Context): Boolean {
        if (cachedDistractionFreeEnabled == null) {
            cachedDistractionFreeEnabled = getPrefs(context).getBoolean(KEY_DISTRACTION_FREE_MODE, false)
        }
        return cachedDistractionFreeEnabled!!
    }

    fun setDistractionFreeEnabled(context: Context, enabled: Boolean) {
        if (cachedDistractionFreeEnabled == enabled) return
        cachedDistractionFreeEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_DISTRACTION_FREE_MODE, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    const val KEY_LANGUAGE = "language"
    private var cachedLanguage: String? = null

    fun getLanguage(context: Context): String {
        if (cachedLanguage == null) {
            cachedLanguage = getPrefs(context).getString(KEY_LANGUAGE, "ru") ?: "ru"
        }
        return cachedLanguage!!
    }

    fun setLanguage(context: Context, lang: String) {
        if (cachedLanguage == lang) return
        cachedLanguage = lang
        getPrefs(context).edit().putString(KEY_LANGUAGE, lang).apply()
        notifyChanged()
    }

    fun getSortOption(context: Context): String {
        return getPrefs(context).getString(KEY_SORT_OPTION, SORT_DATE_DESC) ?: SORT_DATE_DESC
    }

    fun setSortOption(context: Context, option: String) {
        val current = getSortOption(context)
        getPrefs(context).edit().putString(KEY_SORT_OPTION, option).apply()
        if (current != option) {
            touchProfileModified(context)
        }
        notifyChanged()
    }

    fun isLibrarySeriesGroupingEnabled(context: Context): Boolean {
        if (cachedLibraryGroupSeries == null) {
            cachedLibraryGroupSeries = getPrefs(context).getBoolean(KEY_LIBRARY_GROUP_SERIES, false)
        }
        return cachedLibraryGroupSeries!!
    }

    fun setLibrarySeriesGroupingEnabled(context: Context, enabled: Boolean) {
        if (cachedLibraryGroupSeries == enabled) return
        cachedLibraryGroupSeries = enabled
        getPrefs(context).edit().putBoolean(KEY_LIBRARY_GROUP_SERIES, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isLibraryGridView(context: Context): Boolean {
        if (cachedLibraryGridView == null) {
            cachedLibraryGridView = getPrefs(context).getBoolean(KEY_LIBRARY_GRID_VIEW, true)
        }
        return cachedLibraryGridView!!
    }

    fun setLibraryGridView(context: Context, isGrid: Boolean) {
        if (cachedLibraryGridView == isGrid) return
        cachedLibraryGridView = isGrid
        getPrefs(context).edit().putBoolean(KEY_LIBRARY_GRID_VIEW, isGrid).apply()
        touchProfileModified(context)
    }

    fun getTtsSpeechRate(context: Context): Float {
        if (cachedTtsSpeechRate == null) {
            cachedTtsSpeechRate = getPrefs(context).getFloat(KEY_TTS_SPEECH_RATE, 1.0f).coerceIn(0.75f, 2.0f)
        }
        return cachedTtsSpeechRate!!
    }

    fun setTtsSpeechRate(context: Context, rate: Float) {
        val clamped = rate.coerceIn(0.75f, 2.0f)
        val current = cachedTtsSpeechRate
        if (current != null && kotlin.math.abs(current - clamped) < 0.005f) return
        cachedTtsSpeechRate = clamped
        getPrefs(context).edit().putFloat(KEY_TTS_SPEECH_RATE, clamped).apply()
        touchProfileModified(context)
        notifyTtsChanged()
    }

    fun getTtsPitch(context: Context): Float {
        if (cachedTtsPitch == null) {
            cachedTtsPitch = getPrefs(context).getFloat(KEY_TTS_PITCH, 1.0f).coerceIn(0.7f, 1.4f)
        }
        return cachedTtsPitch!!
    }

    fun setTtsPitch(context: Context, pitch: Float) {
        val clamped = pitch.coerceIn(0.7f, 1.4f)
        val current = cachedTtsPitch
        if (current != null && kotlin.math.abs(current - clamped) < 0.005f) return
        cachedTtsPitch = clamped
        getPrefs(context).edit().putFloat(KEY_TTS_PITCH, clamped).apply()
        touchProfileModified(context)
        notifyTtsChanged()
    }

    fun getTtsVoiceName(context: Context): String {
        if (cachedTtsVoiceName == null) {
            cachedTtsVoiceName = getPrefs(context).getString(KEY_TTS_VOICE_NAME, "") ?: ""
        }
        return cachedTtsVoiceName!!
    }

    fun setTtsVoiceName(context: Context, voiceName: String) {
        val normalized = voiceName.trim()
        if (cachedTtsVoiceName == normalized) return
        cachedTtsVoiceName = normalized
        getPrefs(context).edit().putString(KEY_TTS_VOICE_NAME, normalized).apply()
        touchProfileModified(context)
        notifyTtsChanged()
    }

    fun isTtsHighlightEnabled(context: Context): Boolean {
        if (cachedTtsHighlightEnabled == null) {
            cachedTtsHighlightEnabled = getPrefs(context).getBoolean(KEY_TTS_HIGHLIGHT_ENABLED, true)
        }
        return cachedTtsHighlightEnabled!!
    }

    fun setTtsHighlightEnabled(context: Context, enabled: Boolean) {
        if (cachedTtsHighlightEnabled == enabled) return
        cachedTtsHighlightEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_TTS_HIGHLIGHT_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyTtsChanged()
    }

    fun getTtsHighlightColor(context: Context): String {
        if (cachedTtsHighlightColor == null) {
            cachedTtsHighlightColor = getPrefs(context).getString(KEY_TTS_HIGHLIGHT_COLOR, "gold") ?: "gold"
        }
        return cachedTtsHighlightColor!!
    }

    fun setTtsHighlightColor(context: Context, colorKey: String) {
        val valid = when (colorKey) {
            "blue", "green", "purple" -> colorKey
            else -> "gold"
        }
        if (cachedTtsHighlightColor == valid) return
        cachedTtsHighlightColor = valid
        getPrefs(context).edit().putString(KEY_TTS_HIGHLIGHT_COLOR, valid).apply()
        touchProfileModified(context)
        notifyTtsChanged()
    }

    fun getTextAlignment(context: Context): String {
        if (cachedTextAlignment == null) {
            cachedTextAlignment = getPrefs(context).getString(KEY_TEXT_ALIGNMENT, "justify") ?: "justify"
        }
        return cachedTextAlignment!!
    }

    fun setTextAlignment(context: Context, alignment: String) {
        val valid = when (alignment) {
            "left", "center", "right" -> alignment
            else -> "justify"
        }
        if (cachedTextAlignment == valid) return
        cachedTextAlignment = valid
        getPrefs(context).edit().putString(KEY_TEXT_ALIGNMENT, valid).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getSideMarginsDp(context: Context): Int {
        if (cachedSideMarginsDp == null) {
            cachedSideMarginsDp = getPrefs(context).getInt(KEY_SIDE_MARGINS_DP, 12).coerceIn(4, 40)
        }
        return cachedSideMarginsDp!!
    }

    fun setSideMarginsDp(context: Context, marginsDp: Int) {
        val clamped = marginsDp.coerceIn(4, 40)
        if (cachedSideMarginsDp == clamped) return
        cachedSideMarginsDp = clamped
        getPrefs(context).edit().putInt(KEY_SIDE_MARGINS_DP, clamped).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isAutoScrollEnabled(context: Context): Boolean {
        if (cachedAutoScrollEnabled == null) {
            cachedAutoScrollEnabled = getPrefs(context).getBoolean(KEY_AUTO_SCROLL_ENABLED, false)
        }
        return cachedAutoScrollEnabled!!
    }

    fun setAutoScrollEnabled(context: Context, enabled: Boolean) {
        if (cachedAutoScrollEnabled == enabled) return
        cachedAutoScrollEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_AUTO_SCROLL_ENABLED, enabled).apply()
        notifyAutoScrollChanged()
    }

    fun getAutoScrollSecondsPerPage(context: Context): Int {
        if (cachedAutoScrollSeconds == null) {
            cachedAutoScrollSeconds = getPrefs(context).getInt(KEY_AUTO_SCROLL_SECONDS_PER_PAGE, 18).coerceIn(5, 90)
        }
        return cachedAutoScrollSeconds!!
    }

    fun setAutoScrollSecondsPerPage(context: Context, seconds: Int) {
        val clamped = seconds.coerceIn(5, 90)
        if (cachedAutoScrollSeconds == clamped) return
        cachedAutoScrollSeconds = clamped
        getPrefs(context).edit().putInt(KEY_AUTO_SCROLL_SECONDS_PER_PAGE, clamped).apply()
        touchProfileModified(context)
        notifyAutoScrollChanged()
    }

    fun isStatusBarShowTimeLeftEnabled(context: Context): Boolean {
        if (cachedStatusBarShowTimeLeft == null) {
            cachedStatusBarShowTimeLeft = getPrefs(context).getBoolean(KEY_STATUS_BAR_SHOW_TIME_LEFT, true)
        }
        return cachedStatusBarShowTimeLeft!!
    }

    fun setStatusBarShowTimeLeftEnabled(context: Context, enabled: Boolean) {
        if (cachedStatusBarShowTimeLeft == enabled) return
        cachedStatusBarShowTimeLeft = enabled
        getPrefs(context).edit().putBoolean(KEY_STATUS_BAR_SHOW_TIME_LEFT, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getReadingCharsPerMinute(context: Context): Int {
        if (cachedReadingCharsPerMinute == null) {
            cachedReadingCharsPerMinute = getPrefs(context)
                .getInt(KEY_READING_CHARS_PER_MINUTE, ReadingTimeEstimator.DEFAULT_CHARS_PER_MINUTE)
                .coerceIn(ReadingTimeEstimator.MIN_CHARS_PER_MINUTE, ReadingTimeEstimator.MAX_CHARS_PER_MINUTE)
        }
        return cachedReadingCharsPerMinute!!
    }

    fun setReadingCharsPerMinute(context: Context, cpm: Int) {
        val clamped = cpm.coerceIn(ReadingTimeEstimator.MIN_CHARS_PER_MINUTE, ReadingTimeEstimator.MAX_CHARS_PER_MINUTE)
        if (cachedReadingCharsPerMinute == clamped) return
        cachedReadingCharsPerMinute = clamped
        getPrefs(context).edit().putInt(KEY_READING_CHARS_PER_MINUTE, clamped).apply()
    }

    fun resetReadingCharsPerMinute(context: Context) {
        cachedReadingCharsPerMinute = ReadingTimeEstimator.DEFAULT_CHARS_PER_MINUTE
        getPrefs(context).edit().putInt(KEY_READING_CHARS_PER_MINUTE, ReadingTimeEstimator.DEFAULT_CHARS_PER_MINUTE).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isTtsSleepFadeOutEnabled(context: Context): Boolean {
        if (cachedTtsSleepFadeOutEnabled == null) {
            cachedTtsSleepFadeOutEnabled = getPrefs(context).getBoolean(KEY_TTS_SLEEP_FADE_OUT_ENABLED, true)
        }
        return cachedTtsSleepFadeOutEnabled!!
    }

    fun setTtsSleepFadeOutEnabled(context: Context, enabled: Boolean) {
        if (cachedTtsSleepFadeOutEnabled == enabled) return
        cachedTtsSleepFadeOutEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_TTS_SLEEP_FADE_OUT_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyTtsChanged()
    }

    fun isTtsStopAtChapterEndEnabled(context: Context): Boolean {
        if (cachedTtsStopAtChapterEnd == null) {
            cachedTtsStopAtChapterEnd = getPrefs(context).getBoolean(KEY_TTS_STOP_AT_CHAPTER_END, false)
        }
        return cachedTtsStopAtChapterEnd!!
    }

    fun setTtsStopAtChapterEndEnabled(context: Context, enabled: Boolean) {
        if (cachedTtsStopAtChapterEnd == enabled) return
        cachedTtsStopAtChapterEnd = enabled
        getPrefs(context).edit().putBoolean(KEY_TTS_STOP_AT_CHAPTER_END, enabled).apply()
        touchProfileModified(context)
        notifyTtsChanged()
    }

    fun isTtsSmartCleanupEnabled(context: Context): Boolean {
        if (cachedTtsSmartCleanupEnabled == null) {
            cachedTtsSmartCleanupEnabled = getPrefs(context).getBoolean(KEY_TTS_SMART_CLEANUP_ENABLED, true)
        }
        return cachedTtsSmartCleanupEnabled!!
    }

    fun setTtsSmartCleanupEnabled(context: Context, enabled: Boolean) {
        if (cachedTtsSmartCleanupEnabled == enabled) return
        cachedTtsSmartCleanupEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_TTS_SMART_CLEANUP_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyTtsChanged()
    }

    fun isFootnotePopupEnabled(context: Context): Boolean {
        if (cachedFootnotePopupEnabled == null) {
            cachedFootnotePopupEnabled = getPrefs(context).getBoolean(KEY_FOOTNOTE_POPUP_ENABLED, true)
        }
        return cachedFootnotePopupEnabled!!
    }

    fun setFootnotePopupEnabled(context: Context, enabled: Boolean) {
        if (cachedFootnotePopupEnabled == enabled) return
        cachedFootnotePopupEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_FOOTNOTE_POPUP_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun isImageZoomEnabled(context: Context): Boolean {
        if (cachedImageZoomEnabled == null) {
            cachedImageZoomEnabled = getPrefs(context).getBoolean(KEY_IMAGE_ZOOM_ENABLED, true)
        }
        return cachedImageZoomEnabled!!
    }

    fun setImageZoomEnabled(context: Context, enabled: Boolean) {
        if (cachedImageZoomEnabled == enabled) return
        cachedImageZoomEnabled = enabled
        getPrefs(context).edit().putBoolean(KEY_IMAGE_ZOOM_ENABLED, enabled).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun getTapZoneScheme(context: Context): String {
        if (cachedTapZoneScheme == null) {
            cachedTapZoneScheme = getPrefs(context).getString(KEY_TAP_ZONE_SCHEME, TAP_ZONE_CLASSIC) ?: TAP_ZONE_CLASSIC
        }
        return cachedTapZoneScheme ?: TAP_ZONE_CLASSIC
    }

    fun setTapZoneScheme(context: Context, scheme: String) {
        val normalized = when (scheme) {
            TAP_ZONE_ONE_HAND, TAP_ZONE_NEXT_EVERYWHERE, TAP_ZONE_DISABLED -> scheme
            else -> TAP_ZONE_CLASSIC
        }
        if (cachedTapZoneScheme == normalized) return
        cachedTapZoneScheme = normalized
        getPrefs(context).edit().putString(KEY_TAP_ZONE_SCHEME, normalized).apply()
        touchProfileModified(context)
        notifyChanged()
    }

    fun applyLocale(context: Context): Context {
        val lang = getLanguage(context)
        val locale = java.util.Locale(lang)
        java.util.Locale.setDefault(locale)
        val config = android.content.res.Configuration(context.resources.configuration)
        config.setLocale(locale)
        if (context is android.app.Application) {
            @Suppress("DEPRECATION")
            context.resources.updateConfiguration(config, context.resources.displayMetrics)
            return context
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN_MR1) {
            return context.createConfigurationContext(config)
        } else {
            @Suppress("DEPRECATION")
            config.locale = locale
            @Suppress("DEPRECATION")
            context.resources.updateConfiguration(config, context.resources.displayMetrics)
            return context
        }
    }
}
