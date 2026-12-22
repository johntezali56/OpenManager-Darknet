/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.vault

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContract
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import me.zhanghai.android.files.BuildConfig
import me.zhanghai.android.files.R
import me.zhanghai.android.files.file.formatBinaryFileSize
import me.zhanghai.android.files.vault.VaultAuth.secure
import java.io.File
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.filelist.FileListActivity
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.createIntent
import me.zhanghai.android.files.util.extraPathList
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import android.util.LruCache
import me.zhanghai.android.files.settings.PerformanceModeManager

/**
 * The vault: its videos with their real names and thumbnails (decrypted in memory only), + to
 * import, tap to play, long press for Export to MP4 / Rename / Delete. Locks (keys wiped) as soon
 * as it leaves the foreground; coming back asks again.
 */
class VaultActivity : VaultBaseActivity() {
    /** A video of the list; its thumbnail is decoded when its row is shown ([thumbCache]). */
    private data class Item(val file: File, val meta: VaultMeta)

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: View
    private lateinit var fab: FloatingActionButton
    private lateinit var progressView: View
    private lateinit var progressText: TextView
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var skipButton: View

    private val items = mutableListOf<Item>()
    private val adapter = Adapter()
    private var authorizing = false
    private var pendingImport: List<Uri>? = null
    private val loadGeneration = AtomicInteger()

    /**
     * Decoded thumbnails by file name (the vault id), at the size of the view mode's cells
     * (RGB_565): about a sixth of the heap, much less with Ultra RAM, never the whole vault.
     * Emptied when the vault locks.
     */
    private val thumbCache = object : LruCache<String, Bitmap>(
        VaultConfig.thumbCacheBytes(Runtime.getRuntime().maxMemory(), PerformanceModeManager.isEnabled)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val thumbScheduler = VaultThumbScheduler<Item>()
    private val thumbDecoder = Executors.newFixedThreadPool(
        if (PerformanceModeManager.isEnabled) 2 else 4
    ) { r -> Thread(r, "om-vault-thumb").apply { priority = Thread.NORM_PRIORITY } }
    private val thumbRetaker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "om-vault-retake").apply { priority = Thread.MIN_PRIORITY }
    }
    private val retakingKeys = Collections.synchronizedSet(HashSet<String>())

    private val onLocked: () -> Unit = { clearItems() }

    private val pickVideos = registerForActivityResult(PickVideosContract()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        pendingImport = uris
        if (VaultSession.isUnlocked) confirmImport()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.vault_activity)
        setSupportActionBar(findViewById<Toolbar>(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setTitle(R.string.om_vault_title)
        recyclerView = findViewById(R.id.recyclerView)
        // A thumbnail arriving must not fade the row out and in.
        (recyclerView.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        emptyView = findViewById(R.id.emptyView)
        fab = findViewById(R.id.fab)
        progressView = findViewById(R.id.progressView)
        progressText = findViewById(R.id.progressText)
        progressBar = findViewById(R.id.progressBar)
        skipButton = findViewById(R.id.skipButton)
        skipButton.setOnClickListener {
            VaultImports.skipCurrent()
            skipButton.isEnabled = false
        }
        applyViewMode()
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    ensureVisibleThumbnailsLoaded()
                }
            }
        })
        fab.setOnClickListener {
            // More videos may join an import that is running (it goes on in the background).
            pickVideos.launch(Unit)
        }
        VaultSession.addLockListener(onLocked)
        VaultImports.addListener(importListener)
    }

    override fun onDestroy() {
        VaultImports.removeListener(importListener)
        VaultSession.removeLockListener(onLocked)
        loadGeneration.incrementAndGet()
        thumbDecoder.shutdownNow()
        thumbRetaker.shutdownNow()
        thumbCache.evictAll()
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        if (!VaultConfig.isSetUp(this) || !VaultConfig.isActive(this)) {
            finish()
            return
        }
        if (VaultSession.isUnlocked) {
            // Also after deleting a video from the player.
            if (items.isEmpty() || items.any { !it.file.exists() }) load()
            return
        }
        clearItems()
        recyclerView.visibility = View.INVISIBLE
        fab.visibility = View.INVISIBLE
        if (authorizing) return
        authorizing = true
        VaultAuth.unlock(this) { ok ->
            authorizing = false
            if (!ok) {
                finish()
                return@unlock
            }
            recyclerView.visibility = View.VISIBLE
            fab.visibility = View.VISIBLE
            load()
            if (pendingImport != null) confirmImport()
        }
    }

    /**
     * List, a grid of thumbnails (2 columns on a phone, more on wider screens), or large thumbnails
     * (1 column on a phone) with nothing but the picture and its quality badge.
     */
    private fun applyViewMode() {
        val widthDp = resources.configuration.screenWidthDp
        viewMode = VaultConfig.viewMode(this)
        recyclerView.layoutManager = when (viewMode) {
            VaultConfig.VIEW_GRID -> GridLayoutManager(this, (widthDp / 180).coerceIn(2, 6))
            VaultConfig.VIEW_LARGE -> GridLayoutManager(this, (widthDp / 400).coerceIn(1, 4))
            else -> LinearLayoutManager(this)
        }
        recyclerView.adapter = adapter
        // Thumbnails are decoded for the cells' width: those of the other mode are dropped.
        val widthPx = resources.displayMetrics.widthPixels
        thumbCellPx = when (viewMode) {
            VaultConfig.VIEW_GRID -> widthPx / (widthDp / 180).coerceIn(2, 6)
            VaultConfig.VIEW_LARGE -> widthPx / (widthDp / 400).coerceIn(1, 4)
            else -> (96 * resources.displayMetrics.density).toInt()
        }
        thumbCache.evictAll()
        if (BuildConfig.DEBUG) Log.i(TAG, "view mode=${viewName(viewMode)}")
    }

    private var viewMode = VaultConfig.VIEW_LIST
    private var thumbCellPx = 0

    private fun viewName(mode: Int) = when (mode) {
        VaultConfig.VIEW_GRID -> "grid"
        VaultConfig.VIEW_LARGE -> "large"
        else -> "list"
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        // The button shows the mode it switches to.
        val (title, icon) = when (VaultConfig.nextViewMode(VaultConfig.viewMode(this))) {
            VaultConfig.VIEW_GRID -> R.string.om_vault_view_grid to R.drawable.ic_vault_grid_24dp
            VaultConfig.VIEW_LARGE -> R.string.om_vault_view_large to R.drawable.ic_vault_large_24dp
            else -> R.string.om_vault_view_list to R.drawable.ic_vault_list_24dp
        }
        menu.add(Menu.NONE, MENU_VIEW, Menu.NONE, title).setIcon(icon)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        menu.add(Menu.NONE, MENU_LOCK, Menu.NONE, R.string.om_vault_lock)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_SETTINGS, Menu.NONE, R.string.om_vault_settings_title)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            finish()
            true
        }
        MENU_VIEW -> {
            VaultConfig.setViewMode(this, VaultConfig.nextViewMode(VaultConfig.viewMode(this)))
            applyViewMode()
            invalidateOptionsMenu()
            true
        }
        MENU_LOCK -> {
            VaultSession.lockScreens()
            finish()
            true
        }
        MENU_SETTINGS -> {
            startActivity(android.content.Intent(this, VaultSettingsActivity::class.java))
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    private fun clearItems() {
        loadGeneration.incrementAndGet()
        // Thumbnails are dropped, not recycled: a row may still draw one this frame.
        thumbCache.evictAll()
        thumbScheduler.clear()
        retakingKeys.clear()
        items.clear()
        stableIds.clear()
        adapter.notifyDataSetChanged()
    }

    /** The list at once (meta only: 1 KB a video); thumbnails come as their rows are shown. */
    private fun load() {
        val generation = loadGeneration.incrementAndGet()
        val dir = VaultConfig.dir(this)
        VaultAuth.background(this, {
            val loaded = mutableListOf<Item>()
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".om4") }.orEmpty()
            files.forEach { f ->
                try {
                    val ref = VaultSession.open(f)
                    try {
                        loaded += Item(f, ref.meta)
                    } finally {
                        ref.close()
                    }
                } catch (e: VaultException) {
                    Log.w(TAG, "skipped ${f.name}: ${e.code}")
                }
            }
            // Bigger thumbnails of videos no longer in the vault.
            val names = files.mapTo(HashSet()) { it.name }
            File(dir, VaultConfig.THUMB_DIR).listFiles()?.forEach { if (it.name !in names) it.delete() }
            loaded.sortByDescending { it.meta.addedMs }
            loaded
        }) { loaded ->
            if (generation != loadGeneration.get() || !VaultSession.isUnlocked) return@background
            items.clear()
            items += loaded
            adapter.notifyDataSetChanged()
            emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            val stale = loaded.filter { it.meta.thumbRule < VaultImporter.THUMB_RULE }
            if (BuildConfig.DEBUG) Log.i(TAG, "list items=${items.size} staleThumbs=${stale.size}")
            retakeOldThumbnails(generation, stale)
        }
    }

    /**
     * Shows [item]'s thumbnail in [holder]. A cached one is set at once, in this frame: no
     * placeholder, no thread, no read or decryption. Otherwise the placeholder shows while it is
     * decoded in the background; the row's previous decode is cancelled if it has not started (the
     * row now shows another video), and the result goes only to the row still bound to it.
     */
    private fun bindThumbnail(holder: Holder, item: Item) {
        val key = item.file.name
        if (holder.boundName != key) cancelThumbnail(holder)
        holder.boundName = key
        val cached = thumbCache.get(key)
        if (cached != null) {
            if (holder.shownBitmap !== cached) {
                holder.thumbnail.setImageBitmap(cached)
                holder.shownBitmap = cached
            }
            return
        }
        holder.thumbnail.setImageBitmap(null)
        holder.shownBitmap = null
        holder.thumbKey = key
        scheduleThumbnail(item)
    }

    private fun scheduleThumbnail(item: Item) {
        if (isDestroyed) return
        val key = item.file.name
        if (thumbCache.get(key) != null) return
        val generation = loadGeneration.get()
        if (!thumbScheduler.enqueue(VaultThumbScheduler.Request(key, item, generation))) return
        thumbDecoder.execute { drainNextThumbnail() }
    }

    private fun drainNextThumbnail() {
        val req = thumbScheduler.pollNext() ?: return
        var bitmap: Bitmap? = null
        var missingThumb = false
        try {
            if (req.generation == loadGeneration.get() && VaultSession.isUnlocked) {
                VaultSession.open(req.payload.file).let { ref ->
                    try {
                        val bytes = ref.thumbnail()
                        if (bytes != null) {
                            bitmap = decodeThumbnail(bytes, thumbCellPx)
                            bytes.fill(0)
                        } else {
                            missingThumb = true
                        }
                    } finally {
                        ref.close()
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            thumbScheduler.complete(req.key)
        }
        runOnUiThread {
            if (req.generation != loadGeneration.get()) return@runOnUiThread
            val decoded = bitmap
            if (decoded != null) {
                showThumbnail(req.key, decoded)
            } else if (missingThumb) {
                enqueueRetakeThumbnail(req.generation, req.payload)
            }
        }
    }

    /** Drops [holder]'s pending decode if it has not started yet (a started one finishes). */
    private fun cancelThumbnail(holder: Holder) {
        val key = holder.thumbKey ?: return
        holder.thumbKey = null
        thumbScheduler.cancelPending(key)
    }

    private fun syncHolderThumbnail(holder: Holder) {
        val key = holder.boundName ?: return
        val cached = thumbCache.get(key)
        if (cached != null) {
            if (holder.shownBitmap !== cached) {
                holder.thumbnail.setImageBitmap(cached)
                holder.shownBitmap = cached
            }
            return
        }
        if (holder.shownBitmap == null) {
            items.firstOrNull { it.file.name == key }?.let { item ->
                holder.thumbKey = key
                scheduleThumbnail(item)
            }
        }
    }

    private fun ensureVisibleThumbnailsLoaded() {
        for (i in 0 until recyclerView.childCount) {
            val holder = recyclerView.getChildViewHolder(recyclerView.getChildAt(i)) as? Holder ?: continue
            syncHolderThumbnail(holder)
        }
    }

    /** Keeps [bitmap] as [key]'s thumbnail and puts it in the row showing it, if any. */
    private fun showThumbnail(key: String, bitmap: Bitmap) {
        thumbCache.put(key, bitmap)
        for (i in 0 until recyclerView.childCount) {
            val holder = recyclerView.getChildViewHolder(recyclerView.getChildAt(i)) as? Holder ?: continue
            if (holder.boundName == key) {
                holder.thumbnail.setImageBitmap(bitmap)
                holder.shownBitmap = bitmap
                if (holder.thumbKey == key) {
                    holder.thumbKey = null
                }
            }
        }
    }

    /**
     * Thumbnails taken by an older rule (a frame from the wrong time, 320 px), or none at all, are
     * taken again (960×540, see [VaultImporter.THUMB_RULE]) one video at a time at min priority,
     * and each row is updated as its new picture is written.
     */
    private fun retakeOldThumbnails(generation: Int, stale: List<Item>) {
        for (item in stale) {
            enqueueRetakeThumbnail(generation, item)
        }
    }

    private fun enqueueRetakeThumbnail(generation: Int, item: Item) {
        val key = item.file.name
        if (!retakingKeys.add(key)) return
        val cellPx = thumbCellPx
        thumbRetaker.execute {
            try {
                if (generation != loadGeneration.get() || !VaultSession.isUnlocked) return@execute
                val (meta, jpeg) = try {
                    VaultImporter.retakeThumbnail(item.file) ?: return@execute
                } catch (e: Exception) {
                    Log.w(TAG, "thumbnail of $key not taken again: $e")
                    return@execute
                }
                val thumb = jpeg?.let { decodeThumbnail(it, cellPx).also { _ -> it.fill(0) } }
                if (BuildConfig.DEBUG) {
                    Log.i(TAG, "thumbnail retaken $key new=${thumb != null} size=${thumb?.width}x${thumb?.height}")
                }
                runOnUiThread {
                    if (generation != loadGeneration.get()) return@runOnUiThread
                    val index = items.indexOfFirst { it.file == item.file }
                    if (index < 0) return@runOnUiThread
                    items[index] = items[index].copy(meta = meta)
                    if (thumb != null) showThumbnail(key, thumb)
                }
            } finally {
                retakingKeys.remove(key)
            }
        }
    }

    private fun confirmImport() {
        val uris = pendingImport ?: return
        pendingImport = null
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val pad = (20 * resources.displayMetrics.density).toInt()
        box.setPadding(pad, pad / 2, pad, 0)
        val deleteOriginals = CheckBox(this)
        deleteOriginals.setText(R.string.om_vault_delete_originals)
        deleteOriginals.isChecked = VaultConfig.deleteOriginals(this)
        box.addView(deleteOriginals)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_vault_import)
            .setMessage(getString(R.string.om_vault_import_count, uris.size))
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ -> startImport(uris, deleteOriginals.isChecked) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .secure()
            .show()
    }

    private fun startImport(uris: List<Uri>, deleteOriginals: Boolean) {
        VaultImportService.cancelDone(this)
        if (VaultImports.enqueue(this, uris, deleteOriginals)) {
            Toast.makeText(this, getString(R.string.om_vault_import_queued, uris.size), Toast.LENGTH_SHORT).show()
        }
    }

    private val importListener = object : VaultImports.Listener {
        override fun onProgress(progress: VaultImports.Progress) {
            if (isDestroyed) return
            progressView.visibility = View.VISIBLE
            val percent = VaultImports.percent(progress)
            progressText.text = VaultImports.describe(this@VaultActivity, progress)
            // Re-encoding a long video takes minutes: say how long, and offer to store it as it is.
            skipButton.visibility = if (progress.canSkip) View.VISIBLE else View.GONE
            skipButton.isEnabled = progress.canSkip
            if (percent < 0) {
                progressBar.isIndeterminate = true
            } else {
                progressBar.isIndeterminate = false
                progressBar.setProgressCompat(percent, true)
            }
        }

        override fun onFinished(result: VaultImporter.Result) {
            if (isDestroyed) return
            progressView.visibility = View.GONE
            skipButton.visibility = View.GONE
            Toast.makeText(this@VaultActivity, VaultImports.doneText(this@VaultActivity, result), Toast.LENGTH_LONG).show()
            if (VaultSession.isUnlocked) load()
        }
    }

    private fun play(item: Item) {
        startActivity(VaultPlayerActivity.intent(this, item.file, item.meta.name))
    }

    private fun showActions(item: Item) {
        val actions = arrayOf(
            getString(R.string.om_vault_export),
            getString(R.string.om_vault_rename),
            getString(R.string.om_vault_delete)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(item.meta.name)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> export(item)
                    1 -> rename(item)
                    2 -> delete(item)
                }
            }
            .create()
            .secure()
            .show()
    }

    private fun exportName(meta: VaultMeta): String {
        val name = meta.name.replace('/', '_').ifBlank { "video.mp4" }
        if (!meta.reencoded || name.endsWith(".mp4", ignoreCase = true)) return name
        return name.substringBeforeLast('.', name) + ".mp4"
    }

    private fun export(item: Item) {
        val name = exportName(item.meta)
        VaultSession.jobStarted()
        val wait = VaultAuth.progress(this)
        VaultAuth.background(this, {
            try {
                exportBlocking(item.file, name)
            } finally {
                VaultSession.jobEnded()
            }
        }) { where ->
            wait.dismiss()
            if (where != null) {
                Toast.makeText(this, getString(R.string.om_vault_exported, where), Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, getString(R.string.om_vault_error, OmVaultNative.Code.IO), Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Decrypts to Download (a path when the app may write there, else MediaStore); the place, or null. */
    private fun exportBlocking(file: File, name: String): String? {
        val ref = try {
            VaultSession.open(file)
        } catch (e: VaultException) {
            return null
        }
        try {
            @Suppress("DEPRECATION")
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (downloads.isDirectory && downloads.canWrite()) {
                var dst = File(downloads, name)
                var n = 1
                while (dst.exists() || File(dst.path + ".part").exists()) {
                    val base = name.substringBeforeLast('.', name)
                    val ext = name.substringAfterLast('.', "")
                    dst = File(downloads, if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext")
                    n++
                }
                return if (ref.export(dst, null) == OmVaultNative.Code.OK) dst.path else null
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            val ok = runCatching {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    val buffer = ByteArray(1 shl 20)
                    var position = 0L
                    while (true) {
                        val n = ref.read(position, buffer, 0, buffer.size)
                        if (n < 0) throw VaultException(-n)
                        if (n == 0) break
                        out.write(buffer, 0, n)
                        position += n
                    }
                    buffer.fill(0)
                }
            }.isSuccess
            if (!ok) {
                contentResolver.delete(uri, null, null)
                return null
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            return "${Environment.DIRECTORY_DOWNLOADS}/$name"
        } finally {
            ref.close()
        }
    }

    private fun rename(item: Item) {
        val edit = EditText(this)
        edit.setText(item.meta.name)
        edit.isSingleLine = true
        val dot = item.meta.name.lastIndexOf('.')
        edit.setSelection(0, if (dot > 0) dot else item.meta.name.length)
        val box = LinearLayout(this)
        val pad = (20 * resources.displayMetrics.density).toInt()
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.om_vault_rename)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val newName = edit.text.toString().trim().take(VaultMeta.MAX_NAME)
                if (newName.isEmpty() || newName == item.meta.name) return@setPositiveButton
                VaultAuth.background(this, {
                    VaultSession.rewriteMeta(item.file, item.meta.copy(name = newName).toJson())
                }) { code ->
                    if (code != OmVaultNative.Code.OK) {
                        Toast.makeText(this, VaultAuth.errorText(this, code), Toast.LENGTH_SHORT).show()
                    }
                    load()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .secure()
            .show()
    }

    private fun delete(item: Item) {
        MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.om_vault_delete_confirm, item.meta.name))
            .setPositiveButton(R.string.om_vault_delete) { _, _ ->
                item.file.delete()
                VaultConfig.thumbFile(item.file).delete()
                load()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .secure()
            .show()
    }

    /** A stable id per video (its file name), so a refreshed list rebinds rows in place. */
    private val stableIds = HashMap<String, Long>()

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        init {
            setHasStableIds(true)
        }

        override fun getItemCount(): Int = items.size

        override fun getItemId(position: Int): Long =
            stableIds.getOrPut(items[position].file.name) { stableIds.size.toLong() }

        override fun onViewAttachedToWindow(holder: Holder) {
            super.onViewAttachedToWindow(holder)
            syncHolderThumbnail(holder)
        }

        override fun onViewRecycled(holder: Holder) {
            cancelThumbnail(holder)
            holder.boundName = null
            holder.shownBitmap = null
        }

        override fun getItemViewType(position: Int): Int = viewMode

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val layout = when (viewType) {
                VaultConfig.VIEW_GRID -> R.layout.vault_grid_item
                VaultConfig.VIEW_LARGE -> R.layout.vault_large_item
                else -> R.layout.vault_item
            }
            return Holder(LayoutInflater.from(parent.context).inflate(layout, parent, false))
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.name?.text = item.meta.name
            holder.details?.let { details ->
                val parts = mutableListOf(formatBinaryFileSize(item.meta.size, short = true))
                if (item.meta.width > 0 && item.meta.height > 0) parts += "${item.meta.width}×${item.meta.height}"
                if (item.meta.codec.isNotEmpty()) parts += item.meta.codec.uppercase()
                details.text = parts.joinToString(" · ")
            }
            holder.duration?.text = formatDuration(item.meta.durationMs)
            holder.duration?.visibility = if (item.meta.durationMs > 0) View.VISIBLE else View.GONE
            holder.quality?.let { badge ->
                val label = VaultConfig.qualityLabel(item.meta.width, item.meta.height)
                badge.text = label
                badge.visibility = if (label != null) View.VISIBLE else View.GONE
            }
            // Large thumbnails show no name: TalkBack still reads it.
            if (holder.name == null) holder.itemView.contentDescription = item.meta.name
            bindThumbnail(holder, item)
            holder.itemView.setOnClickListener { play(item) }
            holder.itemView.setOnLongClickListener {
                showActions(item)
                true
            }
        }
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val thumbnail: ImageView = view.findViewById(R.id.thumbnail)
        val name: TextView? = view.findViewById(R.id.name)
        val details: TextView? = view.findViewById(R.id.details)
        val duration: TextView? = view.findViewById(R.id.duration)
        val quality: TextView? = view.findViewById(R.id.quality)
        var boundName: String? = null
        /** The bitmap set in [thumbnail] (a cached one is not set again on a rebind). */
        var shownBitmap: Bitmap? = null
        var thumbKey: String? = null
    }

    companion object {
        /**
         * [jpeg] decoded in RGB_565 (half the memory; a photo shows no difference) at the
         * smallest power-of-two scale still at least [cellPx] wide.
         */
        fun decodeThumbnail(jpeg: ByteArray, cellPx: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            if (bounds.outWidth <= 0) return null
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
                inSampleSize = VaultConfig.thumbSampleSize(bounds.outWidth, cellPx)
            }
            return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
        }

        private const val TAG = "OMVault"
        private const val MENU_LOCK = 1
        private const val MENU_SETTINGS = 2
        private const val MENU_VIEW = 3

        fun formatDuration(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) {
                "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
            } else {
                "%d:%02d".format(s / 60, s % 60)
            }
        }
    }
}

/**
 * The videos to import, picked in OpenManager's own file list like MT does (all of the storage,
 * the original can be deleted), not in the system picker. Local files come back as file:// so
 * the importer reads and deletes them directly; the rest through OpenManager's provider.
 */
private class PickVideosContract : ActivityResultContract<Unit, List<Uri>>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        FileListActivity::class.createIntent()
            .setAction(Intent.ACTION_OPEN_DOCUMENT)
            .setType("video/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != android.app.Activity.RESULT_OK || intent == null) return emptyList()
        val paths = intent.extraPathList
        if (paths.isNotEmpty()) {
            return paths.map { path ->
                if (path.isLinuxPath) Uri.fromFile(File(path.toString())) else path.fileProviderUri
            }
        }
        // Nothing but URIs (an older picker result): keep what it gave.
        val uris = ArrayList<Uri>()
        intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(uris::add) }
        if (uris.isEmpty()) intent.data?.let(uris::add)
        return uris
    }
}
