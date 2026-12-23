package com.elonext.poco.memory.tensor

import java.nio.Buffer
import java.nio.ByteBuffer

private val ZEROS = ByteArray(8192)

/** A chamada passa por [Buffer]: ByteBuffer só redefine clear, position e limit a partir da API 28, e o mínimo aqui é a 27. */
internal fun Buffer.window(start: Int = 0, length: Int = capacity() - start) {
    clear()
    limit(start + length)
    position(start)
}

/** Zera o buffer inteiro e o deixa na posição 0. */
internal fun ByteBuffer.wipe() {
    window()
    while (hasRemaining()) put(ZEROS, 0, minOf(ZEROS.size, remaining()))
    window()
}
