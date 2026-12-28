package tech.elonext.ai.app

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.thermal.contracts.ThermalRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.elonext.ai.governor.DeviceSnapshot
import tech.elonext.ai.governor.ResourceGovernor
import tech.elonext.ai.governor.ResourceGovernor.Profile

class RuntimeVerdictTest {
    private val poco = DeviceSnapshot(7500, 4200, false, 0, 80, false, false, false, 8, 420).inConversation(true)

    @Test fun `aparelho tranquilo ou sem leitura nao muda o que o assistente mediu`() {
        assertSame(poco, RuntimeVerdict(ThermalRisk.NORMAL, EnergyLevel.NORMAL, MemoryLevel.NORMAL).tighten(poco))
        assertSame(poco, RuntimeVerdict(ThermalRisk.UNKNOWN, EnergyLevel.UNKNOWN, MemoryLevel.UNKNOWN).tighten(poco))
    }

    @Test fun `calor previsto pelo pilar 04 leva ao perfil termico antes do aviso do Android`() {
        val d = RuntimeVerdict(ThermalRisk.ELEVATED, EnergyLevel.NORMAL, MemoryLevel.NORMAL).tighten(poco)
        assertEquals(Profile.THERMAL, ResourceGovernor().budget(d, Profile.AUTO).effective)
        assertTrue(d.conversation)
    }

    @Test fun `bateria baixa economiza so fora do carregador`() {
        val low = RuntimeVerdict(ThermalRisk.NORMAL, EnergyLevel.LOW, MemoryLevel.NORMAL)
        assertEquals(Profile.ECONOMIC, ResourceGovernor().budget(low.tighten(poco), Profile.AUTO).effective)
        assertFalse(low.tighten(DeviceSnapshot(7500, 4200, false, 0, 18, true, false, false, 8, 420)).powerSave)
    }

    @Test fun `nenhuma combinacao afrouxa o que foi medido`() {
        val governor = ResourceGovernor()
        val hot = DeviceSnapshot(7500, 2600, true, 4, 10, false, true, true, 8, 420)
        val playing = DeviceSnapshot(7500, 4200, false, 0, 80, false, false, true, 8, 420)
        for (d in listOf(poco, hot, playing)) for (t in ThermalRisk.entries) for (e in EnergyLevel.entries) for (m in MemoryLevel.entries) {
            val after = RuntimeVerdict(t, e, m).tighten(d)
            assertTrue(after.thermal >= d.thermal && (after.powerSave || !d.powerSave) && (after.lowMemory || !d.lowMemory))
            for (p in Profile.entries) {
                val before = governor.budget(d, p)
                val now = governor.budget(after, p)
                assertTrue("$t $e $m $p", now.maxModelRamMb <= before.maxModelRamMb && now.threads <= before.threads)
            }
        }
    }
}
