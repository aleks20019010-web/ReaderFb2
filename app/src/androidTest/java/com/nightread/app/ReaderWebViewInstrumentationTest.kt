package com.nightread.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nightread.app.ui.LiquidWaveBackgroundView
import com.nightread.app.ui.customlayout.ReaderWebViewBridge
import com.nightread.app.ui.customlayout.ReaderWebViewPaginator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Instrumentation tests executed on a real Android device or emulator (`connectedDebugAndroidTest`).
 * Covers real Chromium WebView pagination markup + JavaScript bridge and AGSL/Canvas background rendering.
 */
@RunWith(AndroidJUnit4::class)
class ReaderWebViewInstrumentationTest {

    @Test
    fun webView_loadsPaginatedHtmlAndDispatchesJavaScriptBridgeCallbacks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pageLoaded = CountDownLatch(1)
        val bridgeLatch = CountDownLatch(4)

        val positionRef = AtomicReference<Triple<Int, Int, Int>?>(null)
        val wordRef = AtomicReference<String?>(null)
        val noteRef = AtomicReference<String?>(null)
        val highlightRef = AtomicReference<Int?>(null)

        val html = ReaderWebViewPaginator.sanitizeAndWrapHtml(
            rawText = "Глава 1\nНочной ветер тихо шумел за окном. Читатель перевернул страницу.",
            fontFamily = "serif",
            fontSize = 18f,
            fontWeight = 400f,
            lineHeight = 1.45f,
            textColorHex = "#E5E7EB",
            bgColorHex = "#0F1523",
            viewportWidth = 1080,
            viewportHeight = 1920
        )

        var webViewRef: WebView? = null
        try {
            instrumentation.runOnMainSync {
                val context = instrumentation.targetContext
                val webView = WebView(context)
                webView.settings.javaScriptEnabled = true
                webView.addJavascriptInterface(
                    ReaderWebViewBridge(
                        onPositionChanged = { offset, page, total ->
                            positionRef.set(Triple(offset, page, total))
                            bridgeLatch.countDown()
                        },
                        onWordSelected = { word ->
                            wordRef.set(word)
                            bridgeLatch.countDown()
                        },
                        onNoteClicked = { noteId ->
                            noteRef.set(noteId)
                            bridgeLatch.countDown()
                        },
                        onHighlightNoteClicked = { id ->
                            highlightRef.set(id)
                            bridgeLatch.countDown()
                        }
                    ),
                    "AndroidBridge"
                )
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        pageLoaded.countDown()
                    }
                }
                webView.layout(0, 0, 1080, 1920)
                webView.loadDataWithBaseURL("https://local.nightread/", html, "text/html", "UTF-8", null)
                webViewRef = webView
            }

            assertTrue("WebView did not finish loading in time", pageLoaded.await(10, TimeUnit.SECONDS))

            instrumentation.runOnMainSync {
                webViewRef?.evaluateJavascript(
                    """
                    window.AndroidBridge.reportPosition(120, 2, 15);
                    window.AndroidBridge.onWordClick('Читатель');
                    window.AndroidBridge.onNoteClick('note_42');
                    window.AndroidBridge.onHighlightNoteClick(7);
                    """.trimIndent(),
                    null
                )
            }

            assertTrue("Bridge callbacks did not fire in time", bridgeLatch.await(5, TimeUnit.SECONDS))
            assertEquals(Triple(120, 2, 15), positionRef.get())
            assertEquals("Читатель", wordRef.get())
            assertEquals("note_42", noteRef.get())
            assertEquals(7, highlightRef.get())
        } finally {
            instrumentation.runOnMainSync {
                webViewRef?.destroy()
            }
        }
    }

    @Test
    fun liquidWaveBackgroundView_measuresAndDrawsBothThemesWithoutCrashing() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var drewBitmap: Bitmap? = null

        instrumentation.runOnMainSync {
            val view = LiquidWaveBackgroundView(instrumentation.targetContext)
            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(320, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(480, android.view.View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 320, 480)

            val bitmap = Bitmap.createBitmap(320, 480, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            view.isLightTheme = false
            view.draw(canvas)

            view.isLightTheme = true
            view.draw(canvas)

            drewBitmap = bitmap
        }

        assertNotNull(drewBitmap)
        assertEquals(320, drewBitmap!!.width)
        assertEquals(480, drewBitmap!!.height)
        drewBitmap?.recycle()
    }
}
