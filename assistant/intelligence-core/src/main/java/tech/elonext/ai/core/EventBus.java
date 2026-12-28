package tech.elonext.ai.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Barramento interno de eventos do sistema (memória, bateria, térmica, rede, boot, voz, modelos).
 *
 * <p>Regras (skills event-streaming e concurrency-engineering do AI-LABS):
 * <ul>
 *   <li>Evento é um fato no passado com tópico estável ({@code dominio.fato}), id crescente e dados curtos.</li>
 *   <li>Dados só levam números, estados e nomes de componente: valores longos ou com cara de texto do usuário são
 *       recusados, para que nenhuma conversa, contato ou segredo passe pelo barramento nem pelo Diagnóstico.</li>
 *   <li>Fila limitada: tópicos de estado ({@link #coalesce}) guardam só o último valor pendente; os demais descartam o
 *       mais antigo quando a fila enche, e o descarte é contado.</li>
 *   <li>Prioridade: calor, memória, bateria e carregador saem na frente e são os últimos descartados; dentro da mesma
 *       prioridade a ordem é a de chegada. O mesmo fato repetido dentro da janela do tópico é contado, não entregue de novo.</li>
 *   <li>Um único despachante entrega; qualquer falha de um assinante (exceção ou erro) é isolada e contada, sem derrubar os
 *       outros nem o despachante. Quem cancela a assinatura não recebe mais nada, nem o que já estava na fila.
 *       Nenhum assinante roda segurando a trava da fila.</li>
 *   <li>Fonte sob demanda ({@link #demand}): o registro no Android só existe enquanto alguém assina o tópico.</li>
 *   <li>Assinar ou publicar nunca dá permissão a nada: o barramento só informa, quem age continua passando pelo
 *       Executor e pela política de segurança.</li>
 * </ul>
 */
public final class EventBus implements AutoCloseable {

    /** Quem sai primeiro quando há fila, e quem é descartado por último. */
    public enum Priority { LOW, NORMAL, HIGH }

    /** Um fato do sistema. Imutável. */
    public static final class Event {
        public final long id;
        public final String topic;
        public final String source;
        public final long time;
        public final Map<String, String> data;
        public final Priority priority;

        Event(long id, String topic, String source, long time, Map<String, String> data, Priority priority) {
            this.id = id; this.topic = topic; this.source = source; this.time = time; this.data = data; this.priority = priority;
        }

        public String get(String key) { return data.get(key); }

        public long getLong(String key, long fallback) {
            String v = data.get(key);
            if (v == null) return fallback;
            try { return Long.parseLong(v); } catch (NumberFormatException e) { return fallback; }
        }

        @Override public String toString() { return "#" + id + " " + topic + " " + data + " (" + source + ")"; }
    }

    /** Quem recebe eventos. */
    public interface Listener { void on(Event e) throws Exception; }

    /** Tópicos conhecidos. Outros podem ser usados desde que sigam o formato {@code dominio.fato}. */
    public static final String MEMORY_PRESSURE = "memory.pressure";
    public static final String BATTERY_CHANGED = "battery.changed";
    public static final String THERMAL_CHANGED = "thermal.changed";
    public static final String NETWORK_CHANGED = "network.changed";
    public static final String DEVICE_BOOTED = "device.booted";
    public static final String MODEL_UNLOADED = "model.unloaded";
    public static final String VOICE_PAUSED = "voice.paused";
    public static final String VOICE_RESUMED = "voice.resumed";
    public static final String SCREEN_CHANGED = "screen.changed";
    /** Carregador ligado ou tirado (on), sem esperar a próxima leitura da bateria. */
    public static final String CHARGER_CHANGED = "power.charger_changed";
    /** Bluetooth ligado ou desligado no aparelho (on); os fones continuam em {@code audio.device_changed}. */
    public static final String BLUETOOTH_CHANGED = "bluetooth.changed";
    /** Relógio ou fuso acertado; e, só para quem assina, a virada de cada minuto. */
    public static final String TIME_CHANGED = "time.changed", TIME_MINUTE = "time.minute";
    /** Um lembrete venceu (id). */
    public static final String REMINDER_DUE = "reminder.due";
    /** Um sensor foi aberto, fechado, recusado (sensor, state). Nunca a leitura. */
    public static final String SENSOR_CHANGED = "sensor.changed";
    /** O estado do assistente em segundo plano (from, to). */
    public static final String ASSISTANT_CHANGED = "assistant.changed";
    /** Uma tarefa começou ou terminou (id, state). O objetivo não viaja: é texto do dono. */
    public static final String TASK_CHANGED = "task.changed";

    private static final Pattern TOPIC = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+");
    private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_]{0,23}");
    /** Valor curto sem espaço: número, estado, nome de componente. Texto livre não cabe aqui. */
    private static final Pattern VALUE = Pattern.compile("[A-Za-z0-9_.:\\-+%]{0,40}");
    private static final int MAX_FIELDS = 8;

    private final int capacity;
    private final int historySize;
    private final boolean synchronous;
    private final java.util.Set<String> coalesce = Collections.synchronizedSet(new java.util.HashSet<String>());
    private final CopyOnWriteArrayList<Sub> subs = new CopyOnWriteArrayList<>();
    private final ArrayDeque<Event> queue = new ArrayDeque<>();
    private final ArrayDeque<Event> history = new ArrayDeque<>();
    private final Map<String, Long> counts = new LinkedHashMap<>();
    private final AtomicLong seq = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong(), coalesced = new AtomicLong(), failures = new AtomicLong(),
        rejected = new AtomicLong(), delivered = new AtomicLong();
    private final Object lock = new Object();
    private final AtomicLong repeated = new AtomicLong();
    private final Map<String, Priority> priorities = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> windows = new java.util.concurrent.ConcurrentHashMap<>();
    /** Último fato aceito por tópico, para reconhecer a repetição. */
    private final Map<String, Event> latest = new java.util.HashMap<>();
    private final Map<String, Demand> demands = new LinkedHashMap<>();
    private volatile String lastFailure;
    private volatile java.util.function.LongSupplier clock = System::currentTimeMillis;
    private boolean busy;
    private Thread worker;   // criado no primeiro evento, sob a trava
    private volatile boolean closed;

    private static final class Sub {
        final String topic; final Listener l; final String name;
        volatile boolean cancelled;
        Sub(String topic, Listener l, String name) { this.topic = topic; this.l = l; this.name = name; }
        boolean matches(String t) {
            if ("*".equals(topic) || topic.equals(t)) return true;
            return topic.endsWith(".*") && t.startsWith(topic.substring(0, topic.length() - 1));
        }
    }

    /** Uma fonte que só funciona enquanto alguém a escuta. */
    private static final class Demand {
        final Runnable start, stop; boolean running;
        Demand(Runnable start, Runnable stop) { this.start = start; this.stop = stop; }
    }

    /** Barramento com despachante próprio em segundo plano. */
    public EventBus(int capacity, int historySize) { this(capacity, historySize, false); }

    /**
     * @param synchronous entrega na própria thread de {@link #publish} (testes e ferramentas de linha de comando);
     *                    em modo assíncrono um despachante daemon de baixa prioridade, criado no primeiro evento, entrega em ordem.
     */
    public EventBus(int capacity, int historySize, boolean synchronous) {
        if (capacity < 1 || historySize < 0) throw new IllegalArgumentException("capacidade inválida");
        this.capacity = capacity;
        this.historySize = historySize;
        this.synchronous = synchronous;
        for (String t : new String[]{BATTERY_CHANGED, THERMAL_CHANGED, NETWORK_CHANGED, SCREEN_CHANGED, CHARGER_CHANGED, BLUETOOTH_CHANGED, TIME_CHANGED, TIME_MINUTE}) {
            coalesce.add(t);
            windows.put(t, STATE_WINDOW_MS);
        }
        for (String t : new String[]{MEMORY_PRESSURE, THERMAL_CHANGED, BATTERY_CHANGED, CHARGER_CHANGED}) priorities.put(t, Priority.HIGH);
        for (String t : new String[]{SENSOR_CHANGED, TIME_MINUTE}) priorities.put(t, Priority.LOW);
    }

    /** O Android repete estados em rajada (várias redes, duas fontes da bateria): o igual em seguida, neste tempo, é o mesmo fato. */
    static final long STATE_WINDOW_MS = 1000;

    /** Muda a prioridade de um tópico. */
    public EventBus priority(String topic, Priority p) { checkTopic(topic); priorities.put(topic, p); return this; }

    /** O mesmo fato repetido em até {@code windowMs} não é entregue de novo; 0 entrega sempre. */
    public EventBus once(String topic, long windowMs) { checkTopic(topic); windows.put(topic, Math.max(0, windowMs)); return this; }

    /** O relógio das janelas de repetição (testes). */
    public EventBus clock(java.util.function.LongSupplier c) { clock = c; return this; }

    /**
     * Liga a fonte de um tópico só enquanto há assinante dele (ou do seu prefixo); quem assina tudo ({@code *}) apenas
     * observa e não liga nada. As chamadas acontecem na thread de quem assina ou cancela, uma de cada vez.
     */
    public void demand(String topic, Runnable start, Runnable stop) {
        checkTopic(topic);
        synchronized (demands) { demands.put(topic, new Demand(start, stop)); }
        settleDemand();
    }

    private void settleDemand() {
        synchronized (demands) {
            for (Map.Entry<String, Demand> e : demands.entrySet()) {
                boolean wanted = false;
                if (!closed) for (Sub s : subs) if (!"*".equals(s.topic) && s.matches(e.getKey())) { wanted = true; break; }
                Demand d = e.getValue();
                if (wanted == d.running) continue;
                try { (wanted ? d.start : d.stop).run(); d.running = wanted; }
                catch (RuntimeException x) { failed("fonte " + e.getKey(), x); if (!wanted) d.running = false; }
            }
        }
    }

    private void failed(String who, Throwable t) {
        failures.incrementAndGet();
        lastFailure = who + ": " + t.getClass().getSimpleName();
    }

    /** Marca um tópico como estado: na fila só fica o valor mais recente. */
    public EventBus coalesce(String topic) { checkTopic(topic); coalesce.add(topic); return this; }

    /**
     * Assina um tópico exato, um prefixo ({@code battery.*}) ou tudo ({@code *}). Feche o retorno para sair.
     * @param name nome curto do assinante, usado só na contagem de falhas
     */
    public AutoCloseable subscribe(String topic, String name, Listener l) {
        if (topic == null) throw new IllegalArgumentException("tópico nulo");
        if (topic.endsWith(".*")) { String d = topic.substring(0, topic.length() - 2); if (!KEY.matcher(d).matches()) checkTopic(d); }
        else if (!"*".equals(topic)) checkTopic(topic);
        if (l == null) throw new IllegalArgumentException("assinante nulo");
        final Sub s = new Sub(topic, l, name == null ? "?" : name);
        subs.add(s);
        settleDemand();
        return () -> { s.cancelled = true; if (subs.remove(s)) settleDemand(); };
    }

    /** Tira da fila o que ainda não foi entregue desse tópico; devolve quantos fatos foram cancelados. */
    public int cancelPending(String topic) {
        int n = 0;
        synchronized (lock) {
            for (Iterator<Event> it = queue.iterator(); it.hasNext(); ) if (it.next().topic.equals(topic)) { it.remove(); n++; }
            if (n > 0) lock.notifyAll();
        }
        return n;
    }

    /** Publica um fato; false quando foi recusado ou é a repetição do último dentro da janela. Pares chave/valor alternados; valores são convertidos com {@code String.valueOf}. */
    public boolean publish(String topic, String source, Object... kv) {
        if (closed) return false;
        Map<String, String> data;
        try {
            checkTopic(topic);
            data = data(kv);
        } catch (IllegalArgumentException e) {
            rejected.incrementAndGet();
            return false;
        }
        Event e;
        synchronized (lock) {
            long now = clock.getAsLong();
            Long window = windows.get(topic);
            Event before = window == null || window == 0 ? null : latest.get(topic);
            if (before != null && before.data.equals(data) && now >= before.time && now - before.time < window) { repeated.incrementAndGet(); return false; }
            Priority p = priorities.get(topic);
            e = new Event(seq.incrementAndGet(), topic, source == null ? "?" : clip(source), now, data, p == null ? Priority.NORMAL : p);
            if (window != null) latest.put(topic, e);
            remember(e);
            if (!synchronous) enqueue(e);
        }
        if (synchronous) dispatch(e); // fora da trava
        return true;
    }

    private void enqueue(Event e) {
        if (coalesce.contains(e.topic)) {
            for (Iterator<Event> it = queue.iterator(); it.hasNext(); ) {
                if (it.next().topic.equals(e.topic)) { it.remove(); coalesced.incrementAndGet(); break; }
            }
        }
        while (queue.size() >= capacity) {   // o mais antigo do nível mais baixo dá lugar; o novo só se for ele o menos importante
            Event least = null;
            for (Event q : queue) if (least == null || q.priority.compareTo(least.priority) < 0) least = q;
            dropped.incrementAndGet();
            if (least.priority.compareTo(e.priority) > 0) return;
            queue.remove(least);
        }
        queue.addLast(e);
        if (worker == null) {
            worker = new Thread(this::loop, "elx-eventbus");
            worker.setDaemon(true);
            worker.setPriority(Thread.MIN_PRIORITY + 1);
            worker.start();
        }
        lock.notifyAll();
    }

    private void remember(Event e) {
        Long c = counts.get(e.topic);
        counts.put(e.topic, c == null ? 1L : c + 1);
        if (historySize == 0) return;
        while (history.size() >= historySize) history.pollFirst();
        history.addLast(e);
    }

    private void loop() {
        while (true) {
            Event e;
            synchronized (lock) {
                busy = false;
                lock.notifyAll();
                while (queue.isEmpty() && !closed) {
                    try { lock.wait(); } catch (InterruptedException ie) { /* um assinante não encerra o despachante */ }
                }
                if (queue.isEmpty()) return;
                e = null;
                for (Event q : queue) if (e == null || q.priority.compareTo(e.priority) > 0) e = q;
                queue.remove(e);
                busy = true;
            }
            dispatch(e);
        }
    }

    private void dispatch(Event e) {
        for (Sub s : subs) {
            if (s.cancelled || !s.matches(e.topic)) continue;
            try { s.l.on(e); delivered.incrementAndGet(); }
            catch (Throwable t) { failed(s.name, t); }   // também Error: um assinante quebrado não para os demais
            if (!synchronous) Thread.interrupted();   // nem deixa a interrupção dele para o próximo
        }
    }

    /** Espera a fila esvaziar e a última entrega terminar (testes e encerramento). */
    public boolean drain(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        synchronized (lock) {
            while (!queue.isEmpty() || busy && Thread.currentThread() != worker) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return false;
                try { lock.wait(left); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return false; }
            }
        }
        return true;
    }

    /** Últimos eventos, do mais antigo para o mais novo. */
    public List<Event> recent(int max) {
        synchronized (lock) {
            List<Event> all = new ArrayList<>(history);
            return all.subList(Math.max(0, all.size() - Math.max(0, max)), all.size());
        }
    }

    /** Último evento de um tópico, se ainda está no histórico. */
    public Event last(String topic) {
        synchronized (lock) {
            for (Iterator<Event> it = history.descendingIterator(); it.hasNext(); ) {
                Event e = it.next();
                if (e.topic.equals(topic)) return e;
            }
        }
        return null;
    }

    public long dropped() { return dropped.get(); }
    public long coalesced() { return coalesced.get(); }
    public long failures() { return failures.get(); }
    /** Quem falhou por último e o tipo do erro, sem a mensagem; null quando ninguém falhou. */
    public String lastFailure() { return lastFailure; }
    /** Repetições do mesmo fato que não foram entregues de novo. */
    public long repeated() { return repeated.get(); }
    public long rejected() { return rejected.get(); }
    public long delivered() { return delivered.get(); }
    public int pending() { synchronized (lock) { return queue.size(); } }
    public int subscribers() { return subs.size(); }

    /** Contagem por tópico desde o início. */
    public Map<String, Long> counts() { synchronized (lock) { return new LinkedHashMap<>(counts); } }

    /** Resumo de uma linha para o Diagnóstico. Sem dados pessoais: só tópicos e números. */
    public String summary() {
        StringBuilder b = new StringBuilder();
        Map<String, Long> c = counts();
        long total = 0;
        for (long v : c.values()) total += v;
        b.append("eventos ").append(total).append(", pendentes ").append(pending())
            .append(", descartados ").append(dropped()).append(", agrupados ").append(coalesced()).append(", repetidos ").append(repeated())
            .append(", falhas de assinante ").append(failures()).append(lastFailure == null ? "" : " (" + lastFailure + ")").append(", recusados ").append(rejected());
        if (!c.isEmpty()) {
            b.append(" |");
            for (Map.Entry<String, Long> en : c.entrySet()) b.append(' ').append(en.getKey()).append('=').append(en.getValue());
        }
        return b.toString();
    }

    @Override public void close() {
        closed = true;
        settleDemand();
        Thread w;
        synchronized (lock) { lock.notifyAll(); w = worker; }
        if (w != null && w != Thread.currentThread()) {
            try { w.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private static void checkTopic(String topic) {
        if (topic == null || topic.length() > 48 || !TOPIC.matcher(topic).matches())
            throw new IllegalArgumentException("tópico inválido: use dominio.fato");
    }

    private static Map<String, String> data(Object[] kv) {
        if (kv == null || kv.length == 0) return Collections.emptyMap();
        if (kv.length % 2 != 0) throw new IllegalArgumentException("pares chave/valor");
        if (kv.length / 2 > MAX_FIELDS) throw new IllegalArgumentException("campos demais");
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            String k = String.valueOf(kv[i]);
            String v = String.valueOf(kv[i + 1]);
            if (!KEY.matcher(k).matches()) throw new IllegalArgumentException("chave inválida");
            if (!VALUE.matcher(v).matches()) throw new IllegalArgumentException("valor não é um dado curto");
            m.put(k, v);
        }
        return Collections.unmodifiableMap(m);
    }

    private static String clip(String s) { return s.length() <= 24 ? s : s.substring(0, 24); }
}
