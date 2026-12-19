/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import android.content.Context
import android.view.View
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.rosemoe.sora.event.ContentChangeEvent
import me.zhanghai.android.files.BuildConfig
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.ReadAloudBarBinding
import me.zhanghai.android.files.viewer.tts.ReadAloudPlayer
import me.zhanghai.android.files.viewer.tts.ReadAloudText

/**
 * Reads aloud the text in the editor (a TXT book, notes) one paragraph at a time from the line of
 * the cursor, moving the cursor to the paragraph being read, with the same bar as the book and PDF
 * viewers. Paragraphs are lines without a blank one between them; a long run of lines is cut into
 * several so the cursor keeps up with the voice.
 */
class TextReadAloud(
    private val context: Context,
    private val editor: OmCodeEditor,
    private val bar: ReadAloudBarBinding,
    /** Moves the cursor to a line and keeps it on screen. */
    private val reveal: (line: Int) -> Unit,
    private val isAlive: () -> Boolean
) {
    private var player: ReadAloudPlayer? = null
    private var playing = false
    private var paragraph = 0
    private var units: List<IntRange> = emptyList()
    private var unitsStale = true
    private var language: String? = null

    val isOpen: Boolean
        get() = bar.root.visibility == View.VISIBLE

    init {
        bar.readAloudPlayPause.setOnClickListener { toggle() }
        bar.readAloudPrevious.setOnClickListener { move(-1) }
        bar.readAloudNext.setOnClickListener { move(1) }
        bar.readAloudSpeed.text = ReadAloudPlayer.rateLabel(ReadAloudPlayer.savedRate(context))
        bar.readAloudSpeed.setOnClickListener {
            val player = player ?: return@setOnClickListener
            val rate = ReadAloudPlayer.nextRate(player.rate)
            player.changeRate(rate)
            ReadAloudPlayer.save(context, rate, player.enginePackage)
            bar.readAloudSpeed.text = ReadAloudPlayer.rateLabel(rate)
        }
        bar.readAloudEngine.setOnClickListener { showEngineDialog() }
        bar.readAloudClose.setOnClickListener { close() }
        // Typing, a replacement or another file: the paragraphs are found again before the next one.
        editor.subscribeAlways(ContentChangeEvent::class.java) { unitsStale = true }
    }

    fun start() {
        if (isOpen) {
            if (!playing) toggle()
            return
        }
        refreshUnits()
        if (units.isEmpty()) {
            if (BuildConfig.DEBUG) android.util.Log.i(LOG_TAG, "text paragraphs=0")
            Toast.makeText(context, R.string.docx_error_empty, Toast.LENGTH_SHORT).show()
            return
        }
        bar.root.visibility = View.VISIBLE
        if (player == null) {
            player = ReadAloudPlayer(
                context, ReadAloudPlayer.savedEngine(context), ReadAloudPlayer.savedRate(context), callback
            )
        }
        val first = unitAt(editor.cursor.leftLine)
        language = ReadAloudText.languageTag(sample(first))
        if (BuildConfig.DEBUG) {
            android.util.Log.i(LOG_TAG, "text paragraphs=${units.size} first=$first language=$language")
        }
        playing = true
        speakParagraph(first)
    }

    private fun refreshUnits() {
        if (!unitsStale) return
        val content = editor.text
        units = paragraphLines(content.lineCount) { content.getLine(it) }
        unitsStale = false
        paragraph = paragraph.coerceIn(0, (units.size - 1).coerceAtLeast(0))
    }

    /** The paragraph [line] is in, or the next one after it. */
    private fun unitAt(line: Int): Int {
        val i = units.indexOfFirst { line <= it.last }
        return if (i >= 0) i else (units.size - 1).coerceAtLeast(0)
    }

    private fun textOf(index: Int): String {
        val range = units.getOrNull(index) ?: return ""
        val content = editor.text
        val sb = StringBuilder()
        for (line in range) {
            if (line >= content.lineCount) break
            sb.append(content.getLine(line)).append('\n')
        }
        return ReadAloudText.joinLines(sb.toString())
    }

    private fun sample(from: Int): String {
        val sb = StringBuilder()
        var i = from
        while (i < units.size && sb.length < LANGUAGE_SAMPLE_CHARS) sb.append(textOf(i++)).append(' ')
        return sb.toString()
    }

    private val callback = object : ReadAloudPlayer.Callback {
        override fun onReadAloudReady() {
            if (playing) player?.resume()
        }

        override fun onReadAloudUnavailable() {
            Toast.makeText(context, R.string.om_tts_no_engine, Toast.LENGTH_LONG).show()
            playing = false
            updateUi()
        }

        override fun onReadAloudUnitDone(unit: Int) {
            if (playing && unit == paragraph) speakParagraph(unit + 1)
        }
    }

    private fun speakParagraph(index: Int) {
        if (!isAlive()) return
        refreshUnits()
        if (index >= units.size) {
            playing = false
            player?.stop()
            updateUi()
            Toast.makeText(context, R.string.om_tts_finished, Toast.LENGTH_SHORT).show()
            return
        }
        val target = index.coerceAtLeast(0)
        paragraph = target
        updateUi()
        reveal(units[target].first)
        val player = player ?: return
        if (!playing) {
            player.stop()
            return
        }
        player.speak(target, ReadAloudText.chunks(textOf(target)), 0, language)
    }

    private fun toggle() {
        val player = player ?: return
        if (playing) {
            playing = false
            player.pause()
        } else {
            playing = true
            if (player.unit == paragraph && !unitsStale) player.resume() else speakParagraph(paragraph)
        }
        updateUi()
    }

    private fun move(delta: Int) {
        refreshUnits()
        if (units.isEmpty()) return
        val target = (paragraph + delta).coerceIn(0, units.size - 1)
        if (!playing) player?.stop()
        speakParagraph(target)
    }

    fun close() {
        playing = false
        player?.stop()
        bar.root.visibility = View.GONE
    }

    fun shutdown() {
        player?.shutdown()
        player = null
    }

    private fun updateUi() {
        bar.readAloudPlayPause.setImageResource(
            if (playing) R.drawable.ic_pause_24dp else R.drawable.ic_play_arrow_24dp
        )
        bar.readAloudPlayPause.contentDescription = context.getString(
            if (playing) R.string.om_video_pip_pause else R.string.om_video_pip_play
        )
        bar.readAloudStatus.text = if (units.isNotEmpty()) {
            context.getString(R.string.om_tts_paragraph_format, paragraph + 1, units.size)
        } else {
            ""
        }
    }

    private fun showEngineDialog() {
        val player = player ?: return
        val engines = player.engines()
        if (engines.isEmpty()) {
            Toast.makeText(context, R.string.om_tts_no_engine, Toast.LENGTH_LONG).show()
            return
        }
        val current = player.currentEngine()
        val checked = engines.indexOfFirst { it.first == current }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.om_tts_engine)
            .setSingleChoiceItems(engines.map { it.second }.toTypedArray(), checked) { dialog, which ->
                val pkg = engines[which].first
                player.changeEngine(pkg)
                ReadAloudPlayer.save(context, player.rate, pkg)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    companion object {
        /** What the E2E reads to see the paragraphs found (debug builds only). */
        private const val LOG_TAG = "OMTts"
        private const val LANGUAGE_SAMPLE_CHARS = 4000

        /** A run of lines longer than this is read as more than one paragraph. */
        internal const val MAX_PARAGRAPH_CHARS = 1500

        /**
         * The lines of each paragraph: runs of lines with words, split at blank lines, and a run
         * longer than [MAX_PARAGRAPH_CHARS] cut after the line that passes it. Lines without
         * letters or digits ("* * *", "-----") are not read on their own.
         */
        internal fun paragraphLines(lineCount: Int, line: (Int) -> CharSequence): List<IntRange> {
            val out = ArrayList<IntRange>()
            var start = -1
            var chars = 0
            var hasWords = false
            fun flush(end: Int) {
                if (start >= 0 && hasWords) out += start..end
                start = -1
                chars = 0
                hasWords = false
            }
            for (i in 0 until lineCount) {
                val text = line(i)
                if (text.isBlank()) {
                    flush(i - 1)
                    continue
                }
                if (start < 0) start = i
                chars += text.length
                if (!hasWords) hasWords = text.any { it.isLetterOrDigit() }
                if (chars >= MAX_PARAGRAPH_CHARS) flush(i)
            }
            flush(lineCount - 1)
            return out
        }
    }
}
