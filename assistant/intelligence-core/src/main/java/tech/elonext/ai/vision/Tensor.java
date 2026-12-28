package tech.elonext.ai.vision;

import java.util.Arrays;

/** A dense float32 tensor (row-major) with its shape, as exchanged with an inference runtime. */
public final class Tensor {
    public final float[] data;
    public final long[] shape;

    public Tensor(float[] data, long... shape) {
        long n = 1;
        for (long d : shape) {
            if (d <= 0) throw new IllegalArgumentException("dimensão inválida: " + Arrays.toString(shape));
            n *= d;
        }
        if (n != data.length) throw new IllegalArgumentException("forma " + Arrays.toString(shape) + " não confere com " + data.length + " valores");
        this.data = data;
        this.shape = shape.clone();
    }

    public int dim(int i) { return (int) shape[i]; }

    public int rank() { return shape.length; }
}
