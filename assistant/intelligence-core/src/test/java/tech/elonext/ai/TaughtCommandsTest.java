package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Modules 76 and 77: what the owner teaches in conversation, through the real core, without a model. */
class TaughtCommandsTest {
    private final List<String> ran = new ArrayList<>();
    private final long[] now = {1_798_000_000_000L};
    private final Map<String, String> apps = new TreeMap<>();
    private Intelligence ai;

    @BeforeEach void start() {
        apps.put("Free Fire", "com.dts.freefireth"); apps.put("WhatsApp", "com.whatsapp"); apps.put("Spotify", "com.spotify.music");
        ai = open(JdbcDb.memory());
    }

    private Intelligence open(JdbcDb db) {
        Intelligence i = new Intelligence(db, () -> now[0], () -> ZoneId.of("America/Sao_Paulo"));
        i.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return apps; }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe()); return new DeviceCommands.Result(true, "Feito."); }
        });
        return i;
    }

    private Response say(String s) { now[0] += 5_000; ran.clear(); return ai.handle(Request.text(s), null); }
    private void has(Response r, String... parts) { for (String p : parts) assertTrue(r.text.contains(p), "\"" + p + "\" em: " + r); }
    private void is(Response.Route route, Response r) { assertEquals(route, r.route, r.toString()); }

    @Test void theOwnersExampleFromBeginningToEnd() {
        Response r = say("IT, quando eu falar modo jogo, abre o Free Fire e ajusta o volume");
        is(Response.Route.CLARIFY, r); has(r, "Volume em quanto?");
        assertEquals(0, ai.procedures.count(), "nada guardado antes do sim");
        r = say("40");
        is(Response.Route.CLARIFY, r); has(r, "modo jogo", "free fire", "40%", "Posso guardar?");
        assertEquals(0, ai.procedures.count());
        r = say("sim");
        is(Response.Route.RULE, r); has(r, "Aprendi", "modo jogo");
        assertTrue(ran.isEmpty(), "ensinar não executa nada");
        for (String call : Arrays.asList("modo jogo", "IT, modo jogo", "ativa o modo jogo", "liga o modo jogo", "bora modo jogo", "Modo jogo agora!", "entra no modo jogo por favor")) {
            r = say(call);
            is(Response.Route.PLAN, r);
            assertEquals(Arrays.asList("abrir free fire", "deixar o volume em 40%"), ran, call);
        }
        assertEquals("GAMER", ai.profile().name(), "o modo próprio do ELONEXT continua valendo");
        assertTrue(ai.procedures.find("modo jogo").uses == 7);
        say("modo gamer"); assertTrue(ran.isEmpty(), "o outro nome continua sendo só o modo");
    }

    @Test void answersThatDoNotFitAreAskedAgainAndAnotherRequestIsAttended() {
        say("quando eu disser hora do treino abre o Spotify e ajusta o volume");
        has(say("azul"), "Não entendi", "Volume em quanto?");
        has(say("no máximo"), "100%", "Posso guardar?");
        has(say("não"), "não guardei nada");
        assertEquals(0, ai.procedures.count());
        say("quando eu disser hora do treino abre o Spotify e ajusta o volume");
        Response r = say("abre o WhatsApp");
        assertEquals(Collections.singletonList("abrir whatsapp"), ran, r.toString());
        assertEquals(0, ai.procedures.count());
        say("quando eu disser hora do treino coloca um timer e abre o Roblox");
        has(say("25 minutos"), "roblox", "Qual é o nome dele?");
        has(say("Spotify"), "timer de 25 minutos", "abrir spotify");
        has(say("pode guardar"), "Aprendi");
    }

    @Test void onlyTheNameThenTheSteps() {
        has(say("quando eu falar hora da soneca"), "O que eu faço quando você disser \"hora da soneca\"?");
        has(say("silencia o som e coloca um timer de 20 minutos"), "Posso guardar?");
        say("isso"); say("hora da soneca");
        assertEquals(Arrays.asList("silenciar o som", "iniciar um timer de 20 minutos"), ran);
        has(say("aprende um comando novo"), "Qual frase");
        has(say("cinema"), "O que eu faço quando você disser \"cinema\"?");
        say("cancela");
        assertEquals(1, ai.procedures.count());
    }

    @Test void whatAlreadyExistsIsNotTaken() {
        for (String s : Arrays.asList("quando eu disser aumenta o volume abre o Spotify", "quando eu disser que horas são abre o Spotify", "quando eu disser sim abre o Spotify", "quando eu disser quais são minhas rotinas abre o Spotify"))
            assertEquals(0, count(say(s)), s);
        say("quando eu disser modo festa aumenta o volume");
        Response r = say("quando eu disser modo festa silencia o som");
        is(Response.Route.CLARIFY, r); has(r, "já me ensinou", "aumentar o volume", "silenciar o som");
        assertEquals(Collections.singletonList("aumenta o volume"), ai.procedures.find("modo festa").steps, "sem o sim, nada muda");
        say("não"); say("modo festa"); assertEquals(Collections.singletonList("aumentar o volume"), ran);
        say("quando eu disser modo festa silencia o som"); has(say("sim"), "Atualizei");
        say("modo festa"); assertEquals(Collections.singletonList("silenciar o som"), ran);
        assertEquals(1, ai.procedures.count());
    }
    private long count(Response r) { return ai.procedures.count(); }

    @Test void questionsAndStoriesTeachNothing() {
        for (String s : Arrays.asList("quando eu falar com meu chefe o que eu digo?", "quando eu disser modo foco, o que você faz?", "quando eu falar sobre isso ele chora")) { say(s); assertEquals(0, ai.procedures.count(), s); }
    }

    @Test void editRenameAddRemoveBackAndForget() {
        say("quando eu disser modo foco silencia o som e abre o Spotify");
        has(say("adiciona no comando modo foco: liga a lanterna"), "Posso guardar?"); say("sim");
        say("modo foco"); assertEquals(3, ran.size());
        has(say("tira a lanterna do comando modo foco"), "Tirei"); say("modo foco"); assertEquals(2, ran.size());
        has(say("volta o comando modo foco como era antes"), "lanterna");
        has(say("renomeia o comando modo foco para hora de estudar"), "hora de estudar");
        say("modo foco"); assertTrue(ran.isEmpty(), "o nome antigo não chama mais");
        say("hora de estudar"); assertEquals(3, ran.size());
        say("muda o comando hora de estudar para abre o WhatsApp"); say("pode");
        say("hora de estudar"); assertEquals(Collections.singletonList("abrir whatsapp"), ran);
        has(say("muda o comando hora de estudar para dança comigo"), "Não reconheci");
        has(say("quais comandos eu te ensinei?"), "hora de estudar", "abrir whatsapp");
        has(say("esquece o comando hora de estudar"), "Pronto");
        assertEquals(0, ai.procedures.count());
        say("hora de estudar"); assertTrue(ran.isEmpty());
        assertTrue(say("esquece o comando que não existe").text.startsWith("Não conheço"));
    }

    @Test void aCallInsideACommandIsConfirmedEveryTime() {
        Response r = say("quando eu disser emergência familiar aumenta o volume e liga para 71 99999-1234");
        has(r, "Ligar ou mandar mensagem", "Posso guardar?");
        say("sim");
        for (int i = 0; i < 2; i++) {
            r = say("emergência familiar");
            is(Response.Route.CLARIFY, r); has(r, "Confirma abrir o discador");
            assertEquals(Collections.singletonList("aumentar o volume"), ran, "a ligação espera");
            is(Response.Route.CLARIFY, say("sim")); assertTrue(ran.isEmpty(), "\"sim\" solto não liga");
            is(Response.Route.PLAN, say("confirmo")); assertEquals(1, ran.size()); assertTrue(ran.get(0).contains("discador"), ran.toString());
        }
        say("emergência familiar"); has(say("não"), "não vou");
        say("confirmo"); assertTrue(ran.isEmpty(), "a recusa encerra a confirmação");
    }

    @Test void whatOnlyADirectRequestMayDoNeverEnters() {
        for (String s : Arrays.asList("quando eu disser espião olha a minha tela", "quando eu disser espião olha isso", "quando eu disser espião apaga todos os meus dados")) { is(Response.Route.CLARIFY, say(s)); assertEquals(0, ai.procedures.count(), s); }
    }

    @Test void nicknames() {
        has(say("quando eu disser verdinho é WhatsApp"), "verdinho", "WhatsApp");
        say("abre o verdinho"); assertEquals(1, ran.size()); assertTrue(ran.get(0).contains("whatsapp"), ran.toString());
        has(say("quais apelidos você conhece"), "verdinho = whatsapp");
        has(say("esquece o apelido verdinho"), "Pronto");
        say("abre o verdinho"); assertTrue(ran.isEmpty(), ran.toString());
    }

    @Test void pausedLearningTeachesNothing() {
        ai.learning.setPaused(true);
        has(say("quando eu disser modo foco silencia o som"), "pausado");
        assertEquals(0, ai.procedures.count());
    }

    // ------------------------------------------------------------------ 77

    @Test void oneListForCommandsAndRoutinesWithSwitchTestHistoryAndNeeds() {
        say("cria a habilidade modo leitura: silencia o som e liga a lanterna");
        say("cria uma habilidade: quando a bateria ficar abaixo de 20% abaixa o volume");
        has(say("quais são minhas habilidades"), "1. ", "modo leitura", "2. ", "bateria ficar abaixo de 20%");
        has(say("testa a habilidade modo leitura"), "silenciar o som", "ligar a lanterna", "não fiz nada"); assertTrue(ran.isEmpty());
        say("desliga a habilidade modo leitura"); say("modo leitura"); assertTrue(ran.isEmpty(), "desligada não roda");
        say("liga a habilidade modo leitura"); say("modo leitura"); assertEquals(2, ran.size());
        has(say("histórico da habilidade modo leitura"), "rodou");
        has(say("que permissões a habilidade 2 usa"), "Notificações");
        say("desliga a habilidade 2"); assertFalse(ai.routines.list().get(0).active);
        apps.remove("Spotify");
        apps.put("Deezer", "deezer.android.app");
        say("quando eu disser som na caixa abre o Deezer"); apps.remove("Deezer");
        has(say("testa o comando som na caixa"), "não está instalado");
    }

    @Test void aChangedRoutineComesBackToo() {
        say("todo dia às 7h abre o Spotify");
        say("muda a rotina 1 para todo dia às 8h");
        assertTrue(ai.routines.list().get(0).describe().contains("08:00"));
        has(say("volta a rotina 1 como era antes"), "07:00");
        assertTrue(ai.routines.list().get(0).describe().contains("07:00"));
    }

    @Test void exportAndImportStayOffUntilTheOwnerTurnsThemOn() {
        say("quando eu disser modo foco silencia o som e abre o Spotify");
        say("quando eu conectar o carregador muda para o modo descanso");
        Response r = say("exporta minhas habilidades");
        String json = (String) r.action.get("json");
        Intelligence other = ai; ai = open(JdbcDb.memory());
        has(say("importa isto: " + json), "modo foco", "desligado");
        say("modo foco"); assertTrue(ran.isEmpty(), "importada não roda antes de ligar");
        assertFalse(ai.routines.list().get(0).active);
        say("liga a habilidade modo foco"); say("modo foco"); assertEquals(2, ran.size());
        has(new Response("", Response.Route.RULE, ai.importSkills(json), "", 1, null, null, null, null, 0, null), "Pulei", "já me ensinou");
        assertEquals(1, other.procedures.count());
    }

    @Test void aFileWithAnythingUnknownIsRefusedWhole() {
        String ok = "{\"type\":\"command\",\"name\":\"modo bom\",\"steps\":[\"silencia o som\"]}";
        for (String bad : Arrays.asList(
            "{\"format\":\"outro\",\"version\":1,\"skills\":[" + ok + "]}",
            "{\"format\":\"elonext-skills\",\"version\":2,\"skills\":[" + ok + "]}",
            "{\"format\":\"elonext-skills\",\"version\":1,\"code\":\"rm\",\"skills\":[" + ok + "]}",
            "{\"format\":\"elonext-skills\",\"version\":1,\"skills\":[" + ok + ",{\"type\":\"command\",\"name\":\"mau\",\"steps\":[\"rm -rf /\"]}]}",
            "{\"format\":\"elonext-skills\",\"version\":1,\"skills\":[" + ok + ",{\"type\":\"command\",\"name\":\"mau\",\"steps\":[\"olha a minha tela\"]}]}",
            "{\"format\":\"elonext-skills\",\"version\":1,\"skills\":[" + ok + ",{\"type\":\"routine\",\"trigger\":\"time:99:00:1111111\",\"steps\":[\"silencia o som\"]}]}",
            "{\"format\":\"elonext-skills\",\"version\":1,\"skills\":[" + ok + ",{\"type\":\"routine\",\"trigger\":\"charger:on\",\"steps\":[\"liga para 71 99999-1234\"]}]}",
            "{\"format\":\"elonext-skills\",\"version\":1,\"skills\":[" + ok + ",{\"type\":\"command\",\"name\":\"mau\",\"script\":\"x\",\"steps\":[\"silencia o som\"]}]}",
            "não é json", "{\"format\":")) {
            assertTrue(ai.importSkills(bad).startsWith("Não importei nada"), bad + " → " + ai.importSkills(bad));
            assertTrue(ai.skills.list().isEmpty(), bad);
        }
    }
}
