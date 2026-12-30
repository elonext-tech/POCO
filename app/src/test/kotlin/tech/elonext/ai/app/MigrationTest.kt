package tech.elonext.ai.app

import android.app.Application
import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.elonext.ai.models.ModelInstaller

/** A atualização: a instalação antiga é montada em disco, o aplicativo abre de novo como 0.22 e os dados do dono são comparados. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h851dp-xhdpi")
class MigrationTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("elonext", Context.MODE_PRIVATE)
    private val models = File(app.filesDir, "models")
    /** O que é do dono, em tabelas; o registro de modelos e a auditoria mudam com a atualização, e as cópias em memória não contam. */
    private val changes = setOf("model_registry", "audit_log", "audit", "android_metadata", "sqlite_sequence")

    private fun open(): Core { app.applicationInfo.nativeLibraryDir = app.cacheDir.path; return Core.get(app).also { c -> assertEquals("o banco é o desta instalação", app.getDatabasePath("elonext.db").path, c.db.query("SELECT file AS f FROM pragma_database_list WHERE name = 'main'").first().str("f")) } }

    /** Outro teste do mesmo processo pode ter deixado o dele aberto, com o banco em outra pasta. */
    @org.junit.Before fun forget() = Core::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

    /** O processo termina: nada continua em memória, só o que está em disco. */
    private fun end(c: Core) {
        settle(c); c.db.close()
        forget()
    }
    private fun settle(c: Core) { repeat(4) { c.ioThread.submit {}.get(); c.aiThread.submit {}.get(); Thread.sleep(150); shadowOf(android.os.Looper.getMainLooper()).idle() } }

    private fun tables(c: Core): Map<String, List<String>> {
        val names = c.db.query("SELECT name AS n FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '%fts%'").map { it.str("n") }.filter { it !in changes }
        return names.associateWith { t ->
            val cols = c.db.query("SELECT name AS n FROM pragma_table_info('$t')").map { it.str("n") }
            c.db.query("SELECT " + cols.joinToString(" || '|' || ") { "COALESCE(CAST($it AS TEXT), '~')" } + " AS r FROM $t").map { it.str("r") }.sorted()
        }
    }
    private fun hollow(f: File, n: Long) { f.parentFile!!.mkdirs(); RandomAccessFile(f, "rw").use { it.setLength(n) } }
    private fun installed(c: Core, id: String) {
        val s = c.catalog.first { it.id == id }; val f = c.installer.fileFor(s)
        if (s.isBundle) s.files.forEach { hollow(File(f, it.path), it.sizeBytes) } else hollow(f, s.sizeBytes)
        c.db.exec("INSERT OR REPLACE INTO model_registry(id, manifest, state, path, installed) VALUES (?,?,?,?,?)", id, "{}", "INSTALLED", f.absolutePath, 1L)
    }

    private fun owner(c: Core) {
        val quiet = object : tech.elonext.ai.core.Intelligence.Sink {}
        for (t in listOf("lembra que minha vó se chama Rosa", "anota comprar pão", "me lembra de ligar para o médico amanhã às 9 horas", "que horas são"))
            c.ai.handle(tech.elonext.ai.core.Request.text(t), quiet)
        c.ai.knowledge.importDocument("apostila.txt", "O motor de indução gira por causa do campo magnético girante.".toByteArray(), "arquivo", null, null)
        prefs.edit().putBoolean("setup_done", true).putString("voice_wake", "Jarvis, IT").putString("voice_profile", "TITAN").putFloat("voice_speed", 1.2f).putLong("voice_last", 5L)
            .putString("voice_speaker_gate_sealed", "Y2FkYXN0cm8=").putBoolean("nexus_joined", true).putBoolean("nexus_on", true).putBoolean("nexus_images", true)
            .remove(Core.PACKS_SEEN).remove(Core.PACKS_MOVED).commit()
        File(app.noBackupFilesDir, "nexus.bin").writeBytes(ByteArray(64) { it.toByte() })
        File(app.filesDir, "copias").mkdirs(); File(app.filesDir, "copias/antiga.bin").writeBytes(ByteArray(500) { 7 })
    }

    private val mine = listOf("setup_done", "voice_wake", "voice_profile", "voice_speed", "voice_last", "voice_speaker_gate_sealed", "nexus_joined", "nexus_on", "nexus_images", "personality")

    private fun update(before: Core): Core {
        settle(before)
        // As últimas gravações saem em outra linha de execução: a fotografia só vale quando o banco parou de mudar.
        var rows = tables(before)
        for (i in 0..20) { settle(before); val again = tables(before); if (again == rows) break; rows = again; assertTrue("o banco não parou", i < 20) }
        val kept = prefs.all.filterKeys { it in mine }
        assertTrue("$rows", rows.values.sumOf { it.size } > 4)
        end(before)
        val now = open(); settle(now)
        val after = tables(now)
        for ((t, r) in rows) assertTrue("$t: antes ${r - after[t].orEmpty().toSet()} depois ${after[t].orEmpty() - r.toSet()}", after[t].orEmpty().containsAll(r))
        assertEquals(kept, prefs.all.filterKeys { it in mine })
        assertArrayEquals(ByteArray(500) { 7 }, File(app.filesDir, "copias/antiga.bin").readBytes())
        assertArrayEquals("a entrada na conta", ByteArray(64) { it.toByte() }, File(app.noBackupFilesDir, "nexus.bin").readBytes())
        assertEquals("ok", tech.elonext.ai.storage.DbHealth.check(now.db))
        assertEquals("a voz não é enviada sem uma autorização nova", false, Nexus.voiceAllowed(prefs))
        assertTrue(now.ai.memory.size() > 0)
        return now
    }

    /** Quem usava NOVA passa a ouvir TITAN; o resto das escolhas continua. */
    @Test fun novaBecomesTitanAndNothingElseChanges() {
        val old = open(); owner(old); settle(old); VoiceStack(old)
        for (was in listOf("NOVA", "LUNA")) {
            prefs.edit().putString("voice_profile", was).putString("voice_tts", "supertonic-3-compacto").putBoolean("voice_aec", true).commit()
            val before = prefs.all.filterKeys { it.startsWith("voice_") && it != "voice_profile" }
            VoiceStack(old)
            assertEquals("TITAN", prefs.getString("voice_profile", null))
            assertEquals(before, prefs.all.filterKeys { it.startsWith("voice_") && it != "voice_profile" })
        }
        assertEquals(1.2f, prefs.getFloat("voice_speed", 0f), 0f)
        end(old)
    }

    /** 0.21: reconhecedor e vozes eram lidos de dentro do APK; as partes pequenas estavam extraídas. */
    @Test fun from021OnlyTheVoiceInsideTheAppLeavesAndItIsSaid() {
        val old = open(); owner(old)
        listOf(VoiceStack.VAD, "sounds-ced-tiny-int8", "vision-hands-mediapipe").forEach { installed(old, it) }
        prefs.edit().putBoolean(Core.ROOM, true).putStringSet("fabrica_entregue", setOf("silero-vad-v5@v5:643854")).commit()
        val now = update(old)
        for (id in listOf(VoiceStack.VAD, "sounds-ced-tiny-int8", "vision-hands-mediapipe")) assertEquals(id, ModelInstaller.State.INSTALLED, now.installer.state(id))
        assertNull(now.installer.installedPath("parakeet-v3-compacto"))
        assertTrue(prefs.getBoolean(Core.PACKS_MOVED, false))
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.show(tech.elonext.ai.design.Navigation.MODULES); repeat(6) { Thread.sleep(30); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)) }
        val seen = texts(a.window.decorView)
        assertTrue("$seen", "A voz virou um pacote opcional" in seen)
        for (n in tech.elonext.ai.voice.WakeWord.names(prefs.getString("voice_wake", null))) { assertTrue("$n precisaria de pacote", LightNames.isReady(now, n)); assertTrue(n, now.voice().howCalled(n).startsWith("Pronto")) }
        end(now)
    }

    /** Antes da 0.18: gigabytes de modelos em arquivo, com o reconhecedor e as vozes maiores. Os que servem à voz continuam em uso. */
    @Test fun fromTheOldOnesOfManyGigabytesTheHeavyLeaveAndTheVoiceStays() {
        val old = open(); owner(old)
        listOf(VoiceStack.VAD, "parakeet-tdt-0.6b-v3-int8", "supertonic-3-int8").forEach { installed(old, it) }
        val heavy = listOf(File(models, "qwen3.5-4b-q4km.gguf"), File(models, "qwen3.5-9b-q4km.gguf.part"), File(app.filesDir, "packs/wikipedia-pt-2026-05-1.db"))
        heavy.forEach { hollow(it, 2L shl 30) }
        prefs.edit().remove(Core.ROOM).commit()
        val now = update(old)
        heavy.forEach { assertFalse(it.name, it.exists()) }
        assertTrue("o reconhecedor antigo continua servindo", now.voice().recognitionInstalled())
        assertEquals("supertonic-3-int8", now.voice().voiceInUse())
        assertTrue(now.voice().canBeCalled())
        assertTrue("nada do que está em uso é oferecido para apagar", now.installer.spare(now.fullCatalog).none { it.role == "asr" || it.role == "tts" })
        end(now)
    }

    private fun texts(v: android.view.View): List<String> = (if (v is android.widget.TextView) listOf(v.text.toString()) else emptyList()) + (if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList())
}
