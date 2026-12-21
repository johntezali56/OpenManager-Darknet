/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.Path
import java8.nio.file.ReadOnlyFileSystemException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.BuildConfig
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.filelist.DexCompareEngine.Change
import me.zhanghai.android.files.filelist.DexCompareEngine.ClassChange
import me.zhanghai.android.files.filejob.FileJobService
import me.zhanghai.android.files.filelist.FileCompareEngine.Hunk
import me.zhanghai.android.files.filelist.FileCompareEngine.Kind
import me.zhanghai.android.files.filelist.FileCompareEngine.Result
import me.zhanghai.android.files.filelist.FileCompareEngine.Row
import me.zhanghai.android.files.filelist.FileCompareEngine.TextDoc
import me.zhanghai.android.files.provider.common.isWritable
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.common.size
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.applyEdgeToEdgeInsets
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.util.extraPathList
import me.zhanghai.android.files.viewer.dex.DexEngine

/**
 * Compares two files: their differing lines (unified or side by side, wrapped or not), byte facts
 * for binaries, and for two DEX files or APKs the classes added, removed or changed, each with its
 * smali diff. The diff can be copied or exported to a file in any folder. For two UTF-8 text files
 * each change can be copied to the other side, edited or deleted, then saved or undone (GitHub #22).
 */
class FileCompareActivity : AppActivity() {

    private lateinit var palette: OpenManagerPalette
    private lateinit var toolbar: Toolbar
    private lateinit var tvSummary: TextView
    private lateinit var listHost: FrameLayout
    private lateinit var list: RecyclerView
    private lateinit var progress: ProgressBar
    private lateinit var btnPrev: Button
    private lateinit var btnNext: Button
    private lateinit var nav: LinearLayout
    private lateinit var overview: DiffOverviewView
    /** A removed line and the added line that replaced it (shown as one changed line, like MT). */
    private val partners = java.util.IdentityHashMap<Row, Row>()
    private lateinit var pathA: Path
    private lateinit var pathB: Path

    private val prefs by lazy { PreferenceManager.getDefaultSharedPreferences(this) }
    private var sideBySide: Boolean
        get() = prefs.getBoolean(PREF_SIDE_BY_SIDE, false)
        set(value) = prefs.edit().putBoolean(PREF_SIDE_BY_SIDE, value).apply()
    private var wrap: Boolean
        get() = prefs.getBoolean(PREF_WRAP, true)
        set(value) = prefs.edit().putBoolean(PREF_WRAP, value).apply()
    private var ignoreDebugInfo: Boolean
        get() = prefs.getBoolean(PREF_IGNORE_DEBUG, true)
        set(value) = prefs.edit().putBoolean(PREF_IGNORE_DEBUG, value).apply()

    /** The rows of the line diff on screen (whole files, or the class open in a DEX compare). */
    private var rows: List<Row> = emptyList()
    private var items: List<Item> = emptyList()
    private var changeStarts: List<Int> = emptyList()
    private var changeCursor = -1
    private var summaryText: CharSequence = ""

    private var dexMode = false
    private var dexA: Map<String, ClassDef>? = null
    private var dexB: Map<String, ClassDef>? = null
    private var dexResult: DexCompareEngine.Result? = null
    private var openClass: ClassChange? = null
    private var listPosition = 0
    private var job: Job? = null

    /** Both files as text, while their changes can be copied, edited or deleted (GitHub #22). */
    private var docA: TextDoc? = null
    private var docB: TextDoc? = null
    private var writableA = false
    private var writableB = false
    private var dirtyA = false
    private var dirtyB = false
    /** The changes of [rows], one per run of removed and added lines. */
    private var hunks: List<Hunk> = emptyList()
    private val undoStack = ArrayDeque<Undo>()
    private var diffJob: Job? = null
    private var saving = false

    /** One side as it was before an action; [wasDirty] whether it differed from the file then. */
    private class Undo(val left: Boolean, val doc: TextDoc, var wasDirty: Boolean)

    private class Loaded(
        val result: Result,
        val docA: TextDoc? = null,
        val docB: TextDoc? = null,
        val writableA: Boolean = false,
        val writableB: Boolean = false
    )

    private val charWidth by lazy {
        Paint().apply {
            typeface = Typeface.MONOSPACE
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SP, resources.displayMetrics)
        }.measureText("M")
    }

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/x-diff")
    ) { uri -> if (uri != null) export(uri) }

    private val backToList = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closeClass()
    }

    private val unsavedChanges = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = confirmLeave()
    }

    private sealed class Item {
        data class Line(val row: Row) : Item()
        data class Side(val left: Row?, val right: Row?) : Item()
        data class Gap(val count: Int) : Item()
        data class Clazz(val change: ClassChange) : Item()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = OpenManagerPalette.from(this)
        val paths = intent.extraPathList
        if (paths.size != 2) {
            finish()
            return
        }
        pathA = paths[0]
        pathB = paths[1]
        dexMode = DexCompareEngine.isDexCompareName(pathA.fileName.toString()) &&
            DexCompareEngine.isDexCompareName(pathB.fileName.toString())
        onBackPressedDispatcher.addCallback(this, backToList)
        onBackPressedDispatcher.addCallback(this, unsavedChanges)

        toolbar = Toolbar(this).apply {
            setBackgroundColor(palette.toolbarBg)
            setTitleTextColor(palette.textPrimary)
            setSubtitleTextColor(palette.textSecondary)
            title = getString(if (dexMode) R.string.om_compare_dex_title else R.string.om_compare_title)
            subtitle = "${pathA.fileName} ⇄ ${pathB.fileName}"
            setNavigationIcon(R.drawable.arrow_back_icon_white_24dp)
            navigationIcon?.setTint(palette.iconTint)
            setNavigationOnClickListener {
                when {
                    openClass != null -> closeClass()
                    dirtyA || dirtyB -> confirmLeave()
                    else -> finish()
                }
            }
            minimumHeight = dp(56)
        }
        buildMenu()
        tvSummary = TextView(this).apply {
            setTextColor(palette.textPrimary)
            setPadding(dp(16), dp(10), dp(16), dp(6))
            setTextIsSelectable(true)
        }
        btnPrev = Button(this).apply {
            setText(R.string.om_compare_previous)
            setOnClickListener { jump(-1) }
        }
        btnNext = Button(this).apply {
            setText(R.string.om_compare_next)
            setOnClickListener { jump(+1) }
        }
        nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), 0, dp(12), 0)
            addView(btnPrev, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnNext, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        progress = ProgressBar(this)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@FileCompareActivity)
            adapter = ItemAdapter()
        }
        listHost = FrameLayout(this)
        overview = DiffOverviewView(this).apply {
            contentDescription = getString(R.string.om_compare_overview)
            onSeek = { position -> (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(position, 0) }
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val lm = recyclerView.layoutManager as LinearLayoutManager
                val firstVisible = lm.findFirstVisibleItemPosition()
                if (firstVisible < 0) return
                // A jump (dragging the map, Next change) reports dy 0: the thumb must follow it too
                // (user report a307: the thumb stayed at the bottom with the finger at the top).
                overview.setWindow(
                    firstVisible, lm.findLastVisibleItemPosition() - firstVisible + 1,
                    show = dy != 0 || overview.isDragging
                )
            }
        })
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.screenBg)
            addView(toolbar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(tvSummary)
            addView(nav)
            addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            })
            addView(listHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
        toolbar.applyEdgeToEdgeInsets(applyTop = true, applyHorizontal = true)
        listHost.applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        nav.visibility = View.GONE
        placeList()

        if (dexMode) runDexCompare() else runFileCompare()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---- menu ----------------------------------------------------------------------------------

    private fun buildMenu() {
        val menu = toolbar.menu
        menu.clear()
        menu.add(Menu.NONE, MENU_UNDO, 0, R.string.om_compare_undo).apply {
            setIcon(R.drawable.ic_undo_24dp)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        menu.add(Menu.NONE, MENU_SAVE, 0, R.string.om_compare_save).apply {
            setIcon(R.drawable.save_icon_control_normal_24dp)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        menu.add(Menu.NONE, MENU_SIDE, 1, R.string.om_compare_side_by_side).apply {
            isCheckable = true
            isChecked = sideBySide
        }
        menu.add(Menu.NONE, MENU_WRAP, 2, R.string.om_compare_wrap).apply {
            isCheckable = true
            isChecked = wrap
        }
        if (dexMode) {
            menu.add(Menu.NONE, MENU_DEBUG, 3, R.string.om_compare_ignore_debug).apply {
                isCheckable = true
                isChecked = ignoreDebugInfo
            }
        }
        updateMenu()
        menu.add(Menu.NONE, MENU_COPY, 4, R.string.om_compare_copy_all)
        menu.add(Menu.NONE, MENU_EXPORT, 5, R.string.om_compare_export)
        toolbar.overflowIcon?.setTint(palette.iconTint)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_SIDE -> {
                    sideBySide = !sideBySide
                    item.isChecked = sideBySide
                    rebuildItems(keepPosition = true)
                }
                MENU_WRAP -> {
                    wrap = !wrap
                    item.isChecked = wrap
                    placeList()
                }
                MENU_DEBUG -> {
                    ignoreDebugInfo = !ignoreDebugInfo
                    item.isChecked = ignoreDebugInfo
                    openClass = null
                    backToList.isEnabled = false
                    runDexCompare()
                }
                MENU_UNDO -> undo()
                MENU_SAVE -> save()
                MENU_COPY -> copyAll()
                MENU_EXPORT -> exportLauncher.launch(exportName())
            }
            true
        }
    }

    /**
     * The DEX class list has no lines: Side by side and Wrap apply once a class is open, so they
     * only show then (user report a305: Side by side seemed to do nothing on the class list).
     */
    private fun updateMenu() {
        val lines = !(dexMode && openClass == null)
        toolbar.menu.findItem(MENU_SIDE)?.isVisible = lines
        toolbar.menu.findItem(MENU_WRAP)?.isVisible = lines
        updateEditMenu()
    }

    /** Undo and Save show while the files can be changed, dimmed when there is nothing to do. */
    private fun updateEditMenu() {
        val editable = isEditable()
        for ((id, enabled) in listOf(MENU_UNDO to undoStack.isNotEmpty(), MENU_SAVE to (dirtyA || dirtyB))) {
            val item = toolbar.menu.findItem(id) ?: continue
            item.isVisible = editable
            item.isEnabled = enabled && !saving
            item.icon?.mutate()?.apply {
                setTint(palette.iconTint)
                alpha = if (item.isEnabled) 255 else 90
            }
        }
    }

    // ---- comparing -----------------------------------------------------------------------------

    private fun runFileCompare() {
        job = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { compareFiles(pathA, pathB) } }
            if (!isUiAlive) return@launch
            progress.visibility = View.GONE
            result.onSuccess {
                docA = it.docA
                docB = it.docB
                writableA = it.writableA
                writableB = it.writableB
                updateEditMenu()
                showFileResult(it.result)
            }.onFailure { setSummary(getString(R.string.om_compare_error, it.message ?: it.toString())) }
        }
    }

    private fun compareFiles(a: Path, b: Path): Loaded {
        val sizeA = a.size()
        val sizeB = b.size()
        val asText = sizeA <= FileCompareEngine.MAX_TEXT_BYTES && sizeB <= FileCompareEngine.MAX_TEXT_BYTES
        if (asText) {
            val bytesA = a.newInputStream().use { it.readBytes() }
            val bytesB = b.newInputStream().use { it.readBytes() }
            if (!FileCompareEngine.looksBinary(bytesA) && !FileCompareEngine.looksBinary(bytesB)) {
                // The whole file, like MT Manager: the change map and the drag strip get around it.
                return Loaded(
                    FileCompareEngine.compareText(bytesA, bytesB, FileCompareEngine.WHOLE_FILE),
                    TextDoc.decode(bytesA), TextDoc.decode(bytesB), canWrite(a), canWrite(b)
                )
            }
        }
        return Loaded(FileCompareEngine.compareBinary({ a.newInputStream() }, { b.newInputStream() }))
    }

    /** Files inside archives and on read-only places can't be changed from here. */
    private fun canWrite(path: Path): Boolean = try {
        path.isWritable
    } catch (e: ReadOnlyFileSystemException) {
        false
    } catch (e: UnsupportedOperationException) {
        // The file system can't tell (WebDAV): try, a failed save says so.
        true
    } catch (e: Exception) {
        false
    }

    private fun showFileResult(result: Result, keepPosition: Boolean = false) {
        when (result) {
            is Result.Text -> {
                hunks = FileCompareEngine.hunks(result.rows)
                setSummary(textSummary(result) + editHint())
                showRows(result.rows, keepPosition)
            }
            is Result.TooDifferent -> {
                hunks = emptyList()
                setSummary(getString(R.string.om_compare_too_different, result.oldLines, result.newLines))
                // Changed into this by the actions: the list must not show the old lines.
                if (rows.isNotEmpty()) showRows(emptyList())
            }
            is Result.Binary -> setSummary(
                if (result.identical) {
                    getString(R.string.om_compare_identical) + "\n\nSHA-256 " + result.sha256A
                } else {
                    getString(
                        R.string.om_compare_binary_summary,
                        pathA.fileName.toString(), result.sizeA,
                        pathB.fileName.toString(), result.sizeB,
                        result.firstDifference?.let { "0x" + it.toString(16).uppercase() } ?: "-",
                        result.differingBytes,
                        result.sha256A, result.sha256B
                    )
                }
            )
        }
    }

    private fun textSummary(result: Result.Text): String = when {
        result.identical -> getString(R.string.om_compare_identical)
        result.onlyLineEndings -> getString(R.string.om_compare_only_line_endings)
        else -> getString(R.string.om_compare_text_summary, result.removed, result.added)
    }

    private fun runDexCompare() {
        job?.cancel()
        progress.visibility = View.VISIBLE
        rows = emptyList()
        items = emptyList()
        nav.visibility = View.GONE
        list.adapter?.notifyDataSetChanged()
        dexResult = null
        setSummary(getString(R.string.om_compare_dex_loading))
        val ignore = ignoreDebugInfo
        job = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val started = System.currentTimeMillis()
                    val a = dexA ?: DexCompareEngine.load(DexEngine.prepareLocalDexFile(this@FileCompareActivity, pathA)).also { dexA = it }
                    val b = dexB ?: DexCompareEngine.load(DexEngine.prepareLocalDexFile(this@FileCompareActivity, pathB)).also { dexB = it }
                    val scope = this
                    DexCompareEngine.compare(a, b, ignore, isCancelled = { !scope.isActive }) { done, total ->
                        runOnUiThread {
                            // Only while comparing: the last update can arrive after the result.
                            if (isUiAlive && openClass == null && dexResult == null) {
                                setSummary(getString(R.string.om_compare_dex_progress_format, done, total))
                            }
                        }
                    }.also {
                        if (BuildConfig.DEBUG) {
                            android.util.Log.d(
                                "OMDexCompare",
                                "classes ${it.classesA}->${it.classesB} added=${it.added} removed=${it.removed} " +
                                    "changed=${it.changed} ignoreDebug=$ignore ms=${System.currentTimeMillis() - started} " +
                                    it.changes.take(20).joinToString(" ") { c -> "${c.change}:${c.type}" }
                            )
                        }
                    }
                }
            }
            if (!isUiAlive) return@launch
            progress.visibility = View.GONE
            result.onSuccess {
                dexResult = it
                showClassList()
            }.onFailure {
                setSummary(getString(R.string.om_compare_error, it.message ?: it.toString()))
            }
        }
    }

    private fun dexSummary(r: DexCompareEngine.Result): String =
        if (r.changes.isEmpty()) {
            getString(R.string.om_compare_dex_identical_format, r.classesA)
        } else {
            getString(R.string.om_compare_dex_summary_format, r.added, r.removed, r.changed, r.classesA, r.classesB) +
                "\n" + getString(R.string.om_compare_dex_hint)
        }

    private fun showClassList() {
        val r = dexResult ?: return
        openClass = null
        backToList.isEnabled = false
        toolbar.subtitle = "${pathA.fileName} ⇄ ${pathB.fileName}"
        setSummary(dexSummary(r))
        rows = emptyList()
        changeStarts = emptyList()
        nav.visibility = View.GONE
        items = r.changes.map { Item.Clazz(it) }
        updateMenu()
        // The same change map as for lines: every class at its place in the list.
        val marks = IntArray(items.size) { index ->
            when (r.changes[index].change) {
                DexCompareEngine.Change.ADDED -> DiffOverviewView.ADDED
                DexCompareEngine.Change.REMOVED -> DiffOverviewView.REMOVED
                DexCompareEngine.Change.CHANGED -> DiffOverviewView.CHANGED
            }
        }
        overview.setMarks(marks)
        if (BuildConfig.DEBUG) {
            android.util.Log.d(
                "OMCompare", "classmap items=${marks.size} added=${marks.count { it == DiffOverviewView.ADDED }} " +
                    "removed=${marks.count { it == DiffOverviewView.REMOVED }} changed=${marks.count { it == DiffOverviewView.CHANGED }}"
            )
        }
        placeList()
        (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(listPosition, 0)
    }

    private fun openClassDiff(change: ClassChange) {
        listPosition = (list.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition().coerceAtLeast(0)
        openClass = change
        updateMenu()
        backToList.isEnabled = true
        toolbar.subtitle = DexCompareEngine.displayName(change.type)
        progress.visibility = View.VISIBLE
        val ignore = ignoreDebugInfo
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { DexCompareEngine.classDiff(dexA?.get(change.type), dexB?.get(change.type), ignore) }
            }
            if (!isUiAlive || openClass != change) return@launch
            progress.visibility = View.GONE
            result.onSuccess {
                when (it) {
                    is Result.Text -> {
                        setSummary(textSummary(it))
                        showRows(it.rows)
                    }
                    is Result.TooDifferent -> {
                        setSummary(getString(R.string.om_compare_too_different, it.oldLines, it.newLines))
                        showRows(emptyList())
                    }
                    is Result.Binary -> Unit
                }
            }.onFailure { setSummary(getString(R.string.om_compare_error, it.message ?: it.toString())) }
        }
    }

    private fun closeClass() {
        if (openClass == null) return
        showClassList()
    }

    // ---- items ---------------------------------------------------------------------------------

    private fun setSummary(text: CharSequence) {
        summaryText = text
        tvSummary.text = text
    }

    private fun showRows(newRows: List<Row>, keepPosition: Boolean = false) {
        rows = newRows
        changeCursor = -1
        rebuildItems(keepPosition)
    }

    /** Unified: one row per line. Side by side: removed lines paired with the added ones after them. */
    private fun rebuildItems(keepPosition: Boolean) {
        if (dexMode && openClass == null) return
        val position = (list.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()
        val out = ArrayList<Item>(rows.size)
        if (!sideBySide) {
            for (row in rows) out += if (row.kind == Kind.GAP) Item.Gap(row.oldNo) else Item.Line(row)
        } else {
            var i = 0
            while (i < rows.size) {
                val row = rows[i]
                when (row.kind) {
                    Kind.GAP -> { out += Item.Gap(row.oldNo); i++ }
                    Kind.SAME -> { out += Item.Side(row, row); i++ }
                    Kind.REMOVED, Kind.ADDED -> {
                        val removed = ArrayList<Row>()
                        val added = ArrayList<Row>()
                        while (i < rows.size && rows[i].kind == Kind.REMOVED) removed += rows[i++]
                        while (i < rows.size && rows[i].kind == Kind.ADDED) added += rows[i++]
                        for (k in 0 until maxOf(removed.size, added.size)) {
                            out += Item.Side(removed.getOrNull(k), added.getOrNull(k))
                        }
                    }
                }
            }
        }
        items = out
        partners.clear()
        var r = 0
        while (r < rows.size) {
            if (rows[r].kind != Kind.REMOVED) { r++; continue }
            val removed = ArrayList<Row>()
            while (r < rows.size && rows[r].kind == Kind.REMOVED) removed += rows[r++]
            var k = 0
            while (r < rows.size && rows[r].kind == Kind.ADDED) {
                val added = rows[r++]
                if (k < removed.size) { partners[removed[k]] = added; partners[added] = removed[k] }
                k++
            }
        }
        val marks = IntArray(out.size) { index -> markOf(out[index]) }
        overview.setMarks(marks)
        if (BuildConfig.DEBUG) {
            android.util.Log.d(
                "OMCompare", "map items=${out.size} changed=${marks.count { it == DiffOverviewView.CHANGED }} " +
                    "added=${marks.count { it == DiffOverviewView.ADDED }} removed=${marks.count { it == DiffOverviewView.REMOVED }} " +
                    "runs=${overview.markCount} sideBySide=$sideBySide"
            )
        }
        changeStarts = out.indices.filter { i -> isChange(out[i]) && (i == 0 || !isChange(out[i - 1])) }
        nav.visibility = if (changeStarts.size > 1) View.VISIBLE else View.GONE
        placeList()
        if (keepPosition && position > 0) {
            (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(position.coerceAtMost(out.size - 1), 0)
        }
    }

    private fun markOf(item: Item): Int = when (item) {
        is Item.Line -> when {
            item.row.kind == Kind.SAME || item.row.kind == Kind.GAP -> DiffOverviewView.NONE
            partners.containsKey(item.row) -> DiffOverviewView.CHANGED
            item.row.kind == Kind.ADDED -> DiffOverviewView.ADDED
            else -> DiffOverviewView.REMOVED
        }
        is Item.Side -> {
            val left = item.left?.takeIf { it.kind == Kind.REMOVED }
            val right = item.right?.takeIf { it.kind == Kind.ADDED }
            when {
                left != null && right != null -> DiffOverviewView.CHANGED
                left != null -> DiffOverviewView.REMOVED
                right != null -> DiffOverviewView.ADDED
                else -> DiffOverviewView.NONE
            }
        }
        else -> DiffOverviewView.NONE
    }

    private fun isChange(item: Item) = when (item) {
        is Item.Line -> item.row.kind == Kind.ADDED || item.row.kind == Kind.REMOVED
        is Item.Side -> item.left?.kind != Kind.SAME || item.right?.kind != Kind.SAME
        else -> false
    }

    /**
     * Wrapped: the list fills the width. Not wrapped: it is as wide as the longest line inside a
     * horizontal scroll (monospace, so the width is the character count).
     */
    private fun placeList() {
        (list.parent as? ViewGroup)?.removeView(list)
        listHost.removeAllViews()
        val textItems = items.any { it !is Item.Clazz }
        if (wrap || !textItems) {
            listHost.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else {
            val scroll = HorizontalScrollView(this).apply { isFillViewport = true }
            scroll.addView(list, FrameLayout.LayoutParams(contentWidth(), ViewGroup.LayoutParams.MATCH_PARENT))
            listHost.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        (overview.parent as? ViewGroup)?.removeView(overview)
        if (items.isNotEmpty()) {
            // Outside the horizontal scroll: always at the screen's right edge.
            listHost.addView(overview, FrameLayout.LayoutParams(dp(20), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))
        }
        list.adapter?.notifyDataSetChanged()
    }

    private fun maxLineChars(): Int = rows.maxOfOrNull { it.text.length } ?: 0

    private fun contentWidth(): Int {
        val chars = if (sideBySide) 2 * (maxLineChars() + SIDE_PREFIX) else maxLineChars() + UNIFIED_PREFIX
        return (chars * charWidth + dp(32)).toInt().coerceIn(resources.displayMetrics.widthPixels, MAX_WIDTH_PX)
    }

    private fun columnWidth(): Int = ((maxLineChars() + SIDE_PREFIX) * charWidth + dp(16)).toInt()
        .coerceIn(resources.displayMetrics.widthPixels / 2, MAX_WIDTH_PX / 2)

    private fun jump(direction: Int) {
        if (changeStarts.isEmpty()) return
        changeCursor = (changeCursor + direction).mod(changeStarts.size)
        (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(changeStarts[changeCursor], 0)
    }

    // ---- block actions (GitHub #22) ------------------------------------------------------------

    private fun isEditable(): Boolean = !dexMode && docA != null && docB != null

    private fun canEdit(left: Boolean): Boolean = isEditable() && if (left) writableA else writableB

    /** How to reach the actions, and which side can't be changed. */
    private fun editHint(): String {
        if (dexMode || hunks.isEmpty()) return ""
        if (!isEditable()) return "\n" + getString(R.string.om_compare_not_utf8)
        return buildString {
            append('\n').append(getString(R.string.om_compare_block_hint, pathA.fileName.toString(), pathB.fileName.toString()))
            if (!writableA) append('\n').append(getString(R.string.om_compare_side_read_only_format, pathA.fileName.toString()))
            if (!writableB) append('\n').append(getString(R.string.om_compare_side_read_only_format, pathB.fileName.toString()))
        }
    }

    /** The lines of [hunk] on one side, as shown (also when the file is not UTF-8). */
    private fun sideText(hunk: Hunk, left: Boolean): String = rows.filter { row ->
        if (left) row.kind == Kind.REMOVED && row.oldNo - 1 >= hunk.aStart && row.oldNo - 1 < hunk.aEnd
        else row.kind == Kind.ADDED && row.newNo - 1 >= hunk.bStart && row.newNo - 1 < hunk.bEnd
    }.joinToString("\n") { it.text }

    /** Tapping a changed line: copy its block to the other side, edit, delete or copy it (like MT). */
    private fun showBlockActions(row: Row) {
        // A tap while the diff is redone would act on the old line numbers.
        if (dexMode || saving || diffJob?.isActive == true) return
        val hunk = FileCompareEngine.hunkOf(hunks, row) ?: return
        val actions = ArrayList<Pair<String, () -> Unit>>()
        if (canEdit(left = false)) {
            actions += getString(R.string.om_compare_block_to_right) to {
                applyEdit(left = false) { a, b -> FileCompareEngine.copyBlock(a, b, hunk, toRight = true) }
            }
        }
        if (canEdit(left = true)) {
            actions += getString(R.string.om_compare_block_to_left) to {
                applyEdit(left = true) { a, b -> FileCompareEngine.copyBlock(b, a, hunk, toRight = false) }
            }
        }
        for (left in listOf(true, false)) {
            if (canEdit(left) && !hunk.isEmpty(left)) {
                actions += getString(if (left) R.string.om_compare_block_delete_left else R.string.om_compare_block_delete_right) to {
                    applyEdit(left) { a, b -> FileCompareEngine.deleteBlock(if (left) a else b, hunk, left) }
                }
            }
        }
        for (left in listOf(true, false)) {
            if (canEdit(left)) {
                actions += getString(if (left) R.string.om_compare_block_edit_left else R.string.om_compare_block_edit_right) to {
                    showEditDialog(hunk, left)
                }
            }
        }
        for (left in listOf(true, false)) {
            if (!hunk.isEmpty(left)) {
                actions += getString(if (left) R.string.om_compare_block_copy_left else R.string.om_compare_block_copy_right) to {
                    val text = sideText(hunk, left)
                    if (text.length > MAX_CLIP_CHARS) {
                        Toast.makeText(this, R.string.om_compare_copy_too_large, Toast.LENGTH_LONG).show()
                    } else {
                        copy(text, getString(R.string.om_compare_copied))
                    }
                }
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.om_compare_block_title_format, hunks.indexOf(hunk) + 1, hunks.size))
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showEditDialog(hunk: Hunk, left: Boolean) {
        val doc = (if (left) docA else docB) ?: return
        val input = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SP + 2)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            maxLines = 14
            setTextColor(palette.textPrimary)
            setText(FileCompareEngine.blockText(doc, hunk, left))
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val name = (if (left) pathA else pathB).fileName.toString()
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.om_compare_edit_title_format, name))
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val text = input.text.toString()
                applyEdit(left) { a, b -> FileCompareEngine.editBlock(if (left) a else b, hunk, left, text) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Changes one side ([left] or the right one) to what [change] makes of the two files. */
    private fun applyEdit(left: Boolean, change: (TextDoc, TextDoc) -> TextDoc) {
        val a = docA ?: return
        val b = docB ?: return
        if (saving || diffJob?.isActive == true) return
        val next = runCatching { change(a, b) }.getOrElse {
            Toast.makeText(this, getString(R.string.om_compare_error, it.message ?: it.toString()), Toast.LENGTH_LONG).show()
            return
        }
        undoStack.addLast(Undo(left, if (left) a else b, if (left) dirtyA else dirtyB))
        // Each step holds a copy of a side's line list: a bound keeps big files in memory bounds.
        while (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        if (left) {
            docA = next
            dirtyA = true
        } else {
            docB = next
            dirtyB = true
        }
        onDocsChanged()
    }

    private fun undo() {
        if (saving || diffJob?.isActive == true) return
        val step = undoStack.removeLastOrNull() ?: return
        if (step.left) {
            docA = step.doc
            dirtyA = step.wasDirty
        } else {
            docB = step.doc
            dirtyB = step.wasDirty
        }
        onDocsChanged()
    }

    private fun onDocsChanged() {
        unsavedChanges.isEnabled = dirtyA || dirtyB
        updateSubtitle()
        updateEditMenu()
        val a = docA ?: return
        val b = docB ?: return
        diffJob?.cancel()
        diffJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                FileCompareEngine.compareText(a.bytes(), b.bytes(), FileCompareEngine.WHOLE_FILE)
            }
            if (!isUiAlive) return@launch
            showFileResult(result, keepPosition = true)
        }
    }

    /** An unsaved side shows a star after its name, like the editor's tabs. */
    private fun updateSubtitle() {
        if (openClass != null) return
        toolbar.subtitle = "${pathA.fileName}${if (dirtyA) "*" else ""} ⇄ ${pathB.fileName}${if (dirtyB) "*" else ""}"
    }

    /** Writes the changed sides back to their files, then runs [after] if all were written. */
    private fun save(after: (() -> Unit)? = null) {
        if (saving) return
        val sides = listOf(true, false).filter { if (it) dirtyA else dirtyB }
        if (sides.isEmpty()) {
            after?.invoke()
            return
        }
        saving = true
        updateEditMenu()
        var pending = sides.size
        val saved = ArrayList<String>()
        val failed = ArrayList<String>()
        for (left in sides) {
            val doc = (if (left) docA else docB) ?: continue
            val path = if (left) pathA else pathB
            FileJobService.write(path, doc.bytes(), this) { successful ->
                val name = path.fileName.toString()
                if (successful) {
                    saved += name
                    // Still the text that was written: the side matches its file now.
                    if (doc === (if (left) docA else docB)) {
                        if (left) dirtyA = false else dirtyB = false
                    }
                    // Undoing past the save changes the file again.
                    undoStack.forEach { if (it.left == left) it.wasDirty = true }
                } else {
                    failed += name
                }
                if (--pending > 0) return@write
                saving = false
                if (!isUiAlive) return@write
                unsavedChanges.isEnabled = dirtyA || dirtyB
                updateSubtitle()
                updateEditMenu()
                if (failed.isEmpty()) {
                    Toast.makeText(this, getString(R.string.om_compare_saved_format, saved.joinToString(", ")), Toast.LENGTH_SHORT).show()
                    after?.invoke()
                } else {
                    Toast.makeText(this, getString(R.string.om_compare_save_failed_format, failed.joinToString(", ")), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun confirmLeave() {
        if (!(dirtyA || dirtyB)) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_compare_unsaved_title)
            .setMessage(R.string.om_compare_unsaved_message)
            .setPositiveButton(R.string.om_compare_save) { _, _ -> save { finish() } }
            .setNegativeButton(R.string.om_compare_discard) { _, _ -> finish() }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    // ---- copy and export -----------------------------------------------------------------------

    private fun unified(rows: List<Row>, nameA: String, nameB: String): String = buildString {
        append("--- ").append(nameA).append('\n')
        append("+++ ").append(nameB).append('\n')
        for (row in rows) {
            when (row.kind) {
                Kind.GAP -> append("@@ ").append(getString(R.string.om_compare_gap, row.oldNo)).append(" @@")
                Kind.SAME -> append(' ').append(row.text)
                Kind.REMOVED -> append('-').append(row.text)
                Kind.ADDED -> append('+').append(row.text)
            }
            append('\n')
        }
    }

    private fun classListText(r: DexCompareEngine.Result): String = buildString {
        append(pathA.fileName).append(" ⇄ ").append(pathB.fileName).append('\n')
        append(dexSummary(r).lineSequence().first()).append('\n')
        for (c in r.changes) {
            append(
                when (c.change) {
                    Change.ADDED -> "+ "
                    Change.REMOVED -> "- "
                    Change.CHANGED -> "~ "
                }
            ).append(DexCompareEngine.displayName(c.type)).append('\n')
        }
    }

    /** What "Copy all" and the export hold for the screen shown. */
    private fun screenText(): String {
        val r = dexResult
        val cls = openClass
        return when {
            dexMode && cls != null -> unified(rows, "a/" + cls.type, "b/" + cls.type)
            dexMode && r != null -> classListText(r)
            rows.isNotEmpty() -> unified(rows, pathA.fileName.toString(), pathB.fileName.toString())
            else -> summaryText.toString()
        }
    }

    private fun copyAll() {
        val text = screenText()
        if (text.length > MAX_CLIP_CHARS) {
            Toast.makeText(this, R.string.om_compare_copy_too_large, Toast.LENGTH_LONG).show()
            return
        }
        copy(text, getString(R.string.om_compare_copied))
    }

    private fun copy(text: String, toast: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("diff", text))
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show()
    }

    private fun exportName(): String {
        val a = pathA.fileName.toString().substringBeforeLast('.')
        val b = pathB.fileName.toString().substringBeforeLast('.')
        val cls = openClass?.type?.let { "_" + DexCompareEngine.displayName(it).substringAfterLast('.') } ?: ""
        return "${a}_vs_$b$cls.diff"
    }

    /** The whole DEX compare (list and every changed class) or the diff on screen, to [uri]. */
    private fun export(uri: Uri) {
        val r = dexResult
        val wholeDex = dexMode && openClass == null && r != null
        val ignore = ignoreDebugInfo
        val onScreen = if (wholeDex) "" else screenText()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { out ->
                        if (!wholeDex) {
                            out.write(onScreen)
                        } else {
                            out.write(classListText(r!!))
                            for (c in r.changes) {
                                out.write("\n")
                                val diff = DexCompareEngine.classDiff(dexA?.get(c.type), dexB?.get(c.type), ignore)
                                when (diff) {
                                    is Result.Text -> out.write(unified(diff.rows, "a/" + c.type, "b/" + c.type))
                                    is Result.TooDifferent -> out.write(
                                        "--- a/${c.type}\n+++ b/${c.type}\n" +
                                            getString(R.string.om_compare_too_different, diff.oldLines, diff.newLines) + "\n"
                                    )
                                    is Result.Binary -> Unit
                                }
                            }
                        }
                    }
                }
            }
            if (!isUiAlive) return@launch
            result.onSuccess {
                Toast.makeText(
                    this@FileCompareActivity,
                    getString(R.string.om_compare_exported_format, uri.lastPathSegment ?: uri.toString()),
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure {
                Toast.makeText(
                    this@FileCompareActivity,
                    getString(R.string.om_compare_error, it.message ?: it.toString()),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    // ---- adapter -------------------------------------------------------------------------------

    private fun lineView(parent: ViewGroup): TextView = TextView(parent.context).apply {
        typeface = Typeface.MONOSPACE
        textSize = TEXT_SP
        val pad = dp(4)
        setPadding(pad * 2, pad / 2, pad * 2, pad / 2)
        setTextColor(palette.textPrimary)
    }

    private fun no(n: Int) = if (n > 0) n.toString().padStart(5) else "     "

    private fun colorOf(kind: Kind?): Int = when (kind) {
        Kind.REMOVED -> 0x40E53935
        Kind.ADDED -> 0x4000C853
        null -> 0x14888888
        else -> 0
    }

    /** A changed line (removed and replaced) is amber, like MT; only-removed red, only-added green. */
    private fun colorOf(row: Row): Int = if (partners.containsKey(row)) CHANGED_LINE else colorOf(row.kind)

    /** [display] ends with the row's text; inside a changed line, the characters that differ are marked. */
    private fun styled(display: String, row: Row): CharSequence {
        val partner = partners[row] ?: return display
        val span = if (row.kind == Kind.REMOVED) {
            FileCompareEngine.changedSpan(row.text, partner.text).let { it[0] to it[1] }
        } else {
            FileCompareEngine.changedSpan(partner.text, row.text).let { it[2] to it[3] }
        }
        if (span.first >= span.second) return display
        val offset = display.length - row.text.length
        return android.text.SpannableString(display).apply {
            setSpan(
                android.text.style.BackgroundColorSpan(CHANGED_CHARS),
                offset + span.first, offset + span.second, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private inner class ItemAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = items.size

        override fun getItemViewType(position: Int): Int = when (items[position]) {
            is Item.Side -> 1
            is Item.Clazz -> 2
            else -> 0
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val view: View = if (viewType == 1) {
                LinearLayout(parent.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(lineView(parent))
                    addView(lineView(parent))
                }
            } else {
                lineView(parent).apply {
                    if (viewType == 2) setPadding(dp(12), dp(10), dp(12), dp(10))
                }
            }
            view.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return object : RecyclerView.ViewHolder(view) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val item = items[position]) {
                is Item.Side -> bindSide(holder.itemView as LinearLayout, item)
                is Item.Line -> bindLine(holder.itemView as TextView, item.row)
                is Item.Gap -> (holder.itemView as TextView).apply {
                    text = getString(R.string.om_compare_gap, item.count)
                    setTextColor(palette.textSecondary)
                    setBackgroundColor(0)
                    setOnClickListener(null)
                    setOnLongClickListener(null)
                }
                is Item.Clazz -> bindClass(holder.itemView as TextView, item.change)
            }
        }

        private fun bindLine(tv: TextView, row: Row) {
            tv.text = when (row.kind) {
                Kind.SAME -> "${no(row.oldNo)} ${no(row.newNo)}   ${row.text}"
                Kind.REMOVED -> "${no(row.oldNo)} ${no(0)} − ${row.text}"
                Kind.ADDED -> "${no(0)} ${no(row.newNo)} + ${row.text}"
                Kind.GAP -> ""
            }.let { styled(it, row) }
            tv.setTextColor(palette.textPrimary)
            tv.setBackgroundColor(colorOf(row))
            if (row.kind == Kind.REMOVED || row.kind == Kind.ADDED) {
                tv.setOnClickListener { showBlockActions(row) }
            } else {
                tv.setOnClickListener(null)
            }
            tv.setOnLongClickListener {
                copy(row.text, getString(R.string.om_compare_copied))
                true
            }
        }

        private fun bindSide(layout: LinearLayout, item: Item.Side) {
            val fixed = !wrap
            // Either cell of a changed pair opens its block, also the empty one.
            val changed = item.left?.takeIf { it.kind != Kind.SAME } ?: item.right?.takeIf { it.kind != Kind.SAME }
            for (k in 0..1) {
                val tv = layout.getChildAt(k) as TextView
                val row = if (k == 0) item.left else item.right
                tv.layoutParams = if (fixed) {
                    LinearLayout.LayoutParams(columnWidth(), ViewGroup.LayoutParams.MATCH_PARENT)
                } else {
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                }
                if (changed != null) {
                    tv.setOnClickListener { showBlockActions(changed) }
                } else {
                    tv.setOnClickListener(null)
                }
                if (row == null) {
                    tv.text = ""
                    tv.setBackgroundColor(colorOf(null))
                    tv.setOnLongClickListener(null)
                    continue
                }
                val number = if (k == 0) row.oldNo else row.newNo
                tv.text = styled("${no(number)} ${row.text}", row)
                tv.setTextColor(palette.textPrimary)
                tv.setBackgroundColor(colorOf(row))
                tv.setOnLongClickListener {
                    copy(row.text, getString(R.string.om_compare_copied))
                    true
                }
            }
        }

        private fun bindClass(tv: TextView, change: ClassChange) {
            val name = DexCompareEngine.displayName(change.type)
            tv.text = when (change.change) {
                Change.ADDED -> "+ $name"
                Change.REMOVED -> "− $name"
                Change.CHANGED -> "~ $name"
            }
            tv.setTextColor(palette.textPrimary)
            tv.setBackgroundColor(
                when (change.change) {
                    Change.ADDED -> 0x2600C853
                    Change.REMOVED -> 0x26E53935
                    Change.CHANGED -> 0x26FFB300
                }
            )
            tv.setOnClickListener { openClassDiff(change) }
            tv.setOnLongClickListener {
                copy(name, getString(R.string.om_compare_class_copied_format, name))
                true
            }
        }
    }

    companion object {
        private const val PREF_SIDE_BY_SIDE = "om_compare_side_by_side"
        private const val CHANGED_LINE = 0x40FFB300
        private const val CHANGED_CHARS = 0x99FF6F00.toInt()
        private const val PREF_WRAP = "om_compare_wrap"
        private const val PREF_IGNORE_DEBUG = "om_compare_dex_ignore_debug"
        private const val MENU_SIDE = 1
        private const val MENU_WRAP = 2
        private const val MENU_DEBUG = 3
        private const val MENU_COPY = 4
        private const val MENU_EXPORT = 5
        private const val MENU_UNDO = 6
        private const val MENU_SAVE = 7
        private const val MAX_UNDO = 30
        private const val TEXT_SP = 12f
        private const val UNIFIED_PREFIX = 15
        private const val SIDE_PREFIX = 7
        private const val MAX_WIDTH_PX = 60000
        /** Larger clips can fail to reach the clipboard (binder limit): export instead. */
        private const val MAX_CLIP_CHARS = 400_000

        fun createIntent(context: Context, a: Path, b: Path): Intent =
            Intent(context, FileCompareActivity::class.java).apply { extraPathList = listOf(a, b) }
    }
}
