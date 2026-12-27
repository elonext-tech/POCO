package tech.elonext.ai.app

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.elonext.ai.agent.DeviceCommands
import tech.elonext.ai.agent.DeviceCommands.Kind

/** Sem o acesso, o pedido abre a tela que explica e nunca diz que fez; com ele, o acesso é o do próprio ELONEXT. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 36], application = Application::class)
class PhoneAccessTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val device by lazy { AndroidDevice(app) }

    @Before fun front() { MainActivity.visible = true }

    private fun run(said: String): DeviceCommands.Result = device.execute(DeviceCommands.parse(said), null)

    @Test fun calendarAsksOnlyWhenAskedForAndThenReads() {
        assertFalse(run("o que eu tenho na agenda hoje").ok)
        val asked = shadowOf(app).nextStartedActivity
        assertEquals(AskPermission::class.java.name, asked.component?.className)
        assertEquals(Manifest.permission.READ_CALENDAR, asked.getStringExtra("permission"))
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        assertNull(device.missing(Kind.CALENDAR))
    }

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

    @Test fun rolesOpenWhateverAppThePhoneHas() {
        val dialer = ComponentName("com.qualquer.marca", "Discador")
        shadowOf(app.packageManager).addActivityIfNotPresent(dialer)
        shadowOf(app.packageManager).addIntentFilterForActivity(dialer, IntentFilter(Intent.ACTION_DIAL).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        val r = device.execute(DeviceCommands.openApp("discador"), "role:dialer")
        assertTrue(r.text, r.ok)
        assertEquals(Intent.ACTION_DIAL, shadowOf(app).nextStartedActivity.action)
    }

    @Test fun emailAndChatAreOnlyFilledIn() {
        assertTrue(run("escreve um email para teste arroba exemplo ponto com dizendo oi").ok)
        val mail = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_SENDTO, mail.action); assertEquals("mailto:teste@exemplo.com", mail.dataString)
        assertTrue(run("manda no whatsapp dizendo oi").ok)
        val chat = shadowOf(app).nextStartedActivity
        assertEquals("com.whatsapp", chat.`package`); assertEquals("oi", chat.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test fun phoneFactsComeFromThePhone() = assertTrue(run("qual a versão do android").text.startsWith("Android "))
}
