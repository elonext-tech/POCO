package tech.elonext.ai.app;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.provider.Settings;

/**
 * May ELONEXT open a screen now? Android 10+ lets an app do that only when it is on screen or is the phone's assistant
 * (or was allowed to appear over other apps); otherwise it drops the request without telling the app. {@link AndroidDevice}
 * asks here first and sends a notice to tap instead of claiming something that did not happen.
 */
final class Launcher {
    private Launcher() {}

    /** True when Android lets this app open a screen right now. */
    static boolean allowed(Context c) {
        if (Build.VERSION.SDK_INT < 29 || MainActivity.visible || VisionActivity.open != null || AssistantService.active() || Settings.canDrawOverlays(c)) return true;
        ActivityManager.RunningAppProcessInfo me = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(me);
        return me.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }

    /** How the owner lets it open things directly, as the end of an answer; "" when there is nothing to offer. */
    static String how(Context c) {
        return AssistantRole.available(c) && !AssistantRole.held(c) ? " Para eu abrir direto, escolha o ELONEXT como assistente do celular, em Capacidades › Assistente, ou libere \"Sobrepor a outros apps\" em Permissões." : "";
    }

    /** Once, when the listening is turned on: without one of the two accesses an order heard outside the app opens nothing. */
    static void offer(MainActivity a, android.content.SharedPreferences p) {
        if (Build.VERSION.SDK_INT < 29 || AssistantRole.held(a) || Settings.canDrawOverlays(a) || p.getBoolean("asked_outside", false)) return;
        p.edit().putBoolean("asked_outside", true).apply();
        Ui.confirm(a, "Usar fora do aplicativo", "Para \"" + Core.get(a).assistantName() + ", abre o Zap\" funcionar com outro aplicativo na tela, o Android pede um acesso: \"Sobrepor a outros apps\". "
            + "Ele também mostra o robô pequeno no topo. " + PhoneRead.maker().guide(), "Abrir o Android", () -> PermissionCenter.open(a, GhostOverlay.settings(a), PermissionCenter.app(a)));
    }
}
