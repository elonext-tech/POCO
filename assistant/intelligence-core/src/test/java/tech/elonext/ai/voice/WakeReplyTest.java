package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.context.Personality;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class WakeReplyTest {
    private static Personality p(Personality.Profile f, String... treatments) {
        Personality p = new Personality();
        p.apply(f);
        p.treatments = new ArrayList<>(Arrays.asList(treatments));
        return p;
    }

    @Test void variaSemRepetirAUltimaEUsaTodosOsTratamentos() {
        WakeReply w = new WakeReply(new Random(1));
        Personality p = p(Personality.Profile.SIGNATURE, "senhor", "meu rei");
        Set<String> all = new HashSet<>();
        String last = "";
        int treated = 0;
        for (int i = 0; i < 200; i++) {
            String s = w.called(p);
            assertNotEquals(last, s);
            assertTrue(s.split(" ").length <= 6, s);      // curta: o dono fala logo depois
            if (s.contains("senhor") || s.contains("meu rei")) treated++;
            all.add(last = s);
        }
        assertTrue(all.contains("Fala, senhor."));
        assertTrue(all.contains("À disposição, meu rei."));
        assertTrue(treated > 40 && treated < 160, "tratamento em " + treated);   // não em toda frase
    }

    @Test void semTratamentoAFraseFicaInteira() {
        WakeReply w = new WakeReply(new Random(2));
        for (Personality.Profile f : Personality.Profile.values()) for (int i = 0; i < 60; i++) {
            String s = w.called(p(f)), a = w.accepted(p(f));
            assertFalse(s.contains("{") || s.contains(" ,") || s.contains(",.") || s.isEmpty(), s);
            assertFalse(a.contains("{") || a.contains(",."), a);
        }
    }

    @Test void oNomeDoDonoValeQuandoNaoHaTratamento() {
        Personality p = p(Personality.Profile.SIGNATURE);
        p.ownerTreatment = "Lia";
        WakeReply w = new WakeReply(new Random(3));
        boolean named = false;
        for (int i = 0; i < 60; i++) named |= w.called(p).contains("Lia");
        assertTrue(named);
    }

    @Test void asRespostasDoDonoSubstituemAsProntas() {
        Personality p = p(Personality.Profile.SIGNATURE, "chefe");
        p.wakeReplies = new ArrayList<>(Arrays.asList("Na escuta", "Diga, chefe"));
        WakeReply w = new WakeReply(new Random(4));
        for (int i = 0; i < 20; i++) assertTrue(Arrays.asList("Na escuta.", "Diga, chefe.").contains(w.called(p)));
    }

    @Test void oPedidoAceitoNaoDizQueFez() {
        WakeReply w = new WakeReply(new Random(5));
        for (Personality.Profile f : Personality.Profile.values()) for (int i = 0; i < 60; i++)
            assertFalse(w.accepted(p(f, "senhor")).toLowerCase(Locale.ROOT).matches(".*(?:pronto|feito|resolvid|conclu|abri|certo).*"));
        assertEquals("", w.accepted(p(Personality.Profile.MINIMAL, "senhor")));
    }

    @Test void aEscolhaVaiEVoltaDoArmazenamento() {
        Personality p = p(Personality.Profile.GAMER, "campeão", "chefe");
        p.wakeReplies = new ArrayList<>(Collections.singletonList("Bora"));
        Personality q = Personality.fromMap(p.toMap());
        assertEquals(p.toMap(), q.toMap());
        assertEquals(Arrays.asList("campeão", "chefe"), q.treatments);
        assertEquals(Personality.Profile.GAMER, q.profile);
        assertEquals(Personality.Profile.CUSTOM, Personality.fromMap(Collections.singletonMap("formality", 2L)).profile);
        assertEquals(Personality.Profile.SIGNATURE, Personality.fromMap(new HashMap<>()).profile);
    }

    @Test void listasTemLimite() {
        assertEquals(Arrays.asList("senhor", "chefe"), Personality.list("senhor, chefe;  Senhor ,", 8, 40));
        assertEquals(8, Personality.list("a1,a2,a3,a4,a5,a6,a7,a8,a9", 8, 40).size());
    }
}
