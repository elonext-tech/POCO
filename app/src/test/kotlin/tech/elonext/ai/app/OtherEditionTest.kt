package tech.elonext.ai.app

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Two editions on one phone: only one listens, and an old one that cannot be asked is reported. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OtherEditionTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val other = OtherEdition.name(app.packageName)

    private fun install(version: Long) = shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = other; longVersionCode = version })
    private fun sent() = shadowOf(app).broadcastIntents.filter { it.action == OtherEdition.TAKEN }

    @Test fun `cada edicao conhece a outra`() {
        assertEquals("tech.elonext.ai.homologacao", OtherEdition.name("tech.elonext.ai"))
        assertEquals("tech.elonext.ai", OtherEdition.name("tech.elonext.ai.homologacao"))
    }

    @Test fun `sozinho no celular nao avisa ninguem`() {
        OtherEdition.hush(app)
        assertFalse(OtherEdition.disputes(app))
        assertTrue(sent().isEmpty())
    }

    @Test fun `uma versao antiga e apontada e uma nova nao`() {
        install(1801)
        assertTrue(OtherEdition.disputes(app))
        install(OtherEdition.UNDERSTANDS)
        assertFalse(OtherEdition.disputes(app))
    }

    @Test @Config(sdk = [33]) fun `sem a identidade de quem envia, o aviso aparece e nada e enviado`() {
        install(OtherEdition.UNDERSTANDS)
        assertTrue(OtherEdition.disputes(app))
        OtherEdition.hush(app)
        assertTrue(sent().isEmpty())
    }

    @Test fun `ao comecar a ouvir, avisa so a outra edicao`() {
        install(OtherEdition.UNDERSTANDS)
        OtherEdition.hush(app)
        assertEquals(listOf(other), sent().map { it.component!!.packageName })
    }

    @Test fun `quem cedeu o microfone so volta quando o dono pede`() {
        val prefs = app.getSharedPreferences("elonext", 0)
        prefs.edit().putBoolean("voice_gave_way", true).commit()
        assertFalse("a outra foi desinstalada", OtherEdition.gaveWay(app))
        install(OtherEdition.UNDERSTANDS)
        assertTrue(OtherEdition.gaveWay(app))
        OtherEdition.hush(app)
        assertFalse(OtherEdition.gaveWay(app))
    }

    @Test fun `microfone mudo nunca vira Ouvindo`() {
        assertEquals("Não estou ouvindo", AssistantSession.brief("microfone mudo: o ELONEXT pode estar ouvindo ao mesmo tempo. Desligue a escuta dele"))
        assertEquals("Ouvindo…", AssistantSession.brief("ouvindo"))
    }

    @Test fun `retomar avisa a outra edicao`() {
        install(OtherEdition.UNDERSTANDS)
        Core.get(app).voice().resume()
        assertEquals(1, sent().size)
    }

    @Test fun `quem nao se identifica como a outra edicao e ignorado`() {
        OtherEdition().onReceive(app, Intent(OtherEdition.TAKEN))   // no sender: must not even look for the running voice
        assertTrue(sent().isEmpty())
    }
}
