/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.content.res.ColorStateList
import android.text.TextUtils
import android.util.TypedValue
import androidx.collection.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import java8.nio.file.Path
import kotlin.math.abs
import me.zhanghai.android.fastscroll.PopupTextProvider
import me.zhanghai.android.files.R
import me.zhanghai.android.files.coil.AppIconPackageName
import me.zhanghai.android.files.compat.foregroundCompat
import me.zhanghai.android.files.compat.getDrawableCompat
import me.zhanghai.android.files.databinding.FileItemGridBinding
import me.zhanghai.android.files.databinding.FileItemListBinding
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.formatMtDateWithOptions
import me.zhanghai.android.files.file.isApk
import me.zhanghai.android.files.file.isImage
import me.zhanghai.android.files.file.isVideo
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.PosixFileAttributes
import me.zhanghai.android.files.provider.common.isEncrypted
import me.zhanghai.android.files.provider.common.toModeString
import me.zhanghai.android.files.settings.PerformanceModeManager
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.settings.SettingsUiLogic
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.AnimatedListAdapter
import me.zhanghai.android.files.ui.CheckableForegroundLinearLayout
import me.zhanghai.android.files.ui.CheckableItemBackground
import me.zhanghai.android.files.util.isMaterial3Theme
import me.zhanghai.android.files.util.layoutInflater
import me.zhanghai.android.files.util.valueCompat
import java.time.Instant
import java.util.Locale

class FileListAdapter(
    private val listener: Listener
) : AnimatedListAdapter<FileItem, FileListAdapter.ViewHolder>(CALLBACK), PopupTextProvider {
    private var isSearching = false

    /** Folder the search started from: results show where they are, relative to it (as MT). */
    var searchRoot: java8.nio.file.Path? = null

    private lateinit var _viewType: FileViewType
    var viewType: FileViewType
        get() = _viewType
        set(value) {
            _viewType = value
            if (!isSearching) {
                super.replace(list, true)
            }
        }

    private lateinit var _sortOptions: FileSortOptions
    var sortOptions: FileSortOptions
        get() = _sortOptions
        set(value) {
            _sortOptions = value
            if (!isSearching) {
                val parentItem = list.firstOrNull { it.isParentDirectoryItem }
                val prepared = FileListEngine.prepareDisplayList(
                    rawFiles = list,
                    showHidden = true,
                    sortOptions = value,
                    isSearching = false,
                    parentItem = parentItem,
                    previousList = list,
                    computeDiff = true
                )
                applyPreparedList(
                    prepared = prepared,
                    isSearching = false,
                    isSharedStoragePath = currentPathIsSharedStorage
                )
            }
        }

    fun setSortOptionsWithoutResort(value: FileSortOptions) {
        _sortOptions = value
    }

    var pickOptions: PickOptions? = null
        set(value) {
            field = value
            notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE_CHANGED)
        }

    private val selectedFiles = fileItemSetOf()

    private val filePositionMap = HashMap<Path, Int>(64)

    private var currentPathIsSharedStorage: Boolean = false

    private val dateFormatCache = LruCache<Long, String>(
        PerformanceModeManager.currentBudget.fileListDateCacheSize
    )
    private val descriptionCache = LruCache<FileItem, String>(
        PerformanceModeManager.currentBudget.fileListDescriptionCacheSize
    )

    /** Folders pinned to the top: their description starts with a pin. */
    var pinnedPaths: Set<String> = emptySet()
        set(value) {
            if (field == value) return
            field = value
            // A pinned row is the same item for the list diff: its description must be redone.
            descriptionCache.evictAll()
            pinsChanged = true
        }
    private var pinsChanged = false

    fun clearDescriptions() {
        descriptionCache.evictAll()
    }

    fun trimCachesForUltraPerformance() {
        dateFormatCache.evictAll()
        descriptionCache.evictAll()
    }

    var timePreference: String = "1"
        set(value) {
            if (field != value) {
                field = value
                dateFormatCache.evictAll()
                descriptionCache.evictAll()
                if (itemCount > 0) {
                    refreshVisibleItems()
                }
            }
        }

    var dateTimeFormat: String = "0"
        set(value) {
            if (field != value) {
                field = value
                dateFormatCache.evictAll()
                descriptionCache.evictAll()
                if (itemCount > 0) {
                    refreshVisibleItems()
                }
            }
        }

    fun initDateTimeOptions(timePref: String, dateFormat: String) {
        timePreference = timePref
        dateTimeFormat = dateFormat
    }

    private var styleVersion: Int = 0
    /**
     * "Vibrate on touch", read once per list instead of once per row: bind runs for every row
     * that scrolls in, and a settings read there was paid on each one during a fling.
     */
    private var touchHaptics: Boolean = me.zhanghai.android.files.util.Haptics.touchEnabled()
    /**
     * The icon of each file of the list, found once: the extension lookup lowercased a substring
     * on every bind. Keyed by identity (a FileItem's hash walks its path and attributes).
     */
    private val iconResCache = java.util.IdentityHashMap<FileItem, Int>()
    private var iconResCacheStyle: Int = -1

    private fun iconResOf(file: FileItem): Int {
        val style = FileIconStyles.current
        if (style != iconResCacheStyle || iconResCache.size > ICON_RES_CACHE_MAX) {
            iconResCache.clear()
            iconResCacheStyle = style
        }
        iconResCache[file]?.let { return it }
        return FileIconHelper.getIconRes(file).also { iconResCache[file] = it }
    }
    private var cachedSecondaryTintList: ColorStateList? = null
    private var cachedDensity: Float = -1f
    private var cachedSizeForDims: Int = -1
    private var cachedRowHeightPx: Int = 0
    private var cachedIconContainerPx: Int = 0
    private var cachedIconPx: Int = 0
    private var cachedNamePx: Float = 0f
    private var cachedDescPx: Float = 0f
    private var cachedNameSp: Float = 13f
    private var cachedDescSp: Float = 11f
    private var cachedGridThumbPx: Int = 0
    private var cachedLargeIconPx: Int = 0
    private var cachedBadgePx: Int = 0

    private lateinit var _nameEllipsize: TextUtils.TruncateAt
    var nameEllipsize: TextUtils.TruncateAt
        get() = _nameEllipsize
        set(value) {
            if (!this::_nameEllipsize.isInitialized || _nameEllipsize != value) {
                _nameEllipsize = value
                styleVersion++
                if (itemCount > 0) {
                    notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE_CHANGED)
                }
            }
        }

    var maxLines: Int = 2
        set(value) {
            if (field != value) {
                field = value
                styleVersion++
                if (itemCount > 0) {
                    notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE_CHANGED)
                }
            }
        }

    var fileListSize: Int = 0
        set(value) {
            if (field != value) {
                field = value
                styleVersion++
                cachedSizeForDims = -1
                if (itemCount > 0) {
                    notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE_CHANGED)
                }
            }
        }

    var palette: OpenManagerPalette? = null
        set(value) {
            if (field != value) {
                field = value
                cachedSecondaryTintList = value?.let { ColorStateList.valueOf(it.textSecondary) }
                styleVersion++
                if (itemCount > 0) {
                    notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE_CHANGED)
                }
            }
        }

    var disablePermissionInFileList: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                descriptionCache.evictAll()
                if (itemCount > 0) {
                    notifyItemRangeChanged(0, itemCount, PAYLOAD_CONTENT_REFRESH)
                }
            }
        }

    var thumbnailLoadMode: Int = 0
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) {
                    notifyItemRangeChanged(0, itemCount, PAYLOAD_CONTENT_REFRESH)
                }
            }
        }

    private var _isFlinging: Boolean = false
    var isFlinging: Boolean
        get() = _isFlinging
        set(value) {
            updateFlingState(value)
        }

    fun updateFlingState(flinging: Boolean, firstVisible: Int = -1, lastVisible: Int = -1) {
        if (_isFlinging == flinging) return
        val stoppedFlinging = _isFlinging && !flinging
        _isFlinging = flinging
        if (stoppedFlinging && FileListEngine.shouldDeferThumbnailsDuringFling(
                thumbnailLoadMode, itemCount, visualPerformanceMode
            ) && thumbnailLoadMode != 2
        ) {
            val range = SettingsUiLogic.computeVisibleRefreshRange(firstVisible, lastVisible, itemCount)
            if (range != null) {
                notifyItemRangeChanged(
                    range.first, range.last - range.first + 1, PAYLOAD_CONTENT_REFRESH
                )
            } else {
                notifyItemRangeChanged(0, itemCount, PAYLOAD_CONTENT_REFRESH)
            }
        }
    }

    var visualPerformanceMode: Boolean = PerformanceModeManager.isEnabled
        set(value) {
            val budget = PerformanceModeManager.budgetFor(value)
            dateFormatCache.resize(budget.fileListDateCacheSize)
            descriptionCache.resize(budget.fileListDescriptionCacheSize)
            if (value) {
                trimCachesForUltraPerformance()
            }
            if (field != value) {
                field = value
                styleVersion++
                if (itemCount > 0) {
                    notifyItemRangeChanged(0, itemCount, PAYLOAD_CONTENT_REFRESH)
                }
            }
        }

    var highlightedPath: Path? = null

    fun refreshVisibleItems() {
        notifyItemRangeChanged(0, itemCount, PAYLOAD_CONTENT_REFRESH)
    }

    fun getPositionForPath(path: Path): Int = filePositionMap[path] ?: -1

    fun replaceSelectedFiles(files: FileItemSet) {
        val changedFiles = fileItemSetOf()
        val iterator = selectedFiles.iterator()
        while (iterator.hasNext()) {
            val file = iterator.next()
            if (file !in files) {
                iterator.remove()
                changedFiles.add(file)
            }
        }
        for (file in files) {
            if (file !in selectedFiles) {
                selectedFiles.add(file)
                changedFiles.add(file)
            }
        }
        for (file in changedFiles) {
            val position = filePositionMap[file.path]
            position?.let { notifyItemChanged(it, PAYLOAD_STATE_CHANGED) }
        }
    }

    private fun selectFile(file: FileItem) {
        if (file.isParentDirectoryItem || !isFileSelectable(file)) {
            return
        }
        val selected = file in selectedFiles
        val pickOptions = pickOptions
        if (!selected && pickOptions != null && !pickOptions.allowMultiple) {
            listener.clearSelectedFiles()
        }
        listener.selectFile(file, !selected)
    }

    fun selectAllFiles() {
        val files = fileItemSetOf()
        for (index in 0..<itemCount) {
            val file = getItem(index)
            if (!file.isParentDirectoryItem && isFileSelectable(file)) {
                files.add(file)
            }
        }
        listener.selectFiles(files, true)
    }

    fun invertSelection() {
        val filesToSelect = fileItemSetOf()
        val filesToDeselect = fileItemSetOf()
        for (index in 0..<itemCount) {
            val file = getItem(index)
            if (!file.isParentDirectoryItem && isFileSelectable(file)) {
                if (file in selectedFiles) {
                    filesToDeselect.add(file)
                } else {
                    filesToSelect.add(file)
                }
            }
        }
        if (filesToDeselect.isNotEmpty()) {
            listener.selectFiles(filesToDeselect, false)
        }
        if (filesToSelect.isNotEmpty()) {
            listener.selectFiles(filesToSelect, true)
        }
    }

    /**
     * Adds to the selection every file of the same type as one already selected (MT Manager's
     * "select same type"): the same extension, case ignored; a selected folder adds the folders.
     */
    fun selectSameType() {
        val types = selectedFiles.mapTo(HashSet()) { sameTypeKey(it.name, it.attributes.isDirectory) }
        if (types.isEmpty()) return
        val filesToSelect = fileItemSetOf()
        for (index in 0..<itemCount) {
            val file = getItem(index)
            if (!file.isParentDirectoryItem && isFileSelectable(file) && file !in selectedFiles &&
                sameTypeKey(file.name, file.attributes.isDirectory) in types) {
                filesToSelect.add(file)
            }
        }
        if (filesToSelect.isNotEmpty()) {
            listener.selectFiles(filesToSelect, true)
        }
    }

    fun getPositionForFile(file: FileItem): Int = filePositionMap[file.path] ?: -1

    fun getItemOrNull(position: Int): FileItem? =
        if (position in 0 until itemCount) getItem(position) else null

    fun getSelectableFilesInRange(fromPosition: Int, toPosition: Int): FileItemSet {
        val start = minOf(fromPosition, toPosition).coerceAtLeast(0)
        val end = maxOf(fromPosition, toPosition).coerceAtMost(itemCount - 1)
        val result = fileItemSetOf()
        for (i in start..end) {
            val file = getItem(i)
            if (!file.isParentDirectoryItem && isFileSelectable(file)) {
                result.add(file)
            }
        }
        return result
    }

    val selectableItemCount: Int
        get() {
            var count = 0
            for (i in 0 until itemCount) {
                val file = getItem(i)
                if (!file.isParentDirectoryItem && isFileSelectable(file)) {
                    count++
                }
            }
            return count
        }

    /**
     * Gallery view: photos and videos become large squares without the name bar, with a small
     * resolution label (4K, 2K, 1080p...) read in the background. Folders and other files keep
     * their name so they can still be told apart.
     */
    private fun applyGalleryLayout(holder: ViewHolder, file: FileItem, isParent: Boolean) {
        val frame = holder.thumbnailFrame ?: return
        val gallery = viewType == FileViewType.GALLERY
        val mediaTile = gallery && !isParent && (file.mimeType.isImage || file.mimeType.isVideo)
        // Videos are two squares wide and as tall as a photo, so rows stay even.
        frame.ratio = when {
            !gallery -> GRID_THUMBNAIL_RATIO
            !isParent && file.mimeType.isVideo -> 2f
            else -> 1f
        }
        holder.nameBar?.isVisible = !mediaTile
        val badge = holder.resolutionBadge ?: return
        badge.isVisible = false
        if (!mediaTile) return
        val path = file.path
        val modified = file.attributes.lastModifiedTime().toMillis()
        val known = MediaResolution.cached(path, modified)
        if (known != null) {
            badge.text = known
            badge.isVisible = known.isNotEmpty()
            return
        }
        MediaResolution.request(path, modified, file.mimeType.isVideo) { label ->
            if (label != null && holder.boundFile?.path == path) {
                badge.text = label
                badge.isVisible = true
            }
        }
    }

    /** Columns the item at [position] takes: videos are wide tiles in the gallery. */
    fun spanSizeAt(position: Int, spanCount: Int): Int {
        if (viewType != FileViewType.GALLERY || spanCount < 2 || position !in 0 until itemCount) return 1
        val file = getItem(position)
        return if (!file.isParentDirectoryItem && file.mimeType.isVideo) 2 else 1
    }

    /** Whether ([x], [y]) in [recyclerView] falls on the icon of [holder] (a bit wider). */
    fun isOnIcon(recyclerView: RecyclerView, holder: RecyclerView.ViewHolder, x: Float, y: Float): Boolean {
        val row = holder as? ViewHolder ?: return false
        if (row.isParentItem || row.boundFile == null) return false
        // Gallery tiles have no name bar: the picture itself is the handle.
        val icon = if (row.nameBar?.isVisible == false) row.thumbnailFrame ?: row.iconLayout else row.iconLayout
        if (!icon.isShown) return false
        val rect = android.graphics.Rect()
        icon.getDrawingRect(rect)
        recyclerView.offsetDescendantRectToMyCoords(icon, rect)
        val slack = (12 * recyclerView.resources.displayMetrics.density).toInt()
        rect.inset(-slack, 0)
        return rect.contains(x.toInt(), y.toInt())
    }

    /** A gallery tile: no name bar, the picture fills the cell. */
    fun isGalleryTile(holder: RecyclerView.ViewHolder): Boolean =
        (holder as? ViewHolder)?.nameBar?.isVisible == false

    /** Adds the item at [position] to the selection (swipe selection); false if not selectable. */
    fun selectAt(position: Int): Boolean {
        if (position !in 0 until itemCount) return false
        val file = getItem(position)
        if (file.isParentDirectoryItem || !isFileSelectable(file)) return false
        if (file !in selectedFiles) listener.selectFile(file, true)
        return true
    }

    fun isFileSelectable(file: FileItem): Boolean {
        if (file.isParentDirectoryItem) {
            return false
        }
        val pickOptions = pickOptions ?: return true
        return when (pickOptions.mode) {
            PickOptions.Mode.OPEN_FILE, PickOptions.Mode.CREATE_FILE ->
                !file.attributes.isDirectory &&
                    pickOptions.mimeTypes.any { it.match(file.mimeType) }
            PickOptions.Mode.OPEN_DIRECTORY -> file.attributes.isDirectory
        }
    }

    override fun clear() {
        super.clear()

        rebuildFilePositionMap()
    }

    @Deprecated("", ReplaceWith("replaceListAndSearching(list, searching)"))
    override fun replace(list: List<FileItem>, clear: Boolean) {
        throw UnsupportedOperationException()
    }

    fun replaceListAndIsSearching(list: List<FileItem>, isSearching: Boolean) {
        val parentItem = if (!isSearching) list.firstOrNull { it.isParentDirectoryItem } else null
        val prepared = FileListEngine.prepareDisplayList(
            rawFiles = list,
            showHidden = true,
            sortOptions = sortOptions,
            isSearching = isSearching,
            parentItem = parentItem,
            previousList = this.list,
            computeDiff = true
        )
        applyPreparedList(prepared, isSearching, isSharedStoragePath = false)
    }

    fun applyPreparedList(
        prepared: FileListEngine.PreparedFileList,
        isSearching: Boolean,
        isSharedStoragePath: Boolean
    ) {
        val clear = this.isSearching != isSearching
        if (this.isSearching != isSearching || this.currentPathIsSharedStorage != isSharedStoragePath) {
            descriptionCache.evictAll()
        }
        this.isSearching = isSearching
        this.currentPathIsSharedStorage = isSharedStoragePath
        touchHaptics = me.zhanghai.android.files.util.Haptics.touchEnabled()
        // The old list's items are gone: their icons with them.
        iconResCache.clear()
        filePositionMap.clear()
        filePositionMap.putAll(prepared.positionMap)
        super.replacePrecomputed(prepared.displayList, prepared.diffResult, clear)
        if (pinsChanged) {
            pinsChanged = false
            if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_CONTENT_REFRESH)
        }
    }

    private fun rebuildFilePositionMap() {
        filePositionMap.clear()
        for (index in 0..<itemCount) {
            val file = getItem(index)
            filePositionMap[file.path] = index
        }
    }

    override fun getItemViewType(position: Int): Int = viewType.ordinal

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val viewType = FileViewType.entries[viewType]
        val inflater = parent.context.layoutInflater
        val holder = when (viewType) {
            FileViewType.LIST -> ViewHolder(FileItemListBinding.inflate(inflater, parent, false))
            FileViewType.GRID, FileViewType.GALLERY -> {
                val binding = FileItemGridBinding.inflate(inflater, parent, false)
                ViewHolder(binding).also {
                    it.thumbnailFrame = binding.thumbnailFrame
                    it.nameBar = binding.nameBar
                    it.resolutionBadge = binding.resolutionBadge
                }
            }
        }
        return holder.apply {
            itemLayout.apply {
                val context = context
                val isMaterial3Theme = context.isMaterial3Theme
                if (viewType != FileViewType.LIST && isMaterial3Theme) {
                    foregroundCompat =
                        context.getDrawableCompat(R.drawable.file_item_grid_foreground_material3)
                }
                background = if (viewType != FileViewType.LIST && isMaterial3Theme) {
                    CheckableItemBackground.create(4f, 12f, context)
                } else {
                    CheckableItemBackground.create(0f, 0f, context)
                }
            }
            thumbnailOutlineView?.apply {
                val context = context
                if (context.isMaterial3Theme) {
                    background = context.getDrawableCompat(
                        R.drawable.file_item_grid_thumbnail_outline_material3
                    )
                }
            }
            // Both panels share one pool of recycled rows: a row made by the other panel's
            // adapter can be shown here. The listeners therefore act through the adapter the row
            // is bound to now, never the one that created it (that made ".." and taps act on the
            // opposite panel after rows were recycled, e.g. following a delete).
            itemLayout.setOnClickListener {
                val owner = bindingAdapter as? FileListAdapter ?: return@setOnClickListener
                if (isParentItem) {
                    owner.listener.navigateUpFromParentRow()
                } else {
                    val bound = boundFile ?: return@setOnClickListener
                    if (owner.selectedFiles.isEmpty()) {
                        owner.listener.openFile(bound)
                    } else {
                        owner.selectFile(bound)
                    }
                }
            }
            itemLayout.setOnLongClickListener {
                val owner = bindingAdapter as? FileListAdapter ?: return@setOnLongClickListener false
                if (isParentItem) {
                    false
                } else {
                    val bound = boundFile ?: return@setOnLongClickListener false
                    if (owner.pickOptions?.allowMultiple == true && owner.isFileSelectable(bound)) {
                        // Picking several files: a long press marks one, then taps add more.
                        owner.selectFile(bound)
                    } else {
                        owner.listener.showMtMenu(bound)
                    }
                    true
                }
            }
            // In single-panel mode tapping the icon toggles selection (horizontal row swipe switches
            // panels); in dual-panel mode tapping the icon acts like tapping the row.
            iconLayout.setOnClickListener {
                val owner = bindingAdapter as? FileListAdapter ?: return@setOnClickListener
                val bound = boundFile
                if (!isParentItem && bound != null && Settings.SINGLE_PANEL.valueCompat &&
                    owner.isFileSelectable(bound)
                ) {
                    owner.selectFile(bound)
                } else {
                    itemLayout.performClick()
                }
            }
            iconLayout.setOnLongClickListener {
                val owner = bindingAdapter as? FileListAdapter ?: return@setOnLongClickListener false
                if (isParentItem) return@setOnLongClickListener false
                itemLayout.performLongClick()
            }
            menuButton.setOnClickListener {
                val owner = bindingAdapter as? FileListAdapter ?: return@setOnClickListener
                val bound = boundFile ?: return@setOnClickListener
                owner.showItemPopupMenu(this, bound)
            }
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        throw UnsupportedOperationException()
    }

    /** Hidden files and folders (".name") are drawn faded, as MT Manager does (默默's request). */
    private fun applyHiddenLook(holder: ViewHolder, hidden: Boolean) {
        val alpha = if (hidden) HIDDEN_ALPHA else 1f
        if (holder.nameText.alpha != alpha) {
            holder.nameText.alpha = alpha
            holder.iconLayout.alpha = alpha
            holder.descriptionText?.alpha = alpha
            holder.sizeText?.alpha = alpha
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: List<Any>) {
        val file = getItem(position)
        val isParent = file.isParentDirectoryItem
        val isDirectory = file.attributes.isDirectory
        val isEnabled = isFileSelectable(file) || isDirectory
        // The system's own long-press buzz follows OM's "Vibrate on touch" too.
        val haptics = touchHaptics
        if (holder.itemLayout.isHapticFeedbackEnabled != haptics) {
            holder.itemLayout.isHapticFeedbackEnabled = haptics
            holder.iconLayout.isHapticFeedbackEnabled = haptics
        }
        if (holder.itemLayout.isEnabled != isEnabled) {
            holder.itemLayout.isEnabled = isEnabled
        }
        if (holder.menuButton.isVisible) {
            holder.menuButton.isVisible = false
        }
        val checked = file in selectedFiles
        if (holder.itemLayout.isChecked != checked) {
            holder.itemLayout.isChecked = checked
        }
        applySizeAndTheme(holder, isParent)
        applyGalleryLayout(holder, file, isParent)
        if (isParent) {
            holder.isParentItem = true
            holder.boundFile = null
            if (!holder.itemLayout.isEnabled) {
                holder.itemLayout.isEnabled = true
            }
            if (holder.itemLayout.isChecked) {
                holder.itemLayout.isChecked = false
            }
            holder.nameText.text = ".."
            applyHiddenLook(holder, false)
            holder.descriptionText?.isVisible = false
            holder.sizeText?.isVisible = false
            holder.iconImage.apply {
                isVisible = true
                val parentIcon = FileIconStyles.styled(R.drawable.file_parent_directory_icon)
                if (holder.boundIconRes != parentIcon) {
                    holder.boundIconRes = parentIcon
                    setImageResource(parentIcon)
                }
            }
            holder.directoryThumbnailImage?.isVisible = false
            holder.thumbnailOutlineView?.isVisible = false
            holder.thumbnailIconImage?.apply {
                if (holder.hasActiveThumbnailIcon) {
                    dispose()
                    holder.hasActiveThumbnailIcon = false
                    setImageDrawable(null)
                }
                isVisible = false
            }
            if (viewType == FileViewType.GALLERY) {
                // A clean square with the "up" folder, like the other tiles (no empty frame).
                holder.thumbnailIconImage?.apply {
                    setImageResource(FileIconStyles.styled(R.drawable.file_parent_directory_icon))
                    isVisible = true
                }
                holder.nameBar?.isVisible = false
            }
            holder.thumbnailImage.apply {
                if (holder.hasActiveThumbnail) {
                    dispose()
                    holder.hasActiveThumbnail = false
                    setImageDrawable(null)
                }
                isVisible = false
            }
            holder.appIconBadgeImage.apply {
                if (holder.hasActiveAppBadge) {
                    dispose()
                    holder.hasActiveAppBadge = false
                    setImageDrawable(null)
                }
                isVisible = false
            }
            if (holder.boundBadgeRes != 0) {
                holder.boundBadgeRes = 0
                holder.badgeImage.setImageDrawable(null)
            }
            holder.badgeImage.isVisible = false
            return
        }
        holder.isParentItem = false
        holder.boundFile = file
        if (payloads.isNotEmpty() && payloads.none { it === PAYLOAD_CONTENT_REFRESH }) {
            return
        }
        if (payloads.isEmpty()) {
            bindViewHolderAnimation(holder)
        }
        val attributes = file.attributes
        val isSymlink = file.attributesNoFollowLinks.isSymbolicLink
        if (isSymlink) {
            holder.nameText.text = "${file.name} ->"
        } else {
            holder.nameText.text = file.name
        }
        applyHiddenLook(holder, file.isHidden)

        val appDirectoryPackageName = file.appDirectoryPackageName
        val appLabel = if (isDirectory && appDirectoryPackageName != null && !visualPerformanceMode) {
            val cached = AppMetadataCache.getCachedAppLabel(appDirectoryPackageName)
            if (cached == null && !AppMetadataCache.hasLabelEntry(appDirectoryPackageName)) {
                AppMetadataCache.prefetchAppLabelAsync(holder.itemView.context, appDirectoryPackageName) {
                    descriptionCache.remove(file)
                    filePositionMap[file.path]?.let { pos ->
                        if (pos in 0 until itemCount) {
                            notifyItemChanged(pos, PAYLOAD_CONTENT_REFRESH)
                        }
                    }
                }
            }
            cached
        } else {
            null
        }

        val path = file.path
        holder.descriptionText?.let { descView ->
            if (!descView.isVisible) {
                descView.isVisible = true
            }
            val cachedDesc = descriptionCache[file]
            if (cachedDesc != null && (appDirectoryPackageName == null || appLabel != null)) {
                descView.text = cachedDesc
            } else {
                val timeMillis = attributes.lastModifiedTime().toMillis()
                val timeBucket = if (timePreference == "0") timeMillis / 1000L else timeMillis / 60_000L
                val lastModificationTime = dateFormatCache[timeBucket]
                    ?: Instant.ofEpochMilli(timeMillis)
                        .formatMtDateWithOptions(timePreference, dateTimeFormat)
                        .also { dateFormatCache.put(timeBucket, it) }
                val isSharedStorage = if (isSearching) {
                    val pathStr = path.toString()
                    pathStr.startsWith("/storage/") || pathStr.startsWith("/sdcard")
                } else {
                    currentPathIsSharedStorage
                }
                // Inside an archive the mode bits are only what the archive recorded: no use for
                // browsing (user report), so they are left out there too.
                val permStr = if (!disablePermissionInFileList && !isSharedStorage && !path.isArchivePath) {
                    (attributes as? PosixFileAttributes)?.mode()?.toModeString()
                } else {
                    null
                }
                val root = searchRoot
                val parent = path.parent
                val baseDesc = if (isSearching && root != null && parent != null) {
                    // "./Pictures/WeiXin/": where the result is, which a list of names alone hides.
                    val relative = try {
                        root.relativize(parent).toString()
                    } catch (e: Exception) {
                        parent.toString()
                    }
                    if (relative.isEmpty()) "./" else "./$relative/"
                } else if (isDirectory) {
                    if (appLabel != null) "$lastModificationTime  $appLabel" else lastModificationTime
                } else if (holder.sizeText != null) {
                    // The size has its own view on the right, so it is never the part cut off.
                    lastModificationTime
                } else {
                    val sizeStr = FileListEngine.formatCompactFileSize(attributes.size())
                    "$lastModificationTime  $sizeStr"
                }
                val withPerm = if (permStr != null) "$baseDesc  $permStr" else baseDesc
                val formattedDesc = if (isDirectory && pinnedPaths.isNotEmpty() && path.toString() in pinnedPaths) {
                    "📌 $withPerm"
                } else {
                    withPerm
                }
                if (appDirectoryPackageName == null || AppMetadataCache.hasLabelEntry(appDirectoryPackageName)) {
                    descriptionCache.put(file, formattedDesc)
                }
                descView.text = formattedDesc
            }
        }

        holder.sizeText?.let { sizeView ->
            if (isDirectory) {
                sizeView.isVisible = false
            } else {
                sizeView.isVisible = true
                sizeView.text = FileListEngine.formatCompactFileSize(attributes.size())
            }
        }

        val iconRes = iconResOf(file)
        holder.iconImage.apply {
            isVisible = true
            if (holder.boundIconRes != iconRes) {
                holder.boundIconRes = iconRes
                setImageResource(iconRes)
            }
        }
        holder.directoryThumbnailImage?.let { folder ->
            folder.isVisible = isDirectory
            // The grid's big folder in the chosen icon style.
            val folderRes = FileIconStyles.styled(R.drawable.file_directory_thumbnail)
            if (isDirectory && holder.boundDirectoryThumbnailRes != folderRes) {
                holder.boundDirectoryThumbnailRes = folderRes
                folder.setImageResource(folderRes)
            }
        }
        holder.thumbnailOutlineView?.isVisible = !isDirectory
        val canDecodeBitmaps = FileListEngine.canDecodeThumbnails(
            thumbnailLoadMode, visualPerformanceMode, isFlinging, itemCount
        )
        // Ultra RAM: 16-bit thumbnails when there is no transparency (half the memory).
        val lightBitmaps = visualPerformanceMode
        // An APK's app icon is what tells one APK from another (MT and MP always show it): it is
        // drawn even in "vector icons only" (Ultra RAM), just not while flinging. Photos, videos
        // and PDFs keep following the mode (a Valknut_77 report: every APK looked the same).
        val canDecodeApkIcon = canDecodeBitmaps ||
            FileListEngine.canDecodeApkIcons(thumbnailLoadMode, isFlinging)
        val supportsThumbnail = file.supportsThumbnail &&
            (canDecodeBitmaps || (file.mimeType.isApk && canDecodeApkIcon))
        if (me.zhanghai.android.files.BuildConfig.DEBUG && (file.mimeType.isImage || file.mimeType.isVideo)) {
            android.util.Log.d(
                "OMThumb", "bind ${file.name} mode=$thumbnailLoadMode ultra=$visualPerformanceMode " +
                    "flinging=$isFlinging canDecode=$canDecodeBitmaps supports=${file.supportsThumbnail}"
            )
        }
        val shouldLoadThumbnailIcon = supportsThumbnail && holder.thumbnailIconImage != null &&
            file.mimeType.isApk
        val allowCrossfade = !visualPerformanceMode
        ensureDimensionsCached(holder.itemView.resources.displayMetrics)
        val iconTargetPx = if (holder.descriptionText != null) cachedIconPx else cachedLargeIconPx
        val thumbTargetPx = if (holder.descriptionText != null) cachedIconPx else cachedGridThumbPx

        holder.thumbnailIconImage?.apply {
            if (holder.hasActiveThumbnailIcon) {
                dispose()
                holder.hasActiveThumbnailIcon = false
                // The loaded app icon (or the loader's empty placeholder) replaced the type icon.
                holder.boundThumbnailIconRes = 0
            }
            isVisible = !isDirectory
            if (holder.boundThumbnailIconRes != iconRes) {
                holder.boundThumbnailIconRes = iconRes
                setImageResource(iconRes)
            }
            if (shouldLoadThumbnailIcon) {
                holder.hasActiveThumbnailIcon = true
                load(path to attributes) {
                    size(iconTargetPx, iconTargetPx)
                    crossfade(allowCrossfade)
                    allowRgb565(lightBitmaps)
                }
            }
        }
        holder.thumbnailImage.apply {
            if (holder.hasActiveThumbnail) {
                dispose()
                holder.hasActiveThumbnail = false
                setImageDrawable(null)
            }
            // App folders keep the folder icon and get the app as a badge (like MiXplorer), so they
            // never look like an APK.
            // A file whose picture could not be made is not tried again: each try showed the
            // empty frame for a moment before the icon, so the list flickered while scrolling (a321).
            // The key is built only for files that may get a picture: a string per row was
            // allocated on every bind, folders and text files included.
            val thumbnailKey = if (supportsThumbnail && !shouldLoadThumbnailIcon) {
                "$path|${attributes.lastModifiedTime().toMillis()}|${attributes.size()}"
            } else {
                null
            }
            val shouldLoadThumbnail = thumbnailKey != null && !failedThumbnails.containsKey(thumbnailKey)
            isVisible = shouldLoadThumbnail
            // An app icon (APK) has transparent edges: the dark frame behind photos showed around
            // it as a black (or, on dark rows, a visible) border. Icons are drawn as they are, like MT.
            val framed = !file.mimeType.isApk
            if (holder.thumbnailFramed != framed) {
                if (holder.thumbnailFrameDrawable == null) holder.thumbnailFrameDrawable = background
                background = if (framed) holder.thumbnailFrameDrawable else null
                holder.thumbnailFramed = framed
            }
            if (shouldLoadThumbnail) {
                holder.hasActiveThumbnail = true
                load(path to attributes) {
                    size(thumbTargetPx, thumbTargetPx)
                    crossfade(allowCrossfade)
                    allowRgb565(lightBitmaps)
                    listener(
                        // No picture (an audio file without a cover, a damaged image): the type's
                        // icon shows instead of an empty dark frame.
                        onError = { _, _ ->
                            isVisible = false
                            failedThumbnails[thumbnailKey!!] = true
                            // The video icon shows instead: no play mark on it.
                            if (holder.boundBadgeRes == R.drawable.video_badge_icon_18dp) {
                                holder.boundBadgeRes = 0
                                holder.badgeImage.setImageDrawable(null)
                                holder.badgeImage.isVisible = false
                            }
                        },
                        onSuccess = { _, _ ->
                            val targetIcon = holder.thumbnailIconImage ?: holder.iconImage
                            targetIcon.isVisible = false
                        }
                    )
                }
            }
        }
        holder.appIconBadgeImage.apply {
            if (holder.hasActiveAppBadge) {
                dispose()
                holder.hasActiveAppBadge = false
                setImageDrawable(null)
            }
            // An installed app's folder: the folder icon stays, the app is the badge.
            val hasAppIconBadge = canDecodeBitmaps && isDirectory && appLabel != null &&
                appDirectoryPackageName != null
            isVisible = hasAppIconBadge
            if (hasAppIconBadge) {
                holder.hasActiveAppBadge = true
                load(AppIconPackageName(appDirectoryPackageName!!)) {
                    size(cachedBadgePx, cachedBadgePx)
                    crossfade(allowCrossfade)
                }
            }
        }
        holder.badgeImage.apply {
            val badgeIconRes = if (file.attributesNoFollowLinks.isSymbolicLink) {
                if (file.isSymbolicLinkBroken) {
                    R.drawable.error_badge_icon_18dp
                } else {
                    R.drawable.symbolic_link_badge_icon_18dp
                }
            } else if (file.attributesNoFollowLinks.isEncrypted()) {
                R.drawable.encrypted_badge_icon_18dp
            } else if (file.mimeType.isVideo && holder.thumbnailImage.isVisible) {
                // A video's thumbnail looked like a photo (Valknut): a play mark, as MT does.
                R.drawable.video_badge_icon_18dp
            } else {
                0
            }
            val hasBadge = badgeIconRes != 0
            isVisible = hasBadge
            if (holder.boundBadgeRes != badgeIconRes) {
                holder.boundBadgeRes = badgeIconRes
                if (hasBadge) {
                    setImageResource(badgeIconRes)
                } else {
                    setImageDrawable(null)
                }
            }
        }
    }

    private fun showItemPopupMenu(holder: ViewHolder, file: FileItem) {
        val popup = holder.popupMenu ?: PopupMenu(holder.itemLayout.context, holder.itemLayout).apply {
            inflate(R.menu.file_item)
            holder.popupMenu = this
        }
        val menu = popup.menu
        val path = file.path
        val isDirectory = file.attributes.isDirectory
        val hasPickOptions = pickOptions != null
        val isArchivePath = path.isArchivePath
        // Entries of a ZIP, APK, JAR or AAR can be cut, deleted and renamed (the archive is rewritten).
        val isReadOnly = path.fileSystem.isReadOnly &&
            !(isArchivePath && me.zhanghai.android.files.provider.archive.ArchiveWriteBack.isSupported(path))
        menu.findItem(R.id.action_cut).isVisible = !hasPickOptions && !isReadOnly
        menu.findItem(R.id.action_copy).apply {
            isVisible = !hasPickOptions
            setTitle(if (isArchivePath) R.string.file_item_action_extract else R.string.copy)
        }
        menu.findItem(R.id.action_delete).isVisible = !isReadOnly
        menu.findItem(R.id.action_rename).isVisible = !isReadOnly
        menu.findItem(R.id.action_extract).isVisible = file.isExtractable
        menu.findItem(R.id.action_archive).isVisible = !isArchivePath
        menu.findItem(R.id.action_add_bookmark).isVisible = isDirectory
        menu.findItem(R.id.action_copy_opposite)?.isVisible = !hasPickOptions
        menu.findItem(R.id.action_move_opposite)?.isVisible = !hasPickOptions && !isReadOnly
        menu.findItem(R.id.action_swap_file_names)?.isVisible = !isReadOnly && !isArchivePath
        menu.findItem(R.id.action_split_file)?.isVisible = !isDirectory && !isArchivePath
        menu.findItem(R.id.action_merge_files)?.isVisible = FileSplitMergeHelper.isSplitPart(file)
        menu.findItem(R.id.action_create_symlink)?.isVisible = !isArchivePath
        popup.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.action_open_with -> {
                    listener.openFileWith(file)
                    true
                }
                R.id.action_copy_opposite -> {
                    listener.copyFileToOppositePanel(file)
                    true
                }
                R.id.action_move_opposite -> {
                    listener.moveFileToOppositePanel(file)
                    true
                }
                R.id.action_cut -> {
                    listener.cutFile(file)
                    true
                }
                R.id.action_copy -> {
                    listener.copyFile(file)
                    true
                }
                R.id.action_delete -> {
                    listener.confirmDeleteFile(file)
                    true
                }
                R.id.action_rename -> {
                    listener.showRenameFileDialog(file)
                    true
                }
                R.id.action_extract -> {
                    listener.extractFile(file)
                    true
                }
                R.id.action_archive -> {
                    listener.showCreateArchiveDialog(file)
                    true
                }
                R.id.action_share -> {
                    listener.shareFile(file)
                    true
                }
                R.id.action_copy_path -> {
                    listener.copyPath(file)
                    true
                }
                R.id.action_add_bookmark -> {
                    listener.addBookmark(file)
                    true
                }
                R.id.action_create_shortcut -> {
                    listener.createShortcut(file)
                    true
                }
                R.id.action_swap_file_names -> {
                    listener.swapFileNames(file)
                    true
                }
                R.id.action_split_file -> {
                    listener.splitFile(file)
                    true
                }
                R.id.action_merge_files -> {
                    listener.mergeFiles(file)
                    true
                }
                R.id.action_create_symlink -> {
                    listener.createSymlink(file)
                    true
                }
                R.id.action_permissions -> {
                    listener.showPermissionsDialog(file)
                    true
                }
                R.id.action_properties -> {
                    listener.showPropertiesDialog(file)
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.boundFile = null
        holder.isParentItem = false
        if (holder.hasActiveThumbnail) {
            holder.thumbnailImage.dispose()
            holder.thumbnailImage.setImageDrawable(null)
            holder.hasActiveThumbnail = false
        }
        if (holder.hasActiveThumbnailIcon) {
            holder.thumbnailIconImage?.dispose()
            holder.thumbnailIconImage?.setImageDrawable(null)
            holder.hasActiveThumbnailIcon = false
            holder.boundThumbnailIconRes = 0
        }
        if (holder.hasActiveAppBadge) {
            holder.appIconBadgeImage.dispose()
            holder.appIconBadgeImage.setImageDrawable(null)
            holder.hasActiveAppBadge = false
        }
    }

    override fun getPopupText(view: View, position: Int): CharSequence {
        val file = getItem(position)
        if (file.isParentDirectoryItem) {
            return ".."
        }
        return when (sortOptions.by) {
            FileSortOptions.By.NAME -> file.name.take(1).uppercase(Locale.getDefault())
            FileSortOptions.By.TYPE -> file.extension.uppercase(Locale.getDefault())
            FileSortOptions.By.SIZE -> FileListEngine.formatCompactFileSize(file.attributes.size())
            FileSortOptions.By.LAST_MODIFIED ->
                file.attributes.lastModifiedTime().toInstant()
                    .formatMtDateWithOptions(timePreference, dateTimeFormat)
        }
    }

    private fun ensureDimensionsCached(dm: android.util.DisplayMetrics) {
        val density = dm.density
        if (cachedDensity == density && cachedSizeForDims == fileListSize) {
            return
        }
        cachedDensity = density
        cachedSizeForDims = fileListSize
        when (fileListSize) {
            1 -> {
                cachedRowHeightPx = (52 * density).toInt()
                cachedIconContainerPx = (42 * density).toInt()
                cachedIconPx = (38 * density).toInt()
                cachedNameSp = 14f
                cachedDescSp = 11.5f
            }
            2 -> {
                cachedRowHeightPx = (62 * density).toInt()
                cachedIconContainerPx = (48 * density).toInt()
                cachedIconPx = (44 * density).toInt()
                cachedNameSp = 15.5f
                cachedDescSp = 12.5f
            }
            else -> {
                cachedRowHeightPx = (44 * density).toInt()
                cachedIconContainerPx = (36 * density).toInt()
                cachedIconPx = (32 * density).toInt()
                cachedNameSp = 13f
                cachedDescSp = 11f
            }
        }
        cachedNamePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, cachedNameSp, dm)
        cachedDescPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, cachedDescSp, dm)
        cachedGridThumbPx = (180 * density).toInt().coerceAtLeast(96)
        cachedLargeIconPx = (48 * density).toInt().coerceAtLeast(48)
        cachedBadgePx = (20 * density).toInt().coerceAtLeast(24)
    }

    private fun applySizeAndTheme(holder: ViewHolder, isParentDir: Boolean) {
        if (holder.appliedStyleVersion == styleVersion && holder.appliedIsParentStyle == isParentDir) {
            return
        }
        val currentPalette = palette
        if (currentPalette != null) {
            holder.nameText.setTextColor(
                if (isParentDir) currentPalette.textSecondary else currentPalette.filePrimaryText
            )
            holder.descriptionText?.setTextColor(currentPalette.textSecondary)
            holder.sizeText?.setTextColor(currentPalette.textSecondary)
            ImageViewCompat.setImageTintList(
                holder.menuButton,
                cachedSecondaryTintList ?: ColorStateList.valueOf(currentPalette.textSecondary)
            )
        }
        holder.nameText.apply {
            val targetMaxLines = this@FileListAdapter.maxLines
            // The layout's singleLine="true" (needed for the marquee) kept every name on one line
            // whatever the setting said; it has to be switched off for 2 or 3 lines.
            if (holder.appliedMaxLines != targetMaxLines) {
                setSingleLine(targetMaxLines == 1)
                maxLines = targetMaxLines
                holder.appliedMaxLines = targetMaxLines
            }
            if (targetMaxLines == 1) {
                val targetEllipsize = if (
                    visualPerformanceMode && nameEllipsize == TextUtils.TruncateAt.MARQUEE
                ) {
                    TextUtils.TruncateAt.END
                } else {
                    nameEllipsize
                }
                if (ellipsize != targetEllipsize) {
                    ellipsize = targetEllipsize
                }
                val targetSelected =
                    !visualPerformanceMode && targetEllipsize == TextUtils.TruncateAt.MARQUEE
                if (isSelected != targetSelected) {
                    isSelected = targetSelected
                }
            } else {
                if (ellipsize != TextUtils.TruncateAt.END) {
                    ellipsize = TextUtils.TruncateAt.END
                }
                if (isSelected) {
                    isSelected = false
                }
            }
        }
        if (holder.descriptionText != null) {
            ensureDimensionsCached(holder.itemView.resources.displayMetrics)
            // Several name lines need a taller row: the size setting's height becomes the minimum.
            val multiLine = this.maxLines > 1
            updateViewSizeIfChanged(
                holder.itemLayout,
                height = if (multiLine) ViewGroup.LayoutParams.WRAP_CONTENT else cachedRowHeightPx
            )
            holder.itemLayout.minimumHeight = cachedRowHeightPx
            val verticalPadding = if (multiLine) (4 * holder.itemView.resources.displayMetrics.density).toInt() else 0
            if (holder.itemLayout.paddingTop != verticalPadding) {
                holder.itemLayout.setPadding(
                    holder.itemLayout.paddingLeft, verticalPadding,
                    holder.itemLayout.paddingRight, verticalPadding
                )
            }
            updateViewSizeIfChanged(
                holder.iconLayout,
                width = cachedIconContainerPx,
                height = cachedIconContainerPx
            )
            updateViewSizeIfChanged(holder.iconImage, width = cachedIconPx, height = cachedIconPx)
            updateViewSizeIfChanged(
                holder.thumbnailImage,
                width = cachedIconPx,
                height = cachedIconPx
            )
            if (abs(holder.nameText.textSize - cachedNamePx) > 0.5f) {
                holder.nameText.setTextSize(TypedValue.COMPLEX_UNIT_SP, cachedNameSp)
            }
            if (abs(holder.descriptionText.textSize - cachedDescPx) > 0.5f) {
                holder.descriptionText.setTextSize(TypedValue.COMPLEX_UNIT_SP, cachedDescSp)
            }
            holder.sizeText?.let {
                if (abs(it.textSize - cachedDescPx) > 0.5f) it.setTextSize(TypedValue.COMPLEX_UNIT_SP, cachedDescSp)
            }
        }
        holder.appliedStyleVersion = styleVersion
        holder.appliedIsParentStyle = isParentDir
    }

    private fun updateViewSizeIfChanged(view: View, width: Int? = null, height: Int? = null) {
        val lp = view.layoutParams ?: return
        var changed = false
        if (width != null && lp.width != width) {
            lp.width = width
            changed = true
        }
        if (height != null && lp.height != height) {
            lp.height = height
            changed = true
        }
        if (changed) {
            view.layoutParams = lp
        }
    }

    override val isAnimationEnabled: Boolean
        get() = Settings.FILE_LIST_ANIMATION.valueCompat && !visualPerformanceMode && itemCount <= 150

    companion object {
        private const val HIDDEN_ALPHA = 0.5f
        private const val ICON_RES_CACHE_MAX = 8192
        /** The type [selectSameType] compares: "/" for folders, else the lower-case extension. */
        fun sameTypeKey(name: String, isDirectory: Boolean): String {
            if (isDirectory) return "/"
            val dot = name.lastIndexOf('.')
            return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase()
        }

        /** Files whose thumbnail failed (path|modified|size), newest 4000; used on the main thread. */
        private val failedThumbnails = object : LinkedHashMap<String, Boolean>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 4000
        }

        /** Thumbnail shape of the normal grid (from file_item_grid.xml). */
        private const val GRID_THUMBNAIL_RATIO = 1.78f

        private val PAYLOAD_STATE_CHANGED = Any()
        private val PAYLOAD_CONTENT_REFRESH = Any()

        private val CALLBACK = object : DiffUtil.ItemCallback<FileItem>() {
            override fun areItemsTheSame(oldItem: FileItem, newItem: FileItem): Boolean =
                oldItem.path == newItem.path

            override fun areContentsTheSame(oldItem: FileItem, newItem: FileItem): Boolean =
                oldItem == newItem
        }
    }

    class ViewHolder private constructor(
        root: View,
        val itemLayout: CheckableForegroundLinearLayout,
        val iconLayout: View,
        val iconImage: ImageView,
        val directoryThumbnailImage: ImageView?,
        val thumbnailOutlineView: View?,
        val thumbnailIconImage: ImageView?,
        val thumbnailImage: ImageView,
        val appIconBadgeImage: ImageView,
        val badgeImage: ImageView,
        val nameText: TextView,
        val descriptionText: TextView?,
        val menuButton: ImageButton,
        val sizeText: TextView? = null
    ) : RecyclerView.ViewHolder(root) {
        constructor(binding: FileItemListBinding) : this(
            binding.root,
            binding.itemLayout,
            binding.iconLayout,
            binding.iconImage,
            null,
            null,
            null,
            binding.thumbnailImage,
            binding.appIconBadgeImage,
            binding.badgeImage,
            binding.nameText,
            binding.descriptionText,
            binding.menuButton,
            binding.sizeText
        )

        constructor(binding: FileItemGridBinding) : this(
            binding.root,
            binding.itemLayout,
            binding.iconLayout,
            binding.iconImage,
            binding.directoryThumbnailImage,
            binding.thumbnailOutlineView,
            binding.thumbnailIconImage,
            binding.thumbnailImage,
            binding.appIconBadgeImage,
            binding.badgeImage,
            binding.nameText,
            null,
            binding.menuButton
        )

        var popupMenu: PopupMenu? = null
        // Grid and gallery only.
        var thumbnailFrame: me.zhanghai.android.files.ui.AspectRatioFrameLayout? = null
        var nameBar: View? = null
        var resolutionBadge: TextView? = null
        var boundFile: FileItem? = null
        var isParentItem: Boolean = false
        var appliedStyleVersion: Int = -1
        var appliedIsParentStyle: Boolean = false
        var appliedMaxLines: Int = -1
        var boundIconRes: Int = 0
        var boundDirectoryThumbnailRes: Int = 0
        var boundThumbnailIconRes: Int = 0
        var boundBadgeRes: Int = 0
        var hasActiveThumbnail: Boolean = false
        /** The dark rounded frame behind photo thumbnails (list rows); app icons go without it. */
        var thumbnailFrameDrawable: android.graphics.drawable.Drawable? = null
        var thumbnailFramed: Boolean = true
        var hasActiveThumbnailIcon: Boolean = false
        var hasActiveAppBadge: Boolean = false
    }

    interface Listener {
        fun navigateUp()
        fun navigateUpFromParentRow() = navigateUp()
        fun clearSelectedFiles()
        fun selectFile(file: FileItem, selected: Boolean)
        fun selectFiles(files: FileItemSet, selected: Boolean)
        fun openFile(file: FileItem)
        fun openFileWith(file: FileItem)
        fun cutFile(file: FileItem)
        fun copyFile(file: FileItem)
        fun copyFileToOppositePanel(file: FileItem)
        fun moveFileToOppositePanel(file: FileItem)
        fun confirmDeleteFile(file: FileItem)
        fun showRenameFileDialog(file: FileItem)
        fun extractFile(file: FileItem)
        fun showCreateArchiveDialog(file: FileItem)
        fun shareFile(file: FileItem)
        fun copyPath(file: FileItem)
        fun addBookmark(file: FileItem)
        fun createShortcut(file: FileItem)
        fun swapFileNames(file: FileItem)
        fun splitFile(file: FileItem)
        fun mergeFiles(file: FileItem)
        fun createSymlink(file: FileItem)
        fun showPermissionsDialog(file: FileItem)
        fun showPropertiesDialog(file: FileItem)
        fun showMtMenu(file: FileItem)
    }
}
