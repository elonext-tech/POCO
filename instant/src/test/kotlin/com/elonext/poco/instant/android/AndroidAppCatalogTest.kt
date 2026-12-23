package com.elonext.poco.instant.android

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class AndroidAppCatalogTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val packages = shadowOf(application.packageManager)
    private val catalog = AndroidAppCatalog(application)

    private fun install(name: String, launcher: Boolean = true) {
        val component = ComponentName(name, "$name.Main")
        packages.addActivityIfNotPresent(component)
        if (launcher) packages.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private fun find(name: String) = runBlocking { catalog.installed() }.singleOrNull { it.packageName == name }

    @Test fun `lista so quem tem icone e informa o desativado`() {
        install("org.example.on")
        install("org.example.service", launcher = false)
        install("org.example.off")
        packages.getInternalMutablePackageInfo("org.example.off").applicationInfo!!.enabled = false
        assertEquals(true, find("org.example.on")?.enabled)
        assertNull(find("org.example.service"))
        assertEquals(false, find("org.example.off")?.enabled)
    }

    @Test @Config(sdk = [31, 36]) fun `instalacao e remocao avisam ate o fechamento`() {
        var changes = 0
        fun send(action: String) {
            application.sendBroadcast(Intent(action, Uri.parse("package:org.example.on")))
            ShadowLooper.idleMainLooper()
        }
        val before = shadowOf(application).registeredReceivers.size
        val subscription = catalog.observe { changes++ }
        listOf(Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED, Intent.ACTION_PACKAGE_REPLACED, Intent.ACTION_PACKAGE_CHANGED).forEach(::send)
        assertEquals(4, changes)
        subscription.close()
        subscription.close()
        send(Intent.ACTION_PACKAGE_ADDED)
        assertEquals(4, changes)
        assertEquals(before, shadowOf(application).registeredReceivers.size)
    }
}
