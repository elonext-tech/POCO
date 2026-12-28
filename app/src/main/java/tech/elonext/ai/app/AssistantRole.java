package tech.elonext.ai.app;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.service.voice.VoiceInteractionService;

/**
 * ELONEXT as the phone's assistant. Only the owner can choose it, on Android's own screen: the system does not answer
 * a role request for the assistant as it does for the browser or the dialer, so {@link #request} opens that screen.
 */
final class AssistantRole {
    private AssistantRole() {}

    /** This phone lets the owner choose an assistant. */
    static boolean available(Context c) {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager r = c.getSystemService(RoleManager.class);
            return r != null && r.isRoleAvailable(RoleManager.ROLE_ASSISTANT);
        }
        return new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).resolveActivity(c.getPackageManager()) != null;
    }

    /** ELONEXT is the assistant now. */
    static boolean held(Context c) {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager r = c.getSystemService(RoleManager.class);
            if (r != null && r.isRoleHeld(RoleManager.ROLE_ASSISTANT)) return true;
        }
        return VoiceInteractionService.isActiveService(c, new ComponentName(c, AssistantService.class));
    }

    /** Opens the screen where the owner chooses the assistant; false when this phone has none. Check {@link #held} on return. */
    static boolean request(Activity a) {
        for (String action : new String[] {Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS}) {
            try { a.startActivity(new Intent(action)); return true; }
            catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        return false;
    }

    /** What to do there, for the screen that offers it. */
    static final String HOW = "Na tela que abrir, toque em “App assistente padrão” (ou “Assistente digital”) e escolha ELONEXT.";
}
