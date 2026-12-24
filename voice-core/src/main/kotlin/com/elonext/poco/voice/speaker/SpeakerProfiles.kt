package com.elonext.poco.voice.speaker

import com.elonext.poco.voice.contracts.SpeakerEncoder
import com.elonext.poco.voice.contracts.VoicePrint
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import kotlin.math.sqrt

/** Guarda cifrada de um único bloco. No Android usa chave do Keystore. */
public interface VoiceVault {
    @Throws(IOException::class) public fun write(bytes: ByteArray)

    /** null quando não há nada guardado; [IOException] quando há e não dá para ler. */
    @Throws(IOException::class) public fun read(): ByteArray?

    /** Apaga os dados e a chave. Verdadeiro só quando não sobrou nada no disco. */
    public fun erase(): Boolean
}

/** Autorização da própria pessoa para guardar a voz dela. Só o aplicativo cria uma, depois do sim explícito. */
public class VoiceConsent private constructor(public val grantedAtMillis: Long) {
    public companion object {
        /** [accepted] é a resposta da pessoa à pergunta sobre guardar a voz; sem ela não há autorização. */
        public fun of(accepted: Boolean, nowMillis: Long): VoiceConsent? = if (accepted) VoiceConsent(nowMillis) else null
    }
}

@Serializable
public enum class EnrollProblem { NO_CONSENT, TOO_FEW_SAMPLES, SAMPLES_TOO_DIFFERENT, NOT_ENOUGH_SPEECH, STORAGE }

public sealed interface Enrollment {
    public data class Saved(val samples: Int) : Enrollment
    public data class Refused(val problem: EnrollProblem) : Enrollment
}

@Serializable
public enum class VoiceMatch { SAME_VOICE, OTHER_VOICE, NO_PROFILE, NOT_ENOUGH_SPEECH, UNREADABLE }

/** Semelhança de voz. Gravação, imitação e voz sintética enganam qualquer modelo destes. */
public data class SpeakerCheck(val match: VoiceMatch, val similarity: Float? = null) {
    /** Sempre falso, por definição: voz ajuda a personalizar, nunca autoriza pagamento, desbloqueio, compra nem exclusão. */
    public val authorizesSensitive: Boolean get() = false
}

/**
 * Perfil de voz do dono do aparelho. Guarda só o vetor médio, nunca o áudio, e só com consentimento. [threshold] é o cosseno mínimo e vem da
 * medição de falsa aceitação do modelo usado.
 */
public class SpeakerProfiles(private val vault: VoiceVault, private val encoder: SpeakerEncoder, private val threshold: Float) {
    init { require(threshold in 0f..1f) { "limiar=$threshold" } }

    @Serializable
    private class Stored(val model: String, val consentAt: Long, val samples: Int, val print: List<Float>)

    private val lock = Any()

    /** Cria ou troca o perfil com [MIN_SAMPLES] ou mais falas da mesma pessoa. */
    public fun enroll(consent: VoiceConsent?, samples: List<FloatArray>): Enrollment = synchronized(lock) {
        if (consent == null) return Enrollment.Refused(EnrollProblem.NO_CONSENT)
        if (samples.size < MIN_SAMPLES) return Enrollment.Refused(EnrollProblem.TOO_FEW_SAMPLES)
        val prints = samples.map { encoder.encode(it)?.values ?: return Enrollment.Refused(EnrollProblem.NOT_ENOUGH_SPEECH) }
        val center = mean(prints) ?: return Enrollment.Refused(EnrollProblem.SAMPLES_TOO_DIFFERENT)
        // Uma amostra de outra pessoa estragaria o perfil inteiro.
        if (prints.any { cosine(it, center) < threshold }) return Enrollment.Refused(EnrollProblem.SAMPLES_TOO_DIFFERENT)
        save(Stored(encoder.modelId, consent.grantedAtMillis, prints.size, center.toList()))
    }

    /** Aproxima o perfil de uma fala nova da mesma pessoa; fala que não combina é recusada. */
    public fun update(consent: VoiceConsent?, sample: FloatArray): Enrollment = synchronized(lock) {
        if (consent == null) return Enrollment.Refused(EnrollProblem.NO_CONSENT)
        val old = try { load() } catch (_: IOException) { null } ?: return Enrollment.Refused(EnrollProblem.TOO_FEW_SAMPLES)
        val fresh = encoder.encode(sample)?.values ?: return Enrollment.Refused(EnrollProblem.NOT_ENOUGH_SPEECH)
        val center = old.print.toFloatArray()
        if (fresh.size != center.size || cosine(fresh, center) < threshold) return Enrollment.Refused(EnrollProblem.SAMPLES_TOO_DIFFERENT)
        val weight = minOf(old.samples, MAX_WEIGHT)
        val moved = mean(List(weight) { center } + listOf(fresh)) ?: return Enrollment.Refused(EnrollProblem.SAMPLES_TOO_DIFFERENT)
        save(Stored(encoder.modelId, consent.grantedAtMillis, old.samples + 1, moved.toList()))
    }

    public fun check(samples: FloatArray): SpeakerCheck = synchronized(lock) {
        val stored = try { load() } catch (_: IOException) { return SpeakerCheck(VoiceMatch.UNREADABLE) } ?: return SpeakerCheck(VoiceMatch.NO_PROFILE)
        val print: VoicePrint = encoder.encode(samples) ?: return SpeakerCheck(VoiceMatch.NOT_ENOUGH_SPEECH)
        if (print.values.size != stored.print.size) return SpeakerCheck(VoiceMatch.UNREADABLE)
        val similarity = cosine(print.values, stored.print.toFloatArray())
        SpeakerCheck(if (similarity >= threshold) VoiceMatch.SAME_VOICE else VoiceMatch.OTHER_VOICE, similarity)
    }

    /** Apaga o perfil do disco. Não depende de consentimento nem do modelo. */
    public fun delete(): Boolean = synchronized(lock) { vault.erase() }

    private fun save(profile: Stored): Enrollment = try {
        vault.write(JSON.encodeToString(profile).encodeToByteArray())
        Enrollment.Saved(profile.samples)
    } catch (_: IOException) { Enrollment.Refused(EnrollProblem.STORAGE) }

    /** Perfil de outro modelo não serve: os vetores não se comparam. */
    private fun load(): Stored? {
        val bytes = vault.read() ?: return null
        val p = try { JSON.decodeFromString<Stored>(bytes.decodeToString()) } catch (e: SerializationException) { throw IOException("Perfil ilegível", e) }
        return p.takeIf { it.model == encoder.modelId }
    }

    public companion object {
        public const val MIN_SAMPLES: Int = 3

        /** Limiar do CAM++, escolhido nos locutores de ajuste; medidas em `docs/voice/BENCHMARK.md`. */
        public const val CAMPPLUS_THRESHOLD: Float = 0.55f
        private const val MAX_WEIGHT = 10
        private val JSON = Json

        internal fun cosine(a: FloatArray, b: FloatArray): Float {
            var dot = 0.0; var x = 0.0; var y = 0.0
            for (i in a.indices) { dot += a[i] * b[i]; x += a[i] * a[i]; y += b[i] * b[i] }
            return if (x == 0.0 || y == 0.0) 0f else (dot / sqrt(x * y)).toFloat()
        }

        private fun mean(prints: List<FloatArray>): FloatArray? {
            if (prints.any { it.size != prints[0].size }) return null
            val sum = FloatArray(prints[0].size) { i -> prints.sumOf { it[i].toDouble() }.toFloat() }
            val size = sqrt(sum.sumOf { (it * it).toDouble() }).toFloat()
            return if (size < 1e-6f) null else FloatArray(sum.size) { sum[it] / size }
        }
    }
}
