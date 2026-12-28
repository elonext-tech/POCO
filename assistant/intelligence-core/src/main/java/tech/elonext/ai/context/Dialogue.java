package tech.elonext.ai.context;

import tech.elonext.ai.context.Mentions.Gender;
import tech.elonext.ai.context.Mentions.Mention;
import tech.elonext.ai.language.Entities;
import tech.elonext.ai.reasoning.UnitConverter;
import tech.elonext.ai.util.Text;

import java.util.*;
import java.util.regex.*;

/**
 * Continuous conversation (MASTER §14, continuation protocol §05): turns what the person just said into
 * a complete request using the conversation so far, before anything else reads it.
 * <ul>
 *   <li>references: "lembre que ela gosta de flores" → "lembre que a Ana gosta de flores";</li>
 *   <li>ellipsis: "que dia é hoje?" … "e amanhã?" → "que dia é amanhã?";</li>
 *   <li>corrections: "me lembre de pagar a conta às 9" … "não, às 10" → the same request at 10;</li>
 *   <li>change of subject: "mudando de assunto, …" drops earlier references;</li>
 *   <li>contextual disambiguation: when "ela" could be two people the reference is left unresolved and
 *       reported, so the orchestrator can ask instead of guessing.</li>
 * </ul>
 * Everything is deterministic and conservative: a follow-up or correction is accepted only when its
 * fragment fits a typed slot of the previous request (time, unit, quantity, number, "de X", a name);
 * otherwise the text passes through unchanged and the language model still sees the history.
 */
public final class Dialogue {
    private Dialogue() {}

    /** References and follow-ups expire after a pause: a new conversation starts fresh. */
    public static final long WINDOW_MS = 10 * 60_000L;
    /** A clarifying question is answered right away or forgotten. */
    public static final long PENDING_MS = 3 * 60_000L;
    /** How many user turns back a pronoun may reach. */
    public static final int TURNS = 4;

    public enum Kind { PLAIN, RESOLVED, FOLLOW_UP, CORRECTION, CLARIFIED, REPHRASED }

    /** A pronoun with more than one possible referent, left as it was. */
    public static final class Ambiguity {
        public final String pronoun; public final int start, end; public final String prep; public final List<Mention> options;
        Ambiguity(String pronoun, int start, int end, String prep, List<Mention> options) {
            this.pronoun = pronoun; this.start = start; this.end = end; this.prep = prep; this.options = Collections.unmodifiableList(options);
        }
    }

    public static final class Understanding {
        /** What to route. Equal to the input when nothing applied. */
        public final String text;
        public final Kind kind;
        /** Human-readable account of what was resolved ("ela = Ana"). */
        public final List<String> notes;
        /** When set, answer this directly (acknowledging a change of subject, closing a clarification). */
        public final String reply;
        public final Ambiguity ambiguity;
        public final boolean topicShift;
        Understanding(String text, Kind kind, List<String> notes, String reply, Ambiguity ambiguity, boolean topicShift) {
            this.text = text; this.kind = kind; this.notes = Collections.unmodifiableList(notes); this.reply = reply;
            this.ambiguity = ambiguity; this.topicShift = topicShift;
        }
    }

    /** Result of choosing a referent: one mention, several (ambiguous) or none. */
    public static final class Choice {
        public final Mention resolved; public final List<Mention> options;
        Choice(Mention resolved, List<Mention> options) { this.resolved = resolved; this.options = options; }
    }

    private static final Pattern SHIFT = Pattern.compile("^\\s*(?:mudando de assunto|mudando o assunto|trocando de assunto|em outro assunto|outro assunto|sobre outro assunto"
        + "|falando em outra coisa|vamos falar de outra coisa|agora outra coisa|outra coisa)\\b\\s*[,:;.!-]*\\s*(.*)$", Pattern.DOTALL);
    private static final Pattern CORRECTION = Pattern.compile("^\\s*(?:(?:nao|na verdade|quer dizer|quis dizer|eu quis dizer|corrigindo|ou melhor|digo|errei)\\s*[,:;-]\\s*"
        + "|(?:na verdade|quer dizer|eu quis dizer|quis dizer|ou melhor|corrigindo)\\s+)(?:(?:e|eh|era|seria|foi|eu disse)\\s+)?(.+?)\\s*[.!?]*$", Pattern.DOTALL);
    private static final Pattern CONTRAST = Pattern.compile("^\\s*nao\\s+(?:e|eh|era|foi)\\s+.+?,\\s*(?:e|eh|era|foi|mas)\\s+(.+?)\\s*[.!?]*$", Pattern.DOTALL);
    private static final Pattern PRONOUN = Pattern.compile("\\b(dela|dele|nela|nele|ela|ele)\\b");
    private static final Pattern OPERATION = Pattern.compile("^(?:mais|menos|vezes|x|multiplicado por|dividido por|divido por|elevado a|elevado ao quadrado|ao quadrado|ao cubo)\\b.*");
    private static final Pattern SHARE = Pattern.compile("^(?:o |a )?(dobro|triplo|metade)(?: disso| dele| desse| desse resultado| do resultado)?$");
    private static final Pattern THAT = Pattern.compile("\\b(disso|isso|desse resultado|esse resultado|desse valor|esse valor)\\b");

    private static final String WEEKDAY = "(?:segunda|terca|quarta|quinta|sexta)(?:[- ]feira)?|sabado|domingo";
    private static final String MONTH = "janeiro|fevereiro|marco|abril|maio|junho|julho|agosto|setembro|outubro|novembro|dezembro";
    private static final Pattern DATE = Pattern.compile("(?:\\b(no|na|nesta|neste|nessa|nesse|esta|este|proxima|proximo|para|pra|ate|em)\\s+)?\\b(depois de amanha|amanha|hoje|anteontem|ontem|"
        + WEEKDAY + "|\\d{1,2}\\s+de\\s+(?:" + MONTH + ")(?:\\s+de\\s+\\d{4})?|\\d{1,2}/\\d{1,2}(?:/\\d{2,4})?|(?:o\\s+)?natal|(?:o\\s+)?ano novo|(?:a\\s+)?semana que vem|(?:o\\s+)?mes que vem)\\b");
    private static final String HOUR = "(?:\\d{1,2}(?::\\d{2}|\\s*h(?:oras?)?(?:\\s*\\d{2})?)?|uma|duas|tres|quatro|cinco|seis|sete|oito|nove|dez|onze|doze)";
    private static final Pattern CLOCK = Pattern.compile("\\b((?:as|a|para as|pras|ate as)\\s+" + HOUR + "(?:\\s+e\\s+(?:meia|quinze|trinta|\\d{1,2}))?(?:\\s+(?:da manha|da tarde|da noite|da madrugada))?"
        + "|(?:ao\\s+)?meio dia|(?:a\\s+)?meia noite)\\b");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\d.,])(\\d+(?:[.,]\\d+)?)(\\s*(?:%|por cento))?(?![\\d.,]*\\d)");
    private static final Set<String> NOT_A_NAME = new HashSet<>(Arrays.asList("outro", "outra", "resto", "mesmo", "mesma", "primeiro", "primeira", "segundo",
        "segunda", "ultimo", "ultima", "seu", "sua", "meu", "minha", "teu", "tua", "dele", "dela", "contrario", "proximo", "proxima", "anterior", "certo", "errado"));

    // ------------------------------------------------------------------------------------------

    public static Understanding understand(String said, ContextEngine ctx, long now) {
        String text = said.trim();
        List<String> notes = new ArrayList<>();
        Kind kind = Kind.PLAIN;
        boolean shift = false;

        // 1. The answer to a clarifying question ("é a Ana ou a Maria?" → "a Ana").
        ContextEngine.Pending pending = ctx.pending();
        if (pending != null) {
            ctx.setPending(null);
            if (now - pending.at <= PENDING_MS && pending.ambiguity.options.isEmpty()) {   // "para quem?" → "a Ana"
                if (chooseOption(text, pending.ambiguity.options) == CANCELLED) return new Understanding(text, Kind.PLAIN, notes, "Tudo bem, deixei de lado.", null, false);
                String who = person(text);
                if (who != null) {
                    notes.add(Text.fold(pending.ambiguity.pronoun) + " = " + who);
                    return new Understanding(splice(pending.text, pending.ambiguity.start, pending.ambiguity.end, who), Kind.CLARIFIED, notes, null, null, false);
                }
            } else if (now - pending.at <= PENDING_MS) {
                int pick = chooseOption(text, pending.ambiguity.options);
                if (pick == CANCELLED) return new Understanding(text, Kind.PLAIN, notes, "Tudo bem, deixei de lado.", null, false);
                if (pick >= 0) {
                    Mention m = pending.ambiguity.options.get(pick);
                    String resolved = splice(pending.text, pending.ambiguity.start, pending.ambiguity.end, replacement(m, pending.ambiguity.prep, pending.text, pending.ambiguity.start));
                    notes.add(Text.fold(pending.ambiguity.pronoun) + " = " + m.name);
                    Resolution rest = resolvePronouns(resolved, ctx.recentMentions(now, WINDOW_MS, TURNS));
                    notes.addAll(rest.notes);
                    return new Understanding(rest.text, Kind.CLARIFIED, notes, null, rest.ambiguity, false);
                }
            }
        }

        // 2. Change of subject: earlier references and the last request stop applying.
        Matcher sh = SHIFT.matcher(Text.foldSameLength(text));
        if (sh.matches()) {
            ctx.resetTopic();
            shift = true;
            String rest = text.substring(sh.start(1)).trim();
            if (rest.isEmpty()) return new Understanding(text, Kind.PLAIN, notes, "Claro. Sobre o que você quer falar?", null, true);
            text = rest;
        }

        // 2b. An indirect request made direct ("você pode me lembrar de…?" → "me lembre de…").
        boolean rephrased = false;
        SpeechActs.Direct direct = SpeechActs.direct(text);
        if (direct != null) { text = direct.text; rephrased = true; notes.add("pedido indireto"); }

        ContextEngine.Frame frame = ctx.frame();
        boolean live = frame != null && frame.actionable && now - frame.at <= WINDOW_MS;

        // 3. A correction of the previous request.
        if (live) {
            String fragment = correctionFragment(text);
            if (fragment != null) {
                String fixed = substitute(frame, fragment);
                if (fixed == null && "memory_store".equals(frame.intent) && Text.words(fragment).size() >= 3) fixed = "lembre que " + fragment;
                if (fixed != null) {
                    notes.add("correção de: " + frame.understood);
                    text = fixed;
                    kind = Kind.CORRECTION;
                }
            }
        }

        // 4. An elliptical follow-up ("e amanhã?").
        if (kind == Kind.PLAIN && live) {
            String fragment = followUpFragment(text);
            if (fragment != null) {
                String expanded = substitute(frame, fragment);
                if (expanded != null) {
                    notes.add("continuação de: " + frame.understood);
                    text = expanded;
                    kind = Kind.FOLLOW_UP;
                }
            }
        }

        // 4b. "isso" standing for the previous exact result ("quanto é isso mais 5").
        if (kind == Kind.PLAIN && live && frame.result != null) {
            String withResult = replaceResultReference(text, frame.result.replace('.', ','));
            if (withResult != null) {
                notes.add("isso = " + frame.result.replace('.', ','));
                text = withResult;
                kind = Kind.FOLLOW_UP;
            }
        }

        // 5. Pronouns that point back to someone named earlier.
        Resolution r = resolvePronouns(text, ctx.recentMentions(now, WINDOW_MS, TURNS));
        if (!r.text.equals(text)) {
            text = r.text;
            notes.addAll(r.notes);
            if (kind == Kind.PLAIN) kind = Kind.RESOLVED;
        }
        if (kind == Kind.PLAIN && rephrased) kind = Kind.REPHRASED;
        return new Understanding(text, kind, notes, null, r.ambiguity, shift);
    }

    private static final Pattern PERSON = Pattern.compile("^(?:(?:e|eh|para|pra|pro|com|ao)\\s+)?((?:(?:o|a|meu|minha)\\s+)?\\p{L}{2,}(?:\\s+(?:d[aeo]\\s+)?\\p{L}{2,}){0,2})[\\s.!]*$");
    private static final Pattern NOT_PERSON = Pattern.compile("^(?:(?:o|a)\\s+)?(?:que|qual|quem|quando|onde|como|quanto|nao|sim|abre|abra|liga|ligue|manda|toca|pausa|para|cancela|obrigad\\p{L}|valeu|ok|beleza|oi|ola|ele|ela)\\b.*");

    /** The person named by a short answer ("a Ana", "pro João", "minha mãe"), or null when it says something else. */
    static String person(String text) {
        String f = Text.foldSameLength(text.trim());
        Matcher m = PERSON.matcher(f);
        return m.matches() && !NOT_PERSON.matcher(m.group(1)).matches() ? text.trim().substring(m.start(1), m.end(1)) : null;
    }

    /** The unresolved "ele"/"ela" of a request as an open slot, so the answer to "para quem?" completes it; null without one. */
    public static Ambiguity open(String text) {
        Matcher m = PRONOUN.matcher(Text.foldSameLength(text));
        return m.find() ? new Ambiguity(text.substring(m.start(), m.end()), m.start(), m.end(), "", Collections.<Mention>emptyList()) : null;
    }

    /** The question to ask when a pronoun is ambiguous: "Quando você diz "ela", é a Ana ou a Maria?". */
    public static String question(Ambiguity a) {
        boolean of = a.prep.equals("de");
        StringBuilder b = new StringBuilder("Quando você diz \"").append(Text.fold(a.pronoun)).append("\", ").append(of ? "fala " : "é ");
        for (int i = 0; i < a.options.size(); i++) {
            if (i > 0) b.append(i == a.options.size() - 1 ? " ou " : ", ");
            b.append(a.options.get(i).after(of ? "de" : ""));
        }
        return b.append("?").toString();
    }

    // ------------------------------------------------------------------------------------------
    // References

    static final class Resolution {
        final String text; final List<String> notes; final Ambiguity ambiguity;
        Resolution(String text, List<String> notes, Ambiguity ambiguity) { this.text = text; this.notes = notes; this.ambiguity = ambiguity; }
    }

    static Resolution resolvePronouns(String text, List<ContextEngine.Remembered> recent) {
        List<String> notes = new ArrayList<>();
        if (recent.isEmpty()) return new Resolution(text, notes, null);
        Matcher pm = PRONOUN.matcher(Text.foldSameLength(text));
        List<Mention> inText = Mentions.extract(text);
        StringBuilder out = new StringBuilder();
        int last = 0;
        Ambiguity ambiguity = null;
        while (pm.find()) {
            String pr = pm.group(1);
            Gender g = pr.endsWith("la") ? Gender.FEMALE : Gender.MALE;
            String prep = pr.startsWith("d") ? "de" : pr.startsWith("n") ? "em" : "";
            boolean local = false;
            for (Mention m : inText) if (m.end <= pm.start() && compatible(m, g)) { local = true; break; }
            if (local) continue;   // "minha irmã disse que ela vem": the referent is in the same sentence
            Choice c = choose(g, recent);
            if (c.resolved != null) {
                out.append(text, last, pm.start()).append(replacement(c.resolved, prep, text, pm.start()));
                last = pm.end();
                notes.add(pr + " = " + c.resolved.name);
            } else if (c.options != null && ambiguity == null) {
                int at = out.length() + (pm.start() - last);
                ambiguity = new Ambiguity(text.substring(pm.start(), pm.end()), at, at + (pm.end() - pm.start()), prep, c.options);
            }
        }
        out.append(text.substring(last));
        return new Resolution(out.toString(), notes, ambiguity);
    }

    /**
     * Picks the referent of a pronoun of grammatical gender g among recent mentions, newest turn first.
     * Within one turn a mention of the right gender beats one of unknown gender; a newer unknown-gender
     * mention against an older one of the right gender is ambiguous, and so are two candidates in one turn.
     */
    public static Choice choose(Gender g, List<ContextEngine.Remembered> recent) {
        List<Mention> merged = merge(recent);
        Map<Integer, List<Mention>> byTurn = new TreeMap<>(Collections.<Integer>reverseOrder());
        for (int i = 0; i < recent.size(); i++) {
            Mention kept = merged.get(i);
            if (kept == null) continue;
            List<Mention> l = byTurn.get(recent.get(i).turn);
            if (l == null) { l = new ArrayList<>(); byTurn.put(recent.get(i).turn, l); }
            l.add(kept);
        }
        List<Integer> turnsDesc = new ArrayList<>(byTurn.keySet());
        for (int t = 0; t < turnsDesc.size(); t++) {
            List<Mention> exact = new ArrayList<>(), unknown = new ArrayList<>();
            for (Mention m : byTurn.get(turnsDesc.get(t))) {
                if (m.gender == g) addDistinct(exact, m);
                else if (m.gender == Gender.UNKNOWN) addDistinct(unknown, m);
            }
            if (exact.isEmpty() && unknown.isEmpty()) continue;
            if (exact.size() == 1) return new Choice(exact.get(0), null);
            if (exact.size() > 1) return new Choice(null, cap(exact));
            if (unknown.size() > 1) return new Choice(null, cap(unknown));
            List<Mention> older = new ArrayList<>();
            for (int u = t + 1; u < turnsDesc.size(); u++)
                for (Mention m : byTurn.get(turnsDesc.get(u))) if (m.gender == g && !m.key().equals(unknown.get(0).key())) addDistinct(older, m);
            if (older.isEmpty()) return new Choice(unknown.get(0), null);
            List<Mention> both = new ArrayList<>(unknown);
            for (Mention m : older) addDistinct(both, m);
            return new Choice(null, cap(both));
        }
        return new Choice(null, null);
    }

    /**
     * One entry per recent mention (same order), or null when another mention represents it: a kin phrase
     * whose named form is known ("minha irmã" when "Ana" was introduced as "minha irmã"), or an unknown-gender
     * repetition of a name that appeared with an article.
     */
    private static List<Mention> merge(List<ContextEngine.Remembered> recent) {
        Map<String, Mention> explicit = new HashMap<>();
        Set<String> aliases = new HashSet<>();
        for (ContextEngine.Remembered r : recent) {
            if (r.mention.gender != Gender.UNKNOWN) explicit.put(r.mention.key(), r.mention);
            if (!r.mention.alias.isEmpty()) aliases.add(r.mention.alias);
        }
        List<Mention> out = new ArrayList<>();
        for (ContextEngine.Remembered r : recent) {
            Mention m = r.mention;
            if (m.kin && aliases.contains(m.key())) { out.add(null); continue; }
            if (m.gender == Gender.UNKNOWN && explicit.containsKey(m.key())) { out.add(explicit.get(m.key())); continue; }
            out.add(m);
        }
        return out;
    }

    private static void addDistinct(List<Mention> l, Mention m) {
        for (Mention x : l) if (x.key().equals(m.key())) return;
        l.add(m);
    }

    private static List<Mention> cap(List<Mention> l) { return new ArrayList<>(l.subList(0, Math.min(3, l.size()))); }

    private static boolean compatible(Mention m, Gender g) { return m.gender == g || m.gender == Gender.UNKNOWN; }

    /** The mention in the pronoun's place, capitalized when the pronoun opened the sentence. */
    private static String replacement(Mention m, String prep, String text, int at) {
        String r = m.after(prep);
        return at < text.length() && Character.isUpperCase(text.charAt(at)) ? Text.capitalize(r) : r;
    }

    static final int CANCELLED = -2;

    /** Which option a reply picks: by name, by position ("a primeira"), none (-1) or a refusal (CANCELLED). */
    static int chooseOption(String reply, List<Mention> options) {
        String r = Text.fold(reply);
        if (r.matches("(nenhum|nenhuma|deixa|deixa pra la|deixa para la|esquece|cancela|cancelar|nao sei|tanto faz)( .*)?")) return CANCELLED;
        String[][] ordinals = {{"primeira", "primeiro"}, {"segunda", "segundo"}, {"terceira", "terceiro"}};
        for (int i = 0; i < Math.min(options.size(), ordinals.length); i++)
            if (r.matches("((a|o) )?(" + ordinals[i][0] + "|" + ordinals[i][1] + ")( .*)?")) return i;
        int found = -1;
        for (int i = 0; i < options.size(); i++) {
            if ((" " + r + " ").contains(" " + options.get(i).key() + " ")) {
                if (found >= 0) return -1;
                found = i;
            }
        }
        return found;
    }

    // ------------------------------------------------------------------------------------------
    // Follow-ups and corrections

    /** The fragment of "e amanhã?" / "e quanto a sexta?" / "e em metros?", or null. */
    static String followUpFragment(String text) {
        String t = text.trim();
        if (t.isEmpty() || (t.charAt(0) != 'e' && t.charAt(0) != 'E')) return null;   // "é amanhã?" is a question, "e amanhã?" a follow-up
        Matcher m = Pattern.compile("^[eE]\\s*,?\\s+(?:(?:quanto a|quanto ao|quanto à|sobre|com relação a)\\s+)?(.+?)\\s*[?.!]*$", Pattern.DOTALL).matcher(t);
        if (!m.matches()) return null;
        String frag = m.group(1).trim();
        return Text.words(frag).isEmpty() || Text.words(frag).size() > 6 ? null : frag;
    }

    /** The corrected part of "não, às 10" / "na verdade é sexta" / "não é amanhã, é sexta", or null. */
    static String correctionFragment(String text) {
        String f = Text.foldSameLength(text.trim());
        Matcher c = CONTRAST.matcher(f);
        if (c.matches()) return text.trim().substring(c.start(1), c.end(1)).trim();
        Matcher m = CORRECTION.matcher(f);
        if (!m.matches()) return null;
        String frag = text.trim().substring(m.start(1), m.end(1)).trim();
        Pattern nested = Pattern.compile("^(?:(?:eu\\s+)?(?:quis dizer|quer dizer|disse)|na verdade|ou melhor|e|eh|era|seria|foi)\\s*[,:]?\\s+");
        for (Matcher n = nested.matcher(Text.foldSameLength(frag)); n.find(); n = nested.matcher(Text.foldSameLength(frag))) frag = frag.substring(n.end()).trim();
        return Text.words(frag).isEmpty() ? null : frag;
    }

    /**
     * "quanto é isso vezes 3", "e o dobro disso?": puts the previous exact result where "isso" stands, only in
     * an arithmetic request. Returns null when there is no such reference.
     */
    static String replaceResultReference(String text, String result) {
        String fold = Text.foldSameLength(text);
        if (!Text.fold(text).matches(".*\\b(mais|menos|vezes|dividido|divido|multiplicado|elevado|dobro|triplo|metade|raiz|por cento|quadrado|cubo)\\b.*|.*%.*")) return null;
        Matcher m = THAT.matcher(fold);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (m.find()) {
            out.append(text, last, m.start()).append(m.group(1).startsWith("d") ? "de " + result : result);
            last = m.end();
        }
        if (last == 0) return null;
        return out.append(text.substring(last)).toString();
    }

    /** The previous request with the fragment put in the slot it fits, or null when it fits none. */
    static String substitute(ContextEngine.Frame frame, String fragment) {
        String base = frame.understood;
        String f = Text.fold(fragment);
        if (f.isEmpty()) return null;
        // a. Continuing a calculation: "e vezes 3?", "e o dobro?", "quanto é isso mais 5".
        if (frame.result != null) {
            String result = frame.result.replace('.', ',');
            if (OPERATION.matcher(f).matches()) return "quanto é " + result + " " + f;
            Matcher share = SHARE.matcher(f);
            if (share.matches()) return "quanto é " + (share.group(1).equals("metade") ? "a metade" : "o " + share.group(1)) + " de " + result;
            String withResult = replaceResultReference(f, result);
            if (withResult != null) return withResult.matches("^quanto.*") ? withResult : "quanto é " + withResult;
        }
        String r;
        if (!"convert".equals(frame.intent) && (r = replaceTime(base, fragment.trim(), frame.intent)) != null) return r;
        if ("convert".equals(frame.intent) && (r = replaceUnit(base, f)) != null) return r;
        if ((r = replaceNumber(base, f)) != null) return r;
        if ((r = replaceOf(base, fragment)) != null) return r;
        if ((r = replaceMention(base, fragment)) != null) return r;
        return null;
    }

    /** "e amanhã?", "e às 10?", "não, sexta às 8": put the date and/or the clock time of the fragment in the request. */
    static String replaceTime(String base, String fragment, String intent) {
        String ff = Text.foldSameLength(fragment);
        Matcher fd = DATE.matcher(ff), fc = CLOCK.matcher(ff);
        boolean hasDate = fd.find(), hasClock = fc.find();
        if (!hasDate && !hasClock) return null;
        // The fragment must be only time ("amanhã às 10"), not "amanhã eu vou".
        StringBuilder rest = new StringBuilder(ff);
        if (hasDate) for (int i = fd.start(); i < fd.end(); i++) rest.setCharAt(i, ' ');
        if (hasClock) for (int i = fc.start(); i < fc.end(); i++) rest.setCharAt(i, ' ');
        String left = Text.fold(rest.toString());
        if (!left.isEmpty() && !left.matches("(e|para|pra|de|o|a)( (e|para|pra|de|o|a))*")) return null;
        String dateCore = hasDate ? fragment.substring(fd.start(2), fd.end(2)) : null;
        String datePrefix = hasDate && fd.group(1) != null ? fragment.substring(fd.start(1), fd.end(1)) : null;
        String clock = hasClock ? fragment.substring(fc.start(1), fc.end(1)) : null;

        String work = base;
        String fold = Text.foldSameLength(work);
        boolean reminder = "reminder".equals(intent);
        boolean dateQuestion = Text.fold(base).matches(".*\\b(dia|data|dias|semana)\\b.*");
        if (hasDate && !DATE.matcher(fold).find()) {
            // Spelled numbers in the request ("vinte e cinco de dezembro"): look for the date in the digit form.
            String digits = Entities.digits(Text.fold(base));
            if (DATE.matcher(digits).find()) { work = digits; fold = digits; }
        }
        boolean changed = false;
        if (hasDate) {
            Matcher bd = DATE.matcher(fold);
            int s = -1, e = -1;
            String basePrefix = null;
            while (bd.find()) { s = bd.start(); e = bd.end(); basePrefix = bd.group(1) == null ? null : work.substring(bd.start(1), bd.end(1)); }
            String prefix = datePrefix != null ? datePrefix : basePrefix;
            String date = (prefix != null ? prefix + " " : "") + dateCore;
            if (s >= 0) work = splice(work, s, e, date);
            else if (reminder || dateQuestion) work = append(work, date);
            else return null;
            changed = true;
            fold = Text.foldSameLength(work);
        }
        if (hasClock) {
            Matcher bc = CLOCK.matcher(fold);
            int s = -1, e = -1;
            while (bc.find()) { s = bc.start(); e = bc.end(); }
            if (s >= 0) { work = splice(work, s, e, clock); changed = true; }
            else if (reminder) { work = append(work, clock); changed = true; }
            else if (!changed) return null;
        }
        return changed ? work : null;
    }

    /** Conversions: "e em metros?" (target unit), "e 25 km?" (quantity). */
    static String replaceUnit(String base, String f) {
        Matcher target = Pattern.compile("^(?:em|para|pra|in|to)\\s+(?:graus\\s+)?([a-z/0-9 ]+?)$").matcher(f);
        if (target.matches() && UnitConverter.isUnit(target.group(1))) {
            String unit = target.group(1);
            for (String form : new String[] {base, Entities.digits(Text.fold(base))}) {
                String fold = Text.foldSameLength(form);
                Matcher a = Pattern.compile("^(.*\\b(?:em|para|pra|in|to)\\s+(?:graus\\s+)?)([\\p{L}/0-9 ]+?)(\\s*[?.!]*)$").matcher(fold);
                if (a.matches() && UnitConverter.isUnit(Text.fold(a.group(2)))) return form.substring(0, a.start(2)) + unit + form.substring(a.end(2));
                Matcher b = Pattern.compile("^(.*?\\bquant[oa]s?\\s+(?:graus\\s+)?)([\\p{L}/0-9]+(?:\\s+[\\p{L}/0-9]+)?)(\\s+(?:tem|ha|sao|cabem em|equivalem a|da|dao)\\b.*)$").matcher(fold);
                if (b.matches() && UnitConverter.isUnit(Text.fold(b.group(2)))) return form.substring(0, b.start(2)) + unit + form.substring(b.end(2));
            }
            return null;
        }
        Matcher qty = Pattern.compile("^(\\d+(?:[.,]\\d+)?)\\s*(?:graus\\s+)?([a-z/]+(?:\\s+[a-z/]+)?)$").matcher(Entities.digits(f));
        if (qty.matches() && UnitConverter.isUnit(qty.group(2))) {
            for (String form : new String[] {base, Entities.digits(Text.fold(base))}) {
                Matcher q = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(?:graus\\s+)?([\\p{L}/]+)").matcher(Text.foldSameLength(form));
                while (q.find()) if (UnitConverter.isUnit(Text.fold(q.group(2)))) return splice(form, q.start(), q.end(), qty.group(1) + " " + qty.group(2));
            }
        }
        return null;
    }

    /** "e 20?", "e 20%?": replaces the single number (or the single percentage) of the request. */
    static String replaceNumber(String base, String f) {
        Matcher fn = Pattern.compile("^(\\d+(?:[.,]\\d+)?)\\s*(%|por cento)?$").matcher(Entities.digits(f.replaceAll("\\bpor ?cento\\b", "%")).replace(" %", "%"));
        if (!fn.matches()) return null;
        boolean percent = fn.group(2) != null;
        for (String form : new String[] {base, Entities.digits(Text.fold(base))}) {
            Matcher n = NUMBER.matcher(Text.foldSameLength(form));
            int s = -1, e = -1, count = 0;
            while (n.find()) {
                if ((n.group(2) != null) != percent) continue;
                count++; s = n.start(1); e = n.end(1);
            }
            if (count == 1) return splice(form, s, e, fn.group(1));
            if (count > 1) return null;
        }
        return null;
    }

    /** "e do Pedro?", "e de 500?": replaces the last "de …" phrase of the request. */
    static String replaceOf(String base, String fragment) {
        String frag = fragment.trim().replaceAll("[?.!]+$", "");
        // "e o da minha mãe?" is "the one of my mother": the article goes, the "de" phrase stays.
        Matcher article = Pattern.compile("^(?:o|a|os|as)\\s+(?=(?:d[oa]s?|de)\\s)").matcher(Text.foldSameLength(frag));
        if (article.find()) frag = frag.substring(article.end());
        String ff = Text.foldSameLength(frag);
        if (!ff.matches("^(?:d[oa]s?|de)\\s+\\S.*")) return null;
        String fold = Text.foldSameLength(base);
        Matcher m = Pattern.compile("\\b(d[oa]s?|de)\\s+(?!(?:\\p{L}+(?:ar|er|ir))\\b)\\S").matcher(fold);
        int s = -1;
        while (m.find()) s = m.start();
        if (s < 0) return null;
        Matcher end = Pattern.compile("\\s+(?:que|e|em|no|na|para|pra|com|ou|mas|se|quando|onde|porque)\\b|[?!.,;]|$").matcher(fold);
        int e = end.find(s + 3) ? end.start() : base.length();
        return splice(base, s, e, frag);
    }

    /** "e a Maria?", "e o Pelé?": replaces the last person or thing named in the request, keeping its preposition. */
    static String replaceMention(String base, String fragment) {
        String frag = fragment.trim().replaceAll("[?.!]+$", "").trim();
        Mention fm = null;
        List<Mention> found = Mentions.extract(frag);
        if (found.size() == 1 && found.get(0).start == 0 && found.get(0).end == frag.length()) fm = found.get(0);
        if (fm == null && Mentions.isName(frag)) fm = Mentions.named(frag, Gender.UNKNOWN, false);
        if (fm == null) {
            Matcher low = Pattern.compile("^(a|o)\\s+(\\p{L}[\\p{L}'-]+(?:\\s+\\p{L}[\\p{L}'-]+)?)$").matcher(Text.foldSameLength(frag));
            if (low.matches() && !NOT_A_NAME.contains(Text.fold(low.group(2).split("\\s+")[0]))) {
                String name = frag.substring(low.start(2));
                fm = Mentions.named(capitalizeWords(name), low.group(1).equals("a") ? Gender.FEMALE : Gender.MALE, true);
            }
        }
        if (fm == null) return null;
        List<Mention> inBase = Mentions.extract(base);
        if (inBase.isEmpty()) return null;
        Mention bm = inBase.get(inBase.size() - 1);
        return splice(base, bm.start, bm.end, fm.after(bm.prep));
    }

    private static String capitalizeWords(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split("\\s+")) { if (b.length() > 0) b.append(' '); b.append(Text.capitalize(w)); }
        return b.toString();
    }

    static String splice(String s, int start, int end, String with) { return s.substring(0, start) + with + s.substring(end); }

    /** Appends before the final punctuation: "me lembre de X?" + "às 10" → "me lembre de X às 10?". */
    private static String append(String s, String add) {
        Matcher m = Pattern.compile("^(.*?)(\\s*[?.!]*)$", Pattern.DOTALL).matcher(s);
        return m.matches() ? m.group(1) + " " + add + m.group(2) : s + " " + add;
    }
}
