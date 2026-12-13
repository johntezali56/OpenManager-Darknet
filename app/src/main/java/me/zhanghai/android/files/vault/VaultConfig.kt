/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.vault

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.util.Base64
import androidx.core.content.ContextCompat
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The Vault's settings, kept apart from the app's (`om_vault` preferences): nothing about it shows
 * in the normal Settings. No password is stored anywhere: only the Argon2id-sealed `vault.cfg`
 * next to the videos, the fingerprint-wrapped master key, and a salted hash of the search code.
 */
object VaultConfig {
    const val PREFS = "om_vault"

    const val KEY_ENABLED = "enabled"
    const val KEY_AUTH = "auth"
    const val KEY_DIR = "dir"
    const val KEY_COMPRESS = "compress_hevc"
    private const val KEY_COMPRESS_RESET = "compress_default_off_3_4_3"
    const val KEY_SMOOTH = "smooth_hd"
    const val KEY_DELETE_ORIGINALS = "delete_originals"
    private const val KEY_GRID_VIEW = "grid_view"
    private const val KEY_VIEW_MODE = "view_mode"
    const val KEY_CODE_HASH = "code_hash"
    const val KEY_CODE_SALT = "code_salt"
    const val KEY_BIO_IV = "bio_iv"
    const val KEY_BIO_KEY = "bio_key"

    enum class AuthMode { PASSWORD, BIOMETRIC, BOTH }

    /** The hidden ways in, each one can be turned off. */
    enum class Entry(val key: String, val default: Boolean) {
        HOLD_ADD("entry_hold_add", true),
        SEARCH_CODE("entry_search_code", true),
        HOLD_HOME("entry_hold_home", false),
        HOLD_TITLE("entry_hold_title", false)
    }

    const val HOLD_ADD_MS = 2_500L
    const val HOLD_HOME_MS = 3_000L
    const val HOLD_TITLE_MS = 1_500L
    const val HOLD_SETTINGS_MS = 7_000L

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun canShared(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** The vault's folder in shared storage: /sdcard/Android/.omdata (owner request, 3.4.3). */
    @Suppress("DEPRECATION")
    fun sharedDir(): File = File(Environment.getExternalStorageDirectory(), "Android/.omdata")

    /** Where it was before 3.4.3, at the root of the storage. */
    @Suppress("DEPRECATION")
    fun legacySharedDir(): File = File(Environment.getExternalStorageDirectory(), ".omdata")

    @Volatile
    private var migrationChecked = false

    /**
     * A vault in the old /sdcard/.omdata moves to /sdcard/Android/.omdata in one rename (same
     * storage, nothing copied), and the saved folder follows it. It never merges: when the new
     * folder already has files, both are left alone. Runs before any vault file is opened in this
     * process (every path to the vault's files goes through [dir] or [newDir]).
     */
    @Synchronized
    fun migrateSharedDir(context: Context): Boolean {
        if (migrationChecked) return false
        if (!canShared(context)) return false
        migrationChecked = true
        val old = legacySharedDir()
        val new = sharedDir()
        if (!old.isDirectory) return false
        if (new.exists() && new.list()?.isNotEmpty() != false) return false
        new.parentFile?.mkdirs()
        if (new.exists()) new.delete()
        if (!old.renameTo(new)) return false
        val saved = prefs(context).getString(KEY_DIR, null)?.trimEnd('/')
        if (saved == old.absolutePath || saved == "/sdcard/.omdata") rememberDir(context, new)
        return true
    }

    /** Shared storage when the app may write there (the videos then survive a reinstall). */
    private fun defaultDir(context: Context): File {
        migrateSharedDir(context)
        if (canShared(context)) {
            val shared = sharedDir()
            if (shared.isDirectory || shared.mkdirs()) return shared
        }
        return File(context.filesDir, "vault")
    }

    fun dir(context: Context): File {
        migrateSharedDir(context)
        val saved = prefs(context).getString(KEY_DIR, null)
        val dir = if (saved != null) File(saved) else defaultDir(context)
        if (!dir.isDirectory) dir.mkdirs()
        // Galleries skip the folder.
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) runCatching { noMedia.createNewFile() }
        return dir
    }

    fun cfgFile(context: Context): File = File(dir(context), ".omk")

    val isEngineAvailable: Boolean
        get() = OmVaultNative.isAvailable

    fun isSetUp(context: Context): Boolean {
        migrateSharedDir(context)
        val dir = prefs(context).getString(KEY_DIR, null) ?: return false
        return File(dir, ".omk").isFile
    }

    /**
     * Set up and switched on: only then do the secret entries do anything. Preferences only (it
     * runs on every touch of the bottom bar); the vault screen checks the files.
     */
    fun isActive(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false) && prefs(context).getString(KEY_DIR, null) != null &&
            isEngineAvailable

    fun rememberDir(context: Context, dir: File) {
        prefs(context).edit().putString(KEY_DIR, dir.absolutePath).apply()
    }

    fun newDir(context: Context): File = defaultDir(context).also { it.mkdirs() }

    fun authMode(context: Context): AuthMode =
        runCatching { AuthMode.valueOf(prefs(context).getString(KEY_AUTH, null)!!) }
            .getOrDefault(AuthMode.PASSWORD)

    fun setAuthMode(context: Context, mode: AuthMode) {
        prefs(context).edit().putString(KEY_AUTH, mode.name).apply()
    }

    fun isEntryEnabled(context: Context, entry: Entry): Boolean =
        prefs(context).getBoolean(entry.key, entry.default)

    /** Off unless turned on: re-encoding takes minutes per video (owner: "importing takes forever"). */
    fun compressHevc(context: Context): Boolean {
        resetCompressDefaultOnce(context)
        return prefs(context).getBoolean(KEY_COMPRESS, false)
    }

    /**
     * Up to 3.4.2 compression was on by default, and the settings screen wrote that default as if
     * chosen: once, the stored value goes, so everyone starts from the new default (off).
     */
    fun resetCompressDefaultOnce(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(KEY_COMPRESS_RESET, false)) return
        p.edit().remove(KEY_COMPRESS).putBoolean(KEY_COMPRESS_RESET, true).apply()
    }

    fun smoothHd(context: Context): Boolean = prefs(context).getBoolean(KEY_SMOOTH, true)

    const val VIEW_LIST = 0
    const val VIEW_GRID = 1
    const val VIEW_LARGE = 2

    /**
     * How the vault shows its videos: a list, a grid of thumbnails, or large thumbnails with only
     * the quality badge (4K, FHD, HD...). 3.4.7 kept only list or grid in grid_view.
     */
    fun viewMode(context: Context): Int {
        val prefs = prefs(context)
        return if (prefs.contains(KEY_VIEW_MODE)) {
            prefs.getInt(KEY_VIEW_MODE, VIEW_LIST).coerceIn(VIEW_LIST, VIEW_LARGE)
        } else if (prefs.getBoolean(KEY_GRID_VIEW, false)) VIEW_GRID else VIEW_LIST
    }

    fun setViewMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_VIEW_MODE, mode).remove(KEY_GRID_VIEW).apply()
    }

    /** The next mode of the toolbar button: list, thumbnails, large thumbnails, list. */
    fun nextViewMode(mode: Int): Int = (mode + 1) % 3

    /** The badge of the large thumbnails, from the short side of the picture. */
    fun qualityLabel(width: Int, height: Int): String? {
        val side = minOf(width, height)
        return when {
            side <= 0 -> null
            side >= 4320 -> "8K"
            side >= 2160 -> "4K"
            side >= 1440 -> "2K"
            side >= 1080 -> "FHD"
            side >= 720 -> "HD"
            else -> "SD"
        }
    }

    fun deleteOriginals(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DELETE_ORIGINALS, true)

    fun hasCode(context: Context): Boolean = prefs(context).getString(KEY_CODE_HASH, null) != null

    fun setCode(context: Context, code: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs(context).edit()
            .putString(KEY_CODE_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_CODE_HASH, hashCode(salt, code))
            .apply()
    }

    fun matchesCode(context: Context, text: String): Boolean {
        val p = prefs(context)
        val hash = p.getString(KEY_CODE_HASH, null) ?: return false
        val salt = p.getString(KEY_CODE_SALT, null)?.let { Base64.decode(it, Base64.NO_WRAP) }
            ?: return false
        return MessageDigest.isEqual(hash.toByteArray(), hashCode(salt, text).toByteArray())
    }

    private fun hashCode(salt: ByteArray, code: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(code.trim().toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(md.digest(), Base64.NO_WRAP)
    }

    /** Fingerprint-wrapped master key (AES-GCM, Android Keystore). */
    fun biometricBlob(context: Context): Pair<ByteArray, ByteArray>? {
        val p = prefs(context)
        val iv = p.getString(KEY_BIO_IV, null) ?: return null
        val key = p.getString(KEY_BIO_KEY, null) ?: return null
        return Base64.decode(iv, Base64.NO_WRAP) to Base64.decode(key, Base64.NO_WRAP)
    }

    fun setBiometricBlob(context: Context, iv: ByteArray?, wrapped: ByteArray?) {
        val e = prefs(context).edit()
        if (iv == null || wrapped == null) {
            e.remove(KEY_BIO_IV).remove(KEY_BIO_KEY)
        } else {
            e.putString(KEY_BIO_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(KEY_BIO_KEY, Base64.encodeToString(wrapped, Base64.NO_WRAP))
        }
        e.apply()
    }

    /** Folder of the bigger thumbnails taken again (om-vault's `thumb_sidecar`). */
    const val THUMB_DIR = ".thumbs"

    /** The bigger thumbnail of [om4], when it was taken again past its room inside. */
    fun thumbFile(om4: File): File = File(File(om4.parentFile, THUMB_DIR), om4.name)

    /**
     * Bytes kept for decoded thumbnails: about 1/6 (16.7 %) of the app's heap, so scrolling back
     * shows them at once; with Ultra RAM 1/24, at most 8 MB. Never under 4 MB (a screenful).
     */
    fun thumbCacheBytes(maxHeap: Long, ultraRam: Boolean): Int {
        val share = if (ultraRam) (maxHeap / 24).coerceAtMost(8L * 1024 * 1024) else maxHeap / 6
        return share.coerceIn(4L * 1024 * 1024, Int.MAX_VALUE.toLong()).toInt()
    }

    /** The power-of-two sample size that keeps a [width] px picture at least [cellPx] wide. */
    fun thumbSampleSize(width: Int, cellPx: Int): Int {
        var sample = 1
        if (cellPx <= 0) return sample
        while (width / (sample * 2) >= cellPx) sample *= 2
        return sample
    }

    /** Deletes the videos, the config and every key: the vault is gone. */
    fun deleteVault(context: Context) {
        val dir = dir(context)
        File(dir, THUMB_DIR).let { thumbs -> thumbs.listFiles()?.forEach { it.delete() }; thumbs.delete() }
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".om4") || f.name.endsWith(".om4.part") || f.name == ".omk" || f.name == ".omk.tmp") {
                f.delete()
            }
        }
        File(dir, ".nomedia").delete()
        dir.delete()
        VaultBiometric.deleteKey()
        prefs(context).edit().clear().apply()
    }
}
