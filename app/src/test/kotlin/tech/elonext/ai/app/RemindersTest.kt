package tech.elonext.ai.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.elonext.ai.core.Request

/** Lembrete sem permissão de avisos (Android 13+): é dito, é pedido e não some; e tudo volta depois de uma atualização. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RemindersTest {
    private val app = RuntimeEnvironment.getApplication()
    private lateinit var core: Core
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private fun until(what: String, ok: () -> Boolean) { repeat(500) { shadowOf(android.os.Looper.getMainLooper()).idle(); if (ok()) return; Thread.sleep(10) }; fail(what) }
    private fun fire(action: String? = null) = app.sendBroadcast(Intent(app, Reminders::class.java).setAction(action))

    @Before fun up() {
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path
        core = Core.get(app); core.context.applicationInfo.nativeLibraryDir = app.cacheDir.path
        core.db.exec("DELETE FROM tasks"); core.prefs.edit().clear().commit(); MainActivity.visible = false
        both { denyPermissions(Manifest.permission.POST_NOTIFICATIONS) }
    }
    @After fun down() { MainActivity.visible = false; core.db.exec("DELETE FROM tasks") }
    /** Core lives as long as the process: its context may be the application of an earlier test. */
    private fun both(set: org.robolectric.shadows.ShadowApplication.() -> Unit) { shadowOf(app).set(); shadowOf(core.context as Application).set() }
    private fun allow() = both { grantPermissions(Manifest.permission.POST_NOTIFICATIONS) }

    @Test fun theAnswerSaysWhatWillNotAppearAndThePermissionIsAskedOnceInsideTheApp() {
        val no = core.ai.handle(Request.text("me lembra de pagar a luz amanhã às 10h"), null).text
        assertTrue(no, no.startsWith("Lembrete criado") && no.contains("não me deixa mostrar avisos"))
        assertFalse(core.ai.handle(Request.text("me lembra de comprar pão"), null).text.contains("avisos"))
        val a = shadowOf(app)
        Reminders.after(app); assertNull("fora do aplicativo só é dito", a.nextStartedActivity)
        MainActivity.visible = true; Reminders.after(app)
        assertEquals(Manifest.permission.POST_NOTIFICATIONS, a.nextStartedActivity.getStringExtra("permission"))
        Reminders.after(app); assertNull(a.nextStartedActivity)
        allow()
        val yes = core.ai.handle(Request.text("me lembra de pagar a água amanhã às 11h"), null).text
        assertFalse(yes, yes.contains("avisos"))
    }

    @Test fun whatWasNotShownIsNotDoneAndAppearsWhenAllowed() {
        val id = core.ai.reminders.create("pagar a luz", System.currentTimeMillis() - 1000, "teste")
        fire(); until("nada registrado") { core.prefs.getLong("reminders_missed", 0) > 0 }
        Thread.sleep(100)
        assertTrue("concluiu sem mostrar", core.ai.reminders.pending().any { it.id == id }); assertTrue(shadowOf(nm).allNotifications.isEmpty())
        Reminders.schedule(app); assertNull("um alarme por segundo à toa", alarms.peekNextScheduledAlarm())
        allow(); Reminders.schedule(app); assertNotNull(alarms.peekNextScheduledAlarm())
        fire(); until("não apareceu") { shadowOf(nm).allNotifications.isNotEmpty() && core.ai.reminders.pending().none { it.id == id } }
    }

    @Test fun aRoutineWhoseNoticeIsSwitchedOffIsNotSaidToHaveRun() {
        allow(); core.db.exec("DELETE FROM routine_runs")
        val said = core.ai.handle(Request.text("todo dia às 7h me avisa para tomar água"), null).text
        val r = core.ai.routines.list().firstOrNull() ?: return fail(said)
        val fired = RoutineRunner::class.java.getDeclaredMethod("fired", android.content.Context::class.java, Core::class.java, r.javaClass).apply { isAccessible = true }
        fun last(): String { fired.invoke(null, app, core, r); return core.ai.routines.history(r.id, 1).first().result }
        try {
            shadowOf(nm).setNotificationsEnabled(false); assertEquals("avisos do aplicativo desligados", "failed", last())
            shadowOf(nm).setNotificationsEnabled(true); assertEquals("done", last()); assertEquals(1, shadowOf(nm).allNotifications.size); nm.cancelAll()
            nm.getNotificationChannel(RoutineRunner.CHANNEL).importance = NotificationManager.IMPORTANCE_NONE
            assertEquals("só as rotinas desligadas", "failed", last()); assertTrue(shadowOf(nm).allNotifications.isEmpty())
        } finally { shadowOf(nm).setNotificationsEnabled(true); core.db.exec("DELETE FROM learned_skills"); core.db.exec("DELETE FROM routine_runs") }
    }

    @Test fun afterAnUpdateTheRemindersAndTheListeningComeBack() {
        allow(); shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        core.ai.reminders.create("pagar a luz", System.currentTimeMillis() + 3_600_000, "teste")
        app.getSharedPreferences("elonext", 0).edit().putBoolean(VoiceService.WANTED, true).commit()
        val on = app.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MY_PACKAGE_REPLACED).setPackage(app.packageName), 0)
        assertTrue("ninguém recebe a atualização", on.any { it.activityInfo.name == Reminders::class.java.name })
        assertNull(alarms.peekNextScheduledAlarm())
        fire(Intent.ACTION_MY_PACKAGE_REPLACED); until("o lembrete não voltou") { alarms.peekNextScheduledAlarm() != null }
        until("a escuta não foi oferecida") { shadowOf(nm).allNotifications.any { it.extras.getString(android.app.Notification.EXTRA_TITLE) == "A escuta foi interrompida" } }
        assertNull("a escuta só volta com um toque", shadowOf(app).nextStartedService)
    }

    @Test fun aLongDownloadDoesNotHoldTheReminders() {
        allow(); core.ai.reminders.create("pagar a luz", System.currentTimeMillis() - 1000, "teste")
        val end = java.util.concurrent.CountDownLatch(1)
        repeat(3) { core.downloads.execute { end.await() } }
        try { fire(); until("o lembrete esperou o download") { shadowOf(nm).allNotifications.isNotEmpty() } } finally { end.countDown() }
    }

    @Test fun aPlaceNeedsThePreciseLocationAndTheScreenSaysWhatThereIs() {
        val a = shadowOf(app)
        a.grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION); a.denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertTrue(PlaceWatcher.approximate(app)); assertFalse(PlaceWatcher.granted(app))
        core.prefs.edit().putBoolean("setup_done", true).putBoolean("asked_" + Manifest.permission.ACCESS_FINE_LOCATION, true).commit()
        val m = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get(); m.show(PermissionCenter.SCREEN)
        fun texts(v: android.view.View): List<String> = (if (v is android.widget.TextView) listOf(v.text.toString()) else emptyList()) + (if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList())
        assertTrue("Só aproximada" in texts(m.window.decorView))
        val ask = org.robolectric.Robolectric.buildActivity(AskPermission::class.java, AskPermission.of(app, Manifest.permission.ACCESS_FINE_LOCATION)).create().get()
        assertEquals(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), shadowOf(ask).lastRequestedPermission.requestedPermissions.toList())
        m.finish()
    }
}
