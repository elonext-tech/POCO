package com.elonext.poco.instant

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.ResourceGovernor
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.CommandPack
import com.elonext.poco.instant.contracts.InputSource
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.instant.contracts.Specialist
import com.elonext.poco.instant.response.SpeechOutput
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.atomic.AtomicLong

internal class FakeClock : EngineClock {
    private val now = AtomicLong(1)
    override fun monotonicNs(): Long = now.addAndGet(1_000)
    override fun wallMs(): Long = 0
    fun advance(ms: Long) { now.addAndGet(ms * 1_000_000) }
}

/** Admissão de verdade do pilar 01, com a política escolhida pelo teste. */
internal class FakeHost(policy: ResourcePolicy = ResourcePolicy.CONSERVATIVE) : AgentOrchestratorHost {
    val governor = ResourceGovernor(policy)
    override val policy = MutableStateFlow(policy)
    override fun admit(request: WorkRequest): Admission = governor.admit(request)
}

internal class FakeApps(vararg apps: InstalledApp) : AppCatalog {
    var list = apps.toList()
    var reads = 0
    var observers = 0
    private var changed: (() -> Unit)? = null
    override suspend fun installed(): List<InstalledApp> { reads++; return list }
    override fun observe(onChange: () -> Unit): AutoCloseable { observers++; changed = onChange; return AutoCloseable { observers--; changed = null } }
    fun change(vararg apps: InstalledApp) { list = apps.toList(); changed?.invoke() }
}

internal class FakeExecutor(var before: suspend (Action) -> Unit = {}, var answer: (Action) -> ActionResult = { ActionResult(ActionState.DISPATCHED) }) : ActionExecutor {
    val done = java.util.Collections.synchronizedList(ArrayList<Action>())
    var blocked: ActionResult? = null
    override fun unavailable(action: Action): ActionResult? = blocked
    override suspend fun execute(action: Action): ActionResult { before(action); done += action; return answer(action) }
}

internal class FakeSpecialist(private val missing: String? = null, private val block: suspend (String) -> String = { "resposta" }) : Specialist {
    val asked = ArrayList<String>()
    override fun unavailable(): String? = missing
    override suspend fun answer(text: String): String { asked += text; return block(text) }
}

internal val WHATSAPP = InstalledApp("com.whatsapp", "WhatsApp")
internal val BUSINESS = InstalledApp("com.whatsapp.w4b", "WhatsApp Business")
internal val FREE_FIRE = InstalledApp("com.dts.freefireth", "Free Fire")
internal val FREE_FIRE_MAX = InstalledApp("com.dts.freefiremax", "Free Fire MAX")
internal val INSTAGRAM = InstalledApp("com.instagram.android", "Instagram")
internal val YOUTUBE = InstalledApp("com.google.android.youtube", "YouTube")

internal class Bench(
    val apps: FakeApps = FakeApps(WHATSAPP, FREE_FIRE, INSTAGRAM, YOUTUBE), val executor: FakeExecutor = FakeExecutor(), val host: FakeHost = FakeHost(),
    neural: Specialist? = null, knowledge: Specialist? = null, speech: SpeechOutput? = null, config: InstantConfig = InstantConfig(),
    packs: List<CommandPack> = emptyList(), aliases: Map<String, String> = emptyMap(),
) {
    val clock = FakeClock()
    val engine = InstantEngine(
        InstantPlatform(host, apps, executor, 36, neural, knowledge, speech), config, packs, aliases, clock,
        java.time.Clock.fixed(java.time.Instant.parse("2026-12-23T17:05:00Z"), java.time.ZoneId.of("America/Sao_Paulo")),
    )

    suspend fun say(text: String, id: String? = null) = engine.handle(InstantRequest(text, id))
    suspend fun hear(text: String, id: String? = null, vararg alternatives: String) =
        engine.handle(InstantRequest(text, id, InputSource.SPEECH, alternatives.toList(), 0.95f))
}
