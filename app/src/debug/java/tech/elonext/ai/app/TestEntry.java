package tech.elonext.ai.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ScrollView;
import java.io.File;
import java.util.function.Consumer;

/**
 * Entrada dos testes pelo ADB, só no APK de homologação. O HyperOS recusa toques e teclas do ADB enquanto o dono não liga
 * "Depuração USB (configurações de segurança)"; aqui o pedido entra no ponto em que o botão Enviar entrega o texto, e passa
 * pelas mesmas regras e confirmações. Protegida por DUMP no manifesto: só o sistema e o ADB abrem.
 */
public final class TestEntry extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved == null) take(getIntent());
        finish();
    }

    private void take(Intent i) {
        String said = i.getStringExtra("pedido"), audio = i.getStringExtra("audio");
        Intent main = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Consumer<MainActivity> then;
        if (said != null && !said.trim().isEmpty()) { main.putExtra("screen", "conversa"); then = a -> a.typed(said.trim()); }
        else if (audio != null) {
            // Só um arquivo que o próprio teste pôs na pasta deste aplicativo.
            File f = new File(getExternalFilesDir(null), new File(audio).getName());
            then = a -> {
                if (Core.get(a).voice().recognitionInstalled()) a.onActivityResult(MainActivity.REQ_AUDIO, RESULT_OK, new Intent().setData(Uri.fromFile(f)));
                else Ui.info(a, "Transcrição local", "Instale o detector de voz e um reconhecedor na tela Modelos.");
            };
        }
        else if (i.getStringExtra("estado") != null) {   // só para fotografar cada estado do robô; não aciona o assistente
            tech.elonext.ai.design.RobotState st = tech.elonext.ai.design.RobotState.valueOf(i.getStringExtra("estado"));
            float level = i.getFloatExtra("nivel", 0);
            then = a -> a.robot.postDelayed(() -> {   // depois que a tela pôs o estado real; o próximo acontecimento real o traz de volta
                if (a.voiceMode != null) a.voiceMode.status(st, st == tech.elonext.ai.design.RobotState.SILENT, null);
                a.robot.show(st, (int) android.os.SystemClock.uptimeMillis(), true);
                for (int n = 1; n < 30; n++) a.robot.postDelayed(() -> a.robot.level(level), 60L * n);
            }, 700);
        }
        // A mesma chamada da chave "Segundo plano" e do robô: o Android só deixa abrir o microfone a partir de uma tela.
        else if ("continua".equals(i.getStringExtra("escuta"))) then = MainActivity::activate;
        else if ("conversa".equals(i.getStringExtra("escuta"))) then = a -> a.talk(true);
        else if (i.getStringExtra("tela") != null) { String t = i.getStringExtra("tela"); then = a -> a.show(t); }
        else if (i.getBooleanExtra("rolar", false)) then = a -> { ScrollView s = scroll(a.getWindow().getDecorView()); if (s != null) s.scrollBy(0, s.getHeight() * 2 / 5); };
        else then = a -> { };
        MainActivity.onFront = a -> { a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); then.accept(a); };
        startActivity(main);
    }

    private static ScrollView scroll(View v) {
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof ViewGroup) for (int n = 0; n < ((ViewGroup) v).getChildCount(); n++) { ScrollView s = scroll(((ViewGroup) v).getChildAt(n)); if (s != null) return s; }
        return null;
    }
}
