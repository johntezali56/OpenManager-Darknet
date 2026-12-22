/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.applyEdgeToEdgeInsets
import me.zhanghai.android.files.ui.isUiAlive
import java.io.File

/**
 * Built-in Store and manager for `.omplugin` and `.omtheme` packages.
 * Supports multiple GitHub repositories (`registry.json` v1), SHA-256 verification,
 * permission preview before install, and local file import.
 */
class OmStoreActivity : AppActivity() {

    private lateinit var palette: OpenManagerPalette
    private lateinit var toolbar: MaterialToolbar
    private lateinit var tabInstalled: TextView
    private lateinit var tabStore: TextView
    private lateinit var tabRepos: TextView
    private lateinit var etSearch: EditText
    private lateinit var searchBox: View
    private lateinit var listContainer: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatus: TextView

    private var activeTab = TAB_INSTALLED
    private var repos: MutableList<String> = mutableListOf()
    private var catalogs: MutableMap<String, OmRegistry> = mutableMapOf()
    private var isBusy = false

    private val importPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) importFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = OpenManagerPalette.from(this)
        OmPluginManager.initialize(this)
        OmThemeManager.initialize(this)
        repos = OmExtensionStorage.loadRepos(filesDir).toMutableList()
        catalogs = OmExtensionStorage.loadCatalogCache(filesDir).toMutableMap()

        buildUi()
        render()

        // If a local file path was passed in, offer immediate validated install.
        intent.getStringExtra(EXTRA_INSTALL_PATH)?.let { path ->
            val file = File(path)
            if (file.isFile) confirmAndInstallLocalFile(file)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        toolbar = MaterialToolbar(this).apply {
            title = getString(R.string.om_ext_store_title)
            subtitle = getString(
                R.string.om_ext_perf_subtitle_format,
                OmPluginManager.lastLoadDurationMs,
                OmThemeManager.lastApplyDurationMs
            )
            setBackgroundColor(palette.toolbarBg)
            setTitleTextColor(palette.textPrimary)
            setSubtitleTextColor(palette.textSecondary)
            setNavigationIcon(R.drawable.arrow_back_icon_white_24dp)
            navigationIcon?.setTint(palette.iconTint)
            setNavigationOnClickListener { finish() }
            menu.add(Menu.NONE, MENU_IMPORT, 1, R.string.om_ext_import_file).apply {
                setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            }
            menu.add(Menu.NONE, MENU_ADD_REPO, 2, R.string.om_ext_add_repo).apply {
                setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            }
            menu.add(Menu.NONE, MENU_REFRESH, 3, R.string.om_ext_refresh).apply {
                setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            }
            overflowIcon?.setTint(palette.iconTint)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_IMPORT -> importPicker.launch(arrayOf("*/*"))
                    MENU_ADD_REPO -> showAddRepoDialog()
                    MENU_REFRESH -> refreshAllRepos()
                }
                true
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.cardBg)
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }

        val tabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabInstalled = makePill(getString(R.string.om_ext_tab_installed), true) {
            activeTab = TAB_INSTALLED
            updateTabs()
            render()
        }
        tabStore = makePill(getString(R.string.om_ext_tab_store), false) {
            activeTab = TAB_STORE
            updateTabs()
            render()
            if (catalogs.isEmpty() && !isBusy) refreshAllRepos()
        }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }
        tabRepos = makePill(getString(R.string.om_ext_tab_repos), false) {
            activeTab = TAB_REPOS
            updateTabs()
            render()
        }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) }

        tabsRow.addView(tabInstalled)
        tabsRow.addView(tabStore)
        tabsRow.addView(tabRepos)
        tabsScroll.addView(tabsRow)
        header.addView(tabsScroll)

        searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(palette.screenBg)
                cornerRadius = dp(10).toFloat()
                setStroke(1, palette.dividerLineColor)
            }
            setPadding(dp(10), dp(2), dp(10), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            etSearch = EditText(this@OmStoreActivity).apply {
                hint = getString(R.string.om_ext_search_hint)
                setSingleLine(true)
                background = null
                textSize = 14f
                setTextColor(palette.textPrimary)
                setHintTextColor(palette.textSecondary)
                setPadding(dp(2), dp(8), dp(2), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) = render()
                })
            }
            addView(etSearch)
        }
        header.addView(searchBox)

        tvStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(palette.textSecondary)
            setPadding(dp(14), dp(8), dp(14), dp(2))
            isVisible = false
        }

        val divider = View(this).apply {
            setBackgroundColor(palette.dividerLineColor)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        }

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(28))
        }
        val scroll = ScrollView(this).apply {
            addView(listContainer)
        }
        progressBar = ProgressBar(this).apply {
            isVisible = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        val bodyFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(scroll)
            addView(progressBar)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.screenBg)
            addView(toolbar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(header)
            addView(divider)
            addView(tvStatus)
            addView(bodyFrame)
        }
        setContentView(root)
        toolbar.applyEdgeToEdgeInsets(applyTop = true, applyHorizontal = true)
        listContainer.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        updateTabs()
    }

    private fun makePill(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            stylePill(this, selected)
            setOnClickListener { onClick() }
        }

    private fun stylePill(tv: TextView, selected: Boolean) {
        tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        tv.setTextColor(if (selected) palette.onAccentColor else palette.textPrimary)
        tv.background = GradientDrawable().apply {
            setColor(if (selected) palette.accentColor else palette.screenBg)
            cornerRadius = dp(10).toFloat()
            if (!selected) setStroke(1, palette.dividerLineColor)
        }
    }

    private fun updateTabs() {
        stylePill(tabInstalled, activeTab == TAB_INSTALLED)
        stylePill(tabStore, activeTab == TAB_STORE)
        stylePill(tabRepos, activeTab == TAB_REPOS)
        searchBox.isVisible = activeTab == TAB_STORE
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply {
            setColor(palette.cardBg)
            cornerRadius = dp(12).toFloat()
            setStroke(1, palette.dividerLineColor)
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }

    private fun render() {
        listContainer.removeAllViews()
        when (activeTab) {
            TAB_INSTALLED -> renderInstalled()
            TAB_STORE -> renderStore()
            TAB_REPOS -> renderRepos()
        }
    }

    private fun renderInstalled() {
        val plugins = OmPluginManager.installedPlugins()
        val themes = OmThemeManager.installedThemes()

        listContainer.addView(sectionHeader(getString(R.string.om_ext_section_plugins, plugins.size)))
        if (plugins.isEmpty()) {
            listContainer.addView(emptyCard(getString(R.string.om_ext_no_plugins)))
        } else {
            plugins.forEach { rec -> listContainer.addView(buildInstalledPluginCard(rec)) }
        }

        listContainer.addView(sectionHeader(getString(R.string.om_ext_section_themes, themes.size)))
        if (OmThemeManager.activeThemeId != null) {
            val resetBtn = makePill(getString(R.string.om_ext_reset_theme), false) {
                val ms = OmThemeManager.applyTheme(this, null)
                toast(getString(R.string.om_ext_theme_reset_ms, ms))
                recreateWithResult()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            listContainer.addView(resetBtn)
        }
        if (themes.isEmpty()) {
            listContainer.addView(emptyCard(getString(R.string.om_ext_no_themes)))
        } else {
            themes.forEach { rec -> listContainer.addView(buildInstalledThemeCard(rec)) }
        }
    }

    private fun buildInstalledPluginCard(rec: OmExtensionStorage.InstalledPluginRecord): View {
        val card = makeCard()
        val m = rec.manifest
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(TextView(this).apply {
            text = "${m.name}  v${m.version}"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
        })
        info.addView(TextView(this).apply {
            text = m.description.ifBlank { m.id }
            textSize = 12.5f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(2), dp(8), 0)
        })
        val toggle = SwitchCompat(this).apply {
            isChecked = rec.enabled
            setOnCheckedChangeListener { _, checked ->
                OmPluginManager.setEnabled(this@OmStoreActivity, m.id, checked)
                setResult(RESULT_OK)
            }
        }
        top.addView(info)
        top.addView(toggle)
        card.addView(top)

        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        meta.addView(TextView(this).apply {
            text = m.permissions.joinToString(" · ").ifEmpty { "no permissions" }
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.accentColor)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        meta.addView(makePill(getString(R.string.remove), false) {
            OmPluginManager.uninstall(this, m.id)
            setResult(RESULT_OK)
            render()
        })
        card.addView(meta)
        return card
    }

    private fun buildInstalledThemeCard(rec: OmExtensionStorage.InstalledThemeRecord): View {
        val card = makeCard()
        val m = rec.manifest
        val isActive = OmThemeManager.activeThemeId == m.id
        card.addView(TextView(this).apply {
            text = "${m.name}  v${m.version}" + if (isActive) " ✓" else ""
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
        })
        card.addView(TextView(this).apply {
            text = m.description.ifBlank { m.id }
            textSize = 12.5f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(2), 0, dp(8))
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val swatchColor = m.themeColors.accent ?: palette.accentColor
        row.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(swatchColor)
            }
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) }
        })
        row.addView(TextView(this).apply {
            text = getString(R.string.om_ext_theme_icons_format, m.mode, m.icons.size)
            textSize = 11.5f
            setTextColor(palette.textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(makePill(
            if (isActive) getString(R.string.om_ext_active) else getString(R.string.om_ext_apply),
            !isActive
        ) {
            if (!isActive) {
                val ms = OmThemeManager.applyTheme(this, m.id)
                toast(getString(R.string.om_ext_theme_applied_ms, m.name, ms))
                recreateWithResult()
            }
        })
        row.addView(makePill(getString(R.string.remove), false) {
            OmThemeManager.uninstall(this, m.id)
            recreateWithResult()
        }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6) })
        card.addView(row)
        return card
    }

    private fun renderStore() {
        val query = etSearch.text.toString()
        val allItems = catalogs.values.flatMap { it.items }.filter { it.matches(query) }
        if (allItems.isEmpty()) {
            listContainer.addView(emptyCard(getString(R.string.om_ext_store_empty)))
            listContainer.addView(makePill(getString(R.string.om_ext_refresh), true) { refreshAllRepos() })
            return
        }
        val installedPluginIds = OmPluginManager.installedPlugins().associate { it.manifest.id to it.manifest.version }
        val installedThemeIds = OmThemeManager.installedThemes().associate { it.manifest.id to it.manifest.version }
        for (item in allItems) {
            val installedVer = if (item.isPlugin) installedPluginIds[item.id] else installedThemeIds[item.id]
            val card = makeCard()
            card.addView(TextView(this).apply {
                val badge = if (item.isPlugin) "PLUGIN" else "THEME"
                text = "[$badge]  ${item.name}  v${item.version}"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.textPrimary)
            })
            card.addView(TextView(this).apply {
                text = item.description
                textSize = 12.5f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(3), 0, dp(6))
            })
            if (item.permissions.isNotEmpty()) {
                card.addView(TextView(this).apply {
                    text = getString(R.string.om_ext_permissions_format, item.permissions.joinToString(", "))
                    textSize = 11f
                    typeface = Typeface.MONOSPACE
                    setTextColor(palette.accentColor)
                    setPadding(0, 0, 0, dp(6))
                })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val kb = if (item.sizeBytes > 0) " · ${"%.1f".format(item.sizeBytes / 1024.0)} KB" else ""
            val verified = if (item.sha256 != null) " · SHA-256" else ""
            row.addView(TextView(this).apply {
                text = "${item.author}$kb$verified"
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val label = when {
                installedVer == null -> getString(R.string.install)
                installedVer == item.version -> getString(R.string.om_ext_reinstall)
                else -> getString(R.string.om_ext_update)
            }
            row.addView(makePill(label, installedVer != item.version) {
                confirmAndInstallRemoteItem(item)
            })
            card.addView(row)
            listContainer.addView(card)
        }
    }

    private fun renderRepos() {
        listContainer.addView(makePill(getString(R.string.om_ext_add_repo), true) {
            showAddRepoDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        })
        for (repoUrl in repos) {
            val card = makeCard()
            val reg = catalogs[repoUrl]
            card.addView(TextView(this).apply {
                text = reg?.name?.ifBlank { repoUrl } ?: repoUrl
                textSize = 14.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.textPrimary)
            })
            card.addView(TextView(this).apply {
                text = repoUrl
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(palette.textSecondary)
                setPadding(0, dp(2), 0, dp(6))
            })
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply {
                text = if (reg != null) getString(R.string.om_ext_repo_count_format, reg.items.size)
                else getString(R.string.om_ext_repo_not_loaded)
                textSize = 12f
                setTextColor(palette.accentColor)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(makePill(getString(R.string.remove), false) {
                repos.remove(repoUrl)
                catalogs.remove(repoUrl)
                OmExtensionStorage.saveRepos(filesDir, repos)
                OmExtensionStorage.saveCatalogCache(filesDir, catalogs)
                render()
            })
            card.addView(row)
            listContainer.addView(card)
        }
    }

    private fun confirmAndInstallRemoteItem(item: OmRegistryItem) {
        val perms = if (item.permissions.isEmpty()) getString(R.string.om_ext_no_permissions)
        else item.permissions.joinToString("\n• ", prefix = "• ")
        val shaNote = if (item.sha256 != null) "\n\nSHA-256: ${item.sha256.take(16)}…" else ""
        MaterialAlertDialogBuilder(this)
            .setTitle(item.name)
            .setMessage(getString(R.string.om_ext_install_confirm_format, item.version, item.author, perms) + shaNote)
            .setPositiveButton(R.string.install) { _, _ ->
                setBusy(true)
                lifecycleScope.launch {
                    val result = OmStoreClient.downloadAndInstall(this@OmStoreActivity, item, autoApplyTheme = true)
                    if (!isUiAlive) return@launch
                    setBusy(false)
                    result.onSuccess { ms ->
                        toast(getString(R.string.om_ext_installed_ms, item.name, ms))
                        if (!item.isPlugin) recreateWithResult() else {
                            setResult(RESULT_OK)
                            render()
                        }
                    }.onFailure { err ->
                        toast(getString(R.string.om_ext_install_failed_format, err.message ?: err.toString()))
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmAndInstallLocalFile(file: File) {
        lifecycleScope.launch {
            val preview = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = file.readBytes()
                    bytes to OmPackageSecurity.readPackage(bytes)
                }
            }
            if (!isUiAlive) return@launch
            preview.onFailure { err ->
                toast(getString(R.string.om_ext_install_failed_format, err.message ?: err.toString()))
            }.onSuccess { (bytes, pkg) ->
                val title = pkg.plugin?.name ?: pkg.theme!!.name
                val version = pkg.plugin?.version ?: pkg.theme!!.version
                val author = pkg.plugin?.author ?: pkg.theme!!.author
                val perms = pkg.plugin?.permissions.orEmpty().let {
                    if (it.isEmpty()) getString(R.string.om_ext_no_permissions)
                    else it.joinToString("\n• ", prefix = "• ")
                }
                MaterialAlertDialogBuilder(this@OmStoreActivity)
                    .setTitle(title)
                    .setMessage(getString(R.string.om_ext_install_confirm_format, version, author, perms))
                    .setPositiveButton(R.string.install) { _, _ ->
                        val start = System.nanoTime()
                        val res = if (pkg.plugin != null) {
                            OmPluginManager.installFromBytes(filesDir, bytes)
                        } else {
                            OmThemeManager.installFromBytes(filesDir, bytes, autoApply = true)
                        }
                        val ms = (System.nanoTime() - start) / 1_000_000L
                        res.onSuccess {
                            toast(getString(R.string.om_ext_installed_ms, title, ms))
                            if (pkg.theme != null) recreateWithResult() else {
                                setResult(RESULT_OK)
                                render()
                            }
                        }.onFailure { err ->
                            toast(getString(R.string.om_ext_install_failed_format, err.message ?: err.toString()))
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun importFromUri(uri: Uri) {
        setBusy(true)
        lifecycleScope.launch {
            val tempResult = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(cacheDir, "om_import_${System.currentTimeMillis()}.pkg")
                    contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    } ?: throw OmFormatException("Cannot open selected file")
                    tmp
                }
            }
            if (!isUiAlive) return@launch
            setBusy(false)
            tempResult.onSuccess { tmp ->
                confirmAndInstallLocalFile(tmp)
            }.onFailure { err ->
                toast(getString(R.string.om_ext_install_failed_format, err.message ?: err.toString()))
            }
        }
    }

    private fun showAddRepoDialog() {
        val input = EditText(this).apply {
            hint = "https://github.com/owner/repo"
            setSingleLine(true)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_ext_add_repo)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val raw = input.text.toString().trim()
                if (OmStoreClient.normalizeRegistryUrls(raw).isEmpty()) {
                    toast(getString(R.string.om_ext_invalid_repo))
                    return@setPositiveButton
                }
                if (raw !in repos) {
                    repos.add(raw)
                    OmExtensionStorage.saveRepos(filesDir, repos)
                }
                refreshAllRepos()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refreshAllRepos() {
        setBusy(true)
        lifecycleScope.launch {
            var errors = 0
            for (repoUrl in repos.toList()) {
                val res = OmStoreClient.fetchRegistry(repoUrl)
                res.onSuccess { reg -> catalogs[repoUrl] = reg }.onFailure { errors++ }
            }
            OmExtensionStorage.saveCatalogCache(filesDir, catalogs)
            if (!isUiAlive) return@launch
            setBusy(false)
            tvStatus.isVisible = errors > 0
            if (errors > 0) tvStatus.text = getString(R.string.om_ext_repo_errors_format, errors)
            render()
        }
    }

    private fun setBusy(busy: Boolean) {
        isBusy = busy
        progressBar.isVisible = busy
    }

    private fun sectionHeader(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(palette.accentColor)
        setPadding(dp(4), dp(8), dp(4), dp(6))
    }

    private fun emptyCard(message: String): TextView = TextView(this).apply {
        text = message
        textSize = 13.5f
        setTextColor(palette.textSecondary)
        setPadding(dp(16), dp(18), dp(16), dp(18))
        gravity = Gravity.CENTER
    }

    private fun recreateWithResult() {
        setResult(RESULT_OK)
        recreate()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val EXTRA_INSTALL_PATH = "om.ext.install_path"
        private const val TAB_INSTALLED = 0
        private const val TAB_STORE = 1
        private const val TAB_REPOS = 2
        private const val MENU_IMPORT = 1
        private const val MENU_ADD_REPO = 2
        private const val MENU_REFRESH = 3

        fun start(context: Context, installPath: String? = null) {
            val intent = Intent(context, OmStoreActivity::class.java)
            if (installPath != null) intent.putExtra(EXTRA_INSTALL_PATH, installPath)
            context.startActivity(intent)
        }
    }
}
