package com.elonext.poco.voice.android

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** O manifesto já somado ao das bibliotecas: o ONNX Runtime 1.32.0 trazia internet e um provedor de telemetria. */
@RunWith(AndroidJUnit4::class)
class MergedManifestTest {
    @Test fun `nenhuma biblioteca acrescenta internet nem componente de terceiros`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_PROVIDERS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS)
        val permissions = info.requestedPermissions.orEmpty().toSet()
        assertTrue("$permissions", "android.permission.RECORD_AUDIO" in permissions)
        assertTrue("$permissions", "android.permission.INTERNET" !in permissions)
        val parts = (info.providers.orEmpty().toList() + info.services.orEmpty() + info.receivers.orEmpty()).map { it.name }
        // ACCESS_NETWORK_STATE vem do pilar 01 e só lê o estado; sem INTERNET nada sai do aparelho.
        assertEquals(emptyList<String>(), parts.filterNot { it.startsWith("androidx.") })
    }
}
