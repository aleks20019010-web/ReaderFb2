package com.nightread.app.ui.customlayout

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.abs

private fun escapeJsSingleQuoted(raw: String): String =
    raw.replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\n", "\\n")
        .replace("\r", "")

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun ReaderWebViewComponent(
    modifier: Modifier = Modifier,
    htmlContent: String,
    fontFamily: String = "Serif",
    fontSize: Float,
    fontWeight: Float,
    lineHeight: Float,
    textColorHex: String = "#000000",
    bgColorHex: String = "#FFFFFF",
    isHyphenationEnabled: Boolean = true,
    textAlignment: String = "justify",
    paragraphIndentDp: Int = 12,
    letterSpacingEm: Float = 0.0f,
    wordSpacingEm: Float = 0.0f,
    pageAnimation: String = "slide",
    topPaddingDp: Int = 0,
    bottomPaddingDp: Int = 20,
    leftPaddingDp: Int = 8,
    rightPaddingDp: Int = 8,
    themeColor: Color,
    bgColor: Color,
    currentPage: Int = 0,
    targetOffset: Int? = null,
    onTargetOffsetHandled: () -> Unit = {},
    noteHighlightsJson: String = "[]",
    onPositionChanged: (Int, Int, Int) -> Unit,
    onWordSelected: (String) -> Unit,
    onNoteClicked: (String) -> Unit,
    onHighlightNoteClicked: (Int) -> Unit = {},
    onNextPage: () -> Unit = {},
    onPreviousPage: () -> Unit = {},
    onToggleBars: () -> Unit = {},
    onTopLeftTap: () -> Unit = {},
    onTopRightTap: () -> Unit = {},
    onVerticalScroll: (Float, Float) -> Unit = { _, _ -> },
    onWebViewCreated: (WebView) -> Unit = {}
) {
    val latestOnNextPage by rememberUpdatedState(onNextPage)
    val latestOnPreviousPage by rememberUpdatedState(onPreviousPage)
    val latestOnToggleBars by rememberUpdatedState(onToggleBars)
    val latestOnTopLeftTap by rememberUpdatedState(onTopLeftTap)
    val latestOnTopRightTap by rememberUpdatedState(onTopRightTap)
    val latestOnVerticalScroll by rememberUpdatedState(onVerticalScroll)
    val latestOnWordSelected by rememberUpdatedState(onWordSelected)
    val latestOnNoteClicked by rememberUpdatedState(onNoteClicked)
    val latestOnHighlightNoteClicked by rememberUpdatedState(onHighlightNoteClicked)
    val latestOnWebViewCreated by rememberUpdatedState(onWebViewCreated)
    val latestNoteHighlightsJson by rememberUpdatedState(noteHighlightsJson)

    var lastLoadedHtml by remember { mutableStateOf("") }
    var lastStyleKey by remember { mutableStateOf("") }
    var lastAnimationMode by remember { mutableStateOf(pageAnimation) }
    var lastAppliedHighlightsJson by remember { mutableStateOf("") }
    var lastSentTargetOffset by remember { mutableIntStateOf(Int.MIN_VALUE) }
    var lastValidOffset by remember { mutableIntStateOf(-1) }

    val currentTargetOffset by rememberUpdatedState(targetOffset)
    val currentOnTargetOffsetHandled by rememberUpdatedState(onTargetOffsetHandled)
    val currentCurrentPage by rememberUpdatedState(currentPage)
    val currentOnPositionChanged by rememberUpdatedState(onPositionChanged)

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(
                    AndroidColor.argb(
                        (bgColor.alpha * 255).toInt(),
                        (bgColor.red * 255).toInt(),
                        (bgColor.green * 255).toInt(),
                        (bgColor.blue * 255).toInt()
                    )
                )
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                }

                alpha = 0f
                val bridge = ReaderWebViewBridge(
                    onPositionChanged = { offset, page, total ->
                        val target = currentTargetOffset
                        if (target != null && target > 100 && offset <= 30 && page == 0) {
                            Log.d("WEBVIEW_ENGINE", "Ignoring initial position report offset=$offset while waiting for targetOffset=$target")
                            return@ReaderWebViewBridge
                        }
                        if (offset >= 0) {
                            lastValidOffset = offset
                        }
                        currentOnPositionChanged(offset, page, total)
                        post {
                            alpha = 1f
                        }
                        if (target != null) {
                            lastSentTargetOffset = Int.MIN_VALUE
                            currentOnTargetOffsetHandled()
                        }
                    },
                    onWordSelected = { text ->
                        post { latestOnWordSelected(text) }
                    },
                    onNoteClicked = { noteId ->
                        post { latestOnNoteClicked(noteId) }
                    },
                    onHighlightNoteClicked = { noteId ->
                        post { latestOnHighlightNoteClicked(noteId) }
                    }
                )
                addJavascriptInterface(bridge, "ReaderBridge")

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        val target = currentTargetOffset
                        val offsetToScroll = when {
                            target != null && target > 0 -> target
                            lastValidOffset > 0 -> lastValidOffset
                            else -> null
                        }
                        Log.d("WEBVIEW_ENGINE", "onPageFinished: offsetToScroll=$offsetToScroll, target=$target, lastValid=$lastValidOffset, page=$currentCurrentPage")
                        if (offsetToScroll != null) {
                            view?.evaluateJavascript("if (window.scrollToOffset) { window.scrollToOffset($offsetToScroll); }", null)
                        } else {
                            view?.evaluateJavascript("if (window.scrollToPage) { window.scrollToPage($currentCurrentPage); }", null)
                        }

                        val hlJson = latestNoteHighlightsJson
                        if (hlJson.isNotBlank() && hlJson != "[]") {
                            val quoted = org.json.JSONObject.quote(hlJson)
                            view?.postDelayed({
                                lastAppliedHighlightsJson = hlJson
                                view.evaluateJavascript("if (window.applyNoteHighlights) { window.applyNoteHighlights($quoted); }", null)
                            }, 180L)
                        }

                        view?.postDelayed({
                            if (view.alpha < 1f) {
                                view.alpha = 1f
                            }
                        }, 350L)
                    }
                }

                var downX = 0f
                var downY = 0f
                var lastY = 0f
                var downTime = 0L
                var isVerticalDrag = false
                var isHorizontalSwipe = false
                var isLongPressTriggered = false
                var lastExtendEvalTime = 0L
                val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong().coerceIn(320L, 550L)

                val longPressRunnable = Runnable {
                    if (!isVerticalDrag && !isHorizontalSwipe && width > 0 && height > 0) {
                        isLongPressTriggered = true
                        val xNorm = (downX / width.toFloat()).coerceIn(0f, 1f)
                        val yNorm = (downY / height.toFloat()).coerceIn(0f, 1f)
                        evaluateJavascript(
                            "window.selectWordAtPoint ? window.selectWordAtPoint($xNorm, $yNorm) : ''"
                        ) { raw ->
                            val selected = raw?.trim()?.removeSurrounding("\"") ?: ""
                            if (selected.isNotEmpty() && selected != "null") {
                                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        }
                    }
                }

                setOnTouchListener { _, event ->
                    val densityPx = resources.displayMetrics.density.coerceAtLeast(1f)
                    val dragThreshold = 14f * densityPx
                    val tapSlop = 16f * densityPx

                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = event.x
                            downY = event.y
                            lastY = event.y
                            downTime = System.currentTimeMillis()
                            isVerticalDrag = false
                            isHorizontalSwipe = false
                            isLongPressTriggered = false
                            lastExtendEvalTime = 0L
                            removeCallbacks(longPressRunnable)
                            postDelayed(longPressRunnable, longPressTimeoutMs)
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val currentX = event.x
                            val currentY = event.y
                            val deltaX = currentX - downX
                            val deltaY = currentY - downY

                            if (isLongPressTriggered) {
                                val now = System.currentTimeMillis()
                                if (now - lastExtendEvalTime >= 35L && width > 0 && height > 0) {
                                    lastExtendEvalTime = now
                                    val xNorm = (currentX / width.toFloat()).coerceIn(0f, 1f)
                                    val yNorm = (currentY / height.toFloat()).coerceIn(0f, 1f)
                                    evaluateJavascript("if(window.extendSelectionToPoint){window.extendSelectionToPoint($xNorm, $yNorm);}", null)
                                }
                                return@setOnTouchListener true
                            }

                            if (abs(deltaX) > tapSlop || abs(deltaY) > tapSlop) {
                                removeCallbacks(longPressRunnable)
                            }

                            if (!isVerticalDrag && !isHorizontalSwipe) {
                                if (abs(deltaX) > dragThreshold && abs(deltaX) >= abs(deltaY)) {
                                    isHorizontalSwipe = true
                                    evaluateJavascript("if(window.clearTextSelection){window.clearTextSelection();}", null)
                                } else if (abs(deltaY) > dragThreshold * 1.4f && abs(deltaY) > abs(deltaX) * 1.3f) {
                                    isVerticalDrag = true
                                    lastY = currentY
                                }
                            }

                            if (isHorizontalSwipe) {
                                val deltaCssPx = deltaX / densityPx
                                evaluateJavascript("if(window.onSwipeDrag){window.onSwipeDrag($deltaCssPx);}", null)
                            } else if (isVerticalDrag) {
                                val stepY = currentY - lastY
                                latestOnVerticalScroll(downX, stepY)
                                lastY = currentY
                            }
                        }
                        MotionEvent.ACTION_UP -> {
                            removeCallbacks(longPressRunnable)
                            val upX = event.x
                            val upY = event.y
                            val deltaX = upX - downX
                            val deltaY = upY - downY
                            val duration = System.currentTimeMillis() - downTime
                            val screenWidth = width.coerceAtLeast(1)

                            if (isLongPressTriggered) {
                                evaluateJavascript("if(window.commitTextSelection){window.commitTextSelection();}", null)
                            } else if (isHorizontalSwipe) {
                                val swipeCommitDistance = screenWidth * 0.12f
                                val isQuickFlick = abs(deltaX) > 36f * densityPx && duration < 320L
                                if (abs(deltaX) > swipeCommitDistance || isQuickFlick) {
                                    if (deltaX > 0f) {
                                        evaluateJavascript("if(window.prevPage){window.prevPage();}", null)
                                        latestOnPreviousPage()
                                    } else {
                                        evaluateJavascript("if(window.nextPage){window.nextPage();}", null)
                                        latestOnNextPage()
                                    }
                                } else {
                                    evaluateJavascript("if(window.snapCurrentPage){window.snapCurrentPage();}", null)
                                }
                            } else if (!isVerticalDrag) {
                                if (duration < 400L && abs(deltaX) < tapSlop && abs(deltaY) < tapSlop) {
                                    evaluateJavascript("if(window.clearTextSelection){window.clearTextSelection();}", null)
                                    val screenHeight = height.coerceAtLeast(1)
                                    val xNorm = (upX / screenWidth.toFloat()).coerceIn(0f, 1f)
                                    val yNorm = (upY / screenHeight.toFloat()).coerceIn(0f, 1f)
                                    val handleNormalTap = {
                                        when {
                                            upX < screenWidth * 0.22f && upY < screenHeight * 0.14f -> {
                                                latestOnTopLeftTap()
                                            }
                                            upX > screenWidth * 0.78f && upY < screenHeight * 0.14f -> {
                                                latestOnTopRightTap()
                                            }
                                            upX < screenWidth * 0.25f -> {
                                                evaluateJavascript("if(window.prevPage){window.prevPage();}", null)
                                                latestOnPreviousPage()
                                            }
                                            upX > screenWidth * 0.75f -> {
                                                evaluateJavascript("if(window.nextPage){window.nextPage();}", null)
                                                latestOnNextPage()
                                            }
                                            else -> {
                                                latestOnToggleBars()
                                            }
                                        }
                                    }
                                    val hasHighlights = latestNoteHighlightsJson.isNotBlank() && latestNoteHighlightsJson != "[]"
                                    if (hasHighlights) {
                                        evaluateJavascript(
                                            "window.findNoteHighlightAtPoint ? window.findNoteHighlightAtPoint($xNorm, $yNorm) : -1"
                                        ) { raw ->
                                            val hitId = raw?.trim()?.toIntOrNull() ?: -1
                                            if (hitId > 0) {
                                                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                latestOnHighlightNoteClicked(hitId)
                                            } else {
                                                handleNormalTap()
                                            }
                                        }
                                    } else {
                                        handleNormalTap()
                                    }
                                }
                            }
                            isVerticalDrag = false
                            isHorizontalSwipe = false
                            isLongPressTriggered = false
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            removeCallbacks(longPressRunnable)
                            if (isHorizontalSwipe) {
                                evaluateJavascript("if(window.snapCurrentPage){window.snapCurrentPage();}", null)
                            }
                            if (isLongPressTriggered) {
                                evaluateJavascript("if(window.clearTextSelection){window.clearTextSelection();}", null)
                            }
                            isVerticalDrag = false
                            isHorizontalSwipe = false
                            isLongPressTriggered = false
                        }
                    }
                    true
                }

                lastLoadedHtml = htmlContent
                lastStyleKey = "$fontFamily-$fontSize-$fontWeight-$lineHeight-$textColorHex-$bgColorHex-$isHyphenationEnabled-$topPaddingDp-$bottomPaddingDp-$leftPaddingDp-$rightPaddingDp-$textAlignment-$paragraphIndentDp-$letterSpacingEm-$wordSpacingEm"
                lastAnimationMode = pageAnimation
                loadDataWithBaseURL(null, htmlContent, "text/html", "UTF-8", null)
                latestOnWebViewCreated(this)
            }
        },
        update = { view ->
            val currentStyleKey = "$fontFamily-$fontSize-$fontWeight-$lineHeight-$textColorHex-$bgColorHex-$isHyphenationEnabled-$topPaddingDp-$bottomPaddingDp-$leftPaddingDp-$rightPaddingDp-$textAlignment-$paragraphIndentDp-$letterSpacingEm-$wordSpacingEm"

            if (htmlContent != lastLoadedHtml) {
                lastLoadedHtml = htmlContent
                lastStyleKey = currentStyleKey
                lastAnimationMode = pageAnimation
                lastAppliedHighlightsJson = ""
                lastSentTargetOffset = Int.MIN_VALUE
                Log.d("WEBVIEW_ENGINE", "WebView content changed, reloading HTML.")
                view.alpha = 0f
                view.loadDataWithBaseURL(null, htmlContent, "text/html", "UTF-8", null)
            } else {
                if (pageAnimation != lastAnimationMode) {
                    lastAnimationMode = pageAnimation
                    val safeAnim = escapeJsSingleQuoted(pageAnimation)
                    view.evaluateJavascript("if (window.setPageAnimation) { window.setPageAnimation('$safeAnim'); }", null)
                }
                if (currentStyleKey != lastStyleKey) {
                    lastStyleKey = currentStyleKey
                    Log.d("WEBVIEW_ENGINE", "Updating WebView styles seamlessly without full reload.")
                    val safeFont = escapeJsSingleQuoted(fontFamily)
                    val safeTextColor = escapeJsSingleQuoted(textColorHex)
                    val safeBgColor = escapeJsSingleQuoted(bgColorHex)
                    val safeAlign = escapeJsSingleQuoted(textAlignment)
                    val jsCode = "if (window.updateStyles) { window.updateStyles('$safeFont', $fontSize,$fontWeight, $lineHeight, '$safeTextColor', '$safeBgColor',${if (isHyphenationEnabled) "true" else "false"}, $topPaddingDp,$bottomPaddingDp, $leftPaddingDp,$rightPaddingDp, '$safeAlign', $paragraphIndentDp, $letterSpacingEm, $wordSpacingEm); }"
                    view.evaluateJavascript(jsCode, null)
                } else if (targetOffset != null && targetOffset != lastSentTargetOffset) {
                    lastSentTargetOffset = targetOffset
                    Log.d("WEBVIEW_ENGINE", "WebView scrolling to targetOffset: $targetOffset")
                    view.evaluateJavascript("if (window.scrollToOffset) { window.scrollToOffset($targetOffset); }", null)
                }
                if (noteHighlightsJson != lastAppliedHighlightsJson) {
                    lastAppliedHighlightsJson = noteHighlightsJson
                    val quoted = org.json.JSONObject.quote(noteHighlightsJson)
                    view.evaluateJavascript("if (window.applyNoteHighlights) { window.applyNoteHighlights($quoted); }", null)
                }
            }
        }
    )
}