package tech.elonext.ai.nexus;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The entrance against a real HTTP server that plays the central and Google. No real account is involved. */
class GoogleEntryTest {
    private HttpServer server;
    private final List<String> seen = Collections.synchronizedList(new ArrayList<>());
    private String config = "{\"firebase\":{\"apiKey\":\"chave-publica\",\"authDomain\":\"p1.firebaseapp.com\",\"projectId\":\"p1\"}}";
    private String uri = "https://accounts.google.com/o/oauth2/auth?response_type=id_token&client_id=123-abc.apps.googleusercontent.com&scope=openid";
    private int entry = 200;
    private String entryBody = "{\"idToken\":\"login-do-projeto\"}";

    @BeforeEach void up() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            String path = x.getRequestURI().toString(), body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(path + " " + x.getRequestHeaders().getFirst("X-Android-Package") + " " + body);
            int code = 200; String out;
            if (path.equals("/v1/config")) out = config;
            else if (path.contains("createAuthUri")) out = "{\"authUri\":\"" + uri + "\"}";
            else { code = entry; out = entryBody; }
            byte[] b = out.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(code, b.length); x.getResponseBody().write(b); x.close();
        });
        server.start();
    }

    @AfterEach void down() { server.stop(0); }

    private GoogleEntry entry() {
        String at = "http://127.0.0.1:" + server.getAddress().getPort();
        return new GoogleEntry(at, at, Collections.singletonMap("X-Android-Package", "tech.elonext.ai"));
    }

    @Test void theProjectComesFromTheCentralAndTheGoogleTokenIsChanged() throws IOException {
        GoogleEntry g = entry();
        GoogleEntry.Project p = g.project();
        assertEquals("123-abc.apps.googleusercontent.com", p.clientId);
        assertEquals("login-do-projeto", g.token(p, "tok+en/1="));
        assertTrue(seen.get(0).startsWith("/v1/config null"), "o pacote só vai para o Google");
        assertTrue(seen.get(2).startsWith("/v1/accounts:signInWithIdp?key=chave-publica tech.elonext.ai"), seen.get(2));
        assertTrue(seen.get(2).contains("id_token=tok%2Ben%2F1%3D&providerId=google.com"), seen.get(2));
    }

    @Test void aCentralWithoutGoogleIsSaidSo() {
        config = "{\"firebase\":null}";
        assertTrue(assertThrows(IOException.class, () -> entry().project()).getMessage().contains("ainda não aceita"));
    }

    @Test void aDisabledProviderOrAStrangeAddressIsRefused() {
        uri = "https://exemplo.com/?client_id=qualquer";
        assertTrue(assertThrows(IOException.class, () -> entry().project()).getMessage().contains("desligada"));
        config = "{\"firebase\":{\"apiKey\":\"k\",\"authDomain\":\"p1.com/@outro\"}}";
        assertThrows(IOException.class, () -> entry().project());
    }

    @Test void aRefusalNeverRepeatsTheToken() throws IOException {
        GoogleEntry g = entry();
        GoogleEntry.Project p = g.project();
        entry = 400; entryBody = "{\"error\":{\"message\":\"INVALID_IDP_RESPONSE segredo-do-login\"}}";
        assertFalse(assertThrows(IOException.class, () -> g.token(p, "segredo-do-login")).getMessage().contains("segredo"));
        entry = 429;
        assertTrue(assertThrows(IOException.class, () -> g.token(p, "x")).getMessage().contains("espere"));
        entry = 200; entryBody = "<html>";
        assertTrue(assertThrows(IOException.class, () -> g.token(p, "x")).getMessage().contains("inesperada"));
    }

    @Test void onlyHttpsLeavesThePhone() {
        assertThrows(IllegalArgumentException.class, () -> new GoogleEntry("http://central.exemplo", Collections.<String, String>emptyMap()));
    }
}
