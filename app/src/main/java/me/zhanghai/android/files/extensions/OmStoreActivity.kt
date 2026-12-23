/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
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
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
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
 * Supports multi-item GitHub repositories (`registry.json` v1), category filters,
 * icon squares, screenshot detail previews, per-plugin settings (`settings` gear),
 * SHA-256 verification, permission previews, and local file import.
 */
class OmStoreActivity : AppActivity() {

    private lateinit var palette: OpenManagerPalette
    private lateinit var toolbar: MaterialToolbar
    private lateinit var tabInstalled: TextView
    private lateinit var tabStore: TextView
    private lateinit var tabRepos: TextView
    private lateinit var etSearch: EditText
    private lateinit var searchBox: View
    private lateinit var categoryScroll: HorizontalScrollView
    private lateinit var categoryRow: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatus: TextView

    private var activeTab = TAB_INSTALLED
    private var selectedCategory = CATEGORY_ALL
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

        val tabsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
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

        categoryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        categoryScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            addView(categoryRow)
        }
        header.addView(categoryScroll)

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
        val scroll = ScrollView(this).apply { addView(listContainer) }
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
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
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
        categoryScroll.isVisible = activeTab == TAB_STORE
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = GradientDrawable().apply {
            setColor(palette.cardBg)
            cornerRadius = dp(14).toFloat()
            setStroke(1, palette.dividerLineColor)
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }

    private fun makeIconSquare(
        sizeDp: Int,
        localFile: File?,
        remoteUrl: String?,
        fallbackColor: Int,
        fallbackRes: Int
    ): ImageView {
        val px = dp(sizeDp)
        val iv = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(px, px).apply { marginEnd = dp(12) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply {
                setColor(fallbackColor)
                cornerRadius = dp(12).toFloat()
                setStroke(1, palette.dividerLineColor)
            }
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setImageResource(fallbackRes)
            setColorFilter(palette.accentColor)
        }
        val localBmp = localFile?.let { OmMediaCache.loadLocal(it, px * 2) }
        if (localBmp != null) {
            iv.setPadding(0, 0, 0, 0)
            iv.clearColorFilter()
            iv.setImageBitmap(localBmp)
        } else if (remoteUrl != null) {
            iv.tag = remoteUrl
            lifecycleScope.launch {
                val bmp = OmMediaCache.loadRemote(this@OmStoreActivity, remoteUrl, px * 2)
                if (bmp != null && isUiAlive && iv.tag == remoteUrl) {
                    iv.setPadding(0, 0, 0, 0)
                    iv.clearColorFilter()
                    iv.setImageBitmap(bmp)
                }
            }
        }
        return iv
    }

    private fun makeSettingsGearButton(onClick: () -> Unit): ImageButton = ImageButton(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(6) }
        setImageResource(R.drawable.settings_icon_white_24dp)
        setColorFilter(palette.iconTint)
        background = GradientDrawable().apply {
            setColor(palette.screenBg)
            cornerRadius = dp(10).toFloat()
            setStroke(1, palette.dividerLineColor)
        }
        contentDescription = getString(R.string.om_ext_plugin_settings)
        setPadding(dp(7), dp(7), dp(7), dp(7))
        setOnClickListener { onClick() }
    }

    private fun renderCategoryChips(allItems: List<OmRegistryItem>) {
        categoryRow.removeAllViews()
        val categories = LinkedHashSet<String>()
        categories.add(CATEGORY_ALL)
        categories.add("Plugins")
        categories.add("Themes")
        allItems.forEach { if (it.category.isNotBlank()) categories.add(it.category) }
        if (selectedCategory !in categories) selectedCategory = CATEGORY_ALL
        for (cat in categories) {
            val label = if (cat == CATEGORY_ALL) getString(R.string.om_ext_cat_all) else cat
            val chip = makePill(label, selectedCategory == cat) {
                selectedCategory = cat
                render()
            }.apply {
                if (categoryRow.childCount > 0) {
                    (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
                }
            }
            categoryRow.addView(chip)
        }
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
            listContainer.addView(makePill(getString(R.string.om_ext_reset_theme), false) {
                val ms = OmThemeManager.applyTheme(this, null)
                toast(getString(R.string.om_ext_theme_reset_ms, ms))
                recreateWithResult()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            })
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
        val catalogItem = findCatalogItem(m.id, true)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconView = makeIconSquare(
            52,
            OmPluginManager.localIconFile(this, m.id),
            catalogItem?.iconUrl,
            palette.screenBg,
            R.drawable.ic_perf_bolt_24dp
        ).apply { setOnClickListener { showPluginDetailDialog(rec, catalogItem) } }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { showPluginDetailDialog(rec, catalogItem) }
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
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(palette.textSecondary)
            setPadding(0, dp(2), dp(6), 0)
        })
        top.addView(iconView)
        top.addView(info)
        if (m.settings.isNotEmpty()) {
            top.addView(makeSettingsGearButton { showPluginSettingsDialog(rec) })
        }
        top.addView(SwitchCompat(this).apply {
            isChecked = rec.enabled
            setOnCheckedChangeListener { _, checked ->
                OmPluginManager.setEnabled(this@OmStoreActivity, m.id, checked)
                setResult(RESULT_OK)
            }
        })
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
        val catalogItem = findCatalogItem(m.id, false)
        val isActive = OmThemeManager.activeThemeId == m.id
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val themeIconFile = File(OmExtensionStorage.themeDir(filesDir, m.id), "icon.png").takeIf { it.isFile }
        val swatchColor = m.themeColors.accent ?: palette.accentColor
        val iconView = makeIconSquare(
            52,
            themeIconFile,
            catalogItem?.iconUrl,
            swatchColor,
            R.drawable.ic_apps_white_24dp
        ).apply {
            if (themeIconFile == null && catalogItem?.iconUrl == null) setColorFilter(0xFFFFFFFF.toInt())
            setOnClickListener { showThemeDetailDialog(rec, catalogItem) }
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { showThemeDetailDialog(rec, catalogItem) }
        }
        info.addView(TextView(this).apply {
            text = "${m.name}  v${m.version}" + if (isActive) " ✓" else ""
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
        })
        info.addView(TextView(this).apply {
            text = m.description.ifBlank { m.id }
            textSize = 12.5f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(palette.textSecondary)
            setPadding(0, dp(2), dp(6), 0)
        })
        top.addView(iconView)
        top.addView(info)
        card.addView(top)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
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
        val rawAll = catalogs.values.flatMap { it.items }
        renderCategoryChips(rawAll)
        val query = etSearch.text.toString()
        val allItems = rawAll.filter { item ->
            val matchesCat = when (selectedCategory) {
                CATEGORY_ALL -> true
                "Plugins" -> item.isPlugin
                "Themes" -> !item.isPlugin
                else -> item.category.equals(selectedCategory, ignoreCase = true)
            }
            matchesCat && item.matches(query)
        }
        if (allItems.isEmpty()) {
            listContainer.addView(emptyCard(getString(R.string.om_ext_store_empty)))
            listContainer.addView(makePill(getString(R.string.om_ext_refresh), true) { refreshAllRepos() })
            return
        }
        val installedPlugins = OmPluginManager.installedPlugins().associateBy { it.manifest.id }
        val installedThemes = OmThemeManager.installedThemes().associateBy { it.manifest.id }
        for (item in allItems) {
            val installedPlugin = if (item.isPlugin) installedPlugins[item.id] else null
            val installedTheme = if (!item.isPlugin) installedThemes[item.id] else null
            val installedVer = installedPlugin?.manifest?.version ?: installedTheme?.manifest?.version
            val card = makeCard()
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val localIcon = installedPlugin?.let { OmPluginManager.localIconFile(this, it.manifest.id) }
                ?: installedTheme?.let {
                    File(OmExtensionStorage.themeDir(filesDir, it.manifest.id), "icon.png").takeIf { f -> f.isFile }
                }
            val iconView = makeIconSquare(
                54,
                localIcon,
                item.iconUrl,
                palette.screenBg,
                if (item.isPlugin) R.drawable.ic_perf_bolt_24dp else R.drawable.ic_apps_white_24dp
            ).apply { setOnClickListener { showStoreItemDetailDialog(item, installedPlugin) } }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { showStoreItemDetailDialog(item, installedPlugin) }
            }
            info.addView(TextView(this).apply {
                text = "${item.name}  v${item.version}"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.textPrimary)
            })
            info.addView(TextView(this).apply {
                text = item.displayCategory + if (item.author.isNotBlank()) " · ${item.author}" else ""
                textSize = 11.5f
                setTextColor(palette.accentColor)
                setPadding(0, dp(1), 0, dp(2))
            })
            info.addView(TextView(this).apply {
                text = item.description
                textSize = 12.5f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(palette.textSecondary)
            })
            top.addView(iconView)
            top.addView(info)
            card.addView(top)

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, 0)
            }
            val kb = if (item.sizeBytes > 0) "${"%.1f".format(item.sizeBytes / 1024.0)} KB" else ""
            val verified = if (item.sha256 != null) "SHA-256" else ""
            val metaText = listOfNotNull(
                kb.ifEmpty { null },
                verified.ifEmpty { null },
                if (item.screenshots.isNotEmpty()) getString(R.string.om_ext_has_screenshots) else null
            ).joinToString(" · ")
            row.addView(TextView(this).apply {
                text = metaText
                textSize = 11f
                setTextColor(palette.textSecondary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (installedPlugin != null && installedPlugin.manifest.settings.isNotEmpty()) {
                row.addView(makeSettingsGearButton { showPluginSettingsDialog(installedPlugin) })
            }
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

    private fun showStoreItemDetailDialog(
        item: OmRegistryItem,
        installedPlugin: OmExtensionStorage.InstalledPluginRecord?
    ) {
        val localIcon = installedPlugin?.let { OmPluginManager.localIconFile(this, it.manifest.id) }
        val perms = if (item.permissions.isEmpty()) getString(R.string.om_ext_no_permissions)
        else item.permissions.joinToString("\n• ", prefix = "• ")
        showDetailDialog(
            title = item.name,
            subtitle = "v${item.version} · ${item.author} · ${item.displayCategory}",
            description = item.description,
            permissionsText = perms,
            sha256 = item.sha256,
            sizeBytes = item.sizeBytes,
            localIcon = localIcon,
            iconUrl = item.iconUrl,
            screenshots = item.screenshots,
            isPlugin = item.isPlugin,
            settingsRecord = installedPlugin,
            primaryLabel = if (installedPlugin != null) getString(R.string.om_ext_reinstall) else getString(R.string.install),
            onPrimary = { confirmAndInstallRemoteItem(item) }
        )
    }

    private fun showPluginDetailDialog(
        rec: OmExtensionStorage.InstalledPluginRecord,
        catalogItem: OmRegistryItem?
    ) {
        val m = rec.manifest
        val perms = if (m.permissions.isEmpty()) getString(R.string.om_ext_no_permissions)
        else m.permissions.joinToString("\n• ", prefix = "• ")
        val shots = (m.screenshots + catalogItem?.screenshots.orEmpty()).distinct()
        showDetailDialog(
            title = m.name,
            subtitle = "v${m.version} · ${m.author} · ${m.category.ifBlank { "Plugins" }}",
            description = m.description,
            permissionsText = perms,
            sha256 = rec.sha256,
            sizeBytes = catalogItem?.sizeBytes ?: 0L,
            localIcon = OmPluginManager.localIconFile(this, m.id),
            iconUrl = catalogItem?.iconUrl,
            screenshots = shots,
            isPlugin = true,
            settingsRecord = rec,
            primaryLabel = if (m.settings.isNotEmpty()) getString(R.string.om_ext_plugin_settings) else null,
            onPrimary = if (m.settings.isNotEmpty()) ({ showPluginSettingsDialog(rec) }) else null
        )
    }

    private fun showThemeDetailDialog(
        rec: OmExtensionStorage.InstalledThemeRecord,
        catalogItem: OmRegistryItem?
    ) {
        val m = rec.manifest
        val themeIcon = File(OmExtensionStorage.themeDir(filesDir, m.id), "icon.png").takeIf { it.isFile }
        val isActive = OmThemeManager.activeThemeId == m.id
        showDetailDialog(
            title = m.name,
            subtitle = "v${m.version} · ${m.author} · ${getString(R.string.om_ext_theme_icons_format, m.mode, m.icons.size)}",
            description = m.description,
            permissionsText = getString(R.string.om_ext_no_permissions),
            sha256 = rec.sha256,
            sizeBytes = catalogItem?.sizeBytes ?: 0L,
            localIcon = themeIcon,
            iconUrl = catalogItem?.iconUrl,
            screenshots = catalogItem?.screenshots.orEmpty(),
            isPlugin = false,
            settingsRecord = null,
            primaryLabel = if (isActive) null else getString(R.string.om_ext_apply),
            onPrimary = if (isActive) null else ({
                val ms = OmThemeManager.applyTheme(this, m.id)
                toast(getString(R.string.om_ext_theme_applied_ms, m.name, ms))
                recreateWithResult()
            })
        )
    }

    private fun showDetailDialog(
        title: String,
        subtitle: String,
        description: String,
        permissionsText: String,
        sha256: String?,
        sizeBytes: Long,
        localIcon: File?,
        iconUrl: String?,
        screenshots: List<String>,
        isPlugin: Boolean,
        settingsRecord: OmExtensionStorage.InstalledPluginRecord?,
        primaryLabel: String?,
        onPrimary: (() -> Unit)?
    ) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            makeIconSquare(
                60, localIcon, iconUrl, palette.screenBg,
                if (isPlugin) R.drawable.ic_perf_bolt_24dp else R.drawable.ic_apps_white_24dp
            )
        )
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = title
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
        })
        titleCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 12.5f
            setTextColor(palette.accentColor)
        })
        header.addView(titleCol)
        body.addView(header)

        body.addView(TextView(this).apply {
            text = description
            textSize = 14f
            setTextColor(palette.textPrimary)
            setPadding(0, dp(12), 0, dp(10))
        })

        if (screenshots.isNotEmpty()) {
            body.addView(sectionHeader(getString(R.string.om_ext_screenshots_title)))
            val galleryScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val galleryRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (shotUrl in screenshots) {
                val frame = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(240), dp(150)).apply { marginEnd = dp(10) }
                    background = GradientDrawable().apply {
                        setColor(palette.screenBg)
                        cornerRadius = dp(12).toFloat()
                        setStroke(1, palette.dividerLineColor)
                    }
                    clipToOutline = true
                }
                val img = ImageView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                val spinner = ProgressBar(this).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)
                }
                frame.addView(img)
                frame.addView(spinner)
                galleryRow.addView(frame)
                lifecycleScope.launch {
                    val bmp = OmMediaCache.loadRemote(this@OmStoreActivity, shotUrl, 960)
                    if (!isUiAlive) return@launch
                    spinner.isVisible = false
                    if (bmp != null) {
                        img.setImageBitmap(bmp)
                        frame.setOnClickListener { showFullscreenImage(title, bmp) }
                    }
                }
            }
            galleryScroll.addView(galleryRow)
            body.addView(galleryScroll)
        }

        body.addView(sectionHeader(getString(R.string.om_ext_permissions_header)))
        body.addView(TextView(this).apply {
            text = permissionsText
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.textSecondary)
        })

        val extra = buildList {
            if (sizeBytes > 0) add("${"%.1f".format(sizeBytes / 1024.0)} KB")
            if (!sha256.isNullOrBlank()) add("SHA-256: $sha256")
        }.joinToString("\n")
        if (extra.isNotEmpty()) {
            body.addView(TextView(this).apply {
                text = extra
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextColor(palette.textSecondary)
                setPadding(0, dp(10), 0, 0)
            })
        }

        val builder = MaterialAlertDialogBuilder(this)
            .setView(ScrollView(this).apply { addView(body) })
            .setNegativeButton(R.string.close, null)
        if (primaryLabel != null && onPrimary != null) {
            builder.setPositiveButton(primaryLabel) { _, _ -> onPrimary() }
        }
        if (settingsRecord != null && settingsRecord.manifest.settings.isNotEmpty() && primaryLabel != getString(R.string.om_ext_plugin_settings)) {
            builder.setNeutralButton(R.string.om_ext_plugin_settings) { _, _ ->
                showPluginSettingsDialog(settingsRecord)
            }
        }
        builder.show()
    }

    private fun showFullscreenImage(title: String, bitmap: Bitmap) {
        val img = ImageView(this).apply {
            setImageBitmap(bitmap)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(img)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun showPluginSettingsDialog(rec: OmExtensionStorage.InstalledPluginRecord) {
        val m = rec.manifest
        if (m.settings.isEmpty()) return
        val current = OmPluginManager.settingsFor(m.id).toMutableMap()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }
        val readers = LinkedHashMap<String, () -> String>()
        for (def in m.settings) {
            val label = TextView(this).apply {
                text = def.title
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.textPrimary)
                setPadding(0, dp(10), 0, dp(2))
            }
            form.addView(label)
            if (def.description.isNotBlank()) {
                form.addView(TextView(this).apply {
                    text = def.description
                    textSize = 12f
                    setTextColor(palette.textSecondary)
                })
            }
            val value = current[def.key] ?: def.defaultValue
            when (def.type) {
                OmSettingType.BOOL -> {
                    val sw = SwitchCompat(this).apply {
                        isChecked = value.equals("true", ignoreCase = true)
                    }
                    form.addView(sw)
                    readers[def.key] = { if (sw.isChecked) "true" else "false" }
                }
                OmSettingType.SELECT -> {
                    val rg = RadioGroup(this)
                    val optIds = LinkedHashMap<Int, String>()
                    for (opt in def.options) {
                        val rb = RadioButton(this).apply {
                            id = View.generateViewId()
                            text = opt
                            setTextColor(palette.textPrimary)
                            isChecked = (opt == value)
                        }
                        optIds[rb.id] = opt
                        rg.addView(rb)
                    }
                    form.addView(rg)
                    readers[def.key] = { optIds[rg.checkedRadioButtonId] ?: def.defaultValue }
                }
                else -> {
                    val et = EditText(this).apply {
                        setText(value)
                        setSingleLine(true)
                        setTextColor(palette.textPrimary)
                        setHintTextColor(palette.textSecondary)
                        if (def.type == OmSettingType.INT) {
                            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                        }
                    }
                    form.addView(et)
                    readers[def.key] = { et.text.toString().trim() }
                }
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("${m.name} · ${getString(R.string.om_ext_plugin_settings)}")
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(R.string.save) { _, _ ->
                val saved = readers.mapValues { (_, getter) -> getter() }
                OmPluginManager.saveSettings(this, m.id, saved)
                if (m.actions.any { it.runner.kind == OmRunnerKind.HTTP_TRANSLATE }) {
                    saved["default_lang"]?.takeIf { it.isNotBlank() }?.let { OmTranslateLanguages.save(this, it) }
                }
                toast(getString(R.string.om_ext_settings_saved))
            }
            .setNeutralButton(getString(R.string.om_ext_settings_reset)) { _, _ ->
                OmPluginManager.saveSettings(this, m.id, emptyMap())
                toast(getString(R.string.om_ext_settings_saved))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun findCatalogItem(id: String, isPlugin: Boolean): OmRegistryItem? =
        catalogs.values.asSequence()
            .flatMap { it.items.asSequence() }
            .firstOrNull { it.id == id && it.isPlugin == isPlugin }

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
        private const val CATEGORY_ALL = "__all__"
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
