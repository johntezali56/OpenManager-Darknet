/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.appmanager.running

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.topjohnwu.superuser.Shell
import me.zhanghai.android.files.filelist.ApkInstallHelper
import me.zhanghai.android.files.provider.root.ShizukuManager
import me.zhanghai.android.files.provider.root.ShizukuShell
import me.zhanghai.android.files.terminal.ScriptExecutionManager
import me.zhanghai.android.files.util.escapeShellArg
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.util.regex.Pattern

object RunningAppsLoader {

    data class RamStats(
        val totalBytes: Long,
        val availBytes: Long,
        val usedBytes: Long,
        val usedPercent: Int
    )

    /**
     * Reads system RAM usage from ActivityManager and /proc/meminfo.
     */
    fun getRamStats(context: Context): RamStats {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        var total = 0L
        var avail = 0L

        if (am != null) {
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            total = memInfo.totalMem
            avail = memInfo.availMem
        }

        if (total <= 0L) {
            try {
                BufferedReader(FileReader("/proc/meminfo")).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val l = line!!
                        if (l.startsWith("MemTotal:")) {
                            val kb = l.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                            total = kb * 1024L
                        } else if (l.startsWith("MemAvailable:")) {
                            val kb = l.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                            avail = kb * 1024L
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        val used = (total - avail).coerceAtLeast(0L)
        val percent = if (total > 0L) ((used * 100L) / total).toInt().coerceIn(0, 100) else 0

        return RamStats(
            totalBytes = total,
            availBytes = avail,
            usedBytes = used,
            usedPercent = percent
        )
    }

    const val RECENT_STATE = "U"
    private const val RECENT_WINDOW_MS = 30 * 60_000L

    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? android.app.AppOpsManager ?: return false
        @Suppress("DEPRECATION")
        val mode = appOps.checkOpNoThrow(
            android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
        )
        return mode == android.app.AppOpsManager.MODE_ALLOWED
    }

    /** Apps in the foreground (or running a foreground service) during the last 30 minutes. */
    private fun recentAppsFromUsageStats(
        context: Context,
        installedMap: Map<String, PackageInfo>,
        pm: PackageManager
    ): List<RunningAppModel> {
        if (!hasUsageAccess(context)) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager
            ?: return emptyList()
        val now = System.currentTimeMillis()
        val lastSeen = HashMap<String, Long>()
        runCatching {
            val events = usm.queryEvents(now - RECENT_WINDOW_MS, now)
            val event = android.app.usage.UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val type = event.eventType
                @Suppress("DEPRECATION")
                val interesting = type == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND ||
                    type == android.app.usage.UsageEvents.Event.MOVE_TO_BACKGROUND ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        type == android.app.usage.UsageEvents.Event.FOREGROUND_SERVICE_START)
                if (interesting) lastSeen[event.packageName] = event.timeStamp
            }
        }
        val ownPackage = context.packageName
        return lastSeen.entries.sortedByDescending { it.value }.mapNotNull { (pkg, _) ->
            if (pkg == ownPackage) return@mapNotNull null
            val appInfo = installedMap[pkg]?.applicationInfo ?: return@mapNotNull null
            RunningAppModel(
                pid = -1,
                uid = appInfo.uid,
                processName = pkg,
                packageName = pkg,
                label = cachedLabel(pm, appInfo, pkg),
                isApp = true,
                isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                state = RECENT_STATE,
                user = "u0_a${appInfo.uid % 100000}"
            )
        }
    }

    fun isRootGranted(): Boolean =
        (Shell.isAppGrantedRoot() == true) || ApkInstallHelper.isRootAvailable()

    fun isShizukuReady(): Boolean = ShizukuManager.ready()

    fun hasElevatedAccess(): Boolean = isRootGranted() || isShizukuReady()

    private data class CpuSnapshot(
        val totalJiffies: Long,
        val procJiffies: Map<Int, Long>,
        val procStates: Map<Int, String>,
        val timestampMs: Long
    )

    private data class ShellProcessDetails(
        val cmdline: String = "",
        val cwd: String = "",
        val environScript: String = "",
        val fdScript: String = ""
    )

    private class PackageIndex(
        val installed: Map<String, PackageInfo>,
        val byUid: Map<Int, String>,
        val builtAtMs: Long
    )

    private const val PACKAGE_INDEX_TTL_MS = 60_000L

    @Volatile
    private var cachedIndex: PackageIndex? = null

    private val labelCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Forces the next load to re-read installed packages (manual refresh, app installed...). */
    fun invalidatePackageCache() {
        cachedIndex = null
        labelCache.clear()
    }

    private fun packageIndex(pm: PackageManager): PackageIndex {
        cachedIndex?.takeIf { System.currentTimeMillis() - it.builtAtMs < PACKAGE_INDEX_TTL_MS }?.let { return it }
        val installed = mutableMapOf<String, PackageInfo>()
        val byUid = mutableMapOf<Int, String>()
        try {
            for (pkg in pm.getInstalledPackages(0)) {
                installed[pkg.packageName] = pkg
                val uid = pkg.applicationInfo?.uid ?: 0
                if (uid > 0 && !byUid.containsKey(uid)) byUid[uid] = pkg.packageName
            }
        } catch (_: Throwable) {}
        return PackageIndex(installed, byUid, System.currentTimeMillis()).also { cachedIndex = it }
    }

    /** Application labels are loaded from each APK's resources: load each one once. */
    private fun cachedLabel(pm: PackageManager?, appInfo: ApplicationInfo, fallback: String): String {
        val key = appInfo.packageName ?: return fallback
        labelCache[key]?.let { return it }
        val label = try { pm?.getApplicationLabel(appInfo)?.toString() } catch (_: Throwable) { null } ?: return fallback
        labelCache[key] = label
        return label
    }

    private val cpuSnapshotLock = Any()
    @Volatile
    private var lastCpuSnapshot: CpuSnapshot? = null

    private val APP_PROCESS_REGEX = Pattern.compile(
        "\\*[A-Z]+\\*\\s+UID\\s+(\\d+)\\s+ProcessRecord\\{[0-9a-fA-F]+\\s+(\\d+):([^/\\s]+)"
    )

    private val SH_PATH_REGEX = Regex("""([^\s"'();]+\.sh)(?:$|[\s"'();])""", RegexOption.IGNORE_CASE)
    private val CD_PATH_REGEX = Regex("""cd\s+'([^']+)'""")

    /**
     * Discovers all running processes and apps using multi-tier strategy (App Manager Style).
     */
    /** The tab on screen: only its processes are measured (CPU, PSS, executable type). */
    enum class Scope { USER, SYSTEM, SCRIPTS, ALL }

    /** Process counts of the whole system for the tab titles, from the last load. */
    data class Counts(val total: Int, val user: Int, val system: Int, val scripts: Int)

    @Volatile
    var lastCounts: Counts? = null
        private set

    private fun inScope(scope: Scope, model: RunningAppModel, myUid: Int): Boolean =
        model.uid == myUid || when (scope) {
            Scope.USER -> model.isApp && !model.isSystem
            Scope.SYSTEM -> model.isSystem
            Scope.SCRIPTS -> isPotentialShellCandidate(model.processName, model.cmdline, model.isApp)
            Scope.ALL -> true
        }

    /**
     * The running processes of [scope]. With root or Shizuku one `ps` lists every process (for
     * the counts); only the ones of the tab on screen get the costly readings (CPU of each pid,
     * PSS, executable type): on the user tab that is a handful of apps instead of ~800 processes
     * (owner report: refreshing used up to 8% CPU and was slow).
     */
    fun loadRunningProcesses(context: Context, scope: Scope = Scope.ALL): List<RunningAppModel> {
        val started = android.os.SystemClock.elapsedRealtime()
        val result = loadRunningProcessesImpl(context, scope)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.d(
                "OMRunning",
                "load scope=$scope shown=${result.size} total=${lastCounts?.total} " +
                    "ms=${android.os.SystemClock.elapsedRealtime() - started}"
            )
        }
        return result
    }

    private fun loadRunningProcessesImpl(context: Context, scope: Scope): List<RunningAppModel> {
        if (me.zhanghai.android.files.BuildConfig.DEBUG) debugCheckRecordedPss(context)
        val pm = context.packageManager
        // Querying every installed package costs 100-300 ms of binder work; doing it on every
        // 2.5 s refresh is what made this screen report OpenManager itself at 50%+ CPU.
        val index = packageIndex(pm)
        val installedMap = index.installed
        val uidPackageMap = index.byUid

        val processMap = mutableMapOf<Int, RunningAppModel>()

        val myUid = android.os.Process.myUid()
        val scoped = scope != Scope.ALL && hasElevatedAccess()
        val previousSnapshot = synchronized(cpuSnapshotLock) { lastCpuSnapshot }
        val nowMs = System.currentTimeMillis()
        val hasRecentSnapshot = previousSnapshot != null && (nowMs - previousSnapshot.timestampMs) in 400L..12_000L

        // A tab reads its first snapshot after the processes are known (only their pids).
        var snap0: CpuSnapshot? = if (hasRecentSnapshot) previousSnapshot else null
        if (snap0 == null && !scoped) snap0 = readCpuSnapshot(null)

        // 1. Tier 1: dumpsys activity processes (Root / Shizuku / Shell). `ps` below already
        // lists the apps; the user and scripts tabs skip this system_server dump.
        val wantsDumpsys = !scoped || scope == Scope.SYSTEM
        if (wantsDumpsys && isRootGranted()) {
            try {
                val output = rootOut("dumpsys activity processes")
                parseDumpsysOutput(output, installedMap, processMap, pm)
            } catch (_: Throwable) {}
        } else if (wantsDumpsys && isShizukuReady()) {
            try {
                val res = ShizukuShell.exec("dumpsys activity processes")
                if (res.isSuccess && res.out.isNotEmpty()) {
                    parseDumpsysOutput(res.out.lines(), installedMap, processMap, pm)
                }
            } catch (_: Throwable) {}
        }

        // 2. Tier 2: ps -A with full ARGS (falling back if -o ARGS unsupported). Without root or
        // Shizuku Android only lets us see our own processes, which the /proc scan below already
        // covers: starting a `ps` process on every refresh there was pure cost.
        if (hasElevatedAccess()) {
            try {
                val psOutput = readPsLines()
                parsePsOutput(psOutput, installedMap, uidPackageMap, processMap, pm)
            } catch (_: Throwable) {}
            if (!wantsDumpsys && processMap.size <= 1) {
                try {
                    val output = when {
                        isRootGranted() -> rootOut("dumpsys activity processes")
                        isShizukuReady() -> {
                            val res = ShizukuShell.exec("dumpsys activity processes")
                            if (res.isSuccess && res.out.isNotEmpty()) res.out.lines() else emptyList()
                        }
                        else -> emptyList()
                    }
                    if (output.isNotEmpty()) {
                        parseDumpsysOutput(output, installedMap, processMap, pm)
                    }
                } catch (_: Throwable) {}
            }
        }

        // 3. Tier 3: ActivityManager.getRunningAppProcesses()
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val amList = am?.runningAppProcesses
            if (amList != null) {
                for (info in amList) {
                    if (processMap.containsKey(info.pid)) continue
                    val mainPkg = info.pkgList?.firstOrNull() ?: info.processName.substringBefore(':')
                    val pkgInfo = installedMap[mainPkg]
                    val appInfo = pkgInfo?.applicationInfo
                    val isSystem = if (appInfo != null) {
                        (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    } else {
                        info.uid < 10000
                    }
                    val label = if (appInfo != null) {
                        cachedLabel(pm, appInfo, mainPkg)
                    } else {
                        info.processName
                    }
                    val memBytes = readProcessRssFromProc(info.pid)

                    processMap[info.pid] = RunningAppModel(
                        pid = info.pid,
                        ppid = 0,
                        uid = info.uid,
                        processName = info.processName,
                        packageName = if (pkgInfo != null) mainPkg else null,
                        label = label,
                        isApp = pkgInfo != null,
                        isSystem = isSystem,
                        memoryBytes = memBytes,
                        state = if (info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "R" else "S",
                        user = "u0_a${info.uid % 100000}"
                    )
                }
            }
        } catch (_: Throwable) {}

        // 4. Tier 4: Direct /proc/[0-9]+ scan (not needed for a tab: `ps` saw every process)
        if (!scoped) try {
            val procDir = File("/proc")
            val pids = procDir.listFiles { f -> f.isDirectory && f.name.all { it.isDigit() } }
            if (pids != null) {
                for (dir in pids) {
                    val pid = dir.name.toIntOrNull() ?: continue
                    if (processMap.containsKey(pid)) continue
                    val procModel = readProcPid(pid, installedMap, uidPackageMap, pm) ?: continue
                    processMap[pid] = procModel
                }
            }
        } catch (_: Throwable) {}

        // A tab: count everything (cheap, from what `ps` said), then keep only its processes.
        var scopedPids: Set<Int>? = null
        if (scoped) {
            var user = 0
            var system = 0
            var scripts = 0
            for (m in processMap.values) {
                if (m.isApp && !m.isSystem) user++ else system++
                if (isShellScriptByName(m.processName, m.cmdline, m.isApp)) scripts++
            }
            lastCounts = Counts(processMap.size, user, system, scripts)
            processMap.entries.removeAll { !inScope(scope, it.value, myUid) }
            scopedPids = processMap.keys.toHashSet()
            // After a tab switch the last snapshot may not hold these pids: take a fresh one.
            val known = snap0?.procJiffies?.keys
            if (snap0 != null && known != null && scopedPids.isNotEmpty() &&
                scopedPids.count { it in known } * 2 < scopedPids.size
            ) {
                snap0 = null
            }
            if (snap0 == null) snap0 = readCpuSnapshot(scopedPids)
        }
        val snapStart = snap0!!

        // On cold load without a recent snapshot, ensure at least ~220ms elapsed for real CPU delta.
        // During real-time auto-refresh, compare directly against the cached snapshot with 0ms sleep.
        if (snapStart !== previousSnapshot) {
            val elapsed = System.currentTimeMillis() - snapStart.timestampMs
            if (elapsed < 220L) {
                try { Thread.sleep(220L - elapsed) } catch (_: Throwable) {}
            }
        }
        val snap1 = readCpuSnapshot(scopedPids)
        synchronized(cpuSnapshotLock) {
            lastCpuSnapshot = snap1
        }
        val actualElapsedMs = (snap1.timestampMs - snapStart.timestampMs).coerceAtLeast(1L)
        val totalDelta = if (snapStart.totalJiffies > 0L && snap1.totalJiffies > snapStart.totalJiffies) {
            snap1.totalJiffies - snapStart.totalJiffies
        } else {
            // Fallback when /proc/stat is SELinux-restricted on Android 8+:
            // USER_HZ is 100 jiffies/sec per CPU core.
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            ((actualElapsedMs / 1000.0) * 100.0 * cores).toLong().coerceAtLeast(1L)
        }

        // Batch resolve /proc/$pid/exe for native ELF classification (apps need none)
        val nativePids = processMap.values.filter { !it.isApp }.map { it.pid }
        val exeTargetMap = if (isRootGranted() && nativePids.isNotEmpty()) {
            readProcExeTargetsBatch(if (scoped) nativePids else null)
        } else {
            emptyMap()
        }

        // Batch inspect detailed cmdline/cwd/fd for shell candidate PIDs (fast, ~5-15 PIDs)
        val candidateShellPids = processMap.values
            .filter { isPotentialShellCandidate(it.processName, it.cmdline, it.isApp) }
            .map { it.pid }
        val shellDetailsMap = readShellDetailsBatch(candidateShellPids)

        // Enrich processes with accurate real-time CPU%, coherent SLEEP/RUNNING state, and script paths
        for ((pid, model) in processMap) {
            val j0 = snapStart.procJiffies[pid]
            val j1 = snap1.procJiffies[pid]
            val rawDeltaCpu = if (j0 != null && j1 != null && j1 >= j0) {
                ((j1 - j0).toFloat() / totalDelta.toFloat() * 100f).coerceIn(0f, 100f)
            } else {
                0f
            }

            // Use the freshest process state sampled at T1 when available
            val sampledState = snap1.procStates[pid] ?: model.state
            val normalizedState = sampledState.take(1).uppercase().ifEmpty { "S" }

            // Coherent CPU% vs state:
            // - If delta CPU >= 0.2% in this interval, the process is actively executing even if it
            //   hit 'S' between scheduler ticks -> report as RUNNING ("R").
            // - If sleeping with < 0.2% CPU noise, clamp negligible jitter (<0.1%) to 0.0%.
            val finalCpu = if (rawDeltaCpu < 0.1f) 0f else rawDeltaCpu
            val finalState = if (finalCpu >= 0.2f && normalizedState == "S") {
                "R"
            } else {
                normalizedState
            }

            val shellInfo = shellDetailsMap[pid]
            val effectiveCmdline = when {
                shellInfo != null && shellInfo.cmdline.length > model.cmdline.length -> shellInfo.cmdline
                model.cmdline.isNotBlank() -> model.cmdline
                else -> ""
            }

            val (execType, elfArch) = detectExecutableType(
                pid = pid,
                processName = model.processName,
                cmdline = effectiveCmdline,
                isApp = model.isApp,
                exeTarget = exeTargetMap[pid]
            )

            val resolvedScriptPath = if (execType == ExecutableType.SHELL_SCRIPT) {
                resolveScriptPath(
                    pid = pid,
                    ppid = model.ppid,
                    processName = model.processName,
                    cmdline = effectiveCmdline,
                    shellInfo = shellInfo,
                    exeTarget = exeTargetMap[pid]
                )
            } else {
                ""
            }

            val updatedLabel = if (execType == ExecutableType.SHELL_SCRIPT && resolvedScriptPath.isNotEmpty()) {
                val candidateFile = File(resolvedScriptPath.substringBefore(" ("))
                if (candidateFile.name.endsWith(".sh", ignoreCase = true)) {
                    candidateFile.name
                } else {
                    model.label
                }
            } else {
                model.label
            }

            processMap[pid] = model.copy(
                label = updatedLabel,
                cmdline = effectiveCmdline,
                scriptPath = resolvedScriptPath,
                cpuPercent = finalCpu,
                state = finalState,
                executableType = execType,
                elfArch = elfArch
            )
        }

        // Every process shows its real memory, PSS (shared pages split between the processes
        // using them), instead of RSS, which counts the whole Zygote, framework and every shared
        // library in full: with RSS nearly every app read 70-300 MB (user report). With root or
        // Shizuku all processes are sampled in the background; without them only our own
        // processes (the app and the scripts it runs) are visible.
        if (hasElevatedAccess()) {
            val pss = if (scopedPids != null && isRootGranted()) scopedPss(scopedPids) else pssByPid()
            for ((pid, model) in processMap) {
                val value = pss[pid] ?: continue
                if (value > 0L) processMap[pid] = model.copy(memoryBytes = value, memoryIsPss = true)
            }
        } else {
            val myUid = android.os.Process.myUid()
            for ((pid, model) in processMap) {
                if (pid <= 0 || model.uid != myUid) continue
                val pss = readPssBytes(pid) ?: continue
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    android.util.Log.d("OMRunning", "self pid=$pid ${model.processName} pss=$pss rss=${model.memoryBytes}")
                }
                processMap[pid] = model.copy(memoryBytes = pss, memoryIsPss = true)
            }
        }

        // Without root/Shizuku Android only shows our own processes; with usage access we can at
        // least list the apps that were active recently (marked "recent", no pid).
        if (!hasElevatedAccess()) {
            val listed = processMap.values.mapNotNullTo(HashSet()) { it.packageName }
            var syntheticPid = -1
            for (recent in recentAppsFromUsageStats(context, installedMap, pm)) {
                if (recent.packageName in listed) continue
                processMap[syntheticPid] = recent.copy(pid = syntheticPid)
                syntheticPid--
            }
        }

        if (!scoped) {
            val all = processMap.values
            lastCounts = Counts(
                all.size,
                all.count { it.isApp && !it.isSystem },
                all.count { !(it.isApp && !it.isSystem) },
                all.count { it.isShellScript }
            )
        }
        return processMap.values.toList().sortedWith(compareByDescending<RunningAppModel> { it.isApp }
            .thenByDescending { it.memoryBytes }
            .thenBy { it.label.lowercase() })
    }

    internal val PS_CMD_CANDIDATES = listOf(
        "/system/bin/ps -A -o PID,PPID,USER,RSS,STAT,NAME,ARGS 2>/dev/null",
        "/system/bin/ps -A -o PID,PPID,USER,RSS,STAT,NAME 2>/dev/null",
        "ps -A -o PID,PPID,USER,RSS,STAT,NAME,ARGS 2>/dev/null",
        "ps -A 2>/dev/null",
        "ps 2>/dev/null"
    )

    private fun readPsLines(): List<String> {
        return when {
            isRootGranted() -> {
                for (cmd in PS_CMD_CANDIDATES) {
                    val out = rootOut(cmd).filter { it.isNotBlank() }
                    if (out.size > 1) return out
                }
                emptyList()
            }
            isShizukuReady() -> {
                for (cmd in PS_CMD_CANDIDATES) {
                    val res = ShizukuShell.exec(cmd)
                    if (res.isSuccess && res.out.isNotEmpty()) {
                        val lines = res.out.lines().filter { it.isNotBlank() }
                        if (lines.size > 1) return lines
                    }
                }
                emptyList()
            }
            else -> {
                try {
                    val p = Runtime.getRuntime().exec(arrayOf("ps", "-A", "-o", "PID,PPID,USER,RSS,STAT,NAME,ARGS"))
                    val lines = p.inputStream.bufferedReader().use { it.readLines() }
                    if (lines.size > 1) lines else Runtime.getRuntime().exec(arrayOf("ps", "-A"))
                        .inputStream.bufferedReader().use { it.readLines() }
                } catch (_: Throwable) {
                    try {
                        val p = Runtime.getRuntime().exec(arrayOf("ps", "-A"))
                        p.inputStream.bufferedReader().use { it.readLines() }
                    } catch (_: Throwable) {
                        emptyList()
                    }
                }
            }
        }
    }

    fun parseDumpsysOutput(
        lines: List<String>,
        installedMap: Map<String, PackageInfo>,
        processMap: MutableMap<Int, RunningAppModel>,
        pm: PackageManager? = null
    ) {
        for (line in lines) {
            val matcher = APP_PROCESS_REGEX.matcher(line)
            if (matcher.find()) {
                val uid = matcher.group(1)?.toIntOrNull() ?: 0
                val pid = matcher.group(2)?.toIntOrNull() ?: continue
                val processName = matcher.group(3) ?: continue

                val mainPkg = processName.substringBefore(':')
                val pkgInfo = installedMap[mainPkg]
                val appInfo = pkgInfo?.applicationInfo
                val isSystem = if (appInfo != null) {
                    (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                } else {
                    uid < 10000
                }
                val label = if (appInfo != null) {
                    cachedLabel(pm, appInfo, mainPkg)
                } else {
                    processName
                }
                val mem = readProcessRssFromProc(pid)

                processMap[pid] = RunningAppModel(
                    pid = pid,
                    uid = uid,
                    processName = processName,
                    packageName = if (pkgInfo != null) mainPkg else null,
                    label = label,
                    isApp = pkgInfo != null,
                    isSystem = isSystem,
                    memoryBytes = mem,
                    state = "R",
                    user = if (uid == 0) "root" else if (uid == 1000) "system" else "u0_a${uid % 100000}"
                )
            }
        }
    }

    fun parsePsOutput(
        lines: List<String>,
        installedMap: Map<String, PackageInfo>,
        uidPackageMap: Map<Int, String>,
        processMap: MutableMap<Int, RunningAppModel>,
        pm: PackageManager? = null
    ) {
        if (lines.isEmpty()) return
        val header = lines.firstOrNull()?.trim() ?: return
        val isHeader = header.contains("PID") || header.contains("USER") || header.contains("CMD")
        val contentLines = if (isHeader) lines.drop(1) else lines

        var colPid = -1
        var colPpid = -1
        var colUser = -1
        var colRss = -1
        var colStat = -1
        var colName = -1
        var colArgs = -1

        if (isHeader) {
            val headerTokens = header.split(Regex("\\s+"))
            for ((idx, tok) in headerTokens.withIndex()) {
                when (tok.uppercase()) {
                    "PID" -> colPid = idx
                    "PPID" -> colPpid = idx
                    "USER", "UID" -> colUser = idx
                    "RSS", "VMRSS" -> colRss = idx
                    "STAT", "S" -> colStat = idx
                    "NAME", "CMD", "COMMAND" -> colName = idx
                    "ARGS" -> colArgs = idx
                }
            }
        }

        for (line in contentLines) {
            val trimmedLine = line.trim()
            if (trimmedLine.isEmpty()) continue
            val tokens = trimmedLine.split(Regex("\\s+"))
            if (tokens.size < 4) continue

            var pid = -1
            var ppid = 0
            var user = ""
            var rssKb = 0L
            var stat = "S"
            var name = ""
            var cmdline = ""

            if (colPid in tokens.indices && colName in tokens.indices) {
                pid = tokens[colPid].toIntOrNull() ?: -1
                if (colPpid in tokens.indices) ppid = tokens[colPpid].toIntOrNull() ?: 0
                if (colUser in tokens.indices) user = tokens[colUser]
                if (colRss in tokens.indices) {
                    rssKb = tokens[colRss].toLongOrNull() ?: 0L
                }
                if (colStat in tokens.indices) {
                    stat = tokens[colStat].take(1).uppercase().ifEmpty { "S" }
                }
                if (colArgs != -1) {
                    name = tokens[colName]
                    if (colArgs in tokens.indices) {
                        cmdline = tokens.subList(colArgs, tokens.size).joinToString(" ")
                    }
                } else {
                    name = if (colName == tokens.size - 1) {
                        tokens[colName]
                    } else if (colName < tokens.size) {
                        tokens.subList(colName, tokens.size).joinToString(" ")
                    } else {
                        tokens.last()
                    }
                }
            } else {
                for (token in tokens) {
                    if (pid == -1 && token.all { it.isDigit() }) {
                        pid = token.toIntOrNull() ?: -1
                    }
                }
                user = tokens[0]
                name = tokens.last()
                stat = (tokens.find { it.isNotEmpty() && it[0] in "RSDZTtW" && it.length <= 4 }?.take(1) ?: "S")

                for (token in tokens) {
                    val num = token.toLongOrNull()
                    if (num != null && num > 100L && num < 10_000_000L && num != pid.toLong()) {
                        rssKb = num
                    }
                }
            }

            if (pid <= 0) continue

            // Update existing entry (e.g. from dumpsys) if RSS or cmdline was missing
            val existing = processMap[pid]
            if (existing != null) {
                val updatedMem = if (existing.memoryBytes <= 0L && rssKb > 0L) rssKb * 1024L else existing.memoryBytes
                val updatedCmd = if (existing.cmdline.isEmpty() && cmdline.isNotEmpty()) cmdline else existing.cmdline
                val updatedPpid = if (existing.ppid == 0 && ppid > 0) ppid else existing.ppid
                if (updatedMem != existing.memoryBytes || updatedCmd != existing.cmdline || updatedPpid != existing.ppid) {
                    processMap[pid] = existing.copy(
                        memoryBytes = updatedMem,
                        cmdline = updatedCmd,
                        ppid = updatedPpid
                    )
                }
                continue
            }

            val cleanName = name.trimStart('[').trimEnd(']')
            val basePkg = cleanName.substringBefore(':')
            val looksLikeAppProcess = cleanName.contains('.') || cleanName.startsWith("app_process")
            val pkgInfo = installedMap[basePkg] ?: (if (looksLikeAppProcess && user.startsWith("u0_a")) {
                val uidNum = user.removePrefix("u0_a").toIntOrNull()?.let { 10000 + it }
                if (uidNum != null) uidPackageMap[uidNum]?.let { installedMap[it] } else null
            } else null)
            val appInfo = pkgInfo?.applicationInfo
            val isSystem = if (appInfo != null) {
                (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            } else {
                user == "root" || user == "system"
            }
            val label = if (appInfo != null) {
                cachedLabel(pm, appInfo, pkgInfo?.packageName ?: basePkg)
            } else {
                cleanName
            }

            val finalMem = if (rssKb > 0) rssKb * 1024L else readProcessRssFromProc(pid)

            val uid = when {
                user == "root" -> 0
                user == "system" -> 1000
                user.startsWith("u0_a") -> 10000 + (user.removePrefix("u0_a").toIntOrNull() ?: 0)
                else -> 10000
            }

            processMap[pid] = RunningAppModel(
                pid = pid,
                ppid = ppid,
                uid = uid,
                processName = cleanName,
                packageName = pkgInfo?.packageName,
                label = label,
                isApp = pkgInfo != null,
                isSystem = isSystem,
                memoryBytes = finalMem,
                state = stat,
                user = user,
                cmdline = cmdline
            )
        }
    }

    private fun readProcPid(
        pid: Int,
        installedMap: Map<String, PackageInfo>,
        uidPackageMap: Map<Int, String>,
        pm: PackageManager
    ): RunningAppModel? {
        val statusFile = File("/proc/$pid/status")
        if (!statusFile.exists() || !statusFile.canRead()) return null

        var name = ""
        var state = "S"
        var ppid = 0
        var uid = 0
        var vmrss = 0L
        var threads = 1

        try {
            BufferedReader(FileReader(statusFile)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val l = line!!
                    when {
                        l.startsWith("Name:") -> name = l.substringAfter(':').trim()
                        l.startsWith("State:") -> state = l.substringAfter(':').trim().take(1)
                        l.startsWith("PPid:") -> ppid = l.substringAfter(':').trim().toIntOrNull() ?: 0
                        l.startsWith("Uid:") -> uid = l.substringAfter(':').trim().split(Regex("\\s+"))[0].toIntOrNull() ?: 0
                        l.startsWith("VmRSS:") -> vmrss = (l.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L) * 1024L
                        l.startsWith("Threads:") -> threads = l.substringAfter(':').trim().toIntOrNull() ?: 1
                    }
                }
            }
        } catch (_: Throwable) {
            return null
        }

        if (name.isEmpty()) return null

        var cmdline = ""
        try {
            val cmdFile = File("/proc/$pid/cmdline")
            if (cmdFile.exists() && cmdFile.canRead()) {
                cmdline = cmdFile.readText().replace('\u0000', ' ').trim()
            }
        } catch (_: Throwable) {}

        val effectiveName = if (cmdline.isNotEmpty()) cmdline.split(' ')[0] else name
        val basePkg = effectiveName.substringBefore(':')
        val looksLikeAppProcess = effectiveName.contains('.') || effectiveName.startsWith("app_process")
        val pkgInfo = installedMap[basePkg] ?: if (looksLikeAppProcess) uidPackageMap[uid]?.let { installedMap[it] } else null
        val appInfo = pkgInfo?.applicationInfo

        val isSystem = if (appInfo != null) {
            (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        } else {
            uid < 10000
        }

        val label = if (appInfo != null) {
            cachedLabel(pm, appInfo, basePkg)
        } else {
            effectiveName
        }

        return RunningAppModel(
            pid = pid,
            ppid = ppid,
            uid = uid,
            processName = effectiveName,
            packageName = if (pkgInfo != null) pkgInfo.packageName else null,
            label = label,
            isApp = pkgInfo != null,
            isSystem = isSystem,
            memoryBytes = vmrss,
            state = state,
            threadCount = threads,
            user = if (uid == 0) "root" else if (uid == 1000) "system" else "u0_a${uid % 100000}",
            cmdline = cmdline
        )
    }

    /**
     * Proportional set size of [pid] (own processes are readable without root), or null.
     * smaps_rollup (Android 9+ kernels) is a single short total; the full smaps of the app can be
     * thousands of lines, too heavy for every refresh, so older kernels use Debug.getPss() for
     * this process and keep RSS for the others.
     */
    fun readPssBytes(pid: Int): Long? {
        try {
            val file = File("/proc/$pid/smaps_rollup")
            if (file.canRead()) {
                BufferedReader(FileReader(file)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.startsWith("Pss:")) return parseKb(line) * 1024L
                    }
                }
            }
        } catch (_: Throwable) {
        }
        if (pid == android.os.Process.myPid()) {
            return runCatching { android.os.Debug.getPss() * 1024L }.getOrNull()?.takeIf { it > 0 }
        }
        return null
    }

    /** PSS of every process at once: one grep over all smaps_rollup files (root). */
    internal const val ROLLUP_PSS_COMMAND = "grep -H '^Pss:' /proc/[0-9]*/smaps_rollup 2>/dev/null"
    /** The shell user (Shizuku) can't open other apps' smaps; system_server measures them for dumpsys. */
    internal const val MEMINFO_COMMAND = "dumpsys meminfo"
    // Reading every process's PSS makes the kernel walk all their page tables (root) or
    // system_server measure each one (dumpsys): the heaviest part of this screen, so it is kept
    // longer than the 2.5 s CPU readings.
    private const val ROLLUP_TTL_MS = 20_000L
    private const val ROOT_READ_TIMEOUT_MS = 8_000L
    private const val MEMINFO_TTL_MS = 60_000L
    private const val FIRST_PSS_WAIT_MS = 2_500L

    private val ROLLUP_PSS_LINE = Regex("""^/proc/(\d+)/smaps_rollup:Pss:\s+(\d+)""")
    private val MEMINFO_PROCESS_LINE = Regex("""^\s*([\d,]+)\s*K(?:B)?:\s.*\(pid\s+(\d+)""", RegexOption.IGNORE_CASE)

    /** Pids to PSS in bytes from the output of [ROLLUP_PSS_COMMAND]. */
    fun parseRollupPss(lines: List<String>): Map<Int, Long> {
        val map = HashMap<Int, Long>()
        for (line in lines) {
            val match = ROLLUP_PSS_LINE.find(line.trim()) ?: continue
            val pid = match.groupValues[1].toIntOrNull() ?: continue
            val kb = match.groupValues[2].toLongOrNull() ?: continue
            map[pid] = kb * 1024L
        }
        return map
    }

    /**
     * Pids to PSS in bytes from the "Total PSS by process" section of `dumpsys meminfo` (the
     * RSS and OOM sections around it list the same pids with other numbers).
     */
    fun parseMeminfoPss(lines: List<String>): Map<Int, Long> {
        val map = HashMap<Int, Long>()
        var inSection = false
        for (line in lines) {
            val trimmed = line.trim()
            if (!inSection) {
                if (trimmed.startsWith("Total PSS by process", ignoreCase = true)) inSection = true
                continue
            }
            if (trimmed.isEmpty() || trimmed.startsWith("Total ", ignoreCase = true)) {
                if (map.isNotEmpty() || trimmed.startsWith("Total ", ignoreCase = true)) break
                continue
            }
            val match = MEMINFO_PROCESS_LINE.find(line) ?: continue
            val kb = match.groupValues[1].replace(",", "").toLongOrNull() ?: continue
            val pid = match.groupValues[2].toIntOrNull() ?: continue
            map[pid] = kb * 1024L
        }
        return map
    }

    private class PssSample(val byPid: Map<Int, Long>, val atMs: Long, val ttlMs: Long)

    @Volatile
    private var pssSample: PssSample? = null
    private val pssLock = Any()
    private var pssThread: Thread? = null

    /**
     * Latest PSS of all processes. Reading it walks every process's page tables (root) or makes
     * system_server measure them (dumpsys), too slow for every 2.5 s refresh: it is sampled in
     * the background and reused for a while; only the first load waits for it.
     */
    private fun pssByPid(): Map<Int, Long> {
        val sample = pssSample
        if (sample != null && System.currentTimeMillis() - sample.atMs < sample.ttlMs) return sample.byPid
        val thread = synchronized(pssLock) {
            pssThread?.takeIf { it.isAlive } ?: Thread({
                val started = System.currentTimeMillis()
                val (map, ttl) = readAllPss()
                pssSample = PssSample(map, System.currentTimeMillis(), ttl)
                if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                    android.util.Log.d("OMRunning", "pss sample pids=${map.size} ms=${System.currentTimeMillis() - started}")
                }
            }, "OMPssSampler").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
                start()
            }.also { pssThread = it }
        }
        if (sample == null) {
            try { thread.join(FIRST_PSS_WAIT_MS) } catch (_: InterruptedException) {}
        }
        return pssSample?.byPid ?: sample?.byPid ?: emptyMap()
    }

    private fun readAllPss(): Pair<Map<Int, Long>, Long> {
        if (isRootGranted()) {
            val rollup = parseRollupPss(runCatching { rootOut(ROLLUP_PSS_COMMAND) }.getOrDefault(emptyList()))
            if (rollup.isNotEmpty()) return rollup to ROLLUP_TTL_MS
            // Kernels before 4.14 have no smaps_rollup.
            val meminfo = runCatching { rootOut(MEMINFO_COMMAND) }.getOrDefault(emptyList())
            return parseMeminfoPss(meminfo) to MEMINFO_TTL_MS
        }
        if (isShizukuReady()) {
            val res = runCatching { ShizukuShell.exec(MEMINFO_COMMAND, 60) }.getOrNull()
            val lines = if (res != null && res.isSuccess) res.out.lines() else emptyList()
            return parseMeminfoPss(lines) to MEMINFO_TTL_MS
        }
        return emptyMap<Int, Long>() to ROLLUP_TTL_MS
    }

    /**
     * Debug builds: the E2E records the real outputs of [ROLLUP_PSS_COMMAND] (as root) and
     * [MEMINFO_COMMAND] (as the shell user, like Shizuku) on the emulator, where the app itself
     * has no root, and leaves them in files/; they are parsed once and the result logged.
     */
    private fun debugCheckRecordedPss(context: Context) {
        for ((name, parse) in listOf<Pair<String, (List<String>) -> Map<Int, Long>>>(
            "om_debug_pss_rollup.txt" to ::parseRollupPss,
            "om_debug_pss_meminfo.txt" to ::parseMeminfoPss
        )) {
            val file = File(context.filesDir, name)
            if (!file.exists()) continue
            val map = runCatching { parse(file.readLines()) }.getOrDefault(emptyMap())
            val top = map.entries.sortedByDescending { it.value }.take(3).joinToString(" ") { "${it.key}:${it.value}" }
            android.util.Log.d("OMRunning", "recorded $name pids=${map.size} top=$top")
            file.delete()
        }
    }

    internal fun parseKb(line: String): Long =
        line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L

    /** What OpenManager itself uses: the app's processes and the scripts it runs (pure). */
    data class SelfUsage(val appBytes: Long, val scriptBytes: Long, val scriptCount: Int) {
        val totalBytes: Long get() = appBytes + scriptBytes
    }

    fun selfUsage(processes: List<RunningAppModel>, myUid: Int): SelfUsage {
        var app = 0L
        var scripts = 0L
        var count = 0
        for (p in processes) {
            if (p.pid <= 0 || p.uid != myUid) continue
            if (p.isApp) {
                app += p.memoryBytes
            } else {
                scripts += p.memoryBytes
                count++
            }
        }
        return SelfUsage(app, scripts, count)
    }

    private fun readProcessRssFromProc(pid: Int): Long {
        try {
            val file = File("/proc/$pid/status")
            if (file.exists() && file.canRead()) {
                BufferedReader(FileReader(file)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        if (line!!.startsWith("VmRSS:")) {
                            val kb = line!!.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                            return kb * 1024L
                        }
                    }
                }
            }
        } catch (_: Throwable) {}
        return 0L
    }

    /** CPU jiffies of [pids] (all processes when null) and of the whole CPU. */
    private fun readCpuSnapshot(pids: Collection<Int>?): CpuSnapshot {
        val jiffiesMap = HashMap<Int, Long>()
        val statesMap = HashMap<Int, String>()
        var totalCpu = 0L

        val files = if (pids == null) "/proc/[0-9]*/stat" else pids.joinToString(" ") { "/proc/$it/stat" }
        val batchCmd = "read -r c < /proc/stat 2>/dev/null && echo \"OMCPU \$c\"; for f in $files; do read -r l < \"\$f\" 2>/dev/null && echo \"\$l\"; done"
        val shellLines: List<String>? = when {
            isRootGranted() -> try {
                rootOut(batchCmd)
            } catch (_: Throwable) {
                null
            }
            isShizukuReady() -> try {
                val res = ShizukuShell.exec(batchCmd)
                if (res.isSuccess && res.out.isNotEmpty()) res.out.lines() else null
            } catch (_: Throwable) {
                null
            }
            else -> null
        }

        if (!shellLines.isNullOrEmpty()) {
            for (line in shellLines) {
                if (line.startsWith("OMCPU ")) {
                    totalCpu = parseProcStatCpuLine(line.removePrefix("OMCPU ").trim())
                } else {
                    parsePidStatLine(line, jiffiesMap, statesMap)
                }
            }
            return CpuSnapshot(totalCpu, jiffiesMap, statesMap, System.currentTimeMillis())
        }

        // Unprivileged fallback: read /proc directly
        totalCpu = readTotalCpuJiffies()
        try {
            val procDir = File("/proc")
            val dirs = pids?.map { File(procDir, it.toString()) }?.toTypedArray()
                ?: procDir.listFiles { f -> f.isDirectory && f.name.all { it.isDigit() } }
            if (dirs != null) {
                for (d in dirs) {
                    val statFile = File(d, "stat")
                    if (!statFile.canRead()) continue
                    try {
                        parsePidStatLine(statFile.readText(), jiffiesMap, statesMap)
                    } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {}
        return CpuSnapshot(totalCpu, jiffiesMap, statesMap, System.currentTimeMillis())
    }

    private fun parseProcStatCpuLine(line: String): Long {
        if (!line.startsWith("cpu ")) return 0L
        val parts = line.trim().split(Regex("\\s+"))
        var sum = 0L
        for (i in 1 until parts.size) {
            sum += parts[i].toLongOrNull() ?: 0L
        }
        return sum
    }

    private fun parsePidStatLine(
        text: String,
        jiffiesMap: MutableMap<Int, Long>,
        statesMap: MutableMap<Int, String>
    ) {
        val trimmed = text.trim()
        val lparen = trimmed.indexOf('(')
        val rparen = trimmed.lastIndexOf(')')
        if (lparen <= 0 || rparen <= lparen || rparen + 2 >= trimmed.length) return
        val pid = trimmed.substring(0, lparen).trim().toIntOrNull() ?: return
        val after = trimmed.substring(rparen + 2).trim().split(Regex("\\s+"))
        // after[0] is state (field 3), utime is index 11 (field 14), stime is index 12 (field 15)
        if (after.isNotEmpty()) {
            val st = after[0].take(1).uppercase()
            if (st.isNotEmpty()) {
                statesMap[pid] = st
            }
        }
        if (after.size > 12) {
            val utime = after[11].toLongOrNull() ?: 0L
            val stime = after[12].toLongOrNull() ?: 0L
            jiffiesMap[pid] = utime + stime
        }
    }

    private fun readTotalCpuJiffies(): Long {
        try {
            BufferedReader(FileReader("/proc/stat")).use { reader ->
                val line = reader.readLine() ?: return 0L
                return parseProcStatCpuLine(line)
            }
        } catch (_: Throwable) {}
        return 0L
    }

    private val rootReadExecutor = java.util.concurrent.Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "OMRootRead").apply { isDaemon = true }
    }

    /**
     * Output of a read-only root command, or nothing after [ROOT_READ_TIMEOUT_MS]: a stuck `su`
     * must not freeze the screen's refresh (it keeps the last list instead).
     *
     * Note: with libsu 5.2.2, `Shell.cmd(...).enqueue()` hits a NullPointerException in
     * `PendingJob` (it overrides `exec()` and `submit()` to bind MainShell, not `enqueue()`).
     * Running `Shell.cmd(cmd).exec()` inside [rootReadExecutor] with a bounded `future.get(...)`
     * avoids the libsu bug while preserving the timeout guard.
     */
    private fun rootOut(cmd: String): List<String> {
        val future = rootReadExecutor.submit<List<String>> {
            Shell.cmd(cmd).exec().out
        }
        return try {
            future.get(ROOT_READ_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            future.cancel(true)
            emptyList()
        }
    }

    /** The name/cmdline test of [detectExecutableType] for scripts (no file reads). */
    private fun isShellScriptByName(processName: String, cmdline: String, isApp: Boolean): Boolean {
        if (isApp) return false
        val lowerName = processName.substringAfterLast('/').lowercase()
        val lowerCmd = cmdline.lowercase()
        return lowerName in SHELL_NAMES ||
            lowerName.endsWith(".sh") ||
            SH_PATH_REGEX.containsMatchIn(lowerCmd) ||
            lowerCmd.startsWith("/system/bin/sh") ||
            lowerCmd.startsWith("/bin/sh")
    }

    private class PssEntry(val bytes: Long, val atMs: Long)

    private val scopedPssCache = HashMap<Int, PssEntry>()

    /**
     * PSS of a tab's processes only (root): one `grep` over their smaps_rollup instead of every
     * process's. Each value is kept [ROLLUP_TTL_MS]; only missing or old ones are read again.
     */
    private fun scopedPss(pids: Set<Int>): Map<Int, Long> {
        val now = System.currentTimeMillis()
        val result = HashMap<Int, Long>()
        val toRead = ArrayList<Int>()
        synchronized(scopedPssCache) {
            scopedPssCache.keys.retainAll { it in pids || now - (scopedPssCache[it]?.atMs ?: 0L) < ROLLUP_TTL_MS }
            for (pid in pids) {
                val entry = scopedPssCache[pid]
                if (entry != null && now - entry.atMs < ROLLUP_TTL_MS) result[pid] = entry.bytes else toRead += pid
            }
        }
        if (toRead.isNotEmpty()) {
            val cmd = "grep -H '^Pss:' " + toRead.joinToString(" ") { "/proc/$it/smaps_rollup" } + " 2>/dev/null"
            val read = parseRollupPss(runCatching { rootOut(cmd) }.getOrDefault(emptyList()))
            if (read.isEmpty()) {
                // Kernels before 4.14 have no smaps_rollup: the shared sampler (dumpsys meminfo).
                val all = pssByPid()
                return pids.mapNotNull { pid -> all[pid]?.let { pid to it } }.toMap()
            }
            synchronized(scopedPssCache) {
                for ((pid, bytes) in read) {
                    scopedPssCache[pid] = PssEntry(bytes, now)
                    result[pid] = bytes
                }
            }
        }
        return result
    }

    private fun isPotentialShellCandidate(processName: String, cmdline: String, isApp: Boolean): Boolean {
        if (isApp) return false
        val lowerName = processName.substringAfterLast('/').lowercase()
        val lowerCmd = cmdline.lowercase()
        return lowerName in SHELL_NAMES ||
            lowerName.endsWith(".sh") ||
            SH_PATH_REGEX.containsMatchIn(lowerCmd) ||
            lowerCmd.contains("om_shell_init") ||
            lowerCmd.startsWith("/system/bin/sh") ||
            lowerCmd.startsWith("/bin/sh")
    }

    private fun readShellDetailsBatch(pids: List<Int>): Map<Int, ShellProcessDetails> {
        val map = HashMap<Int, ShellProcessDetails>()
        if (pids.isEmpty()) return map

        if (isRootGranted() || isShizukuReady()) {
            val pidListStr = pids.joinToString(" ")
            val script = buildString {
                append("for p in ").append(pidListStr).append("; do ")
                append("[ -d /proc/\$p ] || continue; ")
                append("cmd=\$(tr '\\0' ' ' < /proc/\$p/cmdline 2>/dev/null); ")
                append("cwd=\$(readlink /proc/\$p/cwd 2>/dev/null); ")
                append("envp=\$(tr '\\0' '\\n' < /proc/\$p/environ 2>/dev/null | grep -m1 '^OM_ACTIVE_SCRIPT_PATH='); ")
                append("fdp=\$(ls -l /proc/\$p/fd 2>/dev/null | grep -m1 '\\.sh\$'); ")
                append("echo \"OMSH|\$p|\$cwd|\${envp#OM_ACTIVE_SCRIPT_PATH=}|\$cmd\"; ")
                append("[ -n \"\$fdp\" ] && echo \"OMFD|\$p|\$fdp\"; ")
                append("done")
            }
            val lines = if (isRootGranted()) {
                try { rootOut(script) } catch (_: Throwable) { emptyList() }
            } else {
                try {
                    val res = ShizukuShell.exec(script)
                    if (res.isSuccess) res.out.lines() else emptyList()
                } catch (_: Throwable) { emptyList() }
            }
            for (line in lines) {
                if (line.startsWith("OMSH|")) {
                    val parts = line.split('|', limit = 5)
                    if (parts.size == 5) {
                        val pid = parts[1].toIntOrNull() ?: continue
                        map[pid] = ShellProcessDetails(
                            cmdline = parts[4].trim(),
                            cwd = parts[2].trim(),
                            environScript = parts[3].trim(),
                            fdScript = map[pid]?.fdScript ?: ""
                        )
                    }
                } else if (line.startsWith("OMFD|")) {
                    val parts = line.split('|', limit = 3)
                    if (parts.size == 3) {
                        val pid = parts[1].toIntOrNull() ?: continue
                        val arrowIdx = parts[2].indexOf("->")
                        val fdTarget = if (arrowIdx >= 0) parts[2].substring(arrowIdx + 2).trim() else ""
                        if (fdTarget.endsWith(".sh", ignoreCase = true)) {
                            val cur = map[pid] ?: ShellProcessDetails()
                            map[pid] = cur.copy(fdScript = fdTarget)
                        }
                    }
                }
            }
            return map
        }

        // Unprivileged fallback: read accessible /proc/$pid files directly
        for (pid in pids) {
            try {
                val cmdFile = File("/proc/$pid/cmdline")
                val cmd = if (cmdFile.canRead()) cmdFile.readText().replace('\u0000', ' ').trim() else ""
                val cwd = try { File("/proc/$pid/cwd").canonicalPath } catch (_: Throwable) { "" }
                if (cmd.isNotEmpty() || cwd.isNotEmpty()) {
                    map[pid] = ShellProcessDetails(cmdline = cmd, cwd = cwd)
                }
            } catch (_: Throwable) {}
        }
        return map
    }

    private fun resolveScriptPath(
        pid: Int,
        ppid: Int,
        processName: String,
        cmdline: String,
        shellInfo: ShellProcessDetails?,
        exeTarget: String?
    ): String {
        val cdDir = CD_PATH_REGEX.find(cmdline)?.groupValues?.getOrNull(1)?.trim()
        val baseDir = when {
            !cdDir.isNullOrEmpty() -> cdDir
            shellInfo != null && shellInfo.cwd.isNotEmpty() -> shellInfo.cwd
            else -> ""
        }

        // 1. Prefer explicit *.sh script argument from cmdline (ignoring wrapper init script om_shell_init.sh)
        val matches = SH_PATH_REGEX.findAll(cmdline).map { it.groupValues[1] }.toList()
        val explicitSh = matches.lastOrNull { !it.endsWith("om_shell_init.sh", ignoreCase = true) }
        if (!explicitSh.isNullOrEmpty()) {
            return if (explicitSh.startsWith("/")) {
                explicitSh
            } else if (baseDir.isNotEmpty()) {
                try {
                    File(baseDir, explicitSh).canonicalPath
                } catch (_: Throwable) {
                    "$baseDir/${explicitSh.removePrefix("./")}"
                }
            } else {
                explicitSh
            }
        }

        // 2. Open descriptor pointing to a .sh file
        if (shellInfo != null && shellInfo.fdScript.endsWith(".sh", ignoreCase = true)) {
            return shellInfo.fdScript
        }

        // 3. Environment variable exported by OpenManager's TerminalExpansionManager
        if (shellInfo != null && shellInfo.environScript.isNotEmpty() &&
            !shellInfo.environScript.endsWith("om_shell_init.sh", ignoreCase = true)
        ) {
            val envPath = shellInfo.environScript
            if (envPath.endsWith(".sh", ignoreCase = true) || File(envPath).isFile) {
                return envPath
            }
        }

        // 4. Match active script in ScriptExecutionManager
        if (ScriptExecutionManager.isRunning()) {
            val activePid = ScriptExecutionManager.activePid
            val activePath = ScriptExecutionManager.activeScriptPath
            if ((pid == activePid || ppid == activePid) && !activePath.isNullOrBlank()) {
                return activePath
            }
        }

        // 5. Generic shell session fallback (show shell path + working directory)
        val shellExe = exeTarget?.takeIf { it.isNotEmpty() } ?: when {
            processName.startsWith("/") -> processName
            baseDir.isNotEmpty() -> "/system/bin/${processName.substringAfterLast('/')}"
            else -> ""
        }
        return if (baseDir.isNotEmpty() && shellExe.isNotEmpty()) {
            "$shellExe ($baseDir)"
        } else {
            shellExe.ifEmpty { baseDir }
        }
    }

    private fun readProcExeTargetsBatch(pids: Collection<Int>?): Map<Int, String> {
        val map = HashMap<Int, String>()
        try {
            val files = if (pids == null) "/proc/[0-9]*/exe" else pids.joinToString(" ") { "/proc/$it/exe" }
            val lines = rootOut("ls -l $files 2>/dev/null")
            for (line in lines) {
                val arrowIdx = line.indexOf("->")
                if (arrowIdx <= 0) continue
                val left = line.substring(0, arrowIdx)
                val target = line.substring(arrowIdx + 2).trim()
                val procMatch = Regex("""/proc/(\d+)/exe""").find(left) ?: continue
                val pid = procMatch.groupValues[1].toIntOrNull() ?: continue
                if (target.isNotEmpty()) {
                    map[pid] = target
                }
            }
        } catch (_: Throwable) {}
        return map
    }

    private val SHELL_NAMES = setOf("sh", "bash", "ash", "mksh", "zsh", "dash", "ksh")

    private fun detectExecutableType(
        pid: Int,
        processName: String,
        cmdline: String,
        isApp: Boolean,
        exeTarget: String?
    ): Pair<ExecutableType, String> {
        if (isApp) return ExecutableType.APP to ""

        val lowerName = processName.substringAfterLast('/').lowercase()
        val lowerCmd = cmdline.lowercase()

        // 1. Shell scripts (.sh or shell interpreter running a script)
        if (lowerName in SHELL_NAMES ||
            lowerName.endsWith(".sh") ||
            SH_PATH_REGEX.containsMatchIn(lowerCmd) ||
            lowerCmd.startsWith("/system/bin/sh") ||
            lowerCmd.startsWith("/bin/sh")
        ) {
            return ExecutableType.SHELL_SCRIPT to "Shell"
        }

        // Kernel threads (usually bracketed or no binary path)
        if (processName.startsWith("kworker") ||
            processName.startsWith("ksoftirqd") ||
            processName.startsWith("kswapd") ||
            processName.startsWith("migration") ||
            processName.startsWith("rcu_") ||
            processName == "kthreadd"
        ) {
            return ExecutableType.SYSTEM_DAEMON to ""
        }

        // 2. Inspect ELF header from exeTarget, /proc/$pid/exe, or executable path
        val candidatePaths = mutableListOf<String>()
        if (!exeTarget.isNullOrEmpty() && !exeTarget.contains("app_process")) {
            candidatePaths.add(exeTarget)
        }
        if (processName.startsWith("/")) {
            candidatePaths.add(processName.substringBefore(' '))
        } else {
            val firstArg = cmdline.substringBefore(' ').trim()
            if (firstArg.startsWith("/")) candidatePaths.add(firstArg)
            candidatePaths.add("/system/bin/$lowerName")
            candidatePaths.add("/vendor/bin/$lowerName")
            candidatePaths.add("/data/local/tmp/$lowerName")
        }
        candidatePaths.add("/proc/$pid/exe")

        for (pathStr in candidatePaths) {
            val elfInfo = readElfHeaderQuick(pathStr)
            if (elfInfo != null) return elfInfo
        }

        // 3. Fallback: if it's a native binary path or non-Java daemon (not app_process / zygote)
        val targetOrName = exeTarget ?: processName
        val isNativePath = targetOrName.startsWith("/") ||
            cmdline.startsWith("/system/bin/") ||
            cmdline.startsWith("/vendor/bin/") ||
            cmdline.startsWith("/apex/") ||
            cmdline.startsWith("/data/local/tmp/") ||
            cmdline.startsWith("/data/adb/")
        if (isNativePath && !targetOrName.contains("app_process") && !lowerName.contains("zygote")) {
            return ExecutableType.ELF_GENERIC to ""
        }

        return ExecutableType.SYSTEM_DAEMON to ""
    }

    /** ELF headers by path: binaries do not change while listed, ~600 natives on each refresh. */
    private val elfCache = object : LinkedHashMap<String, Pair<ExecutableType, String>?>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<ExecutableType, String>?>?) =
            size > 2048
    }

    private fun readElfHeaderQuick(pathStr: String): Pair<ExecutableType, String>? {
        // /proc/<pid>/exe changes with the pid: not cached.
        if (pathStr.startsWith("/proc/")) return readElfHeaderUncached(pathStr)
        synchronized(elfCache) {
            if (elfCache.containsKey(pathStr)) return elfCache[pathStr]
        }
        val value = readElfHeaderUncached(pathStr)
        synchronized(elfCache) { elfCache[pathStr] = value }
        return value
    }

    private fun readElfHeaderUncached(pathStr: String): Pair<ExecutableType, String>? {
        return try {
            val file = File(pathStr)
            if (!file.exists() || !file.canRead()) return null
            val header = ByteArray(20)
            val read = file.inputStream().use { it.read(header) }
            if (read < 20) return null
            if (header[0] != 0x7F.toByte() ||
                header[1] != 'E'.code.toByte() ||
                header[2] != 'L'.code.toByte() ||
                header[3] != 'F'.code.toByte()
            ) {
                return null
            }
            val eiClass = header[4].toInt() // 1 = 32-bit, 2 = 64-bit
            val isLittleEndian = header[5].toInt() == 1
            val b0 = header[18].toInt() and 0xFF
            val b1 = header[19].toInt() and 0xFF
            val machine = if (isLittleEndian) b0 or (b1 shl 8) else (b0 shl 8) or b1
            val arch = when (machine) {
                183 -> "AArch64"
                62 -> "x86_64"
                40 -> "ARM32"
                3 -> "x86"
                243 -> "RISC-V"
                else -> "ELF"
            }
            val type = when (eiClass) {
                2 -> ExecutableType.ELF_64
                1 -> ExecutableType.ELF_32
                else -> ExecutableType.ELF_GENERIC
            }
            type to arch
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Kills a process (and any child processes spawned by a script) by PID using SIGKILL (-9).
     */
    fun killProcess(pid: Int): Boolean {
        if (pid <= 0) return false
        val cmd = "pkill -9 -P $pid 2>/dev/null || true; kill -9 -$pid 2>/dev/null || true; kill -9 $pid"
        if (isRootGranted()) {
            val res = Shell.cmd(cmd).exec()
            return res.isSuccess || !File("/proc/$pid").exists()
        }
        if (isShizukuReady()) {
            // Without root we cannot see other apps' /proc entries, so their absence proves nothing.
            return ShizukuShell.exec(cmd).isSuccess
        }
        return try {
            Process.killProcess(pid)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Force stops an application via am force-stop.
     */
    fun forceStopApp(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        if (isRootGranted()) {
            val res = Shell.cmd("am force-stop ${packageName.escapeShellArg()}").exec()
            return res.isSuccess
        }
        if (isShizukuReady()) {
            val res = ShizukuShell.exec("am force-stop ${packageName.escapeShellArg()}")
            return res.isSuccess
        }
        return false
    }

    /**
     * Merges the processes of each app into one row: the main process (named like the
     * package) represents it, memory and CPU are summed and every pid is kept for actions.
     */
    fun groupProcessesByApp(processes: List<RunningAppModel>): List<RunningAppModel> {
        val result = mutableListOf<RunningAppModel>()
        val groups = LinkedHashMap<String, MutableList<RunningAppModel>>()
        for (p in processes) {
            val pkg = p.packageName
            if (pkg == null || !p.isApp) {
                result += p
            } else {
                groups.getOrPut(pkg) { mutableListOf() } += p
            }
        }
        for ((pkg, members) in groups) {
            if (members.size == 1) {
                result += members[0]
                continue
            }
            val main = members.firstOrNull { it.processName == pkg } ?: members.maxByOrNull { it.memoryBytes }!!
            result += main.copy(
                memoryBytes = members.sumOf { it.memoryBytes },
                memoryIsPss = members.all { it.memoryIsPss },
                cpuPercent = members.sumOf { it.cpuPercent.toDouble() }.toFloat().coerceAtMost(100f),
                state = if (members.any { it.state == "R" }) "R" else main.state,
                processCount = members.size,
                groupPids = members.map { it.pid }
            )
        }
        return result
    }
}
