/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.fileproperties

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java8.nio.file.FileVisitResult
import java8.nio.file.FileVisitor
import java8.nio.file.Files
import java8.nio.file.Path
import java8.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.packageManager
import me.zhanghai.android.files.compat.longVersionCodeCompat
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.asFileSize
import me.zhanghai.android.files.file.fileSize
import me.zhanghai.android.files.file.isText
import me.zhanghai.android.files.filelist.FileIconHelper
import me.zhanghai.android.files.filelist.ScriptRunnerHelper
import me.zhanghai.android.files.filelist.extension
import me.zhanghai.android.files.filelist.getMimeTypeName
import me.zhanghai.android.files.filelist.name
import me.zhanghai.android.files.filelist.toUserFriendlyString
import me.zhanghai.android.files.fileproperties.permission.MtPermissionsHelper
import me.zhanghai.android.files.fileproperties.permission.SetGroupDialogFragment
import me.zhanghai.android.files.fileproperties.permission.SetOwnerDialogFragment
import me.zhanghai.android.files.fileproperties.permission.SetSeLinuxContextDialogFragment
import me.zhanghai.android.files.provider.archive.ArchiveFileAttributes
import me.zhanghai.android.files.provider.archive.archiveFile
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.PosixFileAttributes
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.dismissSafely
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.getPackageArchiveInfoCompat
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.show
import me.zhanghai.android.files.util.viewModels
import me.zhanghai.android.files.viewer.text.TextEditorActivity
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32

class FilePropertiesDialogFragment : AppCompatDialogFragment() {
    private val args by args<Args>()

    // Shared view model retained for child dialogs (SetOwner / SetGroup / SetSeLinuxContext)
    private val viewModel by viewModels { { FilePropertiesFileViewModel(args.file) } }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        // Initialize shared fileLiveData
        viewModel.fileLiveData

        val view = LayoutInflater.from(context).inflate(R.layout.dialog_mt_file_properties, null)
        val palette = OpenManagerPalette.from(context)

        val ivIcon = view.findViewById<ImageView>(R.id.ivPropIcon)
        val tvTitle = view.findViewById<TextView>(R.id.tvPropTitle)
        val tvSubtitle = view.findViewById<TextView>(R.id.tvPropSubtitle)
        val table = view.findViewById<TableLayout>(R.id.tableProperties)

        val btnAction1 = view.findViewById<Button>(R.id.btnPropAction1)
        val btnAction2 = view.findViewById<Button>(R.id.btnPropAction2)
        val btnAction3 = view.findViewById<Button>(R.id.btnPropAction3)
        val btnAction4 = view.findViewById<Button>(R.id.btnPropAction4)

        val file = args.file
        val path = file.path
        val isDir = file.attributes.isDirectory
        val isPartition = !isDir && PartitionInspector.isPartitionPath(path)
        val isScript = !isDir && ScriptRunnerHelper.isExecutableOrScript(file)
        val isApk = !isDir && (file.name.endsWith(".apk", ignoreCase = true) ||
            file.mimeType.value == "application/vnd.android.package-archive")

        ivIcon.setImageResource(FileIconHelper.getIconRes(file))
        tvTitle.text = file.name
        tvSubtitle.text = when {
            isPartition -> getString(R.string.om_prop_partition_subtitle)
            isDir -> getString(R.string.file_properties_basic)
            isScript -> getString(R.string.om_prop_script_subtitle)
            else -> "${file.getMimeTypeName(context)} (${file.mimeType.value})"
        }

        fun copyText(label: String, value: CharSequence?) {
            val str = value?.toString()?.removeSuffix("  ✎")?.trim() ?: return
            if (str.isNotBlank() && str != "-") {
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cb?.setPrimaryClip(ClipData.newPlainText(label, str))
                Toast.makeText(context, getString(R.string.om_label_copied_format, label), Toast.LENGTH_SHORT).show()
            }
        }

        tvTitle.setOnClickListener { copyText(getString(R.string.om_label_name), tvTitle.text) }

        val density = context.resources.displayMetrics.density
        val defaultValueColor = if (palette.isDark && !palette.isAmoled) {
            Color.parseColor("#E0E0E0")
        } else {
            palette.textPrimary
        }
        val defaultLabelColor = if (palette.isDark && !palette.isAmoled) {
            Color.parseColor("#9E9E9E")
        } else {
            palette.textSecondary
        }
        fun addRow(
            label: String,
            initialValue: String,
            valueColor: Int = defaultValueColor,
            boldValue: Boolean = false,
            singleLineMiddle: Boolean = false,
            onClick: ((TextView) -> Unit)? = null
        ): Pair<TableRow, TextView> {
            val row = TableRow(context).apply {
                val vPad = (4 * density).toInt()
                setPadding(0, vPad, 0, vPad)
                gravity = Gravity.CENTER_VERTICAL
            }
            val tvLabel = TextView(context).apply {
                layoutParams = TableRow.LayoutParams((115 * density).toInt(), TableRow.LayoutParams.WRAP_CONTENT)
                text = label
                setTextColor(defaultLabelColor)
                textSize = 13f
            }
            val tvVal = TextView(context).apply {
                layoutParams = TableRow.LayoutParams(0, TableRow.LayoutParams.WRAP_CONTENT, 1f)
                text = initialValue
                setTextColor(valueColor)
                textSize = 13f
                if (boldValue) {
                    setTypeface(typeface, Typeface.BOLD)
                }
                if (singleLineMiddle) {
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                }
            }
            if (onClick != null) {
                row.isClickable = true
                row.isFocusable = true
                val clickListener = View.OnClickListener { onClick(tvVal) }
                row.setOnClickListener(clickListener)
                tvVal.setOnClickListener(clickListener)
            } else {
                val copyListener = View.OnClickListener { copyText(label, tvVal.text) }
                row.setOnClickListener(copyListener)
                tvVal.setOnClickListener(copyListener)
            }
            row.addView(tvLabel)
            row.addView(tvVal)
            table.addView(row)
            return row to tvVal
        }

        // 1. Basic Information Rows (APK Info style)
        addRow(getString(R.string.file_properties_basic_name), file.name)

        if (path.isArchivePath) {
            val archiveFile = path.archiveFile
            addRow(
                getString(R.string.file_properties_basic_archive_file),
                archiveFile.toUserFriendlyString(),
                singleLineMiddle = true
            )
            val attributes = file.attributes as? ArchiveFileAttributes
            if (attributes != null) {
                addRow(getString(R.string.file_properties_basic_archive_entry), attributes.entryName())
            }
        } else {
            val parentPath = path.parent
            if (parentPath != null) {
                addRow(
                    getString(R.string.file_properties_basic_parent_directory),
                    parentPath.toUserFriendlyString(),
                    singleLineMiddle = true
                )
            }
            addRow(getString(R.string.om_prop_full_path), path.toUserFriendlyString(), singleLineMiddle = true)
        }

        if (isPartition) {
            addRow(
                getString(R.string.file_properties_basic_type),
                getString(R.string.om_prop_block_device)
            )
        } else {
            addRow(
                getString(R.string.file_properties_basic_type),
                "${file.getMimeTypeName(context)} (${file.mimeType.value})"
            )
        }

        val symbolicLinkTarget = file.symbolicLinkTarget
        if (symbolicLinkTarget != null) {
            addRow(getString(R.string.file_properties_basic_symbolic_link_target), symbolicLinkTarget)
        }

        val tvSizeOrContents: TextView
        if (isDir) {
            val (_, tvContents) = addRow(
                getString(R.string.file_properties_basic_contents),
                getString(R.string.om_prop_calculating)
            )
            tvSizeOrContents = tvContents
            // Red dot while calculating, green once finished (GitHub #23).
            val dotPx = (8 * resources.displayMetrics.density).toInt()
            val statusDot = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setSize(dotPx, dotPx)
                setColor(0xFFEF5350.toInt())
            }
            tvContents.compoundDrawablePadding = (6 * resources.displayMetrics.density).toInt()
            tvContents.setCompoundDrawablesRelativeWithIntrinsicBounds(statusDot, null, null, null)
            // Like MT Manager, the count and size grow while the walk runs instead of
            // showing "Calculating…" until it ends (issue #13).
            fun showContents(folders: Int, files: Int, bytes: Long, done: Boolean = false) {
                if (!isAdded) return
                val humanSize = bytes.asFileSize().formatHumanReadable(context)
                tvContents.text = getString(R.string.om_props_folders_files_size, folders, files, humanSize)
                if (done) {
                    statusDot.setColor(0xFF66BB6A.toInt())
                    tvContents.invalidate()
                }
            }
            lifecycleScope.launch(Dispatchers.IO) {
                val walkScope = this
                var folderCount = 0
                var fileCount = 0
                var totalBytes = 0L
                var lastShown = 0L
                fun postProgress(folders: Int, files: Int, bytes: Long) {
                    walkScope.launch(Dispatchers.Main) { showContents(folders, files, bytes) }
                }
                val native = me.zhanghai.android.files.filejob.NativeWalk.dirSize(path) { files, dirs, bytes ->
                    if (isActive) postProgress(dirs.toInt(), files.toInt(), bytes)
                    isActive
                }
                if (native != null) {
                    fileCount = native[0].toInt()
                    folderCount = native[1].toInt()
                    totalBytes = native[2]
                } else try {
                    Files.walkFileTree(path, object : FileVisitor<Path> {
                        override fun preVisitDirectory(
                            dir: Path,
                            attrs: BasicFileAttributes
                        ): FileVisitResult {
                            if (dir != path) folderCount++
                            return if (isActive) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
                        }

                        override fun visitFile(
                            visited: Path,
                            attrs: BasicFileAttributes
                        ): FileVisitResult {
                            fileCount++
                            totalBytes += attrs.size()
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastShown >= PROGRESS_INTERVAL_MS) {
                                lastShown = now
                                postProgress(folderCount, fileCount, totalBytes)
                            }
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
                withContext(Dispatchers.Main) { showContents(folderCount, fileCount, totalBytes, done = true) }
            }
        } else {
            val sizeBytes = file.attributes.fileSize
            val (_, tvSize) = addRow(
                getString(R.string.file_properties_basic_size),
                sizeBytes.formatHumanReadableWithBytes(context)
            )
            tvSizeOrContents = tvSize
        }

        if (isPartition) {
            val (_, tvFormat) = addRow(getString(R.string.om_prop_partition_format), getString(R.string.om_prop_analyzing_signature))
            val (_, tvDetails) = addRow(getString(R.string.om_prop_technical_details), getString(R.string.om_prop_reading_info))
            lifecycleScope.launch(Dispatchers.IO) {
                val report = PartitionInspector.inspect(path, context)
                withContext(Dispatchers.Main) {
                    if (!isAdded) return@withContext
                    tvFormat.text = "${report.formatName} (${report.magicDescription})"
                    tvFormat.setTextColor(Color.parseColor("#81C784"))
                    tvDetails.text = report.details ?: getString(R.string.om_prop_low_level_partition)
                    if (report.sizeBytes > 0 && file.attributes.fileSize.value == 0L) {
                        tvSizeOrContents.text = report.sizeBytes.asFileSize().formatHumanReadableWithBytes(context)
                    }
                }
            }
        }

        val lastModMillis = try { file.attributes.lastModifiedTime().toMillis() } catch (_: Throwable) { 0L }
        val modFormatted = if (lastModMillis > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(lastModMillis))
        } else {
            "-"
        }
        addRow(getString(R.string.file_properties_basic_last_modification_time), modFormatted)

        // 2. Interactive Permissions & Ownership Rows (MT Manager style)
        var tvPermissionsRef: TextView? = null
        if (!path.isArchivePath) {
            val permInfo = MtPermissionsHelper.getPermissions(context, path, file)
            val (_, tvPerm) = addRow(
                label = getString(R.string.file_properties_permission_mode),
                initialValue = "${permInfo.displayString}  ✎",
                valueColor = Color.parseColor("#64B5F6"),
                boldValue = true
            ) { tv ->
                MtPermissionsHelper.showPermissionsDialog(
                    context = context,
                    path = path,
                    fileItem = file
                ) { updated ->
                    tv.text = "${updated.displayString}  ✎"
                }
            }
            tvPermissionsRef = tvPerm

            val posixAttrs = file.attributes as? PosixFileAttributes
            if (!permInfo.ownerDisplay.isNullOrBlank()) {
                addRow(
                    label = getString(R.string.file_properties_permission_owner),
                    initialValue = permInfo.ownerDisplay,
                    onClick = if (posixAttrs?.owner() != null) {
                        { SetOwnerDialogFragment.show(file, this@FilePropertiesDialogFragment) }
                    } else null
                )
            }
            if (!permInfo.groupDisplay.isNullOrBlank()) {
                addRow(
                    label = getString(R.string.file_properties_permission_group),
                    initialValue = permInfo.groupDisplay,
                    onClick = if (posixAttrs?.group() != null) {
                        { SetGroupDialogFragment.show(file, this@FilePropertiesDialogFragment) }
                    } else null
                )
            }
            if (!permInfo.seLinuxContext.isNullOrBlank()) {
                addRow(
                    label = getString(R.string.file_properties_permission_selinux_context),
                    initialValue = permInfo.seLinuxContext,
                    singleLineMiddle = true,
                    onClick = if (posixAttrs?.seLinuxContext() != null) {
                        { SetSeLinuxContextDialogFragment.show(file, this@FilePropertiesDialogFragment) }
                    } else null
                )
            }
        }

        // 3. Script-Specific Details (if executable or script)
        if (isScript) {
            val isElf = ScriptRunnerHelper.isElfBinary(path)
            val (_, tvInterp) = addRow(getString(R.string.om_prop_interpreter), if (isElf) getString(R.string.om_prop_elf_native) else "/system/bin/sh")
            if (isElf) {
                val (_, tvArch) = addRow(getString(R.string.om_prop_architecture), getString(R.string.om_prop_analyzing_elf))
                val (_, tvAudit) = addRow(getString(R.string.om_prop_audit), getString(R.string.om_prop_analyzing_elf_security))
                lifecycleScope.launch(Dispatchers.IO) {
                    val elfReport = me.zhanghai.android.files.filelist.ElfInspector.inspect(path)
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        tvInterp.text = elfReport.interpreter ?: if (elfReport.isDynamic) getString(R.string.om_prop_elf_dynamic) else getString(R.string.om_prop_elf_static)
                        tvArch.text = "${elfReport.machineArch} · ${if (elfReport.isPie) "PIE ✓" else "Non-PIE ⚠️"}"
                        if (elfReport.totalFindings > 0) {
                            tvAudit.text = getString(R.string.om_prop_risks_detected_format, elfReport.totalFindings)
                            tvAudit.setTextColor(Color.parseColor("#FFB74D"))
                        } else {
                            tvAudit.text = getString(R.string.om_prop_safe_binary)
                            tvAudit.setTextColor(Color.parseColor("#81C784"))
                        }
                    }
                }
            } else {
                val (rowLe, tvLe) = addRow(getString(R.string.om_prop_line_format), getString(R.string.om_prop_analyzing))
                val (_, tvStats) = addRow(getString(R.string.om_prop_lines), getString(R.string.om_prop_analyzing))
                lifecycleScope.launch(Dispatchers.IO) {
                    var shebang: String? = null
                    var lines = 0
                    var hasCrlf = false
                    try {
                        path.newInputStream().use { s ->
                            val bytes = s.readBytes()
                            for (i in bytes.indices) {
                                if (bytes[i] == '\n'.code.toByte()) {
                                    lines++
                                    if (i > 0 && bytes[i - 1] == '\r'.code.toByte()) hasCrlf = true
                                }
                            }
                            if (lines == 0 && bytes.isNotEmpty()) lines = 1
                        }
                        path.newInputStream().use { s ->
                            BufferedReader(InputStreamReader(s, StandardCharsets.UTF_8)).use { r ->
                                val first = r.readLine()
                                if (first != null && first.startsWith("#!")) {
                                    shebang = first.trim()
                                }
                            }
                        }
                    } catch (_: Throwable) {}
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        if (!shebang.isNullOrBlank()) {
                            tvInterp.text = shebang
                        }
                        tvStats.text = getString(R.string.om_prop_lines_utf8_format, lines)
                        if (hasCrlf) {
                            tvLe.text = getString(R.string.om_prop_crlf_convert)
                            tvLe.setTextColor(Color.parseColor("#FFB74D"))
                            val convertClick = View.OnClickListener {
                                lifecycleScope.launch(Dispatchers.IO) {
                                    try {
                                        val raw = Files.readAllBytes(path)
                                        val converted = String(raw, StandardCharsets.UTF_8)
                                            .replace("\r\n", "\n")
                                            .replace("\r", "\n")
                                            .toByteArray(StandardCharsets.UTF_8)
                                        Files.write(path, converted)
                                        withContext(Dispatchers.Main) {
                                            if (!isAdded) return@withContext
                                            tvLe.text = "LF (Unix)"
                                            tvLe.setTextColor(Color.parseColor("#81C784"))
                                            tvSizeOrContents.text = converted.size.toLong().asFileSize().formatHumanReadableWithBytes(context)
                                            Toast.makeText(context, R.string.file_properties_script_convert_success, Toast.LENGTH_SHORT).show()
                                        }
                                    } catch (e: Exception) {
                                        withContext(Dispatchers.Main) {
                                            if (!isAdded) return@withContext
                                            Toast.makeText(context, getString(R.string.om_error_format, e.message ?: ""), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            rowLe.setOnClickListener(convertClick)
                            tvLe.setOnClickListener(convertClick)
                        } else {
                            tvLe.text = "LF (Unix)"
                            tvLe.setTextColor(Color.parseColor("#81C784"))
                        }
                    }
                }
            }
        }

        // 4. APK-Specific Details (if APK)
        if (isApk) {
            try {
                var flags = PackageManager.GET_SIGNATURES
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    flags = flags or PackageManager.GET_SIGNING_CERTIFICATES
                }
                val (pkgInfo, closeable) = packageManager.getPackageArchiveInfoCompat(path, flags)
                closeable.use {
                    if (pkgInfo != null) {
                        val appInfo = pkgInfo.applicationInfo
                        if (appInfo != null) {
                            try {
                                appInfo.sourceDir = path.toUserFriendlyString()
                                appInfo.publicSourceDir = path.toUserFriendlyString()
                                appInfo.loadIcon(packageManager)?.let { ivIcon.setImageDrawable(it) }
                                val label = appInfo.loadLabel(packageManager)?.toString()
                                if (!label.isNullOrBlank()) tvTitle.text = label
                            } catch (_: Throwable) {}
                        }
                        tvSubtitle.text = "v${pkgInfo.versionName ?: "1.0"} (${pkgInfo.longVersionCodeCompat})"
                        addRow(getString(R.string.om_prop_package), pkgInfo.packageName ?: "-")
                        addRow(getString(R.string.om_prop_version), "v${pkgInfo.versionName ?: "1.0"} (${pkgInfo.longVersionCodeCompat})")
                        if (appInfo != null) {
                            val minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) appInfo.minSdkVersion else 0
                            addRow("SDK (Min / Target)", "API $minSdk / API ${appInfo.targetSdkVersion}")
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        // 5. Checksums / Hashes Function
        var hashesCalculated = false
        fun calculateAndShowHashes() {
            if (hashesCalculated || isDir) return
            val pathStr = path.toString()
            if (pathStr == "/dev/zero" || pathStr == "/dev/urandom" || pathStr == "/dev/random" || pathStr.startsWith("/dev/pts/")) {
                Toast.makeText(context, R.string.om_prop_checksums_unsupported, Toast.LENGTH_SHORT).show()
                return
            }
            hashesCalculated = true
            btnAction2.isEnabled = false
            btnAction2.alpha = 0.5f

            val calculatingText = getString(R.string.om_prop_calculating)
            val (_, tvCrc) = addRow("CRC32", calculatingText)
            val (_, tvMd5) = addRow("MD5", calculatingText)
            val (_, tvSha1) = addRow("SHA-1", calculatingText)
            val (_, tvSha256) = addRow("SHA-256", calculatingText)

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val crc = CRC32()
                    val md5 = MessageDigest.getInstance("MD5")
                    val sha1 = MessageDigest.getInstance("SHA-1")
                    val sha256 = MessageDigest.getInstance("SHA-256")
                    path.newInputStream().use { inp ->
                        val buf = ByteArray(16384)
                        var n: Int
                        while (inp.read(buf).also { n = it } != -1 && isActive) {
                            crc.update(buf, 0, n)
                            md5.update(buf, 0, n)
                            sha1.update(buf, 0, n)
                            sha256.update(buf, 0, n)
                        }
                    }
                    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
                    val crcHex = "%08x".format(crc.value)
                    val md5Hex = md5.digest().toHex()
                    val sha1Hex = sha1.digest().toHex()
                    val sha256Hex = sha256.digest().toHex()
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        tvCrc.text = crcHex
                        tvMd5.text = md5Hex
                        tvSha1.text = sha1Hex
                        tvSha256.text = sha256Hex
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        tvMd5.text = getString(R.string.om_error_format, e.message ?: "")
                    }
                }
            }
        }

        // Auto-calculate hashes for small/medium files (<= 16 MB), but not for raw partitions
        if (!isDir && !isPartition && file.attributes.size() in 1..(16 * 1024 * 1024L)) {
            calculateAndShowHashes()
        }

        val dialog = MaterialAlertDialogBuilder(context, theme)
            .setView(view)
            .create()
        val windowBgColor = if (palette.isDark && !palette.isAmoled) {
            Color.parseColor("#303030")
        } else {
            palette.dialogBg
        }
        dialog.window?.setBackgroundDrawable(ColorDrawable(windowBgColor))

        // Bottom Buttons Bar (APK Info style)
        if (!path.isArchivePath) {
            btnAction1.visibility = View.VISIBLE
            btnAction1.text = getString(R.string.file_properties_permission)
            btnAction1.setTextColor(Color.parseColor("#2196F3"))
            btnAction1.setOnClickListener {
                MtPermissionsHelper.showPermissionsDialog(
                    context = context,
                    path = path,
                    fileItem = file
                ) { updated ->
                    tvPermissionsRef?.text = "${updated.displayString}  ✎"
                }
            }
        }

        if (!isDir) {
            if (!hashesCalculated) {
                btnAction2.visibility = View.VISIBLE
                btnAction2.text = "HASH"
                btnAction2.setTextColor(Color.parseColor("#FF9800"))
                btnAction2.setOnClickListener {
                    calculateAndShowHashes()
                }
            }
        } else {
            btnAction2.visibility = View.VISIBLE
            btnAction2.text = getString(R.string.om_prop_btn_copy_path)
            btnAction2.setTextColor(Color.parseColor("#FF9800"))
            btnAction2.setOnClickListener {
                copyText(getString(R.string.om_prop_label_path), path.toUserFriendlyString())
            }
        }

        val extLower = file.extension.lowercase()
        val isEditableText = !isDir && (isScript || file.mimeType.isText ||
            extLower in setOf("txt", "log", "md", "json", "xml", "html", "css", "js", "py", "java", "kt", "smali", "ini", "conf", "properties", "yaml", "yml"))

        if (isScript) {
            btnAction3.visibility = View.VISIBLE
            btnAction3.text = getString(R.string.script_action_execute)
            btnAction3.setTextColor(Color.parseColor("#4CAF50"))
            btnAction3.setOnClickListener {
                val act = activity
                dialog.dismissSafely()
                if (act != null) {
                    ScriptRunnerHelper.showScriptActionDialog(act, file)
                }
            }
        } else if (isEditableText) {
            btnAction3.visibility = View.VISIBLE
            btnAction3.text = getString(R.string.script_action_edit)
            btnAction3.setTextColor(Color.parseColor("#FFFFFF"))
            btnAction3.setOnClickListener {
                dialog.dismissSafely()
                val intent = Intent(context, TextEditorActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    extraPath = path
                }
                startActivity(intent)
            }
        }

        btnAction4.visibility = View.VISIBLE
        btnAction4.text = getString(android.R.string.ok)
        btnAction4.setTextColor(Color.parseColor("#2196F3"))
        btnAction4.setOnClickListener {
            dialog.dismissSafely()
        }

        palette.applyToDialogSurface(view)

        return dialog
    }

    companion object {
        private const val PROGRESS_INTERVAL_MS = 150L

        fun show(file: FileItem, fragment: Fragment) {
            FilePropertiesDialogFragment().putArgs(Args(file)).show(fragment)
        }
    }

    @Parcelize
    class Args(val file: FileItem) : ParcelableArgs
}
