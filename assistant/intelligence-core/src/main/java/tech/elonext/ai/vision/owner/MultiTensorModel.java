package tech.elonext.ai.vision.owner;

import java.io.IOException;
import tech.elonext.ai.vision.Tensor;

/**
 * A loaded single-input model whose answer is spread over several named outputs (YuNet has twelve). The ONNX Runtime
 * behind it lives in onnx-bridge, so every rule around it is tested on the JVM with stand-ins. Closed after each look.
 */
public interface MultiTensorModel extends AutoCloseable {
    /** Runs the model on its first input and returns the wanted outputs, in the order asked. */
    Tensor[] run(Tensor input, String... outputs) throws IOException;

    @Override
    void close();
}
