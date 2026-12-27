package tech.elonext.ai.sdk;

import tech.elonext.ai.sdk.IElonextCallback;
import android.os.ParcelFileDescriptor;

/**
 * Neural Bridge, protocol 1. The service identifies the caller by its Binder uid (package and signing
 * certificate), never by anything the caller sends. New clients start pending; the owner approves them
 * and chooses their capabilities inside ELONEXT AI.
 */
interface IElonextBridge {
    int protocolVersion();
    /** Registers or refreshes this client. Returns {"state","granted":[...],"requested":[...]} as JSON. */
    String hello(in List<String> requestedCapabilities);
    /** Queues a request and returns its id; results arrive on the callback. */
    String ask(String sessionId, String text, int maxTokens, IElonextCallback callback);
    void cancel(String requestId);
    /** Non-personal status: protocol, installed models, loaded model, resource profile. JSON. */
    String status();

    // ---- Revision 2: appended only, so revision-1 clients keep their transaction codes. ----
    /** The contract: {"protocol":1,"revision":2,"methods":[...],"capabilities":[...],"features":{...},"limits":{...}}. */
    String contract();
    /**
     * One image (PNG, JPEG or WebP, up to 16 MB) sent by file descriptor, never copied through the Binder buffer.
     * Needs the "vision" capability. An empty question asks for a description. Nothing is stored.
     * The descriptor is closed by the service. Results arrive on the callback like ask().
     */
    String askImage(String sessionId, String question, in ParcelFileDescriptor image, String mime, int maxTokens, IElonextCallback callback);

    // ---- Revision 3 (0.6.0): appended only; revision 1 and 2 clients keep their transaction codes. ----
    /** Non-personal health: {"ok","busy","queued","loaded","installed","available","reason"?}. "available" = a model can answer now. */
    String health();
    /** This caller's own state: {"state","granted":[...],"requested":[...],"offered":[...]}. */
    String capabilities();
    /** This caller's requests still open, optionally of one session: {"session","open":n,"limit":n}. */
    String sessionStatus(String sessionId);

    // ---- Revision 4 (0.7.0): appended only. ----
    /** The owner's active vocabulary as versioned JSON {"format","version","entries":[...]}; needs "vocabulary.read". */
    String vocabulary();
    /**
     * Suggests a meaning the owner taught the calling app ("zap" = "whatsapp"); needs "learning.write". It never
     * overrides what the owner taught ELONEXT: it waits in ELONEXT's vocabulary screen until the owner confirms it.
     * Returns {"ok":bool,"state":"candidate"|"exists"|"refused","reason"?}.
     */
    String suggestVocabulary(String form, String meaning);

    // ---- Revision 5: appended only. ----
    /**
     * The subject the owner shared with ELONEXT from another app ("Compartilhar" or "Perguntar ao ELONEXT"), redacted
     * and expiring: {"ok":true,"subject":{"text","at","expiresAt"}|null}. Needs "context.read", which the owner grants
     * per app; never says which app it came from. vocabulary() also carries "names" (assistant, owner) since revision 5.
     */
    String currentSubject();
}
