package com.elonext.poco.memory.android

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.ExitCause
import com.elonext.poco.memory.contracts.MemoryCapabilities
import com.elonext.poco.memory.contracts.MemoryPlatform
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.ProcessExit
import com.elonext.poco.memory.contracts.SampleDepth
import com.elonext.poco.memory.contracts.Support
import com.elonext.poco.memory.contracts.TrimKind
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Leituras de memória do Android. Suporte só é dado como comprovado depois de resposta válida, e falha do serviço vira limitação e
 * campo ausente, nunca exceção. Nome e marca do aparelho não entram.
 */
public class AndroidMemoryPlatform internal constructor(
    context: Context,
    private val clock: EngineClock,
    private val calls: MemoryCalls,
) : MemoryPlatform {
    /** O relógio precisa ser o mesmo do controlador: a idade da leitura sai da diferença entre os dois. */
    public constructor(context: Context, clock: EngineClock = MemoryClock) : this(context, clock, MemoryCalls.System)

    private enum class Mechanism(val label: String, val since: Int) {
        SYSTEM("Memória do aparelho", 1),
        PROCESS("PSS e RSS do processo", 1),
        SWAP("Swap", 1),
        SIGNALS("Avisos de memória", 1),
        EXITS("Motivo do encerramento anterior", 30),
    }

    private val app = context.applicationContext ?: context
    private val manager: ActivityManager? = app.getSystemService(ActivityManager::class.java)
    private val lock = Any()
    private val open = mutableSetOf<Registration>()
    private var closed = false
    private var killsUnreported = false
    private val support: MutableMap<Mechanism, Support> = Mechanism.entries.associateWithTo(mutableMapOf()) {
        val missing = Build.VERSION.SDK_INT < it.since || (manager == null && (it == Mechanism.SYSTEM || it == Mechanism.EXITS))
        if (missing) Support.UNSUPPORTED else Support.UNPROVEN
    }

    /** Heap Java normal do aplicativo, em MB; null quando o Android não informa. */
    public val memoryClassMb: Int? get() = manager?.let { m -> attempt { calls.memoryClassMb(m) } }?.takeIf { it > 0 }

    override fun capabilities(): MemoryCapabilities = synchronized(lock) {
        MemoryCapabilities(
            sdk = Build.VERSION.SDK_INT,
            systemMemory = support.getValue(Mechanism.SYSTEM),
            processMemory = support.getValue(Mechanism.PROCESS),
            swap = support.getValue(Mechanism.SWAP),
            signals = support.getValue(Mechanism.SIGNALS),
            exitReasons = support.getValue(Mechanism.EXITS),
            limitations = Mechanism.entries.mapNotNull { m ->
                when (support.getValue(m)) {
                    Support.FAILED -> "${m.label}: o aparelho recusou ou não respondeu"
                    Support.UNSUPPORTED ->
                        if (Build.VERSION.SDK_INT < m.since) "${m.label}: não existe nesta versão do Android" else "${m.label}: serviço ausente"
                    else -> null
                }
            } + listOfNotNull(
                TRIM_REDUCED.takeIf { Build.VERSION.SDK_INT >= 34 },
                KILLS_UNREPORTED.takeIf { killsUnreported },
            ),
        )
    }

    override fun sample(depth: SampleDepth): MemorySample {
        // Marcado antes de ler: na dúvida a leitura parece mais velha, nunca mais nova.
        val atNs = clock.monotonicNs()
        val info = manager?.let { m -> ask(Mechanism.SYSTEM) { calls.memoryInfo(m).takeIf { it.totalMem > 0 } } }
        val swap = ask(Mechanism.SWAP) { kilobytes(calls.proc("meminfo")).takeIf { "SwapTotal" in it } }
        val runtime = Runtime.getRuntime()
        val process = if (depth == SampleDepth.PROCESS) process() else null
        return MemorySample(
            atNs = atNs,
            physicalBytes = info?.totalMem,
            availableBytes = info?.availMem,
            thresholdBytes = info?.threshold?.takeIf { it > 0 },
            lowMemory = info?.lowMemory,
            lowRamDevice = manager?.let { m -> attempt { calls.lowRamDevice(m) } },
            swapTotalBytes = swap?.get("SwapTotal"),
            swapFreeBytes = swap?.get("SwapFree"),
            javaUsedBytes = runtime.totalMemory() - runtime.freeMemory(),
            // Long.MAX_VALUE é como a máquina virtual diz que não há teto.
            javaMaxBytes = runtime.maxMemory().takeIf { it != Long.MAX_VALUE },
            nativeAllocatedBytes = attempt(calls::nativeAllocated)?.takeIf { it > 0 },
            pssBytes = process?.pss,
            rssBytes = process?.rss,
            sharedBytes = process?.shared,
        )
    }

    private class ProcessMemory(val pss: Long?, val rss: Long?, val shared: Long?)

    /** smaps_rollup só existe em kernel 4.14 ou mais novo; sem ele, cada valor vem da sua alternativa. */
    private fun process(): ProcessMemory? = ask(Mechanism.PROCESS) {
        val rollup = attempt { kilobytes(calls.proc("self/smaps_rollup")) }.orEmpty()
        val clean = rollup["Shared_Clean"]
        val dirty = rollup["Shared_Dirty"]
        var pss = rollup["Pss"].positive()
        var shared = if (clean == null || dirty == null) null else clean + dirty
        if (pss == null || shared == null) {
            attempt(calls::debugMemory)?.takeIf { it.totalPss > 0 }?.let {
                pss = pss ?: (it.totalPss * KB)
                shared = shared ?: ((it.totalSharedClean.toLong() + it.totalSharedDirty) * KB)
            }
        }
        val rss = rollup["Rss"].positive() ?: attempt { kilobytes(calls.proc("self/status")) }?.get("VmRSS").positive()
        ProcessMemory(pss, rss, shared).takeIf { pss != null || rss != null }
    }

    override fun listen(listener: (MemorySignal) -> Unit): AutoCloseable? {
        val registration = Registration(listener)
        // Entra na lista antes de registrar: um close() simultâneo não pode deixar ouvinte para trás.
        synchronized(lock) { if (closed) return null else open += registration }
        val registered = ask(Mechanism.SIGNALS) { registration.takeIf(Registration::register) }
        if (registered == null) registration.close()
        return registered
    }

    override fun exits(): List<ProcessExit> {
        val m = manager
        if (Build.VERSION.SDK_INT < 30 || m == null) return emptyList()
        if (attempt(calls::reportsLowMemoryKill) == false) synchronized(lock) { killsUnreported = true }
        return ask(Mechanism.EXITS) {
            calls.exits(m).map { ProcessExit(cause(it.reason), it.timestamp, it.pss.positive()?.times(KB)) }.sortedByDescending { it.wallMs }
        }.orEmpty()
    }

    override fun close() {
        val pending = synchronized(lock) { closed = true; open.toList() }
        pending.forEach(Registration::close)
    }

    /** Os avisos chegam na thread principal; o estado das telas só é tocado nela. */
    private inner class Registration(private val listener: (MemorySignal) -> Unit) :
        ComponentCallbacks2, Application.ActivityLifecycleCallbacks, AutoCloseable {
        private val done = AtomicBoolean()
        private val started = mutableSetOf<Activity>()
        private var visible: Boolean? = null

        fun register(): Boolean {
            visible = attempt(calls::visible)
            calls.register(app, this)
            (app as? Application)?.let { calls.watchScreens(it, this) }
            // Fechada durante o registro: a remoção pode ter vindo antes dele.
            if (done.get()) remove()
            return !done.get()
        }

        override fun close() {
            if (done.compareAndSet(false, true)) remove()
        }

        private fun remove() {
            synchronized(lock) { open -= this }
            // Separadas: falhar em uma não pode impedir a outra. Remover o que não foi registrado é inofensivo.
            attempt { calls.unregister(app, this) }
            (app as? Application)?.let { attempt { calls.unwatchScreens(it, this) } }
        }

        private fun emit(signal: MemorySignal) { if (!done.get()) listener(signal) }

        private fun show(now: Boolean) {
            if (visible == now) return
            visible = now
            emit(MemorySignal.Foreground(now))
        }

        override fun onTrimMemory(level: Int) { trimKind(level)?.let { emit(MemorySignal.Trim(it)) } }
        @Deprecated("Ainda entregue em versões antigas")
        override fun onLowMemory() = emit(MemorySignal.Trim(TrimKind.BACKGROUND_PRESSURE))
        override fun onConfigurationChanged(newConfig: Configuration) = Unit

        override fun onActivityStarted(activity: Activity) { started += activity; show(true) }
        override fun onActivityStopped(activity: Activity) {
            started -= activity
            // Ao girar, a tela é recriada em seguida: não saiu da frente.
            if (started.isEmpty() && !activity.isChangingConfigurations) show(false)
        }
        override fun onActivityDestroyed(activity: Activity) { started -= activity }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }

    /** null também conta como falha: o aparelho respondeu sem o dado. */
    private fun <T : Any> ask(mechanism: Mechanism, block: () -> T?): T? = attempt(block).also { answer ->
        synchronized(lock) {
            if (support[mechanism] != Support.UNSUPPORTED) support[mechanism] = if (answer == null) Support.FAILED else Support.SUPPORTED
        }
    }

    internal companion object {
        const val TRIM_REDUCED = "Avisos de memória: desde o Android 14 só chegam interface oculta e segundo plano; a pressão em uso vem da leitura"
        const val KILLS_UNREPORTED = "Motivo do encerramento anterior: o aparelho não distingue falta de memória de outros sinais"
        private const val KB = 1024L
        private val LINE = Regex("""^(\w+):\s+(\d+) kB$""", RegexOption.MULTILINE)

        private fun Long?.positive(): Long? = this?.takeIf { it > 0 }

        private inline fun <T> attempt(block: () -> T): T? = try {
            block()
        } catch (_: Exception) {
            null
        }

        /** Linhas "Nome:  123 kB" do /proc, em bytes. */
        fun kilobytes(text: String): Map<String, Long> =
            LINE.findAll(text).mapNotNull { m -> m.groupValues[2].toLongOrNull()?.takeIf { it <= Long.MAX_VALUE / KB }?.let { m.groupValues[1] to it * KB } }.toMap()

        /**
         * A ordem numérica do Android não é a de gravidade: os níveis RUNNING_* (5, 10 e 15) são menores que UI_HIDDEN (20), que não
         * é falta de memória. Por isso cada faixa é traduzida por extenso. Desde a API 34 só chegam UI_HIDDEN e BACKGROUND.
         */
        @Suppress("DEPRECATION")
        fun trimKind(level: Int): TrimKind? = when {
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> TrimKind.BACKGROUND_PRESSURE
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> TrimKind.BACKGROUND
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> TrimKind.UI_HIDDEN
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> TrimKind.RUNNING_CRITICAL
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> TrimKind.RUNNING_LOW
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> TrimKind.RUNNING_MODERATE
            else -> null
        }

        fun cause(reason: Int): ExitCause = when (reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> ExitCause.LOW_MEMORY
            ApplicationExitInfo.REASON_SIGNALED -> ExitCause.SIGNALED
            ApplicationExitInfo.REASON_CRASH -> ExitCause.CRASH
            ApplicationExitInfo.REASON_CRASH_NATIVE -> ExitCause.NATIVE_CRASH
            ApplicationExitInfo.REASON_ANR -> ExitCause.NOT_RESPONDING
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> ExitCause.USER
            else -> ExitCause.OTHER
        }
    }
}
