package com.elonext.poco.voice.model

import com.elonext.poco.voice.contracts.VoiceModelFile
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream

/** Trecho de um pacote que contém vários arquivos: `endereço#bytes=primeiro-último`, os dois incluídos, como no cabeçalho Range do HTTP. */
public class SourceRange private constructor(public val url: String, public val first: Long, public val last: Long) {
    public val length: Long get() = last - first + 1

    /** Separa o trecho do pacote inteiro. Quem já baixou só o trecho não precisa disto. Fecha [whole] junto. */
    public fun cut(whole: InputStream): InputStream {
        var skip = first
        val junk = ByteArray(1 shl 16)
        while (skip > 0) { val n = whole.read(junk, 0, minOf(skip, junk.size.toLong()).toInt()); if (n < 0) throw EOFException("Pacote menor que o esperado"); skip -= n }
        return object : FilterInputStream(whole) {
            private var left = length
            override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                if (left <= 0) -1 else super.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
            override fun skip(n: Long): Long = super.skip(minOf(n, left)).also { left -= it }
            override fun available(): Int = minOf(super.available().toLong(), left).toInt()
            override fun markSupported(): Boolean = false
        }
    }

    public companion object {
        private val FORM = Regex("(.+)#bytes=(\\d{1,15})-(\\d{1,15})")

        /** null quando a origem é um arquivo inteiro. */
        public fun of(file: VoiceModelFile): SourceRange? {
            val (url, first, last) = FORM.matchEntire(file.source)?.destructured ?: return null
            val range = SourceRange(url, first.toLong(), last.toLong())
            require(range.length == file.bytes) { "Trecho de ${file.name} com tamanho diferente do arquivo" }
            return range
        }
    }
}
