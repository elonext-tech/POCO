package tech.elonext.ai.central.security;

import tech.elonext.ai.util.Json;
import java.security.*;
import java.util.*;

/**
 * What the central allows one phone to do, signed, so the phone checks it without a connection. It governs only what
 * comes from the central: opening apps, alarms, voice and memory never depend on a licence.
 */
public final class Licence {
    public static final String KIND = "licence";
    /** Ask the central; receive knowledge; receive declarative commands and vocabulary; receive catalogs and settings. */
    public static final String ASK = "ask", KNOWLEDGE = "knowledge", COMMANDS = "commands", SETTINGS = "settings";
    public static final List<String> ALL = Collections.unmodifiableList(Arrays.asList(ASK, KNOWLEDGE, COMMANDS, SETTINGS));

    public final String serial, device, name;
    public final long issued, expires;
    public final Set<String> permissions;

    private Licence(Map<String, Object> m) {
        serial = Json.str(m, "serial", ""); device = Json.str(m, "device", ""); name = Json.str(m, "name", "");
        issued = Json.num(m, "issued", 0); expires = Json.num(m, "expires", 0);
        permissions = Collections.unmodifiableSet(new LinkedHashSet<>(Json.strings(m, "permissions")));
    }

    public static String issue(String serial, String devicePin, String name, long now, long days, Collection<String> permissions, PrivateKey central) throws GeneralSecurityException {
        if (!ALL.containsAll(permissions)) throw new GeneralSecurityException("permissão desconhecida em " + permissions);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("serial", serial); m.put("device", devicePin); m.put("name", name);
        m.put("issued", now); m.put("expires", now + days * 86_400_000L); m.put("permissions", new ArrayList<Object>(permissions));
        return Signed.seal(KIND, Json.write(m), central);
    }

    /** The licence, when it was signed by this central for this phone. Whether it is still valid is {@link #valid}. */
    public static Licence open(String document, PublicKey central, String devicePin) throws GeneralSecurityException {
        Licence l = new Licence(Signed.open(KIND, document, central));
        if (!l.device.equals(devicePin)) throw new GeneralSecurityException("licença de outro aparelho");
        return l;
    }

    /** A clock set back does not extend it: a licence from the future is not valid either (one day of tolerance). */
    public boolean valid(long now) { return now < expires && now > issued - 86_400_000L; }
    public boolean allows(String permission, long now) { return valid(now) && permissions.contains(permission); }
}
