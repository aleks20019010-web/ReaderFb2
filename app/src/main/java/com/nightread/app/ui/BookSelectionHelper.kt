package com.nightread.app.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookDeletionManager
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookReadingStatus
import com.nightread.app.data.BookShelvesHelper
import com.nightread.app.data.SafeProgressManager
import com.nightread.app.util.StoragePermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Единый контроллер пакетного выделения и удаления книг для экранов на базе BookAdapter + layout_glass_header.
 */
class BookSelectionHelper(
    private val context: Context,
    private val activity: Activity?,
    private val glassHeader: View,
    private val adapter: BookAdapter,
    private val lifecycleOwner: LifecycleOwner,
    private val backPressedDispatcher: OnBackPressedDispatcher,
    private var normalTitle: String,
    private val normalLeftIconRes: Int,
    private val onNormalLeftClick: () -> Unit,
    private val onBooksDeleted: (() -> Unit)? = null
) {
    private val btnLeft: ImageButton = glassHeader.findViewById(R.id.header_btn_left)
    private val tvTitle: TextView = glassHeader.findViewById(R.id.header_title)
    private val headerActions: LinearLayout = glassHeader.findViewById(R.id.header_actions)

    private val btnEnterSelection: ImageButton
    private val btnBatchShelves: ImageButton
    private val btnBatchStatus: ImageButton
    private val btnSelectAll: ImageButton
    private val btnDeleteSelected: ImageButton

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val mainAct = activity as? MainActivity
            if (mainAct?.isDrawerOpen() == true) {
                mainAct.closeDrawer()
                return
            }
            if (adapter.isSelectionMode) {
                adapter.exitSelectionMode()
            }
        }
    }

    init {
        val density = context.resources.displayMetrics.density
        val sizePx = (40 * density).toInt()
        val padPx = (8 * density).toInt()
        val iconTint = ContextCompat.getColor(context, R.color.icon_tint)
        val dangerTint = Color.parseColor("#FFFF6B6B")
        val rippleAttr = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, rippleAttr, true)

        fun createHeaderActionButton(
            iconRes: Int,
            contentDesc: String,
            tintColor: Int
        ): ImageButton {
            return ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
                setPadding(padPx, padPx, padPx, padPx)
                if (rippleAttr.resourceId != 0) {
                    setBackgroundResource(rippleAttr.resourceId)
                } else {
                    setBackgroundColor(Color.TRANSPARENT)
                }
                setImageResource(iconRes)
                contentDescription = contentDesc
                ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(tintColor))
            }
        }

        btnEnterSelection = createHeaderActionButton(
            iconRes = R.drawable.ic_action_checklist,
            contentDesc = "Выбрать книги",
            tintColor = iconTint
        ).apply {
            setOnClickListener {
                if (adapter.itemCount > 0) {
                    adapter.startEmptySelectionMode()
                }
            }
        }

        btnBatchShelves = createHeaderActionButton(
            iconRes = R.drawable.ic_pin,
            contentDesc = context.getString(R.string.batch_action_shelves),
            tintColor = GlassDialogHelper.GOLD
        ).apply {
            setOnClickListener {
                val selected = adapter.getSelectedBooks()
                if (selected.isNotEmpty()) {
                    showBatchShelvesDialog(selected)
                }
            }
        }

        btnBatchStatus = createHeaderActionButton(
            iconRes = R.drawable.ic_nav_read,
            contentDesc = context.getString(R.string.batch_action_status),
            tintColor = GlassDialogHelper.GOLD
        ).apply {
            setOnClickListener {
                val selected = adapter.getSelectedBooks()
                if (selected.isNotEmpty()) {
                    showBatchStatusDialog(selected)
                }
            }
        }

        btnSelectAll = createHeaderActionButton(
            iconRes = R.drawable.ic_action_select_all,
            contentDesc = "Выбрать все",
            tintColor = iconTint
        ).apply {
            setOnClickListener {
                adapter.toggleSelectAll()
            }
        }

        btnDeleteSelected = createHeaderActionButton(
            iconRes = R.drawable.ic_action_delete,
            contentDesc = "Удалить выбранные",
            tintColor = dangerTint
        ).apply {
            setOnClickListener {
                val selected = adapter.getSelectedBooks()
                if (selected.isNotEmpty()) {
                    showBatchDeleteDialog(selected)
                }
            }
        }

        headerActions.removeAllViews()
        headerActions.addView(btnEnterSelection)
        headerActions.addView(btnBatchShelves)
        headerActions.addView(btnBatchStatus)
        headerActions.addView(btnSelectAll)
        headerActions.addView(btnDeleteSelected)
        headerActions.visibility = View.VISIBLE

        backPressedDispatcher.addCallback(lifecycleOwner, backCallback)

        adapter.onSelectionModeChanged = {
            refreshHeaderUi()
        }
        adapter.onSelectionCountChanged = {
            refreshHeaderUi()
        }

        refreshHeaderUi()
    }

    fun updateNormalTitle(newTitle: String) {
        normalTitle = newTitle
        if (!adapter.isSelectionMode) {
            tvTitle.text = newTitle
        }
    }

    fun refreshHeaderUi() {
        val selectionActive = adapter.isSelectionMode
        backCallback.isEnabled = selectionActive
        if (selectionActive) {
            val count = adapter.selectedSha1s.size
            btnLeft.setImageResource(R.drawable.ic_action_close)
            btnLeft.contentDescription = "Отменить выбор"
            btnLeft.setOnClickListener { adapter.exitSelectionMode() }
            tvTitle.text = "Выбрано: $count"

            btnEnterSelection.visibility = View.GONE
            btnBatchShelves.visibility = View.VISIBLE
            btnBatchShelves.isEnabled = count > 0
            btnBatchShelves.alpha = if (count > 0) 1.0f else 0.4f
            btnBatchStatus.visibility = View.VISIBLE
            btnBatchStatus.isEnabled = count > 0
            btnBatchStatus.alpha = if (count > 0) 1.0f else 0.4f
            btnSelectAll.visibility = View.VISIBLE
            btnDeleteSelected.visibility = View.VISIBLE
            btnDeleteSelected.isEnabled = count > 0
            btnDeleteSelected.alpha = if (count > 0) 1.0f else 0.4f
        } else {
            btnLeft.setImageResource(normalLeftIconRes)
            btnLeft.setOnClickListener { onNormalLeftClick() }
            tvTitle.text = normalTitle

            btnEnterSelection.visibility = if (adapter.itemCount > 0) View.VISIBLE else View.GONE
            btnBatchShelves.visibility = View.GONE
            btnBatchStatus.visibility = View.GONE
            btnSelectAll.visibility = View.GONE
            btnDeleteSelected.visibility = View.GONE
        }
    }

    private fun showBatchDeleteDialog(selectedBooks: List<BookEntity>) {
        val density = context.resources.displayMetrics.density

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val cbDeleteDevice = CheckBox(context).apply {
            text = "Также удалить файлы с устройства"
            isChecked = false
        }.also { GlassDialogHelper.styleCheckBox(it) }
        container.addView(cbDeleteDevice)

        val tvPermissionHint = TextView(context).apply {
            text = "Нет полного доступа ко всем файлам: для общих папок может потребоваться разрешение в настройках."
            setTextColor(GlassDialogHelper.WARNING)
            textSize = 12f
            visibility = View.GONE
            setPadding(0, (6 * density).toInt(), 0, 0)
        }
        container.addView(tvPermissionHint)

        val hasPermission = StoragePermissionHelper.hasStoragePermission(context)
        cbDeleteDevice.setOnCheckedChangeListener { _, isChecked ->
            tvPermissionHint.visibility = if (isChecked && !hasPermission) View.VISIBLE else View.GONE
        }

        GlassDialogHelper.showDialog(
            context = context,
            title = "Удалить выбранные книги (${selectedBooks.size})?",
            message = "Книги будут удалены из библиотеки вместе с прогрессом чтения и обложками.",
            iconRes = R.drawable.ic_action_delete,
            iconTint = GlassDialogHelper.DANGER,
            contentView = container,
            wrapContentInCard = true,
            positiveText = "Удалить",
            positiveDestructive = true,
            onPositive = {
                val deleteFromDevice = cbDeleteDevice.isChecked
                lifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        BookDeletionManager.deleteBooks(
                            context = context.applicationContext,
                            books = selectedBooks,
                            deleteFromDevice = deleteFromDevice,
                            recordAsDeleted = true
                        )
                    }
                    adapter.exitSelectionMode()
                    onBooksDeleted?.invoke()
                    val msg = if (deleteFromDevice) {
                        buildString {
                            append("Удалено из библиотеки: ${result.deletedFromLibrary}")
                            append(", файлов с устройства: ${result.deletedFiles}")
                            if (result.failedFiles > 0) {
                                append(" (не удалось удалить файлов: ${result.failedFiles})")
                            }
                        }
                    } else {
                        "Удалено из библиотеки: ${result.deletedFromLibrary}"
                    }
                    CustomToast.show(context, msg)
                }
            },
            negativeText = "Отмена"
        )
    }

    private fun showBatchShelvesDialog(selectedBooks: List<BookEntity>) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        lifecycleOwner.lifecycleScope.launch {
            val allBooks = withContext(Dispatchers.IO) {
                AppDatabase.getDatabase(context.applicationContext).bookDao().getAllBooksSync()
            }
            val existing = BookShelvesHelper.collectAllShelves(allBooks)
            val candidates = (existing + BookShelvesHelper.DEFAULT_PRESET_SHELVES)
                .distinctBy { it.lowercase(Locale.ROOT) }

            // 0 = none, 1 = partial, 2 = all
            val initialStates = candidates.associateWith { shelf ->
                val cnt = selectedBooks.count { BookShelvesHelper.hasShelf(it, shelf) }
                when {
                    cnt == 0 -> 0
                    cnt == selectedBooks.size -> 2
                    else -> 1
                }
            }
            val states = HashMap(initialStates)

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            val cbFav = CheckBox(context).apply {
                text = context.getString(R.string.shelf_favorite)
                isChecked = selectedBooks.all { it.isFavorite }
            }.also { GlassDialogHelper.styleCheckBox(it) }
            val initialFav = cbFav.isChecked
            container.addView(cbFav)

            val cbWant = CheckBox(context).apply {
                text = context.getString(R.string.shelf_want_to_read)
                isChecked = selectedBooks.all { it.isWantToRead }
            }.also { GlassDialogHelper.styleCheckBox(it) }
            val initialWant = cbWant.isChecked
            container.addView(cbWant)

            val pillsHolder = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, 0)
            }

            fun rebuildPills() {
                pillsHolder.removeAllViews()
                val availW = (context.resources.displayMetrics.widthPixels - dp(108)).coerceAtLeast(dp(180))
                var row: LinearLayout? = null
                var rowW = 0
                for (shelf in candidates) {
                    val st = states[shelf] ?: 0
                    val prefix = when (st) {
                        2 -> "✓ "
                        1 -> "~ "
                        else -> "+ "
                    }
                    val tv = TextView(context).apply {
                        text = "$prefix$shelf"
                        textSize = 13f
                        setTypeface(null, if (st == 2) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                        setPadding(dp(12), dp(7), dp(12), dp(7))
                        setTextColor(
                            when (st) {
                                2 -> GlassDialogHelper.GOLD
                                1 -> Color.WHITE
                                else -> Color.parseColor("#CBD5E1")
                            }
                        )
                        background = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                            cornerRadius = dp(14).toFloat()
                            when (st) {
                                2 -> {
                                    setColor(Color.argb(46, 229, 192, 123))
                                    setStroke(dp(1), Color.parseColor("#B5E5C07B"))
                                }
                                1 -> {
                                    setColor(Color.argb(70, 51, 65, 94))
                                    setStroke(dp(1), Color.parseColor("#70E5C07B"))
                                }
                                else -> {
                                    setColor(Color.argb(30, 255, 255, 255))
                                    setStroke(dp(1), Color.parseColor("#2AFFFFFF"))
                                }
                            }
                        }
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            states[shelf] = if (st == 2) 0 else 2
                            rebuildPills()
                        }
                    }
                    tv.measure(
                        View.MeasureSpec.makeMeasureSpec(availW, View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                    )
                    val w = tv.measuredWidth + dp(8)
                    if (row == null || rowW + w > availW) {
                        row = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(8) }
                        }.also { pillsHolder.addView(it) }
                        rowW = 0
                    }
                    row.addView(
                        tv,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(8) }
                    )
                    rowW += w
                }
            }
            rebuildPills()
            container.addView(pillsHolder)

            val etCustom = GlassDialogHelper.makeInput(
                context = context,
                hint = context.getString(R.string.shelf_input_hint)
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            }
            container.addView(etCustom)

            GlassDialogHelper.showDialog(
                context = context,
                title = context.getString(R.string.batch_shelves_dialog_title, selectedBooks.size),
                message = context.getString(R.string.batch_shelves_dialog_hint),
                iconRes = R.drawable.ic_pin,
                iconTint = GlassDialogHelper.GOLD,
                contentView = container,
                positiveText = context.getString(R.string.shelf_save_action),
                onPositive = {
                    val toAdd = LinkedHashSet<String>()
                    val toRemove = LinkedHashSet<String>()
                    for ((shelf, st) in states) {
                        val init = initialStates[shelf] ?: 0
                        if (st != init) {
                            if (st == 2) toAdd.add(shelf)
                            else if (st == 0) toRemove.add(shelf)
                        }
                    }
                    val custom = BookShelvesHelper.sanitizeShelfName(etCustom.text?.toString().orEmpty())
                    if (custom.isNotEmpty()) {
                        toAdd.add(custom)
                        toRemove.removeAll { it.equals(custom, ignoreCase = true) }
                    }
                    val favOverride = if (cbFav.isChecked != initialFav) cbFav.isChecked else null
                    val wantOverride = if (cbWant.isChecked != initialWant) cbWant.isChecked else null

                    lifecycleOwner.lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            val dao = AppDatabase.getDatabase(context.applicationContext).bookDao()
                            val previousTagsBySha1 = selectedBooks.associate { it.sha1 to it.tags }
                            val updated = selectedBooks.distinctBy { it.sha1 }.mapNotNull { book ->
                                var nextTags = book.tags
                                toRemove.forEach { nextTags = BookShelvesHelper.removeShelf(nextTags, it) }
                                toAdd.forEach { nextTags = BookShelvesHelper.addShelf(nextTags, it) }
                                val nextFav = favOverride ?: book.isFavorite
                                val nextWant = wantOverride ?: book.isWantToRead
                                if (nextTags != book.tags || nextFav != book.isFavorite || nextWant != book.isWantToRead) {
                                    book.copy(tags = nextTags, isFavorite = nextFav, isWantToRead = nextWant)
                                } else null
                            }
                            if (updated.isNotEmpty()) {
                                updated.chunked(200).forEach { dao.updateBooks(it) }
                                if (favOverride != null || wantOverride != null) {
                                    com.nightread.app.data.LibraryFlagsSyncStore.recordBatchFlagChanges(
                                        context,
                                        updated.map { it.sha1 }
                                    )
                                }
                                val tagsChangedSha1s = updated.filter { it.tags != previousTagsBySha1[it.sha1] }.map { it.sha1 }
                                if (tagsChangedSha1s.isNotEmpty()) {
                                    com.nightread.app.data.BookMetadataSyncStore.recordBatchTagsChanges(
                                        context,
                                        tagsChangedSha1s
                                    )
                                }
                            }
                        }
                        adapter.exitSelectionMode()
                        CustomToast.show(context, context.getString(R.string.batch_shelves_updated_toast, selectedBooks.size))
                    }
                },
                negativeText = context.getString(R.string.cancel)
            )
        }
    }

    private fun showBatchStatusDialog(selectedBooks: List<BookEntity>) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val rbGroup = android.widget.RadioGroup(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val options = listOf(
            BookReadingStatus.ReadingCategory.READING to context.getString(R.string.status_reading),
            BookReadingStatus.ReadingCategory.FINISHED to context.getString(R.string.status_finished),
            BookReadingStatus.ReadingCategory.UNREAD to context.getString(R.string.status_unread)
        )
        options.forEachIndexed { idx, (cat, label) ->
            val rb = android.widget.RadioButton(context).apply {
                id = View.generateViewId()
                tag = cat
                text = label
                setTextColor(GlassDialogHelper.TEXT_PRIMARY)
                buttonTintList = ColorStateList.valueOf(GlassDialogHelper.GOLD)
                textSize = 15f
                setPadding(dp(6), dp(8), dp(6), dp(8))
                isChecked = idx == 0
            }
            rbGroup.addView(rb)
        }
        container.addView(rbGroup)

        fun applyStatus(target: BookReadingStatus.ReadingCategory) {
            lifecycleOwner.lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    val appCtx = context.applicationContext
                    val dao = AppDatabase.getDatabase(appCtx).bookDao()
                    val spEditor = appCtx.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit()
                    val safeMgr = runCatching { SafeProgressManager.getInstance(appCtx) }.getOrNull()
                    val now = System.currentTimeMillis()
                    val updated = ArrayList<BookEntity>(selectedBooks.size)

                    for (book in selectedBooks.distinctBy { it.sha1 }) {
                        val currentCat = BookReadingStatus.getCategory(book)
                        if (currentCat == target) continue
                        val next = when (target) {
                            BookReadingStatus.ReadingCategory.UNREAD -> {
                                spEditor
                                    .remove("book_page_${book.sha1}")
                                    .remove("book_char_offset_${book.sha1}")
                                    .remove("book_last_timestamp_${book.sha1}")
                                runCatching { safeMgr?.clearProgress(book.sha1) }
                                book.copy(currentProgressChar = 0, currentPageIndex = 0, lastReadTime = 0L)
                            }
                            BookReadingStatus.ReadingCategory.READING -> {
                                val safeTotal = maxOf(book.totalCharacters, 1000)
                                val newChar = if (currentCat == BookReadingStatus.ReadingCategory.FINISHED) {
                                    (safeTotal / 2).coerceAtLeast(1)
                                } else {
                                    maxOf(book.currentProgressChar, 1)
                                }
                                spEditor
                                    .putInt("book_page_${book.sha1}", book.currentPageIndex)
                                    .putInt("book_char_offset_${book.sha1}", newChar)
                                    .putLong("book_last_timestamp_${book.sha1}", now)
                                runCatching {
                                    safeMgr?.saveProgressWithTimestamp(book.sha1, book.currentPageIndex, 0, newChar, now)
                                }
                                book.copy(totalCharacters = safeTotal, currentProgressChar = newChar, lastReadTime = now)
                            }
                            BookReadingStatus.ReadingCategory.FINISHED -> {
                                val safeTotal = maxOf(book.totalCharacters, 1000)
                                spEditor
                                    .putInt("book_page_${book.sha1}", book.currentPageIndex)
                                    .putInt("book_char_offset_${book.sha1}", safeTotal)
                                    .putLong("book_last_timestamp_${book.sha1}", now)
                                runCatching {
                                    safeMgr?.saveProgressWithTimestamp(book.sha1, book.currentPageIndex, 0, safeTotal, now)
                                }
                                book.copy(totalCharacters = safeTotal, currentProgressChar = safeTotal, lastReadTime = now)
                            }
                        }
                        updated.add(next)
                    }
                    spEditor.apply()
                    if (updated.isNotEmpty()) {
                        updated.chunked(200).forEach { dao.updateBooks(it) }
                    }
                }
                adapter.exitSelectionMode()
                val msgRes = when (target) {
                    BookReadingStatus.ReadingCategory.UNREAD -> R.string.status_set_unread_toast
                    BookReadingStatus.ReadingCategory.READING -> R.string.status_set_reading_toast
                    BookReadingStatus.ReadingCategory.FINISHED -> R.string.status_set_finished_toast
                }
                CustomToast.show(context, context.getString(msgRes))
            }
        }

        GlassDialogHelper.showDialog(
            context = context,
            title = context.getString(R.string.batch_status_dialog_title, selectedBooks.size),
            iconRes = R.drawable.ic_nav_read,
            iconTint = GlassDialogHelper.GOLD,
            contentView = container,
            wrapContentInCard = true,
            positiveText = context.getString(R.string.shelf_save_action),
            onPositive = {
                val checkedView = rbGroup.findViewById<android.widget.RadioButton>(rbGroup.checkedRadioButtonId)
                val target = checkedView?.tag as? BookReadingStatus.ReadingCategory
                    ?: BookReadingStatus.ReadingCategory.READING
                if (target == BookReadingStatus.ReadingCategory.UNREAD &&
                    selectedBooks.any { BookReadingStatus.hasStartedReading(it) }
                ) {
                    GlassDialogHelper.showDialog(
                        context = context,
                        title = context.getString(R.string.status_reset_title),
                        message = context.getString(R.string.batch_status_reset_warning, selectedBooks.size),
                        iconRes = R.drawable.ic_action_delete,
                        iconTint = GlassDialogHelper.WARNING,
                        positiveText = context.getString(R.string.status_reset_confirm),
                        positiveDestructive = true,
                        onPositive = { applyStatus(BookReadingStatus.ReadingCategory.UNREAD) },
                        negativeText = context.getString(R.string.cancel)
                    )
                } else {
                    applyStatus(target)
                }
            },
            negativeText = context.getString(R.string.cancel)
        )
    }
}
