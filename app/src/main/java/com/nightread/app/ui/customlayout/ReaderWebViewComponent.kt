package com.nightread.app.ui.customlayout

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Magnifier
import com.nightread.app.R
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
import kotlin.math.hypot

private fun createReaderMagnifier(view: View): Magnifier? {
    return runCatching {
        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                val widthPx = (192f * density).toInt()
                val heightPx = (58f * density).toInt()
                val radiusPx = 29f * density
                val strokePx = (1.5f * density).toInt().coerceAtLeast(1)
                val borderOverlay = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(AndroidColor.TRANSPARENT)
                    setStroke(strokePx, 0xCCE5C07B.toInt())
                }
                Magnifier.Builder(view)
                    .setSize(widthPx, heightPx)
                    .setCornerRadius(radiusPx)
                    .setInitialZoom(1.65f)
                    .setElevation(10f * density)
                    .setDefaultSourceToMagnifierOffset(0, (-78f * density).toInt())
                    .setClippingEnabled(true)
                    .setOverlay(borderOverlay)
                    .build()
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                @Suppress("DEPRECATION")
                Magnifier(view)
            }
            else -> null
        }
    }.getOrNull()
}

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
    initialLoadedStyleKey: String? = null,
    initialLoadedAnimationMode: String? = null,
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
    onFootnoteClicked: (String, String) -> Unit = { _, _ -> },
    onImageClicked: (String, String) -> Unit = { _, _ -> },
    isFootnotePopupEnabled: Boolean = true,
    isImageZoomEnabled: Boolean = true,
    tapZoneScheme: String = "classic",
    onHighlightNoteClicked: (Int) -> Unit = {},
    onNextPage: () -> Unit = {},
    onPreviousPage: () -> Unit = {},
    onToggleBars: () -> Unit = {},
    onTopLeftTap: () -> Unit = {},
    onTopRightTap: () -> Unit = {},
    onVerticalScroll: (Float, Float) -> Unit = { _, _ -> },
    onWebViewCreated: (WebView) -> Unit = {},
    onWebViewReleased: (WebView) -> Unit = {}
) {
    val latestOnNextPage by rememberUpdatedState(onNextPage)
    val latestOnPreviousPage by rememberUpdatedState(onPreviousPage)
    val latestOnToggleBars by rememberUpdatedState(onToggleBars)
    val latestOnTopLeftTap by rememberUpdatedState(onTopLeftTap)
    val latestOnTopRightTap by rememberUpdatedState(onTopRightTap)
    val latestOnVerticalScroll by rememberUpdatedState(onVerticalScroll)
    val latestOnWordSelected by rememberUpdatedState(onWordSelected)
    val latestOnNoteClicked by rememberUpdatedState(onNoteClicked)
    val latestOnFootnoteClicked by rememberUpdatedState(onFootnoteClicked)
    val latestOnImageClicked by rememberUpdatedState(onImageClicked)
    val latestIsFootnotePopupEnabled by rememberUpdatedState(isFootnotePopupEnabled)
    val latestIsImageZoomEnabled by rememberUpdatedState(isImageZoomEnabled)
    val latestTapZoneScheme by rememberUpdatedState(tapZoneScheme)
    val latestOnHighlightNoteClicked by rememberUpdatedState(onHighlightNoteClicked)
    val selectionResetRef = remember { arrayOf<(() -> Unit)?>(null) }
    val cleanupRef = remember { arrayOf<(() -> Unit)?>(null) }
    val latestOnWebViewCreated by rememberUpdatedState(onWebViewCreated)
    val latestOnWebViewReleased by rememberUpdatedState(onWebViewReleased)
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
                    allowFileAccess = true
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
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
                        post {
                            latestOnNoteClicked(noteId)
                            if (latestIsFootnotePopupEnabled) {
                                latestOnFootnoteClicked(noteId, "")
                            }
                        }
                    },
                    onHighlightNoteClicked = { noteId ->
                        post { latestOnHighlightNoteClicked(noteId) }
                    }
                )
                addJavascriptInterface(bridge, "ReaderBridge")

                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val url = request?.url ?: return super.shouldInterceptRequest(view, request)
                        if (url.host.equals("nightread.fonts", ignoreCase = true) && view != null) {
                            val fontResId = when (url.lastPathSegment?.lowercase()) {
                                "merriweather.ttf" -> R.font.merriweather
                                "literata.ttf" -> R.font.literata
                                "lora.ttf" -> R.font.lora
                                "eb_garamond.ttf" -> R.font.eb_garamond
                                "pt_serif.ttf" -> R.font.pt_serif
                                "spectral.ttf" -> R.font.spectral
                                "roboto.ttf" -> R.font.roboto
                                "roboto_condensed.ttf" -> R.font.roboto_condensed
                                "jetbrains_mono.ttf" -> R.font.jetbrains_mono
                                else -> 0
                            }
                            if (fontResId != 0) {
                                return runCatching {
                                    WebResourceResponse(
                                        "font/ttf",
                                        "UTF-8",
                                        200,
                                        "OK",
                                        mapOf(
                                            "Access-Control-Allow-Origin" to "*",
                                            "Cache-Control" to "public, max-age=31536000, immutable"
                                        ),
                                        view.context.resources.openRawResource(fontResId)
                                    )
                                }.getOrNull()
                            }
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        val target = currentTargetOffset
                        val offsetToScroll = when {
                            target != null && target >= 0 -> target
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
                            if (view.isAttachedToWindow && view.alpha < 1f) {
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

                var isSelectionActive = false
                var hasStartHandle = false
                var hasEndHandle = false
                var selStartX = 0f
                var selStartY = 0f
                var selEndX = 0f
                var selEndY = 0f
                val selBarRect = RectF()
                val selDoneRect = RectF()
                val selCloseRect = RectF()
                var draggingHandle: String? = null
                var handleDragOffsetY = 0f
                var pendingBarAction: String? = null
                var wasSelectionActiveOnDown = false
                var magnifier: Magnifier? = null
                var activeEdgeTurnDir = 0
                var lastDragX = 0f
                var lastDragY = 0f
                val edgeTurnDwellMs = 450L
                val edgeTurnRepeatMs = 650L

                fun setEdgeGlow(side: String) {
                    evaluateJavascript(
                        "if(window.setSelectionEdgeGlow){window.setSelectionEdgeGlow('$side');}",
                        null
                    )
                }

                fun showLoupe(x: Float, y: Float) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !isAttachedToWindow) return
                    val m = magnifier ?: createReaderMagnifier(this).also { magnifier = it }
                    runCatching {
                        m?.show(
                            x.coerceIn(0f, width.toFloat().coerceAtLeast(1f)),
                            y.coerceIn(0f, height.toFloat().coerceAtLeast(1f))
                        )
                    }
                }

                fun dismissLoupe() {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        runCatching { magnifier?.dismiss() }
                    }
                }

                fun resetSelectionState() {
                    isSelectionActive = false
                    hasStartHandle = false
                    hasEndHandle = false
                    draggingHandle = null
                    pendingBarAction = null
                    activeEdgeTurnDir = 0
                    selBarRect.setEmpty()
                    selDoneRect.setEmpty()
                    selCloseRect.setEmpty()
                }

                fun updateRectFromJson(target: RectF, obj: org.json.JSONObject?) {
                    if (obj == null) {
                        target.setEmpty()
                    } else {
                        target.set(
                            obj.optDouble("l", 0.0).toFloat(),
                            obj.optDouble("t", 0.0).toFloat(),
                            obj.optDouble("r", 0.0).toFloat(),
                            obj.optDouble("b", 0.0).toFloat()
                        )
                    }
                }

                fun applySelectionStateFromJs(raw: String?) {
                    try {
                        val jsonStr = raw?.let { org.json.JSONTokener(it).nextValue()?.toString() } ?: ""
                        if (!jsonStr.startsWith("{")) return
                        val obj = org.json.JSONObject(jsonStr)
                        val active = obj.optBoolean("active", false)
                        if (!active) {
                            resetSelectionState()
                            return
                        }
                        isSelectionActive = true
                        val startObj = obj.optJSONObject("start")
                        if (startObj != null) {
                            hasStartHandle = true
                            selStartX = startObj.optDouble("x", 0.0).toFloat()
                            selStartY = startObj.optDouble("y", 0.0).toFloat()
                        } else {
                            hasStartHandle = false
                        }
                        val endObj = obj.optJSONObject("end")
                        if (endObj != null) {
                            hasEndHandle = true
                            selEndX = endObj.optDouble("x", 0.0).toFloat()
                            selEndY = endObj.optDouble("y", 0.0).toFloat()
                        } else {
                            hasEndHandle = false
                        }
                        updateRectFromJson(selBarRect, obj.optJSONObject("bar"))
                        updateRectFromJson(selDoneRect, obj.optJSONObject("btnDone"))
                        updateRectFromJson(selCloseRect, obj.optJSONObject("btnClose"))
                    } catch (_: Exception) {
                    }
                }

                fun normRectContains(r: RectF, xPx: Float, yPx: Float, padPx: Float): Boolean {
                    if (r.isEmpty || width <= 0 || height <= 0) return false
                    return xPx >= r.left * width - padPx &&
                        xPx <= r.right * width + padPx &&
                        yPx >= r.top * height - padPx &&
                        yPx <= r.bottom * height + padPx
                }

                val edgeTurnRunnable = object : Runnable {
                    override fun run() {
                        val dir = activeEdgeTurnDir
                        if (dir == 0 || (draggingHandle == null && !isLongPressTriggered) || width <= 0 || height <= 0) {
                            activeEdgeTurnDir = 0
                            setEdgeGlow("none")
                            return
                        }
                        val whichArg = draggingHandle?.let { "'$it'" } ?: "null"
                        evaluateJavascript(
                            "window.turnPagePreservingSelection ? window.turnPagePreservingSelection($dir, $whichArg) : ''"
                        ) { raw ->
                            applySelectionStateFromJs(raw)
                            val turned = try {
                                val jsonStr = raw?.let { org.json.JSONTokener(it).nextValue()?.toString() } ?: ""
                                jsonStr.startsWith("{") && org.json.JSONObject(jsonStr).optBoolean("turned", false)
                            } catch (_: Exception) {
                                false
                            }
                            if (turned) {
                                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                val loupeY = if (draggingHandle != null) {
                                    (lastDragY - handleDragOffsetY).coerceIn(0f, height.toFloat())
                                } else {
                                    lastDragY.coerceIn(0f, height.toFloat())
                                }
                                showLoupe(lastDragX, loupeY)
                                if (activeEdgeTurnDir == dir && (draggingHandle != null || isLongPressTriggered)) {
                                    postDelayed(this, edgeTurnRepeatMs)
                                }
                            } else {
                                activeEdgeTurnDir = 0
                                setEdgeGlow("none")
                            }
                        }
                    }
                }

                fun cancelEdgeTurn() {
                    if (activeEdgeTurnDir != 0) {
                        activeEdgeTurnDir = 0
                        setEdgeGlow("none")
                    }
                    removeCallbacks(edgeTurnRunnable)
                }

                fun updateEdgeTurnZone(xPx: Float, yPx: Float) {
                    if (width <= 0 || height <= 0) return
                    lastDragX = xPx
                    lastDragY = yPx
                    val w = width.toFloat()
                    val h = height.toFloat()
                    val desiredDir = when {
                        xPx < w * 0.12f || yPx < h * 0.08f -> -1
                        xPx > w * 0.88f || yPx > h * 0.92f -> 1
                        else -> 0
                    }
                    if (desiredDir != activeEdgeTurnDir) {
                        removeCallbacks(edgeTurnRunnable)
                        activeEdgeTurnDir = desiredDir
                        when (desiredDir) {
                            -1 -> {
                                setEdgeGlow("left")
                                postDelayed(edgeTurnRunnable, edgeTurnDwellMs)
                            }
                            1 -> {
                                setEdgeGlow("right")
                                postDelayed(edgeTurnRunnable, edgeTurnDwellMs)
                            }
                            else -> setEdgeGlow("none")
                        }
                    }
                }

                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}
                    override fun onViewDetachedFromWindow(v: View) {
                        cancelEdgeTurn()
                        dismissLoupe()
                    }
                })
                selectionResetRef[0] = {
                    cancelEdgeTurn()
                    dismissLoupe()
                    resetSelectionState()
                }

                val longPressRunnable = Runnable {
                    if (!isVerticalDrag && !isHorizontalSwipe && draggingHandle == null && pendingBarAction == null && width > 0 && height > 0) {
                        isLongPressTriggered = true
                        val xNorm = (downX / width.toFloat()).coerceIn(0f, 1f)
                        val yNorm = (downY / height.toFloat()).coerceIn(0f, 1f)
                        evaluateJavascript(
                            "window.selectWordAtPoint ? window.selectWordAtPoint($xNorm, $yNorm) : ''"
                        ) { raw ->
                            applySelectionStateFromJs(raw)
                            if (isSelectionActive && isLongPressTriggered) {
                                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                showLoupe(downX, downY)
                            }
                        }
                    }
                }
                cleanupRef[0] = {
                    removeCallbacks(edgeTurnRunnable)
                    removeCallbacks(longPressRunnable)
                    activeEdgeTurnDir = 0
                    dismissLoupe()
                    magnifier = null
                    resetSelectionState()
                }

                setOnTouchListener { _, event ->
                    val densityPx = resources.displayMetrics.density.coerceAtLeast(1f)
                    val dragThreshold = 14f * densityPx
                    val tapSlop = 16f * densityPx
                    val handleHitRadius = 34f * densityPx

                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = event.x
                            downY = event.y
                            lastY = event.y
                            downTime = System.currentTimeMillis()
                            isVerticalDrag = false
                            isHorizontalSwipe = false
                            isLongPressTriggered = false
                            draggingHandle = null
                            pendingBarAction = null
                            wasSelectionActiveOnDown = isSelectionActive
                            lastExtendEvalTime = 0L
                            removeCallbacks(longPressRunnable)

                            if (isSelectionActive && width > 0 && height > 0) {
                                when {
                                    normRectContains(selDoneRect, downX, downY, 6f * densityPx) -> {
                                        pendingBarAction = "done"
                                        return@setOnTouchListener true
                                    }
                                    normRectContains(selCloseRect, downX, downY, 8f * densityPx) -> {
                                        pendingBarAction = "close"
                                        return@setOnTouchListener true
                                    }
                                    else -> {
                                        val startDist = if (hasStartHandle) hypot(downX - selStartX * width, downY - selStartY * height) else Float.MAX_VALUE
                                        val endDist = if (hasEndHandle) hypot(downX - selEndX * width, downY - selEndY * height) else Float.MAX_VALUE
                                        val hitStart = hasStartHandle && startDist <= handleHitRadius
                                        val hitEnd = hasEndHandle && endDist <= handleHitRadius
                                        if (hitStart || hitEnd) {
                                            draggingHandle = when {
                                                hitStart && hitEnd -> if (startDist <= endDist) "start" else "end"
                                                hitStart -> "start"
                                                else -> "end"
                                            }
                                            // Aim slightly above the teardrop bulb so selection & loupe track the text line
                                            handleDragOffsetY = 22f * densityPx
                                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            val targetY = (downY - handleDragOffsetY).coerceIn(0f, height.toFloat())
                                            showLoupe(downX, targetY)
                                            val xNorm = (downX / width.toFloat()).coerceIn(0f, 1f)
                                            val yNorm = (targetY / height.toFloat()).coerceIn(0f, 1f)
                                            evaluateJavascript(
                                                "window.dragSelectionHandle ? window.dragSelectionHandle('$draggingHandle', $xNorm, $yNorm) : ''"
                                            ) { raw ->
                                                applySelectionStateFromJs(raw)
                                            }
                                            return@setOnTouchListener true
                                        }
                                        if (normRectContains(selBarRect, downX, downY, 4f * densityPx)) {
                                            pendingBarAction = "bar"
                                            return@setOnTouchListener true
                                        }
                                    }
                                }
                            }

                            postDelayed(longPressRunnable, longPressTimeoutMs)
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val currentX = event.x
                            val currentY = event.y
                            val deltaX = currentX - downX
                            val deltaY = currentY - downY

                            if (pendingBarAction != null) {
                                return@setOnTouchListener true
                            }

                            val activeHandle = draggingHandle
                            if (activeHandle != null && width > 0 && height > 0) {
                                val targetY = (currentY - handleDragOffsetY).coerceIn(0f, height.toFloat())
                                showLoupe(currentX, targetY)
                                updateEdgeTurnZone(currentX, currentY)
                                val now = System.currentTimeMillis()
                                if (now - lastExtendEvalTime >= 30L) {
                                    lastExtendEvalTime = now
                                    val xNorm = (currentX / width.toFloat()).coerceIn(0f, 1f)
                                    val yNorm = (targetY / height.toFloat()).coerceIn(0f, 1f)
                                    evaluateJavascript(
                                        "window.dragSelectionHandle ? window.dragSelectionHandle('$activeHandle', $xNorm, $yNorm) : ''"
                                    ) { raw ->
                                        applySelectionStateFromJs(raw)
                                    }
                                }
                                return@setOnTouchListener true
                            }

                            if (isLongPressTriggered) {
                                if (width > 0 && height > 0) {
                                    showLoupe(currentX, currentY)
                                    updateEdgeTurnZone(currentX, currentY)
                                    val now = System.currentTimeMillis()
                                    if (now - lastExtendEvalTime >= 30L) {
                                        lastExtendEvalTime = now
                                        val xNorm = (currentX / width.toFloat()).coerceIn(0f, 1f)
                                        val yNorm = (currentY / height.toFloat()).coerceIn(0f, 1f)
                                        evaluateJavascript(
                                            "window.extendSelectionToPoint ? window.extendSelectionToPoint($xNorm, $yNorm) : ''"
                                        ) { raw ->
                                            applySelectionStateFromJs(raw)
                                        }
                                    }
                                }
                                return@setOnTouchListener true
                            }

                            if (abs(deltaX) > tapSlop || abs(deltaY) > tapSlop) {
                                removeCallbacks(longPressRunnable)
                            }

                            if (!isVerticalDrag && !isHorizontalSwipe) {
                                if (abs(deltaX) > dragThreshold && abs(deltaX) >= abs(deltaY)) {
                                    isHorizontalSwipe = true
                                    resetSelectionState()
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
                            cancelEdgeTurn()
                            val upX = event.x
                            val upY = event.y
                            val deltaX = upX - downX
                            val deltaY = upY - downY
                            val duration = System.currentTimeMillis() - downTime
                            val screenWidth = width.coerceAtLeast(1)

                            if (pendingBarAction != null) {
                                val action = pendingBarAction
                                pendingBarAction = null
                                when (action) {
                                    "done" -> {
                                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        resetSelectionState()
                                        evaluateJavascript("if(window.commitTextSelection){window.commitTextSelection();}", null)
                                    }
                                    "close" -> {
                                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        resetSelectionState()
                                        evaluateJavascript("if(window.clearTextSelection){window.clearTextSelection();}", null)
                                    }
                                }
                            } else if (draggingHandle != null) {
                                dismissLoupe()
                                draggingHandle = null
                                evaluateJavascript(
                                    "window.finishSelectionDrag ? window.finishSelectionDrag() : ''"
                                ) { raw ->
                                    applySelectionStateFromJs(raw)
                                }
                            } else if (isLongPressTriggered) {
                                dismissLoupe()
                                evaluateJavascript(
                                    "window.finishSelectionDrag ? window.finishSelectionDrag() : ''"
                                ) { raw ->
                                    applySelectionStateFromJs(raw)
                                }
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
                                    if (wasSelectionActiveOnDown) {
                                        resetSelectionState()
                                        evaluateJavascript("if(window.clearTextSelection){window.clearTextSelection();}", null)
                                        return@setOnTouchListener true
                                    }
                                    evaluateJavascript("if(window.clearTextSelection){window.clearTextSelection();}", null)
                                    val screenHeight = height.coerceAtLeast(1)
                                    val xNorm = (upX / screenWidth.toFloat()).coerceIn(0f, 1f)
                                    val yNorm = (upY / screenHeight.toFloat()).coerceIn(0f, 1f)
                                    val handleNormalTap = {
                                        val goPrev = {
                                            evaluateJavascript("if(window.prevPage){window.prevPage();}", null)
                                            latestOnPreviousPage()
                                        }
                                        val goNext = {
                                            evaluateJavascript("if(window.nextPage){window.nextPage();}", null)
                                            latestOnNextPage()
                                        }
                                        when (latestTapZoneScheme) {
                                            "disabled" -> {
                                                if (xNorm in 0.22f..0.78f && yNorm in 0.20f..0.80f) {
                                                    latestOnToggleBars()
                                                }
                                            }
                                            "one_hand" -> {
                                                when {
                                                    xNorm < 0.22f && yNorm < 0.14f -> latestOnTopLeftTap()
                                                    xNorm > 0.78f && yNorm < 0.14f -> latestOnTopRightTap()
                                                    xNorm in 0.28f..0.68f && yNorm in 0.26f..0.64f -> latestOnToggleBars()
                                                    xNorm < 0.28f && yNorm < 0.68f -> goPrev()
                                                    else -> goNext()
                                                }
                                            }
                                            "next_everywhere" -> {
                                                when {
                                                    xNorm < 0.22f && yNorm < 0.14f -> latestOnTopLeftTap()
                                                    xNorm > 0.78f && yNorm < 0.14f -> latestOnTopRightTap()
                                                    xNorm < 0.18f -> goPrev()
                                                    xNorm in 0.30f..0.70f && yNorm in 0.28f..0.72f -> latestOnToggleBars()
                                                    else -> goNext()
                                                }
                                            }
                                            else -> { // "classic"
                                                when {
                                                    xNorm < 0.22f && yNorm < 0.14f -> latestOnTopLeftTap()
                                                    xNorm > 0.78f && yNorm < 0.14f -> latestOnTopRightTap()
                                                    xNorm < 0.25f -> goPrev()
                                                    xNorm > 0.75f -> goNext()
                                                    else -> latestOnToggleBars()
                                                }
                                            }
                                        }
                                    }
                                    val hasHighlights = latestNoteHighlightsJson.isNotBlank() && latestNoteHighlightsJson != "[]"
                                    if (hasHighlights || latestIsFootnotePopupEnabled || latestIsImageZoomEnabled) {
                                        evaluateJavascript(
                                            "window.findInteractiveAtPoint ? window.findInteractiveAtPoint($xNorm, $yNorm) : '{\"kind\":\"none\"}'"
                                        ) { raw ->
                                            var handled = false
                                            try {
                                                val jsonStr = raw?.let { org.json.JSONTokener(it).nextValue()?.toString() } ?: ""
                                                if (jsonStr.startsWith("{")) {
                                                    val obj = org.json.JSONObject(jsonStr)
                                                    when (obj.optString("kind")) {
                                                        "highlight" -> if (hasHighlights) {
                                                            val hitId = obj.optInt("id", -1)
                                                            if (hitId > 0) {
                                                                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                                latestOnHighlightNoteClicked(hitId)
                                                                handled = true
                                                            }
                                                        }
                                                        "footnote" -> if (latestIsFootnotePopupEnabled) {
                                                            val href = obj.optString("href", "")
                                                            val label = obj.optString("label", "")
                                                            if (href.isNotBlank()) {
                                                                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                                latestOnFootnoteClicked(href, label)
                                                                handled = true
                                                            }
                                                        }
                                                        "image" -> if (latestIsImageZoomEnabled) {
                                                            val src = obj.optString("src", "")
                                                            val alt = obj.optString("alt", "")
                                                            if (src.isNotBlank()) {
                                                                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                                latestOnImageClicked(src, alt)
                                                                handled = true
                                                            }
                                                        }
                                                    }
                                                }
                                            } catch (_: Exception) {
                                            }
                                            if (!handled) {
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
                            wasSelectionActiveOnDown = false
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            removeCallbacks(longPressRunnable)
                            cancelEdgeTurn()
                            dismissLoupe()
                            if (isHorizontalSwipe) {
                                evaluateJavascript("if(window.snapCurrentPage){window.snapCurrentPage();}", null)
                            }
                            if (draggingHandle != null || isLongPressTriggered) {
                                draggingHandle = null
                                evaluateJavascript(
                                    "window.finishSelectionDrag ? window.finishSelectionDrag() : ''"
                                ) { raw ->
                                    applySelectionStateFromJs(raw)
                                }
                            }
                            pendingBarAction = null
                            isVerticalDrag = false
                            isHorizontalSwipe = false
                            isLongPressTriggered = false
                            wasSelectionActiveOnDown = false
                        }
                    }
                    true
                }

                lastLoadedHtml = htmlContent
                lastStyleKey = initialLoadedStyleKey ?: "$fontFamily-$fontSize-$fontWeight-$lineHeight-$textColorHex-$bgColorHex-$isHyphenationEnabled-$topPaddingDp-$bottomPaddingDp-$leftPaddingDp-$rightPaddingDp-$textAlignment-$paragraphIndentDp-$letterSpacingEm-$wordSpacingEm"
                lastAnimationMode = initialLoadedAnimationMode ?: pageAnimation
                val baseUrl = "file://${context.cacheDir.absolutePath}/"
                loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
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
                selectionResetRef[0]?.invoke()
                Log.d("WEBVIEW_ENGINE", "WebView content changed, reloading HTML.")
                view.alpha = 0f
                val baseUrl = "file://${view.context.cacheDir.absolutePath}/"
                view.loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
            } else {
                if (pageAnimation != lastAnimationMode) {
                    lastAnimationMode = pageAnimation
                    val safeAnim = escapeJsSingleQuoted(pageAnimation)
                    view.evaluateJavascript("if (window.setPageAnimation) { window.setPageAnimation('$safeAnim'); }", null)
                }
                if (currentStyleKey != lastStyleKey) {
                    lastStyleKey = currentStyleKey
                    selectionResetRef[0]?.invoke()
                    view.evaluateJavascript("if (window.clearTextSelection) { window.clearTextSelection(); }", null)
                    Log.d("WEBVIEW_ENGINE", "Updating WebView styles seamlessly without full reload.")
                    val safeFont = escapeJsSingleQuoted(fontFamily)
                    val safeTextColor = escapeJsSingleQuoted(textColorHex)
                    val safeBgColor = escapeJsSingleQuoted(bgColorHex)
                    val safeAlign = escapeJsSingleQuoted(textAlignment)
                    val jsCode = "if (window.updateStyles) { window.updateStyles('$safeFont', $fontSize,$fontWeight, $lineHeight, '$safeTextColor', '$safeBgColor',${if (isHyphenationEnabled) "true" else "false"}, $topPaddingDp,$bottomPaddingDp, $leftPaddingDp,$rightPaddingDp, '$safeAlign', $paragraphIndentDp, $letterSpacingEm, $wordSpacingEm); }"
                    view.evaluateJavascript(jsCode, null)
                    if (targetOffset != null && targetOffset != lastSentTargetOffset) {
                        lastSentTargetOffset = targetOffset
                        Log.d("WEBVIEW_ENGINE", "WebView scrolling to targetOffset after style update: $targetOffset")
                        view.evaluateJavascript("if (window.scrollToOffset) { window.scrollToOffset($targetOffset); }", null)
                    }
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
        },
        onRelease = { view ->
            cleanupRef[0]?.invoke()
            cleanupRef[0] = null
            selectionResetRef[0] = null
            latestOnWebViewReleased(view)
            runCatching {
                view.setOnTouchListener(null)
                view.handler?.removeCallbacksAndMessages(null)
                view.stopLoading()
                view.removeJavascriptInterface("ReaderBridge")
                view.clearHistory()
                view.loadUrl("about:blank")
                view.onPause()
                (view.parent as? ViewGroup)?.removeView(view)
                view.removeAllViews()
                view.destroy()
            }
        }
    )
}