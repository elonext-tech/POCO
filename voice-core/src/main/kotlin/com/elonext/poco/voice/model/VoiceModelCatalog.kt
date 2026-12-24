package com.elonext.poco.voice.model

import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelFile
import com.elonext.poco.voice.contracts.VoiceModelRole

/**
 * Modelos conferidos por este projeto. Tamanho e SHA-256 vêm dos arquivos usados nos testes; a memória é a própria do processo, medida em
 * computador x86 com 2 threads, e não é medida de aparelho POCO. Licenças e procedência: `docs/voice/MODELS.md`.
 */
public object VoiceModelCatalog {
    private const val HF = "https://huggingface.co"
    private const val MB = 1_000_000L

    public val sileroVad: VoiceModel = VoiceModel(
        id = "silero-vad", version = "6.2.1", role = VoiceModelRole.VOICE_DETECTOR,
        files = listOf(
            VoiceModelFile(
                "silero_vad.onnx", 2_327_524, "1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3",
                "https://raw.githubusercontent.com/snakers4/silero-vad/v6.2.1/src/silero_vad/data/silero_vad.onnx",
            ),
        ),
        license = "MIT", licenseUrl = "https://github.com/snakers4/silero-vad/blob/v6.2.1/LICENSE", attribution = "Silero Team",
        memoryBytes = 12 * MB, minDeviceRamMb = 1_500,
    )

    private const val KROKO = "$HF/Banafo/Kroko-ASR/resolve/d45212aeb212dd66083dd22710c9954f40ff8cc1/Kroko-PT-Community-64-L-Streaming-001.data"

    /**
     * Reconhecedor rápido em tempo real. A origem oficial é um pacote só, com os quatro arquivos sem compressão; o trecho de cada um está no
     * endereço, e [SourceRange] o separa.
     */
    public val krokoPortuguese: VoiceModel = VoiceModel(
        id = "kroko-pt-community-64l", version = "001", role = VoiceModelRole.FAST_RECOGNIZER,
        files = listOf(
            VoiceModelFile("encoder.onnx", 154_878_660, "336b9a62fd37d8b94855fcbe0414000aa5f1bd75d4cb907e112bd6b7ef97c52e", "$KROKO#bytes=148-154878807"),
            VoiceModelFile("decoder.onnx", 617_488, "2380832dbb1867779a550aea3948776d6a53ffa1cccd075bb7592ebaf21b7638", "$KROKO#bytes=154878812-155496299"),
            VoiceModelFile("joiner.onnx", 336_817, "de7afbc23e7e55af7fed85780690b8f883c62b881fe14d546d9677151581962f", "$KROKO#bytes=155496304-155833120"),
            VoiceModelFile("tokens.txt", 6_239, "ff7e774b59714285d211a524223885fd9884cb878af97635d10042f56dbc56cd", "$KROKO#bytes=155833121-155839359"),
        ),
        license = "CC-BY-SA (sem versão declarada)", licenseUrl = "$HF/Banafo/Kroko-ASR", attribution = "Banafo / Kroko ASR, modelo comunitário em português",
        memoryBytes = 250 * MB, minDeviceRamMb = 3_500,
    )

    private const val PARAKEET = "$HF/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/47ae16ffe8296c615b38407145d645adf5f9e8c0"

    /** Segunda etapa, desligada por padrão: não houve ganho medido onde ela seria acionada. */
    public val parakeetV3: VoiceModel = VoiceModel(
        id = "parakeet-tdt-0.6b-v3-int8", version = "47ae16f", role = VoiceModelRole.CAREFUL_RECOGNIZER,
        files = listOf(
            VoiceModelFile("encoder.int8.onnx", 653_312_901, "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8", "$PARAKEET/encoder.int8.onnx"),
            VoiceModelFile("decoder.int8.onnx", 11_845_274, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5", "$PARAKEET/decoder.int8.onnx"),
            VoiceModelFile("joiner.int8.onnx", 6_355_277, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98", "$PARAKEET/joiner.int8.onnx"),
            VoiceModelFile("tokens.txt", 93_939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d", "$PARAKEET/tokens.txt"),
        ),
        license = "CC-BY-4.0", licenseUrl = "$HF/nvidia/parakeet-tdt-0.6b-v3", attribution = "NVIDIA Parakeet TDT 0.6B v3; conversão int8 do projeto k2-fsa/sherpa-onnx",
        memoryBytes = 1_000 * MB, minDeviceRamMb = 7_500, abis = setOf("arm64-v8a", "x86_64"),
    )

    public val campPlus: VoiceModel = VoiceModel(
        id = "campplus-zh-en-common-advanced", version = "7829dca", role = VoiceModelRole.SPEAKER,
        files = listOf(
            VoiceModelFile(
                "campplus.onnx", 28_281_165, "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
                "$HF/csukuangfj/speaker-embedding-models/resolve/7829dca2f727a909e19d85983779c16db91a8f98/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
            ),
        ),
        license = "Apache-2.0", licenseUrl = "https://www.modelscope.cn/models/iic/speech_campplus_sv_zh_en_16k-common_advanced", attribution = "Alibaba 3D-Speaker, CAM++",
        memoryBytes = 110 * MB, minDeviceRamMb = 2_500,
    )

    private const val SUPERTONIC = "$HF/csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/resolve/cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4"

    public val supertonic3: VoiceModel = VoiceModel(
        id = "supertonic-3-int8", version = "cca5a0e", role = VoiceModelRole.SYNTHESIZER,
        files = listOf(
            VoiceModelFile("duration_predictor.int8.onnx", 3_700_147, "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db", "$SUPERTONIC/duration_predictor.int8.onnx"),
            VoiceModelFile("text_encoder.int8.onnx", 36_416_150, "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff", "$SUPERTONIC/text_encoder.int8.onnx"),
            VoiceModelFile("vector_estimator.int8.onnx", 78_400_833, "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd", "$SUPERTONIC/vector_estimator.int8.onnx"),
            VoiceModelFile("vocoder.int8.onnx", 25_991_073, "e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152", "$SUPERTONIC/vocoder.int8.onnx"),
            VoiceModelFile("voice.bin", 517_168, "67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8", "$SUPERTONIC/voice.bin"),
            VoiceModelFile("unicode_indexer.bin", 262_144, "8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30", "$SUPERTONIC/unicode_indexer.bin"),
            VoiceModelFile("tts.json", 8_253, "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09", "$SUPERTONIC/tts.json"),
        ),
        license = "OpenRAIL-M (pesos), MIT (código)", licenseUrl = "$HF/Supertone/supertonic-3/blob/main/LICENSE", attribution = "Supertone Inc., Supertonic 3; conversão int8 do projeto k2-fsa/sherpa-onnx",
        memoryBytes = 270 * MB, minDeviceRamMb = 3_500,
    )

    public val all: List<VoiceModel> = listOf(sileroVad, krokoPortuguese, parakeetV3, campPlus, supertonic3)

    public fun find(id: String): VoiceModel? = all.firstOrNull { it.id == id }
}
