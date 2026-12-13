/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Closing a tab used to SIGKILL only the shell: `cmd &` jobs (their own process groups) and, under
 * root, the jobs behind su and the sentinel went on running with no tab left to stop them.
 */
class TerminalSessionCleanupTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")

    @Test
    fun theSessionIdIsReadAfterTheLastParenthesis() {
        assertEquals(4242, ScriptExecutionManager.parseSession("4300 (sleep) S 4242 4300 4242 34816 4300 0 0"))
        // A name with spaces and ')' cannot shift the fields.
        assertEquals(77, ScriptExecutionManager.parseSession("90 (a) b (c) R 1 90 77 0 -1"))
        assertEquals(-1, ScriptExecutionManager.parseSession("garbage"))
    }

    @Test
    fun closingATabHangsUpFirstThenSweepsTheSession() {
        val source = File(main, "java/me/zhanghai/android/files/terminal/ScriptExecutionManager.kt").readText()
        val hangUp = source.indexOf("Os.kill(pid, OsConstants.SIGHUP)")
        val sweep = source.indexOf("killSession(pid)")
        assertTrue("hang-up sent", hangUp > 0)
        assertTrue("session swept after the grace time", sweep > hangUp && source.indexOf("delay(HANGUP_GRACE_MS)") in hangUp..sweep)
    }

    @Test
    fun theSentinelPassesTheHangUpOn() {
        val trace = File(main, "../../../native/om-sentinel/src/trace.rs").takeIf { it.isFile }
            ?: File("native/om-sentinel/src/trace.rs")
        val source = trace.readText()
        assertTrue(source.contains("fn hang_up(&self)"))
        assertTrue("SIGHUP is no longer ignored", !source.contains("signal(libc::SIGHUP, libc::SIG_IGN)"))
    }

    @Test
    fun longOutputDoesNotFloodTheMainThread() {
        val source = File(main, "java/com/termux/terminal/TerminalSession.java").readText()
        assertEquals(2, Regex("if \\(!mMainThreadHandler.hasMessages\\(MSG_NEW_INPUT\\)\\) mMainThreadHandler.sendEmptyMessage\\(MSG_NEW_INPUT\\)").findAll(source).count())
    }
}
