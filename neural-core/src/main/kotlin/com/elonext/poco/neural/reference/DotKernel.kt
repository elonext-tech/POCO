package com.elonext.poco.neural.reference

/** Produto escalar int8 usado pelo engine de referência. Todas as implementações devolvem o mesmo inteiro. */
public interface DotKernel {
    public val name: String
    public fun dot(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int, length: Int): Int
}
