package tech.elonext.ai.app;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.util.ArrayList;
import java.util.List;
import tech.elonext.ai.vision.owner.OwnerConsent;

/**
 * Central › Identidade e memória › Meu rosto: the voluntary face enrollment, its consent and its erasure. Behind the
 * Control Center lock like "Minha voz". Nothing here unlocks anything; the lock stays the Android biometrics or PIN.
 */
final class OwnerFaceScreen {
    private OwnerFaceScreen() {}

    static final String SCREEN = "Meu rosto";

    static View build(MainActivity a, Core core) {
        ScrollView sv = new ScrollView(a);
        LinearLayout col = Ui.column(a);
        col.setPadding(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), Ui.dp(a, 24));
        sv.addView(col);
        OwnerRecognition owner = new OwnerRecognition(core);
        boolean enrolled = owner.store.exists();
        if (owner.model() == null) {
            Ui.add(col, Ui.card(a, Ui.body(a, (enrolled ? "Seu rosto está cadastrado, mas o modelo que o reconhece não está instalado. " : "")
                + "Para eu reconhecer você pelo rosto quando você pedir \"olha para mim\", instale o reconhecimento do dono em Central › Modelos (cerca de 10 MB).")));
            if (enrolled) Ui.add(col, Ui.actions(a, erase(a, core, owner)));
            return sv;
        }
        Ui.add(col, Ui.card(a, Ui.body(a, (enrolled
                ? "Rosto cadastrado. Ficam só os números de 5 fotos, cifrados com uma chave do Keystore deste celular; nenhuma foto."
                : "Rosto não cadastrado. O cadastro é opcional: 5 fotos com a câmera da frente, de ângulos um pouco diferentes.")
            + "\nCom o cadastro, ao ouvir \"olha para mim\" eu digo só \"Reconheci você\" ou \"Não reconheço como o dono\". Não identifico outras pessoas; com mais de um rosto na imagem, não confirmo."
            + "\nIsto não é senha e não desbloqueia nada.")));
        List<View> buttons = new ArrayList<>();
        buttons.add(Ui.button(a, enrolled ? "Cadastrar de novo" : "Cadastrar meu rosto", !enrolled, v ->
            Ui.confirm(a, "Cadastrar seu rosto", OwnerConsent.TEXT, "Concordo e começar", () -> {
                long at = System.currentTimeMillis();
                core.ioThread.execute(() -> core.ai.audit.record("vision", "app", "consentimento para o cadastro do rosto (versão " + OwnerConsent.VERSION + ")"));
                a.startActivity(VisionActivity.enroll(a, at));
            })));
        if (enrolled) buttons.add(erase(a, core, owner));
        Ui.add(col, Ui.actions(a, buttons.toArray(new View[0])));
        return sv;
    }

    private static View erase(MainActivity a, Core core, OwnerRecognition owner) {
        return Ui.button(a, "Apagar cadastro", false, v -> Ui.confirm(a, "Apagar o cadastro do rosto",
            "Apaga os números do seu rosto e a chave que os protege. Não dá para desfazer; você pode cadastrar de novo depois.", "Apagar", () -> {
                boolean had = owner.store.erase();
                if (had) core.ioThread.execute(() -> core.ai.audit.record("vision", "app", "cadastro do rosto do dono apagado a pedido"));
                a.toast(had ? "Cadastro do rosto apagado." : "Não havia cadastro do rosto.");
                a.show(SCREEN);
            }));
    }
}
