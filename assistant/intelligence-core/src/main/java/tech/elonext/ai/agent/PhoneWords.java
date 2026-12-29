package tech.elonext.ai.agent;

import tech.elonext.ai.agent.DeviceCommands.Command;
import tech.elonext.ai.agent.DeviceCommands.Kind;
import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.*;

/**
 * Exact forms for the calendar, the notifications, the screen of other apps, e-mail and facts about the phone. Free text
 * (what to type, the message) is taken from the sentence as it was said. Null when it is none of these.
 */
public final class PhoneWords {
    private PhoneWords() {}

    private static final String DAY = "(hoje|amanha|(?:n?essa |est[ae] |da |na )?semana)";
    private static final Pattern CALENDAR = Pattern.compile("^(?:(?:o )?que (?:e que )?(?:eu )?(?:tenho|tem|ta marcado|esta marcado)(?: marcado)?(?: para fazer)? (?:n?a (?:minha )?agenda|de compromissos?)(?: (?:para |pra )?" + DAY + ")?"
        + "|(?:quais|que|quantos)(?: sao)?(?: os)?(?: meus)? (?:compromissos|eventos|reunioes)(?: (?:eu )?(?:tenho|tem))?(?: (?:para |pra |de )?" + DAY + ")?"
        + "|(?:eu )?(?:tenho|tem) (?:algum |alguma )?(?:compromisso|evento|reuniao|coisa marcada)(?: (?:para |pra )?" + DAY + ")?"
        + "|(?:le|leia|ler|consulta|consulte|consultar|ve|veja|ver|mostra|mostre|olha|olhe) (?:a )?(?:minha )?agenda(?: (?:de |para |pra )?" + DAY + ")?"
        + "|(?:minha )?agenda (?:de |para |pra )?" + DAY + ")$");

    private static final Pattern NOTICES = Pattern.compile("^(?:(?:le|leia|ler|ve|veja|ver|mostra|mostre|quais sao|olha)(?: as| os)?(?: minhas| meus)?(?: ultimas| ultimos| novas| novos)? (?:notificacoes|mensagens(?: novas)?|avisos|sms)(?: (?:do|da|no|de) (.{2,30}))?"
        + "|(?:eu )?(?:tenho|tem|chegou|chegaram)(?: alguma| algum)?(?: nova| novas| novo)? (?:mensagem|mensagens|notificacao|notificacoes|sms)(?: nova| novas| novo| novos)?(?: (?:do|da|no|de) (.{2,30}))?"
        + "|quem (?:me )?(?:mandou|escreveu|chamou)(?:(?: uma| alguma)? mensage(?:m|ns))?(?: para mim| pra mim)?(?: (?:no|do) (.{2,30}))?)$");
    private static final String NOTE = "(?:notificac(?:ao|oes)|mensage(?:m|ns)|avisos?)";
    private static final Pattern COUNT = Pattern.compile("^quant[oa]s " + NOTE + "(?: novas| novos)?(?: (?:eu )?(?:tenho|chegaram|tem))?(?: (?:do|da|no|de) (.{2,30}))?$");
    private static final Pattern IMPORTANT = Pattern.compile("^(?:(?:quais|que)(?: sao)?(?: as| os)? " + NOTE + "(?: sao| e)?(?: mais)? importantes?|(?:tem|chegou|tenho) (?:algum[a]? )?(?:coisa|" + NOTE + ") importante|(?:o )?que tem de importante n[ao]s " + NOTE + ")$");
    private static final Pattern LAST = Pattern.compile("^(?:(?:le|leia|ler|qual foi|mostr[ae])(?: para mim)?) (?:a |o )?(?:ultim[ao]) " + NOTE + "(?: (?:d[aoe]|no)(?: [oa])? (.{2,30}))?$");
    private static final Pattern OPEN_ONE = Pattern.compile("^abr[aie]r? (?:a |ess[ae] |est[ae] |o )?(?:ultim[ao] )?" + NOTE + "(?: (?:d[aoe]|no) (.{2,30}))?$");
    private static final Pattern SUM_UP = Pattern.compile("^(?:resum[ae]|resumir|faz um resumo d[ae]s)(?: as| os)?(?: minhas| meus)? (?:notificacoes|avisos|mensagens)$");
    private static final Pattern WATCH = Pattern.compile("^(?:me )?avis[ae](?: me)? (?:quando|se|assim que) (?:o |a )?(.{2,40}?) (?:me )?(?:mandar|enviar|responder|escrever|chamar)(?: .*)?$");
    private static final String NO_WATCH = "Eu não fico de olho nas mensagens de outros aplicativos. Para saber na hora, escolha um toque só para essa conversa: no WhatsApp, abra os dados do contato e toque em Notificações.";
    private static final Pattern PLAYING = Pattern.compile("^(?:que|qual)(?: e)?(?: o nome d| e)?(?: ?a| ?essa| ?esta)? ?(?:musica|faixa|cancao)(?: e| era)?(?: essa| esta)?(?: que)?(?: (?:ta|esta) (?:tocando|rolando))?(?: agora)?$");
    private static final Pattern REPLY = Pattern.compile("^(?:respond[ae]|responder)(?: (?:(?:a|o|para|pra|pro|ao) )*(.{2,40}?))?(?: (?:dizendo|falando|com|que diz)(?: que)?|:) (.{1,300})$");

    private static final Pattern EMAIL = Pattern.compile("^(?:mand[ae]|mandar|envi[ae]|enviar|escrev[ae]|escrever|prepar[ae]|preparar|faz|faca)(?: um)? e-? ?mail(?: (?:para|pra|pro|ao)(?: [oa])? (.{2,60}?))?(?: (?:dizendo|falando|com o texto)(?: que)? (.{1,1000}))?$");
    private static final Pattern CHAT = Pattern.compile("^(?:abr[ae] (?:o )?(whatsapp|zap|zapzap|whats|telegram)(?: business)? e )?(?:mand[ae]|mandar|envi[ae]|enviar|escrev[ae]|escrever)(?: uma| um)?(?: mensagem| recado| texto)?(?: (?:para|pra|pro)(?: [oa])? (.{2,40}?))?"
        + "(?: (?:no|pelo) (whatsapp|zap|zapzap|whats|telegram))?(?: (?:dizendo|falando)(?: que)?|:) (.{1,1000})$");
    private static final Pattern CHAT_APP_FIRST = Pattern.compile("^(?:mand[ae]|mandar|envi[ae]|enviar|escrev[ae]|escrever)(?: uma| um)?(?: mensagem| recado| texto)? (?:no|pelo) (whatsapp|zap|zapzap|whats|telegram) (?:para|pra|pro)(?: [oa])? (.{2,40}?)(?: (?:dizendo|falando)(?: que)?|:) (.{1,1000})$");
    private static final Pattern CHAT_SHORT = Pattern.compile("^abr[ae] (?:o )?(whatsapp|zap|zapzap|whats|telegram) e (?:mand[ae]|envi[ae]|escrev[ae]) (?:um |uma )?(.{1,300}) (?:para|pra|pro)(?: [oa])? (.{2,40})$");

    private static final Pattern INFO = Pattern.compile("^(?:(?:qual|que)(?: e)?(?: o)?(?: modelo d[oe])? ?(?:o )?(?:meu )?(celular|aparelho|telefone)(?: (?:e esse|eu (?:uso|tenho)))?|(?:qual|que)(?: e)?(?: a)? (versao do android|android)(?: (?:eu )?(?:uso|tenho|do celular|desse celular))?"
        + "|(?:informacoes|dados|detalhes|ficha) d[oe] (?:meu )?(celular|aparelho|telefone))$");
    private static final Pattern APPS = Pattern.compile("^(?:(?:quais|que|quantos|lista|liste|mostra|mostre)(?: sao)?(?: os)?(?: meus)? (aplicativos|apps|jogos)(?: (?:que )?(?:eu )?(?:tenho|instalados|estao instalados|tem))*(?: (?:n[oe]sse|no) celular)?)$");

    private static final String GO = "^(?:(?:agora|ai|ei) )?";
    private static final Pattern CLICK = Pattern.compile(GO + "(?:clic[ae]|clique|clicar|toqu[ae]|toca|tocar|apert[ae]|apertar|pression[ae]|selecion[ae])(?: ai| la)? (?:em|no|na|nesse|nessa)(?: (?:botao|opcao|item|icone|menu|campo|aba))?(?: (?:de|do|da))? (.{1,60})$");
    private static final Pattern TYPE = Pattern.compile(GO + "(?:digit[ae]|digitar|escrev[ae] (?:ai|aqui|no campo|nesse campo))[ :]+(.{1,500})$");
    private static final Pattern SCROLL = Pattern.compile(GO + "(?:rol[ae]|rolar|desc[ae]|descer|sob[ae]|subir|desliz[ae]|pass[ae])(?: (?:a|essa) (?:tela|pagina|lista))?(?: (?:mais )?(?:um pouco )?(?:para|pra) (baixo|cima))?(?: (?:a|essa) (?:tela|pagina|lista))?(?: mais)?$");
    private static final Pattern BACK = Pattern.compile("^(?:volta|volte|voltar)(?: uma)? (?:tela|pagina|para a (?:tela|pagina) anterior|pra (?:tela|pagina) anterior|a tela anterior)(?: anterior)?$|^aperta (?:o )?voltar$");
    private static final Pattern HOME = Pattern.compile("^(?:fech[ae]|fechar|sai|saia|sair|minimiz[ae])(?: d?[eo]?s?s?[ea]?)?(?: d?o)? ?(?:aplicativo|app|jogo)$|^(?:vai|volta|ir|voltar) (?:para|pra) (?:a )?tela inicial do celular$");
    private static final Pattern RECENT = Pattern.compile("^(?:abr[ae]|mostr[ae]|ver|ve)(?: os| meus)?(?: aplicativos| apps) (?:recentes|abertos)$|^troc[ae]r? de (?:aplicativo|app)$");
    private static final Pattern SHADE = Pattern.compile("^(?:baix[ae]|abr[ae]|mostr[ae]|pux[ae])(?: a)? (?:barra|cortina|area|painel|central) de notificacoes$");
    private static final Pattern QUICK = Pattern.compile("^(?:baix[ae]|abr[ae]|mostr[ae]|pux[ae])(?: os| as| o)? (?:ajustes|configuracoes|painel) rapid[oa]s?$");
    /** "abre as configurações e clica em bateria": the app first, then what to do in it. */
    private static final Pattern IN_APP = Pattern.compile("^(?:abr[ae]|abrir|entr[ae] n[oa])(?: o| a| as| os)?(?: app| aplicativo)? (.{2,30}?)(?:,| e| depois)+ (?=(?:clic|cliqu|toqu[ae] em|apert|rol[ae]|desc[ae]|desliz|digit|selecion))(.+)$");

    private static final Pattern CALL = Pattern.compile("^(?:atend[ae]|atender|desligu?[ae]|desligar|encerr[ae]|recus[ae]|rejeit[ae])(?: a| essa| esta)? (?:ligacao|chamada|telefonema)$");
    private static final String NO_CALLS = "Atender e desligar ligação é com você: o ELONEXT não controla chamadas. Use os botões da tela ou do fone.";

    /** Words on a button whose tap spends, sends, erases or accepts something: the owner confirms each one. */
    private static final Pattern RISKY = Pattern.compile(".*\\b(?:envi[ae]\\w*|mand\\w*|pag\\w*|compr\\w*|transfer\\w*|pix|exclu\\w*|apag\\w*|delet\\w*|remov\\w*|desinstal\\w*|instal\\w*|publi\\w*|post\\w*|confirm\\w*|aceit\\w*|concord\\w*|assin\\w*"
        + "|autoriz\\w*|permit\\w*|sair|encerr\\w*|format\\w*|redefin\\w*|limpar|bloque\\w*|denunci\\w*|lig(?:ar|ue)|chamar|finaliz\\w*|conclu\\w*|send|pay|buy|delete|remove|install|accept|agree|allow|confirm|submit|sign)\\b.*");

    public static boolean risky(String label) { return RISKY.matcher(Text.fold(label)).matches(); }

    /** {@code said} as typed or heard. */
    public static Command parse(String said) {
        String raw = said == null ? "" : said.trim().replaceAll("[?!.]+$", "").trim();
        if (raw.isEmpty() || raw.length() > 1200) return null;
        String t = DeviceCommands.polite(fold(raw));
        Matcher m;
        if ((m = CALENDAR.matcher(t)).matches()) {
            String d = firstOf(m);
            return DeviceCommands.of(Kind.CALENDAR, "range", d == null || d.equals("hoje") ? "today" : d.equals("amanha") ? "tomorrow" : "week");
        }
        if (PLAYING.matcher(t).matches()) return DeviceCommands.of(Kind.NOTICES, "action", "playing");
        if ((m = COUNT.matcher(t)).matches()) return DeviceCommands.of(Kind.NOTICES, "action", "count", "app", m.group(1));
        if (IMPORTANT.matcher(t).matches()) return DeviceCommands.of(Kind.NOTICES, "action", "important");
        if ((m = LAST.matcher(t)).matches()) return DeviceCommands.of(Kind.NOTICES, "action", "last", "app", m.group(1));
        if ((m = OPEN_ONE.matcher(t)).matches()) return DeviceCommands.of(Kind.NOTICES, "action", "open", "app", m.group(1));
        if (SUM_UP.matcher(t).matches()) return DeviceCommands.of(Kind.NOTICES, "action", "read", "messages", String.valueOf(t.endsWith("mensagens")));
        if (WATCH.matcher(t).matches()) return DeviceCommands.of(Kind.EXPLAIN, "text", NO_WATCH);
        if ((m = NOTICES.matcher(t)).matches()) return DeviceCommands.of(Kind.NOTICES, "action", "read", "app", firstOf(m), "messages", String.valueOf(t.contains("mensage") || t.contains("sms") || t.startsWith("quem")));
        if ((m = APPS.matcher(t)).matches()) return DeviceCommands.of(Kind.PHONE, "what", m.group(1).equals("jogos") ? "games" : "apps");
        if ((m = INFO.matcher(t)).matches()) return DeviceCommands.of(Kind.PHONE, "what", m.group(2) != null ? "android" : "model");
        if ((m = EMAIL.matcher(t)).matches()) return DeviceCommands.of(Kind.EMAIL, "to", asSaid(raw, m.group(1)), "text", asSaid(raw, m.group(2)));
        Command chat = chat(raw);
        if (chat != null) return chat;
        if ((m = REPLY.matcher(t)).matches()) {
            String who = m.group(1) == null || m.group(1).matches("(?:ultima |essa |a )*(?:mensagem|notificacao)|isso|ele|ela|ai") ? null : m.group(1);
            Map<String, String> a = new LinkedHashMap<>();
            if (who != null) a.put("name", asSaid(raw, who));
            a.put("text", asSaid(raw, m.group(2)));
            return new Command(Kind.REPLY, a, true);
        }
        if (CALL.matcher(t).matches()) return DeviceCommands.of(Kind.EXPLAIN, "text", NO_CALLS);
        if ((m = IN_APP.matcher(t)).matches()) {
            List<String> steps = steps(raw, m.group(2));
            if (steps != null) return touch(m.group(1).trim(), steps);
        }
        List<String> one = steps(raw, t);
        return one == null ? null : touch(null, one);
    }

    /** Text for WhatsApp or Telegram, only when one of them is named. */
    static Command chat(String raw) {
        if (raw.length() > 1200) return null;
        String t = DeviceCommands.polite(fold(raw));
        Matcher m;
        if ((m = CHAT_SHORT.matcher(t)).matches()) return chat(m.group(1), asSaid(raw, m.group(3)), asSaid(raw, m.group(2)));
        if ((m = CHAT_APP_FIRST.matcher(t)).matches()) return chat(m.group(1), asSaid(raw, m.group(2)), asSaid(raw, m.group(3)));
        if ((m = CHAT.matcher(t)).matches() && (m.group(1) != null || m.group(3) != null)) return chat(m.group(1) != null ? m.group(1) : m.group(3), asSaid(raw, m.group(2)), asSaid(raw, m.group(4)));
        return null;
    }

    private static Command chat(String app, String name, String text) {
        return DeviceCommands.of(Kind.CHAT, "app", app.startsWith("tele") ? "telegram" : "whatsapp", "name", name, "text", text);
    }

    /** One or more taps, in order ("clica em buscar e digita gatos"); null when any part is something else. */
    private static List<String> steps(String raw, String t) {
        List<String> out = new ArrayList<>();
        for (String p : t.split("(?:,| e| depois)+ (?=(?:clic|cliqu|toqu[ae] em|apert|rol[ae]|desc[ae]|desliz|digit|selecion))")) {
            String s = step(raw, p.trim());
            if (s == null) return null;
            out.add(s);
        }
        return out.size() > ScreenAgent.MAX_STEPS ? null : out;
    }

    private static String step(String raw, String p) {
        Matcher m;
        if (BACK.matcher(p).matches()) return "back:";
        if (HOME.matcher(p).matches()) return "home:";
        if (RECENT.matcher(p).matches()) return "recents:";
        if (SHADE.matcher(p).matches()) return "shade:";
        if (QUICK.matcher(p).matches()) return "quick:";
        if ((m = TYPE.matcher(p)).matches()) return "type:" + asSaid(raw, m.group(1));
        if ((m = CLICK.matcher(p)).matches()) return "click:" + asSaid(raw, m.group(1));
        // "sobe" and "desce" alone also answer other things ("sobe o volume"): the direction or the screen has to be said.
        if ((m = SCROLL.matcher(p)).matches() && (m.group(1) != null || p.contains("tela") || p.contains("pagina") || p.contains("lista")))
            return "scroll:" + ("cima".equals(m.group(1)) || m.group(1) == null && p.matches(".*\\bs[ou]b.*") ? "up" : "down");
        return null;
    }

    private static Command touch(String app, List<String> steps) {
        boolean risky = false;
        for (String s : steps) risky |= s.startsWith("click:") && risky(s.substring(6));
        Map<String, String> a = new LinkedHashMap<>();
        if (app != null) a.put("app", app);
        a.put("steps", String.join("\n", steps));
        return new Command(Kind.TOUCH, a, risky);
    }

    private static String firstOf(Matcher m) {
        for (int i = 1; i <= m.groupCount(); i++) if (m.group(i) != null) return m.group(i).trim();
        return null;
    }

    /** Same words as {@link Text#fold} for matching, keeping what separates a message from its request. */
    private static String fold(String s) { return Text.foldSameLength(s).replaceAll("[\"“”?!]", " ").replaceAll("\\s+", " ").trim(); }

    /** The words of {@code part} the way they were written ("Ana", accents, capitals); the folded words when they are not found. */
    private static String asSaid(String raw, String part) {
        if (part == null) return null;
        StringBuilder re = new StringBuilder();
        for (String w : part.split("[^a-z0-9]+")) if (!w.isEmpty()) re.append(re.length() == 0 ? "" : "[^a-z0-9]+").append(w);
        if (re.length() == 0) return part;
        String same = Text.foldSameLength(raw);
        Matcher m = Pattern.compile("(?<![a-z0-9])" + re + "(?![a-z0-9])").matcher(same);
        int a = -1, b = -1;
        while (m.find()) { a = m.start(); b = m.end(); }   // the last one: the text comes after the request
        return a < 0 || same.length() != raw.length() ? part : raw.substring(a, b).trim();
    }
}
