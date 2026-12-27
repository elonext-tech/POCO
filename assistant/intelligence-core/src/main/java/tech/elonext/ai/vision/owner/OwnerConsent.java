package tech.elonext.ai.vision.owner;

/**
 * The explicit consent shown before the owner's face is enrolled. Its version and the moment it was given are stored
 * inside the profile, so the record of the consent lives and dies with the data it covers.
 */
public final class OwnerConsent {
    private OwnerConsent() {}

    public static final int VERSION = 1;

    public static final String TEXT = "Cadastro do seu rosto (opcional)\n\n"
        + "Vou tirar 5 fotos do seu rosto, de ângulos um pouco diferentes, com a câmera da frente. "
        + "As fotos não são guardadas: de cada uma guardo só os números que descrevem o rosto, cifrados com uma chave do Keystore deste celular, "
        + "que não sai dele. Nada é enviado para fora do aparelho.\n\n"
        + "Depois, quando você pedir \"olha para mim\", eu digo só se reconheço você como o dono ou não. "
        + "Não identifico nem guardo o rosto de outras pessoas; se aparecer mais de um rosto, não confirmo.\n\n"
        + "Posso errar: uma pessoa parecida com você pode ser reconhecida como o dono (nos testes do computador, cerca de 1 vez em 28). "
        + "Por isso isto não é senha e não desbloqueia nada: o bloqueio da central continua sendo a biometria ou o PIN do Android.\n\n"
        + "Você pode apagar o cadastro quando quiser em Central › Identidade e memória › Meu rosto, e ele também some com \"Apagar todos os meus dados\".";

    /** Consent given at a moment, for the current text version. */
    public static final class Record {
        public final int version;
        public final long at;

        public Record(int version, long at) {
            if (version <= 0 || at <= 0) throw new IllegalArgumentException("consentimento inválido");
            this.version = version;
            this.at = at;
        }
    }

    public static Record given(long at) { return new Record(VERSION, at); }
}
