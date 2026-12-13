/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import java8.nio.file.FileVisitResult
import java8.nio.file.NoSuchFileException
import java8.nio.file.Path
import java8.nio.file.SimpleFileVisitor
import java8.nio.file.attribute.BasicFileAttributes
import java.io.IOException

/**
 * Paths that vanish while a job walks them. A crash log (v3.5.6, Samsung A07, Android 16) showed
 * a delete aborted by `NoSuchFileException: /storage/3457-A081/Android/data/mark.via.gp: opendir`:
 * the folder was listed, then opendir said ENOENT. Two cases:
 * - it really is gone (deleted by another app, another panel, the system): nothing to do;
 * - it is still there but Android hides it (another app's Android/data or obb, on the SD card as
 *   on internal storage, since Android 11): only root or Shizuku can touch it.
 */
internal object VanishedPaths {
    private val PROTECTED = Regex("^/storage/[^/]+(/[0-9]+)?/Android/(data|obb)/[^/]+(/.*)?$")

    /** Whether [exception] says the path is not there (gone, or hidden from this app). */
    fun isMissing(exception: IOException): Boolean = exception is NoSuchFileException

    /** Another app's folder under Android/data or Android/obb of a storage volume. */
    fun isProtectedAppFolder(path: String): Boolean = PROTECTED.matches(path)

    /**
     * What a delete does when [path] failed with [exception]: null when it is simply gone (done),
     * else the error to show, with a clear one for a folder Android still hides from the app.
     */
    fun deleteFailure(
        path: Path,
        exception: IOException,
        stillExists: Boolean,
        protectedMessage: (String) -> String
    ): IOException? = when {
        !isMissing(exception) -> exception
        !stillExists -> null
        isProtectedAppFolder(path.toString()) -> ProtectedFolderException(protectedMessage(path.toString()), exception)
        else -> exception
    }
}

/** A folder Android hides from the app: shown as its plain message, not as a stack. */
internal class ProtectedFolderException(message: String, cause: IOException) : IOException(message, cause) {
    override fun toString(): String = message ?: super.toString()
}

/**
 * The walk of a scan: counts what it reaches and skips what vanished (it used to end the whole
 * job with the error, so nothing was deleted, copied or moved).
 */
internal class ScanVisitor(
    private val onAttributes: (BasicFileAttributes) -> Unit
) : SimpleFileVisitor<Path>() {
    val skipped = mutableListOf<Path>()

    override fun preVisitDirectory(directory: Path, attributes: BasicFileAttributes): FileVisitResult {
        onAttributes(attributes)
        return FileVisitResult.CONTINUE
    }

    override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
        onAttributes(attributes)
        return FileVisitResult.CONTINUE
    }

    @Throws(IOException::class)
    override fun visitFileFailed(file: Path, exception: IOException): FileVisitResult {
        if (VanishedPaths.isMissing(exception)) {
            skipped.add(file)
            return FileVisitResult.CONTINUE
        }
        throw exception
    }

    @Throws(IOException::class)
    override fun postVisitDirectory(directory: Path, exception: IOException?): FileVisitResult {
        if (exception != null && !VanishedPaths.isMissing(exception)) throw exception
        return FileVisitResult.CONTINUE
    }
}
