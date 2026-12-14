/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.sqlite

import java.util.Locale

/**
 * Pure-Kotlin SQL / CSV / filtering helpers for [SqliteViewerActivity]. Kept decoupled from
 * Android framework classes so every escaping, quoting, and parser edge case runs under JVM tests.
 */
object SqliteTableHelper {
    data class ColumnInfo(
        val name: String,
        val type: String,
        val notNull: Boolean,
        val defaultValue: String?,
        val pkOrder: Int
    ) {
        val isAutoIntegerPrimaryKey: Boolean
            get() = pkOrder == 1 && type.trim().uppercase(Locale.ROOT) == "INTEGER"
    }

    @JvmStatic
    fun escapeIdent(name: String): String = "`" + name.replace("`", "``") + "`"

    @JvmStatic
    fun quoteSqlLiteral(value: Any?): String = when (value) {
        null -> "NULL"
        is Number -> value.toString()
        is ByteArray -> buildString(value.size * 2 + 3) {
            append("X'")
            for (b in value) {
                append(HEX_DIGITS[(b.toInt() ushr 4) and 0x0F])
                append(HEX_DIGITS[b.toInt() and 0x0F])
            }
            append('\'')
        }
        else -> "'" + value.toString().replace("'", "''") + "'"
    }

    @JvmStatic
    fun buildFilterClause(columns: List<String>, query: String): Pair<String, Array<String>>? {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || columns.isEmpty()) return null
        val escaped = trimmed
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        val pattern = "%$escaped%"
        val clause = columns.joinToString(" OR ") {
            "CAST(${escapeIdent(it)} AS TEXT) LIKE ? ESCAPE '\\'"
        }
        val args = Array(columns.size) { pattern }
        return clause to args
    }

    @JvmStatic
    fun buildInsertSql(
        table: String,
        columns: List<ColumnInfo>,
        values: List<String?>
    ): Pair<String, Array<Any?>> {
        val colNames = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        for (i in columns.indices) {
            val col = columns[i]
            val v = values.getOrNull(i)
            // Omit an empty single-column INTEGER PRIMARY KEY so SQLite assigns the next rowid.
            if (v == null && col.isAutoIntegerPrimaryKey) continue
            colNames.add(escapeIdent(col.name))
            args.add(v)
        }
        val escapedTable = escapeIdent(table)
        if (colNames.isEmpty()) {
            return "INSERT INTO $escapedTable DEFAULT VALUES" to emptyArray()
        }
        val placeholders = colNames.joinToString(", ") { "?" }
        val sql = "INSERT INTO $escapedTable (${colNames.joinToString(", ")}) VALUES ($placeholders)"
        return sql to args.toTypedArray()
    }

    @JvmStatic
    fun buildUpdateRowSql(
        table: String,
        columns: List<String>,
        values: List<String?>,
        keyColumns: List<String>,
        keyValues: Array<Any?>
    ): Pair<String, Array<Any?>> {
        require(columns.isNotEmpty()) { "At least one column required for update" }
        require(columns.size == values.size) { "Columns/values size mismatch" }
        require(keyColumns.isNotEmpty() && keyColumns.size == keyValues.size) { "Row key required" }
        val setClause = columns.joinToString(", ") { "${escapeIdent(it)} = ?" }
        val whereClause = keyColumns.joinToString(" AND ") { "$it = ?" }
        val sql = "UPDATE ${escapeIdent(table)} SET $setClause WHERE $whereClause"
        val args = arrayOfNulls<Any?>(values.size + keyValues.size)
        for (i in values.indices) args[i] = values[i]
        for (i in keyValues.indices) args[values.size + i] = keyValues[i]
        return sql to args
    }

    @JvmStatic
    fun buildDeleteRowSql(
        table: String,
        keyColumns: List<String>,
        keyValues: Array<Any?>
    ): Pair<String, Array<Any?>> {
        require(keyColumns.isNotEmpty() && keyColumns.size == keyValues.size) { "Row key required" }
        val whereClause = keyColumns.joinToString(" AND ") { "$it = ?" }
        val sql = "DELETE FROM ${escapeIdent(table)} WHERE $whereClause"
        return sql to keyValues.copyOf()
    }

    @JvmStatic
    fun buildCreateTableSql(tableName: String, columns: List<Pair<String, String>>): String {
        val cleanName = tableName.trim()
        require(cleanName.isNotEmpty()) { "Table name required" }
        val defs = columns.mapNotNull { (col, typeSpec) ->
            val c = col.trim()
            if (c.isEmpty()) return@mapNotNull null
            val t = typeSpec.trim().ifEmpty { "TEXT" }
            "${escapeIdent(c)} $t"
        }
        require(defs.isNotEmpty()) { "At least one column required" }
        return "CREATE TABLE ${escapeIdent(cleanName)} (${defs.joinToString(", ")})"
    }

    /**
     * Parses free-form lines such as `id INTEGER PRIMARY KEY AUTOINCREMENT` or `name TEXT NOT NULL`.
     */
    @JvmStatic
    fun parseColumnDefinitions(raw: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (line in raw.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val parts = trimmed.split(Regex("\\s+"), limit = 2)
            val name = parts[0]
            val typeSpec = parts.getOrElse(1) { "TEXT" }.ifBlank { "TEXT" }
            out.add(name to typeSpec)
        }
        return out
    }

    @JvmStatic
    fun formatCsvCell(value: String?): String {
        if (value == null) return ""
        val needsQuote = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuote) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    @JvmStatic
    fun formatCsvRow(cells: List<String?>): String =
        cells.joinToString(",") { formatCsvCell(it) }

    /**
     * RFC 4180 CSV parser supporting quoted fields, escaped `""` quotes, CRLF/LF newlines,
     * and embedded newlines inside quotes. Strips a leading UTF-8 BOM if present.
     */
    @JvmStatic
    fun parseCsv(rawText: String): List<List<String>> {
        val text = if (rawText.startsWith('\uFEFF')) rawText.substring(1) else rawText
        if (text.isEmpty()) return emptyList()
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        row.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        row.add(field.toString())
                        field.setLength(0)
                        rows.add(row)
                        row = mutableListOf()
                    }
                    '\n' -> {
                        row.add(field.toString())
                        field.setLength(0)
                        rows.add(row)
                        row = mutableListOf()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            rows.add(row)
        }
        return rows
    }

    /**
     * Splits SQL scripts cleanly into top-level statements while respecting quoted literals,
     * backtick/bracket/double-quote identifiers, `--` line comments, and `/* ... */` blocks.
     */
    @JvmStatic
    fun splitSqlStatements(sql: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        val n = sql.length
        while (i < n) {
            val ch = sql[i]
            // Line comment --
            if (ch == '-' && i + 1 < n && sql[i + 1] == '-') {
                while (i < n && sql[i] != '\n') i++
                continue
            }
            // Block comment /* ... */
            if (ch == '/' && i + 1 < n && sql[i + 1] == '*') {
                i += 2
                while (i + 1 < n && !(sql[i] == '*' && sql[i + 1] == '/')) i++
                i = minOf(n, i + 2)
                current.append(' ')
                continue
            }
            // Single/double/backtick quoted sections
            if (ch == '\'' || ch == '"' || ch == '`') {
                val quote = ch
                current.append(ch)
                i++
                while (i < n) {
                    val qch = sql[i]
                    current.append(qch)
                    if (qch == quote) {
                        if (i + 1 < n && sql[i + 1] == quote) {
                            current.append(quote)
                            i += 2
                            continue
                        }
                        i++
                        break
                    }
                    i++
                }
                continue
            }
            if (ch == ';') {
                val stmt = current.toString().trim()
                if (stmt.isNotEmpty()) out.add(stmt)
                current.setLength(0)
            } else {
                current.append(ch)
            }
            i++
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    @JvmStatic
    fun isLikelyWriteSql(statement: String): Boolean {
        val cleaned = statement.trimStart()
        val upper = cleaned.uppercase(Locale.ROOT)
        if (upper.startsWith("SELECT") || upper.startsWith("EXPLAIN")) return false
        if (upper.startsWith("PRAGMA")) {
            // PRAGMA name = val modifies settings; bare PRAGMA table_info(...) is read-only.
            return '=' in cleaned
        }
        if (upper.startsWith("WITH")) {
            val upperTokens = Regex("\\b(INSERT|UPDATE|DELETE|REPLACE)\\b")
            return upperTokens.containsMatchIn(upper)
        }
        return true
    }

    private val HEX_DIGITS = "0123456789ABCDEF".toCharArray()
}
