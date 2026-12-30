package tech.elonext.ai.app

import android.app.Application
import android.app.NotificationManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWindowManagerImpl
import tech.elonext.ai.core.Asked
import tech.elonext.ai.core.Response
import tech.elonext.ai.governor.BackgroundEngine.State
import tech.elonext.ai.voice.*

/** Com o aplicativo fechado, todo chamado ou pedido termina em fala, cartão ou aviso; e o estado é o que acontece. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoiceOutcomeAppTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val main = shadowOf(Looper.getMainLooper())
    private val log = java.util.Collections.synchronizedList(mutableListOf<String>())
    private lateinit var core: Core
    private lateinit var voice: VoiceStack
    private val view = object : VoiceStack.View {
        override fun onAnswer(r: Response) { log += "resposta" }
        override fun onUnheard(r: Response) { log += "ler: " + r.text }
        override fun onError(m: String) { log += "erro: $m" }
    }

    @Before fun open() {
        ElxApp.visible = false
        org.robolectric.shadows.ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)     // nobody can hear, unless the test says so
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path
        core = Core.get(app); voice = core.voice(); voice.addView(view)
        // "silencia o som" is really carried out in some tests here, and the phone of Core outlives them
        core.context.getSystemService(android.media.AudioManager::class.java).run { adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_UNMUTE, 0); setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 5, 0) }
        core.context.applicationInfo.nativeLibraryDir = app.cacheDir.path     // Core may come from an earlier test class, with the application of then
    }
    @After fun close() { voice.removeView(view); set("listener", null); set("recording", false); voice.stop(); core.prefs.edit().clear().commit(); settle() }

    private fun settle() = repeat(4) { Thread.sleep(30); main.idle() }
    private fun until(what: String, c: () -> Boolean) { val end = System.currentTimeMillis() + 5000; while (!c() && System.currentTimeMillis() < end) { Thread.sleep(10); main.idle() }; assertTrue("$what: $log ${voice.state()}", c()) }
    private fun field(name: String) = VoiceStack::class.java.getDeclaredField(name).apply { isAccessible = true }
    private fun set(name: String, v: Any?) = field(name).set(voice, v)
    private val sink get() = field("sink").get(voice) as Listener.Sink
    private fun sounds(phone: Boolean, on: Boolean) = VoiceStack::class.java.getDeclaredMethod("sounds", Boolean::class.java, Boolean::class.java).apply { isAccessible = true }.invoke(voice, phone, on)
    private fun turn() = VoiceDiagnostics.Turn()
    private fun open(state: State) { core.background.to(State.STARTING, ""); assertTrue(core.background.to(state, "")) }

    /** A real listener with a detector and a recognizer of the test. */
    private fun ears(heard: () -> String): Listener {
        val vad = object : SpeechEngines.Vad {
            override fun frameSize() = 512
            override fun speechProbability(f: FloatArray) = if (Levels.rmsDb(f) > -45) .95f else .02f
            override fun reset() { }
            override fun close() { }
        }
        val asr = object : SpeechEngines.Recognizer {
            override fun id() = "teste"
            override fun transcribe(pcm: FloatArray, rate: Int) = heard()
            override fun close() { }
        }
        val cfg = Endpointer.Config()
        val l = Listener(vad, asr, FrontEnd(0.0), Endpointer(cfg, 512, 16000), WakeWord.fromList(core.prefs.getString("voice_wake", null)), VoiceDiagnostics(), sink, System::currentTimeMillis, cfg)
        set("listener", l)
        return l
    }
    private fun say(l: Listener) { l.feed(FloatArray(16000) { (0.2 * Math.sin(it * .3)).toFloat() }, 0, 16000); l.feed(FloatArray(32000), 0, 32000) }

    @Test fun `sem som, a resposta e entregue para ler`() {
        core.prefs.edit().putBoolean("voice_speak", false).commit()
        sink.onTurn("que horas são", turn())
        until("a resposta precisa ser lida") { log.any { it.startsWith("ler: ") } }
        assertTrue(log.indexOf("resposta") >= 0)
        assertFalse(voice.inUse())
    }

    @Test fun `depois de um nada entendido por voz, o seguinte aparece na tela, e uma conversa nova recomeca`() {
        set("askedAgain", true)
        sink.onIgnored(turn().apply { addressed = true; voicedMs = 900; speechMs = 1200 })
        until("a segunda fala perdida ficou em silêncio") { log.any { it.startsWith("erro: Não entendi") } }
        sink.onWake()
        assertEquals(false, field("askedAgain").get(voice))
    }

    @Test fun `tocar e nao dizer nada tem aviso, e conversa alheia nao tem`() {
        sink.onIgnored(turn().apply { failedAt = VoiceDiagnostics.Stage.WAKE; speechMs = 1200 }); settle()
        assertTrue("$log", log.isEmpty())
        sink.onIgnored(turn().apply { addressed = true })
        until("sem aviso") { log.any { it.startsWith("erro: Não ouvi nada") } }
    }

    @Test fun `o nome dentro da conversa nao deixa o robo pensando`() {
        core.prefs.edit().putBoolean("voice_speak", false).commit()
        open(State.LISTENING); core.background.to(State.RECOGNIZING, "")
        sink.onCalled(); settle()
        assertEquals(State.LISTENING, voice.state())
    }

    @Test fun `ruido durante a resposta nao apaga o pensando`() {
        open(State.LISTENING); core.background.to(State.THINKING, ""); set("busy", true)
        core.background.to(State.LISTENING, "voz"); core.background.to(State.RECOGNIZING, "")
        sink.onIgnored(turn().apply { addressed = true; voicedMs = 100; speechMs = 300 })
        assertEquals(State.THINKING, voice.state())
        set("busy", false)
    }

    @Test fun `falando so enquanto alguma voz toca, em qualquer ordem dos avisos`() {
        open(State.LISTENING)
        sounds(false, true); assertEquals(State.SPEAKING, voice.state())
        sounds(true, true); sounds(false, false); assertEquals("a outra voz ainda toca", State.SPEAKING, voice.state())
        set("busy", true); sounds(true, false); assertEquals("o resto está sendo feito", State.THINKING, voice.state())
        set("busy", false)
    }

    private var done = 0
    private val muted get() = done > 0

    /** The request waits its turn; what the owner does meanwhile decides whether it is carried out. */
    private fun waiting(meanwhile: () -> Unit) {
        core.prefs.edit().putBoolean("voice_speak", false).commit()
        val phone = core.ai.javaClass.getDeclaredField("deviceExec").apply { isAccessible = true }.get(core.ai) as tech.elonext.ai.agent.DeviceCommands.Executor?
        core.ai.setDeviceExecutor(object : tech.elonext.ai.agent.DeviceCommands.Executor {
            override fun launchableApps() = emptyMap<String, String>()
            override fun execute(c: tech.elonext.ai.agent.DeviceCommands.Command, pkg: String?): tech.elonext.ai.agent.DeviceCommands.Result { done++; return tech.elonext.ai.agent.DeviceCommands.Result(true, "Feito.") }
        })
        val go = java.util.concurrent.CountDownLatch(1)
        core.aiThread.execute { go.await() }
        try {
            sink.onTurn("silencia o som", turn()); meanwhile(); go.countDown()
            until("não terminou") { field("busy").get(voice) == false }
            core.aiThread.submit { }.get(5, java.util.concurrent.TimeUnit.SECONDS); settle()
        } finally { go.countDown(); core.ai.setDeviceExecutor(phone) }
    }

    @Test fun `parado antes de comecar, o pedido nao e executado`() {
        waiting { voice.interrupt() }
        assertFalse("a ação cancelada foi feita: $log", muted)
        assertTrue("$log", log.any { it.startsWith("ler: Tudo bem") })
    }

    @Test fun `desligar o microfone cancela o pedido que espera`() {
        waiting { voice.stop() }
        assertFalse("a ação cancelada foi feita: $log", muted)
    }

    @Test fun `sem cancelar, o mesmo pedido e executado`() { waiting { }; assertTrue("$log", muted) }

    @Test fun `um pedido novo toma o lugar do que esperava`() {
        waiting { sink.onTurn("que horas são", turn()) }
        assertFalse("o pedido trocado foi feito", muted)
        assertEquals("$log", 1, log.count { it == "resposta" })
    }

    @Test fun `durante uma gravacao ninguem mais abre o microfone`() {
        set("recording", true)
        for (ask in listOf<() -> Unit>({ voice.start(true) }, { voice.openSession() })) {
            val e = assertThrows(IllegalStateException::class.java) { ask() }
            assertTrue(e.message!!, "gravando" in e.message!!)
        }
        assertFalse(voice.listening())
        set("recording", false)
    }

    @Test fun `a voz do celular nunca aparece como TITAN`() {
        assertEquals("voz do celular", voice.voiceName())
        val states = mutableListOf<String>()
        val v = object : VoiceStack.View { override fun onState(s: String) { states += s } }
        voice.addView(v); open(State.LISTENING)
        sounds(true, true); sounds(true, false); sounds(false, true); sounds(false, false)
        voice.removeView(v)
        assertEquals(listOf("falando com a voz do celular", "falando"), states.filter { it.startsWith("falando") })
        assertEquals("Falando com a voz do celular…", AssistantSession.brief(states.first { it.startsWith("falando") }))
        assertFalse("sem o pacote", "TITAN:" in MainActivity.voiceNow(voice))
    }

    @Test fun `o nome novo vale com o servico ligado e o aplicativo fechado`() {
        var heard = "Aurora Boreal"
        val l = ears { heard }
        say(l); assertEquals(Listener.Mode.WAKE, l.mode())
        core.prefs.edit().putString("voice_wake", "Aurora Boreal").commit(); settle()
        say(l); assertEquals(Listener.Mode.SESSION, l.mode())
        l.endSession(); heard = "Elonext"
        say(l); assertEquals("o nome retirado não acorda mais", Listener.Mode.WAKE, l.mode())
    }

    private fun windows(): List<View> = (Shadow.extract(app.getSystemService(WindowManager::class.java)) as ShadowWindowManagerImpl).views
    private fun texts(v: View): List<String> = (if (v is TextView) listOf(v.text.toString()) else emptyList()) + (if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList())
    private fun shown() = windows().flatMap { texts(it) }

    /** The service as it is while listening, without the native recognizer this computer does not have. */
    private fun service(): VoiceService {
        val s = Robolectric.buildService(VoiceService::class.java).create().get()
        fun put(n: String, v: Any?) = VoiceService::class.java.getDeclaredField(n).apply { isAccessible = true }.set(s, v)
        put("core", core); put("opened", true)
        open(State.LISTENING)
        voice.addView(VoiceService::class.java.getDeclaredField("view").apply { isAccessible = true }.get(s) as VoiceStack.View)
        return s
    }

    @Test fun `fora do aplicativo, sem som, a resposta curta vira cartao`() {
        ShadowSettings.setCanDrawOverlays(true)
        core.prefs.edit().putBoolean("voice_speak", false).commit()
        val s = service()
        sink.onTurn("quanto é dois mais dois", turn())
        until("nenhum cartão: ${shown()}") { shown().any { it.contains("4") } }
        s.onDestroy()
    }

    @Test fun `sem a capsula, o problema vai para a notificacao`() {
        ShadowSettings.setCanDrawOverlays(false)
        val s = service()
        voice.failed("Não ouvi nada. Toque e fale de novo."); settle()
        val n = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        assertTrue("$n", n.any { it.extras.getCharSequence("android.text").toString().startsWith("Não ouvi nada") })
        assertEquals("Não ouvi nada. Toque e fale de novo.", ShadowToast.getTextOfLatestToast())
        s.onDestroy()
    }

    @Test fun `escuta que nao comeca com o aplicativo fechado e dita`() {
        ShadowSettings.setCanDrawOverlays(false)
        val s = Robolectric.buildService(VoiceService::class.java, android.content.Intent(app, VoiceService::class.java).setAction(VoiceService.SESSION)).create().startCommand(0, 1)
        until("silêncio") { (ShadowToast.getTextOfLatestToast() ?: "").startsWith("A escuta não começou") }
        s.destroy()
    }

    @Test fun `o cartao fica o tempo de ler depois que a escuta termina`() {
        ShadowSettings.setCanDrawOverlays(true)
        val s = service()
        voice.failed("Não ouvi nada. Toque e fale de novo."); settle()
        assertTrue("${shown()}", shown().any { it.startsWith("Não ouvi nada") })
        voice.stop(); voice.addView(view); settle()
        VoiceService::class.java.getDeclaredMethod("refresh").apply { isAccessible = true }.invoke(s)
        assertTrue("o aviso sumiu junto com a escuta", shown().any { it.startsWith("Não ouvi nada") })
        main.idleFor(Duration.ofSeconds(13))
        assertEquals(0, windows().size)
    }

    /** "Só a minha voz" ligado e um sim que ninguém conferiu: a pergunta que esperava continua, com os botões e o prazo dela. */
    private fun onlyMyVoice() {
        val id = VoiceStack.SPEAKER; val spec = core.catalog.first { it.id == id }; val f = core.installer.fileFor(spec)
        val parts = if (spec.isBundle) spec.files.map { java.io.File(f, it.path) to it.sizeBytes } else listOf(f to spec.sizeBytes)
        for ((x, n) in parts) { x.parentFile!!.mkdirs(); java.io.RandomAccessFile(x, "rw").use { it.setLength(n) } }
        core.db.exec("INSERT OR REPLACE INTO model_registry(id, manifest, state, path, installed) VALUES (?,?,?,?,?)", id, "{}", "INSTALLED", f.absolutePath, 1L)
        core.prefs.edit().putBoolean("voice_speaker_filter", true).putBoolean("voice_speak", false).commit()
        assertTrue(voice.speakerFilterOn())
    }
    /** The assistant's clock walks with the one of the screens, as on a phone. */
    private fun oneClock() {
        val start = 1_798_000_000_000L; val up = android.os.SystemClock.uptimeMillis()
        core.ai.javaClass.getDeclaredField("clock").apply { isAccessible = true }.set(core.ai, java.util.function.LongSupplier { start + android.os.SystemClock.uptimeMillis() - up })
    }
    private fun asked(): Response {
        onlyMyVoice(); oneClock()
        var r: Response? = null
        val v = object : VoiceStack.View { override fun onAnswer(a: Response) { r = a } }
        voice.addView(v)
        core.ai.handle(tech.elonext.ai.core.Request.text("lembra que minha vó se chama Rosa"), object : tech.elonext.ai.core.Intelligence.Sink {})
        sink.onTurn("esquece tudo sobre a minha vó", turn())
        until("não perguntou") { r != null && MainActivity.waits(r) }
        voice.removeView(v)
        return r!!
    }
    private fun unchecked(said: String = "confirmo") = VoiceStack::class.java.getDeclaredMethod("liveHeard", String::class.java, Boolean::class.java, String::class.java, Boolean::class.java, Boolean::class.java).apply { isAccessible = true }.invoke(voice, said, false, null, false, true)
    private fun buttons(v: View): List<View> = (if (v is android.widget.Button) listOf(v) else emptyList()) + (if (v is ViewGroup) (0 until v.childCount).flatMap { buttons(v.getChildAt(it)) } else emptyList())
    private fun confirm(all: List<View>) = all.flatMap { buttons(it) }.firstOrNull { (it as TextView).text.toString() == "Confirmar" && it.isShown }

    @Test fun `na bolha, o sim sem voz conferida deixa o botao Confirmar ate o prazo da pergunta, e ele funciona`() {
        ShadowSettings.setCanDrawOverlays(true)
        val s = service(); asked(); settle()
        until("sem botão: ${shown()}") { "Confirmar" in shown() }
        main.idleFor(Duration.ofSeconds(20))
        unchecked(); settle()
        assertTrue("$log", log.any { it.contains("toque em Confirmar") })
        assertTrue("o cartão com o botão sumiu: ${shown()}", "Confirmar" in shown())
        main.idleFor(Duration.ofSeconds(80)); assertTrue("antes do prazo: ${shown()}", "Confirmar" in shown())
        log.clear()
        windows().flatMap { buttons(it) }.first { (it as TextView).text.toString() == "Confirmar" }.performClick()
        until("o toque não respondeu") { log.contains("resposta") }
        s.onDestroy()
    }

    /** Every kind of question the assistant can leave open, asked for real; a new one has to be added here. */
    private fun leaves(k: Asked.Kind) {
        val ran = mutableListOf<String>()
        core.ai.setDeviceExecutor(object : tech.elonext.ai.agent.DeviceCommands.Executor {
            override fun launchableApps() = mapOf("Nubank Empresas" to "com.nu")
            override fun execute(c: tech.elonext.ai.agent.DeviceCommands.Command, pkg: String?): tech.elonext.ai.agent.DeviceCommands.Result { ran += c.describe(); return tech.elonext.ai.agent.DeviceCommands.Result(true, "Feito.") }
        })
        fun typed(t: String) = core.ai.handle(tech.elonext.ai.core.Request.text(t), null)
        val lesson = "quando eu disser aviso geral silencia o som e liga para 71 99999-1234"
        val ask = when (k) {
            Asked.Kind.HEARD -> { core.db.exec("DELETE FROM lexicon"); "Atuvar modos silencioso." }
            Asked.Kind.APP -> "abre o nubanc empresaz"
            Asked.Kind.DOUBT -> { val t = core.ai.openTasks.begin("comando", "foco", listOf("coloca um timer de 25 minutos", "silencia o som")); core.ai.openTasks.step(t, 0, "started", ""); core.ai.openTasks.recover(); "continua o que estava fazendo" }
            Asked.Kind.FORGET -> { typed("lembra que minha vó se chama Rosa"); "esquece tudo sobre a minha vó" }
            Asked.Kind.DEVICE -> "liga para 71 99999-1234"
            Asked.Kind.STEP -> { typed(lesson); typed("sim"); "aviso geral" }
            Asked.Kind.PLAN -> "silencia o som, depois coloca um timer de 25 minutos e depois liga a lanterna"
            Asked.Kind.LESSON -> lesson
            Asked.Kind.ONLINE -> {
                core.ai.setOnlineSource(object : tech.elonext.ai.knowledge.OnlineSource { override fun name() = "Wikipédia"; override fun search(terms: String, k: Int): List<tech.elonext.ai.knowledge.OnlineSource.Page> = emptyList() })
                core.ai.setOnlineSearch(true); "Qual é a capital da Groenlândia?"
            }
            Asked.Kind.SEND -> {
                core.ai.setCentral(object : tech.elonext.ai.knowledge.CentralSource { override fun ready() = true; override fun ask(q: String, p: java.util.function.Consumer<String>?) = throw java.io.IOException(); override fun talk(q: String, b: List<Array<String>>, l: String) = throw java.io.IOException() })
                "traduz para o inglês: meu e-mail é rosa@exemplo.com, me escreve"
            }
        }
        var answered = ""
        val v = object : VoiceStack.View { override fun onAnswer(r: Response) { answered = r.text } }
        voice.addView(v); log.clear(); sink.onTurn(ask, turn())
        until("$k não perguntou: $log") { log.contains("resposta") && answered.isNotEmpty() }; settle(); voice.removeView(v)
        assertEquals("$k: $answered", k, core.ai.asked()?.kind)
    }
    private fun press(all: List<View>, label: String) = all.flatMap { buttons(it) }.first { (it as TextView).text.toString() == label && it.isShown }.performClick()

    private fun everyOrigin(k: Asked.Kind, begin: () -> Unit, where: () -> List<View>) {
        fun labels() = where().flatMap { buttons(it) }.filter { it.isShown }.map { (it as TextView).text.toString() }
        begin(); leaves(k); val q = core.ai.asked()!!
        until("$k sem os botões: ${labels()}") { labels().containsAll(listOf(k.yesLabel, k.noLabel)) }
        for (byPackage in listOf(false, true)) {
            log.clear(); open(State.LISTENING)
            if (byPackage) sink.onTurn(k.yes, turn()) else unchecked(k.yes)
            if (!k.touch) { until("$k: o sim falado não valeu: $log") { log.contains("resposta") }; settle(); assertEquals("$k", 0L, core.ai.left(q)); assertTrue("$k: $log", log.none { it.contains("toque em") }); begin(); leaves(k); continue }
            until("$k: não pediu o toque: $log") { log.any { it.contains("toque em Confirmar") } }; settle()
            assertTrue("$k: agiu sem o toque: $log", !log.contains("resposta") && core.ai.left(q) > 0)
            assertTrue("$k: mandou tocar e não há botão: ${labels()}", labels().containsAll(listOf(k.yesLabel, k.noLabel)))
        }
        val last = core.ai.asked()!!
        until("$k: sem botão para tocar: ${labels()} ${where().flatMap { texts(it) }}") { settle(); k.yesLabel in labels() }
        log.clear(); press(where(), k.yesLabel)
        until("$k: o botão não respondeu") { core.ai.left(last) == 0L }
        settle()
    }

    @Test fun `na bolha, toda pergunta de sim ou nao tem botoes, e o aviso de tocar so existe com eles`() {
        ShadowSettings.setCanDrawOverlays(true); onlyMyVoice()
        var s = service()     // each conversation ends with its answer: the next one is another
        for (k in Asked.Kind.values()) { everyOrigin(k, { s.onDestroy(); s = service() }) { windows() }; until("$k: ocupado") { !voice.inUse() || field("busy").get(voice) == false } }
        s.onDestroy()
    }

    @Test @Config(qualifiers = "w393dp-h851dp-xhdpi") fun `no aplicativo, toda pergunta de sim ou nao tem botoes, e o aviso de tocar so existe com eles`() {
        ElxApp.visible = true; onlyMyVoice()
        core.prefs.edit().putBoolean("setup_done", true).commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        for (k in Asked.Kind.values()) {
            a.show(tech.elonext.ai.design.Navigation.MODULES); settle()
            everyOrigin(k, { }) { listOf(a.window.decorView) }
            until("$k: ocupado") { settle(); MainActivity::class.java.getDeclaredField("busy").apply { isAccessible = true }.get(a) == false }
        }
        a.finish()
    }

    @Test fun `o sim dito enquanto a pergunta ainda estava sendo feita tambem pede o toque`() {
        onlyMyVoice(); open(State.LISTENING)
        core.ai.handle(tech.elonext.ai.core.Request.text("lembra que minha vó se chama Rosa"), null)
        val hold = java.util.concurrent.CountDownLatch(1)
        core.aiThread.execute { hold.await(5, java.util.concurrent.TimeUnit.SECONDS); core.ai.handle(tech.elonext.ai.core.Request.text("esquece tudo sobre a minha vó"), null) }
        sink.onTurn("confirmo", turn()); hold.countDown()
        until("passou sem o toque: $log") { log.any { it.contains("toque em Confirmar") } }; settle()
        assertEquals(Asked.Kind.FORGET, core.ai.asked()?.kind); assertFalse("$log", log.contains("resposta"))
        assertEquals("ocupado para sempre", false, field("busy").get(voice))
        assertTrue(voice.reply("confirmo")); until("o toque não valeu") { core.ai.asked() == null }
    }

    @Test fun `o sim da voz que foi conferida continua valendo`() {
        asked(); log.clear()
        sink.onTurn("confirmo", turn().apply { ownerChecked = true })
        until("não aceitou") { log.contains("resposta") }
        assertTrue("$log", log.none { it.contains("toque em Confirmar") }); assertNull(core.ai.asked())
    }

    @Test fun `na bolha, passado o prazo original, a pergunta sai`() {
        ShadowSettings.setCanDrawOverlays(true)
        val s = service(); asked(); settle()
        main.idleFor(Duration.ofSeconds(60)); unchecked(); settle()
        assertTrue("${shown()}", "Confirmar" in shown())
        main.idleFor(Duration.ofSeconds(65)); settle()
        assertFalse("ficou além do prazo: ${shown()}", "Confirmar" in shown())
        s.onDestroy()
    }

    @Test @Config(qualifiers = "w393dp-h851dp-xhdpi") fun `no aplicativo, fora do Chat, a pergunta fica com o botao ate o prazo original`() {
        ElxApp.visible = true
        core.prefs.edit().putBoolean("setup_done", true).commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get(); a.show(tech.elonext.ai.design.Navigation.MODULES); settle()
        asked(); settle()
        main.idleFor(Duration.ofSeconds(30))
        open(State.LISTENING); unchecked(); settle()
        main.idleFor(Duration.ofSeconds(40))
        assertNotNull("sumiu antes do prazo: ${texts(a.window.decorView)}", confirm(listOf(a.window.decorView)))
        main.idleFor(Duration.ofSeconds(60))
        assertNull("ficou além do prazo", confirm(listOf(a.window.decorView)))
        a.finish()
    }

    /** The phone's voice, as a list of what it was asked to say. */
    private inner class Mouth : SpokenOutput {
        val said = java.util.Collections.synchronizedList(mutableListOf<String>())
        @Volatile var on = false
        override fun begin() = 1L
        override fun enqueue(gen: Long, c: SpeechPlanner.Chunk) { said += c.text; on = true }
        override fun cancel() { on = false }
        override fun speaking() = on
        override fun setSpeed(s: Float) { }
        override fun setVolume(v: Float) { }
        override fun close() { on = false }
    }

    /** In real use a request only comes with the microphone in use; here nothing is listening, and the housekeeping could close this voice in the middle. */
    private fun mouth(): Mouth = synchronized(voice) { set("recording", true); Mouth().also { set("phone", it) } }

    private fun openMicrophone() {
        val mic = AudioCapture(false, false, false)
        AudioCapture::class.java.getDeclaredField("running").apply { isAccessible = true }.set(mic, true)
        set("capture", mic)
    }

    @Test fun `quem perde o som para outro aplicativo ainda tem a resposta`() {
        val mouth = mouth()
        voice.unloadIfIdle()
        sink.onTurn("quanto é dois mais dois", turn())
        until("não falou") { mouth.said.isNotEmpty() && log.contains("resposta") }
        settle(); assertTrue("$log", log.none { it.startsWith("ler: ") })
        VoiceStack::class.java.getDeclaredMethod("cut").apply { isAccessible = true }.invoke(voice)
        assertEquals("ler: O resultado é 4.", log.last()); assertFalse(mouth.on)
    }

    /** The own voice takes seconds to load on that same thread: the call was answered too late, that is, never. */
    @Test fun `o chamado e respondido mesmo com a voz ainda carregando`() {
        val mouth = mouth()
        voice.unloadIfIdle()
        ears { "" }.startSession(); openMicrophone(); open(State.LISTENING)
        val loading = java.util.concurrent.CountDownLatch(1)
        voice.control { loading.await(4, java.util.concurrent.TimeUnit.SECONDS) }
        sink.onCalled()
        val end = System.currentTimeMillis() + 2400
        while (mouth.said.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(10)
        loading.countDown()
        assertTrue("chamou e ninguém respondeu", mouth.said.isNotEmpty())
    }

    @Test fun `reconhecedor que falha sempre encerra dizendo por que`() {
        openMicrophone(); open(State.IDLE)
        failures(3)
        VoiceStack::class.java.getDeclaredMethod("recognizerFailed", AudioCapture::class.java, String::class.java, Boolean::class.java).apply { isAccessible = true }.invoke(voice, field("capture").get(voice), "modelo", false)
        assertEquals(State.STOPPED, voice.state())
        assertTrue("$log", log.single().startsWith("erro: Ouvi, mas a parte que entende a fala"))
    }
    private fun failures(n: Int) { val a = field("asr").get(voice); a.javaClass.getDeclaredField("failures").apply { isAccessible = true }.set(a, n) }
}
