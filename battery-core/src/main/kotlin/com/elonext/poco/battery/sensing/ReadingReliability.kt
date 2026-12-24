package com.elonext.poco.battery.sensing

import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.PlugSource
import com.elonext.poco.battery.contracts.ReadingIssue

/** Última leitura aproveitável. [sample] null = nada confiável; nunca significa bateria cheia. */
public data class TrustedBattery(val sample: BatterySample? = null, val issues: Set<ReadingIssue> = setOf(ReadingIssue.NO_READING)) {
    val contradictory: Boolean get() = ReadingIssue.CONTRADICTION in issues
}

/** Confere cada leitura antes do uso. Campo impossível é apagado; leitura fora do tempo é descartada inteira. Não é seguro entre threads. */
internal class ReadingReliability(private val lifeNs: Long) {
    private var last: BatterySample? = null
    private var issues: Set<ReadingIssue> = setOf(ReadingIssue.NO_READING)

    /** true = a leitura passou a valer. [late] = outra, pedida depois, já foi aplicada. */
    fun accept(raw: BatterySample, nowNs: Long, late: Boolean = false): Boolean {
        val previous = last
        val refusals = buildSet {
            if (raw.atNs > nowNs) add(ReadingIssue.FUTURE_TIMESTAMP)
            if (late || previous != null && raw.atNs < previous.atNs) add(ReadingIssue.OUT_OF_ORDER)
            if (nowNs - raw.atNs > lifeNs) add(ReadingIssue.STALE)
        }
        if (refusals.isNotEmpty()) { issues = issues + refusals; return false }
        val clean = raw.copy(
            percent = raw.percent?.takeIf { it in 0..100 },
            millivolts = raw.millivolts?.takeIf { it in VOLTAGE },
            chargeUah = raw.chargeUah?.takeIf { it in CHARGE },
            energyNwh = raw.energyNwh?.takeIf { it in ENERGY },
            chargeRemainingMs = raw.chargeRemainingMs?.takeIf { it >= 0 },
            dischargeRemainingMs = raw.dischargeRemainingMs?.takeIf { it >= 0 },
        )
        issues = buildSet {
            if (clean != raw) add(ReadingIssue.INVALID_VALUE)
            if (clean.percent == null) add(ReadingIssue.NO_READING)
            if (contradicts(clean)) add(ReadingIssue.CONTRADICTION)
        }
        last = clean
        return clean.percent != null
    }

    fun current(nowNs: Long): TrustedBattery {
        val sample = last ?: return TrustedBattery(null, issues)
        if (nowNs - sample.atNs > lifeNs) return TrustedBattery(null, issues + ReadingIssue.STALE)
        return TrustedBattery(sample.takeIf { it.percent != null }, issues)
    }

    fun reset() { last = null; issues = setOf(ReadingIssue.NO_READING) }

    private fun contradicts(s: BatterySample): Boolean {
        val percent = s.percent ?: return false
        return s.plug == PlugSource.NONE && s.status == ChargeStatus.CHARGING || s.status == ChargeStatus.FULL && percent < FULL_FLOOR
    }

    private companion object {
        /** Uma célula ou duas em série. */
        val VOLTAGE = 2_500..10_000
        /** Abaixo disto o contador está em outra unidade ou vazio; acima, é maior que qualquer celular. */
        val CHARGE = 10_000L..30_000_000L
        val ENERGY = 40_000_000L..150_000_000_000L
        const val FULL_FLOOR = 90
    }
}
