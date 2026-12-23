package com.elonext.poco.core.catalog

import com.elonext.poco.core.contracts.EngineError
import com.elonext.poco.core.contracts.EngineProvider
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.Outcome
import java.security.GeneralSecurityException
import java.security.PublicKey
import java.security.Signature

/** Pacote de atualização: somente dados. O transporte pertence ao pilar 19 (Smart Updates). */
public class SignedCatalogUpdate(public val payload: ByteArray, public val signature: ByteArray)

/** Guarda a última atualização aceita. O conteúdo é autenticado de novo a cada leitura. */
public interface CatalogUpdateStore : EngineProvider {
    public fun load(): SignedCatalogUpdate?
    public fun save(update: SignedCatalogUpdate)
    public fun clear()
}

/**
 * Aceita uma atualização apenas quando a assinatura ECDSA P-256/SHA-256 confere com a chave
 * pública recebida, o conteúdo é válido e a versão é mais nova. O conteúdo é interpretado
 * como dados tipados: não existe caminho que carregue ou execute código.
 */
public class CatalogUpdateVerifier(private val trustedKey: PublicKey) {
    public fun verify(update: SignedCatalogUpdate, installed: PocoCatalog): Outcome<PocoCatalog> {
        if (update.payload.size > CatalogParser.MAX_BYTES) return rejected("tamanho acima do limite")
        val authentic = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(trustedKey)
                update(update.payload)
                verify(update.signature)
            }
        } catch (e: GeneralSecurityException) {
            return Outcome.Failed(EngineError.of(ErrorCode.CATALOG_SIGNATURE_REJECTED, e))
        }
        if (!authentic) return rejected("assinatura não confere")
        val parsed = CatalogParser.parse(update.payload)
        val candidate = parsed.valueOrNull() ?: return parsed
        if (compareVersions(candidate.version, installed.version) <= 0) return rejected(NOT_NEWER)
        return parsed
    }

    private fun rejected(why: String) = Outcome.Failed(EngineError(ErrorCode.CATALOG_SIGNATURE_REJECTED, why))

    internal companion object {
        const val NOT_NEWER = "versão não é mais nova"

        fun compareVersions(a: String, b: String): Int {
            val x = a.split('.').map { it.toIntOrNull() ?: -1 }
            val y = b.split('.').map { it.toIntOrNull() ?: -1 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = x.getOrElse(i) { -1 }.compareTo(y.getOrElse(i) { -1 })
                if (c != 0) return c
            }
            return 0
        }
    }
}
