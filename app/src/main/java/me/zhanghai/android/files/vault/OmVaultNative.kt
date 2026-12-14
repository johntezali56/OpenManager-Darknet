/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.vault

/**
 * om-vault (native/om-vault, Rust): `.om4` files, XChaCha20-Poly1305 in 64 KB chunks with keys
 * from Argon2id. Handles are opaque pointers; negative results are error codes (see [Code]).
 * Arrays holding a password, PIN or key are wiped by the native side once copied.
 */
object OmVaultNative {
    /** Loaded with the class: the first call of any function below loads it (static init). */
    val isAvailable: Boolean = try {
        System.loadLibrary("omextract")
        true
    } catch (t: Throwable) {
        android.util.Log.e("OMVault", "libomextract not loaded", t)
        false
    }

    /**
     * Native calls return a handle or a small negative error code. A handle can be negative too:
     * on arm64 Android 11+ heap pointers carry a tag in the top byte (0xB4…), so "<= 0" turned
     * real sessions into "Vault error (2131796688)" on phones (never on the x86_64 emulator).
     */
    fun isError(handle: Long): Boolean = handle in -MAX_ERROR..0L

    private const val MAX_ERROR = 4095L

    object Code {
        const val OK = 0
        const val WRONG_SECRET = 1
        const val CORRUPT = 2
        const val OTHER_VAULT = 3
        const val EXISTS = 4
        const val CANCELLED = 5
        const val IO = 6
    }

    fun interface ProgressListener {
        /** Return false to cancel. */
        fun onProgress(done: Long, total: Long): Boolean
    }

    /** Creates the vault config with a new master key; returns a session handle or -code. */
    @JvmStatic external fun nativeCreate(cfg: String, secret: ByteArray, mKib: Int, t: Int): Long
    @JvmStatic external fun nativeUnlock(cfg: String, secret: ByteArray): Long
    @JvmStatic external fun nativeUnlockKey(cfg: String, masterKey: ByteArray): Long
    @JvmStatic external fun nativeMasterKey(session: Long): ByteArray?
    @JvmStatic external fun nativeChangeSecret(session: Long, cfg: String, secret: ByteArray): Int
    @JvmStatic external fun nativeClose(session: Long)

    @JvmStatic external fun nativeEncrypt(
        session: Long,
        src: String,
        dst: String,
        meta: String,
        thumbnail: ByteArray?,
        listener: ProgressListener?
    ): Int

    @JvmStatic external fun nativeOpen(session: Long, path: String): Long
    @JvmStatic external fun nativeFileSize(file: Long): Long
    @JvmStatic external fun nativeFileMeta(file: Long): String?
    @JvmStatic external fun nativeFileThumb(file: Long): ByteArray?

    /** readDecryptedRange: bytes from [offset] into buf[off, off + len); 0 at the end, < 0 error. */
    @JvmStatic external fun nativeRead(file: Long, offset: Long, buf: ByteArray, off: Int, len: Int): Int
    @JvmStatic external fun nativeFileClose(file: Long)
    @JvmStatic external fun nativeRewriteMeta(session: Long, path: String, meta: String): Int
    /** Replaces the thumbnail in place, padded to the old one's length; fails when longer. */
    @JvmStatic external fun nativeRewriteThumb(session: Long, path: String, thumb: ByteArray): Int
    /** Bytes a new thumbnail may take (0: the file has none), or -code. */
    @JvmStatic external fun nativeThumbRoom(session: Long, path: String): Int
    @JvmStatic external fun nativeExport(file: Long, dst: String, listener: ProgressListener?): Int
    @JvmStatic external fun nativeIsOm4(path: String): Boolean
}

class VaultException(val code: Int, message: String? = null) : Exception(message ?: "vault error $code")
