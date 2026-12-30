package tech.elonext.ai.app;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import tech.elonext.ai.bridge.BridgeContract;
import tech.elonext.ai.bridge.ClientRegistry;
import tech.elonext.ai.bridge.RequestTracker;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.core.Response;
import tech.elonext.ai.sdk.ElonextClient;
import tech.elonext.ai.sdk.IElonextBridge;
import tech.elonext.ai.sdk.IElonextCallback;
import tech.elonext.ai.util.Json;
import tech.elonext.neural.core.Router;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Neural Bridge (MASTER §29): exported bound service. Identity comes only from Binder.getCallingUid():
 * the package and its signing certificate. Shared-uid callers are rejected (ambiguous identity).
 * Capabilities are those the owner approved in Integrações; a pending client gets "not_approved".
 * <p>Revision 2 (§18): contract() for discovery, askImage() with a ParcelFileDescriptor (no copy through the Binder
 * buffer), at most 2 requests at once per client and 8 in total ("busy"), a 120 s timeout per request ("timeout"),
 * and requests of a client whose process died are cancelled (linkToDeath on its callback). Every request ends with
 * exactly one onResult or onError.</p>
 */
public final class BridgeService extends Service {
    private static final int MAX_TEXT = BridgeContract.MAX_TEXT, MAX_TOKENS = BridgeContract.MAX_TOKENS;
    private final Map<String, Future<?>> running = new ConcurrentHashMap<>();
    private final Map<String, IElonextCallback> callbacks = new ConcurrentHashMap<>();
    private final Map<String, IBinder.DeathRecipient> deaths = new ConcurrentHashMap<>();
    private final RequestTracker tracker = new RequestTracker();
    private static final String CLOSED = "O ELONEXT encerrou o serviço.";
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "elx-bridge-timeout"));
    /** Revision each client declared in hello() ("rev:3"); onProgress goes only to revision 3 and later. */
    private final Map<String, Integer> revisions = new ConcurrentHashMap<>();
    /** Session of each open request, for sessionStatus(). */
    private final Map<String, String> sessions = new ConcurrentHashMap<>();

    /** The request currently inside the engine (the AI thread runs one at a time); only its cancel may stop the engine. */
    private volatile String inEngine;

    /** Technical log: who asked, which route and model answered, and how long it took. Never the question or the answer. */
    private static final String TAG = "ElonextBridge";
    private static final String CHANNEL = "conexoes";
    private static final int REQUEST_NOTICE = 7100;
    /** One notice per process: JARVIS repeats hello while it waits. */
    private boolean announced;

    /** The official JARVIS is waiting for the owner: say so instead of leaving the request hidden in Ajustes › Privacidade e permissões › Aplicativos conectados. */
    private synchronized void announceRequest(String pkg) {
        if (announced || !Reminders.shown(this, CHANNEL)) return;
        announced = true;
        android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
        nm.createNotificationChannel(new android.app.NotificationChannel(CHANNEL, "Pedidos de conexão", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        android.app.PendingIntent open = android.app.PendingIntent.getActivity(this, REQUEST_NOTICE, new Intent(this, MainActivity.class).putExtra("screen", "integracoes").putExtra("approve_client", pkg),
            android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(REQUEST_NOTICE, new android.app.Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mark)
            .setContentTitle("O JARVIS quer se conectar").setContentText("Toque para escolher o que ele pode usar.").setContentIntent(open).setAutoCancel(true).build());
    }

    static void clearRequest(android.content.Context c) { c.getSystemService(android.app.NotificationManager.class).cancel(REQUEST_NOTICE); }

    private static final class Caller { final String pkg, cert; Caller(String p, String c) { pkg = p; cert = c; } }

    private Caller caller() {
        int uid = Binder.getCallingUid();
        PackageManager pm = getPackageManager();
        String[] pkgs = pm.getPackagesForUid(uid);
        if (pkgs == null || pkgs.length != 1) throw new SecurityException("identidade do chamador ambígua");
        try {
            String cert = ElonextClient.certSha256(pm, pkgs[0]);
            if (cert == null) throw new SecurityException("chamador com múltiplos signatários");
            return new Caller(pkgs[0], cert);
        } catch (PackageManager.NameNotFoundException e) {
            throw new SecurityException("chamador desconhecido");
        }
    }

    /** What this phone has installed and is doing is told only to an app the owner approved; the others learn only the protocol. */
    private boolean approved(Caller c) {
        ClientRegistry.Client cl = Core.get(this).clients.get(c.pkg, c.cert);
        return cl != null && cl.state == ClientRegistry.State.APPROVED;
    }

    private final IElonextBridge.Stub binder = new IElonextBridge.Stub() {
        @Override public int protocolVersion() { return ElonextClient.PROTOCOL; }

        @Override public String hello(List<String> requested) {
            Caller c = caller();
            revisions.put(c.pkg, BridgeContract.clientRevision(requested));
            ClientRegistry.Client cl = Core.get(BridgeService.this).clients.hello(c.pkg, c.cert, requested);
            Map<String, Object> m = new LinkedHashMap<>();
            android.util.Log.i(TAG, "hello " + c.pkg + " estado=" + cl.state);
            if (cl.state == ClientRegistry.State.PENDING && tech.elonext.ai.bridge.IntegrationConfig.JARVIS_PACKAGE.equals(c.pkg)) announceRequest(c.pkg);
            m.put("state", cl.state.name());
            m.put("granted", new java.util.ArrayList<>(cl.state == ClientRegistry.State.APPROVED ? cl.granted : java.util.Collections.<String>emptySet()));
            m.put("requested", new java.util.ArrayList<>(cl.requested));
            return Json.write(m);
        }

        @Override public String ask(String sessionId, String text, int maxTokens, IElonextCallback cb) {
            Caller c = caller();
            Core core = Core.get(BridgeService.this);
            String id = UUID.randomUUID().toString();
            Set<String> grants = core.clients.grants(c.pkg, c.cert);
            String problem = grants.isEmpty() ? "not_approved" : !core.clients.allowRequest(c.pkg) ? "rate_limited"
                : text == null || text.trim().isEmpty() || text.length() > MAX_TEXT ? "invalid"
                : sessionId != null && !sessionId.matches("[A-Za-z0-9._-]{1,64}") ? "invalid" : null;
            if (problem != null) {
                core.ai.audit.record("bridge.reject", c.pkg, problem);
                try { cb.onError(id, problem, message(problem)); } catch (RemoteException ignored) { }
                return id;
            }
            Request req = new Request(id, text, c.pkg, sessionId, true, Math.max(16, Math.min(maxTokens, MAX_TOKENS)), grants);
            if (!track(c.pkg, id, cb)) return id;
            if (sessionId != null) sessions.put(id, sessionId);
            final boolean progress = revisions.getOrDefault(c.pkg, 2) >= 3;
            running.put(id, core.aiThread.submit(() -> {
                inEngine = id;
                long t0 = System.currentTimeMillis();
                try {
                    Response r = core.ai.handle(req, new Intelligence.Sink() {
                        @Override public void stage(String s) {
                            if (!live(id)) return;
                            try { cb.onStage(id, s); if (progress) cb.onProgress(id, s, -1f); } catch (RemoteException ignored) { }   // pipeline stages have no measurable fraction
                        }
                        @Override public void piece(String t) { if (live(id)) try { cb.onPiece(id, t); } catch (RemoteException ignored) { } }
                    });
                    if (end(id)) cb.onResult(id, Json.write(r.toMap()));
                    android.util.Log.i(TAG, "respondido " + c.pkg + " pedido=" + id + " rota=" + r.toMap().get("route") + " modelo=" + r.toMap().get("model") + " ms=" + (System.currentTimeMillis() - t0));
                } catch (RemoteException ignored) {
                    // client went away; the answer is simply dropped
                } catch (RuntimeException e) {
                    android.util.Log.w(TAG, "falha pedido=" + id + " " + e.getClass().getSimpleName());
                    fail(id, cb, "internal", "falha interna");
                } finally {
                    inEngine = null;
                    end(id);
                    Reminders.schedule(BridgeService.this);
                }
            }));
            return id;
        }

        @Override public String contract() {
            boolean known = approved(caller());
            return BridgeContract.json(known && Core.get(BridgeService.this).engines.visionAvailable());
        }

        @Override public String askImage(String sessionId, String question, ParcelFileDescriptor image, String mime, int maxTokens, IElonextCallback cb) {
            Caller c = caller();
            Core core = Core.get(BridgeService.this);
            String id = UUID.randomUUID().toString();
            byte[] data = null;
            String problem;
            Set<String> grants = core.clients.grants(c.pkg, c.cert);
            if (!grants.contains(tech.elonext.ai.core.Request.VISION)) problem = "not_approved";
            else if (!core.clients.allowRequest(c.pkg)) problem = "rate_limited";
            else if (question != null && question.length() > MAX_TEXT) problem = "invalid";
            else if (sessionId != null && !sessionId.matches("[A-Za-z0-9._-]{1,64}")) problem = "invalid";
            else if (!core.engines.visionAvailable()) problem = "unavailable";
            else problem = null;
            String detail = null;
            if (image == null) { if (problem == null) problem = "invalid"; }
            else try (ParcelFileDescriptor.AutoCloseInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(image)) {
                if (problem == null) {
                    long size = image.getStatSize();   // -1 for pipes: then the read limit decides
                    if (size > BridgeContract.MAX_IMAGE_BYTES) detail = "imagem maior que 16 MB";
                    else {
                        data = Core.readAll(in, (int) BridgeContract.MAX_IMAGE_BYTES);
                        detail = BridgeContract.checkImage(mime, java.util.Arrays.copyOf(data, Math.min(16, data.length)), data.length);
                    }
                    if (detail != null) problem = "invalid";
                }
            } catch (java.io.IOException e) { problem = "invalid"; detail = "imagem ilegível ou maior que 16 MB"; }
            if (problem != null) {
                core.ai.audit.record("bridge.reject", c.pkg, "imagem: " + problem);
                try { cb.onError(id, problem, detail != null ? detail : message(problem)); } catch (RemoteException ignored) { }
                return id;
            }
            final byte[] img = data;
            final String q = question == null ? "" : question.trim();
            if (!track(c.pkg, id, cb)) return id;
            core.ai.audit.record("bridge.image", c.pkg, img.length + " bytes " + mime);
            running.put(id, core.aiThread.submit(() -> {
                inEngine = id;
                long t0 = System.currentTimeMillis();
                try {
                    tech.elonext.ai.vision.VisualAssistant.Result r = core.vision().understand(img,
                        q.isEmpty() ? tech.elonext.ai.vision.VisualAssistant.Task.DESCRIBE : tech.elonext.ai.vision.VisualAssistant.Task.QUESTION, q,
                        t -> { if (live(id)) try { cb.onPiece(id, t); } catch (RemoteException ignored) { } });
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("route", "VISION"); m.put("text", r.text); m.put("model", r.model);
                    m.put("latencyMs", System.currentTimeMillis() - t0);
                    if (end(id)) cb.onResult(id, Json.write(m));
                } catch (RemoteException ignored) {
                } catch (Exception e) {
                    fail(id, cb, "internal", "a visão não respondeu");
                } finally {
                    inEngine = null;
                    end(id);
                }
            }));
            return id;
        }

        @Override public void cancel(String requestId) {
            Caller c = caller();
            if (requestId == null || !c.pkg.equals(tracker.owner(requestId))) return;   // a client cancels only its own requests
            stop(requestId);
            IElonextCallback cb = callbacks.get(requestId);
            if (cb != null) fail(requestId, cb, "cancelled", "cancelado pelo cliente");
        }

        @Override public String health() {
            if (!approved(caller())) return "{\"ok\":true,\"available\":false,\"reason\":\"not_approved\"}";
            Core core = Core.get(BridgeService.this);
            java.util.List<String> installed = new java.util.ArrayList<>();
            for (Router.Model x : core.engines.installed()) installed.add(x.id);
            tech.elonext.ai.governor.ResourceGovernor.Budget b = core.ai.budget();
            return BridgeContract.health(inEngine != null, tracker.size(), core.engines.loaded(), installed, b.allowGeneration, b.reason);
        }

        @Override public String capabilities() {
            Caller c = caller();
            ClientRegistry.Client cl = Core.get(BridgeService.this).clients.get(c.pkg, c.cert);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("state", cl == null ? "UNKNOWN" : cl.state.name());
            m.put("granted", new java.util.ArrayList<>(cl != null && cl.state == ClientRegistry.State.APPROVED ? cl.granted : java.util.Collections.<String>emptySet()));
            m.put("requested", new java.util.ArrayList<>(cl == null ? java.util.Collections.<String>emptySet() : cl.requested));
            m.put("offered", new java.util.ArrayList<Object>(Request.ALL));
            return Json.write(m);
        }

        @Override public String sessionStatus(String sessionId) {
            Caller c = caller();
            int open = 0;
            for (String id : new java.util.ArrayList<>(callbacks.keySet()))
                if (c.pkg.equals(tracker.owner(id)) && (sessionId == null || sessionId.equals(sessions.get(id)))) open++;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("session", sessionId);
            m.put("open", open);
            m.put("limit", tech.elonext.ai.bridge.RequestTracker.PER_CLIENT);
            return Json.write(m);
        }

        /** Objetivo 73: any client the owner approved with "vocabulary.read" (not only JARVIS), identified by uid + certificate. */
        @Override public String vocabulary() {
            Caller c = caller();
            Core core = Core.get(BridgeService.this);
            return tech.elonext.ai.bridge.SharedContext.vocabulary(core.clients, c.pkg, c.cert, core.ai);
        }

        /** Revision 5: the subject the owner shared, only for a client granted "context.read". */
        @Override public String currentSubject() {
            Caller c = caller();
            Core core = Core.get(BridgeService.this);
            return tech.elonext.ai.bridge.SharedContext.subject(core.clients, c.pkg, c.cert, core.ai);
        }

        @Override public String suggestVocabulary(String form, String meaning) {
            Caller c = caller();
            Core core = Core.get(BridgeService.this);
            if (!core.clients.grants(c.pkg, c.cert).contains(Request.LEARNING)) return "{\"ok\":false,\"state\":\"refused\",\"reason\":\"not_granted\"}";
            String state = core.ai.lexicon.suggest(form, meaning, c.pkg);
            return "{\"ok\":" + !"refused".equals(state) + ",\"state\":" + Json.quote(state) + "}";
        }

        @Override public String status() {
            boolean known = approved(caller());
            Core core = Core.get(BridgeService.this);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("protocol", ElonextClient.PROTOCOL);
            m.put("version", BuildConfig.VERSION_NAME.replace("-lite", ""));
            if (!known) { m.put("models", new java.util.ArrayList<>()); m.put("state", "not_approved"); return Json.write(m); }
            java.util.List<Object> models = new java.util.ArrayList<>();
            for (Router.Model x : core.engines.installed()) models.add(x.id);
            m.put("models", models);
            m.put("loaded", core.engines.loaded());
            m.put("profile", core.ai.budget().effective.name());
            return Json.write(m);
        }
    };

    /** Admits a request (concurrency limits, timeout, death of the client); false = already answered "busy". */
    private boolean track(String pkg, String id, IElonextCallback cb) {
        String busy = tracker.admit(pkg, id, cb.asBinder(), System.currentTimeMillis(), BridgeContract.TIMEOUT_MS);
        if (busy != null) {
            try { cb.onError(id, "busy", "Muitos pedidos ao mesmo tempo; aguarde um terminar."); } catch (RemoteException ignored) { }
            return false;
        }
        callbacks.put(id, cb);
        IBinder.DeathRecipient gone = () -> { stop(id); end(id); };
        deaths.put(id, gone);
        try { cb.asBinder().linkToDeath(gone, 0); } catch (RemoteException e) { stop(id); end(id); return false; }   // already dead
        try { timers.schedule(() -> {
            if (tracker.owner(id) == null) return;
            stop(id);
            fail(id, cb, "timeout", "O pedido passou de " + BridgeContract.TIMEOUT_MS / 1000 + " s e foi cancelado.");
        }, BridgeContract.TIMEOUT_MS, TimeUnit.MILLISECONDS); }
        catch (java.util.concurrent.RejectedExecutionException e) { fail(id, cb, "cancelled", CLOSED); return false; }   // the service is ending
        return true;
    }

    /** Stops a request: out of the queue if waiting, the engine's current generation if it is the one running. */
    private void stop(String id) {
        Future<?> f = running.get(id);
        if (f != null) f.cancel(false);
        if (id.equals(inEngine)) Core.get(this).ai.cancel();
    }

    private boolean live(String id) { return tracker.owner(id) != null; }

    /** Ends the request once; true only for the first caller, so a request gets exactly one final event. */
    private boolean end(String id) {
        running.remove(id);
        sessions.remove(id);
        IElonextCallback cb = callbacks.remove(id);
        IBinder.DeathRecipient gone = deaths.remove(id);
        if (cb != null && gone != null) try { cb.asBinder().unlinkToDeath(gone, 0); } catch (java.util.NoSuchElementException ignored) { /* it died first */ }
        return tracker.finish(id);
    }

    private void fail(String id, IElonextCallback cb, String code, String msg) {
        if (end(id)) try { cb.onError(id, code, msg); } catch (RemoteException ignored) { }
    }

    @Override public void onDestroy() {
        timers.shutdownNow();   // first: a request that arrives now is refused by track() instead of staying without an end
        for (Map.Entry<String, IElonextCallback> e : new java.util.ArrayList<>(callbacks.entrySet())) { stop(e.getKey()); fail(e.getKey(), e.getValue(), "cancelled", CLOSED); }
        super.onDestroy();
    }

    private static String message(String code) {
        switch (code) {
            case "not_approved": return "Cliente ainda não aprovado pelo proprietário em ELONEXT › Ajustes › Privacidade e permissões › Aplicativos conectados.";
            case "rate_limited": return "Muitas solicitações; tente em um minuto.";
            case "unavailable": return "Esta versão do ELONEXT não descreve imagens.";
            default: return "Pedido inválido (texto vazio, longo demais ou sessão inválida).";
        }
    }

    @Override public IBinder onBind(Intent intent) { return binder; }
}
