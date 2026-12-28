package com.elonext.poco.voice

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.ResourceGovernor
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.instant.InstantConfig
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.InstalledApp
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.atomic.AtomicLong

internal class FakeClock : EngineClock {
    private val now = AtomicLong(1)
    override fun monotonicNs(): Long = now.addAndGet(1_000)
    override fun wallMs(): Long = 0
    fun advance(ms: Long) { now.addAndGet(ms * 1_000_000) }
}

/** Admissão de verdade do pilar 01. */
internal class FakeHost(policy: ResourcePolicy = ResourcePolicy.CONSERVATIVE) : AgentOrchestratorHost {
    val governor = ResourceGovernor(policy)
    override val policy = MutableStateFlow(policy)
    override fun admit(request: WorkRequest): Admission = governor.admit(request)
}

internal class FakeApps(vararg apps: InstalledApp) : AppCatalog {
    val list = apps.toList()
    override suspend fun installed(): List<InstalledApp> = list
    override fun observe(onChange: () -> Unit): AutoCloseable = AutoCloseable {}
}

/** Só o efeito no aparelho é simulado; linguagem, autorização e risco são do Instant Response real. */
internal class FakeExecutor(var answer: (Action) -> ActionResult = { ActionResult(ActionState.CONFIRMED) }) : ActionExecutor {
    val done: MutableList<Action> = java.util.Collections.synchronizedList(ArrayList())
    override fun unavailable(action: Action): ActionResult? = null
    override suspend fun execute(action: Action): ActionResult { done += action; return answer(action) }
}

internal val WHATSAPP = InstalledApp("com.whatsapp", "WhatsApp")
internal val FREE_FIRE = InstalledApp("com.dts.freefireth", "Free Fire")
internal val FREE_FIRE_MAX = InstalledApp("com.dts.freefiremax", "Free Fire MAX")
internal val INSTAGRAM = InstalledApp("com.instagram.android", "Instagram")
internal val TIKTOK = InstalledApp("com.zhiliaoapp.musically", "TikTok")

internal class Phone(vararg apps: InstalledApp = arrayOf(WHATSAPP, FREE_FIRE, INSTAGRAM, TIKTOK)) {
    val clock = FakeClock()
    val executor = FakeExecutor()
    val instant = InstantEngine(InstantPlatform(FakeHost(), FakeApps(*apps), executor, 36), InstantConfig(), clock = clock)
}
