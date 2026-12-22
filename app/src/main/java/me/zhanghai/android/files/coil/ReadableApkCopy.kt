/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.coil

import java8.nio.file.Path
import java8.nio.file.Paths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * The icon of an APK that only root can read, e.g. the ones of the Second Space
 * (/storage/emulated/10). PackageManager.getPackageArchiveInfo() opens the file by its path inside
 * this process, so it finds nothing there even though the list itself (read through root) shows it.
 * The APK is read through the provider into a temporary file, only while its icon is loaded.
 */
internal object ReadableApkCopy {
    /** Larger APKs keep the generic icon: copying them would take too long for an icon. */
    const val MAX_BYTES = 256L * 1024 * 1024

    /** Storage left free after the copy. */
    const val MIN_FREE_BYTES = 128L * 1024 * 1024

    private const val DIR = "apk_icon"

    // Each read of a root file is a binder call, and a reply has to fit in its 1 MB buffer.
    private const val BUFFER_SIZE = 128 * 1024

    /** One copy at a time: a folder full of APKs must not fill the storage. */
    private val mutex = Mutex()

    fun isNeeded(path: Path): Boolean = path.isLinuxPath && !path.toFile().canRead()

    fun canCopy(size: Long, usableBytes: Long): Boolean =
        size in 1..MAX_BYTES && usableBytes - size >= MIN_FREE_BYTES

    suspend fun <R> use(path: Path, size: Long, cacheDir: File, block: suspend (Path) -> R): R =
        mutex.withLock {
            val directory = File(cacheDir, DIR)
            // Left behind if the process was killed during a copy.
            directory.listFiles()?.forEach { it.delete() }
            directory.mkdirs()
            if (!canCopy(size, directory.usableSpace)) {
                throw IOException("Not copying $path ($size bytes) for its icon")
            }
            val copy = File.createTempFile("icon", ".apk", directory)
            try {
                path.newInputStream().use { copyTo(it, copy) }
                block(Paths.get(copy.path))
            } finally {
                copy.delete()
            }
        }

    /** Stops when the row scrolls away, and at [maxBytes] if the file is larger than it said. */
    suspend fun copyTo(input: InputStream, target: File, maxBytes: Long = MAX_BYTES) {
        val context = currentCoroutineContext()
        val buffer = ByteArray(BUFFER_SIZE)
        var copied = 0L
        target.outputStream().use { output ->
            while (true) {
                context.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                copied += read
                if (copied > maxBytes) throw IOException("Larger than $maxBytes bytes")
                output.write(buffer, 0, read)
            }
        }
    }
}
