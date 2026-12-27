package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.models.ModelSpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** The manifest shipped in the APK must parse with the same code the app uses and be internally consistent. */
class ManifestTest {
    @Test void shippedManifestIsValid() throws Exception {
        Path p = Paths.get("..", "app-android", "src", "main", "assets", "models.json");
        List<ModelSpec> specs = ModelSpec.parseManifest(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
        assertTrue(specs.size() >= 5);
        Set<String> roles = new HashSet<>();
        for (ModelSpec s : specs) {
            roles.add(s.role);
            if (s.isBundle()) for (ModelSpec.FileSpec f : s.files)
                assertTrue(f.url.matches("https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+|https://media\\.githubusercontent\\.com/media/[^/]+/[^/]+/[0-9a-f]{40}/.+")
                    || f.url.startsWith("https://github.com/Megvii-BaseDetection/YOLOX/releases/download/0.1.1rc0/"), "URL fixada em commit ou versão: " + f.url);
            else assertTrue(s.url.matches("https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+")
                    || s.url.equals("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"), "URL fixada em commit: " + s.url);
            // Faber left the packs when Cadu proved clearer; it stays listed for whoever installed it.
            if (!s.id.equals("piper-pt-br-faber-medium")) assertFalse(s.packs.isEmpty(), "pacote ausente: " + s.id);
            assertTrue(s.ramMb > 0 && s.contextLength > 0, s.id);
            assertFalse(s.license.isEmpty(), s.id);
        }
        assertTrue(roles.containsAll(Arrays.asList("fast", "main", "embedding", "vad", "asr", "tts", "phonemes", "speaker")));
    }
}
