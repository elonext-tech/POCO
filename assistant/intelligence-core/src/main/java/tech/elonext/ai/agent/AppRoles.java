package tech.elonext.ai.agent;

import tech.elonext.ai.util.Text;
import java.util.*;
import java.util.regex.Pattern;

/**
 * What an app is for, when it was not called by its name: "discador", "contatos", "calculadora", "banco". Each maker gives
 * these apps its own label, so the role is asked to Android instead of being looked up in a list of names.
 */
public final class AppRoles {
    private AppRoles() {}

    public static final String BANK = "bank";
    private static final Map<String, String> ROLES = new HashMap<>();
    static {
        role("dialer", "discador", "telefone", "teclado de ligacao", "ligacoes", "chamadas");
        role("contacts", "contatos", "contato", "lista de contatos", "agenda de contatos", "agenda telefonica");
        role("browser", "navegador", "internet", "browser");
        role("calculator", "calculadora");
        role("calendar", "agenda", "calendario");
        role("gallery", "galeria", "fotos", "album", "galeria de fotos");
        role("messaging", "mensagens", "sms", "mensagem");
        role("email", "email", "e-mail", "e mail", "correio");
        role("music", "musica", "musicas", "tocador de musica", "player", "player de musica");
        role("maps", "mapa", "mapas", "gps");
        role("market", "loja", "loja de aplicativos", "loja de apps", "play store");
        role("files", "arquivos", "gerenciador de arquivos", "meus arquivos", "downloads");
        role("clock", "relogio", "alarme", "alarmes", "despertador", "cronometro");
        role("camera", "camera");
        role("settings", "configuracoes", "ajustes", "configuracao", "configuracoes do celular", "ajustes do celular");
        role(BANK, "banco", "app do banco", "aplicativo do banco", "conta do banco");
    }
    private static void role(String role, String... names) { for (String n : names) ROLES.put(n, role); }

    private static final Pattern BANKS = Pattern.compile("(?:.* )?(?:nubank|nu|itau|bradesco|santander|caixa|banco .*|bb|inter|c6 bank|c6|picpay|neon|sicredi|sicoob|will bank|next|original|btg.*|pagbank|mercado pago|safra|banrisul|digio)(?: .*)?");

    /** The role these words name, or null. */
    public static String of(String app) {
        return ROLES.get(Text.fold(app).replaceFirst("^(?:os?|as?|meus?|minhas?) ", "").replaceFirst("^(?:meus?|minhas?) ", "").replaceFirst("^(?:app|aplicativo) d[eoa] (?=.)", "").trim());
    }

    /** Installed bank apps, by their labels. */
    public static Map<String, String> banks(Map<String, String> installed) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : installed.entrySet()) if (BANKS.matcher(Text.fold(e.getKey())).matches()) out.put(e.getKey(), e.getValue());
        return out;
    }
}
