package tech.elonext.ai.governor;

/** Measured device state, filled by the Android layer (ActivityManager.MemoryInfo, PowerManager, BatteryManager). */
public final class DeviceSnapshot {
    public final int totalRamMb, availRamMb, cores; public final boolean lowMemory;
    public final int thermal;          // PowerManager.THERMAL_STATUS_* 0..6
    public final int batteryPct; public final boolean charging, powerSave, game;
    /** ActivityManager.MemoryInfo.threshold: below this free RAM the system starts killing processes. 0 = unknown. */
    public final int lowThresholdMb;

    /**
     * The owner is talking to the assistant now (its screen is open or its voice is in use). The models are then what the
     * phone is being used for, and the reserve kept for other apps is smaller ({@link ResourceGovernor#reserveMb}).
     */
    public final boolean conversation;

    public DeviceSnapshot(int totalRamMb, int availRamMb, boolean lowMemory, int thermal, int batteryPct, boolean charging, boolean powerSave, boolean game, int cores) {
        this(totalRamMb, availRamMb, lowMemory, thermal, batteryPct, charging, powerSave, game, cores, 0);
    }

    public DeviceSnapshot(int totalRamMb, int availRamMb, boolean lowMemory, int thermal, int batteryPct, boolean charging, boolean powerSave, boolean game, int cores, int lowThresholdMb) {
        this(totalRamMb, availRamMb, lowMemory, thermal, batteryPct, charging, powerSave, game, cores, lowThresholdMb, false);
    }

    private DeviceSnapshot(int totalRamMb, int availRamMb, boolean lowMemory, int thermal, int batteryPct, boolean charging, boolean powerSave, boolean game, int cores, int lowThresholdMb, boolean conversation) {
        this.totalRamMb = totalRamMb; this.availRamMb = availRamMb; this.lowMemory = lowMemory; this.thermal = thermal;
        this.batteryPct = batteryPct; this.charging = charging; this.powerSave = powerSave; this.game = game; this.cores = cores;
        this.lowThresholdMb = Math.max(0, lowThresholdMb); this.conversation = conversation;
    }

    /** The same state with {@code mb} more memory to give: what can be released at once counts as free. */
    public DeviceSnapshot withExtraRam(int mb) {
        return mb <= 0 ? this : new DeviceSnapshot(totalRamMb, availRamMb + mb, lowMemory, thermal, batteryPct, charging, powerSave, game, cores, lowThresholdMb, conversation);
    }

    public DeviceSnapshot inConversation(boolean on) {
        return on == conversation ? this : new DeviceSnapshot(totalRamMb, availRamMb, lowMemory, thermal, batteryPct, charging, powerSave, game, cores, lowThresholdMb, on);
    }

    @Override public String toString() {
        return "RAM livre " + availRamMb + "/" + totalRamMb + " MB" + (lowMemory ? " (baixa)" : "") + ", térmico " + thermal + ", bateria " + batteryPct + "%" + (charging ? " carregando" : "") + (powerSave ? ", economia" : "") + (game ? ", jogo" : "");
    }
}
