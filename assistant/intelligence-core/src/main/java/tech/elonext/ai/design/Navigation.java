package tech.elonext.ai.design;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Information architecture of the interface: four tabs (Início, Conversa, Capacidades, Ajustes), the daily tools
 * inside Capacidades and eight categories inside Ajustes, each with its rows one level below. Every screen of the older
 * versions is still here (the tests check it), so the redesign moves things and removes none.
 */
public final class Navigation {
    private Navigation() {}

    public static final String HOME = "Início", CHAT = "Conversa", MODULES = "Capacidades", SETTINGS = "Ajustes",
        SETUP = "Configuração", VOICE = "Modo de voz", TASKS = "Notas e tarefas", APPS = "Aplicativos", AGENDA = "Agenda",
        MUSIC = "Música", NEXUS = "NEXUS", STORAGE = "Armazenamento", ABOUT = "Sobre", MEMORY = "Memórias", GHOST = "GHOST ONE";
    /** The categories of Ajustes; the eighth is {@link #NEXUS}. */
    public static final String ASSISTANT = "Assistente", SPEECH = "Voz e personalidade", COMMANDS = "Comandos e automações", MIND = "Inteligência e memória",
        PRIVACY = "Privacidade e permissões", DEVICE = "Dispositivos e atualizações", HELP = "Ajuda";
    /** The four tabs, always in this order. */
    public static final List<String> TABS = Collections.unmodifiableList(Arrays.asList(HOME, CHAT, MODULES, SETTINGS));

    public static final String WAKE_NAMES = "Nomes que me chamam";

    /** The eleven screens of 0.4.0. */
    public static final String[] LEGACY_SCREENS = {"Conversa", "Voz", "Memórias", "Biblioteca", "Modelos", "Lembretes", "Aprendizado", "Integrações", "Ferramentas", "Diagnóstico", "Ajustes"};

    /** One row: the screen it opens, what it is for, and whether the optional lock covers it. */
    public static final class Item {
        public final String screen, title, detail; public final boolean sensitive;
        Item(String screen, String title, String detail, boolean sensitive) { this.screen = screen; this.title = title; this.detail = detail; this.sensitive = sensitive; }
    }

    /** Rows under one label. The parent is the tab or the hub that shows them. */
    public static final class Section {
        public final String parent, name; public final List<Item> items;
        Section(String parent, String name, Item... items) { this.parent = parent; this.name = name; this.items = Collections.unmodifiableList(Arrays.asList(items)); }
    }

    private static Item item(String screen, String title, String detail) { return new Item(screen, title, detail, false); }
    private static Item locked(String screen, String title, String detail) { return new Item(screen, title, detail, true); }

    /** Capacidades holds what is used every day; Ajustes, eight categories, each a hub of its own but NEXUS, which is one screen. */
    public static final List<Section> SECTIONS = Collections.unmodifiableList(Arrays.asList(
        new Section(MODULES, "Organização",
            item(AGENDA, "Agenda", "Compromissos e lembretes"),
            item(TASKS, "Notas e tarefas", "Listas e anotações"),
            locked(MEMORY, "Memória", "O que você pediu para guardar")),
        new Section(MODULES, "Dispositivo",
            item(APPS, "Aplicativos", "Abrir pelo nome"),
            item(MUSIC, "Música", "Tocar, pausar e trocar"),
            item("Imagens", "Visão", "Imagens, vídeos e tela")),
        new Section(SETTINGS, "",
            item(ASSISTANT, ASSISTANT, "Aparência, robô e preferências"),
            item(SPEECH, SPEECH, "Como eu ouço, falo e respondo"),
            item(COMMANDS, COMMANDS, "O que faço, rotinas e casa"),
            item(MIND, MIND, "Memórias, documentos e pesquisa"),
            item(NEXUS, "Sincronização NEXUS", "Sua conta e seus aparelhos"),
            item(PRIVACY, PRIVACY, "Acessos, bloqueio e seus dados"),
            item(DEVICE, DEVICE, "Versões, espaço e cópias"),
            item(HELP, HELP, "Dúvidas, testes e informações")),
        new Section(ASSISTANT, "",
            item("Aparência", "Aparência", "Tema e animações"),
            item(GHOST, "GHOST ONE", "Cápsula e expressões"),
            item("Assistente do Android", "Assistente do Android", "Chamar o ELONEXT pelo próprio celular")),
        new Section(SPEECH, "",
            item("Voz", "Voz e fala", "Ouvir, responder e chamar pelo nome"),
            item("Personalidade", "Personalidade", "Tom, tratamento e tamanho das respostas"),
            locked("Minha voz", "Minha voz", "Para eu reconhecer quem fala")),
        new Section("Voz", "",
            item(WAKE_NAMES, WAKE_NAMES, "Quais ouço e gravação do seu")),
        new Section(COMMANDS, "",
            item("Ferramentas", "Comandos", "O que posso fazer neste celular"),
            item("Habilidades", "Comandos ensinados", "Testar, mudar e levar para outro celular"),
            item("Rotinas", "Rotinas e projetos", "Sequências que você ensinou"),
            locked("Casa inteligente", "Casa inteligente", "Luzes, tomadas e cenas"),
            item("Execuções", "Histórico", "O que foi feito e quando")),
        new Section(MIND, "",
            locked(MEMORY, "Memórias", "Ver, corrigir e apagar"),
            locked("Aprendizado", "Aprendizado", "O que aprendi com você"),
            item("Biblioteca", "Meus documentos", "Importar, pesquisar e comparar"),
            item("Pesquisa online", "Pesquisa online", "Só quando você autorizar")),
        new Section(PRIVACY, "",
            item("Permissões", "Permissões", "O que o Android deixa eu usar"),
            item("Privacidade", "Microfone e dados", "Desligar sensores e apagar dados"),
            locked("Proteção", "Bloqueio", "Biometria ou senha do celular"),
            locked("Meu rosto", "Meu rosto", "Cadastro opcional para eu reconhecer você"),
            locked("Integrações", "Aplicativos conectados", "Quem pode usar o ELONEXT")),
        new Section(DEVICE, "",
            item("Atualizações", "Atualizações", "Versões novas do ELONEXT"),
            item(STORAGE, "Armazenamento", "Pacotes de voz, espaço e limpeza"),
            locked("Cópias", "Cópias de segurança", "Exportar, importar e restaurar"),
            item("Desempenho", "Desempenho", "Economia, jogos e perfis")),
        new Section(HELP, "",
            item("Testar neste celular", "Testar neste celular", "Três minutos, falando comigo"),
            item("Diagnóstico", "Diagnóstico", "Como estou e o que fazer"),
            item(SETUP, "Refazer a configuração", "Nomes, voz e permissões"),
            item("Agentes", "Divisão do trabalho", "Qual parte cuidou de cada pedido"),
            item(ABOUT, "Sobre o ELONEXT", "Versão e licenças"))));

    /** The screen a name opens: known screens as they are, names of older versions where they live now, the rest at home. */
    public static String resolve(String screen) {
        if (screen == null) return HOME;
        if (TABS.contains(screen) || VOICE.equals(screen)) return screen;
        switch (screen) {
            case "Central de controle": case "Módulos": return MODULES;   // the name of this tab until 0.17
            case "Sistema": case "Configurações": return SETTINGS;
            case "Lembretes": case "Notas": return TASKS;
            case "Memória": return MEMORY;
            case "Modelos": case "Pacotes": return STORAGE;   // screens until 0.20
            case "Conhecimento": return MIND;   // hubs until 0.22
            case "Automações": return COMMANDS;
            case "Identidade": case "Privacidade e dados": return PRIVACY;
            case "Avançado": return DEVICE;
            default: return find(screen) == null ? HOME : screen;
        }
    }

    public static Item find(String screen) {
        for (Section s : SECTIONS) for (Item i : s.items) if (i.screen.equals(screen)) return i;
        return null;
    }

    /** Sections shown by a tab or a hub, in order; empty for a plain screen. */
    public static List<Section> of(String parent) {
        List<Section> out = new ArrayList<>();
        for (Section s : SECTIONS) if (s.parent.equals(parent)) out.add(s);
        return out;
    }

    public static boolean isHub(String screen) { return !TABS.contains(screen) && !"Voz".equals(screen) && !of(screen).isEmpty(); }     // Voz draws its own rows

    /** Where "back" goes when the screen was opened from outside: up one level, a tab to the home, the home out of the app (null). */
    public static String backFrom(String screen) {
        if (HOME.equals(screen)) return null;
        if (TABS.contains(screen)) return HOME;
        if (VOICE.equals(screen)) return CHAT;
        for (Section s : SECTIONS) for (Item i : s.items) if (i.screen.equals(screen)) return s.parent;
        return HOME;
    }

    /** The tab a screen belongs to. */
    public static String tabOf(String screen) {
        String s = screen;
        for (int i = 0; i < 5 && s != null; i++) { if (TABS.contains(s)) return s; s = backFrom(s); }
        return HOME;
    }

    public static List<String> screens() {
        Set<String> out = new LinkedHashSet<>(TABS);
        out.add(VOICE);
        for (Section s : SECTIONS) for (Item i : s.items) out.add(i.screen);
        return new ArrayList<>(out);
    }
}
