package tech.elonext.ai.app

import android.app.Application
import android.content.ComponentName
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.elonext.ai.agent.DeviceCommands

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 36], application = Application::class)
class RestrictedAccessTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val device by lazy { AndroidDevice(app) }

    @Before fun front() { MainActivity.visible = true }

    private fun run(said: String): DeviceCommands.Result = device.execute(DeviceCommands.parse(said), null)

    @Test fun specialAccessesOpenTheirExplanationFirst() {
        for (said in listOf("lê minhas notificações", "rola a tela para baixo")) {
            assertFalse(said, run(said).ok)
            val opened = shadowOf(app).nextStartedActivity
            assertEquals(MainActivity::class.java.name, opened.component?.className)
            assertEquals(PermissionCenter.SCREEN, MainActivity.screenFor(opened))
        }
    }

    @Test fun anotherAppsServiceIsNotMistakenForOurs() {
        val c = app.contentResolver
        Settings.Secure.putString(c, "enabled_notification_listeners", "com.outro/com.outro.Leitor:null")
        Settings.Secure.putString(c, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "com.outro/tech.elonext.ai.app.ScreenTouch")
        assertFalse(NoticeReader.allowed(app)); assertFalse(ScreenTouch.allowed(app))
        Settings.Secure.putString(c, "enabled_notification_listeners", "com.outro/com.outro.Leitor:" + NoticeReader.name(app).flattenToString())
        Settings.Secure.putString(c, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ComponentName(app, ScreenTouch::class.java).flattenToShortString())
        assertTrue(NoticeReader.allowed(app)); assertTrue(ScreenTouch.allowed(app))
        assertTrue("ligado, mas o Android ainda não conectou", run("rola a tela para baixo").text.contains("ainda não ligou"))
    }
}
