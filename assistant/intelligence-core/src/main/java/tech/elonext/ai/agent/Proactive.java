package tech.elonext.ai.agent;

import tech.elonext.ai.learning.HabitDetector;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.util.Text;

import java.time.*;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The one place that decides whether to speak first (module 70): forgotten and coming reminders, tasks left halfway and
 * habits compete for a few notices a day, with a minimum interval and hours of silence. It only offers: what an offer
 * would do is a sentence the owner has to accept, and it then goes through the same path and confirmations as if the
 * owner had said it. Refused twice, a subject is not offered again until the owner turns it back on.
 */
public final class Proactive {
    public static final int MAX_REFUSALS = 2;
    static final long HOUR = 3_600_000L, SOON_MS = 2 * HOUR, FORGOTTEN_MS = 30 * 60_000L, UNDATED_MS = 3 * 24 * HOUR;
    /** How long after a notice "sim", "não" and "não me avisa mais disso" still mean that notice. */
    public static final long ANSWER_MS = 10 * 60_000L, ABOUT_MS = 24 * HOUR;

    public static final class Item {
        /** Stable subject ("lembrete:12", "habito:…"), what the refusals are counted on. */
        public final String topic;
        /** What it is, why it is in this place of the list, and the sentence that does it when the owner accepts (or null). */
        public final String title, why, offer;
        final int rank; final long when;
        Item(String topic, String title, String why, String offer, int rank, long when) { this.topic = topic; this.title = title; this.why = why; this.offer = offer; this.rank = rank; this.when = when; }
        /** The notice, short enough for a notification. */
        public String text() { return Text.capitalize(title) + ": " + why + "." + (offer == null ? "" : rank == 5 ? " Quer que eu faça agora?" : " Quer continuar?"); }
    }

    /** A notice given: its number, for the answer. */
    public static final class Notice {
        public final long id; public final Item item;
        Notice(long id, Item item) { this.id = id; this.item = item; }
    }

    public static final class Rules {
        public final boolean on; public final int perDay, gapMinutes, quietFrom, quietTo;
        public Rules(boolean on, int perDay, int gapMinutes, int quietFrom, int quietTo) {
            this.on = on; this.perDay = Math.max(1, Math.min(10, perDay)); this.gapMinutes = Math.max(15, Math.min(24 * 60, gapMinutes)); this.quietFrom = quietFrom % 24; this.quietTo = quietTo % 24;
        }
        public boolean quiet(int hour) { return quietFrom == quietTo ? false : quietFrom < quietTo ? hour >= quietFrom && hour < quietTo : hour >= quietFrom || hour < quietTo; }
    }

    static final Rules DEFAULT = new Rules(true, 3, 120, 22, 7);
    private static final String KEY = "proactive_rules";

    private final Db db;
    private final LongSupplier clock;
    private final Supplier<ZoneId> zone;

    public Proactive(Db db, LongSupplier clock, Supplier<ZoneId> zone) { this.db = db; this.clock = clock; this.zone = zone; }

    public Rules rules() {
        Db.Row r = db.first("SELECT value FROM settings WHERE key = ?", KEY);
        if (r == null) return DEFAULT;
        try {
            String[] p = r.str("value").split("\\|");
            return new Rules("1".equals(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]), Integer.parseInt(p[4]));
        } catch (RuntimeException e) { return DEFAULT; }
    }

    public void setRules(Rules r) {
        db.exec("INSERT OR REPLACE INTO settings(key, value, updated) VALUES (?,?,?)", KEY, (r.on ? "1" : "0") + "|" + r.perDay + "|" + r.gapMinutes + "|" + r.quietFrom + "|" + r.quietTo, clock.getAsLong());
    }

    // ------------------------------------------------------------------ what there is

    /**
     * Everything that asks for the owner today, most important first: what already passed, what has an hour today (the
     * nearest first), what was left halfway, what waits without a date, and habits of this hour.
     * @param usedToday commands the owner already ran today, so a habit already done is not offered
     */
    public List<Item> today(List<Reminders.Item> reminders, List<OpenTasks.Task> tasks, List<HabitDetector.Habit> habits, Set<String> usedToday) {
        long now = clock.getAsLong();
        ZonedDateTime z = Instant.ofEpochMilli(now).atZone(zone.get());
        List<Item> out = new ArrayList<>();
        for (Reminders.Item r : reminders) {
            String topic = "lembrete:" + r.id;
            if (r.due == null) {
                if (r.created > 0 && now - r.created >= UNDATED_MS) out.add(new Item(topic, r.title, "está anotado há " + (now - r.created) / (24 * HOUR) + " dias, sem data", null, 4, r.created));
                else out.add(new Item(topic, r.title, "está anotado sem data", null, 6, r.created));
            } else if (r.due <= now) out.add(new Item(topic, r.title, "já passou da hora (" + when(r.due, z) + ")", null, 1, r.due));
            else if (Instant.ofEpochMilli(r.due).atZone(zone.get()).toLocalDate().equals(z.toLocalDate()) || r.due - now <= SOON_MS)
                out.add(new Item(topic, r.title, "é " + when(r.due, z), null, 2, r.due));
        }
        for (OpenTasks.Task t : tasks)
            out.add(new Item("tarefa:" + t.id, t.title(), "ficou pela metade; falta " + OpenTasks.words(t.left()), "continua o que estava fazendo", 3, -t.updated));
        for (HabitDetector.Habit h : habits)
            if (h.kind == HabitDetector.Kind.HOUR && h.hour != null && h.hour == z.getHour() && !usedToday.contains(h.steps.get(0)))
                out.add(new Item("habito:" + h.id, Skills.word(h.steps.get(0)), "você costuma fazer isso por volta das " + h.hour + "h", h.steps.get(0), 5, 0));
        out.sort(Comparator.<Item>comparingInt(i -> i.rank).thenComparingLong(i -> i.when));
        return out;
    }

    private String when(long at, ZonedDateTime now) {
        ZonedDateTime d = Instant.ofEpochMilli(at).atZone(zone.get());
        long days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), d.toLocalDate());
        String day = days == 0 ? "hoje" : days == -1 ? "ontem" : days == 1 ? "amanhã" : String.format(Locale.ROOT, "%02d/%02d", d.getDayOfMonth(), d.getMonthValue());
        return day + " às " + d.getHour() + "h" + (d.getMinute() == 0 ? "" : String.format(Locale.ROOT, "%02d", d.getMinute()));
    }

    // ------------------------------------------------------------------ when to speak

    /** The notice to give now, already counted, or null: nothing to say, too soon, enough for today, or time of silence. */
    public synchronized Notice next(List<Item> today) {
        Rules r = rules();
        long now = clock.getAsLong();
        ZonedDateTime z = Instant.ofEpochMilli(now).atZone(zone.get());
        if (!r.on || r.quiet(z.getHour())) return null;
        long midnight = z.toLocalDate().atStartOfDay(zone.get()).toInstant().toEpochMilli();
        if (db.count("SELECT COUNT(*) FROM proactive_log WHERE at >= ?", midnight) >= r.perDay) return null;
        if (db.count("SELECT COUNT(*) FROM proactive_log WHERE at > ?", now - r.gapMinutes * 60_000L) > 0) return null;
        for (Item i : today) {
            // A reminder of the next hours rings by itself at its hour; one far ahead or undated and new is not news.
            if (i.rank == 6 || i.rank == 2 && (i.when - now > SOON_MS || i.when - now < 5 * 60_000L) || i.rank == 1 && now - i.when < FORGOTTEN_MS) continue;
            if (muted(i.topic) || db.count("SELECT COUNT(*) FROM proactive_log WHERE topic = ? AND at >= ?", i.topic, midnight) > 0) continue;
            long id = db.insert("INSERT INTO proactive_log(topic, text, at) VALUES (?,?,?)", i.topic, i.text() + "\n" + (i.offer == null ? "" : i.offer), now);
            db.exec("DELETE FROM proactive_log WHERE at < ?", now - 30 * 24 * HOUR);
            return new Notice(id, i);
        }
        return null;
    }

    public boolean muted(String topic) {
        Db.Row r = db.first("SELECT refused, muted FROM proactive_topics WHERE topic = ?", topic);
        return r != null && (r.num("muted") == 1 || r.num("refused") >= MAX_REFUSALS);
    }

    // ------------------------------------------------------------------ the owner's answer

    /** {id, topic, offer} of the last notice still without an answer inside {@code windowMs}; null when none. */
    public String[] last(long windowMs, boolean unanswered) {
        Db.Row r = db.first("SELECT id, topic, text, outcome FROM proactive_log WHERE at >= ? ORDER BY id DESC", clock.getAsLong() - windowMs);
        return notice(r, unanswered);
    }

    /** The same for one notice by its number; null when it was already answered or is too old. */
    public String[] pending(long id, long windowMs) {
        return notice(db.first("SELECT id, topic, text, outcome FROM proactive_log WHERE id = ? AND at >= ?", id, clock.getAsLong() - windowMs), true);
    }

    private static String[] notice(Db.Row r, boolean unanswered) {
        if (r == null || unanswered && r.str("outcome") != null) return null;
        String t = r.str("text");
        return new String[] {String.valueOf(r.num("id")), r.str("topic"), t.substring(t.indexOf('\n') + 1), t.substring(0, t.indexOf('\n'))};
    }

    /** Learns from the answer. Returns true when this refusal was the one that ends the subject. */
    public boolean answer(long id, boolean accepted) {
        Db.Row r = db.first("SELECT topic, outcome FROM proactive_log WHERE id = ?", id);
        if (r == null || r.str("outcome") != null) return false;
        db.update("UPDATE proactive_log SET outcome = ? WHERE id = ?", accepted ? "accepted" : "refused", id);
        String topic = r.str("topic");
        row(topic);
        // Accepting starts the count again: the subject is wanted.
        db.update(accepted ? "UPDATE proactive_topics SET accepted = accepted + 1, refused = 0, updated = ? WHERE topic = ?" : "UPDATE proactive_topics SET refused = refused + 1, updated = ? WHERE topic = ?", clock.getAsLong(), topic);
        return !accepted && muted(topic);
    }

    /** "não me avisa mais disso". */
    public void mute(String topic) { row(topic); db.update("UPDATE proactive_topics SET muted = 1, updated = ? WHERE topic = ?", clock.getAsLong(), topic); }

    /** Every silenced subject may be offered again. */
    public int unmuteAll() { return db.update("UPDATE proactive_topics SET muted = 0, refused = 0, updated = ? WHERE muted = 1 OR refused > 0", clock.getAsLong()); }

    private void row(String topic) { db.exec("INSERT OR IGNORE INTO proactive_topics(topic, updated) VALUES (?,?)", topic, clock.getAsLong()); }
}
