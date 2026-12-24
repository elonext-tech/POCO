package com.elonext.poco.voice.model

import com.elonext.poco.voice.contracts.VoiceModelFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class VoiceModelCatalogTest {
    @Test fun `catalogo completo, com versao fixa e licenca que permite uso`() {
        assertEquals(VoiceModelCatalog.all.size, VoiceModelCatalog.all.map { it.id }.toSet().size)
        for (m in VoiceModelCatalog.all) {
            assertTrue(m.id, m.files.isNotEmpty() && m.license.isNotBlank() && m.attribution.isNotBlank() && m.memoryBytes > 0)
            assertFalse(m.id, Regex("NC|GPL", RegexOption.IGNORE_CASE).containsMatchIn(m.license))
            for (f in m.files) {
                assertTrue(f.name, Regex("[0-9a-f]{64}").matches(f.sha256) && f.bytes > 0 && f.source.startsWith("https://"))
                assertFalse("${f.name} sem versão fixa", "/main/" in f.source || "/master/" in f.source)
                SourceRange.of(f)
            }
        }
        assertNull(VoiceModelCatalog.find("nenhum"))
    }

    @Test fun `trecho do pacote sai exato`() {
        val pack = ByteArray(200_000) { (it % 251).toByte() }
        val range = SourceRange.of(VoiceModelFile("a", 100_001, "", "https://x/p.data#bytes=70000-170000"))!!
        assertArrayEquals(pack.copyOfRange(70_000, 170_001), range.cut(ByteArrayInputStream(pack)).readBytes())
        assertNull(SourceRange.of(VoiceModelFile("a", 1, "", "https://x/a")))
    }
}
