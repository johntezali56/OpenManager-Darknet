/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import androidx.fragment.app.FragmentActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.formatBinaryFileSize
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.ui.runWithProgressDialog
import java.io.File
import java.io.FileOutputStream

/** Remove debug info: a signed copy next to the APK (or in the cache), named *_nodebug.apk. */
fun stripApkDebugInfo(hostActivity: FragmentActivity, file: FileItem) {
    hostActivity.runWithProgressDialog(
        title = hostActivity.getString(R.string.om_apk_strip_debug_title),
        initialMessage = hostActivity.getString(R.string.om_apk_strip_debug_running)
    ) { updateMessage ->
        val outcome = withContext(Dispatchers.IO) {
            var staged: File? = null
            try {
                val input = if (file.path.isLinuxPath) {
                    file.path.toFile()
                } else {
                    File(hostActivity.cacheDir, "om_nodebug_in_${System.currentTimeMillis()}.apk").also { tmp ->
                        staged = tmp
                        file.path.newInputStream().use { ins -> FileOutputStream(tmp).use { ins.copyTo(it, 65536) } }
                    }
                }
                val dir = (if (file.path.isLinuxPath) input.parentFile else null)?.takeIf { it.canWrite() }
                    ?: hostActivity.cacheDir
                val base = file.name.removeSuffix(".apk")
                var output = File(dir, "${base}_nodebug.apk")
                var n = 1
                while (output.exists()) output = File(dir, "${base}_nodebug_${n++}.apk")
                val result = DexDebugStripEngine.stripApk(
                    input, output, File(hostActivity.cacheDir, "om_nodebug_${System.currentTimeMillis()}")
                ) { msg -> hostActivity.runOnUiThread { updateMessage(msg) } }
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    android.util.Log.d(
                        "OMStripDebug", "dex=${result.dexFiles} items=${result.debugItems} sources=${result.sourceFiles} " +
                            "before=${result.bytesBefore} after=${result.bytesAfter} out=${output.absolutePath}"
                    )
                }
                hostActivity.getString(
                    R.string.om_apk_strip_debug_done_format, result.debugItems, result.dexFiles,
                    formatBinaryFileSize(result.bytesBefore, short = true),
                    formatBinaryFileSize(result.bytesAfter, short = true),
                    output.absolutePath
                )
            } catch (e: Throwable) {
                if (me.zhanghai.android.files.BuildConfig.DEBUG) android.util.Log.d("OMStripDebug", "failed: $e")
                hostActivity.getString(R.string.om_apk_strip_debug_failed_format, e.message ?: e.javaClass.simpleName)
            } finally {
                staged?.delete()
            }
        }
        if (hostActivity.isUiAlive) {
            MaterialAlertDialogBuilder(hostActivity)
                .setTitle(R.string.om_apk_strip_debug_title)
                .setMessage(outcome)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }
}
