package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.agent.DeviceCommands.Kind;
import tech.elonext.ai.core.*;
import tech.elonext.ai.security.DataEraser;

/** 0.13.0: agenda, notificações, tela de outros aplicativos, notas, tarefas, resumo do dia e aplicativos por função. */
class PhoneWordsTest {
    static final class Phone implements DeviceCommands.Executor {
        final List<String> ran = new ArrayList<>();
        final Set<Kind> missing = EnumSet.noneOf(Kind.class);
        String said = "ok";
        String[] target = {"k1", "Ana Paula", "WhatsApp"};
        @Override public Map<String, String> launchableApps() {
            Map<String, String> m = new TreeMap<>();
            m.put("Free Fire", "ff"); m.put("WhatsApp", "wa"); m.put("YouTube", "yt"); m.put("Nubank", "nu"); m.put("Itaú", "it"); m.put("Instagram", "ig");
            return m;
        }
        @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.kind + " " + new TreeMap<>(c.args) + (pkg == null ? "" : " " + pkg)); return new DeviceCommands.Result(true, said); }
        boolean file;   // the build installed from a file: no notification reading, no touching other apps
        @Override public String unavailable(Kind k) { return file && (k == Kind.REPLY || k == Kind.TOUCH || k == Kind.NOTICES) ? "não tem" : null; }
        @Override public String unavailable(DeviceCommands.Command c) { return "home:".equals(c.arg("steps")) ? null : unavailable(c.kind); }
        @Override public String missing(Kind k) { return missing.contains(k) ? "falta permissão" : null; }
        @Override public String[] replyTarget(String name) { return name == null || name.equalsIgnoreCase("ana") ? target : null; }
    }

    final AtomicLong now = new AtomicLong(1_800_000_000_000L);
    final Phone fx = new Phone();
    final JdbcDb db = JdbcDb.memory();
    final Intelligence ai = new Intelligence(db, now::get, () -> ZoneId.of("America/Sao_Paulo"));
    { ai.setDeviceExecutor(fx); }
    Response say(String s) { now.addAndGet(200_000); return ai.handle(Request.text(s), null); }
    String ran(String s) { fx.ran.clear(); String t = say(s).text; return fx.ran.isEmpty() ? "nada: " + t : String.join("; ", fx.ran); }

    @Test void withoutTheSpecialAccessesTheRequestTakesAndroidsOwnWay() {
        fx.file = true;
        assertEquals("CHAT {app=whatsapp, name=Ana, text=Já estou indo}", ran("responde a Ana dizendo Já estou indo"), "o texto pronto no aplicativo, e o envio é do dono");
        assertEquals("OPEN_APP {app=whatsapp} wa", ran("abre o WhatsApp e clica em conversas"));
        assertTrue(say("abre o WhatsApp e clica em conversas").text.contains("O toque dentro dele fica com você"));
        assertEquals("TOUCH {steps=home:}", ran("fecha o aplicativo"), "a tela inicial abre por um pedido comum do Android");
        assertTrue(ran("rola a tela para baixo").startsWith("nada: não tem"), "sem caminho oficial, diz que não tem");
        assertTrue(ran("lê minhas notificações").startsWith("nada: não tem"));
    }

    @Test void readsCalendarNotificationsAndPhone() {
        assertEquals("CALENDAR {range=today}", ran("o que eu tenho na agenda hoje"));
        assertEquals("CALENDAR {range=tomorrow}", ran("quais são meus compromissos amanhã?"));
        assertEquals("CALENDAR {range=week}", ran("tenho algum compromisso essa semana"));
        assertEquals("NOTICES {action=playing}", ran("Que música é essa?"));
        assertEquals("NOTICES {action=read, messages=true}", ran("quem me mandou mensagem"));
        assertEquals("NOTICES {action=read, app=instagram, messages=false}", ran("lê as notificações do Instagram"));
        assertEquals("PHONE {what=model}", ran("qual é o meu celular"));
        assertEquals("PHONE {what=games}", ran("quais jogos eu tenho"));
    }

    @Test void whatWasReadFromThePhoneIsNotKeptInTheHistory() {
        fx.said = "Ana Paula: chego às 8";
        assertEquals(fx.said, say("lê minhas notificações").text);
        say("o que eu tenho na agenda hoje"); say("resumo do dia");
        assertEquals(0, db.count("SELECT COUNT(*) FROM messages WHERE text LIKE '%chego às 8%'"));
        assertEquals(3, db.count("SELECT COUNT(*) FROM messages WHERE text LIKE 'Li na hora%'"));
    }

    @Test void answersAMessageOnlyAfterTheConfirmationThatNamesThePerson() {
        Response r = say("responde a Ana dizendo Já estou indo, Zé");
        assertTrue(fx.ran.isEmpty());
        assertTrue(r.text.contains("Ana Paula") && r.text.contains("WhatsApp") && r.text.contains("Já estou indo, Zé"), r.text);
        now.addAndGet(-190_000);
        assertEquals("REPLY {app=WhatsApp, key=k1, name=Ana Paula, text=Já estou indo, Zé}", ran("confirmo"));
        assertTrue(say("responde o Pedro dizendo oi").text.startsWith("Não achei mensagem de Pedro"));
        fx.missing.add(Kind.REPLY);
        assertTrue(ran("responde a Ana dizendo oi").startsWith("REPLY"), "sem o acesso, o próprio pedido leva à tela de permissão");
    }

    @Test void writesInTheChatAndEmailWithoutSending() {
        assertEquals("CHAT {app=whatsapp, name=Ana, text=oi}", ran("abre o whatsapp e manda oi pra Ana"));
        assertEquals("CHAT {app=telegram, name=João, text=Chego às 8}", ran("manda mensagem para o João no telegram dizendo Chego às 8"));
        assertEquals("EMAIL {text=Segue o relatório, to=João}", ran("escreve um email para o João dizendo Segue o relatório"));
    }

    @Test void touchesTheScreenAndConfirmsWhatCannotBeUndone() {
        assertEquals("TOUCH {app=youtube, steps=click:Buscar\ntype:Gatos fofos} yt", ran("abre o YouTube, clica em Buscar e digita Gatos fofos"));
        assertEquals("TOUCH {app=configuracoes, steps=click:Bateria} role:settings", ran("abre as configurações e clica em Bateria"));
        assertEquals("TOUCH {steps=scroll:down}", ran("rola a tela para baixo"));
        assertEquals("TOUCH {steps=type:bom dia}", ran("digita bom dia"));
        assertEquals("TOUCH {steps=recents:}", ran("abre os aplicativos recentes"));
        for (String s : Arrays.asList("clica em Enviar", "clica em Comprar agora", "clica em Excluir conta", "clica em Pagar com Pix", "clica em Aceitar")) assertTrue(ran(s).startsWith("nada: Confirma tocar"), s);
        assertFalse(PhoneWords.risky("Buscar") || PhoneWords.risky("Configurações") || PhoneWords.risky("Continuar") || PhoneWords.risky("Biblioteca"));
        for (String s : Arrays.asList("sobe o volume", "toca uma música", "abre o Free Fire", "volta a música", "escreve um poema sobre o mar", "manda ver"))
            assertFalse(ran(s).startsWith("TOUCH"), s);
    }

    @Test void opensByRoleOnAnyMaker() {
        assertEquals("OPEN_APP {app=discador} role:dialer", ran("abre o discador"));
        assertEquals("OPEN_APP {app=calculadora} role:calculator", ran("abre a calculadora"));
        assertTrue(ran("abre o banco").contains("Qual deles?"));
        now.addAndGet(-190_000);
        assertEquals("OPEN_APP {app=Nubank} nu", ran("o Nubank"));
        assertTrue(ran("abre o aplicativo zebra").startsWith("nada: Não encontrei"));
    }

    @Test void learnsWhatTheOwnerCallsAnApp() {
        assertTrue(say("joguinho é o Free Fire").text.startsWith("Aprendi"));
        assertTrue(ran("abre o joguinho").endsWith("ff"));
        say("quando eu falar treino abre o Free Fire");
        assertTrue(ran("abre o treino").endsWith("ff"));
        assertFalse(say("Paris é a capital da França").text.startsWith("Aprendi"));
        assertFalse(say("abre o Instagram e o Free Fire").text.startsWith("Aprendi"));
    }

    @Test void keepsNotesListsAndTasksAndErasesThem() {
        assertEquals("Anotado: comprar Pão.", say("anota aí: comprar Pão").text);
        assertTrue(say("minhas anotações").text.contains("comprar Pão"));
        assertTrue(say("anota aí minha senha é 1234").text.contains("não guardo"));
        assertEquals("Coloquei leite e Ovos na lista de compras.", say("adiciona leite e Ovos na lista de compras").text);
        assertEquals("Tirei leite da lista de compras.", say("tira leite da lista de compras").text);
        assertEquals("Lista de compras:\n• Ovos", say("o que tem na lista de compras").text);
        say("cria uma tarefa: pagar a conta de luz");
        String day = say("resumo do dia").text;
        assertTrue(day.contains("pagar a conta de luz") && day.contains("Lista de compras: 1 item") && fx.ran.contains("CALENDAR {range=today}"), day);
        assertTrue(say("concluí a tarefa conta de luz").text.startsWith("Tarefa concluída"));
        assertEquals("Você não tem tarefas abertas. Diga \"cria uma tarefa\" e o que é.", say("minhas tarefas").text);
        assertTrue(new tech.elonext.ai.memory.Backup(ai).exportJson().contains("Ovos"));
        DataEraser.eraseAll(db);
        assertEquals(0, db.count("SELECT COUNT(*) FROM notes"));
    }

    @Test void changesTheNameAndTellsTheApp() {
        List<String> told = new ArrayList<>();
        ai.setRenamed(told::add);
        assertTrue(say("seu nome agora é Fênix").text.startsWith("Pronto, agora eu sou Fênix"));
        assertEquals(Collections.singletonList("Fênix"), told);
        assertEquals("Fênix", ai.personality().assistantName);
        say("seu nome é bonito");
        assertEquals(1, told.size());
    }

    @Test void alarmAsPeopleSayAndGameMode() {
        assertEquals("ALARM {hour=6, minute=30}", ran("acorda eu às 6 e meia"));
        assertEquals("OPEN_APP {app=free fire} ff", ran("abre o Free Fire e deixa no modo jogo"));
        assertTrue(ran("fecha o Free Fire").contains("não deixa um aplicativo fechar"));
    }

    // ---- notifications, calendar, maker

    static Notices.Item n(String key, String app, String pkg, String who, String text, long at) { return new Notices.Item(key, app, pkg, who, text, at, true, true); }

    @Test void hidesCodesAndBanksAndNeverGuessesThePerson() {
        List<Notices.Item> l = Arrays.asList(n("1", "WhatsApp", "com.whatsapp", "Ana Paula", "Chega que horas?", 3), n("2", "Mensagens", "sms", "Loja", "Seu código é 493021", 2),
            n("3", "Nubank", "com.nu.production", "Pix recebido", "R$ 200", 1));
        String t = Notices.describe(l, null, false);
        assertTrue(t.contains("Ana Paula: Chega que horas?") && !t.contains("493021") && !t.contains("200"), t);
        assertEquals("1", Notices.toReply(l, "ana").key);
        assertEquals("1", Notices.toReply(l, null).key);
        assertNull(Notices.toReply(Arrays.asList(l.get(0), n("4", "WhatsApp", "com.whatsapp", "Ana Maria", "oi", 9)), "Ana"), "duas Anas");
        assertTrue(Notices.describe(l, "zap", true).startsWith("Uma mensagem nova:"));
        assertEquals("Nenhuma notificação de telegram na barra agora.", Notices.describe(l, "telegram", false));
    }

    @Test void agendaKeepsAllDayEventsInTheirDay() {
        ZonedDateTime at = ZonedDateTime.of(2026, 12, 27, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo"));
        long utcToday = LocalDate.of(2026, 12, 27).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), day = 86_400_000L;
        long ten = at.toInstant().toEpochMilli(), hour = 3_600_000L;
        List<Agenda.Event> l = Arrays.asList(new Agenda.Event("Dentista", "Centro", ten + 5 * hour, ten + 6 * hour, false), new Agenda.Event("Aniversário", null, utcToday, utcToday + day, true),
            new Agenda.Event("Amanhã inteiro", null, utcToday + day, utcToday + 2 * day, true), new Agenda.Event("Treino", null, ten + 13 * hour, ten + 14 * hour, false),
            new Agenda.Event("Viagem", null, ten + 13 * hour, ten + 30 * hour, false));
        assertEquals("Agenda, hoje:\n• o dia todo Aniversário\n• 15:00 Dentista (Centro)\n• 23:00 Treino\n• 23:00 Viagem", Agenda.describe(l, "today", at));
        assertEquals("Agenda, amanhã:\n• desde 27/12 Viagem\n• o dia todo Amanhã inteiro", Agenda.describe(l, "tomorrow", at), "o que acabou à meia-noite não é de amanhã");
        assertEquals("Agenda: nada marcado hoje.", Agenda.describe(Collections.emptyList(), "today", at));
    }

    @Test void unknownMakerGetsThePlainAndroidPath() {
        assertEquals(PhoneMaker.XIAOMI, PhoneMaker.of("Xiaomi", "POCO"));
        assertEquals(PhoneMaker.SAMSUNG, PhoneMaker.of("samsung", "samsung"));
        assertEquals(PhoneMaker.OPPO, PhoneMaker.of("OnePlus", "OnePlus"));
        for (String[] b : new String[][] {{"Google", "google"}, {"Positivo", "Positivo"}, {null, null}, {"", ""}}) assertEquals(PhoneMaker.GENERIC, PhoneMaker.of(b[0], b[1]));
        for (PhoneMaker m : PhoneMaker.values()) assertFalse(m.guide().isEmpty() || m.system.isEmpty());
    }

    /** Sentences as the recognizer wrote them from speech (SpokenCommandsIT). */
    @Test void understandsWhatTheRecognizerWrites() {
        assertEquals("STATUS {what=battery}", ran("quanto tem de bateria?"));
        assertEquals("TIMER {seconds=300}", ran("bota um time de 5 minutos."));
        assertEquals("NOTICES {action=playing}", ran("que música era essa?"));
        assertEquals("MEDIA_SEARCH {app=spotify, play=true, query=de avan}", ran("toca de Avanos Potifei."));
        assertEquals(ran("quem me mandou mensagem"), ran("quem me mandou uma mensagem?"));
        assertTrue(ran("quem me mandou uma mensagem?").startsWith("NOTICES"));
        assertTrue(ran("monta um time de futebol").startsWith("nada"));
    }

    @Test void codesPasswordsAndBanksAreNeverReadOutHoweverTheyAreWritten() {
        for (String[] a : new String[][] {{"28000", "Use 482913 para entrar no iFood"}, {"29000", "iFood: 482913. Não compartilhe com ninguém"}, {"G", "Your login: 482-913. Don't share it"}, {"Loja", "482 913"},
                {"Ana", "Seu código\né 482913"}, {"João", "minha senha é flamengo"}, {"Itaú", "Compra aprovada de R$ 89,90 no cartão final 1234"}, {"27700", "BRADESCO: Pix recebido R$ 200,00"}, {"Banco do Brasil", "Saldo da sua conta: R$ 1.200"}})
            assertTrue(Notices.secret(n("1", "Mensagens", "com.google.android.apps.messaging", a[0], a[1], 1)), a[1]);
        assertTrue(Notices.secret(n("1", "BB", "br.com.bb.android", "", "Transferência recebida", 1)));
        for (String t : new String[] {"chego 19h, compra 2 pães no banco da praça", "me liga no 99999-1234 para confirmar", "te espero até 10:30", "me passa a chave pix", "o jogo é às 21h"})
            assertFalse(Notices.secret(n("1", "WhatsApp", "com.whatsapp", "Ana", t, 1)), t);
    }
}
