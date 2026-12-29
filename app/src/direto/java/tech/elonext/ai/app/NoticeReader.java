package tech.elonext.ai.app;

import android.content.Context;
import android.content.Intent;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.agent.Notices;
import java.util.List;

/**
 * The build installed from a file does not read notifications: Google Play Protect blocks files that declare that
 * service, so neither the service nor its code is in this APK. The real one is in src/restrito.
 */
final class NoticeReader {
    static final boolean PRESENT = false;
    static final String WHY = "Esta versão do ELONEXT não lê notificações. ";

    private NoticeReader() {}

    static boolean allowed(Context c) { return false; }
    static Intent screen(Context c) { return PermissionCenter.app(c); }
    static List<Notices.Item> items(Context c) { return null; }
    static DeviceCommands.Result reply(Context c, String key, String who, String text) { return new DeviceCommands.Result(false, WHY); }
    static DeviceCommands.Result open(Context c, String key, String app) { return new DeviceCommands.Result(false, WHY); }
    static boolean connected() { return false; }
    static DeviceCommands.Result playing(Context c) { return new DeviceCommands.Result(false, WHY); }
}
