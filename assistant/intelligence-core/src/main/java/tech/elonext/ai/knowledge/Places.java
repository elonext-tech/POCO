package tech.elonext.ai.knowledge;

import tech.elonext.ai.util.Text;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Where cities are, with nothing asked to the internet (módulo 67): every municipality of Brazil and the large cities and
 * capitals of the world, each as one point. Straight lines and directions only; streets and routes stay with the map app.
 * Data: kelvins/municipios-brasileiros (MIT) and GeoNames (CC BY 4.0); see LICENCAS.txt beside the tables.
 */
public final class Places {
    private Places() {}

    public static final class Place {
        /** {@code uf} is empty outside Brazil; {@code country} is the ISO code. */
        public final String name, uf, country; public final double lat, lon;
        final int people; final boolean capital, known;
        /** Other places with the same name that were left aside, to be told: "PE", or "MG e PB". */
        String also = "";
        Place(String name, String uf, String country, double lat, double lon, int people, boolean capital, boolean known) {
            this.name = name; this.uf = uf; this.country = country; this.lat = lat; this.lon = lon; this.people = people; this.capital = capital; this.known = known;
        }
        public boolean brazil() { return !uf.isEmpty(); }
        /** "Campinas (SP)", "Londres (Reino Unido)". */
        public String label() { return name + " (" + (brazil() ? uf : countryName(country)) + ")"; }
        /** "em São Paulo", "no Reino Unido". */
        public String where() { return FactTables.in(brazil() ? uf : countryName(country)); }
        Place with(String also) { Place p = new Place(name, uf, country, lat, lon, people, capital, known); p.also = also; return p; }
    }

    /** One place, several to choose from, or none. */
    public static final class Found {
        public final Place place; public final List<Place> choices;
        Found(Place p, List<Place> c) { place = p; choices = c; }
        boolean any() { return place != null || !choices.isEmpty(); }
    }

    private static final class Tables {
        final Map<String, List<Place>> byName = new HashMap<>(12_000);
        final List<Place> brazil = new ArrayList<>(5600), world = new ArrayList<>(6000);
        final Map<String, String> countries = new HashMap<>();
        void name(String k, Place p) { List<Place> l = byName.computeIfAbsent(k, x -> new ArrayList<>(1)); if (!l.contains(p)) l.add(p); }
    }
    /** Read again when memory was needed for something else. */
    private static java.lang.ref.SoftReference<Tables> cache = new java.lang.ref.SoftReference<>(null);

    static String key(String s) { return String.join(" ", Text.words(s)); }
    private static final Locale PT = new Locale("pt", "BR");
    static String countryName(String iso) { String n = new Locale("", iso).getDisplayCountry(PT); return n.isEmpty() ? iso : n; }

    private interface Row { void of(String[] c); }

    private static void rows(String file, Row r) {
        try (InputStream in = Places.class.getResourceAsStream("/tech/elonext/ai/knowledge/lugares/" + file)) {
            if (in == null) return;
            BufferedReader b = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String l; (l = b.readLine()) != null; ) if (!l.startsWith("#") && !l.isEmpty()) r.of(l.split("\t", -1));
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private static synchronized Tables tables() {
        Tables c = cache.get();
        if (c != null) return c;
        final Tables t = new Tables();
        rows("municipios.tsv", r -> {
            Place p = new Place(r[0], r[1], "BR", Double.parseDouble(r[2]), Double.parseDouble(r[3]), 0, r[4].equals("1") || r[1].equals("DF"), true);
            t.brazil.add(p);
            t.name(key(r[0]), p);
        });
        rows("cidades.tsv", r -> {
            Place p = new Place(r[0], "", r[1], Double.parseDouble(r[2]), Double.parseDouble(r[3]), Integer.parseInt(r[4]), false, r[5].equals("1"));
            t.world.add(p);
            t.name(key(r[0]), p);
            for (String a : r[6].split(";")) if (!a.isEmpty()) t.name(a, p);
            t.countries.putIfAbsent(key(countryName(r[1])), r[1]);
        });
        for (String[] s : new String[][] {{"eua", "US"}, {"usa", "US"}, {"inglaterra", "GB"}, {"escocia", "GB"}, {"holanda", "NL"}, {"brasil", "BR"}}) t.countries.put(s[0], s[1]);
        for (String[] s : new String[][] {{"rio", "rio de janeiro"}, {"sampa", "sao paulo"}, {"bh", "belo horizonte"}, {"floripa", "florianopolis"}, {"poa", "porto alegre"}, {"sp", "sao paulo"}, {"rj", "rio de janeiro"}, {"ny", "nova york"}})
            t.byName.putIfAbsent(s[0], t.byName.getOrDefault(s[1], Collections.<Place>emptyList()));
        cache = new java.lang.ref.SoftReference<>(t);
        return t;
    }

    /** What the owner calls a place: "Campinas", "a cidade de Santos", "Bom Jesus do Piauí", "Valencia na Venezuela". */
    public static Found find(String said) {
        String k = key(said).replaceFirst("^(?:(?:a|o|as|os|de|da|do|em|na|no) )*(?:(?:cidade|municipio|capital) (?:de|do|da) )?", "");
        if (k.isEmpty() || k.length() > 60) return new Found(null, Collections.<Place>emptyList());
        Tables t = tables();
        List<Place> all = t.byName.getOrDefault(k, Collections.<Place>emptyList());
        if (!all.isEmpty()) return choose(all);
        // The last words may say the state or the country.
        String[] w = k.split(" ");
        for (int cut = 1; cut < w.length; cut++) {
            String name = String.join(" ", Arrays.copyOfRange(w, 0, cut)), rest = String.join(" ", Arrays.copyOfRange(w, cut, w.length));
            List<Place> at = in(t, t.byName.getOrDefault(name, Collections.<Place>emptyList()), rest);
            if (!at.isEmpty()) return at.size() == 1 ? new Found(at.get(0), Collections.<Place>emptyList()) : choose(at);
        }
        return new Found(null, Collections.<Place>emptyList());
    }

    /** Those of a state or country said as "PI", "no Piauí", "do estado do Piauí", "na Venezuela". */
    private static List<Place> in(Tables t, List<Place> of, String region) {
        String r = region.replaceFirst("^(?:(?:de|da|do|dos|das|em|na|no|nos|nas|la|a|o|e) )*(?:estado (?:de|da|do) )?", "");
        String uf = FactTables.uf(r), iso = uf != null ? null : t.countries.get(r);
        List<Place> out = new ArrayList<>();
        for (Place p : of) if (uf != null ? p.uf.equals(uf) : iso != null && p.country.equals(iso)) out.add(p);
        return out;
    }

    /** True when these words are only a state or a country, the answer to "de qual estado?". */
    public static boolean region(String said) {
        String r = key(said).replaceFirst("^(?:(?:e|a|o|de|da|do|dos|em|na|no|nos) )*(?:estado (?:de|da|do) )?", "");
        return !r.isEmpty() && (FactTables.uf(r) != null || tables().countries.containsKey(r));
    }

    private static Found choose(List<Place> all) {
        List<Place> here = new ArrayList<>(), away = new ArrayList<>();
        for (Place p : all) (p.brazil() ? here : away).add(p);
        away.sort(Comparator.comparing((Place p) -> !p.known).thenComparing(p -> -p.people));
        Place out = away.isEmpty() ? null : away.get(0);
        // A namesake abroad only counts when it is one Brazilians talk about, or when there is none here.
        if (!here.isEmpty() && out != null && !out.known) out = null;
        Place main = null;
        for (Place p : here) if (p.capital) main = p;
        if (main == null && here.size() == 1 && out == null) main = here.get(0);
        if (main == null && out != null && out.people >= 1000 && !here.isEmpty()) return new Found(out.with(ufs(here)), Collections.<Place>emptyList());
        if (main != null) {
            List<Place> rest = new ArrayList<>(here);
            rest.remove(main);
            return new Found(rest.isEmpty() ? main : main.with(ufs(rest)), Collections.<Place>emptyList());
        }
        if (here.isEmpty()) {
            if (away.size() == 1 || out.known && !away.get(1).known || out.people >= 4 * away.get(1).people) return new Found(out, Collections.<Place>emptyList());
            return new Found(null, new ArrayList<>(away.subList(0, Math.min(4, away.size()))));
        }
        List<Place> c = new ArrayList<>(here);
        if (out != null) c.add(out);
        return new Found(null, c);
    }

    private static String ufs(List<Place> l) { List<String> u = new ArrayList<>(); for (Place p : l) u.add(p.uf); return join(u, " e "); }
    static String join(List<String> l, String last) { return l.size() < 2 ? String.join("", l) : String.join(", ", l.subList(0, l.size() - 1)) + last + l.get(l.size() - 1); }

    /** Great-circle distance in km, on the mean radius of the Earth. */
    public static double km(Place a, Place b) {
        double p1 = Math.toRadians(a.lat), p2 = Math.toRadians(b.lat), dp = p2 - p1, dl = Math.toRadians(b.lon - a.lon);
        double h = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * 6371.0088 * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    /** Initial direction from one place to another, in degrees from north, clockwise. */
    public static double bearing(Place from, Place to) {
        double p1 = Math.toRadians(from.lat), p2 = Math.toRadians(to.lat), dl = Math.toRadians(to.lon - from.lon);
        return (Math.toDegrees(Math.atan2(Math.sin(dl) * Math.cos(p2), Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl))) + 360) % 360;
    }

    /** The nearest others of the same table (municipalities in Brazil, large cities abroad), closest first. */
    public static List<Place> near(Place of, int n) {
        List<Place> l = new ArrayList<>(of.brazil() ? tables().brazil : tables().world);
        Map<Place, Double> d = new IdentityHashMap<>();
        for (Place p : l) d.put(p, km(of, p));
        l.removeIf(p -> d.get(p) < 0.05);
        l.sort(Comparator.comparing(d::get));
        return new ArrayList<>(l.subList(0, Math.min(n, l.size())));
    }
}
