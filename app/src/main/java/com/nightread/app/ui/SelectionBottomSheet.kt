package com.nightread.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.nightread.app.R
import com.nightread.app.data.DictionaryDirection
import com.nightread.app.data.DictionaryDownloader
import com.nightread.app.data.DictionaryLookupResult
import com.nightread.app.data.NoteColorHelper
import com.nightread.app.data.SettingsManager
import kotlinx.coroutines.launch
import java.net.URLEncoder

class SelectionBottomSheet : BottomSheetDialogFragment() {

    private var selectedTextArg: String = ""
    private var latestResult: DictionaryLookupResult? = null

    companion object {
        private const val ARG_SELECTED_TEXT = "arg_selected_text"

        fun newInstance(text: String): SelectionBottomSheet {
            return SelectionBottomSheet().apply {
                arguments = Bundle().apply {
                    putString(ARG_SELECTED_TEXT, text)
                }
                selectedTextArg = text
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.bottom_sheet_selection_simple, container, false)
        val selectedText = arguments?.getString(ARG_SELECTED_TEXT) ?: selectedTextArg

        val theme = SettingsManager.getReadingTheme(requireContext())
        val (bgHex, textHex, secondaryHex, cardHex, accentHex) = when (theme) {
            "light", "beige" -> listOf("#FFFBF0", "#1A1A1A", "#5A5A5A", "#F2ECE0", "#C62828")
            "sepia", "sepia_contrast" -> listOf("#F4ECD8", "#4E342E", "#795548", "#EAE0C8", "#B71C1C")
            "dark", "contrast" -> listOf("#EC141B2D", "#F1F5F9", "#94A3B8", "#BF192236", "#E5C07B")
            "amoled" -> listOf("#F2000000", "#FFFFFF", "#94A3B8", "#CC10141E", "#E5C07B")
            else -> listOf("#EC141B2D", "#F1F5F9", "#94A3B8", "#BF192236", "#E5C07B")
        }

        val bgColor = Color.parseColor(bgHex)
        val textColor = Color.parseColor(textHex)
        val secondaryColor = Color.parseColor(secondaryHex)
        val cardColor = Color.parseColor(cardHex)
        val accentColor = Color.parseColor(accentHex)
        val isDarkUi = theme != "light" && theme != "beige" && theme != "sepia" && theme != "sepia_contrast"
        val btnTextColor = if (isDarkUi) Color.parseColor("#12141A") else Color.WHITE

        val density = resources.displayMetrics.density
        if (theme == "dark" || theme == "contrast" || (theme != "light" && theme != "beige" && theme != "sepia" && theme != "sepia_contrast" && theme != "amoled")) {
            view.background = androidx.core.content.ContextCompat.getDrawable(requireContext(), R.drawable.bg_dark_purple_bottom_sheet)
        } else {
            val topRadius = 22f * density
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f)
                setColor(bgColor)
                if (theme == "amoled") {
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#59B0BEC5"))
                }
            }
        }

        val cardTranslation = view.findViewById<LinearLayout>(R.id.cardInstantTranslation)
        cardTranslation.background = GradientDrawable().apply {
            setColor(cardColor)
            cornerRadius = 14f * density
            val strokeColor = if (isDarkUi) {
                Color.parseColor("#59B0BEC5")
            } else {
                Color.argb(40, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
            }
            setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
        }

        val tvSelected = view.findViewById<TextView>(R.id.tvSelectedText)
        val tvDictBadge = view.findViewById<TextView>(R.id.tvDictBadge)
        val tvLemmaBadge = view.findViewById<TextView>(R.id.tvLemmaBadge)
        val tvInstantTranslation = view.findViewById<TextView>(R.id.tvInstantTranslation)
        val tvWordBreakdown = view.findViewById<TextView>(R.id.tvWordBreakdown)
        val btnDownloadDict = view.findViewById<Button>(R.id.btnDownloadDict)
        val tvNoteColorLabel = view.findViewById<TextView>(R.id.tvNoteColorLabel)
        val containerNoteColors = view.findViewById<LinearLayout>(R.id.containerNoteColors)

        val btnSaveNote = view.findViewById<Button>(R.id.btnSaveNote)
        val btnCopy = view.findViewById<Button>(R.id.btnCopy)
        val btnDict = view.findViewById<Button>(R.id.btnDictionary)
        val btnTranslate = view.findViewById<Button>(R.id.btnTranslate)

        var selectedNoteColor = NoteColorHelper.DEFAULT_COLOR
        tvNoteColorLabel?.setTextColor(secondaryColor)
        containerNoteColors?.let { host ->
            host.removeAllViews()
            host.addView(
                NoteColorHelper.buildColorPickerRow(
                    context = requireContext(),
                    initialColor = selectedNoteColor,
                    swatchSizeDp = 24
                ) { chosen ->
                    selectedNoteColor = chosen
                }
            )
        }

        tvSelected.text = selectedText
        tvSelected.setTextColor(textColor)
        tvDictBadge.setTextColor(accentColor)
        tvLemmaBadge.setTextColor(secondaryColor)
        tvInstantTranslation.setTextColor(textColor)
        tvWordBreakdown.setTextColor(secondaryColor)
        btnDownloadDict.setTextColor(accentColor)

        val accentTint = ColorStateList.valueOf(accentColor)
        btnSaveNote.backgroundTintList = accentTint
        btnSaveNote.setTextColor(btnTextColor)
        btnCopy.backgroundTintList = ColorStateList.valueOf(cardColor)
        btnCopy.setTextColor(textColor)
        btnDict.backgroundTintList = ColorStateList.valueOf(cardColor)
        btnDict.setTextColor(textColor)
        btnTranslate.setTextColor(accentColor)

        val initialDir = DictionaryDownloader.detectDirection(selectedText)
        tvDictBadge.text = "ОФЛАЙН-СЛОВАРЬ • ${DictionaryDownloader.directionLabel(initialDir)}"

        fun renderResult(result: DictionaryLookupResult) {
            latestResult = result
            tvDictBadge.text = "ОФЛАЙН-СЛОВАРЬ • ${DictionaryDownloader.directionLabel(result.direction)}"
            if (!result.translation.isNullOrBlank()) {
                cardTranslation.visibility = View.VISIBLE
                tvInstantTranslation.text = result.translation
                if (!result.matchedLemma.isNullOrBlank() &&
                    !result.matchedLemma.equals(result.normalizedQuery, ignoreCase = true)
                ) {
                    tvLemmaBadge.text = "• форма: ${result.matchedLemma}"
                    tvLemmaBadge.visibility = View.VISIBLE
                } else {
                    tvLemmaBadge.visibility = View.GONE
                }

                if (result.isPhrase && result.wordBreakdown.isNotEmpty()) {
                    val lines = result.wordBreakdown
                        .filter { !it.translation.isNullOrBlank() }
                        .distinctBy { it.token }
                        .take(8)
                        .joinToString("\n") { entry ->
                            val lemmaHint = if (!entry.lemma.isNullOrBlank() && entry.lemma != entry.token) {
                                " (${entry.lemma})"
                            } else {
                                ""
                            }
                            "• ${entry.token}$lemmaHint — ${entry.translation}"
                        }
                    if (lines.isNotBlank()) {
                        tvWordBreakdown.text = lines
                        tvWordBreakdown.visibility = View.VISIBLE
                    } else {
                        tvWordBreakdown.visibility = View.GONE
                    }
                } else {
                    tvWordBreakdown.visibility = View.GONE
                }
                btnDownloadDict.visibility = View.GONE
            } else {
                cardTranslation.visibility = View.GONE
                tvLemmaBadge.visibility = View.GONE
                tvWordBreakdown.visibility = View.GONE
                btnDownloadDict.visibility = View.GONE
            }
        }

        // Instant offline lookup as soon as popup opens
        viewLifecycleOwner.lifecycleScope.launch {
            val ctx = context ?: return@launch
            val result = DictionaryDownloader.lookupOffline(ctx, selectedText)
            if (!isAdded) return@launch
            renderResult(result)
        }

        btnDownloadDict.setOnClickListener {
            val ctx = context ?: return@setOnClickListener
            btnDownloadDict.isEnabled = false
            btnDownloadDict.text = "Обновление словаря..."
            viewLifecycleOwner.lifecycleScope.launch {
                val ok = DictionaryDownloader.downloadDictionary(ctx) { _, status ->
                    if (isAdded) {
                        btnDownloadDict.text = status
                    }
                }
                if (!isAdded) return@launch
                btnDownloadDict.isEnabled = true
                if (ok) {
                    val refreshed = DictionaryDownloader.lookupOffline(ctx, selectedText)
                    renderResult(refreshed)
                    CustomToast.show(ctx, getString(R.string.settings_dict_success))
                } else {
                    btnDownloadDict.text = "Повторить загрузку словаря"
                    CustomToast.show(ctx, getString(R.string.settings_dict_error))
                }
            }
        }

        btnSaveNote.setOnClickListener {
            val noteText = latestResult?.translation?.takeIf { it.isNotBlank() }
                ?: selectedText
            val act = activity as? BookReaderActivity
            act?.saveNoteForBook(selectedText, noteText, selectedNoteColor)
            dismiss()
        }

        btnCopy.setOnClickListener {
            val ctx = requireContext()
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Copied Text", selectedText))
            CustomToast.show(ctx, "Текст скопирован")
            dismiss()
        }

        btnTranslate.setOnClickListener {
            val ctx = requireContext()
            try {
                val intent = Intent(Intent.ACTION_PROCESS_TEXT).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_PROCESS_TEXT, selectedText)
                    putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
                }
                ctx.startActivity(intent)
            } catch (_: Exception) {
                try {
                    val encoded = URLEncoder.encode(selectedText, "UTF-8")
                    val isRu = DictionaryDownloader.detectDirection(selectedText) == DictionaryDirection.RU_EN
                    val translateUrl = if (isRu) {
                        "https://translate.google.com/?sl=ru&tl=en&text=$encoded"
                    } else {
                        "https://translate.google.com/?sl=auto&tl=ru&text=$encoded"
                    }
                    val browserIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse(translateUrl)
                    )
                    ctx.startActivity(browserIntent)
                } catch (_: Exception) {
                    CustomToast.show(ctx, "Не удалось открыть переводчик")
                }
            }
            dismiss()
        }

        btnDict.setOnClickListener {
            val act = activity as? BookReaderActivity
            act?.fetchAndShowFreeDictionary(selectedText)
            dismiss()
        }

        return view
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setWindowAnimations(R.style.NightReadBottomSheetAnimation)
    }
}
