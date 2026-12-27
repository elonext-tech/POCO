package tech.elonext.ai.reasoning;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The time in other places (module 12), from the time zone rules of the system, daylight saving included. Countries
 * with more than one zone answer with the zone of the city named, or say which one was used.
 */
public final class WorldClock {
    private WorldClock() {}

    private static final class Place {
        final String name, note; final ZoneId zone;
        Place(String name, String zone, String note) { this.name = name; this.zone = ZoneId.of(zone); this.note = note; }
    }

    /** Shown name | zone | names people use | note for a country with more than one zone. */
    private static final String[] TABLE = {
        "Brasília|America/Sao_Paulo|brasilia,sao paulo,rio de janeiro,rio,belo horizonte,curitiba,porto alegre,salvador,recife,fortaleza,goiania,florianopolis,brasil,vitoria,natal,maceio,aracaju,joao pessoa,sao luis,teresina,belem,palmas,macapa|",
        "Manaus|America/Manaus|manaus,amazonas,porto velho,rondonia,boa vista,roraima|", "Cuiabá|America/Cuiaba|cuiaba,mato grosso,campo grande,mato grosso do sul|",
        "Rio Branco|America/Rio_Branco|rio branco,acre|", "Fernando de Noronha|America/Noronha|fernando de noronha,noronha|",
        "Lisboa|Europe/Lisbon|lisboa,portugal,porto|", "Açores|Atlantic/Azores|acores|", "Londres|Europe/London|londres,inglaterra,reino unido,escocia|", "Irlanda|Europe/Dublin|irlanda,dublin|",
        "Paris|Europe/Paris|paris,franca|", "Madri|Europe/Madrid|madri,madrid,espanha,barcelona|", "Roma|Europe/Rome|roma,italia,milao|", "Berlim|Europe/Berlin|berlim,alemanha,munique,frankfurt|",
        "Amsterdã|Europe/Amsterdam|amsterda,holanda,paises baixos|", "Bruxelas|Europe/Brussels|bruxelas,belgica|", "Zurique|Europe/Zurich|zurique,suica,genebra|", "Viena|Europe/Vienna|viena,austria|",
        "Atenas|Europe/Athens|atenas,grecia|", "Estocolmo|Europe/Stockholm|estocolmo,suecia|", "Oslo|Europe/Oslo|oslo,noruega|", "Copenhague|Europe/Copenhagen|copenhague,dinamarca|", "Helsinque|Europe/Helsinki|helsinque,finlandia|",
        "Varsóvia|Europe/Warsaw|varsovia,polonia|", "Praga|Europe/Prague|praga,republica tcheca|", "Budapeste|Europe/Budapest|budapeste,hungria|", "Kiev|Europe/Kiev|kiev,ucrania|", "Istambul|Europe/Istanbul|istambul,turquia|",
        "Moscou|Europe/Moscow|moscou,russia|a Rússia tem 11 fusos", "Nova York|America/New_York|nova york,nova iorque,new york,miami,orlando,washington,boston,estados unidos,eua,florida|os Estados Unidos têm vários fusos",
        "Chicago|America/Chicago|chicago,texas,houston,dallas|", "Denver|America/Denver|denver|", "Los Angeles|America/Los_Angeles|los angeles,california,las vegas,san francisco,sao francisco,seattle|", "Havaí|Pacific/Honolulu|havai,honolulu|",
        "Toronto|America/Toronto|toronto,montreal,canada,ottawa|o Canadá tem vários fusos", "Vancouver|America/Vancouver|vancouver|", "Cidade do México|America/Mexico_City|cidade do mexico,mexico|o México tem mais de um fuso",
        "Porto Príncipe|America/Port-au-Prince|porto principe,haiti|", "Havana|America/Havana|havana,cuba|", "Santo Domingo|America/Santo_Domingo|santo domingo,republica dominicana|",
        "Buenos Aires|America/Argentina/Buenos_Aires|buenos aires,argentina|", "Montevidéu|America/Montevideo|montevideu,uruguai|", "Assunção|America/Asuncion|assuncao,paraguai|", "Santiago|America/Santiago|santiago,chile|", "La Paz|America/La_Paz|la paz,bolivia|",
        "Lima|America/Lima|lima,peru|", "Bogotá|America/Bogota|bogota,colombia|", "Quito|America/Guayaquil|quito,equador|", "Caracas|America/Caracas|caracas,venezuela|",
        "Tóquio|Asia/Tokyo|toquio,japao,osaka|", "Seul|Asia/Seoul|seul,coreia do sul,coreia|", "Pequim|Asia/Shanghai|pequim,china,xangai,hong kong|", "Taiwan|Asia/Taipei|taiwan,taipe|", "Singapura|Asia/Singapore|singapura|", "Bangkok|Asia/Bangkok|bangkok,tailandia|",
        "Manila|Asia/Manila|manila,filipinas|", "Jacarta|Asia/Jakarta|jacarta,indonesia|a Indonésia tem três fusos", "Nova Délhi|Asia/Kolkata|nova delhi,delhi,india,mumbai|", "Dubai|Asia/Dubai|dubai,emirados arabes,abu dhabi|",
        "Riad|Asia/Riyadh|riad,arabia saudita|", "Doha|Asia/Qatar|doha,catar|", "Jerusalém|Asia/Jerusalem|jerusalem,israel,tel aviv|", "Teerã|Asia/Tehran|teera,ira|",
        "Cairo|Africa/Cairo|cairo,egito|", "Joanesburgo|Africa/Johannesburg|joanesburgo,africa do sul,cidade do cabo|", "Luanda|Africa/Luanda|luanda,angola|", "Maputo|Africa/Maputo|maputo,mocambique|", "Cabo Verde|Atlantic/Cape_Verde|cabo verde,praia|", "Lagos|Africa/Lagos|lagos,nigeria|", "Marrocos|Africa/Casablanca|marrocos,casablanca|",
        "Sydney|Australia/Sydney|sydney,sidney,melbourne,australia|a Austrália tem vários fusos", "Perth|Australia/Perth|perth|", "Auckland|Pacific/Auckland|auckland,nova zelandia|",
    };
    private static final Map<String, Place> PLACES = new HashMap<>();
    private static final String NAMES;
    static {
        List<String> all = new ArrayList<>();
        for (String row : TABLE) {
            String[] c = row.split("\\|", -1);
            Place p = new Place(c[0], c[1], c[3]);
            for (String n : c[2].split(",")) { PLACES.put(n, p); all.add(Pattern.quote(n)); }
        }
        all.sort((a, b) -> b.length() - a.length());
        NAMES = "(" + String.join("|", all) + ")";
    }

    private static final String IN = "(?:em |no |na |nos |nas |de |do |da |dos |das |la em |la no |la na |para )?(?:o |a |os )?";
    private static final Pattern NOW = Pattern.compile("^(?:e )?(?:me (?:diz|fala) )?(?:(?:que|quantas) horas? (?:sao|e|eh|tem|ta|esta)(?: sendo)?(?: agora)?|qual (?:e )?(?:a|o) (?:hora|horario)(?: atual| agora)?|que hora e|horas|horario|hora)(?: (?:la|agora))? " + IN + NAMES + "(?: agora| neste momento| nesse momento)?$");
    private static final Pattern ZONE = Pattern.compile("^(?:qual (?:e )?(?:o )?|o )?fuso(?: horario)? " + IN + NAMES + "$");
    private static final Pattern GAP = Pattern.compile("\\b(?:diferenca (?:de |do )?(?:fuso(?: horario)?|horas?|horario)|quantas horas de diferenca)\\b.*?\\b(?:entre |de |do |da |tem )?" + IN + NAMES + " (?:e|para|pra|ate|com) " + IN + NAMES + "$");
    private static final String TIME = "(\\d{1,2})(?:(?:h|:| horas?)(?: e )?(\\d{2})?)?(?: horas?| da manha| da tarde| da noite)?";
    private static final Pattern CONVERT = Pattern.compile("^(?:se )?(?:quando )?(?:aqui |la )?(?:(?:for|forem|sao|e|eh) )?(?:as )?" + TIME + "(?: (?:aqui|" + IN + NAMES + "))?,? (?:(?:que|quantas) horas (?:sao|e|sera|serao|eh)|(?:sao |e |eh |da |vai ser |seria |fica )(?:que|quantas) horas|(?:que|quantas) horas) " + IN + "(?:(aqui)|" + NAMES + ")$");

    /** The answer, or null when the sentence (normalized) is not about the time somewhere else. */
    public static String answer(String norm, ZonedDateTime here) {
        String t = norm.replaceAll("[?!.]+$", "").trim();
        Matcher m = NOW.matcher(t);
        if (m.matches()) {
            Place p = PLACES.get(m.group(1));
            ZonedDateTime there = here.withZoneSameInstant(p.zone);
            return "Em " + p.name + " são " + hour(there) + day(here, there) + ", " + gap(here, p.zone) + "." + note(p, m.group(1));
        }
        if ((m = ZONE.matcher(t)).matches()) {
            Place p = PLACES.get(m.group(1));
            int s = p.zone.getRules().getOffset(here.toInstant()).getTotalSeconds();
            return p.name + " está em UTC" + (s < 0 ? "−" : "+") + Math.abs(s) / 3600 + (s % 3600 == 0 ? "" : ":" + Math.abs(s) % 3600 / 60) + ", " + gap(here, p.zone) + "." + note(p, m.group(1));
        }
        if ((m = GAP.matcher(t)).find()) {
            Place a = PLACES.get(m.group(1)), b = PLACES.get(m.group(2));
            int d = minutes(here, a.zone, b.zone);
            return d == 0 ? a.name + " e " + b.name + " estão na mesma hora agora." : b.name + " está " + span(d) + (d > 0 ? " à frente de " : " atrás de ") + a.name + " agora. Pode mudar no horário de verão.";
        }
        if ((m = CONVERT.matcher(t)).matches()) {
            int h = Integer.parseInt(m.group(1)), min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            if (t.matches(".*\\d (?:horas? )?da (?:tarde|noite)\\b.*") && h < 12) h += 12;
            if (h > 23 || min > 59) return null;
            Place from = m.group(3) == null ? null : PLACES.get(m.group(3)), to = m.group(5) == null ? null : PLACES.get(m.group(5));
            if (from == null && to == null) return null;
            ZonedDateTime a = here.withZoneSameInstant(from == null ? here.getZone() : from.zone).withHour(h).withMinute(min).withSecond(0).withNano(0);
            ZonedDateTime b = a.withZoneSameInstant(to == null ? here.getZone() : to.zone);
            return "Quando são " + hour(a) + (from == null ? " aqui" : " em " + from.name) + ", " + (to == null ? "aqui" : "em " + to.name) + " são " + hour(b) + day(a, b) + "." + (to == null ? "" : note(to, m.group(5)));
        }
        return null;
    }

    private static String note(Place p, String said) { return p.note.isEmpty() || said.equals(fold(p.name)) ? "" : " Usei a hora de " + p.name + ", porque " + p.note + "."; }
    private static String fold(String s) { return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT); }
    private static String hour(ZonedDateTime z) { return z.format(DateTimeFormatter.ofPattern("HH:mm")); }

    private static String day(ZonedDateTime a, ZonedDateTime b) {
        int c = b.toLocalDate().compareTo(a.toLocalDate());
        return c == 0 ? "" : c > 0 ? " do dia seguinte" : " do dia anterior";
    }

    private static int minutes(ZonedDateTime at, ZoneId a, ZoneId b) {
        return (b.getRules().getOffset(at.toInstant()).getTotalSeconds() - a.getRules().getOffset(at.toInstant()).getTotalSeconds()) / 60;
    }

    private static String gap(ZonedDateTime here, ZoneId z) {
        int d = minutes(here, here.getZone(), z);
        return d == 0 ? "a mesma hora daqui" : span(d) + (d > 0 ? " à frente daqui" : " atrás daqui");
    }

    private static String span(int minutes) {
        int m = Math.abs(minutes), h = m / 60;
        return (h == 0 ? "" : h == 1 ? "1 hora" : h + " horas") + (m % 60 == 0 ? "" : (h == 0 ? "" : " e ") + m % 60 + " minutos");
    }
}
