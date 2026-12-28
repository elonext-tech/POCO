package com.elonext.poco.voice

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.voice.audio.AdaptiveGain
import com.elonext.poco.voice.audio.BargeInDetector
import com.elonext.poco.voice.audio.CalibrationProfile
import com.elonext.poco.voice.audio.ConversationMode
import com.elonext.poco.voice.audio.EchoDecision
import com.elonext.poco.voice.audio.EchoGuard
import com.elonext.poco.voice.audio.EndOfSpeech
import com.elonext.poco.voice.audio.EndOfSpeechSettings
import com.elonext.poco.voice.audio.EnergyVoiceDetector
import com.elonext.poco.voice.audio.PhraseCompleteness
import com.elonext.poco.voice.audio.SoundState
import com.elonext.poco.voice.audio.SpeechGate
import com.elonext.poco.voice.audio.TurnEnd
import com.elonext.poco.voice.command.VoiceCommandRouter
import com.elonext.poco.voice.command.VoiceOutcome
import com.elonext.poco.voice.command.VoiceReason
import com.elonext.poco.voice.contracts.AudioFrame
import com.elonext.poco.voice.contracts.CaptureProblem
import com.elonext.poco.voice.contracts.CaptureRequest
import com.elonext.poco.voice.contracts.CaptureSession
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.Captured
import com.elonext.poco.voice.contracts.ContextPhrase
import com.elonext.poco.voice.contracts.Microphone
import com.elonext.poco.voice.contracts.ModelGap
import com.elonext.poco.voice.contracts.SpeechEnd
import com.elonext.poco.voice.contracts.SpeechProblem
import com.elonext.poco.voice.contracts.SpeechRecognizer
import com.elonext.poco.voice.contracts.SpeechStyle
import com.elonext.poco.voice.contracts.SpeechVoice
import com.elonext.poco.voice.contracts.Transcript
import com.elonext.poco.voice.contracts.VoiceAudio
import com.elonext.poco.voice.contracts.VoiceDetector
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.governor.ModelUse
import com.elonext.poco.voice.governor.VoiceModels
import com.elonext.poco.voice.governor.VoicePlan
import com.elonext.poco.voice.language.PhraseSense
import com.elonext.poco.voice.model.SecondPass
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Resultado da segunda etapa. [outcome] sempre explica: usada, dispensada ou por que falhou. */
public class Reread(public val transcript: Transcript, public val outcome: SecondPass, public val gap: ModelGap? = null)

/** Decide se a segunda etapa vale a pena e a executa. Nunca lança por falha do modelo: devolve o primeiro resultado com a nota. */
public fun interface SecondReader { public suspend fun refine(first: Transcript, samples: FloatArray, plan: VoicePlan): Reread }

/** Tudo o que o motor usa. Nada aqui é do Android. */
public class VoiceParts(
    public val microphone: Microphone,
    /** Um detector novo por pedido; o motor fecha. */
    public val detector: () -> VoiceDetector,
    public val models: VoiceModels,
    public val installed: () -> List<VoiceModel>,
    public val plan: () -> VoicePlan,
    public val loadRecognizer: (VoiceModel, threads: Int) -> SpeechRecognizer,
    public val router: VoiceCommandRouter,
    public val context: () -> List<ContextPhrase> = { emptyList() },
    public val secondPass: SecondReader? = null,
    /** null quando não há voz local; a resposta continua disponível em texto. */
    public val voice: () -> SpeechVoice? = { null },
    public val calibration: () -> CalibrationProfile = { CalibrationProfile.DEFAULT },
    public val style: () -> SpeechStyle = { SpeechStyle() },
    public val capture: () -> CaptureRequest = { CaptureRequest() },
    public val processCpuMs: (() -> Long)? = null,
    public val onMetrics: (VoiceTurn) -> Unit = {},
)

/**
 * Um pedido de voz de cada vez: ouvir, reconhecer, encaminhar e responder. Só ouve quando alguém chama [listen]; não há escuta
 * permanente. Todo caminho termina em um [VoiceTurn] com motivo, e o microfone, os modelos e a fala são soltos em qualquer saída.
 */
public class VoiceEngine(private val parts: VoiceParts, public val config: VoiceEngineConfig = VoiceEngineConfig(), private val clock: EngineClock = EngineClock.System, private val worker: CoroutineDispatcher = Dispatchers.Default) : AutoCloseable {
    private val lock = Any()
    private var running: Deferred<VoiceTurn>? = null
    private var claimed = false
    private val ids = AtomicLong()
    private val _state = MutableStateFlow(VoiceState.IDLE)
    private val _partial = MutableStateFlow<Transcript?>(null)
    private val sense = PhraseSense()
    private val echo = EchoGuard()
    @Volatile private var speaking: Talk? = null

    /** Uma fala que pode ser parada até antes de começar. */
    private class Talk(private val voice: SpeechVoice) {
        private var job: Job? = null
        private var stopped = false
        fun begin(speech: Job): Boolean = synchronized(this) { job = speech; !stopped }
        fun stop() { synchronized(this) { stopped = true; job }?.cancel(); voice.stop() }
    }

    public val state: StateFlow<VoiceState> = _state.asStateFlow()

    /** Texto parcial do turno em curso; null fora dele. */
    public val partial: StateFlow<Transcript?> = _partial.asStateFlow()

    /** Verdadeiro se a troca foi aceita. Só o turno em curso chama. */
    private fun move(to: VoiceState): Boolean = synchronized(lock) { (to in _state.value.next).also { if (it) _state.value = to } }

    private fun require(to: VoiceState) { if (!move(to)) throw CancellationException("${_state.value} não aceita $to") }

    /** Ouve um pedido. [onTurn] recebe cada turno, inclusive os abertos por interrupção; o retorno é o último. */
    public suspend fun listen(onTurn: (VoiceTurn) -> Unit = {}): VoiceTurn = exclusive { chain(onTurn) }

    /** Responde a uma pergunta de confirmação feita por toque. */
    public suspend fun confirm(token: String, accepted: Boolean): VoiceTurn = exclusive {
        require(VoiceState.ACTING)
        val turn = VoiceTurn("c${ids.incrementAndGet()}", parts.router.confirm(token, accepted), null, TurnMetrics())
        parts.onMetrics(turn)
        turn
    }

    private suspend fun exclusive(block: suspend () -> VoiceTurn): VoiceTurn {
        synchronized(lock) {
            if (_state.value == VoiceState.CLOSED) return refused(VoiceReason.CANCELLED, "A voz foi encerrada")
            if (claimed) return refused(VoiceReason.NOT_ADMITTED, "Já estou ouvindo")
            claimed = true
        }
        try {
            return supervisorScope {
                val job = async(worker, CoroutineStart.LAZY) { block() }
                synchronized(lock) { running = job; if (_state.value == VoiceState.CLOSED) job.cancel() }
                try { job.await() } catch (e: CancellationException) {
                    // Cancelado por [cancel] ou [close]: quem chamou continua vivo e recebe um resultado.
                    currentCoroutineContext().ensureActive()
                    ended("t${ids.get()}", VoiceOutcome.NotRecognized(VoiceReason.CANCELLED, ""))
                } catch (e: Exception) {
                    ended("t${ids.get()}", VoiceOutcome.Unavailable(VoiceReason.FAILED, "Algo falhou ao ouvir. Tente de novo"))
                }
            }
        } finally {
            speaking?.stop()
            _partial.value = null
            synchronized(lock) { running = null; claimed = false; if (_state.value != VoiceState.CLOSED) _state.value = VoiceState.IDLE }
        }
    }

    private fun refused(reason: VoiceReason, text: String) = VoiceTurn("r${ids.incrementAndGet()}", VoiceOutcome.Unavailable(reason, text), null, TurnMetrics())

    private fun ended(id: String, outcome: VoiceOutcome, heard: String? = null, metrics: TurnMetrics = TurnMetrics(), interrupted: Boolean = false): VoiceTurn =
        VoiceTurn(id, outcome, heard, metrics, interrupted).also(parts.onMetrics)

    /** Interrompe o que estiver acontecendo: escuta, reconhecimento, ação cancelável e fala. Verdadeiro se havia algo. */
    public fun cancel(): Boolean {
        val job = synchronized(lock) { running }
        speaking?.stop()
        val action = parts.router.cancel()
        job?.cancel()
        return job != null || action
    }

    /** Só para a fala; o pedido termina normalmente. É a interrupção por toque da conversa em turnos. */
    public fun stopSpeaking(): Boolean { val talk = speaking ?: return false; talk.stop(); return true }

    /** Definitivo e repetível. */
    override fun close() {
        synchronized(lock) { if (_state.value == VoiceState.CLOSED) return; _state.value = VoiceState.CLOSED }
        cancel()
        parts.models.close()
    }

    private suspend fun chain(onTurn: (VoiceTurn) -> Unit): VoiceTurn {
        var mic: CaptureSession? = null
        val detector = parts.detector()
        try {
            var before: List<AudioFrame> = emptyList()
            repeat(config.maxInterruptions + 1) { round ->
                val step = turn(mic, detector, before, last = round == config.maxInterruptions)
                mic = step.mic
                onTurn(step.turn)
                before = step.barge ?: return step.turn
            }
            error("a última volta nunca é interrompida")
        } finally { try { mic?.close() } finally { detector.close() } }
    }

    private class Step(val turn: VoiceTurn, val mic: CaptureSession?, val barge: List<AudioFrame>?)

    private suspend fun turn(open: CaptureSession?, detector: VoiceDetector, before: List<AudioFrame>, last: Boolean): Step {
        val id = "t${ids.incrementAndGet()}"
        val startCpu = parts.processCpuMs?.invoke()
        fun finish(outcome: VoiceOutcome, heard: String? = null, metrics: TurnMetrics = TurnMetrics(), interrupted: Boolean = false): VoiceTurn {
            val cpu = startCpu?.let { start -> (parts.processCpuMs.invoke() - start).takeIf { it >= 0 } }
            return ended(id, outcome, heard, metrics.copy(processCpuMs = cpu, reservedModelBytes = parts.models.heldBytes), interrupted)
        }
        val plan = parts.plan()
        val model = parts.installed().firstOrNull { it.id == plan.recognizer }
        if (model == null) {
            open?.close()
            return Step(finish(VoiceOutcome.Unavailable(VoiceReason.MODEL_MISSING, "O reconhecimento de voz não está disponível agora")), null, null)
        }
        require(VoiceState.LISTENING)
        _partial.value = null
        var attempts = 0
        var mic = open
        var hearing: Hearing
        try {
            while (true) {
                attempts++
                val session = mic ?: when (val start = parts.microphone.open(parts.capture())) {
                    is CaptureStart.Open -> start.session.also { mic = it }
                    is CaptureStart.Refused -> {
                        if (start.problem in PASSING && attempts < config.captureAttempts) { delay(config.retryDelayMs * attempts); continue }
                        return Step(finish(VoiceOutcome.Unavailable(VoiceReason.MICROPHONE, microphone(start.problem)), metrics = TurnMetrics(captureAttempts = attempts)), null, null)
                    }
                }
                hearing = hear(session, detector, model, plan, if (attempts == 1) before else emptyList())
                val lost = hearing.problem ?: break
                session.close()
                mic = null
                // Se a pessoa já falava, metade de uma frase não vira comando: ela precisa repetir.
                if (hearing.started || lost !in PASSING || attempts >= config.captureAttempts) {
                    return Step(finish(VoiceOutcome.Unavailable(VoiceReason.MICROPHONE, microphone(lost)), metrics = hearing.metrics.copy(captureAttempts = attempts)), null, null)
                }
                delay(config.retryDelayMs * attempts)
            }
            var metrics = hearing.metrics.copy(captureAttempts = attempts)
            if (hearing.metrics.end == TurnEnd.NO_SPEECH) return Step(finish(VoiceOutcome.NotRecognized(VoiceReason.NO_SPEECH, ""), metrics = metrics), null, null)
            val first = hearing.text ?: return Step(finish(VoiceOutcome.Unavailable(hearing.reason ?: VoiceReason.FAILED, "Não consegui reconhecer a fala agora"), metrics = metrics), null, null)
            // Sem duplex o microfone não precisa mais ficar aberto.
            if (mic != null && ConversationMode.of(mic.effects) == ConversationMode.HALF_DUPLEX) { mic.close(); mic = null }

            val refined = parts.secondPass?.refine(first, hearing.audio, plan)
            val transcript = refined?.transcript ?: first
            val textAt = clock.monotonicNs()
            metrics = metrics.copy(secondPass = refined?.outcome ?: SecondPass.DISABLED, finalMs = ms(textAt - hearing.endedAt), confidence = transcript.confidence)
            require(VoiceState.ACTING)
            val outcome = act(transcript, id, hearing)
            val done = clock.monotonicNs()
            metrics = metrics.copy(actionMs = ms(done - textAt), speechToActionMs = hearing.lastVoiceAt?.let { ms(done - it) })
            // Falar sobre o próprio eco criaria outro eco: esse aviso só aparece na tela.
            val spoken = if ((outcome as? VoiceOutcome.NotRecognized)?.reason == VoiceReason.ECHO) Spoken(null, null) else say(outcome.response, mic, detector, last)
            metrics = metrics.copy(voiceProblem = spoken.problem, speechToVoiceMs = spoken.startedAt?.let { at -> hearing.lastVoiceAt?.let { ms(at - it) } })
            val turn = finish(outcome, transcript.text, metrics, spoken.barge != null)
            if (spoken.barge == null) { mic?.close(); mic = null }
            return Step(turn, mic, spoken.barge).also { mic = null }
        } finally {
            // Só chega aqui com o microfone na mão em erro ou cancelamento; quem interrompeu leva a sessão adiante.
            mic?.close()
        }
    }

    private suspend fun act(transcript: Transcript, id: String, hearing: Hearing): VoiceOutcome {
        val verdict = echo.judge(transcript.text, hearing.fromMs, hearing.toMs)
        val text = when (verdict.decision) {
            EchoDecision.USER -> transcript
            EchoDecision.ECHO -> return VoiceOutcome.NotRecognized(VoiceReason.ECHO, "")
            // Sobrou fala da pessoa: vale, mas nunca com certeza alta.
            EchoDecision.DOUBTFUL -> verdict.withoutEcho?.let { Transcript(it, minOf(transcript.confidence ?: DOUBT, DOUBT)) }
                ?: return VoiceOutcome.NotRecognized(VoiceReason.ECHO, "Minha voz atrapalhou. Pode repetir?")
        }
        return parts.router.route(text, id)
    }

    private class Hearing(
        val text: Transcript?, val audio: FloatArray, val metrics: TurnMetrics, val started: Boolean, val problem: CaptureProblem?, val reason: VoiceReason?,
        val endedAt: Long, val lastVoiceAt: Long?, val fromMs: Long, val toMs: Long,
    )

    /** Captura e detecção em uma corrotina, reconhecimento em outra: um modelo lento não perde áudio nem atrasa o fim de fala. */
    private suspend fun hear(session: CaptureSession, detector: VoiceDetector, model: VoiceModel, plan: VoicePlan, before: List<AudioFrame>): Hearing = coroutineScope {
        val profile = parts.calibration()
        val gate = SpeechGate(profile.gate)
        val gain = AdaptiveGain(profile.gain)
        // Sem o modelo de voz o detector erra mais nas pausas, e a espera precisa ser maior.
        val pace = if (detector is EnergyVoiceDetector) EndOfSpeechSettings.WITHOUT_MODEL.pace else profile.endOfSpeech.pace
        val end = EndOfSpeech(profile.endOfSpeech.copy(maxSpeechMs = minOf(profile.endOfSpeech.maxSpeechMs, plan.maxTurnMs), pace = pace))
        detector.reset()
        val frames = Channel<FloatArray>(Channel.UNLIMITED) // Limitado pela duração máxima do turno.
        val waiting = AtomicInteger()
        val audio = ArrayList<FloatArray>()
        val work = Work()
        val recognition = async(worker) { recognize(frames, waiting, audio, model, plan, work) }

        var lost = 0L
        var total = 0L
        var lastVoice: Long? = null
        var fromMs = 0L
        var problem: CaptureProblem? = null
        val backlog = ArrayDeque(before)
        var reason: TurnEnd? = null
        try {
            while (reason == null) {
                val late = backlog.removeFirstOrNull()
                val frame = late ?: when (val next = session.next()) {
                    is Captured.Frame -> next.frame
                    is Captured.Ended -> { problem = next.problem; break }
                }
                lost += frame.lostBefore
                total++
                val probability = detector.probability(frame.samples)
                val result = gate.accept(frame, probability)
                // O áudio guardado da interrupção chega de uma vez: o momento dele é anterior ao de agora.
                val heardAt = clock.monotonicNs() - backlog.size * VoiceAudio.FRAME_MS * 1_000_000L
                if (result.opened && work.speechAt == null) {
                    work.speechAt = heardAt
                    // Sem o áudio guardado antes da voz: é o momento da fala que se compara com a resposta.
                    fromMs = heardAt / 1_000_000 - (profile.gate.startFrames - 1) * VoiceAudio.FRAME_MS
                }
                if (result.voiced) lastVoice = heardAt
                for (heard in result.frames) {
                    val louder = gain.process(heard.samples, if (result.voiced) 1f else 0f)
                    synchronized(audio) { audio += louder }
                    waiting.incrementAndGet()
                    frames.trySend(louder)
                }
                reason = end.accept(result.voiced && (end.started || gate.state == SoundState.SPEECH), work.completeness)
            }
        } finally { frames.close() }
        val endedAt = clock.monotonicNs()
        val metrics = TurnMetrics(
            recognizer = model.id, audioMs = total * VoiceAudio.FRAME_MS, endWaitMs = lastVoice?.let { ms(endedAt - it) }, lostSamples = lost, end = reason ?: end.interrupt(),
        )
        fun hearing(text: Transcript?, why: VoiceReason?) = Hearing(
            text, synchronized(audio) { join(audio) }, metrics.copy(firstPartialMs = work.firstPartialAt?.let { at -> work.speechAt?.let { ms(at - it) } }, partials = work.partials, partialsSkipped = work.skipped, recognitionAttempts = work.attempts),
            end.started, problem, why, endedAt, lastVoice, fromMs, (lastVoice ?: endedAt) / 1_000_000,
        )
        if (problem != null || reason == TurnEnd.NO_SPEECH) { recognition.cancel(); return@coroutineScope hearing(null, null) }
        require(VoiceState.RECOGNIZING)
        val answer = withTimeoutOrNull(config.finalTimeoutMs) { recognition.await() }
        if (answer == null) { recognition.cancel(); return@coroutineScope hearing(null, VoiceReason.FAILED) }
        hearing((answer as? ModelUse.Done)?.value, (answer as? ModelUse.Missing)?.let { if (it.gap == ModelGap.NOT_ADMITTED || it.gap == ModelGap.NOT_ENOUGH_RAM) VoiceReason.NOT_ADMITTED else VoiceReason.FAILED })
    }

    private class Work {
        @Volatile var completeness = PhraseCompleteness.UNKNOWN
        @Volatile var speechAt: Long? = null
        @Volatile var firstPartialAt: Long? = null
        @Volatile var partials = 0
        @Volatile var skipped = 0
        @Volatile var attempts = 0
    }

    private suspend fun recognize(frames: Channel<FloatArray>, waiting: AtomicInteger, audio: List<FloatArray>, model: VoiceModel, plan: VoicePlan, work: Work): ModelUse<Transcript> {
        // Sem fala não há modelo: o primeiro quadro é o que carrega.
        val first = frames.receiveCatching().getOrNull() ?: return ModelUse.Done(Transcript(""))
        waiting.decrementAndGet()
        // A falha volta como resultado: lançar aqui cancelaria a captura e perderia as medidas do turno.
        return try { listening(first, frames, waiting, audio, model, plan, work) } catch (e: CancellationException) { throw e } catch (e: Exception) { ModelUse.Missing(ModelGap.LOAD_FAILED, e.javaClass.simpleName) }
    }

    private suspend fun listening(first: FloatArray, frames: Channel<FloatArray>, waiting: AtomicInteger, audio: List<FloatArray>, model: VoiceModel, plan: VoicePlan, work: Work): ModelUse<Transcript> =
        parts.models.use(model, plan.threads, plan.keepWarmMs, exclusive = !plan.together, load = { parts.loadRecognizer(model, plan.threads) }) { engine ->
            val context = parts.context()
            work.attempts = 1
            try { live(engine, context, first, frames, waiting, plan, work) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // O áudio está guardado: tenta de novo com ele inteiro, um número fixo de vezes.
                for (rest in frames) waiting.decrementAndGet()
                var failure: Exception = e
                while (work.attempts < config.recognitionAttempts) {
                    work.attempts++
                    try { return@use engine.open(context).use { stream -> synchronized(audio) { audio.toList() }.forEach(stream::accept); stream.finish() } }
                    catch (again: CancellationException) { throw again } catch (again: Exception) { failure = again }
                }
                throw failure
            }
        }

    private suspend fun live(engine: SpeechRecognizer, context: List<ContextPhrase>, first: FloatArray, frames: Channel<FloatArray>, waiting: AtomicInteger, plan: VoicePlan, work: Work): Transcript = engine.open(context).use { stream ->
        val every = maxOf(1, plan.partialEveryMs / VoiceAudio.FRAME_MS)
        var since = 1
        stream.accept(first)
        for (frame in frames) {
            currentCoroutineContext().ensureActive()
            stream.accept(frame)
            val behind = waiting.decrementAndGet()
            if (++since < every) continue
            since = 0
            // Atrasado: o parcial fica para depois, o áudio não.
            if (behind > MAX_BEHIND) { work.skipped++; continue }
            val text = stream.partial()
            if (text.text.isEmpty()) continue
            if (work.firstPartialAt == null) work.firstPartialAt = clock.monotonicNs()
            work.partials++
            work.completeness = sense.of(text.text)
            _partial.value = text
        }
        stream.finish()
    }

    /** Escrito pela fala e pela escuta, em threads diferentes. */
    private class Live { @Volatile var startedAt: Long? = null; @Volatile var barge: List<AudioFrame>? = null }

    private class Spoken(val startedAt: Long?, val barge: List<AudioFrame>?, val problem: SpeechProblem? = null)

    private suspend fun say(text: String, mic: CaptureSession?, detector: VoiceDetector, last: Boolean): Spoken {
        val voice = if (text.isBlank()) null else parts.voice()
        if (voice == null) return Spoken(null, null, if (text.isNotBlank()) SpeechProblem.NO_LOCAL_VOICE else null)
        var problem: SpeechProblem? = null
        val live = Live()
        val talk = Talk(voice)
        // Quem observar SPEAKING já precisa conseguir interromper a resposta.
        speaking = talk
        try {
            if (!move(VoiceState.SPEAKING)) return Spoken(null, null)
            coroutineScope {
                val listener = if (mic == null || last) null else launch {
                    val interrupt = BargeInDetector()
                    var ready = false
                    while (isActive) {
                        val frame = (mic.next() as? Captured.Frame)?.frame ?: break
                        // O nível do eco só pode ser medido com a resposta já tocando.
                        if (live.startedAt == null) continue
                        if (!ready) { interrupt.begin(mic.effects); detector.reset(); ready = true }
                        val hit = interrupt.accept(frame, detector.probability(frame.samples)) ?: continue
                        live.barge = hit.frames
                        talk.stop()
                        break
                    }
                }
                val speech = async(start = CoroutineStart.LAZY) {
                    withTimeoutOrNull(config.speakTimeoutMs) {
                        voice.speak(text, parts.style()) { val now = clock.monotonicNs(); live.startedAt = now; echo.started(text, now / 1_000_000) }
                    }
                }
                try {
                    if (talk.begin(speech)) when (val end = speech.await()) {
                        null -> { voice.stop(); problem = SpeechProblem.TIMEOUT }
                        is SpeechEnd.Failed -> problem = end.problem
                        else -> {}
                    }
                } catch (e: CancellationException) { currentCoroutineContext().ensureActive() } finally { speech.cancel(); listener?.cancel() }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // A ação já foi feita: a falha da voz não desfaz o resultado, só fica registrada.
            problem = SpeechProblem.ENGINE_ERROR
        } finally {
            speaking = null
            if (live.startedAt != null) echo.ended(clock.monotonicNs() / 1_000_000, completed = live.barge == null)
        }
        return Spoken(live.startedAt, live.barge, problem)
    }

    private fun ms(ns: Long) = ns / 1_000_000

    private companion object {
        /** Meio segundo de áudio esperando: o aparelho não está acompanhando. */
        const val MAX_BEHIND = 16
        const val DOUBT = 0.6f
        /** Problemas que podem passar sozinhos. */
        val PASSING = setOf(CaptureProblem.READ_ERROR, CaptureProblem.SYSTEM_ERROR, CaptureProblem.DISCONNECTED)

        fun join(parts: List<FloatArray>): FloatArray {
            val all = FloatArray(parts.sumOf { it.size })
            var at = 0
            for (part in parts) { part.copyInto(all, at); at += part.size }
            return all
        }

        fun microphone(problem: CaptureProblem): String = when (problem) {
            CaptureProblem.NO_PERMISSION -> "Preciso da permissão do microfone para ouvir"
            CaptureProblem.BUSY, CaptureProblem.ALREADY_CAPTURING -> "Outro aplicativo está usando o microfone"
            CaptureProblem.SILENCED -> "O microfone está bloqueado agora, por uma chamada ou pela privacidade do aparelho"
            CaptureProblem.UNSUPPORTED -> "Este aparelho não tem microfone disponível"
            else -> "O microfone parou. Tente de novo"
        }
    }
}
