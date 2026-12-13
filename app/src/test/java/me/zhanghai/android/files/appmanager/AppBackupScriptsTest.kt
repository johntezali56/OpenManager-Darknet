/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.appmanager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppBackupScriptsTest {

    @Test
    fun backupArchivesEveryPartWithoutCaches() {
        val script = AppBackupScripts.backup("com.example.app", "/data/app/~~x==/com.example.app-1", "/sdcard/OpenManager/Backups/com.example.app/1")
        assertTrue(script.contains("cp '/data/app/~~x==/com.example.app-1'/*.apk"))
        for (part in listOf("data", "user_de", "external", "obb", "media")) {
            assertTrue(part, script.contains("\$OUT/$part.tar.gz"))
        }
        assertTrue(script.contains("--exclude=\"\$P/cache\""))
        assertTrue(script.contains("--exclude=\"\$P/code_cache\""))
        assertTrue(script.trimEnd().endsWith("echo OM_BACKUP_OK"))
    }

    @Test
    fun withoutRootOnlyTheApksAndSharedFoldersThroughStorageEmulated() {
        // Shizuku runs as the shell user: no app-private folders, no /data/media.
        val script = AppBackupScripts.backup(
            "com.example.app", "/data/app/x", "/sdcard/b", privateData = false
        )
        assertTrue(script.contains("cp '/data/app/x'/*.apk"))
        assertFalse(script.contains("\$OUT/data.tar.gz"))
        assertFalse(script.contains("user_de"))
        assertFalse(script.contains("/data/media"))
        for (part in listOf("external", "obb", "media")) {
            assertTrue(part, script.contains("\$OUT/$part.tar.gz"))
        }
        assertTrue(script.contains("'/storage/emulated/0/Android/data'/\"\$P\""))
        assertTrue(script.trimEnd().endsWith("echo OM_BACKUP_OK"))
        // Same names as a root backup, so a root restore takes these too.
        assertTrue(
            AppBackupScripts.sharedParts().map { it.name } ==
                AppBackupScripts.parts().filter { !it.private }.map { it.name }
        )
    }

    @Test
    fun restoreReinstallsFixesOwnersAndLabels() {
        val script = AppBackupScripts.restore("com.example.app", "/sdcard/b")
        assertTrue(script.contains("pm install-create"))
        assertTrue(script.contains("pm install-commit"))
        // The new user id is read after the install; each restored entry is given to it, links
        // themselves (-h), the reinstalled app's lib link and cache folders left alone.
        assertTrue(script.contains("uid=\$(stat -c %u /data/user/0/\"\$P\""))
        assertTrue(script.contains("chown \$uid:\$uid '/data/user/0'/\"\$P\""))
        assertTrue(script.contains(
            "find '/data/user/0'/\"\$P\" -mindepth 1 -maxdepth 1 ! -name cache ! -name code_cache ! -name lib -exec chown -hR \$uid:\$uid {} +"
        ))
        assertTrue(script.contains("chown \$uid:\$uid '/data/user_de/0'/\"\$P\""))
        assertTrue(script.contains("restorecon -RF '/data/user/0'/\"\$P\""))
        assertTrue(script.contains("restorecon -RF '/data/user_de/0'/\"\$P\""))
        // Shared storage keeps its media group.
        assertTrue(script.contains("chown -hR \$uid:\$(stat -c %g '/data/media/0/Android/data')"))
        assertTrue(script.trimEnd().endsWith("echo OM_RESTORE_OK"))
    }

    @Test
    fun theAppIsStoppedBeforeBackupAndRestore() {
        val backup = AppBackupScripts.backup("com.example.app", "/data/app/x", "/sdcard/b").lines()
        val stop = backup.indexOfFirst { it.startsWith("am force-stop") }
        assertTrue(stop in 0 until backup.indexOfFirst { it.contains("tar -czf") })
        assertTrue(stop < backup.indexOfFirst { it.startsWith("cp ") })
        val restore = AppBackupScripts.restore("com.example.app", "/sdcard/b").lines()
        val firstStop = restore.indexOfFirst { it.contains("am force-stop") }
        assertTrue(firstStop in 0 until restore.indexOfFirst { it.contains("pm install-create") })
        assertTrue(restore.indexOfLast { it.startsWith("am force-stop") } < restore.indexOfFirst { it.contains("tar -xzf") })
    }

    @Test
    fun theLibLinkAndCachesNeverTravel() {
        // lib points into /data/app/~~<random>/: after a reinstall that folder has another name,
        // and the old link would leave the app without its native libraries.
        val backup = AppBackupScripts.backup("com.example.app", "/data/app/x", "/sdcard/b")
        for (entry in listOf("cache", "code_cache", "lib")) {
            assertTrue(entry, backup.contains("--exclude=\"\$P/$entry\""))
        }
        // Shared folders are archived whole.
        assertFalse(backup.lines().first { it.contains("external.tar.gz") }.contains("--exclude"))
        // Older backups that still carry them are extracted without them.
        val restore = AppBackupScripts.restore("com.example.app", "/sdcard/b")
        assertTrue(restore.contains("tar -xzf \"\$IN/data.tar.gz\" --exclude=\"\$P/cache\" --exclude=\"\$P/code_cache\" --exclude=\"\$P/lib\""))
        assertTrue(restore.contains("find '/data/user/0'/\"\$P\" -mindepth 1 -maxdepth 1 ! -name cache ! -name code_cache ! -name lib -exec rm -rf {} +"))
    }

    @Test
    fun theUserIdAndAndroidIdAreNotedAndCompared() {
        val backup = AppBackupScripts.backup("com.example.app", "/data/app/x", "/sdcard/b")
        assertTrue(backup.contains("> \"\$OUT/uid\""))
        assertTrue(backup.contains("> \"\$OUT/ssaid\""))
        // Only the line of that uid and package is read, through abx2xml on Android 12+.
        assertTrue(backup.contains("abx2xml"))
        assertFalse(backup.contains("userkey"))
        // Without root nothing private is read.
        val shared = AppBackupScripts.backup("com.example.app", "/data/app/x", "/sdcard/b", privateData = false)
        assertFalse(shared.contains("settings_ssaid"))
        val restore = AppBackupScripts.restore("com.example.app", "/sdcard/b")
        assertTrue(restore.contains("echo \"OM_UID"))
        assertTrue(restore.contains("OM_SSAID_CHANGED"))

        val notes = AppBackupScripts.parseRestoreNotes("x\nOM_UID 10150 10162\nOM_SSAID_CHANGED 0123456789abcdef\nOM_RESTORE_OK\n")
        assertTrue(notes.uidChanged)
        assertTrue(notes.oldUid == 10150 && notes.newUid == 10162)
        assertTrue(notes.ssaidChangedFrom == "0123456789abcdef")
        val same = AppBackupScripts.parseRestoreNotes("OM_UID 10150 10150\r\nOM_RESTORE_OK")
        assertFalse(same.uidChanged)
        assertTrue(same.ssaidChangedFrom == null)
        // Nothing noted (an older backup): no warning.
        val none = AppBackupScripts.parseRestoreNotes("OM_RESTORE_OK")
        assertFalse(none.uidChanged)
        // A malformed ID is not shown.
        assertTrue(AppBackupScripts.parseRestoreNotes("OM_SSAID_CHANGED nothex").ssaidChangedFrom == null)
    }

    @Test
    fun quotesCannotBreakOut() {
        val script = AppBackupScripts.backup("a'b", "/x", "/y")
        assertTrue(script.contains("P='a'\\''b'"))
        assertFalse(script.contains("P='a'b'"))
    }
}
