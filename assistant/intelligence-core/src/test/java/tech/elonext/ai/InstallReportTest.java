package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.diagnostics.InstallReport;
import tech.elonext.ai.diagnostics.InstallReport.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class InstallReportTest {
    static Facts official() {
        Facts f = new Facts();
        f.versionName = "0.4.0"; f.versionCode = 400; f.certSha256 = Collections.singletonList(InstallReport.OFFICIAL_CERT);
        f.schemaVersion = 6; f.schemaLatest = 6; f.abis = Arrays.asList("arm64-v8a", "armeabi-v7a"); f.pageSize = 16384;
        f.firstInstall = 1000; f.lastUpdate = 2000; f.memories = 5;
        return f;
    }

    @Test void officialUpdateIsOk() {
        List<Item> r = InstallReport.judge(official());
        assertEquals(Verdict.OK, InstallReport.overall(r), r.toString());
        assertTrue(r.stream().anyMatch(i -> i.text.contains("Atualizado sobre")));
    }

    @Test void problemsAreNamed() {
        Facts f = official();
        f.certSha256 = Collections.singletonList("ab".repeat(32));
        assertEquals(Verdict.FAIL, InstallReport.overall(InstallReport.judge(f)));
        f.debuggable = true;
        assertEquals(Verdict.WARN, InstallReport.overall(InstallReport.judge(f)), "build de teste: aviso");
        Facts g = official(); g.versionCode = 300;
        assertTrue(InstallReport.judge(g).stream().anyMatch(i -> i.verdict == Verdict.FAIL && i.text.contains("esperado 400")));
        Facts h = official(); h.schemaVersion = 5;
        assertTrue(InstallReport.judge(h).stream().anyMatch(i -> i.verdict == Verdict.FAIL && i.text.startsWith("Migração incompleta")));
        Facts k = official(); k.abis = Collections.singletonList("x86_64");
        assertEquals(Verdict.WARN, InstallReport.overall(InstallReport.judge(k)));
    }
}
