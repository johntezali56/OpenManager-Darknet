/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.pdf

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import me.zhanghai.android.files.BuildConfig
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.util.copyText
import android.view.MotionEvent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.text.format.Formatter
import android.util.TypedValue
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import java8.nio.file.Path
import java8.nio.file.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.databinding.ActivityPdfViewerBinding
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.filelist.SmartUriPathResolver
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.common.size
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.createSendStreamIntent
import me.zhanghai.android.files.util.createViewIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.mediumAnimTime
import me.zhanghai.android.files.util.startActivitySafe
import me.zhanghai.android.files.util.withChooser
import me.zhanghai.android.files.viewer.tts.ReadAloudPlayer
import me.zhanghai.android.files.viewer.tts.ReadAloudText
import me.zhanghai.android.systemuihelper.SystemUiHelper
import java.io.File
import java.io.FileOutputStream

class PdfViewerActivity : AppActivity() {

    private lateinit var binding: ActivityPdfViewerBinding
    private lateinit var systemUiHelper: SystemUiHelper

    private var pdfEngine: PdfDocumentEngine? = null
    private var adapter: PdfPageAdapter? = null
    private var snapHelper: PagerSnapHelper = PagerSnapHelper()

    private var currentPath: Path? = null
    private var tempFile: File? = null
    private var localFile: File? = null
    private var externalUri: Uri? = null

    private var fileName: String = "document.pdf"
    private var fileSize: Long = 0L
    private var filePathString: String = ""

    private var currentPage: Int = 1
    private var resumeKey: String? = null
    private var totalPages: Int = 0

    private var isPagedMode: Boolean = false
    private var currentTheme: PdfReadingTheme = PdfReadingTheme.DAY

    private val badgeHandler = Handler(Looper.getMainLooper())
    private var hideBadgeRunnable: Runnable? = null

    // Reading aloud page by page (a868): the text PdfTextExtractor finds on each page.
    private var readAloud: ReadAloudPlayer? = null
    private var readAloudPlaying = false
    private var readAloudPage = 0
    private var readAloudJob: Job? = null
    private var readAloudSpokeText = false
    private var readAloudLanguage: String? = null
    private var readAloudLanguageKnown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        binding = ActivityPdfViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { leaveToIncomingFile() }

        setupSystemUi()
        setupWindowInsets()
        loadThemePreference()
        applyKeepScreenOn(
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_KEEP_SCREEN_ON, false)
        )

        currentPath = intent.extraPath
        externalUri = intent.data

        if (currentPath == null && externalUri == null) {
            Toast.makeText(this, R.string.pdf_error_open, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        binding.btnOpenExternal.setOnClickListener { openExternal() }
        setupReadAloudBar()
        if (BuildConfig.DEBUG) {
            androidx.core.content.ContextCompat.registerReceiver(
                this, demoGestureReceiver,
                android.content.IntentFilter("me.zhanghai.android.files.action.PDF_DEMO"),
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED
            )
        }

        initPdfDocument()
    }

    private fun setupSystemUi() {
        systemUiHelper = SystemUiHelper(
            this, SystemUiHelper.LEVEL_IMMERSIVE, SystemUiHelper.FLAG_IMMERSIVE_STICKY
        ) { visible: Boolean ->
            binding.appBarLayout.animate()
                .alpha(if (visible) 1f else 0f)
                .translationY(if (visible) 0f else -binding.appBarLayout.bottom.toFloat())
                .setDuration(mediumAnimTime.toLong())
                .setInterpolator(FastOutSlowInInterpolator())
                .start()
        }
        systemUiHelper.show()
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootView) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val cutouts = insets.getInsets(WindowInsetsCompat.Type.displayCutout())

            val statusBarHeight = maxOf(statusBars.top, cutouts.top)
            val navBarHeight = navBars.bottom
            val leftInset = maxOf(navBars.left, cutouts.left)
            val rightInset = maxOf(navBars.right, cutouts.right)
            val barPadding = (12 * resources.displayMetrics.density).toInt()

            binding.appBarLayout.setPadding(leftInset, statusBarHeight, rightInset, 0)
            binding.readAloudBar.root.setPadding(
                leftInset + barPadding, barPadding / 2, rightInset + barPadding, navBarHeight + barPadding
            )

            // Tall enough for the title and the page subtitle (44 dp cut the subtitle in half).
            val actionBarHeight = (56 * resources.displayMetrics.density).toInt()
            binding.recyclerView.setPadding(leftInset, statusBarHeight + actionBarHeight, rightInset, navBarHeight)

            val badgeMargin = (16 * resources.displayMetrics.density).toInt() + navBarHeight
            (binding.pageBadge.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                if (lp.bottomMargin != badgeMargin) {
                    lp.bottomMargin = badgeMargin
                    binding.pageBadge.layoutParams = lp
                }
            }
            insets
        }
    }

    private fun loadThemePreference() {
        val sp = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val themeName = sp.getString(KEY_THEME, PdfReadingTheme.DAY.name)
        currentTheme = try {
            PdfReadingTheme.valueOf(themeName ?: PdfReadingTheme.DAY.name)
        } catch (e: Exception) {
            PdfReadingTheme.DAY
        }
        applyTheme(currentTheme, savePref = false)
    }

    private fun initPdfDocument() {
        binding.progressLoading.visibility = View.VISIBLE
        binding.errorLayout.visibility = View.GONE
        binding.recyclerView.visibility = View.GONE

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val path = currentPath
                val uri = externalUri

                var resolvedFile: File? = null
                var pfdToOpen: ParcelFileDescriptor? = null

                if (path != null) {
                    fileName = path.fileName.toString()
                    filePathString = path.toUri().toString()
                    fileSize = try { path.size() } catch (e: Exception) { 0L }

                    if (path.isLinuxPath && !path.isArchivePath) {
                        resolvedFile = path.toFile()
                    } else {
                        // Remote, archive or virtual path - stream into cached temp file
                        val temp = File(cacheDir, "pdf_view_${System.currentTimeMillis()}.pdf")
                        path.newInputStream().use { input ->
                            FileOutputStream(temp).use { output ->
                                input.copyTo(output)
                            }
                        }
                        tempFile = temp
                        resolvedFile = temp
                    }
                } else if (uri != null) {
                    fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
                    filePathString = uri.toString()

                    if (uri.scheme == "file") {
                        resolvedFile = uri.path?.let { File(it) }
                    } else {
                        val cr = contentResolver
                        try {
                            pfdToOpen = cr.openFileDescriptor(uri, "r")
                        } catch (e: Exception) {
                            // Fallback: copy stream to temp file
                            val temp = File(cacheDir, "pdf_view_${System.currentTimeMillis()}.pdf")
                            cr.openInputStream(uri)?.use { input ->
                                FileOutputStream(temp).use { output ->
                                    input.copyTo(output)
                                }
                            }
                            tempFile = temp
                            resolvedFile = temp
                        }
                    }
                }

                localFile = resolvedFile
                if (fileSize == 0L && resolvedFile != null && resolvedFile.exists()) {
                    fileSize = resolvedFile.length()
                }

                val engineResult = if (pfdToOpen != null) {
                    PdfDocumentEngine.open(pfdToOpen)
                } else if (resolvedFile != null) {
                    PdfDocumentEngine.open(resolvedFile)
                } else {
                    Result.failure(IllegalArgumentException("No file source available"))
                }

                withContext(Dispatchers.Main) {
                    if (!isUiAlive) {
                        engineResult.onSuccess { it.close() }
                        return@withContext
                    }
                    binding.progressLoading.visibility = View.GONE
                    engineResult.onSuccess { engine ->
                        onEngineLoaded(engine)
                    }.onFailure { error ->
                        showError(error)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    if (!isUiAlive) return@withContext
                    binding.progressLoading.visibility = View.GONE
                    showError(e)
                }
            }
        }
    }

    private fun onEngineLoaded(engine: PdfDocumentEngine) {
        pdfEngine = engine
        totalPages = engine.pageCount

        if (totalPages <= 0) {
            binding.tvErrorMessage.setText(R.string.pdf_error_open)
            binding.errorLayout.visibility = View.VISIBLE
            return
        }

        binding.toolbar.title = fileName
        updatePageIndicator(1)
        resumeKey = PdfResumeStore.keyFor(filePathString, fileSize)

        val density = resources.displayMetrics.density
        val renderScale = density.coerceIn(1.5f, 3.2f)

        adapter = PdfPageAdapter(
            pdfEngine = engine,
            coroutineScope = lifecycleScope,
            renderScale = renderScale,
            onPageTapListener = { systemUiHelper.toggle() }
        ).apply {
            setTheme(currentTheme)
        }

        binding.recyclerView.apply {
            visibility = View.VISIBLE
            // The whole document zooms (pinch / double tap); pages are rendered again for the
            // zoom once it settles so the text stays sharp.
            zoomEnabled = !isPagedMode
            onSingleTap = { systemUiHelper.toggle() }
            onZoomSettled = { zoom -> onDocumentZoomChanged(zoom) }
            layoutManager = LinearLayoutManager(this@PdfViewerActivity, RecyclerView.VERTICAL, false)
            adapter = this@PdfViewerActivity.adapter
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    val lm = rv.layoutManager as? LinearLayoutManager ?: return
                    val pos = lm.findFirstVisibleItemPosition()
                    if (pos != RecyclerView.NO_POSITION) {
                        val pageNum = pos + 1
                        currentPage = pageNum
                        updatePageIndicator(pageNum)
                        showPageBadge(pageNum)
                    }
                }
            })
            // Page heights follow the list's real width. On rotation the width changes after
            // onConfigurationChanged, so reading it there kept the portrait heights and the
            // landscape pages were stretched (user report).
            addOnLayoutChangeListener { view, left, _, right, _, _, _, _, _ ->
                val pageAdapter = this@PdfViewerActivity.adapter ?: return@addOnLayoutChangeListener
                // The width the pages really get: in landscape the list keeps a side padding
                // for the navigation bar.
                val width = right - left - view.paddingLeft - view.paddingRight
                if (width <= 0 || width == pageAdapter.containerWidth) return@addOnLayoutChangeListener
                val hadWidth = pageAdapter.containerWidth > 0
                pageAdapter.containerWidth = width
                val lm = (view as RecyclerView).layoutManager as? LinearLayoutManager
                val page = lm?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
                view.post {
                    pageAdapter.notifyDataSetChanged()
                    if (hadWidth && page != RecyclerView.NO_POSITION) lm?.scrollToPositionWithOffset(page, 0)
                    if (BuildConfig.DEBUG) android.util.Log.i("OMPdf", "container width=$width page=$page")
                }
            }
        }
        restoreLastPage()
    }

    /**
     * Pages really on screen. Zoomed in, the list still lays out pages for its whole height but
     * shows only part of it: only those under the zoomed window get the sharp (large) render.
     */
    private fun visibleRange(): IntRange? {
        val list = binding.recyclerView
        val scale = list.scale
        val top = -list.translationY / scale
        val bottom = top + list.height / scale
        var first = Int.MAX_VALUE
        var last = -1
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child.bottom > top && child.top < bottom) {
                val position = list.getChildAdapterPosition(child)
                if (position == RecyclerView.NO_POSITION) continue
                first = minOf(first, position)
                last = maxOf(last, position)
            }
        }
        return if (last < 0) null else first..last
    }

    private fun onDocumentZoomChanged(zoom: Float) {
        val range = visibleRange() ?: return
        adapter?.onZoomChanged(zoom, range.first, range.last)
        if (BuildConfig.DEBUG) {
            android.util.Log.i(
                "OMPdf", "zoom=" + String.format(java.util.Locale.ROOT, "%.2f", zoom) +
                    " tier=" + (adapter?.qualityTier ?: 0) + " visible=" + range
            )
        }
    }

    /**
     * Debug builds only, for the emulator checks (adb cannot pinch): plays a real two-finger
     * pinch or a double tap through the window, so the same gesture code as on a phone runs.
     */
    private fun runDemoGesture(gesture: String) {
        if (!BuildConfig.DEBUG) return
        val list = binding.recyclerView
        // From the parent: the list's own location moves with its zoom translation.
        val parent = list.parent as View
        val location = IntArray(2).also { parent.getLocationOnScreen(it) }
        val cx = location[0] + list.left + list.width / 2f
        val cy = location[1] + list.top + list.height / 2f
        val root = window.decorView
        val rootLocation = IntArray(2).also { root.getLocationOnScreen(it) }
        val ox = cx - rootLocation[0]
        val oy = cy - rootLocation[1]
        val down = android.os.SystemClock.uptimeMillis()
        var time = down
        // Offsets from the center along the vertical axis (room for a wide pinch).
        fun send(action: Int, ys: FloatArray) {
            val props = Array(ys.size) { i ->
                MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER }
            }
            val coords = Array(ys.size) { i ->
                MotionEvent.PointerCoords().apply { x = ox; y = oy + ys[i]; pressure = 1f; size = 1f }
            }
            val event = MotionEvent.obtain(
                down, time, action, ys.size, props, coords, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0
            )
            root.dispatchTouchEvent(event)
            event.recycle()
        }
        when (gesture) {
            "pinch" -> {
                val density = resources.displayMetrics.density
                val start = 120f * density
                val end = minOf(start * 2.8f, list.height * 0.45f)
                send(MotionEvent.ACTION_DOWN, floatArrayOf(-start))
                time += 10
                send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), floatArrayOf(-start, start))
                for (step in 1..12) {
                    time += 16
                    val d = start + (end - start) * step / 12
                    send(MotionEvent.ACTION_MOVE, floatArrayOf(-d, d))
                }
                time += 16
                send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), floatArrayOf(-end, end))
                time += 10
                send(MotionEvent.ACTION_UP, floatArrayOf(-end))
            }
            "double_tap" -> {
                send(MotionEvent.ACTION_DOWN, floatArrayOf(0f)); time += 50
                send(MotionEvent.ACTION_UP, floatArrayOf(0f)); time += 120
                send(MotionEvent.ACTION_DOWN, floatArrayOf(0f)); time += 50
                send(MotionEvent.ACTION_UP, floatArrayOf(0f))
            }
        }
    }

    // Debug builds only (test hook; any app could send it).
    private val demoGestureReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val gesture = intent.getStringExtra("gesture") ?: return
            binding.recyclerView.postDelayed({ if (isUiAlive) runDemoGesture(gesture) }, 300)
        }
    }

    /** Reopens each PDF at the page it was left, with a way back to page 1. */
    private fun restoreLastPage() {
        val key = resumeKey ?: return
        val page = PdfResumeStore(this).get(key) ?: return
        if (page < 2 || page > totalPages) return
        currentPage = page
        updatePageIndicator(page)
        (binding.recyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(page - 1, 0)
        Snackbar.make(binding.root, getString(R.string.om_pdf_resumed_at, page), Snackbar.LENGTH_LONG)
            .setAction(R.string.om_pdf_from_start) { jumpToPage(1) }
            .show()
    }

    private fun saveLastPage() {
        val key = resumeKey ?: return
        if (totalPages <= 0) return
        PdfResumeStore(this).put(key, currentPage, totalPages)
    }

    private fun applyKeepScreenOn(on: Boolean) {
        if (on) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onPause() {
        super.onPause()
        saveLastPage()
    }

    private fun showError(error: Throwable) {
        binding.errorLayout.visibility = View.VISIBLE
        binding.recyclerView.visibility = View.GONE
        if (error is SecurityException) {
            binding.tvErrorMessage.setText(R.string.pdf_error_encrypted)
        } else {
            binding.tvErrorMessage.setText(R.string.pdf_error_open)
        }
    }

    private fun updatePageIndicator(page: Int) {
        if (totalPages > 0) {
            binding.toolbar.subtitle = getString(R.string.pdf_page_indicator_format, page, totalPages)
        }
    }

    private fun showPageBadge(page: Int) {
        if (totalPages <= 0) return
        binding.pageBadge.text = getString(R.string.pdf_page_badge_format, page, totalPages)
        if (binding.pageBadge.visibility != View.VISIBLE) {
            binding.pageBadge.visibility = View.VISIBLE
            binding.pageBadge.animate().alpha(1f).setDuration(150).start()
        }
        hideBadgeRunnable?.let { badgeHandler.removeCallbacks(it) }
        val r = Runnable {
            binding.pageBadge.animate()
                .alpha(0f)
                .setDuration(250)
                .withEndAction { binding.pageBadge.visibility = View.GONE }
                .start()
        }
        hideBadgeRunnable = r
        badgeHandler.postDelayed(r, 1500)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.pdf_viewer_menu, menu)
        updateMenuThemeIcon(menu.findItem(R.id.action_theme))
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val viewModeItem = menu.findItem(R.id.action_view_mode)
        if (viewModeItem != null) {
            viewModeItem.title = if (isPagedMode) {
                getString(R.string.pdf_view_continuous)
            } else {
                getString(R.string.pdf_view_paged)
            }
        }
        updateMenuThemeIcon(menu.findItem(R.id.action_theme))
        menu.findItem(R.id.action_keep_screen_on)?.isChecked =
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_KEEP_SCREEN_ON, false)
        return super.onPrepareOptionsMenu(menu)
    }

    private fun updateMenuThemeIcon(item: MenuItem?) {
        if (item == null) return
        when (currentTheme) {
            PdfReadingTheme.NIGHT -> item.setIcon(R.drawable.ic_day_mode_24dp)
            else -> item.setIcon(R.drawable.ic_night_mode_24dp)
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_theme -> {
                showThemeSelectionDialog()
                return true
            }
            R.id.action_copy_text -> {
                showCopyPageTextDialog()
                return true
            }
            R.id.action_read_aloud -> {
                startReadAloud()
                return true
            }
            R.id.action_jump_page -> {
                showJumpToPageDialog()
                return true
            }
            R.id.action_view_mode -> {
                toggleViewMode()
                return true
            }
            R.id.action_keep_screen_on -> {
                val on = !item.isChecked
                item.isChecked = on
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_KEEP_SCREEN_ON, on).apply()
                applyKeepScreenOn(on)
                return true
            }
            R.id.action_info -> {
                showDocumentInfoDialog()
                return true
            }
            R.id.action_share -> {
                shareDocument()
                return true
            }
            R.id.action_open_location -> {
                openLocationInExplorer()
                return true
            }
            R.id.action_open_external -> {
                openExternal()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    private fun showCopyPageTextDialog() {
        val engine = pdfEngine ?: return
        if (totalPages <= 0) return
        val targetPage = currentPage.coerceIn(1, totalPages)
        val total = totalPages
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { engine.extractPageText(targetPage - 1) }
            if (!isUiAlive) return@launch
            if (text.isBlank()) {
                Toast.makeText(this@PdfViewerActivity, R.string.om_pdf_no_text_on_page, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val pad = (20 * resources.displayMetrics.density).toInt()
            val textView = TextView(this@PdfViewerActivity).apply {
                setTextIsSelectable(true)
                textSize = 14f
                setPadding(pad, pad / 2, pad, pad / 2)
                setText(text)
            }
            val scroll = android.widget.ScrollView(this@PdfViewerActivity).apply { addView(textView) }
            val builder = MaterialAlertDialogBuilder(this@PdfViewerActivity)
                .setTitle(getString(R.string.pdf_page_indicator_format, targetPage, total))
                .setView(scroll)
                .setPositiveButton(R.string.om_pdf_copy_page) { _, _ ->
                    clipboardManager.copyText(text, this@PdfViewerActivity)
                    if (BuildConfig.DEBUG) {
                        android.util.Log.i("OMPdf", "copied chars=${text.length} page=$targetPage")
                    }
                }
                .setNegativeButton(R.string.close, null)
            if (total in 2..150) {
                builder.setNeutralButton(R.string.om_pdf_copy_all_pages) { _, _ ->
                    copyAllPagesText(engine, total)
                }
            }
            builder.show()
        }
    }

    private fun copyAllPagesText(engine: PdfDocumentEngine, pagesCount: Int) {
        lifecycleScope.launch {
            val allText = withContext(Dispatchers.IO) {
                val sb = StringBuilder()
                for (i in 0 until pagesCount) {
                    val pageText = engine.extractPageText(i)
                    if (pageText.isNotBlank()) {
                        if (sb.isNotEmpty()) sb.append("\n\n")
                        sb.append("--- ")
                            .append(getString(R.string.pdf_page_indicator_format, i + 1, pagesCount))
                            .append(" ---\n")
                            .append(pageText)
                    }
                }
                sb.toString()
            }
            if (!isUiAlive) return@launch
            if (allText.isBlank()) {
                Toast.makeText(this@PdfViewerActivity, R.string.om_pdf_no_text_on_page, Toast.LENGTH_SHORT).show()
            } else {
                clipboardManager.copyText(allText, this@PdfViewerActivity)
                if (BuildConfig.DEBUG) {
                    android.util.Log.i("OMPdf", "copied all chars=${allText.length} pages=$pagesCount")
                }
            }
        }
    }

    private fun openLocationInExplorer() {
        lifecycleScope.launch {
            try {
                val ok = SmartUriPathResolver.locateCurrentOrIncomingInExplorer(
                    this@PdfViewerActivity,
                    intent,
                    currentPath
                )
                if (!isUiAlive) return@launch
                if (ok) {
                    finish()
                } else {
                    Toast.makeText(this@PdfViewerActivity, R.string.om_smart_open_error, Toast.LENGTH_SHORT).show()
                }
            } catch (_: Throwable) {
                if (isUiAlive) {
                    Toast.makeText(this@PdfViewerActivity, R.string.om_smart_open_error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showThemeSelectionDialog() {
        val themes = arrayOf(
            getString(R.string.pdf_theme_day),
            getString(R.string.pdf_theme_night),
            getString(R.string.pdf_theme_sepia)
        )
        val currentIndex = when (currentTheme) {
            PdfReadingTheme.DAY -> 0
            PdfReadingTheme.NIGHT -> 1
            PdfReadingTheme.SEPIA -> 2
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pdf_menu_theme)
            .setSingleChoiceItems(themes, currentIndex) { dialog, which ->
                val selected = when (which) {
                    1 -> PdfReadingTheme.NIGHT
                    2 -> PdfReadingTheme.SEPIA
                    else -> PdfReadingTheme.DAY
                }
                applyTheme(selected, savePref = true)
                invalidateOptionsMenu()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyTheme(theme: PdfReadingTheme, savePref: Boolean = true) {
        currentTheme = theme
        binding.rootView.setBackgroundColor(theme.backgroundColor)
        adapter?.setTheme(theme)
        if (savePref) {
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_THEME, theme.name)
                .apply()
        }
    }

    private fun toggleViewMode() {
        if (totalPages <= 0) return
        isPagedMode = !isPagedMode
        val targetPos = (currentPage - 1).coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        // Paged mode zooms each page by itself; the document zoom goes back to normal.
        binding.recyclerView.zoomEnabled = !isPagedMode
        adapter?.onZoomChanged(1f, -1, -1)

        if (isPagedMode) {
            binding.recyclerView.layoutManager = LinearLayoutManager(
                this, RecyclerView.HORIZONTAL, false
            )
            try {
                snapHelper.attachToRecyclerView(binding.recyclerView)
            } catch (e: Exception) {
                // Already attached
            }
            adapter?.setPagedMode(true)
        } else {
            snapHelper.attachToRecyclerView(null)
            binding.recyclerView.layoutManager = LinearLayoutManager(
                this, RecyclerView.VERTICAL, false
            )
            adapter?.setPagedMode(false)
        }
        binding.recyclerView.scrollToPosition(targetPos)
        invalidateOptionsMenu()
    }

    private fun showJumpToPageDialog() {
        if (totalPages <= 0) return
        val dialogView = layoutInflater.inflate(R.layout.dialog_pdf_jump_page, null)
        val tvPrompt = dialogView.findViewById<TextView>(R.id.tvJumpPrompt)
        val etPage = dialogView.findViewById<TextInputEditText>(R.id.etPageNumber)
        val btnFirst = dialogView.findViewById<Button>(R.id.btnJumpFirst)
        val btnLast = dialogView.findViewById<Button>(R.id.btnJumpLast)

        tvPrompt.text = getString(R.string.pdf_jump_prompt, totalPages)
        etPage.setText(currentPage.toString())
        etPage.setSelection(etPage.text?.length ?: 0)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pdf_menu_jump_page)
            .setView(dialogView)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val target = etPage.text?.toString()?.toIntOrNull()
                if (target != null && target in 1..totalPages) {
                    jumpToPage(target)
                } else {
                    Toast.makeText(
                        this,
                        getString(R.string.pdf_invalid_page_number, totalPages),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        etPage.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                val target = etPage.text?.toString()?.toIntOrNull()
                if (target != null && target in 1..totalPages) {
                    jumpToPage(target)
                    dialog.dismiss()
                    true
                } else {
                    false
                }
            } else {
                false
            }
        }

        btnFirst.setOnClickListener {
            etPage.setText("1")
            jumpToPage(1)
            dialog.dismiss()
        }

        btnLast.setOnClickListener {
            etPage.setText(totalPages.toString())
            jumpToPage(totalPages)
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun jumpToPage(page: Int) {
        val targetPos = (page - 1).coerceIn(0, totalPages - 1)
        val lm = binding.recyclerView.layoutManager as? LinearLayoutManager
        if (lm != null) {
            lm.scrollToPositionWithOffset(targetPos, 0)
        } else {
            binding.recyclerView.scrollToPosition(targetPos)
        }
        currentPage = page
        updatePageIndicator(page)
        showPageBadge(page)
    }

    private fun showDocumentInfoDialog() {
        val sb = StringBuilder().apply {
            append("• ").append(getString(R.string.pdf_info_filename)).append(": ").append(fileName).append("\n\n")
            append("• ").append(getString(R.string.pdf_info_pages)).append(": ").append(totalPages).append("\n\n")
            if (fileSize > 0) {
                val formatted = Formatter.formatFileSize(this@PdfViewerActivity, fileSize)
                val exact = String.format("%,d", fileSize)
                append("• ").append(getString(R.string.pdf_info_size)).append(": ").append(formatted)
                    .append(" (").append(exact).append(" bytes)\n\n")
            }
            if (filePathString.isNotEmpty()) {
                append("• ").append(getString(R.string.pdf_info_path)).append(": ").append(filePathString)
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pdf_menu_info)
            .setMessage(sb.toString())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun shareDocument() {
        val path = currentPath
        if (path != null) {
            try {
                val intent = path.fileProviderUri.createSendStreamIntent(MimeType.PDF)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivitySafe(intent)
                return
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        val file = localFile ?: tempFile
        if (file != null && file.exists()) {
            try {
                val uri = Paths.get(file.absolutePath).fileProviderUri
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivitySafe(Intent.createChooser(intent, getString(R.string.share)))
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, R.string.om_smart_open_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openExternal() {
        val path = currentPath
        if (path != null) {
            try {
                val intent = path.fileProviderUri.createViewIntent(MimeType.PDF)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .withChooser()
                    .excludingOpenManager()
                startActivitySafe(intent)
                return
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        val file = localFile ?: tempFile
        if (file != null && file.exists()) {
            try {
                val uri = Paths.get(file.absolutePath).fileProviderUri
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/pdf")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivitySafe(
                    Intent.createChooser(intent, getString(R.string.file_item_action_open_with)).excludingOpenManager()
                )
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, R.string.om_smart_open_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** "Open with another app" must not offer OpenManager's own "View PDF" entry. */
    private fun Intent.excludingOpenManager(): Intent = putExtra(
        Intent.EXTRA_EXCLUDE_COMPONENTS,
        arrayOf(
            android.content.ComponentName(
                this@PdfViewerActivity, me.zhanghai.android.files.filelist.SmartOpenActivity::class.java
            )
        )
    )

    // --- Reading aloud ---

    private fun setupReadAloudBar() {
        val bar = binding.readAloudBar
        bar.readAloudPlayPause.setOnClickListener { toggleReadAloud() }
        bar.readAloudPrevious.setOnClickListener { moveReadAloud(-1) }
        bar.readAloudNext.setOnClickListener { moveReadAloud(1) }
        bar.readAloudSpeed.text = ReadAloudPlayer.rateLabel(ReadAloudPlayer.savedRate(this))
        bar.readAloudSpeed.setOnClickListener {
            val player = readAloud ?: return@setOnClickListener
            val rate = ReadAloudPlayer.nextRate(player.rate)
            player.changeRate(rate)
            ReadAloudPlayer.save(this, rate, player.enginePackage)
            bar.readAloudSpeed.text = ReadAloudPlayer.rateLabel(rate)
        }
        bar.readAloudEngine.setOnClickListener { showEngineDialog() }
        bar.readAloudClose.setOnClickListener { closeReadAloud() }
    }

    private fun startReadAloud() {
        if (pdfEngine == null || totalPages <= 0) return
        if (readAloud == null) {
            readAloud = ReadAloudPlayer(
                this, ReadAloudPlayer.savedEngine(this), ReadAloudPlayer.savedRate(this), readAloudCallback
            )
        }
        binding.readAloudBar.root.visibility = View.VISIBLE
        if (readAloudPlaying) return
        readAloudPlaying = true
        readAloudSpokeText = false
        readAloudPage = currentPage - 1
        updateReadAloudUi()
        speakPage(currentPage - 1, 1)
    }

    private val readAloudCallback = object : ReadAloudPlayer.Callback {
        override fun onReadAloudReady() {
            if (readAloudPlaying) readAloud?.resume()
        }

        override fun onReadAloudUnavailable() {
            Toast.makeText(this@PdfViewerActivity, R.string.om_tts_no_engine, Toast.LENGTH_LONG).show()
            readAloudPlaying = false
            updateReadAloudUi()
        }

        override fun onReadAloudUnitDone(unit: Int) {
            if (readAloudPlaying && unit == readAloudPage) speakPage(unit + 1, 1)
        }
    }

    /**
     * Shows page [index] and, while playing, speaks its text. Pages without text (scans) are
     * skipped in [direction]; a PDF without any is only images, which is said once.
     */
    private fun speakPage(index: Int, direction: Int) {
        val engine = pdfEngine ?: return
        readAloudJob?.cancel()
        readAloudJob = lifecycleScope.launch {
            var page = index
            var paragraphs: List<String> = emptyList()
            var checked = 0
            while (page in 0 until totalPages && checked < MAX_EMPTY_PAGES) {
                val text = withContext(Dispatchers.IO) { engine.extractPageText(page) }
                paragraphs = ReadAloudText.paragraphs(text)
                if (paragraphs.isNotEmpty()) break
                page += direction
                checked++
            }
            if (BuildConfig.DEBUG) {
                android.util.Log.i("OMPdf", "read aloud from=$index page=$page paragraphs=${paragraphs.size} checked=$checked")
            }
            if (!isUiAlive) return@launch
            if (paragraphs.isEmpty()) {
                readAloudPlaying = false
                readAloud?.stop()
                updateReadAloudUi()
                val atEnd = readAloudSpokeText && (page >= totalPages || page < 0)
                Toast.makeText(
                    this@PdfViewerActivity,
                    if (atEnd) R.string.om_tts_finished else R.string.om_tts_pdf_no_text,
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            readAloudPage = page
            if (currentPage != page + 1) jumpToPage(page + 1)
            updateReadAloudUi()
            val player = readAloud ?: return@launch
            if (!readAloudPlaying) {
                player.stop()
                return@launch
            }
            if (!readAloudLanguageKnown) {
                readAloudLanguage = ReadAloudText.languageTag(paragraphs.joinToString(" "))
                readAloudLanguageKnown = true
            }
            readAloudSpokeText = true
            player.speak(page, paragraphs.flatMap { ReadAloudText.chunks(it) }, 0, readAloudLanguage)
        }
    }

    private fun toggleReadAloud() {
        val player = readAloud ?: return
        if (readAloudPlaying) {
            readAloudPlaying = false
            readAloudJob?.cancel()
            player.pause()
        } else {
            readAloudPlaying = true
            // Scrolled to another page meanwhile: read from the one on screen.
            if (player.unit == readAloudPage && currentPage == readAloudPage + 1) {
                player.resume()
            } else {
                speakPage(currentPage - 1, 1)
            }
        }
        updateReadAloudUi()
    }

    private fun moveReadAloud(delta: Int) {
        if (totalPages <= 0) return
        val base = if (readAloudPlaying) readAloudPage else currentPage - 1
        val target = (base + delta).coerceIn(0, totalPages - 1)
        if (readAloudPlaying) {
            speakPage(target, delta)
        } else {
            readAloud?.stop()
            readAloudPage = target
            jumpToPage(target + 1)
            updateReadAloudUi()
        }
    }

    private fun closeReadAloud() {
        readAloudPlaying = false
        readAloudJob?.cancel()
        readAloud?.stop()
        binding.readAloudBar.root.visibility = View.GONE
    }

    private fun updateReadAloudUi() {
        val bar = binding.readAloudBar
        bar.readAloudPlayPause.setImageResource(
            if (readAloudPlaying) R.drawable.ic_pause_24dp else R.drawable.ic_play_arrow_24dp
        )
        bar.readAloudPlayPause.contentDescription = getString(
            if (readAloudPlaying) R.string.om_video_pip_pause else R.string.om_video_pip_play
        )
        bar.readAloudStatus.text = if (totalPages > 0) {
            getString(R.string.pdf_page_indicator_format, readAloudPage + 1, totalPages)
        } else {
            ""
        }
    }

    private fun showEngineDialog() {
        val player = readAloud ?: return
        val engines = player.engines()
        if (engines.isEmpty()) {
            Toast.makeText(this, R.string.om_tts_no_engine, Toast.LENGTH_LONG).show()
            return
        }
        val current = player.currentEngine()
        val checked = engines.indexOfFirst { it.first == current }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_tts_engine)
            .setSingleChoiceItems(engines.map { it.second }.toTypedArray(), checked) { dialog, which ->
                val pkg = engines[which].first
                player.changeEngine(pkg)
                ReadAloudPlayer.save(this, player.rate, pkg)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The new page sizes come from the list's layout listener once it has its new width.
    }

    override fun onDestroy() {
        super.onDestroy()
        if (BuildConfig.DEBUG) runCatching { unregisterReceiver(demoGestureReceiver) }
        hideBadgeRunnable?.let { badgeHandler.removeCallbacks(it) }
        readAloudJob?.cancel()
        readAloud?.shutdown()
        readAloud = null
        try {
            pdfEngine?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        pdfEngine = null
        adapter?.clearCache()
        adapter = null
        tempFile?.delete()
        tempFile = null
    }

    companion object {
        private const val PREFS_NAME = "pdf_viewer_prefs"
        private const val KEY_THEME = "reading_theme"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"

        /** Pages without text skipped in a row before the PDF is taken for scanned images. */
        private const val MAX_EMPTY_PAGES = 30

        fun start(context: Context, path: Path) {
            val intent = Intent(context, PdfViewerActivity::class.java).apply {
                extraPath = path
            }
            context.startActivity(intent)
        }
    }
}
