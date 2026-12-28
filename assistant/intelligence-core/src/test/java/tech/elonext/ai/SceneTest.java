package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;
import tech.elonext.ai.util.Text;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Tensor;
import tech.elonext.ai.vision.TensorModel;
import tech.elonext.ai.vision.scene.*;

/** Modules 57 and 58: detection decoding, names, spatial rules and the wording of doubt, without any model. */
class SceneTest {
    static final int PERSON = 0, CAR = 2, DOG = 16, CAT = 15, CUP = 41, TABLE = 60, PHONE = 67, CHAIR = 56, BOOK = 73;

    static SeenObject o(int cls, double score, double x, double y, double w, double h) { return new SeenObject(cls, (float) score, (float) x, (float) y, (float) w, (float) h); }

    static Scene scene(SeenObject... l) { return new Scene(Arrays.asList(l), 1000, 1000, false); }

    static String ask(String q, Scene s) { return ask(q, s, null); }

    static String ask(String q, Scene s, Scene before) {
        SceneQuestion p = SceneQuestion.parse(Text.fold(q));
        assertNotNull(p, q);
        return SceneAnswer.answer(p, s, before);
    }

    @Test void decodesOneCellBackToThePicture() throws Exception {
        int size = 416, cells = 52 * 52 + 26 * 26 + 13 * 13;
        float[] out = new float[cells * 85];
        // Stride 16, cell (10, 5): centre (168, 88), 64 × 32 px in the input.
        int i = (52 * 52 + 5 * 26 + 10) * 85;
        out[i] = 0.5f; out[i + 1] = 0.5f; out[i + 2] = (float) Math.log(4); out[i + 3] = (float) Math.log(2); out[i + 4] = 0.9f; out[i + 5 + DOG] = 0.9f;
        // The same dog again one cell to the right, weaker: removed by NMS.
        System.arraycopy(out, i, out, i + 85, 85);
        out[i + 85] = -0.4f; out[i + 85 + 4] = 0.7f;
        Tensor[] in = new Tensor[1];
        TensorModel m = new TensorModel() {
            @Override public Tensor run(Tensor t) { in[0] = t; return new Tensor(out, 1, cells, 85); }
            @Override public void close() { }
        };
        List<SeenObject> l = new ObjectDetector(m, size).detect(RgbImage.filled(832, 416, 0x102030));
        assertEquals(1, l.size());
        SeenObject d = l.get(0);
        assertEquals(DOG, d.cls);
        assertEquals(0.81, d.score, 0.001);
        assertEquals(272, d.x, 0.5); assertEquals(144, d.y, 0.5); assertEquals(128, d.w, 0.5); assertEquals(64, d.h, 0.5);
        assertEquals(0x30, in[0].data[0], 0.01, "azul primeiro"); assertEquals(114, in[0].data[size * 300], 0.01, "sobra cinza");
        assertThrows(IllegalArgumentException.class, () -> ObjectDetector.decode(out, 640, 0.3));
    }

    @Test void everyClassHasNamesAndSynonymsFindIt() {
        assertEquals(80, ObjectNames.count());
        for (int c = 0; c < 80; c++) {
            assertEquals(c, ObjectNames.find(ObjectNames.singular(c)), ObjectNames.singular(c));
            assertEquals(c, ObjectNames.find(ObjectNames.plural(c)), ObjectNames.plural(c));
            assertTrue(Spatial.nearer(o(c, 1, 0, 0, 10, 10), o(c, 1, 0, 0, 100, 100)) > 0, "tamanho comum da classe " + c);
        }
        assertEquals(DOG, ObjectNames.find("cães")); assertEquals(CUP, ObjectNames.find("xícara")); assertEquals(PHONE, ObjectNames.find("meu telefone"));
        assertEquals(PERSON, ObjectNames.find("homens")); assertEquals(CAR, ObjectNames.find("automóveis")); assertEquals(-1, ObjectNames.find("dinossauro"));
    }

    @Test void answersSayHowSureTheyAre() {
        Scene s = scene(o(PERSON, .9, 100, 100, 200, 700), o(PERSON, .8, 500, 100, 200, 700), o(DOG, .5, 700, 700, 200, 200));
        assertEquals("Vejo duas pessoas. Parece ter também um cachorro, mas não tenho certeza.", ask("o que tem aqui?", s));
        assertEquals("Vejo duas pessoas.", ask("Quantas pessoas tem aqui?", s));
        assertEquals("Parece que sim, mas não tenho certeza. Chegue mais perto para eu conferir.", ask("tem um cachorro aí?", s));
        assertEquals("Não vejo nenhum carro daqui.", ask("tem algum carro aí?", s));
        assertEquals("Tem sim. Vejo duas pessoas.", ask("tem alguém aí?", s));
        assertEquals("Vejo duas pessoas, mas não digo se é criança.", ask("tem uma criança aqui?", s));
        assertNull(ask("tem um dinossauro aí?", s), "coisa desconhecida fica para a visão completa");
        assertNull(ask("o que tem aqui?", scene()), "nada reconhecido");
        List<SeenObject> crowd = new ArrayList<>();
        for (int i = 0; i < 7; i++) crowd.add(o(PERSON, .8, i * 120, 100, 80, 300));
        assertEquals("Conto mais ou menos sete pessoas.", ask("quantas pessoas tem?", new Scene(crowd, 1000, 1000, false)));
        crowd.add(o(PERSON, .4, 900, 100, 80, 300));
        assertEquals("Vejo sete pessoas com clareza. Parece ter mais uma, mas não tenho certeza.", ask("quantas pessoas você vê?", new Scene(crowd, 1000, 1000, false)));
    }

    @Test void twoNamesOnTheSameBoxAreOneDoubt() {
        Scene s = scene(o(CAT, .55, 100, 100, 200, 300), o(DOG, .54, 102, 101, 200, 300), o(CAR, .3, 0, 0, 50, 50));
        assertEquals(1, s.items.size());
        assertEquals("Não tenho certeza, mas parece ter um gato ou um cachorro.", ask("o que tem aqui?", s));
        assertEquals("Não tenho certeza: pode ser um gato ou um cachorro.", ask("tem um cachorro aí?", s));
    }

    @Test void placesAndRelations() {
        SeenObject cup = o(CUP, .9, 150, 350, 80, 100), table = o(TABLE, .9, 50, 400, 900, 500), phone = o(PHONE, .9, 700, 420, 100, 60);
        Scene s = scene(cup, table, phone);
        assertEquals("O copo está à esquerda na imagem, em cima da mesa.", ask("cadê o copo?", s));
        assertEquals("À direita", Text.capitalize(Spatial.place(phone, 1000, 1000)));
        assertEquals("em cima, à esquerda", Spatial.place(o(CUP, 1, 0, 0, 100, 100), 1000, 1000));
        assertEquals("no centro", Spatial.place(o(CUP, 1, 450, 450, 100, 100), 1000, 1000));
        assertEquals(Spatial.Relation.LEFT_OF, Spatial.relation(cup, phone));
        assertEquals(Spatial.Relation.RIGHT_OF, Spatial.relation(phone, cup));
        assertEquals(Spatial.Relation.ON, Spatial.relation(cup, table));
        assertEquals(Spatial.Relation.UNDER, Spatial.relation(table, cup));
        assertEquals(Spatial.Relation.ABOVE, Spatial.relation(o(BOOK, 1, 100, 0, 100, 50), o(CUP, 1, 100, 300, 100, 100)));
        assertTrue(ask("o copo está do lado do celular?", s).startsWith("O copo está à esquerda do celular"));
        assertEquals("Não vejo nenhum livro daqui.", ask("o livro está em cima da mesa?", s));
        // The front camera shows itself mirrored: left and right follow what the owner sees.
        assertEquals("à direita", Spatial.place(new Scene(Collections.singletonList(cup), 1000, 1000, true).items.get(0).box, 1000, 1000));
    }

    @Test void nearerIsAnEstimateFromUsualSizes() {
        assertTrue(Spatial.nearer(o(PERSON, 1, 0, 0, 200, 800), o(PERSON, 1, 0, 0, 80, 300)) < 0);
        assertEquals(0, Spatial.nearer(o(PERSON, 1, 0, 0, 200, 800), o(PERSON, 1, 0, 0, 200, 700)));
        assertTrue(Spatial.nearer(o(CUP, 1, 0, 0, 100, 150), o(CAR, 1, 0, 0, 200, 150)) < 0, "um copo do tamanho de um carro está muito mais perto");
        String t = ask("o que está mais perto?", scene(o(CUP, .9, 0, 400, 100, 150), o(CAR, .9, 500, 400, 200, 150)));
        assertEquals("Pelo tamanho na imagem, parece ser o copo, à esquerda. É uma estimativa.", t);
        assertTrue(ask("qual está mais longe?", scene(o(CUP, .9, 0, 400, 100, 150), o(CAR, .9, 500, 400, 200, 150))).contains("o carro"));
    }

    @Test void changeBetweenTwoLooks() {
        SeenObject cup = o(CUP, .9, 100, 400, 80, 100), chair = o(CHAIR, .9, 500, 300, 200, 300), book = o(BOOK, .9, 800, 700, 100, 100), dog = o(DOG, .9, 300, 600, 150, 200);
        Scene a = scene(cup, chair, book);
        assertEquals("Agora aparece também um cachorro.", ask("o que mudou?", scene(cup, chair, book, dog), a));
        assertEquals("Não vejo mais um cachorro.", ask("o que mudou?", a, scene(cup, chair, book, dog)));
        assertEquals("Não percebi mudança no que eu reconheço.", ask("mudou alguma coisa?", scene(cup, chair, book, o(DOG, .4, 0, 0, 50, 50)), a), "um talvez não é novidade");
        // The whole picture 100 px to the side is the hand moving, not the things.
        Scene shaken = scene(o(CUP, .9, 200, 400, 80, 100), o(CHAIR, .9, 600, 300, 200, 300), o(BOOK, .9, 900, 700, 100, 100));
        assertTrue(Spatial.change(a, shaken).none());
        Scene moved = scene(o(CUP, .9, 850, 100, 80, 100), chair, book);
        assertEquals("Parece que mudou de lugar: o copo (agora em cima, à direita).", ask("o que mudou?", moved, a));
        assertTrue(ask("o que mudou?", a).startsWith("Ainda não tenho"));
    }

    @Test void onlyQuestionsAboutWhatIsInFrontOpenTheCamera() {
        List<String> ran = new ArrayList<>();
        boolean[] open = {false};
        Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setDeviceExecutor(new DeviceCommands.Executor() {
            @Override public Map<String, String> launchableApps() { return Collections.emptyMap(); }
            @Override public boolean seeing() { return open[0]; }
            @Override public DeviceCommands.Result execute(DeviceCommands.Command c, String pkg) { ran.add(c.kind + ":" + c.arg("question")); return new DeviceCommands.Result(true, "Deixa eu ver."); }
        });
        for (String s : Arrays.asList("o que tem aqui?", "quantas pessoas tem aqui?", "tem um cachorro aí?", "quantos carros tem na imagem?", "o que tem na mesa?")) {
            ran.clear();
            String r = ai.handle(Request.text(s), null).text;
            assertEquals(1, ran.size(), s + " -> " + r);
            assertTrue(ran.get(0).startsWith("VISION:"), s + " -> " + ran);
        }
        List<String> chat = Arrays.asList("tem alguém aí?", "onde está meu carro?", "quantas pessoas moram no Brasil?", "o que mudou?", "quantos livros você já leu?", "tem um dinossauro aí?", "estou sentado");
        for (String s : chat) { ran.clear(); ai.handle(Request.text(s), null); assertEquals(Collections.emptyList(), ran, s); }
        open[0] = true;
        for (String s : Arrays.asList("tem alguém aí?", "cadê o copo?", "o que mudou?", "qual está mais perto?", "o copo está do lado do celular?", "quantos carros você vê?", "estou sentado?")) {
            ran.clear();
            String r = ai.handle(Request.text(s), null).text;
            assertEquals(1, ran.size(), s + " -> " + r);
        }
        ran.clear(); ai.handle(Request.text("quantas pessoas moram no Brasil?"), null); assertEquals(Collections.emptyList(), ran);
    }
}
