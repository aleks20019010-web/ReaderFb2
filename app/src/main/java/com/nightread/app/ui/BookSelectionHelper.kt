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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.BookDeletionManager
import com.nightread.app.data.BookEntity
import com.nightread.app.util.StoragePermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
            btnSelectAll.visibility = View.VISIBLE
            btnDeleteSelected.visibility = View.VISIBLE
            btnDeleteSelected.isEnabled = count > 0
            btnDeleteSelected.alpha = if (count > 0) 1.0f else 0.4f
        } else {
            btnLeft.setImageResource(normalLeftIconRes)
            btnLeft.setOnClickListener { onNormalLeftClick() }
            tvTitle.text = normalTitle

            btnEnterSelection.visibility = if (adapter.itemCount > 0) View.VISIBLE else View.GONE
            btnSelectAll.visibility = View.GONE
            btnDeleteSelected.visibility = View.GONE
        }
    }

    private fun showBatchDeleteDialog(selectedBooks: List<BookEntity>) {
        val density = context.resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (8 * density).toInt()
        val textPrimary = ContextCompat.getColor(context, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(context, R.color.text_secondary)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, 0)
        }

        val tvMessage = TextView(context).apply {
            text = "Книги будут удалены из библиотеки вместе с прогрессом чтения и обложками."
            setTextColor(textSecondary)
            textSize = 14f
        }
        container.addView(tvMessage)

        val cbDeleteDevice = CheckBox(context).apply {
            text = "Также удалить файлы с устройства"
            isChecked = false
            setTextColor(textPrimary)
            setPadding(0, (12 * density).toInt(), 0, 0)
        }
        container.addView(cbDeleteDevice)

        val tvPermissionHint = TextView(context).apply {
            text = "Нет полного доступа ко всем файлам: для общих папок может потребоваться разрешение в настройках."
            setTextColor(Color.parseColor("#FFF59E0B"))
            textSize = 12f
            visibility = View.GONE
            setPadding(0, (6 * density).toInt(), 0, 0)
        }
        container.addView(tvPermissionHint)

        val hasPermission = StoragePermissionHelper.hasStoragePermission(context)
        cbDeleteDevice.setOnCheckedChangeListener { _, isChecked ->
            tvPermissionHint.visibility = if (isChecked && !hasPermission) View.VISIBLE else View.GONE
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Удалить выбранные книги (${selectedBooks.size})?")
            .setView(container)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Удалить") { _, _ ->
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
            }
            .create()

        dialog.applyStarryBackground()
        dialog.show()
    }
}
