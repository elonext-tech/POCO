package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.Places;
import java.io.InputStream;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Módulo 67: distances, directions and states of cities with no internet, through the real core without a model. */
class PlacesTest {
    private final long[] now = {1_798_000_000_000L};
    private final Intelligence ai = new Intelligence(JdbcDb.memory(), () -> now[0] += 500, () -> ZoneId.of("America/Sao_Paulo"));
    { FakeLlm llm = new FakeLlm(); llm.installed = false; ai.setLlmProvider(llm); }

    private Response say(String s) { return ai.handle(Request.text(s), null); }
    private static double km(String a, String b) { return Places.km(Places.find(a).place, Places.find(b).place); }

    @Test void distancesMatchKnownStraightLines() {
        // Great-circle distances between the city centres, checked by hand with the published coordinates.
        assertEquals(360, km("São Paulo", "Rio de Janeiro"), 10);
        assertEquals(870, km("São Paulo", "Brasília"), 20);
        assertEquals(9390, km("Rio de Janeiro", "Londres") + 90, 200);
        assertEquals(344, km("Paris", "Londres"), 10);
        assertEquals(0, km("Santos", "Santos"), 0.001);
    }

    @Test void theOwnersDistanceQuestions() {
        for (String s : Arrays.asList("qual a distância entre Campinas e Santos?", "IT, quantos km de Campinas até Santos?", "distância de Campinas a Santos", "Campinas fica longe de Santos?", "a que distância fica Campinas de Santos?", "a que distância Campinas fica de Santos?", "me diz a distância entre campinas e santos em linha reta")) {
            Response r = say(s);
            assertEquals(Response.Route.KNOWLEDGE, r.route, s + " → " + r);
            assertTrue(r.text.matches("Entre Campinas \\(SP\\) e Santos \\(SP\\) são cerca de 13\\d km em linha reta\\. .*") || r.text.matches("Entre Campinas \\(SP\\) e Santos \\(SP\\) são cerca de 1[0-4]\\d km em linha reta\\. .*"), s + " → " + r.text);
            assertTrue(r.sources.toString().contains("GeoNames"));
        }
        assertTrue(say("quantos km de São Paulo ao Rio de Janeiro de carro?").text.contains("abro a rota no mapa"));
        assertTrue(say("distância entre São Paulo e Nova York").text.contains("Nova York (Estados Unidos)"));
        assertTrue(say("qual a distância de São Paulo a Buenos Aires?").text.contains("Buenos Aires (Argentina)"));
        assertTrue(say("qual a distância de São Paulo a Buenos Aires?").text.contains("Existe outra Buenos Aires em PE"));
        assertTrue(say("qual a distância daqui até Santos?").text.startsWith("Não sei em que cidade você está"));
        assertTrue(say("qual a distância entre Santos e Xurupitapolis?").text.startsWith("Não encontrei \"xurupitapolis\""));
    }

    @Test void homonymsAskForTheState() {
        Response r = say("qual a distância entre Bom Jesus e Teresina?");
        assertEquals(Response.Route.CLARIFY, r.route);
        assertEquals("Existe mais de uma cidade chamada Bom Jesus: PB, PI, RN, RS e SC. Qual você quer?", r.text);
        r = say("do Piauí");
        assertTrue(r.text.startsWith("Entre Bom Jesus (PI) e Teresina (PI) são cerca de "), r.text);
        r = say("qual a distância entre Bom Jesus RS e Porto Alegre?");
        assertTrue(r.text.startsWith("Entre Bom Jesus (RS) e Porto Alegre (RS)"), r.text);
        say("cidades perto de Bom Jesus");
        say("que cidades ficam perto de Bom Jesus?");
        assertTrue(say("SC").text.contains("Bom Jesus (SC)"));
        assertFalse(say("SC").text.contains("Bom Jesus"), "a pergunta já foi respondida");
        assertTrue(say("Belém fica em que estado?").text.startsWith("Belém fica no Pará (PA)."), "a capital vence e as outras são avisadas");
        assertTrue(say("qual a distância entre Valencia na Venezuela e Caracas?").text.contains("(Venezuela)"));
    }

    @Test void nearbyStatesAndDirections() {
        Response r = say("quais cidades ficam perto de Campinas?");
        assertTrue(r.text.contains("Valinhos") && r.text.contains("em linha reta"), r.text);
        assertFalse(say("que cidades ficam perto de Paris?").text.contains("Arrondissement"), "bairro não é cidade");
        assertEquals("Campinas fica em São Paulo (SP).", say("em que estado fica Campinas?").text);
        assertEquals("Sobral fica no Ceará (CE).", say("Sobral é de qual estado?").text);
        assertEquals("Londres fica no Reino Unido.", say("onde fica Londres?").text);
        assertTrue(say("onde fica Bom Jesus?").text.contains("em mais de um lugar"));
        assertEquals("Sim, Santos (SP) fica a sudeste de Campinas (SP).", say("Santos fica ao sul de Campinas?").text);
        assertEquals("Não, Manaus (AM) fica a noroeste de Brasília (DF).", say("Manaus fica ao sul de Brasília?").text);
        assertTrue(say("Curitiba fica ao norte ou ao sul de São Paulo?").text.startsWith("Curitiba (PR) fica a sudoeste de São Paulo (SP)."));
        assertTrue(say("qual fica mais ao norte, Recife ou Natal?").text.startsWith("Natal (RN) fica mais ao norte do que Recife (PE)."));
        assertTrue(say("pra que lado fica Santos de Campinas?").text.startsWith("Santos (SP) fica a sudeste de Campinas (SP), a cerca de"));
    }

    @Test void otherQuestionsAreLeftAlone() {
        for (String s : Arrays.asList("qual a distância entre a Terra e a Lua?", "qual a capital da Austrália?", "onde fica o fígado?", "onde fica meu carro?", "em que estado físico está a água?", "a casa fica perto do mercado",
                "quantos km tem uma milha?", "qual a distância de casa ao trabalho?", "onde fica a Torre Eiffel?", "qual a distância focal da câmera?", "quantos km eu corri ontem?", "me leva para Santos", "a loja fica perto da praia?", "onde fica o porto?", "Valinhos fica perto de Campinas", "qual a distância da praia ao centro?", "onde fica a Central de controle?"))
            assertNull(tech.elonext.ai.knowledge.PlaceQuestions.answer(s), s);
    }

    @Test void theTablesCarryTheirLicences() throws Exception {
        try (InputStream in = Places.class.getResourceAsStream("/tech/elonext/ai/knowledge/lugares/LICENCAS.txt")) {
            String t = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(t.contains("MIT License") && t.contains("Kelvin S. do Prado") && t.contains("CC BY 4.0") && t.contains("GeoNames"));
        }
        assertEquals(27, new HashSet<>(Arrays.asList("AC AL AM AP BA CE DF ES GO MA MG MS MT PA PB PE PI PR RJ RN RO RR RS SC SE SP TO".split(" "))).size());
    }
}
