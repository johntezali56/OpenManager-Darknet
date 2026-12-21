/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.sftp.client

import net.schmizz.sshj.Config
import net.schmizz.sshj.common.Factory

/**
 * The order in which the client offers sshj's ciphers and MACs; the server takes the first of
 * the client's list that it supports, so the order is the preference. Nothing is added or removed:
 * a server that only speaks an old algorithm still connects.
 *
 * sshj offers `aes128-cbc` right after ChaCha20-Poly1305, so a server without ChaCha (FIPS builds,
 * some appliances, older Dropbear) gets CBC with `hmac-sha1` (encrypt-and-MAC, the mode of
 * CVE-2008-5161). AEAD ciphers authenticate in the same pass that encrypts and need no MAC; CTR
 * comes before CBC, and among MACs encrypt-then-MAC comes first. Measured with sshj 0.40.0 and
 * BouncyCastle 1.86 (all of sshj's crypto runs on BouncyCastle), 32 KiB packets on one core:
 * chacha20-poly1305 66–84 MB/s, aes128-gcm 53, aes128-ctr + hmac-sha2-512-etm 50,
 * aes128-ctr + hmac-sha2-256-etm 47, aes128-cbc + hmac-sha1 40.
 */
object SshAlgorithmPreference {
    val CIPHERS = listOf(
        "chacha20-poly1305@openssh.com",
        "aes128-gcm@openssh.com",
        "aes256-gcm@openssh.com",
        "aes128-ctr",
        "aes192-ctr",
        "aes256-ctr"
    )

    /** SHA-512 runs on 64-bit words: on a 64-bit CPU it hashes faster than SHA-256. */
    val MACS = listOf(
        "hmac-sha2-512-etm@openssh.com",
        "hmac-sha2-256-etm@openssh.com",
        "hmac-sha1-etm@openssh.com",
        "hmac-sha2-512",
        "hmac-sha2-256"
    )

    /** [items] with those named in [preferred] first, in that order, and the rest as they were. */
    fun <T> reorder(items: List<T>, preferred: List<String>, name: (T) -> String): List<T> {
        val rank = HashMap<String, Int>(preferred.size * 2)
        preferred.forEachIndexed { index, it -> rank.putIfAbsent(it, index) }
        // A stable sort: unranked items keep their order after the ranked ones.
        return items.sortedBy { rank[name(it)] ?: Int.MAX_VALUE }
    }

    fun apply(config: Config) {
        config.cipherFactories = reorder(config.cipherFactories, CIPHERS, Factory.Named<*>::getName)
        config.macFactories = reorder(config.macFactories, MACS, Factory.Named<*>::getName)
    }
}
