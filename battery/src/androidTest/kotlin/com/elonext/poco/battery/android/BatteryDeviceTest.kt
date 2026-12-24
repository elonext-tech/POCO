package com.elonext.poco.battery.android

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.battery.contracts.Support
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Confere a coerência das respostas do aparelho, sem supor valores. */
@RunWith(AndroidJUnit4::class)
class BatteryDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val platform = AndroidBatteryPlatform(context)

    @After fun close() = platform.close()

    @Test fun readingMatchesTheSystemBroadcast() {
        val sample = platform.sample()
        val intent = checkNotNull(context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
        val expected = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        assertTrue("${sample.percent} x $expected", checkNotNull(sample.percent) in expected - 1..expected + 1)
        assertNotNull(sample.plug)
        assertEquals(Support.SUPPORTED, platform.capabilities().state)
    }

    @Test fun conditionsAnswerWhereTheyExist() {
        val conditions = platform.conditions()
        assertEquals(context.getSystemService(PowerManager::class.java).isPowerSaveMode, conditions.powerSave)
        assertNotNull(conditions.deviceIdle)
        assertNotNull(conditions.ignoringOptimizations)
        if (Build.VERSION.SDK_INT >= 28) { assertNotNull(conditions.bucket); assertNotNull(conditions.backgroundRestricted) } else assertNull(conditions.bucket)
        if (Build.VERSION.SDK_INT >= 33) assertNotNull(conditions.lightIdle) else assertNull(conditions.lightIdle)
    }

    @Test fun listenerRegistersAndIsRemoved() {
        repeat(5) { checkNotNull(platform.listen { }).also { it.close(); it.close() } }
        assertEquals(Support.SUPPORTED, platform.capabilities().events)
    }

    @Test fun readingNeedsNoPermission() {
        val requested = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertEquals(emptyList<String>(), requested.filter { "BATTERY" in it || "WAKE_LOCK" in it || "USAGE_STATS" in it || "POWER" in it })
    }
}
