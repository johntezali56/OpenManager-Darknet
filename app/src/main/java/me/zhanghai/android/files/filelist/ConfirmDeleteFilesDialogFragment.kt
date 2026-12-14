/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.FileVisitResult
import java8.nio.file.FileVisitor
import java8.nio.file.Files
import java8.nio.file.Path
import java8.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import me.zhanghai.android.files.R
import me.zhanghai.android.files.file.asFileSize
import me.zhanghai.android.files.filejob.NativeWalk
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.getQuantityString
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.show
import me.zhanghai.android.files.util.valueCompat
import java.io.IOException

class ConfirmDeleteFilesDialogFragment : AppCompatDialogFragment() {
    private val args by args<Args>()

    private val listener: Listener
        get() = requireParentFragment() as Listener

    private var sizeJob: Job? = null
    @Volatile
    private var isFinalSizeReady = false

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val files = args.files
        val isAlreadyInRecycleBin = files.any { it.isInsideRecycleBin }
        val isRecycleBinEnabled = Settings.isRecycleBinActive
        val context = requireContext()
        val palette = OpenManagerPalette.from(context)

        val message = if (isAlreadyInRecycleBin) {
            getString(R.string.recycle_bin_delete_permanently_message)
        } else if (files.size == 1) {
            val file = files.single()
            val messageRes = if (file.attributesNoFollowLinks.isDirectory) {
                R.string.file_delete_message_directory_format
            } else {
                R.string.file_delete_message_file_format
            }
            getString(messageRes, file.name)
        } else {
            val allDirectories = files.all { it.attributesNoFollowLinks.isDirectory }
            val allFiles = files.none { it.attributesNoFollowLinks.isDirectory }
            val messageRes = when {
                allDirectories -> R.plurals.file_delete_message_multiple_directories_format
                allFiles -> R.plurals.file_delete_message_multiple_files_format
                else -> R.plurals.file_delete_message_multiple_mixed_format
            }
            getQuantityString(messageRes, files.size, files.size)
        }

        val initial = DeleteSizeSummary.computeInitialSnapshot(
            files.map { item ->
                val attrs = item.attributesNoFollowLinks
                DeleteSizeSummary.EntryInfo(
                    isDirectory = attrs.isDirectory,
                    isRemote = item.path.isRemotePath,
                    sizeBytes = if (attrs.isDirectory) 0L else attrs.size()
                )
            }
        )

        val dp6 = (6 * resources.displayMetrics.density).toInt()
        val dp8 = (8 * resources.displayMetrics.density).toInt()
        val dp16 = (16 * resources.displayMetrics.density).toInt()
        val dp24 = (24 * resources.displayMetrics.density).toInt()

        val tvMessage = TextView(context).apply {
            text = message
            setTextAppearance(com.google.android.material.R.style.TextAppearance_MaterialComponents_Body1)
            setTextColor(palette.textPrimary)
        }
        val tvSize = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(palette.textSecondary)
            val showSize = DeleteSizeSummary.shouldShowSizeLine(initial)
            visibility = if (showSize) View.VISIBLE else View.GONE
            if (showSize) {
                text = formatSizeLine(initial, files.size)
            }
        }
        val checkBox = if (!isAlreadyInRecycleBin && isRecycleBinEnabled) {
            MaterialCheckBox(context).apply {
                setText(R.string.move_to_recycle_bin_checkbox)
                setTextColor(palette.textPrimary)
                isChecked = Settings.MOVE_TO_RECYCLE_BIN_DEFAULT.valueCompat
            }
        } else {
            null
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp24, dp16, dp24, dp8)
            addView(tvMessage)
            addView(tvSize, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp6
            })
            if (checkBox != null) {
                addView(checkBox, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp8
                })
            }
        }

        val builder = MaterialAlertDialogBuilder(context, theme)
        if (isAlreadyInRecycleBin) {
            builder.setTitle(R.string.recycle_bin_delete_permanently_title)
            builder.setView(container)
            builder.setPositiveButton(R.string.recycle_bin_delete_permanently_action) { _, _ ->
                listener.deleteFiles(files, false)
            }
        } else if (isRecycleBinEnabled && checkBox != null) {
            builder.setView(container)
            builder.setPositiveButton(android.R.string.ok) { _, _ ->
                listener.deleteFiles(files, checkBox.isChecked)
            }
        } else {
            builder.setView(container)
            builder.setPositiveButton(android.R.string.ok) { _, _ ->
                listener.deleteFiles(files, false)
            }
        }

        if (initial.hasLocalDirectories) {
            startDirectorySizeCalculation(files, initial, tvSize)
        }

        return builder.setNegativeButton(android.R.string.cancel, null).create()
    }

    override fun onDismiss(dialog: DialogInterface) {
        sizeJob?.cancel()
        super.onDismiss(dialog)
    }

    override fun onDestroy() {
        sizeJob?.cancel()
        super.onDestroy()
    }

    private fun startDirectorySizeCalculation(
        files: FileItemSet,
        initial: DeleteSizeSnapshot,
        tvSize: TextView
    ) {
        isFinalSizeReady = false
        sizeJob?.cancel()
        val localDirs = files.filter { it.attributesNoFollowLinks.isDirectory && !it.path.isRemotePath }
        val selectedCount = files.size
        sizeJob = lifecycleScope.launch(Dispatchers.IO) {
            var accBytes = initial.totalBytes
            var accItems = initial.itemCount
            var lastPublishMs = 0L

            fun postProgress(bytesNow: Long, itemsNow: Long) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastPublishMs < PROGRESS_THROTTLE_MS) return
                lastPublishMs = now
                val snap = DeleteSizeSnapshot(
                    totalBytes = bytesNow,
                    itemCount = itemsNow,
                    hasLocalDirectories = true,
                    hasUnmeasuredRemoteDirs = initial.hasUnmeasuredRemoteDirs,
                    isCalculating = true
                )
                tvSize.post {
                    if (isAdded && !isFinalSizeReady) {
                        tvSize.text = formatSizeLine(snap, selectedCount)
                    }
                }
            }

            for (dirItem in localDirs) {
                if (!isActive) break
                val dirPath = dirItem.path
                val native = NativeWalk.dirSize(dirPath) { dirFiles, dirDirs, dirBytes ->
                    if (!isActive) return@dirSize false
                    postProgress(accBytes + dirBytes, accItems + dirFiles + dirDirs)
                    true
                }
                if (native != null) {
                    accItems += native[0] + native[1]
                    accBytes += native[2]
                } else {
                    var dirFiles = 0L
                    var dirDirs = 0L
                    var dirBytes = 0L
                    try {
                        Files.walkFileTree(dirPath, object : FileVisitor<Path> {
                            override fun preVisitDirectory(
                                dir: Path,
                                attrs: BasicFileAttributes
                            ): FileVisitResult {
                                if (dir != dirPath) dirDirs++
                                postProgress(accBytes + dirBytes, accItems + dirFiles + dirDirs)
                                return if (isActive) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
                            }

                            override fun visitFile(
                                visited: Path,
                                attrs: BasicFileAttributes
                            ): FileVisitResult {
                                dirFiles++
                                dirBytes += attrs.size().coerceAtLeast(0L)
                                postProgress(accBytes + dirBytes, accItems + dirFiles + dirDirs)
                                return if (isActive) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
                            }

                            override fun visitFileFailed(
                                visited: Path,
                                exc: IOException
                            ): FileVisitResult = FileVisitResult.CONTINUE

                            override fun postVisitDirectory(
                                dir: Path,
                                exc: IOException?
                            ): FileVisitResult = FileVisitResult.CONTINUE
                        })
                    } catch (_: Throwable) {}
                    accItems += dirFiles + dirDirs
                    accBytes += dirBytes
                }
            }

            withContext(Dispatchers.Main) {
                isFinalSizeReady = true
                if (!isAdded) return@withContext
                val finalSnap = DeleteSizeSnapshot(
                    totalBytes = accBytes,
                    itemCount = accItems,
                    hasLocalDirectories = initial.hasLocalDirectories,
                    hasUnmeasuredRemoteDirs = initial.hasUnmeasuredRemoteDirs,
                    isCalculating = false
                )
                tvSize.text = formatSizeLine(finalSnap, selectedCount)
            }
        }
    }

    private fun formatSizeLine(snapshot: DeleteSizeSnapshot, selectedCount: Int): String {
        if (!DeleteSizeSummary.shouldShowSizeLine(snapshot)) return ""
        if (snapshot.isCalculating && snapshot.totalBytes == 0L && snapshot.itemCount == 0L) {
            return getString(R.string.om_delete_size_calculating)
        }
        val humanSize = snapshot.totalBytes.asFileSize().formatHumanReadable(requireContext())
        if (!DeleteSizeSummary.shouldShowItemCount(snapshot, selectedCount)) {
            return getString(R.string.om_delete_size_only, humanSize)
        }
        val countInt = snapshot.itemCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val resId = if (snapshot.isCalculating) {
            R.plurals.om_delete_size_with_items_calculating
        } else {
            R.plurals.om_delete_size_with_items
        }
        return getQuantityString(resId, countInt, humanSize, countInt)
    }

    companion object {
        private const val PROGRESS_THROTTLE_MS = 150L

        fun show(files: FileItemSet, fragment: Fragment) {
            val validFiles = files.filterNotTo(fileItemSetOf()) { it.isParentDirectoryItem }
            if (validFiles.isEmpty()) return
            ConfirmDeleteFilesDialogFragment().putArgs(Args(validFiles)).show(fragment)
        }
    }

    @Parcelize
    class Args(val files: FileItemSet) : ParcelableArgs

    interface Listener {
        fun deleteFiles(files: FileItemSet)
        fun deleteFiles(files: FileItemSet, moveToRecycleBin: Boolean) {
            deleteFiles(files)
        }
    }
}
