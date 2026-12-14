/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.sqlite

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SqliteTableHelperTest {
    @Test
    fun buildFilterClause_escapesWildcardsAcrossColumns() {
        assertNull(SqliteTableHelper.buildFilterClause(listOf("name"), "   "))
        assertNull(SqliteTableHelper.buildFilterClause(emptyList(), "abc"))

        val (clause, args) = SqliteTableHelper.buildFilterClause(
            listOf("a`b", "val"),
            "100%_\\x"
        )!!
        assertEquals(
            "CAST(`a``b` AS TEXT) LIKE ? ESCAPE '\\' OR CAST(`val` AS TEXT) LIKE ? ESCAPE '\\'",
            clause
        )
        assertArrayEquals(arrayOf("%100\\%\\_\\\\x%", "%100\\%\\_\\\\x%"), args)
    }

    @Test
    fun insertUpdateDelete_handleAutoIncrementAndWithoutRowidKeys() {
        val cols = listOf(
            SqliteTableHelper.ColumnInfo("id", "INTEGER", notNull = false, defaultValue = null, pkOrder = 1),
            SqliteTableHelper.ColumnInfo("title", "TEXT", notNull = true, defaultValue = null, pkOrder = 0)
        )
        val (insSql, insArgs) = SqliteTableHelper.buildInsertSql("items", cols, listOf(null, "hello"))
        assertEquals("INSERT INTO `items` (`title`) VALUES (?)", insSql)
        assertArrayEquals(arrayOf<Any?>("hello"), insArgs)

        val (defSql, defArgs) = SqliteTableHelper.buildInsertSql("items", cols.take(1), listOf(null))
        assertEquals("INSERT INTO `items` DEFAULT VALUES", defSql)
        assertEquals(0, defArgs.size)

        val (updSql, updArgs) = SqliteTableHelper.buildUpdateRowSql(
            table = "kv",
            columns = listOf("v"),
            values = listOf("new_val"),
            keyColumns = listOf("`k`"),
            keyValues = arrayOf("pref_1")
        )
        assertEquals("UPDATE `kv` SET `v` = ? WHERE `k` = ?", updSql)
        assertArrayEquals(arrayOf<Any?>("new_val", "pref_1"), updArgs)

        val (delSql, delArgs) = SqliteTableHelper.buildDeleteRowSql(
            table = "kv",
            keyColumns = listOf("`k1`", "`k2`"),
            keyValues = arrayOf(7L, "abc")
        )
        assertEquals("DELETE FROM `kv` WHERE `k1` = ? AND `k2` = ?", delSql)
        assertArrayEquals(arrayOf<Any?>(7L, "abc"), delArgs)
    }

    @Test
    fun csvRoundTrip_preservesQuotesCommasAndEmbeddedNewlines() {
        val row1 = listOf("1", "hello, \"world\"", "line1\nline2", null)
        val csv = "id,msg,note,extra\r\n" + SqliteTableHelper.formatCsvRow(row1) + "\r\n"
        val parsed = SqliteTableHelper.parseCsv("\uFEFF" + csv)
        assertEquals(2, parsed.size)
        assertEquals(listOf("id", "msg", "note", "extra"), parsed[0])
        assertEquals(listOf("1", "hello, \"world\"", "line1\nline2", ""), parsed[1])
    }

    @Test
    fun splitSqlStatements_andWriteDetection_handleCommentsAndStrings() {
        val script = """
            -- comment with ; inside
            SELECT 'a;b' FROM tbl;
            /* multi ; line */
            INSERT INTO tbl(x) VALUES ('semi;colon');
            PRAGMA table_info(`tbl`);
            PRAGMA user_version = 3;
        """.trimIndent()
        val stmts = SqliteTableHelper.splitSqlStatements(script)
        assertEquals(4, stmts.size)
        assertFalse(SqliteTableHelper.isLikelyWriteSql(stmts[0]))
        assertTrue(SqliteTableHelper.isLikelyWriteSql(stmts[1]))
        assertFalse(SqliteTableHelper.isLikelyWriteSql(stmts[2]))
        assertTrue(SqliteTableHelper.isLikelyWriteSql(stmts[3]))
    }

    @Test
    fun buildCreateTableSql_formatsColumnsAndLiterals() {
        val cols = SqliteTableHelper.parseColumnDefinitions("id INTEGER PRIMARY KEY AUTOINCREMENT\n\nname\ntotal REAL DEFAULT 0")
        assertEquals(
            "CREATE TABLE `notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT, `name` TEXT, `total` REAL DEFAULT 0)",
            SqliteTableHelper.buildCreateTableSql("notes", cols)
        )
        assertEquals("NULL", SqliteTableHelper.quoteSqlLiteral(null))
        assertEquals("42", SqliteTableHelper.quoteSqlLiteral(42))
        assertEquals("'it''s'", SqliteTableHelper.quoteSqlLiteral("it's"))
        assertEquals("X'0AFF'", SqliteTableHelper.quoteSqlLiteral(byteArrayOf(0x0A, 0xFF.toByte())))
    }
}
