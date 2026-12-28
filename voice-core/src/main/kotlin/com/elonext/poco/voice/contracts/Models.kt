package com.elonext.poco.voice.contracts

import kotlinx.serialization.Serializable

@Serializable
public enum class VoiceModelRole { VOICE_DETECTOR, FAST_RECOGNIZER, CAREFUL_RECOGNIZER, SPEAKER, SYNTHESIZER }

@Serializable
public data class VoiceModelFile(val name: String, val bytes: Long, val sha256: String, /** De onde baixar; o aplicativo decide se e quando. */ val source: String)

/** Modelo do catálogo. Nada disto vai no APK. */
@Serializable
public data class VoiceModel(
    val id: String,
    val version: String,
    val role: VoiceModelRole,
    val files: List<VoiceModelFile>,
    val license: String,
    val licenseUrl: String,
    val attribution: String,
    /** Pico medido com o modelo carregado e em uso. */
    val memoryBytes: Long,
    /** RAM total mínima do aparelho. */
    val minDeviceRamMb: Int,
    val abis: Set<String> = setOf("arm64-v8a", "armeabi-v7a", "x86_64"),
) {
    val bytes: Long get() = files.sumOf { it.bytes }
}

/** O que falta para usar um recurso de voz, em vez de fingir que ele existe. */
@Serializable
public enum class ModelGap { NOT_INSTALLED, CORRUPTED, NOT_ENOUGH_RAM, UNSUPPORTED_ABI, NOT_ADMITTED, LOAD_FAILED }
