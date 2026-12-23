package com.elonext.poco.neural.reference

/** Rotina básica em Kotlin, disponível em qualquer aparelho. */
public object BasicDotKernel : DotKernel {
    override val name: String = "kotlin"

    override fun dot(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int, length: Int): Int {
        var sum = 0
        for (i in 0 until length) sum += a[aOffset + i] * b[bOffset + i]
        return sum
    }
}
