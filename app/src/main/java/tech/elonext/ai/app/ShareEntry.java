package tech.elonext.ai.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Objetivo 18: continuidade entre aplicativos iniciada pelo proprietário, só com APIs oficiais do Android (nenhum
 * serviço de acessibilidade). Recebe "Compartilhar" de texto ou imagem e "Perguntar ao ELONEXT" no menu do texto
 * selecionado (ACTION_PROCESS_TEXT). O texto vira o assunto da conversa ({@code Intelligence.noteShared}: limitado,
 * segredos redigidos, só na conversa); a imagem abre a visão sem câmera. Não desenha nada e fecha logo.
 */
public final class ShareEntry extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved == null) take(getIntent());
        finish();
    }

    private void take(Intent i) {
        if (i == null) return;
        String type = i.getType() == null ? "" : i.getType();
        Uri image = Intent.ACTION_SEND.equals(i.getAction()) && type.startsWith("image/") ? stream(i) : null;
        if (image != null) {   // the vision flow with this picture, no camera
            startActivity(VisionActivity.picture(this, image, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            return;
        }
        CharSequence text = Intent.ACTION_PROCESS_TEXT.equals(i.getAction()) ? i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            : Intent.ACTION_SEND.equals(i.getAction()) ? i.getCharSequenceExtra(Intent.EXTRA_TEXT) : null;
        if (text == null || text.toString().trim().isEmpty()) { Toast.makeText(this, "Não chegou nenhum texto.", Toast.LENGTH_SHORT).show(); return; }
        Core core = Core.get(this);
        String from = source(), said = text.toString();
        core.aiThread.execute(() -> core.ai.noteShared(from, said));
        Toast.makeText(this, "Recebi o texto. Pergunte: \"resume isso\", \"traduz isso\", \"o que você sabe sobre isso\" ou \"me lembra disso amanhã\".", Toast.LENGTH_LONG).show();
        startActivity(new Intent(this, MainActivity.class).putExtra("screen", "conversa").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Only a document another app lends: a path ("file:") could name a file of this app, which that app cannot read itself. */
    private Uri stream(Intent i) {
        Uri u = extra(i);
        String owner = u == null || !"content".equals(u.getScheme()) ? null : u.getAuthority();
        if (owner != null) owner = owner.substring(owner.lastIndexOf('@') + 1);   // "10@…": another space of the same phone
        return owner == null || owner.startsWith(getPackageName()) ? null : u;
    }

    @SuppressWarnings("deprecation")
    private static Uri extra(Intent i) {
        return Build.VERSION.SDK_INT >= 33 ? i.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class) : (Uri) i.getParcelableExtra(Intent.EXTRA_STREAM);
    }

    /** Which app sent it, only for the audit line; never used to grant anything. */
    private String source() {
        String p = getCallingPackage();
        if (p != null) return p;
        Uri r = getReferrer();
        return r != null && r.getHost() != null ? r.getHost() : "outro aplicativo";
    }
}
