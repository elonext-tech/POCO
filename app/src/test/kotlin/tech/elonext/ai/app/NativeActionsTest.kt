package tech.elonext.ai.app

import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.elonext.ai.agent.DeviceCommands

/** The Android side of the catalogue: which address, which app, and what happens without the access or without the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 36], application = android.app.Application::class)
class NativeActionsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val device by lazy { AndroidDevice(app) }
    private fun run(said: String): DeviceCommands.Result = device.execute(DeviceCommands.parse(said), null)
    private fun opened(): Intent? = shadowOf(app).nextStartedActivity

    @Before fun front() { MainActivity.visible = true }

    private fun writeSettings(on: Boolean) = shadowOf(app.getSystemService(android.app.AppOpsManager::class.java))
        .setMode("android:write_settings", android.os.Process.myUid(), app.packageName, if (on) android.app.AppOpsManager.MODE_ALLOWED else android.app.AppOpsManager.MODE_ERRORED)

    @Test fun `busca no aplicativo usa o endereco dele, sem dizer que o resultado apareceu`() {
        val r = run("procura receitas no instagram")
        val i = opened()!!
        assertEquals("com.instagram.android", i.`package`)
        assertTrue(i.dataString!!.startsWith("https://www.instagram.com/explore/search/keyword/?q=receitas"))
        assertTrue(r.text, r.ok && !r.verified && r.text.startsWith("Pedi para abrir a busca por receitas no Instagram"))
    }

    @Test fun `configuracoes sem dizer de quem sao as do celular com outro aplicativo na frente e as do ELONEXT dentro dele`() {
        ElxApp.visible = false
        try {
            for (s in listOf("abre as configurações", "abra os ajustes")) { assertTrue(run(s).ok); assertEquals(s, Settings.ACTION_SETTINGS, opened()!!.action) }
            assertTrue(run("abre os ajustes do elonext").ok); assertEquals("Ajustes", opened()!!.getStringExtra("open"))
            ElxApp.visible = true
            assertTrue(run("abre as configurações").ok); assertEquals("Ajustes", opened()!!.getStringExtra("open"))
        } finally { ElxApp.visible = false }
    }

    @Test fun `sem o aplicativo abre no navegador e conta`() {
        shadowOf(app).checkActivities(true)
        val site = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.instagram.com/nasa/")).addCategory(Intent.CATEGORY_BROWSABLE)
        val browser = android.content.pm.ResolveInfo().apply { activityInfo = android.content.pm.ActivityInfo().apply { packageName = "com.browser"; name = "B"; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.browser" } } }
        @Suppress("DEPRECATION") shadowOf(app.packageManager).addResolveInfoForIntent(site, browser)
        val r = run("abre o perfil da nasa no instagram")
        assertNull(opened()?.`package`)
        assertTrue(r.text, r.ok && r.text.contains("pelo navegador"))
    }

    @Test fun `no HyperOS fora do aplicativo pede para abrir, manda o aviso e ensina uma vez`() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi"); org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        try {
            MainActivity.visible = false     // only the listening, as outside the app
            shadowOf(app.getSystemService(android.app.ActivityManager::class.java)).setProcesses(listOf(android.app.ActivityManager.RunningAppProcessInfo().apply {
                pid = android.os.Process.myPid(); processName = app.packageName; importance = android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE }))
            val nm = app.getSystemService(NotificationManager::class.java); shadowOf(nm).setNotificationsEnabled(true)
            val r = run("procura receitas no instagram")
            assertNotNull("também tenta abrir", opened())
            assertEquals("Não abriu? Toque aqui", shadowOf(nm).allNotifications.single().extras.getString(android.app.Notification.EXTRA_TITLE))
            assertTrue(r.text, r.ok && !r.verified && r.text.startsWith("Pedi para ") && !r.text.contains("Abri ") && r.text.contains("toque no aviso") && r.text.contains("segundo plano"))
            assertFalse(run("procura receitas no instagram").text.contains("segundo plano"))
            shadowOf(nm).setNotificationsEnabled(false); assertFalse(run("procura receitas no instagram").text.contains("toque no aviso"))
            nm.cancelAll(); MainActivity.visible = true
            assertFalse(run("procura receitas no instagram").text.contains("aviso")); assertTrue(shadowOf(nm).allNotifications.isEmpty())
        } finally { org.robolectric.shadows.ShadowBuild.setManufacturer("robolectric"); org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false) }
    }

    /** A phone that accepts the order and changes nothing, as with some external outputs. */
    @org.robolectric.annotation.Implements(android.media.AudioManager::class)
    class StuckVolume : org.robolectric.shadows.ShadowAudioManager() {
        @org.robolectric.annotation.Implementation override fun adjustStreamVolume(stream: Int, direction: Int, flags: Int) {}
        @org.robolectric.annotation.Implementation override fun isStreamMute(stream: Int) = muted
    }

    @Test @Config(shadows = [StuckVolume::class]) fun `silenciado so depois de conferir`() {
        app.getSystemService(android.media.AudioManager::class.java).setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 5, 0)
        muted = false; val no = run("silencia o som")
        assertTrue(no.text, !no.ok && no.text.contains("não deixou silenciar"))
        muted = true; val yes = run("silencia o som")
        assertTrue(yes.text, yes.verified && yes.text == "Som de mídia silenciado.")
    }
    private companion object { var muted = false }

    @org.robolectric.annotation.Implements(android.media.AudioManager::class)
    class FixedVolume : org.robolectric.shadows.ShadowAudioManager() { @org.robolectric.annotation.Implementation fun isVolumeFixed() = true }

    @Test @Config(shadows = [FixedVolume::class]) fun `volume fixo tem resposta propria`() {
        for (s in listOf("silencia o som", "aumenta o volume", "coloca o volume em 30%")) { val f = run(s); assertTrue(f.text, !f.ok && f.text.contains("fixo")) }
    }

    @Test fun `brilho muda so com o acesso, e e lido de volta`() {
        writeSettings(false)
        val no = run("coloca o brilho em 40%")
        assertEquals(Settings.ACTION_DISPLAY_SETTINGS, opened()!!.action)
        assertTrue(no.text, no.text.contains("Ajustar o brilho"))
        writeSettings(true)
        val yes = run("coloca o brilho em 40%")
        assertNull(opened())
        assertTrue(yes.text, yes.verified && yes.text == "Brilho em 40%.")
        assertEquals(102, Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS))
        assertEquals("Brilho em 60%.", run("aumenta o brilho").text)
    }

    @Test fun `nao perturbe muda so com o acesso`() {
        val nm = app.getSystemService(NotificationManager::class.java)
        assertTrue(run("ativa o não perturbe").text.contains("Permissões"))
        assertEquals(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS, opened()!!.action)
        shadowOf(nm).setNotificationPolicyAccessGranted(true)
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        val on = run("ativa o não perturbe")
        assertTrue(on.text, on.verified)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
        assertTrue(run("desativa o não perturbe").verified)
        assertNull(opened())
    }

    @Test fun `a versao instalada por arquivo explica o que nao faz`() {
        for (s in listOf("quantas notificações eu tenho", "quais avisos são importantes", "lê a última mensagem da Polly", "abre essa notificação", "resume minhas notificações")) {
            val r = run(s)
            assertFalse(s, r.ok)
            assertTrue("$s: ${r.text}", r.text.contains("não lê notificações"))
        }
        assertFalse(run("troca de aplicativo").ok)
    }

    @Test fun `cada estado de permissao tem o seu nome`() {
        assertEquals("Não suportada", PermissionCenter.state(false, false, true))
        assertEquals("Não autorizada", PermissionCenter.state(true, false, true))
        assertEquals("Autorizada", PermissionCenter.state(true, true, true))
        assertEquals("Serviço desconectado", PermissionCenter.state(true, true, false))
    }
}
