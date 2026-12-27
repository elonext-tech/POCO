package tech.elonext.ai.onnx;

import java.io.File;
import java.io.IOException;
import tech.elonext.ai.vision.Tensor;
import tech.elonext.ai.vision.TensorModel;
import tech.elonext.ai.vision.owner.MultiTensorModel;

/**
 * One ONNX model loaded in the ONNX Runtime that the app already ships (libonnxruntime.so 1.28.2, shared
 * with sherpa-onnx), through the thin libelxort JNI bridge (ADR-021). Inputs are copied in, outputs copied
 * out; a closed session refuses further runs. Not kept loaded: the owner closes it when the task ends.
 */
public final class OnnxSession implements TensorModel, MultiTensorModel {
    public static final int FLOAT = 1, UINT8 = 2, INT32 = 6, INT64 = 7;

    /** Result of a general run: data (float[], long[] or int[]) and shape of each requested output. */
    public static final class Output {
        public final Object data;
        public final long[] shape;

        Output(Object data, long[] shape) { this.data = data; this.shape = shape; }

        public float[] floats() { return (float[]) data; }
    }

    private long handle;
    private final String[] inputs, outputs;
    public final String path;
    private final int threads;
    private final boolean arena;
    private volatile boolean npu;

    private static volatile boolean preferNpu;

    /**
     * The owner's switch (capability 124): new sessions try Android's NNAPI first, which hands the operations it supports
     * to the NPU, DSP or GPU drivers of the phone. Missing provider, refused model or a failed run: the session is (re)opened
     * on the CPU, the path used before. Off by default; nothing about speed is assumed until it is measured on the phone.
     */
    public static void preferNpu(boolean on) { preferNpu = on; }
    public static boolean prefersNpu() { return preferNpu; }
    /** True while this session runs through NNAPI. */
    public boolean onNpu() { return npu; }

    private OnnxSession(long handle, String path, int threads, boolean arena, boolean npu) {
        this.handle = handle;
        this.path = path;
        this.threads = threads;
        this.arena = arena;
        this.npu = npu;
        inputs = nInputNames(handle);
        outputs = nOutputNames(handle);
    }

    /**
     * @param threads intra-op threads (2 on the phone keeps cores free for voice and UI)
     * @param arena   keep ONNX Runtime's CPU arena: faster repeated runs, but memory is held until close
     */
    public static OnnxSession open(File model, int threads, boolean arena) throws IOException {
        NativeLoader.load();
        if (!model.isFile()) throw new IOException("modelo ausente: " + model.getName());
        String p = model.getAbsolutePath();
        if (preferNpu) {
            long h = nCreateNpu(p, threads, 1, arena);
            if (h != 0) return new OnnxSession(h, p, threads, arena, true);
        }
        return new OnnxSession(nCreate(p, threads, 1, arena), p, threads, arena, false);
    }

    public static String runtimeVersion() {
        NativeLoader.load();
        return nVersion();
    }

    public String[] inputNames() { return inputs.clone(); }

    public String[] outputNames() { return outputs.clone(); }

    /** Element type ({@link #FLOAT}, {@link #INT64}, …) and dimensions (-1 = dynamic) of input i. */
    public synchronized long[] inputInfo(int i) throws IOException {
        check();
        return nInputInfo(handle, i);
    }

    @Override
    public synchronized Tensor run(Tensor input) throws IOException {
        check();
        Object[] r = exec(new String[] {inputs[0]}, new Object[] {input.data}, new long[][] {input.shape}, new String[] {outputs[0]});
        if (!(r[0] instanceof float[])) throw new IOException("saída do modelo não é float32");
        return new Tensor((float[]) r[0], (long[]) r[1]);
    }

    /** Several float32 outputs of the first input (YuNet has twelve), in the order asked. */
    @Override
    public synchronized Tensor[] run(Tensor input, String... wanted) throws IOException {
        check();
        Object[] r = exec(new String[] {inputs[0]}, new Object[] {input.data}, new long[][] {input.shape}, wanted);
        Tensor[] out = new Tensor[wanted.length];
        for (int i = 0; i < out.length; i++) {
            if (!(r[2 * i] instanceof float[])) throw new IOException("saída " + wanted[i] + " não é float32");
            out[i] = new Tensor((float[]) r[2 * i], (long[]) r[2 * i + 1]);
        }
        return out;
    }

    /** General run: named inputs (float[], long[], int[] or byte[] with their shapes) and the outputs wanted. */
    public synchronized Output[] run(String[] names, Object[] data, long[][] shapes, String[] wanted) throws IOException {
        check();
        Object[] r = exec(names, data, shapes, wanted);
        Output[] out = new Output[wanted.length];
        for (int i = 0; i < out.length; i++) out[i] = new Output(r[2 * i], (long[]) r[2 * i + 1]);
        return out;
    }

    /** One run; a failure on NNAPI reopens the model on the CPU and repeats the run once there. */
    private Object[] exec(String[] names, Object[] data, long[][] shapes, String[] wanted) throws IOException {
        try {
            return nRun(handle, names, data, shapes, wanted);
        } catch (IOException | RuntimeException e) {
            if (!npu) throw e;
            long cpu = nCreate(path, threads, 1, arena);
            nRelease(handle);
            handle = cpu;
            npu = false;
            return nRun(handle, names, data, shapes, wanted);
        }
    }

    private void check() throws IOException {
        if (handle == 0) throw new IOException("sessão ONNX encerrada");
    }

    @Override
    public synchronized void close() {
        if (handle != 0) {
            nRelease(handle);
            handle = 0;
        }
    }

    private static native String nVersion();
    private static native long nCreateNpu(String path, int intraThreads, int interThreads, boolean arena);
    private static native long nCreate(String path, int intraThreads, int interThreads, boolean arena) throws IOException;
    private static native String[] nInputNames(long h);
    private static native String[] nOutputNames(long h);
    private static native long[] nInputInfo(long h, int index) throws IOException;
    private static native Object[] nRun(long h, String[] names, Object[] data, long[][] shapes, String[] outputs) throws IOException;
    private static native void nRelease(long h);
}
