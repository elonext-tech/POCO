package tech.elonext.ai.onnx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.vision.Tensor;

/**
 * Capability 124: the owner's NPU switch. The host ONNX Runtime has no NNAPI, so this proves only the fallback:
 * with the switch on, a model still opens on the CPU and gives exactly the CPU answer. NNAPI itself runs only on the phone.
 */
class NpuFallbackIT {
    @Test void switchOnWithoutNnapiFallsBackToTheCpuWithTheSameAnswer() throws Exception {
        File model = SeeFiles.model("objects-tiny.onnx");
        float[] px = new float[3 * 416 * 416];
        for (int i = 0; i < px.length; i++) px[i] = (i % 97) / 97f;
        Tensor in = new Tensor(px, new long[] {1, 3, 416, 416});
        float[] cpu;
        try (OnnxSession s = OnnxSession.open(model, 2, false)) {
            assertFalse(s.onNpu());
            cpu = s.run(in).data;
        }
        try {
            OnnxSession.preferNpu(true);
            try (OnnxSession s = OnnxSession.open(model, 2, false)) {
                assertFalse(s.onNpu(), "o ONNX Runtime do host não tem NNAPI");
                float[] again = s.run(in).data;
                assertEquals(cpu.length, again.length);
                assertArrayEquals(cpu, again, 0f);
            }
        } finally {
            OnnxSession.preferNpu(false);
        }
        System.out.println("NPU desligada no host: mesma saída da CPU, " + cpu.length + " valores; " + Arrays.toString(Arrays.copyOf(cpu, 3)));
    }
}
