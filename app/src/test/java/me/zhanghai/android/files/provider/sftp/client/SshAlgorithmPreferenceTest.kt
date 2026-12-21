/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.sftp.client

import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.transport.cipher.Cipher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SshAlgorithmPreferenceTest {

    private fun names(factories: List<net.schmizz.sshj.common.Factory.Named<*>>) = factories.map { it.name }

    @Test
    fun aeadCiphersComeFirstThenCtrAndNothingIsDropped() {
        val before = DefaultConfig()
        val after = DefaultConfig().also(SshAlgorithmPreference::apply)
        val ciphers = names(after.cipherFactories)
        assertEquals(SshAlgorithmPreference.CIPHERS, ciphers.take(SshAlgorithmPreference.CIPHERS.size))
        assertEquals(names(before.cipherFactories).sorted(), ciphers.sorted())
        // Legacy fallbacks keep sshj's order after the preferred ones.
        val legacy = names(before.cipherFactories).filter { it !in SshAlgorithmPreference.CIPHERS }
        assertEquals(legacy, ciphers.drop(SshAlgorithmPreference.CIPHERS.size))
        assertEquals("aes128-cbc", legacy.first())
    }

    @Test
    fun encryptThenMacComesFirstAndNothingIsDropped() {
        val before = DefaultConfig()
        val after = DefaultConfig().also(SshAlgorithmPreference::apply)
        val macs = names(after.macFactories)
        assertEquals(SshAlgorithmPreference.MACS, macs.take(SshAlgorithmPreference.MACS.size))
        assertEquals(names(before.macFactories).sorted(), macs.sorted())
        assertEquals(names(before.macFactories).size, macs.size)
    }

    @Test
    fun reorderIsStableAndIgnoresUnknownNames() {
        val items = listOf("d", "a", "c", "b", "e")
        assertEquals(listOf("b", "a", "d", "c", "e"), SshAlgorithmPreference.reorder(items, listOf("b", "x", "a", "b")) { it })
        assertEquals(items, SshAlgorithmPreference.reorder(items, emptyList()) { it })
    }

    /** The preferred AEAD ciphers really work on this BouncyCastle: a packet round trip. */
    @Test
    fun preferredAeadCiphersRoundTrip() {
        SecurityProviderHelper.ensureInitialized()
        val config = DefaultConfig().also(SshAlgorithmPreference::apply)
        for (factory in config.cipherFactories.take(3)) {
            val key = ByteArray(64) { (it * 7).toByte() }
            val iv = ByteArray(32) { (it * 3 + 1).toByte() }
            val plain = ByteArray(4 + 1024) { (it * 13).toByte() }
            val tag = factory.create().authenticationTagSize
            val packet = plain.copyOf(plain.size + tag)
            factory.create().apply {
                init(Cipher.Mode.Encrypt, key, iv)
                setSequenceNumber(9)
                updateWithAAD(packet, 0, 4, plain.size - 4)
            }
            assertFalse(factory.name, packet.copyOfRange(4, plain.size).contentEquals(plain.copyOfRange(4, plain.size)))
            factory.create().apply {
                init(Cipher.Mode.Decrypt, key, iv)
                setSequenceNumber(9)
                updateWithAAD(packet, 0, 4, plain.size - 4)
            }
            assertArrayEquals(factory.name, plain, packet.copyOf(plain.size))
        }
    }
}
