package tech.elonext.ai.memory;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/**
 * Extracts structured facts from explicit user statements in pt-BR ("lembre que minha cor favorita
 * é azul", "o aniversário da Ana é 3 de maio", "eu gosto de pizza"). Matching runs on a same-length
 * folded view, values are cut from the original text so accents and capitalization are preserved.
 * Secrets (passwords, tokens, card numbers) are refused: MASTER §43 forbids storing them in memory.
 */
public final class FactExtractor {
    public static final class Extraction {
        public final Fact fact; public final String refusal;
        Extraction(Fact f, String r) { fact = f; refusal = r; }
    }

    private static final Pattern COMMAND = Pattern.compile("^\\s*(?:(?:por favor|ei|elonext)[, ]+)?(?:lembr[ae]|lembre-se|guard[ae]|anot[ae]|memoriz[ae]|grav[ae]|saiba|registr[ae]|salv[ae]|aprend[ae])(?:(?: (?:de|bem|ai|isso|para sempre))? (?:que|isto:|isso:|:)| (?:ess|est)a informacao(?: que| ?[:,]))\\s*(.+)$");
    private static final Pattern MY = Pattern.compile("^(?:o |a |os |as )?(meu|minha|meus|minhas) ([\\p{L} ]{2,40}?) (?:e|eh|sao|fica|ficam|vai ser|era|e o|e a|se chama|se chamam|chama) (.+)$");
    /** Without the verb, as people type it: "lembra que meu time favorito bahia". Only with "favorito"/"preferido", which cannot be part of the value. */
    private static final Pattern MY_BARE = Pattern.compile("^(?:o |a |os |as )?(meu|minha|meus|minhas) ([\\p{L} ]{2,30}? (?:favorit[oa]s?|preferid[oa]s?)) (?!(?:e|eh|sao|nao|era|foi|que|de|do|da)\\b)(.+)$");
    private static final Pattern NAMED = Pattern.compile("^(?:o |a |os |as )?(?:meu|minha|meus|minhas) [\\p{L} ]{2,40}? (?:se chama|se chamam|chama) ");
    private static final Pattern OF = Pattern.compile("^(?:o |a |os |as )?([\\p{L} ]{2,30}?) (?:d[oa]s?|de) ([\\p{L}][\\p{L} ]{0,30}?) (?:e|eh|sao|fica|era) (.+)$");
    private static final Pattern LIKE = Pattern.compile("^(?:eu )?(nao )?(gosto|adoro|amo|curto|prefiro|detesto|odeio) (?:de |do |da |muito de |mais de )?(.+)$");
    private static final Pattern NAME = Pattern.compile("^(?:eu )?(?:me chamo|meu nome e|pode me chamar de|me chame de) (.+)$");
    private static final Pattern LIVE = Pattern.compile("^eu (moro|trabalho|estudo|nasci) (?:em|na|no|nos|nas|de|como) (.+)$");
    private static final Pattern IAM = Pattern.compile("^eu sou (.+)$");
    private static final Pattern IS_MY = Pattern.compile("^([\\p{L}][\\p{L} ]{0,30}?) (?:e|eh) (?:o |a )?(meu|minha) ([\\p{L} ]{2,30})$");
    /** Words start at a boundary: "pin" inside "Campinas" or "espinafre" is not a secret (MetamemoryTest). */
    private static final Pattern SECRET = Pattern.compile("\\b(?:senha|password|pins?\\b|token|codigo de seguranca|cvv|numero do cartao|cartao de credito)");
    private static final Pattern HEALTH = Pattern.compile("(alerg|doenca|remedio|medicamento|diabet|pressao|depress|ansiedade|cirurgia|gravid|exame)");

    /** A password, a code or a card number, by its words: nothing in the app keeps these. */
    public static boolean looksSecret(String text) { return SECRET.matcher(Text.fold(text)).find(); }

    /** Content after "lembre que …", or null when the text is not an explicit memory command. */
    public static String commandContent(String original) {
        String f = Text.foldSameLength(original.trim());
        Matcher m = COMMAND.matcher(f);
        return m.matches() ? original.trim().substring(m.start(1)).trim() : null;
    }

    public Extraction extract(String content) {
        String orig = content.trim().replaceAll("[.!]+$", "");
        String f = Text.foldSameLength(orig);
        if (SECRET.matcher(f).find()) return new Extraction(null, "Por segurança não guardo senhas, códigos ou números de cartão na memória. Use um gerenciador de senhas.");
        int sens = HEALTH.matcher(f).find() ? 1 : 0;
        Matcher m;
        if ((m = NAME.matcher(f)).matches()) {
            String v = cut(orig, m, 1);
            return ok(new Fact(Layer.PREFERENCE, "usuário", "nome", v, "Meu nome é " + v + ".", 0, 0.95));
        }
        if ((m = MY.matcher(f)).matches()) {
            String attr = cut(orig, m, 2), v = cut(orig, m, 3);
            Layer layer = attr.matches("(?i).*(favorit|prefer|cor|comida|musica|time|estilo).*") ? Layer.PREFERENCE : Layer.SEMANTIC;
            // "minha mãe se chama Maria" keeps the owner's words, so a later "como minha mãe se chama" still finds it.
            String text = NAMED.matcher(f).find() ? Text.capitalize(orig) + (orig.endsWith(".") ? "" : ".") : Text.capitalize(cut(orig, m, 1)) + " " + attr + " é " + v + ".";
            return ok(new Fact(layer, "usuário", attr, v, text, sens, 0.9));
        }
        if ((m = MY_BARE.matcher(f)).matches()) {
            String attr = cut(orig, m, 2), v = cut(orig, m, 3);
            return ok(new Fact(Layer.PREFERENCE, "usuário", attr, v, Text.capitalize(cut(orig, m, 1)) + " " + attr + " é " + v + ".", sens, 0.85));
        }
        if ((m = IS_MY.matcher(f)).matches()) {
            String who = cut(orig, m, 1), rel = cut(orig, m, 3);
            return ok(new Fact(Layer.SEMANTIC, "usuário", rel, who, Text.capitalize(who) + " é " + cut(orig, m, 2) + " " + rel + ".", sens, 0.9));
        }
        if ((m = LIKE.matcher(f)).matches()) {
            boolean neg = m.group(1) != null || m.group(2).matches("detesto|odeio");
            String v = cut(orig, m, 3);
            // One memory per liked thing (the key holds the thing), so "gosto de café" and "gosto de pizza" are two
            // memories, while "não gosto de café" later contradicts "gosto de café" and becomes its new version.
            // The owner's own words are kept as the text ("Adoro música gospel."), not rewritten as "Gosto de".
            return ok(new Fact(Layer.PREFERENCE, "usuário", "gosto: " + v, neg ? "não gosta" : "gosta", Text.capitalize(orig) + ".", sens, 0.85));
        }
        if ((m = LIVE.matcher(f)).matches()) {
            String verb = m.group(1), v = cut(orig, m, 2);
            String attr = verb.equals("moro") ? "moradia" : verb.equals("trabalho") ? "trabalho" : verb.equals("estudo") ? "estudo" : "naturalidade";
            return ok(new Fact(Layer.SEMANTIC, "usuário", attr, v, "Eu " + verb + " em " + v + ".", sens, 0.85));
        }
        if ((m = OF.matcher(f)).matches() && !m.group(2).matches("(eu|mim|voce|ele|ela)")) {
            String attr = cut(orig, m, 1), ent = cut(orig, m, 2), v = cut(orig, m, 3);
            return ok(new Fact(Layer.SEMANTIC, ent, attr, v, Text.capitalize(orig) + ".", sens, 0.85));
        }
        if ((m = IAM.matcher(f)).matches()) {
            String v = cut(orig, m, 1);
            return ok(new Fact(Layer.SEMANTIC, "usuário", "característica", v, "Eu sou " + v + ".", sens, 0.8));
        }
        // Free note: still searchable (FTS + vectors), no structured key.
        return ok(new Fact(Layer.EPISODIC, null, null, orig, Text.capitalize(orig) + (orig.endsWith(".") ? "" : "."), sens, 0.8));
    }

    private static final Pattern DEVICE = Pattern.compile("^(?:eu )?(?:uso|tenho|estou usando|to usando|meu celular agora e) (?:um |uma |o |a )?(?:celular |smartphone |telefone )?((?:poco|xiaomi|redmi|samsung|galaxy|iphone|motorola|moto|realme|oppo|vivo|oneplus|pixel|asus|nokia|honor|huawei|infinix|tecno)\\b.{0,40})$");
    private static final Pattern PROJECT = Pattern.compile("^(?:eu )?(?:estou trabalhando|to trabalhando|trabalho|estou desenvolvendo|desenvolvo|estou criando|estou construindo) (?:no|num|em um|em|com o) projeto (.{2,60})$|^(?:o )?meu projeto (?:e|eh|se chama|chama) (.{2,60})$");
    private static final Pattern CONTEXT_SPLIT = Pattern.compile("[,;.!]+|\\s+e\\s+(?=(?:eu|meu|minha|meus|minhas|estou|to|uso|tenho|moro|trabalho|me chamo|gosto|adoro)\\b)");
    private static final Pattern GREETING = Pattern.compile("^(?:oi|ola|ei|e ai|bom dia|boa tarde|boa noite|entao|bem|olha|sabe|ah)\\b\\s*");

    /**
     * Facts the owner states in passing, without "lembre que" (0.6.0, etapa 40). Only a few unambiguous first-person
     * forms are taken: the name, "meu/minha X é Y", where they live or work, likes, the phone they use and the projects
     * they work on. Questions, hypotheses ("se …"), secrets and health data are never taken from ordinary talk.
     */
    public java.util.List<Fact> contextual(String original) {
        java.util.List<Fact> out = new java.util.ArrayList<>();
        if (original == null || original.contains("?") || commandContent(original) != null) return out;
        String folded = Text.foldSameLength(original);
        if (SECRET.matcher(folded.toLowerCase(java.util.Locale.ROOT)).find() || HEALTH.matcher(folded.toLowerCase(java.util.Locale.ROOT)).find()) return out;
        String lower = folded.toLowerCase(java.util.Locale.ROOT);
        Matcher sp = CONTEXT_SPLIT.matcher(lower);
        int from = 0;
        java.util.List<int[]> spans = new java.util.ArrayList<>();
        while (sp.find()) { spans.add(new int[] {from, sp.start()}); from = sp.end(); }
        spans.add(new int[] {from, lower.length()});
        for (int[] span : spans) {
            String o = original.substring(span[0], span[1]).trim();
            String f = lower.substring(span[0], span[1]).trim();
            Matcher g = GREETING.matcher(f);
            if (g.find()) { int cut = g.end(); f = f.substring(cut); o = o.substring(o.length() - f.length()).trim(); f = f.trim(); }
            if (f.length() < 4 || f.startsWith("se ") || f.startsWith("talvez") || f.startsWith("nao sei")) continue;
            Matcher m;
            if ((m = DEVICE.matcher(f)).matches()) {
                String v = cut(o, m, 1);
                out.add(new Fact(Layer.SEMANTIC, "usuário", "celular", v, "Eu uso um " + v + ".", 0, 0.8));
                continue;
            }
            if ((m = PROJECT.matcher(f)).matches()) {
                String v = cut(o, m, m.group(1) != null ? 1 : 2);
                out.add(new Fact(Layer.SEMANTIC, "usuário", "projeto: " + v, v, "Eu trabalho no projeto " + v + ".", 0, 0.8));
                continue;
            }
            if (NAME.matcher(f).matches() && !f.startsWith("me chame") && !f.startsWith("pode me chamar")
                    || MY.matcher(f).matches() || LIVE.matcher(f).matches() || LIKE.matcher(f).matches()) {
                Extraction x = extract(o);
                if (x.fact != null && x.fact.entity != null) out.add(x.fact);
            }
        }
        return out;
    }

    private static Extraction ok(Fact f) { return new Extraction(f, null); }

    private static String cut(String orig, Matcher m, int g) { return orig.substring(m.start(g), m.end(g)).trim(); }
}
