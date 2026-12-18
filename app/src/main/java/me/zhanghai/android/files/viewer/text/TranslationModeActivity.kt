/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Environment
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.BuildConfig
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.applyEdgeToEdgeInsets
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.viewer.arsc.ArscOnlineTranslator
import me.zhanghai.android.files.viewer.arsc.ArscTranslationDictionary
import me.zhanghai.android.files.viewer.arsc.ArscTranslationGuard
import me.zhanghai.android.files.viewer.arsc.ArscTranslationDictionary.DictionaryMode
import java.io.File
import java.util.Locale

/**
 * Translation mode for a JSON language file, as MT Manager has it: every text value with its key,
 * the original text beside it (from a reference file such as en.json, or the value it had), and a
 * dialog to translate one after another. The texts go back to the editor, which saves the file as
 * usual; only the edited values change in it.
 */
class TranslationModeActivity : AppActivity() {

    private lateinit var palette: OpenManagerPalette
    private lateinit var toolbar: Toolbar
    private lateinit var tvProgress: TextView
    private lateinit var etSearch: EditText
    private lateinit var list: RecyclerView
    private lateinit var file: File

    private var jsonText = ""
    private var entries: List<JsonTranslation.Entry> = emptyList()
    private val changes = HashMap<Int, String>()
    private var reference: Map<String, String>? = null
    private var referenceName: String? = null
    private var untranslatedOnly = false
    private var shown: List<Int> = emptyList()

    private val pickReference = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val refText = contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) }
                    JsonTranslation.scan(refText).associate { it.key to it.value }
                }
            }
            if (!isUiAlive) return@launch
            result.onSuccess {
                reference = it
                referenceName = uri.lastPathSegment?.substringAfterLast('/')
                refresh()
            }.onFailure {
                Toast.makeText(
                    this@TranslationModeActivity,
                    getString(R.string.om_translation_invalid_format, it.message ?: it.toString()),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private val pickDictionary = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                }.getOrNull()
            }
            if (!isUiAlive) return@launch
            if (raw == null) {
                Toast.makeText(this@TranslationModeActivity, R.string.om_arsc_trans_dict_load_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            applyJsonDictionary(raw)
        }
    }

    private val unsaved = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = confirmLeave()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = OpenManagerPalette.from(this)
        val path = intent.getStringExtra(EXTRA_FILE)
        if (path == null) {
            finish()
            return
        }
        file = File(path)
        onBackPressedDispatcher.addCallback(this, unsaved)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        toolbar = Toolbar(this).apply {
            setBackgroundColor(palette.toolbarBg)
            setTitleTextColor(palette.textPrimary)
            setSubtitleTextColor(palette.textSecondary)
            title = getString(R.string.om_translation_title)
            subtitle = intent.getStringExtra(EXTRA_NAME)
            setNavigationIcon(R.drawable.arrow_back_icon_white_24dp)
            navigationIcon?.setTint(palette.iconTint)
            setNavigationOnClickListener { if (changes.isEmpty()) finish() else confirmLeave() }
            minimumHeight = dp(56)
        }
        buildMenu()
        tvProgress = TextView(this).apply {
            setTextColor(palette.textSecondary)
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        etSearch = EditText(this).apply {
            setHint(R.string.om_translation_search_hint)
            setSingleLine(true)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = refresh()
            })
        }
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@TranslationModeActivity)
            adapter = EntryAdapter()
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.screenBg)
            addView(toolbar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(etSearch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(12), dp(4), dp(12), 0)
            })
            addView(tvProgress)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
        toolbar.applyEdgeToEdgeInsets(applyTop = true, applyHorizontal = true)
        list.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val t = file.readText(Charsets.UTF_8)
                    t to JsonTranslation.scan(t)
                }
            }
            if (!isUiAlive) return@launch
            result.onSuccess { (t, e) ->
                jsonText = t
                entries = e
                if (e.isEmpty()) tvProgress.setText(R.string.om_translation_no_strings)
                refresh()
                if (BuildConfig.DEBUG) android.util.Log.d("OMTranslation", "entries=${e.size} keys=" + e.take(5).joinToString { it.key })
            }.onFailure {
                MaterialAlertDialogBuilder(this@TranslationModeActivity)
                    .setTitle(R.string.om_translation_title)
                    .setMessage(getString(R.string.om_translation_invalid_format, it.message ?: it.toString()))
                    .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
                    .setOnCancelListener { finish() }
                    .show()
            }
        }
    }

    private fun buildMenu() {
        val menu = toolbar.menu
        menu.add(Menu.NONE, MENU_REFERENCE, 1, R.string.om_translation_reference)
        menu.add(Menu.NONE, MENU_UNTRANSLATED, 2, R.string.om_translation_untranslated_only).isCheckable = true
        menu.add(Menu.NONE, MENU_AUTO_TRANSLATE, 3, R.string.om_arsc_trans_auto_translate)
        menu.add(Menu.NONE, MENU_APPLY_DICT, 3, R.string.om_arsc_trans_apply_dict)
        menu.add(Menu.NONE, MENU_GENERATE_DICT, 4, R.string.om_arsc_trans_generate_dict)
        menu.add(Menu.NONE, MENU_APPLY, 5, R.string.om_translation_apply)
        toolbar.overflowIcon?.setTint(palette.iconTint)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_REFERENCE -> pickReference.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
                MENU_UNTRANSLATED -> {
                    untranslatedOnly = !untranslatedOnly
                    item.isChecked = untranslatedOnly
                    refresh()
                }
                MENU_APPLY_DICT -> pickDictionary.launch(arrayOf("text/*", "application/json", "application/octet-stream"))
                MENU_GENERATE_DICT -> generateJsonDictionary()
                MENU_AUTO_TRANSLATE -> showAutoTranslateDialog()
                MENU_APPLY -> applyAndFinish()
            }
            true
        }
    }

    private fun current(i: Int): String = changes[i] ?: entries[i].value

    /** The text to translate from: the reference file's value for the key, or the value it had. */
    private fun source(i: Int): String = reference?.get(entries[i].key) ?: entries[i].value

    private fun isTranslated(i: Int): Boolean {
        val value = current(i)
        return if (reference != null) value.isNotEmpty() && value != source(i) else i in changes
    }

    private fun refresh() {
        val query = etSearch.text.toString().trim()
        shown = entries.indices.filter { i ->
            (!untranslatedOnly || !isTranslated(i)) &&
                (query.isEmpty() || entries[i].key.contains(query, true) || current(i).contains(query, true) ||
                    source(i).contains(query, true))
        }
        val done = entries.indices.count { isTranslated(it) }
        val progress = getString(
            if (reference != null) R.string.om_translation_progress_format else R.string.om_translation_edited_format,
            done, entries.size
        )
        tvProgress.text = referenceName?.let { progress + " · " + getString(R.string.om_translation_reference_format, it) } ?: progress
        unsaved.isEnabled = changes.isNotEmpty()
        list.adapter?.notifyDataSetChanged()
    }

    private fun edit(i: Int) {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val sourceView = TextView(this).apply {
            text = source(i)
            setTextIsSelectable(true)
            setTextColor(palette.textSecondary)
            setPadding(0, 0, 0, dp(8))
        }
        val input = EditText(this).apply {
            setText(current(i))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            setSelection(text.length)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(sourceView)
            addView(input)
        }
        fun save() {
            val value = input.text.toString()
            if (value == entries[i].value) changes.remove(i) else changes[i] = value
            refresh()
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(entries[i].key)
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton(android.R.string.ok) { _, _ -> save() }
            .setNeutralButton(R.string.om_translation_ok_next) { _, _ ->
                save()
                val position = shown.indexOf(i)
                // Next one still to translate after this one (the list may have dropped this row).
                val next = entries.indices.firstOrNull { it > i && it in shown && !isTranslated(it) }
                    ?: shown.getOrNull(position + 1)
                if (next != null) {
                    (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(shown.indexOf(next).coerceAtLeast(0), dp(48))
                    edit(next)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        input.requestFocus()
    }

    /**
     * Machine translation of the texts (#15), with the ARSC translator's engines and target
     * languages (Vietnamese among them). The target comes from the file's name (vi.json → vi);
     * each result is an edit like a typed one, so the file only changes on Apply.
     */
    private fun showAutoTranslateDialog() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val engineGroup = RadioGroup(this)
        fun engineButton(text: Int, checked: Boolean = false) = RadioButton(this).apply {
            id = View.generateViewId()
            setText(text)
            setTextColor(palette.textPrimary)
            isChecked = checked
            engineGroup.addView(this)
        }
        val rbGoogle = engineButton(R.string.om_arsc_trans_engine_google, checked = true)
        val rbMyMemory = engineButton(R.string.om_arsc_trans_engine_mymemory)
        val rbLibre = engineButton(R.string.om_arsc_trans_engine_libre)
        // The file here is a copy in the cache (text.json): the language is in the real name.
        val defaultDst = JsonTranslation.targetLangFromFileName((intent.getStringExtra(EXTRA_NAME) ?: file.name).substringAfterLast('/'))
            ?: Locale.getDefault().language.takeIf { it.length == 2 } ?: "es"
        val etDst = EditText(this).apply {
            setText(defaultDst)
            setHint(R.string.om_arsc_trans_target_lang_hint)
            setSingleLine(true)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
        }
        val pickLang = TextView(this).apply {
            setText(R.string.om_arsc_trans_pick_lang_code)
            setTextColor(palette.accentColor)
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener {
                val langs = ArscOnlineTranslator.COMMON_TARGET_LANGS
                MaterialAlertDialogBuilder(this@TranslationModeActivity)
                    .setTitle(R.string.om_arsc_trans_select_target_lang)
                    .setItems(langs.map { it.second }.toTypedArray()) { _, idx -> etDst.setText(langs[idx].first) }
                    .show()
            }
        }
        fun field(hint: String) = EditText(this).apply {
            this.hint = hint
            setSingleLine(true)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            visibility = View.GONE
        }
        val etEndpoint = field("https://libretranslate.com/translate")
        val etApiKey = field(getString(R.string.om_arsc_trans_api_key_hint))
        engineGroup.setOnCheckedChangeListener { _, checkedId ->
            val libre = checkedId == rbLibre.id
            etEndpoint.visibility = if (libre) View.VISIBLE else View.GONE
            etApiKey.visibility = etEndpoint.visibility
        }
        val cbOverwrite = CheckBox(this).apply {
            setText(R.string.om_arsc_trans_include_already_translated)
            setTextColor(palette.textPrimary)
        }
        val cbSkipTech = CheckBox(this).apply {
            setText(R.string.om_arsc_trans_skip_technical)
            setTextColor(palette.textPrimary)
            isChecked = true
        }
        content.addView(engineGroup)
        content.addView(etDst)
        content.addView(pickLang)
        content.addView(etEndpoint)
        content.addView(etApiKey)
        content.addView(cbOverwrite)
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
                val config = ArscOnlineTranslator.Config(
                    engine = engine,
                    targetLang = etDst.text.toString().trim().ifEmpty { defaultDst },
                    customEndpoint = etEndpoint.text.toString().trim(),
                    apiKey = etApiKey.text.toString().trim()
                )
                runAutoTranslate(config, cbOverwrite.isChecked, cbSkipTech.isChecked)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        if (BuildConfig.DEBUG) android.util.Log.d("OMTranslation", "auto-translate target=$defaultDst")
    }

    private fun runAutoTranslate(config: ArscOnlineTranslator.Config, overwrite: Boolean, skipTechnical: Boolean) {
        val candidates = shown.filter { i ->
            source(i).isNotBlank() && (overwrite || !isTranslated(i)) &&
                (!skipTechnical || !ArscTranslationGuard.isLikelyNonTranslatable(entries[i].key, source(i)))
        }
        if (candidates.isEmpty()) {
            Toast.makeText(this, R.string.om_arsc_trans_nothing_to_translate, Toast.LENGTH_SHORT).show()
            return
        }
        val density = resources.displayMetrics.density
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = candidates.size }
        val status = TextView(this).apply {
            text = getString(R.string.om_arsc_trans_progress_running, 0, candidates.size)
            setTextColor(palette.textPrimary)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            addView(status)
            addView(bar)
        }
        var job: Job? = null
        val progress = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_arsc_trans_auto_translate)
            .setView(box)
            .setNegativeButton(android.R.string.cancel) { _, _ -> job?.cancel() }
            .setCancelable(false)
            .show()
        job = lifecycleScope.launch {
            var translated = 0
            var failed = 0
            try {
                val outputs = withContext(Dispatchers.IO) {
                    ArscOnlineTranslator.translateBatch(candidates.map { source(it) }, config) { done, total ->
                        runOnUiThread {
                            if (isUiAlive) {
                                bar.progress = done
                                status.text = getString(R.string.om_arsc_trans_progress_running, done, total)
                            }
                        }
                    }
                }
                for (k in candidates.indices) {
                    val i = candidates[k]
                    val out = outputs[k]
                    if (out.isNullOrEmpty()) {
                        failed++
                    } else if (out != current(i)) {
                        if (out == entries[i].value) changes.remove(i) else changes[i] = out
                        translated++
                    }
                }
            } catch (_: CancellationException) {
                // What was translated before Cancel is kept.
            } finally {
                if (isUiAlive) {
                    runCatching { progress.dismiss() }
                    refresh()
                    if (BuildConfig.DEBUG) {
                        android.util.Log.d("OMTranslation", "auto-translated $translated failed=$failed to ${config.targetLang}")
                    }
                    Toast.makeText(
                        this@TranslationModeActivity,
                        getString(R.string.om_arsc_trans_auto_done_format, translated, failed),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun applyJsonDictionary(raw: String) {
        val parsed = runCatching { ArscTranslationDictionary.parse(raw) }.getOrNull()
        if (parsed == null || parsed.totalEntries == 0) {
            Toast.makeText(this, R.string.om_arsc_trans_dict_empty, Toast.LENGTH_SHORT).show()
            return
        }
        var matched = 0
        for (i in entries.indices) {
            val candidate = parsed.byKey[entries[i].key] ?: parsed.bySource[source(i)] ?: continue
            if (candidate != entries[i].value) {
                changes[i] = candidate
                matched++
            }
        }
        refresh()
        Toast.makeText(this, getString(R.string.om_arsc_trans_dict_applied_format, matched, 0), Toast.LENGTH_SHORT).show()
    }

    private fun generateJsonDictionary() {
        val pairs = LinkedHashMap<String, String>()
        for (i in entries.indices) {
            val cur = current(i)
            val src = source(i)
            if (cur.isNotEmpty() && isTranslated(i)) {
                pairs[src] = cur
            }
        }
        if (pairs.isEmpty()) {
            Toast.makeText(this, R.string.om_arsc_trans_dict_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val base = intent.getStringExtra(EXTRA_NAME).orEmpty().substringBeforeLast('.', "translation")
        val suggested = ArscTranslationDictionary.suggestFileName(base, referenceName ?: "ref", "translated", "txt")
        val content = ArscTranslationDictionary.exportMtText(pairs, DictionaryMode.SOURCE_TO_TARGET, referenceName ?: "ref", base)
        val dir = runCatching {
            File(Environment.getExternalStorageDirectory(), "OpenManager/dictionaries").apply { mkdirs() }
        }.getOrNull()?.takeIf { it.isDirectory && it.canWrite() }
            ?: File(getExternalFilesDir("dictionaries") ?: cacheDir, "dictionaries").apply { mkdirs() }
        lifecycleScope.launch {
            val out = withContext(Dispatchers.IO) {
                runCatching {
                    File(dir, suggested).apply { writeText(content, Charsets.UTF_8) }
                }.getOrNull()
            }
            if (!isUiAlive) return@launch
            if (out != null) {
                Toast.makeText(
                    this@TranslationModeActivity,
                    getString(R.string.om_arsc_trans_dict_saved_format, pairs.size, out.absolutePath),
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(
                    this@TranslationModeActivity,
                    getString(R.string.om_arsc_trans_dict_save_failed, "I/O"),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun confirmLeave() {
        if (changes.isEmpty()) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_translation_title)
            .setMessage(R.string.om_translation_unsaved)
            .setPositiveButton(R.string.om_translation_apply) { _, _ -> applyAndFinish() }
            .setNegativeButton(R.string.om_translation_discard) { _, _ -> finish() }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyAndFinish() {
        if (changes.isEmpty()) {
            finish()
            return
        }
        val out = JsonTranslation.apply(jsonText, entries, changes)
        lifecycleScope.launch {
            val written = withContext(Dispatchers.IO) { runCatching { file.writeText(out, Charsets.UTF_8) } }
            if (!isUiAlive) return@launch
            if (written.isSuccess) {
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_FILE, file.absolutePath))
                finish()
            } else {
                val error = written.exceptionOrNull()
                Toast.makeText(
                    this@TranslationModeActivity,
                    getString(R.string.om_export_save_failed, error?.message ?: error.toString()),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private inner class EntryAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = shown.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val density = resources.displayMetrics.density
            val pad = (12 * density).toInt()
            val layout = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, pad / 2)
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(TextView(parent.context).apply {
                    textSize = 11f
                    typeface = Typeface.MONOSPACE
                    setTextColor(palette.textSecondary)
                })
                addView(TextView(parent.context).apply {
                    textSize = 13f
                    setTextColor(palette.textSecondary)
                })
                addView(TextView(parent.context).apply {
                    textSize = 15f
                    setTextColor(palette.textPrimary)
                })
            }
            return object : RecyclerView.ViewHolder(layout) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val i = shown[position]
            val layout = holder.itemView as LinearLayout
            (layout.getChildAt(0) as TextView).text = entries[i].key
            val sourceView = layout.getChildAt(1) as TextView
            val value = current(i)
            val src = source(i)
            sourceView.text = src
            sourceView.visibility = if (src != value) View.VISIBLE else View.GONE
            (layout.getChildAt(2) as TextView).text = value
            layout.setBackgroundColor(if (isTranslated(i)) 0x1A00C853 else 0)
            layout.setOnClickListener { edit(i) }
        }
    }

    companion object {
        const val EXTRA_FILE = "om.translation.file"
        const val EXTRA_NAME = "om.translation.name"
        private const val MENU_REFERENCE = 1
        private const val MENU_UNTRANSLATED = 2
        private const val MENU_APPLY = 3
        private const val MENU_APPLY_DICT = 4
        private const val MENU_GENERATE_DICT = 5
        private const val MENU_AUTO_TRANSLATE = 6

        fun createIntent(context: Context, file: File, name: String): Intent =
            Intent(context, TranslationModeActivity::class.java)
                .putExtra(EXTRA_FILE, file.absolutePath)
                .putExtra(EXTRA_NAME, name)
    }
}
