package tech.elonext.ai.app;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.central.CentralClient;
import tech.elonext.ai.central.Manifest;
import tech.elonext.ai.central.Payloads;
import tech.elonext.ai.knowledge.packs.KnowledgePackSpec;
import tech.elonext.ai.knowledge.packs.PackSource;
import tech.elonext.ai.models.ModelSpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;

/**
 * The owner's central seen from the app: the phone's key in the Android Keystore, what each kind of update does here, and
 * when to look for news. Without a connected central nothing of this runs and nothing leaves the phone.
 */
final class Central {
    final CentralClient client;
    private final Core core;
    private final File dir;

    Central(Core core, Context c) {
        this.core = core;
        dir = new File(c.getNoBackupFilesDir(), "central");
        client = new CentralClient(dir, new HardwareKey(), BuildConfig.VERSION_NAME, System::currentTimeMillis);
        useNames();
        useSettings();
    }

    /** An EC key born in the phone's secure hardware: the app can sign with it and can never read it. */
    private static final class HardwareKey implements CentralClient.DeviceKey {
        private static final String ALIAS = "elonext-central";
        private PublicKey publicKey;
        private PrivateKey key;

        private synchronized void open() throws Exception {
            if (key != null) return;
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (!ks.containsAlias(ALIAS)) {
                KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
                g.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build());
                g.generateKeyPair();
            }
            publicKey = ks.getCertificate(ALIAS).getPublicKey();
            key = (PrivateKey) ks.getKey(ALIAS, null);
        }
        @Override public PublicKey publicKey() throws Exception { open(); return publicKey; }
        @Override public byte[] sign(byte[] data) throws Exception { open(); Signature s = Signature.getInstance("SHA256withECDSA"); s.initSign(key); s.update(data); return s.sign(); }
    }

    // ------------------------------------------------------------------ what each update does

    private File file(String type) { return new File(dir, type + ".json"); }

    private static String read(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }

    /** The version in use is kept beside the new one until the new one proved readable. */
    private void put(String type, String text) throws IOException {
        File f = file(type), next = new File(dir, type + ".novo"), old = new File(dir, type + ".anterior");
        Files.write(next.toPath(), text.getBytes(StandardCharsets.UTF_8));
        if (f.isFile()) Files.move(f.toPath(), old.toPath(), StandardCopyOption.REPLACE_EXISTING);
        Files.move(next.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private void apply(Manifest.Item i, File f) throws Exception {
        switch (i.type) {
            case Manifest.PACK: {
                PackSource s = PackSource.of(f);
                core.packs.importPack(new PackSource() {
                    @Override public String name() { return i.id + ".elxpack"; }
                    @Override public long size() { return s.size(); }
                    @Override public InputStream open(long offset) throws IOException { return s.open(offset); }
                }, null, () -> false);
                break;
            }
            // Arrives switched off, like any plugin: the owner turns it on once and its updates keep that choice.
            case Manifest.PLUGIN: core.ai.plugins.install(read(f)); break;
            case Manifest.VOCABULARY: { String t = read(f); Payloads.vocabulary(t); put(i.type, t); useNames(); break; }
            case Manifest.SETTINGS: { String t = read(f); Payloads.settings(t); put(i.type, t); useSettings(); break; }
            case Manifest.MODELS: { String t = read(f); Payloads.models(Core.asset(core.context, "models.json"), t); put(i.type, t); break; }
            case Manifest.PACKS: { String t = read(f); Payloads.packs(Core.asset(core.context, "knowledge-packs.json"), t); put(i.type, t); break; }
            default: throw new IOException("esta versão do ELONEXT não conhece este tipo de atualização");
        }
        core.ai.audit.record("central", "app", "atualizado: " + i.id + " " + i.version);
    }

    private void useNames() {
        try { DeviceCommands.setMoreNames(file(Manifest.VOCABULARY).isFile() ? Payloads.vocabulary(read(file(Manifest.VOCABULARY))) : Collections.<String, String>emptyMap()); }
        catch (IOException | RuntimeException e) { DeviceCommands.setMoreNames(Collections.<String, String>emptyMap()); }
    }

    private long syncHours = 24;

    private void useSettings() {
        try {
            Map<String, Long> s = file(Manifest.SETTINGS).isFile() ? Payloads.settings(read(file(Manifest.SETTINGS))) : Collections.<String, Long>emptyMap();
            if (s.containsKey(Payloads.ASK_MS)) client.setAskTimeout(s.get(Payloads.ASK_MS).intValue());
            if (s.containsKey(Payloads.SYNC_HOURS)) syncHours = s.get(Payloads.SYNC_HOURS);
        } catch (IOException | RuntimeException e) { /* the built-in values stay */ }
    }

    /** The catalogs of the app with what the central added; a file that no longer reads is ignored. Used when the app starts. */
    static List<ModelSpec> models(Context c, String base) {
        File f = new File(new File(c.getNoBackupFilesDir(), "central"), Manifest.MODELS + ".json");
        try { if (f.isFile()) return Payloads.models(base, read(f)); } catch (IOException | RuntimeException e) { /* the app's own list */ }
        return ModelSpec.parseManifest(base);
    }

    static List<KnowledgePackSpec> packs(Context c, String base) {
        File f = new File(new File(c.getNoBackupFilesDir(), "central"), Manifest.PACKS + ".json");
        try { if (f.isFile()) return Payloads.packs(base, read(f)); } catch (IOException | RuntimeException e) { /* the app's own list */ }
        return KnowledgePackSpec.parse(base);
    }

    // ------------------------------------------------------------------ when

    synchronized CentralClient.Report sync(java.util.function.BooleanSupplier cancelled) throws IOException { return client.sync(this::apply, cancelled); }

    void connect(String host, int port, String code) throws IOException {
        client.pair(host, port, code, android.os.Build.MODEL);
        core.ai.audit.record("central", "app", "conectada a " + client.name());
        schedule(core.context, syncHours);
    }

    void disconnect() throws IOException {
        client.disconnect();
        JobScheduler js = core.context.getSystemService(JobScheduler.class);
        if (js != null) js.cancel(SyncJob.ID);
        core.ai.audit.record("central", "app", "desconectada");
    }

    /** Once a day by itself: only on Wi-Fi, never with the battery low, a few kilobytes when there is nothing new. */
    static void schedule(Context c, long hours) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        js.schedule(new JobInfo.Builder(SyncJob.ID, new ComponentName(c, SyncJob.class)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setRequiresBatteryNotLow(true).setPeriodic(hours * 3_600_000L).build());
    }

    public static final class SyncJob extends JobService {
        static final int ID = 4107;
        private volatile boolean stopped;

        @Override public boolean onStartJob(JobParameters p) {
            Core core = Core.get(this);
            if (core.safeMode || !core.central.client.paired()) return false;
            stopped = false;
            core.ioThread.execute(() -> {
                try { core.central.sync(() -> stopped); }
                catch (IOException | RuntimeException e) { core.ai.audit.record("central", "job", "sem atualizar: " + e.getMessage()); }
                jobFinished(p, false);
            });
            return true;
        }

        @Override public boolean onStopJob(JobParameters p) { stopped = true; return false; }
    }
}
