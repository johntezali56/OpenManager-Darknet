/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.file

/**
 * Rust `#![forbid(unsafe_code)]` AXML + `resources.arsc` decoder exported from `libomextract.so`.
 * Falls back safely to `null` when running on host JVM unit tests where native libraries are absent.
 */
object NativeAxml {
    val isAvailable: Boolean by lazy {
        try {
            System.loadLibrary("omextract")
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun decode(axml: ByteArray, arsc: ByteArray?, id2Name: Boolean): String? {
        if (!isAvailable) return null
        return try {
            nativeDecodeAxml(axml, arsc, id2Name)
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    private external fun nativeDecodeAxml(axml: ByteArray, arsc: ByteArray?, id2Name: Boolean): String?
}
