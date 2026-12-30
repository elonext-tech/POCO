package tech.elonext.ai.core;

import tech.elonext.ai.agent.*;
import tech.elonext.ai.diagnostics.SelfDiagnosis;
import tech.elonext.ai.reasoning.DateReasoner;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.*;

/**
 * The owner's own requests about what the assistant learned and how it is doing: teaching and managing commands and
 * skills (76, 77), offers and priorities (70), tasks left halfway (71), self-diagnosis (78) and recovery (79). Exact
 * sentences only; anything else goes on to the rest of the core. One request at a time: called under its lock.
 */
final class OwnerRequests {
    private static final long ASK_MS = 180_000L;
    private static final String NOUN = "(?:comando|habilidade|atalho|procedimento)", ANY = "(?:comando|habilidade|atalho|procedimento|rotina)";
    static final Pattern YES = Pattern.compile("^(?:(?:sim|isso|pode|guarda|guarde|guardar|salva|salve|salvar|confirmo|confirmado|certo|ok|beleza|claro|aprende|aprenda|quero|troca|troque|trocar|mesmo|com certeza|por favor)(?: |$))+$");
    private static final Pattern NO = Pattern.compile("^(?:nao|cancela|cancelar|cancele|deixa(?: para la| quieto)?|esquece|nao precisa|nao quero|agora nao|melhor nao|para|pare)(?: (?:isso|obrigad[oa]|nao|guarda|guarde|agora|precisa))*$");
    private static final Pattern ALIAS = Pattern.compile("^(?:quando|se|sempre que) eu (?:disser|falar|escrever) \"?(.{1,40}?)\"?,? (?:é|eh)(?: igual a| o mesmo que)?(?: o| a| um| uma)? \"?([^\"]{2,60})\"?$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ALIASES = Pattern.compile("^(?:quais|que|lista|liste|mostra|mostre)(?: sao)?(?: os| meus| os meus)? apelidos(?: (?:que )?(?:voce|eu) .*)?$");
    private static final Pattern LEARNED = Pattern.compile("^(?:o )?que (?:voce |vc )?(?:ja )?aprendeu(?: (?:de mim|comigo|ate agora|ate hoje))*$|^(?:o )?que (?:eu )?(?:ja )?te ensinei(?: ate (?:agora|hoje))?$");
    private static final Pattern ALIAS_OFF = Pattern.compile("^(?:esquec[ae]|apag[ae]|remov[ae]|delet[ae]) (?:o )?apelido (.{1,40})$");
    private static final Pattern LIST = Pattern.compile("^(?:(?:quais|que)(?: sao)?(?: as| os)?(?: minhas| meus)? (?:habilidades|comandos|atalhos)(?: (?:que )?(?:eu )?(?:te |lhe |ja )*(?:ensinei|criei|tenho|voce (?:aprendeu|tem|guardou|sabe de mim)))?|(?:lista|liste|listar|mostra|mostre)(?: as| os)? (?:minhas|meus) (?:habilidades|comandos|atalhos)|(?:lista|liste|listar|mostra|mostre)(?: as| os)? (?:habilidades|comandos que (?:eu te ensinei|voce aprendeu))|(?:o )?que (?:foi que )?eu (?:ja )?te ensinei|minhas habilidades|meus comandos)$");
    private static final Pattern RENAME = Pattern.compile("^(?:renomeia|renomeie|renomear|(?:muda|mude|mudar|troca|troque|altera|altere) o nome d[oa])(?: o| a)?(?: " + NOUN + ")? (.+?) (?:para|por|como) (.{2,60})$");
    private static final Pattern EDIT = Pattern.compile("^(?:muda|mude|mudar|altera|altere|alterar|edita|edite|editar|corrige|corrija|atualiza|atualize|troca|troque|refaz)(?: o| a)? " + NOUN + " (.+)$");
    private static final Pattern ADD_IN = Pattern.compile("^(?:adiciona|adicione|acrescenta|acrescente|inclui|inclua|coloca|coloque|bota|poe)(?: tambem| mais isso)? (?:no|na|ao|a) " + NOUN + " (.+)$");
    private static final Pattern ADD_END = Pattern.compile("^(?:adiciona|adicione|acrescenta|acrescente|inclui|inclua) (.+?) (?:no|na|ao|a) " + NOUN + " (.+)$");
    private static final Pattern DROP = Pattern.compile("^(?:tira|tire|tirar|remove|remova|retira|retire|exclui|exclua) (?:o |a )?(passo \\d|.+?) d[oa] " + NOUN + " (.+)$");
    private static final Pattern FORGET = Pattern.compile("^(?:esquec[ae]|esquecer|apag[ae]|apagar|remov[ae]|remover|delet[ae]|deletar|exclui|exclua|excluir)(?: o| a| meu| minha| esse| essa)*( " + NOUN + ")? (.{2,60})$");
    private static final Pattern SWITCH = Pattern.compile("^(ativ[ae]|ativar|lig[ae]|ligue|ligar|reativ[ae]|habilita|habilite|desativ[ae]|desativar|deslig[ae]|desligue|desligar|paus[ae]|pausar|desabilita|desabilite)(?: o| a)? " + NOUN + " (.+)$");
    private static final Pattern TEST = Pattern.compile("^(?:test[ae]|testar|simul[ae]|simular|experimenta|faz um teste d[oa]|faca um teste d[oa])(?: o| a)? " + ANY + " (.+?)(?: sem fazer(?: nada)?)?$|^(?:o )?que (?:o|a) " + ANY + " (.+) (?:faz|faria)$");
    private static final Pattern BACK = Pattern.compile("^(?:volt[ae]|voltar|restaur[ae]|deix[ae])(?: o| a)? " + ANY + " (.+?) (?:como|para como|do jeito que|para o jeito que|para|a|ao que)(?: el[ea])? (?:era|estava|tava|a versao|versao|o)(?: antes| anterior| que era(?: antes)?)?$|^desfa(?:z|ca) a (?:ultima )?mudanca d[oa] " + ANY + " (.+)$");
    private static final Pattern PAST = Pattern.compile("^(?:(?:mostr[ae]|ver|qual)(?: e)?(?: o)? )?historico d[oa] " + NOUN + " (.+)$|^quando (?:foi que )?(?:o|a) " + NOUN + " (.+) (?:rodou|funcionou)$|^(?:o|a) " + NOUN + " (.+) (?:rodou|funcionou)$");
    private static final Pattern NEEDS = Pattern.compile("^(?:de )?(?:que|quais)(?: sao as)? permiss(?:ao|oes)(?: que)? (?:o|a) " + ANY + " (.+) (?:usa|precisa|pede|tem)$|^(?:do )?que (?:o|a) " + ANY + " (.+) precisa$|^permiss(?:ao|oes) d[oa] " + ANY + " (.+)$");
    private static final Pattern EXPORT = Pattern.compile("^export(?:a|e|ar)(?:(?: todas)?(?: as| os)?(?: minhas| meus)? (?:habilidades|comandos)|(?: o| a)? " + ANY + " (.+))$");
    private static final Pattern NEW_SKILL = Pattern.compile("^(?:cria|crie|criar|faz|faca|monta|monte)(?: uma| a| minha)?(?: nova)? habilidade(?: nova)?(?: para mim)?(?: que)?[ :,]+(.+)$");

    private static final Pattern RESUME = Pattern.compile("^(?:(?:entao|agora|pode|por favor) )*(?:continua|continue|continuar|retoma|retome|retomar|termina|termine|terminar)(?: com)?(?: (?:o que|aquilo que) (?:voce |a gente |eu )?(?:estava|tava|ia)(?: (?:fazendo|fazer))?| o que (?:parou|ficou pela metade|faltou)| de onde (?:parou|paramos|a gente parou)| a tarefa(?: que ficou pela metade)?)(?: antes)?$");
    private static final Pattern HALF = Pattern.compile("^(?:o que|que tarefas?|quais tarefas?|alguma coisa|algo|tem (?:algo|alguma coisa|alguma tarefa))(?: que)? (?:voce )?(?:ficou|ficaram|esta|estao|deixou|parou)(?: (?:pela|na) metade| incomplet[oa]s?| sem terminar| parad[oa]s?| por terminar)$");
    private static final Pattern GIVE_UP = Pattern.compile("^(?:cancela|cancele|cancelar|esquece|esqueca|larga|desiste d[aoe]|apaga)(?: a| o| as)? (?:tarefas? (?:que ficou |que ficaram )?(?:pela metade|parada|paradas|interrompida|interrompidas)|que ficou pela metade)$");

    private static final Pattern DEAF = Pattern.compile("^(?:por que|porque|pq)(?: (?:e )?que)? (?:voce )?nao (?:(?:esta|ta) )?(?:me )?(?:ouvindo|ouve|escuta|escutando|ouviu|escutou|entende o que eu falo|responde quando eu (?:falo|chamo))(?: direito| mais)?$|^(?:voce )?(?:nao (?:esta |ta )?(?:me )?(?:ouvindo|escutando)|parou de (?:me )?(?:ouvir|escutar))(?: mais| por que)?$|^(?:tem )?(?:algo|alguma coisa)? ?(?:de )?errad[oa] com o (?:seu )?microfone$");
    private static final Pattern CHECK = Pattern.compile("^(?:(?:faz|faca|fazer|roda|rode|quero|inicia)(?: um| o)? (?:auto ?)?diagnostico(?: (?:completo|seu|de voce|geral))?|(?:se )?(?:verifica|verifique|examina|examine|checa|cheque) (?:se )?(?:(?:esta|ta) tudo (?:bem|certo|funcionando)(?: com voce)?|voce mesmo)|(?:tem|ha|aconteceu) (?:algo|alguma coisa|algum problema)(?: de)?(?: errad[oa])? com voce|(?:qual|qual e) o (?:seu )?problema com voce|(?:voce )?(?:esta|ta) com (?:algum )?(?:problema|defeito)|(?:o que|que) (?:que )?(?:esta|ta) (?:errado|acontecendo) com voce|(?:voce )?(?:esta|ta) funcionando (?:bem|direito)|tudo funcionando(?: ai)?)$");
    private static final Pattern RETRY = Pattern.compile("^(?:tenta|tente|tentar) (?:de novo|outra vez|novamente)$|^(?:religa|religue|reinicia|reinicie)(?: tudo| essas partes| as partes paradas)?$");
    private static final Pattern SAFE_WHY = Pattern.compile("^(?:(?:por que|porque) (?:voce )?(?:esta|ta) em|(?:o )?que e(?: o)?|(?:voce )?(?:esta|ta) em|como (?:eu )?(?:saio|sair) do) modo (?:seguro|de seguranca)$");
    private static final Pattern SAFE_OUT = Pattern.compile("^(?:sai|saia|sair|desativa|desative|desliga|desligue|tira)(?: d?o| de)? modo (?:seguro|de seguranca)$");
    private static final Pattern RESTORE = Pattern.compile("^(?:restaura|restaure|restaurar|recupera|recupere|recuperar)(?: as| a)?(?: minhas)? (?:memorias|minhas memorias|copia|ultima copia|copia de seguranca)$");

    private static final Pattern PRIORITY = Pattern.compile("^(?:(?:o )?que (?:e que )?(?:eu )?(?:tenho|tem|preciso(?: fazer)?)(?: para fazer)? (?:de )?mais (?:importante|urgente)(?: para fazer)?(?: hoje| agora| para hoje)?|(?:o )?que (?:e|eh) (?:o )?mais (?:importante|urgente)(?: hoje| agora| para hoje)?|qual(?: e| eh)?(?: a)?(?: minha)? prioridade(?: de| para)?(?: hoje| agora)?|quais(?: sao)?(?: as)?(?: minhas)? prioridades(?: de| para)?(?: hoje| agora)?|(?:o )?que (?:eu )?(?:devo|preciso|tenho que) fazer primeiro(?: hoje)?|por onde (?:eu )?comeco(?: hoje| o dia)?)$");
    private static final Pattern MUTE = Pattern.compile("^(?:nao (?:me )?(?:avis[ae]|lembr[ae]|sugere|sugira|fala|fale|pergunt[ae])(?: me)? mais (?:disso|isso|sobre isso|nisso)|para de (?:me )?(?:avisar|sugerir|perguntar|falar) (?:disso|isso|sobre isso)|nao quero (?:mais )?(?:saber disso|esse aviso|essa sugestao|ser avisado disso)|chega desse aviso)$");
    private static final Pattern OFFERS = Pattern.compile("^(para de|pare de|desliga|desligue|desativa|desative|liga|ligue|ativa|ative|pode voltar a|volta a|nao quero mais)(?: me)?(?: dar| mandar| receber)?(?: as| os| suas| seus)? ?(?:sugestoes|sugerir coisas|avisos (?:sozinho|proativos|por conta propria)|avisar sozinho)$");
    private static final Pattern PER_DAY = Pattern.compile("^(?:me )?(?:avis[ae]|sugere|sugira)(?: me)?(?: no maximo| ate) (\\d{1,2}) (?:vez|vezes)(?: por| ao) dia$|^no maximo (\\d{1,2}) (?:avisos|sugestoes) por dia$");
    private static final Pattern QUIET = Pattern.compile("^(?:nao me (?:avis[ae]|sugere|incomod[ae])|horario de silencio|silencio|fica quieto)(?: nada)? (?:entre|das|de|da)(?: as)? (\\d{1,2})(?: ?h(?:oras)?)? (?:e|as|ate|ate as)(?: as)? (\\d{1,2})(?: ?h(?:oras)?)?$");

    /** A lesson not finished: what is missing or waiting for the yes. {@code editing} 0 for a new command. */
    private static final class Draft {
        String name; List<CommandTeacher.Part> parts; long editing; boolean rename, keepsMode; int tries; long until; String askedName;
        int gap() { if (parts != null) for (int i = 0; i < parts.size(); i++) if (parts.get(i).missing()) return i; return -1; }
        List<String> steps() { List<String> l = new ArrayList<>(); for (CommandTeacher.Part p : parts) l.add(p.text); return l; }
    }

    private final Intelligence ai;
    final StepRunner runner;
    private Draft draft;
    private long diagnosedAt = Long.MIN_VALUE / 2;

    OwnerRequests(Intelligence ai) { this.ai = ai; runner = new StepRunner(ai); }

    /** What was taught and waits only for the yes: {draft, until}; null while a part is still missing. */
    Runnable waiting() { Draft d = draft; return () -> draft = d; }
    Object[] waitsForYes() { Draft d = draft; return d == null || d.name == null || d.parts == null || d.gap() >= 0 ? null : new Object[] {d, d.until}; }

    private Response say(Request req, long t0, String intent, String text) { return ai.reply(req, t0, Response.Route.RULE, text, intent, 1, null, null); }
    private Response ask(Request req, long t0, String intent, String text) { return ai.reply(req, t0, Response.Route.CLARIFY, text, intent, 1, null, null); }
    private Predicate<DeviceCommands.Command> usable() { return Skills.usable(ai.deviceExec()); }

    /** Null when the words are not one of these requests. */
    Response handle(Request req, long t0, String original, String norm, Intelligence.Sink sink) {
        norm = norm.replaceAll("[\"“”]", "").replaceAll("[?!.,;: ]+$", "").trim();
        if (draft != null) { Response r = continueLesson(req, t0, original, norm); if (r != null) return r; }
        if (runner.waits(req.client)) { Response r = runner.answer(req, t0, norm, sink); if (r != null) return r; }
        Response r = original.trim().toLowerCase(Locale.ROOT).startsWith("importa") && original.indexOf('{') > 0 ? importSkills(req, t0, original.substring(original.indexOf('{'))) : null;
        if (r == null) r = alias(req, t0, original, norm);
        if (r == null) r = lesson(req, t0, original, norm);
        if (r == null) r = manage(req, t0, norm);
        if (r == null) r = halfDone(req, t0, norm, sink);
        if (r == null) r = health(req, t0, norm);
        if (r == null) r = offers(req, t0, norm, sink);
        if (r == null) r = byName(req, t0, norm, sink);
        return r;
    }

    // ------------------------------------------------------------------ 76: teaching

    private Response alias(Request req, long t0, String original, String norm) {
        if (ALIASES.matcher(norm).matches()) {
            List<Db.Row> rows = ai.db.query("SELECT key, payload FROM learned_skills WHERE kind = ? AND status = 'active' ORDER BY id", tech.elonext.ai.learning.LearningEngine.VOCABULARY);
            if (rows.isEmpty()) return say(req, t0, "learning", "Você ainda não me ensinou apelidos. Diga, por exemplo: \"quando eu disser zap é WhatsApp\".");
            StringBuilder b = new StringBuilder("Apelidos que você me ensinou:");
            for (Db.Row r : rows) b.append("\n• ").append(r.str("key")).append(" = ").append(r.str("payload"));
            return say(req, t0, "learning", b.toString());
        }
        Matcher m = ALIAS_OFF.matcher(Text.fold(original.trim()));   // as typed: the alias itself is expanded in the normalized text
        if (m.matches()) {
            Db.Row r = ai.db.first("SELECT id FROM learned_skills WHERE kind = ? AND key = ? AND status = 'active' ORDER BY id DESC", tech.elonext.ai.learning.LearningEngine.VOCABULARY, m.group(1).replaceAll("[.!\"]", "").trim());
            if (r == null || !ai.learning.rollback(r.num("id"))) return ask(req, t0, "learning", "Não conheço o apelido \"" + m.group(1) + "\".");
            return say(req, t0, "learning", "Pronto, esqueci o apelido \"" + m.group(1) + "\".");
        }
        m = ALIAS.matcher(original.trim().replaceAll("[.!]+$", ""));
        if (!m.matches() || !req.can(Request.LEARNING)) return null;
        String from = Text.fold(m.group(1)).trim(), to = m.group(2).trim();
        if (from.matches("(?:isso|isto|que|quem|ele|ela)|.*\\b(?:com|para|sobre)$")) return null;
        String why = taken(from, 0);
        if (why != null) return ask(req, t0, "learning", why);
        tech.elonext.ai.learning.LearningEngine.Result r = ai.learning.learnVocabulary(from, to, "usuário:" + req.client);
        ai.audit.record("learning", req.client, r.message);
        return r.accepted ? say(req, t0, "learning", "Aprendi: \"" + m.group(1).trim() + "\" é " + to + ". Para desfazer, diga \"esquece o apelido " + m.group(1).trim() + "\".") : ask(req, t0, "learning", r.message);
    }

    /** Why these words cannot call something new, or null. {@code self} is the command being changed. */
    String taken(String name, long self) {
        if (name.length() < 2 || name.length() > 60 || name.split(" ").length > Procedures.MAX_NAME_WORDS) return "Escolha uma frase curta, de até " + Procedures.MAX_NAME_WORDS + " palavras.";
        if (name.matches("\\d+")) return "O nome não pode ser só um número.";
        DeviceCommands.Command c = DeviceCommands.parse(name);
        Map<String, String> apps = ai.deviceExec() == null ? Collections.<String, String>emptyMap() : ai.deviceExec().launchableApps();
        if (Procedures.reserved(name) || c != null && !mode(name, c) || name.matches("(?:o que|que|qual|quais|quem|quando|onde|como|quanto|quantos|quantas|por que|me) .*")
            || c == null && LooseCommands.parse(name, ai.normalizer::normalize, apps, null) != null || DateReasoner.answer(name, ai.zoned()) != null || known(name))
            return "\"" + name + "\" já é algo que eu sei fazer. Escolha outra frase para não confundir os dois.";
        Skills.Skill s = ai.skills.find(name);
        return s == null || s.id == self ? null : "Você já me ensinou \"" + name + "\": " + Skills.words(s.steps) + ".";
    }

    /** "modo jogo" already changes how the ELONEXT works: a command with that name keeps doing it, and then more. */
    private static boolean mode(String name, DeviceCommands.Command c) { return c.kind == DeviceCommands.Kind.PROFILE && name.startsWith("modo "); }

    private static boolean known(String n) {
        for (Pattern p : new Pattern[] {ALIASES, LIST, HALF, RESUME, GIVE_UP, DEAF, CHECK, SAFE_WHY, SAFE_OUT, RESTORE, PRIORITY, MUTE, OFFERS, YES, NO}) if (p.matcher(n).matches()) return true;
        return Routines.isList(n) || Procedures.isList(n);
    }

    private Response lesson(Request req, long t0, String original, String norm) {
        Matcher ns = NEW_SKILL.matcher(norm);
        if (ns.matches()) {   // "cria uma habilidade: quando a bateria ficar abaixo de 20, abaixa o volume" is a routine
            Response r = CommandTeacher.read(ns.group(1), usable()) == null ? ai.routine(req, t0, ns.group(1)) : null;
            if (r != null) return r;
            if (CommandTeacher.read(ns.group(1), usable()) != null) norm = ns.group(1);
        }
        if (original.indexOf('?') >= 0) return null;   // "quando eu falar X, o que você faz?" asks
        CommandTeacher.Lesson l = CommandTeacher.read(norm, usable());
        if (l == null) return null;
        if (ai.learning.paused()) return ask(req, t0, "procedure", "O aprendizado está pausado. Ligue de novo em Capacidades › Identidade › Aprendizado, para eu guardar comandos.");
        Draft d = new Draft();
        d.name = l.name; d.parts = l.parts; d.until = ai.now() + ASK_MS;
        if (l.unknown != null)
            return ask(req, t0, "procedure", "Entendi que é para quando você disser \"" + l.name + "\", mas não reconheci \"" + Text.clip(l.unknown, 60) + "\" como algo que eu saiba fazer no celular. "
                + "Diga, por exemplo: \"quando eu disser modo foco, silencia o som e abre o Spotify\". Até " + Procedures.MAX_STEPS + " passos.");
        return next(req, t0, d);
    }

    /** Asks the one thing still missing, or closes the lesson. */
    private Response next(Request req, long t0, Draft d) {
        draft = null;
        d.until = ai.now() + ASK_MS;
        if (d.name == null) { draft = d; return ask(req, t0, "procedure", "Qual frase vai chamar esse comando?"); }
        if (d.parts == null) {
            String why = taken(d.name, d.editing);
            if (why != null) return ask(req, t0, "procedure", why);
            draft = d;
            return ask(req, t0, "procedure", "O que eu faço quando você disser \"" + d.name + "\"?");
        }
        if (d.editing == 0) {
            Skills.Skill same = ai.skills.find(d.name);
            if (same != null && !same.routine) {   // never replaced in silence
                if (d.gap() < 0) {
                    d.editing = same.id; draft = d;
                    return ask(req, t0, "procedure", "Você já me ensinou \"" + d.name + "\": " + Skills.words(same.steps) + ". Quer trocar por " + Skills.words(d.steps()) + "?");
                }
                d.editing = same.id;
            }
        }
        String why = taken(d.name, d.editing);
        if (why != null) return ask(req, t0, "procedure", why);
        int gap = d.gap();
        if (gap >= 0) { draft = d; return ask(req, t0, "procedure", d.parts.get(gap).ask); }
        keepMode(d);
        if (d.parts.size() > Procedures.MAX_STEPS) return ask(req, t0, "procedure", "São passos demais: um comando tem até " + Procedures.MAX_STEPS + (d.keepsMode ? ", contando a troca de modo." : "."));
        String sensitive = null;
        for (String s : d.steps()) if (DeviceCommands.parse(s).sensitive && sensitive == null) sensitive = DeviceCommands.parse(s).describe();
        // Said whole, reversible and new: learned at once and read back. Anything asked, changed or sensitive waits for the yes.
        if (sensitive == null && d.tries == 0 && d.editing == 0 && !d.keepsMode) return store(req, t0, d);
        draft = d;
        return ask(req, t0, "procedure", "Quando você disser \"" + d.name + "\", eu vou " + Skills.words(d.steps()) + "."
            + (d.keepsMode ? " \"" + Text.capitalize(d.name) + "\" já mudava o meu modo, e isso continua." : "")
            + (sensitive == null ? "" : " Ligar ou mandar mensagem eu confirmo com você toda vez.") + " Posso guardar?");
    }

    private void keepMode(Draft d) {
        DeviceCommands.Command c = DeviceCommands.parse(d.name);
        if (c == null || !mode(d.name, c)) return;
        for (String s : d.steps()) if (DeviceCommands.parse(s).kind == DeviceCommands.Kind.PROFILE) return;
        d.parts = new ArrayList<>(d.parts);
        d.parts.addAll(0, CommandTeacher.steps("modo " + Text.fold(c.arg("label")), usable()));
        d.keepsMode = true;
    }

    private Response store(Request req, long t0, Draft d) {
        List<String> steps = d.steps();
        boolean changed = d.editing != 0;
        if (changed) {
            Skills.Skill old = ai.skills.byId(d.editing);
            if (old == null) return ask(req, t0, "procedure", "Esse comando não existe mais.");
            ai.skills.change(old, d.name, steps, d.rename ? "nome" : "passos");
        } else {
            Procedures.Taught t = ai.procedures.create(d.name, steps, "usuário:" + req.client, true, true);
            if (t.refusal != null) return ask(req, t0, "procedure", t.refusal);
        }
        Procedures.Procedure p = ai.procedures.any(d.name);
        ai.audit.record("procedure", req.client, (changed ? "atualizado: " : "aprendido: ") + d.name + " → " + Procedures.describe(p));
        return say(req, t0, "procedure", (changed ? "Atualizei" : "Aprendi") + " o comando \"" + d.name + "\": " + Procedures.describe(p) + ". "
            + (changed ? "Para desfazer, diga \"volta o comando " + d.name + " como era antes\"." : "Diga \"" + d.name + "\" para usar, ou \"esquece o comando " + d.name + "\" para desfazer."));
    }

    private Response continueLesson(Request req, long t0, String original, String norm) {
        Draft d = draft;
        draft = null;
        if (ai.now() > d.until) return null;
        if (NO.matcher(norm).matches()) return say(req, t0, "procedure", d.editing != 0 ? "Certo, deixei como estava." : "Certo, não guardei nada.");
        if (d.name == null) {
            CommandTeacher.Lesson l = CommandTeacher.read(norm, usable());
            if (l != null) return null;   // the whole sentence at once
            d.name = norm.replaceFirst("^(?:a frase e|vai ser|pode ser|e) ", ""); d.tries++;
            return next(req, t0, d);
        }
        if (d.parts == null) {
            List<CommandTeacher.Part> p = CommandTeacher.steps(norm, usable());
            if (p != null) { d.parts = p; if (d.editing == 0) d.tries++; return next(req, t0, d); }
            return again(req, t0, d, original, "Não reconheci isso como algo que eu saiba fazer no celular. Diga, por exemplo: \"abre o Spotify e silencia o som\".");
        }
        int gap = d.gap();
        if (gap >= 0) {
            CommandTeacher.Part full = CommandTeacher.fill(d.parts.get(gap), norm, usable());
            if (full == null) return again(req, t0, d, original, "Não entendi. " + d.parts.get(gap).ask);
            d.parts = new ArrayList<>(d.parts); d.parts.set(gap, full); d.tries = Math.max(1, d.tries);
            return next(req, t0, d);
        }
        if (!YES.matcher(norm).matches()) return null;   // anything else is a new request; nothing was stored
        ai.yesTo(d);
        return store(req, t0, d);
    }

    /** One more chance; a question or another command is not an answer and is attended instead. */
    private Response again(Request req, long t0, Draft d, String original, String text) {
        if (original.indexOf('?') >= 0 || d.tries >= 3) return null;
        if (d.gap() >= 0 && DeviceCommands.parse(ai.normalizer.normalize(original)) != null) return null;
        d.tries++;
        d.until = ai.now() + ASK_MS;
        draft = d;
        return ask(req, t0, "procedure", text);
    }

    // ------------------------------------------------------------------ 77: managing

    /** {skill, words after its name}: the longest known name the words start with; null when none. */
    private Object[] startingWith(String words) {
        Skills.Skill best = null;
        for (Skills.Skill s : ai.skills.list()) if ((words.equals(s.name) || words.startsWith(s.name + " ") || words.startsWith(s.name + ":") || words.startsWith(s.name + ",")) && (best == null || s.name.length() > best.name.length())) best = s;
        return best == null ? null : new Object[] {best, words.substring(best.name.length()).replaceFirst("^[ ,:]+", "")};
    }

    private Response unknown(Request req, long t0, String name) { return ask(req, t0, "skill", "Não conheço \"" + Text.clip(name, 60) + "\". Diga \"quais são minhas habilidades\" para ver o que você já me ensinou."); }

    private static String first(Matcher m) { for (int i = 1; i <= m.groupCount(); i++) if (m.group(i) != null) return m.group(i).trim(); return null; }

    private Response manage(Request req, long t0, String norm) {
        Matcher m;
        if (LIST.matcher(norm).matches()) return list(req, t0);
        if (LEARNED.matcher(norm).matches()) {
            Response commands = ai.skills.list().isEmpty() ? null : list(req, t0), names = alias(req, t0, "quais apelidos", "quais apelidos");
            boolean taught = names.text.startsWith("Apelidos");
            if (commands == null && !taught) return list(req, t0);
            return commands == null ? names : taught ? commands.withText(commands.text + "\n\n" + names.text) : commands;
        }
        if ((m = EXPORT.matcher(norm)).matches()) return export(req, t0, m.group(1));
        if ((m = TEST.matcher(norm)).matches()) {
            Skills.Skill s = ai.skills.find(first(m));
            if (s == null) return unknown(req, t0, first(m));
            StringBuilder b = new StringBuilder("Se fosse para valer, " + s.trigger + " eu faria:");
            int n = 1;
            for (String line : ai.skills.dryRun(s, ai.deviceExec())) b.append("\n").append(n++).append(". ").append(line);
            return say(req, t0, "skill", b.append("\nFoi só um teste: não fiz nada.").append(s.active ? "" : " Ela está desligada.").toString());
        }
        if ((m = BACK.matcher(norm)).matches()) {
            Skills.Skill s = ai.skills.find(first(m));
            if (s == null) return unknown(req, t0, first(m));
            Skills.Skill old = ai.skills.rollback(s);
            if (old == null) return ask(req, t0, "skill", "\"" + s.name + "\" não tem uma versão anterior guardada.");
            ai.audit.record("skill", req.client, "versão anterior: " + s.name);
            if (s.routine) ai.routinesChanged();
            return say(req, t0, "skill", "Voltei \"" + old.name + "\" para como era antes: " + (old.routine ? old.trigger + ", " : "") + Skills.words(old.steps) + ".");
        }
        if ((m = NEEDS.matcher(norm)).matches()) {
            Skills.Skill s = ai.skills.find(first(m));
            if (s == null) return unknown(req, t0, first(m));
            List<String> p = ai.skills.permissions(s);
            return say(req, t0, "skill", p.isEmpty() ? "\"" + s.name + "\" não precisa de nenhuma permissão." : "\"" + s.name + "\" precisa de: " + String.join("; ", p) + ".");
        }
        if ((m = PAST.matcher(norm)).matches()) {
            Skills.Skill s = ai.skills.find(first(m));
            if (s == null) return unknown(req, t0, first(m));
            List<Routines.Run> runs = ai.skills.history(s, 8);
            if (runs.isEmpty()) return say(req, t0, "skill", "\"" + s.name + "\" ainda não foi usada.");
            StringBuilder b = new StringBuilder("Uso de \"" + s.name + "\":");
            for (Routines.Run r : runs) {
                ZonedDateTime at = Instant.ofEpochMilli(r.at).atZone(ai.zoned().getZone());
                b.append(String.format(Locale.ROOT, "\n• %02d/%02d às %02d:%02d: ", at.getDayOfMonth(), at.getMonthValue(), at.getHour(), at.getMinute())).append(r.outcome());
            }
            return say(req, t0, "skill", b.toString());
        }
        if ((m = SWITCH.matcher(norm)).matches()) {
            Skills.Skill s = ai.skills.find(m.group(2));
            if (s == null) return unknown(req, t0, m.group(2));
            boolean on = !m.group(1).startsWith("des") && !m.group(1).startsWith("paus");
            if (on && s.active) return say(req, t0, "skill", "\"" + s.name + "\" já está ligada.");
            ai.skills.setActive(s, on);
            ai.audit.record("skill", req.client, (on ? "ligada: " : "desligada: ") + s.name);
            if (s.routine) ai.routinesChanged();
            return say(req, t0, "skill", on ? "Liguei \"" + s.name + "\": " + s.trigger + ", " + Skills.words(s.steps) + "." : "Desliguei \"" + s.name + "\". Ela continua guardada.");
        }
        if ((m = RENAME.matcher(norm)).matches()) {
            Skills.Skill s = ai.skills.find(m.group(1));
            if (s == null) return norm.matches(".*\\b" + NOUN + "\\b.*") ? unknown(req, t0, m.group(1)) : null;
            if (s.routine) return ask(req, t0, "skill", "Rotina não tem nome para trocar: ela roda " + s.trigger + ".");
            String to = m.group(2).trim(), why = taken(to, s.id);
            if (why != null) return ask(req, t0, "skill", why);
            Draft d = new Draft();
            d.name = to; d.editing = s.id; d.rename = true; d.parts = parts(s.steps);
            keepMode(d);
            return store(req, t0, d);
        }
        if ((m = ADD_IN.matcher(norm)).matches() || (m = EDIT.matcher(norm)).matches()) {
            boolean add = m.pattern() == ADD_IN;
            Object[] f = startingWith(m.group(1).trim());
            if (f == null) return unknown(req, t0, m.group(1));
            return edit(req, t0, (Skills.Skill) f[0], ((String) f[1]).replaceFirst("^(?:para|por|que ele|que ela)\\b ?", ""), add);
        }
        if ((m = ADD_END.matcher(norm)).matches()) {
            Skills.Skill s = ai.skills.find(m.group(2));
            return s == null ? unknown(req, t0, m.group(2)) : edit(req, t0, s, m.group(1), true);
        }
        if ((m = DROP.matcher(norm)).matches()) {
            Skills.Skill s = ai.skills.find(m.group(2));
            return s == null ? unknown(req, t0, m.group(2)) : without(req, t0, s, m.group(1).trim());
        }
        if ((m = FORGET.matcher(norm)).matches()) {
            Skills.Skill s = ai.skills.find(m.group(2));
            boolean named = m.group(1) != null;
            if (s == null) return named ? ai.reply(req, t0, Response.Route.MEMORY, "Não conheço um comando chamado \"" + m.group(2) + "\".", "procedure", 1, null, null) : null;
            if (!named && (s.routine || m.group(2).matches("\\d+"))) return null;   // "apaga a rotina 2" has its own path
            ai.skills.forget(s);
            ai.audit.record("procedure", req.client, "esquecido: " + s.name);
            if (s.routine) ai.routinesChanged();
            return ai.reply(req, t0, Response.Route.MEMORY, "Pronto, esqueci \"" + s.name + "\".", "procedure", 1, null, null);
        }
        return null;
    }

    private List<CommandTeacher.Part> parts(List<String> steps) {
        List<CommandTeacher.Part> out = new ArrayList<>();
        for (String s : steps) out.add(new CommandTeacher.Part(s, null, null));
        return out;
    }

    private Response edit(Request req, long t0, Skills.Skill s, String words, boolean add) {
        if (s.routine) return ask(req, t0, "skill", "Para mudar uma rotina, diga \"muda a " + (s.name.startsWith("rotina ") ? s.name : "rotina com o número dela") + " para\" e o que ela deve fazer.");
        Draft d = new Draft();
        d.name = s.name; d.editing = s.id;
        if (!words.isEmpty()) {
            d.parts = CommandTeacher.steps(words, usable());
            if (d.parts == null) return ask(req, t0, "procedure", "Não reconheci \"" + Text.clip(words, 60) + "\" como algo que eu saiba fazer no celular. \"" + s.name + "\" continua como estava.");
            if (add) { List<CommandTeacher.Part> all = parts(s.steps); all.addAll(d.parts); d.parts = all; }
        } else if (add) return ask(req, t0, "procedure", "O que eu acrescento em \"" + s.name + "\"? Diga, por exemplo: \"acrescenta no comando " + s.name + " liga a lanterna\".");
        return next(req, t0, d);
    }

    private Response without(Request req, long t0, Skills.Skill s, String what) {
        List<String> left = new ArrayList<>(s.steps);
        if (s.routine) return edit(req, t0, s, "", false);
        Matcher n = Pattern.compile("^passo (\\d)$").matcher(what);
        if (n.matches()) { int i = Integer.parseInt(n.group(1)); if (i >= 1 && i <= left.size()) left.remove(i - 1); }
        else left.removeIf(x -> (" " + Text.fold(Skills.words(Collections.singletonList(x))) + " ").contains(" " + what + " ") || (" " + x + " ").contains(" " + what + " "));
        if (left.size() == s.steps.size()) return ask(req, t0, "procedure", "\"" + s.name + "\" não tem \"" + what + "\". Ele faz: " + Skills.words(s.steps) + ".");
        if (left.isEmpty()) return ask(req, t0, "procedure", "Sem isso não sobra nada em \"" + s.name + "\". Para apagar, diga \"esquece o comando " + s.name + "\".");
        ai.skills.change(s, s.name, left, "passos");
        ai.audit.record("procedure", req.client, "atualizado: " + s.name + " → " + Skills.words(left));
        return say(req, t0, "procedure", "Tirei. Agora \"" + s.name + "\" faz: " + Skills.words(left) + ".");
    }

    private Response list(Request req, long t0) {
        List<Skills.Skill> all = ai.skills.list();
        if (all.isEmpty()) return ai.reply(req, t0, Response.Route.MEMORY, "Você ainda não me ensinou nada. Comece assim: \"quando eu falar modo jogo, abre o Free Fire e ajusta o volume\".", "skill", 1, null, null);
        StringBuilder b = new StringBuilder("O que você me ensinou:");
        int n = 1;
        for (Skills.Skill s : all) b.append("\n").append(n++).append(". ").append(Text.capitalize(s.trigger)).append(": ").append(s.steps.isEmpty() ? "nada, o comando que ela usava foi esquecido" : Skills.words(s.steps))
            .append(s.active ? "" : " (desligada)").append(s.uses == 0 ? "" : s.uses == 1 ? " · usada 1 vez" : " · usada " + s.uses + " vezes");
        return ai.reply(req, t0, Response.Route.MEMORY, b.toString(), "skill", 1, null, null);
    }

    private Response export(Request req, long t0, String name) {
        List<Skills.Skill> which = ai.skills.list();
        if (name != null) { Skills.Skill s = ai.skills.find(name); if (s == null) return unknown(req, t0, name); which = Collections.singletonList(s); }
        if (which.isEmpty()) return ask(req, t0, "skill", "Você ainda não me ensinou nada para exportar.");
        String json = ai.skills.exportJson(which), file = name == null ? "habilidades.json" : "habilidade-" + name.replaceAll("[^a-z0-9]+", "-") + ".json", where = null;
        Intelligence.DocumentSink out = ai.documentSink();
        if (out != null) try {
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            String[] saved = out.save(file, "application/json", bytes);
            if (!Arrays.equals(bytes, out.read(saved[1]))) throw new java.io.IOException("diferente do que escrevi");
            where = saved[0];
        } catch (Exception e) { return ai.reply(req, t0, Response.Route.ERROR, "Não consegui salvar o arquivo. Tente de novo.", "skill", 1, null, null); }
        ai.audit.record("skill", req.client, "exportadas: " + which.size());
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("type", "skills_export"); action.put("name", file); action.put("json", json);
        return new Response(req.id, Response.Route.TOOL, (which.size() == 1 ? "Exportei \"" + which.get(0).name + "\"" : "Exportei " + which.size() + " habilidades") + (where == null ? "." : " e salvei " + where + ", com o nome " + file + "."),
            "skill", 1, null, Collections.singletonList("skills.export"), action, null, ai.now() - t0, null);
    }

    private Response importSkills(Request req, long t0, String json) {
        Skills.Imported r = importJson(json, req.client);
        if (r.error != null) return ask(req, t0, "skill", "Não importei nada: " + r.error + ".");
        return say(req, t0, "skill", describe(r));
    }

    Skills.Imported importJson(String json, String client) {
        Skills.Imported r = ai.skills.importJson(json, n -> taken(n, 0));
        ai.audit.record("skill", client, r.error != null ? "importação recusada: " + r.error : "importadas desligadas: " + r.added.size() + ", puladas: " + r.skipped.size());
        return r;
    }

    static String describe(Skills.Imported r) {
        StringBuilder b = new StringBuilder(r.added.isEmpty() ? "Não havia nada novo no arquivo." : "Importei " + String.join(", ", r.added) + ". Ficou tudo desligado: teste e ligue o que quiser, por exemplo \"liga a habilidade " + r.added.get(0) + "\".");
        if (!r.skipped.isEmpty()) b.append(" Pulei: ").append(String.join("; ", r.skipped)).append(".");
        return b.toString();
    }

    // ------------------------------------------------------------------ running what was taught

    private static final Pattern CALL = Pattern.compile("^(?:(?:agora|por favor|bora|vai|vamos|entao|ei) )*(?:(?:ativ[ae]|ativar|lig[ae]|ligue|ligar|inici[ae]|iniciar|comeca|comece|comecar|rod[ae]|rodar|execut[ae]|executar|faz|faca|fazer|entr[ae]|entrar|coloc[ae]|coloque|bot[ae]|poe|us[ae]|usar|mud[ae]|troc[ae]|pass[ae]|volt[ae])"
        + "(?: (?:em|no|na|o|a|para|pro|ao|de|do|meu|minha|esse|essa))*(?: " + NOUN + ")? )?(.+?)(?: (?:agora|ai|por favor|para mim|ja|entao))*$");

    Response byName(Request req, long t0, String norm, Intelligence.Sink sink) {
        Procedures.Procedure p = ai.procedures.find(norm);
        if (p == null) { Matcher m = CALL.matcher(norm); if (m.matches() && !m.group(1).equals(norm)) p = ai.procedures.find(m.group(1)); }
        if (p == null) return null;
        boolean own = true;
        for (String s : p.steps) { DeviceCommands.Command c = DeviceCommands.parse(s); own &= c != null && c.kind == DeviceCommands.Kind.PROFILE; }
        if (ai.deviceExec() == null && !own)
            return ai.reply(req, t0, Response.Route.REFUSE, "\"" + p.name + "\" usa comandos do aparelho, e o aplicativo não está ligado a ele agora.", "procedure", 1, null, null);
        ai.procedures.used(p);
        Response r = runner.start(req, t0, "comando", p.name, p.steps, sink, true);
        String why = null;
        for (Workflow.Record s : ai.lastWorkflow.steps) if (why == null && s.state == Workflow.State.FAILED) why = s.detail;
        ai.skills.ran(p.id, p.name, why == null, why);
        return r;
    }

    // ------------------------------------------------------------------ 71: tasks left halfway

    private Response halfDone(Request req, long t0, String norm, Intelligence.Sink sink) {
        boolean resume = RESUME.matcher(norm).matches(), list = HALF.matcher(norm).matches(), stop = GIVE_UP.matcher(norm).matches();
        if (!resume && !list && !stop || resume && ai.talking()) return null;
        List<OpenTasks.Task> open = ai.openTasks.unfinished();
        if (open.isEmpty()) return resume ? null : say(req, t0, "task", "Não tem nada pela metade.");
        if (stop) {
            for (OpenTasks.Task t : open) ai.openTasks.state(t.id, OpenTasks.CANCELLED);
            runner.forget(req.client);
            ai.audit.record("task", req.client, "canceladas: " + open.size());
            return say(req, t0, "task", open.size() == 1 ? "Cancelei " + open.get(0).title() + ". O que já tinha sido feito continua feito." : "Cancelei " + open.size() + " tarefas. O que já tinha sido feito continua feito.");
        }
        if (list) {
            StringBuilder b = new StringBuilder("Ficou pela metade:");
            for (OpenTasks.Task t : open) b.append("\n• ").append(t.describe()).append(".");
            return say(req, t0, "task", b.append("\nDiga \"continua o que estava fazendo\" para eu terminar").append(open.size() == 1 ? "" : " a primeira").append(", ou \"cancela a tarefa pela metade\".").toString());
        }
        return runner.resume(req, t0, open.get(0), sink);
    }

    // ------------------------------------------------------------------ 78 and 79: how it is doing

    private Response health(Request req, long t0, String norm) {
        boolean deaf = DEAF.matcher(norm).matches();
        if (deaf || CHECK.matcher(norm).matches()) {
            SelfDiagnosis.Report r = ai.diagnose(deaf);
            if (r == null) return ask(req, t0, "diagnosis", "Aqui eu não consigo me examinar. Abra o ELONEXT no celular e me peça de novo.");
            diagnosedAt = ai.now();
            StringBuilder detail = new StringBuilder();
            for (SelfDiagnosis.Item i : r.items) detail.append(detail.length() == 0 ? "" : "\n").append(i);
            return new Response(req.id, Response.Route.TOOL, r.text, "diagnosis", 1, null, Collections.singletonList("self.diagnosis"), null, null, ai.now() - t0, detail.toString());
        }
        Intelligence.Recovery rec = ai.recovery();
        if (RETRY.matcher(norm).matches() && ai.now() - diagnosedAt <= 5 * 60_000L) {
            int n = 0;
            for (String part : ai.guardian.troubled()) { ai.guardian.reset(part); n++; }
            if (rec != null) rec.retry();
            ai.audit.record("guardian", req.client, "partes religadas a pedido: " + n);
            return say(req, t0, "diagnosis", n == 0 ? "Não havia nada parado. Se continuar, me peça um diagnóstico." : "Religuei o que estava parado. Tente agora; se falhar de novo, eu paro e aviso.");
        }
        if (SAFE_WHY.matcher(norm).matches() || SAFE_OUT.matcher(norm).matches()) {
            if (rec == null || !rec.safeMode()) return say(req, t0, "diagnosis", "Não estou em modo seguro. Eu só entro nele quando fecho sozinho três vezes em dez minutos.");
            if (SAFE_OUT.matcher(norm).matches()) { rec.leaveSafeMode(); return say(req, t0, "diagnosis", "Pronto, saí do modo seguro e religuei o que estava parado."); }
            return say(req, t0, "diagnosis", "Estou em modo seguro porque fechei sozinho três vezes seguidas. Enquanto isso não abro os pacotes de conhecimento, não faço cópias automáticas nem dou avisos por conta própria; conversa, comandos e lembretes funcionam. Diga \"sai do modo seguro\" para eu voltar ao normal.");
        }
        if (RESTORE.matcher(norm).matches()) return rec == null ? null : say(req, t0, "diagnosis", rec.restoreMemories());
        return null;
    }

    // ------------------------------------------------------------------ 70: speaking first

    private Response offers(Request req, long t0, String norm, Intelligence.Sink sink) {
        Matcher m;
        if (PRIORITY.matcher(norm).matches()) {
            List<Proactive.Item> all = ai.dueToday();
            if (all.isEmpty()) return say(req, t0, "priority", "Você não tem nada marcado para hoje nem nada pendente.");
            if (all.size() == 1) return say(req, t0, "priority", "Só uma coisa: " + all.get(0).title + ". " + Text.capitalize(all.get(0).why) + ".");
            StringBuilder b = new StringBuilder("O mais importante hoje é " + all.get(0).title + ": " + all.get(0).why + ". Depois:");
            for (int i = 1; i < Math.min(5, all.size()); i++) b.append("\n").append(i + 1).append(". ").append(all.get(i).title).append(": ").append(all.get(i).why).append(".");
            if (all.size() > 5) b.append("\nE mais ").append(all.size() - 5).append(".");
            return say(req, t0, "priority", b.append("\nColoquei primeiro o que já passou da hora, depois o que tem hora hoje, depois o que ficou pela metade ou sem data.").toString());
        }
        if (MUTE.matcher(norm).matches()) {
            String[] last = ai.proactive.last(Proactive.ABOUT_MS, false);
            if (last == null) return null;
            ai.proactive.mute(last[1]);
            ai.audit.record("proactive", req.client, "assunto silenciado: " + last[1]);
            return say(req, t0, "proactive", "Certo, não aviso mais disso. Para voltar atrás, diga \"pode voltar a me dar sugestões\".");
        }
        Proactive.Rules r = ai.proactive.rules();
        if ((m = OFFERS.matcher(norm)).matches()) {
            boolean on = m.group(1).matches("lig.*|ativ.*|pode voltar a|volta a");
            ai.proactive.setRules(new Proactive.Rules(on, r.perDay, r.gapMinutes, r.quietFrom, r.quietTo));
            if (on) ai.proactive.unmuteAll();
            return say(req, t0, "proactive", on ? "Certo, volto a avisar quando achar algo importante, no máximo " + r.perDay + " vezes por dia." : "Certo, não aviso mais nada por conta própria. Seus lembretes continuam tocando na hora.");
        }
        if ((m = PER_DAY.matcher(norm)).matches()) {
            int n = Math.max(1, Math.min(10, Integer.parseInt(first(m))));
            ai.proactive.setRules(new Proactive.Rules(true, n, r.gapMinutes, r.quietFrom, r.quietTo));
            return say(req, t0, "proactive", "Certo, no máximo " + n + (n == 1 ? " aviso por dia." : " avisos por dia."));
        }
        if ((m = QUIET.matcher(norm)).matches() && Integer.parseInt(m.group(1)) < 25 && Integer.parseInt(m.group(2)) < 25) {
            ai.proactive.setRules(new Proactive.Rules(r.on, r.perDay, r.gapMinutes, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))));
            return say(req, t0, "proactive", "Certo, fico em silêncio das " + m.group(1) + "h às " + m.group(2) + "h. Seus lembretes com hora marcada ainda tocam.");
        }
        boolean yes = norm.matches("^(?:sim|quero|pode|pode sim|pode fazer|faz|faca|claro|sim por favor|quero sim)$"), no = NO.matcher(norm).matches();
        if (!yes && !no || ai.asking(req.client)) return null;
        String[] last = ai.proactive.last(Proactive.ANSWER_MS, true);
        if (last == null) return null;
        return answered(req, t0, Long.parseLong(last[0]), last[2], yes, sink);
    }

    /** The owner's yes runs the offer as if the owner had said it, confirmations included; the no is remembered. */
    Response answered(Request req, long t0, long notice, String offer, boolean yes, Intelligence.Sink sink) {
        boolean over = ai.proactive.answer(notice, yes);
        if (!yes) return say(req, t0, "proactive", over ? "Certo, não sugiro mais isso." : "Tudo bem, fica para outra hora.");
        if (offer.isEmpty()) return say(req, t0, "proactive", "Certo.");
        Request asked = new Request(req.id, offer, req.client, req.session, req.allowGeneration, req.maxTokens, req.grants);
        return ai.handle(asked, sink);
    }
}
