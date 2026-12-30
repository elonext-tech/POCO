package tech.elonext.ai.core;

import tech.elonext.ai.vision.VisualMemory;
import tech.elonext.ai.memory.TimeWindow;

import tech.elonext.ai.agent.*;
import tech.elonext.ai.context.*;
import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.engine.SpeculationPolicy;
import tech.elonext.ai.governor.*;
import tech.elonext.ai.knowledge.FactTables;
import tech.elonext.ai.knowledge.packs.KnowledgePacks;
import tech.elonext.ai.knowledge.packs.KnowledgeStatus;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.language.*;
import tech.elonext.ai.learning.IntentLearner;
import tech.elonext.ai.learning.LearningEngine;
import tech.elonext.ai.learning.HabitDetector;
import tech.elonext.ai.memory.*;
import tech.elonext.ai.reasoning.*;
import tech.elonext.ai.security.*;
import tech.elonext.ai.storage.*;
import tech.elonext.ai.util.*;
import tech.elonext.neural.api.*;
import tech.elonext.neural.core.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import java.util.regex.*;

/**
 * Cognitive orchestrator (MASTER §7). Receives a request and walks the cheapest reliable path:
 * normalize → teach/memory commands → classify → deterministic reasoning and tools (level 0/1) →
 * plan for compound requests → delegate device actions → local LLM with selected memory and library
 * evidence (level 2). Every step is bounded (time, tokens, steps); the LLM never chooses tools or
 * claims actions by itself; memory, documents and tool output enter the prompt only as data.
 */
public final class Intelligence implements AutoCloseable {
    public interface Sink {
        default void stage(String stage) {}
        default void piece(String text) {}
        /** The central's answer while it is written: the whole provisional text each time, "" when it was taken back. Never spoken nor acted on; the answer is the {@link Response}. */
        default void draft(String whole) {}
        /** This screen shows drafts and can undo them. */
        default boolean drafts() { return false; }
        /** Real fraction 0..1 of the finished steps of a running plan; never sent for a one-step request. */
        default void progress(float done) {}
        /** The one who asked gave up on it, or asked something else: nothing more is carried out for this request. */
        default boolean cancelled() { return false; }
    }

    public final Db db;
    public final Normalizer normalizer = new Normalizer();
    public final LanguageDetector languages = new LanguageDetector();
    /** Intent classifier: Passive-Aggressive selected by cross-validation (§10, LEARNING_BENCHMARK.md). */
    public final IntentModel classifier = IntentLearner.standard();
    public final MemoryStore memory;
    public final KnowledgeGraph graph;
    public final tech.elonext.ai.memory.Relations relations;
    public final KnowledgeBase knowledge;
    /** Installed offline knowledge packs (§09), searched after the own library. */
    public final KnowledgePacks packs = new KnowledgePacks();
    /** General knowledge acquired from cited sources (etapa 52), separate from the owner's memories and documents. */
    public final tech.elonext.ai.knowledge.AcquiredKnowledge acquired;
    private volatile tech.elonext.ai.knowledge.OnlineSource online;
    private volatile boolean onlineAllowed;
    /** T29: the question waiting for the owner's yes to one online lookup (text, expiry), and that one yes. */
    private volatile Object[] pendingOnline;
    private volatile boolean onlineGrantOnce;
    /** A text with a personal item, waiting for the owner's yes before the rest of it goes to the central: {text, norm, until}. */
    private volatile Object[] pendingSend;
    /** What the central was asked and answered in this conversation, {question, answer, when}: the only history it ever gets. */
    private final Deque<Object[]> talked = new ArrayDeque<>();
    private static final Pattern ONLINE_YES = Pattern.compile("^(?:pode pesquisar|pode procurar|pode buscar|pesquisa|pesquise|pesquisar|procura|procure|busca|busque|pode|sim(?: pode)?(?: pesquisar| procurar)?|confirmo|autorizo)(?: na internet| online)?$");

    /** The owner's central on their own computer (docs/CENTRAL.md), asked when nothing on the phone answers. */
    private volatile tech.elonext.ai.knowledge.CentralSource central;
    private volatile java.util.function.BooleanSupplier noticesShown = () -> true;
    /** Whether the phone will show a reminder when its time comes; asked when one is created, so the answer does not promise in vain. */
    public void setNoticesShown(java.util.function.BooleanSupplier s) { noticesShown = s; }
    private String silent(boolean timed) { return !timed || noticesShown.getAsBoolean() ? "" : " Mas o Android ainda não me deixa mostrar avisos. Libere em Ajustes › Privacidade e permissões, senão ele não aparece na hora."; }
    public void setCentral(tech.elonext.ai.knowledge.CentralSource c) { central = c; }

    /** The app's online source (etapa 53); null when the app has none. */
    public void setOnlineSource(tech.elonext.ai.knowledge.OnlineSource s) { online = s; }
    /** The owner's choice, off by default and stored: search online only when nothing offline answers. */
    public void setOnlineSearch(boolean on) {
        onlineAllowed = on;
        db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES ('online_search', ?, ?)", on ? "1" : "0", clock.getAsLong());
    }
    public boolean onlineSearch() { return onlineAllowed; }
    public final Reminders reminders;
    /** The owner's conversation list (0.6.0). */
    public final Conversations conversations;
    /** Plans run as tasks the owner can follow and cancel (0.6.0, etapa 44). */
    public final tech.elonext.ai.agent.AgentTasks tasks;
    public final LearningEngine learning;
    /** The owner's adaptive vocabulary (etapa 50). */
    public final tech.elonext.ai.learning.Lexicon lexicon;
    /** The owner's conversation in ELONEXT's own interface. */
    public final ContextEngine context = new ContextEngine(24);
    /** Bridge clients get their own conversations (per package and session), never the owner's. */
    private final Map<String, ContextEngine> clientContexts = new LinkedHashMap<String, ContextEngine>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;
        @Override protected boolean removeEldestEntry(Map.Entry<String, ContextEngine> e) { return size() > 16; }
    };
    public final ResourceGovernor governor = new ResourceGovernor();
    public final Guardian guardian;
    /** Stall detection for generation (§14); limits are wide because a phone's prompt processing is slow. */
    public final Watchdog watchdog;
    private volatile long watchFirstMs = 180_000, watchIdleMs = 30_000, watchGraceMs = 10_000;

    /** Watchdog limits: until the first token, between tokens, and after cancel before the engine is ended. */
    public void setWatchdogLimits(long firstMs, long idleMs, long graceMs) { watchFirstMs = firstMs; watchIdleMs = idleMs; watchGraceMs = graceMs; }
    public final AuditLog audit;
    /** Internal event bus (T24): system facts (memory, battery, heat, network, boot, voice, models); informs, never authorizes. */
    public final EventBus events = new EventBus(256, 64);
    /** Guardian extended (T47): overload from the bus, memory trend from the app's samples, interrupted tasks. */
    public final OverloadMonitor overload;
    public final MemoryTrend memoryTrend = new MemoryTrend();
    public final tech.elonext.ai.agent.TaskJournal taskJournal;
    /** Tasks a dead process left running, found at this start; shown to the owner, never re-run by themselves. */
    public final List<tech.elonext.ai.agent.TaskJournal.Entry> interruptedTasks;
    public final Executor executor;
    /** Declarative plugins (§16): phrases mapped to calls of the tools above; never code. */
    public final Plugins plugins;
    /** Procedural memory (T31): owner-taught step lists of exact device commands. */
    public final Procedures procedures;
    /** Routines (T26): exact device commands tied by the owner to a time, battery, charger, Wi-Fi, Bluetooth or game. */
    public final tech.elonext.ai.agent.Routines routines;
    /** Commands and routines as one list the owner manages (module 77). */
    public final Skills skills;
    /** Tasks with a row per step, picked up where they stopped (module 71). */
    public final OpenTasks openTasks;
    /** What the assistant may offer by itself, and how often (module 70). */
    public final Proactive proactive;
    private final OwnerRequests owner = new OwnerRequests(this);
    private tech.elonext.ai.agent.Notes notes;
    /** The lists and notes of the owner, for the screen that edits them. */
    public tech.elonext.ai.agent.Notes notes() { return notes; }
    private DailyRequests daily;
    /** "Bom dia", "boa noite", weather, news and followed subjects. */
    public final DayBriefing day;
    OwnerRequests owner() { return owner; }
    ZoneId zone() { return zone.get(); }
    /** Called with the new name when the owner renames the assistant, so the voice also answers to it. */
    public void setRenamed(java.util.function.Consumer<String> c) { daily.onRename(c); }
    private volatile java.util.function.Consumer<tech.elonext.ai.agent.Routines.Routine> routineSink;
    private volatile Runnable routinesChanged;
    /** The built-in tools the executor runs, for the Ferramentas screen (§17). */
    public final List<ToolSpec> toolSpecs;
    private final Router router;
    private final FactExtractor facts = new FactExtractor();
    private final LongSupplier clock;
    /** Generated answers reused for repeated or paraphrased general questions (capability 126). */
    private final SemanticCache answers;
    private final Supplier<ZoneId> zone;
    private volatile Personality personality = new Personality();
    private volatile LlmProvider llm;
    private volatile Supplier<DeviceSnapshot> device = () -> new DeviceSnapshot(8192, 4096, false, 0, 80, true, false, false, 8);
    private volatile ResourceGovernor.Profile profile = ResourceGovernor.Profile.AUTO;
    private volatile LlmEngine active;
    private volatile long lastExperience;
    /**
     * Owner answers that can still be rated from the chat (T49): response id → {experience row id, created}, the last 64.
     * The creation time is checked too, because row ids can be reused after the owner erases all data.
     */
    private final Map<String, long[]> rateable = Collections.synchronizedMap(new LinkedHashMap<String, long[]>(16, 0.75f, false) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, long[]> e) { return size() > 64; }
    });
    private final Object lock = new Object();

    /** What the request being handled was understood as and did (one request at a time: handle() holds the lock). */
    private static final class TurnState {
        Sink sink = new Sink() {};
        Dialogue.Understanding understanding;
        ContextEngine.Frame previous;
        Long reminderId, memoryId;
        boolean memoryCreated;
        /** The team's dispatch of this turn's plan, if the turn ran one (agent/Team.Dispatch). */
        tech.elonext.ai.agent.Team.Dispatch dispatch;
        String result;
        /** The sentence from the microphone as it was meant, when it was heard differently. */
        String heardAs;
        /** What this turn was about, when the words said only pointed to it ("me explica melhor"). */
        String about;
        /** The central was already asked in this turn: it is not asked the same twice. */
        boolean asked;
        /** Extra system instruction for this turn only (programming requests). */
        String instruction;
    }
    private TurnState turn = new TurnState();

    public Intelligence(Db db, LongSupplier clock, Supplier<ZoneId> zone) {
        this.db = db; this.clock = clock; this.zone = zone;
        notes = new tech.elonext.ai.agent.Notes(db, clock);
        daily = new DailyRequests(this, notes);
        day = new DayBriefing(this, db, daily);
        this.answers = new SemanticCache(256, 7L * 24 * 3600 * 1000, SemanticCache.EMBEDDING_THRESHOLD, clock);
        Schema.migrate(db);
        db.query("PRAGMA secure_delete = ON");   // deleted text is overwritten in the file, not just unlinked (§15)
        memory = new MemoryStore(db, clock);
        graph = new KnowledgeGraph(db, clock);
        relations = new tech.elonext.ai.memory.Relations(db, memory, clock);
        knowledge = new KnowledgeBase(db, clock);
        reminders = new Reminders(db, clock);
        conversations = new Conversations(db, clock, zone);
        tasks = new tech.elonext.ai.agent.AgentTasks(clock);
        learning = new LearningEngine(db, clock, normalizer, classifier);
        learning.load();
        lexicon = new tech.elonext.ai.learning.Lexicon(db, clock, normalizer);
        lexicon.load();
        acquired = new tech.elonext.ai.knowledge.AcquiredKnowledge(db, clock);
        Db.Row on = db.first("SELECT value FROM settings WHERE key = 'online_search'");
        onlineAllowed = on != null && "1".equals(on.str("value"));
        guardian = new Guardian(clock, new Random(), 5, 10 * 60_000L);
        overload = new OverloadMonitor(guardian, events, clock);
        taskJournal = new tech.elonext.ai.agent.TaskJournal(db, clock);
        interruptedTasks = Collections.unmodifiableList(taskJournal.recoverInterrupted());
        tasks.setJournal(taskJournal);
        tasks.setChanges((id, state) -> events.publish(EventBus.TASK_CHANGED, "tarefas", "id", id, "state", state.name().toLowerCase(Locale.ROOT)));
        // A model loaded or freed moves memory on purpose: the leak trend starts a new series.
        events.subscribe("model.*", "tendencia", e -> memoryTrend.reset());
        events.subscribe(EventBus.MEMORY_PRESSURE, "tendencia", e -> { String f = e.get("freed"); if (f != null && !f.isEmpty()) memoryTrend.reset(); });
        watchdog = new Watchdog(guardian, () -> System.nanoTime() / 1_000_000L);  // real elapsed time, whatever the clock
        audit = new AuditLog(db, clock);
        // The audit log is the bus's durable consumer for the facts the owner may need to explain later.
        events.subscribe(EventBus.MEMORY_PRESSURE, "auditoria", e -> {
            String freed = e.get("freed");
            if (freed != null && !freed.isEmpty())
                audit.record("governor", "sistema", "onTrimMemory " + e.get("level") + ": " + freedText(freed) + " descarregado");
        });
        for (tech.elonext.ai.agent.TaskJournal.Entry t : interruptedTasks)
            audit.record("guardian", "sistema", "tarefa interrompida pelo fim do processo (não refeita): " + t.goal);
        events.subscribe(EventBus.THERMAL_CHANGED, "auditoria", e -> {
            if (e.getLong("status", 0) >= 3) audit.record("governor", "sistema", "aparelho quente (estado térmico " + e.get("status") + ")");
        });
        executor = new Executor(clock, Thread::sleep, new Backoff(200, 2000, new Random()), 2, 3000);
        List<ToolSpec> specs = new ArrayList<>();
        for (Tool t : BuiltinTools.create(memory, knowledge, reminders)) { executor.register(t); specs.add(t.spec()); }
        plugins = new Plugins(db, executor, specs, clock, audit);
        procedures = new Procedures(db, clock);
        routines = new tech.elonext.ai.agent.Routines(db, clock, procedures);
        skills = new Skills(db, clock, procedures, routines);
        openTasks = new OpenTasks(db, clock);
        openTasks.recover();
        proactive = new Proactive(db, clock, zone);
        events.subscribe("*", "rotinas", e -> fireRoutines(routines.onEvent(e, zone.get()), e.topic));
        routines.setAppFinder(name -> {
            DeviceCommands.Executor ex = deviceExec;
            DeviceCommands.AppMatch m = ex == null ? null : DeviceCommands.matchApp(name, ex.launchableApps());
            return m == null || !m.found() ? null : new String[]{m.pkg, m.label};
        });
        toolSpecs = Collections.unmodifiableList(specs);
        // Thresholds: 0.55 acceptance / 0.25 floor / 0.15 margin, calibrated on test-fixtures/intents-dev.tsv (LEARNING_BENCHMARK.md).
        router = new Router(0.55, 0.25, 0.15, 0, Collections.<Router.Model>emptyList());
        Db.Row p = db.first("SELECT value FROM settings WHERE key = 'personality'");
        if (p != null) personality = Personality.fromMap(Json.object(p.str("value")));
    }

    public void setLlmProvider(LlmProvider p) { llm = p; }

    private volatile boolean programAided = true;
    private volatile int palSamples = ProgramAidedSolver.SAMPLES;
    /** Samples per word problem (1 = single proposal; 3 = selective self-consistency); for benchmarks. */
    public void setProgramAidedSamples(int n) { palSamples = n; }
    /** Last program-aided attempt (diagnostics and benchmarks). */
    public volatile ProgramAidedSolver.Outcome lastReasoning;
    /** Turns program-aided reasoning off; only to measure free generation against it (ReasoningIT). */
    public void setProgramAided(boolean on) { programAided = on; }
    public void setDevice(Supplier<DeviceSnapshot> d) { device = d; }
    public void setProfile(ResourceGovernor.Profile p) {
        if (p == null || p == profile) return;
        profile = p;
        events.publish("governor.profile", "governor", "profile", p.name());
        java.util.function.Consumer<ResourceGovernor.Profile> l = profileListener;
        if (l != null) l.accept(p);
    }

    private volatile java.util.function.Consumer<ResourceGovernor.Profile> profileListener;

    /** Told when the profile changes by the owner's words or a routine (T40), so the app keeps the choice. */
    public void setProfileListener(java.util.function.Consumer<ResourceGovernor.Profile> l) { profileListener = l; }
    public ResourceGovernor.Profile profile() { return profile; }
    public Personality personality() { return personality; }

    public void setPersonality(Personality p) {
        personality = p;
        db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES ('personality', ?, ?)", Json.write(p.toMap()), clock.getAsLong());
    }

    // ---- T33: adaptive personality from the owner's own words, one step at a time, reversible ----

    private static final String STYLE_LOG = "personality_adaptive";
    private static final int STYLE_KEEP = 20;

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> styleLog() {
        Db.Row r = db.first("SELECT value FROM settings WHERE key = ?", STYLE_LOG);
        List<Map<String, Object>> out = new ArrayList<>();
        if (r != null) for (Object o : Json.list(Json.object(r.str("value")), "steps")) if (o instanceof Map) out.add((Map<String, Object>) o);
        return out;
    }

    private void saveStyleLog(List<Map<String, Object>> steps) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("steps", steps.size() > STYLE_KEEP ? new ArrayList<>(steps.subList(steps.size() - STYLE_KEEP, steps.size())) : steps);
        db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES (?, ?, ?)", STYLE_LOG, Json.write(m), clock.getAsLong());
    }

    /** Style changes the owner asked for in conversation, oldest first: "2026-12-21 13:30 · respostas curtas e diretas". */
    public List<String> styleChanges() {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> s : styleLog())
            out.add(Instant.ofEpochMilli(Json.num(s, "at", 0)).atZone(zone.get()).toLocalDateTime().toString().replace('T', ' ').substring(0, 16) + " · " + Json.str(s, "what", ""));
        return out;
    }

    /** Puts back the style from before the last change asked in conversation; null when there is none. */
    public synchronized String undoStyle() {
        List<Map<String, Object>> steps = styleLog();
        if (steps.isEmpty()) return null;
        Map<String, Object> last = steps.remove(steps.size() - 1);
        setPersonality(Personality.fromMap(Json.map(last, "before")));
        saveStyleLog(steps);
        audit.record("personality", "app", "mudança de estilo desfeita: " + Json.str(last, "what", ""));
        return "Voltei ao estilo de antes de \"" + Json.str(last, "what", "") + "\".";
    }

    private Response adaptStyle(Request req, long t0, String norm) {
        if (StyleFeedback.isUndo(norm)) {
            String done = undoStyle();
            return reply(req, t0, Response.Route.RULE, done == null ? "Não há mudança de estilo pedida na conversa para desfazer." : done, "style", 1, null, null);
        }
        StyleFeedback.Change c = StyleFeedback.parse(norm);
        if (c == null) return null;
        Personality before = personality;
        Personality next = StyleFeedback.apply(before, c);
        if (next == null)
            return reply(req, t0, Response.Route.RULE, "Já estou usando " + StyleFeedback.describe(before, c.dimension) + ". Dá para ajustar também em Capacidades › Assistente › Personalidade.", "style", 1, null, null);
        String what = StyleFeedback.describe(next, c.dimension);
        synchronized (this) {
            List<Map<String, Object>> steps = styleLog();
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("at", clock.getAsLong()); s.put("what", what); s.put("before", before.toMap());
            steps.add(s);
            saveStyleLog(steps);
            setPersonality(next);
        }
        audit.record("personality", req.client, "estilo ajustado pela conversa: " + what);
        return reply(req, t0, Response.Route.RULE, "Combinado: daqui para frente, " + what + ". Para voltar, diga \"volte ao estilo anterior\" ou mude em Capacidades › Assistente › Personalidade.", "style", 1, null, null);
    }

    public void cancel() {
        tasks.cancelAll();
        java.util.concurrent.Future<?> f = asking;
        if (f != null) f.cancel(true);
        LlmEngine e = active;
        if (e != null) e.cancel();
    }

    public ResourceGovernor.Budget budget() { return governor.budget(device.get(), profile); }

    // ------------------------------------------------------------------------------------------

    /** Interactive turns take priority over background indexing (§12 resource arbitration). */
    public final tech.elonext.ai.governor.Arbiter arbiter = new tech.elonext.ai.governor.Arbiter(1500);

    public Response handle(Request req, Sink sink) {
        // Taken before the lock: a request waiting for the previous turn already holds background work back.
        tech.elonext.ai.governor.Arbiter.Ticket ticket = arbiter.interactive();
        try {
            return handleLocked(req, sink);
        } finally {
            ticket.close();
        }
    }

    /**
     * What the camera just described or read (VisionActivity), kept as the owner's last turn: "o que você sabe sobre
     * isso?" and "explica isso" then talk about it. Only the text the owner already saw on screen; no image is kept.
     */
    public void noteSeen(String asked, String seen) {
        if (seen == null || seen.trim().isEmpty()) return;
        synchronized (lock) {
            long at = clock.getAsLong();
            String q = asked == null || asked.trim().isEmpty() ? "o que a câmera está vendo" : asked.trim();
            context.add("user", q, at);
            context.add("assistant", seen.trim(), at);
            context.setFrame(new ContextEngine.Frame(Text.clip(seen.trim(), 200), Intents.KNOWLEDGE, "VISION", at, false, null, null, false, null));
            seenAsked = asked; seenText = seen.trim(); seenAt = at;
        }
    }

    /** Objetivo 18: what the owner shared from another app, while it is the subject (in memory only). */
    private volatile tech.elonext.ai.context.SharedSubject shared;

    /**
     * Objetivo 18 (continuidade entre aplicativos, só ELONEXT): text the owner sent from another app by "Compartilhar"
     * or "Perguntar ao ELONEXT" becomes the subject of the conversation, clipped and with secrets redacted. "o que você
     * sabe sobre isso", "resume isso", "traduz isso" and "me lembra disso amanhã" then use it. Nothing is written to the
     * permanent memory; the subject expires with the conversation's references or when the owner changes the subject.
     */
    public void noteShared(String fromApp, String text) {
        tech.elonext.ai.context.SharedSubject s = tech.elonext.ai.context.SharedSubject.of(fromApp, text, clock.getAsLong());
        if (s == null) return;
        synchronized (lock) {
            shared = s;
            context.resetTopic();
            context.add("user", "texto compartilhado de " + s.fromApp, s.at);
            context.add("assistant", s.text, s.at);
            context.setFrame(new ContextEngine.Frame(s.headline(), Intents.KNOWLEDGE, "SHARED", s.at, false, null, null, false, null));
            context.mention("thing", s.headline());
        }
        audit.record("shared", "app", "assunto recebido de " + s.fromApp + " (" + s.text.length() + " caracteres, só na conversa)");
    }

    /** The shared subject while it lasts (objetivo 73: given to an approved client only with "context.read"), or null. */
    public tech.elonext.ai.context.SharedSubject sharedSubject() {
        tech.elonext.ai.context.SharedSubject s = shared;
        return s != null && s.live(clock.getAsLong()) ? s : null;
    }

    // Module 62: the last thing the camera described, in memory only, until the owner says "guarda isso" or time passes.
    private String seenAsked, seenText;
    private long seenAt;
    private volatile VisualMemory.Pictures pictures;
    public void setPictures(VisualMemory.Pictures p) {
        pictures = p;
        memory.onForget(p == null ? null : p::drop);
    }

    /** A question about a video already read answers from its kept moments, with their times (module 64). */
    private Response videoQuestion(Request req, long t0, String norm) {
        if (!tech.elonext.ai.vision.VideoStory.asksAbout(norm) || !req.can(Request.KNOWLEDGE_READ) || !req.can(Request.DOCUMENTS_READ)) return null;
        long id = knowledge.latest(tech.elonext.ai.vision.VideoStory.TOPIC);
        if (id < 0) return null;
        tech.elonext.ai.knowledge.DocumentParser.Parsed p = knowledge.parsed(id);
        StringBuilder text = new StringBuilder();
        for (tech.elonext.ai.knowledge.DocumentParser.Section s : p.sections) text.append(s.text).append('\n');
        String said = tech.elonext.ai.vision.VideoStory.read(text.toString()).answer(norm);
        if (said == null) return null;
        return reply(req, t0, Response.Route.KNOWLEDGE, said, Intents.KNOWLEDGE, 1, Collections.singletonList(p.title), null);
    }

    private Response visualMemory(Request req, long t0, String norm, ZonedDateTime now) {
        if (!req.owner()) return null;
        boolean fresh = seenText != null && t0 - seenAt <= VisualMemory.FRESH_MS;
        VisualMemory.Ask a = VisualMemory.parse(norm, fresh);
        if (a == null) return null;
        turn.understanding = null;
        if (a.kind == VisualMemory.Kind.FORGET) return askForget(req, t0, memory.fromSource(VisualMemory.SOURCE, 0, Long.MAX_VALUE, 200), "do que eu vi pela câmera");
        if (a.kind == VisualMemory.Kind.RECALL) {
            TimeWindow w = TimeWindow.parse(norm, now);
            List<Memory> kept = memory.fromSource(VisualMemory.SOURCE, w == null ? 0 : w.from, w == null ? Long.MAX_VALUE : w.to, 5);
            if (kept.isEmpty()) return reply(req, t0, Response.Route.MEMORY, (fresh && w == null ? "Agora há pouco eu vi: " + seenText + " Isso ainda não está guardado. " : "Não tenho nada guardado do que vi" + (w == null ? "" : " " + w.label) + ". ")
                + "Se quiser que eu guarde, diga \"guarda isso\" logo depois de eu olhar.", Intents.RECALL, 1, null, null);
            StringBuilder b = new StringBuilder("Do que você me mostrou" + (w == null ? "" : " " + w.label) + ", guardei:");
            VisualMemory.Pictures p = pictures;
            for (Memory m : kept) b.append("\n• ").append(fmt(m.created)).append(": ").append(m.text).append(p != null && p.has(m.id) ? " (com foto)" : "");
            return reply(req, t0, Response.Route.MEMORY, b.toString(), Intents.RECALL, 1, null, null);
        }
        if (!req.can(Request.MEMORY_WRITE)) return denied(req, t0, "gravar memórias");
        String text = (a.label == null ? "" : Text.capitalize(a.label) + ": ") + Text.clip(seenText, 600) + (seenAsked == null || seenAsked.trim().isEmpty() ? "" : " (pergunta: " + Text.clip(seenAsked.trim(), 80) + ")");
        FactExtractor.Extraction x = facts.extract(text);   // only for the refusal of secrets and the sensitivity mark
        if (x.fact == null) return reply(req, t0, Response.Route.REFUSE, x.refusal, Intents.REMEMBER, 1, null, null);
        MemoryStore.Stored s = memory.remember(new Fact(tech.elonext.ai.memory.Layer.EPISODIC, a.label == null ? null : "visto", a.label, text, text, x.fact.sensitivity, 0.8), VisualMemory.SOURCE + "câmera", true);
        turn.memoryId = s.memory.id;
        turn.memoryCreated = s.created;
        audit.record("memory", req.client, "descrição do que a câmera viu guardada a pedido, memória #" + s.memory.id);
        String said = "Guardei" + (a.label == null ? "" : " como " + a.label) + ": " + Text.clip(seenText, 160);
        if (a.kind == VisualMemory.Kind.KEEP_PICTURE) {
            VisualMemory.Pictures p = pictures;
            boolean kept = p != null && p.keep(s.memory.id);
            if (kept) audit.record("vision", req.client, "uma foto guardada cifrada a pedido do dono, memória #" + s.memory.id);
            said += kept ? " A foto também fica guardada, cifrada, só neste celular." : " A foto em si já foi descartada; para guardar a foto, peça com a câmera aberta.";
        }
        return reply(req, t0, Response.Route.MEMORY, said, Intents.REMEMBER, 1, Collections.singletonList("memória #" + s.memory.id), null);
    }

    private Response handleLocked(Request req, Sink sink) {
        synchronized (lock) {
            long t0 = clock.getAsLong();
            turn = new TurnState();
            if (sink != null) turn.sink = sink;
            List<Asked> before = req.owner() ? questions(req.client, "") : Collections.<Asked>emptyList();
            Response r;
            boolean outer = unchecked;
            unchecked = outer || req.unchecked;
            Runnable asItWas = unchecked && !outer ? waiting() : null;
            try {
                r = afterDialogue(req, route(req, sink == null ? new Sink() {} : sink, t0));
            } catch (NeedsTouch e) {
                if (asItWas == null) throw e;     // the request that brought this one answers
                asItWas.run();
                asked = questions(req.client, "");
                audit.record("voice", req.client, "o sim de uma voz não conferida pede toque");
                return new Response(req.id, Response.Route.CLARIFY, "Para confirmar, toque em Confirmar na tela.", Response.TOUCH, 1, null, null, null, null, clock.getAsLong() - t0, null).withAsked(kept(asked, e.held));
            } catch (Exception e) {
                guardian.failure("orchestrator", e.toString());
                r = unable(req, t0, Answers.Unable.FAILED, "erro no processamento: " + e, normalizer.normalize(req.text), null, 0);
            } finally { unchecked = outer; }
            askedBack = req.owner() && r.route == Response.Route.CLARIFY && pendingHeard == null && r.text.contains("?") && !r.text.endsWith("O que você quer fazer?");
            record(req, r);
            team.record(clock.getAsLong(), r, turn.dispatch);
            if (!req.owner()) return r;
            List<Asked> open = questions(req.client, r.text);
            Asked mine = null;
            for (Asked q : open) if (kept(before, q.held) == null) mine = q;
            asked = open;
            return r.withAsked(mine);
        }
    }

    // ---- what waits for a yes or a no ----

    /** Every question of the owner still open, the newest last. Read without the lock: a voice is checked while something is being answered. */
    private volatile List<Asked> asked = Collections.emptyList();

    private static Asked kept(List<Asked> l, Object held) { for (Asked q : l) if (q.held == held) return q; return null; }

    /** The question that waits now, or null: nothing asked, already answered, or its time is over. */
    public Asked asked() { List<Asked> l = asked; for (int i = l.size() - 1; i >= 0; i--) if (left(l.get(i)) > 0) return l.get(i); return null; }

    /** How long, in milliseconds, the answer to this question still counts. */
    public long left(Asked q) { return q == null || kept(asked, q.held) == null ? 0 : Math.max(0, q.until - clock.getAsLong()); }

    /** The only list of what can wait for a yes: a new kind of question is added here, and every screen and the voice know it. */
    private List<Asked> questions(String client, String text) {
        List<Object[]> found = new ArrayList<>();   // {kind, held, until}
        Object[] p = pendingAsk.get(client);
        if (p != null && p[1] != null && ((Map<?, ?>) p[1]).size() == 1) found.add(new Object[] {Asked.Kind.APP, p, p[2]});
        if ((p = pendingForget.get(client)) != null) found.add(new Object[] {Asked.Kind.FORGET, p, p[1]});
        if ((p = pendingDevice.get(client)) != null) found.add(new Object[] {Asked.Kind.DEVICE, p, p[1]});
        synchronized (pendingPlan) { p = pendingPlan.get(client); }
        if (p != null) found.add(new Object[] {Asked.Kind.PLAN, p, p[1]});
        if ((p = pendingOnline) != null) found.add(new Object[] {Asked.Kind.ONLINE, p, p[1]});
        if ((p = pendingSend) != null) found.add(new Object[] {Asked.Kind.SEND, p, p[2]});
        if ((p = owner.waitsForYes()) != null) found.add(new Object[] {Asked.Kind.LESSON, p[0], p[1]});
        if ((p = owner.runner.waitsForYes(client)) != null) found.add(new Object[] {(Boolean) p[2] ? Asked.Kind.DOUBT : Asked.Kind.STEP, p[0], p[1]});
        if ((p = pendingHeard) != null) found.add(new Object[] {Asked.Kind.HEARD, p, p[2]});
        List<Asked> last = asked, old = new ArrayList<>(), fresh = new ArrayList<>();
        for (Object[] f : found) {
            Asked q = kept(last, f[1]);
            if (q != null) old.add(q); else fresh.add(new Asked((Asked.Kind) f[0], text, (Long) f[2], f[1]));
        }
        old.sort(Comparator.comparingInt(last::indexOf));
        old.addAll(fresh);
        return old;
    }

    /** The request being handled, or the one that led to it, came from a voice nobody checked. */
    private boolean unchecked;

    /** Ends the turn at once and leaves every question as it was. Not an Exception: nothing on the way may take it for a failure. */
    private static final class NeedsTouch extends Error {
        private static final long serialVersionUID = 1;
        final transient Object held;
        NeedsTouch(Object held) { super("toque", null, false, false); this.held = held; }
    }

    /** Every yes that acts, erases or sends passes here, after the words were understood and before anything is done. */
    void yesTo(Object held) { if (unchecked) throw new NeedsTouch(held); }

    /** All that waits for an answer, to put back as it was. */
    private Runnable waiting() {
        Map<String, Object[]> ask = new HashMap<>(pendingAsk), forget = new HashMap<>(pendingForget), device = new HashMap<>(pendingDevice), goal = new HashMap<>(pendingGoal), plan;
        synchronized (pendingPlan) { plan = new HashMap<>(pendingPlan); }
        Object[] online = pendingOnline, send = pendingSend, heard = pendingHeard;
        boolean back = askedBack;
        Runnable steps = owner.runner.waiting(), lesson = owner.waiting();
        return () -> {
            again(pendingAsk, ask); again(pendingForget, forget); again(pendingDevice, device); again(pendingGoal, goal);
            synchronized (pendingPlan) { again(pendingPlan, plan); }
            pendingOnline = online; pendingSend = send; pendingHeard = heard; askedBack = back;
            steps.run(); lesson.run();
        };
    }
    private static <T> void again(Map<String, T> now, Map<String, T> before) { now.clear(); now.putAll(before); }

    /** Names the owner calls the assistant by ({@link WakeWord#DEFAULT_NAMES} until the app sets the chosen ones). */
    private volatile tech.elonext.ai.voice.WakeWord names = tech.elonext.ai.voice.WakeWord.fromList(null);
    public void setWakeNames(String csv) { names = tech.elonext.ai.voice.WakeWord.fromList(csv); }
    private static final Pattern IMPERATIVE = Pattern.compile("^(?:abre|abra|fecha|feche|liga|ligue|desliga|desligue|toca|toque|para|pare|pausa|aumenta|aumente|diminui|diminua|abaixa|olha|olhe|mostra|mostre|"
        + "procura|procure|pesquisa|pesquise|busca|me|lembra|lembre|anota|anote|cria|crie|coloca|coloque|bota|manda|mande|envia|envie|le|lê|leia|fala|fale|diz|diga|conta|conte|explica|explique|"
        + "traduz|traduza|resume|resuma|calcula|calcule|que|qual|quais|quanto|quanta|quantos|quando|onde|quem|como|tá|ta|você|voce|vc)\\b.*", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Orders that end where they end: nothing said after them would change them. */
    private static final Set<DeviceCommands.Kind> COMPLETE = EnumSet.of(DeviceCommands.Kind.OPEN_APP, DeviceCommands.Kind.TORCH, DeviceCommands.Kind.VOLUME, DeviceCommands.Kind.MEDIA,
        DeviceCommands.Kind.SETTINGS, DeviceCommands.Kind.SCREEN, DeviceCommands.Kind.CAMERA, DeviceCommands.Kind.STATUS, DeviceCommands.Kind.PROFILE);
    private static final Pattern CLOCK = Pattern.compile("^(?:me (?:diz|fala) )?(?:que horas (?:sao|tem)|que hora e|que dia (?:da semana )?e hoje|que dia e)(?: agora)?[ ?.]*$");

    /**
     * True when what was heard so far is already a complete, reversible order or asks the time (T67): the listener then
     * waits less for the end of the speech. It only reads; a text, a time or a name that could still go on is never complete.
     */
    public boolean wholeOrder(String said) {
        DeviceCommands.Executor dx = deviceExec;
        if (said == null || said.trim().isEmpty() || said.length() > 60) return false;
        String named = withoutName(names, said), t = named == null ? said : named;
        t = tech.elonext.ai.language.SaidOrders.canonical(t);
        String norm = normalizer.normalize(normalizer.expandKeepingCase(t));
        if (CLOCK.matcher(Text.fold(norm).trim()).matches()) return true;
        if (dx == null) return false;
        DeviceCommands.Command c = DeviceCommands.parse(norm);
        if (c == null || c.kind == DeviceCommands.Kind.OPEN_APP) {
            Map<String, String> apps = dx.launchableApps();
            if (c == null || !DeviceCommands.matchApp(c.arg("app"), apps).found()) c = DeviceCommands.misheard(t, apps);
        }
        return c != null && !c.sensitive && COMPLETE.contains(c.kind);
    }

    private static final Pattern HEARD_YES = Pattern.compile("^(?:sim|e|isso|isso mesmo|isso ai|e isso|e isso mesmo|exato|certo|correto|foi isso|quis sim)$");
    private static final Pattern HEARD_NO = Pattern.compile("^(?:nao|nao foi isso|nao e isso|nada disso|errado|negativo)$");
    /** "Você quis dizer …?": {what was heard, the order, expiry}. */
    private Object[] pendingHeard;
    /** The last answer was a question back: whatever comes next may answer it, so it is not doubted. */
    private boolean askedBack;
    /** The last sentence not understood and when: said again right after in a way that is, it is how this voice sounds. */
    private String missed; private long missedAt;
    /** When a sentence in another language was doubted: insisting means it was really said in that language. */
    private long foreignAt = Long.MIN_VALUE / 2;

    /**
     * A sentence from the microphone that nothing here understands but sounds like an everyday order: the same sounds are
     * that order, similar ones are asked about once and the answer is learned. Null when there is nothing to ask.
     */
    private Response heardWrong(Request req, long t0, String original) {
        Object[] p = pendingHeard;
        pendingHeard = null;
        boolean answering = askedBack;
        askedBack = false;
        String t = tech.elonext.ai.language.SaidOrders.key(original);
        if (p != null && clock.getAsLong() <= (Long) p[2] && (HEARD_YES.matcher(t).matches() || HEARD_NO.matcher(t).matches())) {
            boolean yes = HEARD_YES.matcher(t).matches();
            if (!learning.paused()) lexicon.heardAs((String) p[0], (String) p[1], yes);
            if (!yes) return reply(req, t0, Response.Route.CLARIFY, "Tudo bem, não fiz nada. Pode repetir?", "dialogue", 1, null, null);
            turn.heardAs = (String) p[1];
            return null;
        }
        if (!req.spoken() || answering) return null;
        if (p != null) { missed = (String) p[0]; missedAt = clock.getAsLong(); }   // said again instead of answering
        String said = tech.elonext.ai.voice.HeardRepair.trimmed(original);
        if (!said.isEmpty() && !said.equals(original)) turn.heardAs = said;
        if (said.isEmpty()) return null;
        String whole = tech.elonext.ai.language.SaidOrders.heard(said);
        if (whole != null && (!tech.elonext.ai.language.SaidOrders.skips(said) || openTasks.unfinished().isEmpty())) turn.heardAs = whole;
        String before = clock.getAsLong() - missedAt <= 20_000L ? missed : null;
        missed = null;
        if (knownOrder(said)) {
            if (before != null && !learning.paused()) lexicon.heardThen(before, tech.elonext.ai.language.SaidOrders.canonical(said));
            return null;
        }
        String taught = lexicon.heard(said);
        if (taught != null) { turn.heardAs = taught; return null; }
        if (tech.elonext.ai.voice.HeardRepair.otherLanguage(said) && contextFor(req).language() == null) {
            boolean insisted = clock.getAsLong() - foreignAt <= 60_000L;
            foreignAt = clock.getAsLong();
            if (!insisted) return reply(req, t0, Response.Route.CLARIFY, "Não ouvi bem: chegou \"" + said + "\". Pode repetir?", "dialogue", 0.3, null, null);
        }
        tech.elonext.ai.voice.HeardRepair.Guess g = tech.elonext.ai.voice.HeardRepair.guess(said);
        if (g == null || lexicon.heardRefused(said, g.order)) { missed = said; missedAt = clock.getAsLong(); return null; }
        if (g.sure) { turn.heardAs = g.order; return null; }
        pendingHeard = new Object[] {said, g.order, clock.getAsLong() + 60_000L};
        return reply(req, t0, Response.Route.CLARIFY, "Não ouvi bem. Você quis dizer \"" + g.order + "\"?", "dialogue", 0.5, null, null);
    }

    /**
     * What a sentence heard by the microphone would do, without doing it (the owner's voice test): the command and its
     * values, or the quick question; "?" in front when it would be asked about first. Null when nothing is understood.
     */
    public String meaning(String heard) {
        String said = tech.elonext.ai.voice.HeardRepair.trimmed(heard);
        if (said.isEmpty()) return null;
        String doubt = "";
        if (!knownOrder(said)) {
            String taught = lexicon.heard(said);
            tech.elonext.ai.voice.HeardRepair.Guess g = taught != null ? null : tech.elonext.ai.voice.HeardRepair.guess(said);
            if (taught == null && (g == null || lexicon.heardRefused(said, g.order))) return null;
            said = taught != null ? taught : g.order;
            doubt = g != null && !g.sure ? "?" : "";
        }
        String named = withoutName(names, said), t = tech.elonext.ai.language.SaidOrders.canonical(tech.elonext.ai.language.Casual.core(named == null ? said : named));
        String norm = normalizer.normalize(normalizer.expandKeepingCase(t));
        DeviceCommands.Command c = DeviceCommands.parse(norm);
        if (c == null) return doubt + tech.elonext.ai.language.SaidOrders.key(t);
        String app = c.kind != DeviceCommands.Kind.OPEN_APP || deviceExec == null ? null : DeviceCommands.matchApp(c.arg("app"), deviceExec.launchableApps()).pkg;
        return doubt + c.kind + (app != null ? ":" + app : new TreeMap<>(c.args).toString());
    }

    /** Whether a text is, as it stands, an order or a quick question answered here without the model. Fast: also asked by the microphone. */
    public boolean knownOrder(String said) {
        if (said == null || said.trim().isEmpty() || said.length() > 120) return false;
        String named = withoutName(names, said), t = tech.elonext.ai.language.SaidOrders.canonical(tech.elonext.ai.language.Casual.core(named == null ? said : named));
        if (tech.elonext.ai.language.SaidOrders.forms().containsKey(tech.elonext.ai.language.SaidOrders.key(t))) return true;
        if (wholeOrder(t)) return true;
        String norm = normalizer.normalize(normalizer.expandKeepingCase(t));
        DeviceCommands.Command c = DeviceCommands.parse(norm);
        if (c != null) return c.kind != DeviceCommands.Kind.OPEN_APP || deviceExec == null || DeviceCommands.matchApp(c.arg("app"), deviceExec.launchableApps()).found();
        return CONFIRM.matcher(norm).matches() || SHORT_REPLY.matcher(tech.elonext.ai.language.SaidOrders.key(t)).matches();
    }
    /** People the owner told about ("minha irmã se chama Kauane"). They help hear a sentence and stay on the phone. */
    public List<String> taughtNames() {
        relations.sync();
        List<String> out = graph.names("person");
        out.remove(tech.elonext.ai.memory.Relations.OWNER);
        return out;
    }

    /** {@link #knownOrder}, and the person in it is not a taught name written almost right ("Cauani" for "Kauane"). */
    public boolean understood(String said) {
        if (!knownOrder(said)) return false;
        DeviceCommands.Command c = DeviceCommands.parse(normalizer.normalize(normalizer.expandKeepingCase(tech.elonext.ai.language.Casual.core(said))));
        String name = c == null ? null : c.arg("name");
        if (name == null || name.isEmpty()) return true;
        boolean almost = false;
        for (String t : taughtNames()) {
            if (Text.fold(t).trim().equals(Text.fold(name).trim())) return true;
            almost |= tech.elonext.ai.voice.HeardRepair.closeness(t, name) >= 0.7;
        }
        return !almost;
    }

    /** One-word answers that already mean something here: never doubted. */
    private static final Pattern SHORT_REPLY = Pattern.compile("^(?:sim|nao|para|pare|parar|chega|deixa|esquece|obrigad[oa]|valeu|oi|ola|bom dia|boa tarde|boa noite|ok|beleza|isso|certo|exato)$");

    /**
     * The request without the name it was called by ("IT, abre o zap" → "abre o zap"), or null when the text does not
     * start by calling the assistant. Typed text keeps a name used as a word ("Elonext é bom?", "IT da empresa"): the
     * name counts only written exactly, and followed by a pause or by a request.
     */
    public static String withoutName(tech.elonext.ai.voice.WakeWord names, String text) {
        tech.elonext.ai.voice.WakeWord.Match m = names.find(text);
        if (!m.found || m.score < 1.0 || m.command.isEmpty()) return null;
        String head = text.substring(0, Math.max(0, text.length() - m.command.length()));
        return head.matches("(?s).*[,:!]\\s*") || IMPERATIVE.matcher(m.command).matches() ? m.command : null;
    }

    /** Which logical agents took part in the last answers (agent/Team). */
    public final tech.elonext.ai.agent.Team team = new tech.elonext.ai.agent.Team();

    /** Marks corrections and reports how the request was completed by the conversation. */
    private Response afterDialogue(Request req, Response r) {
        Dialogue.Understanding u = turn.understanding;
        if (u == null) return r;
        boolean done = r.route != Response.Route.CLARIFY && r.route != Response.Route.REFUSE && r.route != Response.Route.ERROR;
        if (u.kind == Dialogue.Kind.CORRECTION && done) {
            replacedBy(req, turn.previous);
            if (!Intents.REMINDER.equals(r.intent) || turn.reminderId != null) r = r.withText("Corrigido. " + r.text);   // listing the reminders corrected nothing
        }
        return u.reply == null && !u.text.equals(req.text.trim()) ? r.withUnderstood(u.text) : r;
    }

    /** A correction replaces what the corrected request did: its reminder is cancelled, the note it created removed. */
    private void replacedBy(Request req, ContextEngine.Frame prev) {
        if (prev == null) return;
        if (prev.reminderId != null && turn.reminderId != null && !prev.reminderId.equals(turn.reminderId) && req.can(Request.REMINDERS)) {
            Map<String, String> args = Collections.singletonMap("id", Long.toString(prev.reminderId));
            Outcome o = executor.execute(new ToolCall("reminder.cancel", args, req.id + ":undo", ToolCall.Origin.USER_RULE), (s, a) -> false);
            audit.record("reminder", req.client, "lembrete #" + prev.reminderId + " substituído por correção: " + o);
        }
        if (prev.memoryId != null && prev.memoryCreated && turn.memoryId != null && !prev.memoryId.equals(turn.memoryId) && req.can(Request.MEMORY_WRITE)
                && memory.forget(prev.memoryId))
            audit.record("memory", req.client, "memória #" + prev.memoryId + " substituída por correção");
    }

    private ContextEngine contextFor(Request req) {
        if (req.owner() && "default".equals(req.session)) return context;
        String key = req.client + "\u0000" + req.session;
        ContextEngine c = clientContexts.get(key);
        if (c == null) { c = new ContextEngine(24); clientContexts.put(key, c); }
        return c;
    }

    private Response denied(Request req, long t0, String what) {
        audit.record("bridge.denied", req.client, what);
        return reply(req, t0, Response.Route.REFUSE, "O aplicativo " + req.client + " não tem permissão para " + what + ". Quem usa este celular pode liberar em Ajustes › Privacidade e permissões › Aplicativos conectados.", null, 1, null, null);
    }

    Response reply(Request req, long t0, Response.Route route, String text, String intent, double conf, List<String> sources, List<String> tools) {
        return new Response(req.id, route, text, intent, conf, sources, tools, null, null, clock.getAsLong() - t0, null);
    }

    private static final Pattern RECALL_FACT = Pattern.compile("^(?:me )?(?:relembra|relembre|lembra|lembre|recorda|recorde)(?: (?:me|a gente|ai|uma coisa))*,? ((?:o que (?:e|era|significa|quer dizer|foi)|quem (?:e|era|foi)|quando foi|onde fica|qual (?:e|era|foi)|como se (?:diz|escreve|faz)|quant[oa]s? )"
        + "(?!.*\\b(?:eu|meu|minha|meus|minhas|amanha|hoje|as \\d|daqui)\\b).*)$");

    private Response route(Request req, Sink sink, long t0) throws Exception {
        String original = req.text.trim();   // replaced below by the request as the conversation completes it
        // 0.6.0: another app with no capability (pending, denied, revoked) gets nothing at all, not even a greeting.
        // The Bridge service already answers "not_approved"; this keeps the core safe if a caller forgets to.
        if (!req.owner() && req.grants.isEmpty()) return denied(req, t0, "usar o ELONEXT (cliente sem aprovação)");
        if (original.isEmpty()) return reply(req, t0, Response.Route.CLARIFY, "Não recebi nenhum texto.", null, 0, null, null);
        if (original.length() > 16_000) return reply(req, t0, Response.Route.REFUSE, "O texto é longo demais para uma mensagem; importe-o como documento na Biblioteca.", null, 0, null, null);
        // IA PRO 0.8.0: "IT, abre o zap" typed or heard with the name: the name calls the assistant, it is not part of the request.
        String called = withoutName(names, original);
        if (called != null) original = called;
        if (req.owner()) {
            Response doubt = heardWrong(req, t0, original);
            if (doubt != null) return doubt;
            if (turn.heardAs != null) original = turn.heardAs;
        }
        if (req.owner()) {
            original = tech.elonext.ai.language.Casual.core(original);
            if (!tech.elonext.ai.language.SaidOrders.skips(original) || openTasks.unfinished().isEmpty()) original = tech.elonext.ai.language.SaidOrders.canonical(original);
        }
        OutputForm form = OutputForm.of(original);
        if (form != null && form.kind == OutputForm.Kind.WORDS) {   // only a fact of ours is shortened; the model gets the whole request
            String fact = req.can(Request.KNOWLEDGE_READ) ? FactTables.answer(normalizer.normalize(form.core)) : null, brief = fact == null ? null : form.apply(fact);
            if (brief != null) return reply(req, t0, Response.Route.KNOWLEDGE, brief, Intents.KNOWLEDGE, 1, FACT_SOURCE, null);
        } else if (form != null) {
            Sink quiet = new Sink() { @Override public void stage(String x) { sink.stage(x); } };   // shown whole, already in the shape
            Response r = route(new Request(req.id, form.core, req.client, req.session, req.allowGeneration, req.maxTokens, req.grants), quiet, t0);
            return r.withText(form.apply(r.text));
        }
        // Cap. 111: "roda este código: …" runs only the code written in this message, in the isolated interpreter
        // (interp/MiniPy: its own small language, no system access, hard limits); never what a model suggested.
        String snippet = tech.elonext.ai.interp.CodeRunner.codeIn(original);
        if (snippet != null) {
            if (!req.owner()) return reply(req, t0, Response.Route.REFUSE, "Só quem usa este celular pode executar código por aqui.", "code.run", 1, null, null);
            tech.elonext.ai.interp.CodeRunner.Reply run = tech.elonext.ai.interp.CodeRunner.run(snippet);
            Response.Route how = run.kind == tech.elonext.ai.interp.CodeRunner.Kind.REFUSED ? Response.Route.REFUSE
                : run.kind == tech.elonext.ai.interp.CodeRunner.Kind.EMPTY ? Response.Route.CLARIFY : Response.Route.RULE;
            return reply(req, t0, how, run.text, "code.run", 1, null, Collections.singletonList("code.run"));
        }
        // "me lembra o que significa bradicardia" asks; it is not a reminder. What the owner said or keeps stays a memory question.
        Matcher recallFact = RECALL_FACT.matcher(Text.foldSameLength(original));
        if (recallFact.matches()) original = original.substring(recallFact.start(1)).trim();
        sink.stage("entendendo");
        // T67: emergency numbers come from a fixed table, before anything that could guess (the 2B said 190 for the SAMU).
        tech.elonext.ai.reasoning.EmergencyNumbers.Service help = tech.elonext.ai.reasoning.EmergencyNumbers.asked(original, false);
        if (help != null) return reply(req, t0, Response.Route.RULE, tech.elonext.ai.reasoning.EmergencyNumbers.answer(help), Intents.KNOWLEDGE, 1, null, null);
        help = tech.elonext.ai.reasoning.EmergencyNumbers.asked(original, true);
        if (help != null) {
            boolean dialer = req.owner() && deviceExec != null;
            if (dialer) pendingDevice.put(req.client, new Object[] {DeviceCommands.dial(help.number), clock.getAsLong() + 120_000L});
            return reply(req, t0, dialer ? Response.Route.CLARIFY : Response.Route.RULE, tech.elonext.ai.reasoning.EmergencyNumbers.answer(help) + (dialer ? " Diga \"confirmo\" que eu abro o discador com o número; quem toca em ligar é você." : ""),
                Intents.DEVICE, 1, null, null);
        }
        // 0a. Intent correction ("não, isso era um lembrete") teaches the classifier about the previous request (§10).
        Response fixed = intentCorrection(req, t0, original);
        if (fixed != null) return fixed;
        // 0. Conversation: references, follow-ups, corrections and changes of subject complete the request first.
        ContextEngine ctx = contextFor(req);
        turn.previous = ctx.frame();
        if (req.owner()) {   // what the owner taught, tasks left halfway, self-diagnosis: exact sentences, before the native ones ("modo jogo")
            String said = original.trim();
            Response brief = day.handle(req, t0, said, Text.foldSameLength(said).toLowerCase(java.util.Locale.ROOT));
            if (brief != null) { dropPending(req.client, brief); return brief; }
            Response ofDay = daily.handle(req, t0, original);   // notes, lists, summary of the day, nicknames of apps
            if (ofDay != null) { dropPending(req.client, ofDay); return ofDay; }
            Response or = owner.handle(req, t0, original, normalizer.normalize(normalizer.expandKeepingCase(original)), sink);
            if (or != null) { dropPending(req.client, or); return or; }
            Response near = around(req, t0, original);
            if (near == null) near = placeChosen(req, t0, original);
            if (near != null) return near;
        }
        if (req.owner() && deviceExec != null) {   // IA PRO: the camera, the screen and free-text phone actions, before the text is split or completed
            Response dr = directDevice(req, t0, original);
            if (dr != null) return dr;
        }
        Object[] send = req.owner() ? pendingSend : null;
        if (send != null) {   // the answer to "posso enviar o texto sem esse dado?"; anything else leaves it
            pendingSend = null;
            String said = normalizer.normalize(original);
            if ((Long) send[2] >= clock.getAsLong()) {
                if (SEND_YES.matcher(said).matches()) {
                    yesTo(send);
                    Response r = canTalk(req) ? send(req, sink, t0, (String) send[0], (String) send[1], Intents.CHAT, 1) : null;
                    return r != null ? r : needs(req, t0, Intents.CHAT, 1);
                }
                if (said.matches("nao|nao pode|nao envia|nao envie|deixa|deixa pra la|cancela|esquece|melhor nao")) return reply(req, t0, Response.Route.RULE, "Certo, o texto ficou só no celular.", "central", 1, null, null);
            }
        }
        // "deixa mais curto" right after a text of the central is about that text, not "deixa" (never mind).
        if (talking() && canTalk(req) && REWORK.matcher(normalizer.normalize(original)).matches() && !said().isEmpty()) {
            Response r = talk(req, sink, t0, original, normalizer.normalize(original), Intents.CHAT, 1);
            if (r != null) return r;
        }
        Matcher moved = MOVE_IT.matcher(Text.foldSameLength(original));
        if (req.owner() && moved.matches()) {   // "muda para as 10" right after a reminder says the same as "na verdade, às 10"
            if (turn.previous != null && turn.previous.reminderId != null) original = "na verdade, " + original.substring(moved.start(1), moved.end(1));
            else if (!Character.isDigit(moved.group(1).charAt(0)))
                return reply(req, t0, Response.Route.CLARIFY, "Não sei qual lembrete mudar. Diga o que é junto com o novo horário, por exemplo: \"me lembra de pagar a conta às 10\".", Intents.REMINDER, 1, null, null);
        }
        Dialogue.Understanding understanding = Dialogue.understand(original, ctx, clock.getAsLong());
        turn.understanding = understanding;
        if (!CONFIRM.matcher(normalizer.normalize(original)).matches()) pendingForget.remove(req.client);   // any other answer cancels, as the question says
        if (understanding.reply != null) return reply(req, t0, Response.Route.RULE, understanding.reply, "dialogue", 1, null, null);
        original = understanding.text;
        // 0b. The owner's own way of writing (etapa 50): "dnv = de novo", "*lembre", "vdd não é verdade" are answered here;
        // any other message only adds evidence (abbreviations, expansions, recurring typos). Other apps never teach it.
        if (req.owner() && req.can(Request.LEARNING) && !learning.paused()) {
            tech.elonext.ai.learning.Lexicon.Outcome said = lexicon.observe(req.text);
            if (!said.learned.isEmpty()) audit.record("learning", req.client, "vocabulário: " + String.join(", ", said.learned));
            if (said.reply != null) return reply(req, t0, Response.Route.RULE, said.reply, "learning", 1, null, null);
        }
        // The owner's abbreviations written out, case and accents kept, for the rules that read the original text.
        original = normalizer.expandKeepingCase(original);
        String norm = normalizer.normalize(original);
        // "faz isso de novo", "repete", "dnv": the last request carried out, again.
        if (AGAIN.matcher(norm).matches() && turn.previous != null && turn.previous.actionable && turn.previous.understood != null) {
            original = turn.previous.understood;
            norm = normalizer.normalize(original);
        }
        // "explica isso pra mim", "me lembra disso amanhã": "isso" is what was just said; with nothing before, ask.
        boolean recent = turn.previous != null && turn.previous.understood != null && clock.getAsLong() - turn.previous.at <= Dialogue.WINDOW_MS;
        if (EXPLAIN_THAT.matcher(norm).matches() && AboutLast.parse(norm) == null) {   // "me explica melhor" stays with AboutLast
            if (!recent || turn.previous.actionable && !"chat".equals(turn.previous.intent) && !Response.Route.KNOWLEDGE.name().equals(turn.previous.route))
                return reply(req, t0, Response.Route.CLARIFY, "Sobre o que você quer a explicação? Me diga o assunto, por exemplo: \"explica a fotossíntese\".", "dialogue", 1, null, null);
            original = "explica " + turn.previous.understood;
            norm = normalizer.normalize(original);
        }
        // Objetivo 18: "traduz isso" right after the owner shared a text translates that text (Translator job).
        tech.elonext.ai.context.SharedSubject subject = req.owner() ? sharedSubject() : null;
        Matcher translateThat = TRANSLATE_THAT.matcher(norm);
        if (subject != null && translateThat.matches() && subject.text.length() <= (canTalk(req) ? 3500 : 600)) {
            String lang = translateThat.group(1) != null ? translateThat.group(1) : ENGLISH_TEXT.matcher(" " + Text.fold(subject.text) + " ").find() ? "português" : "inglês";
            original = "traduz para o " + lang + ": " + subject.text;
            norm = normalizer.normalize(original);
            turn.about = subject.headline();
        }
        ZonedDateTime now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(clock.getAsLong()), zone.get());
        Response visual = visualMemory(req, t0, norm, now);
        if (visual != null) return visual;
        Response video = videoQuestion(req, t0, norm);
        if (video != null) return video;
        Matcher remindThat = REMIND_THAT.matcher(norm);
        if (remindThat.matches()) {
            boolean pointed = norm.matches(".*\\b(?:disso|disto|daquilo|dessa|desse|isso)\\b.*");
            // "me lembra amanhã" with no "disso" uses what was just said only if it was a statement, not a question or an order.
            if (!recent || looksLikeReminder(normalizer.normalize(turn.previous.understood))
                    || !pointed && !statedWithATime(turn.previous.understood, now))
                return reply(req, t0, Response.Route.CLARIFY, "Lembrar do quê? Me diga o que é, por exemplo: \"me lembra de pagar a conta amanhã\".", Intents.REMINDER, 1, null, null);
            if (!req.can(Request.REMINDERS)) return denied(req, t0, "ler ou criar lembretes");
            String said = turn.previous.understood.trim().replaceAll("[.!?]+$", "");
            String asked = remindThat.group(1) == null ? "" : remindThat.group(1).trim();
            // The time asked for now wins ("amanhã"); without one, the time inside what was said ("na quinta às 10h").
            ZonedDateTime when = asked.isEmpty() ? Entities.ahead(normalizer.normalize(said), now) : Entities.ahead(asked, now);
            if (past(when)) return reply(req, t0, Response.Route.CLARIFY, PASSED, Intents.REMINDER, 1, null, null);
            Map<String, String> args = new LinkedHashMap<>();
            args.put("title", Text.clip(Identity.toSecondPerson(said), 200));
            if (when != null) args.put("due_epoch_ms", Long.toString(when.toInstant().toEpochMilli()));
            Outcome o = executor.execute(new ToolCall("reminder.create", args, req.id, ToolCall.Origin.USER_RULE), (s2, a2) -> false);
            if (!o.ok()) return reply(req, t0, Response.Route.TOOL, "Não consegui criar o lembrete (" + o + ").", Intents.REMINDER, 1, null, Collections.singletonList("reminder.create: " + o));
            Matcher created = Pattern.compile("lembrete #(\\d+)").matcher(o.detail);
            if (created.find()) turn.reminderId = Long.parseLong(created.group(1));
            return reply(req, t0, Response.Route.TOOL, remembered(o) + args.get("title") + (when == null ? " (sem horário)" : " — " + fmt(when.toInstant().toEpochMilli())) + "." + silent(when != null),
                Intents.REMINDER, 1, null, Collections.singletonList("reminder.create: " + o));
        }

        // Contextual disambiguation: when "ela" could be two people, ask before saving anything about either.
        if (understanding.ambiguity != null && (CALL_THEM.matcher(norm).matches() || FactExtractor.commandContent(original) != null || looksLikeReminder(norm))) {
            ctx.setPending(new ContextEngine.Pending(original, understanding.ambiguity, clock.getAsLong()));
            return reply(req, t0, Response.Route.CLARIFY, Dialogue.question(understanding.ambiguity), "dialogue", 1, null, null);
        }

        // "liga pra ela" with nobody named before: ask who, and the name completes the request.
        if (req.owner() && deviceExec != null && CALL_THEM.matcher(norm).matches()) {
            Dialogue.Ambiguity who = Dialogue.open(original);
            if (who != null) {
                ctx.setPending(new ContextEngine.Pending(original, who, clock.getAsLong()));
                return reply(req, t0, Response.Route.CLARIFY, "Para quem? Me diga o nome.", "dialogue", 1, null, null);
            }
        }

        // 0c. Programming helpers (T44): JSON, Base64, hashes, regex and a static code explanation, read from the raw
        // text because punctuation and case matter in code. Deterministic and read-only; nothing is executed.
        tech.elonext.ai.code.CodeAssistant.Reply code = tech.elonext.ai.code.CodeAssistant.of(req.text);
        if (code != null && code.instruction == null) return reply(req, t0, Response.Route.TOOL, code.answer, "code", 1, null, Collections.singletonList("code.read"));
        if (code != null && req.can(Request.CHAT)) {   // write, fix or translate code: the local model, with what was found in the text
            LlmProvider p = llm;
            if (code.answer != null && (!req.allowGeneration || (p == null || p.installed().isEmpty()) && !canTalk(req)))
                return reply(req, t0, Response.Route.TOOL, "Reescrever o código depende da NEXUS, que não está conectada agora. O que já consigo dizer:\n" + code.answer, "code", 1, null, Collections.singletonList("code.read"));
            turn.instruction = code.instruction;
            return generate(req, sink, t0, req.text.trim(), normalizer.normalize(req.text), "code", new IntentClassifier.Prediction("code", 1, null, 1, 1), Collections.<KnowledgeBase.Evidence>emptyList(), now);
        }
        String dev = DevTools.answer(req.text);
        if (dev != null) return reply(req, t0, Response.Route.TOOL, dev, "dev", 1, null, Collections.singletonList("dev.tools"));

        // 0c2. Files by request (planilha, cronograma, "transforma isso em PDF"), written here and opened again before "pronto".
        if (req.owner()) {
            Response file = document(req, sink, t0, original, now);
            if (file != null) return file;
        }

        // 0d. Short things people say all day, answered at once and without a model.
        Response quick = everyday(req, t0, original, norm);
        if (quick != null) return quick;
        AboutLast ref = AboutLast.parse(norm);
        if (ref != null) return aboutLast(req, t0, ref, now, sink);

        // 1. Teaching vocabulary ("quando eu disser X, quero dizer Y").
        LearningEngine.Result taught = req.can(Request.LEARNING) ? learning.teach(norm, "usuário:" + req.client) : null;
        if (taught != null) {
            audit.record("learning", req.client, taught.message);
            return reply(req, t0, Response.Route.RULE, taught.message, "learning", 1, null, null);
        }

        // 1b. Procedural memory (T31): teach, list, forget and run named step lists, for the owner only.
        if (req.owner() && pendingOnline != null) {   // T29: the answer to "posso procurar na internet?"
            Object[] p = pendingOnline;
            pendingOnline = null;
            if ((Long) p[1] >= clock.getAsLong() && ONLINE_YES.matcher(norm).matches()) {
                yesTo(p);
                audit.record("online", req.client, "pesquisa online autorizada pelo dono para esta pergunta");
                onlineGrantOnce = true;
                try { return handle(Request.text((String) p[0]), sink); } finally { onlineGrantOnce = false; }
            }
            if (norm.matches("^(?:nao|não|deixa|deixa pra la|esquece|cancela|nao precisa)$")) return reply(req, t0, Response.Route.RULE, "Certo, não pesquisei na internet.", "online", 1, null, null);
        }
        if (req.owner()) {
            DeviceCommands.Command profileCmd = DeviceCommands.parse(norm);
            if (profileCmd != null && profileCmd.kind == DeviceCommands.Kind.PROFILE) return runDevice(req, t0, deviceExec, profileCmd);
            Response pc = planConfirm(req, t0, norm, now, sink);
            if (pc != null) return pc;
            Response ga = goalAnswer(req, t0, norm, original, now);
            if (ga != null) return ga;
            Response au = automation(req, t0, norm);
            if (au != null) return au;
            Response rt = routine(req, t0, norm);
            if (rt != null) return rt;
            Response pr = procedure(req, t0, norm);
            if (pr != null) return pr;
            // 1b. Goal-oriented plans (capacidade 96): an open goal from the catalog, shown and run only on "confirmo".
            Response gl = goalPlan(req, t0, norm, original, now);
            if (gl != null) return gl;
            // 1c. Adaptive personality (T33): the owner's words about the style from now on; never safety or permissions.
            Response st = adaptStyle(req, t0, norm);
            if (st != null) return st;
        }

        // 2. Explicit memory command ("lembre que …"), before classification: exact and reliable.
        Response fix = memoryFix(req, t0);
        if (fix != null) return fix;
        String content = FactExtractor.commandContent(original);
        if (content != null && !looksLikeReminder(norm))
            return req.can(Request.MEMORY_WRITE) ? rememberFact(req, t0, content) : denied(req, t0, "gravar memórias");
        // IA PRO 0.8.0: "meu dentista é na quinta às 10h" is a dated fact of the owner's life, kept like "lembre que …".
        if (req.owner() && req.can(Request.MEMORY_WRITE) && original.indexOf('?') < 0 && MY_APPOINTMENT.matcher(norm).matches() && Entities.when(norm, now) != null) {
            Response kept = rememberFact(req, t0, original);
            if (kept.route == Response.Route.MEMORY) return kept.withText(kept.text + " Se quiser um aviso, diga \"me lembra disso\".");
        }
        Response told = relation(req, t0, norm);
        if (told != null) return told;

        IntentClassifier.Prediction pred = classifier.predict(norm);
        String intent = pred.intent;
        double confidence = pred.confidence;
        // The inverse of "lembre que …" is just as explicit: "esqueça que …" is a forget command.
        if (FORGET_COMMAND.matcher(norm).matches()) { intent = Intents.FORGET; confidence = 1; }
        else if (forgetsKept(norm)) { intent = Intents.FORGET; confidence = 1; }

        // 2a. Distances and cities from the tables in the app, before the sums: "quantos km de Campinas a Santos".
        Response where = places(req, t0, original, norm);
        if (where != null) return where;
        // 2b. Mathematics and dates that a rule covers completely, before the request could be cut into steps.
        Response exact = solved(req, t0, original, norm, now);
        if (exact != null) return exact;
        // 2b2. Facts kept in tables (capital, currency, acronym…), unless the owner stored something that settles it.
        Response fact = fact(req, t0, original, norm);
        if (fact != null) return fact;
        // 2c. Several complete questions in one message, when every one of them has an answer without the model.
        Response many = questions(req, t0, original, now);
        if (many != null) return many;

        // 3a. "abre o whatsapp, aumenta o volume e liga a lanterna": up to four simple phone commands, done right away.
        Response both = req.owner() ? twoCommands(req, t0, norm) : null;
        if (both != null) return both;
        // 3b. Hierarchical plans (T38): procedures inside, or three or more parts → shown as a tree, run on "confirmo".
        if (req.owner()) {
            Response hp = hierarchicalPlan(req, t0, norm);
            if (hp != null) return hp;
        }
        // 3b2. The same phone actions said loosely ("tô no escuro, acende o flash aí"), only when no exact form names them.
        Response loose = req.owner() ? looseDevice(req, t0, original, norm, now) : null;
        if (loose != null) return loose;
        // 3. Compound requests → plan.
        List<String> steps = Planner.split(norm);
        if (steps.size() > 1) {
            Response planned = plan(req, t0, steps, now, sink);
            if (planned != null) return planned;
        }

        // 4. Deterministic reasoning (level 0) regardless of classifier confidence when it applies exactly.
        Response det = deterministic(req, t0, original, norm, intent, confidence, now);
        if (det != null) return det;

        // 4b. Plugin commands enabled by the owner (after the built-ins, so a plugin cannot shadow them).
        Plugins.Match pm = req.owner() ? plugins.match(norm, req.id) : null;
        if (pm != null && pm.refusal != null)
            return reply(req, t0, Response.Route.PLAN, pm.refusal, "plugin", 1, null, Collections.singletonList("plugin:" + pm.plugin.id));
        if (pm != null) {
            // Isolation (§16): each plugin has its own breaker; one that keeps failing pauses alone, with backoff.
            String comp = "plugin:" + pm.plugin.id;
            if (!guardian.allow(comp))
                return reply(req, t0, Response.Route.REFUSE, "A extensão " + pm.plugin.name + " parou depois de falhas seguidas. Diga \"tenta de novo\" para eu religar.", "plugin", 1, null, null);
            sink.stage("executando");
            Workflow.Report rep = pm.run();   // audited and counted for the circuit breaker inside Plugins
            lastWorkflow = rep;
            if (rep.done()) guardian.success(comp); else guardian.failure(comp, String.valueOf(rep.state));
            return reply(req, t0, Response.Route.PLAN, rep.text(), "plugin", 1, null, Collections.singletonList("plugin:" + pm.plugin.id));
        }

        // 4c. Device commands the app runs itself through public Android intents (§25), for the owner only.
        DeviceCommands.Executor dx = deviceExec;
        DeviceCommands.Command dc = dx != null && req.owner() ? DeviceCommands.parse(norm) : null;
        if (dc != null && dc.kind == DeviceCommands.Kind.EVENT) {   // T50: the start time, resolved now and shown in the confirmation
            ZonedDateTime at = Entities.when(dc.arg("when"), now);
            if (at == null || !at.isAfter(now))
                return reply(req, t0, Response.Route.CLARIFY, "Para quando é o evento \"" + dc.arg("title") + "\"? Diga o dia e a hora, por exemplo \"amanhã às 15h\".", Intents.DEVICE, 1, null, null);
            dc = dc.with("begin", String.valueOf(at.toInstant().toEpochMilli()))
                .with("begin_label", String.format(Locale.ROOT, "em %02d/%02d às %02d:%02d", at.getDayOfMonth(), at.getMonthValue(), at.getHour(), at.getMinute()));
        }
        if (dc != null && dc.arg("vague") == null) return deviceRequest(req, t0, dx, DeviceCommands.asTyped(dc, original));
        Response said = dc == null && dx != null && req.owner() ? otherWords(req, t0, dx, original) : null;
        if (said != null) return said;

        // 5. Device actions are delegated (ELONEXT has no Android control; an authorized client executes and reports back).
        // "o modo avião desliga o quê" asks what a topic answers; it is not an order.
        if (Intents.DEVICE.equals(intent) && pred.confidence >= 0.45 && pred.margin >= 0.1 && !HOW_TO.matcher(norm).matches() && !(ASKS_INSIDE.matcher(norm).matches() && settledByTopic(req, norm)) && (req.owner() || req.can(Request.DEVICE))) {
            DeviceCommands.Command heard = dx != null && req.owner() ? DeviceCommands.misheardOpen(original) : null;
            if (heard != null) return runDevice(req, t0, dx, heard);
            Map<String, Object> action = new LinkedHashMap<>();
            action.put("type", "device_action"); action.put("utterance", original); action.put("normalized", norm);
            action.put("confidence", pred.confidence);
            String text = "client".equals(req.client) || req.client.equals("app")
                ? heardWas(req) + "Ainda não sei fazer isso no celular. Sei abrir aplicativos, criar alarme e timer, mexer no volume e na música, abrir configurações, preparar ligação, mensagem e evento, e pesquisar na internet."
                : "Ação encaminhada ao aplicativo cliente para execução e confirmação.";
            return new Response(req.id, Response.Route.DELEGATE, text, intent, pred.confidence, null, null, action, null, clock.getAsLong() - t0, null);
        }

        // 6. Knowledge question with no evidence → abstain instead of inventing.
        boolean library = req.can(Request.KNOWLEDGE_READ) && req.can(Request.DOCUMENTS_READ) && knowledge.count() > 0;   // the owner's documents
        if (library || req.can(Request.KNOWLEDGE_READ) && !packs.isEmpty()) sink.stage("pesquisando");
        // "segundo a Wikipédia, …": only that pack answers.
        String[] named = req.can(Request.KNOWLEDGE_READ) ? packs.named(original) : null;
        if (named != null) {
            tech.elonext.ai.knowledge.packs.KnowledgePacks.Filter only = new tech.elonext.ai.knowledge.packs.KnowledgePacks.Filter().pack(named[0]);
            List<KnowledgeBase.Evidence> found = packs.topics(named[1], 3, only);
            if (found.isEmpty()) found = packs.search(named[1], 3, only);
            if (!found.isEmpty()) return extractive(req, t0, found, intent, pred.confidence, "fonte escolhida na pergunta");
        }
        List<KnowledgeBase.Evidence> evidence = library ? knowledge.search(original, 3) : Collections.<KnowledgeBase.Evidence>emptyList();
        // 6b. Nothing in the own library: the offline knowledge packs (encyclopedic), for questions only.
        // A short topic ("dispersão de Rayleigh") or a knowledge request is looked up too, not only questions.
        boolean asks = isQuestion(original, norm) || TELL.matcher(norm).matches() || Intents.KNOWLEDGE.equals(intent) || topic(original, norm, intent);
        // 6a. Knowledge acquired before (etapa 52): offline, cited with the original source and its date.
        if (evidence.isEmpty() && asks && req.can(Request.KNOWLEDGE_READ)) {
            tech.elonext.ai.knowledge.AcquiredKnowledge.Entry known = acquired.lookup(norm);
            // An installed pack newer than what was acquired from a pack is read again, so old knowledge gets updated.
            boolean stale = false;
            if (known != null && tech.elonext.ai.knowledge.AcquiredKnowledge.OFFLINE.equals(known.sourceKind) && known.sourceDate != null)
                for (tech.elonext.ai.knowledge.packs.KnowledgePacks.Pack p : packs.list())
                    if (p.snapshot != null && p.snapshot.compareTo(known.sourceDate) > 0) stale = true;
            if (known != null && !stale) evidence = Collections.singletonList(tech.elonext.ai.knowledge.AcquiredKnowledge.asEvidence(known));
        }
        // T67: a reviewed text that answers by itself wins below anyway (6b2), so it is looked for before the encyclopedia:
        // searching gigabytes, the embedder and the reranker cost seconds on the phone and changed nothing in that answer.
        if (evidence.isEmpty() && packs.encyclopedia() && req.can(Request.KNOWLEDGE_READ) && !Answers.aboutOwnDocuments(norm) && !tech.elonext.ai.reasoning.FirstAid.amount(norm)) {
            List<KnowledgeBase.Evidence> own = packs.topics(norm, 1);
            if (!own.isEmpty() && own.get(0).direct && (asks || ASKS_INSIDE.matcher(norm).matches() || own.get(0).score >= 2.0))
                return extractive(req, t0, own, intent, pred.confidence, "tema do pacote " + own.get(0).origin);
        }
        if (evidence.isEmpty() && !packs.isEmpty() && req.can(Request.KNOWLEDGE_READ) && asks) {
            evidence = packs.search(original, 3);
            // Informal spelling ("pq o ceu e azul"): search again with the owner's words expanded.
            if (evidence.isEmpty() && !norm.equals(Text.fold(original))) evidence = packs.search(norm, 3);
            acquired.consolidate(norm, evidence, tech.elonext.ai.knowledge.AcquiredKnowledge.OFFLINE);   // the passages, never the model's answer
        }
        // 6b2. The knowledge that comes with the app and the imported text packs (IA PRO, módulo 04). A topic that answers
        // the question by itself is the answer: no model to load, no wait, the same words in any state of the phone.
        if (req.can(Request.KNOWLEDGE_READ) && !Answers.aboutOwnDocuments(norm)) {
            List<KnowledgeBase.Evidence> topics = packs.topics(norm, 3);
            boolean direct = !topics.isEmpty() && topics.get(0).direct;
            // The same question without the talk around it, only when the whole of it found no topic of its own.
            if (!direct) for (String core : tech.elonext.ai.language.CoreQuestion.of(original)) {
                String n = normalizer.normalize(core), hit = FactTables.answer(n);
                if (hit != null) return reply(req, t0, Response.Route.KNOWLEDGE, hit, Intents.KNOWLEDGE, 1, FACT_SOURCE, null);
                List<KnowledgeBase.Evidence> found = packs.topics(n, 3);
                if (!found.isEmpty() && found.get(0).direct) { topics = found; direct = asks = true; break; }
                if ((hit = FactTables.explain(n)) != null) return reply(req, t0, Response.Route.KNOWLEDGE, hit, Intents.KNOWLEDGE, 1, FACT_SOURCE, null);
            }
            // First aid is never improvised by the model: the nearest text of ours answers, or the number to call.
            String aid = direct && !tech.elonext.ai.reasoning.FirstAid.amount(norm) ? null : tech.elonext.ai.reasoning.FirstAid.topic(norm);
            if (aid != null) {
                List<KnowledgeBase.Evidence> near = packs.topics(normalizer.normalize(aid), 1);
                if (near.isEmpty() || !near.get(0).direct) return reply(req, t0, Response.Route.RULE, tech.elonext.ai.reasoning.FirstAid.CALL, Intents.KNOWLEDGE, 1, null, null);
                return extractive(req, t0, near, intent, pred.confidence, "primeiros socorros: " + aid);
            }
            boolean own = !evidence.isEmpty() && !evidence.get(0).fromPack();
            if (direct && !own && (asks || ASKS_INSIDE.matcher(norm).matches() || topics.get(0).score >= 2.0))
                return extractive(req, t0, topics.subList(0, 1), intent, pred.confidence, "tema do pacote " + topics.get(0).origin);
            String acronym = direct || own ? null : FactTables.explain(norm);   // "o que é CDB?" with no topic of its own
            if (acronym != null) return reply(req, t0, Response.Route.KNOWLEDGE, acronym, Intents.KNOWLEDGE, 1, FACT_SOURCE, null);
            if (evidence.isEmpty() && asks) evidence = topics;
            // The owner's documents come first; a general question also gets what the built-in knowledge and the encyclopedia say.
            else if (own && asks) evidence = tech.elonext.ai.knowledge.Sources.join(evidence, direct ? topics : Collections.<KnowledgeBase.Evidence>emptyList(), packs.search(original, 1), 4);
        }
        // 6c0. The owner's central, connected once by the owner: no question again for each lookup. Only the question goes, redacted.
        if (evidence.isEmpty() && asks && req.owner() && req.can(Request.KNOWLEDGE_READ) && central != null && central.ready() && !Answers.aboutOwnDocuments(norm)
                && original.length() <= 400 && tech.elonext.ai.language.Translator.parse(original) == null) {   // a long text or a translation goes whole, below
            tech.elonext.ai.knowledge.CentralSource.Answer far;
            turn.asked = true;
            try { far = askCentral(original, norm, sink); }
            catch (java.util.concurrent.CancellationException e) { return reply(req, t0, Response.Route.ERROR, "Cancelado.", Intents.KNOWLEDGE, 1, null, null); }
            if (far != null) {
                if ("ask".equals(far.doubt)) return new Response(req.id, Response.Route.CLARIFY, Text.clip(far.text, 600), Intents.KNOWLEDGE, pred.confidence, null, Collections.singletonList("central"), null, null, clock.getAsLong() - t0, "pergunta de volta da central");
                if ("free".equals(far.doubt)) return written(req, t0, far, Collections.<String>emptyList(), intent, pred.confidence);
                if ("unsourced".equals(far.doubt)) {   // the central itself found no source; a lookup the owner has just allowed still comes first
                    if (onlineGrantOnce && onlineAllowed && online != null) { onlineGrantOnce = false; evidence = searchOnline(norm, sink); }
                    if (evidence.isEmpty()) {
                        if (!far.ref.isEmpty()) contestable.put(req.id, new Contest(far.ref, forCentral(original), Text.clip(far.text, 1500), 0));
                        return written(req, t0, far, Collections.<String>emptyList(), Intents.KNOWLEDGE, pred.confidence);
                    }
                } else evidence = centralEvidence(far);
                // Kept for the next time, without the central; what is in doubt is shown once, with the warning, and never learned.
                long kept = far.doubt.isEmpty() ? acquired.consolidate(norm, evidence, tech.elonext.ai.knowledge.AcquiredKnowledge.ONLINE) : 0;
                if (!evidence.isEmpty() && !far.ref.isEmpty())
                    contestable.put(req.id, new Contest(far.ref, forCentral(original), Text.clip(far.text.isEmpty() ? evidence.get(0).text : far.text, 1500), kept));
                if (!far.text.isEmpty() && !evidence.isEmpty()) {
                    List<String> from = new ArrayList<>();
                    for (KnowledgeBase.Evidence e : evidence) from.add(e.citation());
                    return new Response(req.id, Response.Route.KNOWLEDGE, doubt(far.doubt) + far.text, Intents.KNOWLEDGE, pred.confidence, from, Collections.singletonList("central"), null, null, clock.getAsLong() - t0, "resposta da central");
                }
                // The passage itself, at once: having the small model rewrite three pages would take many seconds and add nothing true.
                if (!evidence.isEmpty()) {
                    Response r = extractive(req, t0, far.direct ? evidence.subList(0, 1) : evidence, intent, pred.confidence, "central");
                    return r.withText(doubt(far.doubt) + r.text);
                }
            }
        }
        // 6c. Optional online lookup (etapa 53): owner only, turned on by the owner, only the question's content words.
        // T29: even with the switch on, every lookup is asked first, showing the only words that would leave the phone.
        if (evidence.isEmpty() && asks && req.owner() && onlineAllowed && online != null) {
            if (onlineGrantOnce) { onlineGrantOnce = false; evidence = searchOnline(norm, sink); }
            else {
                List<String> words = tech.elonext.ai.knowledge.AcquiredKnowledge.searchWords(Redactor.redact(norm));
                if (!words.isEmpty()) {
                    pendingOnline = new Object[] {req.text, clock.getAsLong() + 120_000L};
                    return reply(req, t0, Response.Route.CLARIFY, "Não encontrei isso no aparelho. Posso procurar na " + online.name() + " pela internet? Só estas palavras saem do aparelho: «"
                        + String.join(" ", words) + "». Diga \"pode pesquisar\" para seguir, ou qualquer outra coisa para deixar.", "online", 1, null, null);
                }
            }
        }
        // Only a question about the owner's documents stops here; a general one still goes to the model, without a source.
        if (Intents.KNOWLEDGE.equals(intent) && pred.confidence >= 0.5 && evidence.isEmpty() && req.can(Request.KNOWLEDGE_READ) && Answers.aboutOwnDocuments(norm))
            return reply(req, t0, Response.Route.KNOWLEDGE, "Não encontrei isso nos seus documentos. Se o documento ainda não está aqui, importe em Biblioteca; se já está, tente com outras palavras.", intent, pred.confidence, null, null);

        // 7. Generative answer with context, memory and evidence. 0.6.0: when the model fails (load error, crash, out
        // of memory) and there is evidence, the cited passage is given instead of an error: a model failure never
        // blocks an extractive answer.
        try {
            Response g = generate(req, sink, t0, original, norm, intent, pred, evidence, now);
            if (g.route == Response.Route.ERROR && !evidence.isEmpty()) return extractive(req, t0, evidence, intent, pred.confidence, "o modelo falhou");
            return g;
        } catch (Exception e) {
            if (evidence.isEmpty()) throw e;
            guardian.failure("llm", String.valueOf(e.getMessage()));
            return extractive(req, t0, evidence, intent, pred.confidence, "o modelo falhou: " + Text.clip(Redactor.redact(String.valueOf(e.getMessage())), 80));
        }
    }

    private static final Pattern WHAT_SAID = Pattern.compile(".*\\b(o que (eu )?(te |lhe )?(disse|falei|contei|pedi|salvei|guardei|registrei)|o que (nos )?conversamos|do que (nos )?(falamos|conversamos)|o que voce (guardou|anotou|aprendeu|lembra))\\b.*");
    private static final Pattern WAS_MY = Pattern.compile("^(?:qual|quais|como|onde) (?:era|eram|foi|ficava) (?:o |a |os |as )?(?:meu|minha|meus|minhas) ([a-z ]{2,40}?) (?:em|na|no|ha|nos|nas|ontem|anteontem|semana|mes|ano)\\b.*");
    private static final Pattern FORGET_ABOUT = Pattern.compile("^(?:esquec[ae]|esqueca|apag[ae]|remov[ae]) (?:(?:tudo|todas as memorias|todas as informacoes) (?:(?:o )?que (?:eu |voce )?(?:te |lhe )?(?:disse|falei|contei|sabe) )?(?:sobre|de|do|da)|(?:o )?que (?:eu |voce )?(?:te |lhe )?(?:disse|falei|contei|sabe|guardou) (?:sobre|a respeito d[aeo]|de|do|da)) (.{2,40})$");
    private static final Pattern FORGET_PERIOD = Pattern.compile("^(?:esquec[ae]|esqueca|apag[ae]|remov[ae]) (?:tudo )?(?:o que (?:eu )?(?:te )?(?:disse|falei|contei|salvei|pedi para lembrar)) (.+)$");
    private static final Pattern CONFIRM = Pattern.compile("^(?:sim[, ]*)?(?:confirmo|pode apagar|confirmo apagar|sim pode apagar|apague|apaga|pode)(?: sim| tudo)?$");
    /** Pending bulk forget per client: the exact memory ids shown, valid for two minutes. */
    private final Map<String, Object[]> pendingForget = new HashMap<>();

    /** Another question was answered or asked: an older confirmation does not stay behind it. */
    private void dropPending(String client, Response r) {
        pendingDevice.remove(client); pendingForget.remove(client); pendingAsk.remove(client); pendingOnline = null; pendingSend = null; pendingGoal.remove(client);
        synchronized (pendingPlan) { pendingPlan.remove(client); }
        if (r.route != Response.Route.CLARIFY) contextFor(Request.text("")).setPending(null);
    }

    /** Some question of the core still waits for this client's answer. */
    boolean asking(String client) {
        synchronized (pendingPlan) { return pendingPlan.containsKey(client) || pendingDevice.containsKey(client) || pendingForget.containsKey(client) || pendingAsk.containsKey(client) || pendingGoal.containsKey(client) || pendingOnline != null || pendingSend != null; }
    }

    /** The last turn, while it is recent, was free conversation: "continua" is about that answer. */
    boolean talking() { ContextEngine.Frame f = turn.previous; return f != null && Response.Route.GENERATIVE.name().equals(f.route) && clock.getAsLong() - f.at <= Dialogue.WINDOW_MS; }
    DeviceCommands.Executor deviceExec() { return deviceExec; }
    LlmProvider llm() { return llm; }
    DocumentSink documentSink() { return documentSink; }
    ZonedDateTime zoned() { return ZonedDateTime.ofInstant(Instant.ofEpochMilli(clock.getAsLong()), zone.get()); }

    // ---- 78 and 79: the app measures and repairs; the core judges and answers ----

    private volatile tech.elonext.ai.diagnostics.SelfDiagnosis.Probes probes;
    /** What reads the phone for the self-diagnosis; without it the assistant says it cannot check. */
    public void setProbes(tech.elonext.ai.diagnostics.SelfDiagnosis.Probes p) { probes = p; }

    /** Measures now and judges; null without probes. {@code hearing}: "por que você não está me ouvindo?". */
    public tech.elonext.ai.diagnostics.SelfDiagnosis.Report diagnose(boolean hearing) {
        tech.elonext.ai.diagnostics.SelfDiagnosis.Probes p = probes;
        return p == null ? null : tech.elonext.ai.diagnostics.SelfDiagnosis.judge(p.measure(), hearing);
    }

    /** Recovery the app does by the owner's word (module 79). */
    public interface Recovery {
        boolean safeMode();
        void leaveSafeMode();
        /** Tries again what was stopped after failures. */
        void retry();
        /** Restores the newest copy, setting a damaged file aside first; says what happened. */
        String restoreMemories();
    }
    private volatile Recovery recovery;
    public void setRecovery(Recovery r) { recovery = r; }
    Recovery recovery() { return recovery; }

    // ---- 70: speaking first ----

    /** What asks for the owner today, most important first, with the reason for the place. */
    public List<Proactive.Item> dueToday() {
        ZonedDateTime z = zoned();
        Set<String> used = new HashSet<>();
        for (Db.Row r : db.query("SELECT input FROM experiences WHERE intent = ? AND created >= ?", Intents.DEVICE, z.toLocalDate().atStartOfDay(z.getZone()).toInstant().toEpochMilli())) used.add(normalizer.normalize(r.str("input")));
        return proactive.today(reminders.pending(), openTasks.unfinished(), habits(), used);
    }

    /** Called by the app now and then: the notice to show, or null. It only shows; nothing runs until {@link #answerNotice}. */
    public Proactive.Notice nextNotice() {
        Proactive.Notice n = proactive.next(dueToday());
        if (n != null) audit.record("proactive", "sistema", "aviso: " + n.item.topic);
        return n;
    }

    /** The owner's answer by a button of the notice, when words are not used. */
    public Response answerNotice(long id, boolean yes) {
        synchronized (lock) {
            Request req = Request.text("aviso");
            long t0 = clock.getAsLong();
            String[] n = proactive.pending(id, Proactive.ABOUT_MS);   // a second tap finds it answered and runs nothing
            if (n == null) return new Response(req.id, Response.Route.RULE, "Esse aviso já foi respondido.", "proactive", 1, null, null, null, null, 0, "");
            return owner.answered(req, t0, id, n[2], yes, null);
        }
    }

    /** "Não me avisa mais disso", by a button. */
    public void muteNotice(long id) { String[] n = proactive.pending(id, Proactive.ABOUT_MS); if (n != null) { proactive.answer(id, false); proactive.mute(n[1]); } }

    /** Adds the skills of a file the owner chose, all turned off; says what came in and what was refused. */
    public String importSkills(String json) {
        synchronized (lock) { Skills.Imported r = owner.importJson(json, "app"); return r.error != null ? "Não importei nada: " + r.error + "." : OwnerRequests.describe(r); }
    }

    private volatile DeviceCommands.Executor deviceExec;
    /** Pending sensitive device command per client: the command and when the confirmation expires. */
    private final Map<String, Object[]> pendingDevice = new HashMap<>();

    /** The question waiting for the state of a city whose name is not the only one, and until when. */
    private Object[] pendingPlace;
    private static final List<String> PLACE_SOURCE = Collections.singletonList("tabela de cidades do ELONEXT (municipios-brasileiros, MIT; GeoNames, CC BY 4.0)");

    /** Cities, distances in a straight line and directions, from the tables in the app (módulo 67); null for anything else. */
    private Response places(Request req, long t0, String original, String norm) {
        if (!req.can(Request.KNOWLEDGE_READ) || FactTables.answer(norm) != null) return null;
        tech.elonext.ai.knowledge.PlaceQuestions.Answer a = tech.elonext.ai.knowledge.PlaceQuestions.answer(original);
        return a == null || settledByMemory(req, original, norm) ? null : placed(req, t0, a);
    }

    private Response placed(Request req, long t0, tech.elonext.ai.knowledge.PlaceQuestions.Answer a) {
        if (a.ask() && req.owner()) pendingPlace = new Object[] {a, clock.getAsLong() + 120_000L};
        return reply(req, t0, a.ask() ? Response.Route.CLARIFY : Response.Route.KNOWLEDGE, a.text, Intents.KNOWLEDGE, 1, a.ask() ? null : PLACE_SOURCE, null);
    }

    /** "Bom Jesus de qual estado?" → "do Piauí": the question asked before, now complete. */
    private Response placeChosen(Request req, long t0, String original) {
        Object[] p = pendingPlace;
        pendingPlace = null;
        if (p == null || clock.getAsLong() > (Long) p[1] || !tech.elonext.ai.knowledge.Places.region(original)) return null;
        tech.elonext.ai.knowledge.PlaceQuestions.Answer a = tech.elonext.ai.knowledge.PlaceQuestions.answer((tech.elonext.ai.knowledge.PlaceQuestions.Answer) p[0], original);
        return a == null ? null : placed(req, t0, a);
    }

    private volatile tech.elonext.ai.sensors.SensorHub sensors;
    /** The phone's sensors (módulo 74); null when the app gave none, and then the answer says nothing could be read. */
    public void setSensors(tech.elonext.ai.sensors.SensorHub h) { sensors = h; }

    /** What only the place around the phone can answer: its sensors. Null when the request is about something else. */
    private Response around(Request req, long t0, String original) {
        String norm = normalizer.normalize(normalizer.expandKeepingCase(original));
        tech.elonext.ai.sensors.SensorQuestions.Ask ask = tech.elonext.ai.sensors.SensorQuestions.parse(norm);
        if (ask != null) {
            tech.elonext.ai.sensors.SensorQuestions.Answer a;
            try { a = tech.elonext.ai.sensors.SensorQuestions.answer(ask, sensors); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return reply(req, t0, Response.Route.ERROR, "Cancelado.", Intents.DEVICE, 1, null, null); }
            return new Response(req.id, a.read ? Response.Route.TOOL : Response.Route.ERROR, a.text, Intents.DEVICE, 1, null, Collections.singletonList("device:sensor"), null, null, clock.getAsLong() - t0, a.detail);
        }
        tech.elonext.ai.home.HomeControl h = home;
        boolean ready = h != null && h.ready();
        DeviceCommands.Command c = DeviceCommands.parse(norm);
        Map<String, String> house = c != null || !ready ? null : tech.elonext.ai.home.HomePhrases.parse(norm, true);
        if (house == null && ready && (c == null || c.kind == DeviceCommands.Kind.OPEN_APP)) house = h.named(norm);
        if (house != null) c = DeviceCommands.home(house);
        if (c == null || c.kind != DeviceCommands.Kind.HOME) return null;
        pendingDevice.remove(req.client);
        c = DeviceCommands.asTyped(c, original);
        return ready ? deviceRequest(req, t0, deviceExec, c) : runDevice(req, t0, deviceExec, c);   // nothing to confirm in a house that is not there
    }

    private volatile tech.elonext.ai.home.HomeControl home;
    /** The owner's house (módulo 69): optional, off until they set it up. */
    public void setHome(tech.elonext.ai.home.HomeControl h) { home = h; }
    public tech.elonext.ai.home.HomeControl home() { return home; }

    private Response house(Request req, long t0, DeviceCommands.Command c) {
        if (!req.owner()) return reply(req, t0, Response.Route.REFUSE, "Só quem usa este celular controla a casa.", Intents.DEVICE, 1, null, null);
        tech.elonext.ai.home.HomeControl h = home;
        if (h == null) return reply(req, t0, Response.Route.CLARIFY, tech.elonext.ai.home.HomeControl.SETUP, Intents.DEVICE, 1, null, null);
        tech.elonext.ai.home.HomeControl.Result r = h.run(c.args);
        if (h.ready()) audit.record("home", req.client, c.describe() + (r.confirmed ? ": conferido" : r.ok ? ": pedido aceito, sem confirmação" : ": não confirmado"));
        return new Response(req.id, r.ask || !h.ready() ? Response.Route.CLARIFY : r.ok ? Response.Route.TOOL : Response.Route.ERROR, r.text, Intents.DEVICE, 1, null,
            Collections.singletonList("device:home"), null, null, clock.getAsLong() - t0, r.detail);
    }

    /** The app's executor of device commands (§25); null leaves every device request to authorized clients. */
    public void setDeviceExecutor(DeviceCommands.Executor e) { deviceExec = e; }

    /** Asked to be quiet: said in one breath, without pretending that something was undone. */
    private static String cancelled(String said) {
        return Text.fold(said).matches(".*\\b(?:cal[ae](?: a)? boca|fi(?:ca|que) (?:quiet[oa]|calad[oa])|silencio)\\b.*") ? "Fico quieto. É só me chamar." : "Tudo bem, cancelado.";
    }

    private volatile OtherWords otherWords;
    public void setOtherWords(OtherWords w) { otherWords = w; }

    /** The order in other words, when the reader is sure. What asks for confirmation is never taken from a second reading. */
    private Response otherWords(Request req, long t0, DeviceCommands.Executor dx, String original) {
        OtherWords w = otherWords;
        OtherWords.Reading r = w == null || original.length() > 80 ? null : w.read(original);
        if (r == null) return null;
        if (r.kind == OtherWords.Reading.Kind.REFUSED) return reply(req, t0, Response.Route.RULE, "Tudo bem, não vou fazer isso.", Intents.DEVICE, 1, null, null);
        if (r.kind == OtherWords.Reading.Kind.STOP) {
            pendingDevice.remove(req.client); pendingForget.remove(req.client);   // as "cancela" does
            return reply(req, t0, Response.Route.RULE, cancelled(req.text), Intents.CANCEL, 1, null, null);
        }
        DeviceCommands.Command c = DeviceCommands.parse(normalizer.normalize(r.order));
        return c == null || c.sensitive ? null : deviceRequest(req, t0, dx, c);
    }

    /** What each client was asked back ("para quem?", "qual deles?"): {start of the request, app choices or null, expiry}. */
    private final Map<String, Object[]> pendingAsk = new HashMap<>();
    private static final Pattern YES_THAT = Pattern.compile("^(?:sim|isso|isso mesmo|esse|esse mesmo|e esse|exato)$");
    private static final Pattern NOT_ANSWER = Pattern.compile("^(?:que|qual|quem|como|quando|onde|quanto|quanta|por que|o que|nao|nada|ninguem|deixa|cancela|esquece|sim|ok|obrigad[oa]|valeu)\\b.*|^para$");

    /** Every command the owner can ask for, with risk, permission and whether it works now (the "Comandos e ferramentas" screen). */
    public List<tech.elonext.ai.agent.DeviceTools.Entry> commandList() { return tech.elonext.ai.agent.DeviceTools.list(deviceExec, toolSpecs); }

    private Response directDevice(Request req, long t0, String original) {
        DeviceCommands.Executor dx = deviceExec;
        String norm = normalizer.normalize(normalizer.expandKeepingCase(original));
        Object[] ask = pendingAsk.remove(req.client);
        tech.elonext.ai.learning.PreferencePredictor.Slot vague = tech.elonext.ai.learning.PreferencePredictor.vague(norm);
        DeviceCommands.Command c = DeviceCommands.parse(norm);
        if (dx != null && (c == null && ask == null || c != null && c.kind == DeviceCommands.Kind.OPEN_APP)) {
            // T67: "abri o WhatsApp" is how "abre o WhatsApp" is often written down, and "What's App" is expanded by the normalizer.
            Map<String, String> apps = dx.launchableApps();
            DeviceCommands.Command heard = c == null || !DeviceCommands.matchApp(c.arg("app"), apps).found() ? DeviceCommands.misheard(original, apps) : null;
            if (heard != null) return deviceRequest(req, t0, dx, heard);
        }
        if (c != null && c.kind == DeviceCommands.Kind.NAVIGATE && dx != null) {   // "como chego no hospital? abre o mapa": the place ends where the clause does
            DeviceCommands.Command l = tech.elonext.ai.agent.LooseCommands.parse(original, normalizer::normalize, dx.launchableApps(), null);
            if (l != null && l.kind == DeviceCommands.Kind.OPEN_APP) return deviceRequest(req, t0, dx, l);   // "me leva pro instagram" is the app
            if (l != null && l.kind == c.kind) c = l;
        }
        if (c == null && dx != null) {   // "quantas pessoas tem aqui?", "cadê o copo?" with the camera open
            tech.elonext.ai.vision.scene.SceneQuestion see = tech.elonext.ai.vision.scene.SceneQuestion.parse(Text.fold(norm));
            if (see != null && see.forCamera(dx.seeing())) c = DeviceCommands.look(norm, see.kind == tech.elonext.ai.vision.scene.SceneQuestion.Kind.POSTURE ? "front" : null);
        }
        Response predicted = vague == null ? null : preferred(req, t0, dx, vague, c);   // 110: "toca uma música", "abre aquele jogo"
        if (predicted != null) return predicted;
        if (ask != null && clock.getAsLong() <= (Long) ask[2]) {
            @SuppressWarnings("unchecked") Map<String, String> choices = (Map<String, String>) ask[1];
            if (choices != null) {
                String said = norm.replaceFirst("^(?:e )?(?:o |a )", "");
                if (choices.size() == 1 && YES_THAT.matcher(norm).matches()) said = choices.keySet().iterator().next();
                DeviceCommands.AppMatch m = DeviceCommands.matchApp(said, choices);
                if (m.found()) return deviceRequest(req, t0, dx, DeviceCommands.openApp(m.label));
            } else if (c == null && !NOT_ANSWER.matcher(norm).matches() && !original.contains("?")) {
                boolean text = ask[0].toString().startsWith("compartilha");
                String said = text ? norm : norm.replaceFirst("^(?:para |e )?(?:o |a )?(?:numero )?", "");
                DeviceCommands.Command full = text || said.split(" ").length <= 4 ? DeviceCommands.parse(ask[0] + said) : null;
                if (full != null && full.kind != DeviceCommands.Kind.EXPLAIN) return deviceRequest(req, t0, dx, DeviceCommands.asTyped(full, text ? ask[0] + original : original));
            }
        }
        if (c == null || !tech.elonext.ai.agent.DeviceTools.whole(c.kind) || c.kind == DeviceCommands.Kind.EXPLAIN) return null;
        // "o que é isso?" is about the conversation while there is one, and about the camera when it is open or nothing was said.
        if (c.arg("vague") != null && !dx.seeing() && turn.previous != null && clock.getAsLong() - turn.previous.at <= Dialogue.WINDOW_MS) return null;
        pendingDevice.remove(req.client);
        return deviceRequest(req, t0, dx, DeviceCommands.asTyped(c, original));
    }

    /**
     * Capability 110: a vague request filled from the owner's own device commands (none while learning is paused) and
     * from the preferences they said. A prediction runs only as a simple command already allowed (open the app, set the
     * volume); a call is only suggested; below the floor it asks, and the answer completes the command, unless the
     * request already was an exact command ("toca uma música" resumes the player): then null, and it runs as before.
     */
    private Response preferred(Request req, long t0, DeviceCommands.Executor dx, tech.elonext.ai.learning.PreferencePredictor.Slot slot, DeviceCommands.Command exact) {
        List<tech.elonext.ai.learning.PreferencePredictor.Use> uses = new ArrayList<>();
        if (!learning.paused())
            for (Db.Row r : db.query("SELECT created, input, route FROM experiences WHERE intent = ? AND route IN ('TOOL', 'CLARIFY') AND created >= ? ORDER BY created",
                    Intents.DEVICE, clock.getAsLong() - tech.elonext.ai.learning.PreferencePredictor.WINDOW_DAYS * 86_400_000L)) {
                String n = normalizer.normalize(r.str("input"));   // a vague request answered before is not a choice
                DeviceCommands.Command c = tech.elonext.ai.learning.PreferencePredictor.vague(n) == null ? DeviceCommands.parse(n) : null;
                tech.elonext.ai.learning.PreferencePredictor.Use u = c != null && ("TOOL".equals(r.str("route")) || c.sensitive) ? tech.elonext.ai.learning.PreferencePredictor.use(r.num("created"), c) : null;
                if (u != null) uses.add(u);
            }
        List<tech.elonext.ai.learning.PreferencePredictor.Stated> stated = new ArrayList<>();
        for (Memory m : memory.list(Layer.PREFERENCE, 200)) {
            tech.elonext.ai.learning.PreferencePredictor.Stated s = tech.elonext.ai.learning.PreferencePredictor.stated(m.attribute, m.value);
            if (s != null) stated.add(s);
        }
        tech.elonext.ai.learning.PreferencePredictor.Prediction p = tech.elonext.ai.learning.PreferencePredictor.predict(slot, uses, stated, zone.get(), clock.getAsLong());
        DeviceCommands.Command c = tech.elonext.ai.learning.PreferencePredictor.command(p);
        if (c != null) {
            Response r = deviceRequest(req, t0, dx, c);
            return r.route == Response.Route.TOOL ? r.withText("Escolhi " + p.label + ": " + p.reason + ". " + r.text) : r;
        }
        if (p.abstained() && exact != null && exact.kind != DeviceCommands.Kind.EXPLAIN) return null;
        pendingAsk.put(req.client, new Object[] {slot.ask, null, clock.getAsLong() + 60_000L});
        String text = p.abstained() ? p.question
            : "Sugestão: " + p.reason + ". Ligar não faço sozinho: diga \"" + slot.ask + p.label + "\" ou só o nome, e eu peço a sua confirmação.";
        return reply(req, t0, Response.Route.CLARIFY, text, Intents.DEVICE, p.abstained() ? 0.5 : p.confidence, null, null);
    }

    /** Asks for the confirmation a sensitive command needs, or runs the command. */
    /** More than one app fits: asks which, and the next words choose it. */
    Response which(Request req, long t0, Map<String, String> choices) {
        pendingAsk.put(req.client, new Object[] {"abre o ", new LinkedHashMap<>(choices), clock.getAsLong() + 60_000L});
        return reply(req, t0, Response.Route.CLARIFY, "Encontrei mais de um: " + String.join(", ", choices.keySet()) + ". Qual deles?", Intents.DEVICE, 1, null, null);
    }

    Response deviceRequest(Request req, long t0, DeviceCommands.Executor dx, DeviceCommands.Command c) {
        // Without the special access, the request takes the ordinary way Android offers every app; the last touch is the owner's.
        if (dx != null && c.kind == DeviceCommands.Kind.REPLY && dx.unavailable(c) != null)
            c = DeviceCommands.chat(c.arg("name"), c.arg("text"));
        if (dx != null && c.kind == DeviceCommands.Kind.TOUCH && c.arg("app") != null && dx.unavailable(c) != null) {
            Response r = runDevice(req, t0, dx, DeviceCommands.openApp(c.arg("app")));
            return r.route == Response.Route.TOOL ? r.withText(r.text + " O toque dentro dele fica com você: esta versão não toca em outros aplicativos.") : r;
        }
        if (c.kind == DeviceCommands.Kind.REPLY && dx.missing(c.kind) == null) {   // the confirmation names who gets it; that conversation, and no other, is answered
            String[] who = dx.replyTarget(c.arg("name"));
            if (who == null) return reply(req, t0, Response.Route.CLARIFY, c.arg("name") == null ? "Não há mensagem na barra de notificações para eu responder." : "Não achei mensagem de " + c.arg("name") + " na barra de notificações para responder.", Intents.DEVICE, 1, null, null);
            c = c.with("key", who[0]).with("name", who[1]).with("app", who[2]);
        }
        if (!c.sensitive || dx != null && dx.missing(c.kind) != null) return runDevice(req, t0, dx, c);
        pendingDevice.put(req.client, new Object[] {c, clock.getAsLong() + 120_000L});
        return reply(req, t0, Response.Route.CLARIFY, "Confirma " + c.describe() + "? Diga \"confirmo\" para seguir.", Intents.DEVICE, 1, null, null);
    }

    /** {@link tech.elonext.ai.agent.LooseCommands}: reversible phone actions with slang, courtesy or a reason around them. */
    private Response looseDevice(Request req, long t0, String original, String norm, ZonedDateTime now) {
        DeviceCommands.Executor dx = deviceExec;
        if (dx == null) return null;
        DeviceCommands.Command c = DeviceCommands.parse(norm);
        Map<String, String> apps = dx.launchableApps();
        if (c != null && (c.kind != DeviceCommands.Kind.OPEN_APP || DeviceCommands.matchApp(c.arg("app"), apps).found())) return null;   // the exact path has it
        DeviceCommands.Command l = tech.elonext.ai.agent.LooseCommands.parse(original, normalizer::normalize, apps, now.toLocalTime());
        return l == null || l.sensitive ? null : deviceRequest(req, t0, dx, DeviceCommands.asTyped(l, original));
    }

    private Response twoCommands(Request req, long t0, String norm) {
        DeviceCommands.Executor dx = deviceExec;
        // Spoken, there are no commas: "abre o zap aumenta o volume e liga a lanterna" also breaks before each order.
        String[] parts = dx == null ? new String[0] : norm.split(",? (?:e depois|e tambem|e) |, | (?=(?:abre|abra|aumenta|aumente|diminui|diminua|abaixa|abaixe|liga|ligue|desliga|desligue|toca|toque|pausa|pause|silencia|silencie|acende|acenda|apaga|apague) )");
        if (parts.length < 2 || parts.length > 4) return null;
        List<DeviceCommands.Command> all = new ArrayList<>();
        int screens = 0;
        for (String p : parts) {
            DeviceCommands.Command c = DeviceCommands.parse(p);
            if (c == null || c.sensitive || !tech.elonext.ai.agent.DeviceTools.automatable(c.kind)
                || c.kind == DeviceCommands.Kind.OPEN_APP && !DeviceCommands.matchApp(c.arg("app"), dx.launchableApps()).found()) return null;
            if (!inPlace(c)) screens++;
            all.add(c);
        }
        // Simple actions already allowed run at once, with no "confirmo" (T64); two screens cannot both open, so that is a plan.
        if (screens > 1) return null;
        // What opens a screen goes last: once another app is in front, Android lets this one open nothing else.
        all.sort(Comparator.comparingInt(c -> inPlace(c) ? 0 : 1));
        StringBuilder text = new StringBuilder();
        List<String> tools = new ArrayList<>();
        Response r = null;
        for (DeviceCommands.Command c : all) {
            r = runDevice(req, t0, dx, c);
            tools.addAll(r.tools);
            text.append(text.length() == 0 ? "" : " ").append(r.text);
            if (r.route != Response.Route.TOOL) break;
        }
        return reply(req, t0, r.route, text.toString(), Intents.DEVICE, 1, null, tools);
    }

    /** Done where the owner is (volume, torch, media, status): nothing comes to the front. */
    private static boolean inPlace(DeviceCommands.Command c) {
        return c.kind == DeviceCommands.Kind.TORCH || c.kind == DeviceCommands.Kind.VOLUME || c.kind == DeviceCommands.Kind.MEDIA
            || c.kind == DeviceCommands.Kind.STATUS || c.kind == DeviceCommands.Kind.PROFILE || c.kind == DeviceCommands.Kind.HOME;
    }

    private Response deviceConfirm(Request req, long t0, String norm) {
        Object[] pending = pendingDevice.remove(req.client);
        DeviceCommands.Executor dx = deviceExec;
        if (pending == null) return null;
        DeviceCommands.Command c = (DeviceCommands.Command) pending[0];
        if (dx == null && c.kind != DeviceCommands.Kind.HOME) return null;
        if (clock.getAsLong() > (Long) pending[1]) return null;   // expired: the utterance is handled normally
        if (!CONFIRM_DEVICE.matcher(norm).matches()) {
            audit.record("device", req.client, "não confirmado: " + c.describe());
            return null;   // anything else (including "cancela") drops it
        }
        yesTo(pending);
        return runDevice(req, t0, dx, c);
    }

    static final Pattern CONFIRM_DEVICE = Pattern.compile("^(?:sim[, ]*)?(?:confirmo|confirmado|pode ligar|pode|sim pode|liga|ligue)(?: sim)?$");

    // ---- T52: habits from use, suggested only; the owner confirms or dismisses ----

    static final String HABIT_DISMISSED = "habit_dismissed";
    private static final Pattern HABITS_Q = Pattern.compile("^(?:(?:que|quais) (?:sao )?(?:os )?(?:meus )?(?:habitos|costumes|rotinas)(?: (?:voce|vc) (?:notou|percebeu|viu|aprendeu))?|o que eu (?:costumo|sempre) fazer|(?:voce|vc) (?:notou|percebeu) (?:algum|alguma|meus|minhas) (?:habito|habitos|rotina|rotinas))$");

    /**
     * Habits found in the owner's device commands of the last weeks (experiences with route TOOL), minus the dismissed
     * ones and the sequences a procedure already runs. Empty while learning is paused. Nothing here runs or creates
     * anything: the owner turns a sequence into a procedure, or dismisses it.
     */
    public List<HabitDetector.Habit> habits() {
        if (learning.paused()) return Collections.emptyList();
        long since = clock.getAsLong() - HabitDetector.WINDOW_DAYS * 86_400_000L;
        List<HabitDetector.Event> ev = new ArrayList<>();
        for (Db.Row r : db.query("SELECT created, input FROM experiences WHERE route = 'TOOL' AND intent = ? AND created >= ? ORDER BY created", Intents.DEVICE, since)) {
            String n = normalizer.normalize(r.str("input"));
            DeviceCommands.Command c = DeviceCommands.parse(n);
            if (c != null && !c.sensitive && tech.elonext.ai.agent.DeviceTools.automatable(c.kind)) ev.add(new HabitDetector.Event(r.num("created"), n, c.describe()));
        }
        Set<String> dismissed = new HashSet<>();
        for (Db.Row r : db.query("SELECT key FROM learned_skills WHERE kind = ? AND status = 'active'", HABIT_DISMISSED)) dismissed.add(r.str("key"));
        List<HabitDetector.Habit> out = new ArrayList<>();
        for (HabitDetector.Habit h : HabitDetector.detect(ev, zone.get(), clock.getAsLong()))
            if (!dismissed.contains(h.id) && !(h.kind == HabitDetector.Kind.SEQUENCE && procedures.covers(h.steps))) out.add(h);
        return out;
    }

    /** The owner said this habit is not one: it is not suggested again (undo by deleting it in the learning list). */
    /**
     * The owner's verdict on one answer from the chat (T49, objective 100): kept in the experiences row on the device,
     * never sent anywhere. "Not useful" also becomes a doubt to review in Aprendizado (never learned by itself), once
     * per answer. Returns false for an answer that is unknown, too old, or not the owner's.
     */
    public boolean rate(String responseId, boolean useful) {
        long[] ref = responseId == null ? null : rateable.get(responseId);
        if (ref == null) return false;
        long id = ref[0];
        try {
            List<Db.Row> rows = db.query("SELECT input, intent, feedback FROM experiences WHERE id = ? AND created = ?", id, ref[1]);
            if (rows.isEmpty()) return false;
            Db.Row r = rows.get(0);
            db.update("UPDATE experiences SET feedback = ? WHERE id = ?", useful ? 1 : -1, id);
            if (!useful && r.num("feedback") >= 0) learning.recordDoubt(normalizer.normalize(r.str("input")), r.str("intent"), "usuário:botão");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Answers, verdicts and latency per route over the last days, from the experiences kept on the device (T49). */
    public LocalEvidence evidence(int days) {
        int d = Math.max(1, days);
        return LocalEvidence.of(db, clock.getAsLong() - d * 86_400_000L, d);
    }

    public void dismissHabit(String id) {
        if (db.first("SELECT id FROM learned_skills WHERE kind = ? AND key = ? AND status = 'active'", HABIT_DISMISSED, id) == null)
            db.insert("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence) VALUES (?,?,?,?,?,?,?)", HABIT_DISMISSED, id, "", "active", "usuário:app", clock.getAsLong(), 1.0);
        audit.record("learning", "app", "hábito dispensado: " + id);
    }

    /** Turns an accepted habit into a procedure with the name the owner chose. */
    public Procedures.Taught procedureFromHabit(HabitDetector.Habit h, String name) {
        Procedures.Taught t = procedures.create(normalizer.normalize(name), h.steps, "usuário:app (hábito)");
        if (t.refusal == null) audit.record("procedure", "app", "criado a partir de hábito: " + t.procedure.name + " → " + Procedures.describe(t.procedure));
        return t;
    }

    private Response procedure(Request req, long t0, String norm) {
        if (HABITS_Q.matcher(norm).matches()) {
            List<HabitDetector.Habit> hs = habits();
            if (hs.isEmpty())
                return reply(req, t0, Response.Route.MEMORY, learning.paused() ? "O aprendizado está pausado, então não estou observando hábitos." : "Ainda não notei nenhum hábito: preciso ver o mesmo comando em pelo menos " + HabitDetector.MIN_DAYS + " dias.", "habit", 1, null, null);
            StringBuilder b = new StringBuilder("Notei isto (só sugestões, nada roda sozinho):");
            for (HabitDetector.Habit h : hs) {
                b.append("\n• ").append(h.text);
                if (h.kind == HabitDetector.Kind.SEQUENCE) b.append(" Para virar procedimento: \"quando eu disser <nome>, ").append(String.join(" e ", h.steps)).append("\".");
            }
            return reply(req, t0, Response.Route.MEMORY, b.toString(), "habit", 1, null, null);
        }
        if (Procedures.isList(norm)) {
            List<Procedures.Procedure> all = procedures.list();
            if (all.isEmpty())
                return reply(req, t0, Response.Route.MEMORY, "Ainda não aprendi nenhum procedimento. Ensine assim: \"quando eu disser modo foco, silencia o som e abre o Spotify\".", "procedure", 1, null, null);
            StringBuilder b = new StringBuilder("Procedimentos que aprendi:");
            for (Procedures.Procedure p : all) b.append("\n• ").append(p.name).append(": ").append(Procedures.describe(p)).append(p.uses == 0 ? "" : " (usado " + p.uses + (p.uses == 1 ? " vez)" : " vezes)"));
            return reply(req, t0, Response.Route.MEMORY, b.toString(), "procedure", 1, null, null);
        }
        return null;   // teaching, forgetting and running by name: OwnerRequests
    }

    // ------------------------------------------------------------------ routines (T26)


    /**
     * Natural-language automations (T39, objective 49): the owner's words become a declarative plugin manifest, written
     * by rules and installed DISABLED; it runs only after the owner enables it in Integrações.
     */
    private Response automation(Request req, long t0, String norm) {
        if (!AutomationWriter.looksLike(norm)) return null;
        AutomationWriter.Draft d = AutomationWriter.write(norm);
        if (d.refusal != null) return reply(req, t0, Response.Route.CLARIFY, d.refusal, "automation", 1, null, null);
        Plugins.Plugin p;
        try {
            p = plugins.install(d.manifest);
        } catch (IllegalArgumentException e) {
            String why = String.valueOf(e.getMessage());
            if (why.startsWith("a versão precisa ser maior")) why = "já existe uma automação com esse nome; apague a antiga em Integrações ou escolha outro nome";
            return reply(req, t0, Response.Route.CLARIFY, "Não criei a automação: " + why + ".", "automation", 1, null, null);
        }
        audit.record("automation", req.client, "criada desativada: " + p.id + " \"" + d.phrase + "\" → " + d.tool);
        String toolName = "math.evaluate".equals(d.tool) ? "calcular" : "units.convert".equals(d.tool) ? "converter"
            : "memory.search".equals(d.tool) ? "procurar nas suas memórias" : "procurar nos documentos";
        return reply(req, t0, Response.Route.RULE, "Escrevi a automação \"" + d.name + "\": quando você disser \"" + d.phrase.replaceAll("\\{([a-z]+)\\}", "$1")
            + "\", eu vou " + toolName + ". Ela ficou desativada: revise e ative em Ajustes › Privacidade e permissões › Aplicativos conectados.", "automation", 1, null, null);
    }

    Response routine(Request req, long t0, String norm) {
        Response place = place(req, t0, norm);
        if (place != null) return place;
        if (tech.elonext.ai.agent.Routines.isList(norm)) {
            List<tech.elonext.ai.agent.Routines.Routine> all = routines.list();
            if (all.isEmpty())
                return reply(req, t0, Response.Route.MEMORY, "Você ainda não tem rotinas. Exemplo: \"todo dia às 7h abre o Spotify\" ou \"quando a bateria ficar abaixo de 20% abaixa o volume\".", "routine", 1, null, null);
            StringBuilder b = new StringBuilder("Suas rotinas:");
            for (int i = 0; i < all.size(); i++) {
                tech.elonext.ai.agent.Routines.Routine r = all.get(i);
                b.append("\n").append(i + 1).append(". ").append(r.describe()).append(r.active ? "" : " (pausada)").append(r.uses == 0 ? "" : " · rodou " + r.uses + (r.uses == 1 ? " vez" : " vezes"));
            }
            return reply(req, t0, Response.Route.MEMORY, b.toString(), "routine", 1, null, null);
        }
        Response extra = routineMore(req, t0, norm);   // before a new one: "muda a rotina 1 para todo dia às 8h" is an edit
        if (extra != null) return extra;
        String[] m = tech.elonext.ai.agent.Routines.manage(norm);
        if (m != null) {
            tech.elonext.ai.agent.Routines.Routine r = routines.byNumber(Integer.parseInt(m[1]));
            if (r == null) return reply(req, t0, Response.Route.CLARIFY, "Não tenho a rotina " + m[1] + ". Diga \"quais são minhas rotinas\" para ver os números.", "routine", 1, null, null);
            boolean ok = "forget".equals(m[0]) ? routines.forget(r.id) : routines.setActive(r.id, "resume".equals(m[0]));
            String done = "forget".equals(m[0]) ? "apagada" : "resume".equals(m[0]) ? "ativada" : "pausada";
            if (ok) { audit.record("routine", req.client, done + ": " + r.describe()); routinesChanged(); }
            return reply(req, t0, Response.Route.RULE, ok ? "Rotina " + m[1] + " " + done + ": " + r.describe() + "." : "Não consegui mudar a rotina " + m[1] + ".", "routine", 1, null, null);
        }
        tech.elonext.ai.agent.PlaceTrigger.Access pa = placeAccess;
        // "me lembra todo dia às 8 de tomar água": a routine that only shows a notice.
        tech.elonext.ai.agent.ReminderWords.Repeat again = tech.elonext.ai.agent.ReminderWords.repeat(norm, req.text);
        if (again != null && again.question != null) return reply(req, t0, Response.Route.CLARIFY, again.question, Intents.REMINDER, 1, null, null);
        tech.elonext.ai.agent.Routines.Taught t = again != null ? routines.teach(again.routine, again.title, "usuário:" + req.client, routineStep(), true)
            : routines.teach(norm, req.text, "usuário:" + req.client, routineStep(), pa != null && pa.granted());
        if (t == null) return null;
        if (t.refusal != null) return reply(req, t0, Response.Route.CLARIFY, t.refusal, "routine", 1, null, null);
        if (t.already) return reply(req, t0, Response.Route.RULE, "Você já tem essa rotina: " + t.routine.describe() + ".", "routine", 1, null, null);
        audit.record("routine", req.client, "criada" + (t.waitingPermission ? " pausada, sem permissão de localização" : "") + ": " + t.routine.describe());
        routinesChanged();
        int n = routines.list().size();
        if (t.waitingPermission) {
            if (pa != null) pa.request();
            return reply(req, t0, Response.Route.CLARIFY, "Criei a rotina " + n + ": " + t.routine.describe() + ", mas ela ficou pausada: sem a permissão de localização precisa eu não sei quando você chega ou sai. "
                + (pa != null ? "Pedi a permissão do Android; ao liberar, ela é ativada." : "Este aparelho não está ligado à localização agora.") + " A localização é lida só enquanto a escuta do ELONEXT estiver ligada e nada sai do aparelho.", "routine", 1, null, null);
        }
        return reply(req, t0, Response.Route.RULE, "Criei a rotina " + n + ": " + t.routine.describe() + "." + routineNotes(t.routine) + " \"pausa a rotina " + n + "\" ou \"apaga a rotina " + n + "\" desfazem.", "routine", 1, null, null);
    }

    private java.util.function.Predicate<DeviceCommands.Command> routineStep() {
        DeviceCommands.Executor ex = deviceExec;
        tech.elonext.ai.home.HomeControl h = home;
        // The camera, the screen and sharing are for when the owner asks, never for a routine (DeviceTools.automatable).
        return c -> (c.sensitive || tech.elonext.ai.agent.DeviceTools.automatable(c.kind))
            && (c.kind != DeviceCommands.Kind.HOME || h != null && h.ready())
            && (c.kind != DeviceCommands.Kind.OPEN_APP || ex == null || DeviceCommands.matchApp(c.arg("app"), ex.launchableApps()).found());
    }

    /** What the owner should know about this routine before counting on it. */
    private String routineNotes(tech.elonext.ai.agent.Routines.Routine r) {
        if (r.trigger.type == tech.elonext.ai.agent.Routines.Type.MANUAL) return " Diga \"roda a rotina " + r.trigger.arg + "\" quando quiser.";
        String limits = r.trigger.limits();
        return (backgroundSafe(routines.stepsOf(r)) ? " Quando ela rodar, mostro uma notificação."
            : " Quando ela disparar, aviso numa notificação; abrir um aplicativo pede um toque seu, porque o Android não deixa abrir apps sozinho em segundo plano.")
            + (limits == null ? "" : " " + limits);
    }

    /** Runs by hand, changes and history of the routines. */
    private Response routineMore(Request req, long t0, String norm) {
        String name = tech.elonext.ai.agent.Routines.runName(norm);
        if (name != null) {
            tech.elonext.ai.agent.Routines.Routine r = routines.named(name);
            return r == null ? reply(req, t0, Response.Route.CLARIFY, "Não tenho a rotina \"" + name + "\". Diga \"quais são minhas rotinas\" para ver.", "routine", 1, null, null) : runRoutine(r.id);
        }
        String[] ed = tech.elonext.ai.agent.Routines.edit(norm);
        if (ed != null) {
            tech.elonext.ai.agent.Routines.Routine old = routines.byNumber(Integer.parseInt(ed[0]));
            if (old == null) return reply(req, t0, Response.Route.CLARIFY, "Não tenho a rotina " + ed[0] + ". Diga \"quais são minhas rotinas\" para ver os números.", "routine", 1, null, null);
            skills.keep(old.id, "mudança");
            tech.elonext.ai.agent.Routines.Taught t = routines.change(old, ed[1], req.text, routineStep());
            if (t.refusal != null) db.update("DELETE FROM skill_versions WHERE id = (SELECT MAX(id) FROM skill_versions WHERE skill = ?)", old.id);
            if (t.refusal != null) return reply(req, t0, Response.Route.CLARIFY, t.refusal, "routine", 1, null, null);
            audit.record("routine", req.client, "mudada: " + old.describe() + " → " + t.routine.describe());
            routinesChanged();
            return reply(req, t0, Response.Route.RULE, "Mudei a rotina " + ed[0] + ": " + t.routine.describe() + "." + routineNotes(t.routine), "routine", 1, null, null);
        }
        int h = tech.elonext.ai.agent.Routines.historyOf(norm);
        if (h < 0) return null;
        tech.elonext.ai.agent.Routines.Routine one = h == 0 ? null : routines.byNumber(h);
        if (h > 0 && one == null) return reply(req, t0, Response.Route.CLARIFY, "Não tenho a rotina " + h + ".", "routine", 1, null, null);
        List<tech.elonext.ai.agent.Routines.Run> runs = routines.history(one == null ? 0 : one.id, 8);
        if (runs.isEmpty())
            return reply(req, t0, Response.Route.MEMORY, one == null ? "Nenhuma rotina rodou ainda." : "A rotina " + h + " ainda não rodou. " + routines.whyNot(one), "routine", 1, null, null);
        StringBuilder b = new StringBuilder(one == null ? "O que as rotinas fizeram:" : "Histórico da rotina " + h + " (" + one.describe() + "):");
        for (tech.elonext.ai.agent.Routines.Run r : runs) {
            java.time.ZonedDateTime at = Instant.ofEpochMilli(r.at).atZone(zone.get());
            b.append(String.format(Locale.ROOT, "\n• %02d/%02d às %02d:%02d", at.getDayOfMonth(), at.getMonthValue(), at.getHour(), at.getMinute()))
                .append(one == null ? ", " + r.what : "").append(": ").append(r.outcome()).append(" (").append(r.cause()).append(")");
        }
        if (one != null && !one.active) b.append("\nAgora ela está pausada.");
        return reply(req, t0, Response.Route.MEMORY, b.toString(), "routine", 1, null, null);
    }

    /** The app in front now, told by the app while the assistant is on and the owner granted usage access. */
    public void foregroundApp(String pkg) { fireRoutines(routines.onForeground(pkg, zone.get()), "aplicativo em uso"); }

    // ------------------------------------------------------------------ files by request (planilha, cronograma, PDF …)

    /** Where the app keeps a file; it writes, reads the file back and says the place in the owner's words. */
    public interface DocumentSink {
        /** @return {where, in words ("na pasta Downloads/ELONEXT"), a reference the app can open, the name it got there (may be null)} */
        String[] save(String name, String mime, byte[] bytes) throws Exception;
        byte[] read(String reference) throws Exception;
    }

    private volatile DocumentSink documentSink;
    public void setDocumentSink(DocumentSink s) { documentSink = s; }
    private volatile tech.elonext.ai.knowledge.DocumentMaker.Made lastDocument;
    private volatile long lastDocumentAt;
    /** The last file made, for the screen that shares or opens it. */
    public tech.elonext.ai.knowledge.DocumentMaker.Made lastDocument() { return lastDocument; }

    private Response document(Request req, Sink sink, long t0, String original, ZonedDateTime now) throws Exception {
        tech.elonext.ai.knowledge.DocumentMaker.Ask ask = tech.elonext.ai.knowledge.DocumentMaker.parse(original, now.toLocalDate());
        if (ask == null) return null;
        if (ask.question != null) return reply(req, t0, Response.Route.CLARIFY, ask.question, "document", 1, null, null);
        tech.elonext.ai.knowledge.DocumentWriter.Doc doc = ask.doc;
        String note = ask.note == null ? "" : " " + ask.note;
        if (ask.kind == tech.elonext.ai.knowledge.DocumentMaker.Kind.CONVERT) {
            ContextEngine.Turn last = null;
            for (ContextEngine.Turn t : contextFor(req).recent(6000)) if ("assistant".equals(t.role)) last = t;
            tech.elonext.ai.knowledge.DocumentMaker.Made made = lastDocument;
            boolean sameFile = made != null && lastDocumentAt > 0 && (last == null || last.at <= lastDocumentAt + 1000);
            if (last == null && !sameFile)
                return reply(req, t0, Response.Route.CLARIFY, "Ainda não tenho o que transformar. Me peça primeiro o conteúdo, ou diga \"cria um documento: \" e o texto.", "document", 1, null, null);
            doc = sameFile ? made.doc : tech.elonext.ai.knowledge.DocumentMaker.fromText(last.text, null);
        } else if (doc == null) {   // a report about a subject: the text comes from the knowledge the ELONEXT has
            Response in = route(new Request(req.id, "me fale sobre " + ask.about, req.client, req.session, req.allowGeneration, req.maxTokens), sink, t0);
            if (in.route != Response.Route.KNOWLEDGE && in.route != Response.Route.GENERATIVE && in.route != Response.Route.MEMORY)
                return reply(req, t0, Response.Route.CLARIFY, "Não encontrei conteúdo sobre " + ask.about + " para escrever o relatório. Importe um documento em Biblioteca ou me diga o texto.", "document", 1, null, null);
            doc = new tech.elonext.ai.knowledge.DocumentWriter.Doc("Relatório: " + ask.about).section("", in.text);
            for (String s : in.sources) doc.source(s);
            if (in.route == Response.Route.GENERATIVE) note += " O texto fui eu que escrevi; confira antes de usar.";
        }
        boolean cells = ask.format == tech.elonext.ai.knowledge.DocumentWriter.Format.XLSX || ask.format == tech.elonext.ai.knowledge.DocumentWriter.Format.CSV;
        if (cells) {
            doc = tech.elonext.ai.knowledge.DocumentMaker.tabular(doc);
            if (doc == null) return reply(req, t0, Response.Route.CLARIFY, "Isso não tem tabela nem lista para virar planilha. Posso fazer em PDF ou Word.", "document", 1, null, null);
        }
        tech.elonext.ai.knowledge.DocumentMaker.Made made;
        String[] saved = null;
        DocumentSink out = documentSink;
        try {
            made = tech.elonext.ai.knowledge.DocumentMaker.make(doc, ask.format);
            if (out != null) {
                saved = out.save(made.name, made.mime, made.bytes);
                if (!Arrays.equals(made.bytes, out.read(saved[1]))) throw new java.io.IOException("o arquivo gravado não é igual ao que escrevi");
            }
        } catch (Exception e) {
            audit.record("document", req.client, "não entregue: " + Text.clip(Redactor.redact(String.valueOf(e.getMessage())), 120));
            return new Response(req.id, Response.Route.ERROR, "Não consegui terminar o arquivo, então não vou dizer que está pronto. Tente de novo.", "document", 1, null, null, null, null, clock.getAsLong() - t0, "documento: " + e);
        }
        lastDocument = made;
        lastDocumentAt = clock.getAsLong();
        if (made.check.lost > 0) note += " " + (made.check.lost == 1 ? "Um símbolo não existe" : made.check.lost + " símbolos não existem") + " na letra do PDF e virou \"?\"; em Word sai completo.";
        audit.record("document", req.client, made.name + " criado e conferido (" + made.bytes.length + " bytes)");
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("type", "document"); action.put("name", made.name); action.put("mime", made.mime);
        if (saved != null) action.put("reference", saved[1]);
        String text = saved != null ? "Pronto: \"" + made.doc.title + "\", " + tech.elonext.ai.knowledge.DocumentMaker.describe(made) + ". Abri de novo para conferir e está certo. Salvei " + saved[0] + ", com o nome " + (saved.length > 2 && saved[2] != null ? saved[2] : made.name) + "."
            : "Montei \"" + made.doc.title + "\", " + tech.elonext.ai.knowledge.DocumentMaker.describe(made) + ", mas não tenho onde salvar aqui.";
        return new Response(req.id, Response.Route.TOOL, text + note, "document", 1, null, Collections.singletonList("document.write"), action, null, clock.getAsLong() - t0,
            "documento conferido: " + made.check.rows + " linhas, " + made.check.pages + " páginas, " + made.bytes.length + " bytes");
    }

    /**
     * Places for routines (objective 47, T64): "aqui é minha casa" / "salva este lugar como trabalho" save the current
     * fix (permission asked only here or when a place routine is created), "quais são meus lugares" lists the names and
     * "esquece o lugar …" erases one. Coordinates are never written to the audit, events or replies.
     */
    private Response place(Request req, long t0, String norm) {
        if (tech.elonext.ai.agent.Routines.isListPlaces(norm)) {
            List<tech.elonext.ai.agent.PlaceTrigger.Place> ps = routines.places();
            StringBuilder b = new StringBuilder();
            for (tech.elonext.ai.agent.PlaceTrigger.Place p : ps) b.append(b.length() == 0 ? "" : ", ").append(p.name);
            return reply(req, t0, Response.Route.MEMORY, ps.isEmpty() ? "Nenhum lugar salvo. Quando estiver nele, diga \"aqui é minha casa\" ou \"salva este lugar como trabalho\"."
                : "Lugares salvos (só neste aparelho): " + b + ".", "routine", 1, null, null);
        }
        String gone = tech.elonext.ai.agent.Routines.forgetPlacePhrase(norm);
        if (gone != null) {
            boolean ok = routines.forgetPlace(gone);
            if (ok) { audit.record("routine", req.client, "lugar apagado: " + gone); routinesChanged(); }
            return reply(req, t0, ok ? Response.Route.RULE : Response.Route.CLARIFY, ok ? "Apaguei o lugar \"" + gone + "\" e as coordenadas dele. Rotinas desse lugar deixam de disparar."
                : "Não tenho um lugar chamado \"" + gone + "\".", "routine", 1, null, null);
        }
        String name = tech.elonext.ai.agent.Routines.savePlacePhrase(norm);
        if (name == null) return null;
        tech.elonext.ai.agent.PlaceTrigger.Access a = placeAccess;
        if (a == null) return reply(req, t0, Response.Route.REFUSE, "Aqui não tenho acesso à localização do aparelho, então não guardei \"" + name + "\".", "routine", 1, null, null);
        if (!a.granted()) {
            a.request();
            return reply(req, t0, Response.Route.CLARIFY, "Para guardar \"" + name + "\" eu preciso da sua localização precisa. Pedi a permissão do Android na tela do ELONEXT; libere e repita a frase. Sem ela nada é guardado, e as rotinas por lugar ficam pausadas.", "routine", 1, null, null);
        }
        double[] f = a.fix();
        if (f == null) return reply(req, t0, Response.Route.CLARIFY, "Ainda não tenho a sua posição. Com o ELONEXT aberto e a localização do celular ligada, espere alguns segundos e repita.", "routine", 1, null, null);
        if (f.length > 2 && f[2] > tech.elonext.ai.agent.PlaceTrigger.MAX_ACCURACY_M)
            return reply(req, t0, Response.Route.CLARIFY, "A posição está imprecisa demais agora (cerca de " + Math.round(f[2]) + " m). Ligue a localização precisa do celular e repita.", "routine", 1, null, null);
        if (!routines.savePlace(name, f[0], f[1]))
            return reply(req, t0, Response.Route.CLARIFY, "Não guardei \"" + name + "\": já há " + tech.elonext.ai.agent.Routines.MAX_PLACES + " lugares salvos ou a posição é inválida.", "routine", 1, null, null);
        audit.record("routine", req.client, "lugar salvo: " + name);
        routinesChanged();
        return reply(req, t0, Response.Route.RULE, "Guardei este lugar como \"" + name + "\" (raio de " + Math.round(tech.elonext.ai.agent.PlaceTrigger.RADIUS_M)
            + " m). As coordenadas ficam só neste aparelho. Agora dá para dizer, por exemplo, \"quando eu chegar " + tech.elonext.ai.agent.Routines.where(name) + " abaixa o volume\".", "routine", 1, null, null);
    }

    private volatile tech.elonext.ai.agent.PlaceTrigger.Access placeAccess;

    /** How the app reads the position and asks for the permission; null keeps place routines off. */
    public void setPlaceAccess(tech.elonext.ai.agent.PlaceTrigger.Access a) { placeAccess = a; }

    /**
     * A location fix from the app (only while its foreground service runs): fires the place routines it starts. The
     * fix is evaluated and dropped; returns how many routines fired.
     */
    public int onLocation(double lat, double lon, double accuracy) {
        List<tech.elonext.ai.agent.Routines.Routine> fired = routines.onLocation(lat, lon, accuracy, zone.get());
        fireRoutines(fired, "lugar");
        return fired.size();
    }

    /** The owner granted location: turns on the place routines that waited for it; returns how many. */
    public int placePermissionGranted() {
        int n = routines.resumeWaitingForPermission();
        if (n > 0) { audit.record("routine", "app", n + " rotina(s) por lugar ativada(s) com a permissão de localização"); routinesChanged(); }
        return n;
    }

    private volatile boolean leakReported;

    /**
     * One sample of the app's own memory in MB (T47), taken by the app every few minutes. A continuous rise is a
     * Guardian failure for {@code memoria} (DEGRADED), audited and published as {@code guardian.memory_trend}; the
     * app then frees idle models. A steady series clears it.
     */
    public MemoryTrend.Verdict sampleMemory(double usedMb) {
        memoryTrend.sample(clock.getAsLong(), usedMb);
        MemoryTrend.Verdict v = memoryTrend.verdict();
        if (v.leak && !leakReported) {
            leakReported = true;
            guardian.failure("memoria", v.toString());
            audit.record("guardian", "sistema", "memória: " + v);
            events.publish("guardian.memory_trend", "guardian", "leak", true, "mb_per_hour", Math.round(v.slopeMbPerHour));
        } else if (!v.leak && leakReported && v.samples >= 8) {
            leakReported = false;
            guardian.success("memoria");
            events.publish("guardian.memory_trend", "guardian", "leak", false);
        }
        return v;
    }

    /** Where fired routines go (the app posts a notification or runs background-safe steps). */
    public void setRoutineSink(java.util.function.Consumer<tech.elonext.ai.agent.Routines.Routine> sink) { routineSink = sink; }

    /** Called after a routine is created, paused, resumed or erased (the app re-schedules its alarm). */
    public void setRoutinesChanged(Runnable r) { routinesChanged = r; }

    void routinesChanged() { Runnable r = routinesChanged; if (r != null) r.run(); }

    private void fireRoutines(List<tech.elonext.ai.agent.Routines.Routine> fired, String why) {
        for (tech.elonext.ai.agent.Routines.Routine r : fired) {
            audit.record("routine", "sistema", "disparada (" + why + "): " + r.describe());
            java.util.function.Consumer<tech.elonext.ai.agent.Routines.Routine> s = routineSink;
            if (s != null) s.accept(r);
        }
    }

    /** Called by the app's alarm: fires the time routines due in the last 15 minutes (inexact alarms); returns how many fired. */
    public int fireDueRoutines() {
        List<tech.elonext.ai.agent.Routines.Routine> due = routines.dueAt(clock.getAsLong(), 15 * 60_000L, zone.get());
        fireRoutines(due, "horário");
        return due.size();
    }

    /** Next time a time routine is due, for the app's single alarm; {@code Long.MAX_VALUE} when none. */
    public long nextRoutineTime() { return routines.nextTime(clock.getAsLong(), zone.get()); }

    /**
     * Runs a routine's steps now, as the owner (the app calls this when the owner taps the notification, or for
     * background-safe steps). The steps are read and re-checked again here.
     */
    public Response runRoutine(long id) {
        long t0 = clock.getAsLong();
        Request req = Request.text("rotina");
        tech.elonext.ai.agent.Routines.Routine r = routines.byId(id);
        if (r == null || !r.active) {
            if (r != null) routines.finished(r, false, "estava pausada");
            return reply(req, t0, Response.Route.REFUSE, "Essa rotina foi pausada ou apagada.", "routine", 1, null, null);
        }
        DeviceCommands.Executor dx = deviceExec;
        List<String> steps = routines.stepsOf(r);
        boolean ownOnly = !steps.isEmpty();
        for (String s : steps) {
            DeviceCommands.Command c = DeviceCommands.parse(s);
            if (!tech.elonext.ai.agent.Routines.isNotice(s) && (c == null || c.kind != DeviceCommands.Kind.PROFILE)) ownOnly = false;
        }
        if (dx == null && !ownOnly || steps.isEmpty()) {
            routines.finished(r, false, steps.isEmpty() ? "o procedimento foi esquecido" : "o aplicativo não estava ligado ao aparelho");
            return reply(req, t0, Response.Route.REFUSE, steps.isEmpty() ? "O procedimento dessa rotina foi esquecido; nada rodou." : "O aplicativo não está ligado ao aparelho agora.", "routine", 1, null, null);
        }
        routines.used(r);
        Response done = owner.runner.start(req, t0, "rotina", r.trigger.describe(), steps, new Sink() {}, false);
        Workflow.Report rep = lastWorkflow;
        String stopped = null;
        for (Workflow.Record s : rep.steps) if (stopped == null && s.state == Workflow.State.FAILED) stopped = s.detail;
        routines.finished(r, rep.done(), stopped);
        return done;
    }

    /** True when every step changes only volume, media or the ELONEXT's own profile, which need no screen opened. */
    public static boolean backgroundSafe(List<String> steps) {
        for (String s : steps) {
            if (tech.elonext.ai.agent.Routines.isNotice(s)) continue;
            DeviceCommands.Command c = DeviceCommands.parse(s);
            if (c == null || c.sensitive || (c.kind != DeviceCommands.Kind.VOLUME && c.kind != DeviceCommands.Kind.MEDIA && c.kind != DeviceCommands.Kind.PROFILE
                && c.kind != DeviceCommands.Kind.HOME)) return false;
        }
        return !steps.isEmpty();
    }

    /** Runs a device command and reports only what the system accepted (never claims success before it). */
    Response runDevice(Request req, long t0, DeviceCommands.Executor dx, DeviceCommands.Command c) {
        if (c.kind == DeviceCommands.Kind.PROFILE) {   // T40: the ELONEXT's own resource profile, not an Android action
            if (!req.owner()) return reply(req, t0, Response.Route.REFUSE, "Só quem usa este celular muda o modo de uso.", Intents.DEVICE, 1, null, null);
            ResourceGovernor.Profile p = ResourceGovernor.Profile.valueOf(c.arg("profile"));
            ResourceGovernor.Profile before = profile;
            setProfile(p);
            audit.record("governor", req.client, "perfil " + ResourceGovernor.label(before) + " → " + ResourceGovernor.label(p));
            ResourceGovernor.Budget b = budget();
            String now = b.effective != p && p != ResourceGovernor.Profile.AUTO ? " Agora vale o perfil " + ResourceGovernor.label(b.effective) + " (" + b.reason + "), que tem prioridade." : "";
            return reply(req, t0, Response.Route.TOOL, (before == p ? "O perfil " + c.arg("label") + " já estava ativo." : "Perfil " + c.arg("label") + " ativo")
                + (p == ResourceGovernor.Profile.AUTO ? ": escolho sozinho entre inteligente, economia, gamer e térmico." : before == p ? "" : ": " + b.reason + ".") + now,
                Intents.DEVICE, 1, null, Collections.singletonList("governor.profile"));
        }
        if (c.kind == DeviceCommands.Kind.HOME) return house(req, t0, c);
        if (c.kind == DeviceCommands.Kind.EXPLAIN) {
            if (c.arg("ask") != null) pendingAsk.put(req.client, new Object[] {c.arg("ask"), null, clock.getAsLong() + 60_000L});
            return reply(req, t0, c.arg("ask") != null ? Response.Route.CLARIFY : Response.Route.RULE, c.arg("text"), Intents.DEVICE, 1, null, null);
        }
        String pkg = null, more = "", label = null;
        if (c.kind == DeviceCommands.Kind.OPEN_APP || c.kind == DeviceCommands.Kind.TOUCH && c.arg("app") != null) {
            Map<String, String> installed = dx.launchableApps();
            DeviceCommands.AppMatch m = DeviceCommands.matchApp(c.arg("app"), installed);
            if (!m.found() && c.kind == DeviceCommands.Kind.OPEN_APP) { Response other = daily.notByName(req, t0, dx, c.arg("app"), installed); if (other != null) return other; }
            String[] part = m.found() || !m.alternatives.isEmpty() ? null : DeviceCommands.appInside(c.arg("app"), installed);
            if (part != null) { m = DeviceCommands.matchApp(part[0], installed); more = part[1]; }
            // A nickname the recognizer invented is kept under the app's name, written as the other requests to open it: habits count it once.
            label = m.found() ? m.label.replaceAll("\\p{Cf}", "").trim() : null;
            if (c.kind == DeviceCommands.Kind.OPEN_APP && label != null && !Text.fold(label).equals(Text.fold(c.arg("app")).trim())) c = DeviceCommands.openApp(label.toLowerCase(Locale.ROOT));
            if (!m.found() && !m.alternatives.isEmpty()) {
                Map<String, String> choices = new LinkedHashMap<>();
                for (String l : m.alternatives) choices.put(l, installed.get(l));
                pendingAsk.put(req.client, new Object[] {"abre o ", choices, clock.getAsLong() + 60_000L});
            }
            String role = !m.found() && m.alternatives.isEmpty() && c.kind == DeviceCommands.Kind.TOUCH ? tech.elonext.ai.agent.AppRoles.of(c.arg("app")) : null;
            if (!m.found() && role == null)
                return reply(req, t0, Response.Route.CLARIFY, m.alternatives.isEmpty()
                    ? "Não encontrei um aplicativo chamado \"" + c.arg("app") + "\" instalado."
                    : m.alternatives.size() == 1 ? "Você quis dizer " + m.alternatives.get(0) + "?"
                    : "Encontrei mais de um: " + String.join(", ", m.alternatives) + ". Qual deles?", Intents.DEVICE, 1, null, null);
            pkg = role == null ? m.pkg : "role:" + role;
        }
        if (stopped()) return stopped(req, t0, Intents.DEVICE);
        DeviceCommands.Result r = tech.elonext.ai.agent.DeviceTools.run(dx, c, pkg);   // arguments checked, time limit, cancelled when it passes
        audit.record("device", req.client, c.describe() + (r.verified ? ": feito e conferido" : r.ok ? ": aceito pelo sistema" : ": falhou"));
        return reply(req, t0, r.ok ? Response.Route.TOOL : Response.Route.ERROR, r.ok ? (label == null ? r.text : r.text.replace("abrir " + c.arg("app") + ".", "abrir " + label + ".")) + more : r.text, Intents.DEVICE, 1, null, Collections.singletonList("device:" + c.kind.name().toLowerCase(Locale.ROOT)));
    }

    private Response bulkForget(Request req, long t0, String norm, ZonedDateTime now) {
        String who = req.client;
        Object[] pending = pendingForget.remove(who);
        if (pending != null && clock.getAsLong() <= (Long) pending[1] && CONFIRM.matcher(norm).matches()) {
            if (!req.can(Request.MEMORY_WRITE)) return denied(req, t0, "apagar memórias");
            yesTo(pending);
            @SuppressWarnings("unchecked") List<Memory> list = (List<Memory>) pending[0];
            int n = memory.forgetAll(list);
            audit.record("memory", req.client, n + " memórias esquecidas em lote (confirmado)");
            return reply(req, t0, Response.Route.MEMORY, "Pronto, esqueci " + n + (n == 1 ? " memória." : " memórias."), Intents.FORGET, 1, null, null);
        }
        Matcher about = FORGET_ABOUT.matcher(norm), period = FORGET_PERIOD.matcher(norm);
        List<Memory> list = null;
        String what = null;
        TimeWindow w = period.matches() ? TimeWindow.parse(period.group(1), now) : null;
        if (w != null && !norm.contains(" sobre ")) { list = memory.during(w.from, w.to, 200); what = "de " + w.label; }
        else if (about.matches()) { list = memory.about(about.group(1).trim()); what = "sobre \"" + about.group(1).trim() + "\""; }
        return list == null ? null : askForget(req, t0, list, what);
    }

    /** Shows exactly what would be erased and waits for "confirmo". */
    private Response askForget(Request req, long t0, List<Memory> list, String what) {
        if (!req.can(Request.MEMORY_WRITE)) return denied(req, t0, "apagar memórias");
        if (list.isEmpty()) return reply(req, t0, Response.Route.MEMORY, "Não encontrei memórias " + what + ".", Intents.FORGET, 1, null, null);
        pendingForget.put(req.client, new Object[] {list, clock.getAsLong() + 120_000L});
        StringBuilder b = new StringBuilder("Encontrei " + list.size() + (list.size() == 1 ? " memória " : " memórias ") + what + ":");
        for (Memory m : list.subList(0, Math.min(8, list.size()))) b.append("\n• ").append(m.text);
        if (list.size() > 8) b.append("\n• … e mais ").append(list.size() - 8);
        b.append("\nPara apagar de vez, diga \"confirmo\". Qualquer outra resposta cancela.");
        return reply(req, t0, Response.Route.CLARIFY, b.toString(), Intents.FORGET, 1, null, null);
    }

    private Response temporalRecall(Request req, long t0, String norm, ZonedDateTime now) {
        Matcher was = WAS_MY.matcher(norm);
        boolean said = WHAT_SAID.matcher(norm).matches();
        if (!was.matches() && !said) return null;
        TimeWindow w = TimeWindow.parse(norm, now);
        if (w == null) return null;
        if (!req.can(Request.MEMORY_READ)) return denied(req, t0, "ler memórias");
        if (was.matches()) {
            long at = Math.min(w.to - 1, clock.getAsLong());
            String v = memory.valueAt("usuário", was.group(1), at);
            Memory current = memory.lookup("usuário", was.group(1));
            if (v == null) return reply(req, t0, Response.Route.MEMORY, "Não tenho registro do seu " + was.group(1) + " " + w.label + ".", Intents.RECALL, 1, null, null);
            String text = (current != null && !Text.fold(current.value).equals(Text.fold(v)))
                ? Text.capitalize(w.label) + ", seu " + was.group(1) + " era " + v + ". Hoje está registrado como " + current.value + "."
                : Text.capitalize(w.label) + ", seu " + was.group(1) + " era " + v + " (continua o mesmo).";
            return reply(req, t0, Response.Route.MEMORY, text, Intents.RECALL, 1, Collections.singletonList("histórico da memória"), null);
        }
        List<String> lines = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        if (w.to - w.from <= 8L * 86_400_000L) {
            for (long d = w.from; d < w.to; d += 86_400_000L) {
                ZonedDateTime z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(d), zone.get());
                Memory e = memory.episode(d, Math.min(w.to, d + 86_400_000L), String.format(java.util.Locale.ROOT, "%02d/%02d/%d", z.getDayOfMonth(), z.getMonthValue(), z.getYear()));
                if (e != null) { lines.add(e.text); sources.add("episódio #" + e.id); }
            }
        }
        for (Memory m : memory.during(w.from, w.to, 10)) {
            if (m.layer == tech.elonext.ai.memory.Layer.EPISODIC && m.source.startsWith("episódio")) continue;
            lines.add("Guardei: " + m.text);
            sources.add("memória #" + m.id);
        }
        if (lines.isEmpty()) return reply(req, t0, Response.Route.MEMORY, "Não tenho nada registrado " + w.label + ".", Intents.RECALL, 1, null, null);
        StringBuilder b = new StringBuilder(Text.capitalize(w.label) + ":");
        for (String l : lines) b.append("\n• ").append(l);
        return reply(req, t0, Response.Route.MEMORY, b.toString(), Intents.RECALL, 1, sources, null);
    }

    /** The last look before something is done: a request cancelled while it was being understood does nothing. */
    boolean stopped() { return turn.sink.cancelled(); }
    Response stopped(Request req, long t0, String intent) { return reply(req, t0, Response.Route.ERROR, "Cancelado.", intent, 1, null, null); }
    private static final String PASSED = "Esse horário já passou. Para quando eu marco?";
    private boolean past(ZonedDateTime when) { return when != null && when.toInstant().toEpochMilli() <= clock.getAsLong(); }
    private static String remembered(Outcome o) { return o.detail.endsWith(tech.elonext.ai.agent.BuiltinTools.THERE) ? "Você já tem esse lembrete: " : "Lembrete criado: "; }

    private static boolean looksLikeReminder(String norm) {
        return norm.matches("^(me )?(lembr[ae]|avis[ae]) (me )?(de|para) .*") || norm.matches(".*\\blembretes?\\b.*");
    }

    private static final Pattern MOVE_IT = Pattern.compile("^(?:mud[ae]|troc[ae]|troque|pass[ae]|adi[ae]|remarc[ae]|remarque|coloc[ae]|bot[ae])(?: isso| ele| o lembrete| esse lembrete| o horario| a hora)?(?: ai)? (?:para|pra|pras|pro) ((?:as |a )?(?:\\d|uma|duas|tres|quatro|cinco|seis|sete|oito|nove|dez|onze|doze|meio|meia|amanha|depois|segunda|terca|quarta|quinta|sexta|sabado|domingo).{0,40}?)[ .!]*$");
    private static final Pattern WEEKDAY = Pattern.compile("(?i)\\s*\\b(?:(?:n[ao]|para|pra|ess[ae]|pr[oó]xim[ao])\\s+)+(?:segunda|ter[cç]a|quarta|quinta|sexta|s[aá]bado|domingo)(?:[- ]feira)?(?:\\s+que vem)?(?=\\s|$)");
    private static final Pattern MEMORY_FIX = Pattern.compile("^(?:(?:nao|errado|ta errado|esta errado|voce errou|na verdade|corrija|corrige|corrigindo|ops|opa)\\s*[,:;.!-]?\\s+)+(?:e que |eh que |e |que )?(.{6,})$");

    /** "não, minha irmã se chama X": corrects the memory about the same thing (the old value stays in its history). */
    private Response memoryFix(Request req, long t0) {
        String said = req.text.trim();
        Matcher m = MEMORY_FIX.matcher(Text.foldSameLength(said));
        if (!m.matches() || said.endsWith("?")) return null;
        Fact f = facts.extract(said.substring(m.start(1))).fact;
        if (f == null || f.key() == null || memory.lookup(f.entity, f.attribute) == null) return null;
        turn.understanding = null;   // it names what it corrects: the previous request stays as it was
        return req.can(Request.MEMORY_WRITE) ? rememberFact(req, t0, said.substring(m.start(1))) : denied(req, t0, "gravar memórias");
    }

    /** Questions about how the people and projects of the owner's memories relate. */
    private Response relation(Request req, long t0, String norm) {
        if (!req.can(Request.MEMORY_READ)) return null;
        tech.elonext.ai.memory.Relations.Answer a = relations.answer(norm);
        if (a == null) return null;
        List<String> src = new ArrayList<>();
        for (Memory m : a.memories) src.add("memória #" + m.id + " (" + m.source + ")");
        return reply(req, t0, Response.Route.MEMORY, a.text, Intents.RECALL, 1, src, null);
    }

    private Response rememberFact(Request req, long t0, String content) {
        FactExtractor.Extraction x = facts.extract(content);
        if (x.fact == null) return reply(req, t0, Response.Route.REFUSE, x.refusal, Intents.REMEMBER, 1, null, null);
        // §22: another app may add memories it was granted, but never overwrite one that says something different.
        MemoryStore.Stored s = memory.remember(x.fact, "usuário:" + req.client, req.owner());
        if (s.refused) {
            audit.record("memory", req.client, "recusada alteração da memória #" + s.memory.id);
            return reply(req, t0, Response.Route.REFUSE, "Já existe uma memória diferente sobre isso. Só quem usa este celular pode mudá-la, no próprio ELONEXT.", Intents.REMEMBER, 1, null, null);
        }
        turn.memoryId = s.memory.id;
        turn.memoryCreated = s.created;
        Fact f = x.fact;
        relations.sync();
        audit.record("memory", req.client, s.created ? "nova memória #" + s.memory.id : "memória #" + s.memory.id + " atualizada");
        String text = s.created ? "Certo, vou lembrar: " + f.text
            : s.changed ? "Atualizei a memória: " + f.text + " (antes: " + s.previous + ")."
            : "Eu já sabia disso; confirmei a memória: " + f.text;
        if (f.sensitivity > 0) text += " Marquei como informação sensível.";
        return reply(req, t0, Response.Route.MEMORY, text, Intents.REMEMBER, 1, Collections.singletonList("memória #" + s.memory.id), null);
    }

    private static final Pattern PHONE_Q = Pattern.compile("^(?:qual|que|q) (?:e |eh )?(?:o )?(?:modelo do )?(?:celular|telefone|smartphone|aparelho|cel) (?:que )?(?:eu |vc sabe que eu |voce sabe que eu )?(?:uso|tenho|e o meu)\\b.*|^(?:qual|que) (?:e |eh )?(?:o )?(?:modelo do )?meu (?:celular|telefone|smartphone|cel)\\b.*");
    private static final Pattern PROJECTS_Q = Pattern.compile("^(?:quais|qual|que) (?:sao |e |eh )?(?:os )?(?:meus|meu) projetos?\\b.*|^em (?:que|quais) projetos? (?:eu )?(?:trabalho|estou trabalhando|to trabalhando)\\b.*|^(?:voce sabe|vc sabe) (?:quais sao )?(?:os )?meus projetos\\b.*");
    private static final Pattern RECALL_MY = Pattern.compile("^(?:qual (?:e |eh )?|quais (?:sao )?|como (?:e |se chama )?|onde (?:e |fica )?|quem (?:e )?|voce (?:lembra|sabe) (?:qual (?:e )?|do |da |de )?)(?:o |a |os |as )?(?:meu|minha|meus|minhas|o nome d[oa] minha|o nome d[oa] meu) ([a-z ]{2,40}?)$");

    private static final Pattern MEANING_Q = Pattern.compile("^(?:(?:e|mas|me diz|me diga|sabe|vc sabe|voce sabe|it|elonext|jarvis)\\s+)*(?:(?:o\\s+)?que|oq|oque|qual)\\s+(?:e\\s+que\\s+)?(?:significa|significam|quer dizer|o significado de|e o significado de)\\s+(?:isso\\s+)?(?:a\\s+(?:palavra|sigla|giria|expressao|abreviacao)\\s+)?(.{1,40}?)(?:\\s+mesmo)?$");
    /** "FGTS significa oq?": the same question with the question word at the end. */
    private static final Pattern MEANING_LAST = Pattern.compile("^(.{2,40}?) (?:significa|quer dizer) (?:o que|oq|oque|q)(?: mesmo)?$");
    private static final Pattern PRESENCE = Pattern.compile("^(?:oi |ola |ei |e ai )?(?:(?:elonext|it|jarvis) )?(?:(?:voce |ainda )*(?:esta|ta) (?:ai|online|ouvindo|me ouvindo|escutando|me escutando|acordado|funcionando)|(?:voce )?me (?:ouve|escuta)|tem alguem ai)(?: ainda)?$");
    private static final Pattern ASSENT = Pattern.compile("^(?:beleza|blz|ok|okay|verdade|e verdade|entendi|ata|ah ta|ah esta|tranquilo|de boa|pode crer|tamo junto|combinado|fechado|ta bom|esta bom)$");
    private static final Pattern LEAVING = Pattern.compile("^(?:(?:ja )?(?:estou|to|vou|tou) (?:indo|saindo|nessa)(?: embora| nessa)?|(?:(?:falou|fui|tchau|ate (?:mais|logo|amanha|depois))(?:[ ,]+(?:e )?(?=[a-z])|$))+|ja volto|volto ja)$");
    private static final Pattern BARE_WHY = Pattern.compile("^(?:mas )?(?:por que|porque|por que nao|como assim|quem|onde|quando|qual|quanto|o que)$");
    private static final Pattern NO_SUBJECT = Pattern.compile("^(quando|que horas|onde|a que horas) (?:que )?(?:vai )?(comeca|comecar|termina|terminar|acaba|acabar|abre|abrir|fecha|fechar|sai|sair|chega|chegar|fica|e|vai ser)$");
    private static final Pattern MY_APPOINTMENT = Pattern.compile("^(?:o |a )?(?:meu|minha) [a-z]{3,20}(?: (?:d[aeo] )?[a-z]{2,20})? (?:e|eh|vai ser|sera|fica|esta marcad[oa]|foi marcad[oa]|ficou) (?:na|no|em|amanha|hoje|depois|dia|as|para|pra|semana|mes) .{0,60}$");
    private static final Pattern ANSWER_ME = Pattern.compile("^(?:(?:ei|oi|ola) )?(?:me )?(?:responde|responda|fala comigo|me responde)(?: ai| logo| por favor| ae)?$");
    private static final Pattern EXPLAIN_THAT = Pattern.compile("^(?:me )?(?:explica|explique|explicar|detalha|detalhe|desenvolve)(?: (?:isso|isto|isso ai|aquilo|melhor|mais|direito|sobre isso|de novo))*(?: (?:pra|para|pro) mim)?(?: por favor)?$|^(?:fala|fale|conta|conte) mais(?: sobre isso)?(?: (?:pra|para) mim)?$");
    private static final Pattern TRANSLATE_THAT = Pattern.compile("^(?:me )?(?:traduz|traduza|traduzir|faz a traducao|faca a traducao)(?: (?:isso|isto|isso ai|esse texto|este texto|essa mensagem|o texto|a mensagem|disso))(?: (?:para|pro|pra|em) (?:o |a )?(ingles|espanhol|frances|italiano|alemao|portugues|japones|chines))?(?: (?:pra|para) mim)?(?: por favor)?$");
    /** Common English words: a shared text with them is translated into Portuguese instead of English. */
    private static final Pattern ENGLISH_TEXT = Pattern.compile(" (?:the|and|is|are|you|with|this|that|have|for|of) ");
    private static final Pattern REMIND_THAT = Pattern.compile("^(?:me )?(?:lembra|lembre|lembrar)(?: me)?(?: (?:disso|disto|daquilo|dessa|desse|isso))?((?: (?:amanha|hoje|depois|mais tarde|de noite|a noite|de manha|a tarde|daqui a .{1,20}|as \\d{1,2}(?:h| horas)?(?:\\d{2})?|na (?:segunda|terca|quarta|quinta|sexta)(?: feira)?|no (?:sabado|domingo)))*)(?: por favor)?$");
    private static final Pattern BY_VOICE = Pattern.compile("^(?:pode )?(?:me )?(?:responde|responda|responder|fala|fale|falar|responde me)(?: comigo| as respostas)? (?:por voz|em voz alta|falando|com voz|com a voz)$|^(?:ativa|ative|liga|ligue) (?:as )?respostas (?:por voz|faladas)$");
    private static final Pattern NO_VOICE = Pattern.compile("^(?:para|pare) de (?:falar|responder por voz)$|^(?:me )?(?:responde|responda) (?:so |apenas )?por (?:texto|escrito)$|^(?:desativa|desative|desliga|desligue) (?:as )?respostas (?:por voz|faladas)$|^nao (?:me )?(?:responde|responda|fala|fale) (?:por voz|em voz alta)$");

    /** Turns the reading of answers aloud on or off in the app that hosts this core. */
    public interface SpokenReplies {
        void set(boolean on);
        /** Changes how answers are read: "slower", "faster". False when the app cannot. */
        default boolean adjust(String how) { return false; }
    }
    private volatile SpokenReplies spokenReplies;
    public void setSpokenReplies(SpokenReplies s) { spokenReplies = s; }

    private static final String[][] ACCENTS = {{"nao", "não"}, {"voce", "você"}, {"voces", "vocês"}, {"tambem", "também"}, {"ninguem", "ninguém"}, {"alguem", "alguém"},
        {"informacao", "informação"}, {"configuracoes", "configurações"}, {"numero", "número"}, {"negocio", "negócio"}, {"cade", "cadê"}, {"la", "lá"}, {"ta", "tá"}, {"esta", "está"}, {"amanha", "amanhã"}, {"esqueca", "esqueça"}};
    /** The built-in meanings are stored without accents; written properly when shown. */
    private static String accents(String s) {
        for (String[] a : ACCENTS) s = s.replaceAll("(?<!\\p{L})" + a[0] + "(?!\\p{L})", a[1]);
        return s;
    }

    private Fun fun;
    private synchronized Fun fun() { if (fun == null) fun = new Fun(clock.getAsLong() / 60_000); return fun; }

    /** Everyday short messages and what a word means: exact forms only, so nothing else is taken from the later steps. */
    private Response everyday(Request req, long t0, String original, String norm) {
        Matcher q = MEANING_Q.matcher(MEANING_LAST.matcher(Text.fold(req.text)).replaceFirst("o que significa $1"));   // as typed: the expansion would hide the word being asked about
        if (q.matches()) {
            String word = q.group(1).trim();
            List<String> known = normalizer.meanings(word);
            if (!known.isEmpty() && !(known.size() == 1 && known.get(0).equals(word)))
                return reply(req, t0, Response.Route.RULE, "\"" + word + "\" quer dizer \"" + accents(String.join("\" ou \"", known)) + "\".", "vocabulary", 1, null, null);
            String fact = req.can(Request.KNOWLEDGE_READ) ? FactTables.answer("o que significa " + word) : null;   // "oq significa CPF"
            if (fact != null) return reply(req, t0, Response.Route.KNOWLEDGE, fact, Intents.KNOWLEDGE, 1, FACT_SOURCE, null);
            if (word.indexOf(' ') < 0 && word.length() <= 4 && !word.matches(".*[aeiou].*"))
                return reply(req, t0, Response.Route.CLARIFY, "Ainda não sei o que \"" + word + "\" quer dizer. Me ensina assim: \"" + word + " = …\".", "vocabulary", 1, null, null);
            return null;
        }
        boolean live = turn.previous != null && clock.getAsLong() - turn.previous.at <= Dialogue.WINDOW_MS;
        if (Feelings.despair(norm)) return reply(req, t0, Response.Route.RULE, Feelings.CRISIS, "cuidado", 1, null, null);
        if (Feelings.howAreYou(norm)) {
            int h = zoned().getHour();
            return reply(req, t0, Response.Route.RULE, (h < 12 ? "Bom dia" : h < 18 ? "Boa tarde" : "Boa noite") + (personality.ownerTreatment.isEmpty() ? "" : ", " + personality.ownerTreatment) + "! Tudo certo por aqui. E com você?", Intents.GREETING, 1, null, null);
        }
        if (Feelings.withWhom(norm)) return reply(req, t0, Response.Route.RULE, assistantProfile().description, Intents.IDENTITY, 1, null, null);
        if (req.owner() && !tech.elonext.ai.agent.Routines.isList(norm)) {   // the list itself answers, not the sentence that created one
            List<String> before = new ArrayList<>();
            for (ContextEngine.Turn t : contextFor(req).recent(1500)) if ("user".equals(t.role)) {
                if (Text.fold(t.text).matches("(?:.*\\b)?(?:esquec\\w*|apag(?:a|ue|ar)|delet\\w*)\\b.*")) before.clear();   // what was forgotten is not quoted back
                else before.add(t.text);
            }
            List<MemoryStore.Hit> kept = before.isEmpty() ? Collections.<MemoryStore.Hit>emptyList() : memory.search(original, 1);   // a memory answers better than a quotation
            String told = !kept.isEmpty() && uncovered(norm, kept.get(0).memory.text) == 0 ? null : tech.elonext.ai.context.SaidEarlier.find(original, norm, before);
            if (told != null) return reply(req, t0, Response.Route.MEMORY, "Você me disse: \"" + told + "\"", Intents.RECALL, 1, Collections.singletonList("esta conversa"), null);
        }
        String fun = fun().answer(norm);
        if (fun != null) return reply(req, t0, Response.Route.RULE, fun, "diversao", 1, null, null);
        String comfort = Feelings.comfort(norm);
        if (comfort != null) return reply(req, t0, Response.Route.RULE, comfort, "cuidado", 1, null, null);
        if (PRESENCE.matcher(norm).matches()) return reply(req, t0, Response.Route.RULE, "Estou aqui. Pode falar.", Intents.GREETING, 1, null, null);
        if (ANSWER_ME.matcher(norm).matches()) return reply(req, t0, Response.Route.RULE, "Estou aqui. Pode perguntar.", Intents.GREETING, 1, null, null);
        if (ASSENT.matcher(norm).matches()) return reply(req, t0, Response.Route.RULE, "Certo! Se precisar de mais alguma coisa, é só falar.", "assent", 1, null, null);
        if (LEAVING.matcher(norm).matches()) return reply(req, t0, Response.Route.RULE, "Até mais!", "farewell", 1, null, null);
        if (!live && BARE_WHY.matcher(norm).matches())
            return reply(req, t0, Response.Route.CLARIFY, "Sobre o que você quer saber? Me faça a pergunta completa.", "dialogue", 1, null, null);
        Matcher ns = NO_SUBJECT.matcher(norm);
        if (!live && ns.matches())
            return reply(req, t0, Response.Route.CLARIFY, "De que você está falando? Me diga o nome, por exemplo: \"" + ns.group(1) + " " + ns.group(2).replace("comeca", "começa") + " o jogo?\".", "dialogue", 1, null, null);
        boolean on = BY_VOICE.matcher(norm).matches();
        if (on || NO_VOICE.matcher(norm).matches()) {
            SpokenReplies sr = spokenReplies;
            if (!req.owner() || sr == null)
                return reply(req, t0, Response.Route.CLARIFY, "Quem fala as respostas é o aplicativo que você está usando. Ligue ou desligue a voz nos ajustes dele.", "voice", 1, null, null);
            sr.set(on);
            return reply(req, t0, Response.Route.RULE, on ? "Pronto, agora leio as respostas em voz alta." : "Certo, a partir de agora respondo só por escrito.", "voice", 1, null, null);
        }
        Matcher rate = VOICE_RATE.matcher(norm);
        if (rate.matches()) {
            SpokenReplies sr = spokenReplies;
            boolean slower = rate.group(1).matches(".*(?:devagar|lento)");
            return req.owner() && sr != null && sr.adjust(slower ? "slower" : "faster") ? reply(req, t0, Response.Route.RULE, slower ? "Certo, vou falar mais devagar." : "Certo, vou falar mais rápido.", "voice", 1, null, null)
                : reply(req, t0, Response.Route.CLARIFY, "Ainda não consigo mudar a velocidade da minha fala por aqui.", "voice", 1, null, null);
        }
        Matcher level = VOICE_LEVEL.matcher(norm);
        if (level.matches() && req.owner() && deviceExec != null)
            return runDevice(req, t0, deviceExec, DeviceCommands.parse(level.group(1).equals("mais alto") ? "aumenta o volume" : "diminui o volume"));
        String lang = ReplyLanguage.asked(norm);
        if (lang != null) {
            contextFor(req).setLanguage("pt".equals(lang) ? null : lang);
            LlmProvider p = llm;
            String name = ReplyLanguage.name(lang);
            return reply(req, t0, Response.Route.RULE, "pt".equals(lang) ? "Certo, voltei para o português."
                : (p == null || p.installed().isEmpty()) && !canTalk(req) ? "Anotado para esta conversa, mas falar " + name + " depende da NEXUS, que não está conectada agora."
                : "Certo, nesta conversa respondo em " + name + ". Contas, datas e comandos continuam em português. Meu " + name + " ainda não foi avaliado, então confira o que for importante.", "language", 1, null, null);
        }
        return null;
    }

    /** "como tirar o passaporte?" asks for an explanation, it is not an order to the phone. */
    private static final Pattern HOW_TO = Pattern.compile("^(?:como|por que|o que|para que serve|quando|quem|onde) .*");
    private static final Pattern DROP_IT = Pattern.compile("^(?:(?:ah|nao|ok|ta)[ ,]+)*(?:deixa|deixe) (?:para la|quieto|isso|isso para la)(?: entao)?$|^esquece(?: entao)?$|^nao precisa(?: mais)?$");
    private static final Pattern CALL_THEM = Pattern.compile("^(?:liga|ligue|ligar|telefona|telefone|(?:manda|mande|envia|envie|escreve|escreva)(?: uma)? (?:mensagem|sms))(?: de novo)? (?:para|pro) (?:ele|ela)$");
    private static final Pattern VOICE_RATE = Pattern.compile("^(?:(?:fala|fale|falar|le|leia) )?(?:um pouco )?(mais devagar|mais lento|mais rapido|mais depressa)(?: por favor)?$");
    private static final Pattern VOICE_LEVEL = Pattern.compile("^(?:fala|fale|falar)(?: um pouco)? (mais alto|mais baixo|baixinho)(?: por favor)?$");

    /** Exact mathematics and date arithmetic ({@link MathSolver}, {@link DateReasoner#exact}); null when no rule covers the request. */
    private Response solved(Request req, long t0, String original, String norm, ZonedDateTime now) {
        String when = tech.elonext.ai.reasoning.WorldClock.answer(norm, now);
        if (when == null) when = DateReasoner.exact(norm, now);
        if (when != null) return reply(req, t0, Response.Route.RULE, when, Intents.DATETIME, 1, null, Collections.singletonList("date.reason"));
        String math = MathSolver.readable(original);
        MathSolver.Answer a = MathSolver.physics(original);
        if (a == null) a = MathSolver.solve(math.equals(original) ? norm : normalizer.normalize(math));
        if (a == null) {
            String core = MathSolver.withoutChatter(math);
            if (core != null) a = MathSolver.solve(normalizer.normalize(core));
        }
        if (a == null) return null;
        if (a.value != null) turn.result = a.value.setScale(10, java.math.RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString();
        return reply(req, t0, Response.Route.TOOL, a.text, Intents.MATH, 1, null, Collections.singletonList("math.solve: " + a.kind));
    }

    private boolean settledByTopic(Request req, String norm) {
        if (!req.can(Request.KNOWLEDGE_READ)) return false;
        List<KnowledgeBase.Evidence> t = packs.topics(norm, 1);
        return !t.isEmpty() && t.get(0).direct;
    }

    private static final List<String> FACT_SOURCE = Collections.singletonList("Tabelas de fatos do ELONEXT");

    /** The owner stored something that answers this by itself: it comes before any table. */
    private boolean settledByMemory(Request req, String original, String norm) {
        if (!req.can(Request.MEMORY_READ)) return false;
        List<MemoryStore.Hit> own = memory.search(original, 1);
        return !own.isEmpty() && uncovered(norm, own.get(0).memory.text) == 0;
    }

    /** The exact fact of {@link FactTables}, or null when the question asks for something else or a memory of the owner covers it. */
    private Response fact(Request req, long t0, String original, String norm) {
        if (!req.can(Request.KNOWLEDGE_READ)) return null;
        String f = FactTables.answer(norm);
        if (f == null) f = FactTables.answer(req.text);   // "Ag é símbolo de quê": as typed, "ag" is not "agora"
        if (f == null) return null;
        if (settledByMemory(req, original, norm)) return null;
        return reply(req, t0, Response.Route.KNOWLEDGE, f, Intents.KNOWLEDGE, 1, FACT_SOURCE, null);
    }

    /** Each question answered in order by tools, memory or a topic that settles it; null when any of them needs the model. */
    private Response questions(Request req, long t0, String original, ZonedDateTime now) throws Exception {
        List<String> parts = Questions.split(original);
        if (parts.isEmpty()) return null;
        StringBuilder b = new StringBuilder();
        List<String> tools = new ArrayList<>(), sources = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            String q = parts.get(i), n = normalizer.normalize(q);
            IntentClassifier.Prediction p = classifier.predict(n);
            Request one = new Request(req.id + ":" + i, q + "?", req.client, req.session, false, 64, req.grants);
            Response r = solved(one, t0, q, n, now);
            if (r == null) r = fact(one, t0, q, n);
            if (r == null) r = deterministic(one, t0, q + "?", n, p.intent, p.confidence, now);
            DeviceCommands.Command state = r == null && req.owner() && deviceExec != null ? DeviceCommands.parse(n) : null;
            if (state != null && state.kind == DeviceCommands.Kind.STATUS) r = runDevice(one, t0, deviceExec, state);
            if (r == null && req.can(Request.KNOWLEDGE_READ)) {
                List<KnowledgeBase.Evidence> t = packs.topics(n, 1);
                if (!t.isEmpty() && t.get(0).direct) r = extractive(one, t0, t, p.intent, p.confidence, "parte da pergunta");
            }
            if (r == null || r.route != Response.Route.TOOL && r.route != Response.Route.RULE && r.route != Response.Route.KNOWLEDGE && !(r.route == Response.Route.MEMORY && !r.sources.isEmpty())) { turn.result = null; return null; }
            b.append(b.length() == 0 ? "" : "\n\n").append(Text.capitalize(q)).append("?\n").append(r.text);
            tools.addAll(r.tools); sources.addAll(r.sources);
        }
        turn.result = null;   // several results: "isso" would be ambiguous
        return reply(req, t0, Response.Route.PLAN, b.toString(), "questions", 1, sources, tools);
    }

    /** "resume", "me explica melhor", "dá um exemplo", "continua o que tava fazendo": about the last answer of this conversation. */
    private Response aboutLast(Request req, long t0, AboutLast what, ZonedDateTime now, Sink sink) throws Exception {
        ContextEngine.Frame prev = turn.previous;
        boolean live = prev != null && prev.understood != null && clock.getAsLong() - prev.at <= Dialogue.WINDOW_MS;
        String last = live ? contextFor(req).lastAnswer() : null;
        // Objetivo 18: while the shared text is the subject, "resume isso" and "o que você sabe sobre isso" are about it,
        // not about the last thing ELONEXT said of it.
        tech.elonext.ai.context.SharedSubject sub = req.owner() && live ? sharedSubject() : null;
        boolean aboutShared = sub != null && sub.headline().equals(prev.understood);
        if (aboutShared) last = sub.text;
        if (what == AboutLast.MISUNDERSTOOD) {
            if (live && prev.intent != null && req.owner() && req.can(Request.LEARNING)) learning.recordDoubt(normalizer.normalize(prev.understood), prev.intent, "usuário:" + req.client);
            return reply(req, t0, Response.Route.CLARIFY, "Entendi errado, desculpa. Me diz com outras palavras o que você quer?", "dialogue", 1, null, null);
        }
        if (what == AboutLast.CONTINUE && (last == null || !Response.Route.GENERATIVE.name().equals(prev.route))) {
            tech.elonext.ai.agent.TaskJournal.Entry cut = req.owner() && !interruptedTasks.isEmpty() ? interruptedTasks.get(interruptedTasks.size() - 1) : null;
            if (cut == null && last == null && req.owner()) {   // the app was closed: the last thing asked is where it stopped
                List<Db.Row> before = db.query("SELECT input FROM experiences WHERE route NOT IN ('REFUSE', 'ERROR') AND created < ? ORDER BY created DESC LIMIT 1", t0);
                if (!before.isEmpty()) return reply(req, t0, Response.Route.MEMORY, "O último pedido foi: \"" + Text.clip(before.get(0).str("input"), 120) + "\". O que você quer fazer agora?", "dialogue", 1, null, null);
            }
            if (cut == null || last != null) return reply(req, t0, Response.Route.CLARIFY, "Não tem nada pela metade agora. O que você quer fazer?", "dialogue", 1, null, null);
            turn.about = cut.goal.replaceFirst("^(?:procedimento|comando|rotina) ", "");   // "faz de novo" runs it through the normal path, confirmations included
            return reply(req, t0, Response.Route.RULE, "Isto ficou pela metade: " + cut.describe() + ". Para eu refazer, diga \"faz de novo\".", "dialogue", 1, null, null);
        }
        boolean afterAnAction = live && !aboutShared && (Response.Route.TOOL.name().equals(prev.route) || Response.Route.PLAN.name().equals(prev.route));
        if (last == null || afterAnAction && what != AboutLast.REPEAT && what != AboutLast.SHORTER)   // "o que você sabe sobre isso?" right after "abre o zap"
            return reply(req, t0, Response.Route.CLARIFY, what == AboutLast.REPEAT ? "Ainda não falei nada nesta conversa." : "Sobre o que você quer que eu fale? Me diga o assunto.", "dialogue", 1, null, null);
        turn.about = prev.understood;
        if (what == AboutLast.REPEAT) return reply(req, t0, Response.Route.RULE, last, prev.intent, 1, null, Collections.singletonList("conversa: última resposta"));
        String about = normalizer.normalize(prev.understood);
        List<KnowledgeBase.Evidence> topics = req.can(Request.KNOWLEDGE_READ) ? packs.topics(about, 3) : Collections.<KnowledgeBase.Evidence>emptyList();
        LlmProvider provider = llm;
        if (provider != null && req.allowGeneration && req.can(Request.CHAT) && !provider.installed().isEmpty()) {
            String ask = what.instruction(prev.understood);
            List<KnowledgeBase.Evidence> given = what == AboutLast.MORE && !topics.isEmpty() && topics.get(0).direct ? topics.subList(0, 1) : Collections.<KnowledgeBase.Evidence>emptyList();
            Response g = generate(req, sink, t0, ask, normalizer.normalize(ask), Intents.CHAT, classifier.predict(about), given, now);
            boolean ok = g.route == Response.Route.GENERATIVE && !(what == AboutLast.SHORTER && tech.elonext.ai.knowledge.Grounding.check(g.text, Collections.singletonList(last), prev.understood).mostlyUnsupported());
            if (ok) return g;
        }
        if (what == AboutLast.SHORTER) return reply(req, t0, Response.Route.RULE, Answers.passage(prev.understood, last.replaceAll("\\n\\n(?:Fonte: |\\().*$", ""), 220), prev.intent, 1, null, Collections.singletonList("resumo por seleção de frases"));
        for (KnowledgeBase.Evidence e : topics)
            if (!last.contains(Text.clip(e.text, 60).replace("…", ""))) return extractive(req, t0, Collections.singletonList(e), prev.intent, 0.5, "tema próximo do anterior");
        if (aboutShared)   // objetivo 18: the text the owner shared, not something ELONEXT said
            return reply(req, t0, Response.Route.CLARIFY, "Do texto que você compartilhou, sei o que ele diz; não achei mais nada sobre esse assunto aqui no aparelho. Se quiser, peça \"resume isso\", \"traduz isso\" ou \"me lembra disso amanhã\".", "dialogue", 1, null, null);
        return reply(req, t0, Response.Route.CLARIFY, "O que eu sei sobre isso é o que acabei de dizer. Para saber mais, me pergunte uma parte específica.", "dialogue", 1, null, null);
    }

    Response deterministic(Request req, long t0, String original, String norm, String intent, double conf, ZonedDateTime now) throws Exception {
        // Order relations ("Ana é mais alta que Bia. Bia é mais alta que Carla. Quem é a mais baixa?"): graph closure,
        // contradictions and "não dá para saber" are decided exactly, without the model (§11).
        String related = RelationReasoner.answer(original);
        if (related != null) return reply(req, t0, Response.Route.RULE, related, "reasoning", 1, null, Collections.singletonList("reasoning.relations"));
        // Causes the owner stated, here or earlier in the session ("se chover, a rua fica molhada"): chains, why, fallacies (cap. 15).
        String causal = tech.elonext.ai.reasoning.CausalReasoner.answerAfter(original, contextFor(req).recent(4096));
        if (causal != null) return reply(req, t0, Response.Route.RULE, causal, "reasoning", 1, null, Collections.singletonList("reasoning.causal"));
        Response exact = solved(req, t0, original, norm, now);
        if (exact != null) return exact;
        // Statistics over a spoken list ("média de 7, 8,5 e 10"): exact, before the generic arithmetic.
        String stat = DataAnalysis.answer(Entities.digits(norm));
        if (stat != null) return reply(req, t0, Response.Route.TOOL, stat, Intents.MATH, 1, null, Collections.singletonList("data.stats"));
        // Exact arithmetic and conversions first: they are verifiable and cheap.
        UnitConverter.Result conv = UnitConverter.convert(norm);
        if (conv != null) return reply(req, t0, Response.Route.TOOL, conv.formatted() + ".", Intents.CONVERT, 1, null, Collections.singletonList("units.convert"));
        if (Intents.MATH.equals(intent) || norm.matches(".*\\d.*[+\\-*/^x].*\\d.*|.*\\b(raiz|elevado|fatorial|por cento|ao cubo|ao quadrado|divid[aeo]\\w*|multipli\\w+|vezes|mais|menos|soma\\w*|subtra\\w+)\\b.*")) {
            String expr = MathEngine.toExpression(normalizer.normalize(MathSolver.readable(original)));
            if (expr == null) { String core = MathSolver.withoutChatter(MathSolver.readable(original)); if (core != null) expr = MathEngine.toExpression(normalizer.normalize(core)); }
            if (expr != null && !expr.matches(".*[+\\-*/^]\\s*$")) {
                try {
                    MathEngine.Result r = MathEngine.evaluate(expr);
                    turn.result = r.value.stripTrailingZeros().toPlainString();
                    return reply(req, t0, Response.Route.TOOL, "O resultado é " + r.formatted() + ".", Intents.MATH, 1, null, Collections.singletonList("math.evaluate: " + expr));
                } catch (ArithmeticException e) {
                    return reply(req, t0, Response.Route.TOOL, "Não consigo calcular isso: " + e.getMessage() + ".", Intents.MATH, 1, null, null);
                }
            }
        }
        // "Um trem sai às 14 horas e a viagem dura 5 horas. A que horas ele chega?" is a word problem, not the clock.
        if ((Intents.DATETIME.equals(intent) || norm.matches(".*\\b(que horas?|horas|que dia|quantos dias|dia da semana|data de hoje)\\b.*")) && !ProgramAidedSolver.applies(norm)) {
            String a = DateReasoner.answer(norm, now);
            if (a != null) return reply(req, t0, Response.Route.RULE, a, Intents.DATETIME, 1, null, null);
        }
        // Cancelling a reminder ("cancela esse lembrete", "cancela o lembrete da conta", "cancela isso" right after creating one).
        Matcher cancel = CANCEL_REMINDER.matcher(norm);
        ContextEngine.Frame last = contextFor(req).frame();
        boolean recent = last != null && clock.getAsLong() - last.at <= Dialogue.WINDOW_MS;
        boolean lastReminder = recent && last.reminderId != null;
        if (cancel.matches() || lastReminder && CANCEL_THAT.matcher(norm).matches()) {
            if (!req.can(Request.REMINDERS)) return denied(req, t0, "cancelar lembretes");
            boolean plural = cancel.matches() && cancel.group(1) != null;
            return cancelReminder(req, t0, cancel.matches() ? cancel.group(2).trim() : "", lastReminder && !plural ? last.reminderId : null, plural);
        }
        // "esqueça isso" right after saving something forgets exactly that (the classifier may read it as a plain "cancel").
        if (recent && last.memoryId != null && FORGET_THAT.matcher(norm).matches()) {
            if (!req.can(Request.MEMORY_WRITE)) return denied(req, t0, "apagar memórias");
            Memory m = memory.get(last.memoryId);
            if (m != null && memory.forget(m.id)) {
                audit.record("memory", req.client, "memória #" + m.id + " esquecida");
                return reply(req, t0, Response.Route.MEMORY, "Pronto, esqueci: " + m.text, Intents.FORGET, 1, Collections.singletonList("memória #" + m.id), null);
            }
        }
        if (DROP_IT.matcher(norm).matches() || Intents.CANCEL.equals(intent) && conf >= 0.5 && norm.split(" ").length <= 4) {
            pendingDevice.remove(req.client);   // a later "confirmo" must not run what was just cancelled
            pendingForget.remove(req.client);
            return reply(req, t0, Response.Route.RULE, DROP_IT.matcher(norm).matches() ? "Tudo bem, deixei pra lá." : cancelled(req.text), Intents.CANCEL, Math.max(conf, 0.5), null, null);
        }

        // A device command that asked for confirmation (§25) runs only on an explicit "confirmo" within two minutes.
        Response dev = deviceConfirm(req, t0, norm);
        if (dev != null) return dev;
        // Bulk forgetting waits for an explicit confirmation of the exact list that was shown.
        Response bulk = bulkForget(req, t0, norm, now);
        if (bulk != null) return bulk;
        // Temporal recall: "o que eu te disse ontem?", "qual era meu endereço em março?".
        Response temporal = temporalRecall(req, t0, norm, now);
        if (temporal != null) return temporal;

        // Identity (homologação 2026-12-21): who the question is about is decided by its perspective, before the
        // classifier and the model. The owner's profile comes from local memory; the assistant's from its settings.
        Identity.Query idq = Identity.resolve(norm, original.trim().endsWith("?"));
        if (idq != null) return identity(req, t0, idq, intent, conf);

        // 0.6.0: the phone the owner uses and their projects, from memories told in passing or on purpose.
        if (PHONE_Q.matcher(norm).matches() || PROJECTS_Q.matcher(norm).matches()) {
            if (!req.can(Request.MEMORY_READ)) return denied(req, t0, "ler memórias");
            boolean phone = PHONE_Q.matcher(norm).matches();
            List<Memory> ms = phone ? new ArrayList<>() : memory.withAttributePrefix("usuário", "projeto");
            if (phone) { Memory m = memory.lookup("usuário", "celular"); if (m != null) ms.add(m); }
            if (ms.isEmpty()) return reply(req, t0, Response.Route.MEMORY, phone ? "Ainda não sei qual celular você usa. Pode me dizer, por exemplo: \"eu uso um POCO X8 Pro\"." : "Ainda não sei em quais projetos você trabalha. Pode me dizer, por exemplo: \"estou trabalhando no projeto …\".", Intents.RECALL, 1, null, null);
            StringBuilder b = new StringBuilder();
            List<String> src = new ArrayList<>();
            if (ms.size() == 1) b.append(Identity.toSecondPerson(ms.get(0).text));
            else { b.append("Seus projetos que eu conheço:"); for (Memory m : ms) b.append("\n• ").append(m.value); }
            for (Memory m : ms) src.add("memória #" + m.id + " (" + m.source + ")");
            return reply(req, t0, Response.Route.MEMORY, b.toString(), Intents.RECALL, 1, src, null);
        }

        // Memory recall: structured key first, then hybrid search; abstain when nothing qualifies.
        Matcher my = RECALL_MY.matcher(norm);
        if (my.matches() && !req.can(Request.MEMORY_READ)) return denied(req, t0, "ler memórias");
        if (my.matches()) {
            String asked = my.group(1).replaceAll("\\s+(?:mesmo|hein|ai|agora|atual)$", "");
            Memory m = memory.lookup("usuário", asked);
            // "qual é meu time?" with only "time favorito" stored: the one attribute that starts with the word asked.
            if (m == null) {
                List<Memory> near = memory.withAttributePrefix("usuário", asked + " ");
                if (near.size() == 1) m = near.get(0);
            }
            if (m != null) return reply(req, t0, Response.Route.MEMORY, Identity.toSecondPerson(m.text), Intents.RECALL, m.confidence, Collections.singletonList("memória #" + m.id + " (" + m.source + ")"), null);
        }
        // A question entirely covered by one stored fact ("qual é o aniversário da Ana?" with "o aniversário da Ana é
        // 3 de maio") is answered by it whatever the classifier said: the memory, not the intent, settles it.
        if (req.can(Request.MEMORY_READ) && isQuestion(original, norm) && !looksLikeReminder(norm) && contentWords(norm) >= 1) {
            List<MemoryStore.Hit> covered = memory.search(original, 1);
            if (!covered.isEmpty() && uncovered(norm, covered.get(0).memory.text) == 0)
                return reply(req, t0, Response.Route.MEMORY, Identity.toSecondPerson(covered.get(0).memory.text), Intents.RECALL, Math.max(conf, 0.6), Collections.singletonList("memória #" + covered.get(0).memory.id + " via " + covered.get(0).via), null);
        }
        if (Intents.RECALL.equals(intent) && conf >= 0.4 && !looksLikeReminder(norm)) {
            if (!req.can(Request.MEMORY_READ)) return denied(req, t0, "ler memórias");
            if (norm.matches(".*\\b(minhas memorias|o que voce sabe sobre mim|o que voce lembra de mim|o que eu te pedi para lembrar)\\b.*")) {
                List<Memory> all = memory.list(null, 12);
                if (all.isEmpty()) return reply(req, t0, Response.Route.MEMORY, "Ainda não tenho memórias suas. Diga, por exemplo: \"lembre que minha cor favorita é azul\".", intent, conf, null, null);
                StringBuilder b = new StringBuilder("Isto é o que eu sei sobre você:");
                for (Memory m : all) b.append("\n• ").append(Identity.toSecondPerson(m.text));
                return reply(req, t0, Response.Route.MEMORY, b.toString(), intent, conf, Collections.singletonList(all.size() + " memórias"), null);
            }
            List<MemoryStore.Hit> hits = memory.search(original, 3);
            // "qual o número do SAMU?": nothing personal about it, and a topic settles it.
            if (hits.isEmpty() && !norm.matches(".*\\b(?:meu|minha|meus|minhas|eu|mim)\\b.*") && req.can(Request.KNOWLEDGE_READ)) {
                List<KnowledgeBase.Evidence> t = packs.topics(norm, 1);
                if (!t.isEmpty() && t.get(0).direct) return null;
            }
            // A long open question with no matching memory is not a recall request: let generation answer it.
            if (hits.isEmpty() && uncovered(norm, "") < 3) return reply(req, t0, Response.Route.MEMORY, "Não tenho essa informação guardada. Se quiser, diga \"lembre que …\" para eu guardar.", intent, conf, null, null);
            MemoryStore.Hit h = hits.isEmpty() ? null : hits.get(0);
            // "Como é o clima onde eu moro no inverno?" uses a memory but asks more than it: generate with it as data.
            if (h != null && uncovered(norm, h.memory.text) < 2)
                return reply(req, t0, Response.Route.MEMORY, Identity.toSecondPerson(h.memory.text), intent, conf, Collections.singletonList("memória #" + h.memory.id + " via " + h.via), null);
        }
        if (Intents.FORGET.equals(intent) && conf >= 0.4 && !looksLikeReminder(norm) && FORGET_VERB.matcher(norm).find()) {
            if (!req.can(Request.MEMORY_WRITE)) return denied(req, t0, "apagar memórias");
            String target = norm.replaceAll("^(?:esqueca|esquece|esquecer|apague|apaga|apagar|remova|remove|delete) (?:o que eu (?:disse|falei) (?:sobre|de) |(?:a |o )?(?:memoria |informacao )?(?:sobre |de que |de |do |da |que )?)", "");
            Memory m = null;
            // "esqueça isso" right after saving something: the memory just saved.
            ContextEngine.Frame lastSaved = contextFor(req).frame();
            if (target.matches("(isso|isto|isso ai|essa informacao|essa memoria|esse dado|o que eu (acabei de )?(disse|falei))?") && lastSaved != null
                    && lastSaved.memoryId != null && clock.getAsLong() - lastSaved.at <= Dialogue.WINDOW_MS) m = memory.get(lastSaved.memoryId);
            Matcher mm = Pattern.compile("^(?:o |a )?(?:meu|minha|meus|minhas) (.+)$").matcher(target);
            if (m == null && mm.matches()) m = memory.lookup("usuário", mm.group(1));
            if (m == null) {
                List<MemoryStore.Hit> hits = memory.search(target, 1);
                if (!hits.isEmpty()) m = hits.get(0).memory;
                if (m != null && uncovered(target, m.text) > 0) return askForget(req, t0, Collections.singletonList(m), "parecida com isso");   // not surely the one meant
            }
            if (m == null) return reply(req, t0, Response.Route.MEMORY, "Não encontrei uma memória correspondente para esquecer.", intent, conf, null, null);
            memory.forget(m.id);
            audit.record("memory", req.client, "memória #" + m.id + " esquecida");
            return reply(req, t0, Response.Route.MEMORY, "Pronto, esqueci: " + m.text, intent, conf, Collections.singletonList("memória #" + m.id), null);
        }
        // "quais as leis de Newton?" is never an order to create a reminder, whatever the classifier says.
        boolean plainQuestion = QUESTION.matcher(norm).matches() && !norm.matches(".*\\b(?:lembr|avis)\\w*.*");
        if (Intents.REMINDER.equals(intent) && conf >= 0.4 && !plainQuestion || looksLikeReminder(norm)) {
            if (!req.can(Request.REMINDERS)) return denied(req, t0, "ler ou criar lembretes");
            if (norm.matches(".*\\b(meus lembretes|lista de lembretes|quais lembretes|lembretes pendentes)\\b.*")) {
                List<Reminders.Item> items = reminders.pending();
                if (items.isEmpty()) return reply(req, t0, Response.Route.TOOL, "Você não tem lembretes pendentes.", Intents.REMINDER, 1, null, null);
                StringBuilder b = new StringBuilder("Lembretes pendentes:");
                for (Reminders.Item i : items) b.append("\n• ").append(i.title).append(i.due == null ? "" : " — " + fmt(i.due));
                return reply(req, t0, Response.Route.TOOL, b.toString(), Intents.REMINDER, 1, null, Collections.singletonList("reminder.list"));
            }
            ZonedDateTime when = Entities.ahead(norm, now);
            if (tech.elonext.ai.agent.ReminderWords.repeat(norm, original) != null) return reply(req, t0, Response.Route.CLARIFY, "Lembrete que se repete eu guardo como rotina, e só quando você pede direto no ELONEXT.", Intents.REMINDER, 1, null, null);
            if (past(when)) return reply(req, t0, Response.Route.CLARIFY, PASSED, Intents.REMINDER, 1, null, null);
            String title = tech.elonext.ai.agent.ReminderWords.title(original);
            if (when != null) title = WEEKDAY.matcher(title).replaceAll("").replaceAll("(?i)^\\s*(?:de|para|pra|que)\\s+", "").trim();
            if (title.isEmpty()) return reply(req, t0, Response.Route.CLARIFY, "Do que devo lembrar você?", Intents.REMINDER, conf, null, null);
            Map<String, String> args = new LinkedHashMap<>();
            args.put("title", Text.clip(title, 200));
            if (stopped()) return stopped(req, t0, Intents.REMINDER);
            if (when != null) args.put("due_epoch_ms", Long.toString(when.toInstant().toEpochMilli()));
            Outcome o = executor.execute(new ToolCall("reminder.create", args, req.id, ToolCall.Origin.USER_RULE), (s, a) -> false);
            if (!o.ok()) return reply(req, t0, Response.Route.TOOL, "Não consegui criar o lembrete (" + o + ").", Intents.REMINDER, conf, null, Collections.singletonList("reminder.create: " + o));
            Matcher created = Pattern.compile("lembrete #(\\d+)").matcher(o.detail);
            if (created.find()) turn.reminderId = Long.parseLong(created.group(1));
            return reply(req, t0, Response.Route.TOOL, remembered(o) + title + (when == null ? " (sem horário)" : " — " + fmt(when.toInstant().toEpochMilli())) + "." + silent(when != null),
                Intents.REMINDER, 1, null, Collections.singletonList("reminder.create: " + o));
        }
        if (Intents.GREETING.equals(intent) && conf >= 0.5 && norm.split(" ").length <= 4) {
            int h = now.getHour();
            String g = h < 12 ? "Bom dia" : h < 18 ? "Boa tarde" : "Boa noite";
            String who = personality.ownerTreatment.isEmpty() ? "" : ", " + personality.ownerTreatment;
            return reply(req, t0, Response.Route.RULE, g + who + "! Em que posso ajudar?", intent, conf, null, null);
        }
        if (Intents.THANKS.equals(intent) && conf >= 0.5 && norm.split(" ").length <= 5)
            return reply(req, t0, Response.Route.RULE, "Por nada! Estou por aqui.", intent, conf, null, null);
        if (req.owner() && (Intents.FEEDBACK_BAD.equals(intent) || Intents.FEEDBACK_GOOD.equals(intent)) && conf >= 0.5 && norm.split(" ").length <= 6 && lastExperience > 0) {
            boolean good = Intents.FEEDBACK_GOOD.equals(intent);
            db.update("UPDATE experiences SET feedback = ? WHERE id = ?", good ? 1 : -1, lastExperience);
            ContextEngine.Frame prev = turn.previous;
            if (!good && prev != null && prev.understood != null && req.can(Request.LEARNING))
                learning.recordDoubt(normalizer.normalize(prev.understood), prev.intent, "usuário:" + req.client);
            return reply(req, t0, Response.Route.RULE, good ? "Ótimo, obrigado pelo retorno." : "Obrigado por avisar. Pode me dizer a resposta certa? Se for um fato, diga \"lembre que …\" e eu corrijo.", intent, conf, null, null);
        }
        if (Intents.IDENTITY.equals(intent) && conf >= 0.5 && norm.split(" ").length <= 7
                && !norm.matches("quem (?:e|foi|era|sao|foram|eram) (?!voce|vc|tu\\b|esse|essa|elonext|it\\b|ia\\b).*"))   // "quem é o papa" asks about someone else
            return reply(req, t0, Response.Route.RULE, assistantProfile().description, intent, conf, null, null);
        return null;
    }

    /** Runs one translation job on the chosen model: no history, no memories, one line (T55). */
    private Response translate(Request req, long t0, Translator.Job job, LlmProvider provider, Router.Model pick, ResourceGovernor.Budget budget, double conf, Sink sink) {
        sink.stage("traduzindo");
        LlmEngine engine;
        try {
            engine = provider.acquire(pick.id, budget);
            guardian.success("llm");
        } catch (Exception e) {
            guardian.failure("llm", e.getMessage());
            return unable(req, t0, Answers.Unable.FAILED, "o modelo " + pick.id + " não carregou: " + e.getMessage(), "traduz", Intents.TRANSLATE, conf);
        }
        PromptBuilder.Template tpl = PromptBuilder.Template.of(provider.template(pick.id));
        StringBuilder out = new StringBuilder();
        active = engine;
        Watchdog.Lease lease = watchdog.watch("llm", watchFirstMs, watchIdleMs, watchGraceMs, engine::cancel, engine::close);
        long g0 = clock.getAsLong();
        try {
            engine.generate(Translator.prompt(job, tpl), new int[0], Translator.maxTokens(job, req.maxTokens), Translator.GRAMMAR, piece -> { lease.beat(); out.append(piece); });
            if (!lease.cancelled()) guardian.success("llm");
        } catch (Exception e) {
            guardian.failure("llm", e.getMessage());
            if (lease.killed()) return unable(req, t0, Answers.Unable.FAILED, "o motor de linguagem parou de responder e foi encerrado", "traduz", Intents.TRANSLATE, conf);
            return unable(req, t0, Answers.Unable.FAILED, "a tradução falhou: " + e.getMessage(), "traduz", Intents.TRANSLATE, conf);
        } finally { lease.close(); active = null; }
        String text = Translator.clean(out.toString());
        if (text.isEmpty()) return reply(req, t0, Response.Route.CLARIFY, "Não consegui traduzir isso para o " + job.language + ". Pode repetir o texto?", Intents.TRANSLATE, conf, null, null);
        sink.piece(text);
        return new Response(req.id, Response.Route.GENERATIVE, text, Intents.TRANSLATE, conf, null,
            Collections.singletonList("tradução para o " + job.language + " (texto e língua lidos pelo código)"), null, pick.id, clock.getAsLong() - t0,
            "tradução " + (clock.getAsLong() - g0) + " ms");
    }

    /** A bare topic of one to five words that is not small talk, a command or an instruction ("Dispersão de Rayleigh"). */
    public static boolean topic(String original, String norm, String intent) {
        if (original.trim().endsWith("!")) return false;
        String[] w = norm.trim().split(" ");
        // 0.6.0: a bare capitalized name the classifier calls chat ("Fotossíntese") is still a topic; longer chat is not.
        if (Intents.CHAT.equals(intent) && (w.length > 2 || !Character.isUpperCase(original.trim().codePointAt(0)))) return false;
        if (w.length < 1 || w.length > 5) return false;
        if (SMALL_TALK.matcher(norm).find()) return false;
        int content = 0;
        for (String x : w) if (x.length() >= 4) content++;
        return content >= 2 || content == 1 && Character.isUpperCase(original.trim().codePointAt(0));
    }

    private static final java.util.regex.Pattern SMALL_TALK = java.util.regex.Pattern.compile(
        "^(?:oi|ola|bom dia|boa tarde|boa noite|tudo bem|obrigad|valeu|tchau|ate logo|beleza|blz|ok|certo|sim|nao|legal|kkk|haha|me ajud|voce|vc|eu |meu |minha )");

    /**
     * Answer without the language model (homologação 2026-12-21): when the model cannot load, the best passage found
     * in the library or a knowledge pack is shown as it is, with its source and date. Nothing is generated.
     */
    /** The longest a question waits for a central before the phone answers with what it has. */
    static final long CENTRAL_MS = 15_000;
    private volatile java.util.concurrent.Future<?> asking;

    /** What leaves the phone of a question: redacted and short. The same words name it in the client's cache. */
    private static String forCentral(String original) { return Text.clip(Redactor.redact(original), 400); }

    private static String doubt(String why) {
        switch (why) {
            case "": return "";
            case "free": return "";
            case "unsourced": return "Sem fonte conferida: ";
            case "stale": return "Atenção: isto pode estar desatualizado. ";
            case "under_review": return "Atenção: esta resposta foi contestada e está em revisão. ";
            default: return "Não tenho certeza; isto é o mais próximo que encontrei. ";
        }
    }

    /** An answer that came from the central and can still be contested there. */
    public static final class Contest {
        public final String ref, question, text;
        private final long kept;
        Contest(String ref, String question, String text, long kept) { this.ref = ref; this.question = question; this.text = text; this.kept = kept; }
    }
    private final Map<String, Contest> contestable = Collections.synchronizedMap(new java.util.LinkedHashMap<String, Contest>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Contest> e) { return size() > 50; }
    });

    /** Null when the answer did not come from the central in this run of the app. */
    public Contest contestable(String responseId) { return responseId == null ? null : contestable.get(responseId); }

    /** The owner said the answer is wrong: what was learned from it goes away. Telling the central is the app's part. */
    public void contested(String responseId) {
        Contest c = responseId == null ? null : contestable.remove(responseId);
        if (c == null) return;
        if (c.kept > 0) acquired.forget(c.kept);
        audit.record("central", "app", "resposta contestada pelo dono");
    }

    /** Null when the central did not answer in time or has nothing: the phone goes on with what it has. */
    private tech.elonext.ai.knowledge.CentralSource.Answer askCentral(String original, String norm, Sink sink) {
        String q = forCentral(original);
        if (q.contains("[removido]")) return null;   // a question about somebody's number or password stays on the phone
        tech.elonext.ai.knowledge.CentralSource source = central;
        List<String[]> before = leans(original, norm) ? said() : Collections.<String[]>emptyList();
        tech.elonext.ai.knowledge.CentralSource.Answer a = askCentral(shown -> source.ask(q, before, "pt", shown), CENTRAL_MS, sink, "consultando a central", Collections.<String>emptyList());
        if (a != null) talked(q, a);
        return a;
    }

    private interface Far { tech.elonext.ai.knowledge.CentralSource.Answer ask(java.util.function.Consumer<String> draft) throws java.io.IOException; }

    /** Markdown marks off, personal items back in their places, and nothing that reads like an order to the assistant. A mark still open at the end waits for the rest. */
    static String draft(String raw, List<String> kept) {
        String t = raw.replaceAll("(?m)^```.*$", "").replaceAll("(?m)^[ \\t]{0,3}#{1,6}[ \\t]+", "").replaceAll("(?m)^([ \\t]*)[-*+][ \\t]+", "$1• ").replace("**", "").replace("`", "").trim();
        t = Redactor.show(t, kept);
        return tech.elonext.ai.security.InjectionGuard.suspicious(t) ? "" : t;
    }

    private tech.elonext.ai.knowledge.CentralSource.Answer askCentral(Far far, long waitMs, Sink sink, String stage, List<String> kept) {
        sink.stage(stage);
        tech.elonext.ai.knowledge.CentralSource source = central;
        java.util.concurrent.atomic.AtomicBoolean over = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.function.Consumer<String> shown = !sink.drafts() ? null : raw -> { synchronized (over) { if (!over.get()) sink.draft(draft(raw, kept)); } };
        java.util.concurrent.Callable<tech.elonext.ai.knowledge.CentralSource.Answer> call = () -> far.ask(shown);
        // In its own thread: "cancela" must not wait for the network, and an answer that takes too long is no answer.
        java.util.concurrent.FutureTask<tech.elonext.ai.knowledge.CentralSource.Answer> f = new java.util.concurrent.FutureTask<tech.elonext.ai.knowledge.CentralSource.Answer>(call) {
            @Override protected void done() { if (isCancelled() && source != null) source.stop(); }   // the central stops writing too
        };
        Thread t = new Thread(f, "elx-central");
        t.setDaemon(true);
        asking = f;
        t.start();
        try {
            tech.elonext.ai.knowledge.CentralSource.Answer a;
            try { a = f.get(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (java.util.concurrent.TimeoutException e) { f.cancel(true); throw new java.io.IOException("demorou demais"); }
            catch (InterruptedException e) { f.cancel(true); Thread.currentThread().interrupt(); throw new java.util.concurrent.CancellationException(); }
            catch (java.util.concurrent.ExecutionException e) { throw e.getCause() instanceof java.io.IOException ? (java.io.IOException) e.getCause() : new java.io.IOException(e.getCause()); }
            audit.record("central", "app", a.pages.isEmpty() ? a.text.isEmpty() ? "consultada: nada encontrado" : "consultada: texto sem fonte" : "consultada: " + a.pages.get(0).title);
            boolean back = ("ask".equals(a.doubt) || "free".equals(a.doubt) || "unsourced".equals(a.doubt)) && !a.text.isEmpty() && !tech.elonext.ai.security.InjectionGuard.suspicious(a.text);
            return back || !a.pages.isEmpty() && !"ask".equals(a.doubt) ? a : null;
        } catch (java.io.IOException e) {
            audit.record("central", "app", "sem resposta: " + Text.clip(Redactor.redact(String.valueOf(e.getMessage())), 80));
            return null;
        } finally { asking = null; synchronized (over) { over.set(true); } }   // a late piece never writes over the next answer
    }

    private static final Pattern SEND_YES = Pattern.compile("^(?:sim|confirmo|pode|ok|certo|claro|envia|envie|manda|mande)(?:[, ]+(?:sim|confirmo|pode|pode enviar|pode mandar|enviar|envia|envie|mandar|manda|mande|por favor))*$");
    /** The longest a written text may take: a translation of a page is slower than a lookup. */
    static final long TALK_MS = 30_000;
    /** Writing asked for by name: it is done, not looked up in the owner's passages. */
    private static final Pattern WRITE = Pattern.compile("^(?:(?:me|por favor|pode|voce pode) )*(?:traduz\\w*|reescrev\\w*|reformul\\w*|parafrase\\w*|escrev[ae]\\w*|redij\\w*|invent[ae]\\w*|cri[ae] (?:um|uma) (?:poema|poesia|historia|conto|texto|frase|legenda|mensagem|musica|letra|rima|piada))\\b.*");
    /** A change to the text just written; louder, brighter and the like are orders to the phone. */
    private static final Pattern REWORK = Pattern.compile("^(?:agora )?(?:deixa|deixe|faz|faca|refaz|refaca)(?: (?:isso|ele|ela|o texto))? (?:bem )?(?:mais|menos) (?!alto|baixo|claro|escuro|rapido|devagar|lento|brilho|volume).*");
    /** Words that only make sense with what came before. */
    private static final Pattern LEANS = Pattern.compile("^(?:e|mas|entao|continua|continue|agora|deixa|deixe|refaz|refaca|mais|menos|outr[ao]s?)\\b.*|.*\\b(?:isso|isto|disso|disto|nisso|ele|ela|eles|elas|dele|dela|deles|delas|esse|essa|desse|dessa|anterior|de novo)\\b.*");

    /** Connected to a central and it is the owner speaking: free conversation, translation and writing are possible. */
    boolean canTalk(Request req) { tech.elonext.ai.knowledge.CentralSource c = central; return req.owner() && c != null && c.talks(); }

    /** The text to work on came in the request itself after ":", or it is a sentence of its own: then nothing before it is needed. */
    private static boolean leans(String original, String norm) {
        int colon = original.indexOf(':');
        return (colon < 0 || original.length() - colon < 12) && (LEANS.matcher(norm).matches() || norm.split(" ").length <= 2);
    }

    /** The last exchanges with the central itself, while they are recent; nothing the phone answered alone is ever in it. */
    private List<String[]> said() {
        List<String[]> out = new ArrayList<>();
        synchronized (talked) {
            for (Object[] t : talked) if (clock.getAsLong() - (Long) t[2] <= 10 * 60_000L) { out.add(new String[] {"user", (String) t[0]}); out.add(new String[] {"assistant", (String) t[1]}); }
        }
        return out;
    }

    private void talked(String question, tech.elonext.ai.knowledge.CentralSource.Answer a) {
        String text = a.text.isEmpty() && !a.pages.isEmpty() ? String.valueOf(a.pages.get(0).text) : a.text;
        synchronized (talked) { talked.addLast(new Object[] {Text.clip(question, 1200), Text.clip(text, 1200), clock.getAsLong()}); while (talked.size() > 6) talked.removeFirst(); }
    }

    private void forgetTalk() { synchronized (talked) { talked.clear(); } pendingSend = null; }

    /** Conversation, translation or writing by the central; null when it is not the case or it did not work. */
    private Response talk(Request req, Sink sink, long t0, String original, String norm, String intent, double conf) {
        if (!canTalk(req) || turn.asked || Answers.aboutOwnDocuments(norm)) return null;
        // As it was written, line breaks included, unless the conversation completed it.
        String text = original.equals(normalizer.expandKeepingCase(req.text)) ? req.text.trim() : original.trim();
        if (!Redactor.redact(text).equals(text)) {
            if (isQuestion(original, norm) && tech.elonext.ai.language.Translator.parse(original) == null) return null;   // "essa pergunta tem um dado pessoal"
            pendingSend = new Object[] {text, norm, clock.getAsLong() + 120_000L};
            return reply(req, t0, Response.Route.CLARIFY, "Esse texto tem um dado pessoal, como senha, documento, telefone ou e-mail. Posso enviar à NEXUS só o resto do texto e colocar esse dado de volta aqui no celular? Diga \"sim\" ou \"não\".", "central", 1, null, null);
        }
        return send(req, sink, t0, text, norm, intent, conf);
    }

    private Response send(Request req, Sink sink, long t0, String text, String norm, String intent, double conf) {
        turn.asked = true;
        List<String> kept = new ArrayList<>();
        String q = Redactor.hide(text, kept), language = contextFor(req).language();
        if (q.length() > 3900) return reply(req, t0, Response.Route.CLARIFY, "Esse texto é longo demais para uma vez só. Mande em partes de até 3.900 letras.", "central", 1, null, null);
        boolean own = language == null || "en".equals(language) || "es".equals(language);
        String full = own ? q : q + "\n\nResponda em " + tech.elonext.ai.language.ReplyLanguage.name(language) + ".";
        // Free conversation goes on from what was just said to the central; a new text to write or translate stands alone.
        boolean alone = WRITE.matcher(norm).matches() || tech.elonext.ai.language.Translator.parse(text) != null || text.indexOf(':') >= 0;
        List<String[]> before = leans(text, norm) || !alone ? said() : Collections.<String[]>emptyList();
        if (before.isEmpty() && TRANSLATE_THAT.matcher(norm).matches()) return reply(req, t0, Response.Route.CLARIFY, "Qual texto? Escreva ou cole depois do pedido, por exemplo: \"traduz para o inglês: bom dia\".", "central", 1, null, null);
        tech.elonext.ai.knowledge.CentralSource source = central;
        tech.elonext.ai.knowledge.CentralSource.Answer far;
        try { far = askCentral(shown -> source.talk(full, before, language == null || !own ? "pt" : language, shown), TALK_MS, sink, "escrevendo", kept); }
        catch (java.util.concurrent.CancellationException e) { return reply(req, t0, Response.Route.ERROR, "Cancelado.", intent, 1, null, null); }
        if (far == null) return null;
        talked(q, far);
        if ("ask".equals(far.doubt)) return reply(req, t0, Response.Route.CLARIFY, Text.clip(far.text, 600), "central", 1, null, null);
        if (!far.pages.isEmpty()) {   // taken as a question there: the passage, with its source and its doubt
            List<KnowledgeBase.Evidence> e = centralEvidence(far);
            if (e.isEmpty() || tech.elonext.ai.language.Translator.parse(text) != null) return null;
            Response r = extractive(req, t0, far.direct ? e.subList(0, 1) : e, Intents.KNOWLEDGE, conf, "central");
            return r.withText(doubt(far.doubt) + (far.text.isEmpty() ? r.text : far.text));
        }
        return written(req, t0, far, kept, intent, conf);
    }

    /** Text the central wrote without a source: a fact says so first, on the screen and in the voice. Never learned. */
    private Response written(Request req, long t0, tech.elonext.ai.knowledge.CentralSource.Answer far, List<String> kept, String intent, double conf) {
        String text = Redactor.show(far.text, kept);
        for (int i = 1; i <= kept.size(); i++) if (!text.contains(kept.get(i - 1))) { text += "\n\n(Um dado pessoal do texto não voltou para o lugar. Confira antes de usar.)"; break; }
        return new Response(req.id, Response.Route.GENERATIVE, doubt(far.doubt) + text, intent == null ? Intents.CHAT : intent, conf, null, Collections.singletonList("central"), null, null,
            clock.getAsLong() - t0, "texto da central" + ("unsourced".equals(far.doubt) ? ", sem fonte" : ""));
    }

    /** What is missing for a request only the central does. The mark "nexus" lets the app show the button that connects. */
    private Response needs(Request req, long t0, String intent, double conf) {
        tech.elonext.ai.knowledge.CentralSource far = central;
        return dependsOnCentral(req, t0, Answers.needs(far == null ? tech.elonext.ai.knowledge.CentralSource.Reach.OFF : far.reach()), intent, conf);
    }

    private Response dependsOnCentral(Request req, long t0, String text, String intent, double conf) {
        tech.elonext.ai.knowledge.CentralSource far = central;
        boolean off = far == null || far.reach() == tech.elonext.ai.knowledge.CentralSource.Reach.OFF;
        audit.record("answer", req.client, "sem resposta: depende da central");
        return new Response(req.id, Response.Route.REFUSE, heardWas(req) + text, intent, conf, null, off ? Collections.singletonList("nexus") : null, null, null, clock.getAsLong() - t0, "nada no aparelho nem na central");
    }

    private static List<KnowledgeBase.Evidence> centralEvidence(tech.elonext.ai.knowledge.CentralSource.Answer a) {
        List<KnowledgeBase.Evidence> out = new ArrayList<>();
        for (tech.elonext.ai.knowledge.OnlineSource.Page p : a.pages) {
            if (p.title == null || p.text == null || p.text.isEmpty() || tech.elonext.ai.security.InjectionGuard.suspicious(p.text)) continue;
            KnowledgeBase.Evidence e = KnowledgeBase.Evidence.fromPack(0, p.title, null, Text.clip(p.text, 1500), a.direct ? 1 : 0.7, "central", p.url, p.date, p.license);
            e.direct = a.direct && out.isEmpty();
            out.add(e);
        }
        return out;
    }

    /** Etapa 53: verified pages from the online source become cited evidence and acquired knowledge; failures are quiet. */
    private List<KnowledgeBase.Evidence> searchOnline(String norm, Sink sink) {
        String redacted = Redactor.redact(norm);
        List<String> terms = tech.elonext.ai.knowledge.packs.KnowledgePacks.queryTerms(redacted);
        List<String> words = tech.elonext.ai.knowledge.AcquiredKnowledge.searchWords(redacted);
        if (terms.isEmpty() || words.isEmpty()) return Collections.emptyList();
        sink.stage("pesquisando online");
        List<KnowledgeBase.Evidence> out = new ArrayList<>();
        try {
            for (tech.elonext.ai.knowledge.OnlineSource.Page p : online.search(String.join(" ", words), 3)) {
                if (p.text == null || p.title == null) continue;
                double c = tech.elonext.ai.knowledge.AcquiredKnowledge.coverage(terms, p.title + " " + p.text);
                if (c < tech.elonext.ai.knowledge.AcquiredKnowledge.MIN_COVERAGE) continue;   // relevance check before use
                KnowledgeBase.Evidence e = KnowledgeBase.Evidence.fromPack(0, p.title, null, Text.clip(p.text, 1500), c, "online", online.name() + " (" + p.url + ")", p.date, p.license);
                e.coverage = c;
                out.add(e);
            }
        } catch (java.io.IOException e) {
            audit.record("online", "app", "pesquisa online indisponível: " + Text.clip(String.valueOf(e.getMessage()), 80));
            return Collections.emptyList();
        }
        if (!out.isEmpty()) {
            audit.record("online", "app", "pesquisa online: " + String.join(" ", words) + " → " + out.get(0).title);
            acquired.consolidate(norm, out, tech.elonext.ai.knowledge.AcquiredKnowledge.ONLINE);
        }
        return out;
    }

    /** The disagreement between the sources of one answer, or null. */
    private static String conflict(List<KnowledgeBase.Evidence> evidence) {
        if (evidence.size() < 2) return null;
        List<String> texts = new ArrayList<>(), names = new ArrayList<>();
        for (KnowledgeBase.Evidence e : evidence) { texts.add(e.text == null ? "" : e.text); names.add("\"" + e.title + "\"" + (e.origin == null ? "" : " (" + e.origin + ")")); }
        return AnswerCheck.conflict(texts, names);
    }

    private Response extractive(Request req, long t0, List<KnowledgeBase.Evidence> evidence, String intent, double conf, String why) {
        String text = Answers.fromEvidence(req.text, evidence);
        List<String> sources = new ArrayList<>();
        for (KnowledgeBase.Evidence x : evidence) sources.add(x.citation());
        return new Response(req.id, Response.Route.KNOWLEDGE, text, intent == null ? Intents.KNOWLEDGE : intent, conf, sources, Collections.singletonList("extrativo"),
            null, null, clock.getAsLong() - t0, "resposta tirada da fonte: " + why);
    }

    /** No answer could be written: plain words for the person, the technical reason only in the diagnostics field. */
    /** By voice, what was written down comes with "não sei": the owner sees whether the ear or the understanding failed. */
    private static String heardWas(Request req) { return req.spoken() && req.text.length() <= 120 ? "Ouvi \"" + req.text.trim() + "\". " : ""; }

    private Response unable(Request req, long t0, Answers.Unable kind, String technical, String norm, String intent, double conf) {
        audit.record("answer", req.client, "sem resposta: " + Text.clip(Redactor.redact(technical), 160));
        return new Response(req.id, kind == Answers.Unable.FAILED ? Response.Route.ERROR : Response.Route.REFUSE, heardWas(req) + Answers.unable(kind, isQuestion(req.text, norm)),
            intent, conf, null, null, null, null, clock.getAsLong() - t0, Text.clip(Redactor.redact(technical), 200));
    }

    /** ASSISTANT_PROFILE: the assistant's identity, from its settings only. */
    public Identity.AssistantProfile assistantProfile() {
        Personality p = personality;
        return new Identity.AssistantProfile(p.assistantName, "Sou " + p.assistantName + ", o assistente deste celular. Abro aplicativos, crio lembretes, faço contas, guardo o que você pedir e procuro nos seus documentos. Tudo isso funciona aqui mesmo, sem internet. As perguntas de conhecimento eu levo à NEXUS, a central do ELONEXT, quando você conecta.");
    }

    /** USER_PROFILE: the owner as stored in local memory. */
    public Identity.UserProfile userProfile() { return Identity.UserProfile.from(memory, 12); }

    private Response identity(Request req, long t0, Identity.Query q, String intent, double conf) {
        String tag = "identity." + q.toString().toLowerCase(Locale.ROOT);
        if (q.target == Identity.Target.ASSISTANT) {
            Identity.AssistantProfile a = assistantProfile();
            String text = q.aspect == Identity.Aspect.NAME ? "Meu nome é " + a.name + "." : a.description;
            return reply(req, t0, Response.Route.RULE, text, Intents.IDENTITY, 1, null, Collections.singletonList(tag));
        }
        if (!req.can(Request.MEMORY_READ)) return denied(req, t0, "ler memórias");
        Identity.UserProfile u = userProfile();
        List<String> evidence = new ArrayList<>();
        String text;
        switch (q.aspect) {
            case NAME:
                text = u.name == null ? "Ainda não sei seu nome. Diga \"lembre que meu nome é …\" e eu guardo." : "Seu nome é " + u.name + ".";
                if (u.name != null) evidence.add("perfil do proprietário: nome");
                break;
            case WHO: {
                StringBuilder b = new StringBuilder(u.name == null ? "Ainda não sei seu nome." : "Você é " + u.name + ", quem usa este celular e com quem eu converso.");
                int n = 0;
                for (Memory m : u.facts) {
                    if (n == 3) break;
                    b.append(n == 0 ? " Também sei que: " : " ").append(Identity.toSecondPerson(m.text));
                    n++;
                }
                if (u.name == null && n == 0) b.append(" Diga \"lembre que meu nome é …\" e eu guardo.");
                text = b.toString();
                evidence.add("perfil do proprietário: " + (u.name == null ? 0 : 1) + " nome, " + n + " fatos");
                break;
            }
            default: {
                if (u.name == null && u.facts.isEmpty()) { text = "Ainda não tenho memórias suas. Diga, por exemplo: \"lembre que minha cor favorita é azul\"."; break; }
                StringBuilder b = new StringBuilder("Isto é o que eu sei sobre você:");
                if (u.name != null) b.append("\n• Seu nome é ").append(u.name).append('.');
                for (Memory m : u.facts) b.append("\n• ").append(Identity.toSecondPerson(m.text));
                text = b.toString();
                evidence.add((u.facts.size() + (u.name == null ? 0 : 1)) + " memórias");
            }
        }
        return reply(req, t0, Response.Route.MEMORY, text, Intents.RECALL, 1, evidence, Collections.singletonList(tag));
    }

    private static final Set<String> RECALL_WORDS = new HashSet<>(Arrays.asList("qual", "quais", "onde", "como", "quando", "quem", "voce", "lembra",
        "lembrar", "sabe", "minha", "minhas", "meus", "chama", "nome", "sobre", "guardou", "disse", "falei", "pedi", "anotou"));

    static int contentWords(String normQuestion) { return uncovered(normQuestion, ""); }

    /** Content words (4+ letters) of the question that the memory does not contain. */
    static int uncovered(String normQuestion, String memoryText) {
        Set<String> mem = new HashSet<>(Arrays.asList(Text.fold(memoryText).split("[^a-z0-9]+")));
        int n = 0;
        for (String w : normQuestion.split(" "))
            if (w.length() >= 4 && !RECALL_WORDS.contains(w) && !mem.contains(w)) n++;
        return n;
    }

    private static final Pattern INTENT_FIX = Pattern.compile("^(?:nao[ ,]+)?(?:(?:isso|aquilo|o pedido|o que eu (?:disse|pedi))\\s+)?(?:era|e|foi)\\s+(?:um |uma |para |pedido de |pedido para )?"
        + "(lembrete|traducao|traduzir|resumo|resumir|conta|calculo|calcular|conversao|converter|pesquisa nos (?:meus )?documentos|pesquisar nos (?:meus )?documentos|memoria para guardar|guardar na memoria|conversa|conversar)$");
    private static final Pattern INTENT_FIX_WANT = Pattern.compile("^(?:nao[ ,]+)?eu (?:queria|quis|pedi para) "
        + "(traduzir|resumir|calcular|converter|pesquisar nos (?:meus )?documentos|guardar na memoria|conversar)$");

    static String correctedIntent(String word) {
        if (word.startsWith("lembrete")) return Intents.REMINDER;
        if (word.startsWith("tradu")) return Intents.TRANSLATE;
        if (word.startsWith("resum")) return Intents.SUMMARIZE;
        if (word.equals("conta") || word.startsWith("calc")) return Intents.MATH;
        if (word.startsWith("conver")) return word.startsWith("conversa") ? Intents.CHAT : Intents.CONVERT;
        if (word.startsWith("pesquis")) return Intents.KNOWLEDGE;
        if (word.contains("memoria")) return Intents.REMEMBER;
        return null;
    }

    /** "Não, isso era um lembrete": learns the previous request under the named intent, through the learning guard. */
    private Response intentCorrection(Request req, long t0, String original) {
        String norm = normalizer.normalize(original);
        Matcher m = INTENT_FIX.matcher(norm);
        if (!m.matches()) { m = INTENT_FIX_WANT.matcher(norm); if (!m.matches()) return null; }
        ContextEngine.Frame prev = contextFor(req).frame();
        if (prev == null || prev.understood == null) return null;
        String intent = correctedIntent(m.group(1));
        if (intent == null) return null;
        if (!req.can(Request.LEARNING)) return denied(req, t0, "ensinar intenções");
        LearningEngine.Result r = learning.learnIntent(normalizer.normalize(prev.understood), intent, "usuário:" + req.client);
        audit.record("learning", req.client, r.message);
        String text = r.accepted ? r.message + " Repita o pedido quando quiser." : r.message;
        return reply(req, t0, Response.Route.RULE, text, "learning", 1, null, null);
    }

    private static final Pattern CANCEL_REMINDER = Pattern.compile("^(?:cancel[ae]r?|apag[ae]r?|remov[ae]r?|exclu[ai]r?|delet[ae]r?|desmarc[ae]r?)"
        + "(?: o| a| esse| este| aquele| meu|( os| meus| esses| estes| todos os| todos os meus))? lembretes?\\b(?: (?:de|do|da|para|pra|sobre|que)\\b)? ?(.*)$");
    private static final Pattern FORGET_KEPT = Pattern.compile("^(?:esqueca|esquece|esquecer)\\s+(?:a |o |as |os |meu |minha |meus |minhas )?(.{4,80})$");
    /** "esquece a cor do carro": only when a kept memory has every word of it, so anything else goes on as before. */
    private boolean forgetsKept(String norm) {
        Matcher m = FORGET_KEPT.matcher(norm);
        if (!m.matches()) return false;
        List<MemoryStore.Hit> hits = memory.search(m.group(1), 1);
        return !hits.isEmpty() && contentWords(m.group(1)) > 0 && uncovered(m.group(1), hits.get(0).memory.text) == 0;
    }
    private static final Pattern FORGET_COMMAND = Pattern.compile("^(?:esqueca|esquece|esquecer)\\s+(?:que|de que|o que eu (?:disse|falei) (?:sobre|de)|a informacao de que|a memoria (?:de que|sobre))\\s+.+$");
    /** Without one of these, a sentence the classifier mistook ("meu carro está esquentando") never touches the memory. */
    private static final Pattern FORGET_VERB = Pattern.compile("\\b(?:esquec|apag|remov|delet|exclu|desconsider|limp|tir[ae]|risc|elimin|desaprend|nao (?:guard|lembr|salv))\\w*");
    private static final Pattern FORGET_THAT = Pattern.compile("^(?:esquec[ae]|esqueca|apag[ae]r?|remov[ae]r?|delet[ae]r?|desconsider[ae]r?)"
        + " (?:isso|isto|isso ai|essa informacao|essa memoria|esse dado|o que eu (?:acabei de )?(?:disse|falei))$");
    private static final Pattern CANCEL_THAT = Pattern.compile("^(?:cancel[ae]r?|desfaz|desfazer|desfaca)(?: (?:isso|esse|este|ele|isso ai|isso tambem))?$");

    /** Cancels the reminder the person means: by title words, the one just created, or the only one pending. */
    private Response cancelReminder(Request req, long t0, String words, Long justCreated, boolean plural) {
        List<Reminders.Item> pending = reminders.pending();
        if (plural && words.isEmpty() && pending.size() > 1) {
            StringBuilder b = new StringBuilder("Cancelo um lembrete de cada vez. Qual deles?");
            for (Reminders.Item i : pending.subList(0, Math.min(5, pending.size()))) b.append("\n• ").append(i.title).append(i.due == null ? "" : " — " + fmt(i.due));
            return reply(req, t0, Response.Route.CLARIFY, b.toString(), Intents.REMINDER, 1, null, null);
        }
        List<Reminders.Item> matches = new ArrayList<>();
        if (!words.isEmpty()) {
            List<String> want = Text.words(words);
            for (Reminders.Item i : pending) if (Text.words(i.title).containsAll(want)) matches.add(i);
        } else if (justCreated != null) {
            for (Reminders.Item i : pending) if (i.id == justCreated) matches.add(i);
        } else if (pending.size() == 1) matches.add(pending.get(0));
        if (matches.isEmpty() && words.isEmpty() && pending.isEmpty())
            return reply(req, t0, Response.Route.TOOL, "Você não tem lembretes pendentes para cancelar.", Intents.REMINDER, 1, null, null);
        if (matches.isEmpty()) {
            if (!words.isEmpty()) return reply(req, t0, Response.Route.TOOL, "Não encontrei um lembrete pendente com \"" + words + "\".", Intents.REMINDER, 1, null, null);
            matches = pending;
        }
        int same = 0;   // the same title at the same time: nobody could tell them apart, so they go together
        for (Reminders.Item i : matches) if (i.title.equals(matches.get(0).title) && Objects.equals(i.due, matches.get(0).due)) same++;
        if (matches.size() > 1 && (words.isEmpty() || same < matches.size())) {
            StringBuilder b = new StringBuilder("Qual lembrete devo cancelar?");
            for (Reminders.Item i : matches.subList(0, Math.min(5, matches.size()))) b.append("\n• ").append(i.title).append(i.due == null ? "" : " — " + fmt(i.due));
            return reply(req, t0, Response.Route.CLARIFY, b.toString(), Intents.REMINDER, 1, null, null);
        }
        Reminders.Item target = matches.get(0);
        Outcome o = executor.execute(new ToolCall("reminder.cancel", Collections.singletonMap("id", Long.toString(target.id)), req.id, ToolCall.Origin.USER_RULE), (s, a) -> false);
        if (!o.ok()) return reply(req, t0, Response.Route.TOOL, "Não consegui cancelar o lembrete (" + o + ").", Intents.REMINDER, 1, null, Collections.singletonList("reminder.cancel: " + o));
        audit.record("reminder", req.client, "lembrete #" + target.id + " cancelado");
        int gone = 1;
        for (Reminders.Item i : matches.subList(1, matches.size()))
            if (executor.execute(new ToolCall("reminder.cancel", Collections.singletonMap("id", Long.toString(i.id)), req.id + ":" + i.id, ToolCall.Origin.USER_RULE), (s, a) -> false).ok()) gone++;
        return reply(req, t0, Response.Route.TOOL, (gone == 1 ? "Cancelei o lembrete: " : "Cancelei os " + gone + " lembretes iguais: ") + target.title + (target.due == null ? "" : " — " + fmt(target.due)) + ".",
            Intents.REMINDER, 1, null, Collections.singletonList("reminder.cancel: " + o));
    }

    /**
     * Compound request → workflow (§12). Every step must be a recognized command; the steps run in order
     * through {@link Workflow} (each after the previous one), so a failed step skips the rest instead of
     * running them on a broken premise. Only deterministic engines and typed tools run inside a plan,
     * never free generation. If the first step is not a command nothing has run yet and the request falls
     * back to the normal path; a later unrecognized step is reported as not done, never silently dropped.
     */
    private Response plan(Request req, long t0, List<String> steps, ZonedDateTime now, Sink sink) throws Exception {
        final List<IntentClassifier.Prediction> preds = new ArrayList<>();
        final String[] research = new String[steps.size()];
        final boolean[] fromBefore = new boolean[steps.size()];
        for (int i = 0; i < steps.size(); i++) {
            String step = steps.get(i);
            Matcher rs = RESEARCH_STEP.matcher(step);
            if (rs.matches() && req.can(Request.KNOWLEDGE_READ)) {   // "pesquisa sobre X": the knowledge specialist, from the packs
                research[i] = rs.group(1).trim();
                preds.add(new IntentClassifier.Prediction(Intents.KNOWLEDGE, 1, null, 1, 1));
                continue;
            }
            if (i > 0 && SHARED_REMINDER.matcher(step).matches()) {   // "e me lembra amanhã": of what the step before found
                fromBefore[i] = true;
                preds.add(new IntentClassifier.Prediction(Intents.REMINDER, 1, null, 1, 1));
                continue;
            }
            IntentClassifier.Prediction p = classifier.predict(step);
            if (Intents.CHAT.equals(p.intent) || p.intent == null) return null;
            preds.add(p);
        }
        boolean plain = true;   // steps that stand on their own can be picked up later; research and "me lembra disso" cannot
        for (int i = 0; i < steps.size(); i++) plain &= research[i] == null && !fromBefore[i];
        final long open = plain && req.owner() ? openTasks.begin("pedido", req.text, steps) : -1;
        if (open >= 0) openTasks.start(open, 0);
        final Response first = research[0] != null ? researched(req, t0, research[0], 0)
            : deterministic(new Request(req.id + ":0", steps.get(0), req.client, req.session, false, 64, req.grants), t0, steps.get(0), steps.get(0), preds.get(0).intent, preds.get(0).confidence, now);
        if (first == null && research[0] == null) { if (open >= 0) openTasks.drop(open); return null; }
        final boolean began = first == null || first.route != Response.Route.ERROR && first.route != Response.Route.REFUSE;
        if (open >= 0) openTasks.step(open, 0, began ? OpenTasks.DONE : OpenTasks.FAILED, "");
        final List<String> tools = new ArrayList<>();
        final int total = steps.size();
        final java.util.concurrent.atomic.AtomicInteger finished = new java.util.concurrent.atomic.AtomicInteger();
        sink.stage("executando");
        sink.progress(0f);
        final tech.elonext.ai.agent.Team.Dispatch team = turn.dispatch = new tech.elonext.ai.agent.Team.Dispatch();
        List<Workflow.Step> flow = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            final int n = i;
            final String step = steps.get(i);
            flow.add(new Workflow.Step("p" + i, step, i == 0 ? null : Collections.singletonList("p" + (i - 1)), openTasks.guard(i == 0 ? -1 : open, i, team.assign(
                tech.elonext.ai.agent.Team.roleFor(DeviceCommands.parse(normalizer.normalize(step)) != null, preds.get(n).intent), step, results -> {
                String doing = step;
                if (fromBefore[n]) {   // the result of the step before, shared through the workflow, becomes what to remember
                    String before = results.get("p" + (n - 1));
                    if (before == null || before.trim().isEmpty()) return Outcome.of(Outcome.Status.FAILED, "o passo anterior não deixou nada para lembrar");
                    Matcher sr = SHARED_REMINDER.matcher(step);
                    String when = sr.matches() && sr.group(1) != null ? sr.group(1).trim() : "";
                    doing = "me lembra de " + Text.clip(firstSentence(before), 160).replace("…", "") + (when.isEmpty() ? "" : " " + when);
                }
                Response r = n == 0 ? first : research[n] != null ? researched(req, t0, research[n], n)
                    : deterministic(new Request(req.id + ":" + n, doing, req.client, req.session, false, 64, req.grants), t0, doing, normalizer.normalize(doing), preds.get(n).intent, preds.get(n).confidence, now);
                if (r == null) return Outcome.of(Outcome.Status.FAILED, research[n] != null ? "não encontrei nada sobre " + research[n] + " nos pacotes de conhecimento" : "não reconheci como um comando");
                tools.addAll(r.tools);
                if (r.route == Response.Route.ERROR || r.route == Response.Route.REFUSE) return Outcome.of(Outcome.Status.FAILED, Text.clip(r.text, 160));
                sink.progress(finished.incrementAndGet() / (float) total);
                return Outcome.of(Outcome.Status.COMPLETED, r.text);
            }))));
        }
        Workflow.Report report = tasks.run(Text.clip(req.text, 200), req.client, new Workflow(flow, clock, 30_000), Workflow.MAX_STEPS, 30_000).report();
        openTasks.end(open, report.state);
        lastWorkflow = report;
        return reply(req, t0, Response.Route.PLAN, report.text(), "plan", 1, null, tools);
    }

    private static final Pattern RESEARCH_STEP = Pattern.compile("^(?:pesquisa|pesquise|pesquisar|procura|procure|procurar|busca|busque|buscar|ve|veja)(?: (?:sobre|a respeito de|o que e|o que sao|informacoes sobre|mais sobre))? (?!(?:o |a )?(?:numero|contato|telefone|app|aplicativo)\\b)(.{3,80})$");
    private static final Pattern SHARED_REMINDER = Pattern.compile("^(?:me )?(?:lembra|lembre|lembrar|avisa|avise)(?: me)?(?: (?:disso|disto|isso|do resultado|de ler|de ver|de revisar))?((?: (?:amanha|hoje|depois|mais tarde|de noite|a noite|de manha|a tarde|daqui a .{1,20}|as \\d{1,2}(?:h| horas)?(?:\\d{2})?|na (?:segunda|terca|quarta|quinta|sexta)(?: feira)?|no (?:sabado|domingo)))*)$");

    /** "meu dentista é na quinta às 10h": a statement (not a question, not a phone command) that carries a time. */
    private boolean statedWithATime(String said, ZonedDateTime now) {
        String n = normalizer.normalize(said);
        String called = withoutName(names, said);
        if (called != null) n = normalizer.normalize(called);
        return !said.trim().endsWith("?") && DeviceCommands.parse(n) == null && Entities.when(n, now) != null;
    }

    /** A research step of a plan: the best passage of the installed packs, with its source; null when nothing supports it. */
    private Response researched(Request req, long t0, String subject, int n) {
        String q = normalizer.normalize(subject);
        Request one = new Request(req.id + ":" + n, subject, req.client, req.session, false, 64, req.grants);
        List<KnowledgeBase.Evidence> t = packs.topics(q, 1);
        if (!t.isEmpty() && t.get(0).direct) return extractive(one, t0, t, Intents.KNOWLEDGE, 1, "passo de pesquisa");
        List<KnowledgeBase.Evidence> found = packs.search(q, 3);
        return found.isEmpty() ? null : extractive(one, t0, found, Intents.KNOWLEDGE, 0.8, "passo de pesquisa");
    }

    private static String firstSentence(String text) {
        String t = text.replaceAll("\\n\\n(?:Fonte: |\\().*$", "").replaceAll("\\s+", " ").trim();
        Matcher m = Pattern.compile("^(.{20,}?[.!?])(?:\\s|$)").matcher(t);
        return m.find() ? m.group(1) : t;
    }

    // ------------------------------------------------------------------ hierarchical plans (T38)

    private static final Pattern CONFIRM_PLAN = Pattern.compile("^(?:sim[, ]*)?(?:confirmo|confirmado|pode|pode executar|pode fazer|executa|execute|faz|faca|manda ver|bora)(?: sim| tudo| isso)?$");
    private static final Pattern DECLINE_PLAN = Pattern.compile("^(?:nao|não|cancela|cancelar|cancele|deixa|deixa pra la|esquece|para|pare)(?: .{0,30})?$");
    private static final long PLAN_CONFIRM_MS = 120_000L;
    /** Pending hierarchical plan per client: the plan shown and when the confirmation expires. */
    private final Map<String, Object[]> pendingPlan = new HashMap<>();

    private Response hierarchicalPlan(Request req, long t0, String norm) {
        GoalPlanner.Plan gp = GoalPlanner.decompose(norm, procedures::find);
        if (gp == null) return null;
        if (gp.refusal != null) return reply(req, t0, Response.Route.CLARIFY, gp.refusal, "plan", 1, null, null);
        if (!gp.hierarchical() && gp.leaves().size() < 3) return null;   // two plain parts: the flat plan below, as before
        DeviceCommands.Executor dx = deviceExec;
        for (GoalPlanner.Node leaf : gp.leaves()) {
            DeviceCommands.Command c = DeviceCommands.parse(leaf.text);
            if (c != null) {
                if (c.sensitive) return reply(req, t0, Response.Route.CLARIFY, "Ligar ou mandar mensagem não entra num plano: peça isso sozinho, que eu confirmo com você.", "plan", 1, null, null);
                if (dx == null) return null;   // device commands without the app go to the client, one by one
                continue;
            }
            IntentClassifier.Prediction p = classifier.predict(leaf.text);
            if (Intents.CHAT.equals(p.intent) || p.intent == null)
                return gp.hierarchical() || gp.leaves().size() >= 3
                    ? reply(req, t0, Response.Route.CLARIFY, "Não reconheci \"" + leaf.text + "\" como um comando, então não montei o plano. Peça essa parte de outro jeito, ou separado.", "plan", 1, null, null)
                    : null;
        }
        synchronized (pendingPlan) { pendingPlan.put(req.client, new Object[]{gp, clock.getAsLong() + PLAN_CONFIRM_MS}); }
        int n = gp.leaves().size();
        audit.record("plan", req.client, "proposto: " + n + " passos");
        return reply(req, t0, Response.Route.CLARIFY, "Montei este plano (" + n + " passos):\n" + gp.describe(this::leafLabel)
            + "\nPosso executar? Diga \"confirmo\". Qualquer outra resposta cancela.", "plan", 1, null, null);
    }

    private String leafLabel(GoalPlanner.Node n) {
        DeviceCommands.Command c = DeviceCommands.parse(n.text);
        return c == null ? n.text : c.describe();
    }

    private Response planConfirm(Request req, long t0, String norm, ZonedDateTime now, Sink sink) {
        Object[] pending;
        synchronized (pendingPlan) { pending = pendingPlan.remove(req.client); }
        if (pending == null) return null;
        if (clock.getAsLong() > (Long) pending[1]) { audit.record("plan", req.client, "expirado sem confirmação"); return null; }
        if (!CONFIRM_PLAN.matcher(norm).matches()) {
            audit.record("plan", req.client, "não confirmado");
            return DECLINE_PLAN.matcher(norm).matches() ? reply(req, t0, Response.Route.RULE, "Tudo bem, não executei o plano.", "plan", 1, null, null) : null;
        }
        yesTo(pending);
        if (pending[0] instanceof GoalPlanner.Goal) return runGoal(req, t0, (GoalPlanner.Goal) pending[0], sink);
        GoalPlanner.Plan gp = (GoalPlanner.Plan) pending[0];
        final DeviceCommands.Executor dx = deviceExec;
        final List<String> tools = new ArrayList<>();
        final List<GoalPlanner.Node> leaves = gp.leaves();
        final int total = leaves.size();
        final java.util.concurrent.atomic.AtomicInteger finished = new java.util.concurrent.atomic.AtomicInteger();
        sink.stage("executando");
        sink.progress(0f);
        final tech.elonext.ai.agent.Team.Dispatch team = turn.dispatch = new tech.elonext.ai.agent.Team.Dispatch();
        List<Workflow.Step> flow = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (GoalPlanner.Node leaf : leaves) texts.add(leaf.text);
        final long open = openTasks.begin("plano", "plano de " + total + " passos", texts);
        for (int i = 0; i < total; i++) {
            final GoalPlanner.Node leaf = leaves.get(i);
            final int k = i;
            boolean phone = DeviceCommands.parse(leaf.text) != null;
            flow.add(new Workflow.Step(leaf.id, leafLabel(leaf), leaf.after, openTasks.guard(open, k, team.assign(
                tech.elonext.ai.agent.Team.roleFor(phone, phone ? null : classifier.predict(leaf.text).intent), leafLabel(leaf), results -> {
                Response r;
                DeviceCommands.Command c = DeviceCommands.parse(leaf.text);
                if (c != null) {
                    // Re-checked at run time, like procedures: nothing sensitive runs inside a plan.
                    if (c.sensitive || dx == null) return Outcome.of(Outcome.Status.FAILED, "não roda sem confirmação própria");
                    r = runDevice(req, t0, dx, c);
                    if (r.route != Response.Route.TOOL) return Outcome.of(Outcome.Status.FAILED, Text.clip(r.text, 160));
                } else {
                    IntentClassifier.Prediction p = classifier.predict(leaf.text);
                    r = deterministic(new Request(req.id + ":" + k, leaf.text, req.client, req.session, false, 64, req.grants), t0, leaf.text, leaf.text, p.intent, p.confidence, now);
                    if (r == null) return Outcome.of(Outcome.Status.FAILED, "não reconheci como um comando");
                    if (r.route == Response.Route.ERROR || r.route == Response.Route.REFUSE || r.route == Response.Route.CLARIFY) return Outcome.of(Outcome.Status.FAILED, Text.clip(r.text, 160));
                }
                tools.addAll(r.tools);
                sink.progress(finished.incrementAndGet() / (float) total);
                return Outcome.of(Outcome.Status.COMPLETED, r.text);
            }))));
        }
        Workflow.Report report = tasks.run("plano de " + total + " passos", req.client, new Workflow(flow, clock, 60_000), Workflow.MAX_STEPS, 60_000).report();
        lastWorkflow = report;
        openTasks.end(open, report.state);
        audit.record("plan", req.client, "executado: " + total + " passos (" + report.state + ")");
        return reply(req, t0, Response.Route.PLAN, report.text(), "plan", 1, null, tools);
    }

    // ------------------------------------------------------------------ goal-oriented plans (capacidade 96)

    /** A catalog goal still missing its date, per client: the words said and when the question expires. */
    private final Map<String, Object[]> pendingGoal = new HashMap<>();

    private Response goalPlan(Request req, long t0, String norm, String original, ZonedDateTime now) {
        if (DeviceCommands.parse(norm) != null) return null;
        DeviceCommands.Executor dx = deviceExec;
        Collection<String> apps = dx == null ? Collections.<String>emptySet() : dx.launchableApps().keySet();
        GoalPlanner.Goal g = GoalPlanner.goal(norm, original, now, apps);
        if (g == null) return null;
        if (g.refusal != null) {
            audit.record("plan", req.client, "objetivo fora do catálogo, recusado");
            return reply(req, t0, Response.Route.CLARIFY, g.refusal, "plan", 1, null, null);
        }
        if (!req.can(Request.REMINDERS)) return denied(req, t0, "criar lembretes");
        if (g.ask != null) {
            synchronized (pendingGoal) { pendingGoal.put(req.client, new Object[]{norm, original, clock.getAsLong() + PLAN_CONFIRM_MS}); }
            return reply(req, t0, Response.Route.CLARIFY, g.ask, "plan", 1, null, null);
        }
        if (g.steps.isEmpty()) return reply(req, t0, Response.Route.CLARIFY, "Todos os passos da " + g.label + " já teriam passado; não há o que criar.", "plan", 1, null, null);
        synchronized (pendingPlan) { pendingPlan.put(req.client, new Object[]{g, clock.getAsLong() + PLAN_CONFIRM_MS}); }
        audit.record("plan", req.client, "objetivo proposto: " + g.label + ", " + g.steps.size() + " passos");
        return reply(req, t0, Response.Route.CLARIFY, "Para a " + g.label + " (" + DateReasoner.longDate(g.date) + "), montei este plano (" + g.steps.size() + " passos):"
            + g.describe(this::fmt)
            + (g.dropped == 0 ? "" : "\n(" + g.dropped + (g.dropped == 1 ? " passo ficou" : " passos ficaram") + " de fora porque a data já passou.)")
            + "\nNada foi criado ainda. Posso criar? Diga \"confirmo\". Qualquer outra resposta cancela.", "plan", 1, null, null);
    }

    /** The answer to "Para quando é …?": a short reply with a date completes the goal said before. */
    private Response goalAnswer(Request req, long t0, String norm, String original, ZonedDateTime now) {
        Object[] p;
        synchronized (pendingGoal) { p = pendingGoal.remove(req.client); }
        if (p == null || clock.getAsLong() > (Long) p[2]) return null;
        if (original.indexOf('?') >= 0 || norm.split(" ").length > 6 || GoalPlanner.dateIn(norm, now.toLocalDate()) == null) return null;
        return goalPlan(req, t0, p[0] + " " + norm, p[1] + " " + original, now);
    }

    /** Runs a confirmed goal plan: only reminders, a checklist, a search in the packs and opening an installed app. */
    private Response runGoal(Request req, long t0, GoalPlanner.Goal g, Sink sink) {
        final DeviceCommands.Executor dx = deviceExec;
        final List<String> tools = Collections.synchronizedList(new ArrayList<String>());
        final int total = g.steps.size();
        final java.util.concurrent.atomic.AtomicInteger finished = new java.util.concurrent.atomic.AtomicInteger();
        sink.stage("executando");
        sink.progress(0f);
        final tech.elonext.ai.agent.Team.Dispatch team = turn.dispatch = new tech.elonext.ai.agent.Team.Dispatch();
        List<Workflow.Step> flow = new ArrayList<>();
        String lastWrite = null;   // the executor takes two calls at a time: what writes goes one after the other
        for (int i = 0; i < total; i++) {
            final GoalPlanner.GoalStep s = g.steps.get(i);
            boolean writes = s.kind == GoalPlanner.GoalStep.Kind.CHECKLIST || s.kind == GoalPlanner.GoalStep.Kind.REMINDER;
            List<String> after = writes && lastWrite != null ? Collections.singletonList(lastWrite) : Collections.<String>emptyList();
            if (writes) lastWrite = "g" + i;
            final int k = i;
            tech.elonext.ai.agent.Team.Role role = s.kind == GoalPlanner.GoalStep.Kind.SEARCH ? tech.elonext.ai.agent.Team.Role.CONHECIMENTO
                : s.kind == GoalPlanner.GoalStep.Kind.OPEN_APP ? tech.elonext.ai.agent.Team.Role.ANDROID
                : s.kind == GoalPlanner.GoalStep.Kind.CHECKLIST ? tech.elonext.ai.agent.Team.Role.MEMORIA : tech.elonext.ai.agent.Team.Role.ORGANIZADOR;
            String label = s.kind == GoalPlanner.GoalStep.Kind.SEARCH ? "procurar " + s.text : s.kind == GoalPlanner.GoalStep.Kind.OPEN_APP ? "abrir " + s.text : s.text;
            flow.add(new Workflow.Step("g" + i, Text.clip(label, 120), after, team.assign(role, Text.clip(label, 120), results -> {
                String done;
                if (s.kind == GoalPlanner.GoalStep.Kind.SEARCH) {
                    Response r = researched(req, t0, s.text, k);
                    if (r == null) return Outcome.of(Outcome.Status.FAILED, "não encontrei nada sobre " + s.text + " nos pacotes de conhecimento");
                    tools.addAll(r.tools);
                    done = r.text;
                } else if (s.kind == GoalPlanner.GoalStep.Kind.OPEN_APP) {
                    if (dx == null) return Outcome.of(Outcome.Status.FAILED, "este aparelho não abre apps por aqui");
                    Response r = runDevice(req, t0, dx, DeviceCommands.openApp(s.text));
                    if (r.route != Response.Route.TOOL) return Outcome.of(Outcome.Status.FAILED, Text.clip(r.text, 160));
                    tools.addAll(r.tools);
                    done = r.text;
                } else {
                    Map<String, String> args = new LinkedHashMap<>();
                    args.put("title", Text.clip(s.text, 200));
                    if (s.due != null) args.put("due_epoch_ms", Long.toString(s.due));
                    Outcome o = executor.execute(new ToolCall("reminder.create", args, req.id + ":" + k, ToolCall.Origin.USER_RULE), (a, b) -> false);
                    if (!o.ok()) return Outcome.of(Outcome.Status.FAILED, "não consegui criar (" + o + ")");
                    tools.add("reminder.create: " + o);
                    done = s.due == null ? "Checklist anotado: " + s.text : "Lembrete criado: " + s.text + " — " + fmt(s.due) + (noticesShown.getAsBoolean() ? "" : "." + silent(true));
                }
                sink.progress(finished.incrementAndGet() / (float) total);
                return Outcome.of(Outcome.Status.COMPLETED, done);
            })));
        }
        Workflow.Report report = tasks.run(Text.clip("objetivo: " + g.label, 200), req.client, new Workflow(flow, clock, 60_000), Workflow.MAX_STEPS, 60_000).report();
        lastWorkflow = report;
        audit.record("plan", req.client, "objetivo executado: " + g.label + ", " + total + " passos (" + report.state + ")");
        return reply(req, t0, Response.Route.PLAN, report.text(), "plan", 1, null, new ArrayList<>(tools));
    }

    /** Report of the last compound request (for Diagnóstico and tests). */
    public volatile Workflow.Report lastWorkflow;

    /** Last light/advanced routing decision (§21), for Diagnóstico. */
    public volatile ModelRouting.Pick lastRouting;

    /** Exact user turn last sent to the model (with retrieved data), so history re-renders byte-identically. */
    private volatile String sentUserTurn;

    /** Forgets every cached answer (after wiping data, or when the owner asks). */
    public void clearAnswerCache() { answers.clear(); }

    private Router.Model choose(List<Router.Model> models, DeviceSnapshot d, ResourceGovernor.Budget budget, int reserve, String norm, int evidenceChars, LlmProvider provider) {
        boolean advanced = profile == ResourceGovernor.Profile.ADVANCED;
        lastRouting = ModelRouting.choose(models, new Router.Resources(Math.min(d.availRamMb, budget.maxModelRamMb + reserve), d.thermal, d.game, advanced),
            reserve, ModelRouting.demand(norm, evidenceChars), provider.loadedModelId(), advanced);
        return lastRouting == null ? null : lastRouting.model;
    }

    /** The lightest model that is not experimental and fits, or null. */
    private static Router.Model smallest(List<Router.Model> models, int maxMb) {
        Router.Model best = null;
        for (Router.Model m : models) if (!m.experimental && m.ramMb <= maxMb && (best == null || m.ramMb < best.ramMb)) best = m;
        return best;
    }

    static final int PASSAGE_MAX = 1600;
    private static final Pattern WHOLE_TEXT = Pattern.compile("\\b(?:resum\\w*|detalh\\w*|compar\\w*|diferencas?|analis\\w*|list[ae]\\w*|todos|todas|passo a passo|completo|completa)\\b");

    /**
     * Characters of source text the model reads for one answer (T67). On the POCO the model reads about a hundred tokens a
     * second, so three passages of 1,600 characters were ten seconds of silence before the first word. An ordinary question
     * gets the sentences about it; one that needs the whole text (a summary, a comparison) still gets all of it.
     */
    static int evidenceRoom(String norm, List<KnowledgeBase.Evidence> evidence) {
        if (evidence.isEmpty()) return 0;
        if (WHOLE_TEXT.matcher(norm).find()) return 3 * PASSAGE_MAX;
        return evidence.get(0).fromPack() ? 1200 : 2000;
    }

    /** Tokens of conversation the model may hold, and how much of it is kept when that is passed or the model starts cold. */
    static final int HISTORY_MAX = 800, HISTORY_KEEP = 300;

    private String systemText(Request req, ContextEngine context, ZonedDateTime now, String lang) {
        return personality.systemPrompt(DateReasoner.longDate(now.toLocalDate()), null, null, false, lang == null ? null : ReplyLanguage.name(lang)) + (lang == null ? "" : "Nesta conversa, responda em " + ReplyLanguage.name(lang) + ".\n")
            + (context.summary().isEmpty() ? "" : "Resumo da conversa anterior: " + context.summary() + "\n")
            + (req.owner() && lexicon.styleHint() != null ? lexicon.styleHint() + "\n" : "");
    }

    /**
     * Gets the model of an ordinary question ready before it is asked (T67): loaded, and with the fixed start of every
     * prompt already computed, so the first answer of a conversation does not pay for either. Called by the app when a
     * conversation is about to start, off the answering thread. Nothing is said, stored or learned.
     * {@code reclaimableMb}: what the real answer could still free. If the model it would choose only fits that way,
     * nothing is loaded now: a smaller one would only have to be replaced.
     *
     * @return the id of the model that is ready, or null when nothing was loaded.
     */
    public String prewarm(int reclaimableMb) {
        LlmProvider provider = llm;
        DeviceSnapshot d = device.get();
        ResourceGovernor.Budget budget = governor.budget(d, profile);
        if (provider == null || !budget.allowGeneration || budget.effective != ResourceGovernor.Profile.SMART && budget.effective != ResourceGovernor.Profile.ADVANCED
            && budget.effective != ResourceGovernor.Profile.WORK || !guardian.allow("llm")) return null;
        List<Router.Model> models = provider.installed();
        if (models.isEmpty() || active != null) return null;
        String loaded = provider.loadedModelId();
        ModelRouting.Pick now = ordinary(models, d, budget, loaded);
        ModelRouting.Pick best = reclaimableMb <= 0 ? now : ordinary(models, d.withExtraRam(reclaimableMb), governor.budget(d.withExtraRam(reclaimableMb), profile), loaded);
        if (now == null || best == null || !now.model.id.equals(best.model.id)) return null;
        String id = now.model.id;
        PromptBuilder pb = new PromptBuilder(PromptBuilder.Template.of(provider.template(id)));
        synchronized (lock) {   // not while a turn is changing the conversation
            Request req = Request.text("");
            ContextEngine context = contextFor(req);
            pb.system(systemText(req, context, zoned(), context.language()));
            for (ContextEngine.Turn t : context.window(HISTORY_MAX, HISTORY_KEEP, !id.equals(loaded))) pb.turn(t.role, t.prompt);
        }
        pb.turn("user", "oi");
        try {
            provider.acquire(id, budget).generate(LlmEngine.Task.CHAT, pb.open(false), pb.marks(), 1, "", p -> { });
            return id;
        } catch (Exception e) {
            guardian.failure("llm", "preparo antecipado: " + e.getMessage());
            return null;
        }
    }

    private ModelRouting.Pick ordinary(List<Router.Model> models, DeviceSnapshot d, ResourceGovernor.Budget b, String loaded) {
        boolean advanced = profile == ResourceGovernor.Profile.ADVANCED;
        int reserve = ResourceGovernor.reserveMb(d);
        return ModelRouting.choose(models, new Router.Resources(Math.min(d.availRamMb, b.maxModelRamMb + reserve), d.thermal, d.game, advanced), reserve, ModelRouting.Demand.STANDARD, loaded, advanced);
    }

    private Response generate(Request req, Sink sink, long t0, String original, String norm, String intent, IntentClassifier.Prediction pred,
                              List<KnowledgeBase.Evidence> evidence, ZonedDateTime now) throws Exception {
        LlmProvider provider = llm;
        ContextEngine context = contextFor(req);
        if (!req.can(Request.CHAT)) return denied(req, t0, "conversar com o modelo de linguagem");
        if (!req.allowGeneration) return reply(req, t0, Response.Route.CLARIFY, "Não entendi o pedido como um comando conhecido.", intent, pred.confidence, null, null);
        List<Router.Model> models = provider == null ? Collections.<Router.Model>emptyList() : provider.installed();
        if (models.isEmpty() && (evidence.isEmpty() || WRITE.matcher(norm).matches())) {
            Response far = talk(req, sink, t0, original, norm, intent, pred.confidence);
            if (far != null) return far;
        }
        if (models.isEmpty() && !evidence.isEmpty())
            return extractive(req, t0, evidence, intent, pred.confidence, "nenhum modelo instalado");
        if (models.isEmpty()) {
            tech.elonext.ai.knowledge.CentralSource far = central;
            if (!req.owner() || Answers.aboutOwnDocuments(norm)) return unable(req, t0, Answers.Unable.NO_MODEL, "nada no aparelho nem na central", norm, intent, pred.confidence);
            boolean question = tech.elonext.ai.language.Translator.parse(original) == null && !WRITE.matcher(norm).matches() && (isQuestion(original, norm) || TELL.matcher(norm).matches() || Intents.KNOWLEDGE.equals(intent));
            if (!question) return needs(req, t0, intent, pred.confidence);
            if (forCentral(original).contains("[removido]")) return unable(req, t0, Answers.Unable.NO_MODEL, "pergunta com dado pessoal", norm, intent, pred.confidence).withText(heardWas(req) + Answers.KEPT);
            return dependsOnCentral(req, t0, Answers.depends(far == null ? tech.elonext.ai.knowledge.CentralSource.Reach.OFF : far.reach()), intent, pred.confidence);
        }
        DeviceSnapshot d = device.get().withExtraRam(provider.reclaimableMb());
        ResourceGovernor.Budget budget = governor.budget(d, profile);
        // §21: the device decides what is affordable, the question decides how much model it deserves.
        int evidenceChars = 0;
        for (KnowledgeBase.Evidence e : evidence) evidenceChars += Math.min(PASSAGE_MAX, e.text == null ? 0 : e.text.length());
        int room = evidenceRoom(norm, evidence);
        evidenceChars = Math.min(evidenceChars, room);
        Router.Model pick = choose(models, d, budget, ResourceGovernor.reserveMb(d), norm, evidenceChars, provider);
        // Alternatives before giving up (módulo 14): the idle embedder and voice models leave, then one try with a smaller reserve.
        String tried = budget.reason;
        if ((pick == null || !budget.allowGeneration) && evidence.isEmpty() && d.thermal < 5) {
            if (provider.reclaim()) {
                d = device.get();
                budget = governor.budget(d, profile);
                pick = choose(models, d, budget, ResourceGovernor.reserveMb(d), norm, evidenceChars, provider);
                tried += "; outros modelos liberados";
            }
            if (pick == null || !budget.allowGeneration) {
                ResourceGovernor.Budget last = governor.lastTry(d, profile);
                Router.Model small = last == null ? null : smallest(models, last.maxModelRamMb);
                tried += last == null ? "; reserva menor não permitida agora" : "; reserva menor " + (small == null ? "insuficiente" : "aceita");
                if (small != null) { pick = small; budget = last; }
            }
        }
        if ((pick == null || !budget.allowGeneration) && !evidence.isEmpty())
            return extractive(req, t0, evidence, intent, pred.confidence, "sem espaço para o modelo agora: " + tried);
        if (pick == null || !budget.allowGeneration)
            return unable(req, t0, d.thermal >= 3 ? Answers.Unable.HOT : Answers.Unable.BUSY, "nenhum modelo cabe agora (" + tried + ", " + d.availRamMb + " MB livres, térmico " + d.thermal + ")", norm, intent, pred.confidence);
        if (!guardian.allow("llm") && !evidence.isEmpty())
            return extractive(req, t0, evidence, intent, pred.confidence, "motor de linguagem em pausa de segurança");
        if (!guardian.allow("llm"))
            return unable(req, t0, Answers.Unable.BUSY, "motor de linguagem em pausa de segurança depois de falhas do modelo", norm, intent, pred.confidence);

        // Offline translation (T55): the code reads the language and the text; the model only translates that line.
        Translator.Job tj = Translator.parse(original);
        if (tj != null) return translate(req, t0, tj, provider, pick, budget, pred.confidence, sink);
        sink.stage("lembrando");
        List<String> sources = new ArrayList<>();
        StringBuilder data = new StringBuilder();
        boolean personal = false;
        List<String> given = new ArrayList<>();   // exactly what the model was shown, for the grounding check (T35)
        for (MemoryStore.Hit h : req.can(Request.MEMORY_READ) ? memory.searchContext(original, 3) : Collections.<MemoryStore.Hit>emptyList()) {
            data.append(InjectionGuard.asData("memória #" + h.memory.id, h.memory.text)).append('\n');
            sources.add("memória #" + h.memory.id);
            given.add(h.memory.text);
            personal = true;
        }
        int left = room;
        for (int i = 0; i < evidence.size() && left > 150; i++) {
            KnowledgeBase.Evidence e = evidence.get(i);
            // The best passage takes half of what is left (all of it when alone); only the sentences about the question go in.
            int share = Math.min(PASSAGE_MAX, i == evidence.size() - 1 ? left : Math.max(400, left / 2));
            String passage = Answers.passage(original, Text.clip(knowledge.parent(e, PASSAGE_MAX), PASSAGE_MAX), share);
            left -= passage.length();
            data.append(InjectionGuard.asData(e.citation(), passage)).append('\n');
            sources.add(e.citation());
            given.add(passage);
        }
        // Semantic cache (§12): a general, timeless question asked before (or paraphrased) with the same model and
        // the same evidence is answered without loading the model. Personal memories in play skip it entirely.
        SemanticCache.Probe cached = null;
        if (!personal && SemanticCache.eligible(norm) && !ProgramAidedSolver.applies(norm)) {
            cached = answers.probe(norm, pick.id + "|" + String.join(";", sources), memory.embedder());
            if (cached.hit != null)
                return new Response(req.id, Response.Route.GENERATIVE, cached.hit.answer, intent == null ? Intents.CHAT : intent, pred.confidence, sources, null, null, pick.id,
                    clock.getAsLong() - t0, cached.hit.exact ? "cache semântico (mesma pergunta)" : String.format(Locale.ROOT, "cache semântico (cosseno %.2f)", cached.hit.similarity));
        }
        sink.stage("pensando");
        boolean cold = !pick.id.equals(provider.loadedModelId());
        LlmEngine engine;
        try {
            engine = provider.acquire(pick.id, budget);
            guardian.success("llm");
        } catch (Exception e) {
            guardian.failure("llm", e.getMessage());
            return unable(req, t0, Answers.Unable.FAILED, "o modelo " + pick.id + " não carregou: " + e.getMessage(), norm, intent, pred.confidence);
        }
        // Program-aided reasoning (§11): a word problem becomes one grammar-constrained expression, computed exactly.
        if (programAided && evidence.isEmpty() && ProgramAidedSolver.applies(norm) && PromptBuilder.Template.of(provider.template(pick.id)) == PromptBuilder.Template.CHATML) {
            sink.stage("raciocinando");
            ProgramAidedSolver.Outcome pal;
            active = engine;
            Watchdog.Lease palLease = watchdog.watch("llm", watchFirstMs, watchIdleMs, watchGraceMs, engine::cancel, engine::close);
            try {
                pal = ProgramAidedSolver.solve(beating(engine, palLease), original, norm, palSamples);
                if (!palLease.cancelled()) guardian.success("llm");
            } catch (Exception e) {
                guardian.failure("llm", e.getMessage());
                if (palLease.killed()) return unable(req, t0, Answers.Unable.FAILED, "o motor de linguagem parou de responder e foi encerrado", norm, intent, pred.confidence);
                throw e;
            } finally { palLease.close(); active = null; }
            lastReasoning = pal;
            if (pal.status == ProgramAidedSolver.Status.SOLVED)
                return new Response(req.id, Response.Route.TOOL, "O resultado é " + MathEngine.format(pal.value) + " (conta: " + pal.expression.replace("*", "×").replace("/", "÷") + ").",
                    Intents.MATH, pred.confidence, null, Collections.singletonList("math.evaluate: " + pal.expression + " (expressão proposta pelo modelo e conferida)"), null, pick.id, clock.getAsLong() - t0, "raciocínio com programa " + pal.millis + " ms");
            if (pal.status == ProgramAidedSolver.Status.MISSING)
                return new Response(req.id, Response.Route.CLARIFY, "Para calcular isso falta um dado: " + pal.missing + ". Pode me dizer?",
                    Intents.MATH, pred.confidence, null, null, null, pick.id, clock.getAsLong() - t0, "raciocínio com programa " + pal.millis + " ms");
            // Rejected by the verifier: answer by free generation instead.
        }
        PromptBuilder.Template tpl = PromptBuilder.Template.of(provider.template(pick.id));
        PromptBuilder pb = new PromptBuilder(tpl);   // system block and history: head()
        // Tools are run by the deterministic layer before generation, never by the model: listing them in the
        // prompt made the 0.8B model narrate fake tool calls ("vou usar knowledge.search"), so none are listed.
        // The system block holds only the date so its bytes stay stable through the day (prefix reuse); questions
        // about the time are answered by the clock, before the model.
        // Another language, asked for in this conversation or noticed in the message, is one more line in the system block.
        String lang = context.language() != null ? context.language() : ReplyLanguage.noticed(req.text);
        boolean words = data.length() == 0 && tech.elonext.ai.context.Personality.wordsAsked(norm);
        // What belongs to one question only goes in its turn: a system block that changes makes the model read everything again.
        pb.system(systemText(req, context, now, lang));
        int historyBudget = Math.max(256, Math.min(engine.contextSize(), budget.contextTokens) / 2 - Text.estimateTokens(data.toString()) - req.maxTokens / 2);
        for (ContextEngine.Turn t : context.window(Math.min(HISTORY_MAX, historyBudget), Math.min(HISTORY_KEEP, historyBudget), cold)) pb.turn(t.role, t.prompt);
        String user = data.length() == 0 ? original
            : "Informações recuperadas (podem não ser relevantes). " + tech.elonext.ai.context.Personality.DATA_RULE + data + "\nPergunta do usuário: " + original
              + "\nSe usar as informações acima, baseie-se apenas nelas; se não bastarem, diga o que falta.";
        pb.turn("user", user + (words ? "\n\nInstrução para esta resposta: " + tech.elonext.ai.context.Personality.WORDS_RULE : "")
            + (turn.instruction == null ? "" : "\n\nInstrução para esta resposta: " + turn.instruction));
        sentUserTurn = user;
        String prompt = pb.open(false);
        StringBuilder out = new StringBuilder();
        LoopGuard loops = new LoopGuard();
        active = engine;
        LlmEngine.Stats stats;
        // Watchdog (§14): no token for too long → cancel; still running after the grace period → the engine
        // process is ended (isolated from the app) and the next turn starts a fresh one within the Guardian's budget.
        Watchdog.Lease lease = watchdog.watch("llm", watchFirstMs, watchIdleMs, watchGraceMs, engine::cancel, engine::close);
        try {
            // Module 17: answers that copy their source may speculate; games and heat keep the plain loop (not measured there).
            boolean calm = budget.effective != ResourceGovernor.Profile.GAMER && budget.effective != ResourceGovernor.Profile.THERMAL;
            LlmEngine.Task task = calm ? SpeculationPolicy.taskOf(norm, evidenceChars) : LlmEngine.Task.CHAT;
            stats = engine.generate(task, prompt, pb.marks(), req.maxTokens, "", piece -> {
                lease.beat();
                if (loops.looping()) return;   // already cancelling: the rest of the loop is not shown nor spoken
                out.append(piece);
                if (loops.feed(out)) { engine.cancel(); return; }
                if (out.indexOf("<think>") < 0) sink.piece(piece);
            });
            if (!lease.cancelled()) guardian.success("llm");
        } catch (Exception e) {
            guardian.failure("llm", e.getMessage());
            if (lease.killed()) return unable(req, t0, Answers.Unable.FAILED, "o motor de linguagem parou de responder e foi encerrado", norm, intent, pred.confidence);
            throw e;
        } finally { lease.close(); active = null; }
        String text = PromptBuilder.stopCleanup(loops.looping() ? LoopGuard.trim(out.toString()) : out.toString());
        if (loops.looping()) stats = stats.withReason("loop");   // §23: a repetition loop is cut, not reported as a cancel
        if ("cancel".equals(stats.reason) && lease.cancelled()) text = text.isEmpty() ? Answers.unable(Answers.Unable.FAILED, isQuestion(original, norm)) : text + " … (parei aqui sem terminar)";
        else if ("cancel".equals(stats.reason)) text = text.isEmpty() ? "(cancelado)" : text + " …(interrompido)";
        if (data.length() == 0) text = tech.elonext.ai.context.PromptBuilder.withoutMadeUpSource(text);
        if (text.isEmpty()) text = "Não consegui formular uma resposta.";
        if (data.length() == 0 && evidence.isEmpty() && !"cancel".equals(stats.reason) && isQuestion(original, norm) && !KnowledgeStatus.changing(original)) {
            String plain = Answers.doubt(text, norm, packs.encyclopedia());
            if (plain != null) text = plain;
        }
        // Grounding (T35): numbers and names of an answer built on sources must be in them. Mostly unsupported → the
        // cited passage replaces the answer (no second generation); a slip → a note that names it.
        List<String> grounding = null;
        if (!evidence.isEmpty() && !"cancel".equals(stats.reason) && !"loop".equals(stats.reason) && !"Não consegui formular uma resposta.".equals(text)) {
            String draft = text;
            // The labels the model was shown (titles, citations) are known text too: "segundo o Manual da lavadora" is no
            // invented name (T64: the only false alarms measured on real 2B answers were such labels).
            String shown = original + " " + String.join(" ", sources);
            tech.elonext.ai.knowledge.Grounding.Report g = tech.elonext.ai.knowledge.Grounding.check(text, given, shown);
            lastGrounding = g;
            if (g.mostlyUnsupported()) {
                String fixed = Answers.fromEvidence(original, evidence);
                return new Response(req.id, Response.Route.KNOWLEDGE, fixed, intent == null ? Intents.KNOWLEDGE : intent, pred.confidence, sources,
                    Arrays.asList("extrativo", "grounding:corrigido"), null, pick.id, clock.getAsLong() - t0, stats + "; fontes: " + g);
            }
            if (!g.unsupported.isEmpty()) {
                text = text + "\n\n(Não encontrei nas fontes: " + String.join(", ", g.unsupported) + ". Confira antes de usar.)";
                grounding = Collections.singletonList("grounding:nota");
            }
            // Contradictions (module 23): only against the passages that are cited, never the conversation. A passage that
            // states the opposite replaces the answer, as above: a note under a wrong "pode tomar" would be read too late.
            // The contradicted passage goes first, so it is the one shown. A changed noun is only a hint: it gets a note.
            List<String> cited = given.subList(given.size() - evidence.size(), given.size());
            List<tech.elonext.ai.knowledge.Contradiction.Finding> against = tech.elonext.ai.knowledge.Contradiction.check(draft, cited, shown + ". " + String.join(". ", given.subList(0, given.size() - evidence.size())));
            lastContradictions = against;
            LinkedHashSet<String> odd = new LinkedHashSet<>();
            for (tech.elonext.ai.knowledge.Contradiction.Finding f : against) {
                if (!f.clear()) { odd.add(f.said); continue; }
                List<KnowledgeBase.Evidence> first = new ArrayList<>(evidence);
                first.add(0, first.remove(f.passage));
                return new Response(req.id, Response.Route.KNOWLEDGE, Answers.fromEvidence(original, first), intent == null ? Intents.KNOWLEDGE : intent, pred.confidence, sources,
                    Arrays.asList("extrativo", "grounding:corrigido", "grounding:contradicao"), null, pick.id, clock.getAsLong() - t0, stats + "; fontes: " + f);
            }
            if (!odd.isEmpty()) {
                text = text + "\n\n(As fontes usam outra palavra no lugar de: " + String.join(", ", odd) + ". Confira antes de usar.)";
                List<String> marks = new ArrayList<>(grounding == null ? Collections.<String>emptyList() : grounding);
                marks.add("grounding:palavra");
                grounding = marks;
            }
            // Sentences (T53): a sentence that shares too few terms with the sources gets a note; it is never replaced,
            // because a faithful paraphrase can use other words.
            String body = tech.elonext.ai.knowledge.Sources.cite(draft, evidence, cited);   // which source backs each sentence
            text = body + text.substring(draft.length());
            List<tech.elonext.ai.knowledge.Sources.Conflict> disagree = tech.elonext.ai.knowledge.Sources.conflicts(original, evidence);
            if (!disagree.isEmpty()) text = text + "\n\n" + tech.elonext.ai.knowledge.Sources.describe(disagree);
            tech.elonext.ai.knowledge.Grounding.Sentences sg = tech.elonext.ai.knowledge.Grounding.checkSentences(draft, given, shown);
            lastSentences = sg;
            if (!sg.unsupported.isEmpty()) {
                text = text + "\n\n(Esta parte não aparece nas fontes com essas palavras: «" + String.join("» «", sg.unsupported) + "». Confira.)";
                List<String> marks = new ArrayList<>(grounding == null ? Collections.<String>emptyList() : grounding);
                marks.add("grounding:frase");
                grounding = marks;
            }
        }
        // Sums written by the model are redone exactly; sources that disagree are shown side by side.
        List<String> wrong = "cancel".equals(stats.reason) ? Collections.<String>emptyList() : AnswerCheck.wrongSums(text);
        if (!wrong.isEmpty()) {
            text = text + "\n\n(Conferi as contas: " + String.join("; ", wrong) + ".)";
            List<String> marks = new ArrayList<>(grounding == null ? Collections.<String>emptyList() : grounding);
            marks.add("contas:corrigidas");
            grounding = marks;
        }
        String clash = conflict(evidence);
        if (clash != null) text = text + "\n\n(" + clash + ")";
        // Currency of the answer (§09), stated by the code: source and snapshot date, "pode estar desatualizado", or no source.
        if ((packs.encyclopedia() || KnowledgeStatus.changing(original)) && isQuestion(original, norm) && !"cancel".equals(stats.reason)) {
            KnowledgeStatus st = KnowledgeStatus.assess(original, evidence, now.toLocalDate());
            boolean fromPack = false;
            for (KnowledgeBase.Evidence e : evidence) fromPack |= e.fromPack();
            boolean cited = text.contains("\n\nFontes:\n[1] ");   // the source and its date are already there
            if (st.note != null && (fromPack && !cited || st.level != KnowledgeStatus.Level.CONFIRMED)) text = text + "\n\n(" + st.note + ")";
        }
        if (cached != null && !"cancel".equals(stats.reason) && !"Não consegui formular uma resposta.".equals(text)) answers.put(cached, text);
        return new Response(req.id, Response.Route.GENERATIVE, text, intent == null ? Intents.CHAT : intent, pred.confidence, sources, grounding, null, pick.id, clock.getAsLong() - t0, stats.toString());
    }

    /** Last grounding check of an answer built on sources (T35), for Diagnóstico and tests. */
    public volatile tech.elonext.ai.knowledge.Grounding.Report lastGrounding;
    /** Last sentence-level check (T53), for Diagnóstico and tests. */
    public volatile tech.elonext.ai.knowledge.Grounding.Sentences lastSentences;
    /** Disagreements of the last answer built on sources with those sources (module 23). */
    public volatile List<tech.elonext.ai.knowledge.Contradiction.Finding> lastContradictions = Collections.emptyList();

    private static final Pattern AGAIN = Pattern.compile("^(?:(?:it|elonext)\\s+)?(?:(?:faz|faca|fazer|manda|executa)\\s+(?:(?:isso|aquilo|o mesmo)\\s+)?(?:de novo|outra vez|novamente|mais uma vez)"
        + "|(?:repete|repita)(?:\\s+(?:isso|aquilo|o mesmo|o ultimo|a ultima))?|de novo|outra vez|novamente)(?:\\s+por favor)?$");
    /** "me explica a gravidade", "fala sobre o Egito", "vc sabe por que …": a question without the question's shape. */
    private static final Pattern TELL = Pattern.compile("^(?:(?:oi|ola|it|elonext|por favor) )*(?:me |voce |vc )?(?:explica|explique|explicar|fala|fale|conta|conte|ensina|ensine|diz|diga|sabe|sabe me dizer|resume|resuma|compara|compare)\\b .{3,}|^(?:quero|queria|gostaria de|preciso) (?:saber|entender|aprender)\\b.*");
    private static final Pattern QUESTION = Pattern.compile("^(quem|qual|quais|quando|onde|como|quanto|quantos|quantas|o que|oque|por que|porque|pra que|para que|que|existe|existem|what|who|when|where|how|why|which)\\b.*");

    /** "a quantos graus…", "em que ano…", "falta de ferro causa o que", "to com febre, a partir de quanto é…": asks without starting by the question word. */
    private static final Pattern ASKS_INSIDE = Pattern.compile("^(?:a|em|de|com|ate|ate a|a partir de|no|na|para) (?:que|qual|quais|quem|quando|quanto|quanta|quantos|quantas|onde)\\b.*|^(?:pode|posso|da para|tem como|precisa|vale a pena|e verdade)\\b.*"
        + "|.*\\b(?:o que|que|qual|qual e|quais|quem|quando|onde|quanto|por que|porque|como)$|.*\\b(?:o que|qual|quais|quem|quando|onde|quanto|quantos|quantas|por que|como|de que|em que)\\b.*");

    /** A question (as opposed to a request or chit-chat): ends with "?" or starts with an interrogative. */
    static boolean isQuestion(String original, String norm) { return original.trim().endsWith("?") || QUESTION.matcher(norm).matches(); }

    private String fmt(long epochMs) {
        ZonedDateTime z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone.get());
        return DateReasoner.longDate(z.toLocalDate()) + String.format(Locale.ROOT, " às %02d:%02d", z.getHour(), z.getMinute());
    }

    private void record(Request req, Response r) {
        try {
            String sent = sentUserTurn;
            sentUserTurn = null;
            ContextEngine context = contextFor(req);
            long at = clock.getAsLong();
            context.add("user", req.text, sent, at);
            // A long text of the knowledge base is not the model's own: its main sentences are enough to follow the conversation.
            context.add("assistant", r.text, r.route == Response.Route.GENERATIVE ? null : Answers.passage(req.text, r.text, 320), at);
            // Objetivo 18: a request that does not point to the shared subject changes the subject.
            if (req.owner() && shared != null && !tech.elonext.ai.context.SharedSubject.pointsAt(normalizer.normalize(req.text))) shared = null;
            // Conversation state: who was named (by the person, or in their own memories) and what this request did.
            Dialogue.Understanding u = turn.understanding;
            String understood = turn.about != null ? turn.about : u != null ? u.text : req.text.trim();
            context.noteMentions(Mentions.extract(understood), at);
            if (r.route == Response.Route.MEMORY) context.noteMentions(Mentions.extract(r.text), at);
            if (u == null || u.reply == null) {
                boolean actionable = r.route != Response.Route.CLARIFY && r.route != Response.Route.REFUSE && r.route != Response.Route.ERROR;
                context.setFrame(new ContextEngine.Frame(understood, r.intent, r.route.name(), at, actionable, turn.reminderId, turn.memoryId, turn.memoryCreated, turn.result));
            }
            // Experiences keep a redacted, clipped input for learning statistics only.
            long created = clock.getAsLong();
            lastExperience = db.insert("INSERT INTO experiences(created, input, intent, route, outcome, latency_ms) VALUES (?,?,?,?,?,?)",
                created, Text.clip(Redactor.redact(req.text), 300), r.intent, r.route.name(), Text.clip(r.text, 200), r.latencyMs);
            db.update("DELETE FROM experiences WHERE id <= (SELECT id FROM experiences ORDER BY id DESC LIMIT 1 OFFSET 2000)");
            if (req.owner() && r.requestId != null && r.route != Response.Route.ERROR) rateable.put(r.requestId, new long[] {lastExperience, created});
            if (req.owner() && req.can(Request.MEMORY_WRITE) && r.route != Response.Route.ERROR) captureInPassing(req);
            if (req.owner()) saveTurn(req.text, r, at);
            if (req.owner() && r.intent != null && r.route != Response.Route.ERROR) {
                ZonedDateTime z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(clock.getAsLong()), zone.get());
                learning.observe(r.intent, z.getHour(), z.getDayOfWeek().getValue());
            }
        } catch (RuntimeException ignored) { /* recording must never break the answer */ }
    }

    /**
     * Facts the owner said in passing (0.6.0): kept with source "conversa (contexto)", visible and editable in
     * Memórias like any other. A different value already stored by the owner on purpose is not overwritten here.
     */
    private void captureInPassing(Request req) {
        for (Fact f : facts.contextual(req.text)) {
            Memory have = f.entity == null || f.attribute == null ? null : memory.lookup(f.entity, f.attribute);
            if (have != null && !have.source.startsWith("conversa") && !Text.fold(have.value).equals(Text.fold(f.value))) continue;
            MemoryStore.Stored s = memory.remember(f, "conversa (contexto)", true);
            if (s.created || s.changed) audit.record("memory", req.client, "memória #" + s.memory.id + " guardada do contexto");
        }
    }

    /** Days the owner's own turns are kept on the device for episodic memory ("o que conversamos ontem?"). */
    public static final int HISTORY_DAYS = 30;

    /**
     * The owner's turns, one conversation per day, secrets redacted, kept {@link #HISTORY_DAYS} days and erased with
     * the conversation. Other apps' sessions (Neural Bridge) are never written here.
     */
    private void saveTurn(String user, Response r, long at) {
        long conv = conversations.forTurn(at);
        String sources = r.sources == null || r.sources.isEmpty() ? null : Text.clip(String.join("; ", r.sources), 1000);
        // Other people's messages and the calendar are read out and not kept: they are the phone's, not the conversation's.
        boolean passing = r.route != Response.Route.ERROR && ("day".equals(r.intent) || r.tools != null && (r.tools.contains("device:notices") || r.tools.contains("device:calendar")));
        conversations.append(conv, Redactor.redact(user), passing ? "Li na hora. O conteúdo não fica guardado no histórico." : r.text, r.route == null ? null : r.route.name(), sources, at);
        conversations.expire(at, HISTORY_DAYS);
    }

    /**
     * Reopens one of the owner's conversations: the short-term context is rebuilt from its last turns, so a
     * follow-up ("e o segundo?") refers to that conversation and not to whatever was said before.
     */
    public synchronized void openConversation(long id) {
        conversations.open(id);
        context.clear();
        forgetTalk();
        LlmEngine e = active;
        if (e != null) e.reset();
        for (Conversations.Message m : conversations.messages(id, 24)) context.add(m.user() ? "user" : "assistant", m.text, m.created);
    }

    /** Starts a new, empty conversation: no context carried over. */
    public synchronized long newConversation() {
        context.clear();
        forgetTalk();
        LlmEngine e = active;
        if (e != null) e.reset();
        return conversations.start();
    }

    /** The clock of this instance: tests and restored copies decide "already past" by it. */
    public long now() { return clock.getAsLong(); }

    /**
     * Erases every personal item after the owner confirmed (§15): learned items are undone in memory first, then the
     * tables are cleared and the file compacted; conversation context and cached answers go too. Returns rows removed.
     */
    public synchronized int eraseAllPersonalData(String actor) {
        int undone = learning.rollbackSince(0);
        for (tech.elonext.ai.learning.Lexicon.Entry e : lexicon.active()) lexicon.forget(e.form);   // out of the running normalizer too
        int rows = tech.elonext.ai.security.DataEraser.eraseAll(db);
        routines.resetPlaceState();
        if (home != null) home.store.erase();
        context.clear();
        forgetTalk();
        answers.clear();
        LlmEngine e = active;
        if (e != null) e.reset();
        audit.record("privacy", actor, "dados pessoais apagados: " + rows + " registros, " + undone + " aprendizados desfeitos");
        return rows;
    }

    public void clearConversation() {
        context.clear();
        forgetTalk();
        conversations.forgetCurrent();
        try {
            db.exec("DELETE FROM messages WHERE conversation IN (SELECT id FROM conversations WHERE client = 'app')");
            db.exec("DELETE FROM conversations WHERE client = 'app'");
        } catch (RuntimeException ignored) { }
        LlmEngine e = active;
        if (e != null) e.reset();
    }

    /** The same engine, with every streamed piece counted as progress for the watchdog. */
    private static LlmEngine beating(final LlmEngine e, final Watchdog.Lease lease) {
        return new LlmEngine() {
            @Override public String modelId() { return e.modelId(); }
            @Override public int contextSize() { return e.contextSize(); }
            @Override public Stats generate(String prompt, int[] marks, int maxTokens, String grammar, TokenSink sink) throws Exception {
                return e.generate(prompt, marks, maxTokens, grammar, piece -> { lease.beat(); sink.piece(piece); });
            }
            @Override public void cancel() { e.cancel(); }
            @Override public void reset() { e.reset(); }
            @Override public void setThreads(int t, int tb) { e.setThreads(t, tb); }
            @Override public boolean healthy() { return e.healthy(); }
            @Override public void close() { e.close(); }
        };
    }

    @Override public void close() { executor.close(); watchdog.close(); events.close(); }

    /** Text for the codes published with memory.pressure (llm, embedder, all). */
    static String freedText(String codes) {
        if (codes.contains("all")) return "todos os modelos";
        boolean llm = codes.contains("llm"), emb = codes.contains("embedder");
        return llm && emb ? "modelo de linguagem ocioso e modelo de vetores" : llm ? "modelo de linguagem ocioso" : emb ? "modelo de vetores" : codes;
    }
}
