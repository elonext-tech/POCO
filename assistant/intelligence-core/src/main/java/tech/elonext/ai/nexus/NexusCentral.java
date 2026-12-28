package tech.elonext.ai.nexus;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import tech.elonext.ai.knowledge.CentralSource;
import tech.elonext.ai.knowledge.OnlineSource;
import tech.elonext.nexus.NexusAnswer;
import tech.elonext.nexus.NexusClient;
import tech.elonext.nexus.NexusQuestion;

/** A central ELONEXT NEXUS vista pela inteligência do aplicativo. Só entra texto conferido e com fonte; comandos vindos da rede são ignorados. */
public final class NexusCentral implements CentralSource {
    private final NexusClient client;
    private final BooleanSupplier allowed;

    /** @param allowed a pessoa ligou a central nas configurações */
    public NexusCentral(NexusClient client, BooleanSupplier allowed) { this.client = client; this.allowed = allowed; }

    @Override public boolean ready() { return allowed.getAsBoolean() && client.ready(); }

    @Override public Answer ask(String question, Consumer<String> piece) throws IOException {
        // As partes não são repassadas: a central pode trocar o texto depois da conferência, e a interface do aplicativo não desfaz o que mostrou.
        NexusAnswer a = client.ask(new NexusQuestion(question).language("pt"), null);
        List<OnlineSource.Page> pages = new ArrayList<>();
        if (a.answered()) for (NexusAnswer.Citation c : a.citations) pages.add(new OnlineSource.Page(c.title, c.excerpt, c.url, c.date, c.license));
        return new Answer(a.verified && !pages.isEmpty() ? a.text : "", a.direct, pages);
    }
}
