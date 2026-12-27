package tech.elonext.ai.vision;

import java.io.IOException;

/**
 * A loaded single-input vision model (detector, recognizer, classifier). The runtime behind it (ONNX
 * Runtime through libelxort on Android and on the host) is outside this pure-Java module, so every rule
 * around it (pre-processing, decoding, layout) is tested on the JVM. Implementations are closed when the
 * resource governor unloads them: no vision model stays resident between uses.
 */
public interface TensorModel extends AutoCloseable {
    /** Runs the model on one input tensor and returns its first output. */
    Tensor run(Tensor input) throws IOException;

    @Override
    void close();
}
