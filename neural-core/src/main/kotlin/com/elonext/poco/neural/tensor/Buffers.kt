package com.elonext.poco.neural.tensor

import java.nio.Buffer

/**
 * Seleciona [length] bytes a partir de [start], ou tudo. A chamada passa por [Buffer] de propósito: ByteBuffer só redefine
 * clear, position e limit a partir do Android 9 (API 28), e usá-los diretamente encerraria o aplicativo no Android 8.1.
 */
internal fun Buffer.window(start: Int = 0, length: Int = capacity() - start) {
    clear()
    limit(start + length)
    position(start)
}
