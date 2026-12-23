package com.elonext.poco.instant.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.SafeLink

internal class LinkOpener(private val context: Context, private val screens: ScreenStarter) {
    suspend fun open(link: SafeLink): ActionResult {
        // O texto vai só ao aplicativo de SMS escolhido nas configurações, não a qualquer um que se ofereça.
        val name = link.packageName ?: return Telephony.Sms.getDefaultSmsPackage(context)?.let { screens.start(intent(link, it)) } ?: refuse(ActionReason.NO_HANDLER)
        // O texto de uma mensagem não vai parar no navegador quando falta o WhatsApp.
        val message = name == WHATSAPP
        val targets = if (message) listOf(WHATSAPP, WHATSAPP_BUSINESS) else listOf(name, null)
        targets.forEach { target ->
            val result = screens.start(intent(link, target))
            if (result.reason != ActionReason.NO_HANDLER) return result
        }
        return refuse(if (message) ActionReason.APP_NOT_INSTALLED else ActionReason.NO_HANDLER)
    }

    private fun intent(link: SafeLink, target: String?): Intent {
        val uri = Uri.parse(link.uri)
        val intent = if (uri.scheme == "smsto") Intent(Intent.ACTION_SENDTO, uri) else Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        return intent.setPackage(target)
    }

    private companion object {
        const val WHATSAPP = "com.whatsapp"
        const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    }
}
