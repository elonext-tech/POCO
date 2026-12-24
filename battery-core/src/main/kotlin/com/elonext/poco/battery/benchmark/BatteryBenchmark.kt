package com.elonext.poco.battery.benchmark

import com.elonext.poco.battery.BatteryController
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import kotlinx.serialization.Serializable

@Serializable
public data class BatteryPercentiles(val samples: Int, val medianNs: Long, val p95Ns: Long)

/** Custo do próprio pilar em tempo. Sempre rotulado: computador e emulador não são desempenho de POCO. */
@Serializable
public data class BatteryCostReport(
    val environment: MeasurementEnvironment,
    val sdk: Int,
    val limits: BatteryPercentiles,
    /** Leitura do Android e reavaliação completa. */
    val refresh: BatteryPercentiles,
    /** Admitir e devolver direto no hospedeiro anterior, para comparar. */
    val baseAdmission: BatteryPercentiles,
    val admission: BatteryPercentiles,
    val quickCommand: BatteryPercentiles,
)

public class BatteryBenchmark(private val controller: BatteryController, private val clock: EngineClock, private val environment: MeasurementEnvironment) {
    /** [host] é o hospedeiro anterior, já com política que aceite trabalho leve. */
    public fun run(host: NeuralEngineHost, samples: Int): BatteryCostReport {
        require(samples in 1..100_000) { "samples=$samples" }
        check(controller.state.value.running) { "Inicie o controlador: parado, reler não custa nada" }
        val guarded = controller.guard(host)
        val work = WorkRequest("benchmark", WorkPriority.USER_VISIBLE, 1)
        val quick = WorkRequest("benchmark", WorkPriority.CRITICAL, 0)
        return BatteryCostReport(
            environment, controller.state.value.capabilities.sdk,
            measure(samples) { controller.limits() }, measure(minOf(samples, REFRESHES)) { controller.refresh() },
            measure(samples) { cycle(host, work) }, measure(samples) { cycle(guarded, work) }, measure(samples) { cycle(guarded, quick) },
        )
    }

    private fun cycle(host: NeuralEngineHost, request: WorkRequest) { (host.admit(request) as? Admission.Granted ?: error("O hospedeiro recusou o trabalho de medição")).close() }

    private inline fun measure(samples: Int, block: () -> Unit): BatteryPercentiles {
        val sorted = LongArray(samples) { val start = clock.monotonicNs(); block(); clock.monotonicNs() - start }
        sorted.sort()
        return BatteryPercentiles(samples, sorted[(samples - 1) / 2], sorted[((samples * 95 + 99) / 100 - 1).coerceAtLeast(0)])
    }

    private companion object { const val REFRESHES = 200 }
}
