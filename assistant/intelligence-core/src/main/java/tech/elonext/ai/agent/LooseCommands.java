package tech.elonext.ai.agent;

import tech.elonext.ai.agent.DeviceCommands.Command;
import tech.elonext.ai.agent.DeviceCommands.Kind;
import tech.elonext.ai.language.Entities;
import tech.elonext.ai.util.Text;
import java.time.LocalTime;
import java.util.*;
import java.util.function.UnaryOperator;
import java.util.regex.*;

/**
 * Phone requests the way people say them, for what {@link DeviceCommands#parse} does not match exactly: slang, courtesy,
 * a reason before or after ("tô no escuro, acende o flash aí"). The sentence is cut into clauses; one clause must START
 * with a request verb and name a known target, and whatever is left over must be courtesy or a reason. A leftover that is
 * neither ("abre o insta do meu primo"), a question, a negation, a report, a condition, a later time or quoted text gives
 * null, so nothing runs on a guess. Only reversible actions live here: calling, writing and sharing keep the exact path.
 */
public final class LooseCommands {
    private LooseCommands() {}

    private static final EnumSet<Kind> ALLOWED = EnumSet.of(Kind.MEDIA_SEARCH, Kind.OPEN_APP, Kind.TORCH, Kind.VOLUME, Kind.ALARM, Kind.TIMER, Kind.CAMERA, Kind.NAVIGATE, Kind.MEDIA, Kind.SETTINGS);

    private static final String FILLER = "(?:ai|la|aqui|mano|mana|manin|maninho|cara|vei|velho|bro|brother|parca|parceiro|parca|chefe|amigo|amiga|amigao|irmao|mermao|bicho|doido|gente|galera|dj|fera|meu|rapidao|rapidinho|rapido|ligeiro|depressa|logo|agora|ja|so|um pouco|um pouquinho|um tiquinho|por favor|por gentileza|faz favor|fazendo favor|para mim|para nos|para (?:a )?gente|de novo|mesmo|entao|beleza|valeu|obrigado|obrigada|na moral|na humildade|risos|hein|ne|vai|please|por um instante|urgente|urgentemente|ta|esta bem|ok|okay|no celular|no meu celular|do celular|do meu celular|deste celular|do aparelho|no telefone|do telefone|desse celular|deste aparelho|pelo amor(?: de deus)?|por deus|fraquinh[oa]|de leve|com calma|(?:no|na) (?:meu |minha )?(?:intervalo|folga|almoco|descanso|cozinha|sala|quarto))";
    private static final Pattern FILLERS = Pattern.compile("(?:" + FILLER + "(?: |$))+");
    private static final String NAME = "(?:elonext|elo next|elonex|it|jarvis|javis|jarves|jarvi)";
    /** What comes before the order and changes nothing in it. */
    private static final Pattern LEAD = Pattern.compile("^(?:(?:ei|oi|ola|opa|e ai|hey|ou|o|fala|bom dia|boa tarde|boa noite)? ?" + NAME + "|ei|oi|ola|opa|e ai|hey|bom dia|boa tarde|boa noite|ah|bom|olha|tipo|e|entao|agora|beleza|ok|mano|cara|vei|velho|mana|parca|amigo|amiga|irmao|chefe|gente|por favor|por gentileza|faz favor(?: de)?|(?:me )?(?:faz|faca) (?:um|o|esse) favor(?: de)?(?: e)?|na moral"
        + "|(?:sera que )?(?:voce |tu )?(?:me )?(?:pode|poderia|podia|consegue|conseguiria)(?: me| por favor)?(?= [a-z]+[aei]r\\b)|(?:sera que )?(?:tem como|da para|daria para|teria como)(?: voce)?(?: me)?(?= [a-z]+[aei]r\\b)|(?:eu )?(?:quero|queria|preciso|gostaria) que (?:voce|tu)|(?:me )?manda(?= [a-z]+[aei]r\\b)|trata de) ");

    /** Anywhere in the sentence: a question, a report, a condition, a note, a later moment, words about words. */
    private static final Pattern VETO = Pattern.compile("\\b(?:lembr[a-z]*|anot[ae]|esquec[ae]|cancel[ae]|deixa para la|deixa quieto|mentira|brincadeira|brincando|zoeira|finge|fingir|imagin[ae]|imaginando|supon[a-z]*|suponha|hipotese|exemplo|caso|quando|enquanto|assim que|toda vez|sempre|todos?|todas?|cada|ontem|anteontem|antigamente|semana passada|mes passado|outro dia"
        + "|disse|dizer|dizendo|falou|(?<!quero )(?<!vou )(?<!preciso )falar|falei|falando|(?<!me )pediu|pedi|mandou|mandei|gritou|perguntou|respondeu|contou|escreve|escreva|escrever|escrito|traduz|traduza|traduzir|signific[a-z]*|frase|palavra|expressao|comando|comandos|ensina|ensinar|explica|explicar|rotina|procedimento|automacao|mais tarde|depois|daqui a pouco|antes de|antes que|mas|porem|so que|exceto|menos|em vez|ao inves|ou|sozinh[oa])\\b");
    private static final Pattern REASON = Pattern.compile("^((?:[a-z]+ )?(?:abre|abra|abrir|liga|ligue|acende|acenda|bota|poe|ponha|coloca|coloque|cria|crie|marca|marque|programa|ativa|aumenta|abaixa|diminui|baixa|apaga|desliga|toca|solta|pausa|para|pula|passa|inicia|me acorda|tira|mostra)\\b.*?) (?:(?:porque|pois) |que (?:eu )?(?=quero |vou |preciso |tenho |estou |acabou |a |o |as |os |minha |meu )|para eu |para mim (?=[a-z]+r ))(.+)$");
    private static final Pattern HARD_VETO = Pattern.compile("\\b(?:lembr[a-z]*|cancel[ae]|deixa para la|deixa quieto|mentira|brincadeira|brincando|zoeira|finge|fingir|imagin[ae]|exemplo|caso|assim que|toda vez|sempre|ontem|traduz|traduzir|signific[a-z]*|frase|palavra|expressao|rotina|procedimento|automacao|mais tarde|depois|daqui a pouco|mas|porem|so que|exceto|menos|em vez|ao inves|ou)\\b");
    private static final Pattern IF = Pattern.compile("(?:^| )se (?!nao )(?:eu|voce|ele|ela|der|for|tiver|chover|puder|precisar|quiser|a|o|alguem|estiver|ficar|um|uma|meu|minha|[a-z]+[aei]r\\b).*");
    private static final Pattern QUESTION = Pattern.compile("^(?:como|por que|porque|o que|que|qual|quais|quem|onde|aonde|quanto|quantos|quantas|quanta|cade|sera que|e verdade|existe|posso|devo|voce sabe|sabe|alguem|precisa)\\b.*");
    private static final Pattern LATER = Pattern.compile("\\b(?:amanha|segunda|terca|quarta|quinta|sexta|sabado|domingo|(?:as|la pelas) \\d.*|daqui a .*|em \\d+ (?:minutos|horas|dias).*|semana que vem|mes que vem|ano que vem)\\b");
    /** "não" that explains the request instead of cancelling it. */
    private static final Pattern NO_REASON = Pattern.compile("\\b(?:nao|nem) (?:estou|esta|tenho|tem|consigo|enxergo|enxergando|vejo|escuto|ouco|da para|aguento|posso|sei|perder|perco|atrasar|esquecer|dormir|passar|queimar|vou|falha|falhar|deixar|demora)\\b");

    /**
     * The command in {@code original}, or null. {@code normalize} is the assistant's own normalizer (it knows the owner's
     * nicknames), {@code apps} the installed apps and {@code now} the clock, for alarms said with "amanhã".
     */
    public static Command parse(String original, UnaryOperator<String> normalize, Map<String, String> apps, LocalTime now) {
        if (original == null || original.length() > 220 || original.matches("(?s).*[\"“”«»`{}<>].*|(?s).*(?:^|\\s)'[^']+'.*")) return null;
        String whole = normalize.apply(original);
        if (IF.matcher(whole).matches()) return null;
        // "abre a câmera que quero fotografar o quadro antes de apagar": inside the reason only what cancels, conditions or postpones the order counts.
        Matcher why = REASON.matcher(whole);
        boolean explained = why.matches() && !VETO.matcher(why.group(1)).find() && !HARD_VETO.matcher(why.group(2)).find();
        if (!explained && VETO.matcher(whole).find()) return null;
        List<String> raw = new ArrayList<>(), clauses = new ArrayList<>();
        for (String c : original.split("(?:[,.](?!\\d)|[;!?\\n…]|(?<!\\d):|:(?!\\d))+\\s*")) {
            String n = strip(normalize.apply(c));
            if (n.isEmpty()) continue;
            raw.add(Text.fold(c)); clauses.add(n);
        }
        Command found = null;
        boolean deictic = false, clockWord = false;
        List<String> reasons = new ArrayList<>();
        for (int i = 0; i < clauses.size(); i++) {
            String c = clauses.get(i);
            Command k = clause(c, raw.get(i), apps, now);
            if (k == null && c.matches("(?:abre|abra|abrir|entra|bota|poe|coloca|liga|chama|roda)(?: " + FILLER + "| ele| ela| isso)*")) { deictic = true; continue; }
            if (k == null && c.matches("(?:bota|bote|poe|ponha|coloca|coloque|marca|cria|liga)(?: ai)?(?: o| um)? (?:alarme|despertador|timer)(?: " + FILLER + ")*")) { clockWord = true; continue; }
            if (k == null) { reasons.add(c); continue; }
            if (found == null) { found = k; continue; }
            // "como chego no hospital? abre o mapa": the route is the request; the same kind twice, the last one is more exact.
            if (found.kind == Kind.NAVIGATE && k.kind == Kind.OPEN_APP && Text.fold(k.arg("app")).matches("mapas?|maps|google maps|gps|waze")) continue;
            if (k.kind != found.kind || k.kind == Kind.OPEN_APP && !k.arg("app").equals(found.arg("app"))) return null;
            found = k;
        }
        for (String r : reasons) if (!isReason(r)) return null;
        if (clockWord && (found == null || found.kind != Kind.ALARM && found.kind != Kind.TIMER)) return null;   // "bota o alarme" with no time said
        if (found == null && deictic && reasons.size() == 1) found = named(reasons.get(0), apps);
        return found;
    }

    private static String strip(String clause) {
        String c = clause.replaceAll("\\s+", " ").trim();
        for (int i = 0; i < 8; i++) {
            Matcher m = LEAD.matcher(c + " ");
            if (!m.find() || m.end() > c.length()) break;
            c = c.substring(m.end()).trim();
        }
        return c;
    }

    /** Another order in the sentence: doing half of what was asked, silently, is worse than leaving it to the next step. */
    private static final Pattern ORDER = Pattern.compile("^(?:mand[ae]|envi[ae]|faz|faca|pag[ae]|pague|lig[ae]|ligue|respond[ae]|procur[ae]|pesquis[ae]|busc[ae]|busque|compartilh[ae]|apag[ae]|apague|fech[ae]|feche|toc[ae]|toque|bot[ae]|colo(?:ca|que)|poe|ponha|marc[ae]|marque|cri[ae]|abr[ae]|tir[ae]|baix[ae]|compr[ae]|post[ae]|transfer[ae]|transfira|deslig[ae]|desligue|aument[ae]|diminu[ai]|coment[ae]|curt[ae]|grav[ae]|instal[ae]|salv[ae]|mostr[ae]|entr[ae]|pul[ae]|paus[ae])\\b");

    /** "próxima, essa eu não gosto": what the owner thinks of what is playing is a reason, not a condition. */
    private static final Pattern OPINION = Pattern.compile("(?:porque |que )?(?:(?:dess[ae]|dest[ae]|ess[ae]|est[ae])(?: (?:musica|faixa|cancao|ai))? )?(?:eu )?(?:nao (?:gosto|gostei|curto|curti|quero|suporto|aguento)|odeio|detesto|enjoei|cansei)(?: (?:muito|mais|nao|del[ae]|dess[ae]|dest[ae]|nada))*");

    /** A clause that only explains: a statement about now, never a question, an order or a refusal. */
    private static boolean isReason(String c) {
        if (FILLERS.matcher(c).matches() || OPINION.matcher(c).matches()) return true;
        if (QUESTION.matcher(c).matches() || LATER.matcher(c).find() || ORDER.matcher(c).find()) return false;
        return !c.matches(".*\\b(?:nao|nunca|jamais|nem)\\b.*") || NO_REASON.matcher(c).find();
    }

    /** What may stay after the target: courtesy, then a reason opened by a connective. */
    private static boolean leftover(String rest) {
        String r = rest.trim();
        if (r.matches("d[oa] (?:loja|empresa|escola|igreja|trabalho|time)(?: para (?:eu |mim )?[a-z]+r\\b.*)?") || r.matches("(?:[a-z]+ )?ja (?:achei|voltou|deu|acabou|terminei|passou|cansei|chegou|vi|esta)\\b.*") && !LATER.matcher(r).find()) return true;
        Matcher f = FILLERS.matcher(r);
        if (f.lookingAt()) r = r.substring(f.end()).trim();
        if (r.isEmpty()) return true;
        if (OPINION.matcher(r).matches()) return true;
        if (LATER.matcher(r).find() || r.matches(".*\\b(?:nao|nunca|nem)\\b.*") && !NO_REASON.matcher(r).find()) return false;
        if (r.matches("para (?:(?:eu|mim|nos|a gente|ele|ela) )?(?:nao )?[a-z]+[aei]r\\b.*")) return !r.matches(".*\\b(?:instalar|desinstalar|atualizar|baixar|carregar|fechar|parar|apagar|excluir|bloquear|desligar|vender|comprar)\\b.*");
        return r.matches("(?:que|porque|por que|pois|senao|estou|esta|ja|vou|quero|preciso|tenho|acabou|ficou|deu|fiquei) .+") && !r.matches("(?:que|esta) (?:e|foi|era|ele|ela|voce|fica|ficou|dentro|na|no)\\b.*");
    }

    private static Command clause(String c, String raw, Map<String, String> apps, LocalTime now) {
        Command k = verbFirst(c, raw, apps, now);
        if (k != null) return k;
        // No comma: "quero ver os stories abre o instagram", "acabou a luz acende a lanterna".
        Matcher m = Pattern.compile("^((?:quero|preciso|estou|esta|acabou|vou|ficou|caiu|faltou|nao estou|nao enxergo) (?:[a-z]+ ){1,7}?)((?:abre|abra|liga|ligue|acende|acenda|aumenta|aumente|abaixa|abaixe|apaga|desliga) .+)$").matcher(c);
        if (!m.matches() || m.group(1).matches(".*\\b(?:como|que|ele|ela|eles|quem|qual|se|saber|onde|eu|voce|minha mae|meu pai)\\b.*") || !isReason(m.group(1).trim())) return null;
        String order = m.group(2);
        k = verbFirst(order, order, apps, now);
        return k != null ? k : order.matches("abr[ae](?: " + FILLER + ")+") ? named(m.group(1).trim(), apps) : null;
    }

    private static Command verbFirst(String c, String raw, Map<String, String> apps, LocalTime now) {
        if (c.matches("(?:nao|nunca|nem|jamais)\\b.*") && !c.matches("nao (?:estou|consigo|da para|esta dando para) (?:conseguindo )?(?:ouvi|escuta|ouve).*")) return null;
        String t = Entities.digits(c);
        Command k;
        if ((k = torch(t)) != null || (k = clock(t, now)) != null || (k = camera(t)) != null || (k = volume(t)) != null || (k = media(t, raw)) != null || (k = route(c)) != null || (k = app(c, apps)) != null) return k;
        // The exact form with only courtesy around it.
        String core = c;
        for (Matcher f; (f = Pattern.compile("^(.+?) " + FILLER + "$").matcher(core)).matches(); ) core = f.group(1);
        k = DeviceCommands.parse(core);
        // "liga o bluetooth pra eu conectar o fone", "aumenta o brilho que no sol não enxergo nada": the exact form, then the reason.
        if (k == null) for (Matcher f = Pattern.compile(" (?:para|que|porque|pois|senao) ").matcher(core); f.find(); ) {
            String rest = core.substring(f.start() + 1);
            Command order = DeviceCommands.parse(core.substring(0, f.start()));
            if (order != null && order.kind == Kind.SETTINGS && (leftover(rest) || rest.matches("que (?:no|na|com|de) .{2,30} (?:nao|num|numero|mal|nem) .+"))) { k = order; break; }
        }
        if (k == null || !ALLOWED.contains(k.kind) || k.sensitive) return null;
        return k.kind == Kind.OPEN_APP && !DeviceCommands.matchApp(k.arg("app"), apps).found() ? null : k;
    }

    // ---------------------------------------------------------------------------------------- targets

    private static final Pattern TORCH = Pattern.compile("^(?:(lig[ae]|ligue|ligar|acend[ae]|acender|ativ[ae]|ativar|bot[ae]|colo(?:ca|que)|poe|met[ae]|us[ae]|quero|preciso d[ae])|(deslig[ae]|desligue|desligar|apag[ae]|apague|apagar|desativ[ae]|desativar|tir[ae]))(?: a| o| essa| esse| esta| este| minha| meu| uma| aquela| aquele)? (lanterna|lanterninha|flash|luz(?:inha)? (?:da lanterna|do flash|do celular|do telefone|da camera|do aparelho)|luz|luzinha)\\b(.*)$");

    private static Command torch(String t) {
        Matcher m = TORCH.matcher(t);
        if (!m.matches() || !leftover(m.group(4))) return null;
        boolean on = m.group(1) != null;
        // A bare "luz" may be the lamp of the room: ask, never guess.
        if (m.group(3).matches("luz|luzinha")) return t.matches("(?:quero|preciso|bot|colo|poe|met|us|tir).*") ? null
            : DeviceCommands.of(Kind.EXPLAIN, "text", "A luz da casa só depois que você ligar a casa em Casa inteligente. É a lanterna do celular? Se for, diga \"a lanterna\".", "ask", on ? "liga a " : "desliga a ");
        return DeviceCommands.of(Kind.TORCH, "state", on ? "on" : "off");
    }

    private static final String HOUR = "(?:(\\d{1,2}) (?:para as|pras|para a) (\\d{1,2})|(?:(?:para|as|a|pras|umas|la|pelas) )*(?:(\\d{1,2}) ?(?::|h|horas?(?: e)?|e) ?(\\d{2}|\\d|meia)(?: minutos)?|(\\d{1,2}) ?(?:h|horas?)?|(meio dia|meia noite)(?: e (meia))?))(?: em ponto)?(?: (?:da|de) (manha|tarde|noite|madrugada))?";
    private static final Pattern WAKE = Pattern.compile("^(?:(?:(?:me )?(?:cri[ae]|criar|colo(?:ca|que)|colocar|bot[ae]|botar|poe|ponha|marc[ae]|marque|met[ae]|program[ae]|ativ[ae]|lig[ae]|ligue|faz|faca|ajust[ae]|agend[ae]|quero|preciso de|deixa|deixe)(?: ai)?(?: o| um| meu)? )?(?:alarme|despertador)|(?:bot[ae]|poe|colo(?:ca|que)) para (?:despertar|tocar o (?:alarme|despertador))|me (?:acord[ae]|despert[ae]|chama para acordar)|(?:quero|preciso|tenho que) (?:acordar|levantar))\\b(.*)$");
    private static final Pattern DURATION = Pattern.compile("(?<!\\S)(?:(meia) hora|(\\d{1,2}) ?h ?(\\d{2})|(\\d{1,4}) ?(segundos?|seg|minutos?|min|horas?|hrs?|h)(?: e (meia|meio|\\d{1,2})(?: ?(minutos?|min|segundos?|seg))?)?)(?!\\S)");
    private static final Pattern COUNT = Pattern.compile("^(?:(?:(?:cont[ae]|contar|cronometr[ae]|cronometrar|marc[ae]|marque|marcar)|(?:bot[ae]|botar|colo(?:ca|que)|colocar|poe|ponha|inici[ae]|iniciar|lig[ae]|ligue|cri[ae]|criar|faz|faca|met[ae]|program[ae]|ativ[ae]|quero|preciso de|solta|dispara))(?: ai)?(?: o| a| um| uma| meu)?\\b)?(.*)$");
    private static final String TIMER = "(?:timer|taimer|pomodoro|temporizador|cronometro|contagem|contador)(?: regressiv[oa])?";

    private static Command clock(String t, LocalTime now) {
        Matcher w = WAKE.matcher(t);
        if (w.matches()) {
            String rest = w.group(1).trim();
            Matcher in = Pattern.compile("^(?:daqui a|em|daqui) (.+)$").matcher(rest);
            if (in.matches()) return timer(in.group(1), "");
            return alarm(rest, now);
        }
        t = t.replaceFirst("^(?:bot[ae]|colo(?:ca|que)|poe|ponha)(?: ai)? para (?=contar |cronometrar )", "");
        Matcher m = COUNT.matcher(t);
        if (!m.matches()) return null;
        String rest = m.group(1).trim();
        boolean named = Pattern.compile("^(?:.* )?" + TIMER + "\\b.*").matcher(rest).matches();
        if (!named && !t.matches("(?:cont[ae]|contar|cronometr[ae]|cronometrar|marc[ae]|marque) .*")) return null;
        return timer(rest, TIMER);
    }

    private static Command timer(String rest, String cue) {
        Matcher d = DURATION.matcher(rest);
        if (!d.find()) return null;
        double s;
        if (d.group(1) != null) s = 1800;
        else if (d.group(2) != null) s = Integer.parseInt(d.group(2)) * 3600 + Integer.parseInt(d.group(3)) * 60;
        else {
            double unit = d.group(5).startsWith("s") ? 1 : d.group(5).startsWith("m") ? 60 : 3600;
            s = Integer.parseInt(d.group(4)) * unit;
            if (d.group(6) != null) {
                if (d.group(6).startsWith("mei")) s += unit / 2;
                else s += Integer.parseInt(d.group(6)) * (d.group(7) == null ? unit / 60 : d.group(7).startsWith("s") ? 1 : 60);
            }
        }
        String before = rest.substring(0, d.start()).trim(), after = rest.substring(d.end()).trim();
        if (!before.matches("(?:(?:" + (cue.isEmpty() ? "de" : cue) + ")?(?: ?(?:de|para|com|por|ai|uns|em))*)")) return null;
        if (!cue.isEmpty()) after = after.replaceFirst("^(?:(?:no|na|de|para o|em)(?: meu)? )?(?:" + cue + "|relogio)\\b", "").trim();
        after = after.replaceFirst("^regressiv[oa]s?\\b", "").trim();
        if (s < 1 || s > 86400 || s != Math.floor(s) || !purpose(after)) return null;
        return DeviceCommands.of(Kind.TIMER, "seconds", String.valueOf((long) s));
    }

    /** What the alarm or the timer is for: "para o remédio", "que o bolo tá no forno". No other number may be left over. */
    private static boolean purpose(String s) {
        Matcher f = FILLERS.matcher(s);
        if (f.lookingAt()) s = s.substring(f.end()).trim();
        return s.isEmpty() || !s.matches(".*\\d.*") && !LATER.matcher(s).find() && (leftover(s) || s.matches("(?:para|do|da) (?:o |a |os |as |meu |minha )?[a-z]+(?: [a-z]+){0,5}") && !s.matches("d[oa] (?:casa|carro|moto|loja|portao|predio|empresa|escola|vizinh.|sua .*|tua .*|vida).*"));
    }

    private static Command alarm(String rest, LocalTime now) {
        Matcher h = Pattern.compile("(?<!\\S)" + HOUR + "(?!\\S)").matcher(rest);
        while (h.find()) {
            int hour, min = 0;
            if (h.group(1) != null) { hour = Integer.parseInt(h.group(2)); min = 60 - Integer.parseInt(h.group(1)); hour = (hour + 23) % 24; if (min < 1 || min > 59) return null; }
            else if (h.group(3) != null) { hour = Integer.parseInt(h.group(3)); min = h.group(4).equals("meia") ? 30 : Integer.parseInt(h.group(4)); }
            else if (h.group(6) != null) { hour = h.group(6).startsWith("meio") ? 12 : 0; min = h.group(7) == null ? 0 : 30; }
            else hour = Integer.parseInt(h.group(5));
            String part = h.group(8), left = (rest.substring(0, h.start()) + " " + rest.substring(h.end())).replaceAll("\\s+", " ").trim();
            boolean tomorrow = left.matches(".*\\bamanha\\b.*"), today = left.matches(".*\\bhoje\\b.*");
            if (part == null && left.matches(".*\\bamanha (?:de|a) (?:tarde|noite)\\b.*|.*\\bhoje (?:de|a) (?:tarde|noite)\\b.*")) part = "tarde";
            left = left.replaceAll("\\b(?:para |de )?(?:amanha|hoje)(?: cedo| cedinho|(?: (?:de|a|pela) (?:manha|tarde|noite)))?\\b", " ").replaceAll("\\s+", " ").trim().replaceAll("^(?:para|as|a|de|cedo)$", "");
            if (("tarde".equals(part) || "noite".equals(part)) && hour < 12) hour += 12;
            else if ("noite".equals(part) && hour == 12 || "madrugada".equals(part) && hour == 12) hour = 0;
            if (hour > 23 || min > 59 || !purpose(left)) return null;
            LocalTime at = LocalTime.of(hour, min);
            // Android's clock app only takes the next time the hour comes round, so the day has to agree with it.
            if (now != null && (tomorrow && at.isAfter(now) || today && !at.isAfter(now)))
                return DeviceCommands.of(Kind.EXPLAIN, "text", tomorrow
                    ? String.format(Locale.ROOT, "O relógio do Android só marca a próxima vez que der %02d:%02d, que ainda é hoje. Para amanhã eu posso deixar um lembrete: diga \"me lembra amanhã às %02d:%02d\" e do quê.", hour, min, hour, min)
                    : String.format(Locale.ROOT, "Hoje já passou das %02d:%02d. Para que horas você quer o alarme?", hour, min));
            return DeviceCommands.of(Kind.ALARM, "hour", String.valueOf(hour), "minute", String.format(Locale.ROOT, "%02d", min));
        }
        return null;
    }

    private static final Pattern PHOTO = Pattern.compile("^(?:(?:(?:quero|preciso|vou|vamos|deixa eu|bora) )?(?:tir[ae]|tirar|bat[ae]|bater|registrar?|fazer)(?: ai)?(?: uma?| umas| uns| essa| esta| outra)? (?:fotos?|fotinhas?|fotinhos?|selfies?|retratos?)(?: (?:minha|nossa|da gente|disso|daqui|del[ea]s?|d?ess[ea] [a-z]+))?|(?:abr[ae]|abrir|bot[ae]|chama|puxa|colo(?:ca|que)|poe|quero|vamos de|quero usar|quero abrir)(?: a| minha| uma)? (?:camera|cam))\\b(.*)$");
    private static Command camera(String t) {
        Matcher m = PHOTO.matcher(t);
        return m.matches() && leftover(m.group(1)) ? DeviceCommands.of(Kind.CAMERA) : null;
    }

    private static final String SOUND = "(?:volume|som|audio|barulho)", PLAYING = "(?:musica|video|filme|podcast|playlist|toque|midia)";
    private static final Pattern VOL_SET = Pattern.compile("^(?:(?:bot[ae]|colo(?:ca|que)|poe|ponha|deix[ae]|met[ae]|aument[ae]|sob[ae]|abaix[ae]|baix[ae]|diminu[ai]|quero|ajust[ae]|mud[ae]|zer[ae])(?: ai)? )?(?:(?:o |esse |este )?" + SOUND + "(?: todo| tudo)?|isso|tudo)(?: (?:em|no|na|ao|para|para o|a|ate|ate o|la|de))*(?: uns| cerca de| volume)? (?:(\\d{1,3})(?: ?%| por ?cento| por 100)?|(maximo|talo|ultimo|toda|toda altura|topo)|(minimo|zero|0)|(metade|meio))(?![a-z0-9])(.*)$");
    private static final Pattern VOL_MOVE = Pattern.compile("^(?:(aument[ae]|aumentar|sob[ae]|subir|levant[ae])|(abaix[ae]|abaixar|diminu[ai]|diminuir|reduz|reduza|reduzir|baix[ae]|baixar))(?: mais)?(?: um pouco| um pouquinho| um tiquinho| bastante| ai| so)*(?: o| a| esse| essa| isso| este)?(?: (" + SOUND + "|" + PLAYING + "|isso))?\\b(.*)$");
    private static final Pattern VOL_MUTE = Pattern.compile("^(?:(?:zer[ae]|cort[ae]|tir[ae]|deslig[ae]|desligue)(?: o| esse| este)? " + SOUND + "|(?:mut[ae]|mutar|silenci[ae]|silenciar|emudec[ae])(?: o| esse| este)? (?:" + SOUND + "|celular|telefone|aparelho)|(?:deix[ae]|deixar|bot[ae]|colo(?:ca|que)|colocar|poe|ponha)(?: (?:o |esse |este |meu |o meu )?(?:celular|telefone|aparelho|som|volume|audio))?(?: (?:no|em|na))?(?: modo)? (?:mudo|mudinho|silencioso|silencio|quietinho|sem som))\\b(.*)$");
    private static final Pattern VOL_SAID = Pattern.compile("^(?:(?:nao (?:estou|consigo|da para|esta dando para) (?:conseguindo )?(?:ouvi(?:ndo|r)|escuta(?:ndo|r)|ouvir direito)(?: (?:nada|direito|bem|quase nada|voce|o video|o audio|o som|a musica|esse video|esse audio|nadinha))*)|(?:(?:o |esse )?" + SOUND + " esta |esta com (?:o )?" + SOUND + " |" + SOUND + " (?=muito |tao ))(?:muito |tao |meio |super |bem |bastante |demais )*(?:(baix[oa]|baixinho)|(alt[oa]|altao))(?: demais| para caramba| mesmo)?|(?:quero |deix[ae] |bot[ae] |poe |colo(?:ca|que) )?(?:o )?(?:" + SOUND + " |isso )?mais (?:(alto|altinho)|(baixo|baixinho)))\\b(.*)$");

    private static Command volume(String t) {
        Matcher m = Pattern.compile("^(?:bot[ae]|colo(?:ca|que)|poe|deix[ae]|met[ae]) (?:no|em) (?:ultimo volume|volume maximo|maximo volume)\\b(.*)$").matcher(t);
        if (m.matches() && leftover(m.group(1))) return DeviceCommands.of(Kind.VOLUME, "direction", "set", "percent", "100");
        m = VOL_SET.matcher(t);
        if (m.matches() && t.matches(".*\\b(?:volume|som|audio|talo)\\b.*") && leftover(m.group(5))) {
            int v = m.group(2) != null ? 100 : m.group(3) != null ? 0 : m.group(4) != null ? 50 : Integer.parseInt(m.group(1));
            return v > 100 ? DeviceCommands.of(Kind.EXPLAIN, "text", "O volume vai de 0 a 100 por cento. Quanto você quer?") : DeviceCommands.volumeBy(t, v);
        }
        if ((m = VOL_MUTE.matcher(t)).matches() && leftover(m.group(1)))
            return t.matches("zer[ae].*") ? DeviceCommands.of(Kind.VOLUME, "direction", "set", "percent", "0") : DeviceCommands.of(Kind.VOLUME, "direction", "mute");
        if ((m = VOL_MOVE.matcher(t)).matches() && leftover(m.group(4))) {
            String what = m.group(3);
            // "baixa a música" may be a download; "aumenta" alone names nothing.
            if (t.matches("baix[ae]r?\\b.*") && what != null && what.matches(PLAYING)) return null;
            if (what == null && !t.matches("(?:aument|abaix|diminu)\\S* .+")) return null;
            return DeviceCommands.of(Kind.VOLUME, "direction", m.group(1) != null ? "up" : "down");
        }
        if ((m = VOL_SAID.matcher(t)).matches() && leftover(m.group(5)))
            return DeviceCommands.of(Kind.VOLUME, "direction", m.group(2) != null || m.group(4) != null ? "down" : "up");
        return null;
    }

    private static final String SONG = "(?:musiquinhas?(?: de ninar)?|musicas?|cancao|cancoes|som|sonzinho|sonzera|playlist|faixa|video|podcast|midia|audio|batida)";
    private static final String DET = "(?: o| a| um| uma| umas| uns| essa| esse| esta| aquela| aquele| minha| meu| na| no| naquela| nessa| nesse| na minha| em uma| de uma| em)?";
    private static final Pattern PLAY = Pattern.compile("^(?:(?:toc[ae]|tocar|toque|solt[ae]|soltar|bot[ae](?: para tocar)?|colo(?:ca|que)(?: para tocar)?|poe(?: para tocar)?|manda|quero ouvir|quero escutar|vamos ouvir|(?:da|de|dar)(?: um| o)? play|play|continu[ae]|retom[ae]|despaus[ae])(?: ai)?" + DET + " " + SONG + "|(?:da|de|dar)(?: um| o)? play)\\b(.*)$");
    private static final Pattern STOP = Pattern.compile("^(?:(?:paus[ae]|pausar|para|pare|parar|interromp[ae]|segur[ae]|deslig[ae]|desligue|(?:da|de|dar)(?: uma?| o)? paus[ea])(?: ai)?" + DET + " " + SONG + "|(?:da|de|dar)(?: uma?| o)? paus[ea]|(?:para|pare) de tocar(?: isso| musica)?)\\b(.*)$");
    private static final Pattern SKIP = Pattern.compile("^(?:(?:(?:pass[ae]|pul[ae]|avanc[ae]|troc[ae]|troque|mud[ae]|vai|toc[ae]|bot[ae]|poe|colo(?:ca|que))(?: ai)?(?: para)?(?: a| de| essa| esta| para a)? (?:proxima (?:musica|faixa|cancao)|proxima|outra musica|musica|faixa))|(?:proxima|outra) (?:musica|faixa|cancao))\\b(.*)$");
    private static final Pattern BACK = Pattern.compile("^(?:volt[ae]|voltar|toc[ae]|bot[ae]|poe)(?: ai)?(?: para)?(?: a| uma)? (?:musica anterior|faixa anterior|anterior|musica de antes|musica passada)\\b(.*)$");

    /** "bota um pagode": the player is asked for the style by its name, as "toca pagode no Spotify" already was. */
    private static final Pattern GENRE = Pattern.compile("^(?:toc[ae]|tocar|toque|solt[ae]|bot[ae]|colo(?:ca|que)|poe|ponha|manda|quero ouvir|quero escutar|vamos ouvir)(?: ai)?" + DET + "(?: musica)? ?((?:sertanejo|pagode|pagodinho|samba|funk|rock|forro|piseiro|rap|trap|mpb|gospel|louvor|axe|reggae|eletronica|pop|jazz|blues|bolero|modao|arrocha|brega|sofrencia|bossa nova|lo fi|musica classica|musica de ninar)(?: (?:antig[oa]|raiz|universitario|das antigas|anos \\d{2}))?)\\b(.*)$");

    /** "bota uma música do Djavan", "toca Marília Mendonça". */
    private static final Pattern ARTIST = Pattern.compile("^(?:toc[ae]|tocar|toque|bot[ae]|colo(?:ca|que)|poe|ponha|quero ouvir|quero escutar|vamos ouvir)(?: ai)?(?: a| as| uma| umas| alguma)? musicas? d[aoe]s? (.{3,60})$"
        + "|^(?:toc[ae]|tocar|toque|quero ouvir|quero escutar)(?: ai)? (?!(?:a|o|as|os|um|uma|no|na|em|nesse|nessa|isso|esse|essa|para|de|do|da|meu|minha|mais|outra|ai|aqui|la|ele|ela|nele|nela|alguma|algo) ?\\b)([a-z0-9]+(?: [a-z0-9]+){0,4})$");

    /** A name, not everyday words ("toca fogo", "quero ouvir silêncio"): some word of it is not in the Portuguese the app knows. */
    private static boolean properName(String who) {
        for (String w : who.split(" ")) if (w.length() >= 4 && !tech.elonext.ai.learning.RealWords.contains(w)) return true;
        return false;
    }

    private static Command media(String t, String raw) {
        Matcher m;
        if ((m = BACK.matcher(t)).matches() && leftover(m.group(1))) return DeviceCommands.of(Kind.MEDIA, "action", "previous");
        // "toca a música", "bota uma música" play; only "próxima", or a verb of changing, skips.
        if ((m = SKIP.matcher(t)).matches() && (leftover(m.group(1)) || m.group(1).matches(" que e [a-z]+")) && (t.contains("proxima") || !t.matches("(?:toc|bot|poe|colo|vai).*"))) return DeviceCommands.of(Kind.MEDIA, "action", "next");
        // "pra música" is normalized to "para a musica" too: the verb has to be there as typed.
        if ((m = STOP.matcher(t)).matches() && leftover(m.group(1)) && !raw.matches("(?:.* )?(?:pra|pro)\\b.*")) return DeviceCommands.of(Kind.MEDIA, "action", "pause");
        if ((m = GENRE.matcher(t)).matches() && leftover(m.group(2))) return DeviceCommands.of(Kind.MEDIA_SEARCH, "app", "youtube_music", "query", m.group(1), "play", "true");
        if ((m = PLAY.matcher(t)).matches() && leftover(m.group(1))) return DeviceCommands.of(Kind.MEDIA, "action", "play");
        if ((m = ARTIST.matcher(t)).matches()) {
            String who = (m.group(1) != null ? m.group(1) : m.group(2)).replaceFirst("(?: (?:ai|agora|por favor|para mim))+$", "");
            if (properName(who)) return DeviceCommands.of(Kind.MEDIA_SEARCH, "app", "youtube_music", "query", who, "play", "true");
        }
        return null;
    }

    private static final Pattern ROUTE = Pattern.compile("^(?:me (?:lev[ae]|gui[ae]|mostra como chegar|ajuda a chegar) (?:ate|para|em|no|na|ao)|(?:(?:trac[ae]|tracar|vamos ver|ver|quero ver|faz|faca|abr[ae]|abrir|cri[ae]|mostr[ae]|calcul[ae]|bot[ae]|colo(?:ca|que)|poe|lig[ae]|quero|preciso d[aeo]|v[ae]|me (?:da|mostra|passa|diz))(?: ai)?(?: a| o| uma?| no)?(?: melhor)? )?(?:rota|caminho|trajeto|percurso|gps|mapa|waze|navegacao|direcoes)(?: de como chegar| mais (?:rapid[ao]|curt[ao]))?(?: ai)? (?:ate|para|ao)|(?:como (?:eu )?(?:chego|faco para chegar|faco para ir)|(?:preciso|quero) (?:chegar|ir)) (?:em|no|na|ate|ao|para))(?: o| a| os| as)? (.{2,80})$");
    private static final Pattern NOT_THERE = Pattern.compile("^(?:felicidade|sucesso|riqueza|ceu|inferno|salvacao|vitoria|loucura|lua|sair|ver|fazer|ficar|ser|ter|entender|aprender|resolver|vencer|ganhar|pc|computador|whatsapp|instagram|free fire|outro .*|colo|braco.*|frente|tras|cima|baixo|nivel .*)\\b.*");

    private static Command route(String c) {
        Matcher m = ROUTE.matcher(c);
        if (!m.matches()) return null;
        String place = m.group(1).replaceFirst(" (?:que|porque|pois|estou|senao) .*$", "").trim();
        for (Matcher f; (f = Pattern.compile("^(.+?) " + FILLER + "$").matcher(place)).matches(); ) place = f.group(1);
        if (place.split(" ").length > 9 || LATER.matcher(place).find() || place.matches(".*\\b(?:nao|sem)\\b.*") || NOT_THERE.matcher(place).matches()) return null;
        Command k = DeviceCommands.parse("rota para " + place);
        return k != null && k.kind == Kind.NAVIGATE ? k : null;
    }

    private static final String THE = "(?:(?:o|a|os|as|um|uma|meu|minha|esse|essa|aquele|no|na|nos|em|de|do|ao|para o|para a|para)(?: meu| minha)? )?(?:(?:app|aplicativo|jogo|joguinho|programa) )?(?:(?:do|da|de|chamado) )?";
    private static final Pattern OPEN = Pattern.compile("^(?:(abr[ae]|abrir|inici[ae]|iniciar|execut[ae]|rod[ae]|rodar|entr[ae]|entrar|acess[ae]|acessar|quero (?:abrir|entrar|acessar)|vamos (?:abrir|entrar)|deixa eu (?:abrir|entrar))"
        + "|bot[ae]|botar|colo(?:ca|que)|colocar|poe|ponha|met[ae]|jog[ae]|jogar|cham[ae]|puxa|puxe|solt[ae]|manda|sob[ae]|vai|vamos(?: de| jogar| para| usar| ver)?|partiu|quero (?:jogar|usar|ver|mexer|ir)|deixa eu (?:jogar|usar|ver|mexer)|(?:me )?(?:lev[ae]|jog[ae]|bot[ae]|colo(?:ca|que)))(?: ai)? " + THE + "(.+)$");
    private static final Pattern DO_IN = Pattern.compile("^(?:quero|vamos|preciso|deixa eu|vou) (?:ver|olhar|assistir|responder|conferir|checar|postar|curtir|mexer|dar uma olhada|dar um role|dar uma olhadinha)(?: (?:n?[oa]s?|n?uma?|uns|umas|meus?|minhas?)(?: [a-z]+){1,4})? (?:no|na|do|da) (.+)$");

    private static Command app(String c, Map<String, String> apps) {
        Matcher m = OPEN.matcher(c);
        // "chama no zap" asks somebody to write; "chama o zap" opens it.
        if (m.matches() && !c.matches("(?:me )?cham[ae] (?:no|na|a gente|ele|ela) .*")) {
            Command k = at(m.group(2), apps, m.group(1) != null);
            if (k != null) return k;
            if ((m = Pattern.compile("^(?:vamos|quero) (?:jogar )?(?:uma partida|uma partidinha|um|uma) (?:de |no )?(.+)$").matcher(c)).matches() && (k = at(m.group(1), apps, false)) != null) return k;
        }
        // "bota um vídeo no YouTube": the app is what is asked for.
        if ((m = Pattern.compile("^(?:bot[ae]|colo(?:ca|que)|poe|ponha|toc[ae]|abr[ae])(?: ai)? (?:uma?|uns|umas|algum|alguma) (?:videos?|clipes?|musicas?|filmes?|desenhos?|series?|podcasts?) (?:no|na|do|da) (.+)$").matcher(c)).matches()) return at(m.group(1), apps, false);
        return (m = DO_IN.matcher(c)).matches() && !c.matches(".*\\b(?:quem|qual|como|quant[oa]s|se|quanto)\\b.*") ? at(m.group(1), apps, false) : null;
    }

    /** The installed app named at the start of {@code s}, longest name first, when the rest is courtesy or a reason. */
    private static Command at(String s, Map<String, String> apps, boolean strong) {
        String[] w = s.trim().split(" ");
        for (int n = Math.min(4, w.length); n > 0; n--) {
            String name = String.join(" ", Arrays.copyOfRange(w, 0, n)), rest = String.join(" ", Arrays.copyOfRange(w, n, w.length));
            if (!name.matches("[a-z0-9 .+&-]+") || !leftover(rest) || FILLERS.matcher(name).matches()) continue;
            if (n > 1 && FILLERS.matcher(w[n - 1]).matches() && !apps.isEmpty() && !DeviceCommands.saysApp(name, apps)) continue;
            DeviceCommands.AppMatch a = DeviceCommands.matchApp(name, apps);
            if (DeviceCommands.saysApp(name, apps) && (a.found() || !a.alternatives.isEmpty()) || strong && a.found()) return DeviceCommands.openApp(a.found() ? a.label : name);
        }
        return null;
    }

    /** The one app (or the camera) that a reason mentions, for "quero responder a galera no zap, abre lá". */
    private static Command named(String reason, Map<String, String> apps) {
        if (reason.matches(".*\\b(?:foto|fotos|selfie|camera)\\b.*")) return DeviceCommands.of(Kind.CAMERA);
        String[] w = reason.split(" ");
        String app = null;
        for (int n = 3; n > 0 && app == null; n--)
            for (int i = 0; i + n <= w.length; i++) {
                String name = String.join(" ", Arrays.copyOfRange(w, i, i + n));
                if (!name.matches("[a-z0-9 ]{2,40}") || !DeviceCommands.saysApp(name, apps)) continue;
                if (app != null) return null;
                app = DeviceCommands.matchApp(name, apps).found() ? DeviceCommands.matchApp(name, apps).label : name;
            }
        return app == null ? null : DeviceCommands.openApp(app);
    }
}
