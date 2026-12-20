/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import android.app.Dialog
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.Files
import java8.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import kotlinx.parcelize.WriteWith
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.DialogDexOpenChoiceBinding
import me.zhanghai.android.files.file.formatBinaryFileSize
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.ui.runWithProgressDialog
import me.zhanghai.android.files.ui.showSafeDialog
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.ParcelableParceler
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.extraPathList
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.viewer.binary.DexInfoDialogFragment
import me.zhanghai.android.files.viewer.hex.HexEditorActivity
import me.zhanghai.android.files.viewer.text.TextEditorActivity
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList

class DexActionDialogFragment : AppCompatDialogFragment() {

    private val args by args<Args>()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val path = args.path
        val fileName = path.fileName.toString()
        val binding = DialogDexOpenChoiceBinding.inflate(layoutInflater)

        binding.dexFileName.text = fileName
        binding.dexFileDetails.text = getString(R.string.loading)

        val appContext = requireContext().applicationContext
        val siblingDexPaths = CopyOnWriteArrayList<Path>().apply { add(path) }
        var siblingsReady = false
        lifecycleScope.launch {
            val (details, siblings) = withContext(Dispatchers.IO) {
                var version = "DEX"
                var classCount = 0
                var methodCount = 0
                var fileSize = 0
                try {
                    path.newInputStream().use { input ->
                        val header = ByteArray(112)
                        var read = 0
                        while (read < header.size) {
                            val r = input.read(header, read, header.size - read)
                            if (r <= 0) break
                            read += r
                        }
                        if (read >= 112 && header[0] == 0x64.toByte() && header[1] == 0x65.toByte() && header[2] == 0x78.toByte()) {
                            version = "DEX " + String(header, 4, 3)
                            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                            fileSize = bb.getInt(32)
                            methodCount = bb.getInt(88)
                            classCount = bb.getInt(96)
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                // As the file list shows it: "0.05 MB" for a small DEX, and "1,50 MB" in some languages.
                val sizeStr = if (fileSize > 0) formatBinaryFileSize(fileSize.toLong()) else ""
                val text = appContext.getString(R.string.om_dex_action_details_format, version, sizeStr, classCount, methodCount)
                val foundSiblings = findSiblingDexPaths(path)
                text to foundSiblings
            }
            siblingDexPaths.clear()
            siblingDexPaths.addAll(siblings)
            siblingsReady = true
            if (isUiAlive) {
                binding.dexFileDetails.text = details
            }
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(binding.root)
            .create()

        fun launchEditorWithOptionalMultiSelect(initialTab: Int) {
            val hostActivity = activity as? FragmentActivity
            dialog.dismiss()
            if (hostActivity == null) return
            hostActivity.lifecycleScope.launch {
                val resolved = if (siblingsReady) {
                    siblingDexPaths.toList()
                } else {
                    withContext(Dispatchers.IO) { findSiblingDexPaths(path) }
                }
                if (hostActivity.isUiAlive) {
                    openDexEditor(hostActivity, path, resolved, initialTab)
                }
            }
        }

        // 1. Editor DEX+ (Completo)
        binding.btnModeEditorPlus.setOnClickListener {
            launchEditorWithOptionalMultiSelect(0)
        }

        // 2. Descompilar con JADX
        binding.btnModeDecompileJava.setOnClickListener {
            val hostActivity = activity as? FragmentActivity ?: return@setOnClickListener
            dialog.dismiss()
            val options = arrayOf(
                hostActivity.getString(R.string.om_dex_browse_java),
                hostActivity.getString(R.string.om_dex_export_java_zip)
            )
            hostActivity.showSafeDialog {
                setTitle(R.string.dex_decompile_java)
                setItems(options) { _, which ->
                    if (which == 0) {
                        val intent = Intent(hostActivity, DexEditorActivity::class.java).apply {
                            extraPath = path
                            putExtra(DexEditorActivity.EXTRA_INITIAL_TAB, 0)
                        }
                        hostActivity.startActivity(intent)
                    } else {
                        exportJavaZip(hostActivity, path)
                    }
                }
            }
        }

        // 3. Editor de Cadenas (String Pool)
        binding.btnModeStringPool.setOnClickListener {
            launchEditorWithOptionalMultiSelect(1)
        }

        // 4. Resumen e Información
        binding.btnModeSummary.setOnClickListener {
            val fm = parentFragmentManager
            dialog.dismiss()
            DexInfoDialogFragment.show(path, fm)
        }

        // 5. Editor Hexadecimal
        binding.btnModeHex.setOnClickListener {
            val hostActivity = activity as? FragmentActivity
            dialog.dismiss()
            if (hostActivity != null) {
                HexEditorActivity.start(hostActivity, path)
            }
        }

        // 6. Abrir como Texto
        binding.btnModeText.setOnClickListener {
            val hostActivity = activity as? FragmentActivity
            dialog.dismiss()
            if (hostActivity != null) {
                val intent = Intent(hostActivity, TextEditorActivity::class.java).apply {
                    extraPath = path
                }
                hostActivity.startActivity(intent)
            }
        }

        return dialog
    }

    private fun findSiblingDexPaths(path: Path): List<Path> {
        val parent = path.parent ?: return listOf(path)
        val dexPattern = Regex("""^classes\d*\.dex$""", RegexOption.IGNORE_CASE)
        return runCatching {
            val list = mutableListOf<Path>()
            Files.newDirectoryStream(parent).use { stream ->
                for (entry in stream) {
                    if (!Files.isDirectory(entry) &&
                        (entry == path || dexPattern.matches(entry.fileName.toString()))
                    ) {
                        list.add(entry)
                    }
                }
            }
            if (path !in list) list.add(path)
            list.sortWith(
                compareBy<Path>(
                    { DexEngine.dexFileOrder(it.fileName.toString()) },
                    { it.fileName.toString().lowercase() }
                )
            )
            list
        }.getOrDefault(listOf(path))
    }

    private fun openDexEditor(
        hostActivity: FragmentActivity,
        currentPath: Path,
        siblings: List<Path>,
        initialTab: Int
    ) {
        if (siblings.size <= 1) {
            val intent = Intent(hostActivity, DexEditorActivity::class.java).apply {
                extraPath = currentPath
                extraPathList = listOf(currentPath)
                putExtra(DexEditorActivity.EXTRA_INITIAL_TAB, initialTab)
            }
            hostActivity.startActivity(intent)
            return
        }
        val names = siblings.map { it.fileName.toString() }.toTypedArray()
        val checked = BooleanArray(siblings.size) { i -> siblings.size <= 6 || siblings[i] == currentPath }
        val currentIndex = siblings.indexOf(currentPath).coerceAtLeast(0)
        val builder = MaterialAlertDialogBuilder(hostActivity)
            .setTitle(hostActivity.getString(R.string.om_dex_select_files_title, siblings.size))
            .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val selected = siblings.filterIndexed { i, _ -> checked[i] }.ifEmpty { listOf(currentPath) }
                val intent = Intent(hostActivity, DexEditorActivity::class.java).apply {
                    extraPath = selected.first()
                    extraPathList = selected
                    putExtra(DexEditorActivity.EXTRA_INITIAL_TAB, initialTab)
                }
                hostActivity.startActivity(intent)
            }
            .setNeutralButton(R.string.select_all, null)
            .setNegativeButton(android.R.string.cancel, null)
        val dlg = builder.create()
        dlg.show()
        dlg.getButton(DialogInterface.BUTTON_NEUTRAL)?.setOnClickListener {
            val selectAll = !checked.all { it }
            val lv = dlg.listView
            for (i in checked.indices) {
                checked[i] = selectAll || i == currentIndex
                lv?.setItemChecked(i, checked[i])
            }
        }
    }

    private fun exportJavaZip(hostActivity: FragmentActivity, path: Path) {
        hostActivity.runWithProgressDialog(
            title = hostActivity.getString(R.string.dex_decompile_progress),
            initialMessage = hostActivity.getString(R.string.loading)
        ) { updateMessage ->
            try {
                val outZip = withContext(Dispatchers.IO) {
                    val prepared = DexEngine.prepareLocalDexFile(hostActivity, path)
                    val baseName = path.fileName.toString().removeSuffix(".dex")
                    val parentDir = if (path.isLinuxPath) path.toFile().parentFile ?: hostActivity.cacheDir else hostActivity.cacheDir
                    val zipFile = File(parentDir, "${baseName}_java_sources.zip")

                    JadxDecompilerEngine.decompileToZip(prepared, zipFile) { current, total, clsName ->
                        if (current % 15 == 0 || current == total) {
                            updateMessage(hostActivity.getString(R.string.om_dex_decompile_class_format, current, total, clsName))
                        }
                    }
                    zipFile
                }

                if (hostActivity.isUiAlive) {
                    hostActivity.showSafeDialog {
                        setTitle(R.string.dex_export_java_sources)
                        setMessage(hostActivity.getString(R.string.dex_decompile_success, outZip.name))
                        setPositiveButton(android.R.string.ok, null)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                e.printStackTrace()
                if (hostActivity.isUiAlive) {
                    Toast.makeText(
                        hostActivity,
                        hostActivity.getString(R.string.om_dex_decompile_error_format, e.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    companion object {
        fun show(path: Path, fragmentManager: FragmentManager) {
            DexActionDialogFragment().putArgs(Args(path)).show(fragmentManager, null)
        }
    }

    @Parcelize
    class Args(val path: @WriteWith<ParcelableParceler> Path) : ParcelableArgs
}
