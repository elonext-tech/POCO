package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Loosely said phone requests, end to end in the assistant without a model. Every sentence here was written for this test. */
class LooseCommandsTest {
    private final List<String> ran = new ArrayList<>();
    private Response last;

    private String say(String text) {
        try {
            ZonedDateTime at = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo"));
            Intelligence ai = new Intelligence(JdbcDb.memory(), () -> at.toInstant().toEpochMilli(), at::getZone);
            FakeLlm llm = new FakeLlm();
            llm.installed = false;
            ai.setLlmProvider(llm);
            ai.setDevice(() -> new DeviceSnapshot(7680, 4000, false, 0, 80, false, false, false, 8, 216));
            ai.setDeviceExecutor(new DeviceCommands.Executor() {
                @Override public Map<String, String> launchableApps() {
                    Map<String, String> m = new TreeMap<>();
                    for (String a : new String[] {"WhatsApp", "Free Fire", "Instagram", "YouTube", "Spotify", "TikTok", "Nubank", "Netflix", "Banco do Brasil", "Banco Inter"}) m.put(a, "p." + a);
                    return m;
                }
                @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.describe() + (pkg == null ? "" : " " + pkg)); return new DeviceCommands.Result(true, "Feito."); }
            });
            ran.clear();
            last = ai.handle(Request.text(text), null);
            return ran.isEmpty() ? "" : String.join("; ", ran);
        } catch (Exception e) { throw new AssertionError(text, e); }
    }

    private static final String[][] RUNS = {
        // apps: verbs, nicknames, courtesy, reason before or after, wake word
        {"jarvis bota o tiktok aí pra eu relaxar", "p.TikTok"}, {"ELONEXT, puxa o spotify rapidinho", "p.Spotify"}, {"it, entra no nubank pfv", "p.Nubank"},
        {"javis será que você pode abrir o netflix pra gente?", "p.Netflix"}, {"tô entediado, bota a netflix", "p.Netflix"},
        {"partiu ff", "p.Free Fire"}, {"bora jogar uma partida de free fire", "p.Free Fire"}, {"vamos de free fire parça", "p.Free Fire"}, {"quero mexer no tiktok", "p.TikTok"},
        {"deixa eu dar uma olhada no insta", "p.Instagram"}, {"quero responder minha tia no zap, abre aí", "p.WhatsApp"}, {"manda abrir o spotify mano", "p.Spotify"}, {"abre o nubank que eu preciso pagar um boleto", "p.Nubank"},
        {"dá pra abrir o zap por favor", "p.WhatsApp"}, {"quero que você abra o youtube", "p.YouTube"}, {"abre o tiktok msm mano", "p.TikTok"}, {"me leva pro instagram", "p.Instagram"}, {"quero assistir uma série na netflix", "p.Netflix"},
        // torch
        {"tá um breu aqui, liga o flash", "ligar a lanterna"}, {"acende a lanterninha pra mim vei", "ligar a lanterna"}, {"jarvis acende a luz do celular que faltou energia", "ligar a lanterna"}, {"não tô enxergando nada, acende a lanterna", "ligar a lanterna"},
        {"desliga o flash já, obrigado", "desligar a lanterna"}, {"pode apagar a lanterna que já voltou a luz", "desligar a lanterna"}, {"acabou a energia acende a lanterna", "ligar a lanterna"},
        // volume
        {"não tô ouvindo nada", "aumentar o volume"}, {"o som tá muito baixo", "aumentar o volume"}, {"sobe um pouco o volume aí mano", "aumentar o volume"}, {"diminui o barulho que o neném dormiu", "diminuir o volume"},
        {"abaixa a música, tô no trabalho", "diminuir o volume"}, {"coloca o som no máximo parça", "volume em 100%"}, {"deixa o volume em uns 30%", "volume em 30%"}, {"bota o celular no silencioso que vou entrar em reunião", "silenciar o som"},
        {"tira o som aí", "silenciar"}, {"zera o som pfv", "volume em 0%"}, {"bota o volume na metade aí", "volume em 50%"},
        // alarm and timer
        {"me acorda amanhã às 5 e meia pfv", "alarme para 5:30"}, {"põe um despertador pras 8h45", "alarme para 8:45"}, {"alarme às 18:20 pra buscar o Léo", "alarme para 18:20"}, {"preciso acordar 6h, bota o alarme", "alarme para 6:00"},
        {"quero acordar às sete da manhã amanhã", "alarme para 7:00"}, {"marca um alarme 15 pras 9 aí", "alarme para 8:45"}, {"coloca o despertador meio dia e meia", "alarme para 12:30"}, {"bota um alarme pro remédio às 9 da noite", "alarme para 21:00"},
        {"conta 3 minutos pro ovo", "timer de 3 minutos"}, {"bota um timer de uma hora e meia", "timer de 90 minutos"}, {"cronometra 45 segundos aí", "timer de 45 segundos"}, {"coloca 20 minutos no timer que o bolo tá no forno", "timer de 20 minutos"},
        {"inicia uma contagem regressiva de 5 min", "timer de 5 minutos"}, {"bota pra despertar 6:15", "alarme para 6:15"}, {"rota mais rápida pro centro", "rota para centro"}, {"põe no último volume", "volume em 100%"}, {"me acorda daqui a meia hora", "timer de 30 minutos"},
        // camera
        {"tira uma selfie minha aí", "câmera"}, {"vamos tirar umas fotos", "câmera"}, {"abre a câmera rápido que o gato tá fazendo graça", "câmera"}, {"quero bater uma foto disso", "câmera"},
        // routes
        {"bota o waze pro aeroporto", "rota para aeroporto"}, {"me mostra o caminho até a rodoviária de Campinas", "rota para rodoviária de Campinas"}, {"me leva pro mercado mais perto mano", "rota para mercado mais perto"},
        {"liga o gps pra casa da vó", "rota para casa da vó"}, {"como chego na Avenida Paulista? abre o mapa pra mim", "rota para Avenida Paulista"},
        // music
        {"solta a playlist dj", "continuar a música"}, {"dá o play aí", "continuar a música"}, {"bota um som pra gente", "continuar a música"}, {"dá uma pausa no vídeo", "pausar a música"}, {"para a música que o chefe chegou", "pausar a música"},
        {"passa pra próxima música vei", "próxima faixa"}, {"passa para a próxima canção, essa eu não gosto", "próxima faixa"}, {"pula essa música, não curto não", "próxima faixa"}, {"pula essa música que é chata", "próxima faixa"}, {"toca a anterior", "faixa anterior"},
    };

    @Test void understandsRequestsSaidLoosely() {
        List<String> wrong = new ArrayList<>();
        for (String[] c : RUNS) {
            String got = say(c[0]);

            if (ran.size() != 1 || !got.toLowerCase(Locale.ROOT).contains(c[1].toLowerCase(Locale.ROOT))) wrong.add(c[0] + " → [" + got + "] " + last.text);
        }
        assertEquals(Collections.emptyList(), wrong);
    }

    /** Questions, reports, refusals, conditions, notes, quoted words, other people's things: nothing runs. */
    private static final String[] NOTHING = {
        "como abre o instagram em dois celulares?", "o que é o flash de uma câmera?", "por que a lanterna gasta tanta bateria?", "quem criou o free fire?", "qual a diferença entre alarme e despertador?", "onde fica o volume no celular?",
        "quanto tempo leva pra abrir o spotify?", "o que significa partiu?", "quando lançou o youtube?", "como funciona o cronômetro regressivo?", "o whatsapp abre em tablet?", "a lanterna estraga a câmera?",
        "ontem eu abri o tiktok e travou", "minha irmã abriu o insta de madrugada", "eu liguei a lanterna ontem à noite", "ele aumentou o volume sem querer", "coloquei o alarme às 7 e não tocou", "tirei uma foto linda ontem", "fui pro shopping pelo gps", "abri o netflix e não tinha nada", "meu tio liga a lanterna toda noite", "já botei o despertador",
        "não abre o insta", "não liga a lanterna", "nunca abra o whatsapp", "não aumenta o volume", "não quero abrir o free fire", "abre o youtube não", "não precisa ligar a lanterna", "não me acorda às 6", "não toca música", "não tira foto", "jarvis não abre o zap", "mano, não bota o tiktok",
        "se eu abrir o whatsapp gasta internet?", "se chover liga a lanterna", "se der 8 horas abre o zap", "abre o insta quando eu chegar em casa", "caso acabe a luz liga a lanterna", "abre o spotify depois do almoço", "abre o tiktok amanhã", "abre o youtube mais tarde", "liga a lanterna às 20h",
        "me lembra de abrir o whatsapp do trabalho", "anota abrir o nubank e pagar a fatura", "me lembra de ligar a lanterna", "lembra de botar o despertador", "me lembre de tirar foto da obra",
        "ele me disse abre o whatsapp", "minha mãe falou pra eu ligar a lanterna", "traduz abre o youtube pro inglês", "escreve \"abre o whatsapp\" num papel", "o que quer dizer “liga a lanterna”?", "a frase abre o insta tá certa?", "ensina minha vó a abrir o youtube", "ele falou: abre o zap", "explica como ligar a lanterna",
        "abre o insta do meu primo", "abre o whatsapp de outro celular", "aumenta o volume da tv", "liga a lanterna do carro", "apaga a luz da sala do vizinho", "o som do vizinho tá muito alto", "tira uma foto da minha tela", "bota o whatsapp pra atualizar", "chama o joão no zap", "chama a Ana no whatsapp",
        "liga pra minha mãe aí mano", "manda um oi pro Pedro no zap rapidão", "compartilha isso com a galera aí", "quero mandar mensagem no zap pra Ana", "liga pro 190 aí",
        "quero um celular com lanterna boa", "vamos falar sobre o youtube", "bota fé que o insta caiu?", "chama atenção o tiktok", "minha febre tá muito alta", "conta uma história de 10 minutos", "conta 5 piadas", "conta até 10", "faz 10 minutos que ele saiu", "marca 10 pontos pro time",
        "me leva a sério", "como chego no mestre no free fire", "o caminho pro sucesso é longo", "me dá uma luz sobre isso", "acende a luz", "abre a porta", "dá um tempo", "baixa a música do Djavan", "para de graça", "queria abrir o whatsapp mas tá sem internet", "era pra abrir o whatsapp",
        "abre o whatsapp ou o instagram", "tô pensando em abrir o nubank", "abre o insta, mentira", "desliga o celular", "abre o whatsapp, manda oi pra Ana", "abre o nubank, faz um pix de 50 pro João", "me leva no colo", "liga o alarme da casa às 7", "conta 10 minutos da sua vida", "som alto incomoda", "bota o alarme", "abre o insta, bota o alarme", "marca 2 horas de estudo", "abre o whatsapp? não, obrigado", "quero ver quem me bloqueou no whatsapp", "quero ver se o insta voltou", "imagina que você abre o whatsapp", "toda vez que eu falar bom dia abre o zap né",
    };

    @Test void runsNothingWhenItIsNotARequest() {
        List<String> wrong = new ArrayList<>();
        for (String s : NOTHING) { String got = say(s); if (!got.isEmpty()) wrong.add(s + " → " + got); }
        assertEquals(Collections.emptyList(), wrong);
        assertTrue(NOTHING.length >= 60);
    }

    @Test void anUnclearTargetIsAsked() {
        assertEquals("", say("acende a luz aí mano"));
        assertEquals(Response.Route.CLARIFY, last.route, last.text);
        assertTrue(last.text.contains("lanterna"), last.text);
        assertEquals("", say("abre o banco aí pfv"));
        assertEquals(Response.Route.CLARIFY, last.route, last.text);
        assertTrue(last.text.contains("Banco Inter") && last.text.contains("Banco do Brasil"), last.text);
    }

    /** Android's clock only takes the next time an hour comes round: at 10:00, "amanhã às 14h" would ring today. */
    @Test void anAlarmForTheWrongDayIsExplained() {
        assertEquals("", say("me acorda amanhã às 14h"));
        assertTrue(last.text.contains("ainda é hoje"), last.text);
        assertEquals("", say("bota um alarme hoje às 8 da manhã"));
        assertTrue(last.text.contains("já passou"), last.text);
    }
}
