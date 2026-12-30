package tech.elonext.ai.app

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSpeechRecognizer
import tech.elonext.ai.voice.EarLadder

/** Os reconhecedores do Android, com os de mentira do Robolectric: qual é escolhido, o que recebe e o que é dito quando falha. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@Suppress("DEPRECATION")
class PhoneEarsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("elonext", Context.MODE_PRIVATE)
    private val ears = PhoneEars(app, prefs)

    @org.junit.Before fun up() = ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
    private fun install(pkg: String, system: Boolean) = shadowOf(app.packageManager).addResolveInfoForIntent(Intent(RecognitionService.SERVICE_INTERFACE), ResolveInfo().apply {
        serviceInfo = ServiceInfo().apply { packageName = pkg; name = "$pkg.Rec"; exported = true; applicationInfo = ApplicationInfo().apply { packageName = pkg; flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0 } }
    })
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()
    private fun recognizer(): ShadowSpeechRecognizer { repeat(200) { idle(); ShadowSpeechRecognizer.getLatestSpeechRecognizer()?.let { val s = Shadow.extract<ShadowSpeechRecognizer>(it); if (s.lastRecognizerIntent != null && !s.isDestroyed) return s }; Thread.sleep(5) }; error("não abriu") }
    private fun <T> wait(f: CompletableFuture<T>): T { repeat(400) { idle(); if (f.isDone) return f.get(); Thread.sleep(5) }; return f.get(1, TimeUnit.SECONDS) }
    private fun said(t: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(t)) }

    @Test fun neverChoosesItselfNorItsOtherEdition() {
        install("tech.elonext.ai", false); install("tech.elonext.ai.homologacao", false)
        assertNull("só existe o próprio aplicativo", ears.usual())
        android.provider.Settings.Secure.putString(app.contentResolver, "voice_recognition_service", "tech.elonext.ai/.Dictate")
        assertNull(ears.usual())
        install("com.loja.outro", false); install("com.google.voz", true)
        assertEquals("o do sistema antes de um instalado", "com.google.voz", ears.usual()!!.packageName)
        android.provider.Settings.Secure.putString(app.contentResolver, "voice_recognition_service", "com.loja.outro/com.loja.outro.Rec")
        assertEquals("a escolha do dono no Android vale", ComponentName("com.loja.outro", "com.loja.outro.Rec"), ears.usual())
    }

    @Test fun theUsualOneWaitsForTheOwnersYes() {
        install("com.google.voz", true)
        prefs.edit().putBoolean("phone_ears_allowed", true).commit()      // o sim antigo não cobria conversa nem bolha
        val e = ears.ear(false)
        assertFalse("pode sair do celular", e.local())
        assertFalse("nomes de aplicativos e pessoas não vão a ele", e.usesNames())
        assertNotNull(e.missing()); assertNull(ears.turnBy())
        ears.allow(true)
        assertNull(e.missing()); assertEquals(false, ears.turnBy())
    }

    @Test fun theSoundAlreadyCapturedIsGivenAndTheMicrophoneIsNotOpenedAgain() {
        install("com.google.voz", true); ears.allow(true)
        val pcm = FloatArray(16000) { 0.5f }
        val f = CompletableFuture.supplyAsync { ears.ear(false).hear(pcm, 16000, "Zap/Rosa") }
        val r = recognizer(); val i = r.lastRecognizerIntent
        assertEquals(16000, i.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 0))
        assertEquals(1, i.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 0))
        assertEquals("pt-BR", i.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertNotNull(i.getParcelableExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, ParcelFileDescriptor::class.java))
        assertEquals(arrayListOf("Zap", "Rosa"), i.getStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS))
        Thread.sleep(50); r.triggerOnResults(said(" que horas são "))
        assertEquals("que horas são", wait(f))
        assertTrue("solta o reconhecedor", r.isDestroyed)
    }

    @Test fun errorsBecomeAReasonAndSilenceIsNotOne() {
        assertNull(PhoneEars.trouble(SpeechRecognizer.ERROR_NO_MATCH)); assertNull(PhoneEars.trouble(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertTrue(PhoneEars.trouble(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE).lasting)
        assertFalse(PhoneEars.trouble(SpeechRecognizer.ERROR_RECOGNIZER_BUSY).lasting)
        for (c in 1..15) PhoneEars.trouble(c)?.let { assertFalse(it.message!!, it.message!!.contains(Regex("[0-9]|ERROR"))) }
    }

    @Test fun theLadderCancelsWhoHangsAndGoesOn() {
        install("com.google.voz", true); ears.allow(true)
        val real = ears.ear(false)
        val slow = object : EarLadder.Ear by real { override fun cancel() = real.cancel(); override fun patienceMs(audioMs: Int) = 1_500L; override fun missing(): String? = null }
        val next = object : EarLadder.Ear { override fun id() = "outro"; override fun local() = true; override fun missing(): String? = null; override fun hear(p: FloatArray, r: Int, n: String) = "ouvi" }
        val ladder = EarLadder({ true }, System::currentTimeMillis, slow, next)
        val f = CompletableFuture.supplyAsync { ladder.transcribe(FloatArray(1600), 16000) }
        val r = recognizer()
        assertEquals("ouvi", wait(f))
        idle(); assertTrue(r.isDestroyed)
        assertEquals("outro", ladder.id())
        ladder.close()
    }

    @Test fun withoutPortugueseTheOnDeviceOneIsNotOffered() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        fun answer(s: RecognitionSupport): PhoneEars.Support {
            val f = CompletableFuture.supplyAsync { ears.check(3000) }
            idle()
            repeat(100) { if (!f.isDone) { idle(); ShadowSpeechRecognizer.getLatestSpeechRecognizer()?.let { r -> val x = Shadow.extract<ShadowSpeechRecognizer>(r); if (!x.isDestroyed) try { x.triggerSupportResult(s) } catch (e: NullPointerException) { } }; Thread.sleep(5) } }
            return wait(f)
        }
        assertEquals(PhoneEars.Support.DOWNLOADABLE, answer(RecognitionSupport.Builder().addSupportedOnDeviceLanguage("pt-BR").addInstalledOnDeviceLanguage("en-US").build()))
        assertEquals("falta baixar o português no reconhecimento do Android", ears.ear(true).missing())
        assertEquals(PhoneEars.Support.NONE, answer(RecognitionSupport.Builder().addSupportedOnDeviceLanguage("en-US").build()))
        assertEquals(PhoneEars.Support.READY, answer(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("pt-BR").build()))
        assertNull(ears.ear(true).missing()); assertTrue(ears.ear(true).local())
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
    }

    @Test @Config(sdk = [30]) fun olderAndroidHearsOneTurnWithItsOwnMicrophone() {
        install("com.google.voz", true); ears.allow(true)
        assertNotNull("não recebe som pronto", ears.ear(false).missing())
        val seen = ArrayList<String>()
        ears.listen(false, object : PhoneEars.Live {
            override fun ready() { seen += "pronto" }
            override fun recognizing() { seen += "reconhecendo" }
            override fun text(t: String) { seen += "texto:$t" }
            override fun failed(w: String) { seen += "falhou:$w" }
        })
        val r = recognizer()
        assertTrue("nada é dito antes de abrir", seen.isEmpty())
        r.triggerOnReadyForSpeech(Bundle()); r.triggerOnEndOfSpeech(); r.triggerOnResults(said("abre o mapa")); r.triggerOnError(SpeechRecognizer.ERROR_CLIENT)
        assertEquals(listOf("pronto", "reconhecendo", "texto:abre o mapa"), seen)
    }

    @Test fun whoNeverAnswersIsLeftAndItIsSaid() {
        install("com.google.voz", true); ears.allow(true)
        for (opens in listOf(false, true)) {
            var why = ""
            ears.listen(false, object : PhoneEars.Live {
                override fun ready() {}
                override fun text(t: String) { why = "texto" }
                override fun failed(w: String) { why = w }
            })
            val r = recognizer()
            if (opens) { r.triggerOnReadyForSpeech(Bundle()); r.triggerOnEndOfSpeech() }
            assertEquals("", why)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(13))
            assertEquals("o reconhecimento do celular não respondeu", why); assertTrue(r.isDestroyed)
        }
    }

    @Test @Config(sdk = [31], shadows = [Android12Recognizer::class]) fun android12WithoutPortugueseIsTriedOnceAndTheNextOneHears() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        install("com.google.voz", true); ears.allow(true)
        ears.check(1000)
        assertEquals(true, ears.turnBy())
        var why = ""
        ears.listen(true, object : PhoneEars.Live { override fun ready() {}; override fun text(t: String) {}; override fun failed(w: String) { why = w } })
        recognizer().triggerOnError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        assertTrue(why, why.contains("português"))
        assertEquals("o próximo degrau", false, ears.turnBy())
        ears.check(1000); assertEquals("a consulta do Android 12 não desmente a falha", false, ears.turnBy())
        assertEquals("vale depois de fechar o aplicativo", false, PhoneEars(app, prefs).turnBy())
        ears.allow(false); assertNull(ears.turnBy())
    }

    @Test fun anAndroidThatCannotSayAndThenFailsIsNotInsistedOn() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        fun ask() { val f = CompletableFuture.supplyAsync { ears.check(3000) }; repeat(200) { if (!f.isDone) { idle(); ShadowSpeechRecognizer.getLatestSpeechRecognizer()?.let { r -> val x = Shadow.extract<ShadowSpeechRecognizer>(r); if (!x.isDestroyed) try { x.triggerSupportError(SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT) } catch (e: NullPointerException) { } }; Thread.sleep(5) } }; wait(f) }
        ask(); assertEquals(true, ears.turnBy())
        ears.listen(true, object : PhoneEars.Live { override fun ready() {}; override fun text(t: String) {}; override fun failed(w: String) {} })
        recognizer().triggerOnError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        ask()
        assertNull(ears.turnBy()); assertNotNull(ears.ear(true).missing())
    }

    @Test fun aDownloadThatEndedLaterIsNoticed() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        PhoneEars::class.java.getDeclaredField("onDevice").apply { isAccessible = true }.set(ears, PhoneEars.Support.DOWNLOADING)
        android.os.SystemClock.sleep(60_000)
        assertEquals("o Android ainda está baixando o português", ears.ear(true).missing())
        idle()
        Shadow.extract<ShadowSpeechRecognizer>(ShadowSpeechRecognizer.getLatestSpeechRecognizer()!!).triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("pt-BR").build())
        idle()
        assertNull(ears.ear(true).missing())
    }

    @Test fun aGoodAnswerBeforeTheEndOfTheSoundIsUsed() {
        install("com.google.voz", true); ears.allow(true)
        val f = CompletableFuture.supplyAsync { ears.ear(false).hear(FloatArray(16000 * 12) { 0.5f }, 16000, "") }
        val r = recognizer()
        val sound = ParcelFileDescriptor.AutoCloseInputStream(r.lastRecognizerIntent.getParcelableExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, ParcelFileDescriptor::class.java)!!)
        var got = 0; val b = ByteArray(4096); while (got < 150_000) got += sound.read(b)
        Thread.sleep(50)
        r.triggerOnResults(said("abre o mapa"))
        assertEquals("abre o mapa", wait(f))
        assertNull(ears.ear(false).missing())
    }

    @Test fun aQuestionWithoutAnswerLetsTheRecognizerGo() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val f = CompletableFuture.supplyAsync { ears.check(50) }
        wait(f); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(20))
        assertTrue(Shadow.extract<ShadowSpeechRecognizer>(ShadowSpeechRecognizer.getLatestSpeechRecognizer()!!).isDestroyed)
    }

    /** O cano do Robolectric não enche como o do Android: a conta do que foi lido é provada à parte. */
    @Test fun whoReadPartOfTheSoundDidHearIt() {
        assertTrue(PhoneEars.read(true, 10)); assertTrue(PhoneEars.read(false, 64 * 1024 + 4096)); assertFalse("só coube no cano", PhoneEars.read(false, 64 * 1024))
    }

    @Test fun theOwnersNamesGoOnlyToTheRecognizerInsideThePhone() {
        install("com.google.voz", true); ears.allow(true); ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        ears.names = java.util.function.Supplier { "Aurora, Zé do Bar" }
        val live = object : PhoneEars.Live { override fun ready() {}; override fun text(t: String) {}; override fun failed(w: String) {} }
        fun names(device: Boolean): List<String>? { val t = ears.listen(device, live); val i = recognizer().lastRecognizerIntent; t.cancel(); idle(); return i.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_BIASING_STRINGS) }
        assertTrue(names(true)!!.contains("Aurora"))
        assertNull("pode sair do celular", names(false))
    }
}
