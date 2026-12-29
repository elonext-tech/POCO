package tech.elonext.ai.app;

/**
 * The one place that decides what belongs only to the test edition: development tools, technical measures and voice trials.
 * The official edition shows what the person uses. Everything else asks here instead of looking at the build.
 */
final class AppEdition {
    private AppEdition() {}

    static final String OFFICIAL = "tech.elonext.ai", TEST_SUFFIX = ".homologacao";

    /** The running edition. Only the unit tests change it, to draw the screens of the other one. */
    static volatile String id = BuildConfig.APPLICATION_ID;

    static boolean isTest(String applicationId) { return applicationId != null && applicationId.endsWith(TEST_SUFFIX); }

    static boolean isOfficial(String applicationId) { return OFFICIAL.equals(applicationId); }

    static boolean test() { return isTest(id); }

    /** Screens that only explain how the app works inside, and commands made for who writes code. */
    static boolean shows(String screen) { return test() || !"Agentes".equals(screen); }

    static boolean lists(String command) { return test() || !command.startsWith("dev."); }
}
