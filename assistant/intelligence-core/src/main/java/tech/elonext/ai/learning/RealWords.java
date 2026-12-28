package tech.elonext.ai.learning;

import tech.elonext.ai.util.Text;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Words known to be correct Portuguese, taken from the texts that ship with the app, plus a few everyday ones. A word in
 * here is never learned as somebody's typo of another ("menor" is not a misspelt "menos").
 */
public final class RealWords {
    private RealWords() {}

    private static final String EVERYDAY = "para pra pro quanto quanta quantos quantas menor maior menos raiz raio quadrado quadrada quadrados quadradas aumento aumentou aumenta caiu subiu desconto parcela parcelas juros mes meses ano anos dia dias "
        + "hora horas minuto minutos segundo segundos semana semanas hoje ontem amanha terca quarta quinta sexta sabado domingo segunda depois antes agora aqui ali esta este esse essa isso isto aquele aquela meu minha seu sua dele dela "
        + "liga ligue ligar manda mande mandar abre abra abrir fecha feche fechar toca toque tocar para pare parar pausa pause conta conte contar canta cante cantar fala fale falar lembra lembre lembrar anota anote anotar mostra mostre "
        + "mostrar procura procure procurar compra compre comprar custa custam custou soma some somar divide divida dividir multiplica metade dobro triplo terco tercos quarto quartos quinto quintos sexto sextos setimo oitavo nono decimo";

    /** The set is rebuilt when memory was needed for something else. */
    private static java.lang.ref.SoftReference<Set<String>> cache = new java.lang.ref.SoftReference<>(null);

    public static synchronized boolean contains(String folded) {
        Set<String> s = cache.get();
        if (s == null) {
            s = new HashSet<>(Arrays.asList(EVERYDAY.split(" ")));
            for (String t : tech.elonext.ai.knowledge.packs.EssentialPack.files()) read(t, s);
            cache = new java.lang.ref.SoftReference<>(s);
        }
        return s.contains(folded);
    }

    private static void read(String name, Set<String> into) {
        try (InputStream in = RealWords.class.getResourceAsStream("/tech/elonext/ai/knowledge/essencial/" + name)) {
            if (in == null) return;
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String l; (l = r.readLine()) != null; ) if (!l.startsWith("@")) for (String w : Text.words(l)) if (w.length() >= 4) into.add(w);
        } catch (IOException ignored) { /* the everyday list still protects the common words */ }
    }
}
