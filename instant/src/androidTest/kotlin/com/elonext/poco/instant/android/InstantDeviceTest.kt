package com.elonext.poco.instant.android

import android.app.Activity
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AudioStream
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.instant.contracts.MediaCommand
import com.elonext.poco.instant.contracts.SystemPanel
import com.elonext.poco.instant.contracts.VolumeChange
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tela em branco só para o teste estar em primeiro plano. */
class HostActivity : Activity()

@RunWith(AndroidJUnit4::class)
class InstantDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val audio = context.getSystemService(AudioManager::class.java)
    private val executor = AndroidActionExecutor(context)

    @After fun close() = executor.close()

    private fun host(): Activity =
        instrumentation.startActivitySync(Intent(context, HostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun run(action: Action): ActionResult = runBlocking { executor.execute(action) }
    private fun media(change: VolumeChange): ActionResult = run(Action.Volume(AudioStream.MEDIA, change))

    private fun report(name: String, value: String) {
        Log.i("PocoInstant", "$name=$value")
        instrumentation.sendStatus(0, Bundle().apply { putString("poco.instant.$name", value) })
    }

    @Test fun volumeDeMidiaMudaDeVerdadeEVolta() {
        val stream = AudioManager.STREAM_MUSIC
        val original = audio.getStreamVolume(stream)
        try {
            val high = media(VolumeChange.Percent(60))
            if (audio.isVolumeFixed) {
                assertEquals(ActionReason.VOLUME_FIXED, high.reason)
            } else {
                assertEquals(high.toString(), ActionState.CONFIRMED, high.state)
                val before = audio.getStreamVolume(stream)
                assertEquals(ActionState.CONFIRMED, media(VolumeChange.Step(-1)).state)
                assertEquals(before - 1, audio.getStreamVolume(stream))
                assertEquals(ActionState.CONFIRMED, media(VolumeChange.Points(-1)).state)
                assertEquals(before - 2, audio.getStreamVolume(stream))
                assertEquals(0, media(VolumeChange.Percent(0)).observed)
                assertEquals(ActionReason.AT_LIMIT, media(VolumeChange.Step(-1)).reason)
            }
        } finally {
            audio.setStreamVolume(stream, original, 0)
        }
        assertEquals(original, audio.getStreamVolume(stream))
    }

    @Test fun catalogoRealSemQueryAllPackages() {
        val apps = runBlocking { AndroidAppCatalog(context).installed() }
        report("apps", apps.size.toString())
        assertTrue("nenhum aplicativo visível", apps.isNotEmpty())
        assertTrue(apps.all { it.label.isNotBlank() })
        assertEquals("pacotes repetidos", apps.size, apps.map { it.packageName }.toSet().size)
        val launchable = apps.filter { it.enabled }.count { context.packageManager.getLaunchIntentForPackage(it.packageName) != null }
        assertEquals("todo ativo do catálogo pode ser aberto", apps.count { it.enabled }, launchable)
    }

    @Test fun configuracoesAbremEConfirmam() {
        host()
        val result = run(Action.OpenPanel(SystemPanel.SETTINGS))
        report("settings", result.toString())
        // As imagens reduzidas do Android 11 e 16 não têm Configurações: aí a única resposta certa é dizer isso.
        if (context.packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0) == null) {
            assertEquals(result.toString(), ActionReason.NO_HANDLER, result.reason)
            return
        }
        assertEquals(result.toString(), ActionState.CONFIRMED, result.state)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assertEquals(ActionReason.BACKGROUND_RESTRICTED, run(Action.OpenPanel(SystemPanel.WIFI)).reason)
        }
    }

    @Test fun aplicativoRealDoCatalogoAbre() {
        val app = runBlocking { AndroidAppCatalog(context).installed() }.first { it.enabled }
        host()
        val result = run(Action.OpenApp(app))
        report("open", "${app.packageName} $result")
        assertEquals(result.toString(), ActionState.CONFIRMED, result.state)
    }

    @Test fun aplicativoAusente() {
        val activity = host()
        assertEquals(ActionReason.APP_NOT_INSTALLED, run(Action.OpenApp(InstalledApp("org.example.absent", "Ausente"))).reason)
        instrumentation.runOnMainSync(activity::finish)
    }

    @Test fun midiaSemNadaTocando() {
        assertFalse("há som tocando no aparelho de teste", audio.isMusicActive)
        assertEquals(ActionReason.NO_MEDIA_SESSION, run(Action.Media(MediaCommand.PAUSE)).reason)
    }

    @Test fun lanternaRespeitaOHardware() {
        val available = executor.unavailable(Action.Flashlight(true)) == null
        val on = run(Action.Flashlight(true))
        val off = run(Action.Flashlight(false))
        report("flashlight", "$on / $off")
        if (!available) assertEquals(ActionReason.NO_HARDWARE, on.reason)
        assertEquals("$on / $off", on.done, off.done)
    }

    /** O caminho inteiro no Android de verdade: expressões regulares, recursos e serialização se comportam diferente do computador. */
    @Test fun motorCompletoEntendeOsComandos() {
        val sent = mutableListOf<Action>()
        val recorder = object : ActionExecutor {
            override fun unavailable(action: Action): ActionResult? = null
            override suspend fun execute(action: Action): ActionResult = ActionResult(ActionState.CONFIRMED).also { sent += action }
        }
        val engine = InstantResponseFactory.create(context, PocoEngineFactory.create(context), recorder)
        val wrong = runBlocking {
            assertEquals(null, engine.warmUp())
            engine.handle(InstantRequest("Não abre o WhatsApp"))
            EXPECTED.filter { (text, command) -> engine.handle(InstantRequest(text)).also { assertTrue(text, it.response.isNotBlank()) }.commandId != command }
        }
        engine.close()
        assertEquals(emptyMap<String, String>(), wrong)
        assertTrue(sent.toString(), Action.Flashlight(true) in sent && Action.Media(MediaCommand.PAUSE) in sent)
        assertFalse("negação executou", sent.any { it is Action.OpenApp && it.app.packageName == "com.whatsapp" })
    }

    /** Só mede e relata: emulador não representa um POCO. */
    @Test fun tempoDeDespacho() {
        val absent = Action.OpenApp(InstalledApp("org.example.absent", "Ausente"))
        val activity = host()
        run(absent)
        val micros = List(200) {
            val start = System.nanoTime()
            assertEquals(ActionReason.APP_NOT_INSTALLED, run(absent).reason)
            (System.nanoTime() - start) / 1000
        }.sorted()
        instrumentation.runOnMainSync(activity::finish)
        report("dispatch_us", "p50=${micros[100]} p95=${micros[190]} max=${micros.last()}")
    }

    private companion object {
        val EXPECTED = mapOf(
            "Abre o Zap" to "app.open", "Abre FF" to "app.open", "Abre a câmera" to "panel.camera", "Abre configurações" to "panel.settings",
            "Liga a lanterna" to "light.on", "Desliga a lanterna" to "light.off", "Coloca o volume em 30%" to "volume.set",
            "Aumenta o volume" to "volume.up", "Baixa o volume" to "volume.down", "Pausa a música" to "media.pause", "Próxima música" to "media.next",
            "Que horas são?" to "util.time", "Qual é a data de hoje?" to "util.date", "Calcula 25 vezes 12" to "util.calc", "Quanto é 15% de 200?" to "util.calc", "raiz de 2,25" to "util.calc",
            "quantos metros tem 3 km" to "util.convert", "quantos dias faltam para 25 de dezembro" to "util.days_until",
            "Coloca um temporizador de cinco minutos" to "timer.set", "Me acorda às sete" to "alarm.set", "procura gols no youtube" to "link.youtube_search",
            "Abre um aplicativo inexistente" to "app.open", "Cancela o comando anterior" to "control.cancel", "qual a minha senha" to "system.password",
        )
    }
}
