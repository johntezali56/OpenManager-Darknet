/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Atomic file storage for installed plugins, themes, repos, and the single pre-indexed
 * `index.json` cache (keeps cold load under ~10 ms and hot lookups O(1) with zero disk I/O).
 */
object OmExtensionStorage {
    const val DEFAULT_OFFICIAL_REPO = "https://github.com/uamo11/OpenManager-Plugins"

    private const val ROOT_DIR = "om_extensions"
    private const val PLUGINS_DIR = "plugins"
    private const val THEMES_DIR = "themes"
    private const val INDEX_FILE = "index.json"
    private const val REPOS_FILE = "repos.json"
    private const val CATALOG_CACHE_FILE = "catalog_cache.json"

    data class InstalledPluginRecord(
        val manifest: OmPluginManifest,
        val enabled: Boolean,
        val installedAtMs: Long,
        val sha256: String?,
        val settingsValues: Map<String, String> = emptyMap()
    )

    data class InstalledThemeRecord(
        val manifest: OmThemeManifest,
        val installedAtMs: Long,
        val sha256: String?
    )

    data class ExtensionIndex(
        val plugins: List<InstalledPluginRecord> = emptyList(),
        val themes: List<InstalledThemeRecord> = emptyList(),
        val activeThemeId: String? = null
    )

    fun rootDir(filesDir: File): File = File(filesDir, ROOT_DIR)

    fun pluginDir(filesDir: File, id: String): File {
        require(OmPackageSecurity.isValidId(id)) { "Invalid plugin id: $id" }
        return File(File(rootDir(filesDir), PLUGINS_DIR), id)
    }

    fun themeDir(filesDir: File, id: String): File {
        require(OmPackageSecurity.isValidId(id)) { "Invalid theme id: $id" }
        return File(File(rootDir(filesDir), THEMES_DIR), id)
    }

    fun loadIndex(filesDir: File): ExtensionIndex {
        val file = File(rootDir(filesDir), INDEX_FILE)
        if (!file.isFile) return ExtensionIndex()
        return runCatching {
            val root = OmJson.parseObject(file.readText(Charsets.UTF_8))
            val plugins = root.objectList("plugins").mapNotNull { obj ->
                runCatching {
                    val manifest = OmPluginManifest.fromJson(
                        obj.opt("manifest") as? JSONObject ?: return@runCatching null
                    )
                    OmPackageSecurity.validatePluginManifest(manifest)
                    InstalledPluginRecord(
                        manifest = manifest,
                        enabled = obj.optBoolean("enabled", true),
                        installedAtMs = obj.longOrNull("installedAtMs") ?: 0L,
                        sha256 = obj.stringOrNull("sha256"),
                        settingsValues = obj.stringMap("settingsValues")
                    )
                }.getOrNull()
            }
            val themes = root.objectList("themes").mapNotNull { obj ->
                runCatching {
                    val manifest = OmThemeManifest.fromJson(
                        obj.opt("manifest") as? JSONObject ?: return@runCatching null
                    )
                    OmPackageSecurity.validateThemeManifest(manifest)
                    InstalledThemeRecord(
                        manifest = manifest,
                        installedAtMs = obj.longOrNull("installedAtMs") ?: 0L,
                        sha256 = obj.stringOrNull("sha256")
                    )
                }.getOrNull()
            }
            val active = root.stringOrNull("activeThemeId")?.takeIf { id -> themes.any { it.manifest.id == id } }
            ExtensionIndex(plugins, themes, active)
        }.getOrDefault(ExtensionIndex())
    }

    fun saveIndex(filesDir: File, index: ExtensionIndex) {
        val dir = rootDir(filesDir).apply { mkdirs() }
        val root = JSONObject().apply {
            put("schemaVersion", OM_SCHEMA_VERSION)
            put("activeThemeId", index.activeThemeId)
            put("plugins", JSONArray().apply {
                index.plugins.forEach { rec ->
                    put(JSONObject().apply {
                        put("manifest", rec.manifest.toJson())
                        put("enabled", rec.enabled)
                        put("installedAtMs", rec.installedAtMs)
                        put("sha256", rec.sha256)
                        if (rec.settingsValues.isNotEmpty()) {
                            put("settingsValues", JSONObject().apply {
                                rec.settingsValues.forEach { (k, v) -> put(k, v) }
                            })
                        }
                    })
                }
            })
            put("themes", JSONArray().apply {
                index.themes.forEach { rec ->
                    put(JSONObject().apply {
                        put("manifest", rec.manifest.toJson())
                        put("installedAtMs", rec.installedAtMs)
                        put("sha256", rec.sha256)
                        if (rec.settingsValues.isNotEmpty()) {
                            put("settingsValues", JSONObject().apply {
                                rec.settingsValues.forEach { (k, v) -> put(k, v) }
                            })
                        }
                    })
                }
            })
        }
        writeAtomically(File(dir, INDEX_FILE), root.toString())
    }

    fun loadRepos(filesDir: File): List<String> {
        val file = File(rootDir(filesDir), REPOS_FILE)
        if (!file.isFile) return listOf(DEFAULT_OFFICIAL_REPO)
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val url = arr.optString(i).trim()
                if (url.isNotEmpty() && url !in list) list.add(url)
            }
            if (list.isEmpty()) listOf(DEFAULT_OFFICIAL_REPO) else list
        }.getOrDefault(listOf(DEFAULT_OFFICIAL_REPO))
    }

    fun saveRepos(filesDir: File, repos: List<String>) {
        val dir = rootDir(filesDir).apply { mkdirs() }
        val arr = JSONArray().apply { repos.distinct().forEach { put(it) } }
        writeAtomically(File(dir, REPOS_FILE), arr.toString())
    }

    fun loadCatalogCache(filesDir: File): Map<String, OmRegistry> {
        val file = File(rootDir(filesDir), CATALOG_CACHE_FILE)
        if (!file.isFile) return emptyMap()
        return runCatching {
            val obj = OmJson.parseObject(file.readText(Charsets.UTF_8))
            val result = LinkedHashMap<String, OmRegistry>()
            for (repoUrl in obj.keys()) {
                val regObj = obj.optJSONObject(repoUrl) ?: continue
                runCatching { OmRegistry.fromJson(regObj) }.getOrNull()?.let { result[repoUrl] = it }
            }
            result
        }.getOrDefault(emptyMap())
    }

    fun saveCatalogCache(filesDir: File, cache: Map<String, OmRegistry>) {
        val dir = rootDir(filesDir).apply { mkdirs() }
        val obj = JSONObject().apply {
            cache.forEach { (url, reg) -> put(url, reg.toJson()) }
        }
        writeAtomically(File(dir, CATALOG_CACHE_FILE), obj.toString())
    }

    fun installPackageFiles(targetDir: File, pkg: OmPackage) {
        val parent = targetDir.parentFile!!.apply { mkdirs() }
        val staging = File(parent, "${targetDir.name}.tmp-${System.nanoTime()}")
        try {
            staging.mkdirs()
            OmPackageSecurity.writeEntries(pkg.entries, staging)
            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!staging.renameTo(targetDir)) {
                staging.copyRecursively(targetDir, overwrite = true)
                staging.deleteRecursively()
            }
        } catch (e: Throwable) {
            staging.deleteRecursively()
            throw e
        }
    }

    private val lock = Any()
    private val cacheReady = AtomicBoolean(false)

    @Volatile
    private var cachedIndex: ExtensionIndex = ExtensionIndex()

    fun getIndex(filesDir: File): ExtensionIndex {
        if (cacheReady.get()) return cachedIndex
        synchronized(lock) {
            if (!cacheReady.get()) {
                cachedIndex = loadIndex(filesDir)
                cacheReady.set(true)
            }
            return cachedIndex
        }
    }

    fun updateIndex(filesDir: File, transform: (ExtensionIndex) -> ExtensionIndex): ExtensionIndex {
        synchronized(lock) {
            val current = if (cacheReady.get()) cachedIndex else loadIndex(filesDir)
            val updated = transform(current)
            saveIndex(filesDir, updated)
            cachedIndex = updated
            cacheReady.set(true)
            return updated
        }
    }

    fun resetCacheForTests() {
        synchronized(lock) {
            cachedIndex = ExtensionIndex()
            cacheReady.set(false)
        }
    }

    private fun writeAtomically(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
