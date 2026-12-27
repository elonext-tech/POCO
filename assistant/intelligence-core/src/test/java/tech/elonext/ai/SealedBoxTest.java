package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.security.SealedBox;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class SealedBoxTest {
    static final byte[] DATA = "{\"memorias\": [\"minha cor favorita é azul\"]}".getBytes(StandardCharsets.UTF_8);
    static final char[] PASS = "cavalo-bateria-grampo".toCharArray();

    @Test void roundTripAndNoPlaintextInTheFile() throws Exception {
        byte[] sealed = SealedBox.seal(DATA, PASS);
        assertTrue(SealedBox.isSealed(sealed));
        assertFalse(new String(sealed, StandardCharsets.ISO_8859_1).contains("azul"), "texto claro não aparece no arquivo");
        assertArrayEquals(DATA, SealedBox.open(sealed, PASS));
        assertFalse(Arrays.equals(sealed, SealedBox.seal(DATA, PASS)), "sal e nonce novos a cada arquivo");
    }

    @Test void wrongPassphraseAndAnyTamperingAreDetected() throws Exception {
        byte[] sealed = SealedBox.seal(DATA, PASS);
        assertThrows(SealedBox.BadPassphraseOrTampered.class, () -> SealedBox.open(sealed, "outra-senha-qualquer".toCharArray()));
        for (int pos : new int[] {8, 12, 20, 40, sealed.length - 1}) {   // iterations, salt, nonce, body, tag
            byte[] t = sealed.clone();
            t[pos] ^= 1;
            assertThrows(Exception.class, () -> SealedBox.open(t, PASS), "byte " + pos + " alterado");
        }
        assertThrows(Exception.class, () -> SealedBox.open(Arrays.copyOf(sealed, sealed.length - 5), PASS), "arquivo truncado");
    }

    @Test void shortPassphrasesAndForeignFilesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> SealedBox.seal(DATA, "1234".toCharArray()));
        assertThrows(IllegalArgumentException.class, () -> SealedBox.open(DATA, PASS));
        assertFalse(SealedBox.isSealed(DATA));
    }
}
