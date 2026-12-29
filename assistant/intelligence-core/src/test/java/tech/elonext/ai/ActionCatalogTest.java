package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.*;
import tech.elonext.ai.agent.*;
import tech.elonext.ai.core.*;

/** The owner's catalogue: each sentence reaches the narrowest official way, and what cannot be done says so. The phone here is fake: this proves understanding, not the device. */
class ActionCatalogTest {
    private final List<String> ran = new ArrayList<>();
    private final Map<String, String> apps = new LinkedHashMap<>();
    private Intelligence ai;

    @BeforeEach void phone() {
        String[] installed = {"Instagram", "com.instagram.android", "WhatsApp", "com.whatsapp", "Telegram", "org.telegram.messenger", "TikTok", "com.zhiliaoapp.musically",
            "YouTube", "com.google.android.youtube", "Spotify", "com.spotify.music", "Netflix", "com.netflix.mediaclient", "Contatos", "com.android.contacts"};
        for (int i = 0; i < installed.length; i += 2) apps.put(installed[i], installed[i + 1]);
        ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> java.time.ZoneId.of("America/Sao_Paulo"));
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return apps; }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.kind + " " + c.args + (pkg == null ? "" : " → " + pkg)); return new DeviceCommands.Result(true, "[ok]"); }
        });
    }

    private String ask(String s) { ran.clear(); return ai.handle(Request.text(s), null).text; }
    private void runs(String said, String... parts) {
        String text = ask(said);
        assertEquals(1, ran.size(), said + " ⇒ " + ran + " «" + text + "»");
        for (String p : parts) assertTrue(ran.get(0).contains(p), said + " ⇒ " + ran + " (falta " + p + ")");
    }
    /** Sensitive ones wait for the owner's word before anything opens. */
    private void confirms(String said, String... parts) {
        String text = ask(said);
        assertTrue(ran.isEmpty() && text.contains("confirmo"), said + " ⇒ " + ran + " «" + text + "»");
        runs("confirmo", parts);
    }

    @Test void searchesInsideTheAppThatWasNamed() {
        runs("procura a Polly no instagram", "SITE", "app=Instagram", "q=polly");
        runs("pesquisa receitas de pão no Instagram", "app=Instagram", "receitas%20de%20p", "query=receitas de pão");
        runs("abre o instagram e pesquisa receitas de bolo", "app=Instagram", "receitas%20de%20bolo");
        runs("procura dança no tiktok", "app=TikTok", "tiktok.com/search?q=");
        runs("pesquisa fone bluetooth no mercado livre", "lista.mercadolivre.com.br/fone-bluetooth");
        runs("procura comédia na netflix", "netflix.com/search?q=");
        runs("procura um app de receitas na play store", "app=Play Store", "store/search?c=apps&q=");
        runs("pesquisa Djavan no spotify", "MEDIA_SEARCH");   // the players keep their own way
        runs("pesquisa receitas na internet", "WEB_SEARCH");
    }

    @Test void opensProfilesAndInboxes() {
        runs("abre o perfil da nasa no instagram", "https://www.instagram.com/nasa/");
        runs("abre o perfil @nasa no instagram", "https://www.instagram.com/nasa/");
        runs("abre o perfil da maria silva no instagram", "view=search");   // two words are a person, not a user name
        runs("abre o perfil da nasa no tiktok", "https://www.tiktok.com/@nasa");
        runs("abre minhas mensagens do instagram", "https://www.instagram.com/direct/inbox/");
        runs("abre minhas playlists no spotify", "open.spotify.com/collection/playlists");
    }

    @Test void whatsappByNumberAndByContactNeverSends() {
        runs("abre uma conversa no whatsapp com o número 11 98765 4321", "https://wa.me/5511987654321");
        runs("manda no whatsapp para 11 98765-4321 dizendo que cheguei", "https://wa.me/5511987654321?text=cheguei");
        confirms("abre a conversa da Polly no whatsapp", "CONTACT", "action=whatsapp", "name=polly");
        confirms("abre o whatsapp da Polly e escreve que estou chegando", "action=whatsapp", "text=estou chegando");
        runs("manda no whatsapp para a Polly dizendo que cheguei", "CHAT", "name=Polly", "text=cheguei");
        runs("abre o whatsapp", "OPEN_APP", "com.whatsapp");
    }

    @Test void nearbyPlacesOpenTheMap() {
        runs("procura farmácia perto de mim", "google.com/maps/search/?api=1&query=farmacia");
        runs("procura padaria no mapa", "maps/search", "padaria");
        runs("me leva para a Praça da Sé", "NAVIGATE");
    }

    @Test void whatIsNotAPlaceNorAPersonGoesOn() {
        for (String s : new String[] {"tem alguém perto de mim?", "procura meu celular no mapa", "tem chuva por perto?"}) { ask(s); assertTrue(ran.isEmpty(), s + " ⇒ " + ran); }
        runs("abre o whatsapp de novo", "OPEN_APP", "com.whatsapp");
        ask("abre o whatsapp do trabalho"); assertFalse(ran.toString().contains("CONTACT"), ran.toString());
        ask("abre a conversa do grupo da família no whatsapp"); assertFalse(ran.toString().contains("CONTACT"), ran.toString());
    }

    @Test void phoneSettingsCarryTheLevelTheOwnerAsked() {
        runs("coloca o brilho em 40%", "panel=brilho", "level=40");
        runs("aumenta o brilho", "level=up");
        runs("brilho no mínimo", "level=1");
        runs("ativa o não perturbe", "panel=não perturbe", "state=on");
        runs("ativa o modo foco", "panel=não perturbe", "state=on");
        runs("abre as configurações de acessibilidade", "panel=acessibilidade");
        runs("o celular está carregando?", "STATUS", "battery");
        runs("troca de aplicativo", "TOUCH", "recents:");
    }

    @Test void noticesAreUnderstoodInEveryForm() {
        runs("resume minhas notificações", "NOTICES", "action=read");
        runs("quantas notificações eu tenho?", "action=count");
        runs("quais avisos são importantes?", "action=important");
        runs("lê a última mensagem da Polly", "action=last", "app=polly");
        runs("abre essa notificação", "action=open");
        assertTrue(ask("me avisa quando a Polly mandar mensagem").startsWith("Eu não fico de olho"));   // no watching of other apps
    }

    @Test void productivityWithoutAModel() {
        assertTrue(ask("quais são minhas tarefas de amanhã?").startsWith("Seu dia, "));
        assertTrue(ask("organiza minhas tarefas de amanhã").startsWith("Seu dia, "));
        runs("prepara uma mensagem de aniversário para a Polly", "SHARE", "Feliz aniversário, Polly!");
        runs("prepara uma mensagem de aniversário para a Polly no whatsapp", "CHAT", "Feliz aniversário, Polly!");
        runs("lê um pdf", "SCREEN", "Biblioteca");
        runs("procura o contato da Polly", "OPEN_APP", "contatos");
    }

    @Test void countsAndPicksNoticesWithoutReadingCodesOrBanks() {
        List<Notices.Item> l = Arrays.asList(new Notices.Item("1", "WhatsApp", "com.whatsapp", "Polly", "Oi", 1, true, true), new Notices.Item("2", "WhatsApp", "com.whatsapp", "Polly", "Chegou?", 2, true, true),
            new Notices.Item("3", "Nubank", "com.nu.production", "Compra", "R$ 10", 3, false, false), new Notices.Item("4", "Loja", "com.loja", "Oferta", "50% off", 4, false, false), new Notices.Item("5", "SMS", "com.sms", "Google", "Seu código é 123456", 5, true, false));
        assertEquals("São 5 notificações, 3 de mensagem.", Notices.count(l));
        String important = Notices.important(l);
        assertTrue(important.contains("Chegou?") && !important.contains("Oferta") && !important.contains("123456") && !important.contains("R$"), important);
        assertEquals("2", Notices.last(l, "polly").key);
        assertNull(Notices.last(l, "nubank"));
    }

    @Test void everyBrandHasGuidance() {
        for (String b : "Xiaomi POCO Redmi samsung motorola Google realme OPPO OnePlus vivo iQOO HONOR HUAWEI INFINIX TECNO Nothing asus Sony Marca".split(" ")) {
            PhoneMaker m = PhoneMaker.of(b, b);
            assertFalse(m.guide().isEmpty(), b);
            if (!"Google Nothing Sony Marca".contains(b)) assertNotEquals(PhoneMaker.GENERIC, m, b);
        }
    }
}
