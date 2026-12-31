// Готовит веса GTCRN для Gtcrn.kt: node tools/gtcrn.js gtcrn_simple.onnx app/src/main/assets/gtcrn.bin
// Нормализации вложены в свёртки, транспонированные свёртки развёрнуты в обычные, порядок строк как в Gtcrn.kt.
const fs = require('fs');

// --- минимальный разбор ONNX (protobuf) ---
function fields(b) {
  let p = 0; const out = [];
  const varint = () => { let r = 0n, s = 0n, x; do { x = b[p++]; r |= BigInt(x & 127) << s; s += 7n; } while (x & 128); return r; };
  while (p < b.length) {
    const t = Number(varint()), w = t & 7; let d;
    if (w === 0) d = varint();
    else { const n = w === 2 ? Number(varint()) : w === 1 ? 8 : 4; d = b.subarray(p, p + n); p += n; }
    out.push([t >> 3, d, w]);
  }
  return out;
}
const str = d => Buffer.from(d).toString('utf8');
function tensor(b) {
  const t = { dims: [] };
  for (const [f, d, w] of fields(b)) {
    if (f === 1) { if (w === 0) t.dims.push(Number(d)); else for (let p = 0; p < d.length;) { let x = 0, s = 0, c; do { c = d[p++]; x |= (c & 127) << s; s += 7; } while (c & 128); t.dims.push(x); } }
    else if (f === 2) t.type = Number(d); else if (f === 8) t.name = str(d); else if (f === 9) t.raw = Buffer.from(d);
  }
  if (t.type === 1 && t.raw) t.data = Float32Array.from({ length: t.raw.length / 4 }, (_, i) => t.raw.readFloatLE(4 * i));
  return t;
}
const init = {}, nodes = [];
for (const [f, d] of fields(fs.readFileSync(process.argv[2]))) if (f === 7) for (const [k, x] of fields(d)) {
  if (k === 5) { const t = tensor(x); init[t.name] = t; }
  if (k === 1) {
    const n = { in: [], out: [] };
    for (const [j, y] of fields(x)) { if (j === 1) n.in.push(str(y)); if (j === 2) n.out.push(str(y)); if (j === 4) n.op = str(y); }
    nodes.push(n);
  }
}
const W = (n, i) => init[n.in[i]].data;
const of = op => { const list = nodes.filter(n => n.op === op); return () => list.shift(); };
const has = (op, dims) => { const l = nodes.filter(n => n.op === op && n.in.some(x => init[x] && init[x].dims.join() === dims)); return () => { const n = l.shift(); return init[n.in.find(x => init[x])].data; }; };

const conv = of('Conv'), deconv = of('ConvTranspose'), norm = of('BatchNormalization'), prelu = of('PRelu'), gru = of('GRU'), matmul = of('MatMul');
const lnW = has('Mul', '33,16'), lnB = has('Add', '33,16');
const out = [];
const put = (n, f) => { for (let i = 0; i < n; i++) { const v = f(i); if (!Number.isFinite(v)) throw new Error('нет веса ' + out.length); out.push(v); } };
const all = a => put(a.length, i => a[i]);
const slope = () => all(W(prelu(), 1));
/** Транспонированная свёртка с нормализацией: вес выхода o от входа i с номером отвода k, смещение выхода o. */
function folded(groups) {
  const n = deconv(), bn = norm(), w = W(n, 1), b = W(n, 2), [ci, co] = init[n.in[1]].dims, taps = w.length / ci / co;
  const [g, beta, mean, vari] = [1, 2, 3, 4].map(i => W(bn, i));
  const scale = o => g[o] / Math.sqrt(vari[o] + 1e-5);
  return { taps, w: (o, i, k) => w[((i + (groups > 1 ? Math.floor(o / co) * (ci / groups) : 0)) * co + o % co) * taps + k] * scale(o), b: o => (b[o] - mean[o]) * scale(o) + beta[o] };
}
/** Полносвязный слой: в файле строка на каждый выход. */
function dense(bias = true) {
  const n = matmul(), [ci, co] = init[n.in[1]].dims, w = W(n, 1);
  put(co * ci, i => w[(i % ci) * co + Math.floor(i / ci)]);
  if (bias) { const a = nodes.find(x => x.op === 'Add' && x.in.includes(n.out[0])); all(init[a.in.find(x => init[x])].data); }
}
function gruWeights() { const n = gru(); all(W(n, 1)); all(W(n, 2)); all(W(n, 3)); }
function attention() { gruWeights(); dense(); }

dense(false); // полосы слуха: 192 частоты -> 64
{ // первая свёртка: соседние частоты (3) и окно (5) сведены в одно окно из 7 отводов
  const n = conv(), w = W(n, 1), at = (o, c, k, j) => w[(o * 9 + c * 3 + k) * 5 + j];
  put(16 * 3 * 7, i => { const t = i % 7, c = Math.floor(i / 7) % 3, o = Math.floor(i / 21); let s = 0; for (let k = 0; k < 3; k++) { const j = t - k; if (j >= 0 && j < 5) s += at(o, c, k, j); } return s; });
  put(16 * 3, i => at(Math.floor(i / 3), i % 3, 2, 1)); // лишнее на нижнем краю
  put(16 * 3, i => at(Math.floor(i / 3), i % 3, 0, 3)); // и на верхнем
  all(W(n, 2)); slope();
}
{ const n = conv(); all(W(n, 1)); all(W(n, 2)); slope(); }
for (let b = 0; b < 3; b++) {
  for (let i = 0; i < 3; i++) { const n = conv(); all(W(n, 1)); all(W(n, 2)); if (i < 2) slope(); }
  attention();
}
for (let d = 0; d < 2; d++) for (let part = 0; part < 2; part++) {
  gruWeights(); gruWeights(); dense();
  for (const ln of [lnW(), lnB()]) put(16 * 33, i => ln[(i % 33) * 16 + Math.floor(i / 33)]);
}
for (let b = 0; b < 3; b++) {
  let c = folded(1); put(16 * 24, i => c.w(Math.floor(i / 24), i % 24, 0)); put(16, c.b); slope();
  c = folded(16); put(16 * 9, i => c.w(Math.floor(i / 9), 0, 8 - i % 9)); put(16, c.b); slope();
  c = folded(1); put(8 * 16, i => c.w(Math.floor(i / 16), i % 16, 0)); put(8, c.b);
  attention();
}
{ let c = folded(2); put(16 * 8 * 5, i => c.w(Math.floor(i / 40), Math.floor(i / 5) % 8, i % 5)); put(16, c.b); slope(); }
{ const c = folded(1); put(2 * 16 * 5, i => c.w(Math.floor(i / 80), Math.floor(i / 5) % 16, i % 5)); put(2, c.b); }
dense(false); // полосы слуха обратно: 64 -> 192
const left = [conv, deconv, norm, prelu, gru, matmul].map(f => f()).filter(Boolean);
if (left.length) throw new Error('не разобраны узлы: ' + left.map(n => n.op));
fs.writeFileSync(process.argv[3], Buffer.from(Float32Array.from(out).buffer));
console.log(out.length, 'весов');
