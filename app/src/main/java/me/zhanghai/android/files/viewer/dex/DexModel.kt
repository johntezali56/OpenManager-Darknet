/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class DexClassModel(
    val descriptor: String,
    val simpleName: String,
    val packageName: String,
    val superclass: String,
    val interfaces: List<String>,
    val accessFlags: Int,
    val accessFlagsString: String,
    val isInterface: Boolean,
    val isEnum: Boolean,
    val isAbstract: Boolean,
    val methodCount: Int,
    val fieldCount: Int,
    val sourceFile: String?,
    val sourceDexName: String = ""
) : Parcelable {
    val badgeLetter: String
        get() = when {
            isInterface -> "I"
            isEnum -> "E"
            isAbstract -> "A"
            else -> "C"
        }

    val badgeColor: Int
        get() = when {
            isInterface -> 0xFF4CAF50.toInt() // Green
            isEnum -> 0xFFAB47BC.toInt()      // Purple
            isAbstract -> 0xFFFFA726.toInt()  // Orange
            else -> 0xFF2196F3.toInt()        // Blue
        }
}

@Parcelize
data class DexMethodModel(
    val name: String,
    val returnType: String,
    val parameterTypes: List<String>,
    val accessFlagsString: String,
    val isConstructor: Boolean
) : Parcelable {
    val signature: String
        get() = "(${parameterTypes.joinToString(", ") { formatType(it) }}): ${formatType(returnType)}"
}

@Parcelize
data class DexFieldModel(
    val name: String,
    val type: String,
    val accessFlagsString: String,
    val initialValue: String?
) : Parcelable {
    val displayType: String
        get() = formatType(type)
}

data class DexStringModel(
    val index: Int,
    var value: String,
    val sourceDexName: String = ""
) {
    /** Too long for a text field: laying it out would hold the main thread for seconds. */
    val isHuge: Boolean
        get() = value.length > MAX_EDITABLE_CHARS

    /**
     * What the two lines of the list can show. A TextView measures its whole text even when it
     * shows two lines, so a string of 2 MB would stop the list.
     */
    val preview: String
        get() {
            if (value.length <= MAX_PREVIEW_CHARS) return value
            // Not between the two halves of a surrogate pair.
            val end = if (value[MAX_PREVIEW_CHARS - 1].isHighSurrogate()) MAX_PREVIEW_CHARS - 1 else MAX_PREVIEW_CHARS
            return value.substring(0, end) + "…"
        }

    companion object {
        const val MAX_PREVIEW_CHARS = 512
        const val MAX_EDITABLE_CHARS = 64 * 1024

        /** Larger clips can fail to reach the clipboard (binder limit). */
        const val MAX_CLIP_CHARS = 400_000
    }
}

data class DexSearchHit(
    val sourceDexName: String,
    val classDescriptor: String,
    val simpleName: String,
    val packageName: String,
    val memberName: String?,
    val isField: Boolean,
    val snippet: String
)

fun formatType(descriptor: String): String {
    if (descriptor.isEmpty()) return ""
    return when (descriptor) {
        "V" -> "void"
        "Z" -> "boolean"
        "B" -> "byte"
        "S" -> "short"
        "C" -> "char"
        "I" -> "int"
        "J" -> "long"
        "F" -> "float"
        "D" -> "double"
        else -> {
            if (descriptor.startsWith("[")) {
                formatType(descriptor.substring(1)) + "[]"
            } else if (descriptor.startsWith("L") && descriptor.endsWith(";")) {
                descriptor.substring(1, descriptor.length - 1).replace('/', '.')
            } else {
                descriptor
            }
        }
    }
}
