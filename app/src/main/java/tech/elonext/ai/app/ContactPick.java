package tech.elonext.ai.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.widget.Toast;

/**
 * T50: opens the system contact picker (no READ_CONTACTS: Android grants read access to the one row the owner picks),
 * reads that phone number once and hands it to the dialer, the messages app or WhatsApp (its public wa.me address), which the owner then uses. The number is
 * not stored, logged or sent anywhere, and nothing is called or sent by the app.
 */
public final class ContactPick extends Activity {
    private static final int PICK = 1;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return;   // recreated while the picker is open: wait for its result
        try {
            startActivityForResult(new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI), PICK);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Este aparelho não tem a lista de contatos do Android.", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        String number = null;
        if (request == PICK && result == RESULT_OK && data != null && data.getData() != null) {
            try (Cursor c = getContentResolver().query(data.getData(), new String[] {ContactsContract.CommonDataKinds.Phone.NUMBER}, null, null, null)) {
                if (c != null && c.moveToFirst()) number = c.getString(0);
            } catch (SecurityException | IllegalArgumentException e) {
                number = null;
            }
        }
        if (number != null && !number.trim().isEmpty()) {
            boolean sms = "sms".equals(getIntent().getStringExtra("action"));
            if ("whatsapp".equals(getIntent().getStringExtra("action"))) { whatsapp(number, getIntent().getStringExtra("text")); finish(); return; }
            Intent next = sms ? new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
                : new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)));
            String text = getIntent().getStringExtra("text");   // "manda mensagem pra Ana dizendo que …": filled, never sent
            if (sms && text != null && !text.isEmpty()) next.putExtra("sms_body", text);
            try { startActivity(next); }
            catch (ActivityNotFoundException e) { Toast.makeText(this, sms ? "Nenhum app de mensagens atendeu." : "Nenhum discador atendeu.", Toast.LENGTH_LONG).show(); }
        } else if (result == RESULT_OK) {
            Toast.makeText(this, "Esse contato não tem telefone.", Toast.LENGTH_LONG).show();
        }
        finish();
    }

    /** The conversation with this one person; the message is filled in and the owner sends it. */
    private void whatsapp(String number, String text) {
        android.telephony.TelephonyManager phone = getSystemService(android.telephony.TelephonyManager.class);   // null on a tablet
        String country = phone == null ? null : phone.getSimCountryIso();
        String full = android.telephony.PhoneNumberUtils.formatNumberToE164(number, country == null || country.isEmpty() ? "BR" : country.toUpperCase(java.util.Locale.ROOT));
        if (full == null) { Toast.makeText(this, "Esse número não está completo. Confira o DDD no contato.", Toast.LENGTH_LONG).show(); return; }
        Uri at = Uri.parse("https://wa.me/" + full.substring(1) + (text == null || text.isEmpty() ? "" : "?text=" + Uri.encode(text)));
        for (String p : tech.elonext.ai.agent.InsideApps.packages("WhatsApp")) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, at).setPackage(p)); return; }
            catch (ActivityNotFoundException ignored) { /* the business edition */ }
        }
        Toast.makeText(this, "O WhatsApp não está instalado neste celular.", Toast.LENGTH_LONG).show();
    }
}
