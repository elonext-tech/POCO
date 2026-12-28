package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.FileOrganizer;
import tech.elonext.ai.agent.FileOrganizer.Entry;
import tech.elonext.ai.agent.FileOrganizer.Plan;
import tech.elonext.ai.agent.FileOrganizer.Step;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** T43: organization is a suggestion by project and kind, with clearer names, duplicates kept, and an undo. */
class FileOrganizerTest {

    static Entry f(String name, long size) { return new Entry("id:" + name, name, "", size); }

    static Step step(Plan p, String original) {
        for (Step s : p.steps) if (s.entry.name.equals(original)) return s;
        throw new AssertionError("sem passo para " + original);
    }

    @Test
    void groupsByProjectWhenThreeFilesShareAPrefixOtherwiseByKind() {
        Plan p = FileOrganizer.plan(Arrays.asList(
            f("TCC - capítulo 1.docx", 10), f("TCC_referencias.pdf", 20), f("TCC - slides.pptx", 30),
            f("Viagem - roteiro.pdf", 40), f("Viagem - mapa.png", 50),
            f("IMG_20261221_101010.jpg", 60), f("IMG_20261221_101011.jpg", 61), f("IMG_20261221_101012.jpg", 62),
            f("planilha gastos.xlsx", 70), f("gravação.m4a", 80), f("sem extensão", 90)), Collections.emptySet());
        assertEquals("TCC", step(p, "TCC - capítulo 1.docx").folder);
        assertEquals("TCC", step(p, "TCC_referencias.pdf").folder);
        assertEquals("TCC", step(p, "TCC - slides.pptx").folder);
        assertEquals("Documentos", step(p, "Viagem - roteiro.pdf").folder, "dois arquivos não fazem um projeto");
        assertEquals("Imagens", step(p, "Viagem - mapa.png").folder);
        assertEquals("Imagens", step(p, "IMG_20261221_101010.jpg").folder, "nome de câmera não é projeto");
        assertEquals("Planilhas", step(p, "planilha gastos.xlsx").folder);
        assertEquals("Áudios", step(p, "gravação.m4a").folder);
        assertEquals("Outros", step(p, "sem extensão").folder);
        assertEquals(11, p.steps.size());
        assertTrue(p.summary().contains("Nada é apagado e dá para desfazer."), p.summary());
    }

    @Test
    void namesGetClearerWithoutCollidingAndDuplicatesAreKept() {
        Plan p = FileOrganizer.plan(Arrays.asList(
            f("Cópia de  Relatório final (2).PDF", 100), f("Relatório final.pdf", 100),
            f("Relatório final (1).pdf", 101), f("contrato.pdf", 0), f("contrato (1).pdf", 0)), Collections.emptySet());
        Step copy = step(p, "Cópia de  Relatório final (2).PDF");
        assertEquals("Relatório final.pdf", copy.name);
        Step same = step(p, "Relatório final.pdf");
        assertEquals(FileOrganizer.DUPLICATES, same.folder, "mesmo nome limpo e tamanho: vai para Duplicados, não é apagado");
        assertEquals("Relatório final.pdf", same.name);
        Step other = step(p, "Relatório final (1).pdf");
        assertEquals("Documentos", other.folder, "tamanho diferente não é duplicado");
        assertEquals("Relatório final 2.pdf", other.name, "dois nomes iguais na mesma pasta: o segundo ganha um número");
        assertEquals("Documentos", step(p, "contrato (1).pdf").folder, "tamanho desconhecido nunca é duplicado");
        assertTrue(p.summary().contains("Duplicados"), p.summary());
    }

    @Test
    void reusesExistingFoldersAndCapsThePlan() {
        Plan p = FileOrganizer.plan(Arrays.asList(f("nota.txt", 1), f("foto.jpg", 2)), new HashSet<>(Arrays.asList("documentos", "IMAGENS")));
        assertEquals("documentos", step(p, "nota.txt").folder);
        assertEquals("IMAGENS", step(p, "foto.jpg").folder);
        List<Entry> many = new ArrayList<>();
        for (int i = 0; i < FileOrganizer.MAX_FILES + 7; i++) many.add(f("n" + i + ".txt", i + 1));
        Plan big = FileOrganizer.plan(many, Collections.emptySet());
        assertEquals(FileOrganizer.MAX_FILES, big.steps.size());
        assertEquals(7, big.untouched);
        assertTrue(big.truncated && big.summary().contains("Só os primeiros 500"), big.summary());
        assertEquals("Nada a organizar nesta pasta.", FileOrganizer.plan(Collections.emptyList(), Collections.emptySet()).summary());
    }

    @Test
    void undoJournalWalksBackInReverseOrder() {
        List<String> journal = Arrays.asList(new FileOrganizer.Undo("doc1", "dirA", "a (1).pdf").line(),
            new FileOrganizer.Undo("doc2", "dirB", "b\tc.pdf").line(), "linha estragada", "x\t\tnome");
        List<FileOrganizer.Undo> u = FileOrganizer.undo(journal);
        assertEquals(2, u.size());
        assertEquals("doc2", u.get(0).movedId);
        assertEquals("dirB", u.get(0).folderId);
        assertEquals("b c.pdf", u.get(0).originalName, "tabulação no nome não quebra o diário");
        assertEquals("a (1).pdf", u.get(1).originalName);
    }
}
