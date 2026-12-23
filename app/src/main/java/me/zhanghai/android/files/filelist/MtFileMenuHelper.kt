/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatDialog
import androidx.core.view.isVisible
import me.zhanghai.android.files.R
import me.zhanghai.android.files.extensions.OmActionExecutor
import me.zhanghai.android.files.extensions.OmPluginAction
import me.zhanghai.android.files.extensions.OmPluginManager
import me.zhanghai.android.files.extensions.OmRunnerKind
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.fileSize
import me.zhanghai.android.files.file.formatMtDate
import me.zhanghai.android.files.file.formatSelectionSize
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.terminal.TerminalActivity
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.bindToLifecycle
import me.zhanghai.android.files.ui.dismissSafely

object MtFileMenuHelper {

    fun show(
        fragment: FileListFragment,
        file: FileItem
    ) {
        val context = fragment.requireContext()
        val activity = fragment.requireActivity()
        val selected = fragment.selectedFiles
        val targetFiles = if (file in selected && selected.size > 1) selected else fileItemSetOf(file)
        val isSingleFile = targetFiles.size <= 1
        val isBlockPartition = targetFiles.any {
            val p = it.path.toString()
            p.startsWith("/dev/block") || p.startsWith("/dev/")
        }
        val isReadOnly = file.path.fileSystem.isReadOnly || isBlockPartition
        val isDirectory = file.attributes.isDirectory
        val isArchivePath = file.path.isArchivePath
        // Entries of a ZIP, APK, JAR or AAR can be moved, deleted and renamed (the archive is rewritten).
        val isEditableArchive = isArchivePath && !isBlockPartition &&
            targetFiles.all { fragment.isEditableArchivePath(it.path) }
        val canEditEntries = !isReadOnly || isEditableArchive

        val dialog = AppCompatDialog(context)
        dialog.supportRequestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_mt_file_menu, null)
        dialog.setContentView(view)
        dialog.bindToLifecycle(fragment.viewLifecycleOwner)
        if (isSingleFile && !isDirectory && !isArchivePath && !isBlockPartition && file.path.isLinuxPath) {
            // Before the palette, which recolors these rows like the ones in the layout.
            addPluginActions(fragment, file, view as LinearLayout, dialog)
        }
        OpenManagerPalette.from(context).applyToDialogSurface(view, cornerRadiusDp = 12f, strokeWidthDp = 1f)

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val displayMetrics = context.resources.displayMetrics
            val targetWidth = (displayMetrics.widthPixels * 0.90).toInt().coerceAtMost(
                (420 * displayMetrics.density).toInt()
            )
            setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Close button
        view.findViewById<ImageView>(R.id.btnClose).setOnClickListener {
            dialog.dismissSafely()
        }

        // Header: File Icon, Name, Details & Tap to copy path / Long press to copy name
        val layoutFileHeader = view.findViewById<View>(R.id.layoutFileHeader)
        val ivFileMenuIcon = view.findViewById<ImageView>(R.id.ivFileMenuIcon)
        val tvFileName = view.findViewById<TextView>(R.id.tvFileName)
        val tvFileDetails = view.findViewById<TextView>(R.id.tvFileDetails)

        if (ivFileMenuIcon != null) {
            ivFileMenuIcon.setImageResource(FileIconHelper.getIconRes(file))
        }

        if (tvFileName != null) {
            tvFileName.text = if (isSingleFile) file.name else context.getString(R.string.om_items_selected, targetFiles.size)
        }

        if (tvFileDetails != null) {
            tvFileDetails.text = if (isSingleFile) {
                val dateStr = try {
                    file.attributes.lastModifiedTime().toInstant().formatMtDate()
                } catch (e: Exception) {
                    ""
                }
                if (isDirectory) {
                    if (dateStr.isNotEmpty()) context.getString(R.string.om_mt_folder_date_format, dateStr) else context.getString(R.string.om_mt_folder)
                } else {
                    val sizeStr = file.attributes.fileSize.formatHumanReadable(context)
                    if (dateStr.isNotEmpty()) "$sizeStr • $dateStr" else sizeStr
                }
            } else {
                // Folders' own entry size is not their size: they are counted instead, as in the bar.
                val sizeStr = formatSelectionSize(context, targetFiles)
                context.getString(R.string.om_size_items_selected, sizeStr, targetFiles.size)
            }
        }

        val copyPathAction = {
            val fullPath = if (isSingleFile) {
                file.path.toUserFriendlyString()
            } else {
                targetFiles.joinToString("\n") { it.path.toUserFriendlyString() }
            }
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("File Path", fullPath))
            me.zhanghai.android.files.util.Haptics.tap(view)
            Toast.makeText(context, context.getString(R.string.om_mt_path_copied_format, fullPath), Toast.LENGTH_SHORT).show()
        }

        val copyNameAction = {
            val nameToCopy = if (isSingleFile) {
                file.name
            } else {
                targetFiles.joinToString("\n") { it.name }
            }
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("File Name", nameToCopy))
            me.zhanghai.android.files.util.Haptics.longPress(view)
            Toast.makeText(context, context.getString(R.string.om_mt_name_copied_format, nameToCopy), Toast.LENGTH_SHORT).show()
            true
        }

        layoutFileHeader?.setOnClickListener { copyPathAction() }
        layoutFileHeader?.setOnLongClickListener { copyNameAction() }
        tvFileName?.setOnClickListener { copyPathAction() }
        tvFileName?.setOnLongClickListener { copyNameAction() }

        val fileListActivity = activity as? FileListActivity
        val opposite = fileListActivity?.getOppositeFragment(fragment)
        val oppositePath = opposite?.currentPath
        val isPanelA = fileListActivity?.isFragmentA(fragment) ?: true

        // 1. Copy / Extract with directional >> or <<
        val btnCopy = view.findViewById<LinearLayout>(R.id.btnCopy)
        val tvCopyLabel = view.findViewById<TextView>(R.id.tvCopyLabel)
        val isOppositeEditableArchive = oppositePath != null && fragment.isEditableArchivePath(oppositePath)
        val copyVerb = context.getString(
            if (isArchivePath && !isOppositeEditableArchive) R.string.om_mt_action_extract else R.string.om_mt_action_copy
        )

        if (oppositePath != null) {
            tvCopyLabel.text = if (isPanelA) "$copyVerb >>" else "<< $copyVerb"
        } else {
            tvCopyLabel.text = copyVerb
        }
        btnCopy.setOnClickListener {
            dialog.dismissSafely()
            if (isArchivePath) {
                if (oppositePath != null) {
                    fragment.copyFilesTo(targetFiles, oppositePath)
                } else {
                    fragment.copyFiles(targetFiles)
                }
            } else if (oppositePath != null) {
                fragment.copyFilesTo(targetFiles, oppositePath)
            } else {
                fragment.copyFiles(targetFiles)
            }
        }
        btnCopy.setOnLongClickListener {
            dialog.dismissSafely()
            fragment.copyFiles(targetFiles)
            true
        }

        // 2. Move with directional >> or <<
        val btnMove = view.findViewById<LinearLayout>(R.id.btnMove)
        val tvMoveLabel = view.findViewById<TextView>(R.id.tvMoveLabel)
        val isOppositeSame = (oppositePath != null && fragment.currentPath == oppositePath)
        val isOppositeArchive = (oppositePath?.isArchivePath == true)
        val isOppositeEditable = oppositePath != null && fragment.isEditableArchivePath(oppositePath)
        // The same folder in both panels does not disable the button: a tap says so, and a long
        // press still cuts to the clipboard, to paste somewhere else (user report).
        val moveBlocked = if (isEditableArchive || isOppositeEditable) {
            !canEditEntries || (isOppositeArchive && !isOppositeEditable)
        } else {
            isReadOnly || isArchivePath || isOppositeArchive || isBlockPartition
        }
        if (moveBlocked) {
            btnMove.alpha = 0.4f
            btnMove.isEnabled = false
            tvMoveLabel.text = context.getString(R.string.om_mt_action_move)
        } else {
            if (oppositePath != null) {
                tvMoveLabel.text = context.getString(if (isPanelA) R.string.om_mt_move_right_short else R.string.om_mt_move_left_short)
            } else {
                tvMoveLabel.text = context.getString(R.string.om_mt_action_move)
            }
            btnMove.setOnClickListener {
                dialog.dismissSafely()
                if (oppositePath != null) {
                    if (isOppositeSame) {
                        Toast.makeText(context, R.string.om_same_source_target, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    fragment.moveFilesTo(targetFiles, oppositePath)
                } else {
                    fragment.cutFiles(targetFiles)
                }
            }
            btnMove.setOnLongClickListener {
                dialog.dismissSafely()
                fragment.cutFiles(targetFiles)
                true
            }
        }

        // 3. Delete
        val btnDelete = view.findViewById<LinearLayout>(R.id.btnDelete)
        if (!canEditEntries || isBlockPartition) {
            btnDelete.alpha = 0.4f
            btnDelete.isEnabled = false
        } else {
            btnDelete.setOnClickListener {
                dialog.dismissSafely()
                fragment.confirmDeleteFiles(targetFiles)
            }
        }

        // 4. Rename
        val btnRename = view.findViewById<LinearLayout>(R.id.btnRename)
        if (!canEditEntries || !isSingleFile || isBlockPartition) {
            btnRename.alpha = 0.4f
            btnRename.isEnabled = false
        } else {
            btnRename.setOnClickListener {
                dialog.dismissSafely()
                fragment.showRenameFileDialog(file)
            }
        }

        // 5. Tools
        val btnTools = view.findViewById<LinearLayout>(R.id.btnTools)
        btnTools.setOnClickListener {
            dialog.dismissSafely()
            showToolsMenu(fragment, file, targetFiles)
        }

        // 6. Compress
        val btnCompress = view.findViewById<LinearLayout>(R.id.btnCompress)
        if (isArchivePath) {
            btnCompress.alpha = 0.4f
            btnCompress.isEnabled = false
        } else {
            btnCompress.setOnClickListener {
                dialog.dismissSafely()
                fragment.showCreateArchiveDialog(targetFiles)
            }
        }

        // 7. Properties
        val btnProperties = view.findViewById<LinearLayout>(R.id.btnProperties)
        if (!isSingleFile) {
            btnProperties.alpha = 0.4f
            btnProperties.isEnabled = false
        } else {
            btnProperties.setOnClickListener {
                dialog.dismissSafely()
                fragment.showPropertiesDialog(file)
            }
        }

        // 8. Share
        val btnShare = view.findViewById<LinearLayout>(R.id.btnShare)
        btnShare.setOnClickListener {
            dialog.dismissSafely()
            fragment.shareFiles(targetFiles)
        }

        // 9. Open with...
        val btnOpenWith = view.findViewById<LinearLayout>(R.id.btnOpenWith)
        if (isDirectory || !isSingleFile) {
            btnOpenWith.alpha = 0.4f
            btnOpenWith.isEnabled = false
        } else {
            btnOpenWith.setOnClickListener {
                dialog.dismissSafely()
                // The built-in viewers first (as MT); "Other apps" at the end of that grid.
                OpenFileAsDialogFragment.show(file.path, fragment.childFragmentManager)
            }
        }

        // 10. Add bookmark
        val btnAddBookmark = view.findViewById<LinearLayout>(R.id.btnAddBookmark)
        if (!isDirectory || !isSingleFile) {
            btnAddBookmark.alpha = 0.4f
            btnAddBookmark.isEnabled = false
        } else {
            btnAddBookmark.setOnClickListener {
                dialog.dismissSafely()
                fragment.addBookmark(file)
            }
        }

        // 11. Pin a folder to the top of its list
        val btnPinFolder = view.findViewById<LinearLayout>(R.id.btnPinFolder)
        if (!isDirectory || !isSingleFile || file.path.isArchivePath) {
            btnPinFolder.alpha = 0.4f
            btnPinFolder.isEnabled = false
        } else {
            val pinned = file.path.toString() in PinnedFolders.all(context)
            view.findViewById<TextView>(R.id.tvPinFolderLabel)
                .setText(if (pinned) R.string.om_action_unpin_folder else R.string.om_action_pin_folder)
            btnPinFolder.setOnClickListener {
                dialog.dismissSafely()
                fragment.togglePinned(file)
            }
        }

        // 12. Compare the two selected files (GitHub #26: select two, long press, compare, as in MT)
        val btnCompare = view.findViewById<LinearLayout>(R.id.btnCompare)
        val compared = targetFiles.toList()
        if (compared.size != 2 || compared.any { it.attributes.isDirectory }) {
            btnCompare.alpha = 0.4f
            btnCompare.isEnabled = false
        } else {
            btnCompare.setOnClickListener {
                dialog.dismissSafely()
                fragment.startActivity(FileCompareActivity.createIntent(context, compared[0].path, compared[1].path))
            }
        }

        dialog.show()
    }

    /**
     * One row per terminal action of the enabled plugins for this kind of file ("Run Python" on a
     * .py), above the usual ones. Without any, the menu gets no extra view.
     */
    private fun addPluginActions(
        fragment: FileListFragment,
        file: FileItem,
        root: LinearLayout,
        dialog: AppCompatDialog
    ) {
        val actions = OmPluginManager.fileActionsFor(file.extension)
            .filter { (_, action) -> action.runner.kind == OmRunnerKind.TERMINAL_COMMAND }
        if (actions.isEmpty()) return
        val context = root.context
        fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        val ripple = TypedValue().also {
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        }.resourceId
        for ((plugin, action) in actions) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(dp(12), 0, dp(8), 0)
                setBackgroundResource(ripple)
                setOnClickListener {
                    dialog.dismissSafely()
                    runPluginAction(fragment, file, plugin, action)
                }
            }
            row.addView(ImageView(context).apply {
                setImageResource(
                    if (action.icon == "terminal") R.drawable.terminal_icon_white_24dp else R.drawable.ic_perf_bolt_24dp
                )
                imageTintList = ColorStateList.valueOf(0xFFE0E0E0.toInt())
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            row.addView(TextView(context).apply {
                text = "${action.title} · ${plugin.name}"
                setTextColor(Color.WHITE)
                textSize = 14f
                setPaddingRelative(dp(12), 0, 0, 0)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            rows.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        }

        // Above the grid of actions, the last child. Many plugins scroll in the space of 2.5 rows.
        val section = if (actions.size <= 2) rows else ScrollView(context).apply { addView(rows) }
        val height = if (actions.size <= 2) ViewGroup.LayoutParams.WRAP_CONTENT else dp(124)
        root.addView(
            section, root.childCount - 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
        )
        root.addView(
            View(context).apply { setBackgroundColor(0xFF383838.toInt()) },
            root.childCount - 1,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        )
    }

    private fun runPluginAction(
        fragment: FileListFragment,
        file: FileItem,
        plugin: me.zhanghai.android.files.extensions.OmPluginManifest,
        action: OmPluginAction
    ) {
        val context = fragment.context ?: return
        runCatching {
            val settings = me.zhanghai.android.files.extensions.OmPluginManager.settingsFor(plugin.id)
            val (command, cwd) = OmActionExecutor.buildTerminalInvocation(action, file.path.toString(), settings)
            val forceRoot = settings["use_root"]?.equals("true", ignoreCase = true)
            fragment.startActivity(
                TerminalActivity.createIntent(
                    context,
                    path = cwd,
                    command = command,
                    forceRoot = if (forceRoot == true) true else null
                )
            )
        }.onFailure {
            Toast.makeText(context, it.message ?: it.toString(), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showToolsMenu(
        fragment: FileListFragment,
        file: FileItem,
        targetFiles: FileItemSet
    ) {
        val context = fragment.requireContext()
        val activity = fragment.requireActivity()
        val isSingleFile = targetFiles.size <= 1
        val isBlockPartition = targetFiles.any {
            val p = it.path.toString()
            p.startsWith("/dev/block") || p.startsWith("/dev/")
        }
        val isReadOnly = file.path.fileSystem.isReadOnly || isBlockPartition
        val isDirectory = file.attributes.isDirectory
        val isArchivePath = file.path.isArchivePath

        val dialog = AppCompatDialog(context)
        dialog.supportRequestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_mt_tools_menu, null)
        dialog.setContentView(view)
        dialog.bindToLifecycle(fragment.viewLifecycleOwner)
        OpenManagerPalette.from(context).applyToDialogSurface(view, cornerRadiusDp = 12f, strokeWidthDp = 1f)

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val displayMetrics = context.resources.displayMetrics
            val targetWidth = (displayMetrics.widthPixels * 0.90).toInt().coerceAtMost(
                (420 * displayMetrics.density).toInt()
            )
            setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        view.findViewById<ImageView>(R.id.btnCloseTools).setOnClickListener {
            dialog.dismissSafely()
        }

        // Dividir archivo
        val toolSplitFile = view.findViewById<LinearLayout>(R.id.toolSplitFile)
        if (!isDirectory && !isArchivePath && isSingleFile && !isBlockPartition) {
            toolSplitFile.setOnClickListener {
                dialog.dismissSafely()
                fragment.splitFile(file)
            }
        } else {
            toolSplitFile.alpha = 0.4f
            toolSplitFile.isEnabled = false
        }

        // Unir archivos
        val toolMergeFiles = view.findViewById<LinearLayout>(R.id.toolMergeFiles)
        if (FileSplitMergeHelper.isSplitPart(file) && isSingleFile && !isBlockPartition) {
            toolMergeFiles.setOnClickListener {
                dialog.dismissSafely()
                fragment.mergeFiles(file)
            }
        } else {
            toolMergeFiles.alpha = 0.4f
            toolMergeFiles.isEnabled = false
        }

        // Cifrar archivo
        val toolEncryptFile = view.findViewById<LinearLayout>(R.id.toolEncryptFile)
        if (!isDirectory && !isArchivePath && isSingleFile && !isBlockPartition && !FileEncryptDecryptHelper.isEncryptedFile(file)) {
            toolEncryptFile.setOnClickListener {
                dialog.dismissSafely()
                FileEncryptDecryptHelper.showEncryptDialog(activity, file) {
                    fragment.viewModel.reload()
                }
            }
        } else {
            toolEncryptFile.alpha = 0.4f
            toolEncryptFile.isEnabled = false
        }

        // Descifrar archivo
        val toolDecryptFile = view.findViewById<LinearLayout>(R.id.toolDecryptFile)
        if (!isDirectory && !isArchivePath && isSingleFile && !isBlockPartition && FileEncryptDecryptHelper.isEncryptedFile(file)) {
            toolDecryptFile.setOnClickListener {
                dialog.dismissSafely()
                FileEncryptDecryptHelper.showDecryptDialog(activity, file) {
                    fragment.viewModel.reload()
                }
            }
        } else {
            toolDecryptFile.alpha = 0.4f
            toolDecryptFile.isEnabled = false
        }

        // Intercambiar nombres de archivos
        val toolSwapNames = view.findViewById<LinearLayout>(R.id.toolSwapNames)
        if (!isReadOnly) {
            toolSwapNames.setOnClickListener {
                dialog.dismissSafely()
                val list = targetFiles.toList()
                if (list.size == 2) {
                    FileSwapNamesHelper.swap(context, list[0].path, list[1].path) {
                        fragment.viewModel.clearSelectedFiles()
                        fragment.viewModel.reload()
                    }
                } else {
                    fragment.swapFileNames(file)
                }
            }
        } else {
            toolSwapNames.alpha = 0.4f
            toolSwapNames.isEnabled = false
        }

        // Crear enlace simbólico
        val toolCreateSymlink = view.findViewById<LinearLayout>(R.id.toolCreateSymlink)
        if (!isArchivePath && isSingleFile && !isBlockPartition) {
            toolCreateSymlink.setOnClickListener {
                dialog.dismissSafely()
                fragment.createSymlink(file)
            }
        } else {
            toolCreateSymlink.alpha = 0.4f
            toolCreateSymlink.isEnabled = false
        }

        // Crear acceso directo
        val toolCreateShortcut = view.findViewById<LinearLayout>(R.id.toolCreateShortcut)
        if (isSingleFile) {
            toolCreateShortcut.setOnClickListener {
                dialog.dismissSafely()
                fragment.createShortcut(file)
            }
        } else {
            toolCreateShortcut.alpha = 0.4f
            toolCreateShortcut.isEnabled = false
        }

        // Permisos
        val toolPermissions = view.findViewById<LinearLayout>(R.id.toolPermissions)
        if (!isReadOnly && !isArchivePath && isSingleFile) {
            toolPermissions.setOnClickListener {
                dialog.dismissSafely()
                fragment.showPermissionsDialog(file)
            }
        } else {
            toolPermissions.alpha = 0.4f
            toolPermissions.isEnabled = false
        }

        // Exportar lista de archivos
        val toolExportList = view.findViewById<LinearLayout>(R.id.toolExportList)
        toolExportList.setOnClickListener {
            dialog.dismissSafely()
            val allFiles = fragment.viewModel.fileListStateful.value ?: emptyList()
            ExportFileListHelper.showDialog(activity, fragment.currentPath, allFiles, targetFiles.toList()) {
                fragment.viewModel.clearSelectedFiles()
            }
        }

        // Extraer archivo
        val toolExtract = view.findViewById<LinearLayout>(R.id.toolExtract)
        if (file.isExtractable && isSingleFile) {
            toolExtract.isVisible = true
            toolExtract.setOnClickListener {
                dialog.dismissSafely()
                fragment.extractFile(file)
            }
        } else {
            toolExtract.isVisible = false
        }

        // Copiar ruta
        val toolCopyPath = view.findViewById<LinearLayout>(R.id.toolCopyPath)
        toolCopyPath.setOnClickListener {
            dialog.dismissSafely()
            fragment.copyPath(file)
        }

        val isApk = !isDirectory && file.name.endsWith(".apk", ignoreCase = true)
        val isApktoolProj = isDirectory && ApktoolHelper.isApktoolProject(file.path)

        // Inyector de Toast y Diálogo
        val toolInjectToast = view.findViewById<LinearLayout>(R.id.toolInjectToast)
        if (isApk && isSingleFile) {
            toolInjectToast.isVisible = true
            toolInjectToast.setOnClickListener {
                dialog.dismissSafely()
                ToastDialogInjectDialogFragment.show(file, fragment)
            }
        } else {
            toolInjectToast.isVisible = false
        }

        // Limpiador de Toasts y Diálogos
        val toolCleanToasts = view.findViewById<LinearLayout>(R.id.toolCleanToasts)
        if (isApk && isSingleFile) {
            toolCleanToasts.isVisible = true
            toolCleanToasts.setOnClickListener {
                dialog.dismissSafely()
                ToastDialogCleanDialogFragment.show(file, fragment)
            }
        } else {
            toolCleanToasts.isVisible = false
        }

        // Edición Rápida de APK
        val toolQuickEditApk = view.findViewById<LinearLayout>(R.id.toolQuickEditApk)
        if (isApk && isSingleFile) {
            toolQuickEditApk.isVisible = true
            toolQuickEditApk.setOnClickListener {
                dialog.dismissSafely()
                ApkQuickEditDialogFragment.show(file, fragment)
            }
        } else {
            toolQuickEditApk.isVisible = false
        }

        // Descompilar APK (Apktool)
        val toolDecompileApk = view.findViewById<LinearLayout>(R.id.toolDecompileApk)
        if (isApk && isSingleFile) {
            toolDecompileApk.isVisible = true
            toolDecompileApk.setOnClickListener {
                dialog.dismissSafely()
                ApktoolHelper.decompileApk(activity, file.path) {
                    fragment.viewModel.reload()
                }
            }
        } else {
            toolDecompileApk.isVisible = false
        }

        // Descompilar a Java (JADX)
        val toolDecompileJava = view.findViewById<LinearLayout>(R.id.toolDecompileJava)
        if (isApk && isSingleFile) {
            toolDecompileJava?.isVisible = true
            toolDecompileJava?.setOnClickListener {
                dialog.dismissSafely()
                ApktoolHelper.decompileJava(activity, file.path) {
                    fragment.viewModel.reload()
                }
            }
        } else {
            toolDecompileJava?.isVisible = false
        }

        // Recompilar APK (Apktool)
        val toolRecompileApk = view.findViewById<LinearLayout>(R.id.toolRecompileApk)
        if (isApktoolProj && isSingleFile) {
            toolRecompileApk.isVisible = true
            toolRecompileApk.setOnClickListener {
                dialog.dismissSafely()
                ApktoolHelper.recompileApk(activity, file.path) {
                    fragment.viewModel.reload()
                }
            }
        } else {
            toolRecompileApk.isVisible = false
        }

        // Firmar APK
        val toolSignApk = view.findViewById<LinearLayout>(R.id.toolSignApk)
        if (isApk && isSingleFile) {
            toolSignApk.isVisible = true
            toolSignApk.setOnClickListener {
                dialog.dismissSafely()
                ApkSignerHelper.showSignDialog(activity, file.path) {
                    fragment.viewModel.reload()
                }
            }
        } else {
            toolSignApk.isVisible = false
        }

        // Verificar firma
        val toolVerifySignature = view.findViewById<LinearLayout>(R.id.toolVerifySignature)
        if (isApk && isSingleFile) {
            toolVerifySignature.isVisible = true
            toolVerifySignature.setOnClickListener {
                dialog.dismissSafely()
                ApkSignerHelper.showVerifySignatureDialog(activity, file.path)
            }
        } else {
            toolVerifySignature.isVisible = false
        }

        dialog.show()
    }
}
