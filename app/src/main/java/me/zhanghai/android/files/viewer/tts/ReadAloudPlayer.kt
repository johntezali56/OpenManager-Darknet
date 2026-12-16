/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.tts

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Reads a document aloud with the speech engine the user picks (ag14378883133075338, a868).
 *
 * The document is read in units (a paragraph of a book, a page of a PDF); each unit is spoken as
 * the pieces [ReadAloudText.chunks] made. The viewer gives one unit at a time and is told when it
 * starts a piece and when the unit is done, to highlight it and give the next one. Callbacks come
 * on the main thread; the ones of a queue that was stopped are dropped.
 */
class ReadAloudPlayer(
    context: Context,
    enginePackage: String?,
    rate: Float,
    private val callback: Callback
) {
    interface Callback {
        /** The engine is ready (also after switching engines). */
        fun onReadAloudReady()

        /** There is no speech engine, or it failed to start. */
        fun onReadAloudUnavailable()

        fun onReadAloudChunkStarted(unit: Int, chunk: Int) {}

        /** The last piece of [unit] was spoken. */
        fun onReadAloudUnitDone(unit: Int)
    }

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var initGeneration = 0

    /** Changes on every new queue and on stop: older engine callbacks are ignored. */
    private var generation = 0

    var isReady = false
        private set

    var isSpeaking = false
        private set

    var enginePackage: String? = enginePackage
        private set

    var rate: Float = rate
        private set

    var unit = -1
        private set

    var chunk = 0
        private set

    private var chunks: List<String> = emptyList()
    private var languageTag: String? = null
    private var appliedLanguageTag: String? = null

    init {
        createEngine()
    }

    private fun createEngine() {
        isReady = false
        appliedLanguageTag = null
        val gen = ++initGeneration
        val listener = TextToSpeech.OnInitListener { status ->
            handler.post { if (gen == initGeneration) onInit(status) }
        }
        tts = try {
            val pkg = enginePackage
            if (pkg.isNullOrEmpty()) TextToSpeech(appContext, listener) else TextToSpeech(appContext, listener, pkg)
        } catch (e: Exception) {
            e.printStackTrace()
            handler.post { callback.onReadAloudUnavailable() }
            null
        }
    }

    private fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            callback.onReadAloudUnavailable()
            return
        }
        isReady = true
        engine.setSpeechRate(rate)
        engine.setOnUtteranceProgressListener(progressListener)
        callback.onReadAloudReady()
    }

    /** The installed speech engines: package name to label. */
    fun engines(): List<Pair<String, String>> =
        runCatching { tts?.engines.orEmpty().map { it.name to (it.label ?: it.name) } }.getOrDefault(emptyList())

    /** The engine in use: the one picked, or the system's default one. */
    fun currentEngine(): String? =
        enginePackage ?: runCatching { tts?.defaultEngine }.getOrNull()

    /** Speaks [unitChunks] of [unitIndex] from [startChunk], dropping whatever was queued. */
    fun speak(unitIndex: Int, unitChunks: List<String>, startChunk: Int = 0, language: String? = languageTag) {
        unit = unitIndex
        chunks = unitChunks
        chunk = startChunk.coerceIn(0, (unitChunks.size - 1).coerceAtLeast(0))
        languageTag = language
        val engine = tts
        if (engine == null || !isReady) return
        val gen = ++generation
        runCatching { engine.stop() }
        applyLanguage(engine, language)
        isSpeaking = true
        if (unitChunks.isEmpty()) {
            handler.post { if (gen == generation) callback.onReadAloudUnitDone(unitIndex) }
            return
        }
        for (i in chunk until unitChunks.size) {
            val mode = if (i == chunk) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(unitChunks[i], mode, Bundle(), "$gen:$unitIndex:$i")
        }
    }

    /** Stops speaking but keeps the place: [resume] starts the current piece again. */
    fun pause() {
        generation++
        isSpeaking = false
        runCatching { tts?.stop() }
    }

    fun resume() {
        if (unit >= 0) speak(unit, chunks, chunk, languageTag)
    }

    fun stop() {
        pause()
        unit = -1
        chunks = emptyList()
        chunk = 0
    }

    fun changeRate(newRate: Float) {
        rate = newRate
        tts?.setSpeechRate(newRate)
        // The queued pieces keep the old rate: start the current one again.
        if (isSpeaking) resume()
    }

    /** Switches to another engine; [Callback.onReadAloudReady] comes when it is up. */
    fun changeEngine(packageName: String?) {
        if (packageName == enginePackage && tts != null) return
        pause()
        runCatching { tts?.shutdown() }
        tts = null
        enginePackage = packageName
        createEngine()
    }

    fun shutdown() {
        generation++
        initGeneration++
        isSpeaking = false
        handler.removeCallbacksAndMessages(null)
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        isReady = false
    }

    private fun applyLanguage(engine: TextToSpeech, tag: String?) {
        if (tag == appliedLanguageTag) return
        runCatching {
            if (tag != null) {
                val locale = Locale.forLanguageTag(tag)
                if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) {
                    engine.language = locale
                }
            } else {
                engine.defaultVoice?.let { engine.voice = it }
            }
        }
        appliedLanguageTag = tag
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val id = parse(utteranceId) ?: return
            handler.post {
                if (id.generation != generation) return@post
                chunk = id.chunk
                callback.onReadAloudChunkStarted(id.unit, id.chunk)
            }
        }

        override fun onDone(utteranceId: String?) {
            finished(utteranceId)
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            // A piece the engine cannot say is skipped instead of stopping the reading.
            finished(utteranceId)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            finished(utteranceId)
        }

        private fun finished(utteranceId: String?) {
            val id = parse(utteranceId) ?: return
            handler.post {
                if (id.generation != generation || id.chunk < chunks.size - 1) return@post
                callback.onReadAloudUnitDone(id.unit)
            }
        }
    }

    private class UtteranceId(val generation: Int, val unit: Int, val chunk: Int)

    private fun parse(utteranceId: String?): UtteranceId? {
        val parts = utteranceId?.split(':') ?: return null
        if (parts.size != 3) return null
        val gen = parts[0].toIntOrNull() ?: return null
        val unitIndex = parts[1].toIntOrNull() ?: return null
        val chunkIndex = parts[2].toIntOrNull() ?: return null
        return UtteranceId(gen, unitIndex, chunkIndex)
    }

    companion object {
        val RATES = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

        private const val PREFS_NAME = "read_aloud"
        private const val KEY_RATE = "rate"
        private const val KEY_ENGINE = "engine"

        fun savedRate(context: Context): Float {
            val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getFloat(KEY_RATE, 1.0f)
            return RATES.firstOrNull { it == saved } ?: 1.0f
        }

        fun savedEngine(context: Context): String? =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_ENGINE, null)

        fun save(context: Context, rate: Float, engine: String?) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putFloat(KEY_RATE, rate)
                .putString(KEY_ENGINE, engine)
                .apply()
        }

        /** The rate after [rate] (cycling back to the first), as the speed button steps through. */
        fun nextRate(rate: Float): Float {
            val index = RATES.indexOfFirst { it == rate }
            return RATES[(index + 1) % RATES.size]
        }

        fun rateLabel(rate: Float): String =
            if (rate == rate.toInt().toFloat()) "${rate.toInt()}.0×" else "${rate}×"
    }
}
