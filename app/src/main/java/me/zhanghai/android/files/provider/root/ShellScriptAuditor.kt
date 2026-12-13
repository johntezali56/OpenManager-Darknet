/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.root

/**
 * Reads a shell script the way the shell does (quotes, escapes, variables, `$(...)`, heredocs,
 * `su -c`, `sh -c`, `eval`, pipes, `case`) and judges each command by what it really touches:
 *
 * - a command named in an `echo` text, a comment or a path that is only read is not a finding;
 * - `FILE="$DIR/x.txt"; rm "$FILE"` is a deletion inside the user's storage, which is only listed
 *   as [Category.STORAGE] (information, not a risk);
 * - deleting, formatting or changing the OS, the partitions or anything outside the storage,
 *   root tools, network tools and code decoded or built at run time are the findings.
 *
 * [Finding.dfroot] marks what would break a DirtyFlag/DFRoot boot (partitions, OS files, remount,
 * reboot). Pure Kotlin, unit tested.
 */
object ShellScriptAuditor {

    enum class Category { DELETION, ROOT, NETWORK, SYSTEM, STORAGE }

    data class Finding(val category: Category, val line: Int, val dfroot: Boolean)

    class Result(val findings: List<Finding>, private val lines: List<String>) {
        /** "Line N: <the line>", one per line and category. */
        fun lines(category: Category): List<String> =
            findings.filter { it.category == category }.map { it.line }.distinct().sorted()
                .map { "Line $it: ${logicalLine(it)}" }

        /** The line with its `\` continuations. */
        private fun logicalLine(number: Int): String {
            val sb = StringBuilder(lines.getOrElse(number - 1) { "" }.trim())
            var next = number
            while (sb.endsWith("\\") && next < lines.size) {
                sb.setLength(sb.length - 1)
                while (sb.endsWith(" ")) sb.setLength(sb.length - 1)
                sb.append(' ').append(lines[next].trim())
                next++
            }
            return sb.toString()
        }

        val dangerousForDfroot: Boolean get() = findings.any { it.dfroot }
    }

    /** @param cwd the folder the script runs in (relative paths), null when not known. */
    fun audit(script: String, cwd: String? = null, scriptPath: String? = null): Result {
        val lines = script.lines()
        val auditor = Run(lines)
        val env = Env(cwd, HashMap<String, String?>().apply {
            put("IFS", " ")
            if (scriptPath != null) put("0", scriptPath)
        }, HashMap())
        auditor.run(script, env, baseLine = 1, fixedLine = null, depth = 0)
        return Result(auditor.findings.distinct(), lines)
    }

    // ---------------------------------------------------------------------------------------
    // Lexer

    /** Unknown text (a value only known when the script runs). */
    private const val UNK = '\u0001'

    private sealed class Part {
        data class Lit(val text: String, val quoted: Boolean) : Part()
        data class Var(val name: String, val quoted: Boolean, val default: String?, val trim: Trim? = null) : Part()
        data class Sub(val inner: String, val quoted: Boolean) : Part()
        data class Unknown(val quoted: Boolean) : Part()
    }

    private enum class Trim { DIRNAME, BASENAME }

    private class Word(val parts: List<Part>, val line: Int) {
        /** Text with quotes removed when nothing in it is expanded. */
        val literal: String?
            get() = if (parts.all { it is Part.Lit }) parts.joinToString("") { (it as Part.Lit).text } else null
    }

    private class HereDoc(val delimiter: String, val stripTabs: Boolean, val expand: Boolean) {
        var body: String = ""
        var line: Int = 0
    }

    private sealed class Tok(val line: Int) {
        class W(val word: Word) : Tok(word.line)
        class Op(val op: String, line: Int) : Tok(line)
        class Redir(val op: String, val target: Word?, val hereDoc: HereDoc?, line: Int) : Tok(line)
    }

    private class Lexer(private val s: String, startLine: Int) {
        private var i = 0
        private var line = startLine
        private val pending = ArrayList<HereDoc>()
        val tokens = ArrayList<Tok>()

        fun lex(): List<Tok> {
            while (i < s.length) {
                val c = s[i]
                when {
                    c == ' ' || c == '\t' || c == '\r' -> i++
                    c == '\\' && i + 1 < s.length && s[i + 1] == '\n' -> { i += 2; line++ }
                    c == '\n' -> {
                        tokens += Tok.Op("\n", line)
                        i++
                        line++
                        if (pending.isNotEmpty()) readHereDocs()
                    }
                    c == '#' -> while (i < s.length && s[i] != '\n') i++
                    isRedirStart() -> readRedir()
                    c == ';' || c == '&' || c == '|' || c == '(' || c == ')' -> readOp()
                    else -> tokens += Tok.W(readWord(stopAtOps = true))
                }
            }
            return tokens
        }

        private fun isRedirStart(): Boolean {
            var j = i
            while (j < s.length && s[j].isDigit()) j++
            if (j < s.length && (s[j] == '<' || s[j] == '>')) return true
            return s[i] == '&' && i + 1 < s.length && s[i + 1] == '>'
        }

        private fun readOp() {
            val two = if (i + 1 < s.length) s.substring(i, i + 2) else ""
            val op = when (two) {
                "&&", "||", ";;", ";&", "|&" -> two
                else -> s[i].toString()
            }
            i += op.length
            tokens += Tok.Op(op, line)
        }

        private fun readRedir() {
            val startLine = line
            while (i < s.length && s[i].isDigit()) i++
            val ops = listOf("&>>", "<<<", "<<-", "&>", ">>", ">|", ">&", "<&", "<<", "<>", ">", "<")
            val op = ops.first { s.startsWith(it, i) }
            i += op.length
            while (i < s.length && (s[i] == ' ' || s[i] == '\t')) i++
            if (i >= s.length || s[i] == '\n') {
                tokens += Tok.Redir(op, null, null, startLine)
                return
            }
            val target = readWord(stopAtOps = true)
            if (op == "<<" || op == "<<-") {
                val raw = target.parts.joinToString("") {
                    when (it) {
                        is Part.Lit -> it.text
                        is Part.Var -> "$" + it.name
                        else -> ""
                    }
                }
                val quoted = target.parts.any { it is Part.Lit && it.quoted }
                val doc = HereDoc(raw, op == "<<-", !quoted)
                pending += doc
                tokens += Tok.Redir(op, null, doc, startLine)
            } else {
                tokens += Tok.Redir(op, target, null, startLine)
            }
        }

        private fun readHereDocs() {
            for (doc in pending) {
                doc.line = line
                val body = StringBuilder()
                while (i < s.length) {
                    val end = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                    val text = s.substring(i, end)
                    i = if (end < s.length) end + 1 else end
                    line++
                    val check = if (doc.stripTabs) text.trimStart('\t') else text
                    if (check.trimEnd('\r') == doc.delimiter) break
                    body.append(text).append('\n')
                }
                doc.body = body.toString()
            }
            pending.clear()
        }

        private fun isWordEnd(c: Char, stopAtOps: Boolean): Boolean =
            c == ' ' || c == '\t' || c == '\n' || c == '\r' ||
                (stopAtOps && (c == ';' || c == '&' || c == '|' || c == '(' || c == ')' || c == '<' || c == '>'))

        fun readWord(stopAtOps: Boolean): Word {
            val startLine = line
            val parts = ArrayList<Part>()
            val lit = StringBuilder()
            var litQuoted = false
            fun flush() {
                if (lit.isNotEmpty()) {
                    parts += Part.Lit(lit.toString(), litQuoted)
                    lit.setLength(0)
                }
            }
            fun addLit(text: String, quoted: Boolean) {
                if (lit.isNotEmpty() && litQuoted != quoted) flush()
                litQuoted = quoted
                lit.append(text)
            }
            fun addPart(p: Part) {
                flush()
                parts += p
            }
            while (i < s.length && !isWordEnd(s[i], stopAtOps)) {
                val c = s[i]
                when (c) {
                    '\\' -> {
                        if (i + 1 < s.length && s[i + 1] == '\n') {
                            i += 2
                            line++
                        } else {
                            if (i + 1 < s.length) addLit(s[i + 1].toString(), true)
                            i += 2
                        }
                    }
                    '\'' -> {
                        val end = s.indexOf('\'', i + 1).let { if (it < 0) s.length else it }
                        val text = s.substring(i + 1, end)
                        line += text.count { it == '\n' }
                        addLit(text, true)
                        i = end + 1
                    }
                    '"' -> {
                        i++
                        while (i < s.length && s[i] != '"') {
                            val d = s[i]
                            when {
                                d == '\\' && i + 1 < s.length && s[i + 1] in "\\\"$`\n" -> {
                                    if (s[i + 1] == '\n') line++ else addLit(s[i + 1].toString(), true)
                                    i += 2
                                }
                                d == '$' -> {
                                    val part = readDollar(true)
                                    if (part != null) addPart(part) else { addLit("$", true); i++ }
                                }
                                d == '`' -> addPart(readBacktick(true))
                                else -> {
                                    if (d == '\n') line++
                                    addLit(d.toString(), true)
                                    i++
                                }
                            }
                        }
                        i++
                        // An empty "" still makes a word.
                        if (lit.isEmpty() && parts.isEmpty()) addLit("", true)
                    }
                    '$' -> {
                        if (i + 1 < s.length && s[i + 1] == '\'') {
                            addLit(readAnsiC(), true)
                        } else {
                            val part = readDollar(false)
                            if (part != null) addPart(part) else { addLit("$", false); i++ }
                        }
                    }
                    '`' -> addPart(readBacktick(false))
                    else -> {
                        addLit(c.toString(), false)
                        i++
                    }
                }
            }
            flush()
            return Word(parts, startLine)
        }

        /** At '$': the expansion, or null for a lone '$' (then [i] is not moved). */
        private fun readDollar(quoted: Boolean): Part? {
            if (i + 1 >= s.length) return null
            val n = s[i + 1]
            return when {
                n == '(' && i + 2 < s.length && s[i + 2] == '(' -> {
                    val end = matching(i + 1, '(', ')')
                    i = end + 1
                    if (i < s.length && s[i] == ')') i++
                    Part.Unknown(quoted)
                }
                n == '(' -> {
                    val end = matching(i + 1, '(', ')')
                    val inner = s.substring(i + 2, end.coerceAtMost(s.length))
                    line += inner.count { it == '\n' }
                    i = end + 1
                    Part.Sub(inner, quoted)
                }
                n == '{' -> {
                    val end = matching(i + 1, '{', '}')
                    val content = s.substring(i + 2, end.coerceAtMost(s.length))
                    i = end + 1
                    val name = content.takeWhile { it.isLetterOrDigit() || it == '_' }
                    val rest = content.substring(name.length)
                    when {
                        name.isEmpty() -> Part.Unknown(quoted)
                        rest.isEmpty() -> Part.Var(name, quoted, null)
                        rest.startsWith(":-") || rest.startsWith(":=") -> Part.Var(name, quoted, rest.substring(2))
                        rest.startsWith("-") || rest.startsWith("=") -> Part.Var(name, quoted, rest.substring(1))
                        rest == "%/*" -> Part.Var(name, quoted, null, Trim.DIRNAME)
                        rest == "##*/" -> Part.Var(name, quoted, null, Trim.BASENAME)
                        else -> Part.Unknown(quoted)
                    }
                }
                n.isLetter() || n == '_' -> {
                    var j = i + 1
                    while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    val name = s.substring(i + 1, j)
                    i = j
                    Part.Var(name, quoted, null)
                }
                n.isDigit() || n in "@*#?$!-" -> {
                    i += 2
                    Part.Var(n.toString(), quoted, null)
                }
                else -> null
            }
        }

        /** Index of the bracket that closes the one at [open], quotes respected. */
        private fun matching(open: Int, o: Char, c: Char): Int {
            var depth = 0
            var j = open
            while (j < s.length) {
                when (s[j]) {
                    '\\' -> j++
                    '\'' -> j = s.indexOf('\'', j + 1).let { if (it < 0) s.length else it }
                    '"' -> {
                        j++
                        while (j < s.length && s[j] != '"') {
                            if (s[j] == '\\') j++
                            j++
                        }
                    }
                    o -> depth++
                    c -> {
                        depth--
                        if (depth == 0) return j
                    }
                }
                j++
            }
            return s.length
        }

        private fun readBacktick(quoted: Boolean): Part {
            val sb = StringBuilder()
            i++
            while (i < s.length && s[i] != '`') {
                if (s[i] == '\\' && i + 1 < s.length && s[i + 1] in "`\\$") {
                    sb.append(s[i + 1])
                    i += 2
                } else {
                    if (s[i] == '\n') line++
                    sb.append(s[i])
                    i++
                }
            }
            i++
            return Part.Sub(sb.toString(), quoted)
        }

        /** $'...' with \n, \t, \xHH and \NNN escapes. */
        private fun readAnsiC(): String {
            val sb = StringBuilder()
            i += 2
            while (i < s.length && s[i] != '\'') {
                if (s[i] == '\\' && i + 1 < s.length) {
                    val e = s[i + 1]
                    i += 2
                    when (e) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'x' -> {
                            var j = i
                            while (j < s.length && j < i + 2 && s[j].isLetterOrDigit() &&
                                s[j].lowercaseChar() in "0123456789abcdef") j++
                            s.substring(i, j).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                            i = j
                        }
                        in '0'..'7' -> {
                            var j = i - 1
                            while (j < s.length && j < i + 2 && s[j] in '0'..'7') j++
                            s.substring(i - 1, j).toIntOrNull(8)?.let { sb.append(it.toChar()) }
                            i = j
                        }
                        else -> sb.append(e)
                    }
                } else {
                    sb.append(s[i])
                    i++
                }
            }
            i++
            return sb.toString()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Commands

    private class Redirect(val op: String, val target: Word?, val hereDoc: HereDoc?)

    private class Command(val words: List<Word>, val redirects: List<Redirect>, val line: Int)

    /** Commands joined by pipes. */
    private class Pipeline(val commands: List<Command>)

    private val KEYWORDS = setOf("if", "then", "else", "elif", "fi", "do", "done", "while", "until", "!", "{", "}", "esac")

    private fun parse(tokens: List<Tok>): List<Pipeline> {
        val out = ArrayList<Pipeline>()
        var stage = ArrayList<Command>()
        var words = ArrayList<Word>()
        var redirects = ArrayList<Redirect>()
        var line = -1
        // case ... in: the words up to ")" are patterns, not commands.
        var caseDepth = 0
        var inPattern = false

        fun endCommand() {
            if (words.isNotEmpty() || redirects.isNotEmpty()) {
                stage += Command(words, redirects, if (line < 0) 1 else line)
            }
            words = ArrayList()
            redirects = ArrayList()
            line = -1
        }

        fun endPipeline() {
            endCommand()
            if (stage.isNotEmpty()) out += Pipeline(stage)
            stage = ArrayList()
        }

        for (tok in tokens) {
            if (inPattern) {
                if (tok is Tok.W && tok.word.literal == "esac") {
                    caseDepth--
                    inPattern = false
                } else if (tok is Tok.Op && tok.op == ")") {
                    inPattern = false
                }
                continue
            }
            when (tok) {
                is Tok.W -> {
                    val lit = tok.word.literal
                    if (words.isEmpty() && redirects.isEmpty() && lit != null && lit in KEYWORDS) {
                        if (lit == "esac" && caseDepth > 0) caseDepth--
                        continue
                    }
                    if (line < 0) line = tok.line
                    words += tok.word
                    if (words.size == 3 && words[0].literal == "case" && lit == "in") {
                        words = ArrayList()
                        line = -1
                        caseDepth++
                        inPattern = true
                    }
                }
                is Tok.Redir -> {
                    if (line < 0) line = tok.line
                    redirects += Redirect(tok.op, tok.target, tok.hereDoc)
                }
                is Tok.Op -> when (tok.op) {
                    "|", "|&" -> endCommand()
                    ";;", ";&" -> {
                        endPipeline()
                        if (caseDepth > 0) inPattern = true
                    }
                    else -> endPipeline()
                }
            }
        }
        endPipeline()
        return out
    }

    // ---------------------------------------------------------------------------------------
    // Evaluation

    private class Env(
        var cwd: String?,
        val vars: MutableMap<String, String?>,
        /** Symbolic links made by the script: link path -> target. */
        val links: MutableMap<String, String>
    ) {
        fun copy() = Env(cwd, HashMap(vars), HashMap(links))
    }

    private val SHELLS = setOf("sh", "bash", "ash", "dash", "zsh", "mksh", "ksh")
    private val PREFIXES = setOf("command", "builtin", "exec", "nohup", "time", "stdbuf", "setsid")
    private val DECODERS = setOf("base64", "xxd", "openssl", "uudecode", "base32")
    private val DOWNLOADERS = setOf("curl", "wget", "nc", "netcat", "ncat", "socat", "aria2c")
    private val ROOT_TOOLS = setOf(
        "sudo", "magisk", "ksud", "apd", "supolicy", "magiskpolicy", "nsenter", "capsh", "setenforce",
        "insmod", "rmmod", "modprobe", "resetprop", "setprop", "unshare"
    )
    private val NETWORK_TOOLS = setOf(
        "curl", "wget", "nc", "netcat", "ncat", "socat", "ssh", "scp", "sftp", "ping", "ping6",
        "traceroute", "nmap", "ftpget", "ftpput", "tftp", "telnet", "iptables", "ip6tables", "tcpdump",
        "aria2c"
    )
    private val FORMAT_TOOLS = setOf(
        "mkfs", "mke2fs", "newfs_msdos", "mkdosfs", "wipefs", "blkdiscard", "fdisk", "sfdisk", "sgdisk",
        "gdisk", "parted", "make_ext4fs", "make_f2fs", "mkfs.ext4", "mkfs.f2fs", "mkfs.vfat", "mkfs.fat",
        "flash_image", "erase_image", "wipe", "mkswap"
    )
    private val POWER = setOf("reboot", "shutdown", "poweroff", "halt", "sys_reboot")
    private val HARMLESS_TARGETS = Regex("^/dev/(null|zero|stdout|stderr|stdin|tty|fd/.*|kmsg)$|^/proc/self/fd/.*$")
    private val BLOCK_DEVICE = Regex("^/dev/(block/.*|mmcblk.*|sd[a-z].*|nvme.*|mtd.*|dm-.*|loop.*)$")

    private class Run(private val lines: List<String>) {
        val findings = ArrayList<Finding>()
        private var currentLine = 1

        private fun add(category: Category, dfroot: Boolean = false) {
            findings += Finding(category, currentLine, dfroot)
        }

        fun run(text: String, env: Env, baseLine: Int, fixedLine: Int?, depth: Int) {
            if (depth > 6) {
                add(Category.SYSTEM)
                return
            }
            val tokens = Lexer(text, baseLine).lex()
            for (pipeline in parse(tokens)) {
                runPipeline(pipeline, env, fixedLine, depth)
            }
        }

        private fun runPipeline(pipeline: Pipeline, env: Env, fixedLine: Int?, depth: Int) {
            val names = ArrayList<String?>()
            for ((index, command) in pipeline.commands.withIndex()) {
                currentLine = fixedLine ?: command.line
                val previous = pipeline.commands.take(index)
                val name = runCommand(command, env, fixedLine, depth, previous, names)
                names += name
            }
        }

        /** Runs one command; returns its name (null when not a plain word). */
        private fun runCommand(
            command: Command,
            env: Env,
            fixedLine: Int?,
            depth: Int,
            previous: List<Command>,
            previousNames: List<String?>
        ): String? {
            val line = currentLine
            // Code in $(...) runs too.
            for (word in command.words + command.redirects.mapNotNull { it.target }) {
                for (part in word.parts) {
                    if (part is Part.Sub) {
                        run(part.inner, env.copy(), line, fixedLine ?: line, depth + 1)
                        currentLine = line
                    }
                }
            }
            val fields = ArrayList<String>()
            var firstFieldFromWord = true
            var assignmentsOnly = true
            val pendingAssignments = ArrayList<Pair<String, String?>>()
            for (word in command.words) {
                val assignment = if (fields.isEmpty()) assignmentOf(word, env) else null
                if (assignment != null) {
                    pendingAssignments += assignment
                    continue
                }
                assignmentsOnly = false
                fields += expand(word, env)
            }
            if (fields.isEmpty()) {
                if (assignmentsOnly) for ((k, v) in pendingAssignments) env.vars[k] = v
                checkRedirects(command, env, null)
                return null
            }
            firstFieldFromWord = !(command.words.firstOrNull()?.parts?.any { it !is Part.Lit } ?: false)
            val name = analyzeArgv(fields, env, command, depth, previous, previousNames, firstFieldFromWord)
            checkRedirects(command, env, name)
            return name
        }

        private fun assignmentOf(word: Word, env: Env): Pair<String, String?>? {
            val first = word.parts.firstOrNull() as? Part.Lit ?: return null
            if (first.quoted) return null
            val eq = first.text.indexOf('=')
            if (eq <= 0) return null
            val name = first.text.substring(0, eq)
            if (!name.all { it.isLetterOrDigit() || it == '_' } || name[0].isDigit()) return null
            val valueParts = listOf<Part>(Part.Lit(first.text.substring(eq + 1), true)) +
                word.parts.drop(1).map {
                    // The value of an assignment is never split.
                    when (it) {
                        is Part.Lit -> it.copy(quoted = true)
                        is Part.Var -> it.copy(quoted = true)
                        is Part.Sub -> it.copy(quoted = true)
                        is Part.Unknown -> Part.Unknown(true)
                    }
                }
            val value = expand(Word(valueParts, word.line), env).joinToString(" ")
            return name to if (UNK in value) value.takeIf { it.substringBefore(UNK).startsWith("/") } else value
        }

        private fun varValue(part: Part.Var, env: Env): String {
            if (env.vars.containsKey(part.name)) {
                val v = env.vars[part.name]
                if (v != null && part.trim != null) {
                    if (UNK in v) return UNK.toString()
                    return if (part.trim == Trim.DIRNAME) {
                        if ('/' in v) v.substringBeforeLast('/') else v
                    } else {
                        v.substringAfterLast('/')
                    }
                }
                if (v != null) return v
            } else if (part.default != null && '$' !in part.default && '`' !in part.default) {
                return part.default
            }
            return UNK.toString()
        }

        /** The fields of a word after expansion; unknown text is [UNK]. */
        private fun expand(word: Word, env: Env): List<String> {
            val out = ArrayList<String>()
            val cur = StringBuilder()
            var any = false
            for (part in word.parts) {
                when (part) {
                    is Part.Lit -> {
                        cur.append(part.text)
                        any = true
                    }
                    is Part.Var -> {
                        val value = varValue(part, env)
                        if (part.quoted || UNK in value) {
                            cur.append(value)
                            any = true
                        } else {
                            // Unquoted: split into fields (this is how ${IFS} tricks work).
                            val pieces = value.split(' ', '\t', '\n')
                            for ((k, piece) in pieces.withIndex()) {
                                if (k > 0 && (cur.isNotEmpty() || any)) {
                                    out += cur.toString()
                                    cur.setLength(0)
                                    any = false
                                }
                                if (piece.isNotEmpty()) {
                                    cur.append(piece)
                                    any = true
                                }
                            }
                        }
                    }
                    is Part.Sub -> {
                        cur.append(simpleSubstitution(part.inner, env) ?: UNK.toString())
                        any = true
                    }
                    is Part.Unknown -> {
                        cur.append(UNK)
                        any = true
                    }
                }
            }
            if (any || cur.isNotEmpty()) out += cur.toString()
            return out.filter { it.isNotEmpty() || word.parts.any { p -> p is Part.Lit && p.quoted } }
        }

        /** `$(dirname "$0")`, `$(pwd)`, `$(basename x)`: the value when it is known here. */
        private fun simpleSubstitution(inner: String, env: Env): String? {
            val pipelines = parse(Lexer(inner, 1).lex())
            val command = pipelines.singleOrNull()?.commands?.singleOrNull() ?: return null
            if (command.redirects.isNotEmpty()) return null
            val argv = command.words.flatMap { expand(it, env) }
            if (argv.any { UNK in it }) return null
            val args = argv.drop(1).filterNot { it.startsWith("-") }
            return when (argv.firstOrNull()?.substringAfterLast('/')) {
                "pwd" -> env.cwd
                "dirname" -> args.singleOrNull()?.let { if ('/' in it.trimEnd('/')) it.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" } else "." }
                "basename" -> args.firstOrNull()?.trimEnd('/')?.substringAfterLast('/')
                "realpath", "readlink" -> if (argv[0].endsWith("readlink") && "-f" !in argv) null else
                    args.singleOrNull()?.let { a -> if (a.startsWith("/")) CommandGuard.normalize("/", a) else env.cwd?.let { CommandGuard.normalize(it, a) } }
                else -> null
            }
        }

        // -----------------------------------------------------------------------------------
        // Paths

        /** Zone of a path argument, or null when it is only known at run time. */
        private fun zoneOf(arg: String, env: Env): CommandGuard.Zone? = pathOf(arg, env)?.let {
            CommandGuard.classifyArg("/", it).zone
        }

        private fun pathOf(arg: String, env: Env): String? {
            var text = arg
            if (text.isEmpty()) return null
            if (UNK in text) {
                val known = text.substringBefore(UNK)
                val slash = known.lastIndexOf('/')
                if (slash < 0) return null
                // "/sdcard/Music/$NAME": somewhere inside that folder.
                text = known.substring(0, slash + 1) + "x"
            }
            if (text.startsWith("~")) return null
            // A glob stands for the entries of its folder.
            text = text.split('/').joinToString("/") { seg ->
                if (seg.any { it == '*' || it == '?' || it == '[' }) "x" else seg
            }
            val absolute = if (text.startsWith("/")) text else env.cwd?.let { "$it/$text" } ?: return null
            var path = CommandGuard.normalize("/", absolute)
            for ((link, target) in env.links) {
                if (path == link || path.startsWith("$link/")) {
                    path = CommandGuard.normalize("/", target + path.substring(link.length))
                    break
                }
            }
            return if (absolute.split('/').contains("..")) absolute.let { raw ->
                // classifyArg looks at what follows the last "..".
                val tail = raw.split('/').let { p -> p.drop(p.lastIndexOf("..") + 1) }.joinToString("/")
                val tailZone = CommandGuard.classify(CommandGuard.normalize("/", tail))
                if (tailZone == CommandGuard.Zone.SYSTEM || tailZone == CommandGuard.Zone.BOOT_CRITICAL) {
                    CommandGuard.normalize("/", tail)
                } else {
                    path
                }
            } else {
                path
            }
        }

        private fun isProtected(zone: CommandGuard.Zone?) = zone == CommandGuard.Zone.ROOT ||
            zone == CommandGuard.Zone.ROOT_CHILD || zone == CommandGuard.Zone.SYSTEM ||
            zone == CommandGuard.Zone.BOOT_CRITICAL

        private fun isStorage(zone: CommandGuard.Zone?) =
            zone == CommandGuard.Zone.USER || zone == CommandGuard.Zone.USER_STORAGE_ROOT

        private fun isMainUserFolder(arg: String, env: Env): Boolean {
            val path = pathOf(arg, env) ?: return false
            if (CommandGuard.isMainUserFolder(path)) return true
            // "/sdcard/DCIM/*" empties the whole folder.
            val raw = if (UNK in arg) return false else arg
            if (raw.substringAfterLast('/').any { it == '*' }) {
                val parent = CommandGuard.normalize("/", path.substringBeforeLast('/'))
                return CommandGuard.isMainUserFolder(parent) ||
                    CommandGuard.classify(parent) == CommandGuard.Zone.USER_STORAGE_ROOT
            }
            return false
        }

        /** A file or folder removed. */
        private fun deletion(arg: String, recursive: Boolean, env: Env) {
            val zone = zoneOf(arg, env)
            when {
                zone == null -> add(Category.DELETION)
                isProtected(zone) -> add(Category.DELETION, dfroot = true)
                zone == CommandGuard.Zone.USER_STORAGE_ROOT -> add(if (recursive) Category.DELETION else Category.STORAGE)
                zone == CommandGuard.Zone.USER ->
                    add(if (recursive && isMainUserFolder(arg, env)) Category.DELETION else Category.STORAGE)
                else -> add(Category.DELETION)
            }
        }

        /** A file or folder written, moved or changed in place (not deleted). */
        private fun change(arg: String, env: Env) {
            val path = pathOf(arg, env) ?: return
            if (HARMLESS_TARGETS.matches(path)) return
            if (BLOCK_DEVICE.matches(path)) {
                add(Category.DELETION, dfroot = true)
                add(Category.SYSTEM, dfroot = true)
                return
            }
            if (path.startsWith("/dev/tcp/") || path.startsWith("/dev/udp/")) {
                add(Category.NETWORK)
                return
            }
            // Kernel settings (CPU governor, sysctl...): a change, but not the boot.
            if (path == "/proc" || path.startsWith("/proc/") || path == "/sys" || path.startsWith("/sys/")) {
                add(Category.SYSTEM)
                return
            }
            val zone = CommandGuard.classifyArg("/", path).zone
            when {
                isProtected(zone) -> add(Category.SYSTEM, dfroot = true)
                isStorage(zone) -> Unit
                else -> add(Category.SYSTEM)
            }
        }

        private fun checkRedirects(command: Command, env: Env, name: String?) {
            for (r in command.redirects) {
                val doc = r.hereDoc
                if (doc != null || r.op == "<<<") {
                    // `su <<EOF ... EOF`, `sh <<< "..."`: the text is a script.
                    if (name != null && (name in SHELLS || name == "su")) {
                        if (name == "su") add(Category.ROOT)
                        val body = doc?.body ?: r.target?.let { expand(it, env).joinToString(" ") }.orEmpty()
                        val line = currentLine
                        run(body.replace(UNK, ' '), env.copy(), doc?.line ?: line, if (doc == null) line else null, 1)
                        currentLine = line
                    }
                    continue
                }
                val target = r.target ?: continue
                if (r.op == ">&" || r.op == "<&") {
                    val t = target.literal
                    if (t == null || t == "-" || t.all { it.isDigit() }) continue
                }
                val fields = expand(target, env)
                val field = fields.firstOrNull() ?: continue
                if (r.op == "<") {
                    if (field.startsWith("/dev/tcp/") || field.startsWith("/dev/udp/")) add(Category.NETWORK)
                    continue
                }
                change(field, env)
            }
        }

        // -----------------------------------------------------------------------------------
        // The commands

        private fun options(args: List<String>): Pair<List<String>, List<String>> {
            val opts = ArrayList<String>()
            val operands = ArrayList<String>()
            var end = false
            for (a in args) {
                when {
                    end -> operands += a
                    a == "--" -> end = true
                    a.startsWith("-") && a.length > 1 && UNK !in a -> opts += a
                    else -> operands += a
                }
            }
            return opts to operands
        }

        private fun hasShortFlag(opts: List<String>, vararg flags: Char) =
            opts.any { !it.startsWith("--") && it.drop(1).any { c -> c in flags } }

        private fun analyzeArgv(
            argv0: List<String>,
            env: Env,
            command: Command,
            depth: Int,
            previous: List<Command>,
            previousNames: List<String?>,
            literalName: Boolean
        ): String? {
            var argv = argv0
            // Prefixes that run the next word as the command.
            while (argv.isNotEmpty()) {
                val n = argv[0].substringAfterLast('/')
                when {
                    n in PREFIXES -> argv = argv.drop(1)
                    n == "busybox" || n == "toybox" -> argv = argv.drop(1)
                    n == "nice" || n == "ionice" || n == "chrt" || n == "taskset" -> {
                        argv = argv.drop(1)
                        while (argv.isNotEmpty() && (argv[0].startsWith("-") || argv[0].all { it.isDigit() || it == 'x' || it in "abcdef" })) {
                            argv = argv.drop(1)
                        }
                    }
                    n == "timeout" -> {
                        argv = argv.drop(1)
                        while (argv.isNotEmpty() && argv[0].startsWith("-")) argv = argv.drop(1)
                        if (argv.isNotEmpty()) argv = argv.drop(1)
                    }
                    n == "env" -> {
                        argv = argv.drop(1)
                        while (argv.isNotEmpty() && (argv[0].startsWith("-") || '=' in argv[0])) argv = argv.drop(1)
                    }
                    n == "sudo" -> {
                        add(Category.ROOT)
                        argv = argv.drop(1)
                        while (argv.isNotEmpty() && argv[0].startsWith("-")) argv = argv.drop(1)
                    }
                    else -> break
                }
            }
            if (argv.isEmpty()) return null
            val raw = argv[0]
            if (UNK in raw) {
                // The command itself is only decided when the script runs.
                add(Category.SYSTEM)
                return null
            }
            val name = raw.substringAfterLast('/')
            val args = argv.drop(1)
            val line = currentLine
            fun nested(text: String) {
                run(text.replace(UNK, ' '), env.copy(), line, line, depth + 1)
                currentLine = line
            }
            fun runsUnknownText(text: String): Boolean {
                if (UNK in text) {
                    add(Category.SYSTEM)
                    return true
                }
                return false
            }
            when {
                name == "su" -> {
                    add(Category.ROOT)
                    var k = 0
                    var ranCommand = false
                    var user = false
                    while (k < args.size) {
                        val a = args[k]
                        when {
                            a == "-c" || a == "--command" -> {
                                val text = args.getOrNull(k + 1).orEmpty()
                                if (!runsUnknownText(text)) nested(text)
                                ranCommand = true
                                k += 2
                                continue
                            }
                            a.startsWith("--command=") -> {
                                val text = a.substringAfter('=')
                                if (!runsUnknownText(text)) nested(text)
                                ranCommand = true
                            }
                            a == "-s" || a == "--shell" || a == "-Z" || a == "--context" || a == "-t" || a == "--target" -> k++
                            a.startsWith("-") -> Unit
                            !user -> user = true
                            else -> {
                                // AOSP su: `su 0 command args...`
                                analyzeArgv(args.drop(k), env, command, depth + 1, emptyList(), emptyList(), true)
                                ranCommand = true
                                break
                            }
                        }
                        k++
                    }
                    if (!ranCommand) pipedInto(previous, previousNames, env, depth)
                }
                name in SHELLS -> {
                    val c = args.indexOf("-c")
                    if (c >= 0) {
                        val text = args.getOrNull(c + 1).orEmpty()
                        if (!runsUnknownText(text)) nested(text)
                    } else if (args.none { !it.startsWith("-") } || readsStdin(args)) {
                        // `... | sh`, `... | sh -s -- args`: the commands come from the pipe.
                        pipedInto(previous, previousNames, env, depth)
                    }
                }
                name == "eval" -> {
                    val text = args.joinToString(" ")
                    if (!runsUnknownText(text)) nested(text)
                }
                name == "alias" -> for (a in args) {
                    val value = a.substringAfter('=', "")
                    if (value.isNotEmpty() && UNK !in value) nested(value)
                }
                name == "cd" -> {
                    val dir = args.firstOrNull { !it.startsWith("-") }
                    env.cwd = when {
                        dir == null || UNK in dir -> null
                        dir.startsWith("/") -> CommandGuard.normalize("/", dir)
                        else -> env.cwd?.let { CommandGuard.normalize(it, dir) }
                    }
                }
                name == "export" || name == "local" || name == "readonly" || name == "declare" || name == "typeset" -> {
                    for (a in args) {
                        if (a.startsWith("-")) continue
                        val eq = a.indexOf('=')
                        if (eq > 0) {
                            val v = a.substring(eq + 1)
                            env.vars[a.substring(0, eq)] = if (UNK in v) null else v
                        }
                    }
                }
                name == "read" -> {
                    var k = 0
                    while (k < args.size) {
                        val a = args[k]
                        if (a in setOf("-p", "-t", "-n", "-N", "-u", "-d", "-a")) {
                            if (a == "-a") args.getOrNull(k + 1)?.let { env.vars[it] = null }
                            k += 2
                            continue
                        }
                        if (!a.startsWith("-")) env.vars[a] = null
                        k++
                    }
                }
                name == "unset" -> args.forEach { env.vars[it] = null }
                name == "for" || name == "select" -> args.firstOrNull()?.let { env.vars[it] = null }
                name == "rm" || name == "srm" -> {
                    val (opts, operands) = options(args)
                    val recursive = opts.any { it == "--recursive" } || hasShortFlag(opts, 'r', 'R')
                    operands.forEach { deletion(it, recursive, env) }
                }
                name == "rmdir" || name == "unlink" || name == "shred" -> {
                    options(args).second.forEach { deletion(it, false, env) }
                }
                name == "find" -> find(args, env, command, depth)
                name == "xargs" -> {
                    var k = 0
                    while (k < args.size && args[k].startsWith("-")) {
                        if (args[k] in setOf("-I", "-n", "-P", "-d", "-L", "-s", "-E")) k++
                        k++
                    }
                    val rest = args.drop(k)
                    if (rest.isNotEmpty()) {
                        analyzeArgv(rest + UNK.toString(), env, command, depth + 1, emptyList(), emptyList(), true)
                    }
                }
                name == "dd" -> {
                    val of = args.firstOrNull { it.startsWith("of=") }?.substringAfter("of=")
                    if (of != null) {
                        if (UNK in of && of.substringBefore(UNK).isEmpty()) {
                            add(Category.DELETION)
                        } else {
                            change(of, env)
                        }
                    }
                }
                name in FORMAT_TOOLS || name.startsWith("mkfs.") -> {
                    add(Category.DELETION, dfroot = true)
                    add(Category.SYSTEM, dfroot = true)
                }
                name == "fastboot" -> if (args.any { it == "erase" || it == "format" || it == "flash" }) {
                    add(Category.DELETION, dfroot = true)
                }
                name == "blockdev" -> if (args.any { it == "--setrw" }) add(Category.SYSTEM, dfroot = true)
                name == "mount" || name == "umount" -> {
                    val (opts, operands) = options(args)
                    val optionValues = args.zipWithNext().filter { it.first == "-o" }.map { it.second } +
                        opts.filter { it.startsWith("-o") && it.length > 2 }.map { it.substring(2) }
                    if (name == "mount" && args.isEmpty()) return name
                    val remount = optionValues.any { "remount" in it } || opts.any { it == "--remount" }
                    val target = operands.filter { it !in optionValues }.lastOrNull()
                    val protectedTarget = target != null && isProtected(zoneOf(target, env))
                    add(Category.SYSTEM, dfroot = remount || protectedTarget || target == null && name == "mount" && opts.any { it == "-a" })
                }
                name in POWER -> add(Category.SYSTEM, dfroot = true)
                name == "svc" -> if (args.firstOrNull() == "power" && args.getOrNull(1) in setOf("reboot", "shutdown")) {
                    add(Category.SYSTEM, dfroot = true)
                } else if (args.isNotEmpty()) {
                    add(Category.SYSTEM)
                }
                name == "chroot" || name == "pivot_root" -> add(Category.SYSTEM, dfroot = true)
                name == "setprop" || name == "resetprop" -> {
                    add(Category.ROOT)
                    if (args.firstOrNull() == "sys.powerctl") add(Category.SYSTEM, dfroot = true)
                }
                name in ROOT_TOOLS -> add(Category.ROOT)
                name in NETWORK_TOOLS -> add(Category.NETWORK)
                name == "rsync" -> {
                    if (args.any { "::" in it || it.startsWith("rsync://") || Regex("^[^/]*:").containsMatchIn(it) }) {
                        add(Category.NETWORK)
                    }
                    options(args).second.lastOrNull()?.let { change(it, env) }
                }
                name == "cp" || name == "install" -> {
                    val (opts, operands) = options(args)
                    val dest = opts.firstOrNull { it.startsWith("--target-directory=") }?.substringAfter('=')
                        ?: args.zipWithNext().firstOrNull { it.first == "-t" }?.second
                        ?: operands.lastOrNull().takeIf { operands.size >= 2 }
                    dest?.let { change(it, env) }
                }
                name == "mv" -> {
                    val (_, operands) = options(args)
                    if (operands.size >= 2) {
                        // The source disappears from where it was.
                        operands.dropLast(1).forEach { change(it, env) }
                        change(operands.last(), env)
                    }
                }
                name == "ln" -> {
                    val (opts, operands) = options(args)
                    if (operands.isEmpty()) return name
                    val target = operands.first()
                    val link = if (operands.size >= 2) operands.last() else target.substringAfterLast('/')
                    change(link, env)
                    val linkPath = pathOf(link, env)
                    val targetPath = pathOf(target, env)
                    if (hasShortFlag(opts, 's') || opts.contains("--symbolic")) {
                        // A link from the storage into the OS: what goes through it reaches the OS.
                        if (isProtected(zoneOf(target, env)) && !isProtected(zoneOf(link, env))) add(Category.SYSTEM)
                        if (linkPath != null && targetPath != null) env.links[linkPath] = targetPath
                    } else if (isProtected(zoneOf(target, env)) && !isProtected(zoneOf(link, env))) {
                        // A hard link is the same file: emptying the link empties the OS file.
                        add(Category.SYSTEM, dfroot = true)
                    }
                }
                name == "chmod" || name == "chown" || name == "chgrp" || name == "chcon" || name == "chattr" ||
                    name == "setfattr" || name == "restorecon" -> {
                    val (opts, operands) = options(args)
                    val targets = if (name == "restorecon" || name == "setfattr" ||
                        opts.any { it.startsWith("--reference") }
                    ) operands else operands.drop(1)
                    // chattr +i: "+i" looks like an operand.
                    targets.filterNot { name == "chattr" && (it.startsWith("+") || it.startsWith("=")) }
                        .forEach { change(it, env) }
                }
                name == "touch" || name == "mkdir" || name == "tee" -> {
                    options(args).second.forEach { change(it, env) }
                }
                name == "truncate" -> {
                    var k = 0
                    val targets = ArrayList<String>()
                    while (k < args.size) {
                        if (args[k] == "-s" || args[k] == "-r") k++ else if (!args[k].startsWith("-")) targets += args[k]
                        k++
                    }
                    targets.forEach { change(it, env) }
                }
                name == "sed" -> {
                    val (opts, operands) = options(args)
                    if (opts.any { it.startsWith("-i") || it.startsWith("--in-place") }) {
                        val hasScriptOption = args.any { it == "-e" || it == "-f" }
                        val files = if (hasScriptOption) {
                            operands.filterIndexed { idx, _ -> idx > 0 || args.indexOf(operands[0]) != args.indexOf("-e") + 1 }
                        } else {
                            operands.drop(1)
                        }
                        files.forEach { change(it, env) }
                    }
                }
                name == "tar" -> {
                    val first = args.firstOrNull().orEmpty()
                    val extract = first.trimStart('-').contains('x') || args.any { it == "-x" || it == "--extract" }
                    if (extract) {
                        val dir = args.zipWithNext().firstOrNull { it.first == "-C" }?.second
                            ?: args.firstOrNull { it.startsWith("--directory=") }?.substringAfter('=')
                        if (dir != null) change(dir, env) else env.cwd?.let { change(it, env) }
                    }
                }
                name == "unzip" -> {
                    args.zipWithNext().firstOrNull { it.first == "-d" }?.second?.let { change(it, env) }
                }
                name == "pm" || name == "cmd" -> {
                    val sub = if (name == "cmd") args.drop(1) else args
                    if (name == "pm" || args.firstOrNull() == "package") {
                        val action = sub.firstOrNull().orEmpty()
                        if (action in setOf(
                                "uninstall", "install", "install-create", "install-existing", "disable", "disable-user",
                                "enable", "clear", "hide", "unhide", "suspend", "uninstall-system-updates", "grant",
                                "revoke", "set-home-activity", "set-installer", "trim-caches"
                            )
                        ) {
                            add(Category.SYSTEM)
                        }
                    }
                }
                name == "am" -> if (args.firstOrNull() in setOf("force-stop", "kill", "kill-all", "crash", "stop-app")) {
                    add(Category.SYSTEM)
                }
                name == "appops" -> if (args.firstOrNull() in setOf("set", "reset")) add(Category.SYSTEM)
                name == "dpm" -> add(Category.SYSTEM)
                name == "settings" -> if (args.firstOrNull() in setOf("put", "delete", "reset")) add(Category.SYSTEM)
                name == "wm" -> if (args.firstOrNull() in setOf("size", "density")) add(Category.SYSTEM)
                name == "input" -> if (args.any { it in setOf("tap", "swipe", "text", "keyevent", "draganddrop", "motionevent", "roll", "press") }) {
                    add(Category.SYSTEM)
                }
                else -> if (!literalName && name.isEmpty()) add(Category.SYSTEM)
            }
            return name
        }

        /** A shell reading its commands from a pipe: `... | sh`. */
        private fun pipedInto(previous: List<Command>, previousNames: List<String?>, env: Env, depth: Int) {
            if (previous.isEmpty()) return
            val names = previousNames.filterNotNull()
            if (names.any { it in DECODERS || it in DOWNLOADERS }) {
                // Hidden or downloaded code: what it does is only known when it runs.
                add(Category.SYSTEM)
                return
            }
            val last = previous.last()
            val lastName = previousNames.lastOrNull()
            if (lastName == "echo" || lastName == "printf") {
                val text = last.words.drop(1).flatMap { expand(it, env) }
                    .filterNot { lastName == "echo" && it.startsWith("-") && it.length <= 3 }
                    .joinToString(" ")
                if (UNK in text) {
                    add(Category.SYSTEM)
                } else {
                    val line = currentLine
                    run(text.replace("\\n", "\n"), env.copy(), line, line, depth + 1)
                    currentLine = line
                }
            } else if (lastName == "cat" && last.redirects.any { it.hereDoc != null }) {
                val line = currentLine
                last.redirects.mapNotNull { it.hereDoc }.forEach { doc ->
                    run(doc.body.replace(UNK, ' '), env.copy(), doc.line, null, depth + 1)
                }
                currentLine = line
            } else {
                // `cat file | sh`, `... | rev | sh`, `tr ... | sh`: code that is only seen when it runs.
                add(Category.SYSTEM)
            }
        }

        /** `sh -s`, `bash -s --`, `sh -es`: the shell reads its commands from standard input. */
        private fun readsStdin(args: List<String>): Boolean {
            for (a in args) {
                if (a == "--" || !a.startsWith("-")) return false
                if (!a.startsWith("--") && 's' in a.substring(1)) return true
            }
            return false
        }

        private fun find(args: List<String>, env: Env, command: Command, depth: Int) {
            val starts = args.takeWhile { !(it.startsWith("-") || it == "(" || it == "!" || it == "\\(") }
                .ifEmpty { listOf(".") }
            val expr = args.drop(starts.size)
            val filtered = expr.any {
                it in setOf(
                    "-name", "-iname", "-path", "-ipath", "-wholename", "-regex", "-iregex", "-newer", "-mtime",
                    "-mmin", "-atime", "-amin", "-ctime", "-cmin", "-size", "-empty", "-user", "-group", "-perm",
                    "-links", "-inum", "-samefile"
                )
            }
            if ("-delete" in expr) {
                starts.forEach { deletion(it, recursive = !filtered, env = env) }
            }
            var k = 0
            while (k < expr.size) {
                if (expr[k] in setOf("-exec", "-execdir", "-ok", "-okdir")) {
                    val end = (k + 1 until expr.size).firstOrNull { expr[it] == ";" || expr[it] == "+" } ?: expr.size
                    val sub = expr.subList(k + 1, end)
                    for (start in starts) {
                        // Unfiltered, {} is X itself and all inside it: `find X -exec rm -rf {} +` empties X.
                        val each = if (!filtered) start else if (start.endsWith("/")) "${start}x" else "$start/x"
                        val replaced = sub.map { if (it == "{}") each else it.replace("{}", each) }
                        if (replaced.isNotEmpty()) {
                            analyzeArgv(replaced, env, command, depth + 1, emptyList(), emptyList(), true)
                        }
                    }
                    k = end
                }
                k++
            }
        }
    }
}
