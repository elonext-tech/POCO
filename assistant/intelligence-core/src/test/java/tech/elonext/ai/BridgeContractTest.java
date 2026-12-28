package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.bridge.BridgeContract;
import tech.elonext.ai.bridge.RequestTracker;
import tech.elonext.ai.util.Json;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class BridgeContractTest {
    @Test void contractIsDiscoverableAndKeepsRevisionOneCompatible() {
        Map<String, Object> c = Json.object(BridgeContract.json(false));
        assertEquals(1L, ((Number) c.get("protocol")).longValue(), "a versão base não muda");
        assertEquals(5L, ((Number) c.get("revision")).longValue());   // 0.7.0: vocabulary() e suggestVocabulary(); 5: currentSubject() (objetivo 73)
        List<String> methods = Json.strings(c, "methods");
        assertEquals(Arrays.asList("protocolVersion", "hello", "ask", "cancel", "status"), methods.subList(0, 5), "métodos da revisão 1 na mesma ordem (códigos de transação)");
        assertEquals(Arrays.asList("contract", "askImage"), methods.subList(5, 7), "revisão 2 continua no lugar");
        assertEquals(Arrays.asList("health", "capabilities", "sessionStatus"), methods.subList(7, 10), "revisão 3 só acrescenta");
        assertTrue(Json.strings(c, "callbacks").contains("onProgress"));
        assertTrue(Json.strings(c, "capabilities").contains("documents.read"));
        assertTrue(Json.strings(c, "capabilities").contains("vision"));
        assertEquals("currentSubject", methods.get(methods.size() - 1), "revisão 5 só acrescenta no fim");
        assertTrue(Json.strings(c, "capabilities").contains("context.read"));
        assertEquals(Boolean.FALSE, Json.map(c, "features").get("vision"));
    }

    @Test void aidlAppendsRevisionThreeAfterRevisionTwo() throws Exception {
        // The transaction codes follow the order in the .aidl: revision 3 must come after askImage, never before.
        java.nio.file.Path root = java.nio.file.Paths.get(System.getProperty("user.dir")).getParent();
        String aidl = new String(java.nio.file.Files.readAllBytes(root.resolve("android-sdk/src/main/aidl/tech/elonext/ai/sdk/IElonextBridge.aidl")), "UTF-8");
        String[] order = {"int protocolVersion()", "String hello(", "String ask(", "void cancel(", "String status()", "String contract()", "String askImage(", "String health()", "String capabilities()", "String sessionStatus(", "String vocabulary()", "String suggestVocabulary(", "String currentSubject()"};
        int at = -1;
        for (String m : order) { int i = aidl.indexOf(m); assertTrue(i > at, "ordem de " + m); at = i; }
        String cb = new String(java.nio.file.Files.readAllBytes(root.resolve("android-sdk/src/main/aidl/tech/elonext/ai/sdk/IElonextCallback.aidl")), "UTF-8");
        assertTrue(cb.indexOf("onError(") < cb.indexOf("onProgress("), "onProgress acrescentado no fim");
    }

    @Test void clientRevisionAndHealth() {
        assertEquals(2, BridgeContract.clientRevision(Arrays.asList("chat")));
        assertEquals(3, BridgeContract.clientRevision(Arrays.asList("chat", "rev:3")));
        assertEquals(2, BridgeContract.clientRevision(Arrays.asList("rev:x", "rev:123")), "valor estranho ignorado");
        Map<String, Object> none = Json.object(BridgeContract.health(false, 0, null, Collections.<String>emptyList(), true, "ok"));
        assertEquals(Boolean.FALSE, none.get("available"));
        assertTrue(String.valueOf(none.get("reason")).contains("nenhum modelo"));
        Map<String, Object> hot = Json.object(BridgeContract.health(true, 2, "qwen", Arrays.asList("qwen"), false, "aparelho quente"));
        assertEquals(Boolean.FALSE, hot.get("available"));
        assertEquals("aparelho quente", hot.get("reason"));
        assertEquals(Boolean.TRUE, hot.get("busy"));
        assertEquals(Boolean.TRUE, Json.object(BridgeContract.health(false, 0, "qwen", Arrays.asList("qwen"), true, "ok")).get("available"));
    }

    @Test void requestsAreBoundedPerClientAndInTotal() {
        RequestTracker t = new RequestTracker(2, 3);
        Object cbA = new Object(), cbB = new Object();
        assertNull(t.admit("a.app", "1", cbA, 0, 100));
        assertNull(t.admit("a.app", "2", cbA, 0, 100));
        assertEquals("busy", t.admit("a.app", "3", cbA, 0, 100), "terceiro simultâneo do mesmo cliente");
        assertNull(t.admit("b.app", "4", cbB, 0, 100));
        assertEquals("busy", t.admit("c.app", "5", new Object(), 0, 100), "limite total");
        assertEquals("a.app", t.owner("1"));
        assertTrue(t.finish("1"));
        assertFalse(t.finish("1"), "só um dos caminhos (fim, tempo, queda) informa o pedido");
        assertNull(t.admit("a.app", "6", cbA, 0, 100));
    }

    @Test void timeoutsAndDeadClientsAreFound() {
        RequestTracker t = new RequestTracker();
        Object cbA = new Object(), cbB = new Object();
        t.admit("a.app", "1", cbA, 0, 100);
        t.admit("b.app", "2", cbB, 50, 100);
        assertEquals(Collections.emptyList(), t.expired(99));
        assertEquals(Collections.singletonList("1"), t.expired(100));
        assertEquals(Arrays.asList("1", "2"), t.expired(150));
        assertEquals(Collections.singletonList("2"), t.ofCallback(cbB));
    }

    @Test void imagesAreCheckedByContentNotByTheDeclaredType() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
        byte[] jpg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0, 0, 0, 0, 0, 0, 0};
        byte[] webp = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};
        assertNull(BridgeContract.checkImage("image/png", png, 1000));
        assertNull(BridgeContract.checkImage("image/jpeg", jpg, 1000));
        assertNull(BridgeContract.checkImage("image/webp", webp, 1000));
        assertNotNull(BridgeContract.checkImage("image/png", jpg, 1000), "JPEG declarado como PNG");
        assertNotNull(BridgeContract.checkImage("application/pdf", png, 1000));
        assertNotNull(BridgeContract.checkImage("image/png", png, BridgeContract.MAX_IMAGE_BYTES + 1));
        assertNotNull(BridgeContract.checkImage("image/png", png, 0));
        assertNotNull(BridgeContract.checkImage("image/png", new byte[] {1, 2}, 1000));
    }
}
