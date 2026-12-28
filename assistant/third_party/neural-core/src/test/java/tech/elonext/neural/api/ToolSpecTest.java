package tech.elonext.neural.api;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class ToolSpecTest {
    private final ToolSpec volume = ToolSpec.builder("device.volume", Risk.REVERSIBLE)
            .arg(ArgSpec.integer("percent", true, 0, 100))
            .arg(ArgSpec.oneOf("stream", false, "music", "alarm"))
            .maxAttempts(2).build();

    private static Map<String, String> args(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    @Test void acceptsValidArguments() {
        assertTrue(volume.validate(args("percent", "30")).isEmpty());
        assertTrue(volume.validate(args("percent", "100", "stream", "alarm")).isEmpty());
    }

    @Test void rejectsWithoutCoercing() {
        assertFalse(volume.validate(args()).isEmpty(), "obrigatório");
        assertFalse(volume.validate(args("percent", "101")).isEmpty(), "fora do intervalo");
        assertFalse(volume.validate(args("percent", "30.5")).isEmpty(), "não inteiro");
        assertFalse(volume.validate(args("percent", "1e2")).isEmpty(), "notação científica");
        assertFalse(volume.validate(args("percent", "30", "stream", "ring")).isEmpty(), "fora do enum");
        assertFalse(volume.validate(args("percent", "30", "shell", "rm -rf /")).isEmpty(), "argumento desconhecido");
    }

    @Test void errorsDoNotEchoValues() {
        String secret = "senha123";
        ToolSpec t = ToolSpec.builder("note.add", Risk.REVERSIBLE).arg(ArgSpec.text("text", true, 4)).build();
        for (String e : t.validate(args("text", secret))) assertFalse(e.contains(secret));
    }

    @Test void invalidDeclarationsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> ToolSpec.builder("phone.call", Risk.SENSITIVE).maxAttempts(2).build(), "sensível não repete");
        assertThrows(IllegalArgumentException.class, () -> ToolSpec.builder("x", Risk.READ_ONLY).build(), "id inválido");
        assertThrows(IllegalArgumentException.class, () -> ToolSpec.builder("a.b", Risk.READ_ONLY).timeoutMs(0).build());
        assertThrows(IllegalArgumentException.class, () -> ToolSpec.builder("a.b", Risk.READ_ONLY)
                .arg(ArgSpec.bool("on", true)).arg(ArgSpec.bool("on", false)).build(), "argumento duplicado");
    }

    @Test void textPatternAndNullByte() {
        ToolSpec t = ToolSpec.builder("phone.dial", Risk.SENSITIVE).arg(ArgSpec.text("number", true, 15, "\\+?[0-9]{3,15}")).build();
        assertTrue(t.validate(args("number", "+5571999998888")).isEmpty());
        assertFalse(t.validate(args("number", "190; reboot")).isEmpty());
        ToolSpec n = ToolSpec.builder("note.add", Risk.REVERSIBLE).arg(ArgSpec.text("text", true, 50)).build();
        assertFalse(n.validate(args("text", "a\0b")).isEmpty());
    }
}
