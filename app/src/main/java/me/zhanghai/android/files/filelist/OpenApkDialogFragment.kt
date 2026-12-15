/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import java.security.MessageDigest
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.parcelize.Parcelize
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.packageManager
import me.zhanghai.android.files.compat.longVersionCodeCompat
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.provider.document.isDocumentPath
import me.zhanghai.android.files.provider.document.resolver.DocumentResolver
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.file.fileSize
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import me.zhanghai.android.files.ui.dismissSafely
import me.zhanghai.android.files.ui.isUiAlive
import me.zhanghai.android.files.ui.runWithProgressDialog
import me.zhanghai.android.files.ui.showSafeDialog
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.getPackageArchiveInfoCompat
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.show
import me.zhanghai.android.files.util.valueCompat
import com.android.apksig.ApkVerifier
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.appmanager.AppDetailsViewerHelper
import me.zhanghai.android.files.provider.archive.createArchiveRootPath
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.viewer.dex.JadxDecompilerEngine

class OpenApkDialogFragment : AppCompatDialogFragment() {
    private val args by args<Args>()

    private val listener: Listener
        get() = requireParentFragment() as Listener

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_mt_apk_info, null)

        val ivIcon = view.findViewById<ImageView>(R.id.ivApkIcon)
        val tvLabel = view.findViewById<TextView>(R.id.tvApkLabel)
        val tvVersion = view.findViewById<TextView>(R.id.tvApkVersion)
        val tvPackage = view.findViewById<TextView>(R.id.tvApkPackage)
        val tvVersionCode = view.findViewById<TextView>(R.id.tvApkVersionCode)
        val tvSize = view.findViewById<TextView>(R.id.tvApkSize)
        val tvSignature = view.findViewById<TextView>(R.id.tvApkSignature)
        val tvProtection = view.findViewById<TextView>(R.id.tvApkProtection)
        val tvTargetSdk = view.findViewById<TextView>(R.id.tvApkTargetSdk)
        val tvMinSdk = view.findViewById<TextView>(R.id.tvApkMinSdk)
        val tvInstalled = view.findViewById<TextView>(R.id.tvApkInstalled)

        val rowDataDir = view.findViewById<TableRow>(R.id.rowApkDataDir)
        val rowApkPath = view.findViewById<TableRow>(R.id.rowApkPath)
        val rowFirstInstall = view.findViewById<TableRow>(R.id.rowApkFirstInstall)
        val rowLastUpdate = view.findViewById<TableRow>(R.id.rowApkLastUpdate)
        val rowUid = view.findViewById<TableRow>(R.id.rowApkUid)

        val tvDataDir = view.findViewById<TextView>(R.id.tvApkDataDir)
        val tvApkPath = view.findViewById<TextView>(R.id.tvApkPath)
        val tvFirstInstall = view.findViewById<TextView>(R.id.tvApkFirstInstall)
        val tvLastUpdate = view.findViewById<TextView>(R.id.tvApkLastUpdate)
        val tvUid = view.findViewById<TextView>(R.id.tvApkUid)

        val btnMore = view.findViewById<ImageButton>(R.id.btnApkMore)
        val btnView = view.findViewById<Button>(R.id.btnApkView)
        val btnInstall = view.findViewById<Button>(R.id.btnApkInstall)

        val file = args.file
        val sizeStr = file.attributes.fileSize.formatHumanReadable(context)
        tvSize.text = sizeStr
        tvProtection.text = getString(R.string.om_apk_protection_none)

        val rowPermissions = view.findViewById<TableRow>(R.id.rowApkPermissions)
        val tvPermissions = view.findViewById<TextView>(R.id.tvApkPermissions)
        val initialPerm = me.zhanghai.android.files.fileproperties.permission.MtPermissionsHelper.getPermissions(
            context, file.path, file
        )
        tvPermissions?.text = "${initialPerm.displayString}  ✎"
        val openPermDialog = View.OnClickListener {
            me.zhanghai.android.files.fileproperties.permission.MtPermissionsHelper.showPermissionsDialog(
                context = context,
                path = file.path,
                fileItem = file
            ) { updated ->
                tvPermissions?.text = "${updated.displayString}  ✎"
            }
        }
        rowPermissions?.setOnClickListener(openPermDialog)
        tvPermissions?.setOnClickListener(openPermDialog)

        fun copyToClipboard(label: String, text: CharSequence?) {
            val textStr = text?.toString() ?: return
            if (textStr.isNotEmpty() && textStr != "-") {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(label, textStr))
                Toast.makeText(context, getString(R.string.om_label_copied_format, label), Toast.LENGTH_SHORT).show()
            }
        }

        tvPackage.setOnClickListener { copyToClipboard(getString(R.string.om_prop_package), tvPackage.text) }
        tvLabel.setOnClickListener { copyToClipboard(getString(R.string.om_label_name), tvLabel.text) }
        tvDataDir?.setOnClickListener { copyToClipboard(getString(R.string.om_apk_data_path), tvDataDir.text) }
        tvApkPath?.setOnClickListener { copyToClipboard(getString(R.string.om_apk_apk_path), tvApkPath.text) }
        tvUid?.setOnClickListener { copyToClipboard("UID", tvUid.text) }

        val layoutIconContainer = view.findViewById<View>(R.id.layoutApkIconContainer) ?: ivIcon
        val openViewerListener = View.OnClickListener {
            showAppIconViewer(ivIcon.drawable, tvLabel.text.toString(), tvPackage.text.toString())
        }
        ivIcon.setOnClickListener(openViewerListener)
        layoutIconContainer.setOnClickListener(openViewerListener)

        var parsedPackageName: String? = null
        var hasSignatureMismatch = false
        var hasVersionDowngrade = false
        var installedVersionLabel: String? = null
        var apkVersionLabel: String? = null

        fun showInstalledRows(visible: Boolean) {
            rowDataDir?.isVisible = visible
            rowApkPath?.isVisible = visible
            rowFirstInstall?.isVisible = visible
            rowLastUpdate?.isVisible = visible
            rowUid?.isVisible = visible
        }

        fun showNotInstalled() {
            tvInstalled.text = context.getString(R.string.om_apk_not_installed)
            tvInstalled.setTextColor(Color.parseColor("#E57373"))
            showInstalledRows(false)
        }

        fun showUnreadable() {
            tvLabel.text = file.name
            ivIcon.setImageResource(R.drawable.file_apk_icon)
            tvPackage.text = file.name
            tvVersion.text = "-"
            tvVersionCode.text = "-"
            tvSignature.text = "-"
            tvMinSdk.text = "-"
            tvTargetSdk.text = "-"
            showNotInstalled()
        }

        // The dialog opens at once with the name and size; the rest is read in the background.
        // Checking the signature reads the whole APK (seconds for a 1 GB one): it comes last and
        // fills in its row when done, instead of freezing the screen before the dialog appears.
        tvLabel.text = file.name
        ivIcon.setImageResource(R.drawable.file_apk_icon)
        for (textView in listOf(tvPackage, tvVersion, tvVersionCode, tvMinSdk, tvTargetSdk, tvInstalled)) {
            textView.text = "…"
        }
        tvSignature.text = getString(R.string.om_apk_checking_signature)
        showInstalledRows(false)

        lifecycleScope.launch {
            val basic = withContext(Dispatchers.IO) { readBasicApkInfo(file) }
            if (!isAdded) return@launch
            val packageInfo = basic?.packageInfo
            if (basic == null || packageInfo == null) {
                showUnreadable()
                return@launch
            }
            parsedPackageName = packageInfo.packageName
            tvLabel.text = basic.label ?: file.name
            if (basic.icon != null) ivIcon.setImageDrawable(basic.icon) else ivIcon.setImageResource(R.drawable.file_apk_icon)
            val appInfo = packageInfo.applicationInfo
            if (appInfo != null) {
                tvMinSdk.text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    "Android ${getSdkName(appInfo.minSdkVersion)} (API ${appInfo.minSdkVersion})"
                } else {
                    "API ?"
                }
                tvTargetSdk.text = "Android ${getSdkName(appInfo.targetSdkVersion)} (API ${appInfo.targetSdkVersion})"
            } else {
                tvMinSdk.text = "-"
                tvTargetSdk.text = "-"
            }
            val apkVersionCode = packageInfo.longVersionCodeCompat
            val apkVersionName = packageInfo.versionName ?: "1.0"
            tvPackage.text = packageInfo.packageName ?: file.name
            tvVersion.text = "v$apkVersionName"
            tvVersionCode.text = apkVersionCode.toString()
            apkVersionLabel = "v$apkVersionName ($apkVersionCode)"

            val installedInfo = basic.installed
            if (installedInfo != null) {
                val installedCode = installedInfo.longVersionCodeCompat
                hasVersionDowngrade = isVersionDowngrade(apkVersionCode, installedCode)
                installedVersionLabel = "v${installedInfo.versionName} ($installedCode)"
                tvInstalled.text = installedVersionLabel
                tvInstalled.setTextColor(Color.parseColor("#81C784"))
                val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                installedInfo.applicationInfo?.let { installedAppInfo ->
                    tvDataDir?.text = installedAppInfo.dataDir ?: "-"
                    tvApkPath?.text = installedAppInfo.sourceDir ?: "-"
                    tvUid?.text = installedAppInfo.uid.toString()
                }
                tvFirstInstall?.text = dateFormat.format(Date(installedInfo.firstInstallTime))
                tvLastUpdate?.text = dateFormat.format(Date(installedInfo.lastUpdateTime))
                showInstalledRows(true)
            } else {
                showNotInstalled()
            }

            val signature = withContext(Dispatchers.IO) {
                readSignatureInfo(file, packageInfo.packageName, installedInfo)
            }
            if (!isAdded) return@launch
            // Like MT Manager: the schemes found in the file ("V1 + V2 + V3"), whether or not the
            // framework could verify it (a417, a419: it said "Unsigned" for signed APKs).
            val schemes = signature.schemes.joinToString(" + ")
            tvSignature.text = when {
                signature.schemes.isEmpty() -> getString(R.string.om_apk_sig_unsigned)
                signature.verified == false -> getString(R.string.om_apk_sig_unverified, schemes)
                else -> schemes
            }
            if (signature.schemes.isNotEmpty() && signature.verified == false) {
                tvSignature.setTextColor(Color.parseColor("#FFB74D"))
            }
            if (signature.protections.isNotEmpty()) {
                tvProtection.text = "⚠️ " + signature.protections.joinToString(", ")
                tvProtection.setTextColor(Color.parseColor("#FFB74D"))
            }
            hasSignatureMismatch = signature.apkSha256 != null && signature.installedSha256 != null &&
                signature.apkSha256 != signature.installedSha256
            if (hasSignatureMismatch && installedInfo != null) {
                tvInstalled.text = "v${installedInfo.versionName} (${installedInfo.longVersionCodeCompat}) • " +
                    context.getString(R.string.om_apk_other_signature)
                tvInstalled.setTextColor(Color.parseColor("#FFB74D"))
            } else if (hasVersionDowngrade && installedInfo != null) {
                tvInstalled.text = "v${installedInfo.versionName} (${installedInfo.longVersionCodeCompat}) • " +
                    context.getString(R.string.om_apk_newer_installed)
                tvInstalled.setTextColor(Color.parseColor("#FFB74D"))
            }
        }

        val isRootAvailable = ApkInstallHelper.isRootAvailable()
        val isShizukuAvailable = ApkInstallHelper.isShizukuAvailable()
        val palette = OpenManagerPalette.from(context)
        palette.applyToDialogSurface(view, cornerRadiusDp = 16f)

        val dialog = MaterialAlertDialogBuilder(context)
            .setView(view)
            .create()
        dialog.setOnShowListener {
            if (!palette.isDark || palette.isAmoled) {
                val density = context.resources.displayMetrics.density
                dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f * density
                    setColor(palette.dialogBg)
                })
            }
        }

        btnView.setOnClickListener {
            dialog.dismissSafely()
            listener.viewApk(file)
        }

        btnInstall.setOnClickListener {
            val hostActivity = activity as? FragmentActivity
            val capturedListener = listener
            val targetPkg = parsedPackageName
            if (hasSignatureMismatch && !isRootAvailable && targetPkg != null) {
                dialog.dismissSafely()
                val dialogContext = hostActivity ?: context
                MaterialAlertDialogBuilder(dialogContext)
                    .setTitle(R.string.om_apk_sig_mismatch_title)
                    .setMessage(dialogContext.getString(R.string.om_apk_sig_mismatch_message, targetPkg))
                    .setPositiveButton(R.string.om_apk_clone_package) { _, _ ->
                        if (hostActivity != null) {
                            ApkQuickEditDialogFragment.show(file, hostActivity)
                        }
                    }
                    .setNeutralButton(R.string.om_apk_uninstall_current) { _, _ ->
                        try {
                            dialogContext.startActivity(
                                Intent(Intent.ACTION_DELETE, Uri.fromParts("package", targetPkg, null))
                            )
                        } catch (_: Exception) {}
                    }
                    .setNegativeButton(R.string.om_apk_try_install) { _, _ ->
                        if (isShizukuAvailable && hostActivity != null) {
                            installApkWithShizuku(hostActivity, file)
                        } else {
                            capturedListener.installApk(file)
                        }
                    }
                    .show()
                return@setOnClickListener
            }
            if (hasVersionDowngrade && !isRootAvailable && targetPkg != null) {
                dialog.dismissSafely()
                val dialogContext = hostActivity ?: context
                MaterialAlertDialogBuilder(dialogContext)
                    .setTitle(R.string.om_apk_downgrade_title)
                    .setMessage(
                        dialogContext.getString(
                            R.string.om_apk_downgrade_message,
                            targetPkg,
                            installedVersionLabel ?: "?",
                            apkVersionLabel ?: "?"
                        )
                    )
                    .setPositiveButton(R.string.om_apk_uninstall_and_install) { _, _ ->
                        capturedListener.uninstallAndInstallApk(targetPkg, file)
                    }
                    .setNegativeButton(R.string.om_apk_try_install) { _, _ ->
                        if (isShizukuAvailable && hostActivity != null) {
                            installApkWithShizuku(hostActivity, file)
                        } else {
                            capturedListener.installApk(file)
                        }
                    }
                    .setNeutralButton(android.R.string.cancel, null)
                    .show()
                return@setOnClickListener
            }
            dialog.dismissSafely()
            when {
                isRootAvailable -> capturedListener.installApkWithRoot(file)
                isShizukuAvailable && hostActivity != null -> installApkWithShizuku(hostActivity, file)
                else -> capturedListener.installApk(file)
            }
        }

        btnMore.setOnClickListener {
            val optionsList = mutableListOf(
                ApkFunctionOption(getString(R.string.apk_quick_edit), R.drawable.edit_icon, Color.parseColor("#FF9800")),
                ApkFunctionOption(getString(R.string.om_apk_clone_title), R.drawable.copy_icon_control_normal_24dp, Color.parseColor("#7E57C2")),
                ApkFunctionOption(getString(R.string.view), R.drawable.visibility_icon_white_24dp, Color.parseColor("#2196F3"))
            )
            if (isRootAvailable) {
                optionsList.add(ApkFunctionOption(getString(R.string.install_root), R.drawable.ic_root_generic, Color.parseColor("#4CAF50")))
            }
            if (isShizukuAvailable) {
                optionsList.add(ApkFunctionOption(getString(R.string.om_apk_install_shizuku), R.drawable.ic_shizuku, Color.parseColor("#1565C0")))
            }
            optionsList.addAll(listOf(
                ApkFunctionOption(getString(R.string.om_app_view_components), R.drawable.ic_apps_white_24dp, Color.parseColor("#42A5F5")),
                ApkFunctionOption(getString(R.string.om_app_view_manifest), R.drawable.document_icon_white_24dp, Color.parseColor("#FFCA28")),
                ApkFunctionOption(getString(R.string.om_arsc_trans_mode), R.drawable.omedit_translate, Color.parseColor("#29B6F6")),
                ApkFunctionOption(getString(R.string.om_apk_antisplit), R.drawable.ic_apktool_antisplit, Color.parseColor("#FFB300")),
                ApkFunctionOption(getString(R.string.om_apk_decompile_jadx), R.drawable.ic_open_as_code, Color.parseColor("#64B5F6")),
                ApkFunctionOption(getString(R.string.om_apk_decompile_apktool), R.drawable.ic_apktool_decompile, Color.parseColor("#FFA000")),
                ApkFunctionOption(getString(R.string.toast_dialog_inject_title), R.drawable.ic_toast_inject, Color.parseColor("#FFCA28")),
                ApkFunctionOption(getString(R.string.toast_dialog_clean_title), R.drawable.ic_toast_clean, Color.parseColor("#EF5350")),
                ApkFunctionOption(getString(R.string.om_apk_strip_debug_title), R.drawable.ic_apk_optimize, Color.parseColor("#26C6DA")),
                ApkFunctionOption(getString(R.string.apk_sign), R.drawable.ic_apktool_sign, Color.parseColor("#4CAF50")),
                ApkFunctionOption(getString(R.string.om_apk_generate_keystore), R.drawable.ic_keystore_key, Color.parseColor("#5C6BC0")),
                ApkFunctionOption(getString(R.string.om_tool_verify_sig), R.drawable.ic_apktool_verify, Color.parseColor("#AB47BC")),
                ApkFunctionOption(getString(R.string.om_apk_copy_pkg_name), R.drawable.copy_icon_control_normal_24dp, Color.parseColor("#B0BEC5")),
                ApkFunctionOption(getString(R.string.om_apk_extract), R.drawable.ic_apk_extract, Color.parseColor("#26A69A")),
                ApkFunctionOption(getString(R.string.apk_optimize), R.drawable.ic_apk_optimize, Color.parseColor("#00897B"))
            ))

            val adapter = object : android.widget.ArrayAdapter<ApkFunctionOption>(
                context,
                R.layout.item_dialog_action_with_icon,
                optionsList
            ) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val row = convertView ?: LayoutInflater.from(context)
                        .inflate(R.layout.item_dialog_action_with_icon, parent, false)
                    val item = getItem(position)!!
                    val iv = row.findViewById<ImageView>(R.id.ivActionIcon)
                    val tv = row.findViewById<TextView>(R.id.tvActionTitle)
                    iv.setImageResource(item.iconRes)
                    iv.setColorFilter(item.iconTint)
                    tv.text = item.title
                    tv.setTextColor(palette.textPrimary)
                    return row
                }
            }

            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.apk_function)
                .setAdapter(adapter) { _, which ->
                    val chosen = optionsList[which].title
                    when (chosen) {
                        getString(R.string.view) -> {
                            dialog.dismissSafely()
                            listener.viewApk(file)
                        }
                        getString(R.string.install_root) -> {
                            dialog.dismissSafely()
                            listener.installApkWithRoot(file)
                        }
                        getString(R.string.om_apk_install_shizuku) -> {
                            val hostActivity = activity as? FragmentActivity
                            dialog.dismissSafely()
                            if (hostActivity != null) {
                                installApkWithShizuku(hostActivity, file)
                            }
                        }
                        getString(R.string.om_apk_clone_title) -> {
                            (activity as? FragmentActivity)?.let { ApkQuickEditDialogFragment.showClone(file, it) }
                        }
                        getString(R.string.apk_quick_edit) -> {
                            val hostActivity = requireActivity()
                            dialog.dismissSafely()
                            ApkQuickEditDialogFragment.show(file, hostActivity)
                        }
                        getString(R.string.om_app_view_components) -> {
                            val hostActivity = activity as? FragmentActivity ?: requireActivity() as? FragmentActivity
                            dialog.dismissSafely()
                            if (hostActivity != null) {
                                inspectApkWithStaging(
                                    hostActivity = hostActivity,
                                    file = file,
                                    errorTitleRes = R.string.om_apk_components_error_format
                                ) { apkJavaFile ->
                                    AppDetailsViewerHelper.showComponentsViewer(
                                        hostActivity,
                                        parsedPackageName ?: "",
                                        file.name,
                                        apkJavaFile
                                    )
                                }
                            }
                        }
                        getString(R.string.om_app_view_manifest) -> {
                            val hostActivity = activity as? FragmentActivity ?: requireActivity() as? FragmentActivity
                            dialog.dismissSafely()
                            if (hostActivity != null) {
                                inspectApkWithStaging(
                                    hostActivity = hostActivity,
                                    file = file,
                                    errorTitleRes = R.string.om_apk_manifest_error_format
                                ) { apkJavaFile ->
                                    AppDetailsViewerHelper.showManifestViewer(
                                        hostActivity,
                                        apkJavaFile,
                                        file.name
                                    )
                                }
                            }
                        }
                        getString(R.string.om_arsc_trans_mode) -> {
                            val hostActivity = activity as? FragmentActivity
                            dialog.dismissSafely()
                            if (hostActivity != null) {
                                val arscPath = file.path.createArchiveRootPath().resolve("resources.arsc")
                                hostActivity.startActivity(
                                    Intent(hostActivity, me.zhanghai.android.files.viewer.arsc.ArscTranslationActivity::class.java).apply {
                                        extraPath = arscPath
                                    }
                                )
                            }
                        }
                        getString(R.string.om_apk_antisplit) -> {
                            dialog.dismissSafely()
                            val fragment = (activity as? FileListActivity)?.activeFragment
                            if (fragment != null) {
                                val allApks = (0 until fragment.itemCountSafe()).mapNotNull { fragment.getItemSafe(it) }
                                    .filter { it.name.endsWith(".apk", ignoreCase = true) }
                                if (allApks.size > 1) {
                                    fragment.showAntiSplitDialogForFiles(allApks)
                                } else {
                                    Toast.makeText(context, R.string.om_apk_no_other_splits, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        getString(R.string.om_apk_decompile_jadx) -> {
                            dialog.dismissSafely()
                            decompileApkToJava(file)
                        }
                        getString(R.string.om_apk_decompile_apktool) -> {
                            val hostActivity = requireActivity()
                            dialog.dismissSafely()
                            ApktoolHelper.decompileApk(hostActivity, file.path) { targetDir ->
                                if (targetDir != null) {
                                    (hostActivity as? FileListActivity)?.activeFragment?.reload()
                                }
                            }
                        }
                        getString(R.string.toast_dialog_inject_title) -> {
                            val hostActivity = requireActivity()
                            dialog.dismissSafely()
                            ToastDialogInjectDialogFragment.show(file, hostActivity)
                        }
                        getString(R.string.om_apk_strip_debug_title) -> {
                            val hostActivity = requireActivity()
                            dialog.dismissSafely()
                            stripApkDebugInfo(hostActivity, file)
                        }
                        getString(R.string.toast_dialog_clean_title) -> {
                            val hostActivity = requireActivity()
                            dialog.dismissSafely()
                            ToastDialogCleanDialogFragment.show(file, hostActivity)
                        }
                        getString(R.string.apk_sign) -> {
                            val hostActivity = requireActivity()
                            dialog.dismissSafely()
                            ApkSignerHelper.showSignDialog(hostActivity, file.path) { targetPath ->
                                if (targetPath != null) {
                                    (hostActivity as? FileListActivity)?.activeFragment?.reload()
                                }
                            }
                        }
                        getString(R.string.om_apk_generate_keystore) -> {
                            val hostActivity = requireActivity()
                            dialog.dismissSafely()
                            val parentDir = try {
                                file.path.parent?.toFile()?.absolutePath ?: "/storage/emulated/0/Download"
                            } catch (_: Exception) {
                                "/storage/emulated/0/Download"
                            }
                            KeystoreGeneratorDialogFragment.show(hostActivity, parentDir) {
                                (hostActivity as? FileListActivity)?.activeFragment?.reload()
                            }
                        }
                        getString(R.string.om_tool_verify_sig) -> {
                            ApkSignerHelper.showVerifySignatureDialog(requireActivity(), file.path)
                        }
                        getString(R.string.om_apk_copy_pkg_name) -> {
                            val pkg = parsedPackageName ?: tvPackage.text.toString()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Package Name", pkg))
                            Toast.makeText(context, getString(R.string.om_apk_pkg_copied_format, pkg), Toast.LENGTH_SHORT).show()
                        }
                        getString(R.string.om_apk_extract) -> {
                            dialog.dismissSafely()
                            val activity = activity as? FileListActivity ?: return@setAdapter
                            val activeFrag = activity.activeFragment ?: return@setAdapter
                            val opposite = activity.getOppositeFragment(activeFrag)
                            val dest = opposite?.currentPath ?: java8.nio.file.Paths.get("/storage/emulated/0/Download")
                            activeFrag.copyFilesTo(fileItemSetOf(file), dest)
                        }
                        getString(R.string.apk_optimize) -> {
                            Toast.makeText(context, R.string.om_apk_already_zipaligned, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .show()
        }

        return dialog
    }

    private fun inspectApkWithStaging(
        hostActivity: FragmentActivity,
        file: FileItem,
        errorTitleRes: Int,
        onReady: (File) -> Unit
    ) {
        if (file.path.isLinuxPath) {
            try {
                onReady(file.path.toFile())
            } catch (e: Exception) {
                Toast.makeText(hostActivity, hostActivity.getString(errorTitleRes, e.message ?: ""), Toast.LENGTH_SHORT).show()
            }
            return
        }
        hostActivity.runWithProgressDialog(
            title = file.name,
            initialMessage = hostActivity.getString(R.string.loading)
        ) {
            var stagedFile: File? = null
            try {
                val targetFile = withContext(Dispatchers.IO) {
                    val tmp = File(hostActivity.cacheDir, "om_inspect_${System.currentTimeMillis()}.apk")
                    file.path.newInputStream().use { input ->
                        FileOutputStream(tmp).use { output -> input.copyTo(output, bufferSize = 65536) }
                    }
                    tmp
                }
                stagedFile = targetFile
                if (hostActivity.isUiAlive) {
                    onReady(targetFile)
                }
            } catch (e: Exception) {
                if (hostActivity.isUiAlive) {
                    Toast.makeText(hostActivity, hostActivity.getString(errorTitleRes, e.message ?: ""), Toast.LENGTH_SHORT).show()
                }
            } finally {
                stagedFile?.delete()
            }
        }
    }

    private fun installApkWithShizuku(hostActivity: FragmentActivity, file: FileItem) {
        hostActivity.runWithProgressDialog(
            title = hostActivity.getString(R.string.om_apk_shizuku_installing_title),
            initialMessage = hostActivity.getString(R.string.om_apk_shizuku_installing_msg)
        ) {
            val (success, message) = ApkInstallHelper.installWithShizuku(hostActivity, file)
            if (!hostActivity.isUiAlive) return@runWithProgressDialog
            if (success) {
                Toast.makeText(hostActivity, message, Toast.LENGTH_LONG).show()
            } else {
                hostActivity.showSafeDialog {
                    setTitle(R.string.om_apk_shizuku_install_failed)
                    setMessage(message)
                    setPositiveButton(android.R.string.ok, null)
                }
            }
        }
    }

    private fun decompileApkToJava(file: FileItem) {
        val hostActivity = activity ?: return
        ApktoolHelper.decompileJava(hostActivity, file.path) { targetDir ->
            if (targetDir != null) {
                (activity as? FileListActivity)?.activeFragment?.reload()
            }
        }
    }

    private class BasicApkInfo(
        val packageInfo: PackageInfo?,
        val label: String?,
        val icon: android.graphics.drawable.Drawable?,
        val installed: PackageInfo?
    )

    private class SignatureInfo(
        val schemes: List<String>,
        /** Whether apksig verifies it as this device would; null when it could not tell. */
        val verified: Boolean?,
        val apkSha256: String?,
        val installedSha256: String?,
        val protections: List<String>
    )

    /** Manifest, label and icon only (fast: no signature check), plus the installed version. */
    private fun readBasicApkInfo(file: FileItem): BasicApkInfo? = try {
        val packageManager = requireContext().packageManager
        val (packageInfo, closeable) = packageManager.getPackageArchiveInfoCompat(file.path, 0)
        closeable.use {
            if (packageInfo == null) {
                BasicApkInfo(null, null, null, null)
            } else {
                val appInfo = packageInfo.applicationInfo
                appInfo?.let {
                    try {
                        it.sourceDir = file.path.toUserFriendlyString()
                        it.publicSourceDir = file.path.toUserFriendlyString()
                    } catch (_: Exception) {
                    }
                }
                val label = appInfo?.let { runCatching { it.loadLabel(packageManager).toString() }.getOrNull() }
                val icon = appInfo?.let { runCatching { it.loadIcon(packageManager) }.getOrNull() }
                val installed = packageInfo.packageName?.let {
                    runCatching { packageManager.getPackageInfo(it, 0) }.getOrNull()
                }
                BasicApkInfo(packageInfo, label, icon, installed)
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }

    /**
     * The slow part: the schemes, signer and packer read from the APK itself, then a full apksig
     * verification. Not getPackageArchiveInfo(GET_SIGNING_CERTIFICATES): it gives no signer at all
     * for APKs it will not verify, which showed signed ones as unsigned (a417, a419).
     */
    private fun readSignatureInfo(file: FileItem, packageName: String?, installed: PackageInfo?): SignatureInfo {
        val path = file.path
        var closeable: Closeable? = null
        try {
            val apk = when {
                path.isLinuxPath -> path.toFile()
                path.isDocumentPath -> {
                    val pfd = DocumentResolver.openParcelFileDescriptor(path as DocumentResolver.Path, "r")
                    closeable = pfd
                    File("/proc/self/fd/${pfd.fd}")
                }
                else -> return SignatureInfo(emptyList(), null, null, null, emptyList())
            }
            val info = ApkSignatureInspector.inspect(apk)
            val verified = if (info.schemes.isEmpty()) {
                null
            } else {
                try {
                    // As this device checks it; an explicit version also keeps apksig away from
                    // the manifest, which protected APKs make unreadable to it.
                    ApkVerifier.Builder(apk)
                        .setMinCheckedPlatformVersion(Build.VERSION.SDK_INT)
                        .build()
                        .verify()
                        .isVerified
                } catch (e: Exception) {
                    android.util.Log.w("OpenApk", "apksig could not check ${file.name}", e)
                    null
                }
            }
            return SignatureInfo(
                info.schemes, verified, info.certificateSha256, readInstalledSha256(packageName, installed),
                info.protections
            )
        } catch (e: Exception) {
            e.printStackTrace()
            return SignatureInfo(emptyList(), null, null, readInstalledSha256(packageName, installed), emptyList())
        } finally {
            try {
                closeable?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun readInstalledSha256(packageName: String?, installed: PackageInfo?): String? {
        if (packageName == null || installed == null) return null
        val packageManager = context?.packageManager ?: return null
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return runCatching { getSigningCertSha256(packageManager.getPackageInfo(packageName, flags)) }.getOrNull()
            ?: installed.applicationInfo?.sourceDir?.let { dir ->
                runCatching { ApkSignatureInspector.inspect(File(dir)).certificateSha256 }.getOrNull()
            }
    }

    private fun getSigningCertSha256(info: PackageInfo?): String? {
        if (info == null) return null
        val bytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray()
        }
        if (bytes == null) return null
        return try {
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun getSdkName(apiLevel: Int): String = when (apiLevel) {
        21 -> "5.0"
        22 -> "5.1"
        23 -> "6.0"
        24 -> "7.0"
        25 -> "7.1"
        26 -> "8.0"
        27 -> "8.1"
        28 -> "9"
        29 -> "10"
        30 -> "11"
        31 -> "12"
        32 -> "12L"
        33 -> "13"
        34 -> "14"
        35 -> "15"
        36 -> "16"
        else -> "$apiLevel"
    }

    private fun showAppIconViewer(icon: Drawable?, appName: String, packageName: String) {
        val context = requireContext()
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_app_icon_viewer, null)
        val ivLarge = dialogView.findViewById<ImageView>(R.id.ivLargeAppIcon)
        val tvName = dialogView.findViewById<TextView>(R.id.tvViewerAppName)
        val tvPkg = dialogView.findViewById<TextView>(R.id.tvViewerAppPackage)
        val tvDimensions = dialogView.findViewById<TextView>(R.id.tvViewerIconDimensions)
        val btnClose = dialogView.findViewById<ImageButton>(R.id.btnCloseIconViewer)
        val btnSave = dialogView.findViewById<Button>(R.id.btnSaveAppIcon)

        tvName.text = appName
        tvPkg.text = packageName

        val bitmap = if (icon != null) {
            val w = if (icon.intrinsicWidth > 0) icon.intrinsicWidth else 512
            val h = if (icon.intrinsicHeight > 0) icon.intrinsicHeight else 512
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            icon.setBounds(0, 0, canvas.width, canvas.height)
            icon.draw(canvas)
            bmp
        } else null

        if (bitmap != null) {
            ivLarge.setImageBitmap(bitmap)
            tvDimensions.text = "${bitmap.width} × ${bitmap.height} px"
        } else {
            ivLarge.setImageResource(R.drawable.file_apk_icon)
            tvDimensions.text = tvDimensions.context.getString(R.string.om_apk_icon_vector)
        }

        OpenManagerPalette.from(context).applyToDialogSurface(dialogView, cornerRadiusDp = 14f)
        val viewerDialog = MaterialAlertDialogBuilder(context)
            .setView(dialogView)
            .create()

        btnClose?.setOnClickListener { viewerDialog.dismissSafely() }

        btnSave?.setOnClickListener {
            if (bitmap == null) {
                Toast.makeText(context, R.string.om_apk_no_icon_export, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            try {
                val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!downloadDir.exists()) {
                    downloadDir.mkdirs()
                }
                val cleanPkg = packageName.replace("[^a-zA-Z0-9._-]".toRegex(), "_")
                val targetFile = File(downloadDir, "${cleanPkg}_icon.png")
                FileOutputStream(targetFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
                Toast.makeText(context, getString(R.string.om_apk_icon_saved_format, targetFile.absolutePath), Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(context, getString(R.string.om_apk_icon_save_error_format, e.message ?: ""), Toast.LENGTH_SHORT).show()
            }
        }

        viewerDialog.show()
    }

    private data class ApkFunctionOption(
        val title: String,
        val iconRes: Int,
        val iconTint: Int
    )

    companion object {
        internal fun isVersionDowngrade(apkVersionCode: Long, installedVersionCode: Long?): Boolean =
            installedVersionCode != null && apkVersionCode < installedVersionCode

        fun show(file: FileItem, fragment: Fragment) {
            OpenApkDialogFragment().putArgs(Args(file)).show(fragment)
        }
    }

    @Parcelize
    class Args(val file: FileItem) : ParcelableArgs

    interface Listener {
        fun installApk(file: FileItem)
        fun installApkWithRoot(file: FileItem)
        fun uninstallAndInstallApk(packageName: String, file: FileItem)
        fun viewApk(file: FileItem)
    }
}
