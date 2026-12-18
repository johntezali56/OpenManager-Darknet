/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.root

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.CountDownTimer
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.util.regex.Pattern
import java8.nio.file.Path
import me.zhanghai.android.files.R
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.settings.SettingsActivity
import me.zhanghai.android.files.util.valueCompat

/**
 * Dead Man's Switch Protection Manager (Hombre Muerto).
 * Safeguards users under root and temporary DFRoot / DirtyFlag environments against
 * accidental bricks, bootloops, and malicious destructive operations.
 */
object DeadManProtectionManager {

    const val EXTRA_HIGHLIGHT_PREF = "me.zhanghai.android.files.extra.HIGHLIGHT_PREF"
    const val EXTRA_FROM_DIRTYFLAG_DIALOG = "me.zhanghai.android.files.extra.FROM_DIRTYFLAG_DIALOG"
    const val EXTRA_FROM_DEAD_MAN_DIALOG = "me.zhanghai.android.files.extra.FROM_DEAD_MAN_DIALOG"

    private const val PREFS_NAME = "dead_man_prefs"
    private const val KEY_EXPLICITLY_DISABLED = "dfroot_explicitly_disabled"
    private const val KEY_DEAD_MAN_EXPLICITLY_DISABLED = "dead_man_root_explicitly_disabled"

    /**
     * Set to true when the user completed the 5-second countdown wait in
     * the DirtyFlag Protection dialog. Consumed in Settings to bypass the warning dialog.
     */
    @Volatile
    var hasWaitedCountdown: Boolean = false

    /**
     * Set to true when the user completed the 5-second countdown wait in
     * the Dead Man Protection dialog. Consumed in Settings to bypass the warning dialog.
     */
    @Volatile
    var hasWaitedDeadManCountdown: Boolean = false

    private val CATASTROPHIC_SYSTEM_PATHS = listOf(
        "/system",
        "/vendor",
        "/product",
        "/system_ext",
        "/odm",
        "/apex",
        "/boot",
        "/recovery",
        "/init",
        "/data/adb",
        "/data/system",
        "/dev/block"
    )

    private val CATASTROPHIC_CMD_PATTERNS = listOf(
        Pattern.compile("\\b(rm|toybox\\s+rm|busybox\\s+rm)(\\s+-[a-zA-Z0-9_-]+)*\\s+[\"']?/(/\\*|\\*|\\s*|$|[\"'])", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\b(rm|toybox\\s+rm|busybox\\s+rm)(\\s+-[a-zA-Z0-9_-]+)*\\s+[\"']?/(system|vendor|product|system_ext|odm|apex|data/adb|data/system|boot|dev|init)(/.*|/|/\\*|[\"'])?", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\b(mkfs|mke2fs|newfs_msdos|wipefs|make_ext4fs|blkdiscard|fdisk|sfdisk)\\b", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\bdd\\s+.*\\bof=[\"']?/dev/block/", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\bfind\\s+[\"']?/(system|vendor|product|system_ext|odm|boot|dev)?[\"']?\\s+.*-delete", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\bln\\s+(-[a-zA-Z0-9_-]+\\s+)*.*[\"']?/(system|vendor|product|dev/block|init)\\b", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\b(chroot|pivot_root)\\s+", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\b(reboot|sys_reboot|poweroff|halt)\\b", Pattern.CASE_INSENSITIVE)
    )

    private val CRITICAL_BOOT_IMG_PATTERN = Pattern.compile(
        "^(boot|init_boot|vendor_boot|vbmeta|dtbo|recovery|abl|xbl|tz|hyp|rpm)([-_].*)?\\.img$",
        Pattern.CASE_INSENSITIVE
    )

    private val CRITICAL_PARTITION_NAMES = listOf(
        "boot", "boot_a", "boot_b",
        "init_boot", "init_boot_a", "init_boot_b",
        "vendor_boot", "vendor_boot_a", "vendor_boot_b",
        "vbmeta", "vbmeta_a", "vbmeta_b",
        "vbmeta_system", "vbmeta_system_a", "vbmeta_system_b",
        "vbmeta_vendor", "vbmeta_vendor_a", "vbmeta_vendor_b",
        "dtbo", "dtbo_a", "dtbo_b",
        "recovery", "recovery_a", "recovery_b",
        "abl", "abl_a", "abl_b",
        "xbl", "xbl_a", "xbl_b",
        "tz", "tz_a", "tz_b",
        "hyp", "hyp_a", "hyp_b",
        "rpm", "rpm_a", "rpm_b",
        "persist", "misc"
    )

    private val CRITICAL_SYSTEM_STARTUP_FILES = listOf(
        "/init",
        "/system/bin/init",
        "/default.prop"
    )

    fun recordExplicitlyDisabled(context: Context, disabled: Boolean) {
        try {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            sp.edit().putBoolean(KEY_EXPLICITLY_DISABLED, disabled).apply()
        } catch (_: Throwable) {}
    }

    fun isExplicitlyDisabled(context: Context): Boolean {
        return try {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            sp.getBoolean(KEY_EXPLICITLY_DISABLED, false)
        } catch (_: Throwable) {
            false
        }
    }

    fun recordDeadManExplicitlyDisabled(context: Context, disabled: Boolean) {
        try {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            sp.edit().putBoolean(KEY_DEAD_MAN_EXPLICITLY_DISABLED, disabled).apply()
        } catch (_: Throwable) {}
    }

    fun isDeadManExplicitlyDisabled(context: Context): Boolean {
        return try {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            sp.getBoolean(KEY_DEAD_MAN_EXPLICITLY_DISABLED, false)
        } catch (_: Throwable) {
            false
        }
    }

    fun isDeadManProtectionActive(context: Context? = null): Boolean {
        if (context != null && isDeadManExplicitlyDisabled(context)) {
            return false
        }
        return try {
            Settings.DEAD_MAN_ROOT_PROTECTION.valueCompat
        } catch (_: Throwable) {
            true
        }
    }

    fun isCatastrophicSystemDeletion(command: String, target: String): Boolean {
        val normTarget = target.trim().replace('\\', '/')
        val normCmd = command.trim()

        val resolvedTarget = if (normTarget.isNotEmpty()) {
            try {
                File(normTarget).canonicalPath.replace('\\', '/')
            } catch (_: Throwable) {
                normTarget
            }
        } else {
            ""
        }

        fun isSystemOrBlockPath(p: String): Boolean {
            if (p.isEmpty()) return false
            val clean = if (p.length >= 2 && p[1] == ':') p.substring(2) else p
            if (clean == "/" || clean == "/*" || clean == "*" || clean == "/system" || clean == "/vendor") return true
            // Segment-based: "/sdcard/backup/system/x" is user data, not the system partition.
            val normalized = CommandGuard.normalize("/", clean)
            for (sysPath in CATASTROPHIC_SYSTEM_PATHS) {
                if (normalized == sysPath || normalized.startsWith("$sysPath/")) return true
            }
            return CommandGuard.classify(normalized).let {
                it == CommandGuard.Zone.ROOT || it == CommandGuard.Zone.BOOT_CRITICAL ||
                    it == CommandGuard.Zone.SYSTEM
            }
        }

        // 1. Allow safe user/temp zones ONLY if neither original nor resolved path points to system/block devices
        val isTargetInUserZone = normTarget.startsWith("/data/local/tmp", ignoreCase = true) ||
            normTarget.startsWith("/storage/emulated/", ignoreCase = true) ||
            normTarget.startsWith("/sdcard", ignoreCase = true) ||
            normTarget.startsWith("/data/data/", ignoreCase = true) ||
            normTarget.startsWith("/data/user/", ignoreCase = true)

        if (isTargetInUserZone && !isSystemOrBlockPath(normTarget) && (resolvedTarget.isEmpty() || !isSystemOrBlockPath(resolvedTarget))) {
            return false
        }

        val subCommands = if (normCmd.isNotEmpty()) {
            normCmd.split(Regex("[;&|\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            emptyList()
        }

        // If a command is explicitly given and is non-destructive (e.g. read-only commands like cat, ls, grep)
        if (normCmd.isNotEmpty()) {
            val isDestructiveCmd = normCmd.contains(">") ||
                CATASTROPHIC_CMD_PATTERNS.any { it.matcher(normCmd).find() } ||
                subCommands.any { sub -> CATASTROPHIC_CMD_PATTERNS.any { it.matcher(sub).find() } } ||
                Pattern.compile("\\b(rm|rmdir|unlink|mkfs|mke2fs|wipefs|dd|blockdev|shred|truncate)\\b", Pattern.CASE_INSENSITIVE).matcher(normCmd).find()
            if (!isDestructiveCmd) {
                return false
            }
        }

        // 2. Target checks (root partition, system directories, block devices, symlinks pointing to system)
        if (isSystemOrBlockPath(normTarget) || (resolvedTarget.isNotEmpty() && isSystemOrBlockPath(resolvedTarget))) {
            return true
        }

        // 3. Command checks (destructive patterns like rm -rf /, rm -rf /system, dd of=/dev/block, chained commands)
        if (normCmd.isNotEmpty()) {
            for (pattern in CATASTROPHIC_CMD_PATTERNS) {
                if (pattern.matcher(normCmd).find()) {
                    return true
                }
                for (sub in subCommands) {
                    if (pattern.matcher(sub).find()) {
                        return true
                    }
                }
            }
        }

        return false
    }

    /**
     * Determines whether DFROOT PROTECTION should be automatically active:
     * - If dfroot or dirtyflag is detected via SuperuserDetector
     * - OR if the bootloader is locked AND (kernelsu OR dfroot is detected via SuperuserDetector).
     */
    fun shouldAutoActivate(context: Context): Boolean {
        val hasDfroot = SuperuserDetector.detectDfRoot(context.packageManager)
        val bootloaderLocked = isBootloaderLocked()
        val hasKsu = SuperuserDetector.isKernelSuDetected(context.packageManager)
        return hasDfroot || (bootloaderLocked && (hasKsu || hasDfroot))
    }

    /**
     * Reusable delegates backed by the authoritative SuperuserDetector.
     */
    fun detectDfrootOrDirtyFlag(context: Context): Boolean =
        SuperuserDetector.detectDfRoot(context.packageManager)

    fun detectKernelSu(context: Context): Boolean =
        SuperuserDetector.isKernelSuDetected(context.packageManager)

    fun isBootloaderLocked(): Boolean {
        val flashLocked = getSystemProperty("ro.boot.flash.locked")
        if (flashLocked == "1") return true

        val vbState = getSystemProperty("ro.boot.verifiedbootstate").lowercase(Locale.ROOT)
        if (vbState == "green" || vbState == "yellow") return true
        if (vbState == "orange" || vbState == "red") return false

        val devState = getSystemProperty("ro.boot.vbmeta.device_state").lowercase(Locale.ROOT)
        if (devState == "locked") return true
        if (devState == "unlocked") return false

        return false
    }

    fun getSystemProperty(key: String): String = SuperuserDetector.getSystemProperty(key)

    fun isDfrootProtectionActive(context: Context? = null): Boolean {
        if (context != null) {
            if (isExplicitlyDisabled(context)) {
                return false
            }
            if (shouldAutoActivate(context)) {
                return true
            }
        }
        return try {
            Settings.DEAD_MAN_DFROOT_PROTECTION.valueCompat
        } catch (_: Throwable) {
            true
        }
    }

    fun isRootProtectionActive(): Boolean {
        return try {
            Settings.DEAD_MAN_ROOT_PROTECTION.valueCompat
        } catch (_: Throwable) {
            true
        }
    }

    /**
     * Checks if a given file name or path is a critical boot/kernel component
     * that would prevent the phone from booting after a restart under DFRoot.
     */
    fun isCriticalBootFile(name: String, fullPath: String = ""): Boolean {
        val cleanName = File(name).name.trim().lowercase(Locale.ROOT)

        // 1. Check filename against critical boot image pattern (e.g. boot.img, init_boot.img, vbmeta.img)
        if (CRITICAL_BOOT_IMG_PATTERN.matcher(cleanName).matches()) {
            return true
        }

        // 2. Check full path and resolved canonical path against critical system startup files
        val normalizedPath = fullPath.trim().replace('\\', '/')
        val resolvedPath = if (normalizedPath.isNotEmpty()) {
            try {
                File(normalizedPath).canonicalPath.replace('\\', '/')
            } catch (_: Throwable) {
                normalizedPath
            }
        } else {
            ""
        }

        fun checkSinglePath(p: String): Boolean {
            if (p.isEmpty()) return false
            val normalized = CommandGuard.normalize("/", p)
            // Exact files: "/sdcard/Download/init" is a user file, "/init" is not.
            if (normalized in CRITICAL_SYSTEM_STARTUP_FILES) return true
            val zone = CommandGuard.classify(normalized)
            val userZone = zone == CommandGuard.Zone.USER || zone == CommandGuard.Zone.USER_STORAGE_ROOT ||
                zone == CommandGuard.Zone.APP_PRIVATE
            if (!userZone && normalized.substringAfterLast('/').startsWith("fstab.")) return true
            if (isCriticalBootDevice(p)) {
                return true
            }
            return false
        }

        if (checkSinglePath(normalizedPath) || (resolvedPath.isNotEmpty() && checkSinglePath(resolvedPath))) {
            return true
        }

        return false
    }

    fun isCriticalBootFile(path: Path): Boolean {
        val name = path.fileName?.toString() ?: ""
        val fullPath = try {
            path.toFile().absolutePath
        } catch (_: Throwable) {
            path.toString()
        }
        return isCriticalBootFile(name, fullPath)
    }

    fun isCriticalBootDevice(path: String): Boolean {
        val normalized = path.replace('\\', '/').lowercase(Locale.ROOT)
        if (!normalized.contains("/dev/block/")) {
            return false
        }
        val partName = File(normalized).name
        return CRITICAL_PARTITION_NAMES.any { it.equals(partName, ignoreCase = true) }
    }

    /**
     * Verifies whether a given path is prohibited from being edited, replaced,
     * renamed, or having its permissions changed under DFROOT Protection.
     *
     * Permitted:
     * - Files created or executed in user-allowed zones like /data/local/tmp/ (e.g. test.sh),
     *   /sdcard/ (storage), or app private cache/data.
     *
     * Prohibited:
     * - System partitions (/system, /vendor, /product, /odm, /apex, /etc),
     * - Startup init files (/init, /default.prop, fstab),
     * - Block devices (/dev/block/),
     * - Any critical boot images (boot.img, vbmeta.img, etc.).
     */
    fun isProtectedFromModification(name: String, fullPath: String = ""): Boolean {
        val normPath = fullPath.trim().replace('\\', '/')
        val normName = File(name).name.trim().lowercase(Locale.ROOT)

        val resolvedPath = if (normPath.isNotEmpty()) {
            try {
                File(normPath).canonicalPath.replace('\\', '/')
            } catch (_: Throwable) {
                normPath
            }
        } else {
            ""
        }

        // 1. Critical boot images are protected (by original name or resolved name), except a copy
        // in shared storage: deleting or renaming /sdcard/boot.img cannot stop the phone from
        // booting, and MT Manager does not ask either (Telegram report, 3.6.8). Flashing it to a
        // partition is still blocked by the command checks.
        val sharedCopy = isSharedStorage(normPath) && (resolvedPath.isEmpty() || isSharedStorage(resolvedPath))
        if (!sharedCopy && (CRITICAL_BOOT_IMG_PATTERN.matcher(normName).matches() ||
            (resolvedPath.isNotEmpty() && CRITICAL_BOOT_IMG_PATTERN.matcher(File(resolvedPath).name.lowercase(Locale.ROOT)).matches()))
        ) {
            return true
        }

        fun isSysOrDevPath(p: String): Boolean {
            if (p.isEmpty()) return false
            val clean = if (p.length >= 2 && p[1] == ':') p.substring(2) else p
            // Segment-based zones: "/sdcard/Download/system/x" or "/systemfoo" are not the OS.
            val zone = CommandGuard.classifyArg("/", clean).zone
            if (zone == CommandGuard.Zone.SYSTEM || zone == CommandGuard.Zone.BOOT_CRITICAL ||
                zone == CommandGuard.Zone.ROOT
            ) {
                return true
            }
            // Exact files only: a user file named "init" or "fstab.txt" in Downloads is not protected.
            return CommandGuard.normalize("/", clean) in CRITICAL_SYSTEM_STARTUP_FILES
        }

        // If the resolved target points to a system partition or block device, it is protected!
        if (isSysOrDevPath(normPath) || (resolvedPath.isNotEmpty() && isSysOrDevPath(resolvedPath))) {
            return true
        }

        // 2. Allow user-created and temporary files (e.g. /data/local/tmp/test.sh, /sdcard/...)
        // ONLY if neither original nor canonical path targets critical boot or system files
        if (normPath.startsWith("/data/local/tmp", ignoreCase = true) ||
            normPath.startsWith("/storage/emulated/", ignoreCase = true) ||
            normPath.startsWith("/sdcard", ignoreCase = true) ||
            normPath.startsWith("/data/data/", ignoreCase = true) ||
            normPath.startsWith("/data/user/", ignoreCase = true)
        ) {
            if (sharedCopy) return false
            // Check if it's a critical boot file inside tmp
            return isCriticalBootFile(normName, normPath) ||
                (resolvedPath.isNotEmpty() && isCriticalBootFile(File(resolvedPath).name, resolvedPath))
        }

        // 3. System partitions and startup files
        if (isSysOrDevPath(normPath)) {
            return true
        }

        return false
    }

    /** Shared storage (internal storage, SD cards): the user's own files, never the OS. */
    private fun isSharedStorage(path: String): Boolean =
        path.startsWith("/storage/", ignoreCase = true) || path.equals("/sdcard", ignoreCase = true) ||
            path.startsWith("/sdcard/", ignoreCase = true) || path.startsWith("/mnt/sdcard/", ignoreCase = true) ||
            path.startsWith("/data/media/", ignoreCase = true)

    fun isProtectedFromModification(path: Path): Boolean {
        // Only the phone's own files can brick it: folders on a server (SFTP/VPS, SMB, FTP,
        // WebDAV) or inside an archive are someone else's /system or /data.
        if (path !is me.zhanghai.android.files.provider.linux.LinuxPath) return false
        val name = path.fileName?.toString() ?: ""
        val fullPath = try {
            path.toFile().absolutePath
        } catch (_: Throwable) {
            path.toString()
        }
        return isProtectedFromModification(name, fullPath)
    }

    /**
     * Checks whether a script or command contains destructive commands that flash
     * or overwrite boot/kernel partitions or modify system partitions.
     */
    fun containsDangerousSystemCommand(cmd: String?): Boolean {
        if (cmd.isNullOrBlank()) return false
        // Read as the shell reads it: only what would really write partitions or OS files counts
        // (not a path in an echo, nor "chmod x /storage/...; /system/bin/sh ..." read as one).
        return ShellScriptAuditor.audit(cmd).dangerousForDfroot
    }

    fun containsCriticalBootModification(content: String): Boolean {
        return containsDangerousSystemCommand(content)
    }

    fun findFirstCriticalBootFile(paths: Iterable<Path>): Path? {
        return paths.firstOrNull { isCriticalBootFile(it) }
    }

    /**
     * Intercepts a prohibited action with the DirtyFlag Protection Dialog:
     * - Icon: DFROOT icon (ic_root_dfroot)
     * - Title: "DirtyFlag Protection"
     * - Message: "Estás intentando algo peligroso para DirtyFlag / DFRoot. ¿Quieres deshabilitar esta protección?"
     * - Right Button: "Cancelar"
     * - Left Button: 5-second countdown ("5" -> "4" -> "3" -> "2" -> "1" -> "Proceder")
     * - On "Proceder": navigates to Settings and highlights DFROOT PROTECTION switch.
     */
    fun showDirtyFlagProtectionDialog(
        activity: Activity,
        onCancelled: (() -> Unit)? = null
    ) {
        var timer: CountDownTimer? = null

        val dialog = MaterialAlertDialogBuilder(activity)
            .setIcon(R.drawable.ic_root_dfroot)
            .setTitle(activity.getString(R.string.dirtyflag_protection_dialog_title))
            .setMessage(activity.getString(R.string.dirtyflag_protection_dialog_message))
            .setCancelable(false)
            .setPositiveButton(activity.getString(R.string.dirtyflag_protection_cancel)) { d, _ ->
                timer?.cancel()
                d.dismiss()
                onCancelled?.invoke()
            }
            .setNeutralButton("5", null)
            .create()

        dialog.setOnShowListener {
            val rightCancelBtn = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            val leftCountdownBtn = dialog.getButton(DialogInterface.BUTTON_NEUTRAL)

            rightCancelBtn?.setTextColor(Color.parseColor("#9E9E9E"))

            leftCountdownBtn?.isEnabled = false
            leftCountdownBtn?.setTextColor(Color.parseColor("#E53935"))

            timer = object : CountDownTimer(5000, 1000) {
                override fun onTick(millisUntilFinished: Long) {
                    val sec = (millisUntilFinished / 1000 + 1).coerceAtMost(5)
                    leftCountdownBtn?.text = "$sec"
                }

                override fun onFinish() {
                    leftCountdownBtn?.text = activity.getString(R.string.dirtyflag_protection_proceed)
                    leftCountdownBtn?.isEnabled = true
                    leftCountdownBtn?.setTextColor(Color.parseColor("#2196F3"))
                    leftCountdownBtn?.setOnClickListener {
                        hasWaitedCountdown = true
                        dialog.dismiss()
                        val intent = Intent(activity, SettingsActivity::class.java).apply {
                            putExtra(EXTRA_HIGHLIGHT_PREF, activity.getString(R.string.pref_key_dead_man_dfroot_protection))
                            putExtra(EXTRA_FROM_DIRTYFLAG_DIALOG, true)
                        }
                        activity.startActivity(intent)
                    }
                }
            }.start()
        }

        dialog.show()
    }

    fun showDeadManProtectionDialog(
        activity: Activity,
        target: String,
        command: String,
        onCancelled: (() -> Unit)? = null
    ) {
        var timer: CountDownTimer? = null

        val dialog = MaterialAlertDialogBuilder(activity)
            .setIcon(R.drawable.ic_dead_man_skull)
            .setTitle(activity.getString(R.string.dead_man_protection_dialog_title))
            .setMessage(activity.getString(R.string.dead_man_protection_dialog_message, target, command))
            .setCancelable(false)
            .setPositiveButton(activity.getString(R.string.dead_man_protection_cancel)) { d, _ ->
                timer?.cancel()
                d.dismiss()
                onCancelled?.invoke()
            }
            .setNeutralButton("5", null)
            .create()

        dialog.setOnShowListener {
            val rightCancelBtn = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            val leftCountdownBtn = dialog.getButton(DialogInterface.BUTTON_NEUTRAL)

            rightCancelBtn?.setTextColor(Color.parseColor("#9E9E9E"))

            leftCountdownBtn?.isEnabled = false
            leftCountdownBtn?.setTextColor(Color.parseColor("#E53935"))

            timer = object : CountDownTimer(5000, 1000) {
                override fun onTick(millisUntilFinished: Long) {
                    val sec = (millisUntilFinished / 1000 + 1).coerceAtMost(5)
                    leftCountdownBtn?.text = "$sec"
                }

                override fun onFinish() {
                    leftCountdownBtn?.text = activity.getString(R.string.dead_man_protection_go_to_settings)
                    leftCountdownBtn?.isEnabled = true
                    leftCountdownBtn?.setTextColor(Color.parseColor("#FF5252"))
                    leftCountdownBtn?.setOnClickListener {
                        hasWaitedDeadManCountdown = true
                        dialog.dismiss()
                        val intent = Intent(activity, SettingsActivity::class.java).apply {
                            putExtra(EXTRA_HIGHLIGHT_PREF, activity.getString(R.string.pref_key_dead_man_root_protection))
                            putExtra(EXTRA_FROM_DEAD_MAN_DIALOG, true)
                        }
                        activity.startActivity(intent)
                    }
                }
            }.start()
        }

        dialog.show()
    }

    /**
     * Legacy compatibility wrapper.
     */
    fun showDfrootProtectionDialog(
        activity: Activity,
        targetName: String,
        operationName: String,
        onProceedAnyway: () -> Unit
    ) {
        showDirtyFlagProtectionDialog(activity, onCancelled = null)
    }
}
