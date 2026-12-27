package tech.elonext.ai.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.system.Os;
import android.system.OsConstants;
import tech.elonext.ai.diagnostics.InstallReport;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Facts for {@link InstallReport}, read from this installation (stage 30). Reads only; changes nothing. */
final class InstallCheck {
    private InstallCheck() {}

    @SuppressWarnings("deprecation")
    static List<InstallReport.Item> run(Context c, Core core) {
        InstallReport.Facts f = new InstallReport.Facts();
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi;
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28) {
                pi = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                sigs = pi.signingInfo == null ? new Signature[0] : pi.signingInfo.hasMultipleSigners() ? pi.signingInfo.getApkContentsSigners() : pi.signingInfo.getSigningCertificateHistory();
                if (sigs != null && sigs.length > 1 && !pi.signingInfo.hasMultipleSigners()) sigs = new Signature[] {sigs[sigs.length - 1]}; // current signer
            } else {
                pi = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES);
                sigs = pi.signatures;
            }
            f.versionName = pi.versionName == null ? "" : pi.versionName;
            f.versionCode = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            f.firstInstall = pi.firstInstallTime; f.lastUpdate = pi.lastUpdateTime;
            if (sigs != null) for (Signature s : sigs) f.certSha256.add(hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())));
            f.debuggable = (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        } catch (Exception e) {
            f.versionName = "?";
        }
        f.schemaVersion = (int) core.db.count("PRAGMA user_version");
        f.schemaLatest = tech.elonext.ai.storage.Schema.latest();
        f.abis = new ArrayList<>(Arrays.asList(Build.SUPPORTED_ABIS));
        f.pageSize = Os.sysconf(OsConstants._SC_PAGESIZE);
        f.memories = core.ai.memory.size();
        f.documents = core.ai.knowledge.count();
        f.reminders = core.ai.reminders.pending().size();
        return InstallReport.judge(f);
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }
}
