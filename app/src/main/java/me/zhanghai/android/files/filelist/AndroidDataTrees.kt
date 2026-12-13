/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

/**
 * Folder grants (SAF trees) for Android/data and Android/obb, matched by the tree's document id
 * only. Since 2023 the system picker refuses Android/data on Android 11+ and silently hands back
 * another folder (Download): such a tree must never be taken for Android/data (user report a618 /
 * 613: "Download/com.abbyy…" opened as if it were Android/data/com.abbyy…).
 */
object AndroidDataTrees {
    const val DATA_DOC_ID = "primary:Android/data"
    const val OBB_DOC_ID = "primary:Android/obb"

    fun rootDocId(isObb: Boolean): String = if (isObb) OBB_DOC_ID else DATA_DOC_ID

    /**
     * Where the tree sits under Android/data (or obb): "" for the folder itself, "pkg" or
     * "pkg/sub" for one inside it, null for any other folder.
     */
    fun relativeOf(treeDocId: String?, isObb: Boolean): String? {
        if (treeDocId == null) return null
        val root = rootDocId(isObb)
        return when {
            treeDocId.trimEnd('/').equals(root, ignoreCase = true) -> ""
            treeDocId.startsWith("$root/", ignoreCase = true) ->
                treeDocId.substring(root.length + 1).trim('/')
            else -> null
        }
    }

    /** True when the picker gave back the folder (or one inside it) that was asked for. */
    fun isGrantFor(treeDocId: String?, isObb: Boolean): Boolean = relativeOf(treeDocId, isObb) != null

    /**
     * The tree that holds [subPath] (the path below Android/data or obb, "" for the folder
     * itself), the deepest first, with what is left of the path inside that tree.
     */
    fun <T> pick(trees: List<T>, docIdOf: (T) -> String?, subPath: String, isObb: Boolean): Pair<T, String>? {
        val sub = subPath.trim('/')
        var best: Pair<T, String>? = null
        var bestDepth = -1
        for (tree in trees) {
            val rel = relativeOf(docIdOf(tree), isObb) ?: continue
            val rest = when {
                rel.isEmpty() -> sub
                sub.equals(rel, ignoreCase = true) -> ""
                sub.startsWith("$rel/", ignoreCase = true) -> sub.substring(rel.length + 1)
                else -> continue
            }
            if (rel.length > bestDepth) {
                best = tree to rest
                bestDepth = rel.length
            }
        }
        return best
    }

    /**
     * A tree saved under the name "Android/data" or "Android/obb" by older versions that is in
     * fact another folder (the picker's fallback): to be dropped.
     */
    fun isMislabeled(customName: String?, treeDocId: String?): Boolean {
        val name = customName?.trim('/') ?: return false
        val isData = name.startsWith("Android/data", ignoreCase = true)
        val isObb = name.startsWith("Android/obb", ignoreCase = true)
        if (!isData && !isObb) return false
        return !isGrantFor(treeDocId, isObb)
    }

    /** The folder the picker returned, for the message: "Download" from "primary:Download". */
    fun shownName(treeDocId: String?): String {
        val id = treeDocId ?: return "?"
        val afterVolume = id.substringAfter(':', id).trim('/')
        return afterVolume.ifEmpty { id.substringBefore(':') }
    }
}
