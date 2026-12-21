/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.html

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import java8.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.BuildConfig
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.app.ensureWebViewDebuggingIfDebug
import me.zhanghai.android.files.databinding.ReadAloudBarBinding
import me.zhanghai.android.files.file.asMimeType
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.applyEdgeToEdgeInsets
import me.zhanghai.android.files.util.copyText
import me.zhanghai.android.files.util.createViewIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.startActivitySafe
import me.zhanghai.android.files.util.withChooser
import me.zhanghai.android.files.viewer.text.CodeFormatter
import me.zhanghai.android.files.viewer.text.SyntaxLanguage
import me.zhanghai.android.files.viewer.text.TextEditorActivity
import me.zhanghai.android.files.viewer.tts.WebViewReadAloud
import org.json.JSONTokener
import java.io.File

/**
 * HTML viewer on the system WebView: nothing added to the APK. A page in local storage is loaded
 * from its folder, so its CSS, scripts and images next to it work; pages elsewhere (SFTP, inside
 * archives) are read into memory. Scripts run, but a page cannot read other local files, and
 * links to the web open in the browser.
 */
class HtmlViewerActivity : AppActivity() {

    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var toolbar: MaterialToolbar
    private lateinit var searchBar: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var searchCount: TextView
    private lateinit var inspectPanel: LinearLayout
    private lateinit var inspectTabs: TabLayout
    private lateinit var inspectOutput: TextView
    private lateinit var inspectScroll: ScrollView
    private lateinit var inspectConsoleInputRow: LinearLayout
    private lateinit var inspectJsInput: EditText

    private var path: Path? = null
    private var unsavedPreviewPath: String? = null
    private var baseDirUri: String? = null
    private val consoleEntries = ArrayList<String>()
    private var activeInspectTab = 0
    private var fallbackSubtitle: String? = null
    private var readAloud: WebViewReadAloud? = null
    private var readingTheme = HtmlReadingTheme.ORIGINAL

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensureWebViewDebuggingIfDebug()
        val path = intent.extraPath ?: run {
            finish()
            return
        }
        this.path = path
        unsavedPreviewPath = intent.getStringExtra(EXTRA_UNSAVED_PREVIEW_PATH)
        baseDirUri = intent.getStringExtra(EXTRA_BASE_DIR_URI)
        val palette = OpenManagerPalette.from(this)
        readingTheme = HtmlReadingTheme.initial(
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_READING_THEME, null),
            systemDark = palette.isDark,
            amoled = palette.isAmoled
        )
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        toolbar = MaterialToolbar(this).apply {
            title = path.fileName?.toString()
            setBackgroundColor(palette.toolbarBg)
            setTitleTextColor(palette.textPrimary)
            setSubtitleTextColor(palette.textSecondary)
            setNavigationIcon(R.drawable.arrow_back_icon_white_24dp)
            navigationIcon?.setTint(palette.iconTint)
            setNavigationContentDescription(R.string.file_list_action_navigate_up)
            setNavigationOnClickListener { finish() }
            overflowIcon?.setTint(palette.iconTint)
            minimumHeight = dp(56)
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
        }
        webView = WebView(this)
        // The theme's background from the start: no white flash before a dark page shows.
        readingTheme.backgroundColor?.let { webView.setBackgroundColor(Color.parseColor(it)) }
        val content = FrameLayout(this).apply {
            addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(progress, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        }

        searchBar = buildSearchBar(palette, ::dp)
        inspectPanel = buildInspectPanel(palette, ::dp)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.toolbarBg)
            addView(toolbar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(searchBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val readAloudBar = ReadAloudBarBinding.inflate(layoutInflater, root, false).apply {
            this.root.visibility = View.GONE
        }
        readAloud = WebViewReadAloud(this, webView, readAloudBar)
        root.apply {
            addView(readAloudBar.root)
            addView(inspectPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(250)))
        }
        setContentView(root)
        toolbar.applyEdgeToEdgeInsets(applyTop = true, applyHorizontal = true)
        searchBar.applyEdgeToEdgeInsets(applyTop = false, applyHorizontal = true)
        content.applyEdgeToEdgeInsets(applyBottom = false, applyHorizontal = true)
        inspectPanel.applyEdgeToEdgeInsets(applyBottom = false, applyHorizontal = true)
        root.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = false)
        setSupportActionBar(toolbar)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // The page's own folder only: no reading other files, no content:// access.
            allowFileAccess = path.isLinuxPath
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            allowContentAccess = false
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        webView.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
            if (!isDoneCounting) return@setFindListener
            searchCount.text = if (numberOfMatches > 0) {
                "${activeMatchOrdinal + 1}/$numberOfMatches"
            } else {
                "0/0"
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                return when (uri.scheme?.lowercase()) {
                    // Pages next to this one (and anchors) stay here.
                    "file" -> false
                    "javascript", "about", "data", "blob" -> false
                    // The web, mail, phone: the apps for them.
                    else -> {
                        startActivitySafe(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                        true
                    }
                }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                progress.isVisible = true
                readAloud?.pageChanged()
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                applyReadingTheme()
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progress.isVisible = false
                // Again once loaded: a reload or the page's own scripts may have replaced <head>.
                applyReadingTheme()
                invalidateOptionsMenu()
                if (inspectPanel.isVisible) refreshInspectTab()
                if (BuildConfig.DEBUG) Log.d(TAG, "Finished title=${view.title} url=$url")
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.isVisible = newProgress < 100
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                val fileName = path.fileName?.toString()
                val cleaned = title?.trim()?.takeIf {
                    it.isNotBlank() &&
                        it != fileName &&
                        !it.equals("about:blank", ignoreCase = true) &&
                        !it.startsWith("file:", ignoreCase = true) &&
                        !it.startsWith("data:", ignoreCase = true)
                }
                toolbar.subtitle = cleaned ?: fallbackSubtitle
                if (BuildConfig.DEBUG) Log.d(TAG, "Title=$title")
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                val line = "[${consoleMessage.messageLevel().name}] ${consoleMessage.message()} (:${consoleMessage.lineNumber()})"
                appendConsoleEntry(line)
                return super.onConsoleMessage(consoleMessage)
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    inspectPanel.isVisible -> inspectPanel.isVisible = false
                    readAloud?.isOpen == true -> readAloud?.close()
                    searchBar.isVisible -> closeSearchBar()
                    webView.canGoBack() -> webView.goBack()
                    else -> finish()
                }
            }
        })
        if (savedInstanceState != null && unsavedPreviewPath == null && webView.restoreState(savedInstanceState) != null) {
            return
        }
        load(path)
    }

    private fun buildSearchBar(palette: OpenManagerPalette, dp: (Int) -> Int): LinearLayout {
        searchInput = EditText(this).apply {
            hint = getString(R.string.search)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            doAfterTextChanged {
                val q = it?.toString().orEmpty()
                if (q.isEmpty()) {
                    webView.clearMatches()
                    searchCount.text = ""
                } else {
                    webView.findAllAsync(q)
                }
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    webView.findNext(true)
                    true
                } else {
                    false
                }
            }
        }
        searchCount = TextView(this).apply {
            setTextColor(palette.textSecondary)
            textSize = 12f
            setPadding(dp(6), 0, dp(6), 0)
        }
        fun smallBtn(label: String, onClick: () -> Unit) = Button(
            this, null, android.R.attr.borderlessButtonStyle
        ).apply {
            text = label
            setTextColor(palette.textPrimary)
            minWidth = dp(40)
            minimumWidth = dp(40)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { onClick() }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setBackgroundColor(palette.toolbarBg)
            setPadding(dp(10), dp(2), dp(6), dp(2))
            addView(searchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(searchCount, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(smallBtn("▲") { webView.findNext(false) })
            addView(smallBtn("▼") { webView.findNext(true) })
            addView(smallBtn("✕") { closeSearchBar() })
        }
    }

    private fun buildInspectPanel(palette: OpenManagerPalette, dp: (Int) -> Int): LinearLayout {
        val divider = View(this).apply {
            setBackgroundColor(palette.dividerLineColor)
        }
        inspectTabs = TabLayout(this).apply {
            setBackgroundColor(palette.toolbarBg)
            setTabTextColors(palette.textSecondary, palette.accentColor)
            setSelectedTabIndicatorColor(palette.accentColor)
            tabMode = TabLayout.MODE_SCROLLABLE
            addTab(newTab().setText(R.string.om_html_inspect_console))
            addTab(newTab().setText(R.string.om_html_inspect_elements))
            addTab(newTab().setText(R.string.om_html_inspect_info))
            addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab?) {
                    activeInspectTab = tab?.position ?: 0
                    refreshInspectTab()
                }
                override fun onTabUnselected(tab: TabLayout.Tab?) = Unit
                override fun onTabReselected(tab: TabLayout.Tab?) {
                    refreshInspectTab()
                }
            })
        }
        fun barBtn(label: String, onClick: () -> Unit) = Button(
            this, null, android.R.attr.borderlessButtonStyle
        ).apply {
            text = label
            textSize = 12f
            setTextColor(palette.textPrimary)
            minWidth = dp(40)
            minimumWidth = dp(40)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { onClick() }
        }
        val copyBtn = barBtn(getString(android.R.string.copy)) {
            val txt = inspectOutput.text?.toString().orEmpty()
            if (txt.isNotEmpty()) clipboardManager.copyText(txt, this)
        }
        val closeBtn = barBtn("✕") { inspectPanel.isVisible = false }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.toolbarBg)
            addView(inspectTabs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(copyBtn)
            addView(closeBtn)
        }

        inspectOutput = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            setTextColor(palette.textPrimary)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        inspectScroll = ScrollView(this).apply {
            setBackgroundColor(palette.screenBg)
            addView(inspectOutput, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        inspectJsInput = EditText(this).apply {
            hint = "> JavaScript"
            isSingleLine = true
            textSize = 13f
            typeface = Typeface.MONOSPACE
            imeOptions = EditorInfo.IME_ACTION_SEND
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    evaluateConsoleJs()
                    true
                } else {
                    false
                }
            }
        }
        val runBtn = barBtn("▶") { evaluateConsoleJs() }
        inspectConsoleInputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.toolbarBg)
            setPadding(dp(8), dp(2), dp(4), dp(2))
            addView(inspectJsInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(runBtn)
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(palette.screenBg)
            addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(inspectScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(inspectConsoleInputRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun appendConsoleEntry(line: String) {
        if (consoleEntries.size >= MAX_CONSOLE_ENTRIES) {
            consoleEntries.removeAt(0)
        }
        consoleEntries.add(line)
        if (this::inspectPanel.isInitialized && inspectPanel.isVisible && activeInspectTab == 0) {
            renderConsoleTab()
        }
    }

    private fun renderConsoleTab() {
        inspectOutput.text = if (consoleEntries.isEmpty()) {
            getString(R.string.om_html_inspect_console_empty)
        } else {
            consoleEntries.joinToString("\n")
        }
        inspectScroll.post { inspectScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun evaluateConsoleJs() {
        val code = inspectJsInput.text?.toString()?.trim().orEmpty()
        if (code.isEmpty()) return
        inspectJsInput.text?.clear()
        appendConsoleEntry("> $code")
        webView.evaluateJavascript(code) { result ->
            appendConsoleEntry("< ${result ?: "undefined"}")
        }
    }

    private fun refreshInspectTab() {
        inspectConsoleInputRow.isVisible = activeInspectTab == 0
        when (activeInspectTab) {
            0 -> renderConsoleTab()
            1 -> {
                inspectOutput.text = getString(R.string.loading)
                webView.evaluateJavascript("document.documentElement ? document.documentElement.outerHTML : ''") { rawJson ->
                    val html = decodeJsStringResult(rawJson)
                    val display = if (html.length <= 200_000) {
                        CodeFormatter.format(html, SyntaxLanguage.HTML, 2).getOrDefault(html)
                    } else {
                        html
                    }
                    inspectOutput.text = display.ifBlank { "(empty)" }
                }
            }
            else -> {
                val info = buildString {
                    append("Title: ").append(webView.title ?: "-").append('\n')
                    append("URL: ").append(webView.url ?: "-").append('\n')
                    append("Viewport: ").append(webView.width).append(" × ").append(webView.height).append(" px\n")
                    append("Content height: ").append(webView.contentHeight).append(" dp\n")
                    append("User-Agent: ").append(webView.settings.userAgentString)
                }
                inspectOutput.text = info
            }
        }
    }

    private fun decodeJsStringResult(rawJson: String?): String {
        if (rawJson.isNullOrBlank() || rawJson == "null") return ""
        return runCatching { JSONTokener(rawJson).nextValue() as? String }.getOrNull() ?: rawJson
    }

    private fun toggleInspectPanel() {
        val show = !inspectPanel.isVisible
        inspectPanel.isVisible = show
        if (show) {
            if (BuildConfig.DEBUG) Log.d(TAG, "Inspect opened")
            refreshInspectTab()
        }
    }

    private fun toggleSearchBar() {
        if (searchBar.isVisible) {
            closeSearchBar()
        } else {
            searchBar.isVisible = true
            searchInput.requestFocus()
        }
    }

    private fun closeSearchBar() {
        searchBar.isVisible = false
        webView.clearMatches()
        searchCount.text = ""
    }

    private fun isMhtml(path: Path): Boolean {
        val ext = path.fileName?.toString()?.substringAfterLast('.', "")?.lowercase() ?: ""
        return ext in MHTML_EXTENSIONS
    }

    private fun load(path: Path) {
        val preview = unsavedPreviewPath
        if (preview != null) {
            lifecycleScope.launch {
                val html = withContext(Dispatchers.IO) {
                    runCatching { File(preview).readText(Charsets.UTF_8) }.getOrNull()
                }
                if (html == null) {
                    showToast(R.string.om_html_open_failed)
                    finish()
                    return@launch
                }
                webView.loadDataWithBaseURL(baseDirUri, html, "text/html", "UTF-8", null)
            }
            return
        }
        if (isMhtml(path)) {
            lifecycleScope.launch {
                val doc = withContext(Dispatchers.IO) {
                    runCatching {
                        path.newInputStream().use { input ->
                            val bytes = input.readNBytesCompat(MAX_REMOTE_BYTES)
                            MhtmlParser.parse(bytes)
                        }
                    }.getOrNull()
                }
                if (doc == null) {
                    showToast(R.string.om_html_open_failed)
                    finish()
                    return@launch
                }
                fallbackSubtitle = doc.title?.trim()?.takeIf {
                    it.isNotBlank() && it != path.fileName?.toString()
                }
                fallbackSubtitle?.let { toolbar.subtitle = it }
                webView.loadDataWithBaseURL(doc.baseUrl, doc.html, "text/html", "UTF-8", null)
            }
            return
        }
        if (path.isLinuxPath) {
            webView.loadUrl(Uri.fromFile(path.toFile()).toString())
            return
        }
        // SFTP, SMB, inside an archive...: read the page (up to 20 MB) and show it as it is.
        lifecycleScope.launch {
            val html = withContext(Dispatchers.IO) {
                try {
                    path.newInputStream().use { input ->
                        val bytes = input.readNBytesCompat(MAX_REMOTE_BYTES)
                        String(bytes, Charsets.UTF_8)
                    }
                } catch (e: Exception) {
                    null
                }
            }
            if (html == null) {
                showToast(R.string.om_html_open_failed)
                finish()
                return@launch
            }
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        }
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(Menu.NONE, MENU_RELOAD, Menu.NONE, R.string.reload)
        menu.add(Menu.NONE, MENU_SEARCH, Menu.NONE, R.string.search)
        menu.add(Menu.NONE, MENU_READ_ALOUD, Menu.NONE, R.string.om_tts_read_aloud)
        menu.add(Menu.NONE, MENU_THEME, Menu.NONE, R.string.docx_menu_theme)
        menu.add(Menu.NONE, MENU_INSPECT, Menu.NONE, R.string.om_html_inspect)
        menu.add(Menu.NONE, MENU_SOURCE, Menu.NONE, R.string.om_html_edit_source)
        menu.add(Menu.NONE, MENU_BROWSER, Menu.NONE, R.string.om_html_open_browser)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val path = path ?: return super.onOptionsItemSelected(item)
        return when (item.itemId) {
            MENU_RELOAD -> {
                if (unsavedPreviewPath != null || isMhtml(path)) load(path) else webView.reload()
                true
            }
            MENU_SEARCH -> {
                toggleSearchBar()
                true
            }
            MENU_READ_ALOUD -> {
                readAloud?.start()
                true
            }
            MENU_THEME -> {
                showReadingThemeDialog()
                true
            }
            MENU_INSPECT -> {
                toggleInspectPanel()
                true
            }
            MENU_SOURCE -> {
                startActivity(Intent(this, TextEditorActivity::class.java).apply { extraPath = path })
                true
            }
            MENU_BROWSER -> {
                val mime = if (isMhtml(path)) "multipart/related" else "text/html"
                val intent = path.fileProviderUri.createViewIntent(mime.asMimeType())
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .withChooser()
                startActivitySafe(intent)
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun showReadingThemeDialog() {
        val themes = HtmlReadingTheme.values()
        val titles = themes.map { getString(it.titleRes) }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.docx_menu_theme)
            .setSingleChoiceItems(titles, themes.indexOf(readingTheme)) { dialog, which ->
                setReadingTheme(themes[which])
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** A theme picked from the menu stays, for every HTML and MHTML page, whatever the system's mode. */
    private fun setReadingTheme(theme: HtmlReadingTheme) {
        readingTheme = theme
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_READING_THEME, theme.key)
            .apply()
        webView.setBackgroundColor(theme.backgroundColor?.let { Color.parseColor(it) } ?: Color.WHITE)
        applyReadingTheme()
    }

    private fun applyReadingTheme() {
        if (!this::webView.isInitialized) return
        webView.evaluateJavascript(readingTheme.script(), null)
    }

    private val HtmlReadingTheme.titleRes: Int
        get() = when (this) {
            HtmlReadingTheme.ORIGINAL -> R.string.om_html_theme_original
            HtmlReadingTheme.LIGHT -> R.string.docx_theme_day
            HtmlReadingTheme.SEPIA -> R.string.docx_theme_sepia
            HtmlReadingTheme.DARK -> R.string.docx_theme_night
            HtmlReadingTheme.AMOLED -> R.string.settings_hub_theme_amoled
        }

    override fun onDestroy() {
        readAloud?.shutdown()
        readAloud = null
        if (this::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "OMHtml"
        private const val MAX_REMOTE_BYTES = 20 * 1024 * 1024
        private const val MAX_CONSOLE_ENTRIES = 200
        private const val MENU_RELOAD = 1
        private const val MENU_SOURCE = 2
        private const val MENU_BROWSER = 3
        private const val MENU_INSPECT = 4
        private const val MENU_SEARCH = 5
        private const val MENU_READ_ALOUD = 6
        private const val MENU_THEME = 7
        private const val PREFS_NAME = "html_viewer_prefs"
        private const val KEY_READING_THEME = "reading_theme"
        private const val EXTRA_UNSAVED_PREVIEW_PATH = "me.zhanghai.android.files.extra.HTML_UNSAVED_PREVIEW_PATH"
        private const val EXTRA_BASE_DIR_URI = "me.zhanghai.android.files.extra.HTML_BASE_DIR_URI"

        val MHTML_EXTENSIONS = setOf("mht", "mhtm", "mhtml")
        val EXTENSIONS = setOf("html", "htm", "xhtml", "shtml", "mht", "mhtm", "mhtml")

        fun start(context: Context, path: Path) {
            context.startActivity(Intent(context, HtmlViewerActivity::class.java).apply { extraPath = path })
        }

        fun startPreview(context: Context, path: Path, previewFilePath: String, baseDirUri: String?) {
            context.startActivity(
                Intent(context, HtmlViewerActivity::class.java).apply {
                    extraPath = path
                    putExtra(EXTRA_UNSAVED_PREVIEW_PATH, previewFilePath)
                    if (baseDirUri != null) putExtra(EXTRA_BASE_DIR_URI, baseDirUri)
                }
            )
        }
    }
}
