/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import me.zhanghai.android.files.ui.tintNavigationIconLikeActions
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.SearchView
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import java8.nio.file.Path
import java8.nio.file.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.databinding.ActivityDexEditorBinding
import me.zhanghai.android.files.databinding.ItemDexClassBinding
import me.zhanghai.android.files.databinding.ItemDexStringBinding
import me.zhanghai.android.files.filelist.ApkSignerHelper
import me.zhanghai.android.files.provider.archive.ArchiveWriteBack
import me.zhanghai.android.files.provider.archive.archiveFile
import me.zhanghai.android.files.provider.archive.outermostArchiveFile
import me.zhanghai.android.files.provider.common.newOutputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.ui.applyEdgeToEdgeInsets
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.util.copyText
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.extraPathList
import java.io.File
import java.io.FileInputStream

class DexEditorActivity : AppActivity() {

    private data class LoadedDex(
        val originalPath: Path,
        val displayName: String,
        val localFile: File,
        var lastModified: Long,
        var dirty: Boolean = false
    )

    private lateinit var binding: ActivityDexEditorBinding
    private val initialPaths = mutableListOf<Path>()
    private val dexEntries = mutableListOf<LoadedDex>()
    private val membersByClass = HashMap<String, List<String>>()
    private val matchedMemberByClass = HashMap<String, String>()
    private var filterJob: Job? = null

    private val allClasses = mutableListOf<DexClassModel>()
    private val displayedClasses = mutableListOf<ClassRow>()
    private lateinit var classAdapter: ClassesAdapter

    /** Rows of the Classes tab: packages are folders (see [DexPackageTree]). */
    sealed class ClassRow {
        object Up : ClassRow()
        data class Folder(val folder: DexPackageTree.Folder) : ClassRow()
        data class Class(val model: DexClassModel) : ClassRow()
    }

    private var packageTree = DexPackageTree(emptyList<DexClassModel>()) { it.packageName }
    private var currentPackage = ""
    private val showAsTree: Boolean
        get() = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_TREE, true)

    private val upPackageCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            openPackage(packageTree.parentShown(currentPackage))
        }
    }

    private val dirtyBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            promptUnsavedAndExit()
        }
    }

    private val allStrings = mutableListOf<DexStringModel>()
    private val displayedStrings = mutableListOf<DexStringModel>()
    private lateinit var stringAdapter: StringsAdapter

    private var activeTab = 0 // 0: Clases, 1: Cadenas
    private var searchQuery = ""

    override fun onResume() {
        super.onResume()
        if (dexEntries.any { it.localFile.exists() && it.localFile.lastModified() > it.lastModified && it.lastModified != 0L }) {
            loadDex(reusePrepared = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityDexEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.appBarLayout.applyEdgeToEdgeInsets(applyTop = true, applyHorizontal = true)
        binding.rvClasses.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        binding.rvStrings.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)

        val pathsFromIntent = intent.extraPathList.takeIf { it.isNotEmpty() } ?: listOfNotNull(intent.extraPath)
        if (pathsFromIntent.isEmpty()) {
            finish()
            return
        }
        initialPaths.clear()
        initialPaths.addAll(pathsFromIntent)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        // After the up option: it can put the layout's untinted (white) arrow back.
        binding.toolbar.tintNavigationIconLikeActions()
        binding.toolbar.setNavigationOnClickListener { handleExitAttempt() }
        binding.toolbar.title = if (initialPaths.size == 1) {
            initialPaths.first().fileName.toString()
        } else {
            getString(R.string.om_dex_multi_title_format, initialPaths.size)
        }

        activeTab = intent.getIntExtra(EXTRA_INITIAL_TAB, 0)

        setupTabs()
        setupRecyclerViews()
        loadDex(reusePrepared = false)
    }

    private fun setupTabs() {
        val tabClasses = binding.tabLayout.newTab().setText(R.string.dex_tab_classes)
        val tabStrings = binding.tabLayout.newTab().setText(R.string.dex_tab_strings)
        binding.tabLayout.addTab(tabClasses)
        binding.tabLayout.addTab(tabStrings)

        if (activeTab in 0..1) {
            binding.tabLayout.getTabAt(activeTab)?.select()
            updateTabVisibility()
        }

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                activeTab = tab?.position ?: 0
                updateTabVisibility()
                filterContent()
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }

    private fun updateTabVisibility() {
        if (activeTab == 0) {
            binding.rvClasses.visibility = View.VISIBLE
            binding.rvStrings.visibility = View.GONE
        } else {
            binding.rvClasses.visibility = View.GONE
            binding.rvStrings.visibility = View.VISIBLE
        }
    }

    private fun setupRecyclerViews() {
        classAdapter = ClassesAdapter(
            displayedClasses,
            onClick = { classModel -> openSmaliInCodeEditor(classModel) },
            onLongClick = { classModel -> showClassActionDialog(classModel) },
            onFolder = { pkg -> openPackage(pkg) },
            onFolderLongClick = { folder -> showPackageActionDialog(folder) }
        )
        onBackPressedDispatcher.addCallback(this, dirtyBackCallback)
        onBackPressedDispatcher.addCallback(this, upPackageCallback)
        binding.rvClasses.layoutManager = LinearLayoutManager(this)
        binding.rvClasses.adapter = classAdapter

        stringAdapter = StringsAdapter(displayedStrings) { stringModel ->
            showStringActionDialog(stringModel)
        }
        binding.rvStrings.layoutManager = LinearLayoutManager(this)
        binding.rvStrings.adapter = stringAdapter
    }

    private fun entryFor(sourceDexName: String): LoadedDex? =
        dexEntries.firstOrNull { it.displayName == sourceDexName } ?: dexEntries.firstOrNull()

    private fun hasUnsavedChanges(): Boolean =
        dexEntries.any { it.dirty && !it.originalPath.isLinuxPath }

    private fun updateDirtyBackState() {
        dirtyBackCallback.isEnabled = hasUnsavedChanges()
    }

    private fun handleExitAttempt() {
        if (hasUnsavedChanges()) {
            promptUnsavedAndExit()
        } else {
            finish()
        }
    }

    private fun promptUnsavedAndExit() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_dex_unsaved_title)
            .setMessage(R.string.om_dex_unsaved_message)
            .setPositiveButton(R.string.save) { _, _ -> saveDex(finishAfter = true) }
            .setNeutralButton(R.string.discard) { _, _ -> finish() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadDex(reusePrepared: Boolean = false) {
        binding.progressBar.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val entriesToLoad = if (reusePrepared && dexEntries.isNotEmpty()) {
                    dexEntries.toList()
                } else {
                    initialPaths.map { p ->
                        val prepared = DexEngine.prepareLocalDexFile(this@DexEditorActivity, p)
                        LoadedDex(
                            originalPath = p,
                            displayName = p.fileName.toString(),
                            localFile = prepared,
                            lastModified = prepared.lastModified(),
                            dirty = false
                        )
                    }
                }

                val mergedClasses = mutableListOf<DexClassModel>()
                val mergedStrings = mutableListOf<DexStringModel>()
                val mergedMembers = HashMap<String, List<String>>()

                for (entry in entriesToLoad) {
                    val parsed = DexEngine.parseDexFull(entry.localFile, entry.displayName)
                    entry.lastModified = entry.localFile.lastModified()
                    mergedClasses += parsed.classes
                    mergedStrings += parsed.strings
                    for ((desc, members) in parsed.membersByClass) {
                        mergedMembers["${entry.displayName}|$desc"] = members
                    }
                }
                mergedClasses.sortBy { "${it.packageName}.${it.simpleName}".lowercase() }

                withContext(Dispatchers.Main) {
                    if (!isUiAlive) return@withContext
                    if (!reusePrepared || dexEntries.isEmpty()) {
                        dexEntries.clear()
                        dexEntries.addAll(entriesToLoad)
                    }
                    allClasses.clear()
                    allClasses.addAll(mergedClasses)
                    membersByClass.clear()
                    membersByClass.putAll(mergedMembers)
                    packageTree = DexPackageTree(allClasses) { it.packageName }
                    if (currentPackage.isNotEmpty() && packageTree.classes(currentPackage).isEmpty() &&
                        packageTree.folders(currentPackage).isEmpty()
                    ) {
                        currentPackage = ""
                    }

                    allStrings.clear()
                    allStrings.addAll(mergedStrings)

                    binding.tabLayout.getTabAt(0)?.text = "${getString(R.string.dex_tab_classes)} (${mergedClasses.size})"
                    binding.tabLayout.getTabAt(1)?.text = "${getString(R.string.dex_tab_strings)} (${mergedStrings.size})"
                    binding.toolbar.subtitle = getString(R.string.om_dex_subtitle_format, mergedClasses.size, mergedStrings.size)

                    binding.progressBar.visibility = View.GONE
                    updateDirtyBackState()
                    filterContent()
                    android.util.Log.i("OMDex", "Loaded classes=${mergedClasses.size} strings=${mergedStrings.size} dexCount=${entriesToLoad.size}")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    if (!isUiAlive) return@withContext
                    binding.progressBar.visibility = View.GONE
                    Toast.makeText(this@DexEditorActivity, getString(R.string.om_dex_load_error_format, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun filterContent() {
        filterJob?.cancel()
        val q = searchQuery.trim().lowercase()

        if (activeTab == 0) {
            displayedClasses.clear()
            matchedMemberByClass.clear()
            if (q.isEmpty() && showAsTree) {
                // Folders first, then the classes of this package, like a file list.
                if (currentPackage.isNotEmpty()) displayedClasses.add(ClassRow.Up)
                packageTree.folders(currentPackage).mapTo(displayedClasses) { ClassRow.Folder(it) }
                packageTree.classes(currentPackage).sortedBy { it.simpleName.lowercase() }
                    .mapTo(displayedClasses) { ClassRow.Class(it) }
            } else if (q.isEmpty()) {
                allClasses.mapTo(displayedClasses) { ClassRow.Class(it) }
            } else {
                // Search looks through every package, descriptor AND method/field names.
                for (cls in allClasses) {
                    val directMatch = cls.simpleName.lowercase().contains(q) ||
                        cls.packageName.lowercase().contains(q) ||
                        cls.descriptor.lowercase().contains(q)
                    if (directMatch) {
                        displayedClasses.add(ClassRow.Class(cls))
                    } else {
                        val key = "${cls.sourceDexName}|${cls.descriptor}"
                        val matchedMember = membersByClass[key]?.firstOrNull { it.contains(q, ignoreCase = true) }
                        if (matchedMember != null) {
                            matchedMemberByClass[key] = matchedMember
                            displayedClasses.add(ClassRow.Class(cls))
                        }
                    }
                }
            }
            upPackageCallback.isEnabled = q.isEmpty() && showAsTree && currentPackage.isNotEmpty()
            updatePackageSubtitle()
            classAdapter.notifyDataSetChanged()
            binding.tvEmpty.visibility = if (displayedClasses.isEmpty()) View.VISIBLE else View.GONE
        } else {
            upPackageCallback.isEnabled = false
            updatePackageSubtitle()
            filterJob = lifecycleScope.launch {
                if (q.isNotEmpty()) delay(120)
                val filtered = withContext(Dispatchers.Default) {
                    if (q.isEmpty()) {
                        allStrings.take(MAX_DISPLAYED_STRINGS)
                    } else {
                        val out = ArrayList<DexStringModel>()
                        for (str in allStrings) {
                            if (!isActive) break
                            if (str.value.lowercase().contains(q)) {
                                out.add(str)
                                if (out.size >= MAX_DISPLAYED_STRINGS) break
                            }
                        }
                        out
                    }
                }
                if (!isActive || !isUiAlive) return@launch
                displayedStrings.clear()
                displayedStrings.addAll(filtered)
                stringAdapter.notifyDataSetChanged()
                binding.tvEmpty.visibility = if (displayedStrings.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun openPackage(pkg: String) {
        currentPackage = pkg
        filterContent()
        binding.rvClasses.scrollToPosition(0)
        android.util.Log.i("OMDex", "Package '${pkg}' rows=${displayedClasses.size}")
    }

    private fun updatePackageSubtitle() {
        if (allClasses.isEmpty()) return
        binding.toolbar.subtitle = if (activeTab == 0 && showAsTree && currentPackage.isNotEmpty() && searchQuery.isBlank()) {
            currentPackage
        } else {
            getString(R.string.om_dex_subtitle_format, allClasses.size, allStrings.size)
        }
    }

    private fun openClassEditor(classModel: DexClassModel, initialTab: Int = 0) {
        val entry = entryFor(classModel.sourceDexName) ?: return
        val intent = Intent(this, DexClassEditorActivity::class.java).apply {
            extraPath = entry.originalPath
            putExtra(DexClassEditorActivity.EXTRA_DEX_PATH, entry.localFile.absolutePath)
            putExtra(DexClassEditorActivity.EXTRA_CLASS_DESCRIPTOR, classModel.descriptor)
            putExtra(DexClassEditorActivity.EXTRA_CLASS_NAME, classModel.simpleName)
            putExtra(DexClassEditorActivity.EXTRA_PACKAGE_NAME, classModel.packageName)
            putExtra(DexClassEditorActivity.EXTRA_INITIAL_TAB, initialTab)
        }
        startActivity(intent)
    }

    /** A tap on a class: its smali in the full code editor; saving there compiles it (MT Manager). */
    private fun openSmaliInCodeEditor(classModel: DexClassModel) {
        val entry = entryFor(classModel.sourceDexName) ?: return
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching { DexSmaliEditing.prepare(this@DexEditorActivity, entry.localFile, classModel.descriptor, entry.originalPath) }
            }
            binding.progressBar.visibility = View.GONE
            file.onSuccess { startActivity(DexSmaliEditing.editorIntent(this@DexEditorActivity, it)) }
                .onFailure {
                    Toast.makeText(this@DexEditorActivity, getString(R.string.om_error_format, it.message ?: ""), Toast.LENGTH_LONG).show()
                }
        }
    }

    /** Long press on a package (MT Manager): search, add class, export Smali, rename, delete, copy. */
    private fun showPackageActionDialog(folder: DexPackageTree.Folder) {
        val options = arrayOf(
            getString(R.string.om_dex_search_in_package),
            getString(R.string.om_dex_add_class),
            getString(R.string.om_dex_export_package_smali),
            getString(R.string.om_dex_rename_package),
            getString(R.string.om_dex_delete_package_format, folder.classCount),
            getString(R.string.om_dex_copy_name)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(folder.fullName)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showNameInputDialog(
                        getString(R.string.om_dex_search_in_package_title_format, folder.fullName),
                        getString(R.string.om_dex_deep_search_hint),
                        "",
                        R.string.search
                    ) { q -> runDeepSearch(q, packageName = folder.fullName) }
                    1 -> showNameInputDialog(
                        getString(R.string.om_dex_add_class),
                        getString(R.string.om_dex_class_name_hint),
                        "",
                        R.string.om_dex_add_class
                    ) { name -> addClassToPackage(folder.fullName, name) }
                    2 -> exportPackageSmali(folder.fullName)
                    3 -> showNameInputDialog(
                        getString(R.string.om_dex_rename_package),
                        getString(R.string.om_dex_rename_package_hint),
                        folder.fullName,
                        R.string.om_dex_rename_package
                    ) { name -> renamePackage(folder.fullName, name) }
                    4 -> {
                        val descriptors = DexEngine.descriptorsInPackage(allClasses, folder.fullName)
                        if (descriptors.isEmpty()) return@setItems
                        MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.om_dex_delete_package_title)
                            .setMessage(getString(R.string.om_dex_delete_package_confirm, folder.fullName, descriptors.size))
                            .setPositiveButton(R.string.delete) { _, _ ->
                                deleteClassDescriptors(descriptors)
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    }
                    5 -> clipboardManager.copyText(folder.fullName, this)
                }
            }
            .show()
    }

    private fun showNameInputDialog(
        title: String,
        hintText: String,
        initial: String,
        positiveRes: Int,
        onOk: (String) -> Unit
    ) {
        val input = EditText(this).apply {
            hint = hintText
            setText(initial)
            setSelection(text.length)
            setPadding(40, 30, 40, 30)
            isSingleLine = true
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton(positiveRes) { _, _ ->
                val value = input.text?.toString()?.trim().orEmpty()
                if (value.isNotEmpty()) onOk(value)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun toastError(e: Throwable) {
        e.printStackTrace()
        Toast.makeText(this, getString(R.string.om_error_format, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
    }

    /** [message], plus the reminder to save when an archive still has to be updated. */
    private fun withSaveHint(message: String): String =
        if (hasUnsavedChanges()) "$message\n${getString(R.string.om_dex_tap_save_to_update)}" else message

    /** Add class: an empty public class in the DEX that already holds the package (or the first one). */
    private fun addClassToPackage(packageName: String, simpleName: String) {
        if (!DexEngine.isValidSimpleClassName(simpleName)) {
            Toast.makeText(this, R.string.om_dex_invalid_name, Toast.LENGTH_SHORT).show()
            return
        }
        val descriptor = DexEngine.classDescriptor(packageName, simpleName)
        if (allClasses.any { it.descriptor == descriptor }) {
            Toast.makeText(this, getString(R.string.om_dex_class_exists_format, "$packageName.$simpleName"), Toast.LENGTH_SHORT).show()
            return
        }
        val sourceDex = allClasses.firstOrNull { it.packageName == packageName }?.sourceDexName
            ?: allClasses.firstOrNull { DexEngine.isInPackage(it.packageName, packageName) }?.sourceDexName
            ?: ""
        val entry = entryFor(sourceDex) ?: return
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val workDir = File(cacheDir, "dex_add_${System.currentTimeMillis()}")
            val result = runCatching {
                DexEngine.addEmptyClass(entry.localFile, packageName, simpleName, workDir).also {
                    entry.lastModified = entry.localFile.lastModified()
                    if (!entry.originalPath.isLinuxPath) entry.dirty = true
                }
            }.also { workDir.deleteRecursively() }
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                binding.progressBar.visibility = View.GONE
                result.onSuccess {
                    val shown = if (packageName.isEmpty()) simpleName else "$packageName.$simpleName"
                    Toast.makeText(
                        this@DexEditorActivity,
                        withSaveHint(getString(R.string.om_dex_class_added_format, shown)),
                        Toast.LENGTH_LONG
                    ).show()
                    loadDex(reusePrepared = true)
                }.onFailure { toastError(it) }
            }
        }
    }

    /** Where an export of [entry] goes: beside the DEX, or beside the APK/archive that holds it. */
    private fun exportDirFor(entry: LoadedDex): File {
        val dir = runCatching {
            if (entry.originalPath.isLinuxPath) {
                entry.originalPath.toFile().parentFile
            } else {
                entry.originalPath.outermostArchiveFile.toFile().parentFile
            }
        }.getOrNull()
        return dir?.takeIf { it.isDirectory && it.canWrite() } ?: getExternalFilesDir(null) ?: cacheDir
    }

    /** Export Smali: every class of the package (and subpackages) of every loaded DEX, as a .zip. */
    private fun exportPackageSmali(packageName: String) {
        val primary = dexEntries.firstOrNull() ?: return
        val outDir = exportDirFor(primary)
        val baseName = packageName.ifEmpty { "default" }
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            var outZip = File(outDir, "${baseName}_smali.zip")
            var n = 2
            while (outZip.exists()) outZip = File(outDir, "${baseName}_smali ($n).zip").also { n++ }
            val result = runCatching {
                outZip.outputStream().use { out ->
                    DexEngine.exportPackageSmali(dexEntries.map { it.localFile }, packageName, out)
                }
            }.onFailure { outZip.delete() }
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                binding.progressBar.visibility = View.GONE
                result.onSuccess { count ->
                    MaterialAlertDialogBuilder(this@DexEditorActivity)
                        .setTitle(R.string.om_dex_export_package_smali)
                        .setMessage(getString(R.string.om_dex_exported_package_format, count, outZip.absolutePath))
                        .setPositiveButton(android.R.string.ok, null)
                        .setNeutralButton(R.string.om_dex_copy_name) { _, _ ->
                            clipboardManager.copyText(outZip.absolutePath, this@DexEditorActivity)
                        }
                        .show()
                }.onFailure { toastError(it) }
            }
        }
    }

    /**
     * Rename package: moves its classes in every loaded DEX and rewrites the references to them.
     * All files are restored if one of them fails, so the DEX set never ends half renamed.
     */
    private fun renamePackage(oldPackage: String, newPackage: String) {
        if (newPackage == oldPackage) return
        if (!DexEngine.isValidPackageName(oldPackage) || !DexEngine.isValidPackageName(newPackage) ||
            DexEngine.isInPackage(newPackage, oldPackage)
        ) {
            Toast.makeText(this, R.string.om_dex_invalid_name, Toast.LENGTH_SHORT).show()
            return
        }
        val existing = allClasses.mapTo(HashSet()) { it.descriptor }
        val clash = allClasses.firstOrNull { cls ->
            DexEngine.isInPackage(cls.packageName, oldPackage) &&
                DexEngine.renamedDescriptor(cls.descriptor, oldPackage, newPackage) in existing
        }
        if (clash != null) {
            val target = DexEngine.renamedDescriptor(clash.descriptor, oldPackage, newPackage)
            Toast.makeText(
                this,
                getString(R.string.om_dex_class_exists_format, target.removePrefix("L").removeSuffix(";").replace('/', '.')),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val workDir = File(cacheDir, "dex_rename_${System.currentTimeMillis()}")
            val backups = LinkedHashMap<LoadedDex, File>()
            val result = runCatching {
                workDir.mkdirs()
                dexEntries.forEachIndexed { i, entry ->
                    backups[entry] = entry.localFile.copyTo(File(workDir, "backup$i.dex"), overwrite = true)
                }
                val changed = mutableListOf<LoadedDex>()
                var total = 0
                dexEntries.forEachIndexed { i, entry ->
                    val count = DexEngine.renamePackage(entry.localFile, oldPackage, newPackage, File(workDir, "w$i"))
                    if (count > 0) {
                        total += count
                        changed += entry
                    }
                }
                for (entry in changed) {
                    entry.lastModified = entry.localFile.lastModified()
                    if (!entry.originalPath.isLinuxPath) entry.dirty = true
                }
                total
            }.onFailure {
                for ((entry, backup) in backups) runCatching { backup.copyTo(entry.localFile, overwrite = true) }
            }
            workDir.deleteRecursively()
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                binding.progressBar.visibility = View.GONE
                result.onSuccess { total ->
                    if (DexEngine.isInPackage(currentPackage, oldPackage)) {
                        currentPackage = newPackage + currentPackage.removePrefix(oldPackage)
                    }
                    Toast.makeText(
                        this@DexEditorActivity,
                        withSaveHint(getString(R.string.om_dex_package_renamed_format, total)),
                        Toast.LENGTH_LONG
                    ).show()
                    loadDex(reusePrepared = true)
                }.onFailure { toastError(it) }
            }
        }
    }

    private fun showClassActionDialog(classModel: DexClassModel) {
        val options = arrayOf(
            getString(R.string.dex_tab_smali),
            getString(R.string.dex_tab_java),
            getString(R.string.dex_tab_methods),
            getString(R.string.dex_tab_fields),
            getString(R.string.dex_tab_class_details),
            getString(R.string.om_dex_copy_name),
            getString(R.string.om_dex_delete_class)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(classModel.simpleName)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openSmaliInCodeEditor(classModel)
                    1 -> openClassEditor(classModel, 4)
                    2 -> openClassEditor(classModel, 1)
                    3 -> openClassEditor(classModel, 2)
                    4 -> openClassEditor(classModel, 3)
                    5 -> {
                        val fullName = if (classModel.packageName.isNotEmpty()) {
                            "${classModel.packageName}.${classModel.simpleName}"
                        } else {
                            classModel.simpleName
                        }
                        clipboardManager.copyText(fullName, this)
                    }
                    6 -> {
                        MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.om_dex_delete_class)
                            .setMessage(getString(R.string.om_dex_delete_class_confirm, classModel.simpleName))
                            .setPositiveButton(R.string.delete) { _, _ ->
                                deleteClassDescriptors(
                                    setOf(classModel.descriptor),
                                    onlyDexName = classModel.sourceDexName.takeIf { it.isNotEmpty() }
                                )
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    }
                }
            }
            .show()
    }

    private fun deleteClassDescriptors(descriptors: Set<String>, onlyDexName: String? = null) {
        if (descriptors.isEmpty()) return
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching {
                var totalRemoved = 0
                for (entry in dexEntries) {
                    if (onlyDexName != null && entry.displayName != onlyDexName) continue
                    val removed = DexEngine.deleteClasses(entry.localFile, descriptors)
                    if (removed > 0) {
                        totalRemoved += removed
                        entry.lastModified = entry.localFile.lastModified()
                        if (!entry.originalPath.isLinuxPath) {
                            entry.dirty = true
                        }
                    }
                }
                totalRemoved
            }
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                binding.progressBar.visibility = View.GONE
                result.onSuccess { removed ->
                    val needsSave = hasUnsavedChanges()
                    val msgRes = if (needsSave) {
                        R.string.om_dex_deleted_classes_need_save_format
                    } else {
                        R.string.om_dex_deleted_classes_format
                    }
                    Toast.makeText(this@DexEditorActivity, getString(msgRes, removed), Toast.LENGTH_LONG).show()
                    loadDex(reusePrepared = true)
                }.onFailure { e ->
                    e.printStackTrace()
                    Toast.makeText(this@DexEditorActivity, getString(R.string.om_error_format, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showStringActionDialog(stringModel: DexStringModel) {
        val options = arrayOf(
            getString(R.string.om_dex_find_usages),
            getString(R.string.om_dex_replace_string),
            getString(R.string.copy)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.om_dex_edit_string_title, stringModel.index))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showStringUsages(stringModel)
                    1 -> showReplaceStringDialog(stringModel)
                    2 -> clipboardManager.copyText(stringModel.value, this)
                }
            }
            .show()
    }

    private fun showStringUsages(stringModel: DexStringModel) {
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val hits = runCatching {
                val collected = mutableListOf<DexSearchHit>()
                for (entry in dexEntries) {
                    collected += DexEngine.findStringUsages(
                        entry.localFile,
                        stringModel.value,
                        exactMatch = true,
                        sourceDexName = entry.displayName,
                        limit = 400 - collected.size
                    )
                    if (collected.size >= 400) break
                }
                collected
            }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                binding.progressBar.visibility = View.GONE
                if (hits.isEmpty()) {
                    Toast.makeText(this@DexEditorActivity, R.string.om_dex_no_results, Toast.LENGTH_SHORT).show()
                } else {
                    val label = stringModel.value.take(40)
                    showSearchHitsDialog(getString(R.string.om_dex_search_results_format, label, hits.size), hits)
                }
            }
        }
    }

    private fun showReplaceStringDialog(stringModel: DexStringModel) {
        val editText = EditText(this).apply {
            setText(stringModel.value)
            setSelection(stringModel.value.length)
            setPadding(40, 30, 40, 30)
            textSize = 13.5f
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.om_dex_edit_string_title, stringModel.index))
            .setView(editText)
            .setPositiveButton(R.string.save) { _, _ ->
                val oldVal = stringModel.value
                val newVal = editText.text.toString()
                if (oldVal == newVal) return@setPositiveButton
                val targetEntry = entryFor(stringModel.sourceDexName) ?: return@setPositiveButton
                binding.progressBar.visibility = View.VISIBLE
                lifecycleScope.launch(Dispatchers.IO) {
                    val workDir = File(cacheDir, "dex_str_${System.currentTimeMillis()}")
                    val result = runCatching {
                        val count = DexEngine.replaceString(targetEntry.localFile, oldVal, newVal, workDir)
                        if (count > 0) {
                            targetEntry.lastModified = targetEntry.localFile.lastModified()
                            if (!targetEntry.originalPath.isLinuxPath) {
                                targetEntry.dirty = true
                            }
                        }
                        count
                    }.also { workDir.deleteRecursively() }
                    withContext(Dispatchers.Main) {
                        if (!isUiAlive) return@withContext
                        binding.progressBar.visibility = View.GONE
                        result.onSuccess { count ->
                            if (count > 0) {
                                Toast.makeText(
                                    this@DexEditorActivity,
                                    getString(R.string.om_dex_string_replaced_format, count),
                                    Toast.LENGTH_SHORT
                                ).show()
                                loadDex(reusePrepared = true)
                            } else {
                                Toast.makeText(this@DexEditorActivity, R.string.om_dex_string_not_referenced, Toast.LENGTH_LONG).show()
                            }
                        }.onFailure { e ->
                            e.printStackTrace()
                            Toast.makeText(this@DexEditorActivity, getString(R.string.om_error_format, e.message ?: ""), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openDeepSearchDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.om_dex_deep_search_hint)
            setText(searchQuery)
            setSelection(text.length)
            setPadding(40, 30, 40, 30)
            isSingleLine = true
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_dex_deep_search)
            .setView(input)
            .setPositiveButton(R.string.search) { _, _ ->
                val q = input.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty()) runDeepSearch(q)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runDeepSearch(query: String, packageName: String? = null) {
        binding.progressBar.visibility = View.VISIBLE
        Toast.makeText(this, R.string.om_dex_searching, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            val hits = runCatching {
                val collected = mutableListOf<DexSearchHit>()
                for (entry in dexEntries) {
                    collected += DexEngine.searchCodeAndMembers(
                        entry.localFile,
                        query,
                        sourceDexName = entry.displayName,
                        limit = 400 - collected.size,
                        packageName = packageName
                    )
                    if (collected.size >= 400) break
                }
                collected
            }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                binding.progressBar.visibility = View.GONE
                if (hits.isEmpty()) {
                    Toast.makeText(this@DexEditorActivity, R.string.om_dex_no_results, Toast.LENGTH_SHORT).show()
                } else {
                    showSearchHitsDialog(getString(R.string.om_dex_search_results_format, query, hits.size), hits)
                }
            }
        }
    }

    private fun showSearchHitsDialog(title: String, hits: List<DexSearchHit>) {
        val labels = hits.map { hit ->
            val header = buildString {
                append(hit.simpleName)
                if (!hit.memberName.isNullOrEmpty()) append('.').append(hit.memberName)
                if (dexEntries.size > 1 && hit.sourceDexName.isNotEmpty()) {
                    append(" [").append(hit.sourceDexName).append(']')
                }
            }
            "$header\n${hit.snippet}"
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setItems(labels) { _, which ->
                openHitInSmaliEditor(hits[which])
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun openHitInSmaliEditor(hit: DexSearchHit) {
        val entry = entryFor(hit.sourceDexName) ?: return
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                runCatching {
                    val file = DexSmaliEditing.prepare(
                        this@DexEditorActivity,
                        entry.localFile,
                        hit.classDescriptor,
                        entry.originalPath
                    )
                    val line = if (!hit.memberName.isNullOrEmpty()) {
                        val smali = file.readText()
                        if (hit.isField) {
                            DexSmaliEditing.fieldLine(smali, hit.memberName)
                        } else {
                            DexSmaliEditing.methodLine(smali, hit.memberName)
                        }
                    } else {
                        0
                    }
                    file to line
                }
            }
            if (!isUiAlive) return@launch
            binding.progressBar.visibility = View.GONE
            prepared.onSuccess { (file, line) ->
                startActivity(DexSmaliEditing.editorIntent(this@DexEditorActivity, file, line))
            }.onFailure { e ->
                Toast.makeText(this@DexEditorActivity, getString(R.string.om_error_format, e.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.dex_editor_menu, menu)

        val searchItem = menu.findItem(R.id.action_search)
        val searchView = searchItem?.actionView as? SearchView
        searchView?.queryHint = getString(R.string.search)
        searchView?.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                searchQuery = query ?: ""
                filterContent()
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                searchQuery = newText ?: ""
                filterContent()
                return true
            }
        })

        menu.findItem(R.id.action_dex_tree)?.isChecked = showAsTree
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                handleExitAttempt()
                return true
            }
            R.id.action_dex_deep_search -> {
                openDeepSearchDialog()
                return true
            }
            R.id.action_save -> {
                saveDex()
                return true
            }
            R.id.action_dex_tree -> {
                val tree = !showAsTree
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_TREE, tree).apply()
                item.isChecked = tree
                currentPackage = ""
                filterContent()
                return true
            }
            R.id.action_export_java -> {
                exportAllJavaSources()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    private fun exportAllJavaSources() {
        val primaryEntry = dexEntries.firstOrNull() ?: return
        val dex = primaryEntry.localFile
        if (!dex.exists()) {
            Toast.makeText(this, R.string.om_dex_not_exists, Toast.LENGTH_SHORT).show()
            return
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dex_export_java_sources)
            .setMessage(getString(R.string.om_dex_export_confirm_format, allClasses.size))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val baseName = primaryEntry.displayName.removeSuffix(".dex").removeSuffix(".apk")
                val parentDir = if (primaryEntry.originalPath.isLinuxPath) {
                    primaryEntry.originalPath.toFile().parentFile ?: cacheDir
                } else {
                    cacheDir
                }
                val outZip = File(parentDir, "${baseName}_java_sources.zip")

                binding.progressBar.visibility = View.VISIBLE
                val progressDialog = MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.dex_decompile_progress)
                    .setMessage(R.string.om_dex_decompile_starting)
                    .setCancelable(false)
                    .create()
                progressDialog.show()

                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        JadxDecompilerEngine.decompileToZip(dex, outZip) { current, total, clsName ->
                            if (current % 15 == 0 || current == total) {
                                lifecycleScope.launch(Dispatchers.Main) {
                                    progressDialog.setMessage(getString(R.string.om_dex_decompile_class_format, current, total, clsName))
                                }
                            }
                        }

                        withContext(Dispatchers.Main) {
                            progressDialog.dismiss()
                            binding.progressBar.visibility = View.GONE
                            MaterialAlertDialogBuilder(this@DexEditorActivity)
                                .setTitle(R.string.dex_export_java_sources)
                                .setMessage(getString(R.string.dex_decompile_success, outZip.name))
                                .setPositiveButton(android.R.string.ok, null)
                                .show()
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                        withContext(Dispatchers.Main) {
                            progressDialog.dismiss()
                            binding.progressBar.visibility = View.GONE
                            Toast.makeText(this@DexEditorActivity, getString(R.string.om_dex_decompile_error_format, e.message ?: ""), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun saveDex(finishAfter: Boolean = false) {
        if (dexEntries.isEmpty()) {
            Toast.makeText(this, R.string.om_dex_no_file_loaded, Toast.LENGTH_SHORT).show()
            return
        }
        val toWrite = dexEntries.filter { !it.originalPath.isLinuxPath && (it.dirty || !hasUnsavedChanges()) }
        if (toWrite.isEmpty()) {
            Toast.makeText(this, R.string.dex_save_success, Toast.LENGTH_SHORT).show()
            if (finishAfter) finish()
            return
        }
        if (toWrite.any { !it.localFile.exists() }) {
            Toast.makeText(this, R.string.om_dex_not_exists, Toast.LENGTH_SHORT).show()
            return
        }
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val outcome = runCatching {
                var apkResult: ArchiveWriteBack.AddResult? = null
                val archiveGroups = LinkedHashMap<File, MutableList<LoadedDex>>()
                val otherEntries = mutableListOf<LoadedDex>()
                for (entry in toWrite) {
                    if (ArchiveWriteBack.isSupported(entry.originalPath)) {
                        val archive = entry.originalPath.archiveFile.toFile()
                        archiveGroups.getOrPut(archive) { mutableListOf() }.add(entry)
                    } else {
                        otherEntries += entry
                    }
                }
                for (group in archiveGroups.values) {
                    val res = ArchiveWriteBack.writeFiles(
                        this@DexEditorActivity,
                        group.map { it.originalPath to it.localFile }
                    )
                    if (res.isApk) apkResult = res
                    group.forEach { it.dirty = false }
                }
                for (entry in otherEntries) {
                    FileInputStream(entry.localFile).use { input ->
                        entry.originalPath.newOutputStream().use { output -> input.copyTo(output) }
                    }
                    entry.dirty = false
                }
                apkResult
            }
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                binding.progressBar.visibility = View.GONE
                updateDirtyBackState()
                outcome.onSuccess { apkResult ->
                    if (apkResult != null) {
                        offerToSignApk(apkResult, finishAfter)
                    } else {
                        Toast.makeText(this@DexEditorActivity, R.string.dex_save_success, Toast.LENGTH_SHORT).show()
                        if (finishAfter) finish()
                    }
                }.onFailure { e ->
                    e.printStackTrace()
                    Toast.makeText(this@DexEditorActivity, getString(R.string.om_error_format, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun offerToSignApk(written: ArchiveWriteBack.AddResult, finishAfter: Boolean) {
        if (!isUiAlive) return
        val summary = if (written.names.size == 1) {
            written.names.first()
        } else {
            getString(R.string.om_dex_multi_title_format, written.names.size)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_archive_saved_apk_title)
            .setMessage(getString(R.string.om_archive_saved_apk_message, summary, written.archive.name))
            .setPositiveButton(R.string.om_archive_sign_now) { _, _ ->
                ApkSignerHelper.signApk(this, Paths.get(written.archive.absolutePath))
            }
            .setNegativeButton(R.string.close) { _, _ ->
                if (finishAfter) finish()
            }
            .show()
    }

    companion object {
        const val EXTRA_INITIAL_TAB = "extra_initial_tab"
        private const val MAX_DISPLAYED_STRINGS = 10_000
        private const val PREFS = "om_dex_editor"
        private const val KEY_TREE = "packages_as_folders"
    }

    inner class ClassesAdapter(
        private val items: List<ClassRow>,
        private val onClick: (DexClassModel) -> Unit,
        private val onLongClick: (DexClassModel) -> Unit,
        private val onFolder: (String) -> Unit,
        private val onFolderLongClick: (DexPackageTree.Folder) -> Unit
    ) : RecyclerView.Adapter<ClassesAdapter.ViewHolder>() {

        inner class ViewHolder(val binding: ItemDexClassBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val b = ItemDexClassBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(b)
        }

        private fun badge(holder: ViewHolder, letter: String, color: Int) {
            val view = holder.binding.tvClassBadge
            view.text = letter
            val bg = view.background as? GradientDrawable
                ?: GradientDrawable().apply { shape = GradientDrawable.OVAL }
            bg.setColor(color)
            view.background = bg
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            when (val row = items[position]) {
                is ClassRow.Up -> with(holder.binding) {
                    badge(holder, "↑", FOLDER_COLOR)
                    tvClassName.text = ".."
                    tvClassPackage.text = DexPackageTree.parentOf(currentPackage).ifEmpty { "/" }
                    tvAccessFlags.text = ""
                    tvClassDetails.text = ""
                    root.setOnClickListener { onFolder(packageTree.parentShown(currentPackage)) }
                    root.setOnLongClickListener(null)
                }
                is ClassRow.Folder -> with(holder.binding) {
                    badge(holder, "P", FOLDER_COLOR)
                    tvClassName.text = row.folder.label
                    tvClassPackage.text = row.folder.fullName
                    tvAccessFlags.text = ""
                    tvClassDetails.text = getString(R.string.om_dex_folder_classes_format, row.folder.classCount)
                    root.setOnClickListener { onFolder(row.folder.fullName) }
                    root.setOnLongClickListener {
                        onFolderLongClick(row.folder)
                        true
                    }
                }
                is ClassRow.Class -> with(holder.binding) {
                    val item = row.model
                    badge(holder, item.badgeLetter, item.badgeColor)
                    tvClassName.text = item.simpleName
                    tvClassPackage.text = if (item.packageName.isNotEmpty()) item.packageName else "<default package>"
                    tvAccessFlags.text = if (dexEntries.size > 1 && item.sourceDexName.isNotEmpty()) {
                        "${item.sourceDexName}  •  ${item.accessFlagsString}"
                    } else {
                        item.accessFlagsString
                    }

                    val superName = formatType(item.superclass)
                    val superStr = if (superName.isNotEmpty() && superName != "java.lang.Object") "extends $superName  •  " else ""
                    val matched = matchedMemberByClass["${item.sourceDexName}|${item.descriptor}"]
                    val baseDetails = getString(R.string.om_dex_class_details_format, superStr, item.methodCount, item.fieldCount)
                    tvClassDetails.text = if (matched != null) "$baseDetails  •  ↳ $matched" else baseDetails

                    root.setOnClickListener { onClick(item) }
                    root.setOnLongClickListener {
                        onLongClick(item)
                        true
                    }
                }
            }
        }

        override fun getItemCount(): Int = items.size
    }

    private val FOLDER_COLOR = android.graphics.Color.parseColor("#F9A825")

    inner class StringsAdapter(
        private val items: List<DexStringModel>,
        private val onClick: (DexStringModel) -> Unit
    ) : RecyclerView.Adapter<StringsAdapter.ViewHolder>() {

        inner class ViewHolder(val binding: ItemDexStringBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val b = ItemDexStringBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(b)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            with(holder.binding) {
                tvStringIndex.text = "#%04d".format(item.index)
                tvStringValue.text = item.value
                btnEditString.setOnClickListener { onClick(item) }
                root.setOnClickListener { onClick(item) }
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
