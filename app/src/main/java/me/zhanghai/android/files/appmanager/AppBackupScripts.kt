/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.appmanager

/**
 * Root shell scripts that back up and restore an app, the way Android-DataBackup does: the APKs as
 * they are, and each data folder as a tar.gz (internal data without its caches, device-protected
 * data, Android/data, Android/obb, Android/media). Restoring puts the files back, gives them to the
 * app's (possibly new) user id and resets their SELinux labels, or the app could not read them.
 *
 * The scripts are plain text built here so they can be read, tested on a real Android shell (E2E)
 * and run with `su`.
 */
object AppBackupScripts {

    /** One data folder: its name in the backup, its parent and whether it is app-private. */
    class Part(val name: String, val parent: String, val private: Boolean)

    fun parts(user: Int = 0): List<Part> = listOf(
        Part("data", "/data/user/$user", private = true),
        Part("user_de", "/data/user_de/$user", private = true),
        Part("external", "/data/media/$user/Android/data", private = false),
        Part("obb", "/data/media/$user/Android/obb", private = false),
        Part("media", "/data/media/$user/Android/media", private = false)
    )

    /**
     * Without root (Shizuku, the shell user): only the shared folders, read through
     * /storage/emulated, since /data/media and the app-private folders are closed to the shell.
     * The names match [parts], so [restore] (root) handles these backups too.
     */
    fun sharedParts(user: Int = 0): List<Part> = listOf(
        Part("external", "/storage/emulated/$user/Android/data", private = false),
        Part("obb", "/storage/emulated/$user/Android/obb", private = false),
        Part("media", "/storage/emulated/$user/Android/media", private = false)
    )

    private fun q(value: String) = "'" + value.replace("'", "'\\''") + "'"

    /** Entries of an app's private folder the backup never carries: rebuilt by the system. */
    val SKIPPED_PRIVATE_ENTRIES = listOf("cache", "code_cache", "lib")

    /**
     * Shell function `ssaid_of UID`: the app's ANDROID_ID from settings_ssaid.xml (ABX since
     * Android 12, read through abx2xml; plain XML before), or nothing. Only the line of that uid
     * and package is looked at: the userkey is never read out.
     */
    private fun ssaidFunction(user: Int): String =
        "ssaid_of() { f=/data/system/users/$user/settings_ssaid.xml; " +
            "{ abx2xml \"\$f\" - 2>/dev/null || cat \"\$f\" 2>/dev/null; } | tr '>' '\\n' " +
            "| grep -F \" name=\\\"\$1\\\"\" | grep -F \"package=\\\"\$P\\\"\" " +
            "| sed -n 's/.* value=\"\\([0-9a-f]*\\)\".*/\\1/p' | head -n 1; }"

    /**
     * Copies the APKs of [packageName] (from [apkDir]) and archives each data folder into
     * [backupDir]. Prints `OM_BACKUP_OK` at the end; a part that does not exist is skipped.
     *
     * The app is stopped first (a consistent copy: no half-written SQLite WAL). tar keeps modes,
     * times and symlinks; caches and the `lib` link (it points into the old /data/app folder,
     * which a reinstall renames) stay out. With root the app's user id and ANDROID_ID are noted,
     * so a restore can tell when either changed.
     */
    fun backup(
        packageName: String,
        apkDir: String,
        backupDir: String,
        user: Int = 0,
        privateData: Boolean = true
    ): String = buildString {
        appendLine("set -u")
        appendLine("P=${q(packageName)}")
        appendLine("OUT=${q(backupDir)}")
        appendLine("mkdir -p \"\$OUT/apk\" || exit 10")
        // The app stops writing before anything is copied: a consistent backup.
        appendLine("am force-stop \"\$P\"")
        appendLine("cp ${q(apkDir)}/*.apk \"\$OUT/apk/\" || exit 11")
        for (part in if (privateData) parts(user) else sharedParts(user)) {
            appendLine("if [ -d ${q(part.parent)}/\"\$P\" ]; then")
            val exclude = if (part.private) {
                SKIPPED_PRIVATE_ENTRIES.joinToString("") { " --exclude=\"\$P/$it\"" }
            } else {
                ""
            }
            appendLine("  tar -czf \"\$OUT/${part.name}.tar.gz\"$exclude -C ${q(part.parent)} \"\$P\" || exit 12")
            appendLine("fi")
        }
        if (privateData) {
            appendLine(ssaidFunction(user))
            appendLine("olduid=\$(stat -c %u /data/user/$user/\"\$P\" 2>/dev/null)")
            appendLine("if [ -n \"\$olduid\" ]; then")
            appendLine("  echo \"\$olduid\" > \"\$OUT/uid\"")
            appendLine("  s=\$(ssaid_of \"\$olduid\"); [ -n \"\$s\" ] && echo \"\$s\" > \"\$OUT/ssaid\"")
            appendLine("fi")
        }
        appendLine("echo OM_BACKUP_OK")
    }

    /**
     * Installs the APKs in [backupDir] if the app is missing (or [reinstall]), then extracts each
     * archived part, gives the files to the app's user id and restores their SELinux labels.
     * Prints `OM_RESTORE_OK` at the end, after these notes for the app:
     * - `OM_UID <old> <new>` when the backup knew the old user id;
     * - `OM_SSAID_CHANGED <old>` when the system already has an ANDROID_ID for the app and it is
     *   not the one of the backup (another device, a reset, another signature).
     *
     * The reinstalled app's own `lib` link and its cache folders (with their cache group) are
     * kept; everything else of the private folders is replaced, not merged.
     */
    fun restore(packageName: String, backupDir: String, user: Int = 0, reinstall: Boolean = false): String = buildString {
        appendLine("set -u")
        appendLine("P=${q(packageName)}")
        appendLine("IN=${q(backupDir)}")
        appendLine("installed=\$(pm path \"\$P\" 2>/dev/null)")
        appendLine("[ -n \"\$installed\" ] && am force-stop \"\$P\"")
        val install = if (reinstall) "true" else "[ -z \"\$installed\" ]"
        appendLine("if $install; then")
        // Base + splits in one session, so split APKs install as one app.
        appendLine("  total=0; for f in \"\$IN\"/apk/*.apk; do total=\$((total + \$(stat -c %s \"\$f\"))); done")
        appendLine("  sid=\$(pm install-create -r -S \$total | grep -o '[0-9]\\+' | head -n 1)")
        appendLine("  [ -n \"\$sid\" ] || exit 20")
        appendLine("  i=0; for f in \"\$IN\"/apk/*.apk; do")
        appendLine("    pm install-write -S \$(stat -c %s \"\$f\") \$sid \$i \"\$f\" >/dev/null || exit 21")
        appendLine("    i=\$((i + 1))")
        appendLine("  done")
        appendLine("  pm install-commit \$sid | grep -q Success || exit 22")
        appendLine("fi")
        appendLine("am force-stop \"\$P\"")
        // The user id the system gave the app now (a reinstall gives a new one).
        appendLine("uid=\$(stat -c %u /data/user/$user/\"\$P\" 2>/dev/null)")
        appendLine("[ -n \"\$uid\" ] || exit 23")
        val keep = SKIPPED_PRIVATE_ENTRIES.joinToString(" ") { "! -name $it" }
        val skip = SKIPPED_PRIVATE_ENTRIES.joinToString("") { " --exclude=\"\$P/$it\"" }
        for (part in parts(user)) {
            val dir = "${q(part.parent)}/\"\$P\""
            appendLine("if [ -f \"\$IN/${part.name}.tar.gz\" ]; then")
            appendLine("  mkdir -p ${q(part.parent)}")
            if (part.private) {
                // Replace, not merge: old files of the installed app would mix with the backup.
                appendLine("  find $dir -mindepth 1 -maxdepth 1 $keep -exec rm -rf {} + 2>/dev/null")
                // Older backups carried lib and the caches: never over the new install's.
                appendLine("  tar -xzf \"\$IN/${part.name}.tar.gz\"$skip -C ${q(part.parent)} || exit 24")
                // Owner of every restored entry (links themselves, not their targets); the cache
                // folders keep the cache group the system gave them.
                appendLine("  chown \$uid:\$uid $dir")
                appendLine("  find $dir -mindepth 1 -maxdepth 1 $keep -exec chown -hR \$uid:\$uid {} +")
            } else {
                appendLine("  tar -xzf \"\$IN/${part.name}.tar.gz\" -C ${q(part.parent)} || exit 24")
                // Shared storage keeps the media group so the app and the system can both use it.
                appendLine("  chown -hR \$uid:\$(stat -c %g ${q(part.parent)}) $dir")
            }
            appendLine("  restorecon -RF $dir 2>/dev/null")
            appendLine("fi")
        }
        appendLine("[ -f \"\$IN/uid\" ] && echo \"OM_UID \$(cat \"\$IN/uid\") \$uid\"")
        appendLine(ssaidFunction(user))
        appendLine("if [ -f \"\$IN/ssaid\" ]; then")
        appendLine("  old=\$(cat \"\$IN/ssaid\"); now=\$(ssaid_of \"\$uid\")")
        appendLine("  [ -n \"\$now\" ] && [ \"\$now\" != \"\$old\" ] && echo \"OM_SSAID_CHANGED \$old\"")
        appendLine("fi")
        appendLine("echo OM_RESTORE_OK")
    }

    /** What a restore said about the app, besides success. */
    class RestoreNotes(val oldUid: Int?, val newUid: Int?, val ssaidChangedFrom: String?) {
        val uidChanged: Boolean get() = oldUid != null && newUid != null && oldUid != newUid
    }

    fun parseRestoreNotes(output: String): RestoreNotes {
        var oldUid: Int? = null
        var newUid: Int? = null
        var ssaid: String? = null
        for (line in output.lineSequence()) {
            val fields = line.trim().split(Regex("\\s+"))
            when (fields.firstOrNull()) {
                "OM_UID" -> if (fields.size >= 3) {
                    oldUid = fields[1].toIntOrNull()
                    newUid = fields[2].toIntOrNull()
                }
                "OM_SSAID_CHANGED" -> ssaid = fields.getOrNull(1)?.takeIf { it.matches(Regex("[0-9a-f]{16}")) }
            }
        }
        return RestoreNotes(oldUid, newUid, ssaid)
    }
}
