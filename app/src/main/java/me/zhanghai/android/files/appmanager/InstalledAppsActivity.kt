/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.appmanager

import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.createIntent
import me.zhanghai.android.files.provider.archive.createArchiveRootPath
import me.zhanghai.android.files.util.extraPath
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.LayoutInflater
import android.view.Menu
import androidx.appcompat.view.ActionMode
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.widget.SearchView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.topjohnwu.superuser.Shell
import java8.nio.file.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.appmanager.debloat.DebloatList
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.compat.longVersionCodeCompat
import me.zhanghai.android.files.databinding.ActivityInstalledAppsBinding
import me.zhanghai.android.files.databinding.DialogInstalledAppDetailsBinding
import me.zhanghai.android.files.databinding.InstalledAppItemBinding
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.file.createFallbackFileItem
import me.zhanghai.android.files.filelist.ApkInstallHelper
import me.zhanghai.android.files.filelist.ApkQuickEditDialogFragment
import me.zhanghai.android.files.filelist.ApktoolHelper
import me.zhanghai.android.files.util.escapeShellArg
import me.zhanghai.android.files.util.valueCompat
import me.zhanghai.android.files.filelist.FileListActivity
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.settings.PerformanceModeManager
import me.zhanghai.android.files.settings.Settings as AppSettings
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.ThemedFastScroller
import me.zhanghai.android.files.util.copyText
import me.zhanghai.android.files.util.createSendStreamIntent
import me.zhanghai.android.files.util.withChooser
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class InstalledAppsActivity : AppActivity() {

    private lateinit var binding: ActivityInstalledAppsBinding
    private val allApps = mutableListOf<AppModel>()
    private val displayedApps = mutableListOf<AppModel>()
    private lateinit var adapter: AppsAdapter

    /** 0: user apps, 1: system apps, 2: bloatware (owner request, Universal Android Debloater list). */
    private var currentTab = 0
    private var bloat: Map<String, DebloatList.Entry> = emptyMap()
    private var bloatJob: kotlinx.coroutines.Job? = null
    private val appsPrefs by lazy { getSharedPreferences("om_apps_prefs", MODE_PRIVATE) }
    private var searchQuery = ""
    // 0: Name A-Z. Kept between visits (GitHub issue #7: it went back to Name every time).
    private var currentSortOrder: Int
        get() = appsPrefs.getInt(PREF_SORT_ORDER, 0).takeIf { it in 0..7 } ?: 0
        set(value) { appsPrefs.edit().putInt(PREF_SORT_ORDER, value).apply() }
    private var currentPalette: OpenManagerPalette? = null

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    companion object {
        /** Opens the screen on the bloatware tab. */
        const val EXTRA_SHOW_BLOATWARE = "show_bloatware"
        private const val PREF_BLOAT_LEVELS = "bloat_levels"
        private const val PREF_SORT_ORDER = "sort_order"
        private const val PREF_BLOAT_SHOW_REMOVED = "bloat_show_removed"

        @Volatile
        private var sAppCache: List<AppModel>? = null

        fun clearCache() {
            sAppCache = null
        }
    }

    /** When the screen was created, to log how long the list takes to show (debug). */
    private val createdAtMs = android.os.SystemClock.elapsedRealtime()
    private var listShownLogged = false

    private fun logListShown(source: String) {
        if (listShownLogged || !me.zhanghai.android.files.BuildConfig.DEBUG) return
        listShownLogged = true
        android.util.Log.d(
            "OMApps", "List shown source=$source count=${allApps.size} " +
                "ms=${android.os.SystemClock.elapsedRealtime() - createdAtMs}"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            // E2E (a243): decompile an APK, edit its manifest's versionName as text, recompile and
            // sign it; the test installs the result (an edited manifest used to go in as text).
            intent.getStringExtra("DEMO_APKTOOL_EDIT")?.let { input ->
                val out = intent.getStringExtra("DEMO_APKTOOL_OUT") ?: return@let
                val versionName = intent.getStringExtra("DEMO_APKTOOL_VERSION") ?: "9.9-edited"
                Thread {
                    runCatching {
                        val work = File(cacheDir, "apktool_e2e").apply { deleteRecursively(); mkdirs() }
                        val project = File(work, "project")
                        me.zhanghai.android.files.filelist.ApktoolEngine.decompileApk(
                            File(input), project,
                            me.zhanghai.android.files.filelist.ApktoolEngine.DecompileOptions(forceOverwrite = true)
                        )
                        val manifest = File(project, "AndroidManifest.xml")
                        val text = manifest.readText()
                        val edited = Regex("android:versionName=\"[^\"]*\"")
                            .replace(text, "android:versionName=\"$versionName\"")
                        manifest.writeText(edited)
                        val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
                        val unsigned = File(work, "unsigned.apk")
                        val t0 = android.os.SystemClock.elapsedRealtime()
                        me.zhanghai.android.files.filelist.ApktoolEngine.recompileApk(
                            project, unsigned,
                            me.zhanghai.android.files.filelist.ApktoolEngine.RecompileOptions(forceOverwrite = true),
                            listener = object : me.zhanghai.android.files.filelist.ApktoolEngine.ApktoolListener {
                                override fun onProgress(message: String, detail: String, percentage: Int) {}
                                override fun onLog(message: String) { logs += message }
                            }
                        )
                        val buildMs = android.os.SystemClock.elapsedRealtime() - t0
                        me.zhanghai.android.files.filelist.ApkSignerHelper.signFileDirect(unsigned, File(out))
                        File(out).setReadable(true, false)
                        android.util.Log.d(
                            "OMApktool",
                            "Edited changed=${edited != text} " +
                                "compiled=${logs.any { it.contains("Compiled AndroidManifest.xml") }} " +
                                "buildMs=$buildMs out=$out bytes=${File(out).length()}"
                        )
                    }.onFailure {
                        android.util.Log.e("OMApktool", "Edited failed", it)
                        runCatching {
                            File("$out.err.txt").writeText(android.util.Log.getStackTraceString(it))
                            File("$out.err.txt").setReadable(true, false)
                        }
                    }
                }.start()
            }
            // E2E: the FTP server form, opened as Connections and Add storage open it.
            if (intent.getBooleanExtra("DEMO_FTP_NEW", false)) {
                startActivity(
                    me.zhanghai.android.files.storage.EditFtpServerActivity::class.createIntent()
                        .putArgs(me.zhanghai.android.files.storage.EditFtpServerFragment.Args())
                )
                finish()
                return
            }
            // E2E (GitHub issue #6): connect to a plain HTTP WebDAV server on a private IP, as
            // "Connect and add" does, then show it in the file list.
            intent.getStringExtra("DEMO_WEBDAV")?.let { address ->
                val host = address.substringBefore(':')
                val port = address.substringAfter(':', "80").toInt()
                val server = me.zhanghai.android.files.storage.WebDavServer(
                    null, null,
                    me.zhanghai.android.files.provider.webdav.client.Authority(
                        me.zhanghai.android.files.provider.webdav.client.Protocol.DAV, host, port, ""
                    ),
                    me.zhanghai.android.files.provider.webdav.client.NoneAuthentication, ""
                )
                Thread {
                    me.zhanghai.android.files.storage.WebDavServerAuthenticator.addTransientServer(server)
                    val result = try {
                        val names = java8.nio.file.Files.newDirectoryStream(server.path).use { stream ->
                            stream.map { it.fileName.toString() }.sorted()
                        }
                        "connected names=$names"
                    } catch (e: Exception) {
                        "failed: $e"
                    } finally {
                        me.zhanghai.android.files.storage.WebDavServerAuthenticator.removeTransientServer(server)
                    }
                    android.util.Log.i("OMWebDav", "http://$address $result")
                    if (result.startsWith("connected")) {
                        runOnUiThread {
                            me.zhanghai.android.files.storage.Storages.addOrReplace(server)
                            startActivity(
                                me.zhanghai.android.files.filelist.FileListActivity.createViewIntent(server.path)
                            )
                        }
                    }
                }.start()
            }
            // E2E: open a file inside an APK in the text editor, with a text change to make (the
            // test then taps Save: it must be written back into the APK).
            intent.getStringExtra("DEMO_ARCHIVE_EDIT")?.let { apk ->
                val entry = intent.getStringExtra("DEMO_ARCHIVE_ENTRY") ?: "AndroidManifest.xml"
                val path = java8.nio.file.Paths.get(apk).createArchiveRootPath().resolve(entry)
                startActivity(
                    android.content.Intent(this, me.zhanghai.android.files.viewer.text.TextEditorActivity::class.java).apply {
                        extraPath = path
                        putExtra("DEMO_REPLACE_FROM", intent.getStringExtra("DEMO_REPLACE_FROM"))
                        putExtra("DEMO_REPLACE_TO", intent.getStringExtra("DEMO_REPLACE_TO"))
                    }
                )
                finish()
                return
            }
            // E2E: sign an APK with the imported signature (.pk8 + .x509.pem), as the sign dialog
            // does when that signature is chosen.
            intent.getStringExtra("DEMO_SIGN_SELECTED_IN")?.let { input ->
                val out = intent.getStringExtra("DEMO_SIGN_SELECTED_OUT") ?: return@let
                Thread {
                    runCatching {
                        val key = me.zhanghai.android.files.filelist.SigningKeys.selected(this)
                            ?: error("no imported signature")
                        me.zhanghai.android.files.filelist.ApkSignerHelper.signFileDirect(
                            File(input), File(out), customKey = key.privateKey to key.certificate
                        )
                        File(out).setReadable(true, false)
                        android.util.Log.d("OMSignKeys", "Signed with ${key.name} out=$out")
                    }.onFailure { android.util.Log.e("OMSignKeys", "Sign failed: ${it.message}", it) }
                }.start()
            }
            // E2E: an installed app's components (Permissions tab with DEMO_COMPONENTS_TAB=4), as
            // Apps > an app > View components opens them.
            intent.getStringExtra("DEMO_COMPONENTS")?.let { pkg ->
                window.decorView.post {
                    runCatching {
                        val info = packageManager.getApplicationInfo(pkg, 0)
                        AppDetailsViewerHelper.showComponentsViewer(
                            this, pkg, info.loadLabel(packageManager).toString(), File(info.sourceDir)
                        )
                    }.onFailure { android.util.Log.e("OMPermRow", "components of $pkg: ${it.message}", it) }
                }
            }
            // E2E: real ABX files of /data/system (copied by the test with su): read, shown as XML
            // next to them for the test to compare with abx2xml, and written back byte for byte.
            intent.getStringExtra("DEMO_ABX_FILES")?.split(',')?.forEach { path ->
                runCatching {
                    val bytes = File(path).readBytes()
                    val doc = me.zhanghai.android.files.file.AbxXml.parse(bytes)
                    File("$path.ours.xml").writeText(me.zhanghai.android.files.file.AbxXml.toXml(doc))
                    val same = me.zhanghai.android.files.file.AbxXml.write(doc).contentEquals(bytes)
                    android.util.Log.d("OMAbx", "File $path bytes=${bytes.size} roundtrip=$same")
                }.onFailure { android.util.Log.e("OMAbx", "File $path failed", it) }
            }
            // E2E: the real settings_ssaid.xml (copied by the test with su) read by our ABX parser.
            intent.getStringExtra("DEMO_SSAID_FILE")?.let { path ->
                // Asked first: SettingsProvider creates the app's SSAID on the first query.
                @android.annotation.SuppressLint("HardwareIds")
                val real = android.provider.Settings.Secure.getString(
                    contentResolver, android.provider.Settings.Secure.ANDROID_ID
                )
                android.util.Log.d("OMSsaid", "Asked real=$real")
                runCatching {
                    val bytes = File(path).readBytes()
                    val entries = Ssaid.parse(bytes)
                    val abx = me.zhanghai.android.files.file.AbxXml.isAbx(bytes)
                    val same = !abx || me.zhanghai.android.files.file.AbxXml.write(
                        me.zhanghai.android.files.file.AbxXml.parse(bytes)
                    ).contentEquals(bytes)
                    val own = entries.firstOrNull { it.packageName == packageName }?.value
                    android.util.Log.d("OMSsaid", "Parsed abx=$abx entries=${entries.size} roundtrip=$same " +
                        "userkeyShown=${entries.any { it.uid == "userkey" }}")
                    android.util.Log.d("OMSsaid", "Own file=$own real=$real")
                    entries.forEach { android.util.Log.d("OMSsaid", "Entry ${it.packageName}=${it.value}") }
                }.onFailure { android.util.Log.e("OMSsaid", "Parse failed: $it") }
            }
            // E2E: write the backup and restore scripts of a package, to run them with su.
            intent.getStringExtra("DEMO_BACKUP_SCRIPTS")?.let { pkg ->
                runCatching {
                    val apkDir = File(packageManager.getApplicationInfo(pkg, 0).sourceDir).parent!!
                    val dir = File(android.os.Environment.getExternalStorageDirectory(), "om_backup_test").apply { mkdirs() }
                    val out = File(dir, "bk").absolutePath
                    File(dir, "backup.sh").writeText(AppBackupScripts.backup(pkg, apkDir, out))
                    File(dir, "restore.sh").writeText(AppBackupScripts.restore(pkg, out))
                    android.util.Log.d("OMBackup", "Scripts written for $pkg")
                }.onFailure { android.util.Log.e("OMBackup", "Scripts failed", it) }
                finish()
                return
            }
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG && intent.getBooleanExtra("DEMO_DEBLOAT_CHECK", false)) {
            // E2E: the bundled list must parse whole on the device.
            lifecycleScope.launch(Dispatchers.IO) {
                val all = runCatching {
                    assets.open(DebloatList.ASSET).use { DebloatList.parse(java.io.InputStreamReader(it, Charsets.UTF_8), null) }
                }.getOrDefault(emptyMap())
                val levels = all.values.groupingBy { it.removal }.eachCount()
                android.util.Log.d("OMDebloat", "Full list entries=${all.size} levels=$levels")
            }
        }
        binding = ActivityInstalledAppsBinding.inflate(layoutInflater)
        // The selection bar covers the toolbar instead of pushing the list down, so a tap lands on
        // the row that was under the finger.
        runCatching { supportRequestWindowFeature(android.view.Window.FEATURE_ACTION_MODE_OVERLAY) }
        setContentView(binding.root)

        // 2. Query status bar height directly from framework dimensions
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarHeight = if (resId > 0) {
            resources.getDimensionPixelSize(resId)
        } else {
            (28 * resources.displayMetrics.density).toInt()
        }

        // 3. Set top padding immediately so Toolbar is NEVER obscured by notifications/status bar
        binding.appBarLayout.updatePadding(top = statusBarHeight)

        // 4. React dynamically to window insets for display cutouts, notches, and navigation bar
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val displayCutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val topInset = maxOf(statusBars.top, displayCutout.top, statusBarHeight)
            binding.appBarLayout.updatePadding(top = topInset)

            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.recyclerView.updatePadding(bottom = navBars.bottom + (16 * resources.displayMetrics.density).toInt())
            insets
        }

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        setupTabs()
        setupRecyclerView()
        applyVisualTheme()
        observeVisualTheme()
        loadApps()
    }

    override fun onResume() {
        super.onResume()
        applyVisualTheme()
        // Back from the system's uninstall dialog: the list drops the app if it is gone.
        pendingUninstall?.let { pkg ->
            pendingUninstall = null
            if (!isInstalled(pkg)) loadApps(forceRefresh = true)
        }
    }

    /** The package the system's uninstall dialog was opened for (refresh on return). */
    private var pendingUninstall: String? = null

    private fun isInstalled(pkg: String): Boolean = try {
        packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: Exception) {
        false
    }

    /**
     * Uninstalls [pkg] through the system's dialog (it needs REQUEST_DELETE_PACKAGES, without it
     * Android 9+ ignores the request and nothing happened, #a328). When the dialog cannot open,
     * root or Shizuku uninstall it directly.
     */
    private fun uninstallOne(pkg: String) {
        val opened = try {
            startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
            true
        } catch (e: Exception) {
            android.util.Log.w("OMApps", "uninstall dialog for $pkg failed: $e")
            false
        }
        if (opened) {
            pendingUninstall = pkg
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val result = PrivilegedCommand.run("pm uninstall ${pkg.escapeShellArg()}")
            withContext(Dispatchers.Main) {
                when {
                    result.via == PrivilegedCommand.Via.NONE ->
                        Toast.makeText(this@InstalledAppsActivity, R.string.om_apps_needs_root_or_shizuku, Toast.LENGTH_LONG).show()
                    result.isSuccess && !isInstalled(pkg) -> loadApps(forceRefresh = true)
                    else -> Toast.makeText(this@InstalledAppsActivity, getString(R.string.om_apps_batch_done, 0, 1), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (PerformanceModeManager.isEnabled) {
            NativeAppIconLoader.clear()
            binding.recyclerView.recycledViewPool.clear()
        }
    }

    override fun onDestroy() {
        if (PerformanceModeManager.isEnabled) {
            clearCache()
            allApps.clear()
            displayedApps.clear()
        }
        super.onDestroy()
    }

    private fun observeVisualTheme() {
        AppSettings.NIGHT_MODE.observe(this) { applyVisualTheme() }
        AppSettings.BLACK_NIGHT_MODE.observe(this) { applyVisualTheme() }
        AppSettings.THEME_COLOR.observe(this) { applyVisualTheme() }
        AppSettings.MATERIAL_DESIGN_3.observe(this) { applyVisualTheme() }
    }

    private fun applyVisualTheme() {
        val palette = OpenManagerPalette.from(this)
        if (currentPalette == palette) return
        currentPalette = palette

        window.statusBarColor = palette.appBarBg
        window.navigationBarColor = palette.screenBg
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = palette.isLightStatusBar
            isAppearanceLightNavigationBars = palette.isLightStatusBar
        }

        binding.rootLayout.setBackgroundColor(palette.screenBg)
        binding.appBarLayout.setBackgroundColor(palette.appBarBg)
        binding.toolbar.setBackgroundColor(palette.appBarBg)
        binding.toolbar.setTitleTextColor(palette.textPrimary)
        binding.toolbar.navigationIcon?.mutate()?.setTint(palette.iconTint)
        binding.toolbar.overflowIcon?.mutate()?.setTint(palette.iconTint)
        binding.tabLayout.setBackgroundColor(palette.appBarBg)
        binding.tabLayout.setSelectedTabIndicatorColor(palette.accentColor)
        binding.tabLayout.setTabTextColors(palette.textSecondary, palette.accentColor)
        binding.progressBar.indeterminateTintList = ColorStateList.valueOf(palette.accentColor)
        binding.emptyText.setTextColor(palette.textSecondary)

        if (::adapter.isInitialized && displayedApps.isNotEmpty()) {
            adapter.notifyItemRangeChanged(0, displayedApps.size)
        }
    }

    private fun setupTabs() {
        val tabUser = binding.tabLayout.newTab().setText(R.string.user_apps)
        val tabSystem = binding.tabLayout.newTab().setText(R.string.system_apps)
        val tabBloat = binding.tabLayout.newTab().setText(R.string.om_apps_tab_bloat)
        binding.tabLayout.addTab(tabUser)
        binding.tabLayout.addTab(tabSystem)
        binding.tabLayout.addTab(tabBloat)
        if (intent.getBooleanExtra(EXTRA_SHOW_BLOATWARE, false)) {
            currentTab = 2
            tabBloat.select()
        }

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                currentTab = tab?.position ?: 0
                filterApps()
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }

    private fun setupRecyclerView() {
        adapter = AppsAdapter(
            displayedApps,
            onClick = { app ->
                if (selectionMode != null) toggleSelection(app) else showAppDetails(app)
            },
            onLongClick = { app -> toggleSelection(app) }
        )
        adapter.setHasStableIds(true)
        binding.recyclerView.apply {
            val budget = PerformanceModeManager.currentBudget
            layoutManager = LinearLayoutManager(this@InstalledAppsActivity).apply {
                isItemPrefetchEnabled = !PerformanceModeManager.isEnabled
            }
            setHasFixedSize(true)
            setItemViewCacheSize(budget.appListViewCacheSize)
            if (PerformanceModeManager.isEnabled) {
                recycledViewPool.setMaxRecycledViews(0, budget.appListPoolSize)
                itemAnimator = null
            }
            adapter = this@InstalledAppsActivity.adapter
            ThemedFastScroller.create(this)
        }
    }

    private fun loadApps(forceRefresh: Boolean = false) {
        // 1. In-memory cache (0 ms)
        val memCached = sAppCache
        if (!forceRefresh && memCached != null && memCached.isNotEmpty()) {
            allApps.clear()
            allApps.addAll(memCached)
            applySort()
            updateTabCounts()
            filterApps()
            binding.progressBar.visibility = View.GONE
            logListShown("memory")
            return
        }

        if (allApps.isEmpty()) {
            binding.progressBar.visibility = View.VISIBLE
        }
        binding.emptyText.visibility = View.GONE

        lifecycleScope.launch(Dispatchers.IO) {
            // 2. Persistent disk cache, read off the main thread (a JSON of every app: it held
            //    the screen while it opened).
            val diskCached = if (!forceRefresh) AppDiskCache.load(this@InstalledAppsActivity) else null
            if (diskCached != null && diskCached.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    allApps.clear()
                    allApps.addAll(diskCached)
                    sAppCache = diskCached
                    applySort()
                    updateTabCounts()
                    filterApps()
                    binding.progressBar.visibility = View.GONE
                    logListShown("disk")
                }
                // Then catch new installs and updates quietly.
                syncAppsInBackground(diskCached)
                return@launch
            }
            // 3. Full scan with progressive emission
            scanAndEmitApps()
        }
    }

    private suspend fun scanAndEmitApps() {
        val pm = packageManager
        // Apps removed for this user only (debloated) are kept, to restore them.
        val packages = try {
            pm.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES)
        } catch (e: Exception) {
            emptyList<PackageInfo>()
        }
        if (packages.isEmpty()) {
            withContext(Dispatchers.Main) {
                binding.progressBar.visibility = View.GONE
                binding.emptyText.visibility = View.VISIBLE
            }
            return
        }

        val parsedList = mutableListOf<AppModel>()
        var emittedInitial = false

        val chunks = packages.chunked(30)
        for (chunk in chunks) {
            val batch = chunk.mapNotNull { pkg -> parsePackage(pm, pkg) }
            parsedList.addAll(batch)

            // Stream first batch to UI immediately!
            if (!emittedInitial && parsedList.size >= 25) {
                emittedInitial = true
                val snapshot = ArrayList(parsedList)
                withContext(Dispatchers.Main) {
                    allApps.clear()
                    allApps.addAll(snapshot)
                    applySort()
                    updateTabCounts()
                    filterApps()
                    binding.progressBar.visibility = View.GONE
                    logListShown("scan")
                }
            }
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d("OMApps", "Scan done count=${parsedList.size} ms=${android.os.SystemClock.elapsedRealtime() - createdAtMs}")
        }

        sAppCache = parsedList
        AppDiskCache.save(this@InstalledAppsActivity, parsedList)

        withContext(Dispatchers.Main) {
            allApps.clear()
            allApps.addAll(parsedList)
            applySort()
            updateTabCounts()
            filterApps()
            binding.progressBar.visibility = View.GONE
        }
    }

    private fun syncAppsInBackground(existing: List<AppModel>) {
        lifecycleScope.launch(Dispatchers.IO) {
            val pm = packageManager
            val packages = try {
                pm.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            } catch (e: Exception) {
                return@launch
            }
            if (packages.isEmpty()) return@launch

            // Quick check: if count and latest update time match, no need to rescan
            val existingMap = existing.associateBy { it.packageName }
            var hasChanges = packages.size != existing.size
            if (!hasChanges) {
                for (pkg in packages) {
                    val cached = existingMap[pkg.packageName]
                    val installed = ((pkg.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_INSTALLED) != 0
                    val enabled = pkg.applicationInfo?.enabled ?: true
                    // Removing an app for this user, restoring or disabling it keeps its update time.
                    if (cached == null || cached.lastUpdateTime != pkg.lastUpdateTime ||
                        cached.isInstalled != installed || cached.isEnabled != enabled) {
                        hasChanges = true
                        break
                    }
                }
            }
            if (!hasChanges) return@launch

            // Rescan and update
            scanAndEmitApps()
        }
    }

    private fun parsePackage(pm: PackageManager, pkg: PackageInfo): AppModel? {
        val appInfo = pkg.applicationInfo ?: return null
        val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isEnabled = appInfo.enabled
        val label = appInfo.nonLocalizedLabel?.toString()
            ?: try {
                pm.getApplicationLabel(appInfo).toString()
            } catch (e: Exception) {
                pkg.packageName
            }

        val splits = appInfo.splitSourceDirs?.toList() ?: emptyList()
        var size = 0L
        val src = appInfo.sourceDir
        if (!src.isNullOrEmpty()) {
            val baseFile = File(src)
            size += baseFile.length()
        }
        for (splitPath in splits) {
            val splitFile = File(splitPath)
            size += splitFile.length()
        }

        val minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            appInfo.minSdkVersion
        } else {
            0
        }

        return AppModel(
            label = label,
            packageName = pkg.packageName,
            versionName = pkg.versionName ?: "1.0",
            versionCode = pkg.longVersionCodeCompat,
            sourceDir = src ?: "",
            splitSourceDirs = splits,
            dataDir = appInfo.dataDir ?: "",
            targetSdkVersion = appInfo.targetSdkVersion,
            minSdkVersion = minSdk,
            sizeBytes = size,
            isSystem = isSystem,
            isEnabled = isEnabled,
            firstInstallTime = pkg.firstInstallTime,
            lastUpdateTime = pkg.lastUpdateTime,
            isInstalled = (appInfo.flags and ApplicationInfo.FLAG_INSTALLED) != 0
        )
    }

    private fun updateTabCounts() {
        var userCount = 0
        var systemCount = 0
        var bloatCount = 0
        for (app in allApps) {
            if (isBloatShown(app)) bloatCount++
            if (!app.isInstalled) continue
            if (app.isSystem) systemCount++ else userCount++
        }
        binding.tabLayout.getTabAt(0)?.text = "${getString(R.string.user_apps)} ($userCount)"
        binding.tabLayout.getTabAt(1)?.text = "${getString(R.string.system_apps)} ($systemCount)"
        binding.tabLayout.getTabAt(2)?.text = if (bloat.isEmpty()) {
            getString(R.string.om_apps_tab_bloat)
        } else {
            "${getString(R.string.om_apps_tab_bloat)} ($bloatCount)"
        }
        refreshBloat()
    }

    /** Looks the apps up in the bloatware list (only this phone's packages are kept in memory). */
    private fun refreshBloat() {
        val packages = allApps.mapTo(HashSet()) { it.packageName }
        // Once per set of packages (even when none is listed); a newer set replaces a pending load.
        if (packages.isEmpty() || packages == bloatPackages || packages == bloatLoadingFor) return
        bloatJob?.cancel()
        bloatLoadingFor = packages
        bloatJob = lifecycleScope.launch(Dispatchers.IO) {
            val started = android.os.SystemClock.elapsedRealtime()
            val found = runCatching { DebloatList.forPackages(this@InstalledAppsActivity, packages) }
                .getOrDefault(emptyMap())
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                android.util.Log.d("OMDebloat", "Matched ${found.size} of ${packages.size} apps ms=${android.os.SystemClock.elapsedRealtime() - started}")
            }
            withContext(Dispatchers.Main) {
                if (bloatLoadingFor != packages) return@withContext
                bloat = found
                bloatPackages = packages
                bloatLoadingFor = null
                updateTabCounts()
                filterApps()
            }
        }
    }

    private var bloatPackages: Set<String> = emptySet()
    private var bloatLoadingFor: Set<String>? = null

    private var bloatLevelsCache: Set<DebloatList.Removal>? = null
    private var bloatShowRemovedCache: Boolean? = null

    private fun bloatLevels(): Set<DebloatList.Removal> = bloatLevelsCache ?: run {
        val saved = appsPrefs.getStringSet(PREF_BLOAT_LEVELS, null)
        val levels = saved?.mapNotNullTo(HashSet()) { name -> DebloatList.Removal.values().firstOrNull { it.name == name } }
            ?: setOf(DebloatList.Removal.RECOMMENDED)
        levels.also { bloatLevelsCache = it }
    }

    private fun bloatShowRemoved(): Boolean = bloatShowRemovedCache
        ?: appsPrefs.getBoolean(PREF_BLOAT_SHOW_REMOVED, true).also { bloatShowRemovedCache = it }

    private fun isBloatShown(app: AppModel): Boolean {
        val entry = bloat[app.packageName] ?: return false
        if (!app.isInstalled && !bloatShowRemoved()) return false
        return entry.removal in bloatLevels()
    }

    private fun showBloatFilterDialog() {
        val levels = DebloatList.Removal.values()
        val labels = levels.map { getString(removalLabel(it)) } + getString(R.string.om_apps_bloat_show_removed)
        val chosen = bloatLevels()
        val checked = BooleanArray(labels.size) { i ->
            if (i < levels.size) levels[i] in chosen else bloatShowRemoved()
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_apps_bloat_filter)
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                appsPrefs.edit()
                    .putStringSet(PREF_BLOAT_LEVELS, levels.filterIndexed { i, _ -> checked[i] }.mapTo(HashSet()) { it.name })
                    .putBoolean(PREF_BLOAT_SHOW_REMOVED, checked[levels.size])
                    .apply()
                bloatLevelsCache = null
                bloatShowRemovedCache = null
                updateTabCounts()
                filterApps()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun removalLabel(removal: DebloatList.Removal): Int = when (removal) {
        DebloatList.Removal.RECOMMENDED -> R.string.om_bloat_level_recommended
        DebloatList.Removal.ADVANCED -> R.string.om_bloat_level_advanced
        DebloatList.Removal.EXPERT -> R.string.om_bloat_level_expert
        DebloatList.Removal.UNSAFE -> R.string.om_bloat_level_unsafe
    }

    private fun removalDescription(removal: DebloatList.Removal): Int = when (removal) {
        DebloatList.Removal.RECOMMENDED -> R.string.om_bloat_level_desc_recommended
        DebloatList.Removal.ADVANCED -> R.string.om_bloat_level_desc_advanced
        DebloatList.Removal.EXPERT -> R.string.om_bloat_level_desc_expert
        DebloatList.Removal.UNSAFE -> R.string.om_bloat_level_desc_unsafe
    }

    private fun removalColor(removal: DebloatList.Removal): Int = when (removal) {
        DebloatList.Removal.RECOMMENDED -> 0xFF43A047.toInt()
        DebloatList.Removal.ADVANCED -> 0xFF1E88E5.toInt()
        DebloatList.Removal.EXPERT -> 0xFFFB8C00.toInt()
        DebloatList.Removal.UNSAFE -> 0xFFE53935.toInt()
    }

    private fun badgeBackground(color: Int, radiusDp: Float = 4f): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = radiusDp * resources.displayMetrics.density
            setColor((color and 0x00FFFFFF) or 0x1A000000)
            setStroke((1 * resources.displayMetrics.density).toInt().coerceAtLeast(1), (color and 0x00FFFFFF) or 0x66000000)
        }

    private fun applySort() {
        when (currentSortOrder) {
            0 -> allApps.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
            1 -> allApps.sortWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.label })
            2 -> allApps.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.packageName })
            3 -> allApps.sortByDescending { it.sizeBytes }
            4 -> allApps.sortBy { it.sizeBytes }
            5 -> allApps.sortByDescending { it.lastUpdateTime }
            6 -> allApps.sortByDescending { it.firstInstallTime }
            7 -> allApps.sortByDescending { it.targetSdkVersion }
        }
    }

    private var hasCheckedInitialTarget = false

    private fun checkInitialTargetPackage() {
        // Wait for the bloatware lookup, so the details show the app's level.
        if (hasCheckedInitialTarget || bloatPackages.isEmpty()) return
        val targetPkg = intent.getStringExtra("package_name") ?: return
        hasCheckedInitialTarget = true
        val found = allApps.find { it.packageName == targetPkg }
        if (found != null) {
            showAppDetails(found)
        }
    }

    private fun filterApps() {
        displayedApps.clear()
        val query = searchQuery.trim().lowercase()

        for (app in allApps) {
            if (currentTab == 2) {
                if (!isBloatShown(app)) continue
            } else if (!app.isInstalled || app.isSystem != (currentTab == 1)) {
                continue
            } else if (onlyDisabled && app.isEnabled) {
                continue
            }
            if (query.isNotEmpty()) {
                val match = app.label.lowercase().contains(query) ||
                    app.packageName.lowercase().contains(query) ||
                    app.versionName.lowercase().contains(query)
                if (!match) continue
            }
            displayedApps.add(app)
        }
        if (currentTab == 2) {
            // Safest first: Recommended, Advanced, Expert, Unsafe (the chosen order within each).
            displayedApps.sortBy { bloat[it.packageName]?.removal?.ordinal ?: Int.MAX_VALUE }
        }

        adapter.notifyDataSetChanged()
        binding.emptyText.visibility = if (displayedApps.isEmpty()) View.VISIBLE else View.GONE
        checkInitialTargetPackage()
    }

    private fun showSortDialog() {
        val sortOptions = arrayOf(
            getString(R.string.om_apps_sort_name_az),
            getString(R.string.om_apps_sort_name_za),
            getString(R.string.om_apps_sort_pkg_az),
            getString(R.string.om_apps_sort_size_desc),
            getString(R.string.om_apps_sort_size_asc),
            getString(R.string.om_apps_sort_updated),
            getString(R.string.om_apps_sort_installed),
            getString(R.string.om_apps_sort_target_sdk)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_apps_sort_title)
            .setSingleChoiceItems(sortOptions, currentSortOrder) { dialog, which ->
                currentSortOrder = which
                applySort()
                filterApps()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showAppDetails(app: AppModel) {
        val detailsStart = android.os.SystemClock.elapsedRealtime()
        val dialogBinding = DialogInstalledAppDetailsBinding.inflate(layoutInflater)
        // The layout's texts are written for a dark dialog; in the light theme the white titles
        // vanished on the white surface (user report). Map them to the theme's text colors.
        recolorTextsForTheme(dialogBinding.root, OpenManagerPalette.from(this))
        val cachedIcon = NativeAppIconLoader.getCached(app.packageName)
        if (cachedIcon != null) {
            dialogBinding.dialogAppIcon.setImageDrawable(cachedIcon)
        } else {
            dialogBinding.dialogAppIcon.setImageResource(R.drawable.file_apk_icon)
            lifecycleScope.launch(Dispatchers.IO) {
                val icon = NativeAppIconLoader.loadIcon(this@InstalledAppsActivity, app.packageName, app.lastUpdateTime)
                if (icon != null) {
                    withContext(Dispatchers.Main) {
                        dialogBinding.dialogAppIcon.setImageDrawable(icon)
                    }
                }
            }
        }
        dialogBinding.dialogAppName.text = app.label
        dialogBinding.dialogAppPackage.text = app.packageName
        dialogBinding.dialogAppVersionSize.text = "v${app.versionName} (${app.versionCode}) • ${formatSize(app.sizeBytes)}"
        val minSdkStr = if (app.minSdkVersion > 0) app.minSdkVersion.toString() else "N/A"
        dialogBinding.dialogAppSdk.text = "Min SDK: $minSdkStr • Target SDK: ${app.targetSdkVersion}"

        if (app.isSplit) {
            dialogBinding.dialogAppSplits.visibility = View.VISIBLE
            dialogBinding.dialogAppSplits.text = getString(R.string.om_apps_splits_count_format, app.splitCount)
        } else {
            dialogBinding.dialogAppSplits.visibility = View.GONE
        }

        val palette = OpenManagerPalette.from(this)
        val bloatEntry = bloat[app.packageName]
        if (bloatEntry != null) {
            val color = removalColor(bloatEntry.removal)
            dialogBinding.layoutBloat.visibility = View.VISIBLE
            dialogBinding.layoutBloat.background = badgeBackground(color, 8f)
            dialogBinding.tvBloatLevel.text = getString(R.string.om_bloat_card_title, getString(removalLabel(bloatEntry.removal)))
            dialogBinding.tvBloatLevel.setTextColor(color)
            dialogBinding.tvBloatDescription.text = buildString {
                append(getString(removalDescription(bloatEntry.removal)))
                if (bloatEntry.description.isNotBlank()) append("\n\n").append(bloatEntry.description.trim())
                if (bloatEntry.neededBy.isNotEmpty()) {
                    append("\n\n").append(getString(R.string.om_bloat_needed_by, bloatEntry.neededBy.joinToString(", ")))
                }
                if (bloatEntry.dependencies.isNotEmpty()) {
                    append("\n").append(getString(R.string.om_bloat_depends_on, bloatEntry.dependencies.joinToString(", ")))
                }
                append("\n\n").append(getString(R.string.om_bloat_card_source, bloatEntry.source))
            }
            dialogBinding.tvBloatDescription.setTextColor(palette.textSecondary)
        }
        showAppInfo(app, dialogBinding.tvAppInfo, palette)

        val isRoot = ApkInstallHelper.isRootAvailable()
        val apkParentDir = File(app.sourceDir).parentFile?.absolutePath ?: app.sourceDir
        if (apkParentDir.isNotEmpty()) {
            dialogBinding.tvLocateApkSubtitle.text = apkParentDir
        }
        dialogBinding.tvLocateDataSubtitle.text =
            "/data/data/${app.packageName} • Android/data/${app.packageName}"

        // Root or Shizuku: both run these commands (PrivilegedCommand).
        if (isRoot || me.zhanghai.android.files.provider.root.ShizukuManager.ready()) {
            dialogBinding.layoutRootActions.visibility = View.VISIBLE
            dialogBinding.tvDebloatTitle.setText(if (app.isInstalled) R.string.om_app_debloat_title else R.string.om_app_restore_title)
            dialogBinding.tvDebloatSubtitle.setText(if (app.isInstalled) R.string.om_app_debloat_desc else R.string.om_app_restore_desc)
            val hidden = AppInfoDetails.isHidden(packageManager, app.packageName, app.isInstalled)
            dialogBinding.btnActionHide.visibility = if (app.isInstalled) View.VISIBLE else View.GONE
            dialogBinding.btnActionHide.tag = hidden
            dialogBinding.tvHideTitle.setText(if (hidden) R.string.om_app_unhide_title else R.string.om_app_hide_title)
            dialogBinding.tvHideSubtitle.setText(if (hidden) R.string.om_app_unhide_desc else R.string.om_app_hide_desc)
            dialogBinding.tvToggleEnableTitle.text = getString(
                if (app.isEnabled) R.string.om_app_disable_root else R.string.om_apps_enable_root
            )
            dialogBinding.tvToggleEnableSubtitle.text = getString(
                if (app.isEnabled) R.string.om_app_disable_root_desc else R.string.om_apps_enable_root_desc
            )
        } else {
            dialogBinding.layoutRootActions.visibility = View.GONE
        }
        // Always offered (owner request): a tap asks for root, then for Shizuku (see
        // acquireBackupAccess). Shizuku cannot read the app's private data.
        dialogBinding.layoutBackupActions.visibility = View.VISIBLE

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()

        // 1. Extraer APK
        dialogBinding.btnActionExtract.setOnClickListener {
            dialog.dismiss()
            extractApk(app)
        }

        // 2. Localizar APK en el explorador
        dialogBinding.btnActionLocateApk.setOnClickListener {
            dialog.dismiss()
            val apkFile = File(app.sourceDir)
            val targetDir = apkFile.parentFile?.absolutePath ?: app.sourceDir
            if (targetDir.isNotEmpty() && (apkFile.exists() || File(targetDir).exists() || isRoot)) {
                openPathInExplorer(targetDir)
            } else {
                Toast.makeText(
                    this,
                    getString(R.string.om_app_locate_apk_inaccessible, targetDir.ifEmpty { app.packageName }),
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        // 3. Localizar Datos en el explorador (/data/data, Android/data, Android/obb)
        dialogBinding.btnActionLocateData.setOnClickListener {
            dialog.dismiss()
            showLocateDataDialog(app)
        }

        // 4. Abrir aplicación
        dialogBinding.btnActionLaunch.setOnClickListener {
            dialog.dismiss()
            val launchIntent = packageManager.getLaunchIntentForPackage(app.packageName)
            if (launchIntent != null) {
                try {
                    startActivity(launchIntent)
                } catch (e: Exception) {
                    Toast.makeText(this, R.string.om_app_no_launchable_ui, Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, R.string.om_app_no_launchable_ui, Toast.LENGTH_SHORT).show()
            }
        }

        // 4b. Ver Componentes (App Manager Style)
        dialogBinding.btnActionViewComponents.setOnClickListener {
            dialog.dismiss()
            AppDetailsViewerHelper.showComponentsViewer(this, app.packageName, app.label, File(app.sourceDir))
        }

        // 4c. Ver AndroidManifest.xml decodificado
        dialogBinding.btnActionViewManifest.setOnClickListener {
            dialog.dismiss()
            AppDetailsViewerHelper.showManifestViewer(this, File(app.sourceDir), app.label)
        }

        // 4d. Edición Rápida (Quick Edit)
        dialogBinding.btnActionQuickEdit.setOnClickListener {
            dialog.dismiss()
            val apkFile = File(app.sourceDir)
            val fileItem = Paths.get(apkFile.absolutePath).createFallbackFileItem(apkFile)
            if (fileItem != null) {
                ApkQuickEditDialogFragment.show(fileItem, this)
            } else {
                Toast.makeText(this, R.string.om_apps_prepare_apk_error, Toast.LENGTH_SHORT).show()
            }
        }

        // 4e. Descompilar a Java (JADX)
        dialogBinding.btnActionDecompileJava.setOnClickListener {
            dialog.dismiss()
            if (app.sourceDir.isNotEmpty()) {
                ApktoolHelper.decompileJava(this, Paths.get(app.sourceDir))
            } else {
                Toast.makeText(this, R.string.om_apps_prepare_apk_error, Toast.LENGTH_SHORT).show()
            }
        }

        // 5. Ajustes de la aplicación
        dialogBinding.btnActionDetails.setOnClickListener {
            dialog.dismiss()
            try {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${app.packageName}")
                }
                startActivity(intent)
            } catch (_: Exception) {}
        }

        // 6. Copiar información
        dialogBinding.btnActionCopyInfo.setOnClickListener {
            dialog.dismiss()
            showCopyInfoDialog(app)
        }

        // 7. Compartir APK
        dialogBinding.btnActionShare.setOnClickListener {
            dialog.dismiss()
            val apkFile = File(app.sourceDir)
            if (apkFile.exists() && apkFile.canRead()) {
                try {
                    val uri = Paths.get(apkFile.absolutePath).fileProviderUri
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = MimeType.APK.value
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(shareIntent, getString(R.string.om_apps_share_chooser_format, app.label)))
                } catch (e: Exception) {
                    Toast.makeText(this, getString(R.string.om_apps_share_error_format, e.message ?: ""), Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, R.string.om_apps_extract_first_to_share, Toast.LENGTH_SHORT).show()
            }
        }

        // 8. Google Play Store
        dialogBinding.btnActionPlayStore.setOnClickListener {
            dialog.dismiss()
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${app.packageName}"))
                startActivity(intent)
            } catch (e: Exception) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${app.packageName}"))
                startActivity(intent)
            }
        }

        // 9. Desinstalar (doble confirmación)
        dialogBinding.btnActionUninstall.setOnClickListener {
            dialog.dismiss()
            confirmTwice(
                title1 = getString(R.string.om_app_uninstall_confirm1_title, app.label),
                msg1 = getString(R.string.om_app_uninstall_confirm1_msg, app.label, app.packageName),
                title2 = getString(R.string.om_app_uninstall_confirm2_title),
                msg2 = getString(R.string.om_app_uninstall_confirm2_msg, app.label, app.packageName),
                actionLabel = getString(R.string.om_app_uninstall_btn)
            ) {
                uninstallOne(app.packageName)
            }
        }

        // 10. Root: Forzar detención
        dialogBinding.btnActionForceStop.setOnClickListener {
            dialog.dismiss()
            lifecycleScope.launch(Dispatchers.IO) {
                val result = PrivilegedCommand.run("am force-stop ${app.packageName.escapeShellArg()}")
                withContext(Dispatchers.Main) {
                    if (result.isSuccess) {
                        Toast.makeText(this@InstalledAppsActivity, R.string.om_apps_stopped_root, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@InstalledAppsActivity, if (result.via == PrivilegedCommand.Via.NONE) R.string.om_apps_needs_root_or_shizuku else R.string.om_apps_force_stop_error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        // 11. Root: Limpiar datos
        dialogBinding.btnActionClearData.setOnClickListener {
            dialog.dismiss()
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.om_apps_clear_data_title)
                .setMessage(getString(R.string.om_apps_clear_data_msg_format, app.label))
                .setPositiveButton(R.string.om_apps_clear_btn) { _, _ ->
                    lifecycleScope.launch(Dispatchers.IO) {
                        val result = PrivilegedCommand.run("pm clear ${app.packageName.escapeShellArg()}")
                        withContext(Dispatchers.Main) {
                            if (result.isSuccess) {
                                Toast.makeText(this@InstalledAppsActivity, R.string.om_apps_clear_data_success, Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(this@InstalledAppsActivity, if (result.via == PrivilegedCommand.Via.NONE) R.string.om_apps_needs_root_or_shizuku else R.string.om_apps_clear_data_error, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        // 12. Root: Alternar Habilitar/Inhabilitar (doble confirmación)
        dialogBinding.btnActionToggleEnable.setOnClickListener {
            dialog.dismiss()
            val newEnable = !app.isEnabled
            val title1 = getString(
                if (newEnable) R.string.om_app_enable_confirm1_title else R.string.om_app_disable_confirm1_title,
                app.label
            )
            val msg1 = getString(
                if (newEnable) R.string.om_app_enable_confirm1_msg else R.string.om_app_disable_confirm1_msg,
                app.label,
                app.packageName
            )
            val title2 = getString(
                if (newEnable) R.string.om_app_enable_confirm2_title else R.string.om_app_disable_confirm2_title
            )
            val msg2 = getString(
                if (newEnable) R.string.om_app_enable_confirm2_msg else R.string.om_app_disable_confirm2_msg,
                app.label,
                app.packageName
            )
            val actionLabel = getString(
                if (newEnable) R.string.om_app_enable_btn else R.string.om_app_disable_btn
            )
            confirmTwice(title1, msg1, title2, msg2, actionLabel) {
                val cmdStr = if (newEnable) {
                    "pm enable ${app.packageName.escapeShellArg()}"
                } else {
                    "pm disable-user --user 0 ${app.packageName.escapeShellArg()}"
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    val result = PrivilegedCommand.run(cmdStr)
                    withContext(Dispatchers.Main) {
                        if (result.isSuccess) {
                            val msgRes = if (newEnable) R.string.om_apps_enabled_toast else R.string.om_apps_disabled_toast
                            Toast.makeText(this@InstalledAppsActivity, msgRes, Toast.LENGTH_SHORT).show()
                            loadApps(forceRefresh = true)
                        } else {
                            Toast.makeText(this@InstalledAppsActivity, if (result.via == PrivilegedCommand.Via.NONE) R.string.om_apps_needs_root_or_shizuku else R.string.om_apps_toggle_state_error, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        // Debloat: remove for this user only, or bring it back (owner request, like App Manager).
        dialogBinding.btnActionDebloat.setOnClickListener {
            dialog.dismiss()
            if (app.isInstalled) confirmDebloat(app, bloatEntry) else runDebloatCommand(app, restore = true)
        }

        // Hide / unhide (pm hide): installed but invisible, like App Manager's "Hide".
        dialogBinding.btnActionHide.setOnClickListener {
            dialog.dismiss()
            val hide = dialogBinding.btnActionHide.tag != true
            if (!hide) {
                runHideCommand(app, hide = false)
            } else {
                MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.om_app_hide_title) + ": " + app.label)
                    .setMessage(R.string.om_app_hide_confirm)
                    .setPositiveButton(R.string.om_app_hide_title) { _, _ -> runHideCommand(app, hide = true) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        dialogBinding.btnActionBackup.setOnClickListener {
            dialog.dismiss()
            acquireBackupAccess(allowShizuku = true) { via ->
                if (via == PrivilegedCommand.Via.NONE) showBackupNeedsAccess() else backupApp(app, via)
            }
        }
        dialogBinding.btnActionRestore.setOnClickListener {
            dialog.dismiss()
            // The list also deletes backups, which needs no root: restoring asks for it.
            showBackups(app)
        }

        dialog.show()
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d("OMApps", "Details shown ms=${android.os.SystemClock.elapsedRealtime() - detailsStart}")
        }
    }

    /** The App Manager style facts (installer, UID, native code, signature, state), loaded off the main thread. */
    private fun showAppInfo(app: AppModel, target: android.widget.TextView, palette: OpenManagerPalette) {
        val fullDate = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        lifecycleScope.launch(Dispatchers.IO) {
            val info = AppInfoDetails.load(this@InstalledAppsActivity, app)
            withContext(Dispatchers.Main) {
                val text = android.text.SpannableStringBuilder()
                fun row(labelRes: Int, value: String) {
                    if (text.isNotEmpty()) text.append('\n')
                    val start = text.length
                    text.append(getString(labelRes)).append(": ")
                    text.setSpan(android.text.style.ForegroundColorSpan(palette.textSecondary), start, text.length, 0)
                    val valueStart = text.length
                    text.append(value)
                    text.setSpan(android.text.style.ForegroundColorSpan(palette.textPrimary), valueStart, text.length, 0)
                }
                val unknown = getString(R.string.om_app_info_unknown)
                if (info != null) {
                    row(R.string.om_app_info_state, info.states.joinToString(" · ") { getString(it) })
                    row(R.string.om_app_info_installer, when {
                        info.installerPackage == null -> unknown
                        info.installerLabel != null -> "${info.installerLabel} (${info.installerPackage})"
                        else -> info.installerPackage
                    })
                    row(R.string.om_app_info_uid, info.uid.toString())
                    row(R.string.om_app_info_process, info.processName)
                    row(R.string.om_app_info_native, info.abis.joinToString(", ").ifEmpty { getString(R.string.om_app_info_none) })
                }
                row(R.string.om_app_info_installed, if (app.firstInstallTime > 0) fullDate.format(Date(app.firstInstallTime)) else unknown)
                row(R.string.om_app_info_updated, if (app.lastUpdateTime > 0) fullDate.format(Date(app.lastUpdateTime)) else unknown)
                if (info != null) row(R.string.om_app_info_signature, info.sha256 ?: unknown)
                target.text = text
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    android.util.Log.d("OMApps", "Info ${app.packageName}: ${text.toString().replace('\n', '|')}")
                }
            }
        }
    }

    private fun confirmDebloat(app: AppModel, entry: DebloatList.Entry?) {
        val levelText = if (entry != null) {
            getString(R.string.om_bloat_card_title, getString(removalLabel(entry.removal))) + "\n" +
                getString(removalDescription(entry.removal)) +
                if (entry.neededBy.isNotEmpty()) "\n" + getString(R.string.om_bloat_needed_by, entry.neededBy.joinToString(", ")) else ""
        } else {
            getString(R.string.om_app_debloat_not_listed)
        }
        confirmTwice(
            title1 = getString(R.string.om_app_debloat_confirm1_title, app.label),
            msg1 = getString(R.string.om_app_debloat_confirm1_msg, app.label, app.packageName, levelText),
            title2 = getString(R.string.om_app_debloat_confirm2_title),
            msg2 = getString(R.string.om_app_debloat_confirm2_msg, app.label, app.packageName),
            actionLabel = getString(R.string.om_app_debloat_btn)
        ) {
            runDebloatCommand(app, restore = false)
        }
    }

    private fun runDebloatCommand(app: AppModel, restore: Boolean) {
        val pkg = app.packageName.escapeShellArg()
        val command = if (restore) DebloatList.restoreCommand(pkg) else DebloatList.uninstallCommand(pkg)
        lifecycleScope.launch(Dispatchers.IO) {
            val result = PrivilegedCommand.run(command)
            // pm reports some failures with exit code 0: trust its text too.
            val ok = result.isSuccess && !result.output.contains("Failure") && !result.output.contains("Exception")
            withContext(Dispatchers.Main) {
                val message = when {
                    result.via == PrivilegedCommand.Via.NONE -> getString(R.string.om_apps_needs_root_or_shizuku)
                    ok -> getString(if (restore) R.string.om_app_restore_done else R.string.om_app_debloat_done)
                    else -> getString(if (restore) R.string.om_app_restore_error else R.string.om_app_debloat_error) +
                        result.output.trim().take(200).let { if (it.isEmpty()) "" else "\n$it" }
                }
                Toast.makeText(this@InstalledAppsActivity, message, Toast.LENGTH_LONG).show()
                if (ok) loadApps(forceRefresh = true)
            }
        }
    }

    private fun runHideCommand(app: AppModel, hide: Boolean) {
        val command = AppInfoDetails.hideCommand(app.packageName.escapeShellArg(), hide)
        lifecycleScope.launch(Dispatchers.IO) {
            val result = PrivilegedCommand.run(command)
            val ok = result.isSuccess && AppInfoDetails.hideSucceeded(result.output, hide)
            android.util.Log.d("OMApps", "Hide ${app.packageName} hide=$hide via=${result.via} ok=$ok")
            withContext(Dispatchers.Main) {
                val message = when {
                    result.via == PrivilegedCommand.Via.NONE -> getString(R.string.om_apps_needs_root_or_shizuku)
                    ok -> getString(if (hide) R.string.om_app_hide_done else R.string.om_app_unhide_done, app.label)
                    else -> getString(R.string.om_app_hide_error) +
                        result.output.trim().take(200).let { if (it.isEmpty()) "" else "\n$it" }
                }
                Toast.makeText(this@InstalledAppsActivity, message, Toast.LENGTH_LONG).show()
                if (ok) loadApps(forceRefresh = true)
            }
        }
    }

    /** White text → the theme's primary text color, greys → secondary; accent colors stay. */
    private fun recolorTextsForTheme(view: View, palette: OpenManagerPalette) {
        if (view is android.widget.TextView) {
            when (view.currentTextColor and 0x00FFFFFF) {
                0xFFFFFF -> view.setTextColor(palette.textPrimary)
                0x888888, 0xBBBBBB, 0x666666 -> view.setTextColor(palette.textSecondary)
            }
        }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) recolorTextsForTheme(view.getChildAt(i), palette)
        }
    }

    /** A modal "working…" dialog while a root job runs. */
    private fun progressDialog(messageRes: Int): androidx.appcompat.app.AlertDialog =
        MaterialAlertDialogBuilder(this)
            .setMessage(messageRes)
            .setCancelable(false)
            .show()

    /**
     * Root if the app has it or is granted it now, else Shizuku if it runs (asking for its
     * permission when needed), else NONE. [allowShizuku] false: root or NONE.
     */
    private fun acquireBackupAccess(allowShizuku: Boolean, onResult: (PrivilegedCommand.Via) -> Unit) {
        lifecycleScope.launch(Dispatchers.IO) {
            val root = runCatching {
                if (Shell.isAppGrantedRoot() != true) {
                    // A shell cached without root would never ask again: let libsu try su anew.
                    Shell.getCachedShell()?.let { if (!it.isRoot) it.close() }
                    me.zhanghai.android.files.provider.root.LibSuFileServiceLauncher.initBuilder()
                    Shell.cmd("id").exec()
                }
                Shell.isAppGrantedRoot() == true
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                val shizuku = me.zhanghai.android.files.provider.root.ShizukuManager
                when {
                    root -> onResult(PrivilegedCommand.Via.ROOT)
                    !allowShizuku -> onResult(PrivilegedCommand.Via.NONE)
                    shizuku.ready() -> onResult(PrivilegedCommand.Via.SHIZUKU)
                    shizuku.isAvailable() -> shizuku.requestPermission(this@InstalledAppsActivity) { granted ->
                        onResult(if (granted) PrivilegedCommand.Via.SHIZUKU else PrivilegedCommand.Via.NONE)
                    }
                    else -> onResult(PrivilegedCommand.Via.NONE)
                }
            }
        }
    }

    private fun showBackupNeedsAccess() {
        val shizuku = me.zhanghai.android.files.provider.root.ShizukuManager
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_backup_failed)
            .setMessage(R.string.om_backup_needs_access)
            .setPositiveButton(android.R.string.ok, null)
            .apply {
                if (shizuku.isInstalled(this@InstalledAppsActivity)) {
                    setNeutralButton(R.string.action_open_shizuku) { _, _ ->
                        shizuku.openShizukuApp(this@InstalledAppsActivity)
                    }
                }
            }
            .show()
    }

    private fun backupApp(app: AppModel, via: PrivilegedCommand.Via) {
        val progress = progressDialog(R.string.om_backup_working)
        lifecycleScope.launch(Dispatchers.IO) {
            val result = AppBackupManager.backup(app, via)
            withContext(Dispatchers.Main) {
                progress.dismiss()
                val message = if (result.isSuccess && !result.privateData) {
                    getString(R.string.om_backup_shizuku_partial) + "\n\n" + result.message
                } else {
                    result.message
                }
                MaterialAlertDialogBuilder(this@InstalledAppsActivity)
                    .setTitle(if (result.isSuccess) R.string.om_backup_done else R.string.om_backup_failed)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                    .apply {
                        if (result.isSuccess) {
                            setNeutralButton(R.string.om_backup_show_folder) { _, _ -> openPathInExplorer(result.message) }
                        }
                    }
                    .show()
            }
        }
    }

    private fun showBackups(app: AppModel) {
        lifecycleScope.launch(Dispatchers.IO) {
            val backups = AppBackupManager.list(app.packageName)
            withContext(Dispatchers.Main) {
                if (backups.isEmpty()) {
                    Toast.makeText(this@InstalledAppsActivity, R.string.om_backup_none, Toast.LENGTH_SHORT).show()
                    return@withContext
                }
                val dateFormat = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                val rows = backups.map {
                    dateFormat.format(Date(it.date)) + "\nv" + it.versionName + " · " + formatSize(it.sizeBytes)
                }.toTypedArray()
                MaterialAlertDialogBuilder(this@InstalledAppsActivity)
                    .setTitle(getString(R.string.om_backup_list_title, app.label))
                    .setItems(rows) { _, which -> chooseBackupAction(app, backups[which]) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun chooseBackupAction(app: AppModel, backup: AppBackupManager.Backup) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_backup_restore)
            .setMessage(getString(R.string.om_backup_restore_confirm, app.label))
            .setPositiveButton(R.string.om_backup_restore) { _, _ ->
                acquireBackupAccess(allowShizuku = false) { via ->
                    if (via == PrivilegedCommand.Via.ROOT) {
                        restoreBackup(app, backup)
                    } else {
                        MaterialAlertDialogBuilder(this@InstalledAppsActivity)
                            .setMessage(R.string.om_backup_restore_needs_root)
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                }
            }
            .setNeutralButton(R.string.delete) { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) { AppBackupManager.delete(backup) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun restoreBackup(app: AppModel, backup: AppBackupManager.Backup) {
        val progress = progressDialog(R.string.om_backup_restoring)
        lifecycleScope.launch(Dispatchers.IO) {
            val result = AppBackupManager.restore(app.packageName, backup)
            withContext(Dispatchers.Main) {
                progress.dismiss()
                val notes = result.notes
                val warnings = if (result.isSuccess && notes != null) restoreWarnings(notes) else emptyList()
                if (warnings.isEmpty()) {
                    Toast.makeText(
                        this@InstalledAppsActivity,
                        if (result.isSuccess) getString(R.string.om_backup_restored) else getString(R.string.om_backup_restore_failed, result.message),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    // A new user id or ANDROID_ID: said, not hidden in a toast (sessions may close).
                    MaterialAlertDialogBuilder(this@InstalledAppsActivity)
                        .setTitle(R.string.om_backup_restored)
                        .setMessage(warnings.joinToString("\n\n"))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }
    }

    private fun restoreWarnings(notes: AppBackupScripts.RestoreNotes): List<String> = buildList {
        if (notes.uidChanged) {
            add(getString(R.string.om_backup_restore_new_uid, notes.oldUid.toString(), notes.newUid.toString()))
        }
        notes.ssaidChangedFrom?.let { add(getString(R.string.om_backup_restore_ssaid_changed, it)) }
    }

    private fun openPathInExplorer(path: String) {
        try {
            val intent = FileListActivity.createViewIntent(Paths.get(path))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(intent)
            finish()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                getString(R.string.om_app_locate_apk_inaccessible, path),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showLocateDataDialog(app: AppModel) {
        val internalPath = if (app.dataDir.isNotEmpty() && !app.dataDir.startsWith("/data/user/0/")) {
            app.dataDir
        } else {
            "/data/data/${app.packageName}"
        }
        val externalPath = "/storage/emulated/0/Android/data/${app.packageName}"
        val obbPath = "/storage/emulated/0/Android/obb/${app.packageName}"

        val labels = arrayOf(
            "${getString(R.string.om_app_locate_data_internal)}\n$internalPath",
            "${getString(R.string.om_app_locate_data_external)}\n$externalPath",
            "${getString(R.string.om_app_locate_data_obb)}\n$obbPath"
        )
        val paths = arrayOf(internalPath, externalPath, obbPath)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_app_locate_data_title)
            .setItems(labels) { _, which ->
                openPathInExplorer(paths[which])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmTwice(
        title1: String,
        msg1: String,
        title2: String,
        msg2: String,
        actionLabel: String,
        onConfirmed: () -> Unit
    ) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title1)
            .setMessage(msg1)
            .setPositiveButton(R.string.om_app_continue_btn) { _, _ ->
                MaterialAlertDialogBuilder(this)
                    .setTitle(title2)
                    .setMessage(msg2)
                    .setPositiveButton(actionLabel) { _, _ -> onConfirmed() }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showCopyInfoDialog(app: AppModel) {
        val certSha256 = getCertificateSha256(this, app.packageName)
        val infoItems = arrayOf(
            getString(R.string.om_apps_info_name_format, app.label),
            getString(R.string.om_apps_info_pkg_format, app.packageName),
            getString(R.string.om_apps_info_version_format, app.versionName, app.versionCode),
            getString(R.string.om_apps_info_apk_path_format, app.sourceDir),
            getString(R.string.om_apps_info_data_path_format, app.dataDir),
            getString(R.string.om_apps_info_sha256_format, certSha256),
            getString(R.string.om_apps_copy_full_report)
        )

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_app_copy_info)
            .setItems(infoItems) { _, which ->
                val textToCopy = when (which) {
                    0 -> app.label
                    1 -> app.packageName
                    2 -> "${app.versionName} (${app.versionCode})"
                    3 -> app.sourceDir
                    4 -> app.dataDir
                    5 -> certSha256
                    6 -> """
                        App: ${app.label}
                        Package: ${app.packageName}
                        Version: ${app.versionName} (${app.versionCode})
                        Target SDK: ${app.targetSdkVersion}
                        Min SDK: ${app.minSdkVersion}
                        Size: ${formatSize(app.sizeBytes)}
                        APK Path: ${app.sourceDir}
                        Data Path: ${app.dataDir}
                        SHA-256: $certSha256
                    """.trimIndent()
                    else -> ""
                }
                clipboardManager.copyText(textToCopy, this)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun extractApk(app: AppModel) {
        val targetDir = extractTargetDir()
        val safeLabel = safeLabel(app)

        if (app.isSplit) {
            val options = arrayOf(
                getString(R.string.antisplit_extract_merged),
                getString(R.string.antisplit_extract_apks)
            )
            MaterialAlertDialogBuilder(this)
                .setTitle(app.label)
                .setItems(options) { _, which ->
                    performExtractApp(app, targetDir, safeLabel, mergeAntiSplit = (which == 0))
                }
                .show()
            return
        }

        performExtractApp(app, targetDir, safeLabel, mergeAntiSplit = false)
    }

    private fun safeLabel(app: AppModel): String = app.label.replace(Regex("[\\\\/:*?\"<>|\\s]"), "_")

    private fun extractTargetDir(): File {
        // The folder chosen in Settings (owner request), else OM2/apks.
        val chosen = me.zhanghai.android.files.settings.Settings.APK_EXTRACT_DIR.valueCompat.trim()
        val baseDir = File(chosen.ifEmpty { "/storage/emulated/0/OM2/apks" })
        baseDir.mkdirs()
        if (chosen.isNotEmpty() && !(baseDir.isDirectory && baseDir.canWrite())) {
            Toast.makeText(this, getString(R.string.om_apps_extract_dir_unusable, chosen), Toast.LENGTH_LONG).show()
        }
        val targetDir: File = when {
            baseDir.exists() && baseDir.canWrite() -> baseDir
            else -> {
                val downloads = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "OM2")
                downloads.mkdirs()
                if (downloads.exists() && downloads.canWrite()) downloads else (getExternalFilesDir(null) ?: filesDir)
            }
        }
        return targetDir
    }

    private fun performExtractApp(
        app: AppModel,
        targetDir: File,
        safeLabel: String,
        mergeAntiSplit: Boolean
    ) {
        val extension = if (app.isSplit && !mergeAntiSplit) "apks" else "apk"
        val destFile = File(targetDir, "${safeLabel}_v${app.versionName}.$extension")

        val message = if (mergeAntiSplit) {
            getString(R.string.antisplit_merging_progress)
        } else {
            getString(R.string.om_apps_extracting_format, app.label, targetDir.path)
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            val success = try {
                if (mergeAntiSplit) {
                    me.zhanghai.android.files.filelist.AntiSplitEngine.mergeInstalledApp(
                        context = this@InstalledAppsActivity,
                        app = app,
                        outputFile = destFile
                    )
                } else if (app.isSplit) {
                    extractSplitApk(app, destFile)
                } else {
                    extractSingleApk(app.sourceDir, destFile)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                false
            }

            withContext(Dispatchers.Main) {
                binding.progressBar.visibility = View.GONE
                if (success && destFile.exists() && destFile.length() > 0) {
                    android.util.Log.d("OMApps", "Extracted ${destFile.path} bytes=${destFile.length()}")
                    val snackbar = Snackbar.make(
                        binding.root,
                        getString(R.string.om_apps_extracted_format, destFile.name, formatSize(destFile.length())),
                        Snackbar.LENGTH_LONG
                    )
                    snackbar.setAction(R.string.om_apps_locate_btn) {
                        val viewIntent = FileListActivity.createViewIntent(Paths.get(destFile.parentFile!!.absolutePath))
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        startActivity(viewIntent)
                        finish()
                    }
                    snackbar.show()
                } else {
                    Toast.makeText(
                        this@InstalledAppsActivity,
                        R.string.om_apps_extract_error,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun extractSingleApk(sourcePath: String, destFile: File): Boolean {
        return try {
            val src = File(sourcePath)
            if (src.canRead()) {
                FileInputStream(src).channel.use { inChannel ->
                    FileOutputStream(destFile).channel.use { outChannel ->
                        val size = inChannel.size()
                        var transferred = 0L
                        while (transferred < size) {
                            transferred += inChannel.transferTo(transferred, size - transferred, outChannel)
                        }
                    }
                }
                destFile.exists() && destFile.length() > 0
            } else if (ApkInstallHelper.isRootAvailable()) {
                val cmd = Shell.cmd("cp ${sourcePath.escapeShellArg()} ${destFile.absolutePath.escapeShellArg()} && chmod 644 ${destFile.absolutePath.escapeShellArg()}").exec()
                cmd.isSuccess
            } else {
                false
            }
        } catch (e: Exception) {
            if (ApkInstallHelper.isRootAvailable()) {
                val cmd = Shell.cmd("cp ${sourcePath.escapeShellArg()} ${destFile.absolutePath.escapeShellArg()} && chmod 644 ${destFile.absolutePath.escapeShellArg()}").exec()
                cmd.isSuccess
            } else {
                false
            }
        }
    }

    private fun extractSplitApk(app: AppModel, destFile: File): Boolean {
        return try {
            java.io.BufferedOutputStream(FileOutputStream(destFile), 128 * 1024).use { fos ->
                ZipOutputStream(fos).use { zos ->
                    zos.setLevel(java.util.zip.Deflater.BEST_SPEED)

                    // 1. base.apk
                    val baseFile = File(app.sourceDir)
                    if (baseFile.canRead()) {
                        zos.putNextEntry(ZipEntry("base.apk"))
                        baseFile.inputStream().buffered(64 * 1024).use { it.copyTo(zos, bufferSize = 64 * 1024) }
                        zos.closeEntry()
                    } else if (ApkInstallHelper.isRootAvailable()) {
                        val tmpBase = File(cacheDir, "tmp_base_${System.currentTimeMillis()}.apk")
                        try {
                            Shell.cmd("cp ${app.sourceDir.escapeShellArg()} ${tmpBase.absolutePath.escapeShellArg()} && chmod 644 ${tmpBase.absolutePath.escapeShellArg()}").exec()
                            if (tmpBase.exists()) {
                                zos.putNextEntry(ZipEntry("base.apk"))
                                tmpBase.inputStream().buffered(64 * 1024).use { it.copyTo(zos, bufferSize = 64 * 1024) }
                                zos.closeEntry()
                            }
                        } finally {
                            tmpBase.delete()
                        }
                    }

                    // 2. split APKs
                    for (splitPath in app.splitSourceDirs) {
                        val splitFile = File(splitPath)
                        val entryName = splitFile.name
                        if (splitFile.canRead()) {
                            zos.putNextEntry(ZipEntry(entryName))
                            splitFile.inputStream().buffered(64 * 1024).use { it.copyTo(zos, bufferSize = 64 * 1024) }
                            zos.closeEntry()
                        } else if (ApkInstallHelper.isRootAvailable()) {
                            val tmpSplit = File(cacheDir, "tmp_split_${System.currentTimeMillis()}_$entryName")
                            try {
                                Shell.cmd("cp ${splitPath.escapeShellArg()} ${tmpSplit.absolutePath.escapeShellArg()} && chmod 644 ${tmpSplit.absolutePath.escapeShellArg()}").exec()
                                if (tmpSplit.exists()) {
                                    zos.putNextEntry(ZipEntry(entryName))
                                    tmpSplit.inputStream().buffered(64 * 1024).use { it.copyTo(zos, bufferSize = 64 * 1024) }
                                    zos.closeEntry()
                                }
                            } finally {
                                tmpSplit.delete()
                            }
                        }
                    }
                }
            }
            destFile.exists() && destFile.length() > 0
        } catch (e: Exception) {
            e.printStackTrace()
            destFile.delete()
            false
        }
    }

    private fun getCertificateSha256(context: Context, packageName: String): String {
        return try {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                ).signingInfo
                if (signingInfo != null) {
                    if (signingInfo.hasMultipleSigners()) {
                        signingInfo.apkContentsSigners
                    } else {
                        signingInfo.signingCertificateHistory
                    }
                } else null
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNATURES
                ).signatures
            }
            val cert = signatures?.firstOrNull()?.toByteArray() ?: return "No disponible"
            val md = MessageDigest.getInstance("SHA-256")
            val digest = md.digest(cert)
            digest.joinToString(":") { "%02X".format(it) }
        } catch (e: Exception) {
            "No disponible"
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.app_manager_menu, menu)
        val searchItem = menu.findItem(R.id.action_search)
        val searchView = searchItem?.actionView as? SearchView
        searchView?.queryHint = getString(R.string.search)
        searchView?.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                searchQuery = query ?: ""
                filterApps()
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                searchQuery = newText ?: ""
                filterApps()
                return true
            }
        })
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                finish()
                return true
            }
            R.id.action_sort -> {
                showSortDialog()
                return true
            }
            R.id.action_refresh -> {
                loadApps(forceRefresh = true)
                return true
            }
            R.id.action_bloat_filter -> {
                showBloatFilterDialog()
                return true
            }
            R.id.action_detections -> {
                startActivity(Intent(this, me.zhanghai.android.files.appmanager.detections.DetectionsActivity::class.java))
                return true
            }
            R.id.action_only_disabled -> {
                onlyDisabled = !onlyDisabled
                item.isChecked = onlyDisabled
                filterApps()
                android.util.Log.d("OMApps", "Only disabled=$onlyDisabled tab=$currentTab shown=${displayedApps.size}")
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    // Several apps at once (user a199): hold an app to start, tap others to add them.
    private val selectedPackages = linkedSetOf<String>()
    private var selectionMode: ActionMode? = null
    private var onlyDisabled = false

    private fun selectedApps(): List<AppModel> = allApps.filter { it.packageName in selectedPackages }

    private fun toggleSelection(app: AppModel) {
        if (!selectedPackages.remove(app.packageName)) selectedPackages += app.packageName
        if (selectedPackages.isEmpty()) {
            selectionMode?.finish()
        } else {
            if (selectionMode == null) selectionMode = startSupportActionMode(selectionCallback)
            selectionMode?.title = getString(R.string.om_apps_selected_count, selectedPackages.size)
        }
        displayedApps.indexOf(app).takeIf { it >= 0 }?.let { adapter.notifyItemChanged(it) }
        android.util.Log.d("OMApps", "Selection ${selectedPackages.size}: ${selectedPackages.joinToString(",")}")
    }

    private val selectionCallback = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            // The bar is shorter than this toolbar: hide what would peek out under it.
            binding.toolbar.visibility = View.INVISIBLE
            menu.add(0, R.id.om_apps_batch_select_all, 0, R.string.select_all)
                .setIcon(R.drawable.select_all_icon_white_24dp)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            menu.add(0, R.id.om_apps_batch_extract, 1, R.string.om_app_extract_apk)
            menu.add(0, R.id.om_apps_batch_force_stop, 2, R.string.om_app_force_stop_root)
            menu.add(0, R.id.om_apps_batch_disable, 3, R.string.om_app_disable_btn)
            menu.add(0, R.id.om_apps_batch_enable, 4, R.string.om_app_enable_btn)
            menu.add(0, R.id.om_apps_batch_uninstall, 5, R.string.om_app_uninstall_btn)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            val apps = selectedApps()
            when (item.itemId) {
                R.id.om_apps_batch_select_all -> {
                    displayedApps.forEach { selectedPackages += it.packageName }
                    mode.title = getString(R.string.om_apps_selected_count, selectedPackages.size)
                    adapter.notifyDataSetChanged()
                    return true
                }
                R.id.om_apps_batch_extract -> batchExtract(apps)
                R.id.om_apps_batch_force_stop -> batchCommand(apps, confirm = null) { "am force-stop ${it.escapeShellArg()}" }
                R.id.om_apps_batch_disable -> batchCommand(apps, confirm = R.string.om_apps_batch_disable_confirm) {
                    "pm disable-user --user 0 ${it.escapeShellArg()}"
                }
                R.id.om_apps_batch_enable -> batchCommand(apps, confirm = null) { "pm enable ${it.escapeShellArg()}" }
                R.id.om_apps_batch_uninstall -> batchUninstall(apps)
                else -> return false
            }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            selectionMode = null
            binding.toolbar.visibility = View.VISIBLE
            selectedPackages.clear()
            adapter.notifyDataSetChanged()
        }
    }

    private fun appList(apps: List<AppModel>): String = apps.joinToString("\n") { "• ${it.label}" }

    /** Plain APKs (.apks for split apps) into the extraction folder, one after another. */
    private fun batchExtract(apps: List<AppModel>) {
        val targetDir = extractTargetDir()
        selectionMode?.finish()
        val progress = progressDialog(R.string.om_apps_batch_working)
        lifecycleScope.launch(Dispatchers.IO) {
            var done = 0
            for (app in apps) {
                val dest = File(targetDir, "${safeLabel(app)}_v${app.versionName}.${if (app.isSplit) "apks" else "apk"}")
                val ok = runCatching {
                    if (app.isSplit) extractSplitApk(app, dest) else extractSingleApk(app.sourceDir, dest)
                }.getOrDefault(false) && dest.length() > 0
                if (ok) done++
                android.util.Log.d("OMApps", "Batch extract ${app.packageName} ok=$ok ${dest.path}")
            }
            withContext(Dispatchers.Main) {
                progress.dismiss()
                Snackbar.make(
                    binding.root,
                    getString(R.string.om_apps_batch_extracted, done, apps.size, targetDir.path),
                    Snackbar.LENGTH_LONG
                ).setAction(R.string.om_apps_locate_btn) {
                    startActivity(
                        FileListActivity.createViewIntent(Paths.get(targetDir.absolutePath))
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    )
                    finish()
                }.show()
            }
        }
    }

    /** One root or Shizuku command per app; [confirm] asks first with the list of apps. */
    private fun batchCommand(apps: List<AppModel>, confirm: Int?, command: (String) -> String) {
        val run = {
            selectionMode?.finish()
            val progress = progressDialog(R.string.om_apps_batch_working)
            lifecycleScope.launch(Dispatchers.IO) {
                var done = 0
                var via = PrivilegedCommand.Via.NONE
                for (app in apps) {
                    val result = PrivilegedCommand.run(command(app.packageName))
                    via = result.via
                    if (result.isSuccess) done++
                    android.util.Log.d("OMApps", "Batch ${command(app.packageName)} ok=${result.isSuccess}")
                    if (via == PrivilegedCommand.Via.NONE) break
                }
                withContext(Dispatchers.Main) {
                    progress.dismiss()
                    if (via == PrivilegedCommand.Via.NONE) {
                        Toast.makeText(this@InstalledAppsActivity, R.string.om_apps_needs_root_or_shizuku, Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(
                            this@InstalledAppsActivity,
                            getString(R.string.om_apps_batch_done, done, apps.size),
                            Toast.LENGTH_SHORT
                        ).show()
                        loadApps(forceRefresh = true)
                    }
                }
            }
        }
        if (confirm == null) {
            run()
        } else {
            MaterialAlertDialogBuilder(this)
                .setMessage(getString(confirm, apps.size, appList(apps)))
                .setPositiveButton(android.R.string.ok) { _, _ -> run() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /**
     * User apps only (system ones go through Debloat). With root or Shizuku they go silently;
     * otherwise Android asks for each one.
     */
    private fun batchUninstall(apps: List<AppModel>) {
        val userApps = apps.filter { !it.isSystem && it.packageName != packageName }
        if (userApps.isEmpty()) {
            Toast.makeText(this, R.string.om_apps_batch_no_user_apps, Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.om_apps_batch_uninstall_confirm, userApps.size, appList(userApps)))
            .setPositiveButton(R.string.om_app_uninstall_btn) { _, _ ->
                if (PrivilegedCommand.available() != PrivilegedCommand.Via.NONE) {
                    batchCommand(userApps, confirm = null) { "pm uninstall ${it.escapeShellArg()}" }
                } else {
                    selectionMode?.finish()
                    for (app in userApps) {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt()
        val index = digitGroups.coerceIn(0, units.size - 1)
        return String.format(Locale.US, "%.1f %s", bytes / Math.pow(1024.0, index.toDouble()), units[index])
    }

    private fun formatDate(timestamp: Long): String {
        return if (timestamp > 0) dateFormat.format(Date(timestamp)) else "—"
    }

    inner class AppsAdapter(
        private val items: List<AppModel>,
        private val onClick: (AppModel) -> Unit,
        private val onLongClick: (AppModel) -> Unit
    ) : RecyclerView.Adapter<AppsAdapter.ViewHolder>() {

        inner class ViewHolder(val binding: InstalledAppItemBinding) : RecyclerView.ViewHolder(binding.root) {
            var iconJob: kotlinx.coroutines.Job? = null
        }

        override fun getItemId(position: Int): Long = items[position].packageName.hashCode().toLong()

        override fun onViewRecycled(holder: ViewHolder) {
            super.onViewRecycled(holder)
            holder.iconJob?.cancel()
            holder.iconJob = null
            if (PerformanceModeManager.isEnabled) {
                holder.binding.appIcon.setImageDrawable(null)
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val b = InstalledAppItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val app = items[position]
            val p = currentPalette ?: OpenManagerPalette.from(this@InstalledAppsActivity)
            with(holder.binding) {
                appName.text = app.label
                appName.setTextColor(p.textPrimary)
                // State first when it matters, then package, version and split marker: one quiet line.
                val stateRes = when {
                    !app.isInstalled -> R.string.om_apps_state_uninstalled
                    !app.isEnabled -> R.string.om_apps_state_disabled
                    else -> 0
                }
                appName.alpha = if (stateRes != 0) 0.55f else 1f
                appPackage.text = buildString {
                    if (stateRes != 0) append(getString(stateRes)).append(" · ")
                    append(app.packageName)
                    if (app.versionName.isNotEmpty()) append(" · ").append(app.versionName)
                    if (app.isSplit) append(" · APKS")
                }
                appPackage.setTextColor(p.textSecondary)
                appSize.text = formatSize(app.sizeBytes)
                appSize.setTextColor(p.textSecondary)
                // The removal level only where it is the point: the Bloatware tab.
                val entry = if (currentTab == 2) bloat[app.packageName] else null
                if (entry != null) {
                    val color = removalColor(entry.removal)
                    appBloatBadge.text = getString(removalLabel(entry.removal))
                    appBloatBadge.setTextColor(color)
                    appBloatBadge.visibility = View.VISIBLE
                    appLevelBar.setBackgroundColor(color)
                    appLevelBar.visibility = View.VISIBLE
                } else {
                    appBloatBadge.visibility = View.GONE
                    appLevelBar.visibility = View.GONE
                }

                holder.iconJob?.cancel()
                holder.iconJob = null
                val cached = NativeAppIconLoader.getCached(app.packageName)
                if (cached != null) {
                    appIcon.setImageDrawable(cached)
                } else {
                    appIcon.setImageResource(R.drawable.file_apk_icon)
                    val tag = app.packageName
                    appIcon.tag = tag
                    holder.iconJob = lifecycleScope.launch(Dispatchers.IO) {
                        val drawable = NativeAppIconLoader.loadIcon(this@InstalledAppsActivity, app.packageName, app.lastUpdateTime)
                        if (drawable != null) {
                            withContext(Dispatchers.Main) {
                                if (appIcon.tag == tag) {
                                    appIcon.setImageDrawable(drawable)
                                }
                            }
                        }
                    }
                }

                root.setOnClickListener {
                    onClick(app)
                }
                root.setOnLongClickListener {
                    onLongClick(app)
                    true
                }
                val selected = app.packageName in selectedPackages
                root.isActivated = selected
                root.foreground = if (selected) {
                    android.graphics.drawable.ColorDrawable((p.accentColor and 0x00FFFFFF) or 0x33000000)
                } else {
                    null
                }
            }
        }
    }
}
