/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import me.zhanghai.android.files.provider.archive.isArchiveGone
import me.zhanghai.android.files.provider.archive.outermostArchiveFile
import android.content.Context
import android.os.Parcelable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java8.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.file.AbxXml
import me.zhanghai.android.files.file.AxmlDecoder
import me.zhanghai.android.files.file.NativeAxml
import me.zhanghai.android.files.filejob.FileJobService
import me.zhanghai.android.files.provider.archive.archiveFile
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.exists
import me.zhanghai.android.files.provider.common.getLastModifiedTime
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.common.newOutputStream
import me.zhanghai.android.files.provider.common.size
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.ActionState
import me.zhanghai.android.files.util.DataState
import me.zhanghai.android.files.util.isFinished
import me.zhanghai.android.files.util.isReady
import me.zhanghai.android.files.util.toError
import me.zhanghai.android.files.util.toLoading
import java.io.IOException
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class TextEditorViewModel(file: Path) : ViewModel() {
    private val _file = MutableStateFlow(file)
    val file = _file.asStateFlow()

    /**
     * The file as read, kept until the editor has its own copy of the text (see [releaseLoaded]):
     * a 9 MB file used to sit in memory three times (bytes, String and the editor), ~86 MB.
     */
    class LoadedBytes(bytes: ByteArray) {
        @Volatile
        var bytes: ByteArray? = bytes
    }

    /**
     * The decoded text until the editor has copied it; empty after [releaseLoaded].
     * [longestLine] is measured here, off the main thread: a 20 MB text took the UI thread a
     * long walk before the editor even got it.
     */
    class LoadedText(text: CharSequence, val longestLine: Int = longestLineOf(text)) : CharSequence {
        @Volatile
        var text: CharSequence? = text
            private set
        val isReleased: Boolean get() = text == null
        fun release() { text = null }
        override val length: Int get() = text?.length ?: 0
        override fun get(index: Int): Char = text!![index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            (text ?: "").subSequence(startIndex, endIndex)
        override fun toString(): String = text?.toString() ?: ""
    }

    /** Called once the editor holds the text: drops the bytes and the decoded copy. */
    fun releaseLoaded() {
        (_bytesState.value as? DataState.Success)?.data?.bytes = null
        ((_textState.value as? DataState.Success)?.data as? LoadedText)?.release()
    }

    private val _bytesState = MutableStateFlow<DataState<LoadedBytes>>(DataState.Loading())

    val fileSize = MutableStateFlow(0L)
    val isCrlf = MutableStateFlow(false)
    val syntaxLanguage = MutableStateFlow(SyntaxLanguage.detectFromFileName(file.fileName.toString()))

    var lastLoadedModifiedTime: Long = 0L
        private set
    var lastLoadedFileSize: Long = 0L
        private set
    var isSelfSaving: Boolean = false
        private set

    /**
     * Set when the user chose to read only the first [MAX_FILE_SIZE] of a larger file: the text is
     * then read-only and can never be saved (it would cut the file). Declared before the
     * init block below, which already starts loading.
     */
    val isPartial = MutableStateFlow(false)

    /**
     * A local file over the limit, opened in parts (MT Manager): which part is on screen. Null for
     * a file read whole. Only that part is in memory; saving splices it into the file.
     */
    val page = MutableStateFlow<Page?>(null)

    data class Page(val index: Int, val count: Int, val start: Long, val end: Long, val fileSize: Long, val isWritable: Boolean)

    private var partStarts: LongArray? = null
    private var partStartsKey: Triple<Long, Long, Long>? = null
    private var requestedPart = 0
    private var requestedOffset: Long? = null
    private var requestedLine = 0
    private var lineInPart = 0
    private var longLineKey: Pair<Long, Long>? = null
    private var longLineFound = false

    /** Android Binary XML shown as text: read only, saving would turn it into plain XML. */
    val isAbx = MutableStateFlow(false)

    /** Compiled Android Binary XML (AndroidManifest.xml, res XML) with optional ID2Name toggle. */
    val isAxml = MutableStateFlow(false)
    val axmlId2Name = MutableStateFlow(
        runCatching { TextEditorSettings.isAxmlId2Name(me.zhanghai.android.files.app.application) }
            .getOrDefault(true)
    )
    private var cachedAxmlBytes: ByteArray? = null
    private var cachedArscBytes: ByteArray? = null
    private var cachedArscFile: Path? = null

    fun setAxmlId2Name(enabled: Boolean) {
        if (axmlId2Name.value != enabled) {
            isTextChanged.value = false
            axmlId2Name.value = enabled
        }
    }

    /** The last save written back into an APK/ZIP (the fragment offers to sign an APK). */
    val lastArchiveWrite = MutableStateFlow<me.zhanghai.android.files.provider.archive.ArchiveWriteBack.Result?>(null)

    private var loadJob: Job? = null
    private var reloadJob: Job? = null

    init {
        viewModelScope.launch {
            _file.collectLatest {
                loadJob?.cancel()?.also { loadJob = null }
                reloadJob?.cancel()?.also { reloadJob = null }
                loadJob = launch {
                    mapFileToBytesState(it)
                    if (isActive) {
                        loadJob = null
                    }
                }
            }
        }
    }

    fun reload() {
        viewModelScope.launch {
            loadJob?.cancel()?.also { loadJob = null }
            reloadJob?.cancel()?.also { reloadJob = null }
            reloadJob = launch {
                mapFileToBytesState(_file.value)
                if (isActive) {
                    reloadJob = null
                }
            }
        }
    }

    fun loadPartial() {
        isPartial.value = true
        reload()
    }

    /** Shows part [index] (clamped) of a file opened in parts. */
    fun loadPart(index: Int) {
        requestedPart = index
        reload()
    }

    /**
     * A file opened in parts: shows the part holding file line [line] (1-based); the editor then
     * takes the line's number inside that part from [takeLineInPart].
     */
    fun loadFileLine(line: Int) {
        requestedLine = line
        reload()
    }

    /** The line to reveal in the text just loaded by [loadFileLine], once; 0 if none. */
    fun takeLineInPart(): Int = lineInPart.also { lineInPart = 0 }

    /** Cuts the file again (a new part size) and shows the part holding what is on screen now. */
    fun reloadAtSameOffset() {
        requestedOffset = page.value?.start
        reload()
    }

    /** Opens a file in parts if it is local, readable and over the threshold; null otherwise. */
    private fun readPageIfLarge(file: Path, size: Long, modTime: Long): ByteArray? {
        if (!file.isLinuxPath) return null
        val partSize = TextEditorSettings.getPartSize(me.zhanghai.android.files.app.application)
        val threshold = autoPageThreshold(partSize, maxFileSize)
        if (size <= threshold) return null
        val local = file.toFile()
        if (!local.isFile || !local.canRead()) return null
        // A big binary file (NUL bytes at the start) keeps the HEX editor offer instead.
        if (TextFilePages.looksBinary(local)) return null
        // Ordinary text up to the limit (a 9 MB log) still loads whole, with its real line
        // numbers; only a file with a huge line (minified JSON) opens in parts below the limit.
        if (size <= maxFileSize) {
            val longKey = size to modTime
            if (longLineKey != longKey) {
                longLineFound = TextFilePages.hasLongLine(local, LONG_LINE_PAGE_BYTES)
                longLineKey = longKey
            }
            if (!longLineFound) return null
        }
        val key = Triple(size, modTime, partSize)
        val starts = partStarts?.takeIf { partStartsKey == key } ?: TextFilePages.partStarts(local, partSize).also {
            partStarts = it
            partStartsKey = key
        }
        requestedOffset?.let { offset ->
            requestedPart = starts.indexOfLast { it <= offset }.coerceAtLeast(0)
            requestedOffset = null
        }
        if (requestedLine > 0) {
            // Counted only for a jump (search results, a Smali line): one pass over the file.
            val before = TextFilePages.linesBefore(local, starts)
            val (part, line) = TextFilePages.partOfLine(before, requestedLine)
            requestedPart = part
            lineInPart = line
            requestedLine = 0
        }
        val index = requestedPart.coerceIn(0, starts.size - 1)
        requestedPart = index
        val start = starts[index]
        val end = TextFilePages.partEnd(starts, index, size)
        val writable = local.canWrite() && local.parentFile?.canWrite() == true
        page.value = Page(index, starts.size, start, end, size, writable)
        return TextFilePages.readPart(local, start, end)
    }

    private suspend fun mapFileToBytesState(file: Path) {
        _bytesState.value = _bytesState.value.toLoading()
        try {
            val partial = isPartial.value
            val (bytes, size, modTime) = runInterruptible(Dispatchers.IO) {
                // Inside an archive deleted meanwhile (from the other panel): the archive's listing
                // is still in memory, so its sizes are; say what happened, not "too large".
                if (file.isArchiveGone()) throw ArchiveGoneException(file.outermostArchiveFile.toString())
                val size = file.size()
                val modTime = try {
                    if (file.isLinuxPath) file.toFile().lastModified() else file.getLastModifiedTime().toMillis()
                } catch (_: Throwable) {
                    0L
                }
                // A local file over the limit opens at once, one part at a time.
                val pageBytes = readPageIfLarge(file, size, modTime)
                if (pageBytes == null) {
                    page.value = null
                    // The file loads whole now (it shrank): the jump is to the file line itself.
                    if (requestedLine > 0) {
                        lineInPart = requestedLine
                        requestedLine = 0
                    }
                }
                if (pageBytes == null && size > maxFileSize && !partial) {
                    throw FileTooLargeException(size, maxFileSize)
                }
                // Never read a whole stream blindly: content:// and some root paths report a
                // size of 0 (or a wrong one), and readAllBytes then filled the heap.
                val bytes = pageBytes
                    ?: if (partial && size > maxFileSize) {
                        readHead(file)
                    } else {
                        file.newInputStream().use { readBounded(it, maxFileSize, size) }
                    }
                Triple(bytes, size, modTime)
            }
            fileSize.value = size
            lastLoadedFileSize = size
            lastLoadedModifiedTime = modTime
            currentCoroutineContext().ensureActive()
            _bytesState.value = DataState.Success(LoadedBytes(bytes))
        } catch (e: CancellationException) {
            e.printStackTrace()
        } catch (e: Exception) {
            // The screen shows only the exception's name: the stack goes to the log.
            android.util.Log.w("OMEditor", "Open failed: $file", e)
            _bytesState.value = _bytesState.value.toError(
                if (e !is ArchiveGoneException && file.isArchiveGone()) {
                    ArchiveGoneException(file.outermostArchiveFile.toString())
                } else {
                    e
                }
            )
        } catch (e: OutOfMemoryError) {
            // Said on screen (with the HEX editor and parts offers) instead of closing the app.
            _bytesState.value = _bytesState.value.toError(
                if (file.isArchiveGone()) {
                    ArchiveGoneException(file.outermostArchiveFile.toString())
                } else {
                    FileTooLargeException(fileSize.value.coerceAtLeast(maxFileSize + 1), maxFileSize)
                }
            )
        } catch (e: StackOverflowError) {
            _bytesState.value = _bytesState.value.toError(IOException(e.toString()))
        }
    }

    val encoding = MutableStateFlow<Charset>(StandardCharsets.UTF_8)

    private var isEncodingDetected = false

    private val _textState = MutableStateFlow<DataState<CharSequence>>(DataState.Loading())
    val textState = _textState.asStateFlow()

    init {
        viewModelScope.launch {
            // The editor colors the text itself, so a change of language does not reload it.
            combine(_bytesState, encoding, axmlId2Name) { bytesState, encoding, id2Name ->
                Triple(bytesState, encoding, id2Name)
            }.collectLatest { (bytesState, encoding, id2Name) ->
                when (bytesState) {
                    is DataState.Loading -> _textState.value = _textState.value.toLoading()
                    is DataState.Success -> {
                        // Already handed to the editor and dropped (an encoding/ID2Name change): reuse cached AXML bytes or read again.
                        val data = bytesState.data.bytes ?: cachedAxmlBytes ?: run {
                            reload()
                            return@collectLatest
                        }
                        if (bytesState.data.bytes != null) {
                            if (AxmlDecoder.isAxml(data)) {
                                cachedAxmlBytes = data
                            } else {
                                cachedAxmlBytes = null
                                cachedArscBytes = null
                                cachedArscFile = null
                            }
                        }
                        _textState.value = _textState.value.toLoading()
                        // Once, on the first read: the file's own encoding (a Russian .txt in
                        // Windows-1251 showed only "�"). A later reload or a choice in the menu
                        // keeps the encoding in use.
                        if (!isEncodingDetected) {
                            isEncodingDetected = true
                            val detected = withContext(Dispatchers.Default) {
                                if (AbxXml.isAbx(data) || AxmlDecoder.isAxml(data)) {
                                    null
                                } else {
                                    runCatching { TextEncodingDetector.detect(data) }.getOrNull()
                                }
                            }
                            if (detected != null && detected != encoding) {
                                android.util.Log.d("OMEditor", "Encoding detected: ${detected.name()}")
                                this@TextEditorViewModel.encoding.value = detected
                                return@collectLatest
                            }
                        }
                        try {
                            val highlighted = withContext(Dispatchers.Default) {
                                // ABX (Android 12+ /data/system files): decoded here, no abx2xml.
                                val abxText = if (AbxXml.isAbx(data)) {
                                    try {
                                        AbxXml.decodeToXml(data).also {
                                            android.util.Log.d("OMAbx", "Decoded ${data.size} bytes to ${it.length} chars")
                                        }
                                    } catch (e: Exception) {
                                        android.util.Log.w("OMAbx", "Not decodable, shown as is", e)
                                        null
                                    }
                                } else {
                                    null
                                }
                                isAbx.value = abxText != null
                                val binaryAxml = abxText == null && AxmlDecoder.isAxml(data)
                                isAxml.value = binaryAxml
                                val rawText = if (abxText != null) {
                                    abxText
                                } else if (binaryAxml) {
                                    val arscBytes = if (id2Name) {
                                        val currentPath = _file.value
                                        if (cachedArscFile != currentPath) {
                                            cachedArscBytes = withContext(Dispatchers.IO) {
                                                loadSiblingArsc(currentPath)
                                            }
                                            cachedArscFile = currentPath
                                        }
                                        cachedArscBytes
                                    } else {
                                        null
                                    }
                                    try {
                                        AxmlDecoder.decode(data, arscBytes, id2Name).also { decoded ->
                                            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                                                val refs = decoded.lines()
                                                    .filter { it.contains("=\"@") }
                                                    .take(4)
                                                    .joinToString(" | ") { it.trim() }
                                                android.util.Log.d(
                                                    "OMAxml",
                                                    "id2Name=$id2Name native=${NativeAxml.isAvailable} arsc=${arscBytes?.size ?: 0} refs=[$refs] decoded: " +
                                                        decoded.lines().take(14).joinToString(" | ") { it.trim() }
                                                )
                                            }
                                        }
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                        String(data, encoding)
                                    }
                                } else {
                                    null
                                }
                                if (rawText == null) {
                                    // Decoded and CRLF-normalized in one char array: a 20 MB binary
                                    // file, as UTF-16 plus String.replace's copies, ran a 128 MB heap
                                    // out of memory (user crash log, v2.0.42).
                                    val (text, hadCrlf) = decodeNormalizingLineEndings(data, encoding)
                                    isCrlf.value = hadCrlf
                                    text
                                } else {
                                    val hasCrlf = rawText.contains("\r\n")
                                    isCrlf.value = hasCrlf
                                    if (hasCrlf) rawText.replace("\r\n", "\n") else rawText
                                }
                            }
                            currentCoroutineContext().ensureActive()
                            val loaded = withContext(Dispatchers.Default) { LoadedText(highlighted) }
                            _textState.value = DataState.Success(loaded)
                        } catch (e: CancellationException) {
                            e.printStackTrace()
                        } catch (e: Exception) {
                            _textState.value = _textState.value.toError(e)
                        } catch (e: OutOfMemoryError) {
                            // The big allocation failed on its own: say so instead of closing the app.
                            _textState.value = _textState.value.toError(
                                FileTooLargeException(fileSize.value, maxFileSize)
                            )
                        }
                    }
                    is DataState.Error ->
                        _textState.value = _textState.value.toError(bytesState.throwable)
                }
            }
        }
    }

    val isTextChanged = MutableStateFlow(false)

    private val _writeFileState =
        MutableStateFlow<ActionState<Pair<Path, String>, Unit>>(ActionState.Ready())
    val writeFileState = _writeFileState.asStateFlow()

    fun setLineEndings(toCrlf: Boolean) {
        if (isCrlf.value != toCrlf) {
            isCrlf.value = toCrlf
            isTextChanged.value = true
        }
    }

    /** Bumped by every edit in the editor. */
    var textGeneration = 0L

    /** [textGeneration] when the running save took its text. */
    var savingGeneration = -1L
        private set

    /** Saved, and nothing typed since the save took the text. */
    val isSavedTextCurrent: Boolean
        get() = savingGeneration == textGeneration

    private fun releaseSavedBytes() {
        (_bytesState.value as? DataState.Success)?.data?.bytes = null
        cachedAxmlBytes = null
        cachedArscBytes = null
        cachedArscFile = null
    }

    /** Copies [path] to name.bak (replacing an older one); a failed copy does not stop the save. */
    private fun backUpBeforeSave(path: Path) {
        runCatching {
            if (!path.exists()) return
            val backup = path.resolveSibling(path.fileName.toString() + ".bak")
            path.newInputStream().use { input ->
                backup.newOutputStream().use { output -> input.copyTo(output, 65536) }
            }
        }.onFailure { me.zhanghai.android.files.app.CrashHandler.logHandledException(it, "EditorBackup") }
    }

    fun writeFile(path: Path, text: String, context: Context) {
        // Only part of the file is loaded: writing it would cut the file.
        if (isPartial.value && path == _file.value) return
        // A second tap on Save while the first save runs used to fail check() and close the app.
        if (!_writeFileState.value.isReady) return
        val page = page.value
        if (page != null && path == _file.value) {
            writePart(path, page, text, context)
            return
        }
        savingGeneration = textGeneration
        viewModelScope.launch {
            val argument = path to text
            _writeFileState.value = ActionState.Running(argument)
            isSelfSaving = true

            val bytes = withContext(Dispatchers.Default) {
                // Restore line endings if CRLF
                val textToSave = if (isCrlf.value) {
                    text.replace("\r\n", "\n").replace("\n", "\r\n")
                } else {
                    text.replace("\r\n", "\n")
                }
                textToSave.toByteArray(encoding.value)
            }

            // A DEX class opened as smali: saved, then compiled back into its DEX (MT Manager).
            val dexTarget = me.zhanghai.android.files.viewer.dex.DexSmaliEditing.targetFor(path)
            if (dexTarget != null) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val file = path.toFile()
                        file.writeBytes(bytes)
                        me.zhanghai.android.files.viewer.dex.DexSmaliEditing.compile(context, file, dexTarget, text)
                        file.lastModified()
                    }
                }
                result.onSuccess { modified ->
                    loadJob?.cancel()?.also { loadJob = null }
                    reloadJob?.cancel()?.also { reloadJob = null }
                    lastLoadedModifiedTime = modified
                    lastLoadedFileSize = bytes.size.toLong()
                    fileSize.value = bytes.size.toLong()
                    releaseSavedBytes()
                }
                // A failed compile still wrote the smali: no "changed outside" prompt for it.
                result.onFailure { acknowledgeExternalChange(path) }
                isSelfSaving = false
                _writeFileState.value = result.fold(
                    { ActionState.Success(argument, Unit) },
                    { ActionState.Error(argument, it) }
                )
                return@launch
            }

            // Inside an APK/ZIP: written back into the archive (its file system is read only).
            if (me.zhanghai.android.files.provider.archive.ArchiveWriteBack.isSupported(path)) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        me.zhanghai.android.files.provider.archive.ArchiveWriteBack.write(context, path, bytes)
                    }
                }
                result.onSuccess {
                    loadJob?.cancel()?.also { loadJob = null }
                    reloadJob?.cancel()?.also { reloadJob = null }
                    lastLoadedModifiedTime = withContext(Dispatchers.IO) {
                        runCatching { path.getLastModifiedTime().toMillis() }.getOrDefault(System.currentTimeMillis())
                    }
                    lastLoadedFileSize = bytes.size.toLong()
                    fileSize.value = bytes.size.toLong()
                    // The editor already shows what was written: publishing the bytes again made
                    // it decode and color the whole file again and replace the text while the user
                    // went on typing (lost edits, cursor and undo; crashes when editing fast,
                    // Valknut_077). Only the kept bytes go, so an encoding change reads the file.
                    releaseSavedBytes()
                    lastArchiveWrite.value = it
                    if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                        android.util.Log.d(
                            "OMArchiveSave",
                            "Saved ${it.entryName} into ${it.archive.name} apk=${it.isApk} compiled=${it.compiledXml}"
                        )
                    }
                }.onFailure {
                    me.zhanghai.android.files.app.CrashHandler.logHandledException(it, "ArchiveSave")
                    if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                        android.util.Log.d("OMArchiveSave", "Failed: ${it.message}")
                    }
                }
                isSelfSaving = false
                _writeFileState.value = result.fold(
                    { ActionState.Success(argument, Unit) },
                    { ActionState.Error(argument, it) }
                )
                return@launch
            }

            // MT's "Backup on save": the file as it was stays next to it as name.bak.
            if (TextEditorSettings.isBackupOnSave(context)) {
                withContext(Dispatchers.IO) { backUpBeforeSave(path) }
            }
            FileJobService.write(path, bytes, context) { successful ->
                if (successful) {
                    loadJob?.cancel()?.also { loadJob = null }
                    reloadJob?.cancel()?.also { reloadJob = null }
                    val newModTime = try {
                        if (path.isLinuxPath) path.toFile().lastModified() else path.getLastModifiedTime().toMillis()
                    } catch (_: Throwable) {
                        System.currentTimeMillis()
                    }
                    lastLoadedModifiedTime = newModTime
                    lastLoadedFileSize = bytes.size.toLong()
                    fileSize.value = bytes.size.toLong()
                    // The editor already shows what was written: publishing the bytes again made
                    // it decode and color the whole file again and replace the text while the user
                    // went on typing (lost edits, cursor and undo; crashes when editing fast,
                    // Valknut_077). Only the kept bytes go, so an encoding change reads the file.
                    releaseSavedBytes()
                }
                isSelfSaving = false
                _writeFileState.value = if (successful) {
                    ActionState.Success(argument, Unit)
                } else {
                    ActionState.Error(argument, Throwable())
                }
            }
        }
    }

    /** Saves the part on screen: its new bytes replace its old ones in the file. */
    private fun writePart(path: Path, page: Page, text: String, context: Context) {
        savingGeneration = textGeneration
        viewModelScope.launch {
            val argument = path to text
            _writeFileState.value = ActionState.Running(argument)
            isSelfSaving = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val textToSave = if (isCrlf.value) {
                        text.replace("\r\n", "\n").replace("\n", "\r\n")
                    } else {
                        text.replace("\r\n", "\n")
                    }
                    val bytes = textToSave.toByteArray(encoding.value)
                    if (TextEditorSettings.isBackupOnSave(context)) backUpBeforeSave(path)
                    val file = path.toFile()
                    TextFilePages.splice(file, page.start, page.end, bytes)
                    val delta = bytes.size - (page.end - page.start)
                    val starts = TextFilePages.shiftAfter(partStarts ?: longArrayOf(0L), page.index, delta)
                    val size = file.length()
                    val modTime = file.lastModified()
                    partStarts = starts
                    partStartsKey = Triple(size, modTime, partStartsKey?.third ?: TextFilePages.DEFAULT_PART_SIZE)
                    lastLoadedModifiedTime = modTime
                    lastLoadedFileSize = size
                    page.copy(end = page.end + delta, fileSize = size)
                }
            }
            result.onSuccess {
                this@TextEditorViewModel.page.value = it
                fileSize.value = it.fileSize
                releaseSavedBytes()
            }.onFailure {
                me.zhanghai.android.files.app.CrashHandler.logHandledException(it, "EditorPartSave")
            }
            if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                android.util.Log.d(
                    "OMEditorPart",
                    "saved part=${page.index + 1}/${page.count} ok=${result.isSuccess} size=${result.getOrNull()?.fileSize}"
                )
            }
            isSelfSaving = false
            _writeFileState.value = result.fold(
                { ActionState.Success(argument, Unit) },
                { ActionState.Error(argument, it) }
            )
        }
    }

    fun hasExternalChange(path: Path = _file.value): Boolean {
        if (isSelfSaving) return false
        if (lastLoadedModifiedTime <= 0L) return false
        val (currentModTime, currentSize) = try {
            val m = if (path.isLinuxPath) path.toFile().lastModified() else path.getLastModifiedTime().toMillis()
            val s = if (path.isLinuxPath) path.toFile().length() else path.size()
            m to s
        } catch (_: Throwable) {
            return false
        }
        if (currentModTime <= 0L) return false

        return currentModTime > lastLoadedModifiedTime ||
            (currentModTime != lastLoadedModifiedTime && currentSize != lastLoadedFileSize)
    }

    fun acknowledgeExternalChange(path: Path = _file.value) {
        try {
            val m = if (path.isLinuxPath) path.toFile().lastModified() else path.getLastModifiedTime().toMillis()
            val s = if (path.isLinuxPath) path.toFile().length() else path.size()
            if (m > 0L) {
                lastLoadedModifiedTime = m
                lastLoadedFileSize = s
            }
        } catch (_: Throwable) {}
    }

    fun finishWritingFile() {
        viewModelScope.launch {
            if (_writeFileState.value.isFinished) {
                _writeFileState.value = ActionState.Ready()
            }
        }
    }

    /**
     * The editor's document (with its undo history) while the screen is rebuilt, e.g. on rotation:
     * the new editor view continues with it instead of losing the edits.
     */
    var retainedContent: Any? = null
    var retainedSelection: IntArray? = null

    override fun onCleared() {
        retainedContent = null
        cachedAxmlBytes = null
        cachedArscBytes = null
        cachedArscFile = null
        super.onCleared()
    }

    private fun loadSiblingArsc(file: Path): ByteArray? = runCatching {
        val maxArsc = 64L * 1024 * 1024
        if (file.isArchivePath && file.archiveFile.isLinuxPath) {
            val archive = file.archiveFile.toFile()
            if (!archive.isFile || !archive.canRead()) return null
            java.util.zip.ZipFile(archive).use { zip ->
                val entry = zip.getEntry("resources.arsc") ?: return null
                if (entry.size > maxArsc) return null
                return zip.getInputStream(entry).use { readBounded(it, maxArsc, entry.size.coerceAtLeast(0)) }
            }
        }
        if (file.isLinuxPath) {
            var dir = file.toFile().parentFile
            for (depth in 0 until 3) {
                val candidate = dir?.let { java.io.File(it, "resources.arsc") }
                if (candidate != null && candidate.isFile && candidate.canRead() && candidate.length() in 1..maxArsc) {
                    return candidate.readBytes()
                }
                dir = dir?.parentFile
            }
        }
        null
    }.getOrNull()

    private var editTextSavedState: Parcelable? = null

    fun setEditTextSavedState(editTextSavedState: Parcelable?) {
        this.editTextSavedState = editTextSavedState
    }

    fun removeEditTextSavedState(): Parcelable? {
        val savedState = editTextSavedState
        editTextSavedState = null
        return savedState
    }

    /** The first [maxFileSize] bytes, cut after the last line break near the end when there is one. */
    private fun readHead(file: Path): ByteArray {
        val head = ByteArray(maxFileSize.toInt())
        var read = 0
        file.newInputStream().use { input ->
            while (read < head.size) {
                val n = input.read(head, read, head.size - read)
                if (n < 0) break
                read += n
            }
        }
        var end = read
        for (i in read - 1 downTo maxOf(0, read - 64 * 1024)) {
            if (head[i] == '\n'.code.toByte()) {
                end = i + 1
                break
            }
        }
        return head.copyOf(end)
    }

    /** The archive holding the file was deleted or moved (from another panel, another app). */
    class ArchiveGoneException(val archive: String) : java8.nio.file.NoSuchFileException(archive)

    /** The file is bigger than the editor accepts. */
    class FileTooLargeException(val size: Long, val maxSize: Long) :
        IOException("File size $size is too large (max $maxSize)")

    companion object {
        const val MAX_FILE_SIZE = 20 * 1024 * 1024L
        const val AUTO_PAGE_THRESHOLD = 2 * 1024 * 1024L
        // A line this long in a file over AUTO_PAGE_THRESHOLD: the file opens in parts.
        const val LONG_LINE_PAGE_BYTES = 64_000

        internal fun autoPageThreshold(partSize: Long, maxLimit: Long = maxFileSize): Long =
            minOf(maxLimit, maxOf(partSize, AUTO_PAGE_THRESHOLD))

        /**
         * What the editor loads at most on this phone: [MAX_FILE_SIZE], or a tenth of the heap when
         * that is smaller (text takes up to 2 bytes a char, plus the editor's own copy).
         */
        val maxFileSize: Long
            get() = maxFileSizeFor(Runtime.getRuntime().maxMemory())

        /**
         * At most [limit] bytes of [input], else [FileTooLargeException]. [sizeHint] (the size the
         * file reports, 0 if unknown) only sizes the first buffer: it may be wrong.
         */
        internal fun readBounded(input: java.io.InputStream, limit: Long, sizeHint: Long): ByteArray {
            val cap = minOf(limit, 64L * 1024 * 1024).coerceAtLeast(1L)
            val initial = (if (sizeHint > 0) sizeHint else 8 * 1024L).coerceIn(1L, cap).toInt()
            var buffer = ByteArray(initial)
            var count = 0
            while (true) {
                if (count == buffer.size) {
                    // Full: one more byte says whether there is more (no copy for exact sizes).
                    val next = input.read()
                    if (next < 0) break
                    if (count >= limit) throw FileTooLargeException(maxOf(sizeHint, limit + 1), limit)
                    val grown = minOf(limit, maxOf(buffer.size * 2L, 8 * 1024L)).toInt()
                    buffer = buffer.copyOf(grown)
                    buffer[count++] = next.toByte()
                    continue
                }
                val n = input.read(buffer, count, buffer.size - count)
                if (n < 0) break
                count += n
            }
            return if (count == buffer.size) buffer else buffer.copyOf(count)
        }

        /** Length in chars of the longest line of [text]. */
        internal fun longestLineOf(text: CharSequence?): Int {
            if (text == null) return 0
            var longest = 0
            var start = 0
            val length = text.length
            if (text is String) {
                var nl = text.indexOf('\n')
                while (nl >= 0) {
                    if (nl - start > longest) longest = nl - start
                    start = nl + 1
                    nl = text.indexOf('\n', start)
                }
            } else {
                for (i in 0 until length) {
                    if (text[i] == '\n') {
                        if (i - start > longest) longest = i - start
                        start = i + 1
                    }
                }
            }
            return maxOf(longest, length - start)
        }

        internal fun maxFileSizeFor(maxHeap: Long): Long {
            val mb = 1024 * 1024L
            val byHeap = (maxHeap / 10 / mb).coerceAtLeast(2) * mb
            return minOf(MAX_FILE_SIZE, byHeap)
        }

        /**
         * [bytes] as text with every "\r\n" turned into "\n", in a single char array (no copy of
         * the whole text per step); also whether there was any "\r\n".
         */
        internal fun decodeNormalizingLineEndings(bytes: ByteArray, charset: java.nio.charset.Charset): Pair<String, Boolean> {
            val decoder = charset.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
            val decoded = decoder.decode(java.nio.ByteBuffer.wrap(bytes))
            val chars = decoded.array()
            val start = decoded.arrayOffset() + decoded.position()
            val end = start + decoded.remaining()
            var out = start
            var hadCrlf = false
            var i = start
            while (i < end) {
                val c = chars[i]
                if (c == '\r' && i + 1 < end && chars[i + 1] == '\n') {
                    hadCrlf = true
                    i++
                    continue
                }
                chars[out++] = c
                i++
            }
            return String(chars, start, out - start) to hadCrlf
        }
    }
}
