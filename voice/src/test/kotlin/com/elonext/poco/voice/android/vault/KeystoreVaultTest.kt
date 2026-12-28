package com.elonext.poco.voice.android.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Cifra e arquivo com chave comum; a chave do Android Keystore de verdade é conferida em aparelho ou emulador. */
class KeystoreVaultTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Keys : KeySource {
        var key: SecretKey? = null
        override fun find() = key
        override fun create(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { key = it }
        override fun delete(): Boolean { key = null; return true }
    }

    private val keys = Keys()
    private val file by lazy { File(tmp.root, "cofre/voz.bin") }
    private val vault by lazy { KeystoreVault(file, keys) }
    private val secret = "vetor da voz 0.123".encodeToByteArray()

    @Test fun `guarda cifrado, le e troca`() {
        assertNull(vault.read())
        vault.write(secret)
        assertArrayEquals(secret, vault.read())
        val first = file.readBytes()
        assertFalse(String(first, Charsets.ISO_8859_1).contains("vetor"))
        vault.write(secret)
        assertFalse("vetor inicial repetido", first.contentEquals(file.readBytes()))
    }

    @Test fun `apagar remove chave e arquivo`() {
        vault.write(secret)
        File(file.path + ".novo").writeText("sobra")
        assertTrue(vault.erase())
        assertNull(keys.key)
        assertTrue(file.parentFile!!.list()!!.isEmpty())
        assertNull(vault.read())
    }

    @Test fun `arquivo alterado, cortado ou sem chave nao e lido`() {
        vault.write(secret)
        val good = file.readBytes()
        for (bad in listOf(good.copyOf().also { it[good.size - 1] = (it[good.size - 1] + 1).toByte() }, good.copyOf().also { it[2] = 9 }, good.copyOf(20), ByteArray(0))) {
            file.writeBytes(bad)
            assertThrows(IOException::class.java) { vault.read() }
        }
        file.writeBytes(good)
        keys.key = null
        assertThrows(IOException::class.java) { vault.read() }
    }
}
