package com.nightread.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import androidx.core.content.ContextCompat
import com.nightread.app.service.ReaderTtsMediaService
import com.nightread.app.service.TtsMediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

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
    val text: String,
    val spokenText: String = text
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
    private val onChapterEndStopped: () -> Unit = {},
    private val onAudioBecomingNoisy: () -> Unit = {}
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
    private var lastPreparedText: String = ""
    private var prepareGeneration: Long = 0L
    private var preferredLocale: Locale = Locale("ru", "RU")
    private var playbackGeneration: Long = 0L
    private val queuedUtteranceMap = ConcurrentHashMap<String, Pair<Long, Int>>()
    private var highestQueuedSegmentIndex: Int = -1
    private var pendingAutoPlayIndex: Int? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private var pausedByTransientFocusLoss = false
    private var duckingVolumeScale: Float = 1.0f
    private var isNoisyReceiverRegistered = false
    private var isReleased = false
    private var metaBookSha1: String = ""
    private var metaBookTitle: String = ""
    private var metaBookAuthor: String = ""
    private var chapterEndOffsets: List<Int> = emptyList()
    private var sleepFadeVolume: Float = 1.0f
    private var smartCleanupEnabled: Boolean = SettingsManager.isTtsSmartCleanupEnabled(appContext)
    private var pronunciationRulesSnapshot: List<TtsPronunciationRule> = TtsPronunciationManager.getRules(appContext)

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

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                mainHandler.post {
                    if (!isReleased && _state.value.isPlaying) {
                        pause()
                        onAudioBecomingNoisy()
                    }
                }
            }
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        mainHandler.post {
            if (isReleased) return@post
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pausedByTransientFocusLoss = false
                    duckingVolumeScale = 1.0f
                    if (_state.value.isPlaying) {
                        pause()
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (_state.value.isPlaying) {
                        pausedByTransientFocusLoss = true
                        pauseForTransientFocusLoss()
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    if (_state.value.isPlaying) {
                        duckingVolumeScale = 0.25f
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    val wasDucked = duckingVolumeScale < 0.99f
                    duckingVolumeScale = 1.0f
                    if (pausedByTransientFocusLoss && _state.value.isActive) {
                        pausedByTransientFocusLoss = false
                        resume()
                    } else if (wasDucked && _state.value.isPlaying) {
                        // Ensure queued lookahead uses restored full volume immediately
                        syncMediaNotification()
                    }
                }
            }
        }
    }

    fun prepareBook(mainText: String) {
        if (mainText == lastPreparedText && segments.isNotEmpty()) return
        lastPreparedText = mainText
        prepareGeneration++
        smartCleanupEnabled = SettingsManager.isTtsSmartCleanupEnabled(appContext)
        pronunciationRulesSnapshot = TtsPronunciationManager.getRules(appContext)
        val parsed = parseSegments(mainText, pronunciationRulesSnapshot, smartCleanupEnabled, normalizeEagerly = false)
        applyPreparedSegments(parsed)
    }

    suspend fun prepareBookAsync(mainText: String) {
        if (mainText == lastPreparedText && segments.isNotEmpty()) return
        val gen = ++prepareGeneration
        val smart = SettingsManager.isTtsSmartCleanupEnabled(appContext)
        val rules = runCatching { TtsPronunciationManager.getRules(appContext) }.getOrDefault(emptyList())
        smartCleanupEnabled = smart
        pronunciationRulesSnapshot = rules
        val parsed = withContext(Dispatchers.Default) {
            parseSegments(mainText, rules, smart, normalizeEagerly = false)
        }
        if (isReleased || gen != prepareGeneration) return
        lastPreparedText = mainText
        applyPreparedSegments(parsed)
    }

    private fun applyPreparedSegments(parsed: List<TtsSegment>) {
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
        pausedByTransientFocusLoss = false
        duckingVolumeScale = 1.0f
        invalidateQueue()
        pendingAutoPlayIndex = null
        sleepFadeVolume = 1.0f
        runCatching { tts?.stop() }
        unregisterBecomingNoisyReceiver()
        abandonAudioFocus()
        _state.value = _state.value.copy(isPlaying = false, sleepFadeVolume = 1.0f)
        syncMediaNotification()
    }

    private fun pauseForTransientFocusLoss() {
        invalidateQueue()
        pendingAutoPlayIndex = null
        runCatching { tts?.stop() }
        unregisterBecomingNoisyReceiver()
        _state.value = _state.value.copy(isPlaying = false)
        syncMediaNotification()
    }

    fun resume() {
        if (segments.isEmpty()) return
        pausedByTransientFocusLoss = false
        duckingVolumeScale = 1.0f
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
        setSpeechRate(nextSpeed)
        return nextSpeed
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.75f, 2.0f)
        SettingsManager.setTtsSpeechRate(appContext, clamped)
        _state.value = _state.value.copy(speechRate = clamped)
        runCatching { tts?.setSpeechRate(clamped) }
        syncMediaNotification()
        if (_state.value.isPlaying) {
            playAtIndex(_state.value.currentSegmentIndex)
        }
    }

    fun setVoiceName(voiceName: String) {
        val normalized = voiceName.trim()
        SettingsManager.setTtsVoiceName(appContext, normalized)
        _state.value = _state.value.copy(voiceName = normalized, errorMessage = null)
        if (tts != null && _state.value.isReady) {
            applyVoiceOrLanguage()
            if (_state.value.isPlaying) {
                playAtIndex(_state.value.currentSegmentIndex)
            }
        }
    }

    fun jumpToSegmentIndex(targetIndex: Int) {
        if (segments.isEmpty()) return
        val safeIdx = targetIndex.coerceIn(0, segments.lastIndex)
        val seg = segments[safeIdx]
        _state.value = _state.value.copy(
            currentSegmentIndex = safeIdx,
            currentSnippet = seg.text,
            currentCharOffset = seg.startOffset,
            currentEndOffset = seg.endOffset,
            errorMessage = null
        )
        onOffsetChanged(seg.startOffset)
        if (_state.value.isPlaying || _state.value.isInitializing) {
            playAtIndex(safeIdx)
        } else {
            syncMediaNotification()
        }
    }

    fun nextChapterOrBlock(chapterStartOffsets: List<Int>): Boolean {
        if (segments.isEmpty()) return false
        val sortedStarts = chapterStartOffsets.filter { it >= 0 }.distinct().sorted()
        val curOffset = _state.value.currentCharOffset
        val nextChapterStart = if (sortedStarts.size > 1) {
            sortedStarts.firstOrNull { it > curOffset + 60 }
        } else null
        return if (nextChapterStart != null) {
            jumpToSegmentIndex(findSegmentIndexForOffset(nextChapterStart))
            true
        } else {
            val nextIdx = (_state.value.currentSegmentIndex + 10).coerceAtMost(segments.lastIndex)
            jumpToSegmentIndex(nextIdx)
            false
        }
    }

    fun previousChapterOrBlock(chapterStartOffsets: List<Int>): Boolean {
        if (segments.isEmpty()) return false
        val sortedStarts = chapterStartOffsets.filter { it >= 0 }.distinct().sorted()
        val curOffset = _state.value.currentCharOffset
        if (sortedStarts.size > 1) {
            val currentChIdx = sortedStarts.indexOfLast { it <= curOffset + 30 }
            val targetStart = when {
                currentChIdx > 0 && curOffset <= sortedStarts[currentChIdx] + 220 -> sortedStarts[currentChIdx - 1]
                currentChIdx >= 0 -> sortedStarts[currentChIdx]
                else -> sortedStarts.first()
            }
            jumpToSegmentIndex(findSegmentIndexForOffset(targetStart))
            return true
        }
        val prevIdx = (_state.value.currentSegmentIndex - 10).coerceAtLeast(0)
        jumpToSegmentIndex(prevIdx)
        return false
    }

    fun estimateRemainingMinutes(totalBookChars: Int): Int {
        if (totalBookChars <= 0) return 0
        val remainingChars = (totalBookChars - _state.value.currentCharOffset).coerceAtLeast(0)
        if (remainingChars < 200) return 0
        val rate = _state.value.speechRate.coerceIn(0.75f, 2.0f)
        val charsPerMinute = 950f * rate
        return kotlin.math.ceil((remainingChars / charsPerMinute).toDouble()).toInt().coerceAtLeast(1)
    }

    fun syncSettingsFromPrefs() {
        val newRate = SettingsManager.getTtsSpeechRate(appContext)
        val newPitch = SettingsManager.getTtsPitch(appContext)
        val newVoice = SettingsManager.getTtsVoiceName(appContext)
        val newStopChapterEnd = SettingsManager.isTtsStopAtChapterEndEnabled(appContext)
        val newSmartCleanup = SettingsManager.isTtsSmartCleanupEnabled(appContext)
        val newRules = TtsPronunciationManager.getRules(appContext)

        val prev = _state.value
        val voiceOrToneChanged = kotlin.math.abs(prev.speechRate - newRate) > 0.005f ||
            kotlin.math.abs(prev.pitch - newPitch) > 0.005f ||
            prev.voiceName != newVoice
        val pronunciationChanged = smartCleanupEnabled != newSmartCleanup ||
            pronunciationRulesSnapshot != newRules

        if (!voiceOrToneChanged && prev.stopAtChapterEnd == newStopChapterEnd && !pronunciationChanged) {
            return
        }

        if (pronunciationChanged) {
            smartCleanupEnabled = newSmartCleanup
            pronunciationRulesSnapshot = newRules
            refreshPronunciation()
        }

        _state.value = _state.value.copy(
            speechRate = newRate,
            pitch = newPitch,
            voiceName = newVoice,
            stopAtChapterEnd = newStopChapterEnd
        )

        val engine = tts
        if (engine != null && _state.value.isReady) {
            if (voiceOrToneChanged) {
                runCatching { engine.setSpeechRate(newRate) }
                runCatching { engine.setPitch(newPitch) }
                if (prev.voiceName != newVoice) {
                    applyVoiceOrLanguage()
                }
            }
            if (_state.value.isPlaying && (voiceOrToneChanged || pronunciationChanged)) {
                playAtIndex(_state.value.currentSegmentIndex)
            }
        }
    }

    private fun refreshPronunciation() {
        // Spoken text is now normalized lazily right before enqueueing each utterance,
        // so updating pronunciationRulesSnapshot / smartCleanupEnabled takes effect immediately
        // without re-running regexes over the entire book on the main thread.
    }

    private fun resolveSpokenText(seg: TtsSegment): String {
        val raw = seg.text
        if (raw.isBlank()) return ""
        return runCatching {
            TtsPronunciationManager.normalizeForSpeech(
                displayText = raw,
                rules = pronunciationRulesSnapshot,
                isSmartCleanupEnabled = smartCleanupEnabled
            )
        }.getOrDefault(raw).ifBlank { raw }
    }

    fun stopAndClose() {
        pausedByTransientFocusLoss = false
        duckingVolumeScale = 1.0f
        invalidateQueue()
        pendingAutoPlayIndex = null
        sleepFadeVolume = 1.0f
        runCatching { tts?.stop() }
        unregisterBecomingNoisyReceiver()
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
        pausedByTransientFocusLoss = false
        duckingVolumeScale = 1.0f
        invalidateQueue()
        pendingAutoPlayIndex = null
        sleepFadeVolume = 1.0f
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        unregisterBecomingNoisyReceiver()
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

    private fun invalidateQueue(): Long {
        playbackGeneration++
        queuedUtteranceMap.clear()
        highestQueuedSegmentIndex = -1
        return playbackGeneration
    }

    private fun buildUtteranceParams(): Bundle {
        val effectiveVolume = (sleepFadeVolume * duckingVolumeScale).coerceIn(0.08f, 1.0f)
        return Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, effectiveVolume)
        }
    }

    private fun enqueueSegment(index: Int, generation: Long, queueMode: Int): Boolean {
        if (isReleased || generation != playbackGeneration) return false
        val engine = tts ?: return false
        val seg = segments.getOrNull(index) ?: return false
        val spoken = resolveSpokenText(seg)
        if (spoken.isBlank()) return false

        val token = "tts_${generation}_${index}_${UUID.randomUUID()}"
        queuedUtteranceMap[token] = generation to index
        val result = runCatching {
            engine.speak(spoken, queueMode, buildUtteranceParams(), token)
        }.getOrDefault(TextToSpeech.ERROR)
        return if (result == TextToSpeech.SUCCESS) {
            if (index > highestQueuedSegmentIndex) {
                highestQueuedSegmentIndex = index
            }
            true
        } else {
            queuedUtteranceMap.remove(token)
            false
        }
    }

    private fun isChapterBoundaryCrossed(fromIdx: Int, toIdx: Int): Boolean {
        if (chapterEndOffsets.size <= 1) return false
        val fromSeg = segments.getOrNull(fromIdx) ?: return false
        val toSeg = segments.getOrNull(toIdx) ?: return false
        return findChapterBucketForOffset(fromSeg.startOffset) != findChapterBucketForOffset(toSeg.startOffset)
    }

    private fun maybeEnqueueLookahead(activeIdx: Int, generation: Long) {
        if (isReleased || generation != playbackGeneration) return
        val nextIdx = activeIdx + 1
        if (nextIdx >= segments.size) return
        if (highestQueuedSegmentIndex >= nextIdx) return
        if (_state.value.stopAtChapterEnd && isChapterBoundaryCrossed(activeIdx, nextIdx)) return
        enqueueSegment(nextIdx, generation, TextToSpeech.QUEUE_ADD)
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

        pausedByTransientFocusLoss = false
        val generation = invalidateQueue()
        registerBecomingNoisyReceiver()

        val ok = enqueueSegment(safeIdx, generation, TextToSpeech.QUEUE_FLUSH)
        if (ok) {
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
            maybeEnqueueLookahead(safeIdx, generation)
        } else {
            invalidateQueue()
            unregisterBecomingNoisyReceiver()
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
                val entry = utteranceId?.let { queuedUtteranceMap[it] } ?: return
                val (gen, idx) = entry
                if (gen != playbackGeneration) return
                val seg = segments.getOrNull(idx) ?: return
                mainHandler.post {
                    if (isReleased || gen != playbackGeneration) return@post
                    val prevIdx = _state.value.currentSegmentIndex
                    if (_state.value.stopAtChapterEnd && idx > prevIdx && isChapterBoundaryCrossed(prevIdx, idx)) {
                        // User enabled "Stop at chapter end" right after lookahead was already queued
                        invalidateQueue()
                        sleepFadeVolume = 1.0f
                        runCatching { tts?.stop() }
                        unregisterBecomingNoisyReceiver()
                        abandonAudioFocus()
                        _state.value = _state.value.copy(
                            isPlaying = false,
                            currentSegmentIndex = idx,
                            currentSnippet = seg.text,
                            currentCharOffset = seg.startOffset,
                            currentEndOffset = seg.endOffset,
                            sleepFadeVolume = 1.0f
                        )
                        syncMediaNotification()
                        onOffsetChanged(seg.startOffset)
                        onChapterEndStopped()
                        return@post
                    }

                    _state.value = _state.value.copy(
                        isPlaying = true,
                        currentSegmentIndex = idx,
                        currentSnippet = seg.text,
                        currentCharOffset = seg.startOffset,
                        currentEndOffset = seg.endOffset
                    )
                    syncMediaNotification()
                    onOffsetChanged(seg.startOffset)
                    maybeEnqueueLookahead(idx, gen)
                }
            }

            override fun onDone(utteranceId: String?) {
                val entry = utteranceId?.let { queuedUtteranceMap.remove(it) } ?: return
                val (gen, idx) = entry
                if (gen != playbackGeneration) return
                mainHandler.post {
                    if (isReleased || gen != playbackGeneration) return@post
                    val nextIdx = idx + 1
                    if (nextIdx < segments.size) {
                        val nextSeg = segments.getOrNull(nextIdx)
                        val crossedChapter = _state.value.stopAtChapterEnd &&
                            nextSeg != null &&
                            isChapterBoundaryCrossed(idx, nextIdx)
                        if (crossedChapter && nextSeg != null) {
                            invalidateQueue()
                            sleepFadeVolume = 1.0f
                            unregisterBecomingNoisyReceiver()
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
                        } else if (highestQueuedSegmentIndex < nextIdx) {
                            // Fallback enqueue if lookahead wasn't queued yet
                            val ok = enqueueSegment(nextIdx, gen, TextToSpeech.QUEUE_ADD)
                            if (ok) {
                                maybeEnqueueLookahead(nextIdx, gen)
                            } else {
                                invalidateQueue()
                                unregisterBecomingNoisyReceiver()
                                abandonAudioFocus()
                                _state.value = _state.value.copy(
                                    isPlaying = false,
                                    errorMessage = "Ошибка синтеза речи"
                                )
                                syncMediaNotification()
                            }
                        } else {
                            // Lookahead segment is already queued in TextToSpeech; keep buffer 1 ahead
                            maybeEnqueueLookahead(nextIdx, gen)
                        }
                    } else {
                        invalidateQueue()
                        sleepFadeVolume = 1.0f
                        unregisterBecomingNoisyReceiver()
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
                if (utteranceId != null) {
                    val entry = queuedUtteranceMap.remove(utteranceId)
                    if (entry != null && entry.first != playbackGeneration) return
                    if (entry == null && utteranceId.startsWith("tts_")) {
                        val parsedGen = utteranceId.removePrefix("tts_").substringBefore('_').toLongOrNull()
                        if (parsedGen != null && parsedGen != playbackGeneration) return
                    }
                }
                mainHandler.post {
                    if (isReleased) return@post
                    invalidateQueue()
                    unregisterBecomingNoisyReceiver()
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

    private fun registerBecomingNoisyReceiver() {
        if (isNoisyReceiverRegistered || isReleased) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                becomingNoisyReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isNoisyReceiverRegistered = true
        }
    }

    private fun unregisterBecomingNoisyReceiver() {
        if (!isNoisyReceiverRegistered) return
        runCatching {
            appContext.unregisterReceiver(becomingNoisyReceiver)
        }
        isNoisyReceiverRegistered = false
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

        fun getCachedVoices(): List<TtsVoiceOption> = cachedVoices.orEmpty()

        fun loadAvailableVoices(context: Context, onLoaded: (List<TtsVoiceOption>) -> Unit) {
            val mainHandler = Handler(Looper.getMainLooper())
            val cached = cachedVoices
            if (!cached.isNullOrEmpty()) {
                mainHandler.post { onLoaded(cached) }
                return
            }
            val appCtx = context.applicationContext ?: context
            val completed = AtomicBoolean(false)
            var tempEngine: TextToSpeech? = null
            val timeoutRunnable = Runnable {
                if (completed.compareAndSet(false, true)) {
                    runCatching { tempEngine?.shutdown() }
                    tempEngine = null
                    onLoaded(emptyList())
                }
            }
            mainHandler.postDelayed(timeoutRunnable, 8_000L)

            val created = runCatching {
                TextToSpeech(appCtx) { status ->
                    mainHandler.post {
                        mainHandler.removeCallbacks(timeoutRunnable)
                        if (!completed.compareAndSet(false, true)) {
                            runCatching { tempEngine?.shutdown() }
                            tempEngine = null
                            return@post
                        }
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
            tempEngine = created.getOrNull()
            if (created.isFailure) {
                mainHandler.removeCallbacks(timeoutRunnable)
                if (completed.compareAndSet(false, true)) {
                    mainHandler.post { onLoaded(emptyList()) }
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

        fun parseSegments(
            mainText: String,
            rules: List<TtsPronunciationRule> = emptyList(),
            smartCleanupEnabled: Boolean = true,
            normalizeEagerly: Boolean = false
        ): List<TtsSegment> {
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
                        val spoken = if (normalizeEagerly) {
                            TtsPronunciationManager.normalizeForSpeech(
                                displayText = chunk,
                                rules = rules,
                                isSmartCleanupEnabled = smartCleanupEnabled
                            )
                        } else {
                            chunk
                        }
                        val relStart = (cleanCursor.toFloat() / totalCleanLen * rawSpan).toInt()
                        val relEnd = ((cleanCursor + chunk.length).toFloat() / totalCleanLen * rawSpan)
                            .toInt()
                            .coerceAtLeast(relStart + 1)
                        if (spoken.isNotEmpty()) {
                            result.add(
                                TtsSegment(
                                    index = result.size,
                                    startOffset = (lineStart + relStart).coerceIn(0, length),
                                    endOffset = (lineStart + relEnd).coerceIn(0, length),
                                    text = chunk,
                                    spokenText = spoken
                                )
                            )
                        }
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
