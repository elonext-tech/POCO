package tech.elonext.ai.knowledge.packs;

/** One line of the knowledge screen: what the pack is, how it is, how big it is and the one thing to do next. */
public final class PackView {
    public enum State {
        BUILT_IN("Já vem com o aplicativo"), AVAILABLE("Disponível"), PARTIAL("Incompleto"), INSTALLED("Pronto"), DISABLED("Desativado"), BROKEN("Precisa de reparo");
        public final String label;
        State(String l) { label = l; }
    }

    public final String id, name;
    public final State state;
    /** Bytes on the device when there is something installed; otherwise the bytes to download. */
    public final long bytes;
    /** What the owner can do now ("Instalar", "Continuar", "Ativar", "Reparar"), or "" when nothing is needed. */
    public final String action;
    /** The owner brought this pack in a file; and an earlier version is kept, so it can be brought back. */
    public final boolean imported, canRollBack;

    PackView(String id, String name, State state, long bytes, String action, boolean imported, boolean canRollBack) {
        this.id = id; this.name = name; this.state = state; this.bytes = bytes; this.action = action; this.imported = imported; this.canRollBack = canRollBack;
    }

    @Override public String toString() { return name + ": " + state.label + ", " + PackManifest.size(bytes) + (action.isEmpty() ? "" : " [" + action + "]"); }
}
