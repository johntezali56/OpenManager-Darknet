/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.sqlite

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.newOutputStream
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.applyEdgeToEdgeInsets
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.util.extraPath
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter

class SqliteViewerActivity : AppActivity() {
    private lateinit var toolbar: Toolbar
    private lateinit var spnTables: Spinner
    private lateinit var tvTableInfo: TextView
    private lateinit var layoutFilterBar: View
    private lateinit var etSqliteFilter: EditText
    private lateinit var btnClearFilter: ImageButton
    private lateinit var tableData: TableLayout
    private lateinit var pbLoading: ProgressBar
    private lateinit var tvEmpty: TextView
    private lateinit var btnPrevPage: Button
    private lateinit var btnNextPage: Button
    private lateinit var tvPageInfo: TextView
    private lateinit var palette: OpenManagerPalette

    private var db: SQLiteDatabase? = null
    /** Our own folder holding the copy of the database and its -wal/-shm/-journal. */
    private var workDir: File? = null
    private var workFile: File? = null
    /** Where the database came from, when it can be written back (not inside an archive). */
    private var sourcePath: Path? = null
    private var journalHeader: ByteArray? = null
    private var isModified = false
    private var isSaving = false
    private var currentTable: String = ""
    private var filterQuery: String = ""
    private var currentPage: Int = 1
    private var totalRows: Int = 0
    private val pageSize: Int = 100
    private var initJob: Job? = null
    private var loadJob: Job? = null
    private var currentTableColumns: List<SqliteTableHelper.ColumnInfo> = emptyList()
    private val filterHandler = Handler(Looper.getMainLooper())
    private var filterRunnable: Runnable? = null

    private val importCsvLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importCsvFromUri(uri)
    }

    private val importSqlLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importSqlFromUri(uri)
    }

    private class Cell(val text: String, val type: Int)

    /**
     * Which row a changed cell belongs to: its rowid, or for a WITHOUT ROWID table (none) its
     * primary key, as MT Manager edits them. [columns] are SQL expressions ("rowid" or quoted
     * names); [values] are bound as read, so a text key is matched as text.
     */
    private class RowKey(val columns: List<String>, val values: Array<Any?>, val label: String)

    private data class TablePageData(
        val columnNames: List<String>,
        val rows: List<List<Cell>>,
        /** Each row's key; null when the table has neither rowid nor primary key (a view). */
        val rowKeys: List<RowKey>?,
        val totalRows: Int,
        val page: Int,
        val totalPages: Int
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sqlite_viewer)
        palette = OpenManagerPalette.from(this)

        toolbar = findViewById(R.id.toolbarSqlite)
        spnTables = findViewById(R.id.spnTables)
        tvTableInfo = findViewById(R.id.tvTableInfo)
        layoutFilterBar = findViewById(R.id.layoutFilterBar)
        etSqliteFilter = findViewById(R.id.etSqliteFilter)
        btnClearFilter = findViewById(R.id.btnClearFilter)
        tableData = findViewById(R.id.tableData)
        pbLoading = findViewById(R.id.pbLoading)
        tvEmpty = findViewById(R.id.tvEmpty)
        btnPrevPage = findViewById(R.id.btnPrevPage)
        btnNextPage = findViewById(R.id.btnNextPage)
        tvPageInfo = findViewById(R.id.tvPageInfo)
        toolbar.applyEdgeToEdgeInsets(applyTop = true, applyHorizontal = true)
        findViewById<View>(R.id.layoutPagination).applyEdgeToEdgeInsets(applyBottom = true, applyHorizontal = true)
        applyPaletteTheme()

        toolbar.setNavigationOnClickListener { handleBack() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBack()
            }
        })

        val path = intent.extraPath
        val externalUri = intent.data
        if (path == null && externalUri == null) {
            Toast.makeText(this, R.string.om_sqlite_invalid_path, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val displayName = path?.fileName?.toString()
            ?: externalUri?.lastPathSegment?.substringAfterLast('/')?.ifBlank { "database.db" }
            ?: "database.db"
        toolbar.title = displayName
        toolbar.subtitle = getString(R.string.om_sqlite_subtitle)

        btnPrevPage.setOnClickListener {
            if (currentPage > 1) {
                currentPage--
                loadTableData()
            }
        }

        btnNextPage.setOnClickListener {
            if (currentPage * pageSize < totalRows) {
                currentPage++
                loadTableData()
            }
        }

        sourcePath = path?.takeIf { !it.isArchivePath }
        setupToolbarMenu()
        setupFilterBar()

        initDatabaseAsync(path = path, externalUri = externalUri)
    }

    private fun setupToolbarMenu() {
        toolbar.inflateMenu(R.menu.sqlite_viewer)
        val writable = sourcePath != null
        val menu = toolbar.menu
        for (id in intArrayOf(
            R.id.action_add_row,
            R.id.action_save,
            R.id.action_new_table,
            R.id.action_import_csv,
            R.id.action_import_sql
        )) {
            menu.findItem(id)?.isVisible = writable
        }
        val tint = if (palette.isDark && !palette.isAmoled) Color.WHITE else palette.iconTint
        for (id in intArrayOf(R.id.action_search, R.id.action_add_row, R.id.action_save)) {
            menu.findItem(id)?.icon?.setTint(tint)
        }
        toolbar.overflowIcon?.setTint(tint)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_search -> {
                    toggleFilterBar()
                    true
                }
                R.id.action_add_row -> {
                    showAddRowDialog()
                    true
                }
                R.id.action_save -> {
                    saveDatabase(null)
                    true
                }
                R.id.action_sql_console -> {
                    showSqlConsoleDialog()
                    true
                }
                R.id.action_new_table -> {
                    showNewTableDialog()
                    true
                }
                R.id.action_export_csv -> {
                    exportCurrentTableCsv()
                    true
                }
                R.id.action_export_sql -> {
                    exportDatabaseSql()
                    true
                }
                R.id.action_import_csv -> {
                    if (currentTable.isEmpty()) {
                        Toast.makeText(this, R.string.om_sqlite_no_tables, Toast.LENGTH_SHORT).show()
                    } else {
                        importCsvLauncher.launch(arrayOf("text/*", "text/csv", "text/comma-separated-values", "*/*"))
                    }
                    true
                }
                R.id.action_import_sql -> {
                    importSqlLauncher.launch(arrayOf("application/sql", "text/*", "*/*"))
                    true
                }
                else -> false
            }
        }
        updateSaveAction()
    }

    private fun setupFilterBar() {
        btnClearFilter.setOnClickListener {
            if (etSqliteFilter.text.isNullOrEmpty()) {
                layoutFilterBar.visibility = View.GONE
            } else {
                etSqliteFilter.setText("")
            }
        }
        etSqliteFilter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString() ?: ""
                filterRunnable?.let { filterHandler.removeCallbacks(it) }
                val runnable = Runnable {
                    if (query != filterQuery) {
                        filterQuery = query
                        currentPage = 1
                        loadTableData()
                    }
                }
                filterRunnable = runnable
                filterHandler.postDelayed(runnable, 200L)
            }
        })
    }

    private fun toggleFilterBar() {
        if (layoutFilterBar.visibility == View.VISIBLE) {
            layoutFilterBar.visibility = View.GONE
            etSqliteFilter.setText("")
            if (filterQuery.isNotEmpty()) {
                filterQuery = ""
                currentPage = 1
                loadTableData()
            }
        } else {
            layoutFilterBar.visibility = View.VISIBLE
            etSqliteFilter.requestFocus()
        }
    }

    private fun updateSaveAction() {
        toolbar.menu.findItem(R.id.action_save)?.let {
            it.isEnabled = isModified && !isSaving
            it.icon?.alpha = if (it.isEnabled) 255 else 90
        }
    }

    private fun handleBack() {
        if (!isModified) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(toolbar.title)
            .setMessage(R.string.om_sqlite_unsaved_changes)
            .setPositiveButton(R.string.save) { _, _ -> saveDatabase { finish() } }
            .setNegativeButton(R.string.discard) { _, _ -> finish() }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyPaletteTheme() {
        if (palette.isDark && !palette.isAmoled) return
        findViewById<View>(R.id.rootSqlite)?.setBackgroundColor(palette.screenBg)
        toolbar.setBackgroundColor(palette.toolbarBg)
        toolbar.setTitleTextColor(palette.textPrimary)
        toolbar.setSubtitleTextColor(palette.textSecondary)
        toolbar.navigationIcon?.setTint(palette.iconTint)
        findViewById<View>(R.id.layoutTableSelector)?.setBackgroundColor(palette.appBarBg)
        findViewById<ImageView>(R.id.ivTableIcon)?.setColorFilter(palette.iconTint)
        spnTables.setPopupBackgroundDrawable(ColorDrawable(palette.dialogBg))
        tvTableInfo.setTextColor(palette.textSecondary)
        findViewById<View>(R.id.dividerSqlite)?.setBackgroundColor(palette.dividerLineColor)
        layoutFilterBar.setBackgroundColor(palette.appBarBg)
        etSqliteFilter.setTextColor(palette.textPrimary)
        etSqliteFilter.setHintTextColor(palette.textSecondary)
        btnClearFilter.setColorFilter(palette.iconTint)
        tvEmpty.setTextColor(palette.textSecondary)
        findViewById<View>(R.id.layoutPagination)?.setBackgroundColor(palette.bottomBarBg)
        tvPageInfo.setTextColor(palette.textPrimary)
        btnPrevPage.setTextColor(palette.accentColor)
        btnNextPage.setTextColor(palette.accentColor)
        window.statusBarColor = palette.toolbarBg
        window.navigationBarColor = palette.bottomBarBg
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = palette.isLightStatusBar
            isAppearanceLightNavigationBars = palette.isLightStatusBar
        }
    }

    private fun escapeSqlIdentifier(name: String): String = SqliteTableHelper.escapeIdent(name)

    private fun readColumnInfos(database: SQLiteDatabase, table: String): List<SqliteTableHelper.ColumnInfo> =
        runCatching {
            database.rawQuery("PRAGMA table_info(${escapeSqlIdentifier(table)})", null).use { c ->
                val iName = c.getColumnIndexOrThrow("name")
                val iType = c.getColumnIndexOrThrow("type")
                val iNotNull = c.getColumnIndexOrThrow("notnull")
                val iDflt = c.getColumnIndexOrThrow("dflt_value")
                val iPk = c.getColumnIndexOrThrow("pk")
                val cols = mutableListOf<SqliteTableHelper.ColumnInfo>()
                while (c.moveToNext()) {
                    cols.add(
                        SqliteTableHelper.ColumnInfo(
                            name = c.getString(iName),
                            type = c.getString(iType) ?: "",
                            notNull = c.getInt(iNotNull) != 0,
                            defaultValue = if (c.isNull(iDflt)) null else c.getString(iDflt),
                            pkOrder = c.getInt(iPk)
                        )
                    )
                }
                cols
            }
        }.getOrDefault(emptyList())

    /** The primary key's columns, in key order; none for a view. */
    private fun primaryKeyColumns(database: SQLiteDatabase, table: String): List<String> =
        readColumnInfos(database, table)
            .filter { it.pkOrder > 0 }
            .sortedBy { it.pkOrder }
            .map { it.name }

    /** A key cell as it is stored, to match it exactly in a WHERE. */
    private fun keyValue(c: Cursor, i: Int): Any? = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> null
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
        else -> c.getString(i)
    }

    private fun initDatabaseAsync(path: Path?, externalUri: Uri?) {
        pbLoading.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE

        initJob?.cancel()
        initJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                closeAndCleanupDb()
                val dir = File(cacheDir, "sqlite/${System.currentTimeMillis()}")
                workDir = dir
                val dbFile: File = when {
                    // With root an app's database in /data/data comes with its -wal and -shm.
                    path != null -> SqliteWorkingCopy.copyIn(path, dir)
                    externalUri != null -> {
                        dir.mkdirs()
                        File(dir, "database.db").also { file ->
                            val input = contentResolver.openInputStream(externalUri)
                                ?: throw IllegalStateException("Cannot open URI stream")
                            input.use { FileOutputStream(file).use { output -> input.copyTo(output, 65536) } }
                        }
                    }
                    else -> throw IllegalStateException("No database source")
                }
                workFile = dbFile
                journalHeader = SqliteWorkingCopy.readJournalHeader(dbFile)

                val openedDb = openWorkingCopy(dbFile)
                if (!isActive || isDestroyed || isFinishing) {
                    runCatching { openedDb.close() }
                    closeAndCleanupDb()
                    return@launch
                }
                db = openedDb
                val tables = queryTables(openedDb)

                withContext(Dispatchers.Main) {
                    if (!isUiAlive) return@withContext
                    pbLoading.visibility = View.GONE
                    bindTableSpinner(tables, selectTable = tables.firstOrNull())
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    if (!isUiAlive) return@withContext
                    pbLoading.visibility = View.GONE
                    Toast.makeText(
                        this@SqliteViewerActivity,
                        getString(R.string.om_sqlite_open_error_format, e.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                }
            }
        }
        initJob?.invokeOnCompletion {
            if (isDestroyed) closeAndCleanupDb()
        }
    }

    private fun bindTableSpinner(tables: List<String>, selectTable: String? = null) {
        if (tables.isEmpty()) {
            currentTable = ""
            currentTableColumns = emptyList()
            spnTables.adapter = null
            tableData.removeAllViews()
            tvTableInfo.text = getString(R.string.om_sqlite_zero_rows)
            tvPageInfo.text = getString(R.string.om_page_one)
            btnPrevPage.isEnabled = false
            btnNextPage.isEnabled = false
            tvEmpty.text = getString(R.string.om_sqlite_no_tables)
            tvEmpty.visibility = View.VISIBLE
            return
        }
        tvEmpty.text = getString(R.string.om_sqlite_no_records)
        val spinnerTextColor = if (palette.isDark && !palette.isAmoled) Color.WHITE else palette.textPrimary
        val adapter = object : ArrayAdapter<String>(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            tables
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                return super.getView(position, convertView, parent).apply {
                    (this as? TextView)?.setTextColor(spinnerTextColor)
                }
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                return super.getDropDownView(position, convertView, parent).apply {
                    if (!palette.isDark || palette.isAmoled) {
                        setBackgroundColor(palette.dialogBg)
                    }
                    (this as? TextView)?.setTextColor(spinnerTextColor)
                }
            }
        }
        spnTables.onItemSelectedListener = null
        spnTables.adapter = adapter
        val idx = selectTable?.let { tables.indexOf(it) }?.takeIf { it >= 0 } ?: 0
        spnTables.setSelection(idx, false)
        currentTable = tables[idx]
        currentPage = 1
        spnTables.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = tables[position]
                if (chosen != currentTable) {
                    currentTable = chosen
                    currentPage = 1
                    loadTableData()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        loadTableData()
    }

    private fun refreshTables(selectTable: String? = null) {
        val database = db ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val tables = runCatching { queryTables(database) }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                bindTableSpinner(tables, selectTable ?: currentTable)
            }
        }
    }

    /**
     * Read-write only when it can be saved back; never adds android_metadata to someone's
     * database (NO_LOCALIZED_COLLATORS).
     */
    private fun openWorkingCopy(file: File): SQLiteDatabase {
        val flags = if (sourcePath != null) {
            SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        } else {
            SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        }
        return SQLiteDatabase.openDatabase(file.absolutePath, null, flags)
    }

    private fun queryTables(database: SQLiteDatabase): List<String> {
        val list = mutableListOf<String>()
        val cursor = database.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
            null
        )
        cursor?.use {
            while (it.moveToNext()) {
                list.add(it.getString(0))
            }
        }
        return list
    }

    private fun loadTableData() {
        val database = db ?: return
        if (currentTable.isEmpty()) return

        val previousJob = loadJob
        previousJob?.cancel()

        tableData.removeAllViews()
        pbLoading.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE

        val tableToQuery = currentTable
        val pageToQuery = currentPage
        val activeFilter = filterQuery

        loadJob = lifecycleScope.launch(Dispatchers.IO) {
            previousJob?.join()
            if (!isActive || !database.isOpen) return@launch
            try {
                val escapedTable = escapeSqlIdentifier(tableToQuery)
                val colInfos = readColumnInfos(database, tableToQuery)
                val filter = SqliteTableHelper.buildFilterClause(colInfos.map { it.name }, activeFilter)
                val whereClause = if (filter != null) "WHERE ${filter.first}" else ""
                val whereArgs = filter?.second
                var rowCount = 0

                val countCursor = database.rawQuery("SELECT COUNT(*) FROM $escapedTable $whereClause", whereArgs)
                countCursor.use {
                    if (it.moveToFirst()) {
                        rowCount = it.getInt(0)
                    }
                }

                val offset = (pageToQuery - 1) * pageSize
                val limit = "LIMIT $pageSize OFFSET $offset"
                // The rowid says which row a changed cell belongs to. A WITHOUT ROWID table has
                // none: its primary key says it (Telegram a584: such a table could only be
                // viewed). A view has neither and is only shown.
                var keyNames: List<String> = if (sourcePath != null) listOf("rowid") else emptyList()
                var keyColumns: List<String> = keyNames
                val cursor = if (keyColumns.isNotEmpty()) {
                    try {
                        database.rawQuery("SELECT rowid, * FROM $escapedTable $whereClause $limit", whereArgs)
                    } catch (e: android.database.sqlite.SQLiteException) {
                        keyNames = colInfos.filter { it.pkOrder > 0 }.sortedBy { it.pkOrder }.map { it.name }
                        keyColumns = keyNames.map { escapeSqlIdentifier(it) }
                        val keys = keyColumns.joinToString("") { "$it, " }
                        database.rawQuery("SELECT $keys* FROM $escapedTable $whereClause $limit", whereArgs)
                    }
                } else {
                    database.rawQuery("SELECT * FROM $escapedTable $whereClause $limit", whereArgs)
                }

                val colNames = mutableListOf<String>()
                val rowsData = mutableListOf<List<Cell>>()
                val rowKeys = if (keyColumns.isNotEmpty()) mutableListOf<RowKey>() else null
                val first = keyColumns.size

                cursor.use { c ->
                    colNames.addAll(c.columnNames.drop(first))
                    while (isActive && c.moveToNext()) {
                        if (rowKeys != null) {
                            val values = Array(first) { keyValue(c, it) }
                            val label = keyNames.indices.joinToString(", ") { i ->
                                val v = values[i]
                                val text = if (v is ByteArray) "<blob>" else v.toString()
                                if (keyNames[i] == "rowid") "rowid $text" else "${keyNames[i]} = ${text.take(40)}"
                            }
                            rowKeys.add(RowKey(keyColumns, values, label))
                        }
                        val row = mutableListOf<Cell>()
                        for (i in first until c.columnCount) {
                            val type = runCatching { c.getType(i) }.getOrDefault(Cursor.FIELD_TYPE_STRING)
                            val value = when (type) {
                                Cursor.FIELD_TYPE_NULL -> "<null>"
                                Cursor.FIELD_TYPE_BLOB -> "<blob ${runCatching { c.getBlob(i).size }.getOrDefault(0)} B>"
                                else -> try {
                                    c.getString(i) ?: "<null>"
                                } catch (e: Exception) {
                                    "<blob>"
                                }
                            }
                            row.add(Cell(value, type))
                        }
                        rowsData.add(row)
                    }
                }
                if (!isActive) return@launch

                val totalPages = ((rowCount + pageSize - 1) / pageSize).coerceAtLeast(1)
                val pageData = TablePageData(colNames, rowsData, rowKeys, rowCount, pageToQuery, totalPages)

                withContext(Dispatchers.Main) {
                    if (!isUiAlive) return@withContext
                    currentTableColumns = colInfos
                    renderTableData(pageData)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    if (!isUiAlive) return@withContext
                    pbLoading.visibility = View.GONE
                    Toast.makeText(
                        this@SqliteViewerActivity,
                        getString(R.string.om_sqlite_query_error_format, e.message ?: ""),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        loadJob?.invokeOnCompletion {
            if (isDestroyed) closeAndCleanupDb()
        }
    }

    private fun renderTableData(data: TablePageData) {
        totalRows = data.totalRows
        tvTableInfo.text = getString(R.string.om_sqlite_table_info_format, data.totalRows, data.columnNames.size)
        tvPageInfo.text = getString(R.string.om_sqlite_page_info_format, data.page, data.totalPages)
        btnPrevPage.isEnabled = data.page > 1
        btnNextPage.isEnabled = data.page < data.totalPages

        pbLoading.visibility = View.GONE

        if (data.totalRows == 0 || data.rows.isEmpty()) {
            tvEmpty.visibility = View.VISIBLE
            return
        }

        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (10 * density).toInt()

        val isDefaultDark = palette.isDark && !palette.isAmoled
        val headerBg = when {
            palette.isAmoled -> 0xFF121212.toInt()
            !palette.isDark -> 0xFFE8ECF2.toInt()
            else -> Color.parseColor("#333333")
        }
        val headerText = if (isDefaultDark) Color.parseColor("#2196F3") else palette.accentColor
        val evenBg = when {
            palette.isAmoled -> 0xFF080808.toInt()
            !palette.isDark -> 0xFFFFFFFF.toInt()
            else -> Color.parseColor("#242424")
        }
        val oddBg = when {
            palette.isAmoled -> 0xFF000000.toInt()
            !palette.isDark -> 0xFFF4F6F9.toInt()
            else -> Color.parseColor("#1E1E1E")
        }
        val nullTextColor = if (isDefaultDark) Color.parseColor("#777777") else palette.textSecondary
        val cellTextColor = if (isDefaultDark) Color.WHITE else palette.textPrimary

        val headerRow = TableRow(this).apply {
            setBackgroundColor(headerBg)
        }
        for (name in data.columnNames) {
            val tv = TextView(this).apply {
                text = name
                setTextColor(headerText)
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setPadding(padH, padV, padH, padV)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }
            headerRow.addView(tv)
        }
        tableData.addView(headerRow)

        for ((rowIndex, rowData) in data.rows.withIndex()) {
            val row = TableRow(this).apply {
                setBackgroundColor(if (rowIndex % 2 == 0) evenBg else oddBg)
            }
            val rowId = data.rowKeys?.getOrNull(rowIndex)
            for ((columnIndex, cell) in rowData.withIndex()) {
                val isPlain = cell.type == Cursor.FIELD_TYPE_NULL || cell.type == Cursor.FIELD_TYPE_BLOB
                val tv = TextView(this).apply {
                    text = cell.text
                    setTextColor(if (isPlain) nullTextColor else cellTextColor)
                    textSize = 12f
                    setPadding(padH, padV, padH, padV)
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxWidth = (280 * density).toInt()
                    setOnClickListener {
                        onCellClicked(data.columnNames[columnIndex], rowId, cell)
                    }
                    setOnLongClickListener {
                        onRowLongClicked(data.columnNames, rowData, rowId, data.columnNames[columnIndex], cell)
                        true
                    }
                }
                row.addView(tv)
            }
            tableData.addView(row)
        }
    }

    /** MT Manager's table editor: a tap on a cell edits it (or makes it NULL). */
    private fun onCellClicked(column: String, rowId: RowKey?, cell: Cell) {
        val table = currentTable
        if (sourcePath == null || rowId == null || cell.type == Cursor.FIELD_TYPE_BLOB) {
            showCellValue(column, cell)
            return
        }
        val editText = EditText(this).apply {
            setText(if (cell.type == Cursor.FIELD_TYPE_NULL) "" else cell.text)
            // Like MT: the old value is selected, so typing replaces it.
            selectAll()
            setPadding(40, 30, 40, 30)
            textSize = 14f
            if (palette.isDark) setTextColor(Color.WHITE) else setTextColor(palette.textPrimary)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.om_sqlite_edit_cell_title, column, rowId.label))
            .setView(editText)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                updateCell(table, column, rowId, editText.text.toString())
            }
            .setNeutralButton(R.string.om_sqlite_set_null) { _, _ -> updateCell(table, column, rowId, null) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        editText.requestFocus()
    }

    private fun showCellValue(column: String, cell: Cell) {
        val message = when {
            sourcePath == null -> R.string.om_sqlite_read_only_source
            cell.type == Cursor.FIELD_TYPE_BLOB -> R.string.om_sqlite_blob_read_only
            else -> R.string.om_sqlite_table_read_only
        }
        val view = TextView(this).apply {
            text = cell.text
            setTextIsSelectable(true)
            setPadding(60, 30, 60, 0)
            textSize = 14f
            if (palette.isDark) setTextColor(Color.WHITE) else setTextColor(palette.textPrimary)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(column)
            .setView(view)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun updateCell(table: String, column: String, rowId: RowKey, value: String?) {
        val database = db ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val error = runCatching {
                val where = rowId.columns.joinToString(" AND ") { "$it = ?" }
                val sql = "UPDATE ${escapeSqlIdentifier(table)} SET ${escapeSqlIdentifier(column)} = ? WHERE $where"
                // Bound as text: the column's affinity turns "42" back into an integer.
                database.execSQL(sql, arrayOf<Any?>(value, *rowId.values))
            }.exceptionOrNull()
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                if (error != null) {
                    if (error is CancellationException) throw error
                    Toast.makeText(
                        this@SqliteViewerActivity,
                        getString(R.string.om_sqlite_update_error_format, error.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                    return@withContext
                }
                isModified = true
                updateSaveAction()
                loadTableData()
            }
        }
    }

    private fun onRowLongClicked(
        columns: List<String>,
        rowCells: List<Cell>,
        rowId: RowKey?,
        clickedColumn: String,
        clickedCell: Cell
    ) {
        if (sourcePath == null || rowId == null) {
            clipboardManager.setPrimaryClip(ClipData.newPlainText(clickedColumn, clickedCell.text))
            Toast.makeText(this, R.string.om_copied_to_clipboard, Toast.LENGTH_SHORT).show()
            return
        }
        val items = arrayOf(
            getString(R.string.om_sqlite_edit_row),
            getString(R.string.om_sqlite_delete_row),
            getString(R.string.copy)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(rowId.label)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showEditRowDialog(columns, rowCells, rowId)
                    1 -> confirmDeleteRow(rowId)
                    2 -> {
                        clipboardManager.setPrimaryClip(ClipData.newPlainText(clickedColumn, clickedCell.text))
                        Toast.makeText(this, R.string.om_copied_to_clipboard, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun dialogTextColor(): Int =
        if (palette.isDark) Color.WHITE else palette.textPrimary

    private fun dialogHintColor(): Int =
        if (palette.isDark) Color.parseColor("#999999") else palette.textSecondary

    private fun buildColumnFieldRow(
        container: LinearLayout,
        labelText: String,
        initialValue: String?,
        isNullInitially: Boolean,
        hintText: String? = null
    ): Pair<EditText, CheckBox> {
        val label = TextView(this).apply {
            text = labelText
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.accentColor)
            setPadding(0, 16, 0, 4)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val edit = EditText(this).apply {
            setText(if (isNullInitially) "" else (initialValue ?: ""))
            if (!hintText.isNullOrEmpty()) hint = hintText
            setTextColor(dialogTextColor())
            setHintTextColor(dialogHintColor())
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            isEnabled = !isNullInitially
        }
        val nullBox = CheckBox(this).apply {
            text = getString(R.string.om_sqlite_null)
            setTextColor(dialogTextColor())
            isChecked = isNullInitially
            setOnCheckedChangeListener { _, checked ->
                edit.isEnabled = !checked
                if (checked) edit.setText("")
            }
        }
        row.addView(edit)
        row.addView(nullBox)
        container.addView(label)
        container.addView(row)
        return edit to nullBox
    }

    private fun showEditRowDialog(columns: List<String>, rowCells: List<Cell>, rowId: RowKey) {
        val table = currentTable
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        scroll.addView(container)

        val colMetaByName = currentTableColumns.associateBy { it.name }
        val editableInputs = mutableListOf<Triple<String, EditText, CheckBox>>()
        for (i in columns.indices) {
            val colName = columns[i]
            val cell = rowCells.getOrNull(i) ?: continue
            val meta = colMetaByName[colName]
            val label = if (meta != null && meta.type.isNotBlank()) "$colName (${meta.type})" else colName
            if (cell.type == Cursor.FIELD_TYPE_BLOB) {
                val tv = TextView(this).apply {
                    text = "$label: ${cell.text}"
                    textSize = 13f
                    setTextColor(dialogHintColor())
                    setPadding(0, 12, 0, 12)
                }
                container.addView(tv)
            } else {
                val (edit, nullBox) = buildColumnFieldRow(
                    container = container,
                    labelText = label,
                    initialValue = cell.text,
                    isNullInitially = cell.type == Cursor.FIELD_TYPE_NULL
                )
                editableInputs.add(Triple(colName, edit, nullBox))
            }
        }
        if (editableInputs.isEmpty()) {
            Toast.makeText(this, R.string.om_sqlite_blob_read_only, Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.om_sqlite_edit_row) + " (${rowId.label})")
            .setView(scroll)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val cols = editableInputs.map { it.first }
                val vals = editableInputs.map { (_, ed, cb) ->
                    if (cb.isChecked) null else ed.text.toString()
                }
                executeRowUpdate(table, cols, vals, rowId)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
    }

    private fun executeRowUpdate(
        table: String,
        columns: List<String>,
        values: List<String?>,
        rowId: RowKey
    ) {
        val database = db ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val error = runCatching {
                val (sql, args) = SqliteTableHelper.buildUpdateRowSql(
                    table, columns, values, rowId.columns, rowId.values
                )
                database.execSQL(sql, args)
            }.exceptionOrNull()
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                if (error != null) {
                    if (error is CancellationException) throw error
                    Toast.makeText(
                        this@SqliteViewerActivity,
                        getString(R.string.om_sqlite_update_error_format, error.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                    return@withContext
                }
                isModified = true
                updateSaveAction()
                loadTableData()
            }
        }
    }

    private fun confirmDeleteRow(rowId: RowKey) {
        val table = currentTable
        val database = db ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_sqlite_delete_row)
            .setMessage(getString(R.string.om_sqlite_delete_row_confirm, rowId.label))
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    val error = runCatching {
                        val (sql, args) = SqliteTableHelper.buildDeleteRowSql(
                            table, rowId.columns, rowId.values
                        )
                        database.execSQL(sql, args)
                    }.exceptionOrNull()
                    withContext(Dispatchers.Main) {
                        if (!isUiAlive) return@withContext
                        if (error != null) {
                            if (error is CancellationException) throw error
                            Toast.makeText(
                                this@SqliteViewerActivity,
                                getString(R.string.om_sqlite_delete_error_format, error.message ?: ""),
                                Toast.LENGTH_LONG
                            ).show()
                            return@withContext
                        }
                        isModified = true
                        updateSaveAction()
                        loadTableData()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showAddRowDialog() {
        if (sourcePath == null) return
        val table = currentTable
        val database = db ?: return
        if (table.isEmpty()) {
            Toast.makeText(this, R.string.om_sqlite_no_tables, Toast.LENGTH_SHORT).show()
            return
        }
        val cols = currentTableColumns.ifEmpty { readColumnInfos(database, table) }
        if (cols.isEmpty()) {
            Toast.makeText(this, R.string.om_sqlite_table_read_only, Toast.LENGTH_SHORT).show()
            return
        }

        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        scroll.addView(container)

        val inputs = mutableListOf<Pair<EditText, CheckBox>>()
        for (col in cols) {
            val label = if (col.type.isNotBlank()) "${col.name} (${col.type})" else col.name
            val startNull = col.isAutoIntegerPrimaryKey
            val initial = if (col.defaultValue != null && !col.isAutoIntegerPrimaryKey) {
                col.defaultValue.trim('\'', '"')
            } else {
                ""
            }
            val hint = if (col.isAutoIntegerPrimaryKey) getString(R.string.om_sqlite_auto) else col.defaultValue
            inputs.add(buildColumnFieldRow(container, label, initial, startNull, hint))
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_sqlite_add_row)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val values = inputs.map { (ed, cb) ->
                    if (cb.isChecked) null else ed.text.toString()
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    val error = runCatching {
                        val (sql, args) = SqliteTableHelper.buildInsertSql(table, cols, values)
                        if (args.isEmpty()) database.execSQL(sql) else database.execSQL(sql, args)
                    }.exceptionOrNull()
                    withContext(Dispatchers.Main) {
                        if (!isUiAlive) return@withContext
                        if (error != null) {
                            if (error is CancellationException) throw error
                            Toast.makeText(
                                this@SqliteViewerActivity,
                                getString(R.string.om_sqlite_insert_error_format, error.message ?: ""),
                                Toast.LENGTH_LONG
                            ).show()
                            return@withContext
                        }
                        isModified = true
                        updateSaveAction()
                        loadTableData()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
    }

    private fun showSqlConsoleDialog() {
        val database = db ?: return
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val etSql = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            minLines = 3
            maxLines = 6
            hint = getString(R.string.om_sqlite_sql_hint)
            setTextColor(dialogTextColor())
            setHintTextColor(dialogHintColor())
            if (currentTable.isNotEmpty()) {
                setText("SELECT * FROM ${escapeSqlIdentifier(currentTable)} LIMIT 50;")
            }
        }
        val resultScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (220 * density).toInt()
            )
        }
        val tvResult = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            setTextColor(dialogTextColor())
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        resultScroll.addView(tvResult)
        container.addView(etSql)
        container.addView(resultScroll)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_sqlite_sql_console)
            .setView(container)
            .setPositiveButton(R.string.om_sqlite_sql_run, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val stmts = SqliteTableHelper.splitSqlStatements(etSql.text.toString())
                if (stmts.isEmpty()) return@setOnClickListener
                if (sourcePath == null && stmts.any { SqliteTableHelper.isLikelyWriteSql(it) }) {
                    tvResult.text = getString(R.string.om_sqlite_sql_read_only)
                    return@setOnClickListener
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    var wrote = false
                    val output = StringBuilder()
                    val error = runCatching {
                        for (stmt in stmts) {
                            if (!SqliteTableHelper.isLikelyWriteSql(stmt)) {
                                database.rawQuery(stmt, null).use { c ->
                                    if (output.isNotEmpty()) output.append("\n---\n")
                                    output.append(c.columnNames.joinToString(" | ")).append('\n')
                                    var rows = 0
                                    while (c.moveToNext() && rows < 200) {
                                        val rowStr = (0 until c.columnCount).joinToString(" | ") { idx ->
                                            when (runCatching { c.getType(idx) }.getOrDefault(Cursor.FIELD_TYPE_STRING)) {
                                                Cursor.FIELD_TYPE_NULL -> "<null>"
                                                Cursor.FIELD_TYPE_BLOB -> "<blob>"
                                                else -> runCatching { c.getString(idx) }.getOrNull() ?: "<null>"
                                            }
                                        }
                                        output.append(rowStr).append('\n')
                                        rows++
                                    }
                                    if (rows == 200 && c.moveToNext()) output.append("...\n")
                                }
                            } else {
                                database.execSQL(stmt)
                                wrote = true
                            }
                        }
                    }.exceptionOrNull()
                    withContext(Dispatchers.Main) {
                        if (!isUiAlive) return@withContext
                        if (error != null) {
                            tvResult.text = error.message ?: error.javaClass.simpleName
                            return@withContext
                        }
                        tvResult.text = if (output.isNotEmpty()) output.toString() else getString(R.string.om_sqlite_sql_ok)
                        if (wrote) {
                            isModified = true
                            updateSaveAction()
                            refreshTables(currentTable)
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showNewTableDialog() {
        if (sourcePath == null) return
        val database = db ?: return
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val etName = EditText(this).apply {
            hint = getString(R.string.om_sqlite_table_name)
            isSingleLine = true
            setTextColor(dialogTextColor())
            setHintTextColor(dialogHintColor())
        }
        val etCols = EditText(this).apply {
            hint = getString(R.string.om_sqlite_table_columns_hint)
            typeface = Typeface.MONOSPACE
            textSize = 13f
            minLines = 3
            setText("id INTEGER PRIMARY KEY AUTOINCREMENT\nname TEXT")
            setTextColor(dialogTextColor())
            setHintTextColor(dialogHintColor())
        }
        container.addView(etName)
        container.addView(etCols)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_sqlite_new_table)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val tableName = etName.text.toString().trim()
                val cols = SqliteTableHelper.parseColumnDefinitions(etCols.text.toString())
                lifecycleScope.launch(Dispatchers.IO) {
                    val error = runCatching {
                        val sql = SqliteTableHelper.buildCreateTableSql(tableName, cols)
                        database.execSQL(sql)
                    }.exceptionOrNull()
                    withContext(Dispatchers.Main) {
                        if (!isUiAlive) return@withContext
                        if (error != null) {
                            Toast.makeText(
                                this@SqliteViewerActivity,
                                getString(R.string.om_sqlite_query_error_format, error.message ?: ""),
                                Toast.LENGTH_LONG
                            ).show()
                            return@withContext
                        }
                        isModified = true
                        updateSaveAction()
                        refreshTables(selectTable = tableName)
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openExportTarget(fileName: String): Pair<String, BufferedWriter> {
        val src = sourcePath
        if (src != null) {
            runCatching {
                val outPath = src.resolveSibling(fileName)
                val out = outPath.newOutputStream()
                val writer = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
                return outPath.toString() to writer
            }
        }
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        downloads.mkdirs()
        val outFile = File(downloads, fileName)
        val writer = BufferedWriter(OutputStreamWriter(FileOutputStream(outFile), Charsets.UTF_8))
        return outFile.absolutePath to writer
    }

    private fun baseDbName(): String {
        val raw = toolbar.title?.toString()?.ifBlank { "database" } ?: "database"
        return raw.substringBeforeLast('.').ifBlank { "database" }
    }

    private fun exportCurrentTableCsv() {
        val database = db ?: return
        val table = currentTable
        if (table.isEmpty()) {
            Toast.makeText(this, R.string.om_sqlite_no_tables, Toast.LENGTH_SHORT).show()
            return
        }
        val outName = "${baseDbName()}_${table}.csv"
        pbLoading.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val (destLabel, writer) = openExportTarget(outName)
                writer.use { w ->
                    database.rawQuery("SELECT * FROM ${escapeSqlIdentifier(table)}", null).use { c ->
                        w.write(SqliteTableHelper.formatCsvRow(c.columnNames.toList()))
                        w.write("\r\n")
                        while (c.moveToNext()) {
                            val row = (0 until c.columnCount).map { idx ->
                                when (runCatching { c.getType(idx) }.getOrDefault(Cursor.FIELD_TYPE_STRING)) {
                                    Cursor.FIELD_TYPE_NULL -> ""
                                    Cursor.FIELD_TYPE_BLOB -> SqliteTableHelper.quoteSqlLiteral(c.getBlob(idx))
                                    else -> runCatching { c.getString(idx) }.getOrNull() ?: ""
                                }
                            }
                            w.write(SqliteTableHelper.formatCsvRow(row))
                            w.write("\r\n")
                        }
                    }
                }
                destLabel
            }
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                pbLoading.visibility = View.GONE
                res.onSuccess { dest ->
                    Toast.makeText(this@SqliteViewerActivity, getString(R.string.om_sqlite_exported_format, dest), Toast.LENGTH_LONG).show()
                }.onFailure { err ->
                    Toast.makeText(this@SqliteViewerActivity, getString(R.string.om_sqlite_export_error_format, err.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun exportDatabaseSql() {
        val database = db ?: return
        val outName = "${baseDbName()}.sql"
        pbLoading.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val (destLabel, writer) = openExportTarget(outName)
                writer.use { w ->
                    w.write("BEGIN TRANSACTION;\n")
                    val tables = mutableListOf<String>()
                    database.rawQuery(
                        "SELECT type, name, sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' ORDER BY CASE type WHEN 'table' THEN 0 ELSE 1 END, name",
                        null
                    ).use { c ->
                        while (c.moveToNext()) {
                            val objType = c.getString(0)
                            val objName = c.getString(1)
                            val sql = c.getString(2)
                            if (objType == "table") tables.add(objName)
                            w.write(sql)
                            w.write(";\n")
                        }
                    }
                    for (t in tables) {
                        val escTable = escapeSqlIdentifier(t)
                        database.rawQuery("SELECT * FROM $escTable", null).use { c ->
                            val colList = c.columnNames.joinToString(", ") { escapeSqlIdentifier(it) }
                            while (c.moveToNext()) {
                                val vals = (0 until c.columnCount).joinToString(", ") { idx ->
                                    SqliteTableHelper.quoteSqlLiteral(keyValue(c, idx))
                                }
                                w.write("INSERT INTO $escTable ($colList) VALUES ($vals);\n")
                            }
                        }
                    }
                    w.write("COMMIT;\n")
                }
                destLabel
            }
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                pbLoading.visibility = View.GONE
                res.onSuccess { dest ->
                    Toast.makeText(this@SqliteViewerActivity, getString(R.string.om_sqlite_exported_format, dest), Toast.LENGTH_LONG).show()
                }.onFailure { err ->
                    Toast.makeText(this@SqliteViewerActivity, getString(R.string.om_sqlite_export_error_format, err.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun importCsvFromUri(uri: Uri) {
        if (sourcePath == null || currentTable.isEmpty()) return
        val database = db ?: return
        val table = currentTable
        pbLoading.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("Cannot read file")
                val rows = SqliteTableHelper.parseCsv(text)
                if (rows.isEmpty()) return@runCatching 0
                val tableCols = readColumnInfos(database, table).map { it.name }
                val firstRow = rows.first()
                val headerMatch = firstRow.isNotEmpty() && firstRow.all { it in tableCols }
                val targetCols = if (headerMatch) firstRow else tableCols.take(firstRow.size)
                val dataRows = if (headerMatch) rows.drop(1) else rows
                val escTable = escapeSqlIdentifier(table)
                val colClause = targetCols.joinToString(", ") { escapeSqlIdentifier(it) }
                val qMarks = targetCols.joinToString(", ") { "?" }
                val insertSql = "INSERT INTO $escTable ($colClause) VALUES ($qMarks)"
                var inserted = 0
                database.beginTransaction()
                try {
                    for (r in dataRows) {
                        val bind = Array<Any?>(targetCols.size) { i ->
                            r.getOrNull(i)?.ifEmpty { null }
                        }
                        database.execSQL(insertSql, bind)
                        inserted++
                    }
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
                inserted
            }
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                pbLoading.visibility = View.GONE
                res.onSuccess { count ->
                    if (count > 0) {
                        isModified = true
                        updateSaveAction()
                    }
                    Toast.makeText(this@SqliteViewerActivity, getString(R.string.om_sqlite_imported_rows_format, count), Toast.LENGTH_SHORT).show()
                    loadTableData()
                }.onFailure { err ->
                    Toast.makeText(this@SqliteViewerActivity, getString(R.string.om_sqlite_import_error_format, err.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun importSqlFromUri(uri: Uri) {
        if (sourcePath == null) return
        val database = db ?: return
        pbLoading.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val sqlText = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("Cannot read file")
                val stmts = SqliteTableHelper.splitSqlStatements(sqlText)
                    .filterNot {
                        val u = it.trimStart().uppercase(java.util.Locale.ROOT)
                        u.startsWith("BEGIN") || u == "COMMIT" || u.startsWith("COMMIT ")
                    }
                var executed = 0
                database.beginTransaction()
                try {
                    for (stmt in stmts) {
                        database.execSQL(stmt)
                        executed++
                    }
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
                executed
            }
            withContext(Dispatchers.Main) {
                if (!isUiAlive) return@withContext
                pbLoading.visibility = View.GONE
                res.onSuccess { count ->
                    if (count > 0) {
                        isModified = true
                        updateSaveAction()
                    }
                    Toast.makeText(this@SqliteViewerActivity, getString(R.string.om_sqlite_imported_sql_format, count), Toast.LENGTH_SHORT).show()
                    refreshTables()
                }.onFailure { err ->
                    Toast.makeText(this@SqliteViewerActivity, getString(R.string.om_sqlite_import_error_format, err.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /**
     * Writes the copy back over the database: its -wal merged in first, the journal mode it had,
     * and then the owner, group, mode (660 when unknown) and SELinux context of the original, so
     * the app it belongs to still opens it.
     */
    private fun saveDatabase(onSaved: (() -> Unit)?) {
        val target = sourcePath ?: return
        val file = workFile ?: return
        if (isSaving) return
        isSaving = true
        updateSaveAction()
        pbLoading.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            loadJob?.join()
            val error = runCatching {
                synchronized(this@SqliteViewerActivity) {
                    db?.let { database ->
                        runCatching {
                            database.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                        }
                        database.close()
                    }
                    db = null
                }
                // Closing merged the -wal; one still holding pages would mean writes left behind.
                val wal = File(file.path + "-wal")
                check(!wal.exists() || wal.length() == 0L) { "-wal not merged" }
                for (suffix in listOf("-wal", "-shm")) File(file.path + suffix).delete()
                SqliteWorkingCopy.writeJournalHeader(file, journalHeader)
                val ownership = SqliteWorkingCopy.readOwnership(target)
                SqliteWorkingCopy.copyOut(file, target, ownership)
            }.exceptionOrNull()
            val reopened = runCatching { openWorkingCopy(file) }.getOrNull()
            withContext(Dispatchers.Main) {
                isSaving = false
                if (!isUiAlive) {
                    runCatching { reopened?.close() }
                    return@withContext
                }
                db = reopened
                pbLoading.visibility = View.GONE
                if (error != null) {
                    Toast.makeText(
                        this@SqliteViewerActivity,
                        getString(R.string.om_sqlite_save_error_format, error.message ?: error.javaClass.simpleName),
                        Toast.LENGTH_LONG
                    ).show()
                    updateSaveAction()
                    return@withContext
                }
                isModified = false
                updateSaveAction()
                Toast.makeText(this@SqliteViewerActivity, R.string.om_sqlite_saved, Toast.LENGTH_SHORT).show()
                if (onSaved != null) onSaved() else loadTableData()
            }
        }
    }

    @Synchronized
    private fun closeAndCleanupDb() {
        runCatching { db?.close() }
        db = null
        workDir?.deleteRecursively()
        workDir = null
        workFile = null
    }

    override fun onDestroy() {
        super.onDestroy()
        filterRunnable?.let { filterHandler.removeCallbacks(it) }
        initJob?.cancel()
        loadJob?.cancel()
        if ((initJob?.isActive != true) && (loadJob?.isActive != true)) {
            closeAndCleanupDb()
        }
    }

    companion object {
        fun start(context: Context, path: Path) {
            val intent = Intent(context, SqliteViewerActivity::class.java).apply {
                extraPath = path
            }
            context.startActivity(intent)
        }
    }
}
