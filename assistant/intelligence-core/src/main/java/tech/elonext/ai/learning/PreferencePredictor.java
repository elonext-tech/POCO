package tech.elonext.ai.learning;

import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.util.Text;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Preference prediction (capability 110, with 102 and 103): fills a vague request ("toca uma música", "abre aquele
 * jogo", "o volume de sempre", "liga pra quem eu sempre ligo") with what the owner most often chose, from the commands
 * they ran on this device. Deterministic, no model, nothing leaves the phone.
 *
 * <p>Rules, fixed before the tests were written: a use counts with weight {@code 0.5^(age/HALF_LIFE_DAYS)} inside the last
 * {@link #WINDOW_DAYS}; the narrowest context with enough data decides (same hour ±{@link #HOUR_SPAN} and same kind of
 * day, then same hour, then any time); the winner needs {@link #MIN_SUPPORT} uses in that context and
 * {@link #MIN_CONFIDENCE} of its weight, otherwise it asks. A preference the owner said ("eu prefiro o Deezer") wins
 * over the history, and one they said they dislike is never offered. A sensitive slot (a call) is only suggested:
 * {@link #command} gives nothing for it, so the caller cannot run it without the owner's own request and confirmation.
 */
public final class PreferencePredictor {
    public static final int MIN_SUPPORT = 3, WINDOW_DAYS = 60, HOUR_SPAN = 1, MAX_CANDIDATES = 3;
    public static final double MIN_CONFIDENCE = 0.6, HALF_LIFE_DAYS = 14;

    public enum Slot {
        MUSIC("app de música", "Qual app de música", "abre o ", false),
        GAME("jogo", "Qual jogo", "abre o ", false),
        VOLUME("volume", "Em quanto você quer o volume", "coloca o volume em ", false),
        CONTACT("contato", "Para quem você quer ligar", "liga para ", true);
        public final String noun, question, ask;
        /** Never run from a prediction, only suggested. */
        public final boolean sensitive;
        Slot(String noun, String question, String ask, boolean sensitive) { this.noun = noun; this.question = question; this.ask = ask; this.sensitive = sensitive; }
    }

    /** One choice the owner made: when, in which slot, and the value (a normalized key). */
    public static final class Use {
        public final long at; public final Slot slot; public final String value;
        public Use(long at, Slot slot, String value) { this.at = at; this.slot = slot; this.value = key(value); }
    }

    /** A preference the owner said: the thing ("o Deezer") and whether they like it. */
    public static final class Stated {
        public final String thing; public final boolean likes;
        public Stated(String thing, boolean likes) { this.thing = key(thing); this.likes = likes; }
    }

    public static final class Prediction {
        public final Slot slot;
        /** The predicted value (normalized key), or null when it abstains. */
        public final String value, label;
        public final double confidence;
        public final int support, total;
        public final boolean stated, sensitive;
        /** Why, in the owner's words ("você costuma usar o Spotify por volta das 21h"), or null when it abstains. */
        public final String reason;
        /** The question to ask when it abstains, null otherwise. */
        public final String question;
        /** The values seen, most likely first (at most {@link #MAX_CANDIDATES}). */
        public final List<String> candidates;
        Prediction(Slot slot, String value, double confidence, int support, int total, boolean stated, String reason, String question, List<String> candidates) {
            this.slot = slot; this.value = value; this.label = value == null ? null : label(slot, value); this.confidence = confidence; this.support = support;
            this.total = total; this.stated = stated; this.sensitive = slot.sensitive; this.reason = reason; this.question = question;
            this.candidates = Collections.unmodifiableList(candidates);
        }
        public boolean abstained() { return value == null; }
        @Override public String toString() {
            return abstained() ? slot + ": pergunta (" + question + ") " + candidates
                : String.format(Locale.ROOT, "%s: %s %.2f (%d de %d) %s", slot, value, confidence, support, total, reason);
        }
    }

    private PreferencePredictor() {}

    // ---- vague requests ----

    private static final Pattern MUSIC = Pattern.compile("^(?:(?:toc[ae]|tocar|toque|coloc[ae]|colocar|coloque|poe|bot[ae]|botar|solt[ae]|soltar)"
        + " (?:uma|umas|um|alguma|algum|aquela|aquele|a minha|minha|o meu|meu) (?:musica|musicas|som|sonzinho|playlist|musiquinha)(?: ai| pra mim| para mim| aqui)?"
        + "|(?:quero|bora|vamos|vou) ouvir(?: uma| alguma)? musica|(?:abr[ae]|abrir) (?:o |meu |o meu |aquele )?(?:app|aplicativo) de musica)$");
    private static final Pattern GAME = Pattern.compile("^(?:(?:abr[ae]|abrir|inici[ae]|iniciar|coloc[ae]|bot[ae]|poe) (?:aquele|o meu|meu|um|algum|o) jogo"
        + "(?: de sempre| que eu (?:mais )?(?:jogo|gosto))?|(?:quero|bora|vamos|vou) jogar(?: um pouco| alguma coisa| um jogo)?)$");
    private static final Pattern VOLUME = Pattern.compile("^(?:(?:coloc[ae]|colocar|coloque|deix[ae]|deixar|poe|bot[ae]|ajust[ae]|volt[ae])(?: o)? volume"
        + " (?:de sempre|no de sempre|como (?:eu gosto|sempre)|do jeito que eu gosto|no meu normal|no normal)|volume de sempre)$");
    private static final Pattern CONTACT = Pattern.compile("^(?:liga|ligue|ligar|telefona|telefone) (?:para|pra|pro) (?:aquela pessoa|quem eu (?:mais|sempre) ligo"
        + "|a pessoa de sempre|o de sempre|a de sempre|quem eu costumo ligar)$");

    /** The slot a vague request leaves open, or null when the request is exact (or not a request of this kind). */
    public static Slot vague(String normalized) {
        if (normalized == null) return null;
        String t = normalized.trim();
        return MUSIC.matcher(t).matches() ? Slot.MUSIC : GAME.matcher(t).matches() ? Slot.GAME : VOLUME.matcher(t).matches() ? Slot.VOLUME
            : CONTACT.matcher(t).matches() ? Slot.CONTACT : null;
    }

    // ---- what the history is made of ----

    static final Set<String> MUSIC_APPS = new HashSet<>(Arrays.asList("spotify", "deezer", "youtube music", "amazon music", "apple music", "soundcloud",
        "tidal", "palco mp3", "sua musica", "resso", "napster", "radio"));
    static final Set<String> GAMES = new HashSet<>(Arrays.asList("free fire", "free fire max", "minecraft", "roblox", "clash royale", "clash of clans",
        "brawl stars", "pubg", "pubg mobile", "call of duty", "cod mobile", "candy crush", "subway surfers", "genshin impact", "among us", "fortnite",
        "ea fc", "fifa", "efootball", "pou", "asphalt", "8 ball pool", "ludo king", "stumble guys", "mobile legends", "wild rift", "pokemon go",
        "dream league soccer", "xadrez", "chess", "sudoku", "paciencia", "solitaire", "hay day", "honkai star rail", "gta"));

    /** The choice a command shows, or null when it says nothing about a slot (opening WhatsApp is not a music choice). */
    public static Use use(long at, DeviceCommands.Command c) {
        if (c == null) return null;
        switch (c.kind) {
            case MEDIA_SEARCH: return "true".equals(c.arg("play")) ? new Use(at, Slot.MUSIC, c.arg("app").replace('_', ' ')) : null;
            case OPEN_APP: {
                String app = key(c.arg("app"));
                return MUSIC_APPS.contains(app) ? new Use(at, Slot.MUSIC, app) : GAMES.contains(app) ? new Use(at, Slot.GAME, app) : null;
            }
            case VOLUME: return "set".equals(c.arg("direction")) ? new Use(at, Slot.VOLUME, c.arg("percent")) : null;
            case CONTACT: return "dial".equals(c.arg("action")) ? new Use(at, Slot.CONTACT, c.arg("name")) : null;
            default: return null;
        }
    }

    /** A preference memory ("gosto: o Deezer" = "gosta", "app de música favorito" = "Deezer") as a stated preference, or null. */
    public static Stated stated(String attribute, String value) {
        if (attribute == null || value == null) return null;
        String a = Text.foldSameLength(attribute.toLowerCase(Locale.ROOT));
        if (a.startsWith("gosto: ")) return new Stated(attribute.substring(7), !Text.foldSameLength(value.toLowerCase(Locale.ROOT)).startsWith("nao"));
        return a.matches(".*(?:favorit|preferid|predilet|prefer).*") ? new Stated(value, true) : null;
    }

    // ---- prediction ----

    public static Prediction predict(Slot slot, List<Use> history, List<Stated> stated, ZoneId zone, long now) {
        List<Use> uses = new ArrayList<>();
        for (Use u : history) if (u.slot == slot && u.at <= now && u.at >= now - WINDOW_DAYS * 86_400_000L && !u.value.isEmpty()) uses.add(u);
        Set<String> seen = new HashSet<>();
        for (Use u : uses) seen.add(u.value);
        // What the owner said comes first, the most recent statement winning; a dislike removes the value from the history.
        Set<String> disliked = new HashSet<>();
        for (Stated s : stated) {
            if (!applies(slot, s.thing, seen) || disliked.contains(s.thing)) continue;
            if (!s.likes) { disliked.add(s.thing); continue; }
            return new Prediction(slot, s.thing, 1, 0, uses.size(), true, "você me disse que prefere " + label(slot, s.thing), null, Collections.singletonList(s.thing));
        }
        uses.removeIf(u -> disliked.contains(u.value));
        ZonedDateTime z = Instant.ofEpochMilli(now).atZone(zone);
        boolean weekend = weekend(z.getDayOfWeek());
        for (int level = 0; level < 3; level++) {
            Map<String, double[]> score = new HashMap<>();   // value → {weight, count}
            int total = 0;
            for (Use u : uses) {
                ZonedDateTime uz = Instant.ofEpochMilli(u.at).atZone(zone);
                int dh = Math.abs(uz.getHour() - z.getHour());
                boolean hour = Math.min(dh, 24 - dh) <= HOUR_SPAN, day = weekend(uz.getDayOfWeek()) == weekend;
                if (level == 0 && !(hour && day) || level == 1 && !hour) continue;
                double[] s = score.computeIfAbsent(u.value, k -> new double[2]);
                s[0] += Math.pow(0.5, (now - u.at) / 86_400_000.0 / HALF_LIFE_DAYS);
                s[1]++;
                total++;
            }
            if (total < MIN_SUPPORT) continue;
            List<String> ranked = ranked(score);
            double[] top = score.get(ranked.get(0));
            if (top[1] < MIN_SUPPORT) continue;   // too few in this context: a wider one may have enough
            double sum = 0;
            for (double[] s : score.values()) sum += s[0];
            double conf = top[0] / sum;
            List<String> cands = ranked.subList(0, Math.min(MAX_CANDIDATES, ranked.size()));
            if (conf < MIN_CONFIDENCE) return abstain(slot, cands);
            String when = level == 2 ? "" : " por volta das " + z.getHour() + "h" + (level == 0 ? (weekend ? " no fim de semana" : " nos dias de semana") : "");
            String reason = verb(slot, ranked.get(0)) + when + " (" + (int) top[1] + " de " + total + " vezes)";
            return new Prediction(slot, ranked.get(0), conf, (int) top[1], total, false, reason, null, cands);
        }
        Map<String, double[]> score = new HashMap<>();
        for (Use u : uses) score.computeIfAbsent(u.value, k -> new double[2])[0] += Math.pow(0.5, (now - u.at) / 86_400_000.0 / HALF_LIFE_DAYS);
        List<String> ranked = ranked(score);
        return abstain(slot, ranked.subList(0, Math.min(MAX_CANDIDATES, ranked.size())));
    }

    /**
     * The command a prediction fills: opening the app, or the volume level. Null when it abstained or when the slot is
     * sensitive (a call): those are only suggested.
     */
    public static DeviceCommands.Command command(Prediction p) {
        if (p == null || p.abstained() || p.sensitive) return null;
        switch (p.slot) {
            case MUSIC: case GAME: return DeviceCommands.openApp(p.value);
            case VOLUME: return DeviceCommands.parse("coloca o volume em " + p.value);
            default: return null;
        }
    }

    private static Prediction abstain(Slot slot, List<String> cands) {
        List<String> labels = new ArrayList<>();
        for (String c : cands) labels.add(label(slot, c));
        String q = (cands.isEmpty() ? "Ainda não sei qual " + slot.noun + " você prefere. " : "") + slot.question
            + (labels.isEmpty() ? "" : ": " + (labels.size() == 1 ? labels.get(0) : String.join(", ", labels.subList(0, labels.size() - 1)) + " ou " + labels.get(labels.size() - 1))) + "?";
        return new Prediction(slot, null, 0, 0, 0, false, null, q, new ArrayList<>(cands));
    }

    private static List<String> ranked(Map<String, double[]> score) {
        List<String> r = new ArrayList<>(score.keySet());
        r.sort((x, y) -> { int c = Double.compare(score.get(y)[0], score.get(x)[0]); return c != 0 ? c : x.compareTo(y); });
        return r;
    }

    private static boolean applies(Slot slot, String thing, Set<String> seen) {
        switch (slot) {
            case MUSIC: return MUSIC_APPS.contains(thing) || seen.contains(thing);
            case GAME: return GAMES.contains(thing) || seen.contains(thing);
            default: return false;   // a volume or a person to call is never taken from "eu gosto de …"
        }
    }

    private static boolean weekend(DayOfWeek d) { return d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY; }

    private static String verb(Slot slot, String value) {
        switch (slot) {
            case MUSIC: return "você costuma usar o " + label(slot, value);
            case GAME: return "você costuma jogar " + label(slot, value);
            case VOLUME: return "você costuma deixar o volume em " + label(slot, value);
            default: return "você costuma ligar para " + label(slot, value);
        }
    }

    static String label(Slot slot, String value) {
        if (slot == Slot.VOLUME) return value + "%";
        StringBuilder b = new StringBuilder();
        for (String w : value.split(" ")) {
            if (w.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(w.equals("youtube") ? "YouTube" : w.equals("fc") || w.equals("gta") || w.equals("pubg") ? w.toUpperCase(Locale.ROOT) : Text.capitalize(w));
        }
        return b.toString();
    }

    /** Lower case, no accents or punctuation, without leading articles and "app"/"jogo": "o App do Spotify" → "spotify". */
    static String key(String s) {
        if (s == null) return "";
        String k = Text.foldSameLength(s.toLowerCase(Locale.ROOT)).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        k = k.replaceFirst("^(?:(?:o|a|os|as|do|da|de|meu|minha) )?(?:(?:app|aplicativo|jogo) )?(?:(?:do|da|de) )?", "");
        return k.equals("yt music") ? "youtube music" : k;
    }
}
