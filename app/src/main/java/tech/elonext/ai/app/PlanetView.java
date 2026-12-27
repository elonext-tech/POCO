package tech.elonext.ai.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;
import tech.elonext.ai.design.PlanetMotion;
import tech.elonext.ai.design.PlanetQuality;
import tech.elonext.ai.design.PlanetRaster;

/**
 * The neural planet (Neural Planet 3D, Titanium Edition) on the screen.
 * <p>States come only from the real engine ({@link PlanetMotion}); how much is drawn comes from
 * {@link PlanetQuality}, re-planned on every state change and at most every 5 s while animated:</p>
 * <ul>
 *   <li>ANIMATED: an OpenGL ES 3 surface ({@link PlanetShader}) redrawn on demand, paced by Choreographer
 *       to the plan's frame rate (never a free-running loop), at the plan's resolution;</li>
 *   <li>STATIC: the GL surface is removed (its context and buffers are freed) and one frame is drawn in software
 *       ({@link PlanetRaster}) on a low-priority thread, again only when the state changes;</li>
 *   <li>SUSPENDED: nothing is drawn; the last still frame stays on screen.</li>
 * </ul>
 * If OpenGL ES 3 cannot start, the view stays on software still frames for good and says so in the diagnostic.
 * It keeps simple counters (frames drawn, average GPU-submission time) so the owner can compare in Sistema &gt;
 * Diagnóstico; they are measurements of this device, not estimates.
 */
final class PlanetView extends FrameLayout implements Choreographer.FrameCallback {
    interface Snapshots { tech.elonext.ai.governor.DeviceSnapshot get(); }

    private final PlanetMotion motion = new PlanetMotion();
    private final Object lock = new Object();
    private final ImageView still;
    private final Snapshots snapshots;
    private final HandlerThread rasterThread;
    private final Handler raster;
    private GLSurfaceView gl;
    private boolean glFailed, resumed = true, generating, choreographing;
    private PlanetQuality.Profile profile = PlanetQuality.Profile.SMART;
    private PlanetQuality.Plan plan;
    private long lastPlan, lastRender;
    private int stillVersion;
    // Measurements (this device): frames drawn on the GPU and the CPU time spent submitting them.
    private long glFrames, glNanos, stillFrames, stillNanos;

    PlanetView(Context c, Snapshots snapshots) {
        super(c);
        this.snapshots = snapshots;
        still = new ImageView(c);
        still.setScaleType(ImageView.ScaleType.FIT_CENTER);
        still.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(still, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        rasterThread = new HandlerThread("planet-still", android.os.Process.THREAD_PRIORITY_LOWEST);
        rasterThread.start();
        raster = new Handler(rasterThread.getLooper());
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        motion.motionScale(animatorScale());
        setContentDescription("Planeta: em repouso");
    }

    // ------------------------------------------------------------------ inputs from the engine

    void state(PlanetMotion.State s) {
        long now = SystemClock.uptimeMillis();
        synchronized (lock) { motion.set(s, now); }
        announce();
        replan(true);
    }

    PlanetMotion.State state() { synchronized (lock) { return motion.state(); } }

    void mic(double dbfs, boolean speech) { synchronized (lock) { motion.micLevel(dbfs, speech, SystemClock.uptimeMillis()); } }
    void speech(float rms) { synchronized (lock) { motion.speechLevel(rms, SystemClock.uptimeMillis()); } }
    void event() { synchronized (lock) { motion.event(SystemClock.uptimeMillis()); } }

    void progress(float p) {
        synchronized (lock) { motion.progress(p); }
        announce();
        if (plan != null && plan.mode == PlanetQuality.Mode.STATIC) renderStill();
    }

    void generating(boolean on) { if (on != generating) { generating = on; replan(true); } }

    void profile(PlanetQuality.Profile p) { if (p != null && p != profile) { profile = p; replan(true); } }

    String describePlan() {
        String p = plan == null ? "ainda não desenhado" : plan.toString();
        StringBuilder b = new StringBuilder(p);
        if (!p.contains("perfil ")) b.append(" · perfil ").append(PlanetQuality.name(profile));
        if (glFailed) b.append(" · OpenGL ES 3 indisponível: quadros em software");
        if (glFrames > 0) b.append(String.format(java.util.Locale.ROOT, " · GPU: %d quadros, %.2f ms de envio por quadro", glFrames, glNanos / 1e6 / glFrames));
        if (stillFrames > 0) b.append(String.format(java.util.Locale.ROOT, " · quadros fixos: %d, %.1f ms cada", stillFrames, stillNanos / 1e6 / stillFrames));
        return b.toString();
    }

    void pauseRendering() { resumed = false; replan(true); }
    void resumeRendering() { resumed = true; motion.motionScale(animatorScale()); replan(true); }

    private void announce() {
        PlanetMotion.Frame f;
        synchronized (lock) { f = motion.frame(SystemClock.uptimeMillis()); }
        if (!f.label.contentEquals(getContentDescription() == null ? "" : getContentDescription())) setContentDescription(f.label);
    }

    // ------------------------------------------------------------------ quality plan

    private void replan(boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastPlan < 5000) return;
        lastPlan = now;
        PlanetQuality.Conditions c = new PlanetQuality.Conditions()
            .visible(resumed && isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown())
            .screenOn(isScreenOn())
            .reduceMotion(animatorScale() == 0f)
            .generating(generating)
            .memoryPressure(ElxApp.memoryPressure());
        PlanetQuality.Plan p = PlanetQuality.plan(profile, c.visible ? snapshots.get() : null, c);
        if (!c.visible) p = PlanetQuality.plan(profile, null, c);   // no need to measure the device when hidden
        PlanetQuality.Mode before = plan == null ? null : plan.mode;
        plan = p;
        if (p.mode == PlanetQuality.Mode.ANIMATED && !glFailed) {
            ensureGl(p.resolution);
            startPacing();
        } else {
            stopPacing();
            dropGl();
            if (p.mode == PlanetQuality.Mode.STATIC || before == null) renderStill();
        }
    }

    private boolean isScreenOn() {
        android.os.PowerManager pm = (android.os.PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        return pm == null || pm.isInteractive();
    }

    static float animatorScale() {
        return android.animation.ValueAnimator.areAnimatorsEnabled() ? 1f : 0f;
    }

    // ------------------------------------------------------------------ GPU path

    private void ensureGl(float resolution) {
        if (gl == null) {
            gl = new GLSurfaceView(getContext());
            gl.setEGLContextClientVersion(3);
            gl.setEGLConfigChooser(8, 8, 8, 8, 0, 0);
            gl.setPreserveEGLContextOnPause(false);
            gl.setRenderer(new Renderer());
            gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
            gl.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(gl, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) gl.getHolder().setFixedSize(Math.max(1, Math.round(w * resolution)), Math.max(1, Math.round(h * resolution)));
        gl.requestRender();
    }

    private void dropGl() {
        if (gl == null) return;
        GLSurfaceView g = gl;
        gl = null;
        g.onPause();
        removeView(g);     // detaching ends the GL thread and frees the context
    }

    private void startPacing() {
        if (choreographing) return;
        choreographing = true;
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void stopPacing() {
        if (!choreographing) return;
        choreographing = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override public void doFrame(long frameTimeNanos) {
        if (!choreographing) return;
        replan(false);
        if (plan == null || plan.mode != PlanetQuality.Mode.ANIMATED || gl == null) return;
        long now = SystemClock.uptimeMillis();
        boolean moving;
        int fps;
        synchronized (lock) { moving = motion.animating(now); fps = PlanetQuality.fpsFor(plan, motion.state()); }
        if (!moving || fps <= 0) { choreographing = false; return; }   // nothing changes: no loop until the next state
        if (now - lastRender >= 1000 / fps - 4) { lastRender = now; gl.requestRender(); }
        Choreographer.getInstance().postFrameCallbackDelayed(this, Math.max(0, 1000 / fps - 12));
    }

    private final class Renderer implements GLSurfaceView.Renderer {
        private int program, uRes, uRot, uWave, uPulse, uEnergy, uAmber, uProgress, uSweep, uBg, uOct;
        private int width, height;
        private final PlanetMotion.Frame frame = new PlanetMotion.Frame();
        private final FloatBuffer tri = ByteBuffer.allocateDirect(6 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(new float[] {-1, -1, 3, -1, -1, 3});

        @Override public void onSurfaceCreated(GL10 unused, EGLConfig config) {
            program = link(PlanetShader.VERTEX, PlanetShader.FRAGMENT);
            if (program == 0) { post(PlanetView.this::glUnavailable); return; }
            uRes = GLES30.glGetUniformLocation(program, "uRes");
            uRot = GLES30.glGetUniformLocation(program, "uRot");
            uWave = GLES30.glGetUniformLocation(program, "uWave");
            uPulse = GLES30.glGetUniformLocation(program, "uPulse");
            uEnergy = GLES30.glGetUniformLocation(program, "uEnergy");
            uAmber = GLES30.glGetUniformLocation(program, "uAmber");
            uProgress = GLES30.glGetUniformLocation(program, "uProgress");
            uSweep = GLES30.glGetUniformLocation(program, "uSweep");
            uBg = GLES30.glGetUniformLocation(program, "uBg");
            uOct = GLES30.glGetUniformLocation(program, "uOct");
        }

        @Override public void onSurfaceChanged(GL10 unused, int w, int h) { width = w; height = h; GLES30.glViewport(0, 0, w, h); }

        @Override public void onDrawFrame(GL10 unused) {
            if (program == 0) return;
            long t0 = System.nanoTime();
            synchronized (lock) { motion.frame(SystemClock.uptimeMillis(), frame); }
            int bg = Ui.BG;
            GLES30.glUseProgram(program);
            GLES30.glUniform2f(uRes, width, height);
            GLES30.glUniform1f(uRot, frame.rotationDeg);
            GLES30.glUniform1f(uWave, frame.wave);
            GLES30.glUniform1f(uPulse, frame.pulse);
            GLES30.glUniform1f(uEnergy, frame.energy);
            GLES30.glUniform1f(uAmber, frame.amber);
            GLES30.glUniform1f(uProgress, frame.progress);
            GLES30.glUniform1f(uSweep, frame.sweep);
            GLES30.glUniform3f(uBg, lin((bg >> 16) & 0xFF), lin((bg >> 8) & 0xFF), lin(bg & 0xFF));
            PlanetQuality.Plan p = plan;
            GLES30.glUniform1i(uOct, p != null && p.resolution < 0.75f ? 2 : 3);
            tri.position(0);
            GLES30.glEnableVertexAttribArray(0);
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, tri);
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
            glFrames++;
            glNanos += System.nanoTime() - t0;
        }

        private int link(String vs, String fs) {
            int v = compile(GLES30.GL_VERTEX_SHADER, vs), f = compile(GLES30.GL_FRAGMENT_SHADER, fs);
            if (v == 0 || f == 0) return 0;
            int p = GLES30.glCreateProgram();
            GLES30.glAttachShader(p, v); GLES30.glAttachShader(p, f);
            GLES30.glBindAttribLocation(p, 0, "aPos");
            GLES30.glLinkProgram(p);
            int[] ok = new int[1];
            GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
            GLES30.glDeleteShader(v); GLES30.glDeleteShader(f);
            if (ok[0] == 0) { android.util.Log.w("ElxPlanet", "link: " + GLES30.glGetProgramInfoLog(p)); GLES30.glDeleteProgram(p); return 0; }
            return p;
        }

        private int compile(int type, String src) {
            int s = GLES30.glCreateShader(type);
            GLES30.glShaderSource(s, src);
            GLES30.glCompileShader(s);
            int[] ok = new int[1];
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) { android.util.Log.w("ElxPlanet", "compile: " + GLES30.glGetShaderInfoLog(s)); GLES30.glDeleteShader(s); return 0; }
            return s;
        }
    }

    private void glUnavailable() {
        glFailed = true;
        stopPacing();
        dropGl();
        renderStill();
    }

    private static float lin(int c8) { float s = c8 / 255f; return s <= 0.04045f ? s / 12.92f : (float) Math.pow((s + 0.055f) / 1.055f, 2.4); }

    // ------------------------------------------------------------------ software still frames

    private void renderStill() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) { post(() -> { if (getWidth() > 0) renderStill(); }); return; }
        float res = plan == null ? 0.5f : Math.min(plan.resolution, 0.75f);
        int sw = Math.max(32, Math.round(w * res)), sh = Math.max(32, Math.round(h * res));
        final PlanetMotion.Frame f;
        synchronized (lock) { f = motion.frame(SystemClock.uptimeMillis()); }
        final int version = ++stillVersion;
        final int bg = Ui.BG;
        raster.removeCallbacksAndMessages(null);
        raster.post(() -> {
            long t0 = System.nanoTime();
            int[] px = new int[sw * sh];
            PlanetRaster.render(px, sw, sh, f, new PlanetRaster.Look(bg, 3));
            Bitmap b = Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888);
            long took = System.nanoTime() - t0;
            post(() -> {
                if (version != stillVersion) { b.recycle(); return; }
                stillFrames++; stillNanos += took;
                still.setImageBitmap(b);
            });
        });
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (gl != null && plan != null) ensureGl(plan.resolution);
        else if (w > 0) renderStill();
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); replan(true); }

    @Override protected void onDetachedFromWindow() {
        stopPacing();
        dropGl();
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int v) { super.onWindowVisibilityChanged(v); if (isAttachedToWindow()) replan(true); }

    @Override protected void onVisibilityChanged(View changed, int v) { super.onVisibilityChanged(changed, v); if (isAttachedToWindow()) replan(true); }

    /** Frees the still-frame thread; call when the activity is destroyed. */
    void release() { stopPacing(); dropGl(); rasterThread.quitSafely(); }
}
