package com.elonext.poco.instant.language

import com.elonext.poco.instant.contracts.Similarity

/** Damerau-Levenshtein sobre a grafia fonética; palavra curta só casa exata ou pelo som. */
public object FuzzyMatcher : Similarity {
    private const val SAME_SOUND = 0.95f
    private const val SHORT = 3
    private const val MAX_LENGTH = 48

    override fun of(a: String, b: String): Float = if (a == b) 1f else ofKeys(phonetic(a), phonetic(b), minOf(a.length, b.length))

    /** Para quem já guarda as chaves prontas; [shortest] é o tamanho da menor palavra escrita. */
    internal fun ofKeys(a: String, b: String, shortest: Int): Float {
        if (a.isEmpty() || b.isEmpty() || a.length > MAX_LENGTH || b.length > MAX_LENGTH) return 0f
        if (a == b) return SAME_SOUND
        val longest = maxOf(a.length, b.length)
        val limit = maxOf(1, longest / 3)
        if (shortest <= SHORT || kotlin.math.abs(a.length - b.length) > limit || hasDigit(a) || hasDigit(b)) return 0f
        val distance = distance(a, b, limit)
        return if (distance > limit) 0f else SAME_SOUND * (1f - distance.toFloat() / longest)
    }

    private fun hasDigit(text: String): Boolean = text.any { it in '0'..'9' }

    /** Devolve [limit] + 1 assim que a diferença passa do limite. */
    internal fun distance(a: String, b: String, limit: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        var older = IntArray(b.length + 1)
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            var best = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var value = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) value = minOf(value, older[j - 2] + 1)
                current[j] = value
                if (value < best) best = value
            }
            if (best > limit) return limit + 1
            val recycled = older
            older = previous
            previous = current
            current = recycled
        }
        return previous[b.length]
    }

    /** Letras que soam igual no português viram a mesma; espaços e letras dobradas somem. */
    internal fun phonetic(word: String): String {
        val out = StringBuilder(word.length)
        var i = 0
        while (i < word.length) {
            val next = if (i + 1 < word.length) word[i + 1] else ' '
            var used = 1
            val sound = when (val c = word[i]) {
                'p' -> if (next == 'h') { used = 2; 'f' } else c
                'c' -> when (next) {
                    'h' -> { used = 2; 'x' }
                    'e', 'i', 'y' -> 's'
                    'k' -> { used = 2; 'k' }
                    // O "ç" chega aqui sem cedilha: "configuracoes".
                    'a', 'o' -> if (word.startsWith("ao", i + 1) || word.startsWith("oes", i + 1)) 's' else 'k'
                    else -> 'k'
                }
                's' -> if (next == 'h') { used = 2; 'x' } else c
                'q' -> { if (next == 'u') used = 2; 'k' }
                'z' -> 's'
                'w' -> 'u'
                'y' -> 'i'
                'l' -> if (next == 'h') { used = 2; 'l' } else c
                'n' -> if (next == 'h') { used = 2; 'n' } else c
                'h', ' ' -> { i++; continue }
                else -> c
            }
            // "omenta", "almenta": au e al antes de consoante viram o na fala rápida.
            if (sound == 'a' && i + 2 < word.length && (next == 'u' || next == 'l' && word[i + 2] !in "aeiouhl ")) { i += 2; if (out.isEmpty() || out.last() != 'o') out.append('o'); continue }
            i += used
            if (out.isEmpty() || out.last() != sound || sound in '0'..'9') out.append(sound)
        }
        // "vulumi", "abri": a vogal final átona soa como i ou u.
        // "celula", "natau", "son": o r, o l e o n do fim mudam ou somem na fala.
        if (word.length > 4 && out.length > 3 && out.last() == 'r') out.setLength(out.length - 1)
        else if (out.length > 2 && out.last() == 'l') out.setCharAt(out.length - 1, 'u')
        else if (out.length > 2 && out.last() == 'n') out.setCharAt(out.length - 1, 'm')
        if (out.length > 1) when (out.last()) {
            'e' -> out.setCharAt(out.length - 1, 'i')
            'o' -> out.setCharAt(out.length - 1, 'u')
            's' -> if (out.length > 3) when (out[out.length - 2]) {
                'e' -> out.setCharAt(out.length - 2, 'i')
                'o' -> out.setCharAt(out.length - 2, 'u')
                else -> Unit
            }
            else -> Unit
        }
        return out.toString()
    }
}
