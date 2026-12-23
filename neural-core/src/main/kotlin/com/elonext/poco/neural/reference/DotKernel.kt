package com.elonext.poco.neural.reference

/** Produto escalar de inteiros de 8 bits. Toda implementação devolve exatamente o mesmo resultado. */
public interface DotKernel {
    public val name: String
    public fun dot(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int, length: Int): Int
}
