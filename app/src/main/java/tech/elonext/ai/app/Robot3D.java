package tech.elonext.ai.app;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES30;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Choreographer;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import tech.elonext.ai.design.GlbModel;
import tech.elonext.ai.design.Motion;

/**
 * Draws the official 3D model (assets/elonext/robot.glb) with the OpenGL ES 3 of Android: no library, no network, no sensor.
 * One thread for the process and one context per screen, kept while the character moves between screens. It draws at
 * about 30 frames a second only while asked to, and any failure is told once: the view then shows the still picture.
 */
final class Robot3D implements Choreographer.FrameCallback {
    interface Failure { void failed(String why); }

    /** Half of what the camera sees, in units of the model: the body and the highest jump of a clip fit in it. */
    static final float HALF = 1.22f;
    private static final float[] EYE = {-4.25f, 0.85f, 7.2f}, TARGET = {0, -0.04f, 0};   // "Câmera • produto" of the studio file
    private static final long LIVELY = 12, FRAME = 28, QUIET = 60, HEAVY = 120;   // plus the wait for the next refresh of the screen
    private static HandlerThread thread;

    private final Context app;
    private final Failure failure;
    private final Handler gl;
    private boolean closed;

    // Everything below belongs to the drawing thread.
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface surface = EGL14.EGL_NO_SURFACE;
    private EGLConfig config;
    private SurfaceTexture texture;
    private int width, height, uModel, uNormal, uBase, uGlow, uSurface;
    private final int[] buffers = new int[2], smooth = new int[1], layers = new int[2];
    private int smoothSide;
    private GlbModel model;
    private float[] pose, world, root = new float[GlbModel.STRIDE], from = new float[GlbModel.STRIDE];
    private boolean[] visible, listen, speak, face;
    private int rootNode;
    private final float[] normal = new float[9];
    private GlbModel.Clip clip, after, leaving;   // leaving: the face whose eyes are closing
    private float leftAt;
    private boolean once, moving, running, drawn;
    private long started, levelAt;
    private float cost;   // running mean of the time a picture takes, in ms
    private int pictures;
    private float level;
    private final float[] bars = new float[8];
    private long barsAt;
    private Choreographer clock;
    private Runnable waiting;

    private static synchronized Handler loop() {
        if (thread == null) { thread = new HandlerThread("robo-3d", android.os.Process.THREAD_PRIORITY_DISPLAY); thread.start(); }
        return new Handler(thread.getLooper());
    }

    Robot3D(Context c, Failure failure) { app = c.getApplicationContext(); this.failure = failure; gl = loop(); }

    private void post(Runnable r) {
        gl.post(() -> {
            if (closed) return;
            try { r.run(); }
            catch (RuntimeException | OutOfMemoryError e) { release(); closed = true; failure.failed(String.valueOf(e.getMessage())); }
        });
    }

    /** From now on this object owns {@code st} and frees it. */
    void surface(SurfaceTexture st, int w, int h) {
        post(() -> {
            if (texture != st) { dropSurface(); texture = st; }
            width = w; height = h;
            if (model == null) { load(); if (waiting != null) waiting.run(); waiting = null; }
            if (surface == EGL14.EGL_NO_SURFACE) {
                surface = EGL14.eglCreateWindowSurface(display, config, st, new int[]{EGL14.EGL_NONE}, 0);
                if (surface == null || surface == EGL14.EGL_NO_SURFACE) { surface = EGL14.EGL_NO_SURFACE; return; }   // the screen left meanwhile
            }
            draw();
            tick();
        });
    }

    /** The view lost its surface; the model and the context stay for the next one. */
    void gone(SurfaceTexture st) { gl.post(() -> { if (texture == st) { stop(); dropSurface(); texture = null; } st.release(); }); }

    /**
     * Plays a clip by name from its start.
     * @param next clip to continue with when this one, played once, ends; null keeps its last picture
     * @param move false draws a single picture of the clip and stops
     */
    void play(String name, boolean once, String next, boolean move) {
        long asked = SystemClock.uptimeMillis();
        post(() -> {
            running = true; moving = move && !(pictures > 6 && cost > HEAVY);
            if (model == null) { waiting = () -> begin(name, once, next, 0); return; }   // no surface yet
            begin(name, once, next, asked);
            draw(); tick();
        });
    }

    private void begin(String name, boolean once, String next, long at) {
        System.arraycopy(root, 0, from, 0, from.length);
        start(clip(name), once, at);
        after = next == null ? null : clip(next);
    }

    void pause() { gl.post(() -> { running = false; stop(); }); }

    /** A level measured by the voice that is already open, 0..1. */
    void level(float v) { gl.post(() -> { level = v; levelAt = SystemClock.uptimeMillis(); }); }

    void close() { gl.post(() -> { release(); closed = true; }); }

    /** The next face opens where the last one closed; standing still, or before the first picture, it simply appears. */
    private void start(GlbModel.Clip c, boolean one, long at) {
        long now = SystemClock.uptimeMillis();
        leaving = moving && drawn && clip != null && at != 0 ? clip : null;
        if (leaving != null) { leftAt = moment(clip, (now - started) / 1000f); at = now + Motion.CLOSE; }
        clip = c; once = one; started = at; java.util.Arrays.fill(bars, 0);
    }

    private float moment(GlbModel.Clip c, float t) { return t <= 0 ? 0 : once ? Math.min(t, c.seconds) : t % c.seconds; }

    /** Movement the owner is looking for: a change of state, a voice, work. At rest the character takes half the pictures. */
    private boolean lively(long now) { return once || now - started < 600 || "LISTENING".equals(clip.name) || "SPEAKING".equals(clip.name) || "EXECUTING".equals(clip.name); }

    private GlbModel.Clip clip(String name) {
        GlbModel.Clip c = model.clips.get(name);
        if (c == null) throw new IllegalStateException("animação ausente no modelo: " + name);
        return c;
    }

    private void stop() { if (clock != null) clock.removeFrameCallback(this); }

    private boolean over(long now) { return once && after == null && now - started > clip.seconds * 1000 + Motion.STATE; }

    private void tick() {
        stop();
        // A phone that draws slowly gets fewer pictures (never more than a third of the time); one that cannot keep up gets a still one.
        if (moving && pictures > 6 && cost > HEAVY) {
            android.util.Log.i("ELONEXT", "robô 3D parado: " + Math.round(cost) + " ms por quadro");
            moving = false; draw();
        }
        if (running && moving && surface != EGL14.EGL_NO_SURFACE && clip != null && !over(SystemClock.uptimeMillis()))
            clock.postFrameCallbackDelayed(this, Math.max(lively(SystemClock.uptimeMillis()) ? LIVELY : "SILENT".equals(clip.name) ? QUIET : FRAME, Math.round(cost * 2)));
    }

    @Override public void doFrame(long nanos) {
        post(() -> {
            long t = SystemClock.uptimeMillis();
            draw();
            t = SystemClock.uptimeMillis() - t;
            cost = pictures++ == 0 ? t : cost * 0.8f + t * 0.2f;
            tick();
        });
    }

    private void draw() {
        if (surface == EGL14.EGL_NO_SURFACE || clip == null || !running) return;
        long now = SystemClock.uptimeMillis();
        if (started == 0) started = now;   // the first clip starts when it can be seen, not while the model was loading
        float t = (now - started) / 1000f;
        if (moving && once && after != null && t >= clip.seconds) {
            System.arraycopy(root, 0, from, 0, from.length);
            start(after, false, now); after = null; t = 0;
        }
        // Standing still uses the moment the studio chose for its own pictures: eyes open, sign visible.
        boolean closing = moving && leaving != null && t < 0;
        if (closing) model.pose(leaving, leftAt, pose);
        else { model.pose(clip, moving ? moment(clip, t) : clip.seconds * 0.37f, pose); if (!moving || t * 1000 >= Motion.OPEN) leaving = null; }
        if (leaving != null) {
            float lid = Math.max(0.05f, closing ? -t * 1000 / Motion.CLOSE : t * 1000 / Motion.OPEN);
            if (lid < 1) for (int i = 0; i < face.length; i++) if (face[i]) pose[i * GlbModel.STRIDE + 8] *= lid;
        }
        int r = rootNode * GlbModel.STRIDE;
        float k = moving ? Motion.easeInOut(Math.max(0, t) * 1000 / Motion.STATE) : 1;
        if (k < 1 && drawn) for (int i = 0; i < 7; i++) pose[r + i] = from[i] + (pose[r + i] - from[i]) * k;   // the body glides to the new posture
        System.arraycopy(pose, r, root, 0, root.length);
        waves(now);
        model.world(pose, world, visible);

        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) { dropSurface(); return; }
        int side = Math.min(width, height), left = (width - side) / 2, low = (height - side) / 2;
        if (side <= 0) return;
        edges(side);
        GLES30.glViewport(0, 0, side, side);
        GLES30.glClearColor(0, 0, 0, 0);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);
        for (int i = 0; i < model.nodes.length; i++) {
            if (!visible[i]) continue;
            for (GlbModel.Part p : model.nodes[i].parts) {
                int m = i * 16;
                for (int c = 0; c < 3; c++) {   // inverse transpose of rotation × scale
                    float x = world[m + c * 4], y = world[m + c * 4 + 1], z = world[m + c * 4 + 2], s = Math.max(1e-8f, x * x + y * y + z * z);
                    normal[c * 3] = x / s; normal[c * 3 + 1] = y / s; normal[c * 3 + 2] = z / s;
                }
                GLES30.glUniformMatrix4fv(uModel, 1, false, world, m);
                GLES30.glUniformMatrix3fv(uNormal, 1, false, normal, 0);
                GLES30.glUniform4fv(uBase, 1, p.base, 0); GLES30.glUniform4fv(uGlow, 1, p.glow, 0); GLES30.glUniform4fv(uSurface, 1, p.surface, 0);
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, p.indexCount, GLES30.GL_UNSIGNED_SHORT, p.firstIndex * 2);
            }
        }
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        GLES30.glBlitFramebuffer(0, 0, side, side, left, low, left + side, low + side, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST);
        GLES30.glInvalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 2, new int[]{GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_DEPTH_ATTACHMENT}, 0);
        if (!drawn) { int e = GLES30.glGetError(); if (e != 0) throw new IllegalStateException("OpenGL recusou o desenho: " + e); }
        if (EGL14.eglSwapBuffers(display, surface)) { drawn = true; return; }
        int e = EGL14.eglGetError();
        if (e == EGL14.EGL_CONTEXT_LOST) throw new IllegalStateException("contexto gráfico perdido");
        dropSurface();
    }

    /** Smooth edges: every OpenGL ES 3 phone can draw to a 4-sample picture of its own, whatever the window formats it offers. */
    private void edges(int side) {
        if (smooth[0] == 0) { GLES30.glGenFramebuffers(1, smooth, 0); GLES30.glGenRenderbuffers(2, layers, 0); }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, smooth[0]);
        if (side == smoothSide) return;
        for (int i = 0; i < 2; i++) {
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, layers[i]);
            GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, 4, i == 0 ? GLES30.GL_RGBA8 : GLES30.GL_DEPTH_COMPONENT24, side, side);
            GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, i == 0 ? GLES30.GL_COLOR_ATTACHMENT0 : GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, layers[i]);
        }
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("quadro 3D incompleto");
        smoothSide = side;
    }

    /**
     * The bars follow the measured voice; without a measure they stay low instead of pretending to hear something.
     * They rise faster than they fall, and the ones away from the middle answer a little later, whatever the picture rate.
     */
    private void waves(long now) {
        boolean l = "LISTENING".equals(clip.name), s = "SPEAKING".equals(clip.name);
        if (!l && !s || leaving != null && now < started) return;
        float target = now - levelAt < 400 ? Math.min(1, level) : 0, passed = Math.min(100, now - barsAt);
        barsAt = now;
        int count = l ? 7 : 5, bar = 0;
        for (int i = 0; i < visible.length; i++) if (l ? listen[i] : speak[i]) {
            int b = Math.min(bar++, count - 1);
            float slow = (target > bars[b] ? 35 : 110) * (1 + 0.45f * Math.abs(b - count / 2));
            bars[b] += (target - bars[b]) * (1 - (float) Math.exp(-passed / slow));
            pose[i * GlbModel.STRIDE + 8] *= 0.22f + 0.98f * bars[b];
        }
    }

    private void load() {
        long began = SystemClock.uptimeMillis();
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);   // the opening of the app comes first
        clock = Choreographer.getInstance();
        openGl();
        GlbModel m = GlbModel.read(asset("elonext/robot.glb"));
        int program = GLES30.glCreateProgram();
        GLES30.glAttachShader(program, shader(GLES30.GL_VERTEX_SHADER, "elonext/robot.vert"));
        GLES30.glAttachShader(program, shader(GLES30.GL_FRAGMENT_SHADER, "elonext/robot.frag"));
        GLES30.glLinkProgram(program);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("programa gráfico: " + GLES30.glGetProgramInfoLog(program));
        GLES30.glUseProgram(program);
        uModel = GLES30.glGetUniformLocation(program, "uModel"); uNormal = GLES30.glGetUniformLocation(program, "uNormal");
        uBase = GLES30.glGetUniformLocation(program, "uBase"); uGlow = GLES30.glGetUniformLocation(program, "uGlow"); uSurface = GLES30.glGetUniformLocation(program, "uSurface");

        ByteBuffer v = ByteBuffer.allocateDirect(m.vertices.length * 4).order(ByteOrder.nativeOrder()), x = ByteBuffer.allocateDirect(m.indices.length * 2).order(ByteOrder.nativeOrder());
        v.asFloatBuffer().put(m.vertices); x.asShortBuffer().put(m.indices);
        GLES30.glGenBuffers(2, buffers, 0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0]);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, v.capacity(), v, GLES30.GL_STATIC_DRAW);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buffers[1]);
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, x.capacity(), x, GLES30.GL_STATIC_DRAW);
        for (int i = 0; i < 2; i++) { GLES30.glEnableVertexAttribArray(i); GLES30.glVertexAttribPointer(i, 3, GLES30.GL_FLOAT, false, 24, i * 12); }
        m.forget();

        float[] view = new float[16], lens = new float[16], both = new float[16];
        Matrix.setLookAtM(view, 0, EYE[0], EYE[1], EYE[2], TARGET[0], TARGET[1], TARGET[2], 0, 1, 0);
        float dx = EYE[0] - TARGET[0], dy = EYE[1] - TARGET[1], dz = EYE[2] - TARGET[2], far = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        Matrix.orthoM(lens, 0, -HALF, HALF, -HALF, HALF, far - 3, far + 3);
        Matrix.multiplyMM(both, 0, lens, 0, view, 0);
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, "uViewProj"), 1, false, both, 0);
        GLES30.glUniform3f(GLES30.glGetUniformLocation(program, "uEye"), dx / far, dy / far, dz / far);
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);

        int n = m.nodes.length;
        pose = new float[n * GlbModel.STRIDE]; world = new float[n * 16]; visible = new boolean[n]; listen = new boolean[n]; speak = new boolean[n]; face = new boolean[n];
        for (int i = 0; i < n; i++) { listen[i] = m.nodes[i].name.startsWith("Listen_"); speak[i] = m.nodes[i].name.startsWith("Speak_"); face[i] = m.nodes[i].face(); }
        rootNode = m.node("ELONEXT_Root");
        if (rootNode < 0) throw new IllegalStateException("modelo sem o nó raiz");
        model = m;
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        android.util.Log.i("ELONEXT", "robô 3D pronto em " + (SystemClock.uptimeMillis() - began) + " ms, " + GLES30.glGetString(GLES30.GL_RENDERER));
    }

    private void openGl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        if (!EGL14.eglInitialize(display, v, 0, v, 1)) throw new IllegalStateException("EGL não iniciou");
        config = choose();
        if (config == null) throw new IllegalStateException("sem formato de imagem para OpenGL ES 3");
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
        if (context == null || context == EGL14.EGL_NO_CONTEXT) { context = EGL14.EGL_NO_CONTEXT; throw new IllegalStateException("OpenGL ES 3 indisponível"); }
        surface = EGL14.eglCreateWindowSurface(display, config, texture, new int[]{EGL14.EGL_NONE}, 0);
        if (surface == null || !EGL14.eglMakeCurrent(display, surface, surface, context)) throw new IllegalStateException("superfície recusada");
    }

    private EGLConfig choose() {
        int[] want = {EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE};
        EGLConfig[] found = new EGLConfig[1];
        int[] n = new int[1];
        return EGL14.eglChooseConfig(display, want, 0, found, 0, 1, n, 0) && n[0] > 0 ? found[0] : null;
    }

    private int shader(int type, String file) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, new String(asset(file), StandardCharsets.UTF_8));
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(file + ": " + GLES30.glGetShaderInfoLog(s));
        return s;
    }

    private byte[] asset(String name) {
        try (InputStream in = app.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(8192, in.available()));
            byte[] b = new byte[16_384];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toByteArray();
        } catch (java.io.IOException e) { throw new IllegalStateException(name + ": " + e.getMessage(), e); }
    }

    private void dropSurface() {
        if (surface == EGL14.EGL_NO_SURFACE) return;
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        EGL14.eglDestroySurface(display, surface);
        surface = EGL14.EGL_NO_SURFACE;
    }

    private void release() {
        running = false; stop(); dropSurface();
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);   // frees the buffers and the program with it
        context = EGL14.EGL_NO_CONTEXT; model = null; clip = null; after = null; leaving = null; drawn = false; smooth[0] = 0; smoothSide = 0;
        EGL14.eglReleaseThread();
    }
}
