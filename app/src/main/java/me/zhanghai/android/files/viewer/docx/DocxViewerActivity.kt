/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.docx

import me.zhanghai.android.files.ui.tintNavigationIconLikeActions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.text.Editable
import android.text.TextWatcher
import android.text.format.Formatter
import android.util.TypedValue
import android.view.Choreographer
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.Path
import java8.nio.file.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.app.ensureWebViewDebuggingIfDebug
import me.zhanghai.android.files.databinding.ActivityDocxViewerBinding
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.asMimeType
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.common.size
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.createSendStreamIntent
import me.zhanghai.android.files.util.createViewIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.mediumAnimTime
import me.zhanghai.android.files.util.startActivitySafe
import me.zhanghai.android.files.util.withChooser
import me.zhanghai.android.files.viewer.tts.ReadAloudPlayer
import me.zhanghai.android.files.viewer.tts.ReadAloudText
import me.zhanghai.android.systemuihelper.SystemUiHelper
import org.json.JSONTokener
import java.io.File
import java.io.FileOutputStream

class DocxViewerActivity : AppActivity() {

    private lateinit var binding: ActivityDocxViewerBinding
    private lateinit var systemUiHelper: SystemUiHelper

    private var currentPath: Path? = null
    private var tempFile: File? = null
    private var localFile: File? = null
    private var externalUri: Uri? = null

    private var fileName: String = "document.docx"
    private var fileSize: Long = 0L
    private var filePathString: String = ""

    private var currentDocument: DocxDocument? = null
    private var currentTheme: DocxReadingTheme = DocxReadingTheme.DAY
    private var currentTextZoom: Int = 100

    private var isSearchOpen: Boolean = false

    // Reading aloud (ag14378883133075338): the document's paragraphs as the page shows them.
    private var readAloud: ReadAloudPlayer? = null
    private var readAloudPlaying = false
    private var readAloudParagraph = 0
    private var readAloudCount = 0
    private var readAloudLanguage: String? = null

    // Auto-scroll (a869): the page moves down by itself; stops at the end.
    private var autoScrollRunning = false
    private var autoScrollLevel = DEFAULT_AUTO_SCROLL_LEVEL
    private var autoScrollLastFrame = 0L
    private var autoScrollCarry = 0f
    private var autoScrollHeldUntil = 0L
    private var autoScrollTouching = false
    private var bottomInset = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        ensureWebViewDebuggingIfDebug()
        binding = ActivityDocxViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        // After the up option: it can put the layout's untinted (white) arrow back.
        binding.toolbar.tintNavigationIconLikeActions()
        binding.toolbar.setNavigationOnClickListener { leaveToIncomingFile() }

        setupSystemUi()
        setupWindowInsets()
        loadPreferences()
        setupWebView()
        setupSearchBar()
        setupReadAloudBar()
        setupAutoScrollBar()

        currentPath = intent.extraPath
        externalUri = intent.data

        if (currentPath == null && externalUri == null) {
            Toast.makeText(this, R.string.docx_error_open, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        binding.btnOpenExternal.setOnClickListener { openExternal() }

        loadDocument()
    }

    private fun setupSystemUi() {
        systemUiHelper = SystemUiHelper(
            this, SystemUiHelper.LEVEL_IMMERSIVE, SystemUiHelper.FLAG_IMMERSIVE_STICKY
        ) { visible: Boolean ->
            binding.appBarLayout.animate()
                .alpha(if (visible) 1f else 0f)
                .translationY(if (visible) 0f else -binding.appBarLayout.bottom.toFloat())
                .setDuration(mediumAnimTime.toLong())
                .setInterpolator(FastOutSlowInInterpolator())
                .start()
        }
        systemUiHelper.show()
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootView) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val cutouts = insets.getInsets(WindowInsetsCompat.Type.displayCutout())

            val topInset = maxOf(statusBars.top, cutouts.top)
            val leftInset = maxOf(navBars.left, cutouts.left)
            val rightInset = maxOf(navBars.right, cutouts.right)
            val bottomInset = navBars.bottom

            binding.appBarLayout.setPadding(leftInset, topInset, rightInset, 0)
            binding.bottomBars.setPadding(leftInset, 0, rightInset, 0)
            this.bottomInset = bottomInset
            updateBottomInsets()
            insets
        }
    }

    private fun loadPreferences() {
        val sp = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val themeName = sp.getString(KEY_THEME, DocxReadingTheme.DAY.name)
        currentTheme = try {
            DocxReadingTheme.valueOf(themeName ?: DocxReadingTheme.DAY.name)
        } catch (_: Exception) {
            DocxReadingTheme.DAY
        }
        currentTextZoom = sp.getInt(KEY_TEXT_ZOOM, 100).coerceIn(60, 250)
        autoScrollLevel = sp.getInt(KEY_AUTO_SCROLL_LEVEL, DEFAULT_AUTO_SCROLL_LEVEL)
            .coerceIn(1, AUTO_SCROLL_DP_PER_SECOND.size)
    }

    private fun setupWebView() {
        binding.webView.apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
                textZoom = currentTextZoom
                allowFileAccess = false
                allowContentAccess = false
            }
            setBackgroundColor(currentTheme.backgroundColor)

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    val scheme = uri.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https" || scheme == "mailto") {
                        promptOpenLink(uri.toString())
                        return true
                    }
                    if (scheme == "about") {
                        return false
                    }
                    // Block javascript:, file:, content:, data:, etc.
                    return true
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                        // Emulator check: the pictures really decoded, which a screenshot of a
                        // software-drawn WebView cannot always show.
                        view.evaluateJavascript(DEBUG_PAINTED_JS) { result ->
                            android.util.Log.d(LOG_TAG, "painted ${result.trim('"')}")
                        }
                    }
                }
            }

            setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
                if (numberOfMatches > 0) {
                    binding.tvMatchCount.text = getString(
                        R.string.docx_search_matches,
                        activeMatchOrdinal + 1,
                        numberOfMatches
                    )
                } else {
                    binding.tvMatchCount.text = getString(R.string.docx_search_no_matches)
                }
            }
        }
    }

    private fun setupSearchBar() {
        binding.etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim() ?: ""
                if (query.isNotEmpty()) {
                    binding.webView.findAllAsync(query)
                } else {
                    binding.webView.clearMatches()
                    binding.tvMatchCount.text = ""
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.etSearchQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                binding.webView.findNext(true)
                true
            } else {
                false
            }
        }

        binding.btnSearchNext.setOnClickListener {
            binding.webView.findNext(true)
        }

        binding.btnSearchPrev.setOnClickListener {
            binding.webView.findNext(false)
        }

        binding.btnSearchClose.setOnClickListener {
            closeSearchBar()
        }
    }

    private fun loadDocument() {
        binding.progressLoading.visibility = View.VISIBLE
        binding.errorLayout.visibility = View.GONE
        binding.webView.visibility = View.GONE

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val path = currentPath
                val uri = externalUri
                var resolvedFile: File? = null

                if (path != null) {
                    fileName = path.fileName.toString()
                    filePathString = path.toUri().toString()
                    fileSize = try { path.size() } catch (_: Exception) { 0L }

                    if (path.isLinuxPath && !path.isArchivePath) {
                        resolvedFile = path.toFile()
                    } else {
                        val temp = File(cacheDir, "docx_view_${System.currentTimeMillis()}.${safeTempExtension(fileName)}")
                        path.newInputStream().use { input ->
                            FileOutputStream(temp).use { output ->
                                input.copyTo(output)
                            }
                        }
                        tempFile = temp
                        resolvedFile = temp
                    }
                } else if (uri != null) {
                    fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "document.docx"
                    filePathString = uri.toString()

                    if (uri.scheme == "file") {
                        resolvedFile = uri.path?.let { File(it) }
                    } else {
                        val cr = contentResolver
                        val temp = File(cacheDir, "docx_view_${System.currentTimeMillis()}.${safeTempExtension(fileName)}")
                        cr.openInputStream(uri)?.use { input ->
                            FileOutputStream(temp).use { output ->
                                input.copyTo(output)
                            }
                        }
                        tempFile = temp
                        resolvedFile = temp
                    }
                }

                localFile = resolvedFile
                if (fileSize == 0L && resolvedFile != null && resolvedFile.exists()) {
                    fileSize = resolvedFile.length()
                }

                if (resolvedFile == null || !resolvedFile.exists()) {
                    throw IllegalArgumentException("Could not resolve document file")
                }

                val parseResult = DocxDocumentEngine.parse(resolvedFile, currentTheme, fileName)

                withContext(Dispatchers.Main) {
                    binding.progressLoading.visibility = View.GONE
                    parseResult.onSuccess { doc ->
                        onDocumentLoaded(doc)
                    }.onFailure { err ->
                        showError(err)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    binding.progressLoading.visibility = View.GONE
                    showError(e)
                }
            }
        }
    }

    private fun onDocumentLoaded(doc: DocxDocument) {
        currentDocument = doc
        binding.toolbar.title = doc.metadata.fileName

        val formattedWords = String.format("%,d", doc.metadata.wordCount)
        binding.toolbar.subtitle = getString(
            R.string.docx_subtitle_format,
            formattedWords,
            doc.metadata.readingTimeMinutes
        )

        binding.rootView.setBackgroundColor(currentTheme.backgroundColor)
        binding.webView.setBackgroundColor(currentTheme.backgroundColor)
        binding.webView.visibility = View.VISIBLE
        readAloudLanguage = ReadAloudText.languageTag(doc.plainText.take(LANGUAGE_SAMPLE_CHARS))

        binding.webView.loadDataWithBaseURL(
            "file:///android_asset/",
            doc.htmlContent,
            "text/html",
            "UTF-8",
            null
        )
        if (doc.truncated) {
            Toast.makeText(this, R.string.om_ebook_truncated, Toast.LENGTH_LONG).show()
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d(
                LOG_TAG,
                "loaded format=${doc.metadata.formatLabel} words=${doc.metadata.wordCount} " +
                    "images=${doc.metadata.imageCount} truncated=${doc.truncated} " +
                    "heapMb=${Runtime.getRuntime().maxMemory() / (1024 * 1024)}"
            )
        }
    }

    private fun showError(error: Throwable) {
        binding.errorLayout.visibility = View.VISIBLE
        binding.webView.visibility = View.GONE
        binding.tvErrorMessage.text = getString(R.string.docx_error_open)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d(LOG_TAG, "error ${error.javaClass.name}: ${error.message}")
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.docx_viewer_menu, menu)
        updateMenuThemeIcon(menu.findItem(R.id.action_theme))
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        updateMenuThemeIcon(menu.findItem(R.id.action_theme))
        menu.findItem(R.id.action_auto_scroll)?.isChecked = binding.autoScrollBar.visibility == View.VISIBLE
        return super.onPrepareOptionsMenu(menu)
    }

    private fun updateMenuThemeIcon(item: MenuItem?) {
        if (item == null) return
        when (currentTheme) {
            DocxReadingTheme.NIGHT -> item.setIcon(R.drawable.ic_day_mode_24dp)
            else -> item.setIcon(R.drawable.ic_night_mode_24dp)
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_search -> {
                toggleSearchBar()
                return true
            }
            R.id.action_text_size -> {
                showTextSizeDialog()
                return true
            }
            R.id.action_theme -> {
                showThemeSelectionDialog()
                return true
            }
            R.id.action_copy_text -> {
                copyFullText()
                return true
            }
            R.id.action_read_aloud -> {
                startReadAloud()
                return true
            }
            R.id.action_auto_scroll -> {
                if (binding.autoScrollBar.visibility == View.VISIBLE) closeAutoScroll() else openAutoScroll()
                return true
            }
            R.id.action_print -> {
                printDocument()
                return true
            }
            R.id.action_info -> {
                showDocumentInfoDialog()
                return true
            }
            R.id.action_share -> {
                shareDocument()
                return true
            }
            R.id.action_open_external -> {
                openExternal()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    private fun toggleSearchBar() {
        if (isSearchOpen) {
            closeSearchBar()
        } else {
            openSearchBar()
        }
    }

    private fun openSearchBar() {
        isSearchOpen = true
        binding.searchBarContainer.visibility = View.VISIBLE
        binding.etSearchQuery.requestFocus()
    }

    private fun closeSearchBar() {
        isSearchOpen = false
        binding.searchBarContainer.visibility = View.GONE
        binding.etSearchQuery.setText("")
        binding.webView.clearMatches()
    }

    private fun showTextSizeDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_docx_text_size, null)
        val tvZoomValue = dialogView.findViewById<TextView>(R.id.tvZoomValue)
        val seekBar = dialogView.findViewById<SeekBar>(R.id.seekBarZoom)
        val tvPreview = dialogView.findViewById<TextView>(R.id.tvZoomPreview)
        val btn80 = dialogView.findViewById<Button>(R.id.btnZoom80)
        val btn100 = dialogView.findViewById<Button>(R.id.btnZoom100)
        val btn125 = dialogView.findViewById<Button>(R.id.btnZoom125)
        val btn150 = dialogView.findViewById<Button>(R.id.btnZoom150)

        // SeekBar 0..100 maps to 70%..200%
        fun zoomToProgress(zoom: Int): Int = ((zoom - 70) * 100 / 130).coerceIn(0, 100)
        fun progressToZoom(progress: Int): Int = 70 + (progress * 130 / 100)

        fun updateUi(zoom: Int) {
            tvZoomValue.text = "$zoom%"
            tvPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, (15f * zoom / 100f))
        }

        seekBar.progress = zoomToProgress(currentTextZoom)
        updateUi(currentTextZoom)

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val z = progressToZoom(progress)
                updateUi(z)
                applyTextZoom(z)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        btn80.setOnClickListener {
            seekBar.progress = zoomToProgress(80)
            applyTextZoom(80)
            updateUi(80)
        }
        btn100.setOnClickListener {
            seekBar.progress = zoomToProgress(100)
            applyTextZoom(100)
            updateUi(100)
        }
        btn125.setOnClickListener {
            seekBar.progress = zoomToProgress(125)
            applyTextZoom(125)
            updateUi(125)
        }
        btn150.setOnClickListener {
            seekBar.progress = zoomToProgress(150)
            applyTextZoom(150)
            updateUi(150)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.docx_text_size_title)
            .setView(dialogView)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_TEXT_ZOOM, currentTextZoom)
                    .apply()
            }
            .show()
    }

    private fun applyTextZoom(zoom: Int) {
        currentTextZoom = zoom
        binding.webView.settings.textZoom = zoom
    }

    private fun showThemeSelectionDialog() {
        val themes = arrayOf(
            getString(R.string.docx_theme_day),
            getString(R.string.docx_theme_night),
            getString(R.string.docx_theme_sepia)
        )
        val currentIndex = when (currentTheme) {
            DocxReadingTheme.DAY -> 0
            DocxReadingTheme.NIGHT -> 1
            DocxReadingTheme.SEPIA -> 2
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.docx_menu_theme)
            .setSingleChoiceItems(themes, currentIndex) { dialog, which ->
                val selected = when (which) {
                    1 -> DocxReadingTheme.NIGHT
                    2 -> DocxReadingTheme.SEPIA
                    else -> DocxReadingTheme.DAY
                }
                applyTheme(selected)
                invalidateOptionsMenu()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyTheme(theme: DocxReadingTheme) {
        currentTheme = theme
        binding.rootView.setBackgroundColor(theme.backgroundColor)
        binding.webView.setBackgroundColor(theme.backgroundColor)

        // Seamless dynamic CSS class update in WebView without reload!
        binding.webView.evaluateJavascript("setThemeClass('${theme.cssClass}');", null)

        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, theme.name)
            .apply()
    }

    private fun copyFullText() {
        val doc = currentDocument ?: return
        val text = doc.plainText
        if (text.isEmpty()) {
            Toast.makeText(this, R.string.docx_error_empty, Toast.LENGTH_SHORT).show()
            return
        }

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = ClipData.newPlainText(doc.metadata.fileName, text)
        cm?.setPrimaryClip(clip)
        Toast.makeText(this, R.string.docx_text_copied, Toast.LENGTH_SHORT).show()
    }

    private fun printDocument() {
        val printManager = getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val jobName = "${getString(R.string.app_name)} - $fileName"
        val printAdapter = binding.webView.createPrintDocumentAdapter(jobName)
        printManager.print(jobName, printAdapter, PrintAttributes.Builder().build())
    }

    private fun showDocumentInfoDialog() {
        val doc = currentDocument ?: return
        val meta = doc.metadata

        val formatStr = meta.formatLabel ?: if (meta.isLegacyDoc) {
            getString(R.string.docx_info_format_doc)
        } else {
            getString(R.string.docx_info_format_docx)
        }

        val sb = StringBuilder().apply {
            append("• ").append(getString(R.string.docx_info_filename)).append(": ").append(meta.fileName).append("\n\n")
            append("• ").append(getString(R.string.docx_info_format)).append(": ").append(formatStr).append("\n\n")
            append("• ").append(getString(R.string.docx_info_words)).append(": ")
                .append(String.format("%,d", meta.wordCount))
                .append(" (~").append(meta.readingTimeMinutes).append(" min)\n\n")
            append("• ").append(getString(R.string.docx_info_characters)).append(": ")
                .append(String.format("%,d", meta.charCount)).append("\n\n")
            append("• ").append(getString(R.string.docx_info_paragraphs)).append(": ")
                .append(meta.paragraphCount).append("\n\n")
            if (meta.tableCount > 0) {
                append("• ").append(getString(R.string.docx_info_tables)).append(": ").append(meta.tableCount).append("\n\n")
            }
            if (meta.imageCount > 0) {
                append("• ").append(getString(R.string.docx_info_images)).append(": ").append(meta.imageCount).append("\n\n")
            }
            if (fileSize > 0) {
                val formatted = Formatter.formatFileSize(this@DocxViewerActivity, fileSize)
                val exact = String.format("%,d", fileSize)
                append("• ").append(getString(R.string.docx_info_size)).append(": ").append(formatted)
                    .append(" (").append(exact).append(" bytes)\n\n")
            }
            if (filePathString.isNotEmpty()) {
                append("• ").append(getString(R.string.docx_info_path)).append(": ").append(filePathString)
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.docx_menu_info)
            .setMessage(sb.toString())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun promptOpenLink(url: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.docx_link_open_title)
            .setMessage(getString(R.string.docx_link_open_message, url))
            .setPositiveButton(R.string.docx_link_open_action) { _, _ ->
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    startActivitySafe(intent)
                } catch (e: Exception) {
                    Toast.makeText(this, e.localizedMessage, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun safeTempExtension(name: String): String {
        val lower = name.lowercase()
        if (lower.endsWith(".fb2.zip")) return "fb2.zip"
        val ext = lower.substringAfterLast('.', "")
            .filter { it in 'a'..'z' || it in '0'..'9' }
        return ext.ifEmpty { "docx" }
    }

    private fun resolvedMimeType(): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".epub") -> "application/epub+zip"
            lower.endsWith(".fb2") -> "application/x-fictionbook+xml"
            lower.endsWith(".fb2.zip") -> "application/zip"
            lower.endsWith(".rtf") -> "application/rtf"
            lower.endsWith(".doc") || lower.endsWith(".dot") -> "application/msword"
            else -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        }
    }

    private fun shareDocument() {
        val mimeStr = resolvedMimeType()
        val path = currentPath
        if (path != null) {
            try {
                val mime = mimeStr.asMimeType()
                val intent = path.fileProviderUri.createSendStreamIntent(mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivitySafe(intent)
                return
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        val file = localFile ?: tempFile
        if (file != null && file.exists()) {
            try {
                val uri = Paths.get(file.absolutePath).fileProviderUri
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeStr
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivitySafe(Intent.createChooser(intent, getString(R.string.share)))
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, R.string.docx_error_open, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openExternal() {
        val mimeStr = resolvedMimeType()
        val path = currentPath
        if (path != null) {
            try {
                val mime = mimeStr.asMimeType()
                val intent = path.fileProviderUri.createViewIntent(mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .withChooser()
                startActivitySafe(intent)
                return
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        val file = localFile ?: tempFile
        if (file != null && file.exists()) {
            try {
                val uri = Paths.get(file.absolutePath).fileProviderUri
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mimeStr)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivitySafe(Intent.createChooser(intent, getString(R.string.file_item_action_open_with)))
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, R.string.docx_error_open, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // --- Reading aloud ---

    private fun setupReadAloudBar() {
        val bar = binding.readAloudBar
        bar.readAloudPlayPause.setOnClickListener { toggleReadAloud() }
        bar.readAloudPrevious.setOnClickListener { moveReadAloud(-1) }
        bar.readAloudNext.setOnClickListener { moveReadAloud(1) }
        bar.readAloudSpeed.text = ReadAloudPlayer.rateLabel(ReadAloudPlayer.savedRate(this))
        bar.readAloudSpeed.setOnClickListener {
            val player = readAloud ?: return@setOnClickListener
            val rate = ReadAloudPlayer.nextRate(player.rate)
            player.changeRate(rate)
            ReadAloudPlayer.save(this, rate, player.enginePackage)
            bar.readAloudSpeed.text = ReadAloudPlayer.rateLabel(rate)
        }
        bar.readAloudEngine.setOnClickListener { showEngineDialog() }
        bar.readAloudClose.setOnClickListener { closeReadAloud() }
    }

    private fun startReadAloud() {
        if (currentDocument == null) return
        closeAutoScroll()
        if (binding.readAloudBar.root.visibility == View.VISIBLE) {
            if (!readAloudPlaying) toggleReadAloud()
            return
        }
        binding.readAloudBar.root.visibility = View.VISIBLE
        updateBottomInsets()
        if (readAloud == null) {
            readAloud = ReadAloudPlayer(
                this, ReadAloudPlayer.savedEngine(this), ReadAloudPlayer.savedRate(this), readAloudCallback
            )
        }
        binding.webView.evaluateJavascript(READ_ALOUD_JS) { countJson ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            readAloudCount = countJson?.toIntOrNull() ?: 0
            if (readAloudCount <= 0) {
                Toast.makeText(this, R.string.docx_error_empty, Toast.LENGTH_SHORT).show()
                closeReadAloud()
                return@evaluateJavascript
            }
            // From the first paragraph on screen.
            binding.webView.evaluateJavascript("window.__omTts.first()") { firstJson ->
                if (isFinishing || isDestroyed) return@evaluateJavascript
                readAloudPlaying = true
                updateReadAloudUi()
                speakParagraph(firstJson?.toIntOrNull() ?: 0)
            }
        }
    }

    private val readAloudCallback = object : ReadAloudPlayer.Callback {
        override fun onReadAloudReady() {
            if (readAloudPlaying) readAloud?.resume()
        }

        override fun onReadAloudUnavailable() {
            Toast.makeText(this@DocxViewerActivity, R.string.om_tts_no_engine, Toast.LENGTH_LONG).show()
            readAloudPlaying = false
            updateReadAloudUi()
        }

        override fun onReadAloudUnitDone(unit: Int) {
            if (readAloudPlaying && unit == readAloudParagraph) speakParagraph(unit + 1)
        }
    }

    /** Highlights paragraph [index], brings it on screen and, while playing, speaks it. */
    private fun speakParagraph(index: Int) {
        if (index >= readAloudCount) {
            readAloudPlaying = false
            readAloud?.stop()
            updateReadAloudUi()
            Toast.makeText(this, R.string.om_tts_finished, Toast.LENGTH_SHORT).show()
            return
        }
        val target = index.coerceAtLeast(0)
        readAloudParagraph = target
        updateReadAloudUi()
        binding.webView.evaluateJavascript("window.__omTts.go($target)") { textJson ->
            if (isFinishing || isDestroyed || target != readAloudParagraph) return@evaluateJavascript
            val text = parseJsString(textJson)
            val player = readAloud ?: return@evaluateJavascript
            if (!readAloudPlaying) {
                player.stop()
                return@evaluateJavascript
            }
            player.speak(target, ReadAloudText.chunks(text), 0, readAloudLanguage)
        }
    }

    private fun toggleReadAloud() {
        val player = readAloud ?: return
        if (readAloudPlaying) {
            readAloudPlaying = false
            player.pause()
        } else {
            readAloudPlaying = true
            if (player.unit == readAloudParagraph) player.resume() else speakParagraph(readAloudParagraph)
        }
        updateReadAloudUi()
    }

    private fun moveReadAloud(delta: Int) {
        if (readAloudCount <= 0) return
        val target = (readAloudParagraph + delta).coerceIn(0, readAloudCount - 1)
        if (!readAloudPlaying) readAloud?.stop()
        speakParagraph(target)
    }

    private fun closeReadAloud() {
        readAloudPlaying = false
        readAloud?.stop()
        binding.readAloudBar.root.visibility = View.GONE
        updateBottomInsets()
        binding.webView.evaluateJavascript("window.__omTts && window.__omTts.clear()", null)
    }

    private fun updateReadAloudUi() {
        val bar = binding.readAloudBar
        bar.readAloudPlayPause.setImageResource(
            if (readAloudPlaying) R.drawable.ic_pause_24dp else R.drawable.ic_play_arrow_24dp
        )
        bar.readAloudPlayPause.contentDescription = getString(
            if (readAloudPlaying) R.string.om_video_pip_pause else R.string.om_video_pip_play
        )
        bar.readAloudStatus.text = if (readAloudCount > 0) {
            getString(R.string.om_tts_paragraph_format, readAloudParagraph + 1, readAloudCount)
        } else {
            ""
        }
    }

    private fun showEngineDialog() {
        val player = readAloud ?: return
        val engines = player.engines()
        if (engines.isEmpty()) {
            Toast.makeText(this, R.string.om_tts_no_engine, Toast.LENGTH_LONG).show()
            return
        }
        val current = player.currentEngine()
        val checked = engines.indexOfFirst { it.first == current }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_tts_engine)
            .setSingleChoiceItems(engines.map { it.second }.toTypedArray(), checked) { dialog, which ->
                val pkg = engines[which].first
                player.changeEngine(pkg)
                ReadAloudPlayer.save(this, player.rate, pkg)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun parseJsString(json: String?): String =
        runCatching { JSONTokener(json ?: "null").nextValue() as? String }.getOrNull().orEmpty()

    // --- Auto-scroll ---

    private fun setupAutoScrollBar() {
        binding.autoScrollSlower.setOnClickListener { changeAutoScrollLevel(-1) }
        binding.autoScrollFaster.setOnClickListener { changeAutoScrollLevel(1) }
        binding.autoScrollPlayPause.setOnClickListener {
            if (autoScrollRunning) stopAutoScroll() else startAutoScroll()
        }
        binding.autoScrollClose.setOnClickListener { closeAutoScroll() }
        updateAutoScrollUi()
        // A finger on the page holds the scrolling; it goes on a moment after letting go (a fling).
        binding.webView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> autoScrollTouching = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    autoScrollTouching = false
                    autoScrollHeldUntil = System.nanoTime() + AUTO_SCROLL_HOLD_NANOS
                }
            }
            false
        }
    }

    private fun openAutoScroll() {
        if (currentDocument == null) return
        if (binding.readAloudBar.root.visibility == View.VISIBLE) closeReadAloud()
        binding.autoScrollBar.visibility = View.VISIBLE
        updateBottomInsets()
        startAutoScroll()
        invalidateOptionsMenu()
    }

    private fun closeAutoScroll() {
        if (binding.autoScrollBar.visibility != View.VISIBLE) return
        stopAutoScroll()
        binding.autoScrollBar.visibility = View.GONE
        updateBottomInsets()
        invalidateOptionsMenu()
    }

    private fun startAutoScroll() {
        if (autoScrollRunning) return
        autoScrollRunning = true
        autoScrollLastFrame = 0L
        autoScrollCarry = 0f
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Choreographer.getInstance().postFrameCallback(autoScrollFrame)
        updateAutoScrollUi()
    }

    private fun stopAutoScroll() {
        autoScrollRunning = false
        Choreographer.getInstance().removeFrameCallback(autoScrollFrame)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateAutoScrollUi()
    }

    private val autoScrollFrame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!autoScrollRunning) return
            val last = autoScrollLastFrame
            autoScrollLastFrame = frameTimeNanos
            val held = autoScrollTouching || System.nanoTime() < autoScrollHeldUntil
            if (last != 0L && !held) {
                val webView = binding.webView
                if (!webView.canScrollVertically(1)) {
                    stopAutoScroll()
                    Toast.makeText(this@DocxViewerActivity, R.string.om_docx_auto_scroll_end, Toast.LENGTH_SHORT)
                        .show()
                    return
                }
                val seconds = ((frameTimeNanos - last) / 1_000_000_000f).coerceAtMost(0.1f)
                autoScrollCarry += AUTO_SCROLL_DP_PER_SECOND[autoScrollLevel - 1] *
                    resources.displayMetrics.density * seconds
                val pixels = autoScrollCarry.toInt()
                if (pixels > 0) {
                    autoScrollCarry -= pixels
                    webView.scrollBy(0, pixels)
                }
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun changeAutoScrollLevel(delta: Int) {
        autoScrollLevel = (autoScrollLevel + delta).coerceIn(1, AUTO_SCROLL_DP_PER_SECOND.size)
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_AUTO_SCROLL_LEVEL, autoScrollLevel)
            .apply()
        updateAutoScrollUi()
    }

    private fun updateAutoScrollUi() {
        binding.autoScrollSpeed.text = autoScrollLevel.toString()
        binding.autoScrollSpeed.contentDescription =
            getString(R.string.om_docx_auto_scroll_speed_format, autoScrollLevel)
        binding.autoScrollSlower.isEnabled = autoScrollLevel > 1
        binding.autoScrollSlower.alpha = if (autoScrollLevel > 1) 1f else 0.4f
        binding.autoScrollFaster.isEnabled = autoScrollLevel < AUTO_SCROLL_DP_PER_SECOND.size
        binding.autoScrollFaster.alpha = if (autoScrollLevel < AUTO_SCROLL_DP_PER_SECOND.size) 1f else 0.4f
        binding.autoScrollPlayPause.setImageResource(
            if (autoScrollRunning) R.drawable.ic_pause_24dp else R.drawable.ic_play_arrow_24dp
        )
        binding.autoScrollPlayPause.contentDescription = getString(
            if (autoScrollRunning) R.string.om_video_pip_pause else R.string.om_video_pip_play
        )
    }

    /** The navigation bar's space goes under the bottom bar when one shows, else under the page. */
    private fun updateBottomInsets() {
        val barShown = binding.autoScrollBar.visibility == View.VISIBLE ||
            binding.readAloudBar.root.visibility == View.VISIBLE
        val bars = binding.bottomBars
        bars.setPadding(bars.paddingLeft, 0, bars.paddingRight, if (barShown) bottomInset else 0)
        val web = binding.webView
        web.setPadding(bars.paddingLeft, 0, bars.paddingRight, if (barShown) 0 else bottomInset)
    }

    override fun onDestroy() {
        readAloud?.shutdown()
        readAloud = null
        autoScrollRunning = false
        Choreographer.getInstance().removeFrameCallback(autoScrollFrame)
        binding.webView.apply {
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            removeAllViews()
            destroy()
        }
        super.onDestroy()
        tempFile?.delete()
        tempFile = null
    }

    companion object {
        private const val PREFS_NAME = "docx_viewer_prefs"
        private const val KEY_THEME = "reading_theme"
        private const val KEY_TEXT_ZOOM = "text_zoom"
        private const val KEY_AUTO_SCROLL_LEVEL = "auto_scroll_level"

        private const val LANGUAGE_SAMPLE_CHARS = 20_000

        /** What the E2E reads to see that a book opened (debug builds only). */
        private const val LOG_TAG = "OMEbook"
        private const val DEBUG_PAINTED_JS =
            "(function(){var im=document.images,ok=0;for(var i=0;i<im.length;i++)" +
                "{if(im[i].complete&&im[i].naturalWidth>0)ok++;}" +
                "return 'images='+ok+'/'+im.length+' height='+document.body.scrollHeight;})()"

        /** Auto-scroll speeds (dp per second) for levels 1 to 10. */
        private val AUTO_SCROLL_DP_PER_SECOND = floatArrayOf(8f, 14f, 20f, 28f, 38f, 50f, 65f, 85f, 110f, 140f)
        private const val DEFAULT_AUTO_SCROLL_LEVEL = 3
        private const val AUTO_SCROLL_HOLD_NANOS = 1_200_000_000L

        /**
         * Splits the page into the paragraphs read aloud: text grouped by its nearest block
         * (paragraph, heading, list item, table cell…), in page order. `go(i)` highlights one,
         * scrolls it into view and returns its text.
         */
        private val READ_ALOUD_JS = """
(function () {
  if (window.__omTts) return window.__omTts.list.length;
  var BLOCK = /^(P|H[1-6]|LI|BLOCKQUOTE|TD|TH|PRE|DT|DD|FIGCAPTION|CAPTION|DIV|SECTION|ARTICLE|BODY|HEADER|FOOTER|ASIDE|TABLE|UL|OL|DL)$/;
  var WORD = /[0-9A-Za-z\u00C0-\u1FFF\u2070-\u2FFF\u3040-\uFFEF]/;
  var root = document.querySelector('.doc-paper') || document.body;
  var style = document.createElement('style');
  style.textContent = '.om-tts-active{background-color:rgba(124,108,242,.22)!important;border-radius:6px;' +
    'box-shadow:0 0 0 4px rgba(124,108,242,.22);}';
  document.head.appendChild(style);
  var walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
    acceptNode: function (n) {
      var name = n.nodeName;
      return (name === 'SCRIPT' || name === 'STYLE' || name === 'NOSCRIPT')
        ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT;
    }
  });
  var list = [], last = null, node;
  while ((node = walker.nextNode())) {
    if (node.nodeType === 1) {
      if (node.nodeName === 'BR' && last) last.t += ' ';
      continue;
    }
    var v = node.nodeValue;
    if (!v) continue;
    var el = node.parentNode;
    while (el && el !== root && !BLOCK.test(el.nodeName)) el = el.parentNode;
    if (!el) el = root;
    if (last && last.e === el) { last.t += v; continue; }
    if (!/\S/.test(v)) continue;
    last = { e: el, t: v };
    list.push(last);
  }
  list = list.filter(function (x) {
    x.t = x.t.replace(/\s+/g, ' ').trim();
    return WORD.test(x.t);
  });
  var tts = { list: list, cur: -1 };
  tts.clear = function () {
    if (tts.cur >= 0 && tts.list[tts.cur]) tts.list[tts.cur].e.classList.remove('om-tts-active');
    tts.cur = -1;
  };
  tts.first = function () {
    for (var i = 0; i < tts.list.length; i++) {
      if (tts.list[i].e.getBoundingClientRect().bottom > 0) return i;
    }
    return 0;
  };
  tts.go = function (i) {
    var item = tts.list[i];
    if (!item) return null;
    tts.clear();
    tts.cur = i;
    item.e.classList.add('om-tts-active');
    var r = item.e.getBoundingClientRect(), h = window.innerHeight;
    if (r.top < h * 0.08 || r.bottom > h * 0.85) {
      var top = r.height > h * 0.6 ? r.top - h * 0.08 : r.top - h * 0.3;
      window.scrollTo({ top: window.pageYOffset + top, behavior: 'smooth' });
    }
    return item.t;
  };
  window.__omTts = tts;
  return list.length;
})();
""".trimIndent()

        fun start(context: Context, path: Path) {
            val intent = Intent(context, DocxViewerActivity::class.java).apply {
                extraPath = path
            }
            context.startActivity(intent)
        }
    }
}
