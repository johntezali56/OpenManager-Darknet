/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.GravityCompat
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePaddingRelative
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.commit
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.leinardi.android.speeddial.SpeedDialView
import java.io.File
import java.io.FileOutputStream
import android.widget.Toast
import java8.nio.file.Path
import java8.nio.file.Paths
import kotlin.math.roundToInt
import kotlinx.parcelize.Parcelize
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.application
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.compat.checkSelfPermissionCompat
import me.zhanghai.android.files.compat.setGroupDividerEnabledCompat
import me.zhanghai.android.files.databinding.FileListFragmentAppBarIncludeBinding
import me.zhanghai.android.files.databinding.FileListFragmentBinding
import me.zhanghai.android.files.databinding.FileListFragmentBottomBarIncludeBinding
import me.zhanghai.android.files.databinding.FileListFragmentContentIncludeBinding
import me.zhanghai.android.files.databinding.FileListFragmentIncludeBinding
import me.zhanghai.android.files.databinding.FileListFragmentSpeedDialIncludeBinding
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.asMimeTypeOrNull
import me.zhanghai.android.files.file.extension
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.file.isApk
import me.zhanghai.android.files.file.isAudio
import me.zhanghai.android.files.file.isVideo
import me.zhanghai.android.files.file.isText
import me.zhanghai.android.files.file.isSqlite
import me.zhanghai.android.files.file.isDex
import me.zhanghai.android.files.file.isArsc
import me.zhanghai.android.files.file.isSharedLibrary
import me.zhanghai.android.files.file.isImage
import me.zhanghai.android.files.file.isViewableImage
import me.zhanghai.android.files.file.isPdf
import me.zhanghai.android.files.file.isDocx
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.common.isWritable
import me.zhanghai.android.files.provider.linux.LinuxPath
import me.zhanghai.android.files.viewer.audio.AudioPlayerDialogFragment
import me.zhanghai.android.files.viewer.binary.ArscInfoDialogFragment
import me.zhanghai.android.files.viewer.binary.DexInfoDialogFragment
import me.zhanghai.android.files.viewer.dex.DexActionDialogFragment
import me.zhanghai.android.files.viewer.binary.ElfInfoDialogFragment
import me.zhanghai.android.files.viewer.sqlite.SqliteViewerActivity
import me.zhanghai.android.files.viewer.text.TextEditorActivity
import me.zhanghai.android.files.viewer.video.VideoPlayerActivity
import me.zhanghai.android.files.viewer.pdf.PdfViewerActivity
import me.zhanghai.android.files.viewer.docx.DocxViewerActivity
import me.zhanghai.android.files.filejob.FileJobService
import me.zhanghai.android.files.filelist.FileSortOptions.By
import me.zhanghai.android.files.filelist.FileSortOptions.Order
import me.zhanghai.android.files.fileproperties.FilePropertiesDialogFragment
import me.zhanghai.android.files.fileproperties.permission.SetModeDialogFragment
import me.zhanghai.android.files.navigation.BookmarkDirectories
import me.zhanghai.android.files.navigation.BookmarkDirectory
import me.zhanghai.android.files.navigation.NavigationFragment
import me.zhanghai.android.files.navigation.NavigationRootMapLiveData
import me.zhanghai.android.files.provider.archive.archiveFile
import me.zhanghai.android.files.provider.archive.createArchiveRootPath
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.archive.existingFolderAboveArchive
import me.zhanghai.android.files.provider.archive.isArchiveGone
import me.zhanghai.android.files.provider.archive.outermostArchiveFile
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.compat.pathFileCompat
import me.zhanghai.android.files.provider.sftp.isSftpRoot
import me.zhanghai.android.files.provider.sftp.sftpAuthority
import me.zhanghai.android.files.provider.root.DeadManProtectionManager
import me.zhanghai.android.files.settings.PathSettings
import me.zhanghai.android.files.settings.PerformanceModeManager
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.terminal.Terminal
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.AppBarLayoutExpandHackListener
import me.zhanghai.android.files.ui.CoordinatorAppBarLayout
import me.zhanghai.android.files.ui.DrawerLayoutOnBackPressedCallback
import me.zhanghai.android.files.ui.FixQueryChangeSearchView
import me.zhanghai.android.files.ui.OverlayToolbarActionMode
import me.zhanghai.android.files.ui.PersistentBarLayout
import me.zhanghai.android.files.ui.PersistentBarLayoutToolbarActionMode
import me.zhanghai.android.files.ui.PersistentDrawerLayout
import me.zhanghai.android.files.ui.ScrollingViewOnApplyWindowInsetsListener
import me.zhanghai.android.files.ui.SpeedDialViewOnBackPressedCallback
import me.zhanghai.android.files.ui.ThemedFastScroller
import me.zhanghai.android.files.ui.ToolbarActionMode
import me.zhanghai.android.files.ui.bindToLifecycle
import me.zhanghai.android.files.ui.dismissSafely
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.ui.runWithProgressDialog
import me.zhanghai.android.files.util.Haptics
import me.zhanghai.android.files.util.DebouncedRunnable
import me.zhanghai.android.files.util.Failure
import me.zhanghai.android.files.util.Loading
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.Stateful
import me.zhanghai.android.files.util.Success
import me.zhanghai.android.files.util.addOnBackPressedCallback
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.asFileName
import me.zhanghai.android.files.util.asFileNameOrNull
import me.zhanghai.android.files.util.checkSelfPermission
import me.zhanghai.android.files.util.copyText
import me.zhanghai.android.files.util.create
import me.zhanghai.android.files.util.createInstallPackageIntent
import me.zhanghai.android.files.util.createIntent
import me.zhanghai.android.files.util.createManageAppAllFilesAccessPermissionIntent
import me.zhanghai.android.files.util.createSendStreamIntent
import me.zhanghai.android.files.util.createViewIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.extraPathList
import me.zhanghai.android.files.util.fadeToVisibilityUnsafe
import me.zhanghai.android.files.util.fadeInUnsafe
import me.zhanghai.android.files.util.getDimensionDp
import me.zhanghai.android.files.util.getQuantityString
import me.zhanghai.android.files.util.hasSw600Dp
import me.zhanghai.android.files.util.isOrientationLandscape
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.setOnEditorConfirmActionListener
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.startActivitySafe
import me.zhanghai.android.files.util.supportsExternalStorageManager
import me.zhanghai.android.files.util.takeIfNotEmpty
import me.zhanghai.android.files.util.valueCompat
import me.zhanghai.android.files.util.viewModels
import me.zhanghai.android.files.util.withChooser
import android.provider.DocumentsContract
import me.zhanghai.android.files.util.createDocumentsUiViewDirectoryIntent
import android.widget.Button
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.file.asDocumentTreeUriOrNull
import me.zhanghai.android.files.provider.common.createDirectories
import me.zhanghai.android.files.provider.document.isDocumentPath
import me.zhanghai.android.files.provider.root.LibSuFileServiceLauncher
import me.zhanghai.android.files.provider.root.ShizukuManager
import me.zhanghai.android.files.provider.root.RootStrategy
import me.zhanghai.android.files.settings.SettingsActivity
import me.zhanghai.android.files.storage.DocumentTree
import me.zhanghai.android.files.storage.Storages
import me.zhanghai.android.files.viewer.image.ImageViewerActivity

class FileListFragment : Fragment(), BreadcrumbLayout.Listener, FileListAdapter.Listener,
    ConfirmReplaceFileDialogFragment.Listener, OpenApkDialogFragment.Listener, SplitApkDialogFragment.Listener,
    ConfirmDeleteFilesDialogFragment.Listener, CreateArchiveDialogFragment.Listener,
    RenameFileDialogFragment.Listener, CreateFileDialogFragment.Listener, CreateItemDialogFragment.Listener,
    CreateDirectoryDialogFragment.Listener, NavigateToPathDialogFragment.Listener,
    NavigationFragment.Listener, ShowRequestAllFilesAccessRationaleDialogFragment.Listener,
    ShowRequestNotificationPermissionRationaleDialogFragment.Listener,
    ShowRequestNotificationPermissionInSettingsRationaleDialogFragment.Listener,
    ShowRequestStoragePermissionRationaleDialogFragment.Listener,
    ShowRequestStoragePermissionInSettingsRationaleDialogFragment.Listener {
    private val requestAllFilesAccessLauncher = registerForActivityResult(
        RequestAllFilesAccessContract(), this::onRequestAllFilesAccessResult
    )
    private val requestStoragePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(), this::onRequestStoragePermissionResult
    )
    private val requestStoragePermissionInSettingsLauncher = registerForActivityResult(
        RequestPermissionInSettingsContract(android.Manifest.permission.WRITE_EXTERNAL_STORAGE),
        this::onRequestStoragePermissionInSettingsResult
    )
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(), this::onRequestNotificationPermissionResult
    )
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private val requestNotificationPermissionInSettingsLauncher = registerForActivityResult(
        RequestPermissionInSettingsContract(android.Manifest.permission.POST_NOTIFICATIONS),
        this::onRequestNotificationPermissionInSettingsResult
    )

    private var pendingDowngradeInstall: Pair<String, FileItem>? = null
    private val uninstallForInstallLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val pending = pendingDowngradeInstall ?: return@registerForActivityResult
        pendingDowngradeInstall = null
        val (pkg, apkFile) = pending
        val stillInstalled = try {
            requireContext().packageManager.getPackageInfo(pkg, 0)
            true
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            false
        }
        if (!stillInstalled && isAdded) {
            installApk(apkFile)
        }
    }

    private val imageViewerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result -> selectReturnedPaths(result) }

    /** The video player: like the image viewer, the videos marked with Select come back selected. */
    private val videoPlayerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result -> selectReturnedPaths(result) }

    private fun selectReturnedPaths(result: androidx.activity.result.ActivityResult) {
        if (result.resultCode != Activity.RESULT_OK || !isAdded) {
            return
        }
        val selectedPaths = result.data?.extraPathList.orEmpty().toHashSet()
        if (selectedPaths.isEmpty()) {
            return
        }
        val matchingItems = fileItemSetOf()
        for (index in 0..<adapter.itemCount) {
            val item = adapter.getItem(index)
            if (item.path in selectedPaths) {
                matchingItems.add(item)
            }
        }
        if (matchingItems.isNotEmpty()) {
            viewModel.selectFiles(matchingItems, true)
        }
    }

    private var pendingSafIsObb = false
    private var lastPromptedSafPath: Path? = null
    private var pendingHighlightPath: String? = null
    private var pendingHighlightKeepScroll = false
    private val highlightHandler = Handler(Looper.getMainLooper())
    private var clearHighlightRunnable: Runnable? = null
    private var listPrepareJob: kotlinx.coroutines.Job? = null
    private var listPrepareGeneration: Long = 0L
    private var showFileListDividers: Boolean = true
    private var lastShowHiddenFiles: Boolean? = null
    private var directoryProgressPending = false
    private val showDirectoryProgressRunnable = Runnable {
        directoryProgressPending = false
        if (view != null && this::binding.isInitialized && viewModel.fileListLiveData.value is Loading) {
            binding.directoryProgressBar.visibility = View.VISIBLE
        }
    }
    private var centerProgressPending = false
    private val showCenterProgressRunnable = Runnable {
        centerProgressPending = false
        if (view != null && this::binding.isInitialized) {
            val s = viewModel.fileListLiveData.value
            val files = s?.value
            val isSearching = viewModel.searchState.isSearching
            if (s is Loading && (files.isNullOrEmpty() && !isSearching)) {
                binding.progress.fadeToVisibilityUnsafe(true)
            }
        }
    }
    private var lastShownDirectoryPath: Path? = null
    private var directoryLoadStartedMs: Long = 0L
    private val shizukuBinderListener: () -> Unit = {
        val hostActivity = activity
        if (hostActivity != null && isAdded && !isDetached && view != null) {
            hostActivity.runOnUiThread {
                if (isAdded && !isDetached && view != null && ::binding.isInitialized && binding.layoutError.isVisible) {
                    viewModel.reload()
                }
            }
        }
    }

    private val requestSafPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                requireContext().contentResolver.takePersistableUriPermission(uri, flags)
            } catch (e: Exception) {
                e.printStackTrace()
            }
            val treeUri = uri.asDocumentTreeUriOrNull()
            if (treeUri != null) {
                val isObb = pendingSafIsObb
                val docId = try { treeUri.documentId } catch (_: Exception) { null }
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    android.util.Log.d("OMAndroidData", "picker returned $docId obb=$isObb")
                }
                val rel = AndroidDataTrees.relativeOf(docId, isObb)
                if (rel == null) {
                    // Android 11+ no longer lets the picker grant Android/data or obb: it hands
                    // back another folder (Download). Never keep that one as Android/data.
                    try {
                        requireContext().contentResolver.releasePersistableUriPermission(uri, flags)
                    } catch (_: Exception) {
                    }
                    showAndroidDataPickerRefused(isObb, AndroidDataTrees.shownName(docId))
                    return@registerForActivityResult
                }
                val base = if (isObb) "Android/obb" else "Android/data"
                val name = if (rel.isEmpty()) base else "$base/$rel"
                val documentTree = DocumentTree(null, name, treeUri)
                Storages.addOrReplace(documentTree)
                navigateTo(documentTree.path)
                showToast(getString(R.string.saf_permission_granted_format, name))
            }
        }
    }

    /**
     * Android 10 and older: Android/data and obb are plain folders for an app with the storage
     * permission (as in MT, NP and apktool M). True when [path] can be listed directly.
     */
    private fun isDirectlyReadable(path: Path): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return false
        val file = (path as? me.zhanghai.android.files.provider.linux.LinuxPath)?.toFile() ?: return false
        return try { file.list() != null } catch (_: Exception) { false }
    }

    /** Shizuku gives full access to Android/data without root: start it, or say how. */
    private fun useShizukuForAndroidData(path: Path) {
        val open = {
            if (Settings.ROOT_STRATEGY.valueCompat != RootStrategy.ALWAYS) {
                Settings.ROOT_STRATEGY.putValue(RootStrategy.AUTOMATIC)
            }
            navigateTo(path)
        }
        if (ShizukuManager.ready()) {
            open()
            return
        }
        val activity = activity ?: return
        me.zhanghai.android.files.settings.ShizukuDiagnosis.show(activity) {
            if (isAdded && ShizukuManager.ready()) open()
        }
    }

    /** Opens Android/data (or obb) in the system file manager, as the "system storage" shortcuts do. */
    private fun openAndroidDataInSystemFiles(isObb: Boolean) {
        val documentUri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", AndroidDataTrees.rootDocId(isObb)
        )
        val intent = documentUri.createDocumentsUiViewDirectoryIntent()
        try {
            startActivity(intent)
        } catch (e: Exception) {
            try {
                // Without the DocumentsUI package set: some phones ship it under another name.
                startActivity(intent.setPackage(null))
            } catch (e2: Exception) {
                showToast(R.string.activity_not_found)
            }
        }
    }

    private fun showAndroidDataPickerRefused(isObb: Boolean, returned: String) {
        val path = Paths.get(if (isObb) "/storage/emulated/0/Android/obb" else "/storage/emulated/0/Android/data")
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (isObb) R.string.android_obb_permission_title else R.string.android_data_permission_title)
            .setMessage(getString(R.string.om_android_data_picker_refused_format, returned, if (isObb) "Android/obb" else "Android/data"))
            .setPositiveButton(R.string.action_use_shizuku) { _, _ -> useShizukuForAndroidData(path) }
            .setNeutralButton(R.string.om_android_data_open_system_files) { _, _ -> openAndroidDataInSystemFiles(isObb) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun isAndroidData(path: Path): Boolean {
        if (path.isArchivePath) return false
        val pathStr = path.toString()
        return pathStr.contains("/Android/data", ignoreCase = true) ||
               pathStr.endsWith("/Android/data", ignoreCase = true) ||
               pathStr.equals("/Android/data", ignoreCase = true)
    }

    private fun isAndroidObb(path: Path): Boolean {
        if (path.isArchivePath) return false
        val pathStr = path.toString()
        return pathStr.contains("/Android/obb", ignoreCase = true) ||
               pathStr.endsWith("/Android/obb", ignoreCase = true) ||
               pathStr.equals("/Android/obb", ignoreCase = true)
    }

    private fun isAndroidDataOrObb(path: Path): Boolean = isAndroidData(path) || isAndroidObb(path)

    private fun findMatchingDocumentTree(path: Path): Pair<Path, DocumentTree>? {
        val storages = Settings.STORAGES.valueCompat
        val isData = isAndroidData(path)
        val isObb = isAndroidObb(path)
        if (!isData && !isObb) return null

        val pathStr = path.toString()
        val marker = if (isObb) "/Android/obb" else "/Android/data"
        val idx = pathStr.indexOf(marker, ignoreCase = true)
        val subPathStr = if (idx != -1) {
            pathStr.substring(idx + marker.length).trimStart('/')
        } else ""

        val trees = storages.filterIsInstance<DocumentTree>()
        fun docIdOf(t: DocumentTree): String? = try { t.uri.documentId } catch (_: Exception) { null }
        // Older versions saved the picker's fallback (Download) under the name "Android/data":
        // drop those, they opened Download/<package> instead of the package's folder.
        for (bad in trees.filter { AndroidDataTrees.isMislabeled(it.customName, docIdOf(it)) }) {
            Storages.remove(bad)
        }
        val (tree, rest) = AndroidDataTrees.pick(trees, ::docIdOf, subPathStr, isObb) ?: return null

        val targetPath = if (rest.isEmpty()) {
            tree.path
        } else {
            try {
                tree.path.resolve(rest)
            } catch (e: Exception) {
                tree.path
            }
        }
        return targetPath to tree
    }

    private fun launchSafPermissionForAndroidDataOrObb(path: Path) {
        val isObb = isAndroidObb(path)
        pendingSafIsObb = isObb
        val documentId = if (isObb) "primary:Android/obb" else "primary:Android/data"
        val initialUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                DocumentsContract.buildTreeDocumentUri(
                    "com.android.externalstorage.documents",
                    documentId
                )
            } catch (e: Exception) {
                null
            }
        } else {
            null
        }
        try {
            requestSafPermissionLauncher.launch(initialUri)
        } catch (e: Exception) {
            try {
                requestSafPermissionLauncher.launch(null)
            } catch (e2: Exception) {
                showToast(getString(R.string.om_saf_picker_open_error_format, e2.message ?: ""))
            }
        }
    }

    /**
     * Shizuku installed but its binder not received yet (just launched): opens [path] as soon as
     * Shizuku is ready, or asks for the folder grant if it is not within two seconds.
     */
    private fun openAndroidDataWhenShizukuArrives(path: Path) {
        viewLifecycleOwner.lifecycleScope.launch {
            var waited = 0
            while (waited < 2000 && !ShizukuManager.isAvailable()) {
                kotlinx.coroutines.delay(100)
                waited += 100
            }
            if (!isAdded || view == null) return@launch
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                android.util.Log.d("OMAndroidData", "waited ${waited}ms for Shizuku, ready=${ShizukuManager.ready()}")
            }
            if (ShizukuManager.ready()) {
                if (Settings.ROOT_STRATEGY.valueCompat != RootStrategy.ALWAYS) {
                    Settings.ROOT_STRATEGY.putValue(RootStrategy.AUTOMATIC)
                }
                navigateTo(path)
            } else {
                showSafPermissionPromptDialog(path)
            }
        }
    }

    private fun showSafPermissionPromptDialog(path: Path) {
        val isObb = isAndroidObb(path)
        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (isObb) R.string.android_obb_permission_title else R.string.android_data_permission_title)
            .setMessage(getString(R.string.om_android_data_no_root_message_format, if (isObb) "Android/obb" else "Android/data"))
            .setPositiveButton(R.string.action_use_shizuku) { _, _ ->
                useShizukuForAndroidData(path)
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (LibSuFileServiceLauncher.isSuAvailable()) {
            builder.setNeutralButton(R.string.action_retry_root) { _, _ ->
                retryWithRoot()
            }
        } else {
            // The folder grant still works on some phones (Android 11-12, a few vendor pickers).
            builder.setNeutralButton(R.string.om_android_data_try_folder_grant) { _, _ ->
                launchSafPermissionForAndroidDataOrObb(path)
            }
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d("OMAndroidData", "no-root dialog for $path")
        }
        builder.show()
    }

    private val args by args<Args>()
    private val argsPath by lazy { args.intent.extraPath }

    // The right panel sorts on its own (#18); the tag is set before the first use.
    internal val viewModel by viewModels {
        { FileListViewModel(isRightPanel = tag == FileListActivity.TAG_PANEL_B) }
    }

    private lateinit var binding: Binding


    private lateinit var menuBinding: MenuBinding

    private lateinit var overlayActionMode: ToolbarActionMode

    private lateinit var bottomActionMode: ToolbarActionMode

    private lateinit var layoutManager: GridLayoutManager

    private lateinit var adapter: FileListAdapter

    var onPathOrStatsChanged: ((path: Path, stats: String) -> Unit)? = null
    var onSelectionChanged: ((fragment: FileListFragment, hasSelection: Boolean, count: Int) -> Unit)? = null
    var currentStatsSubtitle: String = ""
        private set

    var lastSelectionAnchorPosition: Int = -1

    val selectableItemCount: Int
        get() = if (isAdded) adapter.selectableItemCount else 0

    fun handleSwipeToSelect(position: Int) {
        val file = adapter.getItemOrNull(position) ?: return
        if (file.isParentDirectoryItem || !adapter.isFileSelectable(file)) {
            adapter.notifyItemChanged(position)
            return
        }

        val currentSelected = viewModel.selectedFiles
        val isAlreadySelected = file in currentSelected

        if (isAlreadySelected) {
            // Swiping an already selected file always toggles/deselects it
            viewModel.selectFile(file, false)
            if (lastSelectionAnchorPosition == position) {
                val remaining = viewModel.selectedFiles
                lastSelectionAnchorPosition = remaining.firstOrNull()?.let { adapter.getPositionForFile(it) } ?: -1
            }
        } else {
            val anchor = lastSelectionAnchorPosition
            if (currentSelected.isNotEmpty() && anchor >= 0 && anchor != position) {
                // Range Selection between anchor and position
                val rangeFiles = adapter.getSelectableFilesInRange(anchor, position)
                if (rangeFiles.isNotEmpty()) {
                    viewModel.selectFiles(rangeFiles, true)
                }
                lastSelectionAnchorPosition = position
            } else {
                // Single item selection
                viewModel.selectFile(file, true)
                lastSelectionAnchorPosition = position
            }
        }
        Haptics.tick(view)
        adapter.notifyItemChanged(position)
    }

    private var navigateUpCallback: OnBackPressedCallback? = null

    private val debouncedSearchRunnable = DebouncedRunnable(Handler(Looper.getMainLooper()), 1000) {
        if (!isResumed || !viewModel.isSearchViewExpanded) {
            return@DebouncedRunnable
        }
        val query = viewModel.searchViewQuery
        if (query.isEmpty()) {
            return@DebouncedRunnable
        }
        viewModel.search(query)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (activity !is FileListActivity) {
            setHasOptionsMenu(true)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        Binding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        val activity = requireActivity() as AppCompatActivity
        activity.setTitle(R.string.file_list_title)
        if (activity !is FileListActivity && activity.supportActionBar == null) {
            activity.setSupportActionBar(binding.toolbar)
        }
        if (activity is FileListActivity) {
            setDualPaneUiMode(true)
        }
        binding.toolbar.setNavigationOnClickListener {
            if (activity !is FileListActivity) {
                binding.drawerLayout?.openDrawer(GravityCompat.START)
            }
        }
        overlayActionMode = OverlayToolbarActionMode(binding.overlayToolbar, binding.toolbar)
        bottomActionMode = PersistentBarLayoutToolbarActionMode(
            binding.persistentBarLayout, binding.bottomBarLayout, binding.bottomToolbar
        )
        val contentLayoutInitialPaddingBottom = binding.contentLayout.paddingBottom
        binding.appBarLayout.addOnOffsetChangedListener { _, verticalOffset ->
            binding.contentLayout.updatePaddingRelative(
                bottom = contentLayoutInitialPaddingBottom +
                    binding.appBarLayout.totalScrollRange + verticalOffset
            )
        }
        binding.appBarLayout.syncBackgroundColorTo(binding.overlayToolbar)
        binding.breadcrumbLayout.setListener(this)
        if (!(activity.hasSw600Dp && activity.isOrientationLandscape)) {
            binding.swipeRefreshLayout.setProgressViewEndTarget(
                true, binding.swipeRefreshLayout.progressViewEndOffset
            )
        }
        binding.swipeRefreshLayout.setOnRefreshListener { this.refresh() }
        binding.errorText.setOnClickListener { confirmPanelFocus(); viewModel.reload() }
        binding.btnErrorHome.setOnClickListener { confirmPanelFocus(); navigateToHome() }
        binding.btnErrorBack.setOnClickListener { confirmPanelFocus(); goBackSafely() }
        ShizukuManager.init(activity)
        ShizukuManager.removeBinderListener(shizukuBinderListener)
        ShizukuManager.addBinderListener(shizukuBinderListener)
        layoutManager = GridLayoutManager(activity, 1).apply {
            isItemPrefetchEnabled = !PerformanceModeManager.isEnabled
            // Gallery: a video is a wide tile, two squares across.
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    if (::adapter.isInitialized) adapter.spanSizeAt(position, spanCount) else 1
            }
        }
        binding.recyclerView.layoutManager = layoutManager
        // The panel's width follows the resize handle (#19): the gallery's columns follow it.
        binding.recyclerView.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft && viewModel.viewType == FileViewType.GALLERY) {
                binding.recyclerView.post { if (isAdded && view != null) updateSpanCount() }
            }
        }
        binding.recyclerView.setHasFixedSize(true)
        binding.recyclerView.setItemViewCacheSize(PerformanceModeManager.currentBudget.fileListViewCacheSize)
        binding.recyclerView.itemAnimator = null
        (activity as? FileListActivity)?.sharedRecycledViewPool?.let {
            binding.recyclerView.setRecycledViewPool(it)
        }
        adapter = FileListAdapter(this)
        // Select by swiping across a file's icon (a tap on it opens the file).
        binding.recyclerView.addOnItemTouchListener(
            IconSwipeSelectHelper { if (::adapter.isInitialized) adapter else null }
        )
        adapter.palette = OpenManagerPalette.from(requireContext())
        adapter.initDateTimeOptions(
            Settings.FILE_LIST_TIME_PREFERENCE.valueCompat,
            Settings.DATE_TIME_FORMAT.valueCompat
        )
        showFileListDividers = Settings.FILE_LIST_DIVIDERS.valueCompat
        binding.recyclerView.adapter = adapter
        val dividerPaint = Paint().apply {
            style = Paint.Style.FILL
        }
        val highlightFillPaint = Paint().apply {
            style = Paint.Style.FILL
        }
        val highlightBarPaint = Paint().apply {
            style = Paint.Style.FILL
        }
        binding.recyclerView.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
                val highlightTarget = adapter.highlightedPath
                val drawDividers = showFileListDividers
                if (!drawDividers && highlightTarget == null) {
                    return
                }
                val activePalette = adapter.palette ?: OpenManagerPalette.from(parent.context)
                val highlightPos = if (highlightTarget != null) {
                    adapter.getPositionForPath(highlightTarget)
                } else {
                    -1
                }
                if (highlightPos < 0 && !drawDividers) {
                    return
                }
                if (drawDividers) {
                    dividerPaint.color = activePalette.dividerLineColor
                }
                if (highlightPos >= 0) {
                    val accent = activePalette.accentColor
                    // About 8%: clearly lighter than a selected row (24%), so the file you came
                    // back from (an archive, a located file) is not mistaken for a selection.
                    highlightFillPaint.color = (accent and 0x00FFFFFF) or 0x14000000
                    highlightBarPaint.color = accent
                }
                val left = parent.paddingLeft.toFloat()
                val right = (parent.width - parent.paddingRight).toFloat()
                val barWidth = 3f * parent.resources.displayMetrics.density
                for (i in 0 until parent.childCount) {
                    val child = parent.getChildAt(i)
                    if (highlightPos >= 0 && parent.getChildAdapterPosition(child) == highlightPos) {
                        c.drawRect(
                            left, child.top.toFloat(), right, child.bottom.toFloat(), highlightFillPaint
                        )
                        c.drawRect(
                            left, child.top.toFloat(), left + barWidth, child.bottom.toFloat(), highlightBarPaint
                        )
                    }
                    if (drawDividers && i < parent.childCount - 1) {
                        val bottom = child.bottom.toFloat()
                        c.drawRect(left, bottom - 1f, right, bottom, dividerPaint)
                    }
                }
            }
        })
        binding.recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                val lm = recyclerView.layoutManager as? LinearLayoutManager
                adapter.updateFlingState(
                    flinging = newState == RecyclerView.SCROLL_STATE_SETTLING,
                    firstVisible = lm?.findFirstVisibleItemPosition() ?: -1,
                    lastVisible = lm?.findLastVisibleItemPosition() ?: -1
                )
            }
        })
        val swipeSelectionCallback = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.RIGHT) {
            private val backgroundPaint = Paint().apply {
                color = Color.parseColor("#1565C0")
                isAntiAlias = true
            }
            private var triggeredInCurrentSwipe = false
            private var swipingPosition = RecyclerView.NO_POSITION

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun getSwipeDirs(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val position = viewHolder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return 0
                val file = adapter.getItemOrNull(position) ?: return 0
                if (file.isParentDirectoryItem || !adapter.isFileSelectable(file)) {
                    return 0
                }
                // One panel at a time: a swipe on the row goes to the other panel; the icon selects.
                if (Settings.SINGLE_PANEL.valueCompat) return 0
                return ItemTouchHelper.RIGHT
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val position = viewHolder.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    if (!triggeredInCurrentSwipe || swipingPosition != position) {
                        handleSwipeToSelect(position)
                    } else {
                        adapter.notifyItemChanged(position)
                    }
                }
                triggeredInCurrentSwipe = false
                swipingPosition = RecyclerView.NO_POSITION
            }

            // Never let ItemTouchHelper "complete" the swipe: selection is triggered in onChildDraw
            // once the drag passes triggerDxPx, and the row always springs back to its normal
            // position (showing the blue selected state) instead of staying shifted/stuck.
            override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float = Float.MAX_VALUE

            override fun getSwipeEscapeVelocity(defaultValue: Float): Float = Float.MAX_VALUE

            override fun getSwipeVelocityThreshold(defaultValue: Float): Float = 0f

            override fun onChildDraw(
                c: Canvas,
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                val density = recyclerView.resources.displayMetrics.density
                // Gallery tiles fill the screen and a slanted scroll can start a swipe on one:
                // there it takes a longer, deliberate swipe to select.
                val triggerDxPx = (if (adapter.isGalleryTile(viewHolder)) 56f else 22f) * density
                val maxDx = 32f * density
                val position = viewHolder.bindingAdapterPosition

                if (isCurrentlyActive && position != RecyclerView.NO_POSITION) {
                    if (swipingPosition != position) {
                        swipingPosition = position
                        triggeredInCurrentSwipe = false
                    }
                    if (!triggeredInCurrentSwipe && dX >= triggerDxPx) {
                        triggeredInCurrentSwipe = true
                        handleSwipeToSelect(position)
                    }
                } else if (!isCurrentlyActive && dX <= 0f) {
                    triggeredInCurrentSwipe = false
                    swipingPosition = RecyclerView.NO_POSITION
                }

                val clampedDx = dX.coerceIn(0f, maxDx)
                if (clampedDx > 0f) {
                    val itemView = viewHolder.itemView
                    c.drawRect(
                        itemView.left.toFloat(),
                        itemView.top.toFloat(),
                        itemView.left + clampedDx,
                        itemView.bottom.toFloat(),
                        backgroundPaint
                    )
                }
                super.onChildDraw(c, recyclerView, viewHolder, clampedDx, dY, actionState, isCurrentlyActive)
            }

            override fun clearView(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ) {
                super.clearView(recyclerView, viewHolder)
                viewHolder.itemView.translationX = 0f
                triggeredInCurrentSwipe = false
                swipingPosition = RecyclerView.NO_POSITION
            }
        }
        ItemTouchHelper(swipeSelectionCallback).attachToRecyclerView(binding.recyclerView)
        val fastScroller = ThemedFastScroller.create(binding.recyclerView)
        binding.recyclerView.setOnApplyWindowInsetsListener(
            ScrollingViewOnApplyWindowInsetsListener(binding.recyclerView, fastScroller)
        )
        // The main screen is always in dual-pane mode, where the speed dial stays hidden: its
        // action buttons (two more FABs with labels, elevation animators and shadow renderers
        // per panel) are only built where the speed dial can be seen.
        if (requireActivity() !is FileListActivity) {
            binding.speedDialView.inflate(R.menu.file_list_speed_dial)
        }
        binding.speedDialView.setOnActionSelectedListener {
            when (it.id) {
                R.id.action_create_file -> showCreateFileDialog()
                R.id.action_create_directory -> showCreateDirectoryDialog()
            }
            // Returning false causes the speed dial to close without animation.
            //return false
            binding.speedDialView.close()
            true
        }

        val viewLifecycleOwner = viewLifecycleOwner
        panelBackCallbacks.clear()
        val callback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                // Opened for a caller (e.g. the VPS terminal): back from its folder returns there.
                val host = activity as? FileListActivity
                if (host != null && host.isBackAtReturnPath()) {
                    host.finish()
                    return
                }
                if (canNavigateUp) {
                    navigateUp()
                }
            }
        }.also { cb ->
            val updateCb = {
                val isPanelActive = (activity as? FileListActivity)?.activeFragment == this@FileListFragment
                cb.isEnabled = isPanelActive && canNavigateUp
            }
            viewModel.currentPathLiveData.observe(viewLifecycleOwner) { updateCb() }
            viewModel.breadcrumbLiveData.observe(viewLifecycleOwner) { updateCb() }
            addPanelBackCallback(cb)
        }
        navigateUpCallback = callback
        // Back first takes the filter off (and cancels a filter still running) before going up.
        addPanelBackCallback(object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                collapseSearchView()
                viewModel.stopSearching()
            }
        }.also { cb ->
            viewModel.searchStateLiveData.observe(viewLifecycleOwner) { cb.isEnabled = it.isSearching }
        })
        addPanelBackCallback(overlayActionMode.onBackPressedCallback)
        addPanelBackCallback(SpeedDialViewOnBackPressedCallback(binding.speedDialView))
        binding.drawerLayout?.let {
            addPanelBackCallback(DrawerLayoutOnBackPressedCallback(it))
        }

        if (!viewModel.hasTrail) {
            var path = argsPath
            val intent = args.intent
            var pickOptions: PickOptions? = null
            when (val action = intent.action) {
                Intent.ACTION_GET_CONTENT, Intent.ACTION_OPEN_DOCUMENT,
                Intent.ACTION_CREATE_DOCUMENT -> {
                    val mode = if (action == Intent.ACTION_CREATE_DOCUMENT) {
                        PickOptions.Mode.CREATE_FILE
                    } else {
                        PickOptions.Mode.OPEN_FILE
                    }
                    val mimeType = intent.type?.asMimeTypeOrNull() ?: MimeType.ANY
                    val fileName = if (mode == PickOptions.Mode.CREATE_FILE) {
                        intent.getStringExtra(Intent.EXTRA_TITLE)?.asFileNameOrNull()?.value
                            ?: mimeType.extension?.let { "file.$it" } ?: "file"
                    } else {
                        null
                    }
                    val readOnly = action == Intent.ACTION_GET_CONTENT
                    val extraMimeTypes = if (mode == PickOptions.Mode.OPEN_FILE) {
                        intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)
                            ?.mapNotNull { it.asMimeTypeOrNull() }?.takeIfNotEmpty()
                    } else {
                        null
                    }
                    val mimeTypes = extraMimeTypes ?: listOf(mimeType)
                    val localOnly = intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false)
                    val allowMultiple = mode != PickOptions.Mode.CREATE_FILE &&
                        intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
                    pickOptions =
                        PickOptions(mode, fileName, readOnly, mimeTypes, localOnly, allowMultiple)
                }
                Intent.ACTION_OPEN_DOCUMENT_TREE -> {
                    val localOnly = intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false)
                    pickOptions = PickOptions(
                        PickOptions.Mode.OPEN_DIRECTORY, null, false, emptyList(), localOnly, false
                    )
                }
                ACTION_VIEW_DOWNLOADS ->
                    path = Paths.get(
                        Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS
                        ).path
                    )
                else -> {
                    val explicitHighlight = intent.getStringExtra(FileListActivity.EXTRA_HIGHLIGHT_FILE_PATH)
                    if (!explicitHighlight.isNullOrBlank()) {
                        pendingHighlightPath = explicitHighlight
                        val highlightName = try {
                            Paths.get(explicitHighlight).fileName?.toString()
                        } catch (_: Throwable) {
                            explicitHighlight.substringAfterLast('/')
                        }
                        if (highlightName?.startsWith(".") == true &&
                            !Settings.FILE_LIST_SHOW_HIDDEN_FILES.valueCompat
                        ) {
                            Settings.FILE_LIST_SHOW_HIDDEN_FILES.putValue(true)
                        }
                    } else if (path != null && !path.isArchivePath && path.isLinuxPath && path.toFile().isFile) {
                        pendingHighlightPath = path.toString()
                        if (path.fileName?.toString()?.startsWith(".") == true &&
                            !Settings.FILE_LIST_SHOW_HIDDEN_FILES.valueCompat
                        ) {
                            Settings.FILE_LIST_SHOW_HIDDEN_FILES.putValue(true)
                        }
                        path = path.parent
                    }
                }
            }
            if (path == null) {
                path = Settings.FILE_LIST_DEFAULT_DIRECTORY.valueCompat
            }
            viewModel.resetTo(path)
            if (pickOptions != null) {
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    android.util.Log.d("OMPick", "mode=${pickOptions.mode} multiple=${pickOptions.allowMultiple} types=${pickOptions.mimeTypes.joinToString { it.value }}")
                }
                viewModel.pickOptions = pickOptions
                if (pickOptions.allowMultiple && pickOptions.mode == PickOptions.Mode.OPEN_FILE) {
                    showToast(R.string.om_pick_multiple_hint)
                }
            }
        }
        viewModel.currentPathLiveData.observe(viewLifecycleOwner) { onCurrentPathChanged(it) }
        viewModel.searchViewExpandedLiveData.observe(viewLifecycleOwner) {
            onSearchViewExpandedChanged(it)
        }
        viewModel.breadcrumbLiveData.observe(viewLifecycleOwner) {
            binding.breadcrumbLayout.setData(it)
        }
        viewModel.viewTypeLiveData.observe(viewLifecycleOwner) { onViewTypeChanged(it) }
        // Live data only calls observeForever() on its sources when it is active, so we have to
        // make view type live data active first (so that it can load its initial value) before we
        // register another observer that needs to get the view type.
        if (binding.persistentDrawerLayout != null) {
            Settings.FILE_LIST_PERSISTENT_DRAWER_OPEN.observe(viewLifecycleOwner) {
                onPersistentDrawerOpenChanged(it)
            }
        }
        viewModel.sortOptionsLiveData.observe(viewLifecycleOwner) { onSortOptionsChanged(it) }
        viewModel.viewSortPathSpecificLiveData.observe(viewLifecycleOwner) {
            onViewSortPathSpecificChanged(it)
        }
        viewModel.pickOptionsLiveData.observe(viewLifecycleOwner) { onPickOptionsChanged(it) }
        viewModel.selectedFilesLiveData.observe(viewLifecycleOwner) { onSelectedFilesChanged(it) }
        viewModel.pasteStateLiveData.observe(viewLifecycleOwner) { onPasteStateChanged(it) }
        Settings.FILE_NAME_ELLIPSIZE.observe(viewLifecycleOwner) { onFileNameEllipsizeChanged(it) }
        Settings.MAX_LINES_FILE_NAME.observe(viewLifecycleOwner) { adapter.maxLines = it.toIntOrNull() ?: 2 }
        Settings.FILE_LIST_SIZE.observe(viewLifecycleOwner) { adapter.fileListSize = it.toIntOrNull() ?: 0 }
        Settings.NIGHT_MODE.observe(viewLifecycleOwner) { refreshVisualTheme() }
        Settings.BLACK_NIGHT_MODE.observe(viewLifecycleOwner) { refreshVisualTheme() }
        Settings.THEME_COLOR.observe(viewLifecycleOwner) { refreshVisualTheme() }
        Settings.MATERIAL_DESIGN_3.observe(viewLifecycleOwner) { refreshVisualTheme() }
        Settings.DUAL_PANEL_CONTRAST.observe(viewLifecycleOwner) { refreshVisualTheme() }
        Settings.FILE_ICON_STYLE.observe(viewLifecycleOwner) {
            FileIconStyles.update(it)
            // Each panel redraws its own icons (both observe; only the first sees "changed").
            val style = FileIconStyles.current
            if (appliedIconStyle != -1 && appliedIconStyle != style) {
                adapter.notifyItemRangeChanged(0, adapter.itemCount)
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    android.util.Log.d("OMIconStyle", "panel redraws icons in style $style")
                }
            }
            appliedIconStyle = style
        }
        Settings.FILE_LIST_TIME_PREFERENCE.observe(viewLifecycleOwner) {
            adapter.timePreference = it
        }
        Settings.DATE_TIME_FORMAT.observe(viewLifecycleOwner) { adapter.dateTimeFormat = it }
        Settings.DISABLE_PERMISSION_IN_FILE_LIST.observe(viewLifecycleOwner) {
            adapter.disablePermissionInFileList = it
        }
        Settings.THUMBNAIL_LOAD_MODE.observe(viewLifecycleOwner) {
            adapter.thumbnailLoadMode = it.toIntOrNull() ?: 0
        }
        Settings.VISUAL_PERFORMANCE_MODE.observe(viewLifecycleOwner) { enabled ->
            adapter.visualPerformanceMode = enabled
            val budget = PerformanceModeManager.budgetFor(enabled)
            layoutManager.isItemPrefetchEnabled = !enabled
            binding.recyclerView.setItemViewCacheSize(budget.fileListViewCacheSize)
            if (enabled) {
                binding.recyclerView.itemAnimator = null
            }
        }
        Settings.FILE_LIST_DIVIDERS.observe(viewLifecycleOwner) {
            showFileListDividers = it
            binding.recyclerView.invalidateItemDecorations()
        }
        viewModel.fileListLiveData.observe(viewLifecycleOwner) { onFileListChanged(it) }
        Settings.FILE_LIST_SHOW_HIDDEN_FILES.observe(viewLifecycleOwner) {
            onShowHiddenFilesChanged(it)
        }
    }

    /** The icon style this panel's rows were drawn in (-1 before the first). */
    private var appliedIconStyle = -1

    private fun refreshVisualTheme() {
        adapter.palette = OpenManagerPalette.from(requireContext())
        binding.recyclerView.invalidateItemDecorations()
    }

    override fun onResume() {
        super.onResume()
        refreshVisualTheme()

        if (activity !is FileListActivity) {
            if (!viewModel.isNotificationPermissionRequested) {
                ensureStorageAccess()
            }
            if (!viewModel.isStorageAccessRequested) {
                ensureNotificationPermission()
            }
        }
        if (leaveGoneArchive(currentPath)) return
        if (viewModel.fileListLiveData.value is Failure) {
            viewModel.reload()
        }
    }

    /**
     * When [path] is inside an archive that is no longer there (deleted or moved, e.g. from the
     * other panel), tells the user and goes to the nearest folder that still exists. Returns
     * whether it did.
     */
    private fun leaveGoneArchive(path: Path): Boolean {
        if (!path.isArchivePath || !path.isArchiveGone()) return false
        val name = try { path.outermostArchiveFile.fileName?.toString() } catch (_: Throwable) { null } ?: ""
        showToast(getString(R.string.om_archive_gone_format, name))
        val target = path.existingFolderAboveArchive()
        if (target != null) navigateTo(target)
        return true
    }

    // Ultra RAM: rows of a hidden explorer (another screen on top, or app in background) are
    // released and rebuilt from the adapter's in-memory list when it becomes visible again.
    private var hiddenRowsLayoutState: Parcelable? = null
    private var hiddenRowsReleased = false

    override fun onStart() {
        super.onStart()
        restoreHiddenRows()
    }

    override fun onStop() {
        super.onStop()
        if (PerformanceModeManager.isEnabled && ::adapter.isInitialized) {
            adapter.trimCachesForUltraPerformance()
            releaseHiddenRows()
        }
    }

    private fun releaseHiddenRows() {
        if (hiddenRowsReleased || !::layoutManager.isInitialized) {
            return
        }
        val recyclerView = binding.recyclerView
        if (recyclerView.adapter == null) {
            return
        }
        hiddenRowsLayoutState = layoutManager.onSaveInstanceState()
        // Detaching recycles every row into the shared pool, which FileListActivity.onStop()
        // clears right after the fragments stop.
        recyclerView.adapter = null
        hiddenRowsReleased = true
        PerformanceModeManager.scheduleHiddenUiRelease()
    }

    private fun restoreHiddenRows() {
        if (!hiddenRowsReleased) {
            return
        }
        hiddenRowsReleased = false
        binding.recyclerView.adapter = adapter
        hiddenRowsLayoutState?.let { layoutManager.onRestoreInstanceState(it) }
        hiddenRowsLayoutState = null
    }

    override fun onDestroyView() {
        listPrepareGeneration++
        listPrepareJob?.cancel()
        listPrepareJob = null
        ShizukuManager.removeBinderListener(shizukuBinderListener)
        clearHighlightRunnable?.let { highlightHandler.removeCallbacks(it) }
        clearHighlightRunnable = null
        if (this::binding.isInitialized) {
            directoryProgressPending = false
            centerProgressPending = false
            binding.directoryProgressBar.removeCallbacks(showDirectoryProgressRunnable)
            binding.progress.removeCallbacks(showCenterProgressRunnable)
            binding.recyclerView.animate().cancel()
        }
        super.onDestroyView()
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        if (activity is FileListActivity) {
            return
        }
        super.onCreateOptionsMenu(menu, inflater)

        menuBinding = MenuBinding.inflate(menu, inflater)
        menuBinding.viewSortItem.subMenu!!.setGroupDividerEnabledCompat(true)
        setUpSearchView()
    }

    private fun setUpSearchView() {
        val searchView = menuBinding.searchItem.actionView as FixQueryChangeSearchView
        // MenuItem.OnActionExpandListener.onMenuItemActionExpand() is called before SearchView
        // resets the query.
        searchView.setOnSearchClickListener {
            viewModel.isSearchViewExpanded = true
            searchView.setQuery(viewModel.searchViewQuery, false)
            debouncedSearchRunnable()
        }
        // SearchView.OnCloseListener.onClose() is not always called.
        menuBinding.searchItem.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
            override fun onMenuItemActionExpand(item: MenuItem): Boolean = true

            override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
                viewModel.isSearchViewExpanded = false
                viewModel.stopSearching()
                return true
            }
        })
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String): Boolean {
                debouncedSearchRunnable.cancel()
                if (me.zhanghai.android.files.vault.VaultEntry.interceptSearch(requireContext(), query)) {
                    searchView.setQuery("", false)
                    menuBinding.searchItem.collapseActionView()
                    return true
                }
                viewModel.search(query)
                return true
            }

            override fun onQueryTextChange(query: String): Boolean {
                if (searchView.shouldIgnoreQueryChange) {
                    return false
                }
                if (me.zhanghai.android.files.vault.VaultEntry.interceptSearch(requireContext(), query)) {
                    debouncedSearchRunnable.cancel()
                    viewModel.searchViewQuery = ""
                    searchView.setQuery("", false)
                    menuBinding.searchItem.collapseActionView()
                    return true
                }
                viewModel.searchViewQuery = query
                debouncedSearchRunnable()
                return false
            }
        })
        if (viewModel.isSearchViewExpanded) {
            menuBinding.searchItem.expandActionView()
        }
    }

    /**
     * Called when the panel goes to another folder: the search ends too. In the dual-panel UI
     * the search comes from a dialog, so there was no search view to collapse and the panel kept
     * "searching" inside every folder opened from the results. The last search stays available
     * from the ⋮ menu ("Search results").
     */
    private fun collapseSearchView() {
        if (this::menuBinding.isInitialized && menuBinding.searchItem.isActionViewExpanded) {
            menuBinding.searchItem.collapseActionView()
        }
        viewModel.stopSearching()
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)

        updateViewSortMenuItems()
        updateSelectAllMenuItem()
        updateShowHiddenFilesMenuItem()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val flActivity = activity as? FileListActivity
        if (flActivity != null && flActivity.activeFragment != this) {
            return false
        }
        return when (item.itemId) {
            android.R.id.home -> {
                binding.drawerLayout?.openDrawer(GravityCompat.START)
                if (binding.persistentDrawerLayout != null) {
                    Settings.FILE_LIST_PERSISTENT_DRAWER_OPEN.putValue(
                        !Settings.FILE_LIST_PERSISTENT_DRAWER_OPEN.valueCompat
                    )
                }
                true
            }
            R.id.action_view_list -> {
                viewModel.viewType = FileViewType.LIST
                true
            }
            R.id.action_view_grid -> {
                viewModel.viewType = FileViewType.GRID
                true
            }
            R.id.action_sort_by_name -> {
                viewModel.setSortBy(By.NAME)
                true
            }
            R.id.action_sort_by_type -> {
                viewModel.setSortBy(By.TYPE)
                true
            }
            R.id.action_sort_by_size -> {
                viewModel.setSortBy(By.SIZE)
                true
            }
            R.id.action_sort_by_last_modified -> {
                viewModel.setSortBy(By.LAST_MODIFIED)
                true
            }
            R.id.action_sort_order_ascending -> {
                viewModel.setSortOrder(
                    if (!menuBinding.sortOrderAscendingItem.isChecked) {
                        Order.ASCENDING
                    } else {
                        Order.DESCENDING
                    }
                )
                true
            }
            R.id.action_sort_directories_first -> {
                viewModel.setSortDirectoriesFirst(!menuBinding.sortDirectoriesFirstItem.isChecked)
                true
            }
            R.id.action_view_sort_path_specific -> {
                viewModel.isViewSortPathSpecific = !menuBinding.viewSortPathSpecificItem.isChecked
                true
            }
            R.id.action_new_task -> {
                newTask()
                true
            }
            R.id.action_navigate_up -> {
                navigateUp()
                true
            }
            R.id.action_navigate_to -> {
                showNavigateToPathDialog()
                true
            }
            R.id.action_refresh -> {
                refresh()
                true
            }
            R.id.action_select_all -> {
                selectAllFiles()
                true
            }
            R.id.action_show_hidden_files -> {
                setShowHiddenFiles(!menuBinding.showHiddenFilesItem.isChecked)
                true
            }
            R.id.action_share -> {
                share()
                true
            }
            R.id.action_copy_path -> {
                copyPath()
                true
            }
            R.id.action_open_in_terminal -> {
                openInTerminal()
                true
            }
            R.id.action_add_bookmark -> {
                addBookmark()
                true
            }
            R.id.action_create_shortcut -> {
                createShortcut()
                true
            }
            R.id.action_export_file_list -> {
                val allFiles = viewModel.fileListStateful.value ?: emptyList()
                ExportFileListHelper.showDialog(requireActivity(), currentPath, allFiles, null) { viewModel.reload() }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (bottomActionMode.isActive) {
            val menu = bottomActionMode.menu
            menu.setQwertyMode(
                KeyCharacterMap.load(event.deviceId).keyboardType != KeyCharacterMap.NUMERIC
            )
            if (menu.performShortcut(keyCode, event, 0)) {
                return true
            }
        }
        if (overlayActionMode.isActive) {
            val menu = overlayActionMode.menu
            menu.setQwertyMode(
                KeyCharacterMap.load(event.deviceId).keyboardType != KeyCharacterMap.NUMERIC
            )
            if (menu.performShortcut(keyCode, event, 0)) {
                return true
            }
        }
        return false
    }

    private fun onPersistentDrawerOpenChanged(open: Boolean) {
        binding.persistentDrawerLayout?.let {
            if (open) {
                it.openDrawer(GravityCompat.START)
            } else {
                it.closeDrawer(GravityCompat.START)
            }
        }
        updateSpanCount()
    }

    // The VPS this panel showed last: when the panel leaves it, its connection can be closed.
    private var lastSftpAuthority: me.zhanghai.android.files.provider.sftp.client.Authority? = null

    private fun onCurrentPathChanged(path: Path) {
        val authority = path.sftpAuthority
        val left = lastSftpAuthority
        lastSftpAuthority = authority
        if (left != null && left != authority) {
            // After both panels settled (the other one may be on the same server).
            view?.post { (activity as? FileListActivity)?.releaseRemoteIfUnused(left) }
        }
        clearSelectedFiles()
        updateOverlayToolbar()
        updateBottomToolbar()
        onPathOrStatsChanged?.invoke(path, currentStatsSubtitle)
    }

    private fun onSearchViewExpandedChanged(expanded: Boolean) {
        updateViewSortMenuItems()
    }

    private fun onFileListChanged(stateful: Stateful<List<FileItem>>) {
        if (stateful is Failure && leaveGoneArchive(currentPath)) return
        val files = stateful.value
        val isSearching = viewModel.searchState.isSearching
        val isLoading = stateful is Loading
        val subtitle = when {
            stateful is Failure -> getString(R.string.error)
            isLoading && (files == null || !isSearching) -> getString(R.string.loading)
            // Search: how many found (as MT shows), with "…" while still searching.
            isSearching && files != null ->
                getString(R.string.om_search_results_count, files.size) + if (isLoading) "…" else ""
            files != null -> getSubtitle(files)
            else -> getString(R.string.empty)
        }
        binding.toolbar.subtitle = subtitle
        currentStatsSubtitle = subtitle
        onPathOrStatsChanged?.invoke(currentPath, subtitle)
        val hasFiles = !files.isNullOrEmpty()
        binding.swipeRefreshLayout.isRefreshing = isLoading && (hasFiles || isSearching)
        val showCenterProgress = isLoading && !(hasFiles || isSearching)
        if (showCenterProgress) {
            if (binding.progress.visibility != View.VISIBLE && !centerProgressPending) {
                centerProgressPending = true
                binding.progress.postDelayed(showCenterProgressRunnable, CENTER_PROGRESS_DELAY_MS)
            }
        } else {
            centerProgressPending = false
            binding.progress.removeCallbacks(showCenterProgressRunnable)
            binding.progress.visibility = View.GONE
        }
        if (PerformanceModeManager.isEnabled || stateful is Failure) {
            binding.recyclerView.animate().cancel()
            binding.recyclerView.alpha = 1f
            if (!isLoading && files != null) {
                lastShownDirectoryPath = currentPath
                directoryLoadStartedMs = 0L
            }
        } else if (isLoading && !hasFiles && !isSearching && currentPath != lastShownDirectoryPath) {
            if (directoryLoadStartedMs == 0L) {
                directoryLoadStartedMs = android.os.SystemClock.elapsedRealtime()
            }
            binding.recyclerView.animate().cancel()
            binding.recyclerView.animate().alpha(0.35f).setDuration(80L).start()
        } else if (!isLoading && files != null) {
            if (currentPath != lastShownDirectoryPath) {
                val loadMs = if (directoryLoadStartedMs > 0L) {
                    android.os.SystemClock.elapsedRealtime() - directoryLoadStartedMs
                } else {
                    110L
                }
                lastShownDirectoryPath = currentPath
                directoryLoadStartedMs = 0L
                binding.recyclerView.animate().cancel()
                binding.recyclerView.alpha = 0.25f
                binding.recyclerView.animate()
                    .alpha(1f)
                    .setDuration(loadMs.coerceIn(90L, 220L))
                    .setInterpolator(FastOutSlowInInterpolator())
                    .start()
            } else if (binding.recyclerView.alpha < 1f) {
                binding.recyclerView.animate().cancel()
                binding.recyclerView.alpha = 1f
            }
        } else if (!isLoading && binding.recyclerView.alpha < 1f) {
            binding.recyclerView.animate().cancel()
            binding.recyclerView.alpha = 1f
        }
        // Only while something runs: a finished filter (even one that found nothing) stops the bar.
        // Shown only when loading takes a moment: on a quick folder it flashed at every tap (user
        // report). The delay does not change how the folder loads.
        val showDirectoryProgress = isLoading
        if (showDirectoryProgress) {
            if (binding.directoryProgressBar.visibility != View.VISIBLE && !directoryProgressPending) {
                directoryProgressPending = true
                binding.directoryProgressBar.postDelayed(showDirectoryProgressRunnable, DIRECTORY_PROGRESS_DELAY_MS)
            }
        } else {
            directoryProgressPending = false
            binding.directoryProgressBar.removeCallbacks(showDirectoryProgressRunnable)
            binding.directoryProgressBar.visibility = View.GONE
        }
        val isFailureWithoutFiles = stateful is Failure && !hasFiles
        val isAndroidDataOrObbCurrent = isAndroidDataOrObb(currentPath) && !currentPath.isDocumentPath && !isDirectlyReadable(currentPath)

        // Show error layout for any inaccessible directory without files (includes back and home buttons)
        binding.layoutError.fadeToVisibilityUnsafe(isFailureWithoutFiles)
        if (isFailureWithoutFiles && !isAndroidDataOrObbCurrent) {
            val displayPathStr = currentPath.toDisplayPath(trailingSlash = true)
            val deniedSubtitle = getString(R.string.om_stats_permission_denied)
            binding.toolbar.subtitle = deniedSubtitle
            currentStatsSubtitle = deniedSubtitle
            onPathOrStatsChanged?.invoke(currentPath, deniedSubtitle)
        }
        val throwable = (stateful as? Failure)?.throwable
        if (throwable != null) {
            throwable.printStackTrace()
            if (isAndroidDataOrObbCurrent) {
                val match = findMatchingDocumentTree(currentPath)
                if (match != null) {
                    navigateTo(match.first)
                    return
                }
            }

            val isAccessDenied = throwable is java8.nio.file.AccessDeniedException ||
                throwable is me.zhanghai.android.files.provider.remote.RemoteFileSystemException ||
                throwable.message?.contains("Permission denied", ignoreCase = true) == true ||
                throwable.message?.contains("Root isn't available", ignoreCase = true) == true

            val isNotFound = throwable is java8.nio.file.NoSuchFileException ||
                throwable is java.io.FileNotFoundException

            val isNotDir = throwable is java8.nio.file.NotDirectoryException

            val displayPathStr = currentPath.toDisplayPath(trailingSlash = true)

            if (!hasFiles) {
                when {
                    isAndroidDataOrObbCurrent -> {
                        val isObb = isAndroidObb(currentPath)
                        val hasElevatedAccess = LibSuFileServiceLauncher.isSuAvailable() || ShizukuManager.ready()
                        if (hasElevatedAccess) {
                            if (Settings.ROOT_STRATEGY.valueCompat != RootStrategy.ALWAYS) {
                                Settings.ROOT_STRATEGY.putValue(RootStrategy.AUTOMATIC)
                            }
                            if (lastPromptedSafPath != currentPath) {
                                lastPromptedSafPath = currentPath
                                showToast(if (LibSuFileServiceLauncher.isSuAvailable()) getString(R.string.root_requesting_toast) else getString(R.string.shizuku_connecting_toast))
                                viewModel.reload()
                                return
                            }
                        }
                        binding.ivErrorIcon.setImageResource(R.drawable.directory_icon_white_24dp)
                        binding.ivErrorIcon.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#2196F3"))
                        binding.tvErrorTitle.text = getString(if (isObb) R.string.android_obb_permission_title else R.string.android_data_permission_title)
                        binding.errorText.text = getString(if (isObb) R.string.android_obb_permission_message else R.string.android_data_permission_message)
                        binding.btnGrantSafPermission.visibility = View.VISIBLE
                        binding.btnGrantSafPermission.setOnClickListener {
                            launchSafPermissionForAndroidDataOrObb(currentPath)
                        }

                        if (ShizukuManager.isAvailable() && !ShizukuManager.hasPermission()) {
                            binding.btnGrantShizukuPermission.visibility = View.VISIBLE
                            binding.btnGrantShizukuPermission.setText(R.string.action_use_shizuku)
                            binding.btnGrantShizukuPermission.setOnClickListener {
                                ShizukuManager.requestPermission(requireActivity()) { granted ->
                                    if (granted) {
                                        Settings.ROOT_STRATEGY.putValue(RootStrategy.AUTOMATIC)
                                        viewModel.reload()
                                    } else {
                                        showToast(getString(R.string.shizuku_permission_denied))
                                    }
                                }
                            }
                        } else if (ShizukuManager.isInstalled(requireContext()) && !ShizukuManager.isAvailable()) {
                            binding.btnGrantShizukuPermission.visibility = View.VISIBLE
                            binding.btnGrantShizukuPermission.setText(R.string.action_open_shizuku)
                            binding.btnGrantShizukuPermission.setOnClickListener {
                                ShizukuManager.openShizukuApp(requireContext())
                            }
                        } else {
                            binding.btnGrantShizukuPermission.visibility = View.GONE
                        }

                        binding.btnErrorAction.visibility = if (LibSuFileServiceLauncher.isSuAvailable()) View.VISIBLE else View.GONE
                        binding.btnErrorAction.setText(R.string.action_retry_root)
                        binding.btnErrorAction.setIconResource(R.drawable.shield_icon_white_24dp)
                        binding.btnErrorAction.setOnClickListener {
                            retryWithRoot()
                        }
                        if (lastPromptedSafPath != currentPath && !hasElevatedAccess) {
                            lastPromptedSafPath = currentPath
                            showSafPermissionPromptDialog(currentPath)
                        }
                    }
                    isServerPath(currentPath) && !isNotFound && !isNotDir -> {
                        // A folder on a server (VPS over SFTP, SMB, FTP, WebDAV): root, Shizuku or
                        // SAF on the phone cannot help; say what happened and offer a retry, which
                        // reconnects if the link dropped.
                        binding.ivErrorIcon.setImageResource(R.drawable.shield_icon_white_24dp)
                        binding.ivErrorIcon.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#F44336"))
                        binding.tvErrorTitle.setText(R.string.om_remote_files_error_title)
                        binding.errorText.text = if (isAccessDenied || isServerPermissionError(throwable)) {
                            getString(R.string.om_remote_files_error_denied)
                        } else {
                            getString(
                                R.string.om_remote_files_error_lost,
                                currentPath.sftpServerLabel ?: currentPath.toDisplayPath(trailingSlash = false)
                            )
                        }
                        binding.btnGrantSafPermission.visibility = View.GONE
                        binding.btnGrantShizukuPermission.visibility = View.GONE
                        binding.btnErrorAction.visibility = View.VISIBLE
                        binding.btnErrorAction.setText(R.string.retry)
                        binding.btnErrorAction.setIconResource(R.drawable.ic_redo_24dp)
                        binding.btnErrorAction.setOnClickListener { viewModel.reload() }
                    }
                    isAccessDenied -> {
                        binding.ivErrorIcon.setImageResource(R.drawable.shield_icon_white_24dp)
                        binding.ivErrorIcon.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#F44336"))
                        binding.tvErrorTitle.setText(R.string.path_access_denied_title)
                        binding.errorText.text = getString(R.string.path_access_denied_error, displayPathStr)
                        binding.btnGrantSafPermission.visibility = View.GONE

                        if (ShizukuManager.isAvailable() && !ShizukuManager.hasPermission()) {
                            binding.btnGrantShizukuPermission.visibility = View.VISIBLE
                            binding.btnGrantShizukuPermission.setText(R.string.action_use_shizuku)
                            binding.btnGrantShizukuPermission.setOnClickListener {
                                ShizukuManager.requestPermission(requireActivity()) { granted ->
                                    if (granted) {
                                        Settings.ROOT_STRATEGY.putValue(RootStrategy.AUTOMATIC)
                                        viewModel.reload()
                                    } else {
                                        showToast(getString(R.string.shizuku_permission_denied))
                                    }
                                }
                            }
                        } else if (ShizukuManager.isInstalled(requireContext()) && !ShizukuManager.isAvailable()) {
                            binding.btnGrantShizukuPermission.visibility = View.VISIBLE
                            binding.btnGrantShizukuPermission.setText(R.string.action_open_shizuku)
                            binding.btnGrantShizukuPermission.setOnClickListener {
                                ShizukuManager.openShizukuApp(requireContext())
                            }
                        } else {
                            binding.btnGrantShizukuPermission.visibility = View.GONE
                        }

                        binding.btnErrorAction.visibility = View.VISIBLE
                        binding.btnErrorAction.setText(R.string.action_retry_root)
                        binding.btnErrorAction.setIconResource(R.drawable.shield_icon_white_24dp)
                        binding.btnErrorAction.setOnClickListener {
                            retryWithRoot()
                        }
                    }
                    isNotFound -> {
                        binding.ivErrorIcon.setImageResource(R.drawable.file_generic_icon)
                        binding.ivErrorIcon.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#FF9800"))
                        binding.tvErrorTitle.setText(R.string.path_not_found_title)
                        binding.errorText.text = getString(R.string.path_not_found_error, displayPathStr)
                        binding.btnGrantSafPermission.visibility = View.GONE
                        binding.btnErrorAction.visibility = View.VISIBLE
                        binding.btnErrorAction.setText(R.string.action_create_folder)
                        binding.btnErrorAction.setIconResource(R.drawable.add_icon_white_24dp)
                        binding.btnErrorAction.setOnClickListener {
                            createCurrentFolderAndReload()
                        }
                    }
                    isNotDir -> {
                        binding.ivErrorIcon.setImageResource(R.drawable.file_generic_icon)
                        binding.ivErrorIcon.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#9C27B0"))
                        binding.tvErrorTitle.setText(R.string.path_not_directory_title)
                        binding.errorText.text = getString(R.string.path_not_directory_error, displayPathStr)
                        binding.btnGrantSafPermission.visibility = View.GONE
                        binding.btnErrorAction.visibility = View.GONE
                    }
                    else -> {
                        me.zhanghai.android.files.app.CrashHandler.logHandledException(throwable, "FileList")
                        binding.ivErrorIcon.setImageResource(R.drawable.error_badge_icon_18dp)
                        binding.ivErrorIcon.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#F44336"))
                        binding.tvErrorTitle.setText(R.string.path_error_title)
                        val cleanMsg = cleanErrorMessage(throwable)
                        binding.errorText.text = getString(R.string.om_path_access_error_format, displayPathStr, cleanMsg)
                        binding.btnGrantSafPermission.visibility = View.GONE
                        binding.btnErrorAction.visibility = View.VISIBLE
                        binding.btnErrorAction.setText(R.string.retry)
                        binding.btnErrorAction.setIconResource(R.drawable.reset_icon_white_24dp)
                        binding.btnErrorAction.setOnClickListener {
                            viewModel.reload()
                        }
                    }
                }
            } else {
                me.zhanghai.android.files.app.CrashHandler.logHandledException(throwable, "FileList")
                showToast(getString(R.string.om_error_format, cleanErrorMessage(throwable)))
            }
        }
        val hiddenOnly = stateful is Success && isHiddenOnly(files)
        showEmptyView(stateful is Success && (!hasFiles || hiddenOnly))
        if (files != null) {
            updateAdapterFileList(restoreStateAndHighlight = stateful is Success)
        } else {
            listPrepareGeneration++
            listPrepareJob?.cancel()
            listPrepareJob = null
            val isSearching = viewModel.searchState.isSearching
            val hasParent = !isHomeOrRootPath(currentPath) && currentPath.parentOrArchiveParent != null
            if (!isSearching && hasParent) {
                adapter.replaceListAndIsSearching(listOf(createParentDirectoryItem(currentPath)), false)
            } else {
                adapter.clear()
            }
            if (stateful is Success) {
                viewModel.pendingState?.let { layoutManager.onRestoreInstanceState(it) }
                applyPendingHighlightIfReady()
            }
        }
    }

    fun navigateToAndHighlight(dirPath: Path, highlightFilePath: String?) {
        if (!highlightFilePath.isNullOrBlank()) {
            pendingHighlightPath = highlightFilePath
            val fileName = try {
                Paths.get(highlightFilePath).fileName?.toString()
            } catch (_: Throwable) {
                highlightFilePath.substringAfterLast('/')
            }
            if (fileName?.startsWith(".") == true && !Settings.FILE_LIST_SHOW_HIDDEN_FILES.valueCompat) {
                Settings.FILE_LIST_SHOW_HIDDEN_FILES.putValue(true)
            }
        }
        val targetDir = if (!dirPath.isArchivePath && dirPath.isLinuxPath && dirPath.toFile().isFile) {
            if (pendingHighlightPath == null) {
                pendingHighlightPath = dirPath.toString()
            }
            dirPath.parent ?: dirPath
        } else {
            dirPath
        }
        val sameDir = try {
            viewModel.hasTrail && currentPath == targetDir
        } catch (_: Throwable) {
            false
        }
        if (sameDir && !viewModel.searchState.isSearching) {
            if (!applyPendingHighlightIfReady()) {
                viewModel.reload()
            }
        } else {
            navigateTo(targetDir)
        }
    }

    /**
     * Going up: the folder (or archive) we come from is briefly highlighted in its parent, so it is
     * easy to see where we were (user request a224). The list keeps its scroll unless it is hidden.
     */
    private fun markFolderWeLeave() {
        pendingHighlightPath = try {
            if (currentPath.isArchivePath && currentPath.parent == null) {
                currentPath.archiveFile.toString()
            } else if (currentPath.parentOrArchiveParent != null) {
                currentPath.toString()
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
        pendingHighlightKeepScroll = pendingHighlightPath != null
    }

    private fun applyPendingHighlightIfReady(): Boolean {
        val target = pendingHighlightPath ?: return false
        val targetName = try {
            Paths.get(target).fileName?.toString()
        } catch (_: Throwable) {
            target.substringAfterLast('/')
        }
        var matchedPos = -1
        var matchedPath: Path? = null
        for (i in 0 until adapter.itemCount) {
            val item = adapter.getItemOrNull(i) ?: continue
            if (item.isParentDirectoryItem) continue
            if (item.path.toString() == target || (targetName != null && item.name == targetName)) {
                matchedPos = i
                matchedPath = item.path
                break
            }
        }
        if (matchedPos < 0 || matchedPath == null) {
            return false
        }
        pendingHighlightPath = null
        val keepScroll = pendingHighlightKeepScroll
        pendingHighlightKeepScroll = false
        adapter.highlightedPath = matchedPath
        android.util.Log.d("OMFileList", "Highlight ${matchedPath.fileName} keepScroll=$keepScroll")
        binding.recyclerView.post {
            if (!isAdded) return@post
            if (keepScroll && matchedPos >= layoutManager.findFirstCompletelyVisibleItemPosition() &&
                matchedPos <= layoutManager.findLastCompletelyVisibleItemPosition()
            ) {
                binding.recyclerView.invalidateItemDecorations()
                return@post
            }
            val offset = (binding.recyclerView.height / 3).coerceAtLeast(0)
            layoutManager.scrollToPositionWithOffset(matchedPos, offset)
            binding.recyclerView.invalidateItemDecorations()
        }
        clearHighlightRunnable?.let { highlightHandler.removeCallbacks(it) }
        val clearRunnable = Runnable {
            adapter.highlightedPath = null
            if (isAdded) {
                binding.recyclerView.invalidateItemDecorations()
            }
        }
        clearHighlightRunnable = clearRunnable
        highlightHandler.postDelayed(clearRunnable, 4000L)
        return true
    }

    private fun getSubtitle(files: List<FileItem>): String {
        val (directoryCount, fileCount) = FileListEngine.countDirectoriesAndFiles(files)
        return getString(R.string.om_stats_folders_files, directoryCount, fileCount)
    }

    private fun onViewTypeChanged(viewType: FileViewType) {
        updateSpanCount()
        adapter.viewType = viewType
        updateViewSortMenuItems()
    }

    private fun updateSpanCount() {
        layoutManager.spanCount = when (viewModel.viewType) {
            FileViewType.LIST -> 1
            FileViewType.GRID -> {
                var widthDp = resources.configuration.screenWidthDp
                val persistentDrawerLayout = binding.persistentDrawerLayout
                if (persistentDrawerLayout != null &&
                    persistentDrawerLayout.isDrawerOpen(GravityCompat.START)) {
                    widthDp -= getDimensionDp(R.dimen.navigation_max_width).roundToInt()
                }
                (widthDp / 180).coerceAtLeast(2)
            }
            FileViewType.GALLERY -> {
                // The panel's own width (half the screen in the dual-panel view).
                val panelWidthPx = binding.recyclerView.width
                if (panelWidthPx == 0) {
                    // Not laid out yet: once, when it is (never a retry loop for a hidden panel).
                    binding.recyclerView.doOnNextLayout { if (isAdded) updateSpanCount() }
                }
                val density = resources.displayMetrics.density
                val panelWidthDp = if (panelWidthPx > 0) {
                    (panelWidthPx / density).roundToInt()
                } else {
                    resources.configuration.screenWidthDp / 2
                }
                FileListEngine.galleryColumns(panelWidthDp)
            }
        }
    }


    private fun onSortOptionsChanged(sortOptions: FileSortOptions) {
        adapter.setSortOptionsWithoutResort(sortOptions)
        if (viewModel.fileListLiveData.value?.value != null) {
            updateAdapterFileList()
        }
        updateViewSortMenuItems()
    }

    private fun onViewSortPathSpecificChanged(pathSpecific: Boolean) {
        updateViewSortMenuItems()
    }

    private fun updateViewSortMenuItems() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        val searchViewExpanded = viewModel.isSearchViewExpanded
        menuBinding.viewSortItem.isVisible = !searchViewExpanded
        if (searchViewExpanded) {
            return
        }
        val viewType = viewModel.viewType
        val checkedViewTypeItem = when (viewType) {
            FileViewType.LIST -> menuBinding.viewListItem
            FileViewType.GRID, FileViewType.GALLERY -> menuBinding.viewGridItem
        }
        checkedViewTypeItem.isChecked = true
        val sortOptions = viewModel.sortOptions
        val checkedSortByItem = when (sortOptions.by) {
            By.NAME -> menuBinding.sortByNameItem
            By.TYPE -> menuBinding.sortByTypeItem
            By.SIZE -> menuBinding.sortBySizeItem
            By.LAST_MODIFIED -> menuBinding.sortByLastModifiedItem
        }
        checkedSortByItem.isChecked = true
        menuBinding.sortOrderAscendingItem.isChecked = sortOptions.order == Order.ASCENDING
        menuBinding.sortDirectoriesFirstItem.isChecked = sortOptions.isDirectoriesFirst
        menuBinding.viewSortPathSpecificItem.isChecked = viewModel.isViewSortPathSpecific
    }

    /**
     * Whether [path] is the top of a storage (internal storage, SD card, USB): Back stops here so
     * pressing Back repeatedly stays inside user storage instead of climbing into `/storage` or
     * `/`. Rooted users can still climb above storage by tapping `..` or opening the side menu.
     */
    fun isStorageBoundary(path: Path): Boolean {
        if (path.isArchivePath || !path.isLinuxPath) return false
        val file = try { path.toFile().absoluteFile } catch (_: Throwable) { return false }
        val canonical = try { file.canonicalPath } catch (_: Throwable) { null }
        val roots = ArrayList<String>(4)
        try {
            val ext = android.os.Environment.getExternalStorageDirectory()
            roots.add(ext.absolutePath)
            try { roots.add(ext.canonicalPath) } catch (_: Throwable) {}
        } catch (_: Throwable) {}
        try {
            for (vol in me.zhanghai.android.files.storage.StorageVolumeListLiveData.valueCompat) {
                val vf = vol.pathFileCompat
                roots.add(vf.absolutePath)
                try { roots.add(vf.canonicalPath) } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
        return StorageBoundary.isStorageRoot(file.absolutePath, canonical, roots)
    }

    fun isHomeOrRootPath(path: Path): Boolean {
        if (path.isArchivePath) {
            return false
        }
        val s = path.toString().trimEnd('/')
        return s.isEmpty() || s == "/"
    }

    fun navigateToHome() {
        collapseSearchView()
        navigateTo(Paths.get("/storage/emulated/0"))
    }

    override fun navigateUp() {
        if (!canNavigateUp) return
        collapseSearchView()
        if (currentPath.isSftpRoot) {
            (activity as? FileListActivity)?.leaveRemote(this) ?: navigateToHome()
            return
        }
        markFolderWeLeave()
        val state = if (::layoutManager.isInitialized) layoutManager.onSaveInstanceState() else null
        if (!viewModel.navigateUp(state)) {
            val parent = currentPath.parentOrArchiveParent
            if (parent != null) {
                navigateTo(parent)
            } else {
                navigateToHome()
            }
        }
    }

    private fun confirmPanelFocus() {
        (activity as? FileListActivity)?.onPanelUserAction(this)
    }

    override fun navigateUpFromParentRow() {
        if (!isAdded) return
        confirmPanelFocus()
        if (!isStorageBoundary(currentPath)) {
            navigateUp()
            return
        }
        if (me.zhanghai.android.files.provider.root.SuperuserDetector.cachedStatus?.isRootGranted != true) {
            return
        }
        collapseSearchView()
        markFolderWeLeave()
        val state = if (::layoutManager.isInitialized) layoutManager.onSaveInstanceState() else null
        if (!viewModel.navigateUp(state)) {
            currentPath.parentOrArchiveParent?.let { navigateTo(it) }
        }
    }

    private fun goBackSafely() {
        collapseSearchView()
        if (isHomeOrRootPath(currentPath) || isStorageBoundary(currentPath)) {
            return
        }
        markFolderWeLeave()
        val state = if (::layoutManager.isInitialized) layoutManager.onSaveInstanceState() else null
        if (!viewModel.navigateUp(state)) {
            val parent = currentPath.parentOrArchiveParent
            if (parent != null) {
                navigateTo(parent)
            } else {
                navigateToHome()
            }
        }
    }

    private fun retryWithRoot() {
        when {
            LibSuFileServiceLauncher.isSuAvailable() || ShizukuManager.ready() -> {
                Settings.ROOT_STRATEGY.putValue(RootStrategy.AUTOMATIC)
                showToast(if (LibSuFileServiceLauncher.isSuAvailable()) getString(R.string.root_requesting_toast) else getString(R.string.shizuku_connecting_toast))
                viewModel.reload()
            }
            ShizukuManager.isAvailable() -> {
                ShizukuManager.requestPermission(requireActivity()) { granted ->
                    if (granted) {
                        Settings.ROOT_STRATEGY.putValue(RootStrategy.AUTOMATIC)
                        viewModel.reload()
                    } else {
                        showToast(getString(R.string.shizuku_permission_denied))
                    }
                }
            }
            ShizukuManager.isInstalled(requireContext()) -> {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.shizuku_not_running_title)
                    .setMessage(R.string.shizuku_not_running_message)
                    .setPositiveButton(R.string.action_open_shizuku) { _, _ ->
                        ShizukuManager.openShizukuApp(requireContext())
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            else -> {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.root_shizuku_not_detected_title)
                    .setMessage(R.string.root_shizuku_not_detected_message)
                    .setPositiveButton(R.string.settings_install_shizuku_title) { _, _ ->
                        ShizukuManager.openShizukuApp(requireContext())
                    }
                    .setNeutralButton(R.string.settings_title) { _, _ ->
                        startActivity(Intent(requireContext(), SettingsActivity::class.java))
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun createCurrentFolderAndReload() {
        val path = currentPath
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                path.createDirectories()
                withContext(Dispatchers.Main) {
                    showToast(getString(R.string.folder_created_success))
                    viewModel.reload()
                }
            } catch (e: Exception) {
                me.zhanghai.android.files.app.CrashHandler.logHandledException(e, "CreateDir")
                withContext(Dispatchers.Main) {
                    showToast(getString(R.string.om_create_folder_error_format, cleanErrorMessage(e)))
                }
            }
        }
    }

    private fun cleanErrorMessage(throwable: Throwable?): String {
        if (throwable == null) return getString(R.string.om_crash_unknown_error)
        val msg = throwable.localizedMessage ?: throwable.message ?: ""
        val stripped = msg.replace(Regex("^(java[a-z0-9.]*\\.[A-Za-z0-9]+Exception:?\\s*)"), "").trim()
        return if (stripped.isNotEmpty()) stripped else throwable.javaClass.simpleName
    }

    fun reload() {
        viewModel.reload()
    }

    fun openTerminal() {
        openInTerminal()
    }

    fun addBookmarkCurrentPath() {
        addBookmark(currentPath)
    }

    /**
     * Everything about the order in one dialog, applied with OK (as MT does): the list used to
     * close after each tap, so changing the criterion and the direction took two trips (user
     * report). View (list, grid, gallery) has its own button.
     */
    fun showSortOptionsDialog() {
        val context = requireContext()
        val density = resources.displayMetrics.density
        val sort = viewModel.sortOptions
        val criteria = listOf(
            By.NAME to R.string.om_sort_by_name,
            By.SIZE to R.string.om_sort_by_size,
            By.LAST_MODIFIED to R.string.om_sort_by_date,
            By.TYPE to R.string.om_sort_by_type
        )
        // Two columns of radio buttons, like MT; a RadioGroup only manages its direct children,
        // so the four are kept exclusive by hand.
        val radios = criteria.map { (by, label) ->
            android.widget.RadioButton(context).apply {
                id = SORT_BY_ID_BASE + by.ordinal
                setText(label)
                isChecked = sort.by == by
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            }
        }
        radios.forEach { radio ->
            radio.setOnCheckedChangeListener { button, isChecked ->
                if (isChecked) radios.filter { it !== button }.forEach { it.isChecked = false }
            }
        }
        fun row(vararg views: View) = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            views.forEach { addView(it) }
        }
        val pathSpecific = android.widget.CheckBox(context).apply {
            setText(R.string.file_list_action_view_sort_path_specific)
            isChecked = viewModel.isViewSortPathSpecific
        }
        val descending = android.widget.CheckBox(context).apply {
            setText(R.string.om_sort_invert_order)
            isChecked = sort.order == Order.DESCENDING
        }
        val directoriesFirst = android.widget.CheckBox(context).apply {
            setText(R.string.om_sort_dirs_first)
            isChecked = sort.isDirectoriesFirst
        }
        val padding = (22 * density).toInt()
        val content = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(padding, (8 * density).toInt(), padding, 0)
            addView(row(radios[0], radios[1]))
            addView(row(radios[2], radios[3]))
            addView(android.widget.Space(context), ViewGroup.LayoutParams(1, (8 * density).toInt()))
            addView(pathSpecific)
            addView(descending)
            addView(directoriesFirst)
        }
        val host = activity as? FileListActivity
        val title = when {
            host == null || binding.toolbar.isVisible -> R.string.om_menu_sort
            host.isFragmentA(this) -> R.string.om_sort_title_left
            else -> R.string.om_sort_title_right
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(android.widget.ScrollView(context).apply { addView(content) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                // "Only for this folder" first: the order then goes where it says.
                if (viewModel.isViewSortPathSpecific != pathSpecific.isChecked) {
                    viewModel.isViewSortPathSpecific = pathSpecific.isChecked
                }
                val by = criteria.indices.firstOrNull { radios[it].isChecked }?.let { criteria[it].first }
                if (by != null && by != viewModel.sortOptions.by) viewModel.setSortBy(by)
                val order = if (descending.isChecked) Order.DESCENDING else Order.ASCENDING
                if (order != viewModel.sortOptions.order) viewModel.setSortOrder(order)
                if (directoriesFirst.isChecked != viewModel.sortOptions.isDirectoriesFirst) {
                    viewModel.setSortDirectoriesFirst(directoriesFirst.isChecked)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.om_sort_view_button) { _, _ -> showViewOptionsDialog() }
            .show()
    }

    /**
     * List, grid or gallery, for this folder only or as the default for every folder (the
     * gallery used to be its own entry in the crowded ⋮ menu).
     */
    fun showViewOptionsDialog() {
        val context = requireContext()
        val density = resources.displayMetrics.density
        val folderSetting = PathSettings.getFileListViewType(currentPath)
        val types = listOf(
            FileViewType.LIST to R.string.om_view_list,
            FileViewType.GRID to R.string.om_view_grid,
            FileViewType.GALLERY to R.string.om_view_gallery
        )
        fun header(res: Int) = android.widget.TextView(context).apply {
            setText(res)
            textSize = 13f
            alpha = 0.7f
            setPadding(0, (12 * density).toInt(), 0, (4 * density).toInt())
        }
        val typeGroup = android.widget.RadioGroup(context)
        types.forEachIndexed { index, (type, label) ->
            typeGroup.addView(android.widget.RadioButton(context).apply {
                id = VIEW_TYPE_ID_BASE + index
                setText(label)
                isChecked = viewModel.viewType == type
            })
        }
        val scopeGroup = android.widget.RadioGroup(context)
        scopeGroup.addView(android.widget.RadioButton(context).apply {
            id = VIEW_SCOPE_FOLDER_ID
            setText(R.string.om_view_scope_folder)
            isChecked = folderSetting.value != null
        })
        scopeGroup.addView(android.widget.RadioButton(context).apply {
            id = VIEW_SCOPE_ALL_ID
            setText(R.string.om_view_scope_all)
            isChecked = folderSetting.value == null
        })
        val padding = (22 * density).toInt()
        val content = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(padding, (4 * density).toInt(), padding, 0)
            addView(typeGroup)
            addView(header(R.string.om_view_scope_title))
            addView(scopeGroup)
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
            .setTitle(R.string.om_view_title)
            .setView(android.widget.ScrollView(context).apply { addView(content) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val type = types.getOrNull(typeGroup.checkedRadioButtonId - VIEW_TYPE_ID_BASE)?.first
                    ?: return@setPositiveButton
                if (scopeGroup.checkedRadioButtonId == VIEW_SCOPE_FOLDER_ID) {
                    folderSetting.putValue(type)
                } else {
                    // The default for every folder; this one follows it again.
                    Settings.FILE_LIST_VIEW_TYPE.putValue(type)
                    folderSetting.putValue(null)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showNavigateToPathDialog() {
        NavigateToPathDialogFragment.show(currentPath, this)
    }

    private fun newTask() {
        openInNewTask(currentPath)
    }

    private fun refresh() {
        viewModel.reload()
    }

    private fun setShowHiddenFiles(showHiddenFiles: Boolean) {
        Settings.FILE_LIST_SHOW_HIDDEN_FILES.putValue(showHiddenFiles)
    }

    private fun onShowHiddenFilesChanged(showHiddenFiles: Boolean) {
        val changed = lastShowHiddenFiles != null && lastShowHiddenFiles != showHiddenFiles
        lastShowHiddenFiles = showHiddenFiles
        if (changed) {
            updateAdapterFileList()
        }
        updateShowHiddenFilesMenuItem()
    }

    private fun updateAdapterFileList(restoreStateAndHighlight: Boolean = false) {
        val allFiles = viewModel.fileListLiveData.value?.value ?: return
        val filterText = quickFilter.trim()
        val files = if (filterText.isEmpty()) allFiles else allFiles.filter {
            it.path.fileName?.toString()?.contains(filterText, ignoreCase = true) == true
        }
        val showHidden = Settings.FILE_LIST_SHOW_HIDDEN_FILES.valueCompat
        val sortOptions = viewModel.sortOptionsOrDefault
        val isSearching = viewModel.searchState.isSearching
        val path = currentPath
        val hasParent = !isHomeOrRootPath(path) && path.parentOrArchiveParent != null
        val parentItem = if (!isSearching && hasParent) createParentDirectoryItem(path) else null
        val pathStr = path.toString()
        val isSharedStorage = !isSearching &&
            (pathStr.startsWith("/storage/") || pathStr.startsWith("/sdcard"))
        val previousList = adapter.list
        val pinned = PinnedFolders.all(requireContext())
        adapter.pinnedPaths = pinned
        val gen = ++listPrepareGeneration
        listPrepareJob?.cancel()

        if (files.size <= FileListEngine.ASYNC_PREPARE_THRESHOLD) {
            listPrepareJob = null
            val prepared = FileListEngine.prepareDisplayList(
                rawFiles = files,
                showHidden = showHidden,
                sortOptions = sortOptions,
                isSearching = isSearching,
                parentItem = parentItem,
                previousList = previousList,
                computeDiff = true,
                pinned = pinned
            )
            adapter.searchRoot = if (isSearching) path else null
            adapter.applyPreparedList(prepared, isSearching, isSharedStorage)
            updateHiddenOnlyHint(allFiles, showHidden, isSearching)
            if (restoreStateAndHighlight) {
                viewModel.pendingState?.let { layoutManager.onRestoreInstanceState(it) }
                applyPendingHighlightIfReady()
            }
            return
        }

        listPrepareJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Default) {
            val prepared = FileListEngine.prepareDisplayList(
                rawFiles = files,
                showHidden = showHidden,
                sortOptions = sortOptions,
                isSearching = isSearching,
                parentItem = parentItem,
                previousList = previousList,
                computeDiff = true,
                pinned = pinned
            )
            withContext(Dispatchers.Main) {
                if (gen != listPrepareGeneration || !isAdded || view == null) {
                    return@withContext
                }
                adapter.searchRoot = if (isSearching) path else null
                adapter.applyPreparedList(prepared, isSearching, isSharedStorage)
                updateHiddenOnlyHint(allFiles, showHidden, isSearching)
                if (restoreStateAndHighlight) {
                    viewModel.pendingState?.let { layoutManager.onRestoreInstanceState(it) }
                    applyPendingHighlightIfReady()
                }
            }
        }
    }

    /**
     * A folder whose only entries are hidden (a VPS's /root: .bashrc, .ssh, .cache...) looked
     * empty without saying why. Say how many are hidden and show them with one tap.
     */
    private fun isHiddenOnly(files: List<FileItem>?): Boolean =
        files != null && files.isNotEmpty() && !Settings.FILE_LIST_SHOW_HIDDEN_FILES.valueCompat &&
            !viewModel.searchState.isSearching && files.all { it.isHidden }

    /**
     * "No files" fades in, but goes at once: fading out, it was drawn over the list of the folder
     * the panel went back to (Telegram, AldyHK: "it's flickering"). MT Manager does not fade it.
     */
    private fun showEmptyView(visible: Boolean) {
        val emptyView = binding.emptyView
        if (visible) {
            emptyView.fadeInUnsafe()
        } else {
            emptyView.animate().cancel()
            emptyView.alpha = 0f
            emptyView.visibility = View.INVISIBLE
        }
    }

    private fun updateHiddenOnlyHint(files: List<FileItem>, showHidden: Boolean, isSearching: Boolean) {
        val hiddenCount = if (!showHidden && !isSearching && isHiddenOnly(files)) files.size else 0
        val emptyView = binding.emptyView as? android.widget.TextView ?: return
        if (hiddenCount > 0) {
            emptyView.text = resources.getQuantityString(R.plurals.om_hidden_only_hint, hiddenCount, hiddenCount)
            emptyView.isClickable = true
            emptyView.setOnClickListener { Settings.FILE_LIST_SHOW_HIDDEN_FILES.putValue(true) }
        } else if (emptyView.isClickable) {
            emptyView.setText(R.string.file_list_empty)
            emptyView.isClickable = false
            emptyView.setOnClickListener(null)
            // Hidden files are shown now (or the folder changed): the hint goes away.
            showEmptyView(files.isEmpty())
        }
    }

    private fun updateShowHiddenFilesMenuItem() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        val showHiddenFiles = Settings.FILE_LIST_SHOW_HIDDEN_FILES.valueCompat
        menuBinding.showHiddenFilesItem.isChecked = showHiddenFiles
    }

    private fun share() {
        shareFile(currentPath, MimeType.DIRECTORY)
    }

    private fun copyPath() {
        copyPath(currentPath)
    }

    private fun openInTerminal() {
        val path = currentPath
        if (path.isLinuxPath) {
            Terminal.open(path.toFile().path, requireContext())
        } else {
            // TODO
        }
    }

    /** The folder this panel came up from, if any (the bottom bar's ">"). */
    val canNavigateForward: Boolean
        get() = isAdded && viewModel.canNavigateForward

    fun navigateForward() {
        if (!canNavigateForward) return
        collapseSearchView()
        val state = if (::layoutManager.isInitialized) layoutManager.onSaveInstanceState() else null
        viewModel.navigateForward(state)
    }

    override fun navigateTo(path: Path) {
        collapseSearchView()
        val state = if (::layoutManager.isInitialized) layoutManager.onSaveInstanceState() else null
        viewModel.navigateTo(state ?: android.os.Bundle(), path)
    }

    override fun copyPath(path: Path) {
        clipboardManager.copyText(path.toUserFriendlyString(), requireContext())
    }

    override fun openInNewTask(path: Path) {
        val intent = FileListActivity.createViewIntent(path)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        startActivitySafe(intent)
    }

    private fun onPickOptionsChanged(pickOptions: PickOptions?) {
        val title = if (pickOptions == null) {
            getString(R.string.file_list_title)
        } else {
            val count = if (pickOptions.allowMultiple) Int.MAX_VALUE else 1
            when (pickOptions.mode) {
                PickOptions.Mode.OPEN_FILE ->
                    getQuantityString(R.plurals.file_list_title_open_file, count)
                PickOptions.Mode.CREATE_FILE -> getString(R.string.file_list_title_create_file)
                PickOptions.Mode.OPEN_DIRECTORY ->
                    getQuantityString(R.plurals.file_list_title_open_directory, count)
            }
        }
        requireActivity().title = title
        updateSelectAllMenuItem()
        updateOverlayToolbar()
        updateBottomToolbar()
        adapter.pickOptions = pickOptions
    }

    private fun updateSelectAllMenuItem() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        val pickOptions = viewModel.pickOptions
        menuBinding.selectAllItem.isVisible = pickOptions == null || pickOptions.allowMultiple
    }

    private fun pickFiles(files: FileItemSet) {
        pickPaths(files.mapTo(linkedSetOf()) { it.path })
    }

    private fun pickPaths(paths: LinkedHashSet<Path>) {
        val intent = Intent().apply {
            val pickOptions = viewModel.pickOptions!!
            if (paths.size == 1) {
                val path = paths.single()
                data = path.fileProviderUri
                extraPath = path
            } else {
                val mimeTypes = pickOptions.mimeTypes.map { it.value }
                val items = paths.map { ClipData.Item(it.fileProviderUri) }
                clipData = ClipData::class.create(null, mimeTypes, items)
                extraPathList = paths.toList()
            }
            var flags =
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            if (!pickOptions.readOnly) {
                flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            }
            if (pickOptions.mode == PickOptions.Mode.OPEN_DIRECTORY) {
                flags = flags or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            }
            addFlags(flags)
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d("OMPick", "result count=${paths.size} uri=${intent.data ?: intent.clipData?.getItemAt(0)?.uri}")
        }
        requireActivity().run {
            setResult(Activity.RESULT_OK, intent)
            finish()
        }
    }

    private fun onSelectedFilesChanged(files: FileItemSet) {
        if (files.isEmpty()) {
            lastSelectionAnchorPosition = -1
        }
        updateOverlayToolbar()
        adapter.replaceSelectedFiles(files)
        onSelectionChanged?.invoke(this, files.isNotEmpty(), files.size)
    }

    private fun updateOverlayToolbar() {
        if (activity is FileListActivity) {
            binding.overlayToolbar.isVisible = false
            return
        }
        val files = viewModel.selectedFiles
        if (files.isEmpty()) {
            if (overlayActionMode.isActive) {
                overlayActionMode.finish()
            }
            return
        }
        val pickOptions = viewModel.pickOptions
        if (pickOptions != null) {
            overlayActionMode.title = getString(R.string.file_list_select_title_format, files.size)
            overlayActionMode.setMenuResource(R.menu.file_list_pick)
            val menu = overlayActionMode.menu
            val isOpen = when (pickOptions.mode) {
                PickOptions.Mode.OPEN_FILE, PickOptions.Mode.OPEN_DIRECTORY -> true
                PickOptions.Mode.CREATE_FILE -> false
            }
            menu.findItem(R.id.action_open).isVisible = isOpen
            menu.findItem(R.id.action_create).isVisible = !isOpen
            menu.findItem(R.id.action_select_all).isVisible = pickOptions.allowMultiple
        } else {
            overlayActionMode.title = getString(R.string.file_list_select_title_format, files.size)
            overlayActionMode.setMenuResource(R.menu.file_list_select)
            val menu = overlayActionMode.menu
            // Entries of a ZIP, APK, JAR or AAR can be cut, deleted and renamed (the archive is rewritten).
            val isAnyFileReadOnly = files.any { it.path.fileSystem.isReadOnly && !isEditableArchivePath(it.path) }
            menu.findItem(R.id.action_cut).isVisible = !isAnyFileReadOnly
            val areAllFilesArchivePaths = files.all { it.path.isArchivePath }
            menu.findItem(R.id.action_copy)
                .setIcon(
                    if (areAllFilesArchivePaths) {
                        R.drawable.extract_icon_control_normal_24dp
                    } else {
                        R.drawable.copy_icon_control_normal_24dp
                    }
                )
                .setTitle(
                    if (areAllFilesArchivePaths) {
                        R.string.file_list_select_action_extract
                    } else {
                        R.string.copy
                    }
                )
            menu.findItem(R.id.action_delete).isVisible = !isAnyFileReadOnly
            val areAllFilesArchiveFiles = files.all { it.isExtractable }
            menu.findItem(R.id.action_extract).isVisible = areAllFilesArchiveFiles
            val isCurrentPathReadOnly = viewModel.currentPath.fileSystem.isReadOnly
            menu.findItem(R.id.action_archive).isVisible = !isCurrentPathReadOnly
            menu.findItem(R.id.action_swap_file_names)?.isVisible = !isAnyFileReadOnly && files.none { it.path.isArchivePath } && (files.size == 2 || files.size == 1)
            menu.findItem(R.id.action_export_file_list)?.isVisible = true
            val areAllFilesApk = files.isNotEmpty() && files.all { it.name.endsWith(".apk", ignoreCase = true) }
            val hasSplitArchive = files.any {
                it.name.endsWith(".apks", true) || it.name.endsWith(".xapk", true) || it.name.endsWith(".apkm", true)
            }
            menu.findItem(R.id.action_antisplit_merge)?.isVisible = !isCurrentPathReadOnly && (areAllFilesApk || hasSplitArchive)
        }
        if (!overlayActionMode.isActive) {
            binding.appBarLayout.setExpanded(true)
            binding.appBarLayout.addOnOffsetChangedListener(
                AppBarLayoutExpandHackListener(binding.recyclerView)
            )
            overlayActionMode.start(object : ToolbarActionMode.Callback {
                override fun onToolbarActionModeMenuItemClicked(
                    toolbarActionMode: ToolbarActionMode,
                    item: MenuItem
                ): Boolean = onOverlayActionModeMenuItemClicked(item)

                override fun onToolbarActionModeFinished(toolbarActionMode: ToolbarActionMode) {
                    onOverlayActionModeFinished()
                }
            })
        }
    }

    private fun onOverlayActionModeMenuItemClicked(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_open -> {
                pickFiles(viewModel.selectedFiles)
                true
            }
            R.id.action_create -> {
                confirmReplaceFile(viewModel.selectedFiles.single())
                true
            }
            R.id.action_copy_opposite -> {
                val opposite = (activity as? FileListActivity)?.getOppositeFragment(this)
                if (opposite != null) {
                    copyFilesTo(viewModel.selectedFiles, opposite.currentPath)
                }
                true
            }
            R.id.action_move_opposite -> {
                val opposite = (activity as? FileListActivity)?.getOppositeFragment(this)
                if (opposite != null) {
                    moveFilesTo(viewModel.selectedFiles, opposite.currentPath)
                }
                true
            }
            R.id.action_cut -> {
                cutFiles(viewModel.selectedFiles)
                true
            }
            R.id.action_copy -> {
                copyFiles(viewModel.selectedFiles)
                true
            }
            R.id.action_delete -> {
                confirmDeleteFiles(viewModel.selectedFiles)
                true
            }
            R.id.action_extract -> {
                extractFiles(viewModel.selectedFiles)
                true
            }
            R.id.action_archive -> {
                showCreateArchiveDialog(viewModel.selectedFiles)
                true
            }
            R.id.action_share -> {
                shareFiles(viewModel.selectedFiles)
                true
            }
            R.id.action_select_all -> {
                selectAllFiles()
                true
            }
            R.id.action_antisplit_merge -> {
                val selected = viewModel.selectedFiles.toList()
                clearSelectedFiles()
                showAntiSplitDialogForFiles(selected)
                true
            }
            R.id.action_swap_file_names -> {
                val files = viewModel.selectedFiles.toList()
                if (files.size == 2) {
                    FileSwapNamesHelper.swap(requireContext(), files[0].path, files[1].path) {
                        viewModel.clearSelectedFiles()
                        viewModel.reload()
                    }
                } else if (files.isNotEmpty()) {
                    val allFiles = viewModel.fileListStateful.value ?: emptyList()
                    FileSwapNamesHelper.showPickSecondFileDialog(requireActivity(), files[0], allFiles) {
                        viewModel.clearSelectedFiles()
                        viewModel.reload()
                    }
                }
                true
            }
            R.id.action_export_file_list -> {
                val allFiles = viewModel.fileListStateful.value ?: emptyList()
                ExportFileListHelper.showDialog(requireActivity(), currentPath, allFiles, viewModel.selectedFiles.toList()) {
                    viewModel.clearSelectedFiles()
                }
                true
            }
            else -> false
        }

    private fun onOverlayActionModeFinished() {
        viewModel.clearSelectedFiles()
    }

    private fun confirmReplaceFile(file: FileItem, setFileName: Boolean = true) {
        if (setFileName) {
            val fileName = file.name
            binding.bottomCreateFileNameEdit.setText(fileName)
            binding.bottomCreateFileNameEdit.setSelection(
                0, fileName.asFileName().baseName.length
            )
        }
        ConfirmReplaceFileDialogFragment.show(file, this)
    }

    override fun replaceFile(file: FileItem) {
        if (DeadManProtectionManager.isDfrootProtectionActive(requireContext()) &&
            DeadManProtectionManager.isProtectedFromModification(file.path)
        ) {
            DeadManProtectionManager.showDirtyFlagProtectionDialog(requireActivity())
            return
        }
        pickFiles(fileItemSetOf(file))
    }

    fun cutFiles(files: FileItemSet) {
        viewModel.addToPasteState(false, files)
        viewModel.selectFiles(files, false)
    }

    fun copyFiles(files: FileItemSet) {
        viewModel.addToPasteState(true, files)
        viewModel.selectFiles(files, false)
    }

    fun confirmDeleteFiles(files: FileItemSet) {
        if (DeadManProtectionManager.isDfrootProtectionActive(requireContext())) {
            val protectedFile = files.firstOrNull { DeadManProtectionManager.isProtectedFromModification(it.path) }
            if (protectedFile != null) {
                DeadManProtectionManager.showDirtyFlagProtectionDialog(requireActivity())
                return
            }
        }
        proceedConfirmDeleteFiles(files)
    }

    private fun proceedConfirmDeleteFiles(files: FileItemSet) {
        if (!Settings.SHOW_DELETION_WARNING.valueCompat) {
            deleteFiles(files)
        } else {
            ConfirmDeleteFilesDialogFragment.show(files, this)
        }
    }

    override fun deleteFiles(files: FileItemSet) {
        deleteFiles(files, moveToRecycleBin = Settings.isRecycleBinActive && Settings.MOVE_TO_RECYCLE_BIN_DEFAULT.valueCompat)
    }

    override fun deleteFiles(files: FileItemSet, moveToRecycleBin: Boolean) {
        // Inside a ZIP, APK, JAR or AAR: the entries are removed from the archive (no recycle bin).
        val archivePaths = files.filterNot { it.isParentDirectoryItem }.map { it.path }
        if (archivePaths.isNotEmpty() && archivePaths.all { isEditableArchivePath(it) }) {
            viewModel.selectFiles(files, false)
            editArchive(archivePaths.first(), { context ->
                me.zhanghai.android.files.provider.archive.ArchiveWriteBack.deleteEntries(context, archivePaths)
            }) { getString(R.string.om_archive_deleted_format, archivePaths.size, it.archive.name) }
            return
        }
        val isAlreadyInRecycleBin = files.any { it.isInsideRecycleBin }
        if (moveToRecycleBin && !isAlreadyInRecycleBin && Settings.isRecycleBinActive) {
            val recyclePath = Settings.recycleBinDirectory
            try {
                val dirFile = java.io.File(recyclePath.toString())
                if (!dirFile.exists()) {
                    dirFile.mkdirs()
                }
                val nomedia = java.io.File(dirFile, ".nomedia")
                if (!nomedia.exists()) {
                    try { nomedia.createNewFile() } catch (_: Throwable) {}
                }
                FileJobService.move(makePathListForJob(files), recyclePath, requireContext())
                showToast(getString(R.string.files_moved_to_recycle_bin_toast))
            } catch (e: Exception) {
                FileJobService.delete(makePathListForJob(files), requireContext())
            }
        } else {
            FileJobService.delete(makePathListForJob(files), requireContext())
        }
        viewModel.selectFiles(files, false)
    }

    fun emptyRecycleBin() {
        val recyclePath = Settings.recycleBinDirectory
        val dir = java.io.File(recyclePath.toString())
        val files = dir.listFiles()?.filterNot { it.name == ".nomedia" }
        if (files.isNullOrEmpty()) {
            showToast(getString(R.string.recycle_bin_already_empty_toast))
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.empty_recycle_bin_title)
            .setMessage(R.string.empty_recycle_bin_message)
            .setPositiveButton(R.string.empty_recycle_bin_action) { _, _ ->
                val pathList = files.map { Paths.get(it.absolutePath) }
                FileJobService.delete(pathList, requireContext())
                showToast(getString(R.string.recycle_bin_emptied_toast))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun extractFiles(files: FileItemSet) {
        copyFiles(files.mapTo(fileItemSetOf()) { it.createDummyArchiveRoot() })
        viewModel.selectFiles(files, false)
    }

    fun showCreateArchiveDialog(files: FileItemSet) {
        CreateArchiveDialogFragment.show(files, this)
    }

    override fun archive(
        files: FileItemSet,
        name: String,
        format: Int,
        filter: Int,
        password: String?,
        level: Int
    ) {
        val destinationDir: Path = if (viewModel.currentPath.toString().startsWith("/dev/block") || viewModel.currentPath.toString().startsWith("/dev/")) {
            val otherPath = (activity as? FileListActivity)?.getOppositeFragment(this)?.currentPath
            if (otherPath != null && !otherPath.toString().startsWith("/dev/")) {
                otherPath
            } else {
                java8.nio.file.Paths.get("/storage/emulated/0/Download")
            }
        } else {
            viewModel.currentPath
        }
        val archiveFile = destinationDir.resolve(name)
        FileJobService.archive(
            makePathListForJob(files), archiveFile, format, filter, password, requireContext(), level
        )
        viewModel.selectFiles(files, false)
    }

    fun shareFiles(files: FileItemSet) {
        shareFiles(files.map { it.path }, files.map { it.mimeType })
        viewModel.selectFiles(files, false)
    }

    /** Pins or unpins a folder to the top of this list (MT-style menu). */
    fun togglePinned(file: FileItem) {
        val pinned = PinnedFolders.toggle(requireContext(), file.path.toString())
        showToast(if (pinned) R.string.om_folder_pinned_toast else R.string.om_folder_unpinned_toast)
        updateAdapterFileList()
    }

    fun selectAllFiles() {
        adapter.selectAllFiles()
        Haptics.tap(view)
    }

    fun invertSelection() {
        adapter.invertSelection()
        Haptics.tap(view)
    }

    fun selectSameType() {
        adapter.selectSameType()
        Haptics.tap(view)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            view?.post {
                android.util.Log.d("OMSelect", "same type: selected=" + selectedFiles.map { it.name }.sorted().joinToString(","))
            }
        }
    }

    private fun onPasteStateChanged(pasteState: PasteState) {
        updateBottomToolbar()
    }

    private fun updateBottomToolbar() {
        val pickOptions = viewModel.pickOptions
        if (pickOptions != null) {
            bottomActionMode.setMenuResource(R.menu.file_list_pick_bottom)
            val menu = bottomActionMode.menu
            when (pickOptions.mode) {
                PickOptions.Mode.CREATE_FILE -> {
                    bottomActionMode.title = null
                    binding.bottomCreateFileNameEdit.isVisible = true
                    val createMenuItem = menu.findItem(R.id.action_create)
                    binding.bottomCreateFileNameEdit.setOnEditorConfirmActionListener {
                        onBottomActionModeMenuItemClicked(createMenuItem)
                    }
                    if (!viewModel.isCreateFileNameEditInitialized) {
                        val fileName = pickOptions.fileName!!
                        binding.bottomCreateFileNameEdit.setText(fileName)
                        binding.bottomCreateFileNameEdit.setSelection(
                            0, fileName.asFileName().baseName.length
                        )
                        binding.bottomCreateFileNameEdit.requestFocus()
                        viewModel.isCreateFileNameEditInitialized = true
                    }
                    menu.findItem(R.id.action_open).isVisible = false
                    createMenuItem.isVisible = true
                }
                PickOptions.Mode.OPEN_DIRECTORY -> {
                    val path = viewModel.currentPath
                    val navigationRoot = NavigationRootMapLiveData.valueCompat[path]
                    val name = navigationRoot?.getName(requireContext()) ?: path.name
                    bottomActionMode.title =
                        getString(R.string.file_list_open_current_directory_format, name)
                    binding.bottomCreateFileNameEdit.isVisible = false
                    menu.findItem(R.id.action_open).isVisible = true
                    menu.findItem(R.id.action_create).isVisible = false
                }
                else -> {
                    if (bottomActionMode.isActive) {
                        bottomActionMode.finish()
                    }
                    return
                }
            }
        } else {
            val pasteState = viewModel.pasteState
            val files = pasteState.files
            if (files.isEmpty()) {
                if (bottomActionMode.isActive) {
                    bottomActionMode.finish()
                }
                return
            }
            val areAllFilesArchivePaths = files.all { it.path.isArchivePath }
            val pasteIntoEditableArchive = isEditableArchivePath(viewModel.currentPath)
            bottomActionMode.title = getString(
                if (pasteState.copy) {
                    if (areAllFilesArchivePaths && !pasteIntoEditableArchive) {
                        R.string.file_list_paste_extract_title_format
                    } else {
                        R.string.file_list_paste_copy_title_format
                    }
                } else {
                    R.string.file_list_paste_move_title_format
                }, files.size
            )
            binding.bottomCreateFileNameEdit.isVisible = false
            bottomActionMode.setMenuResource(R.menu.file_list_paste)
            val isCurrentPathReadOnly = viewModel.currentPath.fileSystem.isReadOnly && !pasteIntoEditableArchive
            bottomActionMode.menu.findItem(R.id.action_paste)
                .setTitle(
                    if (areAllFilesArchivePaths && !pasteIntoEditableArchive) {
                        R.string.file_list_paste_action_extract_here
                    } else {
                        R.string.paste
                    }
                )
                .isEnabled = !isCurrentPathReadOnly
        }
        if (!bottomActionMode.isActive) {
            bottomActionMode.start(object : ToolbarActionMode.Callback {
                override fun onToolbarNavigationIconClicked(toolbarActionMode: ToolbarActionMode) {
                    onBottomToolbarNavigationIconClicked()
                }

                override fun onToolbarActionModeMenuItemClicked(
                    toolbarActionMode: ToolbarActionMode,
                    item: MenuItem
                ): Boolean = onBottomActionModeMenuItemClicked(item)

                override fun onToolbarActionModeFinished(toolbarActionMode: ToolbarActionMode) {
                    onBottomActionModeFinished()
                }
            })
        }
    }

    private fun onBottomToolbarNavigationIconClicked() {
        val pickOptions = viewModel.pickOptions
        if (pickOptions != null) {
            requireActivity().finish()
        } else {
            bottomActionMode.finish()
        }
    }

    private fun onBottomActionModeMenuItemClicked(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_open -> {
                pickPaths(linkedSetOf(viewModel.currentPath))
                true
            }
            R.id.action_create -> {
                val fileName = binding.bottomCreateFileNameEdit.text.toString()
                if (fileName.isEmpty()) {
                    showToast(R.string.file_list_create_file_name_error_empty)
                } else if (fileName.asFileNameOrNull() == null) {
                    showToast(R.string.file_list_create_file_name_error_invalid)
                } else {
                    val file = getFileWithName(fileName)
                    if (file != null) {
                        confirmReplaceFile(file, false)
                    } else {
                        val path = viewModel.currentPath.resolve(fileName)
                        pickPaths(linkedSetOf(path))
                    }
                }
                true
            }
            R.id.action_paste -> {
                pasteFiles(currentPath)
                true
            }
            else -> false
        }

    private fun onBottomActionModeFinished() {
        val pickOptions = viewModel.pickOptions
        if (pickOptions == null) {
            viewModel.clearPasteState()
        }
    }

    private fun pasteFiles(targetDirectory: Path) {
        val pasteState = viewModel.pasteState
        if (targetDirectory.toString().startsWith("/dev/block") || targetDirectory.toString().startsWith("/dev/")) {
            showToast(R.string.om_partition_no_write)
            return
        }
        if (!pasteState.copy && pasteState.files.any { it.path.toString().startsWith("/dev/block") || it.path.toString().startsWith("/dev/") }) {
            showToast(R.string.om_partition_no_move)
            return
        }
        if (DeadManProtectionManager.isDfrootProtectionActive(requireContext())) {
            val criticalSource = if (!pasteState.copy) {
                pasteState.files.firstOrNull { DeadManProtectionManager.isProtectedFromModification(it.path) }?.path
            } else {
                null
            }
            val targetIsCritical = DeadManProtectionManager.isProtectedFromModification(targetDirectory)
            if (criticalSource != null || targetIsCritical) {
                DeadManProtectionManager.showDirtyFlagProtectionDialog(requireActivity())
                return
            }
        }
        proceedPasteFiles(targetDirectory)
    }

    private fun proceedPasteFiles(targetDirectory: Path) {
        val pasteState = viewModel.pasteState
        val validFiles = pasteState.files.filterNot { it.isParentDirectoryItem }
        if (validFiles.isEmpty()) {
            viewModel.clearPasteState()
            return
        }

        if (pasteState.copy && copyIntoArchiveIfPossible(validFiles.map { it.path }, targetDirectory)) {
            viewModel.clearPasteState()
            return
        }
        if (!pasteState.copy && validFiles.firstOrNull()?.path?.parent != targetDirectory &&
            moveWithArchiveIfPossible(validFiles.map { it.path }, targetDirectory)) {
            viewModel.clearPasteState()
            return
        }

        if (!canWriteTo(targetDirectory)) {
            val msgRes = if (targetDirectory.isArchivePath) {
                R.string.om_err_paste_into_archive
            } else {
                R.string.om_err_perm_denied_dest_ro
            }
            showToast(msgRes)
            return
        }

        if (pasteState.copy) {
            for (item in validFiles) {
                if (item.attributes.isDirectory && (targetDirectory == item.path || targetDirectory.startsWith(item.path))) {
                    showToast(getString(R.string.om_err_copy_into_self_format, item.name))
                    return
                }
            }
            FileJobService.copy(
                makePathListForJob(fileItemSetOf(validFiles)), targetDirectory, requireContext()
            )
        } else {
            val sourceParent = validFiles.firstOrNull()?.path?.parent
            if (sourceParent == targetDirectory) {
                showToast(R.string.om_err_same_src_dest)
                return
            }
            if (!canWriteTo(sourceParent ?: targetDirectory)) {
                showToast(R.string.om_err_perm_denied_src_ro)
                return
            }
            for (item in validFiles) {
                if (item.attributes.isDirectory && (targetDirectory == item.path || targetDirectory.startsWith(item.path))) {
                    showToast(getString(R.string.om_err_move_into_self_format, item.name))
                    return
                }
            }
            FileJobService.move(
                makePathListForJob(fileItemSetOf(validFiles)), targetDirectory, requireContext()
            )
        }
        viewModel.clearPasteState()
    }

    private fun makePathListForJob(files: FileItemSet): List<Path> =
        files.filterNot { it.isParentDirectoryItem }.map { it.path }.sortedBy { it.toUri() }

    private fun onFileNameEllipsizeChanged(fileNameEllipsize: TextUtils.TruncateAt) {
        adapter.nameEllipsize = fileNameEllipsize
    }

    override fun clearSelectedFiles() {
        lastSelectionAnchorPosition = -1
        viewModel.clearSelectedFiles()
    }

    private val touchRect = android.graphics.Rect()

    /**
     * One-panel mode: whether a touch at screen ([rawX], [rawY]) may swipe to the other panel. It
     * must start on the file list and not on a file's icon (there a sideways swipe selects).
     */
    fun isPanelSwipeStart(rawX: Float, rawY: Float): Boolean {
        if (!this::binding.isInitialized) return false
        val x = rawX.toInt()
        val y = rawY.toInt()
        val list = binding.recyclerView
        if (!list.isShown || !list.getGlobalVisibleRect(touchRect) || !touchRect.contains(x, y)) return false
        val location = IntArray(2)
        list.getLocationOnScreen(location)
        val child = list.findChildViewUnder(rawX - location[0], rawY - location[1]) ?: return true
        val holder = list.getChildViewHolder(child) as? FileListAdapter.ViewHolder ?: return true
        val icon = holder.iconLayout
        return !(icon.isShown && icon.getGlobalVisibleRect(touchRect) && touchRect.contains(x, y))
    }

    override fun selectFile(file: FileItem, selected: Boolean) {
        confirmPanelFocus()
        val pos = adapter.getPositionForFile(file)
        if (selected) {
            lastSelectionAnchorPosition = pos
        } else {
            if (lastSelectionAnchorPosition == pos) {
                val remaining = viewModel.selectedFiles.filter { it.path != file.path }
                lastSelectionAnchorPosition = remaining.firstOrNull()?.let { adapter.getPositionForFile(it) } ?: -1
            }
        }
        viewModel.selectFile(file, selected)
        // A tick per file, as MT: tapping while selecting or dragging across the rows.
        Haptics.tick(view)
    }

    override fun selectFiles(files: FileItemSet, selected: Boolean) {
        confirmPanelFocus()
        viewModel.selectFiles(files, selected)
    }

    override fun openFile(file: FileItem) {
        confirmPanelFocus()
        // The archive was deleted or moved meanwhile (from the other panel): say so and leave it,
        // instead of a misleading error from the viewer.
        if (leaveGoneArchive(file.path)) return
        if (file.isParentDirectoryItem) {
            navigateUpFromParentRow()
            return
        }
        val pickOptions = viewModel.pickOptions
        if (pickOptions != null) {
            if (file.attributes.isDirectory) {
                navigateTo(file.path)
            } else {
                when (pickOptions.mode) {
                    PickOptions.Mode.OPEN_FILE -> pickFiles(fileItemSetOf(file))
                    PickOptions.Mode.CREATE_FILE -> confirmReplaceFile(file)
                    PickOptions.Mode.OPEN_DIRECTORY -> {}
                }
            }
            return
        }
        val fileName = file.name
        val pathName = file.path.fileName?.toString() ?: ""
        val pathString = file.path.toString()
        val ext = file.extension.lowercase()

        val isSplitApk = ext in setOf("apks", "xapk", "apkm") ||
            fileName.endsWith(".apks", ignoreCase = true) ||
            fileName.endsWith(".xapk", ignoreCase = true) ||
            fileName.endsWith(".apkm", ignoreCase = true)
        if (isSplitApk) {
            SplitApkDialogFragment.show(file, this)
            return
        }

        val isApk = file.mimeType.isApk ||
            fileName.endsWith(".apk", ignoreCase = true) ||
            pathName.endsWith(".apk", ignoreCase = true) ||
            pathString.endsWith(".apk", ignoreCase = true) ||
            file.mimeType.value == "application/vnd.android.package-archive" ||
            file.extension.equals("apk", ignoreCase = true)
        if (isApk) {
            openApk(file)
            return
        }
        if (!file.attributes.isDirectory && !file.path.isArchivePath && file.path.isLinuxPath &&
            (ext == "omplugin" || ext == "omtheme")
        ) {
            me.zhanghai.android.files.extensions.OmStoreActivity.start(requireContext(), pathString)
            return
        }
        if (!file.attributes.isDirectory && !file.path.isArchivePath && file.path.isLinuxPath) {
            val pluginActions = me.zhanghai.android.files.extensions.OmPluginManager.fileActionsFor(ext)
            if (pluginActions.isNotEmpty()) {
                val labels = ArrayList<String>(pluginActions.size + 1)
                for ((plugin, action) in pluginActions) {
                    labels.add("${action.title} · ${plugin.name}")
                }
                labels.add(getString(R.string.om_ext_open_default))
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(fileName)
                    .setItems(labels.toTypedArray()) { _, which ->
                        if (which < pluginActions.size) {
                            val (plugin, action) = pluginActions[which]
                            runCatching {
                                val settings = me.zhanghai.android.files.extensions.OmPluginManager.settingsFor(plugin.id)
                                val (cmd, cwd) = me.zhanghai.android.files.extensions.OmActionExecutor
                                    .buildTerminalInvocation(action, pathString, settings)
                                val forceRoot = settings["use_root"]?.equals("true", ignoreCase = true)
                                startActivity(
                                    me.zhanghai.android.files.terminal.TerminalActivity.createIntent(
                                        requireContext(),
                                        path = cwd,
                                        command = cmd,
                                        forceRoot = if (forceRoot == true) true else null
                                    )
                                )
                            }.onFailure { err ->
                                showToast(err.message ?: err.toString())
                            }
                        } else {
                            openFileDefault(file)
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                return
            }
        }
        openFileDefault(file)
    }

    private fun openFileDefault(file: FileItem) {
        val fileName = file.name
        val pathString = file.path.toString()
        val ext = file.extension.lowercase()
        // A signing key (.pk8, or its .x509.pem next to one): import it in one tap, as MP Manager
        // (it used to need a keystore with its alias and passwords).
        if (!file.attributes.isDirectory && !file.path.isArchivePath && file.path.isLinuxPath &&
            (ext == "pk8" || (fileName.endsWith(".pem", true) &&
                SigningKeys.findKeyFor(java.io.File(pathString)) != null))
        ) {
            SigningKeys.showImportDialog(requireActivity(), java.io.File(pathString))
            return
        }
        if (file.attributes.isDirectory) {
            if (isAndroidDataOrObb(file.path) && !file.path.isDocumentPath && isDirectlyReadable(file.path)) {
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    android.util.Log.d("OMAndroidData", "direct ${file.path}")
                }
                navigateTo(file.path)
                return
            }
            if (isAndroidDataOrObb(file.path) && !file.path.isDocumentPath) {
                val match = findMatchingDocumentTree(file.path)
                if (match != null) {
                    navigateTo(match.first)
                    return
                }
                // Root or Shizuku (even in adb mode, uid 2000) read Android/data directly, as MT:
                // only without both is the folder grant (SAF) needed.
                if (LibSuFileServiceLauncher.isSuAvailable() || ShizukuManager.ready()) {
                    if (Settings.ROOT_STRATEGY.valueCompat != RootStrategy.ALWAYS) {
                        Settings.ROOT_STRATEGY.putValue(RootStrategy.AUTOMATIC)
                    }
                } else if (ShizukuManager.isInstalled(requireContext()) && !ShizukuManager.isAvailable()) {
                    // Just after launch Shizuku's binder may not have arrived yet (#5): wait for it
                    // a moment instead of asking for the folder grant Shizuku makes unnecessary.
                    openAndroidDataWhenShizukuArrives(file.path)
                    return
                } else {
                    showSafPermissionPromptDialog(file.path)
                    return
                }
            }
            navigateTo(file.path)
            return
        }
        // In search results a file opens its folder with it highlighted (as MT): the results
        // stay one tap away in ⋮ > Search results, from memory. Videos keep their choice dialog.
        if (viewModel.searchState.isSearching && !file.path.isArchivePath &&
            !(file.mimeType.isVideo ||
                SmartFileOpenEngine.classifySmartOpen(file.mimeType.value, fileName) == SmartOpenKind.VIDEO)
        ) {
            val parent = file.path.parent
            if (parent != null) {
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    android.util.Log.d("OMSearch", "Result opens its folder: ${file.path}")
                }
                navigateToAndHighlight(parent, file.path.toString())
                return
            }
        }
        // The tool chosen as default for this type (a long press in "Open with…", as MT).
        if (OpenFileAsDialogFragment.openWithDefault(file.path, childFragmentManager, requireContext())) {
            return
        }
        // An OTA payload.bin: its partitions at once, without extracting gigabytes.
        if (me.zhanghai.android.files.fileproperties.PayloadInfoDialog.isPayloadName(fileName)) {
            me.zhanghai.android.files.fileproperties.PayloadInfoDialog.show(this, file.path)
            return
        }
        // Compressed FictionBook (.fb2.zip) opens directly in the e-book reader instead of
        // browsing the inner ZIP directory.
        if (fileName.endsWith(".fb2.zip", ignoreCase = true)) {
            DocxViewerActivity.start(requireContext(), file.path)
            return
        }
        if (file.isListable) {
            navigateTo(file.listablePath)
            return
        }
        // Settings > General > Open files with other apps (#17): Android's chooser for any file,
        // with the built-in tools in it too. Folders, archives and APKs stay in the app.
        if (Settings.OPEN_FILES_EXTERNALLY.valueCompat) {
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                android.util.Log.d("OMOpenWith", "external chooser for ${file.path}")
            }
            openFileWithIntent(file, true)
            return
        }
        val hasExtension = fileName.contains('.') && fileName.substringAfterLast('.', "").isNotBlank()
        if (file.mimeType.isPdf || ext == "pdf" || fileName.endsWith(".pdf", true) ||
            (!hasExtension && isPdfByMagic(file.path))
        ) {
            PdfViewerActivity.start(requireContext(), file.path)
            return
        }
        if (!file.path.isArchivePath && ScriptRunnerHelper.isExecutableOrScript(file)) {
            ScriptRunnerHelper.showScriptActionDialog(requireActivity(), file)
            return
        }
        val fileExtension = file.extension.lowercase()
        val isWordOrRtf = file.mimeType.isDocx ||
            file.mimeType.value.equals("application/rtf", true) ||
            file.mimeType.value.equals("text/rtf", true) ||
            fileExtension in setOf("docx", "doc", "dotx", "dot", "rtf") ||
            fileName.endsWith(".docx", true) || fileName.endsWith(".doc", true) ||
            fileName.endsWith(".rtf", true)
        if (isWordOrRtf) {
            DocxViewerActivity.start(requireContext(), file.path)
            return
        }
        val isBuiltinEbook = fileExtension in setOf("epub", "fb2") ||
            file.mimeType.value.equals("application/epub+zip", true) ||
            file.mimeType.value.equals("application/x-fictionbook+xml", true)
        if (isBuiltinEbook) {
            DocxViewerActivity.start(requireContext(), file.path)
            return
        }
        val isExternalEbook = fileExtension in setOf("djvu", "djv", "chm", "mobi", "azw", "azw3") ||
            file.mimeType.value.lowercase() in setOf(
                "image/vnd.djvu",
                "image/x-djvu",
                "application/vnd.ms-htmlhelp",
                "application/x-chm"
            )
        if (isExternalEbook) {
            openExternalOrFallback(file)
            return
        }
        // Web pages open rendered (the source is one tap away in the viewer's menu, and
        // "Open with" still offers the text editor).
        if (fileExtension in me.zhanghai.android.files.viewer.html.HtmlViewerActivity.EXTENSIONS) {
            me.zhanghai.android.files.viewer.html.HtmlViewerActivity.start(requireContext(), file.path)
            return
        }
        val isTxtOrTextDoc = fileExtension in setOf(
            "txt", "text", "log", "md", "markdown", "json", "xml", "html", "htm", "css", "csv",
            "properties", "ini", "conf", "yaml", "yml", "toml", "java", "kt", "smali", "c", "cpp", "h",
            "sh", "bash", "zsh", "py", "pyw", "lua", "js", "ts", "jsx", "tsx", "sql", "gradle",
            "groovy", "rb", "pl", "php", "go", "rs", "bat", "cmd", "ps1", "env", "rc", "diff", "patch"
        ) ||
            fileName.endsWith(".txt", ignoreCase = true) ||
            fileName.endsWith(".log", ignoreCase = true) ||
            fileName.endsWith(".sh", ignoreCase = true) ||
            fileName.endsWith(".bash", ignoreCase = true) ||
            fileName.endsWith(".zsh", ignoreCase = true)
        if (isTxtOrTextDoc || file.mimeType.isText || isTextFileOrProbableText(file.path)) {
            val intent = Intent(requireContext(), TextEditorActivity::class.java).apply {
                extraPath = file.path
            }
            startActivity(intent)
            return
        }
        val fontExtensions = setOf("ttf", "otf", "woff", "woff2", "ttc")
        val isFont = fileExtension in fontExtensions ||
            fileName.endsWith(".ttf", true) || fileName.endsWith(".otf", true) ||
            fileName.endsWith(".woff", true) || fileName.endsWith(".woff2", true) ||
            fileName.endsWith(".ttc", true) || file.mimeType.value.startsWith("font/")
        if (isFont) {
            FontViewerDialogFragment.show(file.path, childFragmentManager)
            return
        }
        if (!hasExtension) {
            // Archivo sin especificador de tipo de archivo (ej. sample_unknown, sin .sh ni .mp3) -> Menú "Abrir con..." estilo MT Manager
            OpenFileAsDialogFragment.show(file.path, childFragmentManager)
            return
        }
        if (file.mimeType.isAudio) {
            AudioPlayerDialogFragment.show(file.path, childFragmentManager)
            return
        }
        if (file.mimeType.isVideo ||
            SmartFileOpenEngine.classifySmartOpen(file.mimeType.value, fileName) == SmartOpenKind.VIDEO
        ) {
            if (viewModel.searchState.isSearching && !file.path.isArchivePath) {
                showSearchVideoActionDialog(file)
            } else {
                openVideoWithPlaylist(file)
            }
            return
        }
        if (file.mimeType.isSqlite || fileName.endsWith(".db", true) || fileName.endsWith(".sqlite", true) || fileName.endsWith(".sqlite3", true) || fileName.endsWith(".db3", true)) {
            SqliteViewerActivity.start(requireContext(), file.path)
            return
        }
        if (file.mimeType.isDex || fileName.endsWith(".dex", true)) {
            DexActionDialogFragment.show(file.path, childFragmentManager)
            return
        }
        if (file.mimeType.isArsc || fileName.endsWith(".arsc", true)) {
            me.zhanghai.android.files.viewer.arsc.ArscActionDialogFragment.show(file.path, childFragmentManager)
            return
        }
        if (file.mimeType.isSharedLibrary || fileName.endsWith(".so", true)) {
            ElfInfoDialogFragment.show(file.path, childFragmentManager)
            return
        }
        if (file.mimeType.isViewableImage && !file.path.isArchivePath) {
            // Straight to the built-in viewer, with the folder's images to swipe through.
            val intent = Intent(requireContext(), ImageViewerActivity::class.java).apply {
                extraPath = file.path
                maybeAddImageViewerActivityExtras(this, file.path, file.mimeType)
            }
            try {
                imageViewerLauncher.launch(intent)
            } catch (_: Exception) {
                startActivitySafe(intent)
            }
            return
        }
        if (file.mimeType.isViewableImage) {
            openFileWithIntent(file, false)
            return
        }
        // Archivos desconocidos o formatos no identificados -> diálogo "Abrir como" tipo MT Manager
        OpenFileAsDialogFragment.show(file.path, childFragmentManager)
    }

    private fun isPdfByMagic(path: Path): Boolean {
        return try {
            path.newInputStream().use { input ->
                val buf = ByteArray(16)
                val read = input.read(buf)
                read > 0 && SmartFileOpenEngine.hasPdfMagicHeader(buf.copyOf(read))
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** The player with the folder's videos in the list's order (Next/Previous/Shuffle) and Select. */
    private fun openVideoWithPlaylist(file: FileItem) {
        val videos = mutableListOf<Path>()
        for (index in 0..<adapter.itemCount) {
            val item = adapter.getItem(index)
            if (item.path == file.path || (!item.attributes.isDirectory && (item.mimeType.isVideo ||
                    SmartFileOpenEngine.classifySmartOpen(item.mimeType.value, item.name) == SmartOpenKind.VIDEO))
            ) {
                videos.add(item.path)
            }
        }
        val intent = VideoPlayerActivity.intentWithPlaylist(requireContext(), file.path, videos)
        try {
            videoPlayerLauncher.launch(intent)
        } catch (_: Exception) {
            startActivitySafe(intent)
        }
    }

    private fun showSearchVideoActionDialog(file: FileItem) {
        val options = arrayOf(
            getString(R.string.om_smart_open_watch_video),
            getString(R.string.om_smart_open_location)
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(file.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> VideoPlayerActivity.start(requireContext(), file.path)
                    1 -> {
                        val parent = file.path.parent
                        if (parent != null) {
                            collapseSearchView()
                            viewModel.stopSearching()
                            navigateToAndHighlight(parent, file.path.toString())
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun isTextFileOrProbableText(path: Path): Boolean {
        val name = path.fileName?.toString()?.lowercase() ?: ""
        val ext = name.substringAfterLast('.', "")
        val binaryExtensions = setOf(
            "ttf", "otf", "woff", "woff2", "ttc", "eot",
            "apk", "apks", "xapk", "jar", "zip", "rar", "7z", "tar", "gz", "xz",
            "dex", "so", "dll", "exe", "bin", "dat", "o", "a",
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "psd",
            "mp3", "ogg", "wav", "flac", "m4a", "aac",
            "mp4", "mkv", "avi", "mov", "flv", "webm",
            "pdf", "db", "sqlite", "arsc",
            "epub", "fb2", "djvu", "djv", "chm", "mobi", "azw", "azw3", "cbr", "cbz",
            "doc", "docx", "dot", "dotx", "rtf", "mht", "mhtm", "mhtml"
        )
        if (ext in binaryExtensions) {
            return false
        }
        val textExtensions = setOf(
            "txt", "log", "md", "markdown", "json", "xml", "html", "htm", "css",
            "js", "ts", "jsx", "tsx", "py", "c", "cpp", "cc", "cxx", "h", "hpp",
            "java", "kt", "kts", "rs", "go", "php", "sql", "gradle", "properties",
            "conf", "ini", "env", "rc", "yaml", "yml", "toml", "csv", "tsv",
            "smali", "bat", "cmd", "sh", "bash", "zsh", "svg", "vue", "dart",
            "lua", "rb", "swift", "cmake", "proto", "diff", "patch", "info",
            "cfg", "nfo", "prop", "list"
        )
        if (ext.isNotEmpty() && ext in textExtensions) {
            return true
        }
        val commonExtensionless = setOf(
            "readme", "license", "licence", "copying", "authors", "contributors",
            "changelog", "news", "install", "todo", "makefile", "dockerfile",
            "gemfile", "rakefile", "vagrantfile", "procfile", "hosts", "resolv.conf",
            "group", "passwd", "shadow", "gshadow", "fstab", "prop", "rc"
        )
        if (name in commonExtensionless) {
            return true
        }
        if (ext.isEmpty()) {
            return false
        }
        return try {
            path.newInputStream().use { input ->
                val buffer = ByteArray(1024)
                val read = input.read(buffer)
                if (read <= 0) {
                    true
                } else {
                    var hasNull = false
                    for (i in 0 until read) {
                        if (buffer[i] == 0.toByte()) {
                            hasNull = true
                            break
                        }
                    }
                    if (hasNull) {
                        false
                    } else {
                        val str = String(buffer, 0, read, Charsets.UTF_8)
                        val replacementCount = str.count { it == '\uFFFD' }
                        replacementCount == 0 || (replacementCount.toDouble() / str.length) < 0.05
                    }
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun openApk(file: FileItem) {
        OpenApkDialogFragment.show(file, this)
    }

    override fun installApk(file: FileItem) {
        if (ApkInstallHelper.isSplitApkBundleName(file.name)) {
            val hostActivity = activity as? FragmentActivity
            if (hostActivity != null) {
                hostActivity.runWithProgressDialog(
                    title = hostActivity.getString(R.string.om_split_install_title),
                    initialMessage = hostActivity.getString(R.string.loading)
                ) { updateMsg ->
                    val (ok, err) = ApkInstallHelper.installSplitBundleWithPackageInstaller(
                        hostActivity,
                        file
                    ) { statusMsg -> updateMsg(statusMsg) }
                    if (!ok && hostActivity.isUiAlive) {
                        Toast.makeText(hostActivity, err, Toast.LENGTH_LONG).show()
                    }
                }
                return
            }
        }
        val path = file.path
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (!path.isArchivePath) path.fileProviderUri else null
        } else {
            // PackageInstaller only supports file URI before N.
            if (path.isLinuxPath) Uri.fromFile(path.toFile()) else null
        }
        if (uri != null) {
            startActivitySafe(uri.createInstallPackageIntent())
        } else {
            FileJobService.installApk(path, requireContext())
        }
    }

    override fun uninstallAndInstallApk(packageName: String, file: FileItem) {
        pendingDowngradeInstall = packageName to file
        try {
            val intent = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", packageName, null))
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            uninstallForInstallLauncher.launch(intent)
        } catch (_: Exception) {
            pendingDowngradeInstall = null
            showToast(getString(R.string.error))
        }
    }

    override fun installApkWithRoot(file: FileItem) {
        val hostActivity = activity ?: return
        val progressDialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.installing_with_root)
            .setMessage(R.string.loading)
            .setCancelable(false)
            .create()
            .bindToLifecycle(viewLifecycleOwner)
        progressDialog.show()

        viewLifecycleOwner.lifecycleScope.launch {
            val (success, message) = ApkInstallHelper.installWithRoot(hostActivity, file)
            progressDialog.dismissSafely()
            if (!isUiAlive) return@launch
            if (success) {
                showToast(getString(R.string.root_install_success))
            } else {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.error)
                    .setMessage(getString(R.string.root_install_failed, message))
                    .setPositiveButton(android.R.string.ok, null)
                    .create()
                    .bindToLifecycle(viewLifecycleOwner)
                    .show()
            }
        }
    }

    override fun viewApk(file: FileItem) {
        navigateTo(file.listablePath)
    }

    override fun openFileWith(file: FileItem) {
        openFileWithIntent(file, true)
    }

    private fun openFileWithIntent(file: FileItem, withChooser: Boolean) {
        val path = file.path
        val mimeType = file.mimeType
        if (path.isArchivePath) {
            FileJobService.open(path, mimeType, withChooser, requireContext())
        } else {
            val intent = path.fileProviderUri.createViewIntent(mimeType)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                .apply {
                    extraPath = path
                    maybeAddImageViewerActivityExtras(this, path, mimeType)
                }
                .let {
                    if (withChooser) {
                        it.withChooser(
                            EditFileActivity::class.createIntent()
                                .putArgs(EditFileActivity.Args(path, mimeType)),
                            OpenFileAsDialogActivity::class.createIntent()
                                .putArgs(OpenFileAsDialogFragment.Args(path))
                        )
                    } else {
                        it
                    }
                }
            startActivitySafe(intent)
        }
    }

    private fun openExternalOrFallback(file: FileItem) {
        val path = file.path
        val mimeType = file.mimeType
        if (path.isArchivePath) {
            FileJobService.open(path, mimeType, true, requireContext())
            return
        }
        val intent = path.fileProviderUri.createViewIntent(mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val hasExternalHandler = requireContext().packageManager
            .queryIntentActivities(intent, 0)
            .any { it.activityInfo?.packageName != requireContext().packageName }
        if (hasExternalHandler) {
            startActivitySafe(intent.withChooser())
        } else {
            OpenFileAsDialogFragment.show(path, childFragmentManager)
        }
    }

    private fun maybeAddImageViewerActivityExtras(intent: Intent, path: Path, mimeType: MimeType) {
        if (!mimeType.isViewableImage) {
            return
        }
        var paths = mutableListOf<Path>()
        // We need the ordered list from our adapter instead of the list from FileListLiveData.
        for (index in 0..<adapter.itemCount) {
            val file = adapter.getItem(index)
            val filePath = file.path
            if (file.mimeType.isViewableImage || filePath == path) {
                paths.add(filePath)
            }
        }
        var position = paths.indexOf(path)
        if (position == -1) {
            return
        }
        // HACK: Don't send too many paths to avoid TransactionTooLargeException.
        if (paths.size > IMAGE_VIEWER_ACTIVITY_PATH_LIST_SIZE_MAX) {
            val start = (position - IMAGE_VIEWER_ACTIVITY_PATH_LIST_SIZE_MAX / 2)
                .coerceIn(0, paths.size - IMAGE_VIEWER_ACTIVITY_PATH_LIST_SIZE_MAX)
            paths = paths.subList(start, start + IMAGE_VIEWER_ACTIVITY_PATH_LIST_SIZE_MAX)
            position -= start
        }
        ImageViewerActivity.putExtras(intent, paths, position)
    }

    override fun cutFile(file: FileItem) {
        cutFiles(fileItemSetOf(file))
    }

    override fun copyFile(file: FileItem) {
        copyFiles(fileItemSetOf(file))
    }

    override fun copyFileToOppositePanel(file: FileItem) {
        val opposite = (activity as? FileListActivity)?.getOppositeFragment(this)
        if (opposite != null) {
            copyFilesTo(fileItemSetOf(file), opposite.currentPath)
        }
    }

    override fun moveFileToOppositePanel(file: FileItem) {
        val opposite = (activity as? FileListActivity)?.getOppositeFragment(this)
        if (opposite != null) {
            moveFilesTo(fileItemSetOf(file), opposite.currentPath)
        }
    }

    override fun confirmDeleteFile(file: FileItem) {
        confirmDeleteFiles(fileItemSetOf(file))
    }

    override fun showRenameFileDialog(file: FileItem) {
        RenameFileDialogFragment.show(file, this)
    }

    override fun hasFileWithName(name: String): Boolean = getFileWithName(name) != null

    private fun getFileWithName(name: String): FileItem? {
        val fileListData = viewModel.fileListStateful
        if (fileListData !is Success) {
            return null
        }
        return fileListData.value.find { it.name == name }
    }

    override fun renameFile(file: FileItem, newName: String) {
        val pathStr = file.path.toString()
        if (pathStr.startsWith("/dev/block") || pathStr.startsWith("/dev/")) {
            showToast(R.string.om_partition_no_rename)
            return
        }
        if (DeadManProtectionManager.isDfrootProtectionActive(requireContext())) {
            val renamed = file.path.resolveSibling(newName)
            if (DeadManProtectionManager.isProtectedFromModification(file.path) ||
                DeadManProtectionManager.isProtectedFromModification(renamed)
            ) {
                DeadManProtectionManager.showDirtyFlagProtectionDialog(requireActivity())
                return
            }
        }
        proceedRenameFile(file, newName)
    }

    private fun proceedRenameFile(file: FileItem, newName: String) {
        if (isEditableArchivePath(file.path)) {
            viewModel.selectFile(file, false)
            editArchive(file.path, { context ->
                me.zhanghai.android.files.provider.archive.ArchiveWriteBack.renameEntry(context, file.path, newName)
            }) { getString(R.string.om_archive_renamed_format, newName, it.archive.name) }
            return
        }
        if (!canWriteTo(currentPath)) {
            showToast(R.string.om_err_perm_denied_rename_ro)
            return
        }
        FileJobService.rename(file.path, newName, requireContext())
        viewModel.selectFile(file, false)
    }

    override fun extractFile(file: FileItem) {
        copyFile(file.createDummyArchiveRoot())
    }

    override fun showCreateArchiveDialog(file: FileItem) {
        showCreateArchiveDialog(fileItemSetOf(file))
    }

    override fun shareFile(file: FileItem) {
        shareFile(file.path, file.mimeType)
    }

    private fun shareFile(path: Path, mimeType: MimeType) {
        shareFiles(listOf(path), listOf(mimeType))
    }

    private fun shareFiles(paths: List<Path>, mimeTypes: List<MimeType>) {
        if (paths.none { it.isArchivePath }) {
            val uris = paths.map { it.fileProviderUri }
            // Straight to the phone's own share sheet: wrapping it in Android's chooser hid the
            // maker's panel (Huawei Share, Samsung Quick Share…). Android still asks which app.
            val intent = uris.createSendStreamIntent(mimeTypes)
            startActivitySafe(intent)
            return
        }
        val appContext = requireContext().applicationContext
        showToast(R.string.om_share_preparing_archive)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    me.zhanghai.android.files.provider.archive.ArchiveShareHelper.stagePathsForShare(
                        appContext.cacheDir, paths, mimeTypes
                    )
                }
            }
            result.onSuccess { staged ->
                if (!isAdded) return@onSuccess
                if (staged.isEmpty()) {
                    showToast(R.string.om_share_no_files_in_archive)
                    return@onSuccess
                }
                val uris = staged.map { it.first.fileProviderUri }
                val mimes = staged.map { it.second }
                startActivitySafe(uris.createSendStreamIntent(mimes))
            }.onFailure { error ->
                if (isAdded) {
                    showToast(
                        getString(
                            R.string.om_share_archive_failed_format,
                            error.message ?: error.javaClass.simpleName
                        )
                    )
                }
            }
        }
    }

    override fun copyPath(file: FileItem) {
        copyPath(file.path)
    }

    override fun addBookmark(file: FileItem) {
        addBookmark(file.path)
    }

    private fun addBookmark() {
        addBookmark(currentPath)
    }

    private fun addBookmark(path: Path) {
        if (BookmarkDirectories.contains(path)) {
            showToast(R.string.om_bookmark_exists)
            return
        }
        BookmarkDirectories.add(BookmarkDirectory(null, path))
        // Say where to find them: the panel used to be impossible to discover.
        showToast(R.string.om_bookmark_added_hint)
    }

    override fun createShortcut(file: FileItem) {
        createShortcut(file.path, file.mimeType)
    }

    private fun createShortcut() {
        createShortcut(currentPath, MimeType.DIRECTORY)
    }

    private fun createShortcut(path: Path, mimeType: MimeType) {
        val context = requireContext()
        val isDirectory = mimeType == MimeType.DIRECTORY
        val shortcutInfo = ShortcutInfoCompat.Builder(context, path.toString())
            .setShortLabel(path.name)
            .setIntent(
                if (isDirectory) {
                    FileListActivity.createViewIntent(path)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                } else {
                    OpenFileActivity.createIntent(path, mimeType)
                }
            )
            .setIcon(
                IconCompat.createWithResource(
                    context, if (isDirectory) {
                        R.mipmap.directory_shortcut_icon
                    } else {
                        R.mipmap.file_shortcut_icon
                    }
                )
            )
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, null)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            showToast(R.string.shortcut_created)
        }
    }

    override fun showPermissionsDialog(file: FileItem) {
        SetModeDialogFragment.show(file, this)
    }

    override fun showPropertiesDialog(file: FileItem) {
        FilePropertiesDialogFragment.show(file, this)
    }

    override fun swapFileNames(file: FileItem) {
        val allFiles = viewModel.fileListStateful.value ?: emptyList()
        FileSwapNamesHelper.showPickSecondFileDialog(requireActivity(), file, allFiles) { viewModel.reload() }
    }

    override fun splitFile(file: FileItem) {
        FileSplitMergeHelper.showSplitDialog(requireActivity(), file) { viewModel.reload() }
    }

    override fun mergeFiles(file: FileItem) {
        val allFiles = viewModel.fileListStateful.value ?: emptyList()
        FileSplitMergeHelper.showMergeDialog(requireActivity(), file, allFiles) { viewModel.reload() }
    }

    override fun createSymlink(file: FileItem) {
        CreateSymlinkHelper.showDialog(requireActivity(), file, currentPath) { viewModel.reload() }
    }

    override fun showMtMenu(file: FileItem) {
        confirmPanelFocus()
        // The menu acts on this file (or on the selection when the file is part of it): a long
        // press no longer selects, so the file is not left selected after the menu closes.
        MtFileMenuHelper.show(this, file)
    }

    fun showCreateFileDialog() {
        CreateFileDialogFragment.show(this)
    }

    fun canWriteTo(path: Path): Boolean = canWriteToPath(path)

    override fun createFile(name: String) {
        if (currentPath.toString().startsWith("/dev/block") || currentPath.toString().startsWith("/dev/")) {
            showToast(R.string.om_sec_cannot_create_file_dev)
            return
        }
        if (createInArchiveIfPossible(name, directory = false)) return
        if (!canWriteTo(currentPath)) {
            showToast(R.string.om_err_perm_denied_create_file_ro)
            return
        }
        val path = currentPath.resolve(name)
        FileJobService.create(path, false, requireContext())
    }

    fun showCreateDirectoryDialog() {
        CreateDirectoryDialogFragment.show(this)
    }

    override fun createDirectory(name: String) {
        if (currentPath.toString().startsWith("/dev/block") || currentPath.toString().startsWith("/dev/")) {
            showToast(R.string.om_sec_cannot_create_dir_dev)
            return
        }
        if (createInArchiveIfPossible(name, directory = true)) return
        if (!canWriteTo(currentPath)) {
            showToast(R.string.om_err_perm_denied_create_dir_ro)
            return
        }
        val path = currentPath.resolve(name)
        FileJobService.create(path, true, requireContext())
    }

    fun showKeystoreGeneratorDialog(fileName: String? = null, format: String? = null) {
        val destDir = try {
            currentPath.toFile().absolutePath
        } catch (_: Exception) {
            "/storage/emulated/0/Download"
        }
        KeystoreGeneratorDialogFragment.show(this, destDir, fileName, format) {
            viewModel.reload()
        }
    }

    fun showCreateItemDialog() {
        CreateItemDialogFragment.show(this)
    }

    /**
     * One name for everything, like MT Manager: "g" a folder, "g.txt" a file, "g.jks" a keystore;
     * [directory] is the user's own pick with the icon in the field, which wins over the name.
     */
    override fun createItem(name: String, directory: Boolean?) {
        when (val kind = CreateItemDialogFragment.kindOf(name, directory)) {
            CreateItemDialogFragment.Kind.DIRECTORY -> createDirectory(name)
            CreateItemDialogFragment.Kind.FILE -> createFile(name)
            CreateItemDialogFragment.Kind.EMPTY_ZIP -> {
                if (createInArchiveIfPossible(name, false, CreateItemDialogFragment.EMPTY_ZIP)) return
                if (!canWriteTo(currentPath)) {
                    showToast(R.string.om_err_perm_denied_create_file_ro)
                    return
                }
                FileJobService.write(
                    currentPath.resolve(name), CreateItemDialogFragment.EMPTY_ZIP, requireContext(), null
                )
            }
            CreateItemDialogFragment.Kind.JKS, CreateItemDialogFragment.Kind.BKS ->
                showKeystoreGeneratorDialog(
                    name.substringBeforeLast('.').ifEmpty { "release" },
                    if (kind == CreateItemDialogFragment.Kind.BKS) {
                        KeystoreGeneratorDialogFragment.FORMAT_BKS
                    } else {
                        KeystoreGeneratorDialogFragment.FORMAT_JKS
                    }
                )
        }
    }

    fun copyFilesTo(files: FileItemSet, targetDirectory: Path) {
        val validFiles = files.filterNot { it.isParentDirectoryItem }
        if (validFiles.isEmpty()) return

        if (targetDirectory.toString().startsWith("/dev/block") || targetDirectory.toString().startsWith("/dev/")) {
            showToast(R.string.om_sec_cannot_write_sys_part)
            return
        }

        if (copyIntoArchiveIfPossible(validFiles.map { it.path }, targetDirectory)) {
            viewModel.selectFiles(files, false)
            return
        }

        if (!canWriteTo(targetDirectory)) {
            val msgRes = if (targetDirectory.isArchivePath) {
                R.string.om_err_copy_into_archive
            } else {
                R.string.om_err_perm_denied_dest_ro
            }
            showToast(msgRes)
            return
        }

        for (item in validFiles) {
            if (item.attributes.isDirectory && (targetDirectory == item.path || targetDirectory.startsWith(item.path))) {
                showToast(getString(R.string.om_err_copy_into_self_format, item.name))
                return
            }
        }

        FileJobService.copy(makePathListForJob(fileItemSetOf(validFiles)), targetDirectory, requireContext())
        viewModel.selectFiles(files, false)
    }

    /**
     * Copy into a folder of a ZIP, APK, JAR or AAR (MT Manager does it; user report a612): the
     * archive is rewritten with the new entries, then an APK is offered for signing. False when
     * [target] is not such a folder, so the caller goes on as before.
     */
    /**
     * "New" inside a ZIP, APK, JAR or AAR (the archive file system itself is read only): an entry
     * "name/" or an empty file, added without rewriting the other entries, then both panes reload.
     * False when the current folder is not inside such an archive.
     */
    private fun createInArchiveIfPossible(name: String, directory: Boolean, data: ByteArray = ByteArray(0)): Boolean {
        val target = currentPath
        if (!target.isArchivePath ||
            !me.zhanghai.android.files.provider.archive.ArchiveWriteBack.isSupported(target)) {
            return false
        }
        val context = requireContext().applicationContext
        val archiveName = try { target.archiveFile.fileName.toString() } catch (_: Exception) { "?" }
        val host = activity as? FileListActivity
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    me.zhanghai.android.files.provider.archive.ArchiveWriteBack.createEntry(
                        context, target, name, directory, data
                    )
                }
            }
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                android.util.Log.i(
                    "OMArchiveAdd",
                    result.fold({ "Created ${it.names.joinToString(",")} in ${it.archive.name}" }, { "Create failed in $archiveName: $it" })
                )
            }
            result.onSuccess { created ->
                if (isAdded) reload()
                host?.let { activity ->
                    if (!activity.isFinishing) {
                        runCatching { activity.getOppositeFragment(this@FileListFragment).reload() }
                    }
                }
                val activity = activity ?: return@onSuccess
                if (created.isApk) {
                    // The APK lost its signature: offer to sign it, as after pasting into it.
                    MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.om_archive_saved_apk_title)
                        .setMessage(getString(R.string.om_archive_added_apk_message, 1, created.archive.name))
                        .setPositiveButton(R.string.om_archive_sign_now) { _, _ ->
                            ApkSignerHelper.signApk(activity, Paths.get(created.archive.absolutePath))
                        }
                        .setNegativeButton(R.string.close, null)
                        .show()
                } else {
                    showToast(getString(R.string.om_archive_created_format, name, created.archive.name))
                }
            }.onFailure { error ->
                if (!isAdded) return@onFailure
                if (error is java8.nio.file.FileAlreadyExistsException) {
                    showToast(getString(R.string.om_archive_entry_exists_format, name))
                } else {
                    showToast(getString(R.string.om_archive_add_failed_format, archiveName, error.message ?: error.javaClass.simpleName))
                }
            }
        }
        return true
    }

    /** A path inside a ZIP, APK, JAR or AAR whose entries can be added, deleted and renamed. */
    fun isEditableArchivePath(path: Path): Boolean =
        path.isArchivePath && me.zhanghai.android.files.provider.archive.ArchiveWriteBack.isSupported(path)

    /**
     * Runs [edit] on the archive of [anyPath] in the background, then reloads both panes; an APK
     * is offered for signing (its signature no longer matches), anything else gets [done].
     */
    private fun editArchive(
        anyPath: Path,
        edit: (android.content.Context) -> me.zhanghai.android.files.provider.archive.ArchiveWriteBack.AddResult,
        afterSuccess: () -> Unit = {},
        done: (me.zhanghai.android.files.provider.archive.ArchiveWriteBack.AddResult) -> String
    ) {
        val context = requireContext().applicationContext
        val archiveName = try { anyPath.archiveFile.fileName.toString() } catch (_: Exception) { "?" }
        val host = activity as? FileListActivity
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { edit(context) } }
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                android.util.Log.i(
                    "OMArchiveEdit",
                    result.fold({ "Changed ${it.archive.name}: ${it.names.joinToString(",")}" }, { "Failed in $archiveName: $it" })
                )
            }
            if (isAdded) reload()
            host?.let { activity ->
                if (!activity.isFinishing) {
                    runCatching { activity.getOppositeFragment(this@FileListFragment).reload() }
                }
            }
            result.onSuccess { changed ->
                afterSuccess()
                val activity = activity ?: return@onSuccess
                if (changed.isApk) offerToSignChangedApk(activity, changed.archive) else showToast(done(changed))
            }.onFailure { error ->
                if (!isAdded) return@onFailure
                if (error is java8.nio.file.FileAlreadyExistsException) {
                    showToast(getString(R.string.om_archive_entry_exists_format, error.file ?: ""))
                } else {
                    showToast(getString(R.string.om_archive_edit_failed_format, archiveName, error.message ?: error.javaClass.simpleName))
                }
            }
        }
    }

    private fun offerToSignChangedApk(activity: android.app.Activity, apk: java.io.File) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.om_archive_saved_apk_title)
            .setMessage(getString(R.string.om_archive_changed_apk_message, apk.name))
            .setPositiveButton(R.string.om_archive_sign_now) { _, _ ->
                ApkSignerHelper.signApk(activity, Paths.get(apk.absolutePath))
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /**
     * Cut and paste (or move to the other panel) involving a ZIP, APK, JAR or AAR, as MT Manager
     * does: inside the same archive the entries are renamed; into an archive they are added and
     * the originals deleted; out of an archive they are extracted, then removed from it. False
     * when no editable archive is involved, so the caller goes on as before.
     */
    fun moveWithArchiveIfPossible(sources: List<Path>, target: Path): Boolean {
        if (sources.isEmpty()) return false
        val fromArchive = sources.all { isEditableArchivePath(it) }
        val intoArchive = isEditableArchivePath(target)
        if (!fromArchive && !intoArchive) return false
        if (fromArchive && intoArchive) {
            val targetArchive = target.archiveFile
            if (sources.all { it.archiveFile == targetArchive }) {
                editArchive(target, { context ->
                    me.zhanghai.android.files.provider.archive.ArchiveWriteBack.moveEntries(context, sources, target)
                }) { getString(R.string.om_archive_moved_format, sources.size, it.archive.name) }
                return true
            }
            if (sources.all { it.archiveFile != targetArchive }) {
                val context = requireContext().applicationContext
                val targetArchiveName = try { targetArchive.fileName.toString() } catch (_: Exception) { "?" }
                val host = activity as? FileListActivity
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            me.zhanghai.android.files.provider.archive.ArchiveWriteBack.transferBetweenArchives(
                                context, sources, target, move = true
                            )
                        }
                    }
                    if (isAdded) reload()
                    host?.let { activity ->
                        if (!activity.isFinishing) {
                            runCatching { activity.getOppositeFragment(this@FileListFragment).reload() }
                        }
                    }
                    result.onSuccess { transferred ->
                        val activity = activity ?: return@onSuccess
                        if (transferred.targetIsApk) {
                            offerToSignChangedApk(activity, transferred.targetArchive)
                        } else if (transferred.sourceIsApk && transferred.sourceArchive != null) {
                            offerToSignChangedApk(activity, transferred.sourceArchive)
                        } else {
                            showToast(
                                getString(
                                    R.string.om_archive_moved_format,
                                    transferred.targetNames.size,
                                    transferred.targetArchive.name
                                )
                            )
                        }
                    }.onFailure { error ->
                        if (isAdded) {
                            showToast(
                                getString(
                                    R.string.om_archive_edit_failed_format,
                                    targetArchiveName,
                                    error.message ?: error.javaClass.simpleName
                                )
                            )
                        }
                    }
                }
                return true
            }
            showToast(R.string.om_err_move_into_archive)
            return true
        }
        if (intoArchive) {
            if (sources.any { it.isArchivePath }) {
                showToast(R.string.om_err_move_into_archive)
                return true
            }
            val appContext = requireContext().applicationContext
            editArchive(target, { context ->
                me.zhanghai.android.files.provider.archive.ArchiveWriteBack.addFiles(context, target, sources)
            }, afterSuccess = {
                // The originals go once they are inside the archive.
                FileJobService.delete(sources, appContext)
            }) { getString(R.string.om_archive_added_format, it.names.size, it.archive.name) }
            return true
        }
        if (!canWriteTo(target)) return false
        // Out of an archive: extracted first, removed from the archive only if that worked.
        editArchive(sources.first(), { context ->
            for (source in sources) copyOutOfArchive(source, target.resolve(source.fileName.toString()))
            me.zhanghai.android.files.provider.archive.ArchiveWriteBack.deleteEntries(context, sources)
        }) { getString(R.string.om_archive_moved_format, sources.size, target.fileName?.toString() ?: "/") }
        return true
    }

    private fun copyOutOfArchive(source: Path, target: Path) {
        if (java8.nio.file.Files.exists(target, java8.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw java8.nio.file.FileAlreadyExistsException(target.fileName?.toString() ?: target.toString())
        }
        if (java8.nio.file.Files.isDirectory(source)) {
            java8.nio.file.Files.createDirectories(target)
            java8.nio.file.Files.newDirectoryStream(source).use { children ->
                for (child in children) copyOutOfArchive(child, target.resolve(child.fileName.toString()))
            }
        } else {
            java8.nio.file.Files.newInputStream(source).use { input ->
                java8.nio.file.Files.newOutputStream(target).use { input.copyTo(it) }
            }
        }
    }

    fun copyIntoArchiveIfPossible(sources: List<Path>, target: Path): Boolean {
        if (!target.isArchivePath ||
            !me.zhanghai.android.files.provider.archive.ArchiveWriteBack.isSupported(target)) {
            return false
        }
        if (sources.isEmpty()) return true
        val context = requireContext().applicationContext
        val archiveName = try { target.archiveFile.fileName.toString() } catch (_: Exception) { "?" }
        if (sources.all { it.isArchivePath && it.archiveFile == target.archiveFile }) {
            // Copy and paste inside the same archive.
            editArchive(target, { ctx ->
                me.zhanghai.android.files.provider.archive.ArchiveWriteBack.copyEntries(ctx, sources, target)
            }) { getString(R.string.om_archive_added_format, it.names.size, it.archive.name) }
            return true
        }
        if (sources.any { it.isArchivePath && it.archiveFile == target.archiveFile }) {
            showToast(R.string.om_err_copy_into_archive)
            return true
        }
        showToast(getString(R.string.om_archive_adding_format, sources.size, archiveName))
        val host = activity as? FileListActivity
        val lifecycleScopeOwner = viewLifecycleOwner
        lifecycleScopeOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    me.zhanghai.android.files.provider.archive.ArchiveWriteBack.addFiles(context, target, sources)
                }
            }
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                android.util.Log.i(
                    "OMArchiveAdd",
                    result.fold(
                        { "Added ${it.names.joinToString(",")} into ${it.archive.name} apk=${it.isApk}" },
                        { "Failed into $archiveName: $it" }
                    )
                )
            }
            result.onSuccess { added ->
                if (isAdded) reload()
                host?.let { activity ->
                    if (!activity.isFinishing) {
                        runCatching { activity.getOppositeFragment(this@FileListFragment).reload() }
                    }
                }
                val activity = activity ?: return@onSuccess
                if (added.isApk) {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.om_archive_saved_apk_title)
                        .setMessage(getString(R.string.om_archive_added_apk_message, added.names.size, added.archive.name))
                        .setPositiveButton(R.string.om_archive_sign_now) { _, _ ->
                            ApkSignerHelper.signApk(activity, Paths.get(added.archive.absolutePath))
                        }
                        .setNegativeButton(R.string.close, null)
                        .show()
                } else {
                    showToast(getString(R.string.om_archive_added_format, added.names.size, added.archive.name))
                }
            }.onFailure { error ->
                if (isAdded) {
                    showToast(getString(R.string.om_archive_add_failed_format, archiveName, error.message ?: error.javaClass.simpleName))
                }
            }
        }
        return true
    }

    fun moveFilesTo(files: FileItemSet, targetDirectory: Path) {
        val validFiles = files.filterNot { it.isParentDirectoryItem }
        if (validFiles.isEmpty()) return

        if (validFiles.any { it.path.toString().startsWith("/dev/block") || it.path.toString().startsWith("/dev/") }) {
            showToast(R.string.om_sec_cannot_move_partitions)
            return
        }

        if (targetDirectory.toString().startsWith("/dev/block") || targetDirectory.toString().startsWith("/dev/")) {
            showToast(R.string.om_sec_cannot_move_to_sys_part)
            return
        }

        if (currentPath == targetDirectory) {
            showToast(R.string.om_err_same_src_dest)
            return
        }

        if (moveWithArchiveIfPossible(validFiles.map { it.path }, targetDirectory)) {
            viewModel.selectFiles(files, false)
            return
        }

        if (!canWriteTo(currentPath) || !canWriteTo(targetDirectory)) {
            val msgRes = if (targetDirectory.isArchivePath) {
                R.string.om_err_move_into_archive
            } else {
                R.string.om_err_perm_denied_move_ro
            }
            showToast(msgRes)
            return
        }

        for (item in validFiles) {
            if (item.attributes.isDirectory && (targetDirectory == item.path || targetDirectory.startsWith(item.path))) {
                showToast(getString(R.string.om_err_move_into_self_format, item.name))
                return
            }
        }

        FileJobService.move(makePathListForJob(fileItemSetOf(validFiles)), targetDirectory, requireContext())
        viewModel.selectFiles(files, false)
    }

    fun deleteSelectedFiles() {
        val validFiles = viewModel.selectedFiles.filterNot { it.isParentDirectoryItem }
        if (validFiles.isEmpty()) return
        if (validFiles.any { it.path.toString().startsWith("/dev/block") || it.path.toString().startsWith("/dev/") }) {
            showToast(R.string.om_sec_cannot_delete_partitions)
            return
        }
        if (!canWriteTo(currentPath) && !isEditableArchivePath(currentPath)) {
            showToast(R.string.om_err_perm_denied_dir_ro)
            return
        }
        confirmDeleteFiles(fileItemSetOf(validFiles))
    }

    fun searchFiles(query: String) {
        viewModel.search(query)
    }

    /** The panel searched before and is not showing those results now. */
    val canShowLastSearchResults: Boolean
        get() = isAdded && viewModel.lastSearch != null && !viewModel.searchState.isSearching

    /** Shows the last search's results again (MT's "Search results"), from memory when it finished. */
    fun showLastSearchResults() {
        val (path, _) = viewModel.lastSearch ?: return
        if (currentPath != path) navigateTo(path)
        viewModel.showLastSearchResults()
    }

    /**
     * Quick filter: only the names containing this text are listed, as it is typed. Unlike a
     * search it does not go into subfolders, so the list changes at once.
     */
    var quickFilter: String = ""
        set(value) {
            if (field == value) return
            field = value
            if (isAdded && view != null) updateAdapterFileList()
        }

    fun stopSearching() {
        viewModel.stopSearching()
    }

    fun openDrawer() {
        binding.drawerLayout?.openDrawer(GravityCompat.START)
    }

    fun isDrawerOpen(): Boolean = binding.drawerLayout?.isDrawerOpen(GravityCompat.START) == true

    fun closeDrawer() {
        binding.drawerLayout?.closeDrawer(GravityCompat.START)
    }

    val selectedFiles: FileItemSet
        get() = if (isAdded) viewModel.selectedFiles else fileItemSetOf()

    /** Another app asked to pick a file or folder (system file picker → OpenManager). */
    val isPicking: Boolean
        get() = isAdded && viewModel.pickOptions != null

    /** Hands the selected files (not folders) to the app that asked for them. */
    fun pickSelectedFiles() {
        val files = viewModel.selectedFiles.filterTo(fileItemSetOf()) { !it.attributes.isDirectory && !it.isParentDirectoryItem }
        if (files.isNotEmpty()) {
            pickFiles(files)
        }
    }

    val canNavigateUp: Boolean
        get() {
            if (!isAdded) return false
            val current = try { viewModel.currentPath } catch (_: Exception) { null } ?: return false
            // The root of a VPS: Back leaves the server for the phone's storage.
            if (current.isSftpRoot) return true
            if (isHomeOrRootPath(current)) {
                return false
            }
            // Without root, Back stops at the storage (internal, SD card): above it are system
            // folders an app cannot read. "/" stays reachable from the side menu.
            if (isStorageBoundary(current)) return false
            return viewModel.canNavigateUpBreadcrumb || current.parentOrArchiveParent != null
        }

    fun setDualPaneUiMode(enabled: Boolean) {
        if (!this::binding.isInitialized) return
        binding.toolbar.isVisible = !enabled
        binding.speedDialView.isVisible = !enabled
        binding.overlayToolbar.isVisible = false
        binding.breadcrumbLayout.isVisible = !enabled
        binding.appBarLayout.isVisible = !enabled
        if (enabled) {
            binding.recyclerView.setPadding(0, 0, 0, 0)
        }
    }

    override val currentPath: Path
        get() = viewModel.currentPath

    override fun navigateToRoot(path: Path) {
        collapseSearchView()
        viewModel.resetTo(path)
    }

    override fun navigateToDefaultRoot() {
        navigateToRoot(Settings.FILE_LIST_DEFAULT_DIRECTORY.valueCompat)
    }

    override fun observeCurrentPath(owner: LifecycleOwner, observer: (Path) -> Unit) {
        viewModel.currentPathLiveData.observe(owner, observer)
    }

    /**
     * In the dual-panel screen, back must only ever act on the active panel. Registering each
     * panel's callbacks (search, selection, paste bar, speed dial...) with the activity made the
     * other panel's ones win now and then (they are re-added on every start, so their order
     * changes): back closed or navigated the opposite panel. There the activity routes back to
     * [handleBackInPanel] of the active panel instead; other hosts keep the usual registration.
     */
    private val panelBackCallbacks = mutableListOf<OnBackPressedCallback>()

    private fun addPanelBackCallback(callback: OnBackPressedCallback) {
        if (activity is FileListActivity) {
            panelBackCallbacks += callback
        } else {
            addOnBackPressedCallback(callback)
        }
    }

    /** Handles back for this panel (newest callback first, like the dispatcher); false if idle. */
    fun handleBackInPanel(): Boolean {
        if (!isAdded || view == null) return false
        for (callback in panelBackCallbacks.asReversed()) {
            if (callback.isEnabled) {
                callback.handleOnBackPressed()
                return true
            }
        }
        return false
    }

    fun updateBackCallbackState() {
        val isPanelActive = (activity as? FileListActivity)?.activeFragment == this
        navigateUpCallback?.isEnabled = isPanelActive && canNavigateUp
    }

    override fun closeNavigationDrawer() {
        binding.drawerLayout?.closeDrawer(GravityCompat.START)
    }

    private fun ensureStorageAccess() {
        if (activity is FileListActivity) {
            return
        }
        if (viewModel.isStorageAccessRequested) {
            return
        }
        if (Environment::class.supportsExternalStorageManager()) {
            if (!Environment.isExternalStorageManager()) {
                ShowRequestAllFilesAccessRationaleDialogFragment.show(this)
                viewModel.isStorageAccessRequested = true
            }
        } else if (checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            if (shouldShowRequestPermissionRationale(
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                )) {
                ShowRequestStoragePermissionRationaleDialogFragment.show(this)
            } else {
                requestStoragePermission()
            }
            viewModel.isStorageAccessRequested = true
        }
    }

    override fun onShowRequestAllFilesAccessRationaleResult(shouldRequest: Boolean) {
        if (shouldRequest) {
            requestAllFilesAccess()
        } else {
            viewModel.isStorageAccessRequested = false
            // This isn't an onActivityResult() callback so it's not delivered before calling
            // onResume(), and we need to do this manually.
            ensureNotificationPermission()
        }
    }

    private fun requestAllFilesAccess() {
        requestAllFilesAccessLauncher.launch(Unit)
    }

    private fun onRequestAllFilesAccessResult(isGranted: Boolean) {
        viewModel.isStorageAccessRequested = false
        if (isGranted) {
            refresh()
        }
    }

    override fun onShowRequestStoragePermissionRationaleResult(shouldRequest: Boolean) {
        if (shouldRequest) {
            requestStoragePermission()
        } else {
            viewModel.isStorageAccessRequested = false
        }
    }

    private fun requestStoragePermission() {
        requestStoragePermissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private fun onRequestStoragePermissionResult(isGranted: Boolean) {
        if (isGranted) {
            viewModel.isStorageAccessRequested = false
            refresh()
        } else if (shouldShowRequestPermissionRationale(
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        )) {
            ShowRequestStoragePermissionRationaleDialogFragment.show(this)
        } else {
            ShowRequestStoragePermissionInSettingsRationaleDialogFragment.show(this)
        }
    }

    override fun onShowRequestStoragePermissionInSettingsRationaleResult(shouldRequest: Boolean) {
        if (shouldRequest) {
            requestStoragePermissionInSettings()
        } else {
            viewModel.isStorageAccessRequested = false
        }
    }

    private fun requestStoragePermissionInSettings() {
        requestStoragePermissionInSettingsLauncher.launch(Unit)
    }

    private fun onRequestStoragePermissionInSettingsResult(isGranted: Boolean) {
        viewModel.isStorageAccessRequested = false
        if (isGranted) {
            refresh()
        }
    }

    private fun ensureNotificationPermission() {
        if (activity is FileListActivity) {
            return
        }
        if (viewModel.isNotificationPermissionRequested) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) {
                if (shouldShowRequestPermissionRationale(
                        android.Manifest.permission.POST_NOTIFICATIONS
                    )) {
                    ShowRequestNotificationPermissionRationaleDialogFragment.show(this)
                } else {
                    requestNotificationPermission()
                }
                viewModel.isNotificationPermissionRequested = true
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onShowRequestNotificationPermissionRationaleResult(shouldRequest: Boolean) {
        if (shouldRequest) {
            requestNotificationPermission()
        } else {
            viewModel.isNotificationPermissionRequested = false
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun requestNotificationPermission() {
        requestNotificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun onRequestNotificationPermissionResult(isGranted: Boolean) {
        viewModel.isNotificationPermissionRequested = !isGranted
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onShowRequestNotificationPermissionInSettingsRationaleResult(
        shouldRequest: Boolean
    ) {
        if (shouldRequest) {
            requestNotificationPermissionInSettings()
        } else {
            viewModel.isNotificationPermissionRequested = false
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun requestNotificationPermissionInSettings() {
        requestNotificationPermissionInSettingsLauncher.launch(Unit)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun onRequestNotificationPermissionInSettingsResult(isGranted: Boolean) {
        if (isGranted) {
            viewModel.isNotificationPermissionRequested = false
        }
    }

    fun itemCountSafe(): Int = if (::adapter.isInitialized) adapter.itemCount else 0

    fun getItemSafe(position: Int): FileItem? =
        if (::adapter.isInitialized && position in 0 until adapter.itemCount) adapter.getItem(position) else null

    fun showAntiSplitDialogForFiles(selectedFiles: List<FileItem>) {
        if (selectedFiles.isEmpty()) return
        if (selectedFiles.size == 1) {
            val single = selectedFiles.first()
            if (single.name.endsWith(".apks", true) || single.name.endsWith(".xapk", true) || single.name.endsWith(".apkm", true)) {
                SplitApkDialogFragment.show(single, this)
                return
            }
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.antisplit_title)
            .setMessage(getString(R.string.antisplit_dialog_prompt, selectedFiles.size))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.antisplit_merge) { _, _ ->
                performMergeApkFiles(selectedFiles)
            }
            .show()
    }

    private fun performMergeApkFiles(selectedFiles: List<FileItem>) {
        val activity = requireActivity()
        val progressDialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.antisplit_title)
            .setMessage(getString(R.string.antisplit_merging_progress))
            .setCancelable(false)
            .show()

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = File(activity.cacheDir, "antisplit_batch_${System.currentTimeMillis()}")
            tempDir.mkdirs()
            try {
                val localFiles = mutableListOf<File>()
                for (item in selectedFiles) {
                    val localFile = if (!item.path.isLinuxPath) {
                        val temp = File(tempDir, item.name)
                        item.path.newInputStream().use { ins ->
                            FileOutputStream(temp).use { outs -> ins.copyTo(outs) }
                        }
                        temp
                    } else {
                        File(item.path.toString())
                    }
                    localFiles.add(localFile)
                }

                val parentDir = if (selectedFiles.first().path.isLinuxPath) {
                    File(selectedFiles.first().path.toString()).parentFile ?: activity.cacheDir
                } else {
                    activity.cacheDir
                }

                val baseName = selectedFiles.find { it.name.contains("base", ignoreCase = true) }?.name?.substringBeforeLast('.')
                    ?: selectedFiles.first().name.substringBeforeLast('.')
                val outputFile = File(parentDir, "${baseName}_merged.apk")

                val success = AntiSplitEngine.mergeFiles(
                    context = activity,
                    apkFiles = localFiles,
                    outputFile = outputFile,
                    logger = { msg ->
                        activity.runOnUiThread {
                            progressDialog.setMessage(msg)
                        }
                    }
                )

                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                    if (success && outputFile.exists() && outputFile.length() > 0) {
                        reload()
                        val snackbar = com.google.android.material.snackbar.Snackbar.make(
                            activity.findViewById(android.R.id.content),
                            getString(R.string.antisplit_success, outputFile.name),
                            com.google.android.material.snackbar.Snackbar.LENGTH_LONG
                        )
                        snackbar.setAction(R.string.install) {
                            installApkFile(outputFile)
                        }
                        snackbar.show()
                    } else {
                        Toast.makeText(activity, R.string.om_antisplit_merge_error, Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                    Toast.makeText(activity, activity.getString(R.string.om_failure_format, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    fun installApkFile(file: File) {
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Paths.get(file.absolutePath).fileProviderUri
        } else {
            Uri.fromFile(file)
        }
        startActivitySafe(uri.createInstallPackageIntent())
    }

    companion object {
        private const val VIEW_TYPE_ID_BASE = 1000
        private const val SORT_BY_ID_BASE = 1200
        private const val VIEW_SCOPE_FOLDER_ID = 1100
        private const val VIEW_SCOPE_ALL_ID = 1101
        private const val ACTION_VIEW_DOWNLOADS =
            "me.zhanghai.android.files.intent.action.VIEW_DOWNLOADS"

        private const val DIRECTORY_PROGRESS_DELAY_MS = 200L
        private const val CENTER_PROGRESS_DELAY_MS = 500L
        private const val IMAGE_VIEWER_ACTIVITY_PATH_LIST_SIZE_MAX = 1000
    }

    private class RequestAllFilesAccessContract : ActivityResultContract<Unit, Boolean>() {
        @RequiresApi(Build.VERSION_CODES.R)
        override fun createIntent(context: Context, input: Unit): Intent =
            Environment::class.createManageAppAllFilesAccessPermissionIntent(context.packageName)

        @RequiresApi(Build.VERSION_CODES.R)
        override fun parseResult(resultCode: Int, intent: Intent?): Boolean =
            Environment.isExternalStorageManager()
    }

    private class RequestPermissionInSettingsContract(private val permissionName: String)
        : ActivityResultContract<Unit, Boolean>() {
        override fun createIntent(context: Context, input: Unit): Intent =
            Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            )

        override fun parseResult(resultCode: Int, intent: Intent?): Boolean =
            application.checkSelfPermissionCompat(permissionName) ==
                PackageManager.PERMISSION_GRANTED
    }

    @Parcelize
    class Args(val intent: Intent) : ParcelableArgs

    private class Binding private constructor(
        val root: View,
        val drawerLayout: DrawerLayout? = null,
        val persistentDrawerLayout: PersistentDrawerLayout? = null,
        val persistentBarLayout: PersistentBarLayout,
        val appBarLayout: CoordinatorAppBarLayout,
        val toolbar: Toolbar,
        val overlayToolbar: Toolbar,
        val breadcrumbLayout: BreadcrumbLayout,
        val contentLayout: ViewGroup,
        val progress: ProgressBar,
        val directoryProgressBar: LinearProgressIndicator,
        val layoutError: ViewGroup,
        val ivErrorIcon: ImageView,
        val tvErrorTitle: TextView,
        val errorText: TextView,
        val btnErrorAction: MaterialButton,
        val btnGrantShizukuPermission: MaterialButton,
        val btnGrantSafPermission: MaterialButton,
        val btnErrorHome: MaterialButton,
        val btnErrorBack: MaterialButton,
        val emptyView: View,
        val swipeRefreshLayout: SwipeRefreshLayout,
        val recyclerView: RecyclerView,
        val bottomBarLayout: ViewGroup,
        val bottomToolbar: Toolbar,
        val bottomCreateFileNameEdit: EditText,
        val speedDialView: SpeedDialView
    ) {
        companion object {
            fun inflate(
                inflater: LayoutInflater,
                root: ViewGroup?,
                attachToRoot: Boolean
            ): Binding {
                val binding = FileListFragmentBinding.inflate(inflater, root, attachToRoot)
                val bindingRoot = binding.root
                val includeBinding = FileListFragmentIncludeBinding.bind(bindingRoot)
                val appBarBinding = FileListFragmentAppBarIncludeBinding.bind(bindingRoot)
                val contentBinding = FileListFragmentContentIncludeBinding.bind(bindingRoot)
                val bottomBarBinding = FileListFragmentBottomBarIncludeBinding.bind(bindingRoot)
                val speedDialBinding = FileListFragmentSpeedDialIncludeBinding.bind(bindingRoot)
                return Binding(
                    bindingRoot, null, null,
                    includeBinding.persistentBarLayout, appBarBinding.appBarLayout,
                    appBarBinding.toolbar, appBarBinding.overlayToolbar,
                    appBarBinding.breadcrumbLayout, contentBinding.contentLayout,
                    contentBinding.progress, contentBinding.directoryProgressBar, contentBinding.layoutError, contentBinding.ivErrorIcon,
                    contentBinding.tvErrorTitle, contentBinding.errorText,
                    contentBinding.btnErrorAction, contentBinding.btnGrantShizukuPermission,
                    contentBinding.btnGrantSafPermission,
                    contentBinding.btnErrorHome, contentBinding.btnErrorBack,
                    contentBinding.emptyView,
                    contentBinding.swipeRefreshLayout, contentBinding.recyclerView,
                    bottomBarBinding.bottomBarLayout, bottomBarBinding.bottomToolbar,
                    bottomBarBinding.bottomCreateFileNameEdit, speedDialBinding.speedDialView
                )
            }
        }
    }

    private class MenuBinding private constructor(
        val menu: Menu,
        val searchItem: MenuItem,
        val viewSortItem: MenuItem,
        val viewListItem: MenuItem,
        val viewGridItem: MenuItem,
        val sortByNameItem: MenuItem,
        val sortByTypeItem: MenuItem,
        val sortBySizeItem: MenuItem,
        val sortByLastModifiedItem: MenuItem,
        val sortOrderAscendingItem: MenuItem,
        val sortDirectoriesFirstItem: MenuItem,
        val viewSortPathSpecificItem: MenuItem,
        val selectAllItem: MenuItem,
        val showHiddenFilesItem: MenuItem
    ) {
        companion object {
            fun inflate(menu: Menu, inflater: MenuInflater): MenuBinding {
                inflater.inflate(R.menu.file_list, menu)
                return MenuBinding(
                    menu, menu.findItem(R.id.action_search), menu.findItem(R.id.action_view_sort),
                    menu.findItem(R.id.action_view_list), menu.findItem(R.id.action_view_grid),
                    menu.findItem(R.id.action_sort_by_name),
                    menu.findItem(R.id.action_sort_by_type),
                    menu.findItem(R.id.action_sort_by_size),
                    menu.findItem(R.id.action_sort_by_last_modified),
                    menu.findItem(R.id.action_sort_order_ascending),
                    menu.findItem(R.id.action_sort_directories_first),
                    menu.findItem(R.id.action_view_sort_path_specific),
                    menu.findItem(R.id.action_select_all),
                    menu.findItem(R.id.action_show_hidden_files)
                )
            }
        }
    }
}

/**
 * Whether file operations in [path] are worth trying. Only local folders can be checked from the
 * phone: on a server (SFTP/VPS, SMB, FTP, WebDAV) the permissions belong to the remote user, so
 * the operation is attempted and the server's own error is shown if it refuses. Checking them as
 * local files ("/root" on the phone) used to block creating, pasting, renaming and deleting there.
 */
fun canWriteToPath(path: Path): Boolean {
    if (path.isArchivePath || path.fileSystem.isReadOnly) {
        return false
    }
    if (path.isDocumentPath) {
        return try {
            path.isWritable
        } catch (_: Exception) {
            true
        }
    }
    if (path !is LinuxPath) {
        return true
    }
    if (LibSuFileServiceLauncher.isSuAvailable() || ShizukuManager.ready()) {
        return true
    }
    return try {
        path.toFile().canWrite()
    } catch (_: Exception) {
        try {
            path.isWritable
        } catch (_: Exception) {
            false
        }
    }
}

/** A folder on another machine (SFTP/VPS, SMB, FTP, WebDAV), not on the phone. */
fun isServerPath(path: Path): Boolean =
    path !is LinuxPath && !path.isArchivePath && !path.isDocumentPath

/** sshj reports an SFTP "permission denied" status as an SFTPException with that text. */
private fun isServerPermissionError(throwable: Throwable): Boolean =
    generateSequence(throwable) { it.cause }.any {
        it.message?.contains("PERMISSION_DENIED", ignoreCase = true) == true ||
            it.message?.contains("Permission denied", ignoreCase = true) == true
    }
