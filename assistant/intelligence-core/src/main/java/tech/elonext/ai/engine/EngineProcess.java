package tech.elonext.ai.engine;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * One elxengine process (native-runtime/engine/elxengine.cpp) speaking its byte-framed protocol.
 * Running the model in a child process isolates native crashes and out-of-memory kills from the app
 * (Guardian), and unloading is just ending the process, which returns all its memory to Android.
 */
public final class EngineProcess implements Closeable {
    public final int contextSize, threads;
    public final long readyRssKb;
    private final Process process;
    private final InputStream in;
    private final OutputStream out;

    /** Starts the engine and waits for READY (model loaded) up to timeoutMs. */
    public static EngineProcess start(List<String> command, long timeoutMs) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectError(ProcessBuilder.Redirect.to(new File("/dev/null")));  // engine logs never reach app logs (may contain sizes only, but keep it quiet)
        Process p = pb.start();
        final InputStream raw = p.getInputStream();
        final String[] ready = new String[1];
        final IOException[] failure = new IOException[1];
        BufferedInputStream bin = new BufferedInputStream(raw);
        Thread t = new Thread(() -> {
            try { ready[0] = readLine(bin); } catch (IOException e) { failure[0] = e; }
        }, "elx-engine-ready");
        t.setDaemon(true);
        t.start();
        try { t.join(timeoutMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (ready[0] == null || !ready[0].startsWith("READY ")) {
            p.destroyForcibly();
            String why = failure[0] != null ? failure[0].getMessage() : t.isAlive() ? "tempo esgotado ao carregar o modelo" : exitReason(p);
            throw new IOException("motor não iniciou: " + why);
        }
        String[] f = ready[0].split(" ");
        return new EngineProcess(p, Integer.parseInt(f[1]), Integer.parseInt(f[2]), f.length > 3 ? Long.parseLong(f[3]) : 0, bin);
    }

    private EngineProcess(Process p, int ctx, int threads, long rss, BufferedInputStream in) {
        this.process = p; this.contextSize = ctx; this.threads = threads; this.readyRssKb = rss;
        this.in = in;
        this.out = new BufferedOutputStream(p.getOutputStream());
    }

    private static String exitReason(Process p) {
        try {
            if (p.waitFor(500, TimeUnit.MILLISECONDS)) {
                int c = p.exitValue();
                return c == 3 ? "falha ao carregar o modelo (arquivo inválido ou sem memória)" : c == 132 ? "instrução de CPU não suportada" : "código " + c;
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return "sem resposta";
    }

    static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') return b.toString("UTF-8");
            b.write(c);
            if (b.size() > 1 << 20) throw new IOException("linha de controle longa demais");
        }
        return b.size() == 0 ? null : b.toString("UTF-8");
    }

    public void send(String control, byte[]... payloads) throws IOException {
        synchronized (out) {
            out.write(control.getBytes(StandardCharsets.UTF_8));
            out.write('\n');
            for (byte[] p : payloads) out.write(p);
            out.flush();
        }
    }

    /** Sends a control line without taking the request lock (CANCEL must pass while a request streams). */
    public void sendUrgent(String control) {
        try {
            synchronized (out) { out.write((control + "\n").getBytes(StandardCharsets.UTF_8)); out.flush(); }
        } catch (IOException ignored) { }
    }

    public String readLine() throws IOException { return readLine(in); }

    public byte[] readBytes(int n) throws IOException {
        byte[] b = new byte[n];
        int done = 0;
        while (done < n) {
            int r = in.read(b, done, n - done);
            if (r < 0) throw new EOFException("motor encerrou");
            done += r;
        }
        return b;
    }

    public boolean alive() { return process.isAlive(); }

    @Override public void close() {
        try { send("QUIT"); } catch (IOException ignored) { }
        try { if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) process.destroyForcibly(); }
        catch (InterruptedException e) { process.destroyForcibly(); Thread.currentThread().interrupt(); }
    }
}
