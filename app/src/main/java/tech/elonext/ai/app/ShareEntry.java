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
 * segredos redigidos, só na conversa); a imagem abre a visão sem câmera. Os dois só entram
 * depois que o dono confirma: outro aplicativo em primeiro plano pode abrir esta tela sozinho.
 */
public final class ShareEntry extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null || !take(getIntent())) finish();
    }

    /** True while the owner is being asked: another app in front can open this screen by itself, so nothing enters the conversation unseen. */
    private boolean take(Intent i) {
        if (i == null) return false;
        String type = i.getType() == null ? "" : i.getType();
        Uri image = Intent.ACTION_SEND.equals(i.getAction()) && type.startsWith("image/") ? stream(i) : null;
        if (image != null) {   // the vision flow with this picture, no camera
            Ui.dialog(this).setTitle("Analisar esta imagem?").setMessage("Ela foi enviada por outro aplicativo. A análise acontece no celular.")
                .setPositiveButton("Analisar", (d, w) -> startActivity(VisionActivity.picture(this, image, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)))
                .setNegativeButton("Descartar", null).setOnDismissListener(d -> finish()).show();
            return true;
        }
        CharSequence text = Intent.ACTION_PROCESS_TEXT.equals(i.getAction()) ? i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            : Intent.ACTION_SEND.equals(i.getAction()) ? i.getCharSequenceExtra(Intent.EXTRA_TEXT) : null;
        if (text == null || text.toString().trim().isEmpty()) { Toast.makeText(this, "Não chegou nenhum texto.", Toast.LENGTH_SHORT).show(); return false; }
        String from = source(), said = text.toString();
        Ui.dialog(this).setTitle("Usar este texto na conversa?").setMessage(tech.elonext.ai.util.Text.clip(said.trim(), 400))
            .setPositiveButton("Usar", (d, w) -> use(from, said)).setNegativeButton("Descartar", null).setOnDismissListener(d -> finish()).show();
        return true;
    }

    private void use(String from, String said) {
        Core core = Core.get(this);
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
