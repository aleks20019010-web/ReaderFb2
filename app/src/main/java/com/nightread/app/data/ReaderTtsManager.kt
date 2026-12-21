package com.nightread.app.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.nightread.app.service.ReaderTtsMediaService
import com.nightread.app.service.TtsMediaController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

data class TtsVoiceOption(
    val name: String,
    val label: String,
    val localeTag: String,
    val isNetwork: Boolean
)

data class TtsSegment(
    val index: Int,
    val startOffset: Int,
    val endOffset: Int,
    val text: String
)

data class ReaderTtsState(
    val isActive: Boolean = false,
    val isInitializing: Boolean = false,
    val isReady: Boolean = false,
    val isPlaying: Boolean = false,
    val speechRate: Float = 1.0f,
    val pitch: Float = 1.0f,
    val voiceName: String = "",
    val currentSegmentIndex: Int = 0,
    val totalSegments: Int = 0,
    val currentSnippet: String = "",
    val currentCharOffset: Int = 0,
    val currentEndOffset: Int = 0,
    val sleepFadeVolume: Float = 1.0f,
    val stopAtChapterEnd: Boolean = false,
    val errorMessage: String? = null
)

class ReaderTtsManager(
    context: Context,
    private val onOffsetChanged: (Int) -> Unit = {},
    private val onChapterEndStopped: () -> Unit = {}
) : TtsMediaController {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _state = MutableStateFlow(
        ReaderTtsState(
            speechRate = SettingsManager.getTtsSpeechRate(appContext),
            pitch = SettingsManager.getTtsPitch(appContext),
            voiceName = SettingsManager.getTtsVoiceName(appContext),
            stopAtChapterEnd = SettingsManager.isTtsStopAtChapterEndEnabled(appContext)
        )
    )
    val state: StateFlow<ReaderTtsState> = _state.asStateFlow()

    private var tts: TextToSpeech? = null
    private var segments: List<TtsSegment> = emptyList()
    private var preferredLocale: Locale = Locale("ru", "RU")
    private var activeUtteranceToken: String = ""
    private var pendingAutoPlayIndex: Int? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private var isReleased = false
    private var metaBookSha1: String = ""
    private var metaBookTitle: String = ""
    private var metaBookAuthor: String = ""
    private var chapterEndOffsets: List<Int> = emptyList()
    private var sleepFadeVolume: Float = 1.0f

    fun setBookMetadata(sha1: String, title: String, author: String) {
        metaBookSha1 = sha1
        metaBookTitle = title
        metaBookAuthor = author
        if (_state.value.isActive) {
            syncMediaNotification()
        }
    }

    fun setChapterBoundaries(endOffsets: List<Int>) {
        chapterEndOffsets = endOffsets.filter { it > 0 }.distinct().sorted()
    }

    fun setSleepFadeVolume(volume: Float) {
        val clamped = volume.coerceIn(0.08f, 1.0f)
        if (kotlin.math.abs(sleepFadeVolume - clamped) < 0.02f) return
        sleepFadeVolume = clamped
        _state.value = _state.value.copy(sleepFadeVolume = clamped)
    }

    fun toggleStopAtChapterEnd(): Boolean {
        val next = !_state.value.stopAtChapterEnd
        SettingsManager.setTtsStopAtChapterEndEnabled(appContext, next)
        _state.value = _state.value.copy(stopAtChapterEnd = next)
        return next
    }

    private fun findChapterBucketForOffset(offset: Int): Int {
        if (chapterEndOffsets.isEmpty()) return 0
        for (i in chapterEndOffsets.indices) {
            if (offset < chapterEndOffsets[i]) return i
        }
        return chapterEndOffsets.size
    }

    override fun onMediaPlay() {
        mainHandler.post {
            if (!isReleased) resume()
        }
    }

    override fun onMediaPause() {
        mainHandler.post {
            if (!isReleased) pause()
        }
    }

    override fun onMediaNext() {
        mainHandler.post {
            if (!isReleased) nextSentence()
        }
    }

    override fun onMediaPrev() {
        mainHandler.post {
            if (!isReleased) previousSentence()
        }
    }

    override fun onMediaStop() {
        mainHandler.post {
            if (!isReleased) stopAndClose()
        }
    }

    private fun syncMediaNotification() {
        val st = _state.value
        if (st.isActive) {
            ReaderTtsMediaService.registerController(this)
        }
        ReaderTtsMediaService.syncState(
            context = appContext,
            snapshot = ReaderTtsMediaService.TtsNotificationSnapshot(
                bookSha1 = metaBookSha1,
                bookTitle = metaBookTitle,
                bookAuthor = metaBookAuthor,
                snippet = st.currentSnippet,
                isActive = st.isActive,
                isPlaying = st.isPlaying,
                segmentIndex = st.currentSegmentIndex,
                totalSegments = st.totalSegments,
                speechRate = st.speechRate
            )
        )
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        mainHandler.post {
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    if (_state.value.isPlaying) {
                        pause()
                    }
                }
            }
        }
    }

    fun prepareBook(mainText: String) {
        val parsed = parseSegments(mainText)
        segments = parsed
        preferredLocale = detectLanguageLocale(parsed)
        val curIdx = _state.value.currentSegmentIndex.coerceIn(0, (parsed.size - 1).coerceAtLeast(0))
        _state.value = _state.value.copy(
            totalSegments = parsed.size,
            currentSegmentIndex = curIdx,
            currentSnippet = parsed.getOrNull(curIdx)?.text.orEmpty()
        )
        if (_state.value.isReady) {
            applyVoiceOrLanguage()
        }
    }

    fun startOrResumeFromOffset(offset: Int) {
        if (isReleased) return
        if (segments.isEmpty()) {
            _state.value = _state.value.copy(
                isActive = true,
                isPlaying = false,
                errorMessage = "Нет текста для озвучивания"
            )
            return
        }

        val targetIndex = findSegmentIndexForOffset(offset)
        _state.value = _state.value.copy(
            isActive = true,
            errorMessage = null,
            currentSegmentIndex = targetIndex,
            totalSegments = segments.size,
            currentSnippet = segments[targetIndex].text,
            currentCharOffset = segments[targetIndex].startOffset,
            currentEndOffset = segments[targetIndex].endOffset
        )
        playAtIndex(targetIndex)
    }

    fun togglePlayPause(fallbackOffset: Int) {
        val current = _state.value
        when {
            current.isPlaying -> pause()
            current.isActive && segments.isNotEmpty() -> {
                val idx = current.currentSegmentIndex.coerceIn(0, segments.lastIndex)
                playAtIndex(idx)
            }
            else -> startOrResumeFromOffset(fallbackOffset)
        }
    }

    fun pause() {
        activeUtteranceToken = ""
        pendingAutoPlayIndex = null
        sleepFadeVolume = 1.0f
        runCatching { tts?.stop() }
        abandonAudioFocus()
        _state.value = _state.value.copy(isPlaying = false, sleepFadeVolume = 1.0f)
        syncMediaNotification()
    }

    fun resume() {
        if (segments.isEmpty()) return
        val idx = _state.value.currentSegmentIndex.coerceIn(0, segments.lastIndex)
        playAtIndex(idx)
    }

    fun nextSentence() {
        if (segments.isEmpty()) return
        val nextIdx = (_state.value.currentSegmentIndex + 1).coerceAtMost(segments.lastIndex)
        val seg = segments[nextIdx]
        _state.value = _state.value.copy(
            currentSegmentIndex = nextIdx,
            currentSnippet = seg.text,
            currentCharOffset = seg.startOffset,
            currentEndOffset = seg.endOffset,
            errorMessage = null
        )
        onOffsetChanged(seg.startOffset)
        if (_state.value.isPlaying || _state.value.isInitializing) {
            playAtIndex(nextIdx)
        }
    }

    fun previousSentence() {
        if (segments.isEmpty()) return
        val prevIdx = (_state.value.currentSegmentIndex - 1).coerceAtLeast(0)
        val seg = segments[prevIdx]
        _state.value = _state.value.copy(
            currentSegmentIndex = prevIdx,
            currentSnippet = seg.text,
            currentCharOffset = seg.startOffset,
            currentEndOffset = seg.endOffset,
            errorMessage = null
        )
        onOffsetChanged(seg.startOffset)
        if (_state.value.isPlaying || _state.value.isInitializing) {
            playAtIndex(prevIdx)
        }
    }

    fun cycleSpeed(): Float {
        val current = _state.value.speechRate
        val idx = SPEED_PRESETS.indexOfFirst { kotlin.math.abs(it - current) < 0.05f }
        val nextSpeed = SPEED_PRESETS[(idx + 1) % SPEED_PRESETS.size]
        SettingsManager.setTtsSpeechRate(appContext, nextSpeed)
        _state.value = _state.value.copy(speechRate = nextSpeed)
        runCatching { tts?.setSpeechRate(nextSpeed) }
        if (_state.value.isPlaying) {
            playAtIndex(_state.value.currentSegmentIndex)
        }
        return nextSpeed
    }

    fun syncSettingsFromPrefs() {
        val newRate = SettingsManager.getTtsSpeechRate(appContext)
        val newPitch = SettingsManager.getTtsPitch(appContext)
        val newVoice = SettingsManager.getTtsVoiceName(appContext)
        val newStopChapterEnd = SettingsManager.isTtsStopAtChapterEndEnabled(appContext)
        val prev = _state.value
        val voiceOrToneChanged = kotlin.math.abs(prev.speechRate - newRate) > 0.005f ||
            kotlin.math.abs(prev.pitch - newPitch) > 0.005f ||
            prev.voiceName != newVoice
        if (!voiceOrToneChanged && prev.stopAtChapterEnd == newStopChapterEnd) return

        _state.value = prev.copy(
            speechRate = newRate,
            pitch = newPitch,
            voiceName = newVoice,
            stopAtChapterEnd = newStopChapterEnd
        )
        if (!voiceOrToneChanged) return
        val engine = tts
        if (engine != null && _state.value.isReady) {
            runCatching { engine.setSpeechRate(newRate) }
            runCatching { engine.setPitch(newPitch) }
            if (prev.voiceName != newVoice) {
                applyVoiceOrLanguage()
            }
            if (_state.value.isPlaying) {
                playAtIndex(_state.value.currentSegmentIndex)
            }
        }
    }

    fun stopAndClose() {
        activeUtteranceToken = ""
        pendingAutoPlayIndex = null
        sleepFadeVolume = 1.0f
        runCatching { tts?.stop() }
        abandonAudioFocus()
        _state.value = _state.value.copy(
            isActive = false,
            isInitializing = false,
            isPlaying = false,
            sleepFadeVolume = 1.0f,
            errorMessage = null
        )
        syncMediaNotification()
    }

    fun release() {
        isReleased = true
        activeUtteranceToken = ""
        pendingAutoPlayIndex = null
        sleepFadeVolume = 1.0f
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        abandonAudioFocus()
        ReaderTtsMediaService.unregisterController(this)
        _state.value = ReaderTtsState(
            speechRate = _state.value.speechRate,
            pitch = _state.value.pitch,
            voiceName = _state.value.voiceName,
            stopAtChapterEnd = _state.value.stopAtChapterEnd
        )
        syncMediaNotification()
    }

    private fun playAtIndex(index: Int) {
        if (isReleased || segments.isEmpty()) return
        val safeIdx = index.coerceIn(0, segments.lastIndex)
        val segment = segments[safeIdx]

        if (tts == null) {
            pendingAutoPlayIndex = safeIdx
            initTts()
            return
        }
        if (!_state.value.isReady) {
            pendingAutoPlayIndex = safeIdx
            _state.value = _state.value.copy(isInitializing = true)
            return
        }

        if (!requestAudioFocus()) {
            _state.value = _state.value.copy(
                isPlaying = false,
                errorMessage = "Не удалось получить аудиофокус"
            )
            return
        }

        val engine = tts ?: return
        runCatching { engine.setSpeechRate(_state.value.speechRate) }
        runCatching { engine.setPitch(_state.value.pitch) }

        val token = "tts_${safeIdx}_${UUID.randomUUID()}"
        activeUtteranceToken = token
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, sleepFadeVolume.coerceIn(0.08f, 1.0f))
        }

        val result = runCatching {
            engine.speak(segment.text, TextToSpeech.QUEUE_FLUSH, params, token)
        }.getOrDefault(TextToSpeech.ERROR)

        if (result == TextToSpeech.SUCCESS) {
            _state.value = _state.value.copy(
                isActive = true,
                isInitializing = false,
                isPlaying = true,
                currentSegmentIndex = safeIdx,
                totalSegments = segments.size,
                currentSnippet = segment.text,
                currentCharOffset = segment.startOffset,
                currentEndOffset = segment.endOffset,
                errorMessage = null
            )
            syncMediaNotification()
        } else {
            activeUtteranceToken = ""
            abandonAudioFocus()
            _state.value = _state.value.copy(
                isPlaying = false,
                errorMessage = "Ошибка синтеза речи"
            )
            syncMediaNotification()
        }
    }

    private fun initTts() {
        if (_state.value.isInitializing || tts != null) return
        _state.value = _state.value.copy(
            isInitializing = true,
            isReady = false,
            errorMessage = null
        )

        tts = TextToSpeech(appContext) { status ->
            mainHandler.post {
                if (isReleased) return@post
                if (status == TextToSpeech.SUCCESS) {
                    tts?.let { cacheVoicesFromEngine(it) }
                    applyVoiceOrLanguage()
                    tts?.setSpeechRate(_state.value.speechRate)
                    tts?.setPitch(_state.value.pitch)
                    attachUtteranceListener()
                    _state.value = _state.value.copy(
                        isInitializing = false,
                        isReady = true,
                        errorMessage = null
                    )
                    val queuedIdx = pendingAutoPlayIndex
                    pendingAutoPlayIndex = null
                    if (queuedIdx != null && _state.value.isActive) {
                        playAtIndex(queuedIdx)
                    }
                } else {
                    pendingAutoPlayIndex = null
                    _state.value = _state.value.copy(
                        isInitializing = false,
                        isReady = false,
                        isPlaying = false,
                        errorMessage = "Голосовой движок TTS недоступен на устройстве"
                    )
                }
            }
        }
    }

    private fun applyVoiceOrLanguage() {
        val engine = tts ?: return
        val desiredVoice = _state.value.voiceName
        if (desiredVoice.isNotBlank()) {
            val matched = runCatching {
                engine.voices?.firstOrNull { it.name == desiredVoice }
            }.getOrNull()
            if (matched != null) {
                val setOk = runCatching { engine.setVoice(matched) }.getOrDefault(TextToSpeech.ERROR)
                if (setOk == TextToSpeech.SUCCESS) return
            }
        }
        applyPreferredLanguage()
    }

    private fun applyPreferredLanguage() {
        val engine = tts ?: return
        runCatching {
            val availability = engine.isLanguageAvailable(preferredLocale)
            if (availability >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = preferredLocale
            } else {
                val fallbackRu = Locale("ru", "RU")
                val fallbackEn = Locale.US
                when {
                    engine.isLanguageAvailable(fallbackRu) >= TextToSpeech.LANG_AVAILABLE -> engine.language = fallbackRu
                    engine.isLanguageAvailable(fallbackEn) >= TextToSpeech.LANG_AVAILABLE -> engine.language = fallbackEn
                    else -> engine.language = Locale.getDefault()
                }
            }
        }
    }

    private fun attachUtteranceListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId == null || utteranceId != activeUtteranceToken) return
                val idx = utteranceId.removePrefix("tts_").substringBefore('_').toIntOrNull() ?: return
                val seg = segments.getOrNull(idx) ?: return
                mainHandler.post {
                    if (isReleased || utteranceId != activeUtteranceToken) return@post
                    _state.value = _state.value.copy(
                        isPlaying = true,
                        currentSegmentIndex = idx,
                        currentSnippet = seg.text,
                        currentCharOffset = seg.startOffset,
                        currentEndOffset = seg.endOffset
                    )
                    syncMediaNotification()
                    onOffsetChanged(seg.startOffset)
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == null || utteranceId != activeUtteranceToken) return
                val idx = utteranceId.removePrefix("tts_").substringBefore('_').toIntOrNull() ?: return
                mainHandler.post {
                    if (isReleased || utteranceId != activeUtteranceToken) return@post
                    val nextIdx = idx + 1
                    if (nextIdx < segments.size) {
                        val currentSeg = segments.getOrNull(idx)
                        val nextSeg = segments.getOrNull(nextIdx)
                        val crossedChapter = _state.value.stopAtChapterEnd &&
                            currentSeg != null &&
                            nextSeg != null &&
                            chapterEndOffsets.size > 1 &&
                            findChapterBucketForOffset(currentSeg.startOffset) != findChapterBucketForOffset(nextSeg.startOffset)
                        if (crossedChapter && nextSeg != null) {
                            activeUtteranceToken = ""
                            sleepFadeVolume = 1.0f
                            abandonAudioFocus()
                            _state.value = _state.value.copy(
                                isPlaying = false,
                                currentSegmentIndex = nextIdx,
                                currentSnippet = nextSeg.text,
                                currentCharOffset = nextSeg.startOffset,
                                currentEndOffset = nextSeg.endOffset,
                                sleepFadeVolume = 1.0f
                            )
                            syncMediaNotification()
                            onChapterEndStopped()
                        } else {
                            playAtIndex(nextIdx)
                        }
                    } else {
                        activeUtteranceToken = ""
                        sleepFadeVolume = 1.0f
                        abandonAudioFocus()
                        _state.value = _state.value.copy(
                            isPlaying = false,
                            currentSegmentIndex = (segments.size - 1).coerceAtLeast(0),
                            sleepFadeVolume = 1.0f
                        )
                        syncMediaNotification()
                        if (_state.value.stopAtChapterEnd) {
                            onChapterEndStopped()
                        }
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handleUtteranceError(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handleUtteranceError(utteranceId)
            }

            private fun handleUtteranceError(utteranceId: String?) {
                if (utteranceId != null && utteranceId != activeUtteranceToken) return
                mainHandler.post {
                    if (isReleased) return@post
                    activeUtteranceToken = ""
                    abandonAudioFocus()
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        errorMessage = "Не удалось воспроизвести фрагмент"
                    )
                    syncMediaNotification()
                }
            }
        })
    }

    private fun findSegmentIndexForOffset(offset: Int): Int {
        if (segments.isEmpty()) return 0
        val idx = segments.indexOfFirst { it.endOffset > offset }
        return if (idx >= 0) idx else segments.lastIndex
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        if (hasAudioFocus) return true
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
            audioFocusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        hasAudioFocus = granted
        return granted
    }

    private fun abandonAudioFocus() {
        if (!hasAudioFocus) return
        val am = audioManager
        if (am != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusChangeListener)
            }
        }
        hasAudioFocus = false
    }

    companion object {
        private const val MAX_CHUNK_CHARS = 340
        private val SPEED_PRESETS = listOf(0.8f, 1.0f, 1.25f, 1.5f, 1.75f)
        @Volatile
        private var cachedVoices: List<TtsVoiceOption>? = null

        private val MARKUP_TAG_REGEX = Regex(
            """\[/?(?:CHAPTER|ANNOTATION|PROLOGUE|CITE|SUP|NOTE|TITLE|SUBTITLE|EPIGRAPH|POEM|STANZA|IMG[^\]]*)]|</?CHAPTER>|<[^>]*>""",
            RegexOption.IGNORE_CASE
        )
        private val MULTI_SPACE_REGEX = Regex("""\s+""")

        fun formatSpeedLabel(rate: Float): String {
            return when {
                kotlin.math.abs(rate - 0.8f) < 0.03f -> "0.8×"
                kotlin.math.abs(rate - 1.0f) < 0.03f -> "1×"
                kotlin.math.abs(rate - 1.25f) < 0.03f -> "1.25×"
                kotlin.math.abs(rate - 1.5f) < 0.03f -> "1.5×"
                kotlin.math.abs(rate - 1.75f) < 0.03f -> "1.75×"
                else -> String.format(Locale.US, "%.2f×", rate).trimEnd('0').trimEnd('.')
                    .let { if (it.endsWith("×")) it else "${it}×" }
            }
        }

        fun formatPitchLabel(pitch: Float): String {
            return when {
                kotlin.math.abs(pitch - 1.0f) < 0.03f -> "1.0×"
                else -> String.format(Locale.US, "%.2f×", pitch).trimEnd('0').trimEnd('.')
                    .let { if (it.endsWith("×")) it else "${it}×" }
            }
        }

        fun loadAvailableVoices(context: Context, onLoaded: (List<TtsVoiceOption>) -> Unit) {
            val mainHandler = Handler(Looper.getMainLooper())
            val cached = cachedVoices
            if (!cached.isNullOrEmpty()) {
                mainHandler.post { onLoaded(cached) }
                return
            }
            val appCtx = context.applicationContext ?: context
            var tempEngine: TextToSpeech? = null
            tempEngine = TextToSpeech(appCtx) { status ->
                mainHandler.post {
                    val engine = tempEngine
                    val list = if (status == TextToSpeech.SUCCESS && engine != null) {
                        cacheVoicesFromEngine(engine)
                    } else {
                        emptyList()
                    }
                    runCatching { engine?.shutdown() }
                    tempEngine = null
                    onLoaded(list)
                }
            }
        }

        private fun cacheVoicesFromEngine(engine: TextToSpeech): List<TtsVoiceOption> {
            val rawVoices: Set<Voice> = runCatching { engine.voices }.getOrNull() ?: emptySet()
            val mapped = rawVoices
                .filter { it.name.isNotBlank() }
                .sortedWith(
                    compareBy<Voice>(
                        {
                            when (it.locale?.language?.lowercase(Locale.US)) {
                                "ru" -> 0
                                "en" -> 1
                                else -> 2
                            }
                        },
                        { if (it.isNetworkConnectionRequired) 1 else 0 },
                        { it.locale?.toLanguageTag().orEmpty() },
                        { it.name }
                    )
                )
                .map { voice ->
                    val loc = voice.locale
                    val localeTag = loc?.toLanguageTag().orEmpty()
                    val langDisplay = loc?.getDisplayLanguage(Locale("ru"))
                        ?.replaceFirstChar { ch -> ch.titlecase(Locale("ru")) }
                        .orEmpty()
                        .ifBlank { localeTag }
                    val shortCode = buildShortVoiceCode(voice.name)
                    val netSuffix = if (voice.isNetworkConnectionRequired) " • онлайн" else ""
                    val label = "$langDisplay ($localeTag) • $shortCode$netSuffix"
                    TtsVoiceOption(
                        name = voice.name,
                        label = label,
                        localeTag = localeTag,
                        isNetwork = voice.isNetworkConnectionRequired
                    )
                }
            if (mapped.isNotEmpty()) {
                cachedVoices = mapped
            }
            return mapped
        }

        private fun buildShortVoiceCode(rawName: String): String {
            val cleaned = rawName
                .substringBefore("-local")
                .substringBefore("-network")
                .replace(Regex("^[a-z]{2}-[a-zA-Z]{2}-x-"), "")
                .replace(Regex("^[a-z]{2}_[A-Z]{2}_"), "")
                .trim('-', '_', ' ')
            return if (cleaned.isNotBlank()) {
                if (cleaned.length > 14) cleaned.take(14) else cleaned
            } else {
                rawName.take(12)
            }
        }

        fun parseSegments(mainText: String): List<TtsSegment> {
            if (mainText.isBlank()) return emptyList()
            val result = mutableListOf<TtsSegment>()
            var offset = 0
            val length = mainText.length

            while (offset <= length) {
                val nl = mainText.indexOf('\n', offset)
                val isLast = nl == -1
                val lineEnd = if (isLast) length else nl
                val lineStart = offset
                offset = lineEnd + 1

                if (lineEnd <= lineStart) {
                    if (isLast) break
                    continue
                }

                val rawLine = mainText.substring(lineStart, lineEnd)
                if (rawLine.isBlank()) {
                    if (isLast) break
                    continue
                }

                val cleaned = cleanLineForSpeech(rawLine)
                if (cleaned.isNotEmpty()) {
                    val chunks = splitIntoChunks(cleaned)
                    val totalCleanLen = cleaned.length.coerceAtLeast(1)
                    val rawSpan = (lineEnd - lineStart).coerceAtLeast(1)
                    var cleanCursor = 0
                    for (chunk in chunks) {
                        val relStart = (cleanCursor.toFloat() / totalCleanLen * rawSpan).toInt()
                        val relEnd = ((cleanCursor + chunk.length).toFloat() / totalCleanLen * rawSpan)
                            .toInt()
                            .coerceAtLeast(relStart + 1)
                        result.add(
                            TtsSegment(
                                index = result.size,
                                startOffset = (lineStart + relStart).coerceIn(0, length),
                                endOffset = (lineStart + relEnd).coerceIn(0, length),
                                text = chunk
                            )
                        )
                        cleanCursor += chunk.length + 1
                    }
                }
                if (isLast) break
            }
            return result
        }

        private fun cleanLineForSpeech(rawLine: String): String {
            var line = rawLine.trim()
            if (line.equals("[ANNOTATION]", ignoreCase = true)) return "Аннотация."
            if (line.equals("[PROLOGUE]", ignoreCase = true)) return "Пролог."
            line = line
                .replace(MARKUP_TAG_REGEX, " ")
                .replace("&nbsp;", " ")
                .replace("&mdash;", " — ")
                .replace("&ndash;", " – ")
                .replace("&laquo;", "«")
                .replace("&raquo;", "»")
                .replace("&hellip;", "…")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("\u000C", " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
            return if (line.any { it.isLetterOrDigit() }) line else ""
        }

        private fun splitIntoChunks(text: String): List<String> {
            if (text.length <= MAX_CHUNK_CHARS) return listOf(text)
            val chunks = mutableListOf<String>()
            var start = 0
            while (start < text.length) {
                val remaining = text.length - start
                if (remaining <= MAX_CHUNK_CHARS) {
                    val tail = text.substring(start).trim()
                    if (tail.isNotEmpty()) chunks.add(tail)
                    break
                }
                val windowEnd = (start + MAX_CHUNK_CHARS).coerceAtMost(text.length)
                var splitAt = -1
                for (i in windowEnd - 1 downTo start + 60) {
                    val c = text[i]
                    if (c == '.' || c == '!' || c == '?' || c == '…') {
                        val next = text.getOrNull(i + 1)
                        if (next == null || next.isWhitespace() || next == '»' || next == '"' || next == ')') {
                            splitAt = i + 1
                            if (next == '»' || next == '"' || next == ')') splitAt++
                            break
                        }
                    }
                }
                if (splitAt <= start) {
                    for (i in windowEnd - 1 downTo start + 40) {
                        if (text[i].isWhitespace()) {
                            splitAt = i
                            break
                        }
                    }
                }
                if (splitAt <= start) splitAt = windowEnd
                val piece = text.substring(start, splitAt.coerceAtMost(text.length)).trim()
                if (piece.isNotEmpty()) chunks.add(piece)
                start = splitAt
                while (start < text.length && text[start].isWhitespace()) start++
            }
            return chunks
        }

        private fun detectLanguageLocale(segments: List<TtsSegment>): Locale {
            var cyrillic = 0
            var latin = 0
            var sampled = 0
            for (seg in segments) {
                for (ch in seg.text) {
                    if (!ch.isLetter()) continue
                    if (ch in '\u0400'..'\u04FF') cyrillic++
                    else if (ch in 'A'..'Z' || ch in 'a'..'z') latin++
                    sampled++
                    if (sampled >= 1500) break
                }
                if (sampled >= 1500) break
            }
            return if (cyrillic * 3 >= (cyrillic + latin)) {
                Locale("ru", "RU")
            } else {
                Locale.US
            }
        }
    }
}
