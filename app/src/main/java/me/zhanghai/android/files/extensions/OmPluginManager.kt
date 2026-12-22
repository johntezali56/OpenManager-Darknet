/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import android.content.Context
import java.io.File

/**
 * Fast, indexed runtime manager for `.omplugin` packages.
 * Hot lookups (`fileActionsFor`, `editorSelectionActions`) are O(1) over an immutable volatile snapshot.
 */
object OmPluginManager {
    private class Snapshot(
        val records: List<OmExtensionStorage.InstalledPluginRecord>,
        val byExtension: Map<String, List<Pair<OmPluginManifest, OmPluginAction>>>,
        val wildcardFileActions: List<Pair<OmPluginManifest, OmPluginAction>>,
        val editorActions: List<Pair<OmPluginManifest, OmPluginAction>>
    ) {
        companion object {
            val EMPTY = Snapshot(emptyList(), emptyMap(), emptyList(), emptyList())
        }
    }

    @Volatile
    private var snapshot: Snapshot = Snapshot.EMPTY

    @Volatile
    var lastLoadDurationMs: Long = 0L
        private set

    fun initialize(context: Context): Long {
        val startNs = System.nanoTime()
        rebuildFrom(OmExtensionStorage.getIndex(context.filesDir))
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        lastLoadDurationMs = elapsedMs
        return elapsedMs
    }

    internal fun rebuildFrom(index: OmExtensionStorage.ExtensionIndex) {
        val byExt = HashMap<String, MutableList<Pair<OmPluginManifest, OmPluginAction>>>()
        val wildcards = ArrayList<Pair<OmPluginManifest, OmPluginAction>>()
        val editors = ArrayList<Pair<OmPluginManifest, OmPluginAction>>()
        for (record in index.plugins) {
            if (!record.enabled) continue
            for (action in record.manifest.actions) {
                val entry = record.manifest to action
                when (action.type) {
                    OmActionType.FILE_ACTION -> {
                        if (action.extensions.isEmpty() || "*" in action.extensions) {
                            wildcards.add(entry)
                        } else {
                            for (ext in action.extensions) {
                                byExt.getOrPut(ext.lowercase()) { ArrayList() }.add(entry)
                            }
                        }
                    }
                    OmActionType.EDITOR_SELECTION -> editors.add(entry)
                }
            }
        }
        snapshot = Snapshot(index.plugins, byExt, wildcards, editors)
    }

    fun installedPlugins(): List<OmExtensionStorage.InstalledPluginRecord> = snapshot.records

    fun settingsFor(pluginId: String): Map<String, String> {
        val rec = snapshot.records.firstOrNull { it.manifest.id == pluginId } ?: return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (def in rec.manifest.settings) {
            result[def.key] = rec.settingsValues[def.key] ?: def.defaultValue
        }
        return result
    }

    fun saveSettings(context: Context, pluginId: String, values: Map<String, String>) {
        val updated = OmExtensionStorage.updateIndex(context.filesDir) { idx ->
            idx.copy(
                plugins = idx.plugins.map { rec ->
                    if (rec.manifest.id == pluginId) rec.copy(settingsValues = values) else rec
                }
            )
        }
        rebuildFrom(updated)
    }

    fun localIconFile(context: Context, pluginId: String): File? {
        val rec = snapshot.records.firstOrNull { it.manifest.id == pluginId } ?: return null
        val rel = rec.manifest.icon.ifBlank { "icon.png" }
        val file = File(OmExtensionStorage.pluginDir(context.filesDir, pluginId), rel)
        return file.takeIf { it.isFile }
    }

    fun fileActionsFor(extension: String): List<Pair<OmPluginManifest, OmPluginAction>> {
        val snap = snapshot
        val clean = extension.trim().removePrefix(".").lowercase()
        val specific = if (clean.isEmpty()) emptyList() else snap.byExtension[clean].orEmpty()
        return when {
            snap.wildcardFileActions.isEmpty() -> specific
            specific.isEmpty() -> snap.wildcardFileActions
            else -> specific + snap.wildcardFileActions
        }
    }

    fun editorSelectionActions(): List<Pair<OmPluginManifest, OmPluginAction>> = snapshot.editorActions

    fun installFromBytes(
        filesDir: File,
        zipBytes: ByteArray,
        expectedSha256: String? = null
    ): Result<OmPluginManifest> = runCatching {
        val pkg = OmPackageSecurity.readPackage(zipBytes, expectedSha256)
        val manifest = pkg.plugin ?: throw OmFormatException("This package is a theme (.omtheme), not a plugin")
        val targetDir = OmExtensionStorage.pluginDir(filesDir, manifest.id)
        OmExtensionStorage.installPackageFiles(targetDir, pkg)
        val sha = OmPackageSecurity.sha256Hex(zipBytes)
        val updated = OmExtensionStorage.updateIndex(filesDir) { idx ->
            val previous = idx.plugins.firstOrNull { it.manifest.id == manifest.id }
            val rest = idx.plugins.filterNot { it.manifest.id == manifest.id }
            idx.copy(
                plugins = rest + OmExtensionStorage.InstalledPluginRecord(
                    manifest = manifest,
                    enabled = previous?.enabled ?: true,
                    installedAtMs = System.currentTimeMillis(),
                    sha256 = sha,
                    settingsValues = previous?.settingsValues.orEmpty()
                )
            )
        }
        rebuildFrom(updated)
        manifest
    }

    fun installFromFile(
        context: Context,
        file: File,
        expectedSha256: String? = null
    ): Result<OmPluginManifest> = runCatching {
        if (file.length() > OmPackageSecurity.PLUGIN_MAX_BYTES + 256L * 1024) {
            throw OmSecurityException("The plugin file is too big")
        }
        val bytes = file.readBytes()
        installFromBytes(context.filesDir, bytes, expectedSha256).getOrThrow()
    }

    fun setEnabled(context: Context, pluginId: String, enabled: Boolean) {
        val updated = OmExtensionStorage.updateIndex(context.filesDir) { idx ->
            idx.copy(
                plugins = idx.plugins.map { rec ->
                    if (rec.manifest.id == pluginId) rec.copy(enabled = enabled) else rec
                }
            )
        }
        rebuildFrom(updated)
    }

    fun uninstall(context: Context, pluginId: String) {
        runCatching { OmExtensionStorage.pluginDir(context.filesDir, pluginId).deleteRecursively() }
        val updated = OmExtensionStorage.updateIndex(context.filesDir) { idx ->
            idx.copy(plugins = idx.plugins.filterNot { it.manifest.id == pluginId })
        }
        rebuildFrom(updated)
    }
}
