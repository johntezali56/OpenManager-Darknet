/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive

import java8.nio.file.Files
import java8.nio.file.Path
import java8.nio.file.Paths
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.guessFromPath
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ThreadLocalRandom

/**
 * Stages files read from archive entries into a short-lived cache folder so Android's share sheet
 * and receiving apps see normal local file URIs with exact filenames and seekable descriptors.
 */
object ArchiveShareHelper {
    const val SHARE_CACHE_DIR = "om_share"
    const val MAX_SHARE_FILES = 50
    const val STALE_MS = 2L * 60 * 60 * 1000

    fun cleanStaleSessions(
        cacheDir: File,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = STALE_MS
    ) {
        val root = File(cacheDir, SHARE_CACHE_DIR)
        if (!root.isDirectory) return
        val cutoff = nowMs - maxAgeMs
        root.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) {
                child.deleteRecursively()
            }
        }
    }

    fun sanitizeFileName(raw: String): String {
        val tail = raw.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
        val cleaned = buildString(tail.length) {
            for (ch in tail) {
                if (ch.code >= 0x20 && ch.code != 0x7F) append(ch)
            }
        }.trim()
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "file" else cleaned
    }

    fun uniqueTargetFile(sessionDir: File, fileName: String): File {
        val cleanName = sanitizeFileName(fileName)
        sessionDir.mkdirs()
        val direct = File(sessionDir, cleanName)
        if (!direct.exists()) return direct
        var i = 1
        while (true) {
            val subDir = File(sessionDir, i.toString())
            val candidate = File(subDir, cleanName)
            if (!candidate.exists()) {
                subDir.mkdirs()
                return candidate
            }
            i++
        }
    }

    @Throws(IOException::class)
    fun stageStreamToSession(sessionDir: File, fileName: String, input: InputStream): File {
        val outFile = uniqueTargetFile(sessionDir, fileName)
        try {
            outFile.outputStream().use { out ->
                val buf = ByteArray(65536)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
            }
        } catch (t: Throwable) {
            outFile.delete()
            throw if (t is IOException) t else IOException(t.message ?: t.javaClass.simpleName, t)
        }
        return outFile
    }

    @Throws(IOException::class)
    fun stagePathsForShare(
        cacheDir: File,
        paths: List<Path>,
        mimeTypes: List<MimeType>
    ): List<Pair<Path, MimeType>> {
        cleanStaleSessions(cacheDir)
        var sessionDir: File? = null
        fun ensureSessionDir(): File =
            sessionDir ?: File(
                File(cacheDir, SHARE_CACHE_DIR),
                "${System.currentTimeMillis()}_${ThreadLocalRandom.current().nextInt(10000, 99999)}"
            ).apply { mkdirs() }.also { sessionDir = it }

        val stagedResults = ArrayList<Pair<Path, MimeType>>(paths.size)
        var stagedCount = 0

        fun stageRegularArchiveFile(entryPath: Path, preferredMime: MimeType?) {
            if (stagedCount >= MAX_SHARE_FILES) return
            val stagedFile = Files.newInputStream(entryPath).use { input ->
                stageStreamToSession(ensureSessionDir(), entryPath.fileName?.toString() ?: "file", input)
            }
            stagedCount++
            val resolvedMime = when {
                preferredMime != null && preferredMime != MimeType.DIRECTORY && preferredMime != MimeType.GENERIC ->
                    preferredMime
                else -> MimeType.guessFromPath(stagedFile.name)
            }
            stagedResults += Paths.get(stagedFile.absolutePath) to resolvedMime
        }

        fun walkArchiveDirectory(dirPath: Path) {
            if (stagedCount >= MAX_SHARE_FILES) return
            Files.newDirectoryStream(dirPath).use { stream ->
                for (child in stream) {
                    if (stagedCount >= MAX_SHARE_FILES) break
                    if (Files.isDirectory(child)) {
                        walkArchiveDirectory(child)
                    } else {
                        stageRegularArchiveFile(child, null)
                    }
                }
            }
        }

        paths.forEachIndexed { index, path ->
            val mime = mimeTypes.getOrElse(index) { MimeType.GENERIC }
            if (!path.isArchivePath) {
                stagedResults += path to mime
            } else if (Files.isDirectory(path)) {
                walkArchiveDirectory(path)
            } else {
                stageRegularArchiveFile(path, mime)
            }
        }
        return stagedResults
    }
}
