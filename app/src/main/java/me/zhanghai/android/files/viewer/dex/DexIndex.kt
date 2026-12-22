/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

/**
 * What the DEX editor lists and searches: the classes and strings of every DEX opened together,
 * and the member names of each class. Never changed once built, so any thread can search it.
 *
 * dexlib2 reads a new String each time it is asked for a name, so a large app held the same
 * descriptor, package or method name many times over, and a list of names for every class. Here
 * equal strings are one, and a class's members are numbers into a table of the distinct names.
 */
class DexIndex private constructor(
    /** By package and name, without regard to case. */
    val classes: List<DexClassModel>,
    val strings: List<DexStringModel>,
    /** For each of [classes], its place in the order they were added, which [memberStart] follows. */
    private val rows: IntArray,
    /** The class added in place `r` has the [memberIds] from `memberStart[r]` to `memberStart[r + 1]`. */
    private val memberStart: IntArray,
    /** Places in [memberNames]. */
    private val memberIds: IntArray,
    private val memberNames: List<String>
) {

    /** A class found, and the member that matched when it was not the class itself. */
    data class ClassMatch(val model: DexClassModel, val matchedMember: String?)

    /**
     * The classes whose name, package or descriptor contains [query], or with a method or field
     * that does, without regard to case. Stops early, with what it has, once [isCancelled].
     */
    fun searchClasses(query: String, isCancelled: () -> Boolean = { false }): List<ClassMatch> {
        val q = query.lowercase()
        // The descriptor contains the class name, and the package too but for its dots.
        val searchPackage = '.' in q
        // Each distinct name is compared once, however many classes have it.
        val matchingNames = BooleanArray(memberNames.size)
        for (i in memberNames.indices) {
            if (i and 0x3FF == 0 && isCancelled()) return emptyList()
            matchingNames[i] = memberNames[i].contains(q, ignoreCase = true)
        }
        val found = ArrayList<ClassMatch>()
        for (i in classes.indices) {
            if (i and 0x3FF == 0 && isCancelled()) break
            val model = classes[i]
            if (containsLowercase(model.descriptor, q) ||
                (searchPackage && containsLowercase(model.packageName, q))
            ) {
                found.add(ClassMatch(model, null))
                continue
            }
            val row = rows[i]
            for (m in memberStart[row] until memberStart[row + 1]) {
                if (matchingNames[memberIds[m]]) {
                    found.add(ClassMatch(model, memberNames[memberIds[m]]))
                    break
                }
            }
        }
        return found
    }

    /** The first [limit] strings that contain [query], without regard to case. */
    fun searchStrings(query: String, limit: Int, isCancelled: () -> Boolean = { false }): List<DexStringModel> {
        val q = query.lowercase()
        val found = ArrayList<DexStringModel>()
        // Counted in characters: one string can be as long as a hundred thousand others.
        var untilCheck = 0
        for (string in strings) {
            if (found.size >= limit) break
            if (untilCheck <= 0) {
                if (isCancelled()) break
                untilCheck = CANCEL_CHECK_CHARS
            }
            untilCheck -= string.value.length + 16
            if (containsLowercase(string.value, q)) found.add(string)
        }
        return found
    }

    /** Collects the classes and strings of one or more DEX files. */
    class Builder {
        private val shared = HashMap<String, String>()
        private val classes = ArrayList<DexClassModel>()
        private val strings = ArrayList<DexStringModel>()
        private val memberNames = ArrayList<String>()
        private val memberNameIds = HashMap<String, Int>()
        private var memberIds = IntArray(1024)
        private var memberCount = 0
        private var memberStart = IntArray(256)

        /** The one String kept for every string equal to [value]. */
        fun share(value: String): String = shared.getOrPut(value) { value }

        /** Add a DEX's strings before its classes: most names of these are strings of the DEX. */
        fun addString(index: Int, value: String, sourceDexName: String) {
            strings.add(DexStringModel(index, share(value), sourceDexName))
        }

        /** [members] are the names of its methods and fields, in the order to look through them. */
        fun addClass(model: DexClassModel, members: Collection<String>) {
            classes.add(model)
            for (name in members) {
                val id = memberNameIds.getOrPut(name) {
                    memberNames.add(share(name))
                    memberNames.size - 1
                }
                if (memberCount == memberIds.size) memberIds = memberIds.copyOf(memberCount * 2)
                memberIds[memberCount++] = id
            }
            if (classes.size == memberStart.size) memberStart = memberStart.copyOf(memberStart.size * 2)
            memberStart[classes.size] = memberCount
        }

        fun build(): DexIndex {
            // Each key is made once, not at every comparison.
            val keys = classes.map { "${it.packageName}.${it.simpleName}".lowercase() }
            val rows = classes.indices.sortedBy { keys[it] }.toIntArray()
            strings.trimToSize()
            memberNames.trimToSize()
            return DexIndex(
                rows.map { classes[it] },
                strings,
                rows,
                memberStart.copyOf(classes.size + 1),
                memberIds.copyOf(memberCount),
                memberNames
            )
        }
    }

    companion object {
        val EMPTY = Builder().build()

        private const val CANCEL_CHECK_CHARS = 1 shl 16

        /**
         * `text.lowercase().contains(query)` for a [query] already in lower case, without a copy
         * of the text unless a character needs it.
         */
        internal fun containsLowercase(text: String, query: String): Boolean {
            if (query.isEmpty()) return true
            // Before reading a query that may be long: no character has more than two in lower case.
            if (query.length > 2 * text.length) return false
            if (query.any { it.code >= 0x80 }) return containsNonAscii(text, query)
            val first = query[0]
            for (start in 0..text.length - query.length) {
                val c = text[start]
                if (lowersToAscii(c)) return text.lowercase().contains(query)
                if ((if (c in 'A'..'Z') c + 32 else c) != first) continue
                var k = 1
                while (k < query.length) {
                    val next = text[start + k]
                    if (lowersToAscii(next)) return text.lowercase().contains(query)
                    if ((if (next in 'A'..'Z') next + 32 else next) != query[k]) break
                    k++
                }
                if (k == query.length) return true
            }
            return false
        }

        /** [containsLowercase] for a [query] with characters outside ASCII. */
        private fun containsNonAscii(text: String, query: String): Boolean {
            var ascii = true
            for (i in text.indices) {
                val c = text[i]
                if (c.code < 0x80) continue
                ascii = false
                if (!lowersAlone(text, i)) return text.lowercase().contains(query)
            }
            // A text of only ASCII has none of these characters.
            if (ascii) return false
            for (start in 0..text.length - query.length) {
                var k = 0
                while (k < query.length && text[start + k].lowercaseChar() == query[k]) k++
                if (k == query.length) return true
            }
            return false
        }

        /**
         * Whether the lower case of the character at [i] is one character that depends on no other:
         * not so for `İ`, the final sigma and the few letters written as a surrogate pair.
         */
        private fun lowersAlone(text: String, i: Int): Boolean {
            val c = text[i]
            if (c == '\u0130' || c == '\u03A3') return false
            if (!c.isHighSurrogate()) return true
            val codePoint = text.codePointAt(i)
            return Character.toLowerCase(codePoint) == codePoint
        }

        /** The only two characters outside ASCII with ASCII in their lower case (`i` and `k`). */
        private fun lowersToAscii(c: Char): Boolean = c == '\u0130' || c == '\u212A'
    }
}
