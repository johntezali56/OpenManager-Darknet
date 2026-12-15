/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.arsc

import com.reandroid.arsc.chunk.PackageBlock
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.TypeBlock
import com.reandroid.arsc.value.ResConfig
import com.reandroid.arsc.value.ValueType
import me.zhanghai.android.files.filelist.ResChunkSanitizer
import me.zhanghai.android.files.viewer.arsc.ArscTranslationDictionary.DictionaryMode
import me.zhanghai.android.files.viewer.arsc.ArscTranslationDictionary.ParsedDictionary
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.TreeMap

/**
 * Pure Kotlin/ARSCLib engine for multi-locale ARSC translation mode:
 * reads string configurations from `resources.arsc`, creates new language configurations safely,
 * updates entries per locale without breaking `@string/...` alias references, and generates/applies
 * translation dictionaries.
 */
object ArscTranslationEngine {

    data class ArscLocaleConfig(
        val packageId: Int,
        val packageName: String,
        /** Raw ARSC qualifier string, `""` for default config, e.g. `"-es"`, `"-zh-rCN"`. */
        val qualifiers: String,
        val displayLabel: String,
        val stringCount: Int,
        val isDefault: Boolean
    )

    data class ArscTranslationEntry(
        val packageId: Int,
        val entryId: Int,
        val resourceId: Int,
        val key: String,
        val sourceText: String,
        val initialTargetText: String,
        val existsInTarget: Boolean,
        var translatedText: String,
        var isEdited: Boolean = false
    ) {
        fun isTranslated(sameAsReference: Boolean): Boolean =
            if (sameAsReference) {
                isEdited || translatedText != initialTargetText
            } else {
                translatedText.isNotEmpty() && (existsInTarget || isEdited)
            }

        val hasPlaceholderWarning: Boolean
            get() = ArscTranslationGuard.hasPlaceholderMismatch(sourceText, translatedText)
    }

    data class ApplyDictionaryResult(
        val matched: Int,
        val skipped: Int
    )

    class ArscTranslationSession(
        val tableBlock: TableBlock,
        val locales: List<ArscLocaleConfig>
    )

    /** Common Android language qualifiers for "+ Add language" picker. */
    val COMMON_LOCALES: List<Pair<String, String>> = listOf(
        "zh-rCN" to "Chinese (Simplified) · zh-rCN",
        "zh-rTW" to "Chinese (Traditional) · zh-rTW",
        "es" to "Spanish · es",
        "en" to "English · en",
        "ru" to "Russian · ru",
        "pt-rBR" to "Portuguese (Brazil) · pt-rBR",
        "in" to "Indonesian · in",
        "vi" to "Vietnamese · vi",
        "ja" to "Japanese · ja",
        "ko" to "Korean · ko",
        "fr" to "French · fr",
        "de" to "German · de",
        "it" to "Italian · it",
        "tr" to "Turkish · tr",
        "ar" to "Arabic · ar",
        "pl" to "Polish · pl",
        "uk" to "Ukrainian · uk",
        "th" to "Thai · th",
        "hi" to "Hindi · hi",
        "nl" to "Dutch · nl"
    )

    fun loadSession(rawBytes: ByteArray): ArscTranslationSession {
        val sanitized = ResChunkSanitizer.sanitize(rawBytes)
        val tableBlock = TableBlock.load(ByteArrayInputStream(sanitized))
        val locales = collectLocales(tableBlock)
        return ArscTranslationSession(tableBlock, locales)
    }

    fun collectLocales(tableBlock: TableBlock): List<ArscLocaleConfig> {
        val list = ArrayList<ArscLocaleConfig>()
        for (pkg in tableBlock.listPackages()) {
            val pair = pkg.getSpecTypePair("string") ?: continue
            val it = pair.getTypeBlocks()
            while (it.hasNext()) {
                val typeBlock = it.next()
                var count = 0
                for (entry in typeBlock.listEntries(true)) {
                    if (isPlainStringEntry(entry)) count++
                }
                val quals = typeBlock.qualifiers.orEmpty()
                val isDef = quals.isEmpty() || typeBlock.resConfig.isDefault
                list.add(
                    ArscLocaleConfig(
                        packageId = pkg.id,
                        packageName = pkg.name.orEmpty(),
                        qualifiers = if (isDef) "" else quals,
                        displayLabel = formatLocaleLabel(if (isDef) "" else quals),
                        stringCount = count,
                        isDefault = isDef
                    )
                )
            }
        }
        list.sortWith(
            compareBy<ArscLocaleConfig> { it.packageId }
                .thenBy { !it.isDefault }
                .thenBy { it.qualifiers }
        )
        return list
    }

    /**
     * Normalizes user-entered qualifier (`""` / `"default"` -> `""`, `"zh-rCN"` / `"-zh-rCN"` -> `"-zh-rCN"`).
     * Throws [IllegalArgumentException] when a non-empty qualifier is invalid for `ResConfig`.
     */
    fun normalizeQualifier(raw: String): String {
        val clean = raw.trim().removePrefix("-")
        if (clean.isEmpty() || clean.equals("default", ignoreCase = true)) {
            return ""
        }
        val cfg = ResConfig.parse(clean)
        val normalized = cfg.qualifiers.orEmpty()
        if (normalized.isEmpty()) {
            throw IllegalArgumentException("Invalid ARSC locale qualifier: $raw")
        }
        return normalized
    }

    fun formatLocaleLabel(qualifiers: String): String {
        val clean = qualifiers.removePrefix("-")
        if (clean.isEmpty()) return "default"
        val parts = clean.split('-')
        val lang = parts.getOrNull(0).orEmpty()
        val regionPart = parts.firstOrNull { it.startsWith("r") && it.length == 3 }?.substring(1)
        val localeName = try {
            val loc = when {
                lang.length in 2..3 && regionPart != null -> Locale(lang, regionPart)
                lang.length in 2..3 -> Locale(lang)
                else -> null
            }
            loc?.getDisplayName(Locale.getDefault())?.takeIf { it.isNotBlank() && !it.equals(lang, true) }
        } catch (_: Throwable) {
            null
        }
        return if (localeName != null) "$clean ($localeName)" else clean
    }

    fun loadEntries(
        session: ArscTranslationSession,
        packageId: Int,
        targetQualifiers: String,
        referenceQualifiers: String = ""
    ): List<ArscTranslationEntry> {
        val pkg = session.tableBlock.getPackageBlockById(packageId) ?: return emptyList()
        val pair = pkg.getSpecTypePair("string") ?: return emptyList()

        val refType: TypeBlock? = pair.getTypeBlock(referenceQualifiers) ?: pair.getTypeBlock("")
        val targetType: TypeBlock? = pair.getTypeBlock(targetQualifiers)

        val refEntries = TreeMap<Int, Pair<String, String>>() // entryId -> (key, text)
        val resIdByEntry = HashMap<Int, Int>()

        if (refType != null) {
            for (entry in refType.listEntries(true)) {
                if (!isPlainStringEntry(entry)) continue
                val id = entry.id
                val name = entry.name?.takeIf { it.isNotEmpty() } ?: "0x${Integer.toHexString(entry.resourceId)}"
                refEntries[id] = name to entry.valueAsString.orEmpty()
                resIdByEntry[id] = entry.resourceId
            }
        }

        val targetValues = TreeMap<Int, String>()
        val targetKeys = HashMap<Int, String>()
        if (targetType != null) {
            for (entry in targetType.listEntries(true)) {
                if (!isPlainStringEntry(entry)) continue
                val id = entry.id
                targetValues[id] = entry.valueAsString.orEmpty()
                val name = entry.name?.takeIf { it.isNotEmpty() } ?: "0x${Integer.toHexString(entry.resourceId)}"
                targetKeys[id] = name
                if (!resIdByEntry.containsKey(id)) resIdByEntry[id] = entry.resourceId
            }
        }

        val allIds = sortedSetOf<Int>()
        allIds.addAll(refEntries.keys)
        allIds.addAll(targetValues.keys)

        val sameAsRef = (targetType == refType && targetType != null) || targetQualifiers == referenceQualifiers
        val result = ArrayList<ArscTranslationEntry>(allIds.size)
        for (id in allIds) {
            val refPair = refEntries[id]
            val targetText = targetValues[id]
            val key = refPair?.first ?: targetKeys[id] ?: "id_$id"
            val source = refPair?.second ?: targetText.orEmpty()
            val exists = targetText != null
            val initial = if (sameAsRef) source else (targetText ?: "")
            val resId = resIdByEntry[id] ?: ((packageId shl 24) or id)
            result.add(
                ArscTranslationEntry(
                    packageId = packageId,
                    entryId = id,
                    resourceId = resId,
                    key = key,
                    sourceText = source,
                    initialTargetText = initial,
                    existsInTarget = exists,
                    translatedText = initial,
                    isEdited = false
                )
            )
        }
        return result
    }

    fun applyChangesAndSerialize(
        session: ArscTranslationSession,
        packageId: Int,
        targetQualifiers: String,
        entries: List<ArscTranslationEntry>
    ): ByteArray {
        val pkg: PackageBlock = session.tableBlock.getPackageBlockById(packageId)
            ?: throw IllegalStateException("Package 0x${Integer.toHexString(packageId)} not found")
        val pair = pkg.getSpecTypePair("string")
            ?: throw IllegalStateException("String resource type not found in ${pkg.name}")

        val existingType = pair.getTypeBlock(targetQualifiers)
        val editedEntries = entries.filter { it.isEdited }

        if (editedEntries.isNotEmpty() || existingType != null) {
            val targetType = existingType ?: run {
                val cleanQual = targetQualifiers.removePrefix("-")
                val cfg = if (cleanQual.isEmpty()) ResConfig.getDefault() else ResConfig.parse(cleanQual)
                pair.getOrCreateTypeBlock(cfg)
            }
            for (item in editedEntries) {
                if (!item.existsInTarget && item.translatedText.isEmpty()) continue
                val entry = targetType.getOrCreateEntry(item.entryId)
                if (entry.name.isNullOrEmpty() && item.key.isNotEmpty()) {
                    entry.setName(item.key, true)
                }
                entry.setValueAsString(item.translatedText)
            }
        }

        session.tableBlock.refresh()
        return session.tableBlock.getBytes()
    }

    fun generateDictionary(
        entries: List<ArscTranslationEntry>,
        mode: DictionaryMode,
        onlyModified: Boolean,
        sameAsReference: Boolean
    ): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (item in entries) {
            val target = item.translatedText
            if (target.isEmpty()) continue
            val include = if (onlyModified) {
                item.isEdited && target != item.initialTargetText
            } else if (sameAsReference) {
                item.isEdited && target != item.initialTargetText
            } else {
                item.isTranslated(sameAsReference = false) && target != item.sourceText
            }
            if (!include) continue
            val key = if (mode == DictionaryMode.KEY_TO_TARGET) item.key else item.sourceText
            if (key.isNotEmpty()) {
                map[key] = target
            }
        }
        return map
    }

    fun applyDictionary(
        entries: List<ArscTranslationEntry>,
        dict: ParsedDictionary,
        sameAsReference: Boolean,
        overwriteExisting: Boolean
    ): ApplyDictionaryResult {
        var matched = 0
        var skipped = 0
        for (item in entries) {
            val candidate = dict.byKey[item.key] ?: dict.bySource[item.sourceText] ?: continue
            if (candidate.isEmpty()) continue
            if (!overwriteExisting && item.isTranslated(sameAsReference) && item.translatedText != item.sourceText) {
                skipped++
                continue
            }
            if (item.translatedText != candidate) {
                item.translatedText = candidate
                item.isEdited = (candidate != item.initialTargetText || !item.existsInTarget)
            }
            matched++
        }
        return ApplyDictionaryResult(matched = matched, skipped = skipped)
    }

    private fun isPlainStringEntry(entry: com.reandroid.arsc.value.Entry): Boolean =
        !entry.isNull && !entry.isComplex && entry.valueType == ValueType.STRING
}
