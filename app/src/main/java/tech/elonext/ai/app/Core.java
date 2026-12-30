package tech.elonext.ai.app;

import android.content.Context;
import android.content.SharedPreferences;
import tech.elonext.ai.knowledge.packs.KnowledgePackManager;
import tech.elonext.ai.knowledge.packs.KnowledgePackSpec;
import tech.elonext.ai.bridge.ClientRegistry;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.models.Edition;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.models.ModelSpec;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Process-wide composition root: one database, one Intelligence, one model catalog and one engine
 * manager shared by the UI and the Neural Bridge service. Requests run on a single "elx-ai" thread
 * (the orchestrator is serialized anyway); downloads and imports on "elx-io".
 */
final class Core {
    private static Core instance;

    final Context context;
    final AndroidDb db;
    final Intelligence ai;
    /** What this edition uses on the phone, and everything the project knows (the Lite app leaves the heavy part out). */
    final List<ModelSpec> catalog, fullCatalog;
    final ModelInstaller installer;
    /** Empty: the encyclopedias stay in the central. What the owner brought in a file still opens. */
    final List<KnowledgePackSpec> packCatalog = java.util.Collections.emptyList();
    final KnowledgePackManager packs;
    final Engines engines;
    final DeviceMonitor device;
    /** Android facts on the internal event bus (T24), registered for the life of the process. */
    final SystemEvents systemEvents;
    private volatile Boolean lastGame;
    private final java.util.concurrent.ScheduledExecutorService memorySampler = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "elx-memtrend"); t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); return t;
    });
    final ClientRegistry clients;
    final ExecutorService aiThread = Executors.newSingleThreadExecutor(r -> new Thread(r, "elx-ai"));
    /** Downloads take minutes, one at a time: they never hold the threads of the reminders and of the readings. */
    final ExecutorService downloads = Executors.newSingleThreadExecutor(r -> new Thread(r, "elx-download"));
    final ExecutorService ioThread = Executors.newFixedThreadPool(2, r -> new Thread(r, "elx-io"));
    final SharedPreferences prefs;
    /** Crash history; in safe mode nothing heavy starts by itself (no packs, indexing or copies) until the owner leaves it. */
    final tech.elonext.ai.governor.CrashLoop crashes;
    volatile boolean safeMode;
    /** This start found the database damaged: the old file was kept and the newest copy restored (SelfCare). */
    final boolean databaseRecovered;
    /** State of the assistant outside the screen (§13): listening, thinking, speaking, paused and why. */
    final tech.elonext.ai.governor.BackgroundEngine background = new tech.elonext.ai.governor.BackgroundEngine(System::currentTimeMillis, 40);

    static synchronized Core get(Context c) {
        if (instance == null) instance = new Core(c.getApplicationContext());
        return instance;
    }

    /** Some network is up. Only shown to the owner: the assistant answers the same without it. */
    boolean online() {
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        return cm != null && cm.getActiveNetwork() != null;
    }

    /** The core if something already created it; never creates it. */
    static synchronized Core existing() { return instance; }

    /** Held as a field: SharedPreferences keeps only a weak reference to its listeners. */
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener wakeNamesChanged;

    /** Time of one search in the offline packs, and of the reranker over the owner's own documents, before an answer. */
    static final long PACK_SEARCH_MS = 1200, LIBRARY_RERANK_MS = 2500;

    final AndroidDevice executor;
    final Central central;
    final Nexus nexus;
    final Updates updates;
    /** Only the pictures the owner asked to keep. */
    final KeptPictures pictures;

    /** A new name joins the ones that already wake the assistant, however it was given: speaking, in the setup or in Personalidade. */
    void answersTo(String name) {
        java.util.List<String> names = new java.util.ArrayList<>(tech.elonext.ai.voice.WakeWord.names(prefs.getString("voice_wake", null)));
        names.removeIf(n -> n.equalsIgnoreCase(name));
        names.add(0, name);
        prefs.edit().putString("voice_wake", String.join(", ", names)).apply();
    }

    /** How the screens call the assistant: the name the owner gave, or the short name it comes with. */
    String assistantName() {
        String name = ai.personality().assistantName;
        return name == null || name.trim().isEmpty() || "ELONEXT".equals(name) ? "IT" : name;
    }

    private Core(Context c) {
        context = c;
        prefs = c.getSharedPreferences("elonext", Context.MODE_PRIVATE);
        packsMoved();
        crashes = ElxApp.crashLoop(c);
        safeMode = crashes.safeMode();
        File dbFile = c.getDatabasePath("elonext.db");
        tech.elonext.ai.storage.DbRescue.Opened<AndroidDb> opened;
        try { opened = tech.elonext.ai.storage.DbRescue.open(dbFile, AndroidDb::keeping, AndroidDb::close, System::currentTimeMillis); }
        catch (IOException e) { throw new IllegalStateException("banco de dados: " + e.getMessage(), e); }
        db = opened.db;
        databaseRecovered = opened.rescued();
        ai = new Intelligence(db, System::currentTimeMillis, ZoneId::systemDefault);
        ai.plugins.setAppVersion(BuildConfig.VERSION_NAME);
        executor = new AndroidDevice(c);
        ai.setDeviceExecutor(executor);
        ai.setNoticesShown(() -> Reminders.shown(c));
        ai.setOtherWords(new InstantWords());
        // The names the owner calls the assistant by, also in typed text ("IT, abre o zap"); kept in step with Voz.
        ai.setWakeNames(prefs.getString("voice_wake", null));
        wakeNamesChanged = (p, key) -> { if ("voice_wake".equals(key)) ai.setWakeNames(p.getString("voice_wake", null)); };
        prefs.registerOnSharedPreferenceChangeListener(wakeNamesChanged);
        ai.setRenamed(this::answersTo);   // "seu nome agora é Fênix"
        ai.setSpokenReplies(new Intelligence.SpokenReplies() {   // "me responde por voz", "fala mais devagar"
            @Override public void set(boolean on) { prefs.edit().putBoolean("speak", on).putBoolean("voice_speak", on).apply(); }
            @Override public boolean adjust(String how) {
                float now = prefs.getFloat("voice_speed", 1f), next = Math.max(0.7f, Math.min(1.4f, now + ("slower".equals(how) ? -0.15f : 0.15f)));
                prefs.edit().putFloat("voice_speed", next).apply();
                return next != now;
            }
        });
        pictures = new KeptPictures(c, this);
        ai.setPictures(pictures);
        ai.setDocumentSink(new DocumentFolder(c));   // "faz uma planilha …" goes to Download/ELONEXT
        central = new Central(this, c);   // nothing leaves the phone before the owner connects it
        updates = new Updates(this, c, BuildConfig.NEXUS_URL);
        nexus = new Nexus(this, c);       // the same: off until the owner enters an account
        ai.setCentral(new tech.elonext.ai.nexus.CentralChain(central.client, nexus.central()));
        ai.day.setWeb(WikipediaOnline.pages(c));     // weather and news, when asked for or allowed in the briefing
        ai.setOnlineSource(new WikipediaOnline(c));   // used only if the owner turns online search on (off by default)
        fullCatalog = new java.util.ArrayList<>(Edition.light(Central.models(c, asset(c, "models.json"))));
        List<String> carried = carried(c);
        fullCatalog.removeIf(s -> s.inApp && !carried.contains(s.fileName()));   // an edition without them does not offer what cannot be downloaded
        tech.elonext.ai.voice.sherpa.SherpaVoice.assets(c.getAssets());
        catalog = java.util.Collections.unmodifiableList(fullCatalog);
        installer = new ModelInstaller(db, modelsDir(c, prefs.getString("models_dir", null)), System::currentTimeMillis).packs(this::pack);
        engines = new Engines(c, catalog, installer, ai.guardian);
        device = new DeviceMonitor(c, new GameWatcher(c, prefs));
        device.conversation = this::conversing;
        engines.deviceSource(device::snapshot);
        // The POCO pillars: device recognition, heat, memory and battery. They only tighten what is measured here.
        factory = factory(c, carried);
        ioThread.execute(this::makeRoom);
        ioThread.execute(() -> device.runtime = PocoRuntime.start(c, engines, why -> ai.guardian.failure("runtime", why)));
        systemEvents = new SystemEvents(c, ai.events);
        systemEvents.start();
        ai.setPlaceAccess(PlaceWatcher.access(c, this));   // T64: rotinas por lugar; nada é lido sem permissão
        RoutineRunner.install(c, this);
        // The alarms are absolute times: a corrected clock or a new time zone moves every reminder and routine.
        ai.events.subscribe(tech.elonext.ai.core.EventBus.TIME_CHANGED, "relogio", e -> { Reminders.schedule(c); RoutineRunner.schedule(c, this); });
        background.addListener((from, to, why) -> ai.events.publish(tech.elonext.ai.core.EventBus.ASSISTANT_CHANGED, "voz", "from", from.name().toLowerCase(java.util.Locale.ROOT), "to", to.name().toLowerCase(java.util.Locale.ROOT)));
        engines.bus = ai.events;
        // Guardian (T47): the app's own memory every 5 minutes, for the leak trend; a rise frees the idle models.
        ai.events.subscribe("guardian.memory_trend", "app", e -> { if ("true".equals(e.get("leak"))) { engines.unloadLlmIfIdle(); engines.unloadEmbedder(); } });
        memorySampler.scheduleWithFixedDelay(() -> {
            Runtime rt = Runtime.getRuntime();
            double mb = ((rt.totalMemory() - rt.freeMemory()) + android.os.Debug.getNativeHeapAllocatedSize()) / (1024.0 * 1024.0);
            try { ai.sampleMemory(mb); } catch (RuntimeException ignored) { }
        }, 5, 5, java.util.concurrent.TimeUnit.MINUTES);
        clients = new ClientRegistry(db, System::currentTimeMillis, ai.audit, 30);
        ai.setLlmProvider(engines);
        engines.voiceRelease = () -> { VoiceStack v = voiceIfAny(); return v != null && v.unloadIfIdle(); };
        engines.voiceMemory = new Engines.VoiceMemory() {
            @Override public int reclaimableMb() { VoiceStack v = voiceIfAny(); return v == null ? 0 : v.reclaimableMb(); }
            @Override public void release() { VoiceStack v = voiceIfAny(); if (v != null) v.releaseWhileThinking(); }
        };
        ai.setDevice(() -> {
            tech.elonext.ai.governor.DeviceSnapshot s = device.snapshot();
            // The game flag is known only here (usage access); its change goes to the bus for routines (T26).
            if (lastGame == null || lastGame != s.game) { lastGame = s.game; ai.events.publish("game.changed", "governor", "on", s.game); }
            return s;
        });
        sensors = new tech.elonext.ai.sensors.SensorHub(new AndroidSensors(this, c), device::snapshot, ai.events).follow();
        ai.setSensors(sensors);
        // The house (módulo 69): off until the owner sets it up; its file never leaves the phone, not even in Android's backup.
        tech.elonext.ai.home.HomeControl home = new tech.elonext.ai.home.HomeControl(new tech.elonext.ai.home.HomeStore(new File(c.getNoBackupFilesDir(), "casa.bin"), new KeystoreSealer()));
        android.app.KeyguardManager kg = (android.app.KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
        home.setUnlocked(() -> kg != null && !kg.isKeyguardLocked());
        ai.setHome(home);
        ioThread.execute(home::ready);   // the vault opens here, not at the first request
        ioThread.execute(() -> { tech.elonext.ai.learning.RealWords.contains("casa"); tech.elonext.ai.agent.DeviceCommands.parse("casa"); });   // word list and patterns, too
        ai.memory.setEmbedder(engines.lazyEmbedder);
        ai.memory.setMinCosine(0.50);   // calibrated for EmbeddingGemma-300M (MEMORY_BENCHMARK.md)
        ai.knowledge.setEmbedder(engines.lazyEmbedder);
        Engines.AppReranker reranker = engines.new AppReranker(ai::budget);
        ai.knowledge.setReranker(reranker);   // falls back to RRF order when none fits
        ai.packs.setReranker(reranker);
        // T67: somebody is waiting for the answer. The search gives what it found when its time is over.
        ai.packs.setTimeLimit(PACK_SEARCH_MS);
        ai.knowledge.setRerankLimit(LIBRARY_RERANK_MS);
        ai.packs.setEmbedder(engines.lazyEmbedder);   // T64: semantic half of the hybrid search over the installed packs; without the model, lexical as before
        // Offline knowledge packs (§09): built on the device from verified licensed sources; registered here if present.
        packs = new KnowledgePackManager(installer, new File(c.getFilesDir(), "packs"), AndroidDb::new, ai.packs);
        // The knowledge that comes with the app: built once, on the first start (and again when its text changes).
        ioThread.execute(() -> {
            try { tech.elonext.ai.knowledge.packs.EssentialPack.install(new File(c.getFilesDir(), "essencial"), AndroidDb::new, ai.packs); }
            catch (java.io.IOException | RuntimeException e) { ai.guardian.failure("knowledge", "conhecimento essencial: " + e.getMessage()); }
        });
        packs.setFetcher(tech.elonext.ai.knowledge.packs.Official.https()); // only used when the owner taps Instalar or Verificar atualização
        if (safeMode) ai.audit.record("guardian", "app", "modo seguro: " + crashes.recent().size() + " falhas em 10 min; pacotes, indexação e cópias não iniciam sozinhos");
        else ioThread.execute(() -> packs.loadInstalled(packCatalog));
        // Daily encrypted recovery copy of the memories (Keystore key, this device only; three kept).
        snapshots = new tech.elonext.ai.memory.Snapshots(new File(c.getFilesDir(), "copias"), new KeystoreSealer(), System::currentTimeMillis, 3);
        SelfCare care = new SelfCare(this, dbFile);
        ai.setRecovery(care);
        ai.setProbes(new AndroidProbes(this));
        ioThread.execute(() -> {   // a damaged database first receives the newest copy; only then is a new copy due
            if (databaseRecovered) care.afterRescue(opened);
            if (!safeMode) snapshotIfDue();
        });
        ProactiveJob.schedule(c);
        Updates.schedule(c);
        ioThread.execute(this::checkDatabase);
        // T46: models already in the folder but not on record (data cleared, file copied by the owner) are verified and taken back.
        ioThread.execute(() -> {
            try {
                java.util.List<String> found = installer.recover(fullCatalog);
                if (!found.isEmpty()) ai.audit.record("models", "app", "recuperados na pasta (SHA-256 conferido): " + String.join(", ", found));
            } catch (java.io.IOException | RuntimeException e) { ai.audit.record("models", "app", "recuperação na pasta falhou: " + e.getMessage()); }
            Thread t = new Thread(this::unpack, "elx-fabrica");      // its own thread: copying the recognizer takes a while
            t.setPriority(Thread.MIN_PRIORITY + 1);
            t.start();
        });
        try { ai.setProfile(ResourceGovernor.Profile.valueOf(prefs.getString("profile", "AUTO"))); }
        catch (IllegalArgumentException e) { ai.setProfile(ResourceGovernor.Profile.AUTO); }
        // A profile chosen by voice or by a routine (T40) is kept like one chosen on the screen.
        ai.setProfileListener(p -> prefs.edit().putString("profile", p.name()).apply());
        ai.learning.setPaused(prefs.getBoolean("learning_paused", false));
        // Interrupted downloads are left PAUSED (resumable), never INSTALLED.
        for (ModelSpec s : fullCatalog) if (installer.state(s.id) == ModelInstaller.State.DOWNLOADING || installer.state(s.id) == ModelInstaller.State.VERIFYING) installer.markPaused(s);
    }

    /** An optional pack, only by a tap of the owner: data of the central, checked against the size and digest inside this app. */
    private boolean pack(ModelSpec.Pack p, File target, ModelInstaller.PackSource.Progress progress) throws IOException {
        if (!nexus.client.registered()) throw new IOException("conecte à NEXUS em Ajustes para baixar este pacote");
        try { return nexus.client.pack(p.name, p.sha256, p.sizeBytes, target, progress::at); }
        catch (tech.elonext.nexus.NexusException e) { throw new IOException(e.status == 404 ? "este pacote ainda não está na NEXUS" : Nexus.words(e), e); }
    }

    /** The voice used to come inside the app and now is optional: said once to whoever already used it, and nothing of theirs changed. */
    static final String PACKS_MOVED = "voz_virou_pacote", PACKS_SEEN = "pacotes_conhecidos";
    private void packsMoved() {
        if (prefs.getBoolean(PACKS_SEEN, false)) return;
        prefs.edit().putBoolean(PACKS_SEEN, true).putBoolean(PACKS_MOVED, prefs.getBoolean("setup_done", false) || prefs.contains("voice_last")).apply();
    }

    /** What came inside this app; empty in an edition without models. */
    final tech.elonext.ai.models.FactoryModels factory;
    private static final String FACTORY = "modelos", FACTORY_DONE = "fabrica_entregue";

    /** The files of a model where native code can open them. What stays in the app is copied to the cache only while it is being opened. */
    Borrowed borrow(tech.elonext.ai.models.ModelSpec s, String... only) throws java.io.IOException {
        if (!installer.comesInApp(s.id)) return new Borrowed(installer.fileFor(s), false);
        File dir = new File(context.getCacheDir(), "modelo-" + s.id + "-" + System.nanoTime());
        Borrowed b = new Borrowed(dir, true);
        try {
            if (!dir.mkdirs()) throw new java.io.IOException("sem espaço para abrir " + s.name);
            for (tech.elonext.ai.models.ModelSpec.FileSpec f : s.files) if (only.length == 0 || java.util.Arrays.asList(only).contains(f.path))
                try (java.io.InputStream in = context.getAssets().open(FACTORY + "/" + s.fileName() + "/" + f.path); java.io.OutputStream out = new java.io.FileOutputStream(new File(dir, f.path))) {
                    byte[] buf = new byte[1 << 16];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                }
            return b;
        } catch (java.io.IOException | RuntimeException e) { b.close(); throw e; }
    }

    static final class Borrowed implements AutoCloseable {
        final File dir;
        private final boolean copy;
        private Borrowed(File dir, boolean copy) { this.dir = dir; this.copy = copy; }
        @Override public void close() {
            if (!copy) return;
            File[] all = dir.listFiles();
            if (all != null) for (File f : all) f.delete();
            dir.delete();
        }
    }

    private static List<String> carried(Context c) {
        try { String[] all = c.getAssets().list(FACTORY); if (all != null) return java.util.Arrays.asList(all); } catch (java.io.IOException e) { /* edition without models */ }
        return java.util.Collections.emptyList();
    }

    private tech.elonext.ai.models.FactoryModels factory(Context c, List<String> names) {
        java.util.Set<String> done = java.util.Collections.synchronizedSet(new java.util.HashSet<>(prefs.getStringSet(FACTORY_DONE, java.util.Collections.emptySet())));
        return new tech.elonext.ai.models.FactoryModels(installer, fullCatalog, names, p -> c.getAssets().open(FACTORY + "/" + p, android.content.res.AssetManager.ACCESS_STREAMING), done, k -> {
            done.add(k);
            prefs.edit().putStringSet(FACTORY_DONE, new java.util.HashSet<>(done)).apply();
        });
    }

    private void unpack() {
        List<String> now = factory.install();
        if (!now.isEmpty()) ai.audit.record("models", "app", "instalados do próprio aplicativo (SHA-256 conferido): " + String.join(", ", now));
        if (factory.problem() != null) ai.audit.record("models", "app", "parte do aplicativo não instalada: " + factory.problem());
    }

    final tech.elonext.ai.memory.Snapshots snapshots;

    static final String ROOM = "sem_pesados";

    /** The first start without the large models and encyclopedias erases their files, once; every start keeps the temporary folder under its ceiling. */
    void makeRoom() {
        try {
            tech.elonext.ai.storage.TempFiles.trim(context.getCacheDir(), tech.elonext.ai.storage.TempFiles.LIMIT, System.currentTimeMillis(), false);
            if (safeMode) return;
            java.util.List<File> folders = new java.util.ArrayList<>(modelFolders(context).values());
            folders.add(installer.dir());
            tech.elonext.ai.models.Retired.Freed f = tech.elonext.ai.models.Retired.once(prefs.getBoolean(ROOM, false), folders, new File(context.getFilesDir(), "packs"), db,
                () -> prefs.edit().putBoolean(ROOM, true).remove("lite_heavy").apply());
            if (f == null || f.entries == 0 && f.stayed.isEmpty()) return;
            ai.audit.record("models", "app", "espaço liberado: " + Ui.size(f.bytes) + " de modelos e enciclopédias que passaram para a central"
                + (f.stayed.isEmpty() ? "" : "; não saíram: " + String.join(", ", f.stayed)));
        } catch (RuntimeException e) { ai.audit.record("models", "app", "liberar espaço falhou: " + e.getClass().getSimpleName()); }
    }

    /** Read-only integrity check; a problem is reported to the owner, never repaired or deleted automatically. */
    void checkDatabase() {
        String h = tech.elonext.ai.storage.DbHealth.check(db);
        if ("ok".equals(h)) ai.guardian.success("database");
        else {
            ai.guardian.failure("database", h);
            ai.audit.record("guardian", "app", "verificação do banco: " + h + " (nada foi apagado; restaure uma cópia em Memórias se preciso)");
        }
    }

    static final String TIER = "device_tier";
    /** The phone's own tier, or the one the owner picked in Modelos. */
    tech.elonext.ai.governor.DeviceTier tier() { return tech.elonext.ai.governor.DeviceTier.chosen(prefs.getString(TIER, ""), device.tier(safeMode)); }

    /** The owner leaves safe mode: crash history cleared, the skipped startup work runs now. */
    void leaveSafeMode() {
        crashes.clear();
        if (!safeMode) return;
        safeMode = false;
        ai.audit.record("guardian", "app", "modo seguro encerrado pelo dono");
        ioThread.execute(() -> packs.loadInstalled(packCatalog));
        ioThread.execute(this::snapshotIfDue);
    }

    void snapshotIfDue() {
        try {
            if (ai.memory.size() > 0 && snapshots.due(24L * 3600_000L)) {
                snapshots.take(new tech.elonext.ai.memory.Backup(ai).exportJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                ai.audit.record("memory", "app", "cópia local cifrada do que você ensinou gravada");
            }
        } catch (Exception e) {
            ai.audit.record("memory", "app", "cópia local falhou: " + e.getClass().getSimpleName());
        }
    }

    /** Sensors on demand (módulo 74): opened for one reading, released by themselves. */
    final tech.elonext.ai.sensors.SensorHub sensors;

    private synchronized VoiceStack voiceIfAny() { return voice; }

    /** The microphone is open now for listening; never creates the voice stack. */
    boolean microphoneOpen() { VoiceStack v = voiceIfAny(); return v != null && v.listening(); }

    /** The owner has the assistant in front or is talking to it. */
    boolean conversing() { VoiceStack v = voiceIfAny(); return ElxApp.visible || v != null && v.inUse(); }

    private final java.util.concurrent.ScheduledExecutorService warmer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "elx-warm"); t.setDaemon(true); return t;
    });
    private java.util.concurrent.ScheduledFuture<?> warming;
    /** When the central was last looked for ahead of a question. */
    private long centralSeen;

    /**
     * Gets ready what the next question needs, off the answering thread (T67): the recognizer when the owner uses the
     * voice, the language model, and the conversation so far already read by it. Called when the assistant comes to the
     * front, when the microphone opens and after each answer. It does nothing in a game, with heat, in economy, in safe
     * mode, short of memory or once nobody is talking to it. {@code voiceToo}: also the recognizer, before the microphone.
     */
    synchronized void warm(boolean voiceToo) {
        if (safeMode) return;
        if (warming != null) warming.cancel(false);
        warming = warmer.schedule(() -> {
            try {
                if (!conversing()) return;
                if (central.client.ready() && System.currentTimeMillis() - centralSeen > 5 * 60_000L) { centralSeen = System.currentTimeMillis(); central.client.reachable(); }
                tech.elonext.ai.governor.DeviceSnapshot d = device.snapshot();
                if (d.lowMemory || d.game || d.thermal >= 3 || d.availRamMb < ResourceGovernor.reserveMb(d)) return;
                if (voiceToo && System.currentTimeMillis() - prefs.getLong("voice_last", 0) < 7L * 86_400_000L) voice().prepare();
                VoiceStack v = voiceIfAny();
                ai.prewarm(v == null ? 0 : v.reclaimableWhenThinking());
            } catch (RuntimeException | UnsatisfiedLinkError e) { ai.audit.record("models", "app", "preparo antecipado: " + e.getClass().getSimpleName()); }
        }, 600, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private VoiceStack voice;
    private Vision vision;

    /** Offline reading of PDFs and images (OCR models are opened per reading session, never resident). */
    synchronized Vision vision() { if (vision == null) vision = new Vision(this); return vision; }

    /** The own voice stack, created on first use (no model is loaded until listening or speaking starts). */
    synchronized VoiceStack voice() { if (voice == null) voice = new VoiceStack(this); return voice; }

    /**
     * Where the models live (T46): the app's internal folder or one of its own folders on shared storage or a memory
     * card (getExternalFilesDirs). Both are paths the engine can map without any storage permission; a folder that
     * went away (card removed) falls back to the internal one, and the models there are found again by {@code recover}.
     */
    static File modelsDir(android.content.Context c, String chosen) {
        if (chosen != null) {
            File f = new File(chosen);
            if ((f.isDirectory() || f.mkdirs()) && f.canWrite()) return f;
        }
        return new File(c.getFilesDir(), "models");
    }

    /** The folders the owner can choose: label → path, with free space measured now. */
    static java.util.LinkedHashMap<String, File> modelFolders(android.content.Context c) {
        java.util.LinkedHashMap<String, File> out = new java.util.LinkedHashMap<>();
        out.put("Interna do app (padrão)", new File(c.getFilesDir(), "models"));
        File[] ext = c.getExternalFilesDirs(null);
        for (int i = 0; ext != null && i < ext.length; i++) {
            if (ext[i] == null) continue;
            boolean removable = android.os.Environment.isExternalStorageRemovable(ext[i]);
            out.put(removable ? "Cartão de memória" + (i > 1 ? " " + i : "") : "Armazenamento compartilhado (pasta do app)", new File(ext[i], "models"));
        }
        return out;
    }

    void setProfile(ResourceGovernor.Profile p) { ai.setProfile(p); prefs.edit().putString("profile", p.name()).apply(); }

    /** Embeds memories and document chunks that still lack vectors, if the governor allows it now. */
    int indexPending() { return indexPending(() -> true); }

    /** Same, also stopping between items as soon as {@code more} turns false (a background job withdrawn by Android). */
    int indexPending(java.util.function.BooleanSupplier more) {
        if (!engines.embeddingAvailable() || !ai.budget().allowIndexing) return 0;
        // Yields to any conversation or voice turn between items; gives up after 3 s and resumes next time.
        java.util.function.BooleanSupplier go = () -> more.getAsBoolean() && ai.arbiter.yieldToInteractive(3_000) && ai.budget().allowIndexing;
        return ai.memory.indexPending(go) + ai.knowledge.indexPending(200, go);
    }

    /** The plugin catalog shipped in assets/plugins (file name → package text); validated by Plugins.catalog. */
    java.util.Map<String, String> pluginPackages() {
        java.util.Map<String, String> out = new java.util.TreeMap<>();
        try {
            String[] names = context.getAssets().list("plugins");
            if (names != null) for (String n : names) if (n.endsWith(".json")) out.put(n, asset(context, "plugins/" + n));
        } catch (IOException | IllegalStateException e) { /* no catalog: the screen says so */ }
        return out;
    }

    static String asset(Context c, String name) {
        try (InputStream in = c.getAssets().open(name)) { return new String(readAll(in, 4 << 20), StandardCharsets.UTF_8); }
        catch (IOException e) { throw new IllegalStateException("asset " + name, e); }
    }

    static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            b.write(buf, 0, n);
            if (b.size() > max) throw new IOException("arquivo maior que " + (max >> 20) + " MB");
        }
        return b.toByteArray();
    }
}
