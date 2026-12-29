// Desenha o robô original (assets/elonext/robot.glb, com o shader do aplicativo) em quadros pequenos, para a cápsula do GHOST ONE.
// Uso: node tools/ghost/quadros.mjs <pasta de saída>...   Precisa só do Playwright. Os movimentos são os do modelo; nada é redesenhado.
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { createRequire } from 'node:module';
const { chromium } = createRequire(import.meta.url)('playwright');
const A = new URL('../../app/src/main/assets/elonext/', import.meta.url), out = process.argv.slice(2);
if (!out.length) throw new Error('diga a pasta de saída');
// Quadros por animação. As duas que têm som repetem o movimento em cinco alturas de voz: quem escolhe a altura é o nível medido.
export const SETS = { IDLE: [32, 1], LISTENING: [16, 5], THINKING: [48, 1], SPEAKING: [16, 5], EXECUTING: [32, 1], SUCCESS: [24, 1], WARNING: [27, 1], ERROR: [27, 1], SILENT: [32, 1] };
const b = await chromium.launch(), p = await b.newPage();
p.on('console', (m) => m.type() === 'log' && console.log(m.text())); p.on('pageerror', (e) => { throw e; });
const files = await p.evaluate(async ({ glb, vert, frag, SETS }) => {
  const SIDE = 96, BIG = 384, COLS = 8, HALF = 1.16, bin = Uint8Array.from(atob(glb), (c) => c.charCodeAt(0)).buffer, dv = new DataView(bin), n = dv.getUint32(12, true);
  const j = JSON.parse(new TextDecoder().decode(new Uint8Array(bin, 20, n))), base = 28 + n;
  const nums = (i) => { const a = j.accessors[i], o = base + (j.bufferViews[a.bufferView].byteOffset ?? 0) + (a.byteOffset ?? 0), c = a.count * { SCALAR: 1, VEC2: 2, VEC3: 3, VEC4: 4 }[a.type]; return a.componentType === 5126 ? new Float32Array(bin.slice(o, o + c * 4)) : new Uint16Array(bin.slice(o, o + c * 2)); };
  const cv = document.createElement('canvas'); cv.width = cv.height = BIG;
  const gl = cv.getContext('webgl2', { alpha: true, antialias: true, premultipliedAlpha: true, preserveDrawingBuffer: true }), pr = gl.createProgram();
  for (const [t, s] of [[gl.VERTEX_SHADER, vert], [gl.FRAGMENT_SHADER, frag]]) { const h = gl.createShader(t); gl.shaderSource(h, s); gl.compileShader(h); if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h)); gl.attachShader(pr, h); }
  gl.linkProgram(pr); gl.useProgram(pr); gl.enable(gl.DEPTH_TEST);
  const u = (k) => gl.getUniformLocation(pr, k), U = Object.fromEntries(['uModel', 'uNormal', 'uBase', 'uGlow', 'uSurface', 'uViewProj', 'uEye'].map((k) => [k, u(k)]));
  const eye = [-4.25, 0.85, 7.2], at = [0, -0.04, 0], sub = (a, b) => a.map((v, i) => v - b[i]), len = (a) => Math.hypot(...a), unit = (a) => a.map((v) => v / len(a)), cross = (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]], dot = (a, b) => a.reduce((s, v, i) => s + v * b[i], 0);
  const z = unit(sub(eye, at)), x = unit(cross([0, 1, 0], z)), y = cross(z, x), far = len(sub(eye, at)), k = 1 / HALF;
  gl.uniformMatrix4fv(U.uViewProj, false, [x[0] * k, y[0] * k, -z[0] / 3, 0, x[1] * k, y[1] * k, -z[1] / 3, 0, x[2] * k, y[2] * k, -z[2] / 3, 0, -dot(x, eye) * k, -dot(y, eye) * k, (dot(z, eye) - far) / 3, 1]);
  gl.uniform3fv(U.uEye, z);
  const parts = [], parent = j.nodes.map(() => -1); j.nodes.forEach((o, i) => (o.children ?? []).forEach((c) => { parent[c] = i; }));
  j.nodes.forEach((o, i) => { if (o.mesh === undefined) return; for (const q of j.meshes[o.mesh].primitives) {
    const vao = gl.createVertexArray(); gl.bindVertexArray(vao);
    [q.attributes.POSITION, q.attributes.NORMAL].forEach((a, l) => { gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer()); gl.bufferData(gl.ARRAY_BUFFER, nums(a), gl.STATIC_DRAW); gl.enableVertexAttribArray(l); gl.vertexAttribPointer(l, 3, gl.FLOAT, false, 0, 0); });
    const ix = nums(q.indices); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, gl.createBuffer()); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, ix, gl.STATIC_DRAW);
    const m = j.materials[q.material], r = m.pbrMetallicRoughness ?? {}, c = m.extensions?.KHR_materials_clearcoat ?? {};
    parts.push({ i, vao, count: ix.length, base: r.baseColorFactor ?? [1, 1, 1, 1], surf: [r.metallicFactor ?? 1, r.roughnessFactor ?? 1, c.clearcoatFactor ?? 0, c.clearcoatRoughnessFactor ?? 0], glow: m.emissiveFactor ? [...m.emissiveFactor, m.extensions?.KHR_materials_emissive_strength?.emissiveStrength ?? 1] : [0, 0, 0, 0] });
  } });
  const clip = (name) => { const a = j.animations.find((q) => q.name === name), tr = a.channels.map((c) => ({ node: c.target.node, path: c.target.path, t: nums(a.samplers[c.sampler].input), v: nums(a.samplers[c.sampler].output) })); return { tr, seconds: Math.max(...tr.map((q) => q.t.at(-1))) }; };
  const mul = (a, b) => { const o = new Float32Array(16); for (let c = 0; c < 4; c++) for (let r = 0; r < 4; r++) for (let q = 0; q < 4; q++) o[c * 4 + r] += a[q * 4 + r] * b[c * 4 + q]; return o; };
  const draw = (c, t, name, level) => {
    const P = j.nodes.map((o) => ({ translation: [...o.translation ?? [0, 0, 0]], rotation: [...o.rotation ?? [0, 0, 0, 1]], scale: [...o.scale ?? [1, 1, 1]] }));
    for (const q of c.tr) { const s = q.path === 'rotation' ? 4 : 3, last = q.t.length - 1; let i = 0; while (i < last - 1 && q.t[i + 1] <= t) i++; const e = Math.min(i + 1, last), d = q.t[e] - q.t[i], f = d <= 0 ? 0 : Math.min(1, Math.max(0, (t - q.t[i]) / d)); let g = 1;
      if (s === 4) { let w = 0; for (let h = 0; h < 4; h++) w += q.v[i * 4 + h] * q.v[e * 4 + h]; if (w < 0) g = -1; }
      let v = Array.from({ length: s }, (_, h) => q.v[i * s + h] * (1 - f) + g * q.v[e * s + h] * f); if (s === 4) v = unit(v); P[q.node][q.path] = v; }
    // Barras da voz: a mesma conta do Robot3D, com as do meio um pouco mais altas.
    const bars = j.nodes.map((o, i) => [o.name, i]).filter(([s]) => new RegExp(name === 'LISTENING' ? '^Listen_' : name === 'SPEAKING' ? '^Speak_' : '^$').test(s ?? ''));
    bars.forEach(([, i], h) => { P[i].scale[1] *= 0.22 + 0.98 * level * (1 - 0.12 * Math.abs(h - (bars.length - 1) / 2)); });
    const W = [], seen = []; const world = (i) => { if (W[i]) return; const { translation: T, rotation: [a, b, c2, w], scale: S } = P[i];
      const m = new Float32Array([(1 - 2 * (b * b + c2 * c2)) * S[0], 2 * (a * b + c2 * w) * S[0], 2 * (a * c2 - b * w) * S[0], 0, 2 * (a * b - c2 * w) * S[1], (1 - 2 * (a * a + c2 * c2)) * S[1], 2 * (b * c2 + a * w) * S[1], 0, 2 * (a * c2 + b * w) * S[2], 2 * (b * c2 - a * w) * S[2], (1 - 2 * (a * a + b * b)) * S[2], 0, ...T, 1]), up = parent[i];
      seen[i] = Math.max(...S.map(Math.abs)) > 0.01; if (up >= 0) { world(up); W[i] = mul(W[up], m); seen[i] &&= seen[up]; } else W[i] = m; };
    gl.viewport(0, 0, BIG, BIG); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
    for (const q of parts) { world(q.i); if (!seen[q.i]) continue; const m = W[q.i], nm = []; for (let c3 = 0; c3 < 3; c3++) { const v = m.slice(c3 * 4, c3 * 4 + 3), s = Math.max(1e-8, dot([...v], [...v])); nm.push(v[0] / s, v[1] / s, v[2] / s); }
      gl.uniformMatrix4fv(U.uModel, false, m); gl.uniformMatrix3fv(U.uNormal, false, nm); gl.uniform4fv(U.uBase, q.base); gl.uniform4fv(U.uGlow, q.glow); gl.uniform4fv(U.uSurface, q.surf); gl.bindVertexArray(q.vao); gl.drawElements(gl.TRIANGLES, q.count, gl.UNSIGNED_SHORT, 0); }
  };
  const res = {};
  for (const [name, [frames, levels]] of Object.entries(SETS)) {
    const c = clip(name), all = frames * levels, sheet = document.createElement('canvas'), loop = !['SUCCESS', 'WARNING', 'ERROR'].includes(name); sheet.width = COLS * SIDE; sheet.height = Math.ceil(all / COLS) * SIDE;
    const g = sheet.getContext('2d'); g.imageSmoothingQuality = 'high';
    for (let i = 0; i < all; i++) { const f = i % frames; draw(c, c.seconds * f / (loop ? frames : frames - 1), name, Math.floor(i / frames) / Math.max(1, levels - 1)); g.drawImage(cv, (i % COLS) * SIDE, Math.floor(i / COLS) * SIDE, SIDE, SIDE); }
    const blob = await new Promise((r) => sheet.toBlob(r, 'image/webp', 0.86)), buf = new Uint8Array(await blob.arrayBuffer()); let s = ''; for (const v of buf) s += String.fromCharCode(v);
    res['ghost_' + name.toLowerCase() + '.webp'] = btoa(s); console.log(name, all, 'quadros', c.seconds.toFixed(2), 's', buf.length, 'bytes');
  }
  return res;
}, { glb: readFileSync(new URL('robot.glb', A)).toString('base64'), vert: readFileSync(new URL('robot.vert', A), 'utf8'), frag: readFileSync(new URL('robot.frag', A), 'utf8'), SETS });
await b.close();
for (const d of out) { mkdirSync(d, { recursive: true }); for (const [f, v] of Object.entries(files)) writeFileSync(`${d}/${f}`, Buffer.from(v, 'base64')); }
