package tech.elonext.ai.app

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import java.io.File
import java.io.RandomAccessFile
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowSpeechRecognizer
import tech.elonext.ai.governor.BackgroundEngine.PauseReason
import tech.elonext.ai.governor.BackgroundEngine.State
import tech.elonext.ai.voice.SpeechEngines

/** Cada estado da voz, com microfone e motores de teste: "ouvindo" só com som chegando de verdade. API 28 pelo motivo do AudioCaptureTest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@Suppress("DEPRECATION")
class VoiceStatesTest {
    private val app = RuntimeEnvironment.getApplication()
    private lateinit var core: Core
    private lateinit var voice: VoiceStack
    private val seen = Collections.synchronizedList(ArrayList<String>())
    private val said = Collections.synchronizedList(ArrayList<String>())
    private val problems = Collections.synchronizedList(ArrayList<String>())
    @Volatile private var level = 0          // 0: só zeros; 50: sala quieta; 9000: fala
    @Volatile private var heard = "que horas são"
    @Volatile private var broken = false

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()
    private fun until(what: String, ok: () -> Boolean) { repeat(800) { idle(); if (ok()) return; Thread.sleep(10) }; error("$what; estado ${core.background.state()}, visto $seen, problemas $problems") }

    @Before fun up() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        ShadowAudioRecord.setSourceProvider { object : ShadowAudioRecord.AudioRecordSource {
            var n = 0
            override fun readInShortArray(a: ShortArray, off: Int, size: Int, blocking: Boolean): Int { Thread.sleep(4); for (i in 0 until size) a[off + i] = if (n++ % 2 == 0) level.toShort() else (-level).toShort(); return size }
        } }
        VoiceStack.opener = object : VoiceStack.Opener {
            override fun vad(model: File) = object : SpeechEngines.Vad {
                override fun frameSize() = 512
                override fun speechProbability(f: FloatArray) = if (f.any { Math.abs(it) > 0.1f }) 0.95f else 0.01f
                override fun reset() {}
                override fun close() {}
            }
            override fun recognizer(id: String, model: File, pieces: String?, threads: Int) = object : SpeechEngines.Recognizer {
                override fun id() = id
                override fun transcribe(p: FloatArray, r: Int): String { if (broken) throw IllegalStateException("modelo quebrado"); return heard }
                override fun close() {}
            }
        }
        core = Core.get(app)
        core.context.applicationInfo.nativeLibraryDir = app.cacheDir.path     // Core may come from an earlier test class, with the application of then
        core.prefs.edit().putBoolean("voice_speak", false).putString("voice_wake", "Jarvis").commit()
        voice = core.voice()
        core.prefs.edit().putBoolean("voice_speak", false).commit()     // the first one of the process moves old settings and drops this
        voice.setView(object : VoiceStack.View {
            override fun onState(s: String) { seen += s }
            override fun onUser(t: String) { said += t }
            override fun onError(m: String) { problems += m }
        })
        install(VoiceStack.VAD)
    }
    @After fun down() { voice.stop(); voice.unload(); ShadowAudioRecord.clearSource(); VoiceStack.opener = object : VoiceStack.Opener {}; VoiceStack.spotters = java.util.function.Function { LightNames.open(it) }; LightNames.learner = learner; core.prefs.edit().putString("voice_wake", "Jarvis").commit(); for (id in listOf(VoiceStack.VAD, PACK)) core.installer.remove(core.catalog.first { it.id == id }) ; core.prefs.edit().remove(PhoneEars.ALLOWED).commit(); voice.earsChanged() }

    /** Arquivos do tamanho certo e vazios (sem ocupar disco): os motores de teste não os leem. */
    private fun install(id: String) {
        val s = core.catalog.first { it.id == id }; val f = core.installer.fileFor(s)
        fun hollow(x: File, n: Long) { x.parentFile!!.mkdirs(); RandomAccessFile(x, "rw").use { it.setLength(n) } }
        if (s.isBundle) s.files.forEach { hollow(File(f, it.path), it.sizeBytes) } else hollow(f, s.sizeBytes)
        core.db.exec("INSERT OR REPLACE INTO model_registry(id, manifest, state, path, installed) VALUES (?,?,?,?,?)", id, "{}", "INSTALLED", f.absolutePath, 1L)
        voice.earsChanged()
    }
    private fun phone() {
        shadowOf(app.packageManager).addResolveInfoForIntent(Intent(RecognitionService.SERVICE_INTERFACE), ResolveInfo().apply {
            serviceInfo = ServiceInfo().apply { packageName = "com.google.voz"; name = "com.google.voz.Rec"; exported = true; applicationInfo = ApplicationInfo().apply { packageName = "com.google.voz"; flags = ApplicationInfo.FLAG_SYSTEM } } })
        voice.phoneEars.allow(true); voice.earsChanged()
    }
    private fun recognizer(): ShadowSpeechRecognizer { var s: ShadowSpeechRecognizer? = null; until("o reconhecedor do celular não abriu") { s = ShadowSpeechRecognizer.getLatestSpeechRecognizer()?.let { Shadow.extract<ShadowSpeechRecognizer>(it) }; s?.lastRecognizerIntent != null && !s!!.isDestroyed }; return s!! }

    @Test fun aMicrophoneWithoutSoundIsNeverCalledListening() {
        install(PACK)
        voice.control { voice.openSession() }
        until("não abriu") { core.background.state() == State.STARTING }
        Thread.sleep(300); idle()
        assertEquals(State.STARTING, core.background.state())
        assertFalse("$seen", seen.any { it.startsWith("ouvindo") })
        level = 50
        until("o som chegou e nada mudou") { core.background.state() == State.LISTENING }
        assertTrue("$seen", "ouvindo" in seen)
    }

    /** Another app keeps the microphone, or the phone gives only zeros: what is answered is still shown, and "ready to hear" is not said. */
    @Test fun anAnswerIsShownAlsoWhileTheMicrophoneGivesNothing() {
        install(PACK)
        voice.control { voice.start(true) }
        until("não abriu") { core.background.state() == State.STARTING }
        assertTrue(voice.opening()); assertEquals(tech.elonext.ai.design.AssistantState.INICIALIZANDO, voice.shows(false))
        val s = org.robolectric.Robolectric.buildService(VoiceService::class.java).create().get()
        fun f(n: String) = VoiceService::class.java.getDeclaredField(n).apply { isAccessible = true }
        fun key() = VoiceService::class.java.getDeclaredMethod("key").apply { isAccessible = true }.invoke(s) as String
        f("core").set(s, core); f("opened").set(s, true)
        assertEquals("opening", key())
        val sounds = VoiceStack::class.java.getDeclaredMethod("sounds", Boolean::class.java, Boolean::class.java).apply { isAccessible = true }
        sounds.invoke(voice, true, true)
        assertEquals("fala e ninguém vê", tech.elonext.ai.design.AssistantState.RESPONDENDO, voice.shows(false))
        fun flush() { val l = java.util.concurrent.CountDownLatch(1); voice.control { l.countDown() }; assertTrue(l.await(5, java.util.concurrent.TimeUnit.SECONDS)) }
        val told = java.util.concurrent.CopyOnWriteArrayList<String>()
        val w = object : VoiceStack.View { override fun onStage(s: String?) { told += "etapa $s" }; override fun onState(s: String?) { told += "estado $s" } }
        flush(); voice.addView(w)
        sounds.invoke(voice, true, false); flush()
        assertTrue("a cápsula ficou aberta: ninguém avisou que a fala acabou", told.isNotEmpty())
        voice.removeView(w)
        assertEquals(tech.elonext.ai.design.AssistantState.INICIALIZANDO, voice.shows(false))
        level = 50; until("o som chegou") { core.background.state() == State.IDLE }
        assertTrue(key(), key().startsWith("on "))
        fun v(n: String) = VoiceStack::class.java.getDeclaredField(n).apply { isAccessible = true }
        assertTrue(core.background.to(State.LISTENING, "teste"))
        v("silencedNow").set(voice, true); v("busy").set(voice, true)
        assertNotEquals("mudo no meio do pedido e diz que ouve", tech.elonext.ai.design.AssistantState.ESCUTANDO, voice.shows(true))
        v("busy").set(voice, false); assertEquals(tech.elonext.ai.design.AssistantState.PAUSADO, voice.shows(true))
        v("silencedNow").set(voice, false)
        s.onDestroy()
        VoiceStack::class.java.getDeclaredField("soundEnded").apply { isAccessible = true }.set(voice, -1000L)     // the clock of the tests stands still: the 300 ms after a sound would never end
    }

    @Test fun oneRequestFromTheTapToTheAnswer() {
        install(PACK); level = 50
        voice.control { voice.openSession() }
        until("não ouviu") { core.background.state() == State.LISTENING }
        level = 9000; Thread.sleep(80); level = 50
        until("não respondeu") { said.isNotEmpty() && core.background.state() == State.LISTENING }
        assertEquals("que horas são", said[0])
        val states = core.background.history().map { it.to }
        assertTrue("$states", states.containsAll(listOf(State.STARTING, State.LISTENING, State.RECOGNIZING, State.THINKING)))
        voice.endSession()
        until("não fechou") { core.background.state() == State.STOPPED && !voice.listening() }
    }

    @Test fun waitingForTheNameIsNotListeningAndPauseClosesTheMicrophone() {
        install(PACK); level = 50
        assertTrue(voice.canBeCalled())
        voice.control { voice.start(true) }
        until("não ficou à espera") { core.background.state() == State.IDLE }
        assertFalse("$seen", "ouvindo" in seen)
        voice.pause(); until("não pausou") { core.background.state() == State.PAUSED && !voice.listening() }
        level = 0; voice.resume()
        until("não reabriu") { core.background.state() == State.RECOVERING }
        level = 50
        until("não voltou") { core.background.state() == State.IDLE }
        voice.control { voice.pauseFor(PauseReason.CALL) }
        until("a ligação não pausou") { core.background.state() == State.PAUSED }
    }

    @Test fun withoutAnybodyToRecognizeItRefusesWithTheReason() {
        assertFalse(voice.canBeCalled()); assertFalse(voice.canHear())
        var why = ""
        try { voice.start(true) } catch (e: IllegalStateException) { why = e.message!! }
        assertTrue(why, why.contains("Voz sem internet") && why.contains("bolha"))
        assertEquals(State.STOPPED, core.background.state())
        assertFalse(voice.listening())
    }

    @Test fun withoutThePackThePhoneHearsWithItsOwnMicrophoneAndTheConversationGoesOn() {
        phone(); level = 50
        assertTrue(voice.canHear()); assertFalse("fora do celular ninguém ouve o ambiente", voice.canBeCalled())
        voice.control { voice.openSession() }
        val r = recognizer()
        assertEquals("antes de abrir não está ouvindo", State.STARTING, core.background.state())
        assertFalse("um microfone por vez", ShadowSpeechRecognizer.getLatestSpeechRecognizer() == null || seen.contains("ouvindo"))
        r.triggerOnReadyForSpeech(Bundle()); until("não ouviu") { core.background.state() == State.LISTENING }
        r.triggerOnResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("que horas são")) })
        until("não respondeu") { said.isNotEmpty() }
        var second = r; until("a conversa não continuou") { second = Shadow.extract(ShadowSpeechRecognizer.getLatestSpeechRecognizer()); second !== r }
        until("o segundo turno não abriu") { second.lastRecognizerIntent != null }
        second.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        until("não fechou") { core.background.state() == State.STOPPED }
    }

    @Test fun aTapWithNothingSaidIsAnswered() {
        phone(); voice.control { voice.openSession() }
        val r = recognizer(); r.triggerOnReadyForSpeech(Bundle())
        r.triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        until("silêncio") { problems.any { it.startsWith("Não ouvi nada") } }
        until("não fechou") { core.background.state() == State.STOPPED }
    }

    @Test @Config(sdk = [31], shadows = [Android12Recognizer::class]) fun whenTheOneOnTheDeviceHasNoPortugueseTheSameTapGoesToTheNext() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        phone(); voice.control { voice.openSession() }
        val first = recognizer(); first.triggerOnError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        until("não passou ao próximo") { val s = Shadow.extract<ShadowSpeechRecognizer>(ShadowSpeechRecognizer.getLatestSpeechRecognizer()!!); s !== first && !s.isDestroyed && s.lastRecognizerIntent != null }
        assertTrue("$problems", problems.isEmpty())
        val second = recognizer(); second.triggerOnReadyForSpeech(Bundle())
        second.triggerOnResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("que horas são")) })
        until("não respondeu") { said.isNotEmpty() }
        voice.stop(); voice.phoneEars.allow(false)
        assertFalse("ninguém mais ouve", voice.canHear())
    }

    @Test fun takingBackTheYesClosesThePhonesRecognizerAtOnce() {
        phone(); voice.control { voice.openSession() }
        val r = recognizer(); r.triggerOnReadyForSpeech(Bundle()); until("não ouviu") { core.background.state() == State.LISTENING }
        val a = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.show("Voz")
        fun all(v: android.view.View): List<android.view.View> = listOf(v) + (if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList())
        var row: android.view.View? = null
        until("falta a chave em Ajustes") { val t = all(a.window.decorView).firstOrNull { it is android.widget.TextView && it.text.toString() == "Reconhecimento do celular" }; row = generateSequence(t) { it.parent as? android.view.View }.firstOrNull { it.hasOnClickListeners() || all(it).any { c -> c is android.widget.CompoundButton } }; row != null }
        (all(row!!).firstOrNull { it is android.widget.CompoundButton } ?: row!!).performClick()
        until("continuou ouvindo") { r.isDestroyed && core.background.state() == State.STOPPED }
        assertFalse(voice.phoneEars.allowed()); assertFalse(voice.canHear())
    }

    /** A real question of the assistant: without one, a yes is only a word. */
    private fun waitsToForget() {
        for (t in listOf("lembra que minha vó se chama Rosa", "esquece tudo sobre a minha vó")) core.ai.handle(tech.elonext.ai.core.Request.text(t), null)
        assertEquals(tech.elonext.ai.core.Asked.Kind.FORGET, core.ai.asked()?.kind)
    }

    @Test fun withOnlyMyVoiceAYesWithNothingWaitingIsAnsweredLikeAnyOther() {
        phone(); install(VoiceStack.SPEAKER)
        core.prefs.edit().putBoolean("voice_speaker_filter", true).commit()
        assertTrue(core.ai.asked() == null); voice.control { voice.openSession() }
        val r = recognizer(); r.triggerOnReadyForSpeech(Bundle())
        r.triggerOnResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("sim")) })
        until("sem resposta: $problems") { said.isNotEmpty() }
        assertTrue("$problems", problems.none { it.contains("toque em Confirmar") })
        voice.stop(); core.prefs.edit().remove("voice_speaker_filter").commit(); core.installer.remove(core.catalog.first { it.id == VoiceStack.SPEAKER })
    }

    @Test fun withOnlyMyVoiceTheYesThatNobodyCheckedNeedsATouch() {
        phone(); install(VoiceStack.SPEAKER)
        core.prefs.edit().putBoolean("voice_speaker_filter", true).commit()
        assertTrue(voice.speakerFilterOn())
        for (yes in listOf("Confirmo.", "pode apagar", "sim, confirmo")) {
            waitsToForget(); problems.clear(); said.clear()
            voice.control { voice.openSession() }
            val r = recognizer(); r.triggerOnReadyForSpeech(Bundle())
            r.triggerOnResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(yes)) })
            until("$yes: sem pedir o toque") { problems.any { it.contains("toque em Confirmar") } }
            assertEquals("agiu sem o toque", tech.elonext.ai.core.Asked.Kind.FORGET, core.ai.asked()?.kind)
            until("não fechou") { core.background.state() == State.STOPPED }
        }
        core.prefs.edit().remove("voice_speaker_filter").commit(); core.installer.remove(core.catalog.first { it.id == VoiceStack.SPEAKER })
    }

    @Test fun aShortYesHeardByThePackIsNotTakenWithoutKnowingWhoSaidIt() {
        install(PACK); install(VoiceStack.SPEAKER); level = 50; heard = "confirmo"
        core.prefs.edit().putBoolean("voice_speaker_filter", true).commit()
        waitsToForget()
        voice.control { voice.openSession() }
        until("não ouviu") { core.background.state() == State.LISTENING }
        level = 9000; Thread.sleep(80); level = 50
        until("o sim passou sem conferir a voz: $said") { problems.any { it.contains("toque em Confirmar") } }
        assertEquals("agiu sem o toque", tech.elonext.ai.core.Asked.Kind.FORGET, core.ai.asked()?.kind)
        core.prefs.edit().remove("voice_speaker_filter").commit(); core.installer.remove(core.catalog.first { it.id == VoiceStack.SPEAKER })
    }

    @Test fun whenTheOwnRecognizerBreaksTheReasonIsShown() {
        install(PACK); level = 50; broken = true
        voice.control { voice.openSession() }
        until("não ouviu") { core.background.state() == State.LISTENING }
        level = 9000; Thread.sleep(80); level = 50
        until("nada foi dito") { problems.any { it.contains("escrever o pedido") } }
        assertTrue(said.isEmpty())
    }

    /** The light detector, without the native runtime: it knows what the real one would, and hears the name when told. */
    private inner class Spot(private val known: List<String>) : tech.elonext.ai.voice.WakeSpotter {
        @Volatile var fed = 0; @Volatile var closed = false; @Volatile var call = false
        override fun names() = known
        override fun feed(p: FloatArray, n: Int): tech.elonext.ai.voice.WakeSpotter.Hit? { check(!closed) { "usado depois de fechado" }; fed += n; if (!call) return null; call = false; return tech.elonext.ai.voice.WakeSpotter.Hit(known[0], .9, fed.toLong()) }
        override fun reset() {}
        override fun close() { closed = true }
    }
    private val learner = LightNames.learner
    private val spots = Collections.synchronizedList(ArrayList<Spot>())
    private fun light() {
        VoiceStack.spotters = java.util.function.Function { c -> tech.elonext.ai.voice.WakeWord.names(c.prefs.getString("voice_wake", null)).filter { LightNames.isReady(c, it) || LightNames.recorded(c, it) }.takeIf { it.isNotEmpty() }?.let { n -> Spot(n).also { spots += it } } }
        rename("Jarvis, IT")
    }
    private fun rename(names: String) { core.prefs.edit().putString("voice_wake", names).commit(); val done = java.util.concurrent.CountDownLatch(1); voice.control { done.countDown() }; until("os nomes não mudaram") { done.count == 0L } }
    private fun speak() { level = 9000; Thread.sleep(80); level = 50 }
    private fun waitForName() { level = 50; voice.control { voice.start(true) }; until("não ficou à espera") { core.background.state() == State.IDLE } }

    @Test fun whoComesFromTheOldVersionIsStillCalledByNameWithoutDownloadingAnything() {
        light(); assertFalse(voice.recognitionInstalled()); assertFalse(voice.canHear())
        assertTrue("deixou de atender pelo nome", voice.canBeCalled())
        waitForName(); val s = spots.last(); s.call = true; speak()
        until("chamou e ficou em silêncio") { problems.any { it.startsWith("Ouvi você me chamar") } }
        until("parou de esperar o nome") { voice.listening() && core.background.state() == State.IDLE }
    }

    @Test fun calledByTheLightDetectorThePhonesRecognizerTakesTheRequest() {
        phone(); light(); waitForName(); spots.last().call = true; speak()
        val r = recognizer(); assertEquals("dois donos do microfone", false, VoiceStack::class.java.getDeclaredMethod("capturing").apply { isAccessible = true }.invoke(voice))
        r.triggerOnReadyForSpeech(Bundle())
        r.triggerOnResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("que horas são")) })
        until("o pedido se perdeu") { "que horas são" in said }
        voice.endSession(); until("não voltou a esperar o nome") { voice.listening() && core.background.state() == State.IDLE }
    }

    @Test fun aNewNameIsHeardAtOnceAndTheOldDetectorIsLetGo() {
        light(); waitForName(); val old = spots.last()
        assertEquals(listOf("Jarvis", "IT"), old.names())
        rename("Assistente, Jarvis")
        val now = spots.last(); speak()
        until("o novo não ouve") { now.fed > 0 }
        assertTrue(old.closed); assertEquals(listOf("Assistente", "Jarvis"), now.names()); assertTrue(voice.listening())
        rename("Aurora Boreal")
        until("espera um nome que não ouve") { !voice.listening() }
        assertTrue("$problems", problems.any { it.contains("grave 3 vezes") })
    }

    @Test fun onlyOneLooksForTheNames() {
        install(PACK); light(); waitForName(); val s = spots.last(); heard = "conversa da sala"; speak()
        until("o leve não ouve") { s.fed > 0 }
        Thread.sleep(400); idle()
        assertTrue("o pacote também procurou o nome", voice.diagnostics.recent().none { it.text == heard })
        rename("Jarvis, Aurora Boreal")          // the light one does not know the second
        val alone = spots.last(); assertEquals("os dois procuram nomes", 0, alone.fed)
        heard = "Aurora Boreal que horas são"; level = 9000; Thread.sleep(80); level = 50
        until("o pacote não atendeu") { said.isNotEmpty() }
        assertEquals(0, alone.fed)
    }

    @Test fun threeRecordingsOfANameLeaveOnlyNumbersAndGoWithTheName() {
        light(); rename("Jarvis, Aurora"); waitForName(); level = 9000
        assertEquals("", voice.howCalled("Aurora"))
        var kept: List<FloatArray> = emptyList(); var problem: String? = "sem fim"; val steps = Collections.synchronizedList(ArrayList<String>())
        val ui = object : VoiceStack.NameStep {
            override fun onStep(i: String, now: Boolean) { steps += i }
            override fun goesOn() = true
            override fun onDone(p: String?) { problem = p }
        }
        LightNames.learner = LightNames.Learner { _, n, t -> kept = t; assertTrue("sem som", t.all { x -> x.any { it != 0f } }); assertFalse("dois donos do microfone", voice.listening()); tech.elonext.ai.voice.WakeExamples(n, FloatArray(96) { .1f }) }
        voice.recordName("Aurora", 0, ui)
        assertEquals(null, problem); assertEquals(3, kept.size); assertEquals("$steps", 3, steps.count { it.startsWith("Diga agora") })
        assertTrue("o som ficou na memória", kept.all { t -> t.all { it == 0f } })
        until("não voltou a esperar, agora pelos dois") { voice.listening() && spots.last().names() == listOf("Jarvis", "Aurora") }
        assertEquals("Gravado por você.", voice.howCalled("Aurora"))
        val saved = core.prefs.all.filterKeys { it.startsWith(LightNames.NUMBERS) }; assertEquals("$saved", 1, saved.size)
        rename("Jarvis"); assertTrue(core.prefs.all.keys.none { it.startsWith(LightNames.NUMBERS) })
        LightNames.learner = LightNames.Learner { _, _, _ -> throw IllegalArgumentException("As gravações saíram diferentes.") }
        rename("Jarvis, Aurora"); voice.recordName("Aurora", 0, ui)
        assertEquals("As gravações saíram diferentes.", problem); assertEquals("", voice.howCalled("Aurora"))
        var asked = 0; val left = object : VoiceStack.NameStep { override fun onStep(i: String, now: Boolean) { asked++ }; override fun goesOn() = false; override fun onDone(p: String?) { problem = "terminou" } }
        voice.recordName("Aurora", 0, left); assertEquals("saiu da tela e continuou gravando", 1, asked)
    }

    @Test fun recordingANameWhilePausedDoesNotUndoTheOwnersPause() {
        light(); rename("Jarvis, Aurora"); waitForName()
        voice.pause(); until("não pausou") { core.background.state() == State.PAUSED && !voice.listening() }
        level = 9000
        LightNames.learner = LightNames.Learner { _, n, _ -> tech.elonext.ai.voice.WakeExamples(n, FloatArray(96) { .1f }) }
        for (stays in listOf(true, false)) {
            voice.recordName("Aurora", 0, object : VoiceStack.NameStep { override fun onStep(i: String, now: Boolean) {}; override fun goesOn() = stays; override fun onDone(p: String?) {} })
            repeat(30) { idle(); Thread.sleep(10) }
            assertFalse("a pausa do dono foi desfeita, ficou na tela: $stays", voice.listening())
            assertEquals("voltar ao aplicativo reabriria o microfone", State.PAUSED, core.background.state()); assertTrue(voice.pausedByOwner())
        }
    }

    @Test fun theScreenSaysWhichNameNeedsTheRecordingAndTheButtonsAreLargeAndNamed() {
        light(); rename("Jarvis, IT, Aurora")
        val a = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.show(WakeNamesScreen.SCREEN); until("não abriu") { true }
        fun all(v: android.view.View): List<android.view.View> = listOf(v) + (if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList())
        val views = all(a.window.decorView); val words = views.filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        assertEquals("$words", 1, words.count { it == WakeNamesScreen.NEEDS }); assertTrue("$words", "Pronto. Nome curto acerta menos: gravar a sua voz ajuda." in words)
        val b = views.filter { it.contentDescription != null && (it.contentDescription.startsWith("Gravar 3 vezes o nome") || it.contentDescription.startsWith("Tirar o nome")) }
        assertEquals("${b.map { it.contentDescription }}", 5, b.size)     // Jarvis has nothing to record
        val d = a.resources.displayMetrics.density
        for (x in b) { val h = maxOf(x.minimumHeight, x.height, (x as? android.widget.TextView)?.minHeight ?: 0); assertTrue("${x.contentDescription}: ${h / d} dp", h >= 48 * d) }
        assertTrue(views.any { it.accessibilityLiveRegion == android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE })
        assertEquals("Falta gravar: Aurora", WakeNamesScreen.summary(voice))
        assertEquals("Voz", tech.elonext.ai.design.Navigation.backFrom(WakeNamesScreen.SCREEN))
    }

    private companion object { const val PACK = "parakeet-v3-compacto" }
}
