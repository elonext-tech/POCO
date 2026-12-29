package tech.elonext.ai.app;

import tech.elonext.ai.models.ModelSpec;

/** What each download does, in the owner's words. The maker's name stays in "Detalhes" and in Licenças. */
final class ModelNames {
    private ModelNames() {}

    static final String READING = "Leitura de textos em imagens", SEEING = "Entender imagens", FACE = "Reconhecer o seu rosto";

    static String of(ModelSpec s) {
        String id = s.id;
        switch (s.role == null ? "" : s.role) {
            case "fast": return "Conversa leve";
            case "main": return "Conversa equilibrada";
            case "advanced": return id.contains("9b") ? "Conversa avançada maior" : "Conversa avançada";
            case "embedding": return "Busca por sentido nas memórias";
            case "asr": return id.startsWith("whisper") ? "Reconhecimento de voz leve" : id.endsWith("compacto") ? "Reconhecimento de voz" : "Reconhecimento de voz maior";
            case "tts": return id.startsWith("supertonic") ? id.endsWith("compacto") ? "Vozes TITAN e NOVA" : "Vozes TITAN e NOVA maiores"
                : id.contains("cadu") ? "Voz adicional Cadu" : id.contains("faber") ? "Voz adicional Faber" : "Voz adicional em vários idiomas";
            case "vad": return "Detector de fala";
            case "phonemes": return "Pronúncia das vozes adicionais";
            case "speaker": return "Reconhecer a sua voz";
            case "sounds": return "Sons do ambiente";
            case "objects": return "Objetos pela câmera";
            case "classify": return "Nome dos objetos";
            case "hands": return "Gestos da mão";
            case "body": return "Presença e postura";
            case "ocr": return READING;
            case "reranker": return id.contains("bge") ? "Busca mais precisa nos documentos" : "Busca precisa nos documentos";
            case "vision": return id.contains("2b") ? SEEING + ", mais detalhes" : SEEING;
            case "face": return FACE;
            default: return s.name;
        }
    }
}
