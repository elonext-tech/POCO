package com.elonext.poco.voice.android.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.elonext.poco.voice.speaker.VoiceVault
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** De onde vem a chave. No aparelho ela nunca sai do Android Keystore. */
internal interface KeySource {
    fun find(): SecretKey?
    fun create(): SecretKey

    /** Verdadeiro quando a chave não existe mais. */
    fun delete(): Boolean
}

/**
 * Cofre da voz: AES-GCM com chave do Android Keystore, em arquivo fora do backup do Android. Sem a chave o arquivo não serve para nada, e
 * [erase] apaga os dois.
 */
public class KeystoreVault internal constructor(private val file: File, private val keys: KeySource) : VoiceVault {
    /** [name] separa cofres do mesmo aplicativo; só letras, números, `-` e `_`. */
    public constructor(context: Context, name: String = "voz") : this(File(context.noBackupFilesDir, "poco-voice/${checked(name)}.bin"), AndroidKeys("poco-voice-$name"))

    private val temporary = File(file.path + ".novo")

    @Synchronized
    override fun write(bytes: ByteArray): Unit = guarded {
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, keys.find() ?: keys.create())
        cipher.updateAAD(HEADER)
        val sealed = cipher.doFinal(bytes)
        val iv = cipher.iv
        if (iv.size != IV) throw IOException("Vetor inicial inesperado")
        val folder = file.parentFile!!
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Pasta indisponível")
        try {
            FileOutputStream(temporary).use { it.write(HEADER); it.write(iv); it.write(sealed); it.fd.sync() }
            if (!temporary.renameTo(file)) throw IOException("Gravação não concluída")
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    override fun read(): ByteArray? = guarded {
        if (!file.exists()) return null
        if (file.length() > MAX_BYTES) throw IOException("Arquivo grande demais")
        val data = file.readBytes()
        if (data.size < HEADER.size + IV || !data.copyOf(HEADER.size).contentEquals(HEADER)) throw IOException("Formato desconhecido")
        val key = keys.find() ?: throw IOException("Chave ausente")
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, data, HEADER.size, IV))
        cipher.updateAAD(HEADER)
        cipher.doFinal(data, HEADER.size + IV, data.size - HEADER.size - IV)
    }

    @Synchronized
    override fun erase(): Boolean {
        val key = try { keys.delete() } catch (_: GeneralSecurityException) { false } catch (_: IOException) { false }
        file.delete()
        temporary.delete()
        return key && !file.exists() && !temporary.exists()
    }

    private inline fun <T> guarded(block: () -> T): T =
        try { block() } catch (e: GeneralSecurityException) { throw IOException("Cofre ilegível", e) } catch (e: IllegalStateException) { throw IOException("Cofre indisponível", e) }

    private class AndroidKeys(private val alias: String) : KeySource {
        private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }
        override fun find(): SecretKey? = store().getKey(alias, null) as SecretKey?
        override fun create(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build(),
            )
            generateKey()
        }
        override fun delete(): Boolean = store().run { deleteEntry(alias); !containsAlias(alias) }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val IV = 12
        const val TAG_BITS = 128
        const val MAX_BYTES = 1L shl 20
        val HEADER = byteArrayOf('P'.code.toByte(), 'V'.code.toByte(), 1)
        fun checked(name: String): String { require(Regex("[A-Za-z0-9_-]{1,40}").matches(name)) { "Nome de cofre inválido" }; return name }
    }
}
