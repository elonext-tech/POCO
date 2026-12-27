package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.language.*;
import tech.elonext.ai.reasoning.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** IA PRO: mathematics solved by rules, asked in typed and spoken Portuguese. The first line is the answer. */
class MathSolverTest {
    private final Normalizer n = new Normalizer();

    private String first(String q) {
        MathSolver.Answer a = MathSolver.solve(n.normalize(MathSolver.readable(q)));
        return a == null ? null : a.text.split("\n")[0];
    }

    private void all(String[][] cases) {
        StringBuilder wrong = new StringBuilder();
        for (String[] c : cases) { String a = first(c[0]); if (!Objects.equals(a, c[1])) wrong.append("\n").append(c[0]).append("\n   veio: ").append(a).append("\n   devia: ").append(c[1]); }
        assertEquals("", wrong.toString());
    }

    @Test void fractions() {
        all(new String[][] {
            {"3/4 + 1/6", "3/4 + 1/6 = 11/12 (cerca de 0,9167)."},
            {"quanto é três quartos mais um sexto", "3/4 + 1/6 = 11/12 (cerca de 0,9167)."},
            {"quanto é 3/4 de 80?", "3/4 × 80 = 60."},
            {"um terço de 90", "1/3 × 90 = 30."},
            {"simplifica 12/18", "12/18 = 2/3."},
            {"qual é maior, 3/4 ou 5/7?", "O maior é 3/4."},
            {"some 1/2 e 1/3", "1/2 + 1/3 = 5/6 (cerca de 0,8333)."},
            {"cinco doze avos menos um quarto", "5/12 - 1/4 = 1/6 (cerca de 0,1667)."},
            {"0,75 em fração", "0,75 = 3/4."},
            {"quanto é 3/8 em porcentagem", "3/8 = 37,5%."},
            {"½ + ¼", "1/2 + 1/4 = 3/4 (0,75)."},
            {"que dia é 3/4", null},
            {"10/4", null},
        });
    }

    @Test void percentages() {
        all(new String[][] {
            {"quanto fica 300 reais com 15% de desconto?", "Fica 255."},
            {"300 mais 10%", "Fica 330."},
            {"100 reais com 10% de desconto e depois mais 5%", "Fica 85,5."},
            {"dois aumentos de 10% dão quanto no total?", "No total é um aumento de 21%."},
            {"30 é quantos por cento de 120?", "30 é 25% de 120."},
            {"quantos por cento de 80 é 20?", "20 é 25% de 80."},
            {"o preço passou de 80 para 100, quantos por cento aumentou?", "Aumentou 25%."},
            {"paguei 80 reais com 20% de desconto, qual era o preço original?", "O valor original era 100."},
            {"30 é 20% de quanto?", "É 150."},
            {"uma sala tem 32 alunos e 25% faltaram", null},
        });
    }

    @Test void equations() {
        all(new String[][] {
            {"resolve x ao quadrado menos 5x mais 6 igual a zero", "x = 2 ou x = 3."},
            {"x² - 5x + 6 = 0", "x = 2 ou x = 3."},
            {"2x + 3 = 11", "x = 4."},
            {"qual o valor de x em 3x - 7 = 2x + 5?", "x = 12."},
            {"três x mais dois igual a onze", "x = 3."},
            {"x² + 1 = 0", "Não tem solução nos números reais."},
            {"x² - 2 = 0", "x ≈ -1,4142 ou x ≈ 1,4142."},
            {"3x = 1", "x = 1/3 (cerca de 0,3333)."},
            {"x + y = 10 e x - y = 4", "x = 7 e y = 3."},
            {"resolve o sistema 2x + y = 7, x - y = 2", "x = 3 e y = 1."},
            {"x mais y igual a dez e x menos y igual a quatro", "x = 7 e y = 3."},
            {"a soma de dois números é 10 e a diferença é 4", "x = 7 e y = 3."},
            {"o dobro de um número mais 3 é igual a 11, qual é esse número?", "O número é 4."},
            {"x + 1 = x", "Não tem solução: os dois lados nunca ficam iguais."},
            {"quanto é 3 x 4", null},
        });
        assertTrue(MathSolver.solve(n.normalize("2x + 3 = 11")).text.contains("Conferindo: com x = 4, os dois lados dão 11."));
    }

    @Test void geometry() {
        all(new String[][] {
            {"área de um retângulo de 5 por 8", "A área é 40."},
            {"qual a área de um triângulo com base 10 cm e altura 6 cm?", "A área é 30 cm²."},
            {"perímetro de um quadrado de lado 7", "O perímetro é 28."},
            {"área do círculo de raio 3 cm", "A área é cerca de 28,2743 cm²."},
            {"hipotenusa com catetos 3 e 4", "A hipotenusa mede 5."},
            {"a hipotenusa mede 13 e um cateto mede 5, quanto mede o outro cateto?", "O outro cateto mede 12."},
            {"volume de um cubo de aresta 3 m", "O volume é 27 m³."},
            {"volume do cilindro de raio 2 e altura 5", "O volume é cerca de 62,8319."},
            {"área do trapézio com bases 6 e 4 e altura 5", "A área é 25."},
            {"Um quadrado tem perímetro de 36 cm. Quanto mede cada lado?", "Cada lado mede 9 cm."},
            {"aumenta o volume", null},
        });
    }

    @Test void interestAndInstalments() {
        all(new String[][] {
            {"juros compostos de mil reais a 2 por cento ao mês por 12 meses", "Total de R$ 1.268,24, sendo R$ 268,24 de juros compostos."},
            {"juros simples de R$ 1.500 a 3% ao mês durante 6 meses", "Total de R$ 1.770,00, sendo R$ 270,00 de juros simples."},
            {"quanto rende 5 mil reais a 1% ao mês em 2 anos", "Total de R$ 6.348,67, sendo R$ 1.348,67 de juros compostos."},
            {"parcela de um financiamento de 10000 reais a 1,5% ao mês em 24 vezes", "Cada parcela fica em R$ 499,24, pela tabela Price."},
            {"1200 reais em 12 vezes sem juros", "Cada parcela fica em R$ 100,00."},
        });
    }

    @Test void ruleOfThreeAndDivisors() {
        all(new String[][] {
            {"se 3 cadernos custam 15 reais, quanto custam 7 cadernos?", "Dá 35 reais."},
            {"Se 5 canetas custam 15 reais, quanto custam 8 canetas?", "Dá 24 reais."},
            {"se 4 pedreiros fazem um muro em 6 dias, 8 pedreiros fazem em quantos dias?", "Dá 3 dias."},
            {"Uma receita usa 3 ovos para cada 2 xícaras de farinha. Quantos ovos são necessários para 8 xícaras?", "Dá 12 ovos."},
            {"3 está para 15 assim como 7 está para x", "Dá 35."},
            {"mmc entre doze e dezoito", "O MMC de 12, 18 é 36."},
            {"qual o mdc de 24, 36 e 60", "O MDC de 24, 36, 60 é 12."},
            {"17 é primo?", "Sim, 17 é primo."},
            {"fatora 60", "60 = 2 × 2 × 3 × 5."},
            {"média ponderada de 7 com peso 2 e 9 com peso 3", "A média ponderada é 8,2."},
            {"soma dos números de 1 a 100", "A soma é 5.050."},
            {"o que é maior, 0,9 ou 0,11?", "O maior é 0,9."},
            {"o que é maior, 2 km ou 1500 m?", "O maior é 2 km."},
        });
    }

    @Test void dates() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo"));
        String[][] c = {
            {"quantos dias tem entre 10/01/2026 e 25/03/2026?", "74 dias."},
            {"quantos dias entre 1 de março e 15 de abril", "45 dias."},
            {"quantos anos tem quem nasceu em 15/03/1990?", "36 anos e 9 meses."},
            {"nasci em 23 de dezembro de 1990, quantos anos eu tenho", "35 anos e 11 meses."},
            {"que dia da semana foi 7 de setembro de 1822?", "Foi sábado, 7 de setembro de 1822."},
            {"que dia vai ser daqui a 45 dias", "Será sexta-feira, 5 de fevereiro de 2027."},
            {"que dia é 90 dias depois de 10/01/2026", "Foi sexta-feira, 10 de abril de 2026."},
            {"2028 é bissexto?", "Sim, 2028 é bissexto: fevereiro tem 29 dias."},
            {"quantos dias tem fevereiro de 2024", "Fevereiro de 2024 tem 29 dias."},
            {"quantos dias entre 30 de fevereiro e 2 de março", "Essa data não existe no calendário. Pode conferir o dia e o mês?"},
            {"quantos dias faltam para 10/01", "Faltam 19 dias (domingo, 10 de janeiro de 2027)."},
        };
        for (String[] x : c) { String a = DateReasoner.answer(n.normalize(x[0]), now); assertEquals(x[1], a == null ? null : a.split("\n")[0], x[0]); }
    }

    @Test void numbersAsPeopleWriteThem() {
        assertEquals("12 e 18", Entities.digits("doze e dezoito"));
        assertEquals("5200 reais", Entities.digits("5 mil e duzentos reais"));
        assertEquals("2500000", Entities.digits("2,5 milhoes"));
        assertEquals("1999", Entities.digits("mil novecentos e noventa e nove"));
        assertEquals("2026", Entities.digits("dois mil e vinte e seis"));
        assertEquals("120000", Entities.digits("cento e vinte mil"));
        assertEquals("10000 e 20000", Entities.digits("dez mil e vinte mil"));
        assertEquals("1.700", MathEngine.solve(n.normalize("quanto é 1.500 + 200")).formatted());
        assertEquals("2", MathEngine.solve(n.normalize("quanto é um mais um")).formatted());
        assertEquals("1,5 km", UnitConverter.convert(n.normalize("1.500 metros em km")).formatted().split(" = ")[1]);
        assertEquals("A moda de 2; 3; 3; 5 é 3 (2 vezes).", DataAnalysis.answer(Entities.digits(n.normalize("qual a moda de 2 3 3 e 5"))));
        assertEquals("A variância amostral de 2; 4; 6 é 4.", DataAnalysis.answer(Entities.digits(n.normalize("variância de 2, 4 e 6"))));
    }

    @Test void wrongSumsInsideAnAnswerAreFound() {
        assertEquals(Collections.singletonList("12 × 8 = 96, não 94"), AnswerCheck.wrongSums("Cada caixa tem 12, então 12 × 8 = 94 ovos. E 2 + 2 = 4."));
        assertEquals(Collections.emptyList(), AnswerCheck.wrongSums("10 ÷ 3 = 3,33 e 15% de 200 é 30. Em 10/12/2026 = dia livre. F = m × a."));
        assertEquals(1, AnswerCheck.wrongSums("15% de 200 é 35").size());
        assertEquals("As fontes discordam: A diz 1554 e B diz 1565.", AnswerCheck.conflict(Arrays.asList("A vila foi fundada em 1554.", "Ela foi fundada pelos jesuítas em 1565."), Arrays.asList("A", "B")));
        assertNull(AnswerCheck.conflict(Arrays.asList("Fundada em 1554.", "Fundada em 1554."), Arrays.asList("A", "B")));
    }

    @Test void neverHangsOrThrowsOnHostileInput() {
        for (String s : new String[] {"", "x=", "=", "((((((((((((((((((((((((((((((x=1", "9^9^9^9^9 = x", "x^4 = 16", "1/0 + 1/2", "mdc de 0 e 0", "juros de 0% ao mes em 0 meses de 0", String.join("", Collections.nCopies(200, "1/2+"))})
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> { MathSolver.solve(n.normalize(MathSolver.readable(s))); }, s);
    }
}
