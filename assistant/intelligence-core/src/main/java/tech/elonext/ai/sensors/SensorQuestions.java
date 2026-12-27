package tech.elonext.ai.sensors;

import tech.elonext.ai.sensors.SensorHub.Access;
import tech.elonext.ai.sensors.SensorHub.Kind;
import java.util.*;
import java.util.regex.Pattern;

/** "tá claro aqui?", "o celular tá virado pra baixo?", "quais sensores o celular tem?": answered by a reading made now, or not at all. */
public final class SensorQuestions {
    private SensorQuestions() {}

    public enum Ask { BRIGHT, DARK, FACE_DOWN, FACE_UP, STANDING, LIST }

    /** What was read, in the owner's words; {@code detail} has the numbers, for the diagnostics. */
    public static final class Answer {
        public final boolean read; public final String text, detail;
        Answer(boolean read, String text, String detail) { this.read = read; this.text = text; this.detail = detail; }
    }

    private static final String IS = "(?:(?:sera que|voce (?:acha|sabe) (?:que|se)|me diz se|ve se|veja se|sabe se) )?(?:esta|ta|e)";
    private static final String HERE = "(?: (?:aqui|aqui dentro|ai|nesse lugar|neste lugar|no ambiente|no quarto|na sala|onde (?:eu )?(?:estou|to)|onde (?:o celular )?(?:esta|ta)|agora))+";
    private static final String PHONE = "(?:(?:o |meu |o meu )?(?:celular|telefone|aparelho) )";
    private static final Pattern BRIGHT = Pattern.compile("^(?:(?:aqui )?" + IS + "(?: muito| bem| bastante)? (?:claro|iluminado)" + HERE + "|aqui (?:esta|ta) (?:claro|iluminado)|tem (?:muita )?luz(?: suficiente)? aqui|(?:como|qual)(?: e| esta| ta)? a (?:luz|luminosidade|claridade|iluminacao)" + HERE + ")$");
    private static final Pattern DARK = Pattern.compile("^(?:(?:aqui )?" + IS + "(?: muito| bem| bastante)? escuro" + HERE + "|aqui (?:esta|ta) escuro)$");
    private static final Pattern DOWN = Pattern.compile("^" + PHONE + "?(?:esta|ta) " + PHONE + "?(?:virado|deitado|com a tela(?: virada)?|de (?:cara|tela|frente)) ?(?:(?:para|pra) baixo|de (?:cabeca|cara) (?:para|pra) baixo)$|^a tela(?: do celular)? (?:esta|ta) (?:virada )?(?:para|pra) baixo$");
    private static final Pattern UP = Pattern.compile("^" + PHONE + "?(?:esta|ta) " + PHONE + "?(?:virado|com a tela(?: virada)?) (?:para|pra) cima$|^a tela(?: do celular)? (?:esta|ta) (?:virada )?(?:para|pra) cima$|^" + PHONE + "(?:esta|ta) deitado$");
    private static final Pattern STAND = Pattern.compile("^" + PHONE + "(?:esta|ta) (?:em|de) pe$|^(?:como|em que posicao|de que jeito) (?:esta|ta) (?:o|meu|o meu) (?:celular|telefone|aparelho)$|^qual (?:e )?a posicao do (?:celular|telefone|aparelho)$");
    private static final Pattern LIST = Pattern.compile("^(?:(?:quais|que)(?: sao)?(?: os)? sensores (?:o |meu |o meu |esse |este )?(?:celular|telefone|aparelho|do celular|do aparelho|voce|existem|tem)(?: (?:tem|possui|usa|consegue usar|pode usar|ve))?(?: (?:nesse|neste|no meu|no) (?:celular|aparelho|telefone))?"
        + "|(?:lista|liste|mostra|mostre|me mostra)(?: os)? sensores(?: do (?:meu )?(?:celular|aparelho|telefone))?)$");

    /** The question in this normalized utterance, or null. */
    public static Ask parse(String norm) {
        String t = norm == null ? "" : norm.replaceAll("[?!.,]+", " ").replaceAll("\\s+", " ").trim();
        if (t.isEmpty() || t.length() > 90) return null;
        return LIST.matcher(t).matches() ? Ask.LIST : BRIGHT.matcher(t).matches() ? Ask.BRIGHT : DARK.matcher(t).matches() ? Ask.DARK
            : DOWN.matcher(t).matches() ? Ask.FACE_DOWN : UP.matcher(t).matches() ? Ask.FACE_UP : STAND.matcher(t).matches() ? Ask.STANDING : null;
    }

    static final long WAIT_MS = 1500;

    public static Answer answer(Ask ask, SensorHub hub) throws InterruptedException {
        if (hub == null) return new Answer(false, "Não consegui ler os sensores do celular agora.", "sem adaptador");
        if (ask == Ask.LIST) return list(hub);
        try { return ask == Ask.BRIGHT || ask == Ask.DARK ? light(ask, hub) : position(ask, hub); }
        catch (SensorHub.Refused e) { return new Answer(false, e.getMessage(), "recusado"); }
    }

    private static Answer list(SensorHub hub) {
        List<String> has = new ArrayList<>(), ask = new ArrayList<>(), none = new ArrayList<>();
        for (Kind k : Kind.values()) {
            Access a = hub.access(k);
            if (a == Access.READY) has.add(k.label + (k.reportedOnly() && hub.inUse(k) ? " (em uso agora)" : ""));
            else if (a == Access.ASK) ask.add(k.label);
            else if (a == Access.MISSING) none.add(k.label);
        }
        StringBuilder b = new StringBuilder(has.isEmpty() ? "O Android não me mostrou nenhum sensor." : "Posso usar: " + join(has) + ".");
        if (!ask.isEmpty()) b.append(" Falta você autorizar: ").append(join(ask)).append('.');
        if (!none.isEmpty()) b.append(" Este celular não tem: ").append(join(none)).append('.');
        b.append(" A localização só entra nas rotinas por lugar que você criar, com a sua autorização no Android. Só abro um sensor quando você pede e fecho em seguida.");
        return new Answer(!has.isEmpty(), b.toString(), "sensores: " + has.size());
    }

    static String join(List<String> l) { return l.size() < 2 ? String.join("", l) : String.join(", ", l.subList(0, l.size() - 1)) + " e " + l.get(l.size() - 1); }

    private static Answer light(Ask ask, SensorHub hub) throws SensorHub.Refused, InterruptedException {
        float[] v;
        try (SensorHub.Lease l = hub.acquire(Kind.LIGHT, "pergunta", 5000)) { v = l.await(1, WAIT_MS); }
        if (v == null || !(v[0] >= 0)) return new Answer(false, "Não consegui ler a luz agora: o sensor não respondeu.", "sem leitura");
        float lux = v[0];
        String detail = "luz " + Math.round(lux) + " lux";
        boolean dark = lux < 10;
        if (dark && covered(hub)) return new Answer(false, "Tem algo cobrindo a frente do celular, então não dá para saber se está claro.", detail + ", coberto");
        String how = lux < 10 ? "está escuro aqui; se precisar, diga \"liga a lanterna\"" : lux < 50 ? "está com pouca luz aqui" : lux < 1000 ? "está claro aqui" : lux < 10_000 ? "está bem claro aqui" : "está muito claro aqui, como luz do sol";
        boolean yes = ask == Ask.DARK ? dark : lux >= 50;
        return new Answer(true, (yes ? "Sim, " : lux >= 10 && lux < 50 ? "Mais ou menos: " : "Não, ") + how + ".", detail);
    }

    /** Something against the front of the phone; false when there is no such sensor or it did not answer. */
    private static boolean covered(SensorHub hub) throws InterruptedException {
        if (hub.refusal(Kind.PROXIMITY) != null) return false;
        try (SensorHub.Lease l = hub.acquire(Kind.PROXIMITY, "pergunta", 3000)) {
            float[] v = l.await(1, 500);
            return v != null && v.length > 1 && v[0] < v[1] && v[0] < 5;   // {distance, the sensor's maximum}, in cm
        } catch (SensorHub.Refused e) { return false; }
    }

    private static Answer position(Ask ask, SensorHub hub) throws SensorHub.Refused, InterruptedException {
        float[] v;
        try (SensorHub.Lease l = hub.acquire(Kind.ACCELEROMETER, "pergunta", 5000)) { v = l.await(4, WAIT_MS); }
        if (v == null || v.length < 3) return new Answer(false, "Não consegui ler a posição do celular agora: o sensor não respondeu.", "sem leitura");
        double g = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        String detail = String.format(Locale.ROOT, "aceleração %.1f %.1f %.1f m/s²", v[0], v[1], v[2]);
        if (g < 7.5 || g > 12.5) return new Answer(false, "O celular está se mexendo, então não consegui ver a posição. Deixe parado e pergunte de novo.", detail);
        boolean down = v[2] < -0.8 * g, up = v[2] > 0.8 * g;
        String how = down ? "a tela está virada para baixo" : up ? "a tela está virada para cima"
            : Math.abs(v[1]) >= Math.abs(v[0]) ? (v[1] > 0 ? "o celular está em pé" : "o celular está de ponta-cabeça") : "o celular está de lado";
        if (ask == Ask.STANDING && down | up) how = "o celular está deitado, com " + how.replace("está ", "");
        boolean asked = ask == Ask.FACE_DOWN ? down : ask == Ask.FACE_UP ? up : true;
        return new Answer(true, (ask == Ask.STANDING ? how.substring(0, 1).toUpperCase(Locale.ROOT) + how.substring(1) : (asked ? "Sim, " : "Não, ") + how) + ".", detail);
    }
}
