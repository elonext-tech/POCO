package tech.elonext.ai.nexus;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import tech.elonext.ai.voice.EarLadder;
import tech.elonext.nexus.NexusClient;

import java.net.InetSocketAddress;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class NexusEarTest {
    private HttpServer server;
    private final List<byte[]> bodies = Collections.synchronizedList(new ArrayList<>());
    private final List<String> heads = Collections.synchronizedList(new ArrayList<>());
    private volatile int status = 200; private volatile String token = "nx_teste";
    private volatile String refusal = "{}", proof;
    private boolean allowed = true, toUs = true;
    private NexusClient client; private EarLadder ladder; private NexusEar ear;

    @BeforeEach void up() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> { try {
            heads.add(x.getRequestMethod() + " " + x.getRequestURI().getPath() + " " + x.getRequestHeaders().getFirst("Content-Type") + " " + x.getRequestHeaders().getFirst("X-Elonext-Voice-Consent"));
            proof = x.getRequestHeaders().getFirst("X-Firebase-AppCheck");
            bodies.add(x.getRequestBody().readAllBytes());
            byte[] b = (status == 200 ? "{\"text\":\" que horas são \"}" : refusal).getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(status, b.length); x.getResponseBody().write(b);
        } finally { x.close(); } });
        server.start();
        client = new NexusClient("http://127.0.0.1:" + server.getAddress().getPort(), new NexusClient.TokenStore() {
            @Override public String load() { return token; } @Override public void save(String t) { token = t; } }, null, System::currentTimeMillis);
        ear = new NexusEar(() -> client, () -> allowed);
        ladder = new EarLadder(() -> toUs, System::currentTimeMillis, ear);
    }
    @AfterEach void down() { ladder.close(); server.stop(0); }

    @Test void sendsOneWavAndReadsTheText() {
        float[] pcm = new float[16000]; pcm[3] = 0.5f;
        assertEquals("que horas são", ladder.transcribe(pcm, 16000));
        assertEquals("POST /v1/transcribe audio/wav 1", heads.get(0));
        ByteBuffer w = ByteBuffer.wrap(bodies.get(0)).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(44 + 32000, w.capacity());
        assertEquals(1, w.getShort(22)); assertEquals(16000, w.getInt(24)); assertEquals(16, w.getShort(34));
        assertEquals(16384, w.getShort(44 + 6));
    }

    @Test void nothingLeavesWithoutThePermissionTheAccountOrTheCall() {
        allowed = false; ladder.transcribe(new float[1600], 16000);
        assertEquals("a voz pela NEXUS está desligada", ladder.trouble());
        allowed = true; toUs = false; ladder.transcribe(new float[1600], 16000);
        toUs = true; token = null; ladder.transcribe(new float[1600], 16000);
        assertEquals("o aplicativo não está conectado à NEXUS", ladder.trouble());
        assertTrue(heads.isEmpty());
    }

    @Test void moreThanFifteenSecondsIsNotSent() {
        ladder.transcribe(new float[17 * 16000], 16000);
        assertTrue(ladder.trouble().contains("15 segundos"));
        assertTrue(heads.isEmpty());
        assertEquals("que horas são", ladder.transcribe(new float[15 * 16000 + 4000], 16000), "a sobra de silêncio é cortada");
        assertEquals(44 + 15 * 32000, bodies.get(0).length);
    }

    @Test void aCentralThatDoesNotOfferItIsNotAskedAgain() {
        status = 404;
        ladder.transcribe(new float[1600], 16000); ladder.transcribe(new float[1600], 16000);
        assertEquals("a NEXUS ainda não transcreve voz", ladder.trouble());
        assertEquals(1, heads.size());
    }

    @Test void withoutTheYesTheClientSendsNothingAndARefusalShowsTheWay() {
        assertThrows(tech.elonext.nexus.NexusException.class, () -> client.transcribe(new byte[44], false, 1000));
        assertTrue(heads.isEmpty());
        status = 403; refusal = "{\"code\":\"consent_required\"}";
        ladder.transcribe(new float[1600], 16000);
        assertTrue(ladder.trouble().contains("Ajustes › Sincronização NEXUS"), ladder.trouble());
    }

    @Test void theProofOfTheAppGoesWithTheVoice() {
        client.proof(() -> "prova"); ladder.transcribe(new float[1600], 16000);
        assertEquals("prova", proof);
    }
}
