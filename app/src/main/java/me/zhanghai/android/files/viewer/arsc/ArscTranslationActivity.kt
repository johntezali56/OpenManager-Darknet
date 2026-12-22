/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.arsc

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Environment
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.Path
import java8.nio.file.Paths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.filejob.FileJobService
import me.zhanghai.android.files.filelist.ApkSignerHelper
import me.zhanghai.android.files.provider.archive.ArchiveWriteBack
import me.zhanghai.android.files.provider.archive.archiveFile
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.ThemedFastScroller
import me.zhanghai.android.files.ui.applyEdgeToEdgeInsets
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.ui.tintNavigationIconLikeActions
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.viewer.arsc.ArscTranslationDictionary.DictionaryMode
import me.zhanghai.android.files.viewer.arsc.ArscTranslationEngine.ArscLocaleConfig
import me.zhanghai.android.files.viewer.arsc.ArscTranslationEngine.ArscTranslationEntry
import me.zhanghai.android.files.viewer.arsc.ArscTranslationEngine.ArscTranslationSession
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/**
 * Full-featured MT Manager-style ARSC Translation Mode:
 *  - Side-by-side reference & target language editing (`OK` / `OK, Next`)
 *  - Language switcher & new language configuration creator (`res/values-xx`)
 *  - Filter pills (All / Untranslated / Modified) + Search + Technical string filter
 *  - Placeholder mismatch protection (`%s`, `%1$d`, `{0}`, HTML tags)
 *  - Auto-translate batch runner (Google GTX / MyMemory / Custom LibreTranslate)
 *  - MT-compatible Translation Dictionary generator & applier (`.txt` / `.json`)
 *  - Direct APK write-back (`ArchiveWriteBack`) with automatic APK signature prompt
 */
class ArscTranslationActivity : AppActivity() {

    private lateinit var palette: OpenManagerPalette
    private lateinit var path: Path

    private lateinit var toolbar: Toolbar
    private var saveMenuItem: MenuItem? = null
    private var filterTechMenuItem: MenuItem? = null

    private lateinit var btnTargetLang: TextView
    private lateinit var btnRefLang: TextView
    private lateinit var etSearch: EditText
    private lateinit var btnClearSearch: ImageButton
    private lateinit var chipAll: TextView
    private lateinit var chipUntranslated: TextView
    private lateinit var chipModified: TextView
    private lateinit var tvProgress: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvEmpty: TextView
    private lateinit var recyclerView: RecyclerView

    private var session: ArscTranslationSession? = null
    private var activePackageId: Int = 0x7f
    private var targetQualifiers: String = ""
    private var referenceQualifiers: String = ""
    private var allEntries: List<ArscTranslationEntry> = emptyList()
    private var shownIndices: List<Int> = emptyList()

    private var filterMode = FILTER_ALL
    private var filterTechnicalStrings = false
    private var isSaving = false

    private var pendingDictOverwrite = false
    private var pendingExportContent: String = ""

    private val openDictionaryLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                }.getOrNull()
            }
            if (!isUiAlive) return@launch
            if (raw == null) {
                toast(getString(R.string.om_arsc_trans_dict_load_failed))
                return@launch
            }
            applyParsedDictionary(raw, pendingDictOverwrite)
        }
    }

    private val createDictionaryLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null || pendingExportContent.isEmpty()) return@registerForActivityResult
        val text = pendingExportContent
        pendingExportContent = ""
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }.isSuccess
            }
            if (!isUiAlive) return@launch
            if (ok) {
                toast(getString(R.string.om_arsc_trans_dict_saved_saf))
            } else {
                toast(getString(R.string.om_arsc_trans_dict_save_failed, "I/O"))
            }
        }
    }

    private val unsavedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = handleBack()
    }

    private val isModified: Boolean
        get() = allEntries.any { it.isEdited }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = OpenManagerPalette.from(this)
        path = intent.extraPath ?: run {
            finish()
            return
        }
        onBackPressedDispatcher.addCallback(this, unsavedCallback)

        buildUi()
        loadInitialArsc()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        toolbar = Toolbar(this).apply {
            setBackgroundColor(palette.toolbarBg)
            setTitleTextColor(palette.textPrimary)
            setSubtitleTextColor(palette.textSecondary)
            setNavigationIcon(R.drawable.arrow_back_icon_white_24dp)
            title = if (path.isArchivePath) {
                runCatching { path.archiveFile.fileName.toString() }.getOrDefault(path.fileName.toString())
            } else {
                path.fileName.toString()
            }
            subtitle = getString(R.string.om_arsc_trans_mode)
            minimumHeight = dp(56)
            tintNavigationIconLikeActions()
            setNavigationOnClickListener { handleBack() }
        }
        buildMenu()

        // Top controls container
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.cardBg)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        // Row 1: Language pair selector pills
        val langRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        btnRefLang = makePillButton(getString(R.string.om_arsc_trans_ref_pill, "default"), selected = false) {
            showReferenceLocalePicker()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val arrowTv = TextView(this).apply {
            text = "  →  "
            textSize = 14f
            setTextColor(palette.textSecondary)
        }
        btnTargetLang = makePillButton(getString(R.string.om_arsc_trans_target_pill, "default"), selected = true) {
            showTargetLocalePicker()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        langRow.addView(btnRefLang)
        langRow.addView(arrowTv)
        langRow.addView(btnTargetLang)
        controls.addView(langRow)

        // Row 2: Search pill
        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(palette.screenBg)
                cornerRadius = dp(10).toFloat()
                setStroke(1, palette.dividerLineColor)
            }
            setPadding(dp(10), dp(2), dp(4), dp(2))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        etSearch = EditText(this).apply {
            hint = getString(R.string.om_translation_search_hint)
            setSingleLine(true)
            background = null
            textSize = 14f
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            setPadding(dp(2), dp(8), dp(4), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    btnClearSearch.isVisible = !s.isNullOrEmpty()
                    refreshFilter()
                }
            })
        }
        btnClearSearch = ImageButton(this).apply {
            setImageResource(R.drawable.close_icon_white_24dp)
            setColorFilter(palette.iconTint)
            background = null
            contentDescription = getString(R.string.close)
            isVisible = false
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener { etSearch.setText("") }
        }
        searchBox.addView(etSearch)
        searchBox.addView(btnClearSearch)
        controls.addView(searchBox)

        // Row 3: Filter pills + progress counter
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipAll = makePillButton(getString(R.string.om_arsc_trans_filter_all), selected = true) {
            filterMode = FILTER_ALL
            updateFilterChips()
            refreshFilter()
        }
        chipUntranslated = makePillButton(getString(R.string.om_arsc_trans_filter_untranslated), selected = false) {
            filterMode = FILTER_UNTRANSLATED
            updateFilterChips()
            refreshFilter()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        }
        chipModified = makePillButton(getString(R.string.om_arsc_trans_filter_modified), selected = false) {
            filterMode = FILTER_MODIFIED
            updateFilterChips()
            refreshFilter()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        }
        tvProgress = TextView(this).apply {
            textSize = 12f
            setTextColor(palette.textSecondary)
            setPadding(dp(10), 0, dp(4), 0)
        }
        filterRow.addView(chipAll)
        filterRow.addView(chipUntranslated)
        filterRow.addView(chipModified)
        filterRow.addView(tvProgress)
        filterScroll.addView(filterRow)
        controls.addView(filterScroll)

        val divider = View(this).apply {
            setBackgroundColor(palette.dividerLineColor)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        }

        val listContainer = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ArscTranslationActivity)
            adapter = EntryAdapter()
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(24))
        }
        progressBar = ProgressBar(this).apply {
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            isVisible = true
        }
        tvEmpty = TextView(this).apply {
            text = getString(R.string.arsc_empty_list)
            textSize = 14f
            setTextColor(palette.textSecondary)
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            isVisible = false
        }
        listContainer.addView(recyclerView)
        ThemedFastScroller.create(recyclerView)
        listContainer.addView(progressBar)
        listContainer.addView(tvEmpty)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.screenBg)
            addView(toolbar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(controls)
            addView(divider)
            addView(listContainer)
        }
        setContentView(root)
        toolbar.applyEdgeToEdgeInsets(applyTop = true, applyHorizontal = true)
        recyclerView.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        updateFilterChips()
    }

    private fun makePillButton(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            stylePill(this, selected)
            setOnClickListener { onClick() }
        }

    private fun stylePill(tv: TextView, selected: Boolean) {
        tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        tv.setTextColor(if (selected) palette.onAccentColor else palette.textPrimary)
        tv.background = GradientDrawable().apply {
            setColor(if (selected) palette.accentColor else palette.screenBg)
            cornerRadius = dp(8).toFloat()
            if (!selected) setStroke(1, palette.dividerLineColor)
        }
    }

    private fun updateFilterChips() {
        stylePill(chipAll, filterMode == FILTER_ALL)
        stylePill(chipUntranslated, filterMode == FILTER_UNTRANSLATED)
        stylePill(chipModified, filterMode == FILTER_MODIFIED)
    }

    private fun buildMenu() {
        val menu = toolbar.menu
        saveMenuItem = menu.add(Menu.NONE, MENU_SAVE, 1, R.string.save).apply {
            setIcon(R.drawable.save_icon_control_normal_24dp)
            icon?.setTint(palette.iconTint)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            isEnabled = false
        }
        menu.add(Menu.NONE, MENU_TARGET_LOCALE, 2, R.string.om_arsc_trans_switch_add_lang)
        menu.add(Menu.NONE, MENU_REF_LOCALE, 3, R.string.om_arsc_trans_switch_ref_lang)
        menu.add(Menu.NONE, MENU_AUTO_TRANSLATE, 4, R.string.om_arsc_trans_auto_translate)
        menu.add(Menu.NONE, MENU_APPLY_DICT, 5, R.string.om_arsc_trans_apply_dict)
        menu.add(Menu.NONE, MENU_GENERATE_DICT, 6, R.string.om_arsc_trans_generate_dict)
        filterTechMenuItem = menu.add(Menu.NONE, MENU_FILTER_TECH, 7, R.string.om_arsc_trans_filter_technical).apply {
            isCheckable = true
            isChecked = false
        }
        menu.add(Menu.NONE, MENU_DISCARD_EDITS, 8, R.string.om_arsc_trans_undo_all)
        toolbar.overflowIcon?.setTint(palette.iconTint)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_SAVE -> saveChanges()
                MENU_TARGET_LOCALE -> showTargetLocalePicker()
                MENU_REF_LOCALE -> showReferenceLocalePicker()
                MENU_AUTO_TRANSLATE -> showAutoTranslateDialog()
                MENU_APPLY_DICT -> showApplyDictionaryDialog()
                MENU_GENERATE_DICT -> showGenerateDictionaryDialog()
                MENU_FILTER_TECH -> {
                    filterTechnicalStrings = !filterTechnicalStrings
                    item.isChecked = filterTechnicalStrings
                    refreshFilter()
                }
                MENU_DISCARD_EDITS -> confirmUndoAllEdits()
            }
            true
        }
    }

    private fun loadInitialArsc() {
        progressBar.isVisible = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = path.newInputStream().use { input ->
                        val bos = ByteArrayOutputStream()
                        input.copyTo(bos)
                        bos.toByteArray()
                    }
                    ArscTranslationEngine.loadSession(bytes)
                }
            }
            if (!isUiAlive) return@launch
            progressBar.isVisible = false
            result.onSuccess { loaded ->
                session = loaded
                if (loaded.locales.isEmpty()) {
                    toast(getString(R.string.om_arsc_trans_no_strings))
                    tvEmpty.isVisible = true
                    return@onSuccess
                }
                val initialTargetQual = intent.getStringExtra(EXTRA_INITIAL_TARGET)
                val initialRefQual = intent.getStringExtra(EXTRA_INITIAL_REF)
                val firstPkg = loaded.locales.first()
                activePackageId = firstPkg.packageId

                val pkgLocales = loaded.locales.filter { it.packageId == activePackageId }
                val defaultLoc = pkgLocales.firstOrNull { it.isDefault } ?: pkgLocales.first()
                referenceQualifiers = initialRefQual?.takeIf { q -> pkgLocales.any { it.qualifiers == q } }
                    ?: defaultLoc.qualifiers

                val sysQual = systemPreferredQualifier(pkgLocales)
                targetQualifiers = initialTargetQual ?: sysQual ?: defaultLoc.qualifiers
                switchLocalePair(activePackageId, targetQualifiers, referenceQualifiers)
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@ArscTranslationActivity)
                    .setTitle(R.string.om_arsc_trans_mode)
                    .setMessage(getString(R.string.om_arsc_read_error_format, err.message ?: err.toString()))
                    .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
                    .setOnCancelListener { finish() }
                    .show()
            }
        }
    }

    private fun systemPreferredQualifier(pkgLocales: List<ArscLocaleConfig>): String? {
        val sys = Locale.getDefault()
        val lang = sys.language
        val country = sys.country
        val candidates = buildList {
            if (country.isNotEmpty()) add("-$lang-r$country")
            add("-$lang")
            if (lang == "id") add("-in")
            if (lang == "he") add("-iw")
        }
        for (c in candidates) {
            val match = pkgLocales.firstOrNull { it.qualifiers.equals(c, ignoreCase = true) }
            if (match != null && !match.isDefault) return match.qualifiers
        }
        return pkgLocales.firstOrNull { !it.isDefault }?.qualifiers
    }

    private fun switchLocalePair(packageId: Int, targetQual: String, refQual: String) {
        val s = session ?: return
        activePackageId = packageId
        targetQualifiers = targetQual
        referenceQualifiers = refQual
        allEntries = ArscTranslationEngine.loadEntries(s, packageId, targetQual, refQual)
        updateLanguageHeaders()
        refreshFilter()
    }

    private fun updateLanguageHeaders() {
        val s = session
        val multiPkg = (s?.locales?.map { it.packageId }?.distinct()?.size ?: 1) > 1
        val refLabel = referenceQualifiers.removePrefix("-").ifEmpty { "default" }
        val targetLabel = targetQualifiers.removePrefix("-").ifEmpty { "default" }
        val pkgPrefix = if (multiPkg) "0x${Integer.toHexString(activePackageId)} · " else ""
        btnRefLang.text = getString(R.string.om_arsc_trans_ref_pill, refLabel)
        btnTargetLang.text = getString(R.string.om_arsc_trans_target_pill, pkgPrefix + targetLabel)
    }

    private fun sameAsReference(): Boolean = targetQualifiers == referenceQualifiers

    private fun refreshFilter() {
        val query = etSearch.text.toString().trim()
        val sameRef = sameAsReference()
        shownIndices = allEntries.indices.filter { i ->
            val e = allEntries[i]
            val passFilter = when (filterMode) {
                FILTER_UNTRANSLATED -> !e.isTranslated(sameRef)
                FILTER_MODIFIED -> e.isEdited
                else -> true
            }
            if (!passFilter) return@filter false
            if (filterTechnicalStrings && ArscTranslationGuard.isLikelyNonTranslatable(e.key, e.sourceText)) {
                return@filter false
            }
            query.isEmpty() ||
                e.key.contains(query, true) ||
                e.sourceText.contains(query, true) ||
                e.translatedText.contains(query, true)
        }

        val translatedCount = allEntries.count { it.isTranslated(sameRef) }
        val editedCount = allEntries.count { it.isEdited }
        val targetShort = targetQualifiers.removePrefix("-").ifEmpty { "default" }
        toolbar.subtitle = getString(
            R.string.om_arsc_trans_subtitle_format,
            targetShort,
            translatedCount,
            allEntries.size,
            editedCount
        )
        tvProgress.text = "${shownIndices.size}/${allEntries.size}"
        tvEmpty.isVisible = shownIndices.isEmpty()
        saveMenuItem?.isEnabled = !isSaving && isModified
        saveMenuItem?.icon?.alpha = if (saveMenuItem?.isEnabled == true) 255 else 110
        recyclerView.adapter?.notifyDataSetChanged()
    }

    // -----------------------------------------------------------------------------------------
    // Locale Pickers (+ Add Language)
    // -----------------------------------------------------------------------------------------

    private fun guardUnsavedLocaleSwitch(onProceed: () -> Unit) {
        if (!isModified) {
            onProceed()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_mode)
            .setMessage(R.string.om_arsc_trans_unsaved_switch)
            .setPositiveButton(R.string.save) { _, _ ->
                saveChanges { ok ->
                    if (ok) onProceed()
                }
            }
            .setNegativeButton(R.string.om_translation_discard) { _, _ -> onProceed() }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    private fun showTargetLocalePicker() {
        val s = session ?: return
        guardUnsavedLocaleSwitch {
            val locales = s.locales
            val multiPkg = locales.map { it.packageId }.distinct().size > 1
            val labels = ArrayList<String>(locales.size + 1)
            labels.add(getString(R.string.om_arsc_trans_add_new_lang))
            for (loc in locales) {
                val prefix = if (multiPkg) "0x${Integer.toHexString(loc.packageId)} · " else ""
                val marker = if (loc.packageId == activePackageId && loc.qualifiers == targetQualifiers) " ✓" else ""
                labels.add("$prefix${loc.displayLabel} (${loc.stringCount})$marker")
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.om_arsc_trans_select_target_lang)
                .setItems(labels.toTypedArray()) { _, which ->
                    if (which == 0) {
                        showAddNewLanguageDialog()
                    } else {
                        val chosen = locales[which - 1]
                        val refForPkg = s.locales.firstOrNull { it.packageId == chosen.packageId && it.isDefault }?.qualifiers
                            ?: referenceQualifiers
                        switchLocalePair(chosen.packageId, chosen.qualifiers, refForPkg)
                    }
                }
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun showReferenceLocalePicker() {
        val s = session ?: return
        val pkgLocales = s.locales.filter { it.packageId == activePackageId }
        if (pkgLocales.isEmpty()) return
        val labels = pkgLocales.map { loc ->
            val marker = if (loc.qualifiers == referenceQualifiers) " ✓" else ""
            "${loc.displayLabel} (${loc.stringCount})$marker"
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_select_ref_lang)
            .setItems(labels) { _, which ->
                val chosen = pkgLocales[which]
                if (!isModified) {
                    switchLocalePair(activePackageId, targetQualifiers, chosen.qualifiers)
                } else {
                    guardUnsavedLocaleSwitch {
                        switchLocalePair(activePackageId, targetQualifiers, chosen.qualifiers)
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showAddNewLanguageDialog() {
        val s = session ?: return
        val existingSet = s.locales.filter { it.packageId == activePackageId }.map { it.qualifiers }.toSet()
        val choices = ArscTranslationEngine.COMMON_LOCALES.filter { (code, _) ->
            val norm = runCatching { ArscTranslationEngine.normalizeQualifier(code) }.getOrNull()
            norm != null && norm !in existingSet
        }
        val labels = ArrayList<String>(choices.size + 1)
        labels.add(getString(R.string.om_arsc_trans_custom_qualifier))
        for ((_, display) in choices) labels.add(display)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_add_new_lang)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    promptCustomQualifier()
                } else {
                    val code = choices[which - 1].first
                    activateNewOrExistingQualifier(code)
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun promptCustomQualifier() {
        val input = EditText(this).apply {
            hint = getString(R.string.om_arsc_trans_custom_qualifier_hint)
            setSingleLine(true)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_custom_qualifier)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                activateNewOrExistingQualifier(input.text.toString())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun activateNewOrExistingQualifier(raw: String) {
        val norm = runCatching { ArscTranslationEngine.normalizeQualifier(raw) }.getOrElse {
            toast(getString(R.string.om_arsc_trans_invalid_qualifier, raw))
            return
        }
        if (norm.isEmpty()) {
            toast(getString(R.string.om_arsc_trans_invalid_qualifier, raw))
            return
        }
        switchLocalePair(activePackageId, norm, referenceQualifiers)
        toast(getString(R.string.om_arsc_trans_lang_added, ArscTranslationEngine.formatLocaleLabel(norm)))
    }

    // -----------------------------------------------------------------------------------------
    // Item Edit Dialog (MT Style)
    // -----------------------------------------------------------------------------------------

    private fun showEditEntryDialog(entryIndex: Int) {
        val entry = allEntries[entryIndex]
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }

        val idHeader = TextView(this).apply {
            text = "0x${Integer.toHexString(entry.resourceId)}"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.textSecondary)
        }
        content.addView(idHeader)

        val sourceCard = TextView(this).apply {
            text = entry.sourceText
            textSize = 14f
            setTextColor(palette.textPrimary)
            setTextIsSelectable(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(8).toFloat()
                setStroke(1, palette.dividerLineColor)
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        content.addView(sourceCard)

        val input = EditText(this).apply {
            setText(entry.translatedText)
            hint = getString(R.string.om_arsc_trans_input_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 8
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            setSelection(text.length)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }

        val helperRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        helperRow.addView(makePillButton(getString(R.string.copy), selected = false) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(entry.key, entry.sourceText))
            toast(getString(R.string.docx_text_copied))
        })
        helperRow.addView(makePillButton(getString(R.string.om_arsc_trans_use_source), selected = false) {
            input.setText(entry.sourceText)
            input.setSelection(input.text.length)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        })
        helperRow.addView(makePillButton(getString(R.string.om_editor_action_translate), selected = false) {
            val process = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
                .putExtra(Intent.EXTRA_PROCESS_TEXT, entry.sourceText)
                .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            runCatching {
                startActivity(Intent.createChooser(process, getString(R.string.om_editor_action_translate)))
            }.onFailure {
                toast(getString(R.string.om_editor_action_no_app))
            }
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        })
        content.addView(helperRow)
        content.addView(input)

        val warnView = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFFFFA000.toInt())
            setPadding(0, dp(4), 0, 0)
            isVisible = false
        }
        fun updateWarning() {
            val mismatch = ArscTranslationGuard.hasPlaceholderMismatch(entry.sourceText, input.text.toString())
            warnView.isVisible = mismatch
            if (mismatch) {
                val expected = ArscTranslationGuard.extractPlaceholders(entry.sourceText).joinToString(" ")
                warnView.text = getString(R.string.om_arsc_trans_placeholder_warning_format, expected)
            }
        }
        updateWarning()
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = updateWarning()
        })
        content.addView(warnView)

        fun applyEdit() {
            val newVal = input.text.toString()
            if (newVal != entry.translatedText) {
                entry.translatedText = newVal
                entry.isEdited = (newVal != entry.initialTargetText || (!entry.existsInTarget && newVal.isNotEmpty()))
                refreshFilter()
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(entry.key)
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton(android.R.string.ok) { _, _ -> applyEdit() }
            .setNeutralButton(R.string.om_translation_ok_next) { _, _ ->
                applyEdit()
                val sameRef = sameAsReference()
                val shownPos = shownIndices.indexOf(entryIndex)
                val nextIdx = shownIndices.firstOrNull { idx ->
                    idx > entryIndex && !allEntries[idx].isTranslated(sameRef)
                } ?: shownIndices.getOrNull(shownPos + 1)
                if (nextIdx != null) {
                    val rvPos = shownIndices.indexOf(nextIdx).coerceAtLeast(0)
                    (recyclerView.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(rvPos, dp(48))
                    showEditEntryDialog(nextIdx)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.show()
        input.requestFocus()
    }

    // -----------------------------------------------------------------------------------------
    // Auto-Translate Batch Runner
    // -----------------------------------------------------------------------------------------

    private fun showAutoTranslateDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }

        val engineGroup = RadioGroup(this)
        val rbGoogle = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.om_arsc_trans_engine_google)
            setTextColor(palette.textPrimary)
            isChecked = true
        }
        val rbMyMemory = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.om_arsc_trans_engine_mymemory)
            setTextColor(palette.textPrimary)
        }
        val rbLibre = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.om_arsc_trans_engine_libre)
            setTextColor(palette.textPrimary)
        }
        engineGroup.addView(rbGoogle)
        engineGroup.addView(rbMyMemory)
        engineGroup.addView(rbLibre)
        content.addView(engineGroup)

        val defaultSrc = ArscOnlineTranslator.qualifierToTranslateLang(referenceQualifiers)
        val defaultDst = ArscOnlineTranslator.qualifierToTranslateLang(targetQualifiers).let {
            if (it == "auto") {
                val appLang = Locale.getDefault().language
                if (appLang.length == 2) appLang else "es"
            } else it
        }

        val etSrc = EditText(this).apply {
            setText(defaultSrc)
            hint = getString(R.string.om_arsc_trans_source_lang_hint)
            setSingleLine(true)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
        }
        val etDst = EditText(this).apply {
            setText(defaultDst)
            hint = getString(R.string.om_arsc_trans_target_lang_hint)
            setSingleLine(true)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
        }
        val langPickBtn = makePillButton(getString(R.string.om_arsc_trans_pick_lang_code), selected = false) {
            val names = ArscOnlineTranslator.COMMON_TARGET_LANGS.map { it.second }.toTypedArray()
            MaterialAlertDialogBuilder(this)
                .setItems(names) { _, idx ->
                    etDst.setText(ArscOnlineTranslator.COMMON_TARGET_LANGS[idx].first)
                }
                .show()
        }
        val etEndpoint = EditText(this).apply {
            hint = "https://libretranslate.com/translate"
            setSingleLine(true)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            isVisible = false
        }
        val etApiKey = EditText(this).apply {
            hint = getString(R.string.om_arsc_trans_api_key_hint)
            setSingleLine(true)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            isVisible = false
        }
        engineGroup.setOnCheckedChangeListener { _, checkedId ->
            val libre = checkedId == rbLibre.id
            etEndpoint.isVisible = libre
            etApiKey.isVisible = libre
        }

        val cbAllVisible = CheckBox(this).apply {
            text = getString(R.string.om_arsc_trans_include_already_translated)
            setTextColor(palette.textPrimary)
            isChecked = false
        }
        val cbSkipTech = CheckBox(this).apply {
            text = getString(R.string.om_arsc_trans_skip_technical)
            setTextColor(palette.textPrimary)
            isChecked = true
        }

        content.addView(etSrc)
        content.addView(etDst)
        content.addView(langPickBtn)
        content.addView(etEndpoint)
        content.addView(etApiKey)
        content.addView(cbAllVisible)
        content.addView(cbSkipTech)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_auto_translate)
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton(R.string.om_arsc_trans_start_translate) { _, _ ->
                val engine = when (engineGroup.checkedRadioButtonId) {
                    rbMyMemory.id -> ArscOnlineTranslator.Engine.MYMEMORY
                    rbLibre.id -> ArscOnlineTranslator.Engine.LIBRE_TRANSLATE
                    else -> ArscOnlineTranslator.Engine.GOOGLE_GTX
                }
                val cfg = ArscOnlineTranslator.Config(
                    engine = engine,
                    sourceLang = etSrc.text.toString().trim().ifEmpty { "auto" },
                    targetLang = etDst.text.toString().trim().ifEmpty { defaultDst },
                    customEndpoint = etEndpoint.text.toString().trim(),
                    apiKey = etApiKey.text.toString().trim()
                )
                runAutoTranslate(cfg, includeTranslated = cbAllVisible.isChecked, skipTechnical = cbSkipTech.isChecked)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runAutoTranslate(
        config: ArscOnlineTranslator.Config,
        includeTranslated: Boolean,
        skipTechnical: Boolean
    ) {
        val sameRef = sameAsReference()
        val candidateIndices = shownIndices.filter { i ->
            val e = allEntries[i]
            (includeTranslated || !e.isTranslated(sameRef)) &&
                (!skipTechnical || !ArscTranslationGuard.isLikelyNonTranslatable(e.key, e.sourceText))
        }
        if (candidateIndices.isEmpty()) {
            toast(getString(R.string.om_arsc_trans_nothing_to_translate))
            return
        }

        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = candidateIndices.size
            progress = 0
        }
        val statusTv = TextView(this).apply {
            text = getString(R.string.om_arsc_trans_progress_running, 0, candidateIndices.size)
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dp(8))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(12))
            addView(statusTv)
            addView(pb)
        }
        var translateJob: Job? = null
        val progressDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_auto_translate)
            .setView(box)
            .setNegativeButton(android.R.string.cancel) { _, _ -> translateJob?.cancel() }
            .setCancelable(false)
            .show()

        translateJob = lifecycleScope.launch {
            var translatedOk = 0
            var failed = 0
            try {
                val texts = candidateIndices.map { allEntries[it].sourceText }
                val outputs = withContext(Dispatchers.IO) {
                    ArscOnlineTranslator.translateBatch(texts, config) { done, total ->
                        runOnUiThread {
                            if (isUiAlive) {
                                pb.progress = done
                                statusTv.text = getString(R.string.om_arsc_trans_progress_running, done, total)
                            }
                        }
                    }
                }
                for (k in candidateIndices.indices) {
                    val out = outputs[k]
                    val e = allEntries[candidateIndices[k]]
                    if (!out.isNullOrEmpty() && out != e.translatedText) {
                        e.translatedText = out
                        e.isEdited = (out != e.initialTargetText || !e.existsInTarget)
                        translatedOk++
                    } else if (out == null) {
                        failed++
                    }
                }
            } catch (_: CancellationException) {
                // Keep whatever partial batch might have applied before cancel.
            } finally {
                if (isUiAlive) {
                    runCatching { progressDialog.dismiss() }
                    refreshFilter()
                    toast(getString(R.string.om_arsc_trans_auto_done_format, translatedOk, failed))
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Translation Dictionary: Generate & Apply (.txt / .mtd / .json)
    // -----------------------------------------------------------------------------------------

    private fun defaultDictionariesDir(): File {
        val extPublic = runCatching {
            val dir = File(Environment.getExternalStorageDirectory(), "OpenManager/dictionaries")
            if (dir.exists() || dir.mkdirs()) dir else null
        }.getOrNull()
        return extPublic ?: File(getExternalFilesDir("dictionaries") ?: cacheDir, "dictionaries").apply { mkdirs() }
    }

    private fun showGenerateDictionaryDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }

        val formatGroup = RadioGroup(this)
        val rbMtTxt = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.om_arsc_trans_dict_fmt_mt_source)
            setTextColor(palette.textPrimary)
            isChecked = true
        }
        val rbKeyTxt = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.om_arsc_trans_dict_fmt_key)
            setTextColor(palette.textPrimary)
        }
        val rbJson = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.om_arsc_trans_dict_fmt_json)
            setTextColor(palette.textPrimary)
        }
        formatGroup.addView(rbMtTxt)
        formatGroup.addView(rbKeyTxt)
        formatGroup.addView(rbJson)

        val baseName = toolbar.title?.toString().orEmpty()
        val etFileName = EditText(this).apply {
            setText(ArscTranslationDictionary.suggestFileName(baseName, referenceQualifiers, targetQualifiers, "txt"))
            setSingleLine(true)
            setTextColor(palette.textPrimary)
        }
        formatGroup.setOnCheckedChangeListener { _, checkedId ->
            val ext = if (checkedId == rbJson.id) "json" else "txt"
            val cur = etFileName.text.toString()
            val updated = cur.substringBeforeLast('.', cur) + "." + ext
            etFileName.setText(updated)
        }

        val cbOnlyModified = CheckBox(this).apply {
            text = getString(R.string.om_arsc_trans_dict_only_modified)
            setTextColor(palette.textPrimary)
            isChecked = false
        }

        val targetDir = defaultDictionariesDir()
        val dirHint = TextView(this).apply {
            text = getString(R.string.om_arsc_trans_dict_folder_format, targetDir.absolutePath)
            textSize = 11.5f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(6), 0, dp(4))
        }

        content.addView(formatGroup)
        content.addView(etFileName)
        content.addView(cbOnlyModified)
        content.addView(dirHint)

        fun buildPayload(): Pair<String, Int>? {
            val mode = if (formatGroup.checkedRadioButtonId == rbKeyTxt.id) {
                DictionaryMode.KEY_TO_TARGET
            } else {
                DictionaryMode.SOURCE_TO_TARGET
            }
            val pairs = ArscTranslationEngine.generateDictionary(
                entries = allEntries,
                mode = mode,
                onlyModified = cbOnlyModified.isChecked,
                sameAsReference = sameAsReference()
            )
            if (pairs.isEmpty()) return null
            val srcLabel = referenceQualifiers.removePrefix("-").ifEmpty { "default" }
            val dstLabel = targetQualifiers.removePrefix("-").ifEmpty { "default" }
            val body = if (formatGroup.checkedRadioButtonId == rbJson.id) {
                ArscTranslationDictionary.exportJson(pairs, mode, srcLabel, dstLabel)
            } else {
                ArscTranslationDictionary.exportMtText(pairs, mode, srcLabel, dstLabel)
            }
            return body to pairs.size
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_generate_dict)
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton(R.string.save) { _, _ ->
                val built = buildPayload()
                if (built == null) {
                    toast(getString(R.string.om_arsc_trans_dict_empty))
                    return@setPositiveButton
                }
                val name = etFileName.text.toString().trim().ifEmpty {
                    ArscTranslationDictionary.suggestFileName(baseName, referenceQualifiers, targetQualifiers, "txt")
                }
                lifecycleScope.launch {
                    val savedFile = withContext(Dispatchers.IO) {
                        runCatching {
                            val out = File(targetDir, name)
                            out.writeText(built.first, Charsets.UTF_8)
                            out
                        }.getOrNull()
                    }
                    if (!isUiAlive) return@launch
                    if (savedFile != null) {
                        MaterialAlertDialogBuilder(this@ArscTranslationActivity)
                            .setTitle(R.string.om_arsc_trans_generate_dict)
                            .setMessage(getString(R.string.om_arsc_trans_dict_saved_format, built.second, savedFile.absolutePath))
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    } else {
                        pendingExportContent = built.first
                        createDictionaryLauncher.launch(name)
                    }
                }
            }
            .setNeutralButton(R.string.om_arsc_trans_dict_export_saf) { _, _ ->
                val built = buildPayload()
                if (built == null) {
                    toast(getString(R.string.om_arsc_trans_dict_empty))
                    return@setNeutralButton
                }
                pendingExportContent = built.first
                createDictionaryLauncher.launch(
                    etFileName.text.toString().trim().ifEmpty { "dictionary.txt" }
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showApplyDictionaryDialog() {
        val dir = defaultDictionariesDir()
        val files = dir.listFiles { f ->
            f.isFile && (f.name.endsWith(".txt", true) ||
                f.name.endsWith(".mtd", true) ||
                f.name.endsWith(".json", true))
        }?.sortedByDescending { it.lastModified() }.orEmpty()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val cbOverwrite = CheckBox(this).apply {
            text = getString(R.string.om_arsc_trans_dict_overwrite)
            setTextColor(palette.textPrimary)
            isChecked = false
        }
        content.addView(cbOverwrite)

        lateinit var dialog: AlertDialog
        if (files.isEmpty()) {
            content.addView(TextView(this).apply {
                text = getString(R.string.om_arsc_trans_dict_none_in_folder, dir.absolutePath)
                textSize = 13f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(10), 0, dp(6))
            })
        } else {
            content.addView(TextView(this).apply {
                text = getString(R.string.om_arsc_trans_dict_pick_recent)
                textSize = 12.5f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(8), 0, dp(4))
            })
            for (f in files.take(12)) {
                val row = TextView(this).apply {
                    text = "${f.name} (${f.length()} B)"
                    textSize = 14f
                    setTextColor(palette.textPrimary)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    background = GradientDrawable().apply {
                        setColor(palette.cardBg)
                        cornerRadius = dp(8).toFloat()
                        setStroke(1, palette.dividerLineColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
                    setOnClickListener {
                        dialog.dismiss()
                        lifecycleScope.launch {
                            val raw = withContext(Dispatchers.IO) { runCatching { f.readText(Charsets.UTF_8) }.getOrNull() }
                            if (!isUiAlive) return@launch
                            if (raw == null) {
                                toast(getString(R.string.om_arsc_trans_dict_load_failed))
                            } else {
                                applyParsedDictionary(raw, cbOverwrite.isChecked)
                            }
                        }
                    }
                }
                content.addView(row)
            }
        }

        dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_apply_dict)
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton(R.string.om_arsc_trans_dict_browse_file) { _, _ ->
                pendingDictOverwrite = cbOverwrite.isChecked
                openDictionaryLauncher.launch(arrayOf("text/*", "application/json", "application/octet-stream"))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.show()
    }

    private fun applyParsedDictionary(rawText: String, overwrite: Boolean) {
        val parsed = runCatching { ArscTranslationDictionary.parse(rawText) }.getOrNull()
        if (parsed == null || parsed.totalEntries == 0) {
            toast(getString(R.string.om_arsc_trans_dict_empty))
            return
        }
        val res = ArscTranslationEngine.applyDictionary(
            entries = allEntries,
            dict = parsed,
            sameAsReference = sameAsReference(),
            overwriteExisting = overwrite
        )
        refreshFilter()
        toast(getString(R.string.om_arsc_trans_dict_applied_format, res.matched, res.skipped))
    }

    // -----------------------------------------------------------------------------------------
    // Save / Discard / APK Write-Back + Sign
    // -----------------------------------------------------------------------------------------

    private fun confirmUndoAllEdits() {
        if (!isModified) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_undo_all)
            .setMessage(R.string.om_arsc_trans_undo_all_confirm)
            .setPositiveButton(R.string.om_translation_discard) { _, _ ->
                for (e in allEntries) {
                    e.translatedText = e.initialTargetText
                    e.isEdited = false
                }
                refreshFilter()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun handleBack() {
        if (!isModified) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_mode)
            .setMessage(R.string.arsc_unsaved_changes)
            .setPositiveButton(R.string.save) { _, _ ->
                saveChanges { ok ->
                    if (ok) finish()
                }
            }
            .setNegativeButton(R.string.discard) { _, _ -> finish() }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    private fun saveChanges(onComplete: ((Boolean) -> Unit)? = null) {
        val s = session ?: run {
            onComplete?.invoke(false)
            return
        }
        if (!isModified) {
            onComplete?.invoke(true)
            return
        }
        isSaving = true
        progressBar.isVisible = true
        refreshFilter()

        lifecycleScope.launch {
            val serializedResult = withContext(Dispatchers.IO) {
                runCatching {
                    ArscTranslationEngine.applyChangesAndSerialize(
                        session = s,
                        packageId = activePackageId,
                        targetQualifiers = targetQualifiers,
                        entries = allEntries
                    )
                }
            }
            if (!isUiAlive) {
                onComplete?.invoke(false)
                return@launch
            }
            val newBytes = serializedResult.getOrElse { err ->
                isSaving = false
                progressBar.isVisible = false
                refreshFilter()
                Toast.makeText(this@ArscTranslationActivity, getString(R.string.arsc_save_failed, err.message ?: ""), Toast.LENGTH_LONG).show()
                onComplete?.invoke(false)
                return@launch
            }

            if (ArchiveWriteBack.isSupported(path)) {
                val writeResult = withContext(Dispatchers.IO) {
                    runCatching { ArchiveWriteBack.write(this@ArscTranslationActivity, path, newBytes) }
                }
                if (!isUiAlive) {
                    onComplete?.invoke(writeResult.isSuccess)
                    return@launch
                }
                isSaving = false
                progressBar.isVisible = false
                writeResult.onSuccess { written ->
                    markCurrentStateSaved(newBytes)
                    toast(getString(R.string.arsc_save_success))
                    if (written.isApk && onComplete == null) {
                        offerToSignApk(written)
                    }
                    onComplete?.invoke(true)
                }.onFailure { err ->
                    refreshFilter()
                    Toast.makeText(
                        this@ArscTranslationActivity,
                        getString(R.string.arsc_save_failed, err.message ?: err.toString()),
                        Toast.LENGTH_LONG
                    ).show()
                    onComplete?.invoke(false)
                }
            } else {
                FileJobService.write(path, newBytes, this@ArscTranslationActivity) { success ->
                    if (!isUiAlive) {
                        onComplete?.invoke(success)
                        return@write
                    }
                    isSaving = false
                    progressBar.isVisible = false
                    if (success) {
                        markCurrentStateSaved(newBytes)
                        toast(getString(R.string.arsc_save_success))
                    } else {
                        refreshFilter()
                        Toast.makeText(this@ArscTranslationActivity, getString(R.string.arsc_save_failed, "I/O error"), Toast.LENGTH_LONG).show()
                    }
                    onComplete?.invoke(success)
                }
            }
        }
    }

    private fun markCurrentStateSaved(newBytes: ByteArray) {
        val currentTarget = targetQualifiers
        val currentRef = referenceQualifiers
        val currentPkg = activePackageId
        runCatching {
            val reloaded = ArscTranslationEngine.loadSession(newBytes)
            session = reloaded
            allEntries = ArscTranslationEngine.loadEntries(reloaded, currentPkg, currentTarget, currentRef)
        }.onFailure {
            for (e in allEntries) {
                e.isEdited = false
            }
        }
        updateLanguageHeaders()
        refreshFilter()
    }

    private fun offerToSignApk(written: ArchiveWriteBack.Result) {
        if (!isUiAlive) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_archive_saved_apk_title)
            .setMessage(getString(R.string.om_archive_saved_apk_message, written.entryName, written.archive.name))
            .setPositiveButton(R.string.om_archive_sign_now) { _, _ ->
                ApkSignerHelper.signApk(this, Paths.get(written.archive.absolutePath))
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // -----------------------------------------------------------------------------------------
    // RecyclerView Adapter
    // -----------------------------------------------------------------------------------------

    private inner class EntryAdapter : RecyclerView.Adapter<EntryAdapter.ViewHolder>() {

        inner class ViewHolder(
            val container: LinearLayout,
            val tvKey: TextView,
            val tvWarning: TextView,
            val tvSource: TextView,
            val tvTarget: TextView
        ) : RecyclerView.ViewHolder(container)

        override fun getItemCount(): Int = shownIndices.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val container = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(9), dp(14), dp(9))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val topRow = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tvKey = TextView(parent.context).apply {
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(palette.textSecondary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvWarning = TextView(parent.context).apply {
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFFFA000.toInt())
                setPadding(dp(8), 0, 0, 0)
                isVisible = false
            }
            topRow.addView(tvKey)
            topRow.addView(tvWarning)

            val tvSource = TextView(parent.context).apply {
                textSize = 13f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(2), 0, dp(2))
            }
            val tvTarget = TextView(parent.context).apply {
                textSize = 15f
                setTextColor(palette.textPrimary)
            }
            val hair = View(parent.context).apply {
                setBackgroundColor(palette.dividerLineColor)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = dp(8)
                }
            }

            container.addView(topRow)
            container.addView(tvSource)
            container.addView(tvTarget)
            container.addView(hair)
            return ViewHolder(container, tvKey, tvWarning, tvSource, tvTarget)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val idx = shownIndices[position]
            val item = allEntries[idx]
            val sameRef = sameAsReference()

            holder.tvKey.text = item.key
            val showSource = !sameRef && item.sourceText != item.translatedText
            holder.tvSource.isVisible = showSource
            holder.tvSource.text = item.sourceText

            if (item.translatedText.isEmpty()) {
                holder.tvTarget.text = getString(R.string.om_arsc_trans_untranslated_placeholder)
                holder.tvTarget.setTextColor(palette.textSecondary)
                holder.tvTarget.setTypeface(null, Typeface.ITALIC)
            } else {
                holder.tvTarget.text = item.translatedText
                holder.tvTarget.setTextColor(palette.textPrimary)
                holder.tvTarget.typeface = if (item.isEdited) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }

            val mismatch = item.hasPlaceholderWarning
            holder.tvWarning.isVisible = mismatch
            if (mismatch) {
                holder.tvWarning.text = getString(R.string.om_arsc_trans_badge_placeholder)
            }

            val bgColor = when {
                item.isEdited -> if (palette.isDark) 0x2400C853 else 0x1A00C853
                item.isTranslated(sameRef) -> if (palette.isDark) 0x1000C853 else 0x0C00C853
                else -> 0
            }
            holder.container.setBackgroundColor(bgColor)
            holder.container.setOnClickListener { showEditEntryDialog(idx) }
        }
    }

    companion object {
        const val EXTRA_INITIAL_TARGET = "om.arsc.trans.target"
        const val EXTRA_INITIAL_REF = "om.arsc.trans.ref"

        private const val FILTER_ALL = 0
        private const val FILTER_UNTRANSLATED = 1
        private const val FILTER_MODIFIED = 2

        private const val MENU_SAVE = 1
        private const val MENU_TARGET_LOCALE = 2
        private const val MENU_REF_LOCALE = 3
        private const val MENU_AUTO_TRANSLATE = 4
        private const val MENU_APPLY_DICT = 5
        private const val MENU_GENERATE_DICT = 6
        private const val MENU_FILTER_TECH = 7
        private const val MENU_DISCARD_EDITS = 8
    }
}
