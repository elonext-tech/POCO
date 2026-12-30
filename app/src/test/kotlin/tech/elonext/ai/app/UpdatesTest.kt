package tech.elonext.ai.app

import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Intent
import android.content.pm.PackageInstaller
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.elonext.ai.design.Navigation

/** O atualizador: acha a versão nova sem conta, avisa uma vez só e conta o que o Android respondeu. A instalação de verdade é conferida em aparelho. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 36], application = Application::class)
class UpdatesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val core by lazy { Core.get(app) }
    private lateinit var server: HttpServer
    private var asked: String? = null
    private fun item(code: Int, name: String, channel: String) = """{"id":"r$code","platform":"android","package":"${app.packageName}","channel":"$channel","version_code":$code,"version_name":"$name","notes":"- Ajustes","size":9,"sha256":"${"a".repeat(64)}","cert_sha256":"${"b".repeat(64)}","min_sdk":26,"abis":[],"path":"/v1/updates/r$code"}"""

    @Before fun up() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x -> asked = x.requestURI.toString() + (x.requestHeaders.getFirst("Authorization") ?: "")
            val b = if (x.requestURI.path == "/v1/updates") """{"update":${item(99991, "99.9.1", "beta")}}""".toByteArray() else """{"items":[${item(99990, "99.9.0", "stable")},${item(99991, "99.9.1", "beta")}]}""".toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b); x.close() }
        server.start()
    }
    @After fun down() { server.stop(0); core.nexus.tokens.save(null); core.prefs.edit().clear().commit() }
    private fun updates() = Updates(core, app, "http://127.0.0.1:${server.address.port}")

    @Test fun eachEditionSeesOnlyItsOwnChannel() {
        val u = updates()
        if (Updates.official(app)) {
            assertEquals("99.9.0", u.look()!!.versionName)
            assertEquals("nada sobre o aparelho sai no pedido", "/v1/downloads", asked)
        } else {
            assertThrows(java.io.IOException::class.java) { u.look() }
            assertNull("sem conta, a edição de teste nem pergunta", asked)
            core.nexus.tokens.save("nxd_teste")
            assertEquals("99.9.1", u.look()!!.versionName)
            assertTrue(asked, asked!!.contains("channel=beta") && asked!!.endsWith("Bearer nxd_teste"))
        }
    }

    @Test fun announcesEachVersionOnce() {
        if (android.os.Build.VERSION.SDK_INT >= 33) shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val u = updates(); val nm = shadowOf(app.getSystemService(NotificationManager::class.java)); if (!Updates.official(app)) core.nexus.tokens.save("nxd_teste"); val v = u.look()!!
        val real = app.getSystemService(NotificationManager::class.java)
        nm.setNotificationsEnabled(false); u.tell(v); assertEquals(0, core.prefs.getLong("update_told", 0))
        nm.setNotificationsEnabled(true); real.createNotificationChannel(android.app.NotificationChannel(Updates.CHANNEL, "Versões novas", NotificationManager.IMPORTANCE_NONE))
        u.tell(v); assertEquals("contou como avisada sem ninguém ver", 0, core.prefs.getLong("update_told", 0))
        real.deleteNotificationChannel(Updates.CHANNEL); real.cancelAll()
        u.tell(v); assertEquals(1, nm.size())
        nm.getNotification(Updates.NOTE)!!.let { assertTrue(it.extras.getString("android.title")!!.contains(v.versionName)) }
        app.getSystemService(NotificationManager::class.java).cancelAll(); u.tell(v); assertEquals("repetiu o aviso", 0, nm.size())
    }

    @Test fun saysWhatAndroidAnswered() {
        val r = Updates.Result()
        fun answer(code: Int) { r.onReceive(app, Intent(Updates.ACTION).putExtra(PackageInstaller.EXTRA_STATUS, code)) }
        answer(PackageInstaller.STATUS_FAILURE_ABORTED); assertTrue(core.updates.said, core.updates.said.startsWith("Instalação cancelada"))
        answer(PackageInstaller.STATUS_FAILURE_BLOCKED); assertTrue(core.updates.said.contains("Play Protect"))
        answer(PackageInstaller.STATUS_FAILURE_CONFLICT); assertTrue(core.updates.said.contains("outra assinatura"))
        assertEquals(Updates.Step.IDLE, core.updates.step)
        r.onReceive(app, Intent("de.outro.app").putExtra(PackageInstaller.EXTRA_STATUS, 0)); assertTrue("aceitou aviso de fora", core.updates.said.contains("outra assinatura"))
    }

    @Test fun oneCheckADayAndTheNoticeOpensTheScreen() {
        Updates.schedule(app); Updates.schedule(app)
        val jobs = app.getSystemService(JobScheduler::class.java).allPendingJobs.filter { it.id == Updates.Check.ID }
        assertEquals(1, jobs.size)
        assertEquals(Updates.SCREEN, MainActivity.screenFor(Intent().putExtra("screen", "atualizacoes")))
        assertNotNull(Navigation.find(Updates.SCREEN))
    }
}
