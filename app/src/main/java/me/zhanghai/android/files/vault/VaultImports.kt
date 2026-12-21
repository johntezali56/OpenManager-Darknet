/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.vault

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateUtils
import java.util.concurrent.CopyOnWriteArraySet
import me.zhanghai.android.files.R
import me.zhanghai.android.files.file.formatBinaryFileSize

/**
 * The vault's import queue, which outlives its screen (user request: leave the vault while a long
 * video is imported, and add more videos meanwhile). One worker imports the queued videos in turn
 * under [VaultImportService]; the vault stays unlocked for it, while its screens ask for the
 * password again (see [VaultSession.screenStopped]).
 */
object VaultImports {
    interface Listener {
        fun onProgress(progress: Progress)
        fun onFinished(result: VaultImporter.Result)
    }

    data class Progress(
        val index: Int,
        val total: Int,
        val step: VaultImporter.Step?,
        /** The re-encode of the current video can be skipped (stored as it is). */
        val canSkip: Boolean,
        val stepStartMs: Long
    )

    private class Entry(val uri: Uri, val deleteOriginal: Boolean)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()
    private val queue = ArrayDeque<Entry>()
    private var worker: Thread? = null
    private var importer: VaultImporter? = null
    private var done = 0
    private var total = 0
    private var imported = 0
    private var failed = 0
    private var saved = 0L
    private var notDeleted = 0

    @Volatile
    var progress: Progress? = null
        private set

    val isRunning: Boolean
        @Synchronized get() = worker != null

    fun addListener(listener: Listener) {
        listeners += listener
        progress?.let(listener::onProgress)
    }

    fun removeListener(listener: Listener) {
        listeners -= listener
    }

    /** Queues [uris]; true when they joined an import already running. */
    fun enqueue(context: Context, uris: List<Uri>, deleteOriginals: Boolean): Boolean {
        val app = context.applicationContext
        synchronized(this) {
            uris.forEach { queue.addLast(Entry(it, deleteOriginals)) }
            total += uris.size
            if (worker != null) return true
            done = 0
            imported = 0
            failed = 0
            saved = 0L
            notDeleted = 0
            importer = VaultImporter(app)
            VaultSession.jobStarted()
            worker = Thread({ run(app) }, "om-vault-import").also { it.start() }
        }
        publish(app, Progress(0, total, null, false, SystemClock.elapsedRealtime()))
        VaultImportService.start(app)
        return false
    }

    fun skipCurrent() {
        synchronized(this) { importer }?.skipCurrent?.set(true)
    }

    /** Stops after the current video; the rest of the queue is dropped. */
    fun cancel() {
        synchronized(this) {
            queue.clear()
            total = done + 1
            importer
        }?.cancelled?.set(true)
    }

    private fun run(context: Context) {
        var stepKey = ""
        var stepStartMs = SystemClock.elapsedRealtime()
        var result: VaultImporter.Result? = null
        try {
            while (true) {
                val (entry, job, index) = synchronized(this) {
                    val job = importer!!
                    val next = queue.removeFirstOrNull()
                    if (next == null || job.cancelled.get()) {
                        // Ends under the same lock a new enqueue takes: nothing queued is lost.
                        result = finish()
                        return
                    }
                    Triple(next, job, done)
                }
                val one = job.importAll(listOf(entry.uri), entry.deleteOriginal) { _, step ->
                    val key = "$index:${step.javaClass.simpleName}"
                    if (key != stepKey) {
                        stepKey = key
                        stepStartMs = SystemClock.elapsedRealtime()
                    }
                    val reencoding = step is VaultImporter.Step.Compressing ||
                        step is VaultImporter.Step.Smoothing
                    val count = synchronized(this) { total }
                    publish(context, Progress(index, count, step, reencoding && !job.skipCurrent.get(), stepStartMs))
                }
                synchronized(this) {
                    done++
                    imported += one.imported
                    failed += one.failed
                    saved += one.savedBytes
                    notDeleted += one.originalsNotDeleted
                }
            }
        } finally {
            val ended = result ?: synchronized(this) { finish() }
            VaultSession.jobEnded()
            mainHandler.post {
                if (!isRunning) {
                    VaultImportService.finished(context, if (listeners.isEmpty()) ended else null)
                }
                listeners.forEach { it.onFinished(ended) }
            }
        }
    }

    /** Called with the lock held. */
    private fun finish(): VaultImporter.Result {
        worker = null
        importer = null
        queue.clear()
        total = 0
        progress = null
        return VaultImporter.Result(imported, failed, saved, notDeleted)
    }

    @Volatile
    private var lastNotifyMs = 0L

    private fun publish(context: Context, value: Progress) {
        val old = progress
        // The encrypter reports every chunk: pass on only what changes what is shown.
        if (old != null && old.index == value.index && old.total == value.total &&
            old.canSkip == value.canSkip && old.step == value.step
        ) {
            return
        }
        progress = value
        mainHandler.post {
            if (progress !== value) return@post
            listeners.forEach { it.onProgress(value) }
            // Android drops notifications updated faster than a few times a second.
            val now = SystemClock.elapsedRealtime()
            if (old?.step?.javaClass != value.step?.javaClass || now - lastNotifyMs >= 1_000) {
                lastNotifyMs = now
                VaultImportService.progress(context, value)
            }
        }
    }

    /** "Importing 1 of 3 · Encrypting 40% · 01:20 left": no file names (the notification shows it). */
    fun describe(context: Context, progress: Progress): String {
        val head = context.getString(R.string.om_vault_importing, progress.index + 1, progress.total)
        val step = progress.step ?: return head
        val (line, percent) = when (step) {
            is VaultImporter.Step.Compressing -> context.getString(R.string.om_vault_compressing, step.percent) to step.percent
            is VaultImporter.Step.Smoothing -> context.getString(R.string.om_vault_smoothing, step.percent) to step.percent
            is VaultImporter.Step.Encrypting -> context.getString(R.string.om_vault_encrypting, step.percent) to step.percent
        }
        val reencoding = step !is VaultImporter.Step.Encrypting
        val left = if (reencoding) timeLeft(context, progress.stepStartMs, percent) else null
        return if (left != null) "$head · $line · $left" else "$head · $line"
    }

    fun percent(progress: Progress): Int = when (val step = progress.step) {
        is VaultImporter.Step.Compressing -> step.percent
        is VaultImporter.Step.Smoothing -> step.percent
        is VaultImporter.Step.Encrypting -> step.percent
        null -> -1
    }

    fun doneText(context: Context, result: VaultImporter.Result): String {
        val message = StringBuilder(
            context.getString(
                R.string.om_vault_import_done, result.imported, result.failed,
                formatBinaryFileSize(result.savedBytes, short = true)
            )
        )
        if (result.originalsNotDeleted > 0) {
            message.append('\n')
                .append(context.getString(R.string.om_vault_originals_not_deleted, result.originalsNotDeleted))
        }
        return message.toString()
    }

    private fun timeLeft(context: Context, startMs: Long, percent: Int): String? {
        val elapsed = SystemClock.elapsedRealtime() - startMs
        if (percent < 2 || elapsed < 3_000) return null
        val leftMs = elapsed * (100 - percent) / percent
        return context.getString(R.string.om_vault_time_left, DateUtils.formatElapsedTime(leftMs / 1000))
    }
}
