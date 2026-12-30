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
        Path p = Paths.get("..", "..", "app", "src", "main", "assets", "models.json");
        List<ModelSpec> specs = ModelSpec.parseManifest(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
        assertTrue(specs.size() >= 5);
        Set<String> roles = new HashSet<>(), packs = new HashSet<>();
        for (ModelSpec s : specs) {
            roles.add(s.role);
            assertFalse(s.inApp, s.id + ": nada pesado vem preso ao aplicativo");
            if (s.pack != null) {   // compacted here and served by the central: no address, but the origin is still one fixed revision
                assertTrue(s.pack.sizeBytes < s.sizeBytes && s.pack.sizeBytes == s.downloadBytes(), s.id);
                packs.add(s.pack.name);
                for (ModelSpec.FileSpec f : s.files) assertTrue(f.url.isEmpty() && f.sizeBytes > 0, s.id);
                assertTrue(s.source.matches("[^/]+/[^/@]+@[0-9a-f]{40}, compactado em tools/release/modelos"), s.source);
                assertTrue(s.packs.isEmpty() && s.ramMb > 0 && !s.license.isEmpty(), s.id);
                continue;
            }
            if (s.isBundle()) for (ModelSpec.FileSpec f : s.files)
                assertTrue(f.url.matches("https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+|https://media\\.githubusercontent\\.com/media/[^/]+/[^/]+/[0-9a-f]{40}/.+")
                    || f.url.startsWith("https://github.com/Megvii-BaseDetection/YOLOX/releases/download/0.1.1rc0/"), "URL fixada em commit ou versão: " + f.url);
            else assertTrue(s.url.matches("https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+")
                    || s.url.equals("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"), "URL fixada em commit: " + s.url);
            // TITAN and NOVA took the place of the older voices in every pack; those, and the phoneme data only they use, stay listed for whoever installed them.
            if (!s.id.startsWith("piper-") && !s.id.startsWith("kokoro-") && !s.id.equals("espeak-ng-data-pt")) assertFalse(s.packs.isEmpty(), "pacote ausente: " + s.id);
            assertTrue(s.ramMb > 0 && s.contextLength > 0, s.id);
            assertFalse(s.license.isEmpty(), s.id);
        }
        assertEquals(new HashSet<>(Arrays.asList("voz-sem-internet", "vozes-titan-nova")), packs);
        assertTrue(roles.containsAll(Arrays.asList("vad", "asr", "tts", "phonemes", "speaker", "ocr", "face", "sounds", "objects")));
        for (ModelSpec s : specs) assertFalse(tech.elonext.ai.models.Edition.heavy(s), s.id + " fica na central, não no celular");
    }
}
