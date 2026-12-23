package com.elonext.poco.neural.android

import android.content.Context
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.RuntimeCapabilities
import com.elonext.poco.core.runtime.RuntimeProvider
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.neural.reference.DotKernel

/** Rotina escolhida e o motivo, sempre preenchido. */
public class KernelChoice(public val kernel: DotKernel, public val reason: String) {
    public val name: String get() = kernel.name
}

/**
 * Rotinas ARM do POCO Engine (I8MM, DOTPROD, NEON) para o engine de referência. O JNI recebe vetores inteiros,
 * então trechos são copiados: a cópia custa tempo e o ganho só pode ser afirmado com medição em aparelho.
 */
public class NativeDotKernel private constructor(private val runtime: RuntimeProvider, kernel: String) : DotKernel {
    override val name: String = "poco-native-$kernel"

    override fun dot(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int, length: Int): Int =
        runtime.dotI8(a.section(aOffset, length), b.section(bOffset, length))

    private fun ByteArray.section(offset: Int, length: Int) = if (offset == 0 && length == size) this else copyOfRange(offset, offset + length)

    public companion object {
        /** Só usa a rotina nativa se o diagnóstico do POCO Engine a comprovou neste aparelho. */
        public fun select(context: Context, engine: PocoEngine): KernelChoice = select(
            PocoEngineFactory.providers(context).runtimes, engine.capabilities.value, engine.snapshot.value?.hardware?.cpu?.activeKernel ?: "desconhecida",
        )

        internal fun select(runtimes: List<RuntimeProvider>, capabilities: CapabilitySnapshot, activeKernel: String): KernelChoice {
            val capability = RuntimeCapabilities.id(Backend.CPU_OPTIMIZED, Operation.DOT_I8)
            val native = runtimes.firstOrNull { it.backend == Backend.CPU_OPTIMIZED && it.supports(Operation.DOT_I8) }
            return when {
                native == null -> KernelChoice(BasicDotKernel, "Biblioteca nativa do POCO Engine indisponível")
                activeKernel == BasicDotKernel.name -> KernelChoice(BasicDotKernel, "O processador não oferece rotina ARM comprovada; a básica dispensa o JNI")
                !capabilities.verified(capability) -> KernelChoice(BasicDotKernel, "$capability não comprovada (${capabilities.state(capability)})")
                else -> KernelChoice(NativeDotKernel(native, activeKernel), "$capability comprovada pelo diagnóstico; rotina $activeKernel")
            }
        }
    }
}

/** Kotlin puro: funciona em qualquer aparelho e define o resultado correto. */
internal object BasicDotKernel : DotKernel {
    override val name: String = "basic"
    override fun dot(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int, length: Int): Int {
        var sum = 0
        for (i in 0 until length) sum += a[aOffset + i] * b[bOffset + i]
        return sum
    }
}
