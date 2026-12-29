package tech.elonext.ai.app

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** O APK instalado por arquivo não declara o que o Play Protect bloqueia, e diz isso em vez de fingir. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 36], application = Application::class)
class PlayProtectTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val device by lazy { AndroidDevice(app) }

    @Before fun front() { MainActivity.visible = true }

    private fun run(said: String): DeviceCommands.Result = device.execute(DeviceCommands.parse(said), null)

    @Test fun declaresNoneOfTheBlockedAccesses() {
        val p = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES)
        val asked = p.requestedPermissions.orEmpty().toSet()
        val blocked = setOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            "android.permission.QUERY_ALL_PACKAGES", "android.permission.ACCESS_BACKGROUND_LOCATION")
        assertEquals(emptySet<String>(), asked intersect blocked)
        // Pedida pelo dono em 29/12/2026 para a cápsula animada; não faz nada até ele ligar na tela do Android.
        assertTrue(Manifest.permission.SYSTEM_ALERT_WINDOW in asked)
        // Pedida pelo dono em 29/12/2026 para o ELONEXT se atualizar; o Android exige a liberação dele e a mesma assinatura.
        assertTrue(Manifest.permission.REQUEST_INSTALL_PACKAGES in asked)
        assertTrue("manifesto não lido", Manifest.permission.RECORD_AUDIO in asked)
        assertEquals(emptyList<String>(), p.services.orEmpty().filter {
            it.permission == Manifest.permission.BIND_ACCESSIBILITY_SERVICE || it.permission == Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE }.map { it.name })
    }

    @Test fun saysWhatItCannotDoAndOffersTheOfficialWay() {
        for (k in listOf(Kind.NOTICES, Kind.REPLY, Kind.TOUCH)) { assertNotNull(k.name, device.unavailable(k)); assertTrue(device.unavailable(k)!!.startsWith("Esta versão")) }
        for (said in listOf("lê minhas notificações", "rola a tela para baixo", "que música é essa")) {
            val r = run(said)
            assertFalse(said, r.ok); assertTrue(r.text, r.text.startsWith("Esta versão"))
            assertNull("não manda ligar um acesso que não existe", shadowOf(app).nextStartedActivity)
        }
    }
}
