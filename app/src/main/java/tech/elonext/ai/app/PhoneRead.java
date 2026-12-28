package tech.elonext.ai.app;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.CalendarContract.Instances;
import tech.elonext.ai.agent.Agenda;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.agent.PhoneMaker;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Calendar events and facts about the phone, read once per question and only answered: nothing is kept. */
final class PhoneRead {
    private PhoneRead() {}

    static boolean calendar(Context c) { return c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED; }

    /** Events that touch these days; null when the phone has no calendar to read. */
    static List<Agenda.Event> events(Context c, LocalDate from, int days) {
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        Uri.Builder u = Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(u, from.atStartOfDay(zone).toInstant().toEpochMilli());
        ContentUris.appendId(u, from.plusDays(days).atStartOfDay(zone).toInstant().toEpochMilli() - 1);
        List<Agenda.Event> all = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(u.build(), new String[] {Instances.TITLE, Instances.EVENT_LOCATION, Instances.BEGIN, Instances.ALL_DAY, Instances.END}, Instances.VISIBLE + " = 1", null, Instances.BEGIN + " ASC")) {
            if (q == null) return null;
            while (q.moveToNext()) all.add(new Agenda.Event(q.getString(0), q.getString(1), q.getLong(2), q.getLong(4), q.getInt(3) == 1));
        }
        return all;
    }

    static DeviceCommands.Result agenda(Context c, String range) {
        ZonedDateTime now = ZonedDateTime.now();
        try {
            List<Agenda.Event> all = events(c, Agenda.first(range, now.toLocalDate()), Agenda.days(range));
            return all == null ? new DeviceCommands.Result(false, "Este celular não deixou ler a agenda.") : new DeviceCommands.Result(true, Agenda.describe(all, range, now), true);
        } catch (SecurityException e) { return new DeviceCommands.Result(false, "A permissão da agenda foi retirada."); }
    }

    static PhoneMaker maker() { return PhoneMaker.of(Build.MANUFACTURER, Build.BRAND); }

    static DeviceCommands.Result about(Context c, String what, Map<String, String> apps) {
        if ("android".equals(what)) return new DeviceCommands.Result(true, "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + "), correção de segurança de " + Build.VERSION.SECURITY_PATCH + ".", true);
        if ("model".equals(what)) {
            android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo();
            c.getSystemService(android.app.ActivityManager.class).getMemoryInfo(m);
            String brand = Build.BRAND == null || Build.BRAND.isEmpty() ? Build.MANUFACTURER : Build.BRAND;
            return new DeviceCommands.Result(true, "É um " + tech.elonext.ai.util.Text.capitalize(brand) + ", modelo " + Build.MODEL + ", com Android " + Build.VERSION.RELEASE + ", " + maker().system + ", e " + Math.round(m.totalMem / 1e9) + " GB de RAM.", true);
        }
        boolean games = "games".equals(what);
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, String> a : apps.entrySet()) if (!games || game(c, a.getValue())) l.add(a.getKey());
        if (l.isEmpty()) return new DeviceCommands.Result(true, "Não reconheci nenhum jogo instalado.", true);
        return new DeviceCommands.Result(true, "Você tem " + l.size() + (games ? l.size() == 1 ? " jogo: " : " jogos: " : " aplicativos: ") + String.join(", ", l.subList(0, Math.min(40, l.size()))) + (l.size() > 40 ? " e mais " + (l.size() - 40) : "") + ".", true);
    }

    private static boolean game(Context c, String pkg) {
        try { return c.getPackageManager().getApplicationInfo(pkg, 0).category == ApplicationInfo.CATEGORY_GAME; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }
}
