// DPDFNet (Ceva, Apache 2.0) -> app/src/main/assets/dpdfnet.q8: большие матрицы сжаты до 8 бит, модель меньше читает память.
// node tools/quantize-dpdfnet.js baseline.tflite app/src/main/assets/dpdfnet.q8 20
const fs=require('fs');const [src,dst,minK]=process.argv.slice(2);let b=fs.readFileSync(src);const u32=p=>b.readUInt32LE(p),i32=p=>b.readInt32LE(p),u16=p=>b.readUInt16LE(p);const fld=(t,i)=>{const v=t-i32(t);return 4+2*i<u16(v)?u16(v+4+2*i):0};const ref=(t,i)=>{const f=fld(t,i);return f?t+f+u32(t+f):0};const slots=p=>Array.from({length:u32(p)},(_,k)=>p+4+4*k);const at=s=>s+u32(s);const ints=p=>p?Array.from({length:u32(p)},(_,k)=>i32(p+4+4*k)):[];
const m=u32(0),codes=slots(ref(m,1)).map(at).map(t=>{const f=fld(t,3),g=fld(t,0);return Math.max(f?i32(t+f):0,g?b.readInt8(t+g):0)});const sg=at(slots(ref(m,2))[0]);const tens=slots(ref(sg,0)),bufVec=ref(m,4),bufs=slots(bufVec);const use={};for(const o of slots(ref(sg,3)).map(at)){const f=fld(o,0),c=codes[f?u32(o+f):0];ints(ref(o,1)).forEach((t,k)=>(use[t]??=[]).push([c,k]))}
const parts=[];let len=b.length;const put=x=>{while(len%16){parts.push(Buffer.alloc(1));len++}const p=len;parts.push(x);len+=x.length;return p};const patch=[];
const shared={};for(const t of tens.keys()){const T=at(tens[t]),f=fld(T,2);const k=f?u32(T+f):0;shared[k]=(shared[k]||0)+1}
let n=0,saved=0,worst=-99;
for(const [t,us] of Object.entries(use)){if(!us.every(([c,k])=>c===9&&k===1))continue;const T=at(tens[t]);if(fld(T,1)&&b[T+fld(T,1)]!==0)continue;const shape=ints(ref(T,0));const bi=u32(T+fld(T,2));const B=at(bufs[bi]);const d=ref(B,0);if(!d)continue;const cnt=u32(d)/4;if(shape.length!==2||cnt<(+minK||1)*1000)continue;if(shared[bi]!==1)throw 'общий буфер';
 let mx=0;const w=new Float32Array(cnt);for(let i=0;i<cnt;i++){w[i]=b.readFloatLE(d+4+4*i);mx=Math.max(mx,Math.abs(w[i]))}const s=Math.fround(mx/127);const q=Buffer.alloc(4+cnt+(4-cnt%4)%4);q.writeUInt32LE(cnt,0);let e=0,p=0;for(let i=0;i<cnt;i++){const v=Math.max(-127,Math.min(127,Math.round(w[i]/s)));q.writeInt8(v,4+i);e+=(v*s-w[i])**2;p+=w[i]**2}worst=Math.max(worst,10*Math.log10(e/p));
 b.fill(0,d+4,d+4+4*cnt);
 // новая таблица Buffer: смещение данных вперёд
 const bt=Buffer.alloc(12);/* vtable: 6 байт */bt.writeUInt16LE(6,0);bt.writeUInt16LE(8,2);bt.writeUInt16LE(4,4);/* выравнивание */const btp=put(Buffer.concat([bt.subarray(0,6),Buffer.alloc(2),Buffer.alloc(8)]));const tb=btp+8;
 const qp=put(Buffer.concat([Buffer.alloc(12),q]))+12; // данные выровнены по 16
 patch.push([tb,'i',tb-btp],[tb+4,'u',qp-(tb+4)],[bufs[bi],'u',tb-bufs[bi]]);
 // новая таблица Tensor: shape, type, buffer, name, quantization
 const nameP=ref(T,3),name=nameP?b.subarray(nameP,nameP+4+u32(nameP)+1):Buffer.alloc(5);const vt=Buffer.alloc(14);vt.writeUInt16LE(14,0);vt.writeUInt16LE(24,2);vt.writeUInt16LE(4,4);vt.writeUInt16LE(20,6);vt.writeUInt16LE(8,8);vt.writeUInt16LE(12,10);vt.writeUInt16LE(16,12);
 const vp=put(vt),tt=put(Buffer.alloc(24));const sh=Buffer.alloc(4+4*shape.length);sh.writeUInt32LE(shape.length,0);shape.forEach((v,k)=>sh.writeInt32LE(v,4+4*k));const sp=put(sh),np=put(Buffer.from(name));
 // QuantizationParameters: scale(2), zero_point(3)
 const qv=Buffer.alloc(12);qv.writeUInt16LE(12,0);qv.writeUInt16LE(12,2);qv.writeUInt16LE(4,8);qv.writeUInt16LE(8,10);const qvp=put(qv),qt=put(Buffer.alloc(12));const sv=Buffer.alloc(8);sv.writeUInt32LE(1,0);sv.writeFloatLE(s,4);const svp=put(sv);const zv=Buffer.alloc(16);zv.writeUInt32LE(1,4);const zvp=put(zv)+4;
 patch.push([tt,'i',tt-vp],[tt+4,'u',sp-(tt+4)],[tt+8,'n',bi],[tt+12,'u',np-(tt+12)],[tt+16,'u',qt-(tt+16)],[tt+20,'b',9],[qt,'i',qt-qvp],[qt+4,'u',svp-(qt+4)],[qt+8,'u',zvp-(qt+8)],[tens[t],'u',tt-tens[t]]);n++;saved+=cnt*3}
b=Buffer.concat([b,...parts]);for(const [p,k,v] of patch){if(k==='i')b.writeInt32LE(v,p);else if(k==='b')b[p]=v;else b.writeUInt32LE(v,p)}fs.writeFileSync(dst,b);console.log('сжато матриц',n,'читаем меньше на',(saved/1e6).toFixed(1),'МБ за кадр, худшая ошибка',worst.toFixed(0),'дБ, файл',b.length,'в сжатом виде',require('zlib').deflateRawSync(b).length);
