// Central NEXUS de verdade (código do repositório dela), num servidor local; rede externa simulada. Uso: docs/app/NEXUS.md.
import http from 'node:http';
import { Nexus, wiki, empty } from './apps/api/test/harness.ts';
const n = await Nexus.start();
n.net = (url) => url.hostname.endsWith('wikipedia.org') ? (/zelandir/i.test(decodeURIComponent(url.search)) ? wiki('Ponte Zelandir', 'A ponte Zelandir é uma ponte pênsil da cidade de Zelandir, aberta em 1932 depois de seis anos de obras.') : empty) : undefined;
let slow = 0, down = false; const log = [];
http.createServer(async (q, r) => {
  let b = ''; for await (const c of q) b += c;
  if (q.url === '/_ctl') { const c = JSON.parse(b); slow = c.slow ?? slow; down = c.down ?? down; if (c.sql) { r.end(JSON.stringify(await n.sql(c.sql))); return; } r.end(JSON.stringify(log.splice(0))); return; }
  log.push({ m: q.method, u: q.url, b, h: q.headers }); if (down) { r.statusCode = 503; r.end('{}'); return; }
  if (slow) await new Promise((ok) => setTimeout(ok, slow));
  const h = { ...q.headers, 'cf-connecting-ip': `10.0.${Math.floor(Math.random() * 250)}.1` }; delete h.host; delete h.connection; delete h['content-length'];
  const a = await n.call(q.method, q.url, b || undefined, { headers: h });
  r.statusCode = a.status; for (const [k, v] of a.headers) if (!/length|encoding|transfer/.test(k)) r.setHeader(k, v); r.end(a.text);
}).listen(8787, '127.0.0.1', () => console.log('pronta'));
