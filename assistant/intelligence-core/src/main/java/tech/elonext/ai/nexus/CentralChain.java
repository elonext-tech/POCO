package tech.elonext.ai.nexus;

import java.io.IOException;
import java.util.function.Consumer;
import tech.elonext.ai.knowledge.CentralSource;

/** Várias centrais em ordem: a do computador da pessoa primeiro, a NEXUS depois. Quem não responde dá lugar à próxima. */
public final class CentralChain implements CentralSource {
    private final CentralSource[] all;
    public CentralChain(CentralSource... inOrder) { all = inOrder.clone(); }

    @Override public boolean ready() { for (CentralSource c : all) if (c.ready()) return true; return false; }

    @Override public boolean talks() { for (CentralSource c : all) if (c.talks()) return true; return false; }

    /** O melhor estado entre elas: basta uma responder. */
    @Override public Reach reach() {
        Reach best = Reach.OFF;
        for (CentralSource c : all) { Reach r = c.reach(); if (r.compareTo(best) > 0) best = r; }
        return best;
    }

    @Override public Answer talk(String request, java.util.List<String[]> before, String language) throws IOException { return talk(request, before, language, null); }

    @Override public void stop() { for (CentralSource c : all) c.stop(); }

    /** Só a que conversa responde; uma biblioteca devolveria trechos no lugar da tradução. */
    @Override public Answer talk(String request, java.util.List<String[]> before, String language, Consumer<String> draft) throws IOException {
        IOException last = null;
        for (CentralSource c : all) if (c.talks()) try { return c.talk(request, before, language, draft); } catch (IOException e) { last = e; }
        throw last != null ? last : new IOException("nenhuma central disponível");
    }

    @Override public Answer follow(String question, java.util.List<String[]> before, String language) throws IOException { return first(c -> c.follow(question, before, language), true); }

    @Override public Answer ask(String question, Consumer<String> piece) throws IOException { return first(c -> c.ask(question, piece), false); }

    @Override public Answer ask(String question, java.util.List<String[]> before, String language, Consumer<String> draft) throws IOException { return first(c -> c.ask(question, before, language, draft), !before.isEmpty()); }

    private interface Call { Answer to(CentralSource c) throws IOException; }

    /** Na ordem: a biblioteca da pessoa vem antes, e só dá lugar quando não tem nada. {@code text}: um texto sem fonte já basta. */
    private Answer first(Call call, boolean text) throws IOException {
        IOException last = null; Answer empty = null;
        for (CentralSource c : all) {
            if (!c.ready()) continue;
            try { Answer a = call.to(c); if (!a.pages.isEmpty() || text && !a.text.isEmpty()) return a; if (empty == null || empty.text.isEmpty()) empty = a; } catch (IOException e) { last = e; }
        }
        if (empty != null) return empty;
        throw last != null ? last : new IOException("nenhuma central disponível");
    }
}
