package com.elonext.poco.thermal.governor

import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalRisk

/**
 * Pede o cancelamento das tarefas pesadas da IA em CRITICAL ou EMERGENCY. Só alcança tarefas registradas neste processo e não
 * toca nas proteções do fabricante. A tarefa sai da conta quando fecha o registro, não quando recebe o pedido.
 */
public class EmergencyGuard(private val limits: () -> ThermalLimits) {
    private class Task(val id: String, val cancel: () -> Unit) { var cancelled = false }

    private val lock = Any()
    private val tasks = mutableListOf<Task>()
    private var emergency = false

    /** Fechar o retorno avisa que a tarefa parou de fato. null = tarefa pesada recusada agora. */
    public fun register(id: String, cancel: () -> Unit): AutoCloseable? {
        if (limits().maxHeavy == 0) return null
        val task = Task(id, cancel)
        synchronized(lock) {
            // O nível pode ter subido depois da leitura dos limites.
            if (emergency) return null
            tasks += task
        }
        return AutoCloseable { synchronized(lock) { tasks -= task } }
    }

    public fun onLevel(level: ThermalRisk) { onLevel { level } }

    /** O nível é lido sob a trava: um aviso atrasado encontra o nível atual, não o de quando foi disparado. */
    internal fun onLevel(level: () -> ThermalRisk) {
        val targets = synchronized(lock) {
            emergency = level().severity >= ThermalRisk.CRITICAL.severity
            if (!emergency) return
            tasks.filter { !it.cancelled }.onEach { it.cancelled = true }
        }
        for (task in targets) {
            // Uma tarefa que falha ao cancelar aparece em stuck() e não impede as demais.
            try { task.cancel() } catch (_: Throwable) { }
        }
    }

    /** Tudo que ainda não parou, inclusive o que já recebeu cancelamento. */
    public fun running(): List<String> = synchronized(lock) { tasks.map { it.id } }

    public fun stuck(): List<String> = synchronized(lock) { tasks.filter { it.cancelled }.map { it.id } }
}
