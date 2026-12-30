package tech.elonext.ai.core;

import tech.elonext.ai.agent.*;
import tech.elonext.ai.util.Text;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.*;

/**
 * The owner's day in one place: notes and lists, tasks without a time, the summary of the day, what to call an app and
 * what to call the assistant. Exact sentences only; anything else goes on to the rest of the assistant.
 */
final class DailyRequests {
    private static final Pattern DAY = Pattern.compile("^(?:(?:me )?(?:da|de|faz|faca|manda|conta|diz|diga|fala) )?(?:o |um |meu )*resumo (?:do|de) (?:meu )?(?:dia|hoje)$|^como (?:esta|ta|vai ser|vai estar) (?:o )?meu dia$|^(?:o )?que (?:eu )?tenho (?:para|pra) (?:fazer )?hoje$|^meu dia$|^(?:o )?que (?:(?:a gente|nos) )?(?:tem|temos|ha) (?:para|pra) (?:fazer )?hoje$");
    private static final Pattern ORGANIZE = Pattern.compile("^(?:me ajuda a )?(?:organiz|planej)(?:a|e|ar) (?:o )?(?:meu )?dia(?: (?:de )?hoje)?(?: (?:para|pra) mim)?$");
    private static final Pattern TOMORROW = Pattern.compile("^(?:(?:quais|que)(?: sao)?(?: as)?|lista|mostr[ae]|(?:organiz|planej)(?:a|e|ar))?(?: as| o| meu| minhas)* ?(?:tarefas|dia)(?: (?:eu )?tenho)? (?:de |para |pra )?amanha$|^(?:o )?que (?:eu )?tenho (?:para|pra) (?:fazer )?amanha$|^como (?:esta|ta|vai ser|vai estar) (?:o )?meu dia (?:de )?amanha$");
    private static final Pattern CARD = Pattern.compile("^(?:prepar[ae]|escrev[ae]|faz|faca|cri[ae]|mont[ae])(?: uma)? mensagem (?:de|dizendo) (feliz aniversario|aniversario|parabens|bom dia|boa noite|agradecimento)(?: (?:para|pra|pro)(?: [oa])? ([a-z]+(?: [a-z]+)?))??(?: no (?:whatsapp|zap))?$");
    private static final Pattern SLEEPS = Pattern.compile("^(?:voce|vc|tu) (?:nao )?(?:dorme|descansa|cansa)(?: nunca)?$");
    private static final Pattern BOSS = Pattern.compile("^quem (?:e que )?manda (?:aqui|nessa casa|nesta casa|em voce)$|^quem e (?:o |a )?(?:seu |sua )?chefe(?: aqui)?$");
    private static final Pattern NEW_TASK = Pattern.compile("^(?:cri[ae]|criar|adicion[ae]|anot[ae]|coloc[ae]|nova)(?: uma| a)?(?: nova)? tarefa(?: de| para| pra| chamada)?[ :,]+(.{2,200})$");
    private static final Pattern TASKS = Pattern.compile("^(?:(?:quais|que)(?: sao)?(?: as)?|lista|liste|mostra|mostre|le|leia|ver)(?: as)?(?: minhas)? tarefas(?: (?:eu )?(?:tenho|pendentes|abertas|faltam))*$|^minhas tarefas$");
    private static final Pattern DONE = Pattern.compile("^(?:conclu[ia]|concluir|termin(?:ei|a)|finaliz(?:a|ei)|complet(?:a|ei)|(?:ja )?fiz|marca como feita)(?: a)?(?: minha)? tarefa(?: de| do| da)? (.{2,120})$");
    private static final Pattern IS_APP = Pattern.compile("^(?:o |a )?(.{2,30}?) (?:é|eh) (?:o |a )(?:app |aplicativo |jogo )?(.{2,40})$");
    private static final Pattern CALL_APP = Pattern.compile("^(?:pode )?(?:cham[ae]|chamar|apelid[ae])(?: o| a)?(?: app| aplicativo| jogo)? (.{2,40}) de (.{2,30})$");
    private static final Pattern MY_NAME = Pattern.compile("^(?:(?:a partir de agora|agora) )?(?:(?:o )?seu nome (?:agora )?(?:e|vai ser|sera)|(?:voce (?:agora )?se chama|voce vai se chamar)|(?:eu )?(?:quero|vou) (?:te chamar|chamar voce) de) ([a-z]{3,16})(?: agora)?$");
    private static final Pattern GAME_MODE = Pattern.compile("^((?:abr[ae]|abrir|inici[ae]) .{2,40}?) (?:e|em|no)(?: (?:ja )?(?:deix[ae]|coloc[ae]|ativ[ae]|lig[ae]|entr[ae]|bot[ae]))?(?: (?:no|em|o))? ?modo (?:jogo|gamer)$");
    private static final Pattern WAKE_ME = Pattern.compile("^(?:me )?(?:acorda|acorde|desperta|chama)(?: eu| a gente)? ((?:as|a|amanha as|para as) .{1,30})$");
    private static final Pattern CLOSE = Pattern.compile("^(?:fech[ae]|fechar|encerr[ae]|mat[ae])(?: o| a)?(?: app| aplicativo| jogo)? (.{2,40})$");

    private static final Pattern NOTE_AND_REMIND = Pattern.compile("^((?:anot[ae]|toma nota)(?: ai| isso)*(?: que)?[ :,]+(.{2,200}?)),? e (?:depois )?(?:me )?(?:lembr[ae]|avis[ae])(?: me)?(?: disso| dele| dela)?((?: (?:amanha|hoje|depois|daqui|as|a|em|na|no|de|segunda|terca|quarta|quinta|sexta|sabado|domingo)\\b.{0,60}))$");
    private static final Pattern MODEL = Pattern.compile("^(?:qual|que|quais)(?: e| sao)?(?: o| os)? (?:seu |seus )?modelos?(?: de (?:ia|conversa|linguagem|inteligencia))?(?: (?:que )?(?:voce |vc )?(?:esta |ta |estao |tao |eu )?(?:usando|usa|instalad[oa]s?|tenho(?: instalad[oa]s?)?|tem(?: instalad[oa]s?)?|em uso|ativ[oa]s?|rodando))+(?: agora| ai| aqui| no celular)*$");
    private static final Pattern PAY = Pattern.compile("^(?:me )?(?:(?:transfer\\w+|transfira) .*(?:\\d|dinheiro|reais|conta).*|(?:faz|faca|fazer|mand[ae]|envi[ae])(?: um| o)? pix\\b.*|(?:pag[ae]|pague|pagar)(?: o| a| meu| minha| esse| essa)* (?:boleto|conta|fatura|pix)\\b.*)$");

    private final Intelligence ai;
    final Notes notes;
    private volatile Consumer<String> renamed;
    private boolean inside;

    DailyRequests(Intelligence ai, Notes notes) { this.ai = ai; this.notes = notes; }

    /** The app keeps the new wake word where the voice reads it. */
    void onRename(Consumer<String> c) { renamed = c; }

    private Response say(Request req, long t0, String intent, String text) { return ai.reply(req, t0, Response.Route.RULE, text, intent, 1, null, null); }

    Response handle(Request req, long t0, String original) {
        String raw = original.trim().replaceAll("[?!.]+$", "").trim(), t = Text.foldSameLength(raw).replaceAll("^(?:ei|ai|entao|por favor),? ", "");
        Matcher both = NOTE_AND_REMIND.matcher(t);
        if (both.matches() && req.can(Request.MEMORY_WRITE) && req.can(Request.REMINDERS)) {
            String kept = notes.handle(typed(raw, t, both, 1));
            if (kept != null) {
                Response r = ai.handle(new Request(req.id, "me lembra de " + typed(raw, t, both, 2) + " " + typed(raw, t, both, 3), req.client, req.session, false, req.maxTokens, req.grants), null);
                return r.withText(kept + "\n" + r.text);
            }
        }
        if (PAY.matcher(t).matches()) return say(req, t0, "payment", "Eu não faço pagamentos, transferências nem Pix. Se quiser, diga \"abre o banco\" e conclua por lá.");
        if (MODEL.matcher(t).matches()) return say(req, t0, "models", models());
        String note = req.can(Request.MEMORY_WRITE) ? notes.handle(original) : null;
        if (note != null) return say(req, t0, "notes", note);
        Matcher m;
        if (DAY.matcher(t).matches()) return say(req, t0, "day", summary(Instant.ofEpochMilli(ai.now()).atZone(ai.zone()).toLocalDate()));
        if (ORGANIZE.matcher(t).matches()) return say(req, t0, "day", summary(Instant.ofEpochMilli(ai.now()).atZone(ai.zone()).toLocalDate())
            + "\nPara encaixar mais alguma coisa, diga \"me lembra de\" e o horário, ou \"cria uma tarefa\" e o que é.");
        if (TOMORROW.matcher(t).matches()) return say(req, t0, "day", summary(Instant.ofEpochMilli(ai.now()).atZone(ai.zone()).toLocalDate().plusDays(1)));
        if ((m = CARD.matcher(t)).matches() && ai.deviceExec() != null) {
            String who = m.group(2) == null ? null : Text.capitalize(typed(raw, t, m, 2)), k = m.group(1), to = who == null ? "" : ", " + who;
            String text = k.contains("aniversario") ? "Feliz aniversário" + to + "! Muita saúde e alegria. Aproveite o seu dia!" : k.equals("parabens") ? "Parabéns" + to + "! Você merece."
                : k.equals("bom dia") ? "Bom dia" + to + "! Tenha um ótimo dia." : k.equals("boa noite") ? "Boa noite" + to + "! Durma bem." : "Muito obrigado" + to + "! Sua ajuda fez diferença.";
            return ai.deviceRequest(req, t0, ai.deviceExec(), t.matches(".*(?:whatsapp|zap)$") ? DeviceCommands.chat(who, text) : DeviceCommands.share(text));
        }
        if (t.matches("(?:aprend[ae]|guard[ae]|memoriz[ae]) (?:ess|est)a informacao")) return say(req, t0, "memory", "Qual? Diga \"aprenda que\" e a informação, tudo na mesma frase.");
        boolean serious = ai.personality().humor == 0;
        if (SLEEPS.matcher(t).matches()) return say(req, t0, "humor", serious ? "Não. Em espera, só o meu nome me acorda." : "Só cochilo com um ouvido aberto: em espera, só o meu nome me acorda.");
        if (BOSS.matcher(t).matches()) return say(req, t0, "humor", serious ? "Você. Eu só faço o que você pede ou permite." : "Você manda. Eu só finjo que a ideia foi minha.");
        if (TASKS.matcher(t).matches()) {
            List<Reminders.Item> open = undated();
            return say(req, t0, "tasks", open.isEmpty() ? "Você não tem tarefas abertas. Diga \"cria uma tarefa\" e o que é." : "Suas tarefas:" + bullets(open));
        }
        if ((m = NEW_TASK.matcher(t)).matches()) {
            String what = typed(raw, t, m, 1);
            ai.reminders.create(what, null, "usuário");
            return say(req, t0, "tasks", "Tarefa criada: " + what + ".");
        }
        if ((m = DONE.matcher(t)).matches()) {
            List<Reminders.Item> hit = new ArrayList<>();
            for (Reminders.Item i : undated()) if ((" " + Text.fold(i.title) + " ").contains(" " + m.group(1).trim() + " ")) hit.add(i);
            if (hit.size() != 1) return say(req, t0, "tasks", hit.isEmpty() ? "Não achei essa tarefa. Diga \"minhas tarefas\" para ver a lista." : "Achei mais de uma tarefa assim. Diga o nome completo.");
            ai.reminders.complete(hit.get(0).id);
            return say(req, t0, "tasks", "Tarefa concluída: " + hit.get(0).title + ".");
        }
        if ((m = MY_NAME.matcher(t)).matches()) return rename(req, t0, typed(raw, t, m, 1));
        DeviceCommands.Executor dx = ai.deviceExec();
        if (dx == null) return null;
        if ((m = GAME_MODE.matcher(t)).matches()) {
            DeviceCommands.Command open = DeviceCommands.parse(m.group(1)), mode = DeviceCommands.parse("modo jogo");
            if (open == null || open.kind != DeviceCommands.Kind.OPEN_APP) return null;
            String first = ai.runDevice(req, t0, dx, mode).text;
            Response r = ai.deviceRequest(req, t0, dx, open);
            return r.withText(first + "\n" + r.text);
        }
        if ((m = WAKE_ME.matcher(t)).matches()) {
            DeviceCommands.Command alarm = DeviceCommands.parse(ai.normalizer.normalize("coloca um alarme para " + m.group(1).replaceFirst("^(?:a|amanha as|para as) ", "as ").replace(" e meia", " e 30")));
            return alarm == null || alarm.kind != DeviceCommands.Kind.ALARM ? null : ai.deviceRequest(req, t0, dx, alarm);
        }
        if ((m = CLOSE.matcher(t)).matches()) {
            DeviceCommands.AppMatch app = DeviceCommands.matchApp(m.group(1), dx.launchableApps());
            return !app.found() ? null : say(req, t0, tech.elonext.ai.language.Intents.DEVICE, "O Android não deixa um aplicativo fechar o outro. Diga \"abre os recentes\" e arraste " + app.label + " para fora.");
        }
        if (!req.can(Request.LEARNING)) return null;
        if ((m = CALL_APP.matcher(t)).matches()) return nickname(req, t0, dx, m.group(2), m.group(1));
        // With its accent: "abre o WhatsApp e o Free Fire" is two apps, "joguinho é o Free Fire" is a name.
        if ((m = IS_APP.matcher(raw.toLowerCase(Locale.ROOT))).matches()) return nickname(req, t0, dx, Text.fold(m.group(1)), Text.fold(m.group(2)));
        return null;
    }

    private String models() {
        LlmProvider p = ai.llm();
        List<String> names = new ArrayList<>();
        if (p != null) for (tech.elonext.neural.core.Router.Model m : p.installed()) names.add(m.id);
        if (names.isEmpty()) return "Nenhum: a inteligência de conversa não fica guardada neste celular. Comandos, contas, lembretes, memórias, voz e leitura funcionam aqui, e as perguntas de conhecimento vão para a NEXUS quando você conecta, em Ajustes.";
        return (names.size() == 1 ? "Modelo de conversa instalado: " : "Modelos de conversa instalados: ") + String.join(", ", names) + ". Ele roda no próprio celular, sem internet.";
    }

    /** "joguinho é o Free Fire": taught only when the second name is exactly an installed app and the first is not one. */
    private Response nickname(Request req, long t0, DeviceCommands.Executor dx, String nick, String app) {
        Map<String, String> apps = dx.launchableApps();
        String label = null;
        for (String l : apps.keySet()) if (Text.fold(l).replaceAll("\\p{Cf}", "").trim().equals(app.trim())) label = l;
        if (label == null || nick.matches("(?:qual|que|quem|como|onde|quando|esse|essa|este|esta|isso|isto|aquele|ele|ela|meu|minha|o que|meu .*|minha .*)(?: .*)?")) return null;
        DeviceCommands.AppMatch already = DeviceCommands.matchApp(nick, apps);
        if (already.found()) return apps.get(label).equals(already.pkg) && !Text.fold(label).equals(nick.trim()) ? say(req, t0, "learning", "Eu já entendo \"" + nick.trim() + "\" como " + label + ".") : null;
        tech.elonext.ai.learning.LearningEngine.Result r = ai.learning.learnVocabulary(nick, label, "usuário:" + req.client);
        ai.audit.record("learning", req.client, r.message);
        return say(req, t0, "learning", r.accepted ? "Aprendi: \"" + nick.trim() + "\" é " + label + ". Para desfazer, diga \"esquece o apelido " + nick.trim() + "\"." : r.message);
    }

    private Response rename(Request req, long t0, String name) {
        if (Text.fold(name).matches("(?:qual|que|quem|esse|legal|bonito|feio|nada|tudo|isso|amor|senhor|senhora|chato|burro)")) return null;
        String n = Text.capitalize(name.toLowerCase(Locale.ROOT));
        tech.elonext.ai.context.Personality p = tech.elonext.ai.context.Personality.fromMap(ai.personality().toMap());
        p.assistantName = n;
        ai.setPersonality(p);
        Consumer<String> c = renamed;
        if (c != null) c.accept(n);
        return say(req, t0, "name", "Pronto, agora eu sou " + n + (c == null ? "." : ". Você também pode me chamar assim por voz."));
    }

    /** The app was not found by its name: a taught command with that name, the role it has on every phone, or a bank. */
    Response notByName(Request req, long t0, DeviceCommands.Executor dx, String app, Map<String, String> installed) {
        if (inside) return null;   // a taught command that opens itself
        inside = true;
        try {
            Response taught = ai.owner().byName(req, t0, Text.fold(app).replaceFirst("^(?:o|a|os|as|meu|minha) ", ""), new Intelligence.Sink() {});
            if (taught != null) return taught;
        } finally { inside = false; }
        String role = AppRoles.of(app);
        if (role == null) return null;
        DeviceCommands.Command c = DeviceCommands.openApp(app);
        if (role.equals(AppRoles.BANK)) {
            Map<String, String> banks = AppRoles.banks(installed);
            if (banks.isEmpty()) return ai.reply(req, t0, Response.Route.CLARIFY, "Não reconheci um aplicativo de banco instalado. Diga o nome dele.", tech.elonext.ai.language.Intents.DEVICE, 1, null, null);
            if (banks.size() > 1) return ai.which(req, t0, banks);
            c = DeviceCommands.openApp(banks.keySet().iterator().next());
            return ai.runDevice(req, t0, dx, c);
        }
        if (ai.stopped()) return ai.stopped(req, t0, tech.elonext.ai.language.Intents.DEVICE);
        DeviceCommands.Result r = DeviceTools.run(dx, c, "role:" + role);
        ai.audit.record("device", req.client, c.describe() + (r.ok ? ": aceito pelo sistema" : ": falhou"));
        return ai.reply(req, t0, r.ok ? Response.Route.TOOL : Response.Route.ERROR, r.text, tech.elonext.ai.language.Intents.DEVICE, 1, null, Collections.singletonList("device:open_app"));
    }

    // ------------------------------------------------------------------ the day

    private List<Reminders.Item> undated() {
        List<Reminders.Item> l = new ArrayList<>();
        for (Reminders.Item i : ai.reminders.pending()) if (i.due == null) l.add(i);
        return l;
    }

    /** Today, with what is late, or another day alone. */
    String summary(LocalDate day) {
        ZonedDateTime now = Instant.ofEpochMilli(ai.now()).atZone(ai.zone());
        boolean today = day.equals(now.toLocalDate());
        long from = today ? 0 : day.atStartOfDay(now.getZone()).toInstant().toEpochMilli(), end = day.plusDays(1).atStartOfDay(now.getZone()).toInstant().toEpochMilli();
        StringBuilder b = new StringBuilder("Seu dia, " + new String[] {"segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo"}[day.getDayOfWeek().getValue() - 1] + ", " + day.getDayOfMonth() + "/" + day.getMonthValue() + ":");
        DeviceCommands.Executor dx = ai.deviceExec();
        String why = dx == null ? "sem acesso ao aparelho" : dx.missing(DeviceCommands.Kind.CALENDAR);
        if (why == null) b.append("\n").append(DeviceTools.run(dx, DeviceCommands.parse("o que eu tenho na agenda " + (today ? "hoje" : "amanha")), null).text);
        else b.append("\nAgenda: ainda não posso ler. Diga \"o que eu tenho na agenda hoje\" para liberar.");
        StringBuilder due = new StringBuilder();
        for (Reminders.Item i : ai.reminders.pending()) if (i.due != null && i.due >= from && i.due < end) {
            ZonedDateTime at = Instant.ofEpochMilli(i.due).atZone(now.getZone());
            due.append("\n• ").append(at.isBefore(now) ? "atrasado, " : "").append(String.format(Locale.ROOT, "%02d:%02d", at.getHour(), at.getMinute())).append(" ").append(i.title);
        }
        b.append(due.length() == 0 ? today ? "\nLembretes: nenhum para hoje." : "\nLembretes: nenhum." : "\nLembretes:" + due);
        List<Reminders.Item> tasks = undated();
        b.append(tasks.isEmpty() ? "\nTarefas: nenhuma aberta." : "\nTarefas:" + bullets(tasks));
        int shop = notes.of("compras").size();
        if (shop > 0) b.append("\nLista de compras: ").append(shop).append(shop == 1 ? " item." : " itens.");
        return b.toString();
    }

    private static String bullets(List<Reminders.Item> l) {
        StringBuilder b = new StringBuilder();
        for (Reminders.Item i : l.subList(0, Math.min(10, l.size()))) b.append("\n• ").append(i.title);
        return l.size() > 10 ? b.append("\nE mais ").append(l.size() - 10).append(".").toString() : b.toString();
    }

    /** The group as it was written: {@code t} may have lost a courtesy word at the start of {@code raw}. */
    private static String typed(String raw, String t, Matcher m, int g) { int cut = raw.length() - t.length(); return raw.substring(cut + m.start(g), cut + m.end(g)).trim(); }
}
