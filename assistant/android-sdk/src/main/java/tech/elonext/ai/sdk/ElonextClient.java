package tech.elonext.ai.sdk;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.IBinder;
import android.os.RemoteException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Connects to ELONEXT AI's Neural Bridge. Before binding it checks that the installed
 * tech.elonext.ai is signed by the certificate the integrating app expects, so a look-alike app with
 * the same package name cannot receive the client's requests.
 *
 * <pre>
 * ElonextClient c = new ElonextClient(context, EXPECTED_CERT_SHA256);
 * c.connect(listener);             // then c.bridge().hello(...), c.bridge().ask(...)
 * </pre>
 */
public final class ElonextClient {
    public static final String PACKAGE = "tech.elonext.ai";
    public static final String ACTION = "tech.elonext.ai.action.NEURAL_BRIDGE";
    public static final int PROTOCOL = 1;
    /**
     * Additions this SDK knows: 2 = contract(), askImage(), "vision"; 3 (0.6.0) = health(), capabilities(),
     * sessionStatus(), onProgress and "documents.read"; 4 (0.7.0) = vocabulary(), suggestVocabulary() and "vocabulary.read"; 5 = currentSubject(), "context.read" and the
     * owner's name preferences in vocabulary(). The service reports its own in contract(); call a method only
     * when {@link #serviceRevision()} is at least its revision.
     */
    public static final int REVISION = 5;
    /** Put in hello()'s list so a revision-3 service sends onProgress to this client (older services ignore it). */
    public static final String DECLARE_REVISION = "rev:" + REVISION;
    public static final String CHAT = "chat", MEMORY_READ = "memory.read", MEMORY_WRITE = "memory.write",
        KNOWLEDGE_READ = "knowledge.read", REMINDERS = "reminders", LEARNING = "learning.write", DEVICE = "device.delegate",
        VISION = "vision", DOCUMENTS_READ = "documents.read", VOCABULARY_READ = "vocabulary.read", CONTEXT_READ = "context.read";

    public interface Listener {
        void onConnected(IElonextBridge bridge);
        void onDisconnected(String reason);
    }

    private final Context context;
    private final String expectedCert;
    private volatile IElonextBridge bridge;
    private volatile int serviceRevision;
    private ServiceConnection connection;

    /** @param expectedCertSha256 lowercase hex SHA-256 of ELONEXT AI's signing certificate (shown in its Diagnóstico screen). */
    public ElonextClient(Context context, String expectedCertSha256) {
        this.context = context.getApplicationContext();
        this.expectedCert = expectedCertSha256 == null ? "" : expectedCertSha256.toLowerCase(Locale.ROOT).replace(":", "");
    }

    public IElonextBridge bridge() { return bridge; }

    /** The service's contract revision: 1 for services that predate contract(), 0 when not connected. */
    public int serviceRevision() { return serviceRevision; }

    /** Returns null when the service may be used, otherwise the reason it must not. */
    public String verifyService() {
        try {
            String actual = certSha256(context.getPackageManager(), PACKAGE);
            if (actual == null) return "ELONEXT AI tem mais de um signatário ou nenhum";
            if (!actual.equals(expectedCert)) return "assinatura do ELONEXT AI não confere (" + actual.substring(0, 16) + "…)";
            return null;
        } catch (PackageManager.NameNotFoundException e) {
            return "ELONEXT AI não está instalado";
        }
    }

    public boolean connect(final Listener listener) {
        String problem = verifyService();
        if (problem != null) { listener.onDisconnected(problem); return false; }
        connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                IElonextBridge b = IElonextBridge.Stub.asInterface(service);
                try {
                    if (b.protocolVersion() != PROTOCOL) { listener.onDisconnected("versão de protocolo incompatível"); return; }
                } catch (RemoteException e) { listener.onDisconnected("serviço indisponível"); return; }
                serviceRevision = revisionOf(b);
                bridge = b;
                listener.onConnected(b);
            }
            // The system rebinds by itself after the service process dies (BIND_AUTO_CREATE); onServiceConnected comes again.
            @Override public void onServiceDisconnected(ComponentName name) { bridge = null; serviceRevision = 0; listener.onDisconnected("serviço encerrado; reconectando"); }
            // A dead binding never comes back by itself: unbind and bind once more, no loop.
            @Override public void onBindingDied(ComponentName name) {
                bridge = null; serviceRevision = 0;
                listener.onDisconnected("conexão perdida; tentando de novo uma vez");
                ServiceConnection self = this;
                try { context.unbindService(self); } catch (IllegalArgumentException ignored) { }
                if (connection == self && !context.bindService(new Intent(ACTION).setPackage(PACKAGE), self, Context.BIND_AUTO_CREATE))
                    listener.onDisconnected("não foi possível reconectar");
            }
        };
        Intent i = new Intent(ACTION).setPackage(PACKAGE);
        boolean ok = context.bindService(i, connection, Context.BIND_AUTO_CREATE);
        if (!ok) listener.onDisconnected("não foi possível conectar ao serviço");
        return ok;
    }

    /** Revision 2 services answer contract(); older ones fail the call, which means revision 1. */
    static int revisionOf(IElonextBridge b) {
        try {
            String c = b.contract();
            if (c == null) return 1;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"revision\"\\s*:\\s*(\\d+)").matcher(c);
            return m.find() ? Integer.parseInt(m.group(1)) : 1;
        } catch (RemoteException | RuntimeException e) { return 1; }
    }

    public void disconnect() {
        if (connection != null) { try { context.unbindService(connection); } catch (IllegalArgumentException ignored) { } }
        connection = null; bridge = null;
    }

    public static List<String> allCapabilities() { return Arrays.asList(CHAT, MEMORY_READ, MEMORY_WRITE, KNOWLEDGE_READ, REMINDERS, LEARNING, DEVICE, VISION, DOCUMENTS_READ, VOCABULARY_READ, CONTEXT_READ); }

    /** SHA-256 of the single signing certificate of a package, or null if it has several (rejected). */
    @SuppressWarnings("deprecation")
    public static String certSha256(PackageManager pm, String pkg) throws PackageManager.NameNotFoundException {
        Signature[] sigs;
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
            if (pi.signingInfo == null || pi.signingInfo.hasMultipleSigners()) return null;
            sigs = pi.signingInfo.getSigningCertificateHistory();
            if (sigs == null || sigs.length == 0) return null;
            sigs = new Signature[] {sigs[sigs.length - 1]};   // current certificate (after rotation)
        } else {
            sigs = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures;
            if (sigs == null || sigs.length != 1) return null;
        }
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray());
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format(Locale.ROOT, "%02x", x));
            return b.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
