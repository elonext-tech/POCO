package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.util.Text;
import tech.elonext.ai.vision.scene.*;

/** Capability 77: "o que é isso?" answered by the object detector alone, with abstention below the measured limit. */
class PointedObjectTest {
    static final int PERSON = 0, DOG = 16, CAT = 15, CUP = 41, PHONE = 67, BOOK = 73;

    static SeenObject o(int cls, double score, double x, double y, double w, double h) { return new SeenObject(cls, (float) score, (float) x, (float) y, (float) w, (float) h); }

    static Scene scene(SeenObject... l) { return new Scene(Arrays.asList(l), 1000, 1000, false); }

    static SceneQuestion q(String s) { return SceneQuestion.parse(Text.fold(s)); }

    @Test void identifyQuestions() {
        for (String s : Arrays.asList("o que é isso?", "O que é isto aqui?", "que objeto é esse?", "qual é esse objeto?", "o que é esse objeto?", "que coisa é essa?", "qual objeto é este?"))
            assertEquals(SceneQuestion.Kind.IDENTIFY, q(s).kind, s);
        assertEquals(SceneQuestion.Kind.OVERVIEW, q("o que tem aqui?").kind);
        assertNull(q("o que é isso que você falou"));
        assertNull(q("o que é inflação"));
    }

    @Test void onlyTheObjectFormOpensTheCamera() {
        assertTrue(q("que objeto é esse?").forCamera(false));
        assertFalse(q("o que é isso?").forCamera(false), "conversation first: DeviceCommands decides the vague form");
        assertFalse(q("que coisa é essa?").forCamera(false));
        assertTrue(q("que coisa é essa?").forCamera(true));
        assertTrue(q("o que é isso?").forCamera(true));
    }

    @Test void vagueLookCarriesTheQuestion() {
        DeviceCommands.Command c = DeviceCommands.parse("o que e isso");
        assertNotNull(c);
        assertEquals("true", c.arg("vague"));
        assertEquals(SceneQuestion.Kind.IDENTIFY, q(c.arg("question")).kind);
    }

    @Test void theBigCentralObjectIsTheOneAskedAbout() {
        Scene s = scene(o(PHONE, 0.95, 0, 0, 120, 120), o(CUP, 0.9, 300, 250, 400, 500));
        assertEquals(CUP, PointedObject.main(s).box.cls);
        assertEquals("É um copo.", SceneAnswer.answer(q("o que é isso?"), s, null));
        assertEquals("É uma pessoa.", PointedObject.answer(scene(o(PERSON, 0.95, 200, 100, 600, 850))), "what, never who");
    }

    @Test void abstainsBelowTheLimit() {
        double below = PointedObject.SURE - 0.05;
        assertTrue(below >= Scene.MAYBE);
        assertNull(PointedObject.answer(scene(o(DOG, below, 200, 200, 600, 600))));
        assertNull(PointedObject.answer(scene()), "nothing recognized: the visual model or the unsure sentence");
        assertEquals("Não tenho certeza do que é isso.", PointedObject.UNSURE);
    }

    @Test void abstainsWhenTheDetectorHesitates() {
        Scene s = scene(o(DOG, 0.9, 200, 200, 600, 600), o(CAT, 0.85, 205, 200, 600, 600));
        assertEquals(CAT, PointedObject.main(s).other);
        assertNull(PointedObject.answer(s));
    }

    @Test void rankedClassesForTopFive() {
        Scene s = scene(o(DOG, 0.9, 200, 200, 600, 600), o(CAT, 0.85, 205, 200, 600, 600), o(BOOK, 0.6, 0, 0, 100, 100),
            o(CUP, 0.5, 900, 900, 100, 100), o(PHONE, 0.4, 850, 0, 150, 150), o(PERSON, 0.4, 0, 850, 150, 150), o(DOG, 0.5, 0, 400, 80, 80));
        java.util.List<Integer> r = PointedObject.ranked(s);
        assertEquals(DOG, (int) r.get(0));
        assertEquals(CAT, (int) r.get(1));
        assertEquals(5, r.size());
        assertEquals(r.size(), new java.util.HashSet<>(r).size(), "distinct classes");
    }
}
