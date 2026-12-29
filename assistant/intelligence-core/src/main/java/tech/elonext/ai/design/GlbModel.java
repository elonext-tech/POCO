package tech.elonext.ai.design;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tech.elonext.ai.util.Json;

/**
 * Reads the part of glTF 2.0 binary that the ELONEXT character uses: meshes with position and normal, plain PBR factors,
 * a node tree and named clips of node movement. No textures, skins, cameras or external files: a file that needs them,
 * or whose numbers do not fit its own size, is refused with an IllegalArgumentException and the app shows the still picture.
 */
public final class GlbModel {
    /** One drawable piece: a range of the shared buffers and its material. */
    public static final class Part {
        public int firstIndex, indexCount;
        public final float[] base = {1, 1, 1, 1}, glow = {0, 0, 0, 0}, surface = {1, 1, 0, 0};   // surface: metal, roughness, coat, coat roughness
    }

    public static final class Node {
        public String name;
        public int parent = -1;
        public final List<Part> parts = new ArrayList<>();
        final float[] rest = {0, 0, 0, 0, 0, 0, 1, 1, 1, 1};   // translation, rotation, scale
        private static final java.util.regex.Pattern FACE = java.util.regex.Pattern.compile("(Smile|Think|Listen|Speak|Progress|Error|Silent)_.*|Success|Warning|Mute");
        /** Part of an expression: what closes and opens when the character changes face. */
        public boolean face() { return FACE.matcher(name).matches(); }
    }

    private static final class Track { int node, at, size; float[] times, values; }

    public static final class Clip {
        public final String name;
        public float seconds;
        private final List<Track> tracks = new ArrayList<>();
        Clip(String name) { this.name = name; }
    }

    /** Numbers per node in a pose: translation (3), rotation (4), scale (3). */
    public static final int STRIDE = 10;
    private static final int MAX = 200_000;

    public final Node[] nodes;
    public final Map<String, Clip> clips = new LinkedHashMap<>();
    /** Position and normal, six floats a vertex, and 16-bit indices; dropped by {@link #forget()} once on the GPU. */
    public float[] vertices;
    public short[] indices;

    private final ByteBuffer data;
    private final List<Object> accessors, views;

    public static GlbModel read(byte[] file) {
        try { return new GlbModel(file); }
        catch (IllegalArgumentException e) { throw e; }
        catch (RuntimeException e) { throw new IllegalArgumentException("modelo 3D inválido: " + e, e); }
    }

    private GlbModel(byte[] file) {
        ByteBuffer b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        need(file.length > 28 && b.getInt(0) == 0x46546C67 && b.getInt(4) == 2 && b.getInt(8) == file.length, "não é um GLB 2.0");
        int n = b.getInt(12);
        need(n > 0 && n <= file.length - 28 && b.getInt(16) == 0x4E4F534A, "bloco JSON inválido");
        Map<String, Object> j = Json.object(new String(file, 20, n, StandardCharsets.UTF_8));
        int size = b.getInt(20 + n);
        need(size > 0 && size <= file.length - 28 - n && b.getInt(24 + n) == 0x004E4942, "bloco binário inválido");
        need(Json.list(j, "extensionsRequired").isEmpty(), "extensão obrigatória não suportada");
        b.position(28 + n); b.limit(28 + n + size);
        data = b.slice().order(ByteOrder.LITTLE_ENDIAN);
        accessors = Json.list(j, "accessors"); views = Json.list(j, "bufferViews");

        List<Object> meshes = Json.list(j, "meshes"), materials = Json.list(j, "materials"), list = Json.list(j, "nodes");
        List<float[]> points = new ArrayList<>(), normals = new ArrayList<>();
        List<float[]> triangles = new ArrayList<>();
        int vertexCount = 0, indexCount = 0;
        nodes = new Node[list.size()];
        for (int i = 0; i < nodes.length; i++) {
            Map<String, Object> m = map(list.get(i));
            Node node = nodes[i] = new Node();
            node.name = Json.str(m, "name", "");
            need(!m.containsKey("matrix") && !m.containsKey("skin"), "nó não suportado");
            fill(node.rest, 0, 3, Json.list(m, "translation")); fill(node.rest, 3, 4, Json.list(m, "rotation")); fill(node.rest, 7, 3, Json.list(m, "scale"));
            if (!m.containsKey("mesh")) continue;
            for (Object o : Json.list(map(meshes.get(integer(m, "mesh"))), "primitives")) {
                Map<String, Object> prim = map(o), at = Json.map(prim, "attributes");
                need(Json.num(prim, "mode", 4) == 4, "só triângulos");
                float[] p = numbers(integer(at, "POSITION"), 3), q = numbers(integer(at, "NORMAL"), 3), t = numbers(integer(prim, "indices"), 1);
                need(p.length == q.length, "normais não batem com os vértices");
                Part part = material(prim.containsKey("material") ? map(materials.get(integer(prim, "material"))) : new LinkedHashMap<>());
                part.firstIndex = indexCount; part.indexCount = t.length;
                for (int k = 0; k < t.length; k++) { need(t[k] < p.length / 3, "índice fora da malha"); t[k] += vertexCount; }
                points.add(p); normals.add(q); triangles.add(t);
                vertexCount += p.length / 3; indexCount += t.length;
                need(vertexCount <= 65_535, "vértices demais");
                node.parts.add(part);
            }
        }
        for (int i = 0; i < nodes.length; i++) for (Object c : Json.list(map(list.get(i)), "children")) {
            int child = ((Number) c).intValue();
            need(child != i && nodes[child].parent < 0, "árvore de nós inválida");
            nodes[child].parent = i;
        }
        for (int i = 0; i < nodes.length; i++) { int up = i, hops = 0; while (up >= 0) { need(hops++ <= nodes.length, "árvore de nós com ciclo"); up = nodes[up].parent; } }

        vertices = new float[vertexCount * 6]; indices = new short[indexCount];
        int v = 0, x = 0;
        for (int m = 0; m < points.size(); m++) {
            float[] p = points.get(m), q = normals.get(m);
            for (int k = 0; k < p.length; k += 3) for (int c = 0; c < 6; c++) vertices[v++] = c < 3 ? p[k + c] : q[k + c - 3];
            for (float t : triangles.get(m)) indices[x++] = (short) (int) t;
        }

        for (Object o : Json.list(j, "animations")) {
            Map<String, Object> a = map(o);
            Clip clip = new Clip(Json.str(a, "name", ""));
            List<Object> samplers = Json.list(a, "samplers");
            for (Object c : Json.list(a, "channels")) {
                Map<String, Object> target = Json.map(map(c), "target"), s = map(samplers.get(integer(map(c), "sampler")));
                need("LINEAR".equals(Json.str(s, "interpolation", "LINEAR")), "interpolação não suportada");
                Track t = new Track();
                String path = Json.str(target, "path", "");
                t.node = integer(target, "node");
                need(t.node < nodes.length, "nó inexistente");
                t.at = path.equals("translation") ? 0 : path.equals("rotation") ? 3 : path.equals("scale") ? 7 : -1;
                need(t.at >= 0, "movimento não suportado");
                t.size = t.at == 3 ? 4 : 3;
                t.times = numbers(integer(s, "input"), 1); t.values = numbers(integer(s, "output"), t.size);
                need(t.times.length > 0 && t.values.length == t.times.length * t.size, "quadros não batem com os tempos");
                clip.seconds = Math.max(clip.seconds, t.times[t.times.length - 1]);
                clip.tracks.add(t);
            }
            clips.put(clip.name, clip);
        }
    }

    /** Frees the copy of the geometry kept in memory. */
    public void forget() { vertices = null; indices = null; }

    public int node(String name) { for (int i = 0; i < nodes.length; i++) if (nodes[i].name.equals(name)) return i; return -1; }

    /** Fills {@code out} (nodes × STRIDE) with the clip at a moment. Only one clip is ever read, so two faces cannot overlap. */
    public void pose(Clip clip, float seconds, float[] out) {
        for (int i = 0; i < nodes.length; i++) System.arraycopy(nodes[i].rest, 0, out, i * STRIDE, STRIDE);
        if (clip == null) return;
        for (Track t : clip.tracks) {
            int last = t.times.length - 1, k = 0;
            while (k < last - 1 && t.times[k + 1] <= seconds) k++;
            int next = Math.min(k + 1, last), to = t.node * STRIDE + t.at;
            float span = t.times[next] - t.times[k], f = span <= 0 ? 0 : Motion.clamp((seconds - t.times[k]) / span), sign = 1, sum = 0;
            if (t.at == 3) { for (int c = 0; c < 4; c++) sum += t.values[k * 4 + c] * t.values[next * 4 + c]; if (sum < 0) sign = -1; sum = 0; }
            for (int c = 0; c < t.size; c++) {
                float v = t.values[k * t.size + c] * (1 - f) + sign * t.values[next * t.size + c] * f;
                out[to + c] = v; sum += v * v;
            }
            if (t.at == 3 && sum > 0) for (int c = 0; c < 4; c++) out[to + c] /= (float) Math.sqrt(sum);
        }
    }

    /** Column-major world matrices (nodes × 16) of a pose; false in {@code visible} for what is shrunk to nothing, with its children. */
    public void world(float[] pose, float[] out, boolean[] visible) {
        boolean[] done = new boolean[nodes.length];
        for (int i = 0; i < nodes.length; i++) world(i, pose, out, visible, done);
    }

    private void world(int i, float[] pose, float[] out, boolean[] visible, boolean[] done) {
        if (done[i]) return;
        done[i] = true;
        int p = i * STRIDE, o = i * 16, up = nodes[i].parent;
        float x = pose[p + 3], y = pose[p + 4], z = pose[p + 5], w = pose[p + 6], a = pose[p + 7], b = pose[p + 8], c = pose[p + 9];
        float[] m = {(1 - 2 * (y * y + z * z)) * a, 2 * (x * y + z * w) * a, 2 * (x * z - y * w) * a, 0,
            2 * (x * y - z * w) * b, (1 - 2 * (x * x + z * z)) * b, 2 * (y * z + x * w) * b, 0,
            2 * (x * z + y * w) * c, 2 * (y * z - x * w) * c, (1 - 2 * (x * x + y * y)) * c, 0, pose[p], pose[p + 1], pose[p + 2], 1};
        visible[i] = Math.max(Math.abs(a), Math.max(Math.abs(b), Math.abs(c))) > 0.01f;
        if (up < 0) { System.arraycopy(m, 0, out, o, 16); return; }
        world(up, pose, out, visible, done);
        visible[i] &= visible[up];
        for (int col = 0; col < 4; col++) for (int row = 0; row < 4; row++) {
            float s = 0;
            for (int k = 0; k < 4; k++) s += out[up * 16 + k * 4 + row] * m[col * 4 + k];
            out[o + col * 4 + row] = s;
        }
    }

    private static Part material(Map<String, Object> m) {
        Part p = new Part();
        Map<String, Object> pbr = Json.map(m, "pbrMetallicRoughness"), ext = Json.map(m, "extensions"), coat = Json.map(ext, "KHR_materials_clearcoat");
        fill(p.base, 0, 4, Json.list(pbr, "baseColorFactor"));
        p.surface[0] = (float) Json.dbl(pbr, "metallicFactor", 1); p.surface[1] = (float) Json.dbl(pbr, "roughnessFactor", 1);
        p.surface[2] = (float) Json.dbl(coat, "clearcoatFactor", 0); p.surface[3] = (float) Json.dbl(coat, "clearcoatRoughnessFactor", 0);
        if (m.containsKey("emissiveFactor")) {
            fill(p.glow, 0, 3, Json.list(m, "emissiveFactor"));
            p.glow[3] = (float) Json.dbl(Json.map(ext, "KHR_materials_emissive_strength"), "emissiveStrength", 1);
        }
        return p;
    }

    private float[] numbers(int accessor, int width) {
        Map<String, Object> a = map(accessors.get(accessor)), v = map(views.get(integer(a, "bufferView")));
        String type = Json.str(a, "type", "");
        int count = integer(a, "count"), kind = integer(a, "componentType");
        need((type.equals("SCALAR") ? 1 : type.equals("VEC3") ? 3 : type.equals("VEC4") ? 4 : 0) == width, "tipo de dado inesperado");
        need(count <= MAX && !v.containsKey("byteStride") && !a.containsKey("sparse"), "dados fora do esperado");
        long at = Json.num(v, "byteOffset", 0) + Json.num(a, "byteOffset", 0), bytes = (long) count * width * (kind == 5123 ? 2 : 4);
        need(at >= 0 && at + bytes <= data.limit(), "dados além do fim do arquivo");
        float[] out = new float[count * width];
        for (int i = 0; i < out.length; i++) {
            if (kind == 5126) { out[i] = data.getFloat((int) at + i * 4); need(!Float.isNaN(out[i]) && !Float.isInfinite(out[i]), "número inválido"); }
            else if (kind == 5123) out[i] = data.getShort((int) at + i * 2) & 0xFFFF;
            else if (kind == 5125) out[i] = data.getInt((int) at + i * 4) & 0xFFFFFFFFL;
            else throw new IllegalArgumentException("formato de número não suportado");
        }
        return out;
    }

    private static void fill(float[] to, int at, int count, List<Object> from) {
        if (from.isEmpty()) return;
        need(from.size() == count, "lista de tamanho errado");
        for (int i = 0; i < count; i++) to[at + i] = ((Number) from.get(i)).floatValue();
    }

    private static int integer(Map<String, Object> m, String key) {
        long v = Json.num(m, key, -1);
        need(v >= 0 && v <= Integer.MAX_VALUE, "falta " + key);
        return (int) v;
    }

    @SuppressWarnings("unchecked") private static Map<String, Object> map(Object o) { return (Map<String, Object>) o; }

    private static void need(boolean ok, String why) { if (!ok) throw new IllegalArgumentException("modelo 3D inválido: " + why); }
}
