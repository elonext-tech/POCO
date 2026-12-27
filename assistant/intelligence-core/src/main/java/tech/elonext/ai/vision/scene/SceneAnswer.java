package tech.elonext.ai.vision.scene;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Short Portuguese answers from what the detector saw. Doubt is said in words, and a person is only "uma pessoa". */
public final class SceneAnswer {
    private SceneAnswer() {}

    private static final int LISTED = 5;

    /** The answer, or null when this is not for the detector (unknown thing): the visual language model takes it. */
    public static String answer(SceneQuestion q, Scene s, Scene before) {
        switch (q.kind) {
            case IDENTIFY: return PointedObject.answer(s);
            case OVERVIEW: return overview(s);
            case COUNT_ALL: return countAll(s);
            case COUNT: return q.a < 0 ? null : count(q.a, s);
            case PRESENT: return q.a < 0 ? null : present(q, s);
            case WHERE: return q.a < 0 ? null : where(q.a, s);
            case NEAREST: case FARTHEST: return nearest(q.kind == SceneQuestion.Kind.NEAREST, s);
            case RELATION: return relation(q.a, q.b, s);
            case CHANGED: return before == null ? "Ainda não tenho uma imagem anterior para comparar. Olhei agora; pergunte de novo daqui a pouco." : changed(before, s);
            default: return null;
        }
    }

    static String join(List<String> l) {
        if (l.size() < 2) return l.isEmpty() ? "" : l.get(0);
        return String.join(", ", l.subList(0, l.size() - 1)) + " e " + l.get(l.size() - 1);
    }

    /** Null when nothing was recognized, so a free description may be tried instead. */
    public static String overview(Scene s) {
        Map<Integer, Integer> sure = new LinkedHashMap<>(), maybe = new LinkedHashMap<>();
        List<Scene.Item> big = new ArrayList<>(s.items);
        big.sort((a, b) -> Double.compare(b.box.area() * b.box.score, a.box.area() * a.box.score));
        List<String> doubtful = new ArrayList<>();
        for (Scene.Item i : big) {
            if (i.sure()) sure.merge(i.box.cls, 1, Integer::sum);
            else if (i.other >= 0) doubtful.add(ObjectNames.one(i.box.cls) + " ou " + ObjectNames.one(i.other));
            else maybe.merge(i.box.cls, 1, Integer::sum);
        }
        for (Map.Entry<Integer, Integer> m : maybe.entrySet()) if (!sure.containsKey(m.getKey())) doubtful.add(about(m.getKey(), m.getValue()));
        List<String> clear = new ArrayList<>();
        for (Map.Entry<Integer, Integer> e : sure.entrySet()) if (clear.size() < LISTED) clear.add(about(e.getKey(), e.getValue() + maybe.getOrDefault(e.getKey(), 0)));
        if (doubtful.size() > 2) doubtful = doubtful.subList(0, 2);
        String more = sure.size() > LISTED ? " Tem mais coisas também." : "";
        if (clear.isEmpty()) return doubtful.isEmpty() ? null : "Não tenho certeza, mas parece ter " + join(doubtful) + ".";
        return "Vejo " + join(clear) + "." + more + (doubtful.isEmpty() ? "" : " Parece ter também " + join(doubtful) + ", mas não tenho certeza.");
    }

    /** Small numbers as counted; from five on, or with doubtful ones among them, as an approximation. */
    private static String about(int cls, int n) { return (n < 5 ? "" : ObjectNames.feminine(cls) ? "umas " : "uns ") + ObjectNames.many(cls, n); }

    private static String countAll(Scene s) {
        int sure = 0;
        for (Scene.Item i : s.items) if (i.sure()) sure++;
        if (s.items.isEmpty()) return null;
        int n = s.items.size();
        return (sure == n ? "Contei " + n + (n == 1 ? " objeto que eu reconheço." : " objetos que eu reconheço.")
            : sure == 0 ? "Não tenho certeza de nenhum objeto que apareceu." : "Contei " + sure + " com certeza, e pode ter mais " + (n - sure) + ".") + " Só conto o que sei reconhecer.";
    }

    private static String count(int cls, Scene s) {
        int all = s.of(cls).size(), sure = s.sure(cls);
        if (all == 0) return none(cls);
        if (all == sure) return all >= 5 ? "Conto mais ou menos " + ObjectNames.many(cls, all) + "." : "Vejo " + ObjectNames.many(cls, all) + ".";
        if (sure == 0) return "Não tenho certeza. Parece ter " + about(cls, all) + ".";
        return "Vejo " + ObjectNames.many(cls, sure) + " com clareza. Parece ter mais " + (all - sure == 1 ? ObjectNames.feminine(cls) ? "uma" : "um" : String.valueOf(all - sure)) + ", mas não tenho certeza.";
    }

    private static String none(int cls) { return (ObjectNames.feminine(cls) ? "Não vejo nenhuma " : "Não vejo nenhum ") + ObjectNames.singular(cls) + " daqui."; }

    private static final java.util.Set<String> SOMEONE = new java.util.HashSet<>(java.util.Arrays.asList("homem", "homens", "mulher", "mulheres", "crianca", "criancas", "menino", "meninos", "menina", "meninas"));

    private static String present(SceneQuestion q, Scene s) {
        List<Scene.Item> l = s.of(q.a);
        if (l.isEmpty()) return none(q.a);
        int sure = s.sure(q.a);
        if (SOMEONE.contains(q.word)) return (sure > 0 ? "Vejo " : "Parece ter ") + ObjectNames.many(q.a, l.size()) + ", mas não digo se é " + q.word.replace("crianca", "criança") + ".";
        if (sure == 0) {
            Scene.Item i = l.get(0);
            if (i.other >= 0) return "Não tenho certeza: pode ser " + ObjectNames.one(i.box.cls) + " ou " + ObjectNames.one(i.other) + ".";
            return "Parece que sim, mas não tenho certeza. Chegue mais perto para eu conferir.";
        }
        if (sure > 1) return "Tem sim. Vejo " + about(q.a, l.size()) + ".";
        return "Tem sim, " + inPicture(Spatial.place(best(l).box, s.width, s.height)) + ".";
    }

    private static Scene.Item best(List<Scene.Item> l) { return l.get(0); }   // the scene keeps the best score first

    private static String where(int cls, Scene s) {
        List<Scene.Item> l = s.of(cls);
        if (l.isEmpty()) return none(cls);
        Scene.Item i = best(l);
        String at = Spatial.place(i.box, s.width, s.height);
        String on = "";
        for (Scene.Item o : s.items) if (o != i && o.sure() && Spatial.relation(i.box, o.box) == Spatial.Relation.ON) { on = ", em cima d" + ObjectNames.the(o.box.cls); break; }
        if (!i.sure()) return "Parece que " + ObjectNames.the(cls) + " está " + at + on + ", mas não tenho certeza.";
        return (l.size() > 1 ? (ObjectNames.feminine(cls) ? "Vejo mais de uma. A mais clara está " : "Vejo mais de um. O mais claro está ") : cap(ObjectNames.the(cls)) + " está ") + inPicture(at) + on + ".";
    }

    private static String inPicture(String place) { return place + (place.equals("no centro") ? " da imagem" : " na imagem"); }

    private static String cap(String s) { return tech.elonext.ai.util.Text.capitalize(s); }

    private static String nearest(boolean near, Scene s) {
        List<Scene.Item> l = new ArrayList<>();
        for (Scene.Item i : s.items) if (i.sure()) l.add(i);
        if (l.isEmpty()) return null;
        if (l.size() == 1) return "Só reconheço " + ObjectNames.one(l.get(0).box.cls) + ", então não tenho com o que comparar.";
        l = Spatial.byDistance(l);
        if (!near) java.util.Collections.reverse(l);
        Scene.Item first = l.get(0), second = l.get(1);
        if (Spatial.nearer(first.box, second.box) == 0) {
            if (first.box.cls == second.box.cls) return "Pelo tamanho na imagem, não dá para dizer qual está mais " + (near ? "perto" : "longe") + ".";
            return "Pelo tamanho, " + ObjectNames.the(first.box.cls) + " e " + ObjectNames.the(second.box.cls) + " parecem à mesma distância.";
        }
        return "Pelo tamanho na imagem, parece ser " + ObjectNames.the(first.box.cls) + ", " + Spatial.place(first.box, s.width, s.height) + ". É uma estimativa.";
    }

    private static String relation(int a, int b, Scene s) {
        List<Scene.Item> la = s.of(a), lb = s.of(b);
        if (la.isEmpty() || lb.isEmpty()) return la.isEmpty() && lb.isEmpty() ? "Não vejo nem " + ObjectNames.the(a) + " nem " + ObjectNames.the(b) + " daqui." : none(la.isEmpty() ? a : b);
        Scene.Item ia = best(la), ib = best(lb);
        int near = Spatial.nearer(ia.box, ib.box);
        String t = ObjectNames.the(a) + " está " + Spatial.words(Spatial.relation(ia.box, ib.box)).replaceFirst("de$", "d" + ObjectNames.the(b));
        String depth = near == 0 ? "" : " e parece mais " + (near < 0 ? "perto" : "longe") + " de você";
        return ia.sure() && ib.sure() ? cap(t) + depth + "." : "Se vi direito, " + t + depth + ", mas não tenho certeza.";
    }

    /** Never null: "nothing changed" is also an answer. */
    public static String changed(Scene before, Scene now) {
        Spatial.Change c = Spatial.change(before, now);
        if (c.none()) return "Não percebi mudança no que eu reconheço.";
        List<String> more = new ArrayList<>(), less = new ArrayList<>(), moved = new ArrayList<>();
        for (Map.Entry<Integer, Integer> e : c.counts.entrySet()) (e.getValue() > 0 ? more : less).add(ObjectNames.many(e.getKey(), Math.abs(e.getValue())));
        for (SeenObject[] m : c.moved) moved.add(ObjectNames.the(m[1].cls) + " (agora " + Spatial.place(m[1], now.width, now.height) + ")");
        StringBuilder b = new StringBuilder();
        if (!more.isEmpty()) b.append("Agora aparece também ").append(join(more)).append(". ");
        if (!less.isEmpty()) b.append("Não vejo mais ").append(join(less)).append(". ");
        if (!moved.isEmpty()) b.append("Parece que mudou de lugar: ").append(join(moved)).append(". ");
        return b.toString().trim();
    }
}
