package com.elonext.poco.thermal.android

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.thermal.contracts.Support
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Confere a coerência das respostas do aparelho, sem supor que ele ofereça qualquer mecanismo. */
@RunWith(AndroidJUnit4::class)
class ThermalDeviceTest {
    private val platform = AndroidThermalPlatform(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test fun capabilitiesFollowTheRealAnswers() {
        val state = platform.status()
        val battery = platform.battery()
        val c = platform.capabilities()
        assertEquals(Build.VERSION.SDK_INT, c.sdk)
        assertEquals(state != ThermalState.UNKNOWN, c.status == Support.SUPPORTED)
        assertEquals(battery?.batteryCelsius != null, c.batteryTemperature == Support.SUPPORTED)
        assertTrue(platform.headroomThresholds().values.all { it.isFinite() && it > 0 })
    }

    @Test fun listenerRegistersAndIsRemoved() {
        val first = CountDownLatch(1)
        val handle = platform.listen { first.countDown() }
        if (handle == null) {
            assertNotEquals(Support.SUPPORTED, platform.capabilities().status)
            return
        }
        // O Android entrega o estado atual logo após o registro.
        val delivered = first.await(5, TimeUnit.SECONDS)
        handle.close()
        handle.close()
        assertTrue("Ouvinte aceito, mas sem o estado inicial", delivered)
    }

    @Test fun headroomIsProvenOnlyByAValidValue() {
        val value = platform.headroom(0)
        val support = platform.capabilities().headroom
        if (Build.VERSION.SDK_INT < 30) assertNull(value)
        if (value != null && value.isFinite() && value >= 0) assertEquals(Support.SUPPORTED, support) else assertFalse(support == Support.SUPPORTED)
    }
}
