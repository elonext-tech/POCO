package com.elonext.poco.core

import com.elonext.poco.core.adapters.OemAdapters
import com.elonext.poco.core.contracts.*
import org.junit.Assert.*
import org.junit.Test

private val adapters = OemAdapters()
private fun profile(b: BuildInfo, s: BackgroundState = BackgroundState()) = adapters.select(b).profile(b, s)
private val bare = Builds.f5.copy(properties = emptyMap(), incremental = "")
private fun active(p: OemProfile, id: String) = p.restrictions.first { it.id == id }.active

class HyperOsAdapterTest {
    @Test fun `versoes 1, 2 e 3`() {
        for ((inc, v) in listOf("OS1.0.5.0.UMRMIXM" to "1.0.5.0", "OS2.0.1.0.VNAMIXM" to "2.0.1.0", "OS3.0.2.0.WNAEUXM" to "3.0.2.0")) {
            for (b in listOf(bare.copy(incremental = inc), bare.copy(properties = mapOf(PublicProperty.HYPEROS_INCREMENTAL to inc)))) {
                val p = profile(b); assertEquals(OemKind.HYPEROS, p.kind); assertEquals(v, p.version.value)
            }
        }
        assertEquals("2.0", profile(bare.copy(properties = mapOf(PublicProperty.HYPEROS_NAME to "OS2.0"))).version.value)
    }

    @Test fun `V816 no incremental e HyperOS mesmo sem nenhuma propriedade`() {
        val p = profile(bare.copy(incremental = "V816.0.5.0.UNCMIXM", properties = emptyMap()))
        assertEquals(OemKind.HYPEROS, p.kind); assertNull(p.version.value)
        assertEquals(OemKind.MIUI, profile(bare.copy(incremental = "V14.0.5.0.TLUMIXM", properties = emptyMap())).kind)
        assertEquals(OemKind.GENERIC, profile(bare.copy(manufacturer = "Outra", brand = "Outra", incremental = "V816.0.5.0", properties = emptyMap())).kind)
    }

    @Test fun `V816 e HyperOS mesmo sem propriedades novas e sem versao inventada`() {
        val p = profile(bare.copy(incremental = "V816.0.5.0.UNCMIXM", properties = mapOf(PublicProperty.MIUI_NAME to "V816")))
        assertEquals(OemKind.HYPEROS, p.kind); assertEquals("GLOBAL", p.region.value)
        assertTrue(p.version.value == null || p.version.value.startsWith("1"))
    }

    @Test fun `regioes conhecidas e sufixos estranhos`() {
        for ((s, r) in listOf("VNAMIXM" to "GLOBAL", "VNAINXM" to "INDIA", "VNAEUXM" to "EUROPE", "VNARUXM" to "RUSSIA", "VNAIDXM" to "INDONESIA", "VNATRXM" to "TURKEY", "VNATWXM" to "TAIWAN", "VNACNXM" to "CHINA"))
            assertEquals(r, profile(bare.copy(incremental = "OS2.0.1.0.$s")).region.value)
        for (s in listOf("", ".VNAZZXM", ".DEV", ".VN", ".😀")) assertEquals(FactState.UNKNOWN, profile(bare.copy(incremental = "OS2.0.1.0$s")).region.state)
    }

    @Test fun `itens sem API publica ficam UNKNOWN e os outros seguem o estado lido`() {
        val none = profile(Builds.f5)
        assertTrue(none.restrictions.all { it.active.state == FactState.UNKNOWN })
        val p = profile(Builds.f5, BackgroundState(false, true, 45, true, false))
        for (id in listOf("autostart", "lock-screen-cleanup")) assertEquals(FactState.UNKNOWN, active(p, id).state)
        for (id in listOf("battery-optimization", "background-restricted", "standby-bucket-limited", "power-save", "notifications-disabled")) assertEquals(id, true, active(p, id).value)
        assertEquals(false, active(profile(Builds.f5, BackgroundState(standbyBucket = 30)), "standby-bucket-limited").value)
        assertTrue(p.restrictions.all { it.guidance.isNotBlank() })
    }
}

class MiuiAdapterTest {
    @Test fun `versoes 10 a 14 por incremental e por nome`() {
        for ((inc, v) in listOf("V10.3.2.0.PEJMIXM" to "10.3.2.0", "V11.0.9.0.QJGMIXM" to "11.0.9.0", "V12.5.4.0.RJUINXM" to "12.5.4.0", "V13.0.8.0.SJCMIXM" to "13.0.8.0", "V14.0.5.0.TKHMIXM" to "14.0.5.0")) {
            val p = profile(bare.copy(incremental = inc)); assertEquals(inc, OemKind.MIUI, p.kind); assertEquals(v, p.version.value); assertNotNull(p.region.value)
        }
        for ((n, v) in listOf("V10" to "10", "V11" to "11", "V12" to "12", "V125" to "12.5", "V130" to "13.0", "V140" to "14.0")) {
            val p = profile(bare.copy(properties = mapOf(PublicProperty.MIUI_NAME to n))); assertEquals(OemKind.MIUI, p.kind); assertEquals(v, p.version.value)
        }
    }

    @Test fun `MIUI com versao ilegivel e UNKNOWN, nao inventada`() {
        val p = profile(bare.copy(properties = mapOf(PublicProperty.MIUI_NAME to "alpha")))
        assertEquals(OemKind.MIUI, p.kind); assertEquals(FactState.UNKNOWN, p.version.state)
        assertEquals(FactState.UNKNOWN, active(p, "autostart").state); assertEquals(FactState.UNKNOWN, active(p, "lock-screen-cleanup").state)
    }
}

class GenericFallbackTest {
    @Test fun `sistema sem camada do fabricante usa o generico, mesmo em aparelho POCO`() {
        for (b in listOf(bare, BuildInfo(), bare.copy(incremental = "eng.user.2024"), bare.copy(brand = "google", manufacturer = "Google", incremental = "V14.0.5.0.TKHMIXM"))) {
            val p = profile(b); assertEquals(OemKind.GENERIC, p.kind); assertEquals(FactState.UNKNOWN, p.version.state)
            assertTrue(p.restrictions.none { it.id == "autostart" })
        }
    }
}
