package tech.elonext.ai.design;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Information architecture of the invisible interface: a home with nothing but the assistant, and one Control Center
 * with eight categories, all closed by default. Every screen of the older versions is still here under a category
 * (the tests check it), so the redesign moves things and removes none.
 */
public final class Navigation {
    private Navigation() {}

    public static final String HOME = "Início", CENTER = "Central de controle", CHAT = "Conversa", SETUP = "Configuração";

    /** The eleven screens of 0.4.0. "Ajustes" was split by subject; its name now opens the Control Center. */
    public static final String[] LEGACY_SCREENS = {"Conversa", "Voz", "Memórias", "Biblioteca", "Modelos", "Lembretes", "Aprendizado", "Integrações", "Ferramentas", "Diagnóstico", "Ajustes"};

    /** One line of a category: the screen it opens, what it is for, and whether the optional lock covers it. */
    public static final class Item {
        public final String screen, title, detail; public final boolean sensitive;
        Item(String screen, String title, String detail, boolean sensitive) { this.screen = screen; this.title = title; this.detail = detail; this.sensitive = sensitive; }
    }

    public static final class Category {
        public final String name; public final List<Item> items;
        Category(String name, Item... items) { this.name = name; this.items = Collections.unmodifiableList(Arrays.asList(items)); }
    }

    private static Item item(String screen, String title, String detail) { return new Item(screen, title, detail, false); }
    private static Item locked(String screen, String title, String detail) { return new Item(screen, title, detail, true); }

    /** The Control Center, in the owner's order. */
    public static final List<Category> CATEGORIES = Collections.unmodifiableList(Arrays.asList(
        new Category("Assistente",
            item("Voz", "Voz e ativação", "Microfone, palavra de ativação, respostas faladas"),
            item(CHAT, "Conversa escrita", "Ver e escrever mensagens"),
            item("Assistente do Android", "Assistente do Android", "Chamar o ELONEXT pelo próprio celular"),
            item("Personalidade", "Personalidade", "Nome, tom e tamanho das respostas"),
            item("Ferramentas", "Comandos e ferramentas", "O que posso executar")),
        new Category("Inteligência",
            item("Modelos", "Modelos", "Instalar, trocar e remover"),
            item("Agentes", "Agentes", "Quem trabalha em cada pedido"),
            item("Execuções", "Histórico de execução", "O que foi feito e quando"),
            item("Desempenho", "Controle de recursos", "Perfis, jogos e economia"),
            item("Diagnóstico", "Diagnóstico avançado", "Medidas e saúde do aplicativo")),
        new Category("Conhecimento",
            item("Pacotes", "Pacotes de conhecimento", "Enciclopédias e bases sem internet"),
            item("Biblioteca", "Meus documentos", "Importar, pesquisar e comparar"),
            item("Pesquisa online", "Pesquisa online", "Só quando você autorizar")),
        new Category("Identidade e memória",
            locked("Memórias", "Memórias", "Pesquisar, corrigir e esquecer"),
            locked("Aprendizado", "Aprendizado", "O que aprendi com você"),
            locked("Minha voz", "Minha voz", "Cadastro opcional da sua voz"),
            locked("Meu rosto", "Meu rosto", "Cadastro opcional para eu reconhecer você")),
        new Category("Visão",
            item("Imagens", "Imagens, vídeos e tela", "Ler e entender o que você escolher")),
        new Category("Automações",
            item("Lembretes", "Lembretes", "Com e sem horário"),
            item("Rotinas", "Rotinas e projetos", "Sequências que você ensinou"),
            item("Habilidades", "Comandos ensinados", "Ligar, testar, mudar e levar para outro celular"),
            locked("Casa inteligente", "Casa inteligente", "Luzes, tomadas e cenas da sua casa")),
        new Category("Privacidade",
            item("Permissões", "Permissões", "O que cada acesso faz, liberar e retirar"),
            item("Privacidade", "Microfone e dados", "Desligar sensores e apagar dados"),
            locked("Proteção", "Bloqueio da central", "Biometria ou senha do celular"),
            locked("Integrações", "Aplicativos conectados", "Quem pode usar o ELONEXT")),
        new Category("Sistema",
            item("Aparência", "Aparência", "Tema e planeta"),
            locked("Cópias", "Cópias de segurança", "Exportar, importar e restaurar"),
            item(SETUP, "Refazer a configuração", "Voz, permissões e componentes"))));

    /** The screen a name opens: known screens as they are, the old "Ajustes" and "Sistema" in the Control Center, the rest at home. */
    public static String resolve(String screen) {
        if (screen == null) return HOME;
        if (HOME.equals(screen) || CENTER.equals(screen)) return screen;
        if ("Ajustes".equals(screen) || "Sistema".equals(screen)) return CENTER;
        return find(screen) == null ? HOME : screen;
    }

    public static Item find(String screen) {
        for (Category c : CATEGORIES) for (Item i : c.items) if (i.screen.equals(screen)) return i;
        return null;
    }

    /** Index of the category that holds a screen, -1 for the home and the center itself. */
    public static int categoryOf(String screen) {
        for (int i = 0; i < CATEGORIES.size(); i++) for (Item it : CATEGORIES.get(i).items) if (it.screen.equals(screen)) return i;
        return -1;
    }

    /** Where "back" goes: a screen to the center, the center and the conversation to the home, the home out of the app (null). */
    public static String backFrom(String screen) {
        if (HOME.equals(screen)) return null;
        return CENTER.equals(screen) || CHAT.equals(screen) ? HOME : CENTER;
    }

    public static List<String> screens() {
        List<String> out = new ArrayList<>(Arrays.asList(HOME, CENTER));
        for (Category c : CATEGORIES) for (Item i : c.items) out.add(i.screen);
        return out;
    }
}
