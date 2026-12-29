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

    /** Só a que conversa responde; uma biblioteca devolveria trechos no lugar da tradução. */
    @Override public Answer talk(String request, java.util.List<String[]> before, String language) throws IOException {
        IOException last = null;
        for (CentralSource c : all) if (c.talks()) try { return c.talk(request, before, language); } catch (IOException e) { last = e; }
        throw last != null ? last : new IOException("nenhuma central disponível");
    }

    /** Na mesma ordem das perguntas: a biblioteca da pessoa vem antes, e só dá lugar quando não tem nada. */
    @Override public Answer follow(String question, java.util.List<String[]> before, String language) throws IOException {
        IOException last = null; Answer empty = null;
        for (CentralSource c : all) {
            if (!c.ready()) continue;
            try { Answer a = c.follow(question, before, language); if (!a.pages.isEmpty() || !a.text.isEmpty()) return a; empty = a; } catch (IOException e) { last = e; }
        }
        if (empty != null) return empty;
        throw last != null ? last : new IOException("nenhuma central disponível");
    }

    @Override public Answer ask(String question, Consumer<String> piece) throws IOException {
        IOException last = null; Answer empty = null;
        for (CentralSource c : all) {
            if (!c.ready()) continue;
            try { Answer a = c.ask(question, piece); if (!a.pages.isEmpty()) return a; if (empty == null || empty.text.isEmpty()) empty = a; } catch (IOException e) { last = e; }
        }
        if (empty != null) return empty;
        throw last != null ? last : new IOException("nenhuma central disponível");
    }
}
