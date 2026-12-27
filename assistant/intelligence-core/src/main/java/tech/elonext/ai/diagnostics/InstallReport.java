package tech.elonext.ai.diagnostics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Installation and migration check (stage 30): what the phone reports about this installation, compared with what a
 * correct official update must be. Facts come from PackageManager, Build, the database and the system page size; this
 * class only judges them, so the judgement is tested on the host. A failed item says what to do; nothing is changed.
 */
public final class InstallReport {
    /** SHA-256 of the official release certificate (public value; the key never leaves the owner's machine). */
    public static final String OFFICIAL_CERT = "83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5";

    public static final class Facts {
        public String versionName = "";
        public long versionCode;
        public List<String> certSha256 = new ArrayList<>();
        public int schemaVersion, schemaLatest;
        public List<String> abis = new ArrayList<>();
        public long pageSize;
        public long firstInstall, lastUpdate;
        public boolean debuggable;
        public long memories, documents, reminders;
    }

    public enum Verdict { OK, WARN, FAIL }

    public static final class Item {
        public final Verdict verdict; public final String text;
        Item(Verdict v, String t) { verdict = v; text = t; }
        @Override public String toString() { return (verdict == Verdict.OK ? "✓ " : verdict == Verdict.WARN ? "! " : "✗ ") + text; }
    }

    public static List<Item> judge(Facts f) {
        List<Item> out = new ArrayList<>();
        boolean official = f.certSha256.size() == 1 && OFFICIAL_CERT.equalsIgnoreCase(f.certSha256.get(0));
        if (official) out.add(new Item(Verdict.OK, "Assinatura oficial (certificado " + OFFICIAL_CERT.substring(0, 8) + "…" + OFFICIAL_CERT.substring(56) + ")"));
        else if (f.certSha256.isEmpty()) out.add(new Item(Verdict.FAIL, "Assinatura não pôde ser lida"));
        else out.add(new Item(f.debuggable ? Verdict.WARN : Verdict.FAIL, "Assinatura diferente da oficial (" + shortCerts(f.certSha256) + ")"
            + (f.debuggable ? ": build de teste; não atualiza a versão oficial sem desinstalar" : ": não é um APK oficial")));
        int[] v = parse(f.versionName);
        long expected = v == null ? -1 : v[0] * 10000L + v[1] * 100L + v[2];
        out.add(new Item(expected == f.versionCode ? Verdict.OK : Verdict.FAIL, "Versão " + f.versionName + " · versionCode " + f.versionCode
            + (expected == f.versionCode ? "" : " (esperado " + expected + ")")));
        if (f.schemaVersion == f.schemaLatest) out.add(new Item(Verdict.OK, "Banco migrado: esquema " + f.schemaVersion + " de " + f.schemaLatest));
        else if (f.schemaVersion > f.schemaLatest) out.add(new Item(Verdict.FAIL, "Banco de uma versão mais nova (" + f.schemaVersion + " > " + f.schemaLatest + "): não volte a versão do app"));
        else out.add(new Item(Verdict.FAIL, "Migração incompleta: esquema " + f.schemaVersion + " de " + f.schemaLatest + " (reabra o app; se persistir, exporte o diagnóstico)"));
        boolean arm64 = !f.abis.isEmpty() && "arm64-v8a".equals(f.abis.get(0));
        out.add(new Item(arm64 ? Verdict.OK : Verdict.WARN, "ABI principal " + (f.abis.isEmpty() ? "desconhecida" : f.abis.get(0)) + (arm64 ? "" : " (o motor nativo é só arm64-v8a)")));
        out.add(new Item(f.pageSize == 4096 || f.pageSize == 16384 ? Verdict.OK : Verdict.WARN, "Página de memória " + f.pageSize + " bytes"
            + (f.pageSize == 16384 ? " (16 KB: bibliotecas alinhadas a 16 KB exigidas, e este APK é)" : "")));
        boolean updated = f.lastUpdate > f.firstInstall;
        out.add(new Item(Verdict.OK, updated ? "Atualizado sobre uma instalação anterior (dados mantidos pelo Android)" : "Instalação nova (sem versão anterior neste aparelho)"));
        out.add(new Item(Verdict.OK, String.format(Locale.ROOT, "Dados presentes: %d memórias, %d documentos, %d lembretes pendentes", f.memories, f.documents, f.reminders)));
        return out;
    }

    public static Verdict overall(List<Item> items) {
        Verdict worst = Verdict.OK;
        for (Item i : items) if (i.verdict.ordinal() > worst.ordinal()) worst = i.verdict;
        return worst;
    }

    private static String shortCerts(List<String> c) {
        List<String> s = new ArrayList<>();
        for (String x : c) s.add(x.length() >= 16 ? x.substring(0, 8) + "…" + x.substring(x.length() - 8) : x);
        return String.join(", ", s);
    }

    private static int[] parse(String v) {
        String[] p = v.split("[.-]");
        if (p.length < 3) return null;
        try { return new int[] {Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])}; } catch (NumberFormatException e) { return null; }
    }
}
