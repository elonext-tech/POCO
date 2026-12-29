package tech.elonext.ai.voice;

/**
 * What the microphone delivered, before any gain of ours: the first place to look when a sentence comes out wrong. The
 * limits are engineering targets measured on recordings, not on phones; the voice test shows the numbers of each phone.
 */
public enum CaptureQuality {
    GOOD("", ""),
    MUTED("microfone mudo", "O Android está entregando silêncio: outro aplicativo está gravando ou o acesso ao microfone está desligado nos ajustes rápidos."),
    LOST("parte do som perdida", "O celular demorou demais para ouvir e parte da fala se perdeu. Feche o que estiver pesado e repita."),
    CLIPPED("som estourado", "O som chegou estourado. Afaste um pouco o celular ou tire o que cobre o microfone."),
    CUT_START("começo cortado", "Você começou antes de o microfone abrir. Espere o \"Pode falar\"."),
    CUT_END("final cortado", "A frase passou do tempo máximo. Fale em partes menores."),
    QUIET("voz baixa", "Sua voz chegou baixa. Chegue mais perto ou veja se algo cobre o microfone."),
    NOISY("muito barulho", "O barulho está quase tão alto quanto a voz. Chegue mais perto do microfone.");

    public final String label, advice;
    CaptureQuality(String label, String advice) { this.label = label; this.advice = advice; }

    /** One sample in two hundred at full scale is audible distortion, a single peak is not. */
    static final double CLIPPED_SHARE = 0.005;
    static final double QUIET_DB = -52, NOISY_SNR_DB = 6;

    public static CaptureQuality of(VoiceDiagnostics.Turn t) {
        if (t.muted) return MUTED;
        if (t.lostMs > 0) return LOST;
        if (t.clippedShare >= CLIPPED_SHARE) return CLIPPED;
        if (t.cutStart) return CUT_START;
        if (t.cutEnd) return CUT_END;
        if (t.speechDb <= Levels.FLOOR_DB) return GOOD;      // nothing measured
        if (t.speechDb < QUIET_DB) return QUIET;
        return t.snrDb() < NOISY_SNR_DB ? NOISY : GOOD;
    }
}
