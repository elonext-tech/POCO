package com.elonext.poco.instant.runtime

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.instant.contracts.InputSource
import com.elonext.poco.instant.contracts.InstantRequest

/**
 * Evita a segunda execução causada por evento repetido. O identificador decide sempre, entre os últimos 256; o texto só conta para voz,
 * onde o reconhecedor costuma entregar a mesma frase final duas vezes. Quem digita ou toca de novo quer repetir.
 */
public class DuplicateGuard(private val speechRepeatMs: Long, private val clock: EngineClock = EngineClock.System) {
    private val seen = LinkedHashSet<String>()
    private var lastSpeech: Int? = null
    private var lastSpeechNs = 0L

    @Synchronized
    public fun accept(request: InstantRequest): Boolean {
        request.id?.let { id ->
            if (!seen.add(id)) return false
            if (seen.size > MAX_IDS) seen.remove(seen.first())
        }
        if (request.source != InputSource.SPEECH) return true
        val now = clock.monotonicNs()
        val text = request.text.trim().lowercase().hashCode()
        val repeated = lastSpeech == text && now - lastSpeechNs < speechRepeatMs * 1_000_000
        lastSpeech = text
        lastSpeechNs = now
        return !repeated
    }

    private companion object { const val MAX_IDS = 256 }
}
