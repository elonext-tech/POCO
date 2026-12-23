package com.elonext.poco.instant.android

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AudioStream
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.MediaCommand
import com.elonext.poco.instant.contracts.SystemPanel
import com.elonext.poco.instant.contracts.VolumeChange
import com.elonext.poco.instant.deeplink.DeepLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class AndroidActionExecutorTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val packages = shadowOf(application.packageManager)
    private val audio = application.getSystemService(AudioManager::class.java)
    private val executor = AndroidActionExecutor(application)
    private val app = InstalledApp("org.example.app", "Exemplo")

    @After fun close() = executor.close()

    private fun screen(): ActivityController<Activity> = Robolectric.buildActivity(Activity::class.java).setup()

    private fun install(name: String = app.packageName) {
        val component = ComponentName(name, "$name.Main")
        packages.addActivityIfNotPresent(component)
        packages.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private fun run(action: Action): ActionResult = runBlocking { executor.execute(action) }
    private fun media(change: VolumeChange): ActionResult = run(Action.Volume(AudioStream.MEDIA, change))
    private fun level() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    private fun started(): Intent? = shadowOf(application).nextStartedActivity

    @Test fun `aplicativo aceito sem prova fica como enviado`() {
        install(); screen()
        assertEquals(ActionResult(ActionState.DISPATCHED), run(Action.OpenApp(app)))
        assertEquals(app.packageName, started()!!.component!!.packageName)
    }

    @Test fun `aplicativo e confirmado quando a nossa tela sai da frente`() {
        install()
        val screen = screen()
        val result = CoroutineScope(Dispatchers.Default).async { executor.execute(Action.OpenApp(app)) }
        val limit = System.nanoTime() + 5_000_000_000
        while (started() == null && System.nanoTime() < limit) Thread.sleep(5)
        screen.pause()
        assertEquals(ActionResult(ActionState.CONFIRMED), runBlocking { result.await() })
    }

    @Test fun `ausente desativado e sem tela inicial`() {
        screen()
        assertEquals(ActionReason.APP_NOT_INSTALLED, run(Action.OpenApp(app)).reason)
        packages.addActivityIfNotPresent(ComponentName(app.packageName, "x.NoLauncher"))
        assertEquals(ActionReason.NOT_LAUNCHABLE, run(Action.OpenApp(app)).reason)
        packages.getInternalMutablePackageInfo(app.packageName).applicationInfo!!.enabled = false
        assertEquals(ActionReason.APP_DISABLED, run(Action.OpenApp(app)).reason)
        assertEquals(ActionReason.APP_DISABLED, executor.unavailable(Action.OpenApp(app.copy(enabled = false)))!!.reason)
        assertNull(started())
    }

    @Test fun `em segundo plano nada e iniciado nem fingido`() {
        install()
        screen().pause()
        val link = Action.OpenLink(DeepLinks.build("maps_search", "praia")!!)
        listOf(Action.OpenApp(app), Action.OpenPanel(SystemPanel.WIFI), Action.Timer(60), Action.Alarm(7, 0), Action.Dial(null), link).forEach {
            assertEquals(it.toString(), ActionResult(ActionState.UNAVAILABLE, ActionReason.BACKGROUND_RESTRICTED), run(it))
        }
        assertNull(started())
    }

    @Test @Config(sdk = [28]) fun `antes do Android 10 o segundo plano ainda pode abrir`() {
        install()
        screen().pause()
        assertEquals(ActionResult(ActionState.DISPATCHED), run(Action.OpenApp(app)))
    }

    @Test fun `telas relogio e discador usam os pedidos publicos`() {
        screen()
        for ((panel, intent) in mapOf(SystemPanel.WIFI to Settings.ACTION_WIFI_SETTINGS, SystemPanel.BLUETOOTH to Settings.ACTION_BLUETOOTH_SETTINGS)) {
            val opened = run(Action.OpenPanel(panel))
            assertEquals("abrir a tela não liga nem desliga", ActionState.NEEDS_USER to ActionReason.OPENED_SYSTEM_SCREEN, opened.state to opened.reason)
            assertEquals(intent, started()!!.action)
        }
        assertEquals(ActionState.DISPATCHED, run(Action.OpenPanel(SystemPanel.CAMERA)).state)
        assertEquals(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA, started()!!.action)
        assertEquals(ActionResult(ActionState.DISPATCHED), run(Action.Timer(300)))
        started()!!.let {
            assertEquals(AlarmClock.ACTION_SET_TIMER, it.action)
            assertEquals(300, it.getIntExtra(AlarmClock.EXTRA_LENGTH, 0))
        }
        run(Action.Alarm(7, 30))
        started()!!.let { assertEquals(7 to 30, it.getIntExtra(AlarmClock.EXTRA_HOUR, -1) to it.getIntExtra(AlarmClock.EXTRA_MINUTES, -1)) }
        run(Action.Dial("190"))
        started()!!.let { assertEquals(Intent.ACTION_DIAL to "tel:190", it.action to it.dataString) }
        assertEquals(ActionReason.POLICY_PROTECTED, run(Action.Dial("*#06#")).reason)
        assertEquals(ActionState.FAILED, run(Action.Timer(0)).state)
        assertNull(started())
    }

    @Test fun `ninguem atende o pedido`() {
        screen()
        shadowOf(application).checkActivities(true)
        assertEquals(ActionReason.NO_HANDLER, run(Action.OpenPanel(SystemPanel.BATTERY)).reason)
        assertEquals(ActionReason.NO_HANDLER, run(Action.OpenLink(DeepLinks.build("maps_search", "praia")!!)).reason)
        assertEquals(ActionReason.APP_NOT_INSTALLED, run(Action.OpenLink(DeepLinks.build("whatsapp_message", "oi")!!)).reason)
    }

    @Test fun `link vai ao aplicativo certo e o perigoso nem existe`() {
        screen()
        run(Action.OpenLink(DeepLinks.build("youtube_search", "gols")!!))
        started()!!.let { assertEquals(Intent.ACTION_VIEW to "com.google.android.youtube", it.action to it.`package`) }
        org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage("br.sms")
        run(Action.OpenLink(DeepLinks.build("sms_message", "oi")!!))
        started()!!.let { assertEquals(listOf(Intent.ACTION_SENDTO, "smsto:?body=oi", "br.sms"), listOf(it.action, it.dataString, it.`package`)) }
        org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage(null)
        assertEquals("sem aplicativo padrão o texto não vai a outro", ActionReason.NO_HANDLER, run(Action.OpenLink(DeepLinks.build("sms_message", "oi")!!)).reason)
        assertNull(started())
        assertNull(DeepLinks.validate("intent://www.youtube.com/#Intent;end"))
    }

    @Test fun `volume usa o intervalo real e devolve o valor lido`() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        media(VolumeChange.Percent(100)).let { r -> assertEquals(ActionResult(ActionState.CONFIRMED, observed = 100), r); assertTrue("a espera do volume fica fora do despacho", r.confirmationNs > 0) }
        assertEquals(max, level())
        assertEquals(ActionResult(ActionState.UNAVAILABLE, ActionReason.AT_LIMIT, observed = 100), media(VolumeChange.Step(1)))
        assertEquals(ActionState.CONFIRMED, media(VolumeChange.Step(-2)).state)
        assertEquals(max - 2, level())
        assertEquals(ActionResult(ActionState.CONFIRMED, observed = 0), media(VolumeChange.Percent(0)))
        assertEquals(ActionResult(ActionState.UNAVAILABLE, ActionReason.AT_LIMIT, observed = 0), media(VolumeChange.Step(-1)))
        media(VolumeChange.Percent(50))
        assertEquals(Math.round(max / 2f), level())
    }

    @Test fun `pontos percentuais partem do volume atual`() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        media(VolumeChange.Percent(0))
        assertEquals(ActionState.CONFIRMED, media(VolumeChange.Points(20)).state)
        assertEquals(Math.round(max * 0.2f), level())
        val before = level()
        assertEquals(ActionState.CONFIRMED, media(VolumeChange.Points(1)).state)
        assertEquals("o arredondamento nunca anula o pedido", before + 1, level())
        media(VolumeChange.Points(-1))
        assertEquals(before, level())
        assertEquals(ActionResult(ActionState.CONFIRMED, observed = 100), media(VolumeChange.Points(100)))
        assertEquals(ActionResult(ActionState.UNAVAILABLE, ActionReason.AT_LIMIT, observed = 100), media(VolumeChange.Points(10)))
        assertEquals(ActionResult(ActionState.CONFIRMED, observed = 0), media(VolumeChange.Points(-100)))
        assertEquals(ActionResult(ActionState.UNAVAILABLE, ActionReason.AT_LIMIT, observed = 0), media(VolumeChange.Points(-10)))
    }

    @Test fun `cada fluxo muda sozinho`() {
        val streams = mapOf(AudioStream.MEDIA to AudioManager.STREAM_MUSIC, AudioStream.CALL to AudioManager.STREAM_VOICE_CALL,
            AudioStream.NOTIFICATION to AudioManager.STREAM_NOTIFICATION, AudioStream.ALARM to AudioManager.STREAM_ALARM)
        streams.values.forEach { audio.setStreamVolume(it, 1, 0) }
        for ((stream, id) in streams) {
            val others = streams.values.filter { it != id }.associateWith(audio::getStreamVolume)
            assertEquals(stream.name, ActionState.CONFIRMED, run(Action.Volume(stream, VolumeChange.Percent(100))).state)
            assertEquals(stream.name, audio.getStreamMaxVolume(id), audio.getStreamVolume(id))
            assertEquals(stream.name, others, others.keys.associateWith(audio::getStreamVolume))
        }
    }

    @Test fun `silenciar e reativar`() {
        media(VolumeChange.Percent(50))
        assertEquals(ActionState.CONFIRMED, media(VolumeChange.Mute).state)
        assertTrue(audio.isStreamMute(AudioManager.STREAM_MUSIC))
        val back = media(VolumeChange.Unmute)
        assertEquals(ActionState.CONFIRMED, back.state)
        assertTrue(back.observed!! > 0)
    }

    @Test @Config(shadows = [FixedVolume::class]) fun `volume fixo`() {
        assertEquals(ActionReason.VOLUME_FIXED, media(VolumeChange.Percent(10)).reason)
    }

    @Test @Config(shadows = [StuckVolume::class]) fun `volume que nao mudou nao e confirmado`() {
        assertEquals(0, level())
        assertEquals(ActionResult(ActionState.FAILED, ActionReason.SYSTEM_ERROR, 0, "volume unchanged"), media(VolumeChange.Step(1)))
    }

    @Test fun `nao perturbe protege as notificacoes`() {
        val manager = application.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        assertEquals(ActionState.CONFIRMED, run(Action.Volume(AudioStream.NOTIFICATION, VolumeChange.Percent(100))).state)
        shadowOf(manager).setNotificationPolicyAccessGranted(false)
        assertEquals(ActionReason.POLICY_PROTECTED, run(Action.Volume(AudioStream.NOTIFICATION, VolumeChange.Percent(0))).reason)
    }

    @Test fun `lanterna sem hardware`() {
        packages.setSystemFeature(PackageManager.FEATURE_CAMERA_FLASH, false)
        assertEquals(ActionResult(ActionState.UNAVAILABLE, ActionReason.NO_HARDWARE), run(Action.Flashlight(true)))
        packages.setSystemFeature(PackageManager.FEATURE_CAMERA_FLASH, true)
        assertEquals("sem câmera com flash", ActionReason.NO_HARDWARE, run(Action.Flashlight(true)).reason)
    }

    @Test fun `lanterna liga so a camera com flash`() {
        packages.setSystemFeature(PackageManager.FEATURE_CAMERA_FLASH, true)
        val cameras = application.getSystemService(CameraManager::class.java)
        listOf("0" to false, "1" to true).forEach { (id, flash) ->
            val traits = ShadowCameraCharacteristics.newCameraCharacteristics()
            shadowOf(traits).set(CameraCharacteristics.FLASH_INFO_AVAILABLE, flash)
            shadowOf(cameras).addCamera(id, traits)
        }
        val result = CoroutineScope(Dispatchers.Default).async { executor.execute(Action.Flashlight(true)) }
        while (!result.isCompleted) { ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        assertEquals(ActionResult(ActionState.CONFIRMED), runBlocking { result.await() })
        assertTrue(shadowOf(cameras).getTorchMode("1"))
    }

    @Test fun `midia sem nada tocando`() {
        MediaCommand.entries.forEach {
            run(Action.Media(it)).let { r -> assertEquals(it.name, ActionState.UNAVAILABLE to ActionReason.NO_MEDIA_SESSION, r.state to r.reason) }
        }
        assertEquals("só tocar envia a tecla", setOf(KeyEvent.KEYCODE_MEDIA_PLAY), shadowOf(audio).dispatchedMediaKeyEvents.map { it.keyCode }.toSet())
    }

    @Test fun `midia tocando recebe a tecla e so confirma o silencio real`() {
        shadowOf(audio).setIsMusicActive(true)
        assertEquals(ActionState.DISPATCHED, run(Action.Media(MediaCommand.NEXT)).state)
        assertEquals(ActionState.DISPATCHED, run(Action.Media(MediaCommand.PREVIOUS)).state)
        assertEquals("o som continuou", ActionState.DISPATCHED, run(Action.Media(MediaCommand.PAUSE)).state)
        val codes = shadowOf(audio).dispatchedMediaKeyEvents.map { it.keyCode }
        assertEquals(listOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PAUSE), codes)
    }

    @Test @Config(shadows = [PausingPlayer::class]) fun `pausa confirmada pelo silencio`() {
        shadowOf(audio).setIsMusicActive(true)
        assertEquals(ActionResult(ActionState.CONFIRMED), run(Action.Media(MediaCommand.PAUSE)))
    }

    @Test fun `manifesto so tem a permissao prevista`() {
        val info = application.packageManager.getPackageInfo(application.packageName, PackageManager.GET_PERMISSIONS)
        val permissions = info.requestedPermissions.orEmpty().toSet()
        assertTrue(permissions.toString(), "com.android.alarm.permission.SET_ALARM" in permissions)
        val forbidden = listOf("QUERY_ALL_PACKAGES", "CAMERA", "SEND_SMS", "CALL_PHONE", "INTERNET", "READ_CONTACTS")
        assertTrue(permissions.toString(), permissions.none { it.substringAfterLast('.') in forbidden })
    }

    @Implements(AudioManager::class)
    class FixedVolume : ShadowAudioManager() {
        @Implementation fun isVolumeFixed(): Boolean = true
    }

    @Implements(AudioManager::class)
    class StuckVolume : ShadowAudioManager() {
        @Implementation public override fun setStreamVolume(streamType: Int, index: Int, flags: Int) = Unit
    }

    @Implements(AudioManager::class)
    class PausingPlayer : ShadowAudioManager() {
        @Implementation public override fun dispatchMediaKeyEvent(keyEvent: KeyEvent) {
            super.dispatchMediaKeyEvent(keyEvent)
            setIsMusicActive(false)
        }
    }
}
