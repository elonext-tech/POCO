package tech.elonext.ai.core;

import tech.elonext.ai.agent.Reminders;
import tech.elonext.ai.context.Personality;
import tech.elonext.ai.knowledge.DayNews;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;

import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/**
 * "Bom dia, IT", "Boa noite, IT", the weather, the news and the subjects the owner asked to follow. Schedule, reminders
 * and tasks are the phone's own; weather and news come with source and date, and only when the owner asked for them in
 * that sentence or allowed them in the briefing. A source that does not answer is said, never filled in.
 */
public final class DayBriefing {
    private static final Pattern ALLOW = Pattern.compile("^(?:pode )?(?:inclu(?:ir|a|i)|coloca(?:r)?|liga(?:r)?) (?:o )?(?:clima|tempo|noticias)(?: e (?:as )?(?:clima|noticias))?(?: no (?:meu )?(?:resumo|bom dia|briefing))?$");
    private static final Pattern DENY = Pattern.compile("^(?:tir[ae]|remov[ae]|deslig(?:a|ue)|nao inclu(?:a|i)|sem) (?:o |as )?(?:clima|tempo|noticias)(?: e (?:as )?(?:clima|noticias))?(?: d?no (?:meu )?(?:resumo|bom dia|briefing)| do (?:meu )?(?:resumo|bom dia|briefing))$");
    private static final Pattern CITY = Pattern.compile("^(?:a )?minha cidade (?:e|agora e) (.{2,50})$");
    private static final Pattern WEATHER = Pattern.compile("^(?:(?:qual|como)(?: e| esta| vai estar| vai ficar| fica| ta)? (?:a |o )?(?:previsao(?: do tempo)?|tempo|clima)|previsao do tempo|vai chover|vai fazer (?:sol|frio|calor)|(?:qual )?(?:a )?temperatura)(?: (?:para|pra|de))?(?: (hoje|amanha))?(?: (?:em|no|na) (.{2,40}?))?(?: (hoje|amanha))?$");
    private static final Pattern WORLD = Pattern.compile("^(?:me )?(?:atualiz[ae]|atualizar)(?: me)?(?: (?:sobre|com)(?: (?:o|as))? (?:mundo|noticias))?$|^(?:o )?que (?:esta |ta )?(?:aconteceu|acontecendo|acontece|rolou|rolando)(?: de (?:novo|importante))? no (mundo|brasil)(?: hoje)?$");
    private static final Pattern NEWS = Pattern.compile("^(?:(?:quais|qual)(?: sao| e)?(?: as)? |me (?:da|de|fala|conta|diz|mostra|le) (?:as )?|quero (?:as |ouvir as )?|tem )?(?:ultimas |principais |alguma )?(?:noticias?|novidades|manchetes)(?: (?:de|do) (?:hoje|dia))?(?: (?:sobre|de|do|da|no|na) (.{2,60}))?$");
    private static final Pattern FOLLOW = Pattern.compile("^(?:me )?(?:avis[ae]|acompanh[ae]|monitor[ae])(?: me)?(?: (?:quando (?:houver|tiver|sair|sairem)|se (?:houver|tiver)))?(?: (?:alguma )?(?:novidades?|noticias?))? (?:sobre|do|da|de) (.{2,60})$");
    private static final Pattern UNFOLLOW = Pattern.compile("^(?:para|pare|parar|deixa|deixe) de (?:acompanhar|monitorar|me avisar sobre)(?: (?:o|a|os|as))? (.{2,60})$");
    private static final Pattern FOLLOWED = Pattern.compile("^(?:o )?que (?:voce )?(?:esta |ta )?(?:acompanhando|monitorando)(?: para mim| pra mim)?$|^(?:quais )?(?:os )?assuntos (?:acompanhados|que voce acompanha)$");
    private static final Pattern STEP = Pattern.compile("^(?:qual (?:e )?)?(?:a )?(?:(proxima|outra) (?:noticia|manchete)|(?:noticia|manchete) (seguinte|anterior)|(?:volta|volte) (?:para )?(?:a )?(?:noticia|manchete)(?: anterior)?)$");
    private static final Pattern OPEN = Pattern.compile("^(?:abr[ae]|abrir|quero ler|ler) (?:a |essa |esta )?(?:(primeira|segunda|terceira|quarta|quinta) )?(?:noticia|manchete|materia)(?: (?:no navegador|completa|inteira))?$");
    private static final List<String> ORDER = Arrays.asList("primeira", "segunda", "terceira", "quarta", "quinta");
    /** News told longer ago than this are not what "a próxima notícia" means. */
    private static final long FRESH_MS = 30 * 60_000L;
    private static final String ONLINE = "day_online", PLACE = "day_city", SUBJECTS = "day_subjects", SEEN = "day_seen";
    static final int MAX_SUBJECTS = 8;

    private final Intelligence ai;
    private final Db db;
    private final DailyRequests daily;
    private volatile DayNews news;
    /** What was told last, to go on from there; and what the answer being made is telling. */
    private List<DayNews.Headline> told = Collections.emptyList();
    private final List<DayNews.Headline> telling = new ArrayList<>();
    private int at = -1;
    private long toldAt;

    DayBriefing(Intelligence ai, Db db, DailyRequests daily) { this.ai = ai; this.db = db; this.daily = daily; }

    /** The app brings the connection; without it "bom dia" is only a greeting, as before. */
    public void setWeb(DayNews.Web w) { news = w == null ? null : new DayNews(w, ai::now); }

    // ------------------------------------------------------------------ choices

    private String get(String key) { Db.Row r = db.first("SELECT value FROM settings WHERE key = ?", key); return r == null ? "" : r.str("value"); }
    private void put(String key, String v) { db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES (?,?,?)", key, v, ai.now()); }
    public boolean online() { return "1".equals(get(ONLINE)); }
    public void setOnline(boolean on) { put(ONLINE, on ? "1" : "0"); }
    public String city() { return get(PLACE); }
    public void setCity(String c) { put(PLACE, Text.clip(c.replaceAll("[\\r\\n/?#]", " ").trim(), 50)); }
    public List<String> subjects() { List<String> l = new ArrayList<>(); for (String s : get(SUBJECTS).split("\n")) if (!s.trim().isEmpty()) l.add(s.trim()); return l; }

    // ------------------------------------------------------------------ requests

    Response handle(Request req, long t0, String raw, String t) {
        if (news == null || !req.owner()) return null;
        Matcher m;
        telling.clear();     // of an answer that did not get to be said
        String plain = withoutName(t);
        ZonedDateTime now = Instant.ofEpochMilli(ai.now()).atZone(ai.zone());
        if (plain.equals("bom dia") && now.getHour() >= 4 && now.getHour() < 12) return say(req, t0, morning(now));
        if (plain.equals("boa noite") && now.getHour() >= 18) return say(req, t0, evening(now));
        if (ALLOW.matcher(plain).matches()) {
            setOnline(true);
            return say(req, t0, "Certo. No \"bom dia\" vou incluir notícias" + (city().isEmpty() ? ". Para o clima, diga \"minha cidade é\" e o nome dela." : " e o clima de " + city() + ".") + " Só a cidade sai do celular.");
        }
        if (DENY.matcher(plain).matches()) { setOnline(false); return say(req, t0, "Tirei clima e notícias do resumo. Ele volta a usar só o que está no celular."); }
        if ((m = CITY.matcher(plain)).matches()) { setCity(as(raw, m.group(1))); return say(req, t0, "Anotei: sua cidade é " + city() + "."); }
        if ((m = WEATHER.matcher(plain)).matches()) {
            String where = m.group(2) == null ? city() : as(raw, m.group(2));
            if (where.isEmpty()) return ai.reply(req, t0, Response.Route.CLARIFY, "De qual cidade? Diga, por exemplo, \"minha cidade é Campinas\", e eu guardo.", "weather", 1, null, null);
            return say(req, t0, weather(where, "amanha".equals(m.group(1)) || "amanha".equals(m.group(3)) ? now.toLocalDate().plusDays(1) : now.toLocalDate(), now));
        }
        if ((m = WORLD.matcher(plain)).matches()) {
            if ("brasil".equals(m.group(1))) return say(req, t0, brazil(5, now));
            return say(req, t0, "No Brasil:\n" + brazil(3, now) + "\nNo mundo:\n" + headlines(DayNews.Topic.WORLD, 3, now));
        }
        if ((m = NEWS.matcher(plain)).matches()) {
            String about = m.group(1) == null ? "" : m.group(1).replaceAll("(?:^| )(?:de )?hoje$", "").trim();
            if (about.isEmpty() || about.equals("brasil") || about.equals("dia")) return say(req, t0, headlines(DayNews.Topic.ALL, 5, now));
            DayNews.Topic topic = DayNews.Topic.of(about);
            return say(req, t0, topic != null ? headlines(topic, 5, now) : about(as(raw, m.group(1)), now));
        }
        if ((m = STEP.matcher(plain)).matches()) {
            if (told.isEmpty() || ai.now() - toldAt > FRESH_MS) return say(req, t0, headlines(DayNews.Topic.ALL, 5, now));
            int next = m.group(1) != null || "seguinte".equals(m.group(2)) ? at + 1 : at - 1;
            if (next >= told.size()) return say(req, t0, "Essa foi a última. Peça \"notícias\" para eu buscar de novo.");
            if (next < 0) return say(req, t0, "Essa é a primeira.");
            at = next; toldAt = ai.now();
            return say(req, t0, (at + 1) + " de " + told.size() + ". " + line(told.get(at), now));
        }
        if ((m = OPEN.matcher(plain)).matches()) {
            int n = m.group(1) == null ? Math.max(0, at) : ORDER.indexOf(m.group(1));
            if (told.isEmpty() || ai.now() - toldAt > FRESH_MS) return say(req, t0, "Peça as notícias primeiro, depois diga qual quer abrir.");
            if (n >= told.size()) return say(req, t0, told.size() == 1 ? "Só contei uma notícia." : "Contei só " + told.size() + " notícias.");
            if (ai.deviceExec() == null || !told.get(n).url.startsWith("https://")) return say(req, t0, "Não consigo abrir essa matéria aqui.");
            at = n; toldAt = ai.now();
            return ai.runDevice(req, t0, ai.deviceExec(), tech.elonext.ai.agent.DeviceCommands.site(told.get(n).url));
        }
        if (FOLLOWED.matcher(plain).matches()) {
            List<String> l = subjects();
            return say(req, t0, l.isEmpty() ? "Não estou acompanhando nenhum assunto. Diga \"me avise quando houver novidades sobre\" e o assunto." : "Estou acompanhando: " + String.join(", ", l) + ".");
        }
        if ((m = UNFOLLOW.matcher(plain)).matches()) {
            List<String> l = subjects();
            String gone = Text.fold(m.group(1));
            if (!l.removeIf(s -> Text.fold(s).equals(gone))) return null;
            put(SUBJECTS, String.join("\n", l));
            return say(req, t0, "Parei de acompanhar " + as(raw, m.group(1)) + ".");
        }
        if (plain.matches(".*\\b(?:novidades?|noticias?|acompanh\\w+|monitor\\w+)\\b.*") && (m = FOLLOW.matcher(plain)).matches()) {
            List<String> l = subjects();
            String s = as(raw, m.group(1));
            if (l.stream().noneMatch(x -> Text.fold(x).equals(Text.fold(s)))) {
                if (l.size() >= MAX_SUBJECTS) return say(req, t0, "Já acompanho " + MAX_SUBJECTS + " assuntos. Diga \"para de acompanhar\" e um deles para abrir espaço.");
                l.add(s);
                put(SUBJECTS, String.join("\n", l));
            }
            return say(req, t0, "Vou acompanhar " + s + " na Agência Brasil e na ONU News e aviso quando sair algo novo, fora do horário de silêncio. Para parar, diga \"para de acompanhar " + s + "\".");
        }
        return null;
    }

    /** The headline a card or "abre essa notícia" refers to; none after a while. */
    public boolean hasNews() { return !told.isEmpty() && ai.now() - toldAt <= FRESH_MS; }

    private Response say(Request req, long t0, String text) {
        if (!telling.isEmpty()) { told = new ArrayList<>(telling); telling.clear(); at = -1; toldAt = ai.now(); }
        return ai.reply(req, t0, Response.Route.TOOL, text, "day", 1, null, null);
    }

    /** The name may come at the end ("bom dia, IT"). */
    private String withoutName(String t) {
        String s = t.replaceAll("[,.!?]+", " ").replaceAll("\\s+", " ").trim();
        List<String> names = new ArrayList<>(Arrays.asList("it", "elonext", "jarvis", "javis", Text.fold(ai.personality().assistantName)));
        for (String n : names) if (!n.isEmpty() && s.endsWith(" " + n)) return s.substring(0, s.length() - n.length()).trim();
        return s;
    }

    /** The words as the owner wrote them, with accents and capitals; the folded ones when they are not found. */
    private static String as(String raw, String folded) {
        int at = Text.foldSameLength(raw).indexOf(folded);
        String s = at < 0 ? folded : raw.substring(at, at + folded.length());
        return s.equals(s.toLowerCase(Locale.ROOT)) ? capitals(s) : s;
    }

    private static String capitals(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split(" ")) b.append(b.length() == 0 ? "" : " ").append(w.matches("(?:de|do|da|dos|das|e|o|a|os|as|em)") ? w : Text.capitalize(w));
        return b.toString();
    }

    // ------------------------------------------------------------------ texts

    private String hello(String greeting) {
        Personality p = ai.personality();
        String who = !p.ownerTreatment.isEmpty() ? p.ownerTreatment : p.treatments.isEmpty() ? "" : p.treatments.get(0);
        return greeting + (who.isEmpty() ? "" : ", " + who) + ".";
    }

    private String morning(ZonedDateTime now) {
        StringBuilder b = new StringBuilder(hello("Bom dia")).append(' ').append(daily.summary(now.toLocalDate()));
        if (!online()) return b.append("\nPara eu incluir clima e notícias da internet, diga \"pode incluir clima e notícias\".").toString();
        if (!city().isEmpty()) b.append("\nClima: ").append(weather(city(), now.toLocalDate(), now));
        return b.append("\nNo Brasil:\n").append(brazil(3, now)).append("\nNo mundo:\n").append(headlines(DayNews.Topic.WORLD, 2, now)).toString();
    }

    private String evening(ZonedDateTime now) {
        StringBuilder b = new StringBuilder(hello("Boa noite"));
        long today = now.toLocalDate().atStartOfDay(now.getZone()).toInstant().toEpochMilli(), end = now.toLocalDate().plusDays(1).atStartOfDay(now.getZone()).toInstant().toEpochMilli();
        int late = 0;
        for (Reminders.Item i : ai.reminders.pending()) if (i.due != null && i.due >= today && i.due < end) late++;
        List<String> done = new ArrayList<>();
        for (Reminders.Item i : ai.reminders.done(30)) if (i.due != null && i.due >= today && i.due < end || i.due == null && i.created >= today) done.add(i.title);
        b.append(done.isEmpty() ? " Hoje não há tarefas marcadas como concluídas." : " Concluído hoje: " + String.join(", ", done.subList(0, Math.min(5, done.size()))) + ".");
        if (late > 0) b.append(late == 1 ? " Ficou 1 lembrete de hoje em aberto." : " Ficaram " + late + " lembretes de hoje em aberto.");
        b.append("\nAmanhã. ").append(daily.summary(now.toLocalDate().plusDays(1)));
        if (online() && !city().isEmpty()) b.append("\nClima: ").append(weather(city(), now.toLocalDate().plusDays(1), now));
        return b.toString();
    }

    private String weather(String where, LocalDate day, ZonedDateTime now) {
        try {
            DayNews.Weather w = news.weather(where, day, now.getZone());
            if (w == null) return "Não achei a cidade \"" + where + "\". Diga o nome completo.";
            return w.text(now.toLocalDate()) + " Fonte: MET Norway, atualizado " + when(w.updated, now) + ".";
        } catch (IOException | IllegalArgumentException e) { return "não consegui a previsão agora (" + why(e) + ")."; }
    }

    private String headlines(DayNews.Topic t, int k, ZonedDateTime now) {
        try { return list(news.headlines(t, k), now, "Nenhuma notícia das últimas 48 horas nessa fonte."); }
        catch (IOException e) { return "Não consegui as notícias agora (" + why(e) + ")."; }
    }

    /** The general feed also carries the world's: here they would be said twice. */
    private String brazil(int k, ZonedDateTime now) {
        try {
            List<DayNews.Headline> l = news.headlines(DayNews.Topic.ALL, 100);
            l.removeIf(h -> h.url.contains("/internacional/"));
            return list(l.subList(0, Math.min(k, l.size())), now, "Nenhuma notícia das últimas 48 horas nessa fonte.");
        } catch (IOException e) { return "Não consegui as notícias agora (" + why(e) + ")."; }
    }

    private String about(String subject, ZonedDateTime now) {
        try { return list(news.about(subject, 5), now, "Não achei notícias das últimas 48 horas sobre " + subject + " na Agência Brasil nem na ONU News."); }
        catch (IOException e) { return "Não consegui as notícias agora (" + why(e) + ")."; }
    }

    private static String why(Exception e) { return e instanceof IOException && e.getMessage() != null && e.getMessage().length() < 80 ? e.getMessage() : "a fonte não respondeu"; }

    private String list(List<DayNews.Headline> l, ZonedDateTime now, String none) {
        if (l.isEmpty()) return none;
        StringBuilder b = new StringBuilder();
        for (DayNews.Headline h : l) b.append(b.length() == 0 ? "" : "\n").append("• ").append(line(h, now));
        telling.addAll(l);
        return b.toString();
    }

    private static String line(DayNews.Headline h, ZonedDateTime now) {
        return h.title.replaceAll("\\.$", "") + " (" + h.source + (h.also.isEmpty() ? "" : " e " + h.also) + ", " + when(h.at, now) + ")";
    }

    private static String when(long at, ZonedDateTime now) {
        ZonedDateTime d = Instant.ofEpochMilli(at).atZone(now.getZone());
        String day = d.toLocalDate().equals(now.toLocalDate()) ? "hoje" : d.toLocalDate().equals(now.toLocalDate().minusDays(1)) ? "ontem" : String.format(Locale.ROOT, "%02d/%02d", d.getDayOfMonth(), d.getMonthValue());
        return day + String.format(Locale.ROOT, " às %02d:%02d", d.getHour(), d.getMinute());
    }

    // ------------------------------------------------------------------ what the owner follows

    /** One new headline about a followed subject, or null. Off the network when there is no subject, and never in the hours of silence. */
    public String nextNews() {
        DayNews n = news;
        List<String> l = subjects();
        if (n == null || l.isEmpty()) return null;
        ZonedDateTime now = Instant.ofEpochMilli(ai.now()).atZone(ai.zone());
        if (!ai.proactive.rules().on || ai.proactive.rules().quiet(now.getHour())) return null;
        List<String> seen = new ArrayList<>(Arrays.asList(get(SEEN).split("\n")));
        for (String s : l) {
            try {
                for (DayNews.Headline h : n.about(s, 5)) {
                    String key = Integer.toHexString(h.url.hashCode());
                    if (seen.contains(key)) continue;
                    seen.add(key);
                    put(SEEN, String.join("\n", seen.subList(Math.max(0, seen.size() - 60), seen.size())));
                    return s + ": " + h.title + " (" + h.source + ", " + when(h.at, now) + ")";
                }
            } catch (IOException e) { return null; }   // tried again on the next hour
        }
        return null;
    }
}
