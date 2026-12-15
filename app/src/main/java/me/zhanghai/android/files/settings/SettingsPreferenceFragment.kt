/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.settings

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.SimpleItemAnimator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.BuildConfig
import me.zhanghai.android.files.R
import me.zhanghai.android.files.provider.root.DeadManProtectionManager
import me.zhanghai.android.files.provider.root.DeadManProtectedRulesDialogFragment
import me.zhanghai.android.files.provider.root.DfrootProtectedFilesDialogFragment
import me.zhanghai.android.files.theme.custom.CustomThemeHelper
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.theme.custom.ThemeColor
import me.zhanghai.android.files.theme.night.NightMode
import me.zhanghai.android.files.theme.night.NightModeHelper
import me.zhanghai.android.files.ui.PreferenceFragmentCompat
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.util.createIntent
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.startActivitySafe
import me.zhanghai.android.files.util.valueCompat

class SettingsPreferenceFragment : PreferenceFragmentCompat() {
    private lateinit var localePreference: LocalePreference
    private val defaultVisibilityMap = LinkedHashMap<Preference, Boolean>()
    private var isUpdatingThemePreset = false
    /** Last seen Ultra RAM state; null until the first (initial) value arrives. */
    private var lastVisualPerf: Boolean? = null

    /** The gallery (any image app) for the custom background. */
    private val pickBackground = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) changeBackground { CustomBackground.setImage(it, uri) } }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) performBackupExport(uri) }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) performBackupImport(uri) }

    override fun onCreatePreferencesFix(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.settings)

        SettingsIconHelper.applyIconsToScreen(
            requireContext(),
            preferenceScreen,
            OpenManagerPalette.from(requireContext())
        )
        captureDefaultVisibility(preferenceScreen)
        updateVisualPerfSummary(Settings.VISUAL_PERFORMANCE_MODE.valueCompat)

        localePreference = preferenceScreen.findPreference(getString(R.string.pref_key_locale))!!
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            localePreference.setApplicationLocalesPre33 = { locales ->
                val activity = requireActivity() as SettingsActivity
                activity.setApplicationLocalesPre33(locales)
            }
        }

        findPreference<AppearancePerformanceHubPreference>("key_appearance_performance_hub")?.apply {
            onThemePresetSelected = ::applyThemePreset
            onAccentClicked = {
                findPreference<Preference>(getString(R.string.pref_key_theme_color))?.performClick()
            }
            onThumbnailModeSelected = { mode ->
                val thumbPref = findPreference<ListPreference>(
                    getString(R.string.pref_key_thumbnail_load_mode)
                )
                thumbPref?.value = mode
                Settings.THUMBNAIL_LOAD_MODE.putValue(mode)
                refreshState()
            }
            onVisualPerformanceToggled = { enabled ->
                val perfPref = findPreference<SwitchPreferenceCompat>(
                    getString(R.string.pref_key_visual_performance_mode)
                )
                perfPref?.isChecked = enabled
                Settings.VISUAL_PERFORMANCE_MODE.putValue(enabled)
                refreshState()
            }
        }

        setUpCustomBackground()

        findPreference<Preference>(getString(R.string.pref_key_bottom_bar_long_press))?.setOnPreferenceClickListener {
            me.zhanghai.android.files.filelist.BottomBarLongPress.showEditor(requireActivity())
            true
        }

        // Text editor: the same settings as the editor's own preferences dialog.
        findPreference<Preference>(getString(R.string.pref_key_editor_selection_menu))?.let { pref ->
            pref.summary = me.zhanghai.android.files.viewer.text.OmTextActionWindow.summary(requireContext())
            pref.setOnPreferenceClickListener {
                me.zhanghai.android.files.viewer.text.OmTextActionWindow.showCustomizeDialog(requireContext()) {
                    pref.summary = me.zhanghai.android.files.viewer.text.OmTextActionWindow.summary(requireContext())
                }
                true
            }
        }
        findPreference<Preference>(getString(R.string.pref_key_editor_part_size))?.let { pref ->
            refreshEditorPartSizeSummary(pref)
            pref.setOnPreferenceClickListener {
                val ctx = requireContext()
                val sizes = me.zhanghai.android.files.viewer.text.TextFilePages.PART_SIZES
                val current = sizes.indexOf(me.zhanghai.android.files.viewer.text.TextEditorSettings.getPartSize(ctx))
                com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.om_text_editor_part_size)
                    .setSingleChoiceItems(
                        sizes.map { android.text.format.Formatter.formatShortFileSize(ctx, it) }.toTypedArray(),
                        current
                    ) { dialog, which ->
                        me.zhanghai.android.files.viewer.text.TextEditorSettings.setPartSize(ctx, sizes[which])
                        refreshEditorPartSizeSummary(pref)
                        dialog.dismiss()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
        }

        findPreference<Preference>(getString(R.string.pref_key_install_shizuku))?.setOnPreferenceClickListener {
            me.zhanghai.android.files.provider.root.ShizukuManager.openShizukuApp(requireContext())
            true
        }

        findPreference<Preference>(getString(R.string.pref_key_shizuku_diagnosis))?.setOnPreferenceClickListener {
            ShizukuDiagnosis.show(requireActivity())
            true
        }

        findPreference<Preference>(getString(R.string.pref_key_check_for_update))?.setOnPreferenceClickListener {
            me.zhanghai.android.files.update.UpdateChecker.checkUpdate(requireActivity(), isManual = true) {
                if (isAdded) {
                    refreshUpdateCheckSummary()
                }
            }
            true
        }
        // Hold: how often the app looks for updates by itself (every opening, every 2 days…).
        findPreference<LongClickPreference>(getString(R.string.pref_key_check_for_update))?.onLongClick = {
            me.zhanghai.android.files.update.UpdateChecker.showFrequencyDialog(requireActivity()) {
                if (isAdded) refreshUpdateCheckSummary()
            }
        }
        refreshUpdateCheckSummary()

        findPreference<Preference>(getString(R.string.pref_key_view_error_logs))?.setOnPreferenceClickListener {
            val logsDir = me.zhanghai.android.files.app.CrashHandler.ensureLogsDirectory()
                ?: java.io.File("/storage/emulated/0/OM2/logs")
            if (!logsDir.exists()) {
                logsDir.mkdirs()
            }
            val intent = me.zhanghai.android.files.filelist.FileListActivity.createViewIntent(
                java8.nio.file.Paths.get(logsDir.absolutePath)
            )
            requireContext().startActivitySafe(intent)
            true
        }

        findPreference<Preference>(getString(R.string.pref_key_about_settings))?.let { pref ->
            pref.summary = "OpenManager v${me.zhanghai.android.files.BuildConfig.VERSION_NAME}"
            pref.setOnPreferenceClickListener {
                requireContext().startActivitySafe(me.zhanghai.android.files.about.AboutActivity::class.createIntent())
                true
            }
        }

        // Every open source project OpenManager uses, Material Files among them.
        findPreference<Preference>(getString(R.string.pref_key_acknowledgement))?.setOnPreferenceClickListener {
            me.zhanghai.android.files.ui.LicensesDialogFragment.show(this)
            true
        }

        findPreference<Preference>(getString(R.string.pref_key_user_agreement))?.setOnPreferenceClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_user_agreement_title)
                .setMessage(R.string.om_user_agreement_message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            true
        }

        findPreference<Preference>(getString(R.string.pref_key_cloud_backup))?.setOnPreferenceClickListener {
            runCatching {
                exportBackupLauncher.launch(SettingsBackupHelper.defaultBackupFileName())
            }.onFailure { err ->
                showToast(getString(R.string.settings_backup_save_error_format, err.message ?: "SAF"))
            }
            true
        }

        findPreference<Preference>(getString(R.string.pref_key_cloud_restore))?.setOnPreferenceClickListener {
            runCatching {
                importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }.onFailure {
                showToast(R.string.activity_not_found)
            }
            true
        }

        // 3.5.8: the launcher icon switches the enabled launcher alias.
        findPreference<androidx.preference.Preference>(getString(R.string.pref_key_launcher_icon))
            ?.setOnPreferenceChangeListener { _, newValue ->
                LauncherIcons.apply(requireContext().applicationContext, newValue as? String)
                true
            }

        findPreference<SwitchPreferenceCompat>(getString(R.string.pref_key_move_to_recycle_bin_on_delete))
            ?.setOnPreferenceChangeListener { _, newValue ->
                val isEnabled = newValue as Boolean
                Settings.ENABLE_RECYCLE_BIN.putValue(isEnabled)
                true
            }

        val dfrootPref = findPreference<SwitchPreferenceCompat>(
            getString(R.string.pref_key_dead_man_dfroot_protection)
        )
        dfrootPref?.setOnPreferenceChangeListener { preference, newValue ->
            val willEnable = newValue as Boolean
            if (!willEnable) {
                if (DeadManProtectionManager.hasWaitedCountdown) {
                    DeadManProtectionManager.hasWaitedCountdown = false
                    DeadManProtectionManager.recordExplicitlyDisabled(requireContext(), true)
                    true
                } else {
                    showDisableDfrootWarningDialog(preference as SwitchPreferenceCompat)
                    false
                }
            } else {
                DeadManProtectionManager.recordExplicitlyDisabled(requireContext(), false)
                true
            }
        }

        findPreference<Preference>(
            getString(R.string.pref_key_dead_man_dfroot_protected_files)
        )?.setOnPreferenceClickListener {
            DfrootProtectedFilesDialogFragment.show(this)
            true
        }

        val rootProtectionPref = findPreference<SwitchPreferenceCompat>(
            getString(R.string.pref_key_dead_man_root_protection)
        )
        rootProtectionPref?.setOnPreferenceChangeListener { preference, newValue ->
            val willEnable = newValue as Boolean
            if (!willEnable) {
                if (DeadManProtectionManager.hasWaitedDeadManCountdown) {
                    DeadManProtectionManager.hasWaitedDeadManCountdown = false
                    DeadManProtectionManager.recordDeadManExplicitlyDisabled(requireContext(), true)
                    true
                } else {
                    showDisableDeadManWarningDialog(preference as SwitchPreferenceCompat)
                    false
                }
            } else {
                DeadManProtectionManager.recordDeadManExplicitlyDisabled(requireContext(), false)
                true
            }
        }

        findPreference<Preference>(
            getString(R.string.pref_key_dead_man_root_rules)
        )?.setOnPreferenceClickListener {
            DeadManProtectedRulesDialogFragment.show(this)
            true
        }
    }

    private fun captureDefaultVisibility(group: PreferenceGroup) {
        for (i in 0 until group.preferenceCount) {
            val child = group.getPreference(i)
            if (child.key == "key_search_empty_state") continue
            defaultVisibilityMap[child] = child.isVisible
            if (child is PreferenceGroup) {
                captureDefaultVisibility(child)
            }
        }
    }

    private fun applyThemePreset(preset: SettingsUiLogic.ThemeQuickPreset) {
        val targetNightMode = when (preset) {
            SettingsUiLogic.ThemeQuickPreset.LIGHT -> NightMode.OFF
            SettingsUiLogic.ThemeQuickPreset.DARK -> NightMode.ON
            SettingsUiLogic.ThemeQuickPreset.AMOLED -> NightMode.ON
            SettingsUiLogic.ThemeQuickPreset.SYSTEM -> NightMode.FOLLOW_SYSTEM
        }
        val targetBlack = (preset == SettingsUiLogic.ThemeQuickPreset.AMOLED)
        val currentNight = Settings.NIGHT_MODE.valueCompat
        val currentBlack = Settings.BLACK_NIGHT_MODE.valueCompat
        if (currentNight == targetNightMode && currentBlack == targetBlack) return

        val nightModePref = findPreference<ListPreference>(getString(R.string.pref_key_night_mode))
        val blackPref = findPreference<SwitchPreferenceCompat>(getString(R.string.pref_key_black_night_mode))

        isUpdatingThemePreset = true
        try {
            if (currentBlack != targetBlack) {
                blackPref?.isChecked = targetBlack
                Settings.BLACK_NIGHT_MODE.putValue(targetBlack)
            }
            if (currentNight != targetNightMode) {
                nightModePref?.value = targetNightMode.ordinal.toString()
                Settings.NIGHT_MODE.putValue(targetNightMode)
            }
        } finally {
            isUpdatingThemePreset = false
        }
        NightModeHelper.sync()
        CustomThemeHelper.sync()
        // The look may already match (e.g. "System" while the system is dark and the black
        // background is on): the screen is not recreated, so mark the new choice right away.
        refreshHub()
    }

    /**
     * Settings > Appearance > Background image: pick, darken, blur, restore. The work is done
     * once here, on a worker thread (CustomBackground); the main screen only shows the result.
     */
    private fun setUpCustomBackground() {
        findPreference<Preference>("key_custom_background")?.setOnPreferenceClickListener {
            try {
                pickBackground.launch("image/*")
            } catch (_: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(
                    requireContext(), R.string.settings_custom_background_failed, android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            true
        }
        for (key in listOf(CustomBackground.KEY_DIM, CustomBackground.KEY_BLUR)) {
            findPreference<androidx.preference.SeekBarPreference>(key)?.setOnPreferenceChangeListener { _, _ ->
                // Saved before the work runs (the listener sees the value before it is stored).
                view?.post { changeBackground { CustomBackground.process(it) } }
                true
            }
        }
        findPreference<Preference>("key_custom_background_restore")?.setOnPreferenceClickListener {
            CustomBackground.restore(requireContext())
            refreshCustomBackgroundPrefs()
            true
        }
        refreshCustomBackgroundPrefs()
    }

    private fun changeBackground(work: (android.content.Context) -> Boolean) {
        val context = requireContext().applicationContext
        findPreference<Preference>("key_custom_background")?.setSummary(R.string.settings_custom_background_working)
        viewLifecycleOwnerLiveData.value?.lifecycleScope?.launch {
            val ok = withContext(kotlinx.coroutines.Dispatchers.IO) { work(context) }
            if (!isAdded) return@launch
            if (!ok) {
                android.widget.Toast.makeText(
                    requireContext(), R.string.settings_custom_background_failed, android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            refreshCustomBackgroundPrefs()
        } ?: Thread { work(context) }.start()
    }

    private fun refreshCustomBackgroundPrefs() {
        val set = CustomBackground.isSet(requireContext())
        findPreference<Preference>("key_custom_background")?.setSummary(
            if (set) R.string.settings_custom_background_summary_set else R.string.settings_custom_background_summary_default
        )
        for (key in listOf(CustomBackground.KEY_DIM, CustomBackground.KEY_BLUR, "key_custom_background_restore")) {
            findPreference<Preference>(key)?.isVisible = set
        }
    }

    private fun refreshHub() {
        findPreference<AppearancePerformanceHubPreference>("key_appearance_performance_hub")?.refreshState()
    }

    fun filterPreferences(rawQuery: String) {
        val normalized = SettingsUiLogic.normalizeQuery(rawQuery)
        val screen = preferenceScreen ?: return
        val emptyPref = findPreference<Preference>("key_search_empty_state")
        if (normalized.isEmpty()) {
            for ((pref, visible) in defaultVisibilityMap) {
                pref.isVisible = visible
            }
            emptyPref?.isVisible = false
            refreshCustomBackgroundPrefs()
            return
        }
        var totalMatches = 0
        for (i in 0 until screen.preferenceCount) {
            val top = screen.getPreference(i)
            if (top.key == "key_search_empty_state") continue
            if (top is PreferenceGroup) {
                var groupHasVisibleChild = false
                for (j in 0 until top.preferenceCount) {
                    val child = top.getPreference(j)
                    val baseVisible = defaultVisibilityMap[child] ?: true
                    if (!baseVisible) {
                        child.isVisible = false
                        continue
                    }
                    val matched = SettingsUiLogic.matchesSearch(
                        normalizedQuery = normalized,
                        title = child.title,
                        summary = child.summary,
                        entries = (child as? ListPreference)?.entries,
                        keywords = SettingsUiLogic.keywordsForKey(child.key)
                    )
                    child.isVisible = matched
                    if (matched) {
                        groupHasVisibleChild = true
                        totalMatches++
                    }
                }
                top.isVisible = (defaultVisibilityMap[top] ?: true) && groupHasVisibleChild
            } else {
                val baseVisible = defaultVisibilityMap[top] ?: true
                val matched = baseVisible && SettingsUiLogic.matchesSearch(
                    normalizedQuery = normalized,
                    title = top.title,
                    summary = top.summary,
                    entries = (top as? ListPreference)?.entries,
                    keywords = SettingsUiLogic.keywordsForKey(top.key)
                )
                top.isVisible = matched
                if (matched) {
                    totalMatches++
                }
            }
        }
        emptyPref?.isVisible = (totalMatches == 0)
    }

    fun scrollToCategory(categoryKey: String) {
        val lv = listView ?: return
        val target = findPreference<Preference>(categoryKey) ?: return
        val callback = lv.adapter as? PreferenceGroup.PreferencePositionCallback
        val pos = callback?.getPreferenceAdapterPosition(target) ?: -1
        if (pos >= 0) {
            val lm = lv.layoutManager as? LinearLayoutManager
            if (lm != null) {
                lm.scrollToPositionWithOffset(pos, 0)
                return
            }
        }
        scrollToPreference(target)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        listView?.apply {
            (layoutManager as? LinearLayoutManager)?.isItemPrefetchEnabled = !PerformanceModeManager.isEnabled
            setItemViewCacheSize(PerformanceModeManager.currentBudget.settingsViewCacheSize)
            if (PerformanceModeManager.isEnabled) {
                itemAnimator = null
            } else {
                (itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
            }
            // The last settings (Language…) ended under the system navigation bar, half hidden
            // and hard to tap: the list scrolls them above it.
            clipToPadding = false
            val basePadding = paddingBottom
            // The window's own insets: on Android 12 a parent consumed the dispatched ones, so the
            // listener got none and Language stayed under the bar (seen in the locale E2E).
            fun applyBottomInset(v: View, dispatched: androidx.core.view.WindowInsetsCompat?) {
                val insets = androidx.core.view.ViewCompat.getRootWindowInsets(v) ?: dispatched ?: return
                val bottom = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.navigationBars() or
                        androidx.core.view.WindowInsetsCompat.Type.ime()
                ).bottom
                if (v.paddingBottom != basePadding + bottom) {
                    v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, basePadding + bottom)
                }
            }
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                applyBottomInset(v, insets)
                insets
            }
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.post { applyBottomInset(v, null) }
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            })
            if (isAttachedToWindow) post { applyBottomInset(this, null) }
            androidx.core.view.ViewCompat.requestApplyInsets(this)
        }
        val palette = OpenManagerPalette.from(requireContext())
        if (!palette.isDark || palette.isAmoled) {
            view.setBackgroundColor(palette.screenBg)
            listView?.setBackgroundColor(palette.screenBg)
        }

        val highlightKey = activity?.intent?.getStringExtra(DeadManProtectionManager.EXTRA_HIGHLIGHT_PREF)
        if (!highlightKey.isNullOrEmpty()) {
            view.postDelayed({
                if (isAdded && !isDetached) {
                    val pref = findPreference<Preference>(highlightKey)
                    if (pref != null) {
                        scrollToPreference(pref)
                    }
                }
            }, 300)
        }

        if (BuildConfig.DEBUG) {
            val demoCategory = activity?.intent?.getStringExtra("DEMO_CATEGORY")
            val demoOpenPref = activity?.intent?.getStringExtra("DEMO_OPEN_PREF")
            if (!demoCategory.isNullOrEmpty() || !demoOpenPref.isNullOrEmpty()) {
                view.postDelayed({
                    if (isAdded && !isDetached) {
                        if (!demoCategory.isNullOrEmpty()) {
                            scrollToCategory(demoCategory)
                        }
                        if (!demoOpenPref.isNullOrEmpty()) {
                            view.postDelayed({
                                if (isAdded && !isDetached) {
                                    findPreference<Preference>(demoOpenPref)?.performClick()
                                }
                            }, 250)
                        }
                    }
                }, 350)
            }
        }
    }

    private fun showDisableDeadManWarningDialog(pref: SwitchPreferenceCompat) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setIcon(R.drawable.ic_dead_man_skull)
            .setTitle(R.string.dead_man_root_warning_disable_title)
            .setMessage(R.string.dead_man_root_warning_disable_message)
            .setPositiveButton(R.string.dead_man_root_disable_confirm) { dialog, _ ->
                dialog.dismiss()
                DeadManProtectionManager.recordDeadManExplicitlyDisabled(requireContext(), true)
                pref.isChecked = false
                Settings.DEAD_MAN_ROOT_PROTECTION.putValue(false)
            }
            .setNegativeButton(R.string.dead_man_protection_cancel) { dialog, _ ->
                dialog.dismiss()
                pref.isChecked = true
            }
            .show()
    }

    private fun showDisableDfrootWarningDialog(pref: SwitchPreferenceCompat) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setIcon(R.drawable.ic_root_dfroot)
            .setTitle(R.string.dead_man_dfroot_warning_disable_title)
            .setMessage(R.string.dead_man_dfroot_warning_disable_message)
            .setPositiveButton(R.string.dead_man_dfroot_disable_confirm) { dialog, _ ->
                dialog.dismiss()
                DeadManProtectionManager.recordExplicitlyDisabled(requireContext(), true)
                pref.isChecked = false
                Settings.DEAD_MAN_DFROOT_PROTECTION.putValue(false)
            }
            .setNegativeButton(R.string.dirtyflag_protection_cancel) { dialog, _ ->
                dialog.dismiss()
                pref.isChecked = true
            }
            .show()
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        val viewLifecycleOwner = viewLifecycleOwner
        Settings.THEME_COLOR.observe(viewLifecycleOwner, this::onThemeColorChanged)
        Settings.MATERIAL_DESIGN_3.observe(viewLifecycleOwner, this::onMaterialDesign3Changed)
        Settings.NIGHT_MODE.observe(viewLifecycleOwner, this::onNightModeChanged)
        Settings.BLACK_NIGHT_MODE.observe(viewLifecycleOwner, this::onBlackNightModeChanged)
        Settings.THUMBNAIL_LOAD_MODE.observe(viewLifecycleOwner, this::onHubPerformanceChanged)
        Settings.VISUAL_PERFORMANCE_MODE.observe(viewLifecycleOwner, this::onVisualPerfChanged)
        Settings.REQUEST_ROOT_PERMISSION.observe(viewLifecycleOwner, this::onRequestRootPermissionChanged)
        Settings.REQUEST_SHELL_PERMISSION.observe(viewLifecycleOwner, this::onRequestShellPermissionChanged)
    }

    private fun onHubPerformanceChanged(mode: String) {
        findPreference<AppearancePerformanceHubPreference>("key_appearance_performance_hub")?.refreshState()
    }

    override fun onDestroyView() {
        if (PerformanceModeManager.isEnabled) {
            SettingsIconHelper.clearCaches()
        }
        super.onDestroyView()
    }

    private fun updateVisualPerfSummary(enabled: Boolean) {
        val ctx = context ?: return
        val perfPref = findPreference<SwitchPreferenceCompat>(
            getString(R.string.pref_key_visual_performance_mode)
        ) ?: return
        perfPref.summary = if (enabled) {
            val snap = PerformanceModeManager.readLiveHeapSnapshot()
            ctx.getString(
                R.string.settings_visual_performance_mode_active_summary_format,
                snap.formatJavaCompact()
            )
        } else {
            ctx.getString(R.string.settings_visual_performance_mode_summary)
        }
    }

    private fun onVisualPerfChanged(enabled: Boolean) {
        val ctx = context ?: return
        val previous = lastVisualPerf
        lastVisualPerf = enabled
        if (previous != null && previous != enabled) {
            applyUltraRamVisuals(enabled)
        }
        PerformanceModeManager.applyMode(ctx, enabled, triggerTrim = enabled)
        listView?.apply {
            (layoutManager as? LinearLayoutManager)?.isItemPrefetchEnabled = !enabled
            setItemViewCacheSize(PerformanceModeManager.currentBudget.settingsViewCacheSize)
            if (enabled) {
                itemAnimator = null
            }
        }
        updateVisualPerfSummary(enabled)
        lockMaterial3ForUltraRam(enabled)
        findPreference<AppearancePerformanceHubPreference>("key_appearance_performance_hub")?.refreshState()
    }

    /** Ultra RAM: classic theme and uniform panels; turning it off puts the user's choice back. */
    private fun applyUltraRamVisuals(enabled: Boolean) {
        val ctx = context ?: return
        val applied = UltraRamVisualDefaults.onUltraRamChanged(ctx, enabled)
        findPreference<ListPreference>(getString(R.string.pref_key_dual_panel_contrast))
            ?.takeIf { it.value != applied.dualPanelContrast }
            ?.value = applied.dualPanelContrast
        findPreference<SwitchPreferenceCompat>(getString(R.string.pref_key_material_design_3))
            ?.takeIf { it.isChecked != applied.materialDesign3 }
            ?.isChecked = applied.materialDesign3
        findPreference<ListPreference>(getString(R.string.pref_key_thumbnail_load_mode))
            ?.takeIf { it.value != applied.thumbnailLoadMode }
            ?.value = applied.thumbnailLoadMode
    }

    /**
     * Material 3 costs RAM and GPU: while Ultra RAM is on it stays off and cannot be turned on
     * (it used to be possible, which undid part of the mode); the switch says why.
     */
    private fun lockMaterial3ForUltraRam(ultraRam: Boolean) {
        val pref = findPreference<SwitchPreferenceCompat>(getString(R.string.pref_key_material_design_3))
            ?: return
        pref.isEnabled = !ultraRam
        pref.summary = if (ultraRam) getString(R.string.om_md3_locked_by_ultra_ram) else null
    }

    private fun onRequestRootPermissionChanged(enabled: Boolean) {
        findPreference<SuperuserStatusPreference>("key_superuser_status")?.refresh()
    }

    private fun onRequestShellPermissionChanged(enabled: Boolean) {
        if (enabled && me.zhanghai.android.files.provider.root.ShizukuManager.isAvailable() && !me.zhanghai.android.files.provider.root.ShizukuManager.hasPermission()) {
            activity?.let { act ->
                me.zhanghai.android.files.provider.root.ShizukuManager.requestPermission(act) {
                    findPreference<SuperuserStatusPreference>("key_superuser_status")?.refresh()
                }
            }
        }
        findPreference<SuperuserStatusPreference>("key_superuser_status")?.refresh()
    }

    private fun onThemeColorChanged(themeColor: ThemeColor) {
        refreshHub()
        if (isUpdatingThemePreset) return
        CustomThemeHelper.sync()
    }

    private fun onMaterialDesign3Changed(isMaterialDesign3: Boolean) {
        refreshHub()
        if (isUpdatingThemePreset) return
        CustomThemeHelper.sync()
    }

    private fun onNightModeChanged(nightMode: NightMode) {
        refreshHub()
        if (isUpdatingThemePreset) return
        NightModeHelper.sync()
        CustomThemeHelper.sync()
    }

    private fun onBlackNightModeChanged(blackNightMode: Boolean) {
        refreshHub()
        if (isUpdatingThemePreset) return
        val isCurrentlyLight = (activity as? androidx.appcompat.app.AppCompatActivity)
            ?.let { !NightModeHelper.isInNightMode(it) }
            ?: (Settings.NIGHT_MODE.valueCompat == NightMode.OFF)
        if (blackNightMode && isCurrentlyLight) {
            findPreference<ListPreference>(
                getString(R.string.pref_key_night_mode)
            )?.value = NightMode.ON.ordinal.toString()
            Settings.NIGHT_MODE.putValue(NightMode.ON)
        }
        CustomThemeHelper.sync()
    }

    private fun refreshUpdateCheckSummary() {
        val ctx = context ?: return
        me.zhanghai.android.files.update.UpdateChecker.ensureAutoUpdateDefaultMigrated(ctx)
        findPreference<SwitchPreferenceCompat>(
            getString(R.string.pref_key_auto_check_updates)
        )?.apply {
            isChecked = Settings.AUTO_CHECK_UPDATES.valueCompat
            summary = if (isChecked) {
                getString(
                    R.string.om_update_frequency_summary,
                    me.zhanghai.android.files.update.UpdateChecker.autoCheckFrequencyLabel(ctx)
                )
            } else {
                getString(R.string.settings_auto_check_updates_summary)
            }
        }

        val checkPref = findPreference<Preference>(
            getString(R.string.pref_key_check_for_update)
        ) ?: return
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx)
        val lastCheckMs = prefs.getLong(
            me.zhanghai.android.files.update.UpdateChecker.PREF_LAST_CHECK_TIME,
            0L
        )
        val channelLabel = getString(
            if (me.zhanghai.android.files.update.UpdateChecker.isDebugBuild(ctx)) {
                R.string.update_channel_debug
            } else {
                R.string.update_channel_release
            }
        )
        val relative = me.zhanghai.android.files.update.UpdateChecker.formatRelativeLastCheck(ctx, lastCheckMs)
        checkPref.summary = getString(
            R.string.settings_check_update_dynamic_summary,
            "v${me.zhanghai.android.files.BuildConfig.VERSION_NAME}",
            channelLabel,
            relative
        )
    }

    override fun onResume() {
        super.onResume()

        me.zhanghai.android.files.provider.root.SuperuserDetector.invalidateCache()
        findPreference<SuperuserStatusPreference>("key_superuser_status")?.refresh()
        findPreference<AppearancePerformanceHubPreference>("key_appearance_performance_hub")?.refreshState()
        refreshUpdateCheckSummary()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            localePreference.notifyChanged()
        }
    }

    private fun performBackupExport(uri: Uri) {
        val appContext = requireContext().applicationContext
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val prefs = PreferenceManager.getDefaultSharedPreferences(appContext).all
                    val export = SettingsBackupHelper.exportToJson(prefs, BuildConfig.VERSION_NAME)
                    val out = appContext.contentResolver.openOutputStream(uri, "wt")
                        ?: throw java.io.IOException("Unable to open output stream")
                    out.bufferedWriter(Charsets.UTF_8).use { writer ->
                        writer.write(export.json)
                    }
                    export.count
                }
            }
            if (!isUiAlive) return@launch
            result.onSuccess { count ->
                showToast(getString(R.string.settings_backup_saved_format, count))
            }.onFailure { err ->
                showToast(getString(R.string.settings_backup_save_error_format, err.message ?: err.toString()))
            }
        }
    }

    private fun performBackupImport(uri: Uri) {
        val appContext = requireContext().applicationContext
        lifecycleScope.launch {
            val parsedResult = withContext(Dispatchers.IO) {
                runCatching {
                    val maxBytes = 5 * 1024 * 1024
                    val bytes = appContext.contentResolver.openInputStream(uri)?.use { input ->
                        val bos = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > maxBytes) throw IllegalArgumentException("Backup file too large")
                            bos.write(buf, 0, n)
                        }
                        bos.toByteArray()
                    } ?: throw java.io.IOException("Unable to open backup file")
                    SettingsBackupHelper.parseBackupJson(bytes.toString(Charsets.UTF_8))
                }
            }
            if (!isUiAlive) return@launch
            val parsed = parsedResult.getOrNull()
            if (parsed == null) {
                showToast(R.string.settings_backup_invalid_file)
                return@launch
            }
            com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_cloud_restore_title)
                .setMessage(getString(R.string.settings_backup_restore_confirm_format, parsed.entries.size))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val editor = PreferenceManager.getDefaultSharedPreferences(appContext).edit()
                    val count = SettingsBackupHelper.applyToEditor(parsed.entries, editor)
                    editor.apply()
                    NightModeHelper.sync()
                    if (isUiAlive) {
                        showToast(getString(R.string.settings_backup_restored_format, count))
                        activity?.let { act ->
                            act.window.decorView.post {
                                if (!act.isFinishing && !act.isDestroyed) act.recreate()
                            }
                        }
                    }
                }
                .show()
        }
    }

    private fun refreshEditorPartSizeSummary(pref: Preference) {
        val ctx = context ?: return
        pref.summary = getString(
            R.string.om_text_editor_part_size_summary,
            android.text.format.Formatter.formatShortFileSize(ctx, me.zhanghai.android.files.viewer.text.TextEditorViewModel.maxFileSize),
            android.text.format.Formatter.formatShortFileSize(ctx, me.zhanghai.android.files.viewer.text.TextEditorSettings.getPartSize(ctx))
        )
    }
}
