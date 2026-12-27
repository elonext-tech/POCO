package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.engine.NativeLlm;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.VisualAssistant;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Capacity 73 (scene understanding) measured with the project's VLM: VisualAssistant DESCRIBE (production prompt, no OCR)
 * over COCO val2017 photos drawn with a fixed seed, scored against instances_val2017.json. The objects the description
 * names are mapped to COCO classes by the pt-BR synonyms below (written before the first run and not changed after it).
 * <ul>
 *   <li>precision: named COCO classes that are annotated in the photo (any size) / named COCO classes;</li>
 *   <li>coverage of the main objects: classes whose largest instance covers at least 5% of the photo, named / present;</li>
 *   <li>coverage of all annotated classes (any size), for reference.</li>
 * </ul>
 * Objects outside the 80 COCO classes cannot be scored and are ignored. Host x86-64, not the phone.
 *   ./gradlew :intelligence-core:test --tests '*SceneIT*' -Delx.engine=… -Delx.models=… -Delx.vision=<dir with mmproj> -Delx.coco=<coco-eval dir> [-Delx.vlm=2b] [-Delx.scene.n=60]
 */
class SceneIT {
    /** COCO class → pt-BR words (folded, singular; plurals are matched by the regex). */
    static final String[][] PT = {
        {"person", "pessoa", "homem", "mulher", "menino", "menina", "crianca", "bebe", "jogador", "rapaz", "moca", "senhor", "senhora", "garoto", "garota", "surfista", "esquiador", "skatista", "gente", "individuo", "ciclista", "tenista", "atleta"},
        {"bicycle", "bicicleta", "bike"}, {"car", "carro", "automovel", "veiculo"}, {"motorcycle", "moto", "motocicleta"},
        {"airplane", "aviao", "aeronave"}, {"bus", "onibus"}, {"train", "trem", "locomotiva"}, {"truck", "caminhao", "caminhonete"},
        {"boat", "barco", "navio", "lancha", "canoa", "bote", "veleiro"}, {"traffic light", "semaforo", "sinal de transito"},
        {"fire hydrant", "hidrante"}, {"stop sign", "placa de pare", "sinal de pare", "placa pare"}, {"parking meter", "parquimetro"},
        {"bench", "banco"}, {"bird", "passaro", "ave", "pombo", "gaivota", "pato"},
        {"cat", "gato", "gatinho"}, {"dog", "cachorro", "cao", "cachorrinho", "filhote"}, {"horse", "cavalo"}, {"sheep", "ovelha", "carneiro"},
        {"cow", "vaca", "boi", "gado", "bezerro"}, {"elephant", "elefante"}, {"bear", "urso"}, {"zebra", "zebra"}, {"giraffe", "girafa"},
        {"backpack", "mochila"}, {"umbrella", "guarda chuva", "guarda sol", "sombrinha"}, {"handbag", "bolsa"}, {"tie", "gravata"},
        {"suitcase", "mala"}, {"frisbee", "frisbee"}, {"skis", "esqui"}, {"snowboard", "snowboard", "prancha de neve"},
        {"sports ball", "bola"}, {"kite", "pipa", "papagaio"}, {"baseball bat", "taco"}, {"baseball glove", "luva"},
        {"skateboard", "skate"}, {"surfboard", "prancha", "prancha de surfe"}, {"tennis racket", "raquete"}, {"bottle", "garrafa"},
        {"wine glass", "taca"}, {"cup", "xicara", "copo", "caneca"}, {"fork", "garfo"}, {"knife", "faca"}, {"spoon", "colher"},
        {"bowl", "tigela", "vasilha", "pote", "cumbuca"}, {"banana", "banana"}, {"apple", "maca"}, {"sandwich", "sanduiche", "lanche", "hamburguer"},
        {"orange", "laranja"}, {"broccoli", "brocolis"}, {"carrot", "cenoura"}, {"hot dog", "cachorro quente"}, {"pizza", "pizza"},
        {"donut", "rosquinha", "donut"}, {"cake", "bolo"}, {"chair", "cadeira"}, {"couch", "sofa"}, {"potted plant", "planta", "vaso de planta"},
        {"bed", "cama"}, {"dining table", "mesa"}, {"toilet", "vaso sanitario", "privada"}, {"tv", "televisao", "televisor", "tv"},
        {"laptop", "notebook", "laptop", "computador portatil"}, {"mouse", "mouse"}, {"remote", "controle remoto"}, {"keyboard", "teclado"},
        {"cell phone", "celular", "telefone", "smartphone"}, {"microwave", "micro ondas"}, {"oven", "forno", "fogao"}, {"toaster", "torradeira"},
        {"sink", "pia"}, {"refrigerator", "geladeira", "refrigerador"}, {"book", "livro"}, {"clock", "relogio"}, {"vase", "vaso"},
        {"scissors", "tesoura"}, {"teddy bear", "ursinho", "urso de pelucia", "pelucia"}, {"hair drier", "secador"}, {"toothbrush", "escova de dentes"},
    };

    static final Map<String, Pattern> MATCHERS = new LinkedHashMap<>();
    static {
        for (String[] row : PT) {
            StringBuilder alt = new StringBuilder();
            for (int i = 1; i < row.length; i++) {
                if (alt.length() > 0) alt.append('|');
                // singular or plural: -s, -es, -oes/-aes (avião → aviões), -is (animal → animais)
                String w = row[i];
                String stem = w.endsWith("ao") ? w.substring(0, w.length() - 2) + "(?:ao|oes|aes)" : Pattern.quote(w) + "(?:s|es)?";
                alt.append(stem);
            }
            MATCHERS.put(row[0], Pattern.compile("(?<![a-z])(?:" + alt + ")(?![a-z])"));
        }
    }

    /** COCO classes named in a description. "cachorro quente" is not a dog, a teddy bear is not a bear. */
    static Set<String> named(String description) {
        String t = " " + fold(description) + " ";
        Set<String> out = new LinkedHashSet<>();
        for (Map.Entry<String, Pattern> e : MATCHERS.entrySet()) {
            String scan = t;
            if (e.getKey().equals("dog")) scan = scan.replace("cachorro quente", " ").replace("cachorros quentes", " ");
            if (e.getKey().equals("bear")) scan = scan.replace("ursinho", " ").replace("urso de pelucia", " ");
            if (e.getKey().equals("vase")) scan = scan.replaceAll("vasos? (?:sanitario|de planta)s?", " ");
            if (e.getKey().equals("bench")) scan = scan.replaceAll("banco de (?:dados|areia)", " ");
            if (e.getKey().equals("sports ball") && scan.contains("bola de neve")) scan = scan.replace("bola de neve", " ");
            if (e.getValue().matcher(scan).find()) out.add(e.getKey());
        }
        return out;
    }

    static String fold(String s) {
        String d = java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{Mn}", "");
        return d.replaceAll("[^a-z0-9]+", " ").trim();
    }

    static final class Truth { final Set<String> all = new TreeSet<>(); final Set<String> main = new TreeSet<>(); }

    @Test void describesCocoPhotos() throws Exception {
        String engine = System.getProperty("elx.engine", ""), coco = System.getProperty("elx.coco", ""), vision = System.getProperty("elx.vision", "");
        String which = System.getProperty("elx.vlm", "").isEmpty() ? "2b" : System.getProperty("elx.vlm");
        File model = new File(System.getProperty("elx.models", ""), "qwen35-" + which + ".gguf");
        File proj = new File(vision, "mmproj-qwen35-" + which + "-f16.gguf");
        File ann = new File(coco, "instances_val2017.json"), dir = new File(coco, "images");
        assumeTrue(new File(engine).canExecute() && model.isFile() && proj.isFile() && ann.isFile() && dir.isDirectory(), "motor, VLM ou COCO ausente");
        int n = Integer.getInteger("elx.scene.n", 60);

        String json = new String(Files.readAllBytes(ann.toPath()), StandardCharsets.UTF_8);
        Map<Integer, String> cats = new HashMap<>();
        Matcher c = Pattern.compile("\"id\":\\s*(\\d+),\\s*\"name\":\\s*\"([^\"]+)\"").matcher(json.substring(json.lastIndexOf("\"categories\"")));
        while (c.find()) cats.put(Integer.parseInt(c.group(1)), c.group(2));
        assertEquals(80, cats.size());
        for (String k : cats.values()) assertTrue(MATCHERS.containsKey(k), k);

        String[] files = dir.list((d, f) -> f.endsWith(".jpg"));
        Arrays.sort(files);
        List<String> pick = new ArrayList<>(Arrays.asList(files));
        Collections.shuffle(pick, new Random(73));
        pick = pick.subList(0, Math.min(n, pick.size()));
        Map<Integer, String> byId = new HashMap<>();
        for (String f : pick) byId.put(Integer.parseInt(f.replace(".jpg", "")), f);
        Map<Integer, double[]> size = new HashMap<>();
        for (Map.Entry<Integer, String> e : byId.entrySet()) {
            BufferedImage img = ImageIO.read(new File(dir, e.getValue()));
            size.put(e.getKey(), new double[] {img.getWidth(), img.getHeight()});
        }
        Map<Integer, Truth> truth = new HashMap<>();
        Matcher a = Pattern.compile("\"image_id\":\\s*(\\d+),\\s*\"bbox\":\\s*\\[([^\\]]*)\\],\\s*\"category_id\":\\s*(\\d+)").matcher(json);
        while (a.find()) {
            int id = Integer.parseInt(a.group(1));
            if (!byId.containsKey(id)) continue;
            String[] b = a.group(2).split(",");
            double area = Double.parseDouble(b[2].trim()) * Double.parseDouble(b[3].trim());
            double[] wh = size.get(id);
            String name = cats.get(Integer.parseInt(a.group(3)));
            Truth t = truth.computeIfAbsent(id, k -> new Truth());
            t.all.add(name);
            if (area >= 0.05 * wh[0] * wh[1]) t.main.add(name);
        }

        int namedTotal = 0, namedRight = 0, mainTotal = 0, mainHit = 0, allTotal = 0, allHit = 0;
        long ms = 0;
        StringBuilder log = new StringBuilder();
        try (NativeLlm llm = NativeLlm.start("qwen3.5-" + which, engine, model.getPath(), proj.getPath(), 4096, Integer.getInteger("elx.threads", 2), 0f, 900_000)) {
            VisualAssistant va = new VisualAssistant(llm, null);
            for (String f : pick) {
                int id = Integer.parseInt(f.replace(".jpg", ""));
                BufferedImage img = ImageIO.read(new File(dir, f));
                RgbImage rgb = new RgbImage(img.getWidth(), img.getHeight(), img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth()));
                VisualAssistant.Result r = va.answer(rgb, VisualAssistant.Task.DESCRIBE, null, false, null);
                ms += r.totalMs;
                Truth t = truth.getOrDefault(id, new Truth());
                Set<String> said = named(r.text);
                int right = 0;
                for (String s : said) if (t.all.contains(s)) right++;
                namedTotal += said.size(); namedRight += right;
                for (String m : t.main) { mainTotal++; if (said.contains(m)) mainHit++; }
                for (String m : t.all) { allTotal++; if (said.contains(m)) allHit++; }
                Set<String> wrong = new TreeSet<>(said); wrong.removeAll(t.all);
                Set<String> missed = new TreeSet<>(t.main); missed.removeAll(said);
                String line = f + "\t" + r.totalMs + " ms\tcitados " + said + "\terrados " + wrong + "\tprincipais perdidos " + missed + "\t" + r.text.replace('\n', ' ');
                log.append(line).append('\n');
                System.out.println(line);
                Bench.append("scene-coco.progress", line + "\n");
            }
        }
        String summary = String.format(Locale.ROOT,
            "Compreensão de cena (capacidade 73), VisualAssistant DESCRIBE, qwen3.5-%s + mmproj, %d fotos COCO val2017 (semente 73), host x86-64 com CPU compartilhada:%n"
                + "  precisão dos objetos citados %d/%d = %.1f%%; cobertura dos principais (≥ 5%% da foto) %d/%d = %.1f%%; cobertura de todas as classes anotadas %d/%d = %.1f%%; %.1f s por foto%n",
            which, pick.size(), namedRight, namedTotal, 100.0 * namedRight / Math.max(1, namedTotal), mainHit, mainTotal, 100.0 * mainHit / Math.max(1, mainTotal),
            allHit, allTotal, 100.0 * allHit / Math.max(1, allTotal), ms / 1000.0 / pick.size());
        Bench.report("scene-coco.txt", summary + log);
        assertTrue(namedTotal > 0, "nenhum objeto COCO citado");
    }
}
