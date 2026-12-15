/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.appmanager.running

import me.zhanghai.android.files.appmanager.AppDetailsViewerHelper.ComponentItem
import me.zhanghai.android.files.appmanager.AppDetailsViewerHelper.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunningAppsLogicTest {

    private val sampleProcesses = listOf(
        RunningAppModel(
            pid = 1200,
            ppid = 1,
            uid = 1000,
            processName = "system_server",
            packageName = null,
            label = "system_server",
            isApp = false,
            isSystem = true,
            memoryBytes = 350_000_000L,
            state = "S"
        ),
        RunningAppModel(
            pid = 14500,
            ppid = 1200,
            uid = 10180,
            processName = "com.whatsapp",
            packageName = "com.whatsapp",
            label = "WhatsApp",
            isApp = true,
            isSystem = false,
            memoryBytes = 180_000_000L,
            state = "R"
        ),
        RunningAppModel(
            pid = 16200,
            ppid = 1200,
            uid = 10190,
            processName = "org.telegram.messenger",
            packageName = "org.telegram.messenger",
            label = "Telegram",
            isApp = true,
            isSystem = false,
            memoryBytes = 220_000_000L,
            state = "R"
        ),
        RunningAppModel(
            pid = 2500,
            ppid = 1,
            uid = 1000,
            processName = "com.android.settings",
            packageName = "com.android.settings",
            label = "Ajustes",
            isApp = true,
            isSystem = true,
            memoryBytes = 90_000_000L,
            state = "S"
        )
    )

    @Test
    fun testRamStatsCalculation() {
        val total = 6_000_000_000L
        val avail = 3_600_000_000L
        val used = (total - avail).coerceAtLeast(0L)
        val percent = if (total > 0L) ((used * 100L) / total).toInt() else 0

        val stats = RunningAppsLoader.RamStats(
            totalBytes = total,
            availBytes = avail,
            usedBytes = used,
            usedPercent = percent
        )

        assertEquals(2_400_000_000L, stats.usedBytes)
        assertEquals(40, stats.usedPercent)
    }

    @Test
    fun testFilterUserProcesses() {
        val userApps = sampleProcesses.filter { it.isApp && !it.isSystem }
        assertEquals(2, userApps.size)
        assertTrue(userApps.any { it.packageName == "com.whatsapp" })
        assertTrue(userApps.any { it.packageName == "org.telegram.messenger" })
    }

    @Test
    fun testFilterSystemProcesses() {
        val systemProcesses = sampleProcesses.filter { it.isSystem }
        assertEquals(2, systemProcesses.size)
        assertTrue(systemProcesses.any { it.processName == "system_server" })
        assertTrue(systemProcesses.any { it.packageName == "com.android.settings" })
    }

    @Test
    fun testSearchFilterByLabel() {
        val query = "what"
        val matched = sampleProcesses.filter {
            it.label.lowercase().contains(query) ||
                it.processName.lowercase().contains(query) ||
                (it.packageName?.lowercase()?.contains(query) == true)
        }
        assertEquals(1, matched.size)
        assertEquals("WhatsApp", matched.first().label)
    }

    @Test
    fun testSearchFilterByPid() {
        val query = "16200"
        val matched = sampleProcesses.filter {
            it.pid.toString().contains(query)
        }
        assertEquals(1, matched.size)
        assertEquals("Telegram", matched.first().label)
    }

    @Test
    fun testSortByMemoryDescending() {
        val sorted = sampleProcesses.sortedByDescending { it.memoryBytes }
        assertEquals("system_server", sorted[0].processName) // 350 MB
        assertEquals("Telegram", sorted[1].label)            // 220 MB
        assertEquals("WhatsApp", sorted[2].label)            // 180 MB
        assertEquals("Ajustes", sorted[3].label)             // 90 MB
    }

    @Test
    fun testSortByLabelAscending() {
        val sorted = sampleProcesses.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        assertEquals("Ajustes", sorted[0].label)
        assertEquals("system_server", sorted[1].label)
        assertEquals("Telegram", sorted[2].label)
        assertEquals("WhatsApp", sorted[3].label)
    }

    @Test
    fun testSortByPidAscending() {
        val sorted = sampleProcesses.sortedBy { it.pid }
        assertEquals(1200, sorted[0].pid)
        assertEquals(2500, sorted[1].pid)
        assertEquals(14500, sorted[2].pid)
        assertEquals(16200, sorted[3].pid)
    }

    @Test
    fun testComponentItemClassification() {
        val items = listOf(
            ComponentItem("com.example.MainActivity", "Exported: true", ComponentType.ACTIVITY, isExported = true),
            ComponentItem("com.example.MyService", "Exported: false", ComponentType.SERVICE, isExported = false),
            ComponentItem("android.permission.CAMERA", "Concedido", ComponentType.PERMISSION, isGranted = true)
        )

        val activities = items.filter { it.type == ComponentType.ACTIVITY }
        val services = items.filter { it.type == ComponentType.SERVICE }
        val permissions = items.filter { it.type == ComponentType.PERMISSION }

        assertEquals(1, activities.size)
        assertTrue(activities.first().isExported)
        assertEquals(1, services.size)
        assertFalse(services.first().isExported)
        assertEquals(1, permissions.size)
        assertTrue(permissions.first().isGranted)
    }

    @Test
    fun testParseDumpsysOutput() {
        val dumpsysLines = listOf(
            "ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity processes)",
            "  *APP* UID 10180 ProcessRecord{a1b2c3d 14500:com.whatsapp/u0a180}",
            "  *PERS* UID 1000 ProcessRecord{e4f5a6b 1200:system_server/1000}",
            "  *TOP* UID 10190 ProcessRecord{c8d9e0f 16200:org.telegram.messenger/u0a190}"
        )
        val processMap = mutableMapOf<Int, RunningAppModel>()
        RunningAppsLoader.parseDumpsysOutput(
            lines = dumpsysLines,
            installedMap = emptyMap(),
            processMap = processMap,
            pm = null
        )

        assertEquals(3, processMap.size)
        assertTrue(processMap.containsKey(14500))
        assertEquals("com.whatsapp", processMap[14500]?.processName)
        assertEquals(10180, processMap[14500]?.uid)

        assertTrue(processMap.containsKey(1200))
        assertEquals("system_server", processMap[1200]?.processName)
        assertEquals(1000, processMap[1200]?.uid)
        assertTrue(processMap[1200]?.isSystem == true)

        assertTrue(processMap.containsKey(16200))
        assertEquals("org.telegram.messenger", processMap[16200]?.processName)
    }

    @Test
    fun testParsePsOutputWithCustomHeader() {
        val psLines = listOf(
            "PID  PPID USER     RSS    STAT NAME",
            "1    0    root     2144   S    init",
            "14500 1200 u0_a180 180000 R    com.whatsapp",
            "16200 1200 u0_a190 220000 S    org.telegram.messenger"
        )
        val processMap = mutableMapOf<Int, RunningAppModel>()
        RunningAppsLoader.parsePsOutput(
            lines = psLines,
            installedMap = emptyMap(),
            uidPackageMap = emptyMap(),
            processMap = processMap,
            pm = null
        )

        assertEquals(3, processMap.size)
        val whatsapp = processMap[14500]
        assertEquals("com.whatsapp", whatsapp?.processName)
        assertEquals(14500, whatsapp?.pid)
        assertEquals(1200, whatsapp?.ppid)
        assertEquals("u0_a180", whatsapp?.user)
        assertEquals(180_000L * 1024L, whatsapp?.memoryBytes)
        assertEquals("R", whatsapp?.state)

        val init = processMap[1]
        assertEquals("init", init?.processName)
        assertEquals("root", init?.user)
        assertTrue(init?.isSystem == true)
    }

    @Test
    fun testParsePsOutputEnrichment() {
        val processMap = mutableMapOf<Int, RunningAppModel>()
        // Simulate Tier 1 dumpsys pre-populating with 0 RSS
        processMap[14500] = RunningAppModel(
            pid = 14500,
            ppid = 1200,
            uid = 10180,
            processName = "com.whatsapp",
            packageName = "com.whatsapp",
            label = "WhatsApp",
            isApp = true,
            isSystem = false,
            memoryBytes = 0L,
            state = "R"
        )

        val psLines = listOf(
            "PID  PPID USER     RSS    STAT NAME",
            "14500 1200 u0_a180 180000 R    com.whatsapp"
        )

        RunningAppsLoader.parsePsOutput(
            lines = psLines,
            installedMap = emptyMap(),
            uidPackageMap = emptyMap(),
            processMap = processMap,
            pm = null
        )

        // Memory should be enriched from 0 to 180000 * 1024
        val enriched = processMap[14500]
        assertEquals(180_000L * 1024L, enriched?.memoryBytes)
        assertEquals("WhatsApp", enriched?.label)
    }

    @Test
    fun processesOfTheSameAppAreGroupedIntoOneRow() {
        val list = listOf(
            RunningAppModel(pid = 100, processName = "com.y.om", packageName = "com.y.om", label = "OpenManager", memoryBytes = 200, cpuPercent = 3f, state = "S"),
            RunningAppModel(pid = 140, processName = "com.y.om:root:0", packageName = "com.y.om", label = "OpenManager", memoryBytes = 150, cpuPercent = 1f, state = "R"),
            RunningAppModel(pid = 300, processName = "com.whatsapp", packageName = "com.whatsapp", label = "WhatsApp", memoryBytes = 90),
            RunningAppModel(pid = 1, processName = "init", label = "init", isApp = false, isSystem = true)
        )
        val grouped = RunningAppsLoader.groupProcessesByApp(list)
        assertEquals(3, grouped.size)
        val om = grouped.single { it.packageName == "com.y.om" }
        assertEquals("The main process represents the app", 100, om.pid)
        assertEquals(350L, om.memoryBytes)
        assertEquals(4f, om.cpuPercent, 0.001f)
        assertEquals("R", om.state)
        assertEquals(2, om.processCount)
        assertEquals(listOf(100, 140), om.allPids)
        assertEquals(listOf(300), grouped.single { it.packageName == "com.whatsapp" }.allPids)
        assertTrue(grouped.any { it.processName == "init" })
    }

    @Test
    fun killingIsGuardedAndShizukuSuccessIsNotGuessed() {
        val activity = java.io.File(
            if (java.io.File("src/main").exists()) "src/main" else "app/src/main",
            "java/me/zhanghai/android/files/appmanager/running/RunningAppsActivity.kt"
        ).readText()
        assertTrue(activity.contains("android.os.Process.myPid() in item.allPids"))
        assertTrue(activity.contains("R.string.om_proc_kill_system_warning"))
        val loader = java.io.File(
            if (java.io.File("src/main").exists()) "src/main" else "app/src/main",
            "java/me/zhanghai/android/files/appmanager/running/RunningAppsLoader.kt"
        ).readText()
        assertTrue("Installed packages are cached between refreshes", loader.contains("PACKAGE_INDEX_TTL_MS"))
        val shizukuKill = loader.substringAfter("if (isShizukuReady()) {\n            // Without root").substringBefore("}")
        assertTrue(shizukuKill.contains("ShizukuShell.exec(cmd).isSuccess"))
    }

    @Test
    fun `smaps_rollup grep gives the PSS of every readable process`() {
        val lines = listOf(
            "/proc/1/smaps_rollup:Pss:                1234 kB",
            "/proc/812/smaps_rollup:Pss:             98765 kB",
            "/proc/2045/smaps_rollup:Pss:            41210 kB",
            "grep: /proc/77/smaps_rollup: Permission denied",
            ""
        )
        val map = RunningAppsLoader.parseRollupPss(lines)
        assertEquals(3, map.size)
        assertEquals(98765L * 1024, map[812])
        assertEquals(41210L * 1024, map[2045])
    }

    @Test
    fun `dumpsys meminfo PSS is read only from its PSS by process section`() {
        val lines = """
            Applications Memory Usage (in Kilobytes):
            Uptime: 1234567 Realtime: 1234567

            Total RSS by process:
                312,456K: system (pid 812)
                180,000K: com.android.systemui (pid 2045 / activities)

            Total PSS by process:
                120,456K: system (pid 812)
                 61,210K: com.android.systemui (pid 2045 / activities)
                  8,302K: surfaceflinger (pid 501)

            Total PSS by OOM adjustment:
                120,456K: Native
                    99,999K: surfaceflinger (pid 501)
        """.trimIndent().lines()
        val map = RunningAppsLoader.parseMeminfoPss(lines)
        assertEquals(3, map.size)
        assertEquals(120456L * 1024, map[812])
        assertEquals(61210L * 1024, map[2045])
        assertEquals(8302L * 1024, map[501])
    }

    @Test
    fun `meminfo without a PSS section gives nothing`() {
        assertTrue(RunningAppsLoader.parseMeminfoPss(listOf("Total RSS by process:", "  1,000K: a (pid 3)")).isEmpty())
    }

    @Test
    fun `a grouped app is PSS only when all its processes are`() {
        val main = RunningAppModel(pid = 10, processName = "com.a", packageName = "com.a", label = "A",
            memoryBytes = 40, memoryIsPss = true)
        val pss = RunningAppsLoader.groupProcessesByApp(listOf(main, main.copy(pid = 11, processName = "com.a:x", memoryBytes = 2)))
        assertEquals(42L, pss.single().memoryBytes)
        assertTrue(pss.single().memoryIsPss)
        val mixed = RunningAppsLoader.groupProcessesByApp(listOf(main, main.copy(pid = 11, processName = "com.a:x", memoryIsPss = false)))
        assertFalse(mixed.single().memoryIsPss)
    }

    @Test
    fun `rootOut never uses libsu PendingJob enqueue and prefers system ps`() {
        val loader = java.io.File(
            if (java.io.File("src/main").exists()) "src/main" else "app/src/main",
            "java/me/zhanghai/android/files/appmanager/running/RunningAppsLoader.kt"
        ).readText()
        val hasCodeEnqueue = loader.lines().any { line ->
            val trimmed = line.trimStart()
            !trimmed.startsWith("*") && !trimmed.startsWith("//") && !trimmed.startsWith("/*") &&
                trimmed.contains(".enqueue(")
        }
        assertFalse(
            "libsu PendingJob.enqueue() throws NPE; rootOut must use Shell.cmd(...).exec()",
            hasCodeEnqueue
        )
        assertTrue(
            "ps candidates should prefer /system/bin/ps first",
            RunningAppsLoader.PS_CMD_CANDIDATES.first().startsWith("/system/bin/ps")
        )
    }

    @Test
    fun `parsePsOutput handles both Toybox header and BusyBox fallback`() {
        val toyboxLines = listOf(
            "PID   PPID USER      RSS  STAT NAME           ARGS",
            "2100  900  u0_a201  120000 S   com.spotify.music com.spotify.music",
            "3310  1    root      4096 S    /system/bin/sh /system/bin/sh /data/local/tmp/run.sh"
        )
        val toyboxMap = mutableMapOf<Int, RunningAppModel>()
        RunningAppsLoader.parsePsOutput(toyboxLines, emptyMap(), emptyMap(), toyboxMap, null)
        assertEquals(2, toyboxMap.size)
        assertEquals("com.spotify.music", toyboxMap[2100]?.processName)
        assertTrue(toyboxMap[3310]?.cmdline?.contains("/data/local/tmp/run.sh") == true)

        val busyboxLines = listOf(
            "  401 root       1234 S    [kworker/u16:2]",
            " 4512 u0_a199   65536 R    org.telegram.messenger"
        )
        val busyboxMap = mutableMapOf<Int, RunningAppModel>()
        RunningAppsLoader.parsePsOutput(busyboxLines, emptyMap(), emptyMap(), busyboxMap, null)
        assertEquals(2, busyboxMap.size)
        assertEquals("org.telegram.messenger", busyboxMap[4512]?.processName)
    }
}
