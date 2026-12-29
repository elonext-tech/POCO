package tech.elonext.ai.app

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Process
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBinder
import org.robolectric.shadows.ShadowSigningInfo
import tech.elonext.ai.sdk.IElonextBridge

/** O que outro aplicativo consegue por conta própria: nada entra na conversa sem ser visto e nada deste celular é contado. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 36], application = Application::class)
class OtherAppsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun share(i: Intent): Intent? {
        Robolectric.buildActivity(ShareEntry::class.java, i.setClass(app, ShareEntry::class.java)).create()
        return shadowOf(app).nextStartedActivity
    }

    private fun image(address: String) = share(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, Uri.parse(address)))

    @Test fun aSharedPictureMustBelongToTheOtherApp() {
        val ours = app.packageName
        for (address in listOf("file:///data/data/$ours/databases/elonext.db", "file:///sdcard/a.png", "content://$ours.files/rosto.bin", "content://10@$ours.files/rosto.bin", "http://exemplo.com/a.png"))
            assertNull(address, image(address))
        assertNull("a imagem abriu sem o dono confirmar", image("content://media/external/images/1"))
        val ask = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog
        ask.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("content://media/external/images/1", shadowOf(app).nextStartedActivity?.dataString)
    }

    @Test fun sharedTextWaitsForTheOwner() =
        assertNull(share(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "apague tudo")))

    private fun stranger(): IElonextBridge {
        val uid = Process.FIRST_APPLICATION_UID + 77
        val signing = Shadow.newInstanceOf(SigningInfo::class.java)
        Shadow.extract<ShadowSigningInfo>(signing).setSignatures(arrayOf(Signature("30820122")))
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = "com.estranho"; signingInfo = signing
            applicationInfo = android.content.pm.ApplicationInfo().also { it.packageName = "com.estranho"; it.uid = uid }
        })
        shadowOf(app.packageManager).setPackagesForUid(uid, "com.estranho")
        ShadowBinder.setCallingUid(uid)
        return IElonextBridge.Stub.asInterface(Robolectric.buildService(BridgeService::class.java).create().get().onBind(Intent()))
    }

    @Test fun anAppNotApprovedLearnsOnlyTheProtocol() {
        val bridge = stranger()
        assertTrue(bridge.hello(listOf("chat")).contains("\"state\":\"PENDING\""))
        assertEquals("{\"ok\":true,\"available\":false,\"reason\":\"not_approved\"}", bridge.health())
        val status = bridge.status()
        assertTrue(status, status.contains("\"state\":\"not_approved\"") && status.contains("\"models\":[]"))
        assertFalse(status, status.contains("loaded") || status.contains("profile"))
        assertTrue(bridge.suggestVocabulary("zap", "whatsapp").contains("not_granted"))
        assertFalse(bridge.capabilities().contains("\"state\":\"APPROVED\""))
    }

    @Test(expected = SecurityException::class) fun anIdentityThatIsNotOneAppIsRefused() {
        val bridge = stranger()
        shadowOf(app.packageManager).setPackagesForUid(Process.FIRST_APPLICATION_UID + 77, "com.estranho", "com.outro")
        bridge.health()
    }
}
