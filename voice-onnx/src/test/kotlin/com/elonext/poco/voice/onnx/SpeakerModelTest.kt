package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.speaker.SpeakerProfiles
import com.elonext.poco.voice.speaker.VoiceConsent
import com.elonext.poco.voice.speaker.VoiceMatch
import com.elonext.poco.voice.speaker.VoiceVault
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import java.io.File

/** CAM++ em vozes humanas: o limiar sai dos locutores de ajuste e é conferido nos do conjunto final, que são outras pessoas. */
@Category(RealModel::class)
class SpeakerModelTest {
    private class Memory : VoiceVault {
        private var bytes: ByteArray? = null
        override fun write(bytes: ByteArray) { this.bytes = bytes }
        override fun read() = bytes
        override fun erase() = (bytes != null).also { bytes = null }
    }

    /** Quem tem quatro clipes ou mais cadastra três e é conferido nos outros; todos os demais locutores tentam passar por ele. */
    private fun measure(lists: List<String>, threshold: Float): Map<String, List<Float>> {
        val clips = lists.flatMap { Json.parseToJsonElement(Lab.corpus.resolve("$it.json").toFile().readText()).jsonArray }.map { it.jsonObject }
            .mapNotNull { c -> c["speaker"]?.jsonPrimitive?.contentOrNull?.let { it to Lab.corpus.resolve(c.getValue("file").jsonPrimitive.content) } }.groupBy({ it.first }, { it.second })
        val same = ArrayList<Float>(); val other = ArrayList<Float>()
        CampPlusEncoder("campplus", Lab.models.resolve("spk/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx")).use { encoder ->
            val consent = VoiceConsent.of(true, 1)
            for ((owner, files) in clips.filterValues { it.size >= 4 }) {
                val profiles = SpeakerProfiles(Memory(), encoder, 0f)
                profiles.enroll(consent, files.take(3).map(Lab::wav))
                files.drop(3).take(5).forEach { file -> profiles.check(Lab.wav(file)).similarity?.let { same += it } }
                clips.filterKeys { it != owner }.values.map { it.first() }.take(60).forEach { file -> profiles.check(Lab.wav(file)).similarity?.let { other += it } }
            }
        }
        val rejected = same.count { it < threshold }; val accepted = other.count { it >= threshold }
        println("LOCUTOR $lists limiar=$threshold mesma pessoa recusada $rejected/${same.size}, outra pessoa aceita $accepted/${other.size}")
        System.getProperty("poco.voice.report")?.let { dir ->
            File(dir).mkdirs()
            File(dir, "locutor-${lists.first()}.json").writeText("{\"lists\":[${lists.joinToString { "\"$it\"" }}],\"threshold\":$threshold,\"samePerson\":${same.size},\"falseRejects\":$rejected,\"otherPerson\":${other.size},\"falseAccepts\":$accepted}\n")
        }
        return mapOf("same" to same, "other" to other)
    }

    @Test fun `limiar sai dos locutores de ajuste`() {
        val scores = measure(listOf("ajuste", "comandos-ajuste"), SpeakerProfiles.CAMPPLUS_THRESHOLD)
        for (t in 30..80 step 5) println("limiar ${t / 100f}: recusa ${scores.getValue("same").count { it < t / 100f }} aceita ${scores.getValue("other").count { it >= t / 100f }}")
        assertTrue(scores.getValue("other").count { it >= SpeakerProfiles.CAMPPLUS_THRESHOLD } <= scores.getValue("other").size / 100)
    }

    @Test fun `conjunto final mede falsa aceitacao e falsa rejeicao`() {
        val scores = measure(listOf("final", "comandos-final"), SpeakerProfiles.CAMPPLUS_THRESHOLD)
        assertTrue(scores.getValue("same").isNotEmpty() && scores.getValue("other").size > 500)
    }
}
