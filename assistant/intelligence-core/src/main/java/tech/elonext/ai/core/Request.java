package tech.elonext.ai.core;

import java.util.*;

/**
 * One request. client is "app" (the owner, in ELONEXT's own interface) or a verified package from the
 * Neural Bridge; grants are the capabilities the owner approved for that client. The orchestrator checks
 * them before reading or writing personal data, so an external app never sees memories, documents or the
 * owner's conversation unless the owner granted it.
 */
public final class Request {
    public static final String CHAT = "chat", MEMORY_READ = "memory.read", MEMORY_WRITE = "memory.write",
        KNOWLEDGE_READ = "knowledge.read", REMINDERS = "reminders", LEARNING = "learning.write", DEVICE = "device.delegate",
        /** Neural Bridge revision 2: images sent by the client for description or questions; nothing is stored. */
        VISION = "vision",
        /**
         * Neural Bridge revision 3 (0.6.0): the owner's own imported documents (Biblioteca). "knowledge.read" alone now
         * covers only the encyclopedic packs; clients approved before 0.6.0 keep the library once (ClientRegistry).
         */
        DOCUMENTS_READ = "documents.read",
        /** 0.7.0: read the owner's active vocabulary (form, meaning, context) to share it with another app. */
        VOCABULARY_READ = "vocabulary.read",
        /**
         * Neural Bridge revision 5 (objetivo 73): receive the current subject the owner shared with ELONEXT from another
         * app (redacted, expires in minutes). Never implied by another capability; the owner grants it per client.
         */
        CONTEXT_READ = "context.read";
    public static final Set<String> ALL = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
        CHAT, MEMORY_READ, MEMORY_WRITE, KNOWLEDGE_READ, REMINDERS, LEARNING, DEVICE, VISION, DOCUMENTS_READ, VOCABULARY_READ, CONTEXT_READ)));

    public final String id, text, client, session;
    public final boolean allowGeneration;
    public final int maxTokens;
    public final Set<String> grants;
    /** Said by a voice that should have been compared with the owner's and was not: its yes does not act, erase or send. */
    public final boolean unchecked;

    public Request(String id, String text, String client, String session, boolean allowGeneration, int maxTokens) {
        this(id, text, client, session, allowGeneration, maxTokens, ALL);
    }

    public Request(String id, String text, String client, String session, boolean allowGeneration, int maxTokens, Set<String> grants) {
        this(id, text, client, session, allowGeneration, maxTokens, grants, false);
    }

    private Request(String id, String text, String client, String session, boolean allowGeneration, int maxTokens, Set<String> grants, boolean unchecked) {
        this.unchecked = unchecked;
        this.id = id; this.text = text == null ? "" : text; this.client = client == null ? "app" : client;
        this.session = session == null ? "default" : session; this.allowGeneration = allowGeneration;
        this.maxTokens = Math.max(16, Math.min(maxTokens, 2048));
        Set<String> g = new LinkedHashSet<>(grants == null ? Collections.<String>emptySet() : grants);
        g.retainAll(ALL);
        this.grants = Collections.unmodifiableSet(g);
    }

    public Request withVoiceUnchecked() { return new Request(id, text, client, session, allowGeneration, maxTokens, grants, true); }

    public boolean can(String capability) { return grants.contains(capability); }
    public boolean owner() { return "app".equals(client); }

    /** Heard by the microphone: the words may have been written wrong, so doubt is asked about. */
    public static Request spoken(String text) { return new Request("voz-" + java.util.UUID.randomUUID(), text, "app", "default", true, 512); }
    public boolean spoken() { return owner() && id != null && id.startsWith("voz-"); }

    public static Request text(String text) { return new Request(java.util.UUID.randomUUID().toString(), text, "app", "default", true, 512); }
}
