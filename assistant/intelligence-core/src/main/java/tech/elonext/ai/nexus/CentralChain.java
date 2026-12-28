package tech.elonext.ai.nexus;

import java.io.IOException;
import java.util.function.Consumer;
import tech.elonext.ai.knowledge.CentralSource;

/** Várias centrais em ordem: a do computador da pessoa primeiro, a NEXUS depois. Quem não responde dá lugar à próxima. */
public final class CentralChain implements CentralSource {
    private final CentralSource[] all;
    public CentralChain(CentralSource... inOrder) { all = inOrder.clone(); }

    @Override public boolean ready() { for (CentralSource c : all) if (c.ready()) return true; return false; }

    @Override public Answer ask(String question, Consumer<String> piece) throws IOException {
        IOException last = null; Answer empty = null;
        for (CentralSource c : all) {
            if (!c.ready()) continue;
            try { Answer a = c.ask(question, piece); if (!a.pages.isEmpty()) return a; empty = a; } catch (IOException e) { last = e; }
        }
        if (empty != null) return empty;
        throw last != null ? last : new IOException("nenhuma central disponível");
    }
}
