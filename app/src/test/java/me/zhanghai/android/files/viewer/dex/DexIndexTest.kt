/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DexIndexTest {

    private fun model(descriptor: String, dex: String = "classes.dex"): DexClassModel {
        val path = descriptor.removePrefix("L").removeSuffix(";")
        return DexClassModel(
            descriptor = descriptor,
            simpleName = path.substringAfterLast('/'),
            packageName = path.substringBeforeLast('/', "").replace('/', '.'),
            superclass = "Ljava/lang/Object;",
            interfaces = emptyList(),
            accessFlags = 1,
            accessFlagsString = "public",
            isInterface = false,
            isEnum = false,
            isAbstract = false,
            methodCount = 0,
            fieldCount = 0,
            sourceFile = null,
            sourceDexName = dex
        )
    }

    private fun copyOf(text: String) = String(text.toCharArray())

    private val index = DexIndex.Builder().apply {
        addString(0, "Hello World", "classes.dex")
        addString(1, "Привет Мир", "classes.dex")
        addClass(model("Lcom/example/ui/MainActivity;"), listOf("<init>", "onCreate", "mTitle"))
        addClass(model("LDefault;"), emptyList())
        addClass(model("Lcom/example/Api;"), listOf("<init>", "onCreateView", "onCreate"))
        // A second DEX, with a class of the same name.
        addString(0, "hello again", "classes2.dex")
        addClass(model("Lcom/example/Api;", "classes2.dex"), listOf("fetchUrl"))
    }.build()

    private fun search(query: String) =
        index.searchClasses(query).map { Triple(it.model.descriptor, it.model.sourceDexName, it.matchedMember) }

    @Test
    fun classesAreSortedByPackageAndNameAndKeepTheirMembers() {
        assertEquals(
            listOf("LDefault;", "Lcom/example/Api;", "Lcom/example/Api;", "Lcom/example/ui/MainActivity;"),
            index.classes.map { it.descriptor }
        )
        // Equal names stay in the order of the DEX files.
        assertEquals(listOf("classes.dex", "classes2.dex"), index.classes.slice(1..2).map { it.sourceDexName })
        assertEquals(listOf(Triple("Lcom/example/Api;", "classes2.dex", "fetchUrl")), search("fetchurl"))
        // The first member that matches, in the class's own order.
        assertEquals(
            listOf(
                Triple("Lcom/example/Api;", "classes.dex", "onCreateView"),
                Triple("Lcom/example/ui/MainActivity;", "classes.dex", "onCreate")
            ),
            search("ONCREATE")
        )
    }

    @Test
    fun aClassIsFoundByNamePackageOrDescriptor() {
        val main = Triple("Lcom/example/ui/MainActivity;", "classes.dex", null)
        assertEquals(listOf(main), search("mainact"))
        assertEquals(listOf(main), search("example.ui"))
        assertEquals(listOf(main), search("example/UI/main"))
        assertEquals(3, search("com.example").size)
        assertTrue(search("nothing like it").isEmpty())
    }

    @Test
    fun stringsAreFoundUpToTheLimitWithoutRegardToCase() {
        assertEquals(listOf("Hello World", "hello again"), index.searchStrings("HELLO", 10).map { it.value })
        assertEquals(listOf("Hello World"), index.searchStrings("hello", 1).map { it.value })
        assertEquals(listOf("Привет Мир"), index.searchStrings("мир", 10).map { it.value })
        assertTrue(index.searchStrings("hello", 10) { true }.isEmpty())
        assertTrue(index.searchClasses("example") { true }.isEmpty())
    }

    @Test
    fun equalStringsAreKeptOnce() {
        val builder = DexIndex.Builder()
        val first = builder.share(copyOf("onCreate"))
        assertSame(first, builder.share(copyOf("onCreate")))
        builder.addString(3, copyOf("onCreate"), "classes.dex")
        builder.addClass(model("La/B;"), listOf(copyOf("onCreate")))
        builder.addClass(model("La/C;"), listOf(copyOf("onCreate")))
        val built = builder.build()
        assertSame(first, built.strings.single().value)
        for (match in built.searchClasses("oncreate")) assertSame(first, match.matchedMember)
        assertEquals(2, built.searchClasses("oncreate").size)
    }

    @Test
    fun manyClassesKeepEachItsOwnMembers() {
        val builder = DexIndex.Builder()
        // More classes and members than the arrays start with; added in reverse order.
        for (i in 999 downTo 0) {
            builder.addClass(model("Lp/C%03d;".format(i)), listOf("shared", "own%03d".format(i), "z"))
        }
        val built = builder.build()
        assertEquals(1000, built.searchClasses("shared").size)
        for (i in listOf(0, 1, 499, 998, 999)) {
            val match = built.searchClasses("own%03d".format(i)).single()
            assertEquals("Lp/C%03d;".format(i), match.model.descriptor)
        }
    }

    @Test
    fun anEmptyIndexFindsNothing() {
        assertTrue(DexIndex.EMPTY.classes.isEmpty())
        assertTrue(DexIndex.EMPTY.searchClasses("a").isEmpty())
        assertTrue(DexIndex.EMPTY.searchStrings("a", 10).isEmpty())
    }

    @Test
    fun containsLowercaseIsLowercaseThenContains() {
        // Every character on its own, as one of them could have ASCII in its lower case.
        for (code in 0..0xFFFF) {
            val text = "a${code.toChar()}b"
            for (query in listOf("k", "i", "ab", "akb", "aib", "ss")) {
                assertEquals(
                    "U+%04X in '$query'".format(code),
                    text.lowercase().contains(query),
                    DexIndex.containsLowercase(text, query)
                )
            }
        }
        val texts = listOf("", "a", "AbC", "aab", "Ünïcode", "ПРИВЕТ", "Straße", "ΟΔΟΣ", "abK", "İstanbul")
        val queries = listOf("", "a", "ab", "abc", "abk", "ünï", "привет", "ß", "οδος", "stan", "istanbul", "zz")
        for (text in texts) for (query in queries) {
            assertEquals("$query in $text", text.lowercase().contains(query), DexIndex.containsLowercase(text, query))
        }
    }
}
