package tech.elonext.ai.central.security;

import javax.net.ssl.*;
import java.security.*;
import java.security.cert.*;

/**
 * TLS where the only accepted certificate is the one whose public key is the central's. Stricter than the usual check: no
 * certificate authority can stand in for the central. During the pairing, when the key is not known yet, {@link #first}
 * records the key it saw and {@link Pairing} decides whether it is the owner's computer; nothing private is sent before that.
 */
public final class PinnedTls {
    private final String pin;
    private volatile PublicKey seen;
    private final SSLSocketFactory factory;

    public static PinnedTls to(String pin) throws GeneralSecurityException {
        if (pin == null || pin.isEmpty()) throw new GeneralSecurityException("central sem chave conhecida");
        return new PinnedTls(pin);
    }

    public static PinnedTls first() throws GeneralSecurityException { return new PinnedTls(null); }

    private PinnedTls(String pin) throws GeneralSecurityException {
        this.pin = pin;
        SSLContext c = SSLContext.getInstance("TLS");
        c.init(null, new TrustManager[] {new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException { throw new CertificateException("não é um servidor"); }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException { check(chain); }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, null);
        factory = c.getSocketFactory();
    }

    private void check(java.security.cert.Certificate[] chain) throws CertificateException {
        if (chain == null || chain.length == 0) throw new CertificateException("sem certificado");
        PublicKey k = chain[0].getPublicKey();
        String expected = pin != null ? pin : seen == null ? null : Keys.pin(seen);   // one pairing talks to one key only
        if (expected != null && !Pairing.same(Keys.utf8(expected), Keys.utf8(Keys.pin(k)))) throw new CertificateException("o computador que respondeu não é a central conectada");
        seen = k;
    }

    /** The key of the computer on the other side of this connection. */
    public PublicKey seen() { return seen; }

    public void apply(HttpsURLConnection c) {
        c.setSSLSocketFactory(factory);
        // The central is known by its key, not by an address that changes with the router: the same check, on the session.
        c.setHostnameVerifier((host, session) -> { try { check(session.getPeerCertificates()); return true; } catch (CertificateException | SSLPeerUnverifiedException e) { return false; } });
    }
}
