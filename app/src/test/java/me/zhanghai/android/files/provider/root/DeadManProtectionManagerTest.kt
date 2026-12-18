/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadManProtectionManagerTest {

    @Test
    fun testCriticalBootFilenamesDetected() {
        val criticalNames = listOf(
            "boot.img",
            "BOOT.IMG",
            "boot_a.img",
            "boot_b.img",
            "boot-magisk.img",
            "init_boot.img",
            "init_boot_a.img",
            "init_boot_b.img",
            "vendor_boot.img",
            "vendor_boot_a.img",
            "vbmeta.img",
            "vbmeta_system.img",
            "vbmeta_vendor.img",
            "recovery.img",
            "recovery_a.img",
            "dtbo.img",
            "dtbo_a.img",
            "abl.img",
            "xbl.img",
            "tz.img",
            "hyp.img",
            "rpm.img"
        )

        for (name in criticalNames) {
            assertTrue(
                "Expected '$name' to be recognized as critical boot file",
                DeadManProtectionManager.isCriticalBootFile(name)
            )
        }
    }

    @Test
    fun testSafeFilenamesNotDetected() {
        val safeNames = listOf(
            "document.txt",
            "app.apk",
            "bootstrap.css",
            "bootloader_guide.pdf",
            "recovery_notes.txt",
            "backup.tar.gz",
            "my_script.sh",
            "music.mp3",
            "photo.jpg",
            "boot.txt",
            "recovery.zip",
            "kernel_config.prop"
        )

        for (name in safeNames) {
            assertFalse(
                "Expected '$name' to NOT be flagged as critical boot file",
                DeadManProtectionManager.isCriticalBootFile(name)
            )
        }
    }

    @Test
    fun testCriticalStartupFilesDetected() {
        val startupFiles = listOf(
            "/init",
            "/system/bin/init",
            "/default.prop",
            "/vendor/etc/fstab.qcom",
            "/system/etc/fstab.emmc"
        )

        for (path in startupFiles) {
            assertTrue(
                "Expected startup file '$path' to be detected as critical",
                DeadManProtectionManager.isCriticalBootFile("dummy.bin", path)
            )
        }
    }

    @Test
    fun testCriticalBlockDevicesDetected() {
        val devices = listOf(
            "/dev/block/by-name/boot",
            "/dev/block/by-name/boot_a",
            "/dev/block/by-name/boot_b",
            "/dev/block/bootdevice/by-name/init_boot",
            "/dev/block/by-name/vendor_boot",
            "/dev/block/by-name/vbmeta",
            "/dev/block/by-name/recovery",
            "/dev/block/by-name/dtbo",
            "/dev/block/by-name/abl",
            "/dev/block/by-name/xbl",
            "/dev/block/by-name/tz"
        )

        for (dev in devices) {
            assertTrue(
                "Expected device '$dev' to be detected as critical partition",
                DeadManProtectionManager.isCriticalBootDevice(dev)
            )
            assertTrue(
                "Expected path '$dev' to be detected as critical file/path",
                DeadManProtectionManager.isCriticalBootFile("partition", dev)
            )
        }
    }

    @Test
    fun testSafeBlockDevicesNotDetected() {
        val safeDevices = listOf(
            "/dev/block/by-name/userdata",
            "/dev/block/by-name/cache",
            "/dev/block/loop0",
            "/dev/null",
            "/sdcard/Download"
        )

        for (dev in safeDevices) {
            assertFalse(
                "Expected device '$dev' to NOT be flagged as critical boot partition",
                DeadManProtectionManager.isCriticalBootDevice(dev)
            )
        }
    }

    @Test
    fun testDangerousFlashCommandsInScriptsDetected() {
        val dangerousScripts = listOf(
            "dd if=/sdcard/boot.img of=/dev/block/by-name/boot",
            "dd if=/sdcard/patched.img of=/dev/block/bootdevice/by-name/init_boot_a",
            "dd if=/dev/zero of=/dev/block/by-name/recovery",
            "flash_image boot /sdcard/boot.img",
            "flash_image recovery /tmp/twrp.img",
            "blockdev --setrw /dev/block/mmcblk0",
            "mount -o remount,rw /system",
            "mount -o rw,remount /",
            "rm -rf /system",
            "rm -rf /vendor/app",
            "chmod 777 /system/bin/sh"
        )

        for (script in dangerousScripts) {
            assertTrue(
                "Expected dangerous command in script to be detected: '$script'",
                DeadManProtectionManager.containsDangerousSystemCommand(script)
            )
        }
    }

    @Test
    fun testSafeScriptCommandsNotDetected() {
        val safeScripts = listOf(
            "echo 'Hello world' > /sdcard/log.txt",
            "tar -czf /sdcard/backup.tar.gz /sdcard/Documents",
            "ls -la /storage/emulated/0",
            "cat /proc/cpuinfo",
            "mkdir -p /sdcard/MyFolder",
            "sh /data/local/tmp/test.sh",
            "python /sdcard/script.py"
        )

        for (script in safeScripts) {
            assertFalse(
                "Expected safe script to NOT trigger warning: '$script'",
                DeadManProtectionManager.containsDangerousSystemCommand(script)
            )
        }
    }

    @Test
    fun testAllowedUserZonePaths() {
        val allowedPaths = listOf(
            Pair("test.sh", "/data/local/tmp/test.sh"),
            Pair("my_tool", "/data/local/tmp/my_tool"),
            Pair("notes.txt", "/storage/emulated/0/notes.txt"),
            Pair("download.zip", "/sdcard/Download/download.zip"),
            Pair("app.db", "/data/data/com.example.app/databases/app.db")
        )

        for ((name, path) in allowedPaths) {
            assertFalse(
                "Expected user zone file '$path' to NOT be blocked under DFROOT protection",
                DeadManProtectionManager.isProtectedFromModification(name, path)
            )
        }
    }

    @Test
    fun testProtectedSystemPaths() {
        val protectedPaths = listOf(
            Pair("sh", "/system/bin/sh"),
            Pair("build.prop", "/system/build.prop"),
            Pair("fstab.qcom", "/vendor/etc/fstab.qcom"),
            Pair("init", "/init"),
            Pair("default.prop", "/default.prop"),
            Pair("libc.so", "/apex/com.android.runtime/lib64/bionic/libc.so"),
            Pair("boot.img", "/data/local/tmp/boot.img"),
            Pair("vbmeta.img", "/system/vbmeta.img")
        )

        for ((name, path) in protectedPaths) {
            assertTrue(
                "Expected system path '$path' to be protected from modification",
                DeadManProtectionManager.isProtectedFromModification(name, path)
            )
        }
    }

    @Test
    fun testCountdownWaitedBypassState() {
        DeadManProtectionManager.hasWaitedCountdown = false
        assertFalse(DeadManProtectionManager.hasWaitedCountdown)

        DeadManProtectionManager.hasWaitedCountdown = true
        assertTrue(DeadManProtectionManager.hasWaitedCountdown)

        // Reset
        DeadManProtectionManager.hasWaitedCountdown = false
        assertFalse(DeadManProtectionManager.hasWaitedCountdown)
    }

    @Test
    fun testDelegationToSuperuserDetector() {
        SuperuserDetector.cachedStatus = SuperuserDetector.SuperuserStatus(
            type = SuperuserDetector.SuperuserType.DFROOT,
            isRootGranted = false,
            isRootEnabledInSettings = true,
            isShizukuReady = false,
            hasDfRoot = true,
            suVersion = null,
            managerPackage = "com.dfroot",
            detectedBinaryPath = "/data/local/tmp/dfroot"
        )
        assertTrue(SuperuserDetector.detectDfRoot(null))
        SuperuserDetector.cachedStatus = null
    }

    @Test
    fun testCatastrophicDeletionsDetected() {
        val catastrophicCommands = listOf(
            Pair("rm -rf /", "/"),
            Pair("rm -rf /*", "/*"),
            Pair("rm -rf /system", "/system"),
            Pair("rm -rf /vendor", "/vendor"),
            Pair("rm -rf /apex", "/apex"),
            Pair("rm -rf /product", "/product"),
            Pair("rm -rf /system_ext", "/system_ext"),
            Pair("rm -rf /dev/block/by-name/system", "/dev/block/by-name/system"),
            Pair("mkfs.ext4 /dev/block/bootdevice/by-name/userdata", "/dev/block/bootdevice/by-name/userdata"),
            Pair("dd if=/dev/zero of=/dev/block/by-name/boot", "/dev/block/by-name/boot"),
            Pair("blockdev --setrw /dev/block/mmcblk0", "/dev/block/mmcblk0")
        )

        for ((cmd, target) in catastrophicCommands) {
            assertTrue(
                "Expected catastrophic deletion to be detected: cmd=$cmd, target=$target",
                DeadManProtectionManager.isCatastrophicSystemDeletion(cmd, target)
            )
        }
    }

    @Test
    fun testSafeDeletionsNotCatastrophic() {
        val safeCommands = listOf(
            Pair("rm /sdcard/Download/test.apk", "/sdcard/Download/test.apk"),
            Pair("rm -rf /data/local/tmp/my_temp_dir", "/data/local/tmp/my_temp_dir"),
            Pair("rm /storage/emulated/0/log.txt", "/storage/emulated/0/log.txt"),
            Pair("rmdir /data/local/tmp/empty_folder", "/data/local/tmp/empty_folder"),
            Pair("echo Hello > /sdcard/output.txt", "/sdcard/output.txt"),
            Pair("cat /system/build.prop", "/system/build.prop")
        )

        for ((cmd, target) in safeCommands) {
            assertFalse(
                "Expected safe deletion to NOT be flagged as catastrophic: cmd=$cmd, target=$target",
                DeadManProtectionManager.isCatastrophicSystemDeletion(cmd, target)
            )
        }
    }

    @Test
    fun testDeadManCountdownWaitedState() {
        DeadManProtectionManager.hasWaitedDeadManCountdown = false
        assertFalse(DeadManProtectionManager.hasWaitedDeadManCountdown)

        DeadManProtectionManager.hasWaitedDeadManCountdown = true
        assertTrue(DeadManProtectionManager.hasWaitedDeadManCountdown)

        // Reset
        DeadManProtectionManager.hasWaitedDeadManCountdown = false
        assertFalse(DeadManProtectionManager.hasWaitedDeadManCountdown)
    }

    @Test
    fun testChainedAndQuotedCommandsDetected() {
        val dangerousChained = listOf(
            "echo ok && rm -rf /system",
            "ls -la; rm -r -f /vendor/app",
            "cat /proc/cpuinfo || rm -rf \"/system\"",
            "echo 1 | ln -s /system /sdcard/sys_link",
            "chroot /sdcard/fake_root /bin/sh",
            "pivot_root /sdcard /sdcard/old",
            "mount -o remount,rw /system",
            "echo test && toybox rm -rf /apex",
            "echo test && busybox rm -rf /system_ext",
            "reboot",
            "sys_reboot"
        )

        for (cmd in dangerousChained) {
            assertTrue(
                "Expected chained/quoted command to be flagged as dangerous: '$cmd'",
                DeadManProtectionManager.containsDangerousSystemCommand(cmd) ||
                    DeadManProtectionManager.isCatastrophicSystemDeletion(cmd, "/system")
            )
        }
    }

    @Test
    fun testSymlinkAndTraversalProtectionFromModification() {
        val traversalPaths = listOf(
            Pair("sh", "/data/local/tmp/../../system/bin/sh"),
            Pair("build.prop", "/storage/emulated/0/../../system/build.prop"),
            Pair("boot", "/sdcard/../../dev/block/by-name/boot")
        )

        for ((name, path) in traversalPaths) {
            assertTrue(
                "Expected traversed system path '$path' to be protected",
                DeadManProtectionManager.isProtectedFromModification(name, path)
            )
        }
    }

    @Test
    fun aBootImageCopyInSharedStorageIsTheUsersFile() {
        // Telegram 928: deleting /storage/emulated/0/boot.img asked to disable DirtyFlag protection.
        for ((name, path) in listOf(
            "boot.img" to "/storage/emulated/0/boot.img",
            "vbmeta.img" to "/sdcard/vbmeta.img",
            "init_boot_a.img" to "/storage/emulated/0/Download/init_boot_a.img",
            "boot.img" to "/storage/1234-ABCD/backup/boot.img"
        )) {
            assertFalse("$path must not be protected", DeadManProtectionManager.isProtectedFromModification(name, path))
        }
        // The partitions themselves and images outside shared storage stay protected.
        assertTrue(DeadManProtectionManager.isProtectedFromModification("boot", "/dev/block/by-name/boot"))
        assertTrue(DeadManProtectionManager.isProtectedFromModification("boot.img", "/data/local/tmp/boot.img"))
    }
}
