package tech.elonext.ai.voice;

/**
 * The assistant's mouth: the own neural voice ({@link SpeechOutput}) or the phone's ({@link UtteranceOutput}).
 * Both speak chunk by chunk, belong to one answer at a time and stop at once.
 */
public interface SpokenOutput {
    /** Starts a new answer and returns its generation; what was queued or playing before is dropped. */
    long begin();
    /** Queues a chunk of that answer; ignored when the answer is no longer the current one. */
    void enqueue(long gen, SpeechPlanner.Chunk c);
    /** Barge-in, "pare", a new request: silence now. */
    void cancel();
    boolean speaking();
    void setSpeed(float s);
    void setVolume(float v);
    void close();
}
