package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.governor.ResidencyPlanner;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.models.ModelPacks;
import tech.elonext.ai.models.ModelSpec;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Planning rules over the catalog of 0.20, kept here because it has every role: packs of that manifest on the target (8 GB): storage limit, hardware gate and RAM residency. */
class PacksTest {
    static List<ModelSpec> manifest() throws Exception {
        return ModelSpec.parseManifest(new String(Files.readAllBytes(Paths.get("src", "test", "resources", "catalogo-0.20", "models.json")), StandardCharsets.UTF_8));
    }

    @Test void packsFitStorageAndTheEightGigabyteBudget() throws Exception {
        List<ModelSpec> all = manifest();
        // POCO X8 Pro: 8 GB; HyperOS em uso típico deixa cerca de 4,5 GB disponíveis (estimativa, não medida no aparelho).
        DeviceSnapshot d = new DeviceSnapshot(7680, 4500, false, 0, 80, false, false, false, 8);
        int smart = new ResourceGovernor().budget(d, ResourceGovernor.Profile.SMART).maxModelRamMb;
        int advanced = new ResourceGovernor().budget(d, ResourceGovernor.Profile.ADVANCED).maxModelRamMb;
        StringBuilder report = new StringBuilder();
        for (String p : ModelPacks.PACKS) {
            int budget = p.equals("pro") || p.equals("ultra") ? advanced : smart;
            ModelPacks.Pack pack = ModelPacks.resolve(all, p, 7680, budget);
            report.append(String.format(Locale.ROOT, "%s: %.2f GB, orçamento %d MB, LLM ativo %s, condicionais %s, %s, excluídos %s%n", p, pack.bytes / 1e9, budget, pack.activeLlm, pack.conditional, pack.plan, pack.excluded));
            assertTrue(pack.fitsStorage, p);
            assertTrue(pack.plan.feasible, p + " " + pack.plan);
            List<String> ids = pack.ids();
            for (ModelSpec s : pack.models) for (String dep : s.dependsOn) assertTrue(ids.contains(dep) && ids.indexOf(dep) < ids.indexOf(s.id), p + ": dependência antes de " + s.id);
            assertTrue(ids.contains("supertonic-3-int8"), p + " traz TITAN e NOVA");
            assertTrue(ids.contains("silero-vad-v5"));
        }
        System.out.print(report);
        ModelPacks.Pack pro = ModelPacks.resolve(all, "pro", 7680, advanced);
        assertEquals("qwen3.5-2b-q4km", pro.activeLlm, "com 4,5 GB livres o 4B não cabe; o 2B atende");
        assertTrue(pro.conditional.get(0).startsWith("qwen3.5-4b-q4km"));
        DeviceSnapshot roomy = new DeviceSnapshot(7680, 6200, false, 0, 80, true, false, false, 8);
        assertEquals("qwen3.5-4b-q4km", ModelPacks.resolve(all, "pro", 7680, new ResourceGovernor().budget(roomy, ResourceGovernor.Profile.ADVANCED).maxModelRamMb).activeLlm);
        ModelPacks.Pack ultra = ModelPacks.resolve(all, "ultra", 7680, advanced);
        assertFalse(ultra.ids().contains("qwen3.5-9b-q4km"), "9B fora em 8 GB");
        assertTrue(ModelPacks.resolve(all, "ultra", 16384, 9000).ids().contains("qwen3.5-9b-q4km"));
        long everything = 0;
        for (ModelSpec s : all) everything += s.sizeBytes;
        assertTrue(everything <= ModelPacks.modelBudgetBytes(), "todos os modelos cabem no limite de modelos");
    }

    @Test void installingAPackFetchesOnlyWhatIsMissingAndWarnsAboutDependents() throws Exception {
        List<ModelSpec> all = manifest();
        ModelPacks.Pack standard = ModelPacks.resolve(all, "standard", 7680, 3000);
        Set<String> have = new HashSet<>(Arrays.asList("silero-vad-v5", "supertonic-3-int8"));
        List<ModelSpec> missing = ModelPacks.missing(standard.models, have::contains);
        assertEquals(standard.models.size() - 2, missing.size());
        for (ModelSpec s : missing) assertFalse(have.contains(s.id));
        assertEquals(ModelPacks.bytes(standard.models) - ModelPacks.bytes(ModelPacks.missing(standard.models, id -> !have.contains(id))), ModelPacks.bytes(missing));
        // A voz depende dos fonemas: remover o espeak avisa quais modelos instalados deixam de funcionar.
        Set<String> installed = new HashSet<>(Arrays.asList("espeak-ng-data-pt", "piper-pt-br-faber-medium", "kokoro-82m-int8-v1.0", "silero-vad-v5"));
        List<String> broken = new ArrayList<>();
        for (ModelSpec s : ModelPacks.dependents(all, "espeak-ng-data-pt", installed::contains)) broken.add(s.id);
        assertEquals(Arrays.asList("piper-pt-br-faber-medium", "kokoro-82m-int8-v1.0"), broken);
        assertTrue(ModelPacks.dependents(all, "silero-vad-v5", installed::contains).isEmpty());
        // Limite global: o que já está guardado conta.
        assertTrue(ModelPacks.fitsBudget(0, ModelPacks.bytes(standard.models)));
        assertFalse(ModelPacks.fitsBudget(ModelPacks.modelBudgetBytes() - 1000, ModelPacks.bytes(standard.models)));
    }

    @Test void theRecommendedPackIsTheLargestThatFitsAndNotAnIdenticalBiggerName() throws Exception {
        List<ModelSpec> all = manifest();
        DeviceSnapshot d = new DeviceSnapshot(7680, 4500, false, 0, 80, false, false, false, 8);
        ResourceGovernor g = new ResourceGovernor();
        int smart = g.budget(d, ResourceGovernor.Profile.SMART).maxModelRamMb, advanced = g.budget(d, ResourceGovernor.Profile.ADVANCED).maxModelRamMb;
        // Em 8 GB o Ultra perde o 9B e fica igual ao Pro: recomenda-se o Pro.
        assertEquals("pro", ModelPacks.recommended(all, 7680, smart, advanced));
        // Com pouca memória livre, só o Lite tem um plano de residência viável.
        assertEquals("lite", ModelPacks.recommended(all, 7680, 1400, 1400));
        assertNull(ModelPacks.recommended(all, 7680, 300, 300));
        assertEquals("ultra", ModelPacks.recommended(all, 16384, 9000, 9000));
    }

    @Test void residencyKeepsSmallLatencyCriticalModelsAndReloadsTheRest() {
        List<ResidencyPlanner.Model> m = Arrays.asList(
                ResidencyPlanner.forRole("vad", "vad", 20), ResidencyPlanner.forRole("tts", "tts", 180),
                ResidencyPlanner.forRole("asr", "asr", 1350), ResidencyPlanner.forRole("llm", "main", 2000));
        ResidencyPlanner.Plan roomy = ResidencyPlanner.plan(4000, m);
        assertTrue(roomy.feasible);
        assertTrue(roomy.reloadedEachTurn.isEmpty());
        ResidencyPlanner.Plan tight = ResidencyPlanner.plan(2400, m);
        assertTrue(tight.feasible, tight.toString());
        assertFalse(tight.resident.get(ResidencyPlanner.Phase.THINK).contains("asr"));
        assertTrue(tight.resident.get(ResidencyPlanner.Phase.THINK).contains("vad"));
        assertTrue(tight.peakMb() <= 2400);
        ResidencyPlanner.Plan impossible = ResidencyPlanner.plan(1500, m);
        assertFalse(impossible.feasible);
        assertTrue(impossible.reason.contains("menor"));
        assertThrows(IllegalArgumentException.class, () -> ModelPacks.resolve(Collections.emptyList(), "mega", 8000, 1000));
    }
}
