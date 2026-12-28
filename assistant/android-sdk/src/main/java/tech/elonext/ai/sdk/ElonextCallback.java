package tech.elonext.ai.sdk;

/**
 * Base for callbacks: every event is a no-op until overridden. A client that extends this class instead of
 * {@code IElonextCallback.Stub} keeps compiling when a later revision appends an event (revision 3 added
 * {@link #onProgress}). The service calls each event on a Binder thread; post to the UI thread yourself.
 */
public abstract class ElonextCallback extends IElonextCallback.Stub {
    @Override public void onStage(String requestId, String stage) { }
    @Override public void onPiece(String requestId, String text) { }
    @Override public void onResult(String requestId, String responseJson) { }
    @Override public void onError(String requestId, String code, String message) { }
    /** Revision 3: fraction 0..1, or -1 when the stage has no measurable progress (never a guessed percentage). */
    @Override public void onProgress(String requestId, String stage, float fraction) { }
}
