package tech.elonext.ai.memory;

/** MASTER §15 memory layers. L0/L1 live in RAM (context engine); L2–L6 are persisted; L7 is the metadata of every row. */
public enum Layer {
    INSTANT, WORKING, EPISODIC, SEMANTIC, PROCEDURAL, PREFERENCE, PROSPECTIVE, META;
    public static Layer of(int i) { return values()[i]; }
}
