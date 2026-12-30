package tech.elonext.ai.app

import android.content.ComponentName
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** A entrada dos testes pelo ADB: fechada para aplicativos comuns e inerte sem pedido. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class TestEntryTest {
    @Test fun `so o sistema e o ADB abrem a entrada`() {
        val app = RuntimeEnvironment.getApplication()
        val i = app.packageManager.getActivityInfo(ComponentName(app, TestEntry::class.java), 0)
        assertEquals(android.Manifest.permission.DUMP, i.permission)
        assertEquals(android.Manifest.permission.DUMP, app.packageManager.getReceiverInfo(ComponentName(app, TestProbe::class.java), 0).permission)
    }

    @Test fun `o pedido vai pela memoria do processo e nunca dentro do Intent`() {
        MainActivity.onFront = null
        val a = Robolectric.buildActivity(TestEntry::class.java, Intent().putExtra("pedido", "que horas sao")).create().get()
        val next = Shadows.shadowOf(a).nextStartedActivity
        assertEquals(MainActivity::class.java.name, next.component!!.className)
        assertEquals("conversa", next.getStringExtra("screen"))
        assertTrue(next.extras!!.keySet().none { next.getStringExtra(it) == "que horas sao" })
        assertNotNull(MainActivity.onFront)
        assertTrue(a.isFinishing)
        MainActivity.onFront = null
    }
}
