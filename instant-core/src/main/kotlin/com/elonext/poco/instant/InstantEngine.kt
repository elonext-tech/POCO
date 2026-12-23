package com.elonext.poco.instant

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.instant.apps.AppResolver
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.AppResolution
import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.CommandPack
import com.elonext.poco.instant.contracts.ComplexKind
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.InputSource
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.instant.contracts.IntentEngine
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.ParameterProblem
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.contracts.Specialist
import com.elonext.poco.instant.decision.Authorization
import com.elonext.poco.instant.decision.Certainty
import com.elonext.poco.instant.decision.ConfidenceEngine
import com.elonext.poco.instant.decision.SecurityGate
import com.elonext.poco.instant.diagnostics.InstantDiagnostics
import com.elonext.poco.instant.diagnostics.InstantReport
import com.elonext.poco.instant.intent.FastIntentEngine
import com.elonext.poco.instant.language.AliasDictionary
import com.elonext.poco.instant.language.FuzzyMatcher
import com.elonext.poco.instant.memory.ContextMemory
import com.elonext.poco.instant.memory.InstantCache
import com.elonext.poco.instant.registry.CommandRegistry
import com.elonext.poco.instant.response.ResponseEngine
import com.elonext.poco.instant.response.SpeechOutput
import com.elonext.poco.instant.runtime.ActionPlanner
import com.elonext.poco.instant.runtime.DuplicateGuard
import com.elonext.poco.instant.runtime.PriorityScheduler
import com.elonext.poco.instant.runtime.Scheduled
import com.elonext.poco.instant.utility.CalculationException
import com.elonext.poco.instant.utility.QuickUtilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.EnumMap
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

public object InstantInfo { public const val VERSION: String = "0.1.0-dev" }

/** O que o motor recebe de fora. Só [host], [apps] e [executor] são obrigatórios. */
public class InstantPlatform(
    /** O próprio POCO Engine: política vigente e admissão. */
    public val host: AgentOrchestratorHost,
    public val apps: AppCatalog,
    public val executor: ActionExecutor,
    public val sdk: Int = Int.MAX_VALUE,
    public val neural: Specialist? = null,
    public val knowledge: Specialist? = null,
    public val speech: SpeechOutput? = null,
)

/**
 * Recebe texto, entende, autoriza e executa, sem modelo de linguagem nem internet. Criar é barato: o catálogo só é lido no
 * primeiro pedido ou em [warmUp]. Nenhuma falha prevista vira exceção; só o cancelamento de quem chamou é repassado.
 */
public class InstantEngine(
    private val platform: InstantPlatform,
    private val config: InstantConfig = InstantConfig(),
    packs: List<CommandPack> = emptyList(),
    aliases: Map<String, String> = emptyMap(),
    private val clock: EngineClock = EngineClock.System,
    calendar: java.time.Clock = java.time.Clock.systemDefaultZone(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    /** Tudo o que depende do catálogo e dos apelidos; trocado inteiro quando um deles muda. */
    private inner class Language(packs: List<CommandPack>, aliases: Map<String, String>) {
        val registry: CommandRegistry = packs.fold(CommandRegistry.bundled()) { registry, pack -> registry.with(pack) }
        val names = aliases.entries.fold(AliasDictionary.bundled()) { names, (alias, app) -> names.withCustom(alias, app) }
        val intents: IntentEngine = FastIntentEngine(registry, names)
        val resolver = AppResolver(platform.apps, names, FuzzyMatcher) { cache.invalidate() }
    }

    /** Pedido à espera de um "sim". [authorized] diz se a pergunta era de autorização ou só de entendimento. */
    private class Held(val command: Interpretation.Command, val source: InputSource, val authorized: Boolean, val app: AppResolution.Found?)

    private inner class Trace(val id: String, val source: InputSource) {
        private val started = clock.monotonicNs()
        private val stages = EnumMap<Stage, Long>(Stage::class.java)
        var match: MatchKind? = null
        var cached = false
        var turn = 0
        val epoch = this@InstantEngine.epoch.get()

        /** Depois de [forget], um pedido antigo que ainda rodava não volta a gravar nada. */
        inline fun whileCurrent(block: () -> Unit): Unit = synchronized(lock) { if (epoch == this@InstantEngine.epoch.get()) block() }
        fun remember(heard: Interpretation.Command, app: InstalledApp?): Unit = whileCurrent { context.remember(heard, app) }

        inline fun <T> time(stage: Stage, block: () -> T): T {
            val from = clock.monotonicNs()
            try { return block() } finally { stages[stage] = (stages[stage] ?: 0) + clock.monotonicNs() - from }
        }

        fun waited(ns: Long) {
            if (ns <= 0) return
            stages[Stage.DISPATCH] = (stages[Stage.DISPATCH] ?: 0) - ns
            stages[Stage.CONFIRMATION] = (stages[Stage.CONFIRMATION] ?: 0) + ns
        }

        fun result(
            state: InstantState, response: String, command: String? = null, handler: Handler = Handler.INSTANT, error: InstantError? = null,
            confirmation: String? = null, options: List<String> = emptyList(),
        ) = InstantResult(id, state, response, command, handler, error, confirmation, options, EnumMap(stages), clock.monotonicNs() - started)
    }

    private val packs = packs.toMutableList()
    private val aliases = LinkedHashMap(aliases)
    private val lock = Any()
    private val turns = AtomicInteger()
    private val epoch = AtomicInteger()
    @Volatile private var language = lazy { Language(packs, aliases) }
    @Volatile private var closed = false

    private val confidence = ConfidenceEngine(config)
    private val gate = SecurityGate<Held>(config.confirmationMs, clock)
    private val duplicates = DuplicateGuard(config.speechRepeatMs, clock)
    private val context = ContextMemory(config.contextMs, clock)
    private val cache = InstantCache { limits().cacheEntries }
    private val history = InstantDiagnostics { limits().history }
    private val utilities = QuickUtilities(calendar)
    private val actions = PriorityScheduler({ limits().concurrency }, { limits().queue })

    /** Separado: uma inferência longa não pode ocupar a vaga da lanterna. */
    private val specialists = PriorityScheduler({ 1 }, { 1 })

    private fun limits() = InstantLimits.of(platform.host.policy.value)

    /** Lê o catálogo antes do primeiro pedido, para ele não pagar esse tempo. */
    public suspend fun warmUp(): InstantError? = withContext(dispatcher) {
        try { language.value; null } catch (_: IllegalArgumentException) { InstantError(InstantErrorCode.CATALOG_INVALID) }
    }

    /** Lança IllegalArgumentException, sem mudar nada, se o pacote for inválido. */
    public fun addCommands(pack: CommandPack): Unit = replace(packs + pack, aliases)

    /** [appId] é o id de um aplicativo do dicionário. */
    public fun addAlias(alias: String, appId: String): Unit = replace(packs, aliases + (alias to appId))

    private fun replace(newPacks: List<CommandPack>, newAliases: Map<String, String>): Unit = synchronized(lock) {
        val built = Language(newPacks, newAliases)
        packs.clear(); packs += newPacks
        val copy = LinkedHashMap(newAliases)
        aliases.clear(); aliases += copy
        if (language.isInitialized()) language.value.resolver.close()
        language = lazyOf(built)
        cache.invalidate()
    }

    public suspend fun handle(request: InstantRequest): InstantResult {
        val trace = Trace(request.id ?: UUID.randomUUID().toString(), request.source)
        return finish(trace) { process(request, trace) }
    }

    /** Resposta ao pedido que voltou com [InstantResult.confirmation]. */
    public suspend fun confirm(token: String, accepted: Boolean = true): InstantResult {
        val trace = Trace(token, InputSource.TEXT)
        return finish(trace) { if (closed) closed(trace) else { trace.turn = nextTurn(); answer(token, accepted, trace) } }
    }

    /** Interrompe o que está em curso ou na fila e descarta a pergunta pendente. Pode ser chamado de qualquer thread. */
    public fun cancel(): Boolean {
        val dropped = gate.drop()
        return actions.cancelAll() + specialists.cancelAll() > 0 || dropped
    }

    private suspend fun finish(trace: Trace, block: suspend () -> InstantResult): InstantResult {
        val result = withContext(dispatcher) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                // O serviço do Android pode cair no meio do pedido. Quem chamou recebe um estado, não uma exceção.
                if (language.isInitialized()) trace.result(InstantState.FAILED, ResponseEngine.SYSTEM_FAILED, error = InstantError(InstantErrorCode.INTERNAL))
                else trace.result(InstantState.FAILED, ResponseEngine.BROKEN, error = InstantError(InstantErrorCode.CATALOG_INVALID))
            }
        }
        trace.whileCurrent { history.record(result, trace.source, trace.match, trace.cached) }
        // A ação já aconteceu: uma falha da voz não pode escondê-la de quem chamou.
        if (result.response.isNotEmpty()) try { platform.speech?.speak(result.response) } catch (e: CancellationException) { throw e } catch (_: RuntimeException) { }
        return result
    }

    private suspend fun process(request: InstantRequest, trace: Trace): InstantResult {
        if (closed) return closed(trace)
        if (!request.final) return trace.result(InstantState.IGNORED, "")
        if (!duplicates.accept(request)) return trace.result(InstantState.IGNORED, "", error = InstantError(InstantErrorCode.DUPLICATE))
        trace.turn = nextTurn()
        reply(request.text)?.let { yes ->
            gate.waiting()?.let { token ->
                if (yes && (denied(request) || !clear(request))) return trace.result(InstantState.NEEDS_CONFIRMATION, ResponseEngine.CONFIRM_AGAIN, confirmation = token)
                return answer(token, yes, trace)
            }
        }
        gate.drop()
        // A geração é lida antes do catálogo: se ele mudar no meio, o resultado antigo não entra no cache.
        val generation = cache.generation()
        val kit = language.value
        choice(request.text)?.let { return if (denied(request)) misunderstood(trace) else open(it, trace, request.transcriptionConfidence) }

        val key = request.text.trim().lowercase()
        val known = if (request.source == InputSource.TEXT) cache.get(key) else null
        if (known != null) {
            trace.cached = true
            return command(kit, known.interpretation, trace, app = known.app)
        }
        return when (val heard = trace.time(Stage.RECOGNITION) { interpret(kit, request) }) {
            is Interpretation.Command -> command(kit, heard, trace, request.transcriptionConfidence, remember = { app ->
                if (request.source == InputSource.TEXT) cache.put(key, InstantCache.Entry(heard, app), generation)
            })
            is Interpretation.Negated -> trace.result(InstantState.IGNORED, ResponseEngine.NEGATED, heard.commandId)
            is Interpretation.Incomplete -> trace.result(
                InstantState.NEEDS_CLARIFICATION, ResponseEngine.parameter(heard.parameter, heard.problem), heard.commandId, error = InstantError(InstantErrorCode.PARAMETER),
            )
            is Interpretation.Ambiguous -> trace.result(InstantState.NEEDS_CLARIFICATION, ResponseEngine.SEVERAL_COMMANDS, error = InstantError(InstantErrorCode.AMBIGUOUS))
            is Interpretation.Complex -> consult(heard.kind, request.text, trace)
            Interpretation.Unknown -> misunderstood(trace)
        }
    }

    /** As outras hipóteses do reconhecedor de voz ajudam quando a primeira falha e freiam quando uma delas é uma negação. */
    private fun interpret(kit: Language, request: InstantRequest): Interpretation {
        val first = kit.intents.interpret(request.text)
        if (request.source != InputSource.SPEECH || request.alternatives.isEmpty()) return first
        // Cada hipótese custa uma leitura inteira, e ignorar o excesso esconderia uma negação.
        if (request.alternatives.size > MAX_ALTERNATIVES) return Interpretation.Unknown
        val others = request.alternatives.map(kit.intents::interpret)
        // Vale para todas as hipóteses, inclusive quando a primeira não foi entendida.
        if (first !is Interpretation.Negated && others.any { it is Interpretation.Negated }) return Interpretation.Unknown
        return when (first) {
            Interpretation.Unknown -> others.firstNotNullOfOrNull { other ->
                (other as? Interpretation.Command)?.takeIf { kit.registry[it.commandId]?.risk == RiskLevel.SIMPLE }?.let { it.copy(confidence = it.confidence * ALTERNATIVE_WEIGHT) }
            } ?: first
            else -> first
        }
    }

    private suspend fun command(
        kit: Language, heard: Interpretation.Command, trace: Trace, transcription: Float? = null, app: AppResolution.Found? = null,
        clarified: Boolean = false, authorized: Boolean = false, remember: (AppResolution.Found?) -> Unit = {},
    ): InstantResult {
        val definition = kit.registry[heard.commandId] ?: return misunderstood(trace)
        trace.match = heard.match
        val certainty = if (clarified) Certainty.HIGH else confidence.classify(heard, definition.risk, transcription).let {
            // O interpretador não conhece os aplicativos da pessoa: um nome igual ao de um instalado tira a dúvida dele, não a da voz.
            // Aplicativo do dicionário com dúvida tem outro motivo, por exemplo "o WhatsApp da loja": essa continua.
            if (it == Certainty.MEDIUM && definition.executor == ExecutorKind.APP && kit.names.find(text(heard, "app")).none { app -> app.exact } && kit.resolver.hasLabel(text(heard, "app"), raw(heard, "app"))) {
                confidence.classify(heard.copy(confidence = 1f), definition.risk, transcription)
            } else it
        }
        if (certainty == Certainty.LOW) return misunderstood(trace, InstantErrorCode.LOW_CONFIDENCE)
        val authorization = trace.time(Stage.AUTHORIZATION) { gate.authorize(definition) }
        if (authorization == Authorization.Forbidden) {
            return trace.result(InstantState.REFUSED, ResponseEngine.FORBIDDEN, definition.id, error = InstantError(InstantErrorCode.FORBIDDEN))
        }
        if (definition.executor == ExecutorKind.NONE) return notImplemented(definition, trace)
        if (certainty == Certainty.MEDIUM) {
            val token = hold(heard, trace, authorized = false, app) ?: return overtaken(definition, trace)
            return trace.result(
                InstantState.NEEDS_CLARIFICATION, ResponseEngine.didYouMean(definition, heard.parameters), definition.id,
                error = InstantError(InstantErrorCode.LOW_CONFIDENCE), confirmation = token,
            )
        }
        val asks = authorization == Authorization.ConfirmationRequired && !authorized
        if (definition.executor == ExecutorKind.CONTROL || definition.executor == ExecutorKind.UTILITY) return when {
            asks -> ask(definition, heard, null, trace)
            definition.executor == ExecutorKind.CONTROL -> control(kit, definition, trace)
            else -> calculate(definition, heard, trace)
        }
        val target = if (definition.executor != ExecutorKind.APP || app != null) app else {
            when (val found = trace.time(Stage.RESOLUTION) { kit.resolver.resolve(text(heard, "app"), raw(heard, "app")) }) {
                is AppResolution.Found -> found
                else -> return unresolved(found, definition.id, trace)
            }
        }
        if (definition.executor == ExecutorKind.MESSAGE && raw(heard, "body").isBlank()) {
            return trace.result(
                InstantState.NEEDS_CLARIFICATION, ResponseEngine.parameter("body", ParameterProblem.MISSING), definition.id, error = InstantError(InstantErrorCode.PARAMETER),
            )
        }
        val action = ActionPlanner.plan(definition, heard.parameters, target?.app, messenger(kit, heard)) ?: return notImplemented(definition, trace)
        if (asks) return ask(definition, heard, action, trace, target)
        val simple = definition.risk == RiskLevel.SIMPLE
        // Texto livre (busca, número) não vai para o cache.
        if (simple && heard.parameters.all { (name, value) -> value !is Parameter.Text || name in CLOSED_TEXT }) remember(target)
        return execute(definition, heard, action, trace).also { if (simple && it.state in KEPT) trace.remember(heard, target?.app) }
    }

    /** O pedido exato que será feito, com destino e texto, para a pessoa saber o que confirma. */
    private fun ask(definition: CommandDefinition, heard: Interpretation.Command, action: Action?, trace: Trace, app: AppResolution.Found? = null): InstantResult {
        val token = hold(heard, trace, authorized = true, app) ?: return overtaken(definition, trace)
        return trace.result(InstantState.NEEDS_CONFIRMATION, ResponseEngine.confirm(definition, heard.parameters, action), definition.id, confirmation = token)
    }

    /** null se um pedido mais novo ou um [forget] já chegou: a pergunta antiga não pode ficar esperando o "sim" dele. */
    private fun hold(heard: Interpretation.Command, trace: Trace, authorized: Boolean, app: AppResolution.Found?): String? =
        synchronized(lock) { if (trace.turn == turns.get() && trace.epoch == epoch.get()) gate.hold(Held(heard, trace.source, authorized, app)) else null }

    private fun nextTurn(): Int = synchronized(lock) { turns.incrementAndGet() }

    private fun overtaken(definition: CommandDefinition, trace: Trace) = trace.result(InstantState.CANCELLED, ResponseEngine.CANCELLED, definition.id)

    /** Destino da mensagem; null quando o aplicativo pedido não é um dos suportados, para nunca abrir outro no lugar. */
    private fun messenger(kit: Language, heard: Interpretation.Command): String? {
        val asked = text(heard, "app")
        return when {
            asked.isEmpty() || kit.names.find(asked).any { it.exact && it.app.id == "whatsapp" } -> "whatsapp_message"
            asked == "sms" -> "sms_message"
            else -> null
        }
    }

    private suspend fun execute(definition: CommandDefinition, heard: Interpretation.Command, action: Action, trace: Trace): InstantResult {
        fun failed(state: InstantState, response: String, code: InstantErrorCode) = trace.result(state, response, definition.id, error = InstantError(code))
        if (definition.minSdk > platform.sdk) return acted(definition, heard, action, ActionResult(ActionState.UNAVAILABLE, ActionReason.UNSUPPORTED_VERSION), trace)
        val outcome = trace.time(Stage.DISPATCH) {
            actions.run(WorkPriority.USER_VISIBLE) {
                platform.executor.unavailable(action) ?: when (val slot = admit(trace.id)) {
                    null -> null
                    else -> slot.use { withTimeoutOrNull(config.actionTimeoutMs) { platform.executor.execute(action) } ?: ActionResult(ActionState.FAILED, ActionReason.TIMEOUT) }
                }
            }
        }
        return when (outcome) {
            is Scheduled.Completed -> outcome.value?.let { acted(definition, heard, action, it, trace) } ?: failed(InstantState.UNAVAILABLE, ResponseEngine.BUSY, InstantErrorCode.BUSY)
            Scheduled.QueueFull -> failed(InstantState.UNAVAILABLE, ResponseEngine.BUSY, InstantErrorCode.BUSY)
            Scheduled.Interrupted -> trace.result(InstantState.CANCELLED, ResponseEngine.INTERRUPTED, definition.id)
        }
    }

    /**
     * Um toque do usuário é curto e leve, por isso continua aceito com o aparelho quente ou sem memória. Se outro pilar ocupa
     * todas as vagas, espera um instante em vez de falhar.
     */
    private suspend fun admit(id: String): Admission.Granted? {
        repeat(ADMISSION_TRIES) {
            (platform.host.admit(WorkRequest("instant:$id", WorkPriority.CRITICAL, memoryMb = 1)) as? Admission.Granted)?.let { return it }
            delay(ADMISSION_WAIT_MS)
        }
        return null
    }

    private fun acted(definition: CommandDefinition, heard: Interpretation.Command, action: Action, done: ActionResult, trace: Trace): InstantResult {
        trace.waited(done.confirmationNs)
        val state = when (done.state) {
            ActionState.CONFIRMED -> InstantState.DONE
            ActionState.DISPATCHED -> InstantState.DISPATCHED
            ActionState.NEEDS_USER -> InstantState.NEEDS_USER
            ActionState.UNAVAILABLE -> InstantState.UNAVAILABLE
            ActionState.DENIED -> InstantState.REFUSED
            ActionState.FAILED -> InstantState.FAILED
        }
        val response = trace.time(Stage.RESPONSE) { ResponseEngine.acted(definition, action, heard.parameters, done) }
        return trace.result(state, response, definition.id, error = done.reason?.let { InstantError(if (it == ActionReason.TIMEOUT) InstantErrorCode.TIMEOUT else InstantErrorCode.ACTION, it) })
    }

    private fun calculate(definition: CommandDefinition, heard: Interpretation.Command, trace: Trace): InstantResult = try {
        val answer = trace.time(Stage.DISPATCH) { utilities.run(definition.arguments["op"], heard.parameters) }
        if (answer == null) notImplemented(definition, trace) else {
            if (definition.risk == RiskLevel.SIMPLE) trace.remember(heard, null)
            trace.result(InstantState.DONE, answer, definition.id)
        }
    } catch (e: CalculationException) {
        trace.result(InstantState.FAILED, e.message.orEmpty(), definition.id, error = InstantError(InstantErrorCode.CALCULATION))
    }

    private suspend fun control(kit: Language, definition: CommandDefinition, trace: Trace): InstantResult {
        fun ask(response: String) = trace.result(InstantState.NEEDS_CLARIFICATION, response, definition.id, error = InstantError(InstantErrorCode.NO_CONTEXT))
        val last = context.lastCommand()
        return when (definition.arguments["op"]) {
            "cancel" -> if (actions.cancelAll() + specialists.cancelAll() > 0) trace.result(InstantState.CANCELLED, ResponseEngine.INTERRUPTED, definition.id)
            else trace.result(InstantState.DONE, ResponseEngine.NOTHING_TO_CANCEL, definition.id)
            "repeat" -> if (last == null) ask(ResponseEngine.NOTHING_TO_REPEAT) else command(kit, last.copy(confidence = 1f, match = MatchKind.CONTEXT), trace)
            "more", "less" -> {
                val up = definition.arguments["op"] == "more"
                if (last?.commandId?.startsWith("volume.") != true) ask(if (up) ResponseEngine.INCREASE_WHAT else ResponseEngine.DECREASE_WHAT)
                else command(kit, Interpretation.Command(if (up) "volume.up" else "volume.down", last.parameters.filterKeys { it == "stream" }, 1f, MatchKind.CONTEXT), trace)
            }
            "other" -> {
                val app = context.lastApp()
                when (val other = app?.let { trace.time(Stage.RESOLUTION) { kit.resolver.other(it) } }) {
                    is AppResolution.Found -> open(other.app, trace)
                    is AppResolution.Several -> unresolved(other, "app.open", trace)
                    else -> ask(ResponseEngine.NO_OTHER_APP)
                }
            }
            else -> notImplemented(definition, trace)
        }
    }

    /** Abre o aplicativo que o contexto ou a escolha do usuário já determinou. */
    private suspend fun open(app: InstalledApp, trace: Trace, transcription: Float? = null): InstantResult = command(
        language.value, Interpretation.Command("app.open", mapOf("app" to Parameter.Text(app.label.lowercase(), app.label)), 1f, MatchKind.CONTEXT), trace, transcription,
        app = AppResolution.Found(app, MatchKind.CONTEXT),
    )

    private fun unresolved(found: AppResolution, commandId: String, trace: Trace): InstantResult = when (found) {
        is AppResolution.Several -> {
            trace.whileCurrent { context.offer(found.apps) }
            val names = found.apps.map { it.label }
            trace.result(InstantState.NEEDS_CLARIFICATION, ResponseEngine.choose(names), commandId, error = InstantError(InstantErrorCode.AMBIGUOUS), options = names)
        }
        is AppResolution.Disabled -> trace.result(
            InstantState.UNAVAILABLE, ResponseEngine.disabled(found.app.label), commandId, error = InstantError(InstantErrorCode.ACTION, ActionReason.APP_DISABLED),
        )
        is AppResolution.NotInstalled -> trace.result(
            InstantState.UNAVAILABLE, ResponseEngine.notInstalled(found.name), commandId, error = InstantError(InstantErrorCode.ACTION, ActionReason.APP_NOT_INSTALLED),
        )
        is AppResolution.Found -> error("já resolvido")
    }

    private suspend fun consult(kind: ComplexKind, text: String, trace: Trace): InstantResult {
        val (specialist, handler) = when (kind) {
            ComplexKind.INFERENCE -> platform.neural to Handler.NEURAL_ENGINE
            ComplexKind.KNOWLEDGE -> platform.knowledge to Handler.KNOWLEDGE_CENTRAL
        }
        if (specialist == null || specialist.unavailable() != null) {
            return trace.result(InstantState.UNAVAILABLE, ResponseEngine.specialistMissing(kind), handler = handler, error = InstantError(InstantErrorCode.SPECIALIST_UNAVAILABLE))
        }
        val outcome = trace.time(Stage.DISPATCH) {
            specialists.run(WorkPriority.USER_VISIBLE) {
                try {
                    withTimeoutOrNull(config.specialistTimeoutMs) { specialist.answer(text) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: RuntimeException) {
                    null // Falha do outro pilar: vira SPECIALIST_FAILED logo abaixo.
                }
            }
        }
        return when (outcome) {
            is Scheduled.Completed -> outcome.value?.let { trace.result(InstantState.DONE, it, handler = handler) }
                ?: trace.result(InstantState.FAILED, ResponseEngine.SPECIALIST_FAILED, handler = handler, error = InstantError(InstantErrorCode.SPECIALIST_FAILED))
            Scheduled.QueueFull -> trace.result(InstantState.UNAVAILABLE, ResponseEngine.BUSY, handler = handler, error = InstantError(InstantErrorCode.BUSY))
            Scheduled.Interrupted -> trace.result(InstantState.CANCELLED, ResponseEngine.CANCELLED, handler = handler)
        }
    }

    private suspend fun answer(token: String, accepted: Boolean, trace: Trace): InstantResult {
        val held = gate.redeem(token)
            ?: return trace.result(InstantState.REFUSED, ResponseEngine.EXPIRED, error = InstantError(InstantErrorCode.CONFIRMATION_EXPIRED))
        if (!accepted) return trace.result(InstantState.CANCELLED, ResponseEngine.CANCELLED, held.command.commandId)
        return command(language.value, held.command, trace, app = held.app, clarified = true, authorized = held.authorized)
    }

    /** Um "sim" ouvido mal não confirma nada. */
    private fun clear(request: InstantRequest): Boolean = request.source != InputSource.SPEECH || (request.transcriptionConfidence ?: 1f) >= CLEAR_REPLY

    /** Uma negação ou desistência em qualquer ponto de qualquer hipótese. As respostas curtas não passam pelo interpretador. */
    private fun denied(request: InstantRequest): Boolean = request.source == InputSource.SPEECH &&
        (request.alternatives.size > MAX_ALTERNATIVES || request.alternatives.any { heard -> WORD.findAll(Normalizer.normalize(heard, Normalizer.Form.NFC).lowercase()).any { it.value in DENIALS } })

    private fun reply(text: String): Boolean? = when (text.trim().trimEnd('.', '!').lowercase()) {
        "sim", "confirmo", "confirma", "pode", "pode sim", "isso", "isso mesmo", "ok", "claro" -> true
        "não", "nao", "não confirmo", "nao confirmo", "deixa", "esquece" -> false
        else -> null
    }

    /** Resposta curta a "Qual deles?": o nome ou a posição. */
    private fun choice(text: String): InstalledApp? {
        val options = context.options().ifEmpty { return null }
        val said = text.trim().trimEnd('.', '!').lowercase()
        ORDINALS.indexOfFirst { said in it }.let { if (it >= 0) return options.getOrNull(it) }
        return options.singleOrNull { it.label.lowercase() == said.removePrefix("o ").removePrefix("abre ").removePrefix("o ") }
    }

    private fun closed(trace: Trace) = trace.result(InstantState.FAILED, ResponseEngine.CLOSED, handler = Handler.NONE, error = InstantError(InstantErrorCode.ENGINE_CLOSED))
    private fun misunderstood(trace: Trace, code: InstantErrorCode = InstantErrorCode.NOT_UNDERSTOOD) =
        trace.result(InstantState.NEEDS_CLARIFICATION, ResponseEngine.NOT_UNDERSTOOD, handler = Handler.NONE, error = InstantError(code))
    private fun notImplemented(definition: CommandDefinition, trace: Trace) =
        trace.result(InstantState.UNAVAILABLE, ResponseEngine.NOT_IMPLEMENTED, definition.id, error = InstantError(InstantErrorCode.NOT_IMPLEMENTED))
    private fun text(command: Interpretation.Command, name: String) = (command.parameters[name] as? Parameter.Text)?.value.orEmpty()
    private fun raw(command: Interpretation.Command, name: String) = (command.parameters[name] as? Parameter.Text)?.raw.orEmpty()

    /** Não contém texto do usuário. Lê o catálogo se ele ainda não foi usado. */
    public fun diagnostics(): InstantReport {
        val registry = try { language.value.registry } catch (_: IllegalArgumentException) { null }
        val unsupported = registry?.commands.orEmpty().mapNotNull { command ->
            val reason = when {
                command.executor == ExecutorKind.NONE -> null
                command.minSdk > platform.sdk -> ActionReason.UNSUPPORTED_VERSION
                else -> ActionPlanner.plan(command, emptyMap(), null)?.let { platform.executor.unavailable(it)?.reason }
                    // Passa quando o assistente volta à tela: não é incompatibilidade.
                    ?.takeIf { it != ActionReason.BACKGROUND_RESTRICTED }
            }
            reason?.let { command.id to it.name }
        }.toMap()
        return history.report(InstantInfo.VERSION, registry?.let { CommandRegistry.VERSION }, platform.host.policy.value.profile.name, unsupported)
    }

    public fun exportDiagnostics(): String = InstantDiagnostics.export(diagnostics())

    /** Apaga histórico, contexto e cache. */
    public fun forget(): Unit = synchronized(lock) {
        epoch.incrementAndGet()
        history.clear(); context.clear(); cache.invalidate(); gate.drop()
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            if (language.isInitialized()) language.value.resolver.close()
        }
        cancel()
        context.clear()
        cache.invalidate()
    }

    private companion object {
        const val ALTERNATIVE_WEIGHT = 0.95f
        const val CLEAR_REPLY = 0.6f
        const val MAX_ALTERNATIVES = 20
        val WORD = Regex("""\p{L}+""")
        val DENIALS = setOf("não", "nao", "ñ", "naum", "num", "nun", "nem", "nunca", "jamais", "cancela", "cancelar", "deixa", "esquece", "pare")
        const val ADMISSION_TRIES = 20
        const val ADMISSION_WAIT_MS = 50L
        val CLOSED_TEXT = setOf("app", "stream")
        val KEPT = setOf(InstantState.DONE, InstantState.DISPATCHED, InstantState.NEEDS_USER)
        val ORDINALS = listOf(setOf("o primeiro", "primeiro", "1"), setOf("o segundo", "segundo", "2"), setOf("o terceiro", "terceiro", "3"))
    }
}
