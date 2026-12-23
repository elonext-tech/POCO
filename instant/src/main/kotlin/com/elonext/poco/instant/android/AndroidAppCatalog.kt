package com.elonext.poco.instant.android

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Aplicativos com ícone no launcher; a visibilidade vem de `<queries>`, sem QUERY_ALL_PACKAGES. */
public class AndroidAppCatalog(context: Context) : AppCatalog {
    private val context = context.applicationContext

    override suspend fun installed(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val packages = context.packageManager
        val usable = launchers(packages, 0)
        // Um atalho alternativo desligado não é um aplicativo desativado: conta só o estado do aplicativo inteiro.
        val disabled = launchers(packages, PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS)
            .filter { !it.activityInfo.applicationInfo.enabled }
        (usable.map { it to true } + disabled.map { it to false })
            .distinctBy { (info, _) -> info.activityInfo.packageName }
            // O nome sob o ícone é o que a pessoa lê e fala; o do pacote pode ser outro.
            .map { (info, enabled) -> InstalledApp(info.activityInfo.packageName, info.loadLabel(packages).toString(), enabled) }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag") // O sinalizador só existe a partir da API 33; antes, estes avisos já são protegidos.
    override fun observe(onChange: () -> Unit): AutoCloseable {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onChange()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        val open = AtomicBoolean(true)
        return AutoCloseable { if (open.compareAndSet(true, false)) context.unregisterReceiver(receiver) }
    }

    private fun launchers(packages: PackageManager, flags: Int): List<ResolveInfo> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packages.queryIntentActivities(intent, flags)
        }
    }
}
