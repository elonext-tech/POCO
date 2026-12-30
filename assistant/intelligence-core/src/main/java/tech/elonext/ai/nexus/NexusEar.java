package tech.elonext.ai.nexus;

import tech.elonext.ai.voice.EarLadder;
import tech.elonext.ai.voice.Wav;
import tech.elonext.nexus.NexusClient;
import tech.elonext.nexus.NexusException;

import java.io.IOException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Recognition at the central, the last step of the ladder: only with the owner's permission for the voice, only for what
 * was said to the assistant ({@link EarLadder} holds back the rest), up to 15 seconds. Nothing is kept on either side.
 */
public final class NexusEar implements EarLadder.Ear {
    static final int WAIT_MS = 8_000;
    private final Supplier<NexusClient> client;
    private final BooleanSupplier allowed;

    public NexusEar(Supplier<NexusClient> client, BooleanSupplier allowed) { this.client = client; this.allowed = allowed; }

    @Override public String id() { return "nexus"; }
    @Override public boolean local() { return false; }
    @Override public long patienceMs(int audioMs) { return WAIT_MS + 1_000; }

    @Override public String missing() {
        if (!allowed.getAsBoolean()) return "a voz pela NEXUS está desligada";
        NexusClient c = client.get();
        if (c == null || !c.registered()) return "o aplicativo não está conectado à NEXUS";
        return c.ready() ? null : "a NEXUS não respondeu há pouco";
    }

    @Override public String hear(float[] pcm, int rate, String names) throws EarLadder.Unheard {
        NexusClient c = client.get();
        if (c == null || !allowed.getAsBoolean()) throw new EarLadder.Unheard("a voz pela NEXUS está desligada", false);
        int most = NexusClient.TRANSCRIBE_SECONDS * rate;
        if (pcm.length > most + rate) throw new EarLadder.Unheard("a fala passou de " + NexusClient.TRANSCRIBE_SECONDS + " segundos", false);
        try { return c.transcribe(Wav.write16(pcm.length > most ? java.util.Arrays.copyOf(pcm, most) : pcm, rate), allowed.getAsBoolean(), WAIT_MS); }
        catch (NexusException e) {
            if (e.status == 404 || e.status == 501) throw new EarLadder.Unheard("a NEXUS ainda não transcreve voz", true);
            if (NexusClient.CONSENT.equals(e.code)) throw new EarLadder.Unheard("a NEXUS espera a sua autorização para a voz. Libere em Ajustes › Sincronização NEXUS", true);
            if (e.status == 403) throw new EarLadder.Unheard("a NEXUS não aceitou transcrever nesta conta", true);
            throw new EarLadder.Unheard(e.status == 429 ? "a NEXUS atingiu o limite de agora" : "a NEXUS não conseguiu transcrever", false);
        } catch (IOException e) { throw new EarLadder.Unheard("sem conexão com a NEXUS", false); }
    }
}
