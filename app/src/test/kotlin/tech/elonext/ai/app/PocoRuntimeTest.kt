package tech.elonext.ai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tech.elonext.ai.governor.DeviceSnapshot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27, 36], application = android.app.Application::class)
class PocoRuntimeTest {
    private val models = object : IdleModels {
        override fun heldBytes() = 0L
        override fun releaseIdle() = 0L
    }

    @Test fun `os quatro pilares abrem juntos e nao afrouxam o retrato`() {
        val problems = mutableListOf<String>()
        val runtime = PocoRuntime.start(RuntimeEnvironment.getApplication(), models, problems::add)
        assertEquals(emptyList<String>(), problems)
        assertNotNull(runtime)
        val d = DeviceSnapshot(7500, 4200, false, 0, 80, true, false, true, 8, 420)
        val now = runtime!!.tighten(d)
        assertTrue(now.thermal >= d.thermal && now.game)
        assertTrue(runtime.describe(), runtime.describe().contains("calor"))
    }
}
