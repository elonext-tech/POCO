package tech.elonext.ai.design;

/**
 * Reference renderer of the neural planet, in plain Java. The Android GPU shader (PlanetShader in the app) is a
 * line-by-line port of {@link #shade}, so this class is the specification of the look and is what the host tests
 * and the performance measurement exercise. The app also uses it directly for still frames (Eco, memory pressure,
 * heat) and when OpenGL ES 3 is not available, so the planet needs no GPU, no network and no asset files.
 * <p>Look ("Titanium Edition"): an obsidian sphere with delicate mineral variation (three octaves of 3D value
 * noise, so there is no seam), thin emerald veins that emit light with the engine's energy, a physically based
 * dielectric surface (GGX distribution, Smith geometry, Schlick Fresnel, F0 = 0.04) lit by one key light and one
 * emerald rim light plus a studio softbox reflection, a thin orbital ring that passes in front of and behind the
 * sphere, a restrained halo, ACES tone mapping applied once, then sRGB. There is no mesh: each pixel intersects
 * the sphere and the ring analytically, which is the cheapest "geometry" there is.</p>
 */
public final class PlanetRaster {
    /** Length of the indeterminate arc, as a fraction of the ring. */
    static final float SWEEP_LEN = 0.18f;
    /** Sphere and ring sizes in view units (the view's half-size is 1). */
    static final float R = 0.60f, RING = 0.885f, RING_W = 0.0065f, TILT = 0.40f;
    static final float MX = -0.21f, MY = 0.915f, MZ = 0.345f;     // ring plane normal, normalized below
    static final float M_LEN = (float) Math.sqrt(MX * MX + MY * MY + MZ * MZ);

    private PlanetRaster() {}

    /** Extra parameters that do not change frame to frame. */
    public static final class Look {
        public final int background; public final int octaves;
        public Look(int background, int octaves) { this.background = background; this.octaves = Math.max(1, Math.min(3, octaves)); }
    }

    /** Renders w×h opaque ARGB pixels (row-major, top row first). */
    public static void render(int[] out, int w, int h, PlanetMotion.Frame f, Look look) {
        int size = Math.min(w, h);
        float px = 2f / size;                         // one pixel in view units, for anti-aliasing
        float[] rgb = new float[3];
        for (int y = 0; y < h; y++) {
            float v = (h / 2f - y - 0.5f) * px;
            for (int x = 0; x < w; x++) {
                float u = (x + 0.5f - w / 2f) * px;
                shade(u, v, px, f, look, rgb);
                out[y * w + x] = 0xFF000000 | (to8(rgb[0]) << 16) | (to8(rgb[1]) << 8) | to8(rgb[2]);
            }
        }
    }

    private static int to8(float c) { int i = Math.round(c * 255f); return i < 0 ? 0 : i > 255 ? 255 : i; }

    /** Final sRGB color (0..1) of one view point. */
    public static void shade(float u, float v, float px, PlanetMotion.Frame f, Look look, float[] out) {
        float bgR = lin((look.background >> 16) & 0xFF), bgG = lin((look.background >> 8) & 0xFF), bgB = lin(look.background & 0xFF);
        // Emission color: emerald, turning to discreet amber on error.
        float eR = mixf(lin(0x55), lin(0xE3), f.amber), eG = mixf(lin(0xD6), lin(0xA6), f.amber), eB = mixf(lin(0xA2), lin(0x4B), f.amber);
        float energy = f.energy, pulse = f.pulse;
        // The planet is a premultiplied layer (radiance pr/pg/pb, coverage pa) tone-mapped on its own and composited
        // over the page background in linear light, so pixels it does not cover are exactly the page color.
        float pr = 0, pg = 0, pb = 0, pa = 0;

        float d2 = u * u + v * v, d = (float) Math.sqrt(d2);
        // Halo: restrained, only outside the sphere, grows with energy and pulse.
        float halo = d > R ? (float) Math.exp(-(d - R) * 20f) * (0.012f + 0.05f * energy + 0.10f * pulse) : 0f;

        float cover = clamp((R - d) / px + 0.5f);
        float sphereZ = -10f;
        if (cover > 0f) {
            float z = (float) Math.sqrt(Math.max(0f, R * R - d2));
            sphereZ = z;
            float nx = u / R, ny = v / R, nz = z / R;
            // Texture space: undo the axial tilt, then spin around the planet's own axis.
            float ct = (float) Math.cos(TILT), st = (float) Math.sin(TILT);
            float tx = nx * ct + ny * st, ty = -nx * st + ny * ct, tz = nz;
            float a = (float) Math.toRadians(f.rotationDeg), ca = (float) Math.cos(a), sa = (float) Math.sin(a);
            float px3 = tx * ca + tz * sa, py3 = ty, pz3 = -tx * sa + tz * ca;
            float m1 = noise(px3 * 3f, py3 * 3f, pz3 * 3f);
            float m2 = look.octaves > 1 ? noise(px3 * 7f + 11f, py3 * 7f, pz3 * 7f) : 0.5f;
            float m3 = look.octaves > 2 ? noise(px3 * 15f, py3 * 15f + 5f, pz3 * 15f) : 0.5f;
            float mineral = 0.5f * m1 + 0.3f * m2 + 0.2f * m3;
            float ridge = 1f - Math.abs(2f * noise(px3 * 4.5f + 3f, py3 * 4.5f, pz3 * 4.5f - 7f) - 1f);
            float vein = smooth(0.972f, 0.996f, ridge) * smooth(0.35f, 0.65f, m1);   // thin, and only in some regions

            float base = 0.35f + 1.3f * mineral * mineral;
            float alR = 0.010f * base, alG = 0.012f * base, alB = 0.015f * base;
            float rough = 0.26f + 0.26f * mineral;
            float nDotV = Math.max(nz, 1e-3f);
            float lr = 0, lg = 0, lb = 0;
            // Key light, neutral white, upper left.
            float[] k = brdf(nx, ny, nz, -0.55f, 0.65f, 0.52f, rough, nDotV);
            lr += (alR * k[0] + k[1]) * 3.2f; lg += (alG * k[0] + k[1]) * 3.1f; lb += (alB * k[0] + k[1]) * 3.0f;
            // Rim light, emerald, from behind on the right.
            float[] rm = brdf(nx, ny, nz, 0.72f, -0.18f, -0.25f, rough, nDotV);
            lr += (alR * rm[0] + rm[1]) * 0.25f; lg += (alG * rm[0] + rm[1]) * 0.75f; lb += (alB * rm[0] + rm[1]) * 0.55f;
            // Studio softbox reflection (environment), weighted by Fresnel and smoothness.
            float ry = 2f * nz * ny;                               // reflect(-V, n).y with V = (0,0,1)
            float env = 0.015f + 0.9f * smooth(0.45f, 0.95f, ry);
            float fr = 0.04f + 0.96f * pow5(1f - nDotV);
            float envW = fr * (1f - rough);
            lr += env * envW; lg += env * envW; lb += env * envW * 1.02f;
            // Emission: thin veins and a soft fresnel rim, both driven by the engine's energy.
            float glow = vein * (0.15f + energy * energy) * (1f + 1.6f * pulse) * 1.3f + (float) Math.pow(1f - nDotV, 4) * energy * 0.12f;
            lr += eR * glow; lg += eG * glow; lb += eB * glow;
            pr = lr * cover; pg = lg * cover; pb = lb * cover; pa = cover;
        }

        // Orbital ring: intersect the view ray with the ring plane (orthographic camera).
        float mx = MX / M_LEN, my = MY / M_LEN, mz = MZ / M_LEN;
        float rz = -(mx * u + my * v) / mz;
        if (rz > sphereZ) {                                       // in front of the sphere, or the sphere is not hit
            float rr = (float) Math.sqrt(u * u + v * v + rz * rz);
            // Basis on the ring plane to know the angle of this point (for waves and progress).
            float e1x = my, e1y = -mx, e1z = 0f;                      // m × z
            float e1l = (float) Math.sqrt(e1x * e1x + e1y * e1y);
            e1x /= e1l; e1y /= e1l;
            float e2x = my * e1z - mz * e1y, e2y = mz * e1x - mx * e1z, e2z = mx * e1y - my * e1x;   // m × e1
            float ang = (float) Math.atan2(u * e2x + v * e2y + rz * e2z, u * e1x + v * e1y);
            float ripple = f.wave * 0.018f * (float) Math.sin(ang * 6f + Math.toRadians(f.rotationDeg * 4f));
            float dist = Math.abs(rr - (RING + ripple));
            float ringPx = px / Math.max(0.25f, Math.abs(mz));       // the ring is foreshortened: widen the AA band
            float ring = clamp((RING_W - dist) / ringPx + 0.5f);
            if (ring > 0f) {
                float phase = (float) ((ang / (2 * Math.PI) + 0.25 + 1.0) % 1.0);   // 0 at the top, clockwise
                boolean done = f.progress >= 0 && phase <= f.progress;
                if (f.sweep >= 0 && (f.sweep - phase + 1f) % 1f < SWEEP_LEN) done = true;   // indeterminate arc, no percentage
                float ti = 0.10f + 0.05f * energy;                     // titanium
                float rR = ti + eR * (done ? 1.4f : 0.18f * energy), rG = ti + eG * (done ? 1.4f : 0.18f * energy), rB = ti * 1.05f + eB * (done ? 1.4f : 0.18f * energy);
                pr = pr * (1 - ring) + rR * ring; pg = pg * (1 - ring) + rG * ring; pb = pb * (1 - ring) + rB * ring; pa = pa * (1 - ring) + ring;
            }
        }
        float tr = pa > 0 ? aces(pr / pa) * pa : 0f, tg = pa > 0 ? aces(pg / pa) * pa : 0f, tb = pa > 0 ? aces(pb / pa) * pa : 0f;
        float free = 1f - pa;
        out[0] = srgb(clamp(bgR * free + tr + eR * halo * free));
        out[1] = srgb(clamp(bgG * free + tg + eG * halo * free));
        out[2] = srgb(clamp(bgB * free + tb + eB * halo * free));
    }

    /** Returns {diffuse factor (NdotL·(1−F)/π·π), specular radiance factor} for one directional light. */
    private static float[] brdf(float nx, float ny, float nz, float lx, float ly, float lz, float rough, float nDotV) {
        float ll = (float) Math.sqrt(lx * lx + ly * ly + lz * lz);
        lx /= ll; ly /= ll; lz /= ll;
        float nDotL = nx * lx + ny * ly + nz * lz;
        if (nDotL <= 0f) return new float[] {0f, 0f};
        float hx = lx, hy = ly, hz = lz + 1f, hl = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
        hx /= hl; hy /= hl; hz /= hl;
        float nDotH = Math.max(0f, nx * hx + ny * hy + nz * hz), vDotH = Math.max(0f, hz);
        float a = rough * rough, a2 = a * a;
        float dd = nDotH * nDotH * (a2 - 1f) + 1f;
        float dist = a2 / (float) (Math.PI * dd * dd);
        float kk = (rough + 1f) * (rough + 1f) / 8f;
        float g = nDotV / (nDotV * (1f - kk) + kk) * nDotL / (nDotL * (1f - kk) + kk);
        float fr = 0.04f + 0.96f * pow5(1f - vDotH);
        float spec = dist * g * fr / (4f * nDotV * nDotL) * nDotL;
        return new float[] {nDotL * (1f - fr), spec};
    }

    /** 3D value noise in 0..1 with an integer hash (the shader uses the same uint arithmetic). */
    static float noise(float x, float y, float z) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        float fx = x - ix, fy = y - iy, fz = z - iz;
        fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy); fz = fz * fz * (3 - 2 * fz);
        float a = mixf(hash(ix, iy, iz), hash(ix + 1, iy, iz), fx), b = mixf(hash(ix, iy + 1, iz), hash(ix + 1, iy + 1, iz), fx);
        float c = mixf(hash(ix, iy, iz + 1), hash(ix + 1, iy, iz + 1), fx), e = mixf(hash(ix, iy + 1, iz + 1), hash(ix + 1, iy + 1, iz + 1), fx);
        return mixf(mixf(a, b, fy), mixf(c, e, fy), fz);
    }

    static float hash(int x, int y, int z) {
        int h = x * 374761393 + y * 668265263 + z * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / 16777215f;
    }

    static float aces(float x) { x = Math.max(0f, x); return clamp(x * (2.51f * x + 0.03f) / (x * (2.43f * x + 0.59f) + 0.14f)); }
    static float srgb(float c) { return c <= 0.0031308f ? 12.92f * c : 1.055f * (float) Math.pow(c, 1 / 2.4) - 0.055f; }
    static float lin(int c8) { float s = c8 / 255f; return s <= 0.04045f ? s / 12.92f : (float) Math.pow((s + 0.055f) / 1.055f, 2.4); }
    static float pow5(float x) { float x2 = x * x; return x2 * x2 * x; }
    static float clamp(float x) { return x < 0 ? 0 : x > 1 ? 1 : x; }
    static float mixf(float a, float b, float t) { return a + (b - a) * t; }
    static float smooth(float e0, float e1, float x) { float t = clamp((x - e0) / (e1 - e0)); return t * t * (3 - 2 * t); }
}
