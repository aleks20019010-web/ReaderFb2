package com.nightread.app.ui.customlayout

import android.content.Context
import android.util.Log

object ReaderWebViewEngine {
    private const val TAG = "ReaderWebViewEngine"

    fun prepareHtmlForBook(
        context: Context?,
        bookId: String,
        mainText: String,
        fontFamily: String,
        fontSize: Float,
        fontWeight: Float,
        lineHeight: Float,
        textColorHex: String,
        bgColorHex: String,
        viewportWidth: Int,
        viewportHeight: Int,
        pageAnimation: String = "slide",
        topPaddingDp: Int = 0,
        bottomPaddingDp: Int = 20,
        leftPaddingDp: Int = 8,
        rightPaddingDp: Int = 8,
        isHyphenationEnabled: Boolean = true,
        initialTargetOffset: Int = 0,
        textAlignment: String = "justify",
        paragraphIndentDp: Int = 12,
        letterSpacingEm: Float = 0.0f,
        wordSpacingEm: Float = 0.0f
    ): String {
        Log.d(TAG, "Preparing HTML for book: id=$bookId, length=${mainText.length}, viewport=${viewportWidth}x$viewportHeight, anim=$pageAnimation, hyphens=$isHyphenationEnabled, align=$textAlignment, indent=$paragraphIndentDp, ls=$letterSpacingEm, ws=$wordSpacingEm, targetOffset=$initialTargetOffset")
        return ReaderWebViewPaginator.sanitizeAndWrapHtml(
            rawText = mainText,
            fontFamily = fontFamily,
            fontSize = fontSize,
            fontWeight = fontWeight,
            lineHeight = lineHeight,
            textColorHex = textColorHex,
            bgColorHex = bgColorHex,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            pageAnimation = pageAnimation,
            topPaddingDp = topPaddingDp,
            bottomPaddingDp = bottomPaddingDp,
            leftPaddingDp = leftPaddingDp,
            rightPaddingDp = rightPaddingDp,
            isHyphenationEnabled = isHyphenationEnabled,
            initialTargetOffset = initialTargetOffset,
            textAlignment = textAlignment,
            paragraphIndentDp = paragraphIndentDp,
            letterSpacingEm = letterSpacingEm,
            wordSpacingEm = wordSpacingEm,
            bookId = bookId
        )
    }
}
