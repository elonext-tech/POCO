package com.elonext.poco.instant.android

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.InstalledApp

internal class AppLauncher(context: Context, private val screens: ScreenStarter) {
    private val packages = context.packageManager

    /** Confere de novo: o aplicativo pode ter saído ou sido desativado depois da leitura do catálogo. */
    suspend fun open(app: InstalledApp): ActionResult {
        val info = try { info(app.packageName) } catch (_: PackageManager.NameNotFoundException) { return refuse(ActionReason.APP_NOT_INSTALLED) }
        if (!info.enabled) return refuse(ActionReason.APP_DISABLED)
        val intent = packages.getLaunchIntentForPackage(app.packageName) ?: return refuse(ActionReason.NOT_LAUNCHABLE)
        val result = screens.start(intent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        return if (result.reason == ActionReason.NO_HANDLER) refuse(ActionReason.NOT_LAUNCHABLE) else result
    }

    private fun info(name: String): ApplicationInfo {
        val flags = PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packages.getApplicationInfo(name, flags)
        }
    }
}
