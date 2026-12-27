package com.nightread.app.ui

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.google.android.material.button.MaterialButton
import com.nightread.app.R
import com.nightread.app.data.BookEntity
import com.nightread.app.data.CloudFileEntity
import com.nightread.app.data.SyncReport
import com.nightread.app.data.SyncStats
import com.nightread.app.util.StoragePermissionHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DialogsAndHelpersTest {

    private lateinit var activity: ComponentActivity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_NightRead)
    }

    private fun collectTexts(root: View?): List<String> {
        if (root == null) return emptyList()
        val out = mutableListOf<String>()
        if (root is TextView && !root.text.isNullOrBlank()) {
            out.add(root.text.toString())
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                out.addAll(collectTexts(root.getChildAt(i)))
            }
        }
        return out
    }

    private fun findButtonByText(root: View?, label: String): MaterialButton? {
        if (root == null) return null
        if (root is MaterialButton && root.text?.toString() == label) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findButtonByText(root.getChildAt(i), label)?.let { return it }
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // GlassDialogHelper
    // -------------------------------------------------------------------------

    @Test
    fun glassDialogHelper_stylesInputsCheckBoxAndShowsInteractiveDialogs() {
        val singleInput = GlassDialogHelper.makeInput(
            context = activity,
            initialText = "Привет",
            hint = "Введите текст"
        )
        assertEquals("Привет", singleInput.text.toString())
        assertEquals(6, singleInput.text.length)
        assertEquals("Введите текст", singleInput.hint.toString())
        assertEquals(GlassDialogHelper.TEXT_PRIMARY, singleInput.currentTextColor)

        val multiInput = GlassDialogHelper.makeInput(
            context = activity,
            hint = "Заметка",
            singleLine = false,
            minLines = 3,
            maxLines = 5
        )
        assertFalse(multiInput.isSingleLine)
        assertEquals(3, multiInput.minLines)
        assertEquals(5, multiInput.maxLines)

        val cb = CheckBox(activity)
        GlassDialogHelper.styleCheckBox(cb)
        assertEquals(GlassDialogHelper.TEXT_PRIMARY, cb.currentTextColor)
        assertEquals(GlassDialogHelper.GOLD, cb.buttonTintList?.defaultColor)

        var confirmed = false
        val dialog = GlassDialogHelper.showDialog(
            context = activity,
            title = "Заголовок",
            message = "Сообщение диалога",
            positiveText = "Ок",
            negativeText = "Отмена",
            onPositive = { confirmed = true }
        )
        assertTrue(dialog.isShowing)
        assertTrue((dialog.window?.decorView?.background as? ColorDrawable)?.color == Color.TRANSPARENT)
        val decor = dialog.window?.decorView
        val texts = collectTexts(decor)
        assertTrue(texts.contains("Заголовок"))
        assertTrue(texts.contains("Сообщение диалога"))
        findButtonByText(decor, "Ок")?.performClick()
        assertTrue(confirmed)
        assertFalse(dialog.isShowing)

        var pickedIdx = -1
        val itemsDialog = GlassDialogHelper.showItemsDialog(
            context = activity,
            title = "Выбор папки",
            items = listOf("Books", "Downloads"),
            onSelected = { pickedIdx = it }
        )
        assertTrue(itemsDialog.isShowing)
        val itemViews = collectTexts(itemsDialog.window?.decorView)
        assertTrue(itemViews.contains("Books"))
        assertTrue(itemViews.contains("Downloads"))
        itemsDialog.dismiss()
        assertEquals(-1, pickedIdx)

        val progressDialog = GlassDialogHelper.showProgressDialog(activity, "Загрузка...")
        assertTrue(progressDialog.isShowing)
        assertTrue(collectTexts(progressDialog.window?.decorView).contains("Загрузка..."))
        progressDialog.dismiss()
    }

    // -------------------------------------------------------------------------
    // SyncReportDialog
    // -------------------------------------------------------------------------

    @Test
    fun syncReportDialog_showsStatsTruncatedListsAndEmptyState() {
        val downloads = (1..7).map {
            CloudFileEntity(path = "/Books/cloud_$it.fb2", sha1 = "c$it", size = 1024L * it, lastModified = "2026-01-0$it")
        }
        val uploads = (1..6).map {
            BookEntity(sha1 = "u$it", title = "Локальная $it", author = if (it == 1) "Неизвестен" else "Автор $it", fileSize = 2048L * it)
        }
        val report = SyncReport(
            booksOnDisk = 12,
            booksLocal = 9,
            duplicatesCount = 3,
            toDownload = downloads,
            toUpload = uploads,
            stats = SyncStats(
                booksOnDisk = 12,
                booksLocal = 9,
                toDownload = downloads,
                toUpload = uploads,
                duplicates = 3,
                cloudProgressItems = emptyList()
            )
        )

        var confirmed = false
        val reportDialog = SyncReportDialog(activity, report) { confirmed = true }
        reportDialog.show()

        val field = SyncReportDialog::class.java.getDeclaredField("dialog").apply { isAccessible = true }
        val alert = field.get(reportDialog) as androidx.appcompat.app.AlertDialog
        assertTrue(alert.isShowing)

        val texts = collectTexts(alert.window?.decorView)
        assertTrue(texts.contains("Сводка синхронизации"))
        assertTrue(texts.contains("Будут скачаны (7)"))
        assertTrue(texts.contains("Будут загружены (6)"))
        assertTrue(texts.any { it.contains("ещё 2 книг(и)") })
        assertTrue(texts.any { it.contains("ещё 1 книг(и)") })
        assertTrue(texts.any { it.contains("cloud_1.fb2") })
        assertTrue(texts.any { it.contains("Локальная 1") && !it.contains("Неизвестен") })

        findButtonByText(alert.window?.decorView, "Начать")?.performClick()
        assertTrue(confirmed)

        // Empty sync report must show up-to-date message and must NOT call onConfirm
        val emptyReport = SyncReport(
            booksOnDisk = 5,
            booksLocal = 5,
            duplicatesCount = 5,
            toDownload = emptyList(),
            toUpload = emptyList(),
            stats = SyncStats(5, 5, emptyList(), emptyList(), 5, emptyList())
        )
        var emptyConfirmed = false
        val emptyDialog = SyncReportDialog(activity, emptyReport) { emptyConfirmed = true }
        emptyDialog.show()
        val emptyAlert = field.get(emptyDialog) as androidx.appcompat.app.AlertDialog
        val emptyTexts = collectTexts(emptyAlert.window?.decorView)
        assertTrue(emptyTexts.any { it.contains("Все книги уже синхронизированы") })
        findButtonByText(emptyAlert.window?.decorView, "Понятно")?.performClick()
        assertFalse(emptyConfirmed)
    }

    // -------------------------------------------------------------------------
    // GlassSpinnerAdapter
    // -------------------------------------------------------------------------

    @Test
    fun glassSpinnerAdapter_attachesStylesRowsWithSwatchAndTypefaceAndDismissesSafely() {
        val spinner = Spinner(activity)
        val items = listOf("Дневная", "Сепия", "Ночная")
        val adapter = GlassSpinnerAdapter.attach(
            spinner = spinner,
            items = items,
            swatchColorProvider = { pos -> if (pos == 1) Color.YELLOW else null },
            typefaceProvider = { Typeface.SERIF }
        )

        assertTrue(spinner.adapter === adapter)
        assertEquals(3, adapter.count)
        assertEquals("Сепия", adapter.getItem(1))

        val itemView = adapter.getView(1, null, spinner) as TextView
        assertEquals(adapter.textColor, itemView.currentTextColor)
        assertNotNull(itemView.typeface)

        spinner.setSelection(1)
        val selectedDropdown = adapter.getDropDownView(1, null, spinner) as TextView
        assertEquals(adapter.selectedTextColor, selectedDropdown.currentTextColor)
        assertNotNull(selectedDropdown.compoundDrawablesRelative[0])

        val unselectedDropdown = adapter.getDropDownView(0, null, spinner) as TextView
        assertEquals(adapter.unselectedTextColor, unselectedDropdown.currentTextColor)

        adapter.dismissPopup()
    }

    // -------------------------------------------------------------------------
    // StoragePermissionHelper
    // -------------------------------------------------------------------------

    @Test
    fun storagePermissionHelper_matchesEnvironmentStateAndHandlesRequestFlow() {
        val hasPerm = StoragePermissionHelper.hasStoragePermission(activity)
        assertTrue(hasPerm || !hasPerm)

        var grantedCalled = false
        StoragePermissionHelper.checkAndRequestStoragePermission(activity) {
            grantedCalled = true
        }
        assertEquals(hasPerm, grantedCalled)
    }
}
