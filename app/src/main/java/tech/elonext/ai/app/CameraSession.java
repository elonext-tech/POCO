package tech.elonext.ai.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Size;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * One open camera (Camera2, no extra library): a preview on the screen and one JPEG in memory per request. Every
 * callback comes on the camera's own thread. {@link #close} may be called at any moment and from any thread.
 */
final class CameraSession {
    /** Enough for small print, within the OCR's own pixel budget. */
    private static final long MAX_JPEG = Vision.MAX_PIXELS;
    private static final long SETTLE_MS = 2500, SHOT_MS = 6000;

    private final CameraManager manager;
    /**
     * One thread for every session and never ended: a session closed while Android was still opening the camera must
     * receive that camera to close it, and the next one opens only after the previous has let go.
     */
    private static final Handler H = handler();
    private final Handler h = H;
    private final Consumer<String> failed;
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader reader, small;
    private final boolean live;
    private Consumer<tech.elonext.ai.vision.RgbImage> peeking;
    private Surface preview;
    private Consumer<byte[]> want;
    private boolean taking, closed, settled, focus;
    private long startedAt;
    private int sensor, facing, frames;
    private volatile int held;   // how the phone is held, in degrees

    /** @param live also delivers small pictures on request ({@link #peek}); costs one more camera stream */
    CameraSession(Context c, boolean live, Consumer<String> failed) {
        this.live = live;
        manager = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        this.failed = failed;
    }

    private static Handler handler() {
        HandlerThread t = new HandlerThread("elx-camera");
        t.start();
        return new Handler(t.getLooper());
    }

    /** The camera on this side, or null when the phone has none. */
    static String find(CameraManager m, boolean front) throws CameraAccessException {
        for (String id : m.getCameraIdList()) {
            Integer f = m.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (f != null && f == (front ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK)) return id;
        }
        return null;
    }

    void held(int degrees) { held = degrees; }

    /** Opens the camera and starts the preview; {@code ready} receives the preview size (landscape) once chosen. */
    @SuppressLint("MissingPermission")   // the activity asks for CAMERA and calls this only when it is granted
    void open(boolean front, SurfaceTexture view, Consumer<Size> ready) {
        h.post(() -> {
            if (closed) return;
            try {
                String id = find(manager, front);
                if (id == null) { fail(front ? "Este celular não tem câmera frontal." : "Este celular não tem câmera traseira."); return; }
                CameraCharacteristics k = manager.getCameraCharacteristics(id);
                StreamConfigurationMap map = k.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map == null) { fail("A câmera não respondeu."); return; }
                Integer so = k.get(CameraCharacteristics.SENSOR_ORIENTATION), lf = k.get(CameraCharacteristics.LENS_FACING);
                sensor = so == null ? 90 : so;
                facing = lf == null ? CameraCharacteristics.LENS_FACING_BACK : lf;
                int[] af = k.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                focus = af != null && Arrays.stream(af).anyMatch(m -> m == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                Size jpeg = pick(map.getOutputSizes(ImageFormat.JPEG), MAX_JPEG, null), show = pick(map.getOutputSizes(SurfaceTexture.class), 1440L * 1080, jpeg);
                view.setDefaultBufferSize(show.getWidth(), show.getHeight());
                preview = new Surface(view);
                reader = ImageReader.newInstance(jpeg.getWidth(), jpeg.getHeight(), ImageFormat.JPEG, 2);
                reader.setOnImageAvailableListener(this::arrived, h);
                if (live) {
                    Size s = pick(map.getOutputSizes(ImageFormat.YUV_420_888), 640L * 480, jpeg);
                    small = ImageReader.newInstance(s.getWidth(), s.getHeight(), ImageFormat.YUV_420_888, 2);
                    small.setOnImageAvailableListener(this::peeked, h);
                }
                ready.accept(show);
                manager.openCamera(id, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice d) { if (closed) { d.close(); return; } device = d; start(); }
                    @Override public void onDisconnected(CameraDevice d) { d.close(); fail("Outro aplicativo está usando a câmera."); }
                    @Override public void onError(CameraDevice d, int e) { d.close(); fail(e == ERROR_CAMERA_IN_USE || e == ERROR_MAX_CAMERAS_IN_USE ? "Outro aplicativo está usando a câmera." : "A câmera parou de responder."); }
                }, h);
            } catch (CameraAccessException | SecurityException | IllegalArgumentException | IllegalStateException e) { fail("Não consegui abrir a câmera."); }
        });
    }

    /** The largest size within the budget, in the same shape as {@code like} (or 4:3) when there is one. */
    private static Size pick(Size[] all, long budget, Size like) {
        double shape = like == null ? 4 / 3.0 : like.getWidth() / (double) like.getHeight();
        Size best = null, any = null;
        for (Size s : all) {
            long area = (long) s.getWidth() * s.getHeight();
            if (any == null || area < (long) any.getWidth() * any.getHeight()) any = s;
            if (area > budget || Math.abs(s.getWidth() / (double) s.getHeight() - shape) > 0.02) continue;
            if (best == null || area > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best != null ? best : any;
    }

    private void start() {
        try {
            device.createCaptureSession(small == null ? Arrays.asList(preview, reader.getSurface()) : Arrays.asList(preview, reader.getSurface(), small.getSurface()), new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    if (closed || device == null) return;
                    session = s;
                    try {
                        CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        b.addTarget(preview);
                        if (focus) b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                        startedAt = SystemClock.elapsedRealtime();
                        s.setRepeatingRequest(b.build(), watch, h);
                    } catch (CameraAccessException | IllegalStateException e) { fail("A câmera parou de responder."); }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) { fail("Não consegui iniciar a câmera."); }
            }, h);
        } catch (CameraAccessException | IllegalStateException e) { fail("Não consegui iniciar a câmera."); }
    }

    /** A picture is taken only after light and focus settle (or after a limit), so the first one is not dark or blurred. */
    private final CameraCaptureSession.CaptureCallback watch = new CameraCaptureSession.CaptureCallback() {
        @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult t) {
            frames++;
            Integer ae = t.get(CaptureResult.CONTROL_AE_STATE), af = t.get(CaptureResult.CONTROL_AF_STATE);
            boolean light = ae == null || ae == CaptureResult.CONTROL_AE_STATE_CONVERGED || ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED || ae == CaptureResult.CONTROL_AE_STATE_LOCKED;
            boolean sharp = !focus || af == null || af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED || af == CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED || af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED;
            settled = frames > 5 && light && sharp || SystemClock.elapsedRealtime() - startedAt > SETTLE_MS;
            if (settled && want != null && !taking) take();
        }
    };

    /** One JPEG, in memory only, handed over once. A newer request replaces an older one that was not taken yet. */
    void shoot(Consumer<byte[]> got) {
        h.post(() -> {
            if (closed) return;
            want = got;
            h.removeCallbacks(late);
            h.postDelayed(late, SHOT_MS);
        });
    }

    private final Runnable late = () -> { if (want != null) { want = null; taking = false; fail("A câmera não entregou a imagem."); } };

    private void take() {
        taking = true;
        try {
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(reader.getSurface());
            if (focus) b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            b.set(CaptureRequest.JPEG_ORIENTATION, upright());
            session.capture(b.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, CaptureFailure f) { taking = false; }   // tried again on the next frame, until the limit
            }, h);
        } catch (CameraAccessException | IllegalStateException e) { taking = false; fail("A câmera parou de responder."); }
    }

    /** Clockwise degrees that make the sensor's picture upright, from how the phone is held. */
    private int upright() {
        int turn = (held + 45) / 90 * 90;
        return (sensor + (facing == CameraCharacteristics.LENS_FACING_FRONT ? -turn : turn) + 360) % 360;
    }

    /**
     * One small upright picture (about 640×480) for live vision, without the full-size capture. {@code got} receives null
     * when the camera could not deliver it; it may never be called if the session closes meanwhile.
     */
    void peek(Consumer<tech.elonext.ai.vision.RgbImage> got) {
        h.post(() -> {
            if (closed || !live) return;
            if (session == null || small == null || !settled) { got.accept(null); return; }
            peeking = got;
            try {
                CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                b.addTarget(preview);
                b.addTarget(small.getSurface());
                if (focus) b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                session.capture(b.build(), null, h);
            } catch (CameraAccessException | IllegalStateException e) { peeking = null; got.accept(null); }
        });
    }

    private void peeked(ImageReader r) {
        tech.elonext.ai.vision.RgbImage img = null;
        Consumer<tech.elonext.ai.vision.RgbImage> to = peeking;
        try (Image i = r.acquireLatestImage()) {
            if (i != null && to != null) {
                Image.Plane[] p = i.getPlanes();
                img = tech.elonext.ai.vision.Yuv.toRgb(p[0].getBuffer(), p[0].getRowStride(), p[0].getPixelStride(), p[1].getBuffer(), p[2].getBuffer(),
                    p[1].getRowStride(), p[1].getPixelStride(), i.getWidth(), i.getHeight()).rotate(upright() / 90);
            }
        } catch (IllegalStateException e) { img = null; }
        if (to == null) return;
        peeking = null;
        to.accept(img);
    }

    private void arrived(ImageReader r) {
        byte[] data = null;
        try (Image i = r.acquireLatestImage()) {
            if (i != null) { ByteBuffer b = i.getPlanes()[0].getBuffer(); data = new byte[b.remaining()]; b.get(data); }
        } catch (IllegalStateException e) { data = null; }
        taking = false;
        Consumer<byte[]> to = want;
        if (data == null || to == null) return;
        want = null;
        h.removeCallbacks(late);
        to.accept(data);
    }

    private void fail(String why) { if (!closed) failed.accept(why); }

    void close() {
        h.post(() -> {
            if (closed) return;
            closed = true;
            want = null;
            h.removeCallbacks(late);
            try { if (session != null) session.close(); } catch (IllegalStateException ignored) { }
            if (device != null) device.close();
            peeking = null;
            if (reader != null) reader.close();
            if (small != null) small.close();
            if (preview != null) preview.release();
        });
    }
}
