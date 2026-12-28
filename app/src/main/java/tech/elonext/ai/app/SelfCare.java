package tech.elonext.ai.app;

import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.memory.MemoryRestore;
import tech.elonext.ai.storage.DbRescue;
import java.io.File;

/** What the assistant repairs by the owner's word ("sai do modo seguro", "tenta de novo", "restaura minhas memórias"). Nothing is deleted here. */
final class SelfCare implements Intelligence.Recovery {
    private final Core core;
    private final MemoryRestore restore;

    SelfCare(Core core, File dbFile) { this.core = core; restore = new MemoryRestore(core.ai, core.db, core.snapshots, dbFile); }

    void afterRescue(DbRescue.Opened<AndroidDb> o) { restore.afterRescue(o); rearm(); }

    @Override public boolean safeMode() { return core.safeMode; }
    @Override public void leaveSafeMode() { core.leaveSafeMode(); }
    /** The breakers were already reset by the core; an engine that hangs is closed, so the next answer starts a new one. */
    @Override public void retry() { core.ioThread.execute(() -> { core.engines.unloadLlmIfIdle(); core.checkDatabase(); }); }
    @Override public String restoreMemories() { String r = restore.byRequest(); rearm(); return r; }

    /** Restored reminders and routines need their alarms again. */
    private void rearm() { core.ioThread.execute(() -> { Reminders.schedule(core.context); RoutineRunner.schedule(core.context, core); }); }
}
