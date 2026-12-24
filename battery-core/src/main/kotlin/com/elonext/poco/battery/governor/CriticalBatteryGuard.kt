package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.EnergyLevel

/**
 * Pede o cancelamento das tarefas pesadas da IA quando a bateria fica crítica. Só alcança tarefas registradas neste processo.
 * A tarefa sai da conta quando fecha o registro, não quando recebe o pedido.
 */
public class CriticalBatteryGuard internal constructor(private val level: () -> EnergyLevel) {
    private class Task(val id: String, val cancel: () -> Unit) { var cancelled = false }

    private val lock = Any()
    private val tasks = mutableListOf<Task>()

    /** Fechar o retorno avisa que a tarefa parou de fato. null = tarefa pesada recusada agora. */
    public fun register(id: String, cancel: () -> Unit): AutoCloseable? {
        val task = Task(id, cancel)
        // O nível é lido sob a trava: se ele cair logo depois, a varredura já encontra a tarefa na lista.
        synchronized(lock) {
            if (level() == EnergyLevel.CRITICAL) return null
            tasks += task
        }
        return AutoCloseable { synchronized(lock) { tasks -= task } }
    }

    internal fun changed() {
        val targets = synchronized(lock) {
            if (level() != EnergyLevel.CRITICAL) return
            tasks.filter { !it.cancelled }.onEach { it.cancelled = true }
        }
        for (task in targets) {
            // Uma tarefa que falha ao cancelar aparece em stuck() e não impede as demais.
            try { task.cancel() } catch (_: Throwable) { }
        }
    }

    public fun running(): List<String> = synchronized(lock) { tasks.map { it.id } }

    /** Receberam o pedido e ainda não pararam. */
    public fun stuck(): List<String> = synchronized(lock) { tasks.filter { it.cancelled }.map { it.id } }
}
