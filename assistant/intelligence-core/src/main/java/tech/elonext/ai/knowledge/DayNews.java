package tech.elonext.ai.knowledge;

import tech.elonext.ai.security.InjectionGuard;
import tech.elonext.ai.util.Json;
import tech.elonext.ai.util.Text;

import java.io.IOException;
import java.net.URLEncoder;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Weather and headlines from free public sources: the forecast of MET Norway for a city found in the Wikipedia, and the
 * public feeds of Agência Brasil and ONU News. Only the city's coordinates, with two decimals, leave the phone; nothing about the owner does.
 * What comes back is data with a source and a date; without it, or when it is old, the caller hears so and nothing is made up.
 */
public final class DayNews {
    /** One page as text; throws without connection, over the size limit or on any answer other than 200. */
    public interface Web { String get(String url) throws IOException; }

    public static final class Headline {
        public final String title, url, source; public final long at;
        /** Another source that told the same, or "". */
        public String also = "";
        Headline(String title, String url, String source, long at) { this.title = title; this.url = url; this.source = source; this.at = at; }
    }

    public static final class Weather {
        public final String city, sky; public final LocalDate day; public final int min, max; public final double rainMm; public final Integer rainFrom; public final long updated;
        Weather(String city, String sky, LocalDate day, int min, int max, double rainMm, Integer rainFrom, long updated) {
            this.city = city; this.sky = sky; this.day = day; this.min = min; this.max = max; this.rainMm = rainMm; this.rainFrom = rainFrom; this.updated = updated;
        }
        public String text(LocalDate today) {
            String when = day.equals(today) ? "Hoje" : day.equals(today.plusDays(1)) ? "Amanhã" : day.getDayOfMonth() + "/" + day.getMonthValue();
            String rain = rainMm < 0.5 ? "sem chuva prevista" : "chuva prevista" + (rainFrom == null ? "" : " a partir das " + rainFrom + "h") + (rainMm >= 10 ? ", forte" : "");
            return when + " em " + city + ": " + sky + ", " + (min == max ? min + " graus" : "de " + min + " a " + max + " graus") + ", " + rain + ".";
        }
    }

    public enum Topic {
        ALL("ultimasnoticias", ""), ECONOMY("economia", "economia|mercado|dolar|bolsa"), SPORT("esportes", "esportes?|futebol"), WORLD("internacional", "mundo|internaciona(?:l|is)|la fora"),
        POLITICS("politica", "politica"), HEALTH("saude", "saude"), EDUCATION("educacao", "educacao"), JUSTICE("justica", "justica"),
        CULTURE("cultura", "cultura");
        final String feed; final Pattern words;
        Topic(String feed, String words) { this.feed = feed; this.words = Pattern.compile("^(?:o |a |os |as )?(?:" + words + ")$"); }
        /** The feed of a subject said by the owner, or null: then the subject is looked for in all the headlines. */
        public static Topic of(String folded) { for (Topic t : values()) if (t != ALL && t.words.matcher(folded.trim()).matches()) return t; return null; }
    }

    private static final String BRASIL = "https://agenciabrasil.ebc.com.br/rss/", UN = "https://news.un.org/feed/subscribe/pt/news/all/rss.xml",
        MET = "https://api.met.no/weatherapi/locationforecast/2.0/compact", WIKI = "https://pt.wikipedia.org/api/rest_v1/page/summary/";
    /** Older than this is not "news"; read again after {@link #FRESH_MS}, never more often. */
    static final long OLD_MS = 48 * 3_600_000L, FRESH_MS = 30 * 60_000L;

    private final Web web;
    private final LongSupplier clock;
    private final Map<String, Object[]> kept = new LinkedHashMap<String, Object[]>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) { return size() > 12; }
    };

    public DayNews(Web web, LongSupplier clock) { this.web = web; this.clock = clock; }

    private synchronized String page(String url) throws IOException {
        Object[] k = kept.get(url);
        long now = clock.getAsLong();
        if (k != null && now - (Long) k[1] < FRESH_MS && now >= (Long) k[1]) return (String) k[0];
        String body = web.get(url);
        kept.put(url, new Object[] {body, now});
        return body;
    }

    // ------------------------------------------------------------------ headlines

    /** The newest first, up to {@code k}. World news come from two sources, and what both tell appears once, saying so. */
    public List<Headline> headlines(Topic t, int k) throws IOException {
        IOException failed = null;
        List<Headline> all = new ArrayList<>();
        try { all.addAll(feed(page(BRASIL + t.feed + "/feed.xml"), "Agência Brasil")); } catch (IOException e) { failed = e; }
        if (t == Topic.WORLD) try { merge(all, feed(page(UN), "ONU News")); } catch (IOException e) { failed = failed == null ? null : e; }
        if (all.isEmpty() && failed != null) throw failed;
        long now = clock.getAsLong();
        all.removeIf(h -> now - h.at > OLD_MS || h.at - now > 3_600_000L);
        all.sort(Comparator.comparingLong((Headline h) -> -h.at));
        return new ArrayList<>(all.subList(0, Math.min(k, all.size())));
    }

    /** The source has no feed of its own for these: any of the words in the headline counts. */
    private static final Map<String, Pattern> WIDE = new HashMap<>();
    static {
        Pattern science = Pattern.compile("\\b(?:ciencias?|cientificos?|cientistas?|pesquisador(?:es|as?)?|estudo|espacia(?:l|is)|vacinas?)\\b");
        Pattern tech = Pattern.compile("\\b(?:tecnologias?|tecnologic[oa]s?|digita(?:l|is)|inteligencia artificial|ia|internet|aplicativos?|celular(?:es)?|satelites?|inovacao)\\b");
        WIDE.put("ciencia", science); WIDE.put("tecnologia", tech); WIDE.put("inovacao", tech);
        WIDE.put("jogos", Pattern.compile("\\b(?:games?|gamers?|e-?sports?|jogos eletronicos|videogames?)\\b")); WIDE.put("games", WIDE.get("jogos"));
    }

    /** Headlines that have every word of the subject, in the general feed and in the world one. */
    public List<Headline> about(String subject, int k) throws IOException {
        List<String> want = words(subject);
        List<Headline> out = new ArrayList<>();
        if (want.isEmpty()) return out;
        Pattern wide = WIDE.get(Text.fold(subject).trim());
        List<Headline> all = headlines(Topic.ALL, 100);
        merge(all, headlines(Topic.WORLD, 100));
        all.sort(Comparator.comparingLong((Headline h) -> -h.at));
        for (Headline h : all) if (out.size() < k && (wide != null ? wide.matcher(Text.fold(h.title)).find() : words(h.title).containsAll(want))) out.add(h);
        return out;
    }

    private static void merge(List<Headline> into, List<Headline> more) {
        for (Headline h : more) {
            Headline same = null;
            Set<String> w = new HashSet<>(words(h.title));
            for (Headline o : into) {
                Set<String> both = new HashSet<>(words(o.title));
                int n = both.size();
                both.retainAll(w);
                if (o.url.equals(h.url) || both.size() >= 3 && both.size() * 2 >= Math.min(n, w.size())) { same = o; break; }
            }
            if (same == null) into.add(h); else if (!same.source.equals(h.source) && same.also.isEmpty()) same.also = h.source;
        }
    }

    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        for (String w : Text.words(s)) if (w.length() > 2 && !w.matches("(?:dos|das|com|para|por|que|uma|nos|nas|sobre|mais|apos|ate|entre|sem)")) out.add(w);
        return out;
    }

    private static final Pattern ITEM = Pattern.compile("<item\\b[^>]*>(.*?)</item>", Pattern.DOTALL);

    /** RSS 2.0 read by its three tags: no XML parser, so no external entity is ever followed. Undated items are left out. */
    static List<Headline> feed(String xml, String source) {
        List<Headline> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Matcher m = ITEM.matcher(xml);
        while (m.find() && out.size() < 100) {
            String title = InjectionGuard.neutralize(tag(m.group(1), "title")).replaceAll("\\s+", " ").trim(), link = tag(m.group(1), "link").trim(), date = tag(m.group(1), "pubDate").trim();
            if (title.isEmpty() || !link.startsWith("https://") && !link.startsWith("http://") || !seen.add(Text.fold(title))) continue;
            long at;
            try { at = ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli(); } catch (DateTimeException e) { continue; }
            out.add(new Headline(Text.clip(title, 180), link, source, at));
        }
        return out;
    }

    private static String tag(String item, String name) {
        Matcher m = Pattern.compile("<" + name + "\\b[^>]*>(.*?)</" + name + ">", Pattern.DOTALL).matcher(item);
        if (!m.find()) return "";
        String s = m.group(1).trim();
        if (s.startsWith("<![CDATA[") && s.endsWith("]]>")) s = s.substring(9, s.length() - 3);
        Matcher n = Pattern.compile("&#(\\d{1,5});").matcher(s.replaceAll("<[^>]{0,300}>", " "));
        StringBuffer b = new StringBuffer();
        while (n.find()) n.appendReplacement(b, Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(n.group(1)))));
        return n.appendTail(b).toString().replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }

    // ------------------------------------------------------------------ weather

    private static volatile Map<String, String[]> cities;

    /**
     * {name, state, latitude, longitude} of a Brazilian city, from the list that comes in the app; "Bom Jesus PI" picks among
     * cities of the same name, and without the state a capital comes first. Null when there is none with that name.
     */
    static String[] brazilian(String said) {
        Map<String, String[]> all = cities;
        if (all == null) {
            all = new HashMap<>();
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(DayNews.class.getResourceAsStream("municipios.txt"), java.nio.charset.StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) {
                    String[] p = l.split(";");
                    String key = String.join(" ", Text.words(p[0]));
                    all.putIfAbsent(key, p);
                    all.put(key + " " + p[1].toLowerCase(Locale.ROOT), p);
                }
            } catch (IOException | RuntimeException e) { all = Collections.emptyMap(); }
            cities = all;
        }
        return all.get(String.join(" ", Text.words(said)));
    }

    /** Null when the city is not known; a day without forecast throws. */
    public Weather weather(String city, LocalDate day, ZoneId zone) throws IOException {
        String[] here = brazilian(city);
        String name; double lat, lon;
        if (here != null) { name = here[0] + " (" + here[1] + ")"; lat = Double.parseDouble(here[2]); lon = Double.parseDouble(here[3]); }
        else {      // outside Brazil
            Map<String, Object> place = Json.object(page(WIKI + URLEncoder.encode(city.trim().replace(' ', '_'), "UTF-8").replace("+", "%20")));
            Map<String, Object> at = Json.map(place, "coordinates");
            lat = Json.dbl(at, "lat", Double.NaN); lon = Json.dbl(at, "lon", Double.NaN);
            if (Double.isNaN(lat) || Double.isNaN(lon)) return null;
            name = Text.clip(InjectionGuard.neutralize(Json.str(place, "title", city)).replaceAll(" \\(.*", ""), 60);
        }
        Map<String, Object> p = Json.map(Json.object(page(MET + String.format(Locale.ROOT, "?lat=%.2f&lon=%.2f", lat, lon))), "properties");
        double min = 99, max = -99, rain = 0; Integer from = null;
        String sky = null; int skyFar = 99;
        long now = clock.getAsLong();
        long rainUntil = 0;
        for (Object o : Json.list(p, "timeseries")) {
            if (!(o instanceof Map)) continue;
            @SuppressWarnings("unchecked") Map<String, Object> e = (Map<String, Object>) o;
            ZonedDateTime t;
            try { t = Instant.parse(Json.str(e, "time", "")).atZone(zone); } catch (DateTimeException x) { continue; }
            if (!t.toLocalDate().equals(day) || t.toInstant().toEpochMilli() < now - 3_600_000L) continue;
            Map<String, Object> d = Json.map(e, "data");
            double c = Json.dbl(Json.map(Json.map(d, "instant"), "details"), "air_temperature", Double.NaN);
            if (Double.isNaN(c)) continue;
            min = Math.min(min, c); max = Math.max(max, c);
            boolean hour = d.get("next_1_hours") instanceof Map;
            Map<String, Object> next = Json.map(d, hour ? "next_1_hours" : "next_6_hours");
            double mm = Json.dbl(Json.map(next, "details"), "precipitation_amount", 0);
            // The far hours come in blocks of six: the same rain is not added twice.
            if (t.toInstant().toEpochMilli() >= rainUntil) { rain += mm; rainUntil = t.toInstant().toEpochMilli() + (hour ? 1 : 6) * 3_600_000L; if (mm >= 0.3 && from == null) from = t.getHour(); }
            String code = Json.str(Json.map(next, "summary"), "symbol_code", null);
            if (code != null && Math.abs(t.getHour() - 14) < skyFar) { skyFar = Math.abs(t.getHour() - 14); sky = sky(code); }
        }
        if (min > max) throw new IOException("sem previsão para esse dia");
        long updated;
        try { updated = Instant.parse(Json.str(Json.map(p, "meta"), "updated_at", "")).toEpochMilli(); } catch (DateTimeException e) { throw new IOException("previsão sem data"); }
        if (now - updated > OLD_MS) throw new IOException("a previsão recebida é antiga");
        return new Weather(name, sky == null ? "sem descrição do céu" : sky, day, (int) Math.round(min), (int) Math.round(max), rain, from, updated);
    }

    private static String sky(String code) {
        if (code.contains("thunder")) return "possibilidade de trovoadas";
        if (code.startsWith("heavyrain")) return "chuva forte";
        if (code.startsWith("lightrain")) return "chuva fraca";
        if (code.startsWith("rain")) return "chuva";
        if (code.contains("snow") || code.contains("sleet")) return "neve";
        if (code.startsWith("clearsky")) return "céu limpo";
        if (code.startsWith("fair")) return "poucas nuvens";
        if (code.startsWith("partlycloudy")) return "sol entre nuvens";
        if (code.startsWith("cloudy")) return "nublado";
        return code.startsWith("fog") ? "neblina" : "tempo variável";
    }
}
