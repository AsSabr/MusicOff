// node analyze.js <имя>: сравнивает выходной звук ТВ с исходной дорожкой по участкам
const fs=require('fs'),path=require('path');const d=__dirname,n=process.argv[2];
const seg=JSON.parse(fs.readFileSync(path.join(d,'audio/segments.json')));
const mono=(b,o)=>{const m=Math.floor((b.length-o)/4),x=new Float32Array(m);for(let i=0;i<m;i++)x[i]=(b.readInt16LE(o+4*i)+b.readInt16LE(o+4*i+2))/65536;return x};
const src=mono(fs.readFileSync(path.join(d,'audio/test.wav')),44),raw=(()=>{const f=path.join(d,'out',n+'.raw');return fs.existsSync(f)?mono(fs.readFileSync(f),0):null})();
const RS=48000,RR=+(process.argv[3]||48000);if(raw){
const env=(x,r)=>{const w=Math.round(r*.02),o=[];for(let i=0;i+w<=x.length;i+=w){let s=0;for(let j=0;j<w;j++)s+=x[i+j]**2;o.push(Math.sqrt(s/w))}return o};
const a=env(src,RS),b=env(raw,RR);
// сдвиг ищем по первым 8 с (речь, её не должны трогать)
let best=-1,lag=0;for(let L=0;L<Math.min(500,b.length-400);L++){let s=0,nb=1e-9;for(let i=0;i<400;i++){s+=a[i]*b[i+L];nb+=b[i+L]**2}const c=s/Math.sqrt(nb);if(c>best){best=c;lag=L}}
let na=0;for(let i=0;i<400;i++)na+=a[i]**2;
console.log(`сдвиг ${(lag*.02).toFixed(2)} с, сходство речи ${(best/Math.sqrt(na)).toFixed(3)}`);
const db=v=>v<1e-5?-100:20*Math.log10(v);
const pw=(e,i,j)=>{let s=0,k=0;for(let x=i;x<j&&x<e.length;x++){s+=e[x]**2;k++}return k?Math.sqrt(s/k):NaN};
for(const s of seg){const i=s.from*50,j=s.to*50;let line='';for(let q=i;q<j;q+=25){const x=db(pw(b,q+lag,q+lag+25))-db(pw(a,q,q+25));line+=(pw(a,q,q+25)<1e-4?'  . ':String(Math.round(Math.max(-99,x))).padStart(4))}
 console.log(`${s.name.padEnd(8)}${String(s.from).padStart(3)}-${s.to}с  исх ${db(pw(a,i,j)).toFixed(0)} дБ, вых ${db(pw(b,i+lag,j+lag)).toFixed(0)} дБ | разница по 0,5 с: ${line}`)}
}
const log=fs.readFileSync(path.join(d,'out',n+'.log'),'utf8').split('\n');const st=log.find(l=>l.includes('START'));const t0=st?parseFloat(st):0;
const acc={};for(const l of log){const m=l.match(/^\s*([\d.]+).*NoMusicDet: (\w+) music=([\d.]+) speech=([\d.]+).*? top=(.*?) level.*infer=(\d+)/);if(!m)continue;const t=m[1]-t0;const s=seg.find(s=>t>=s.from+1.2&&t<s.to);if(!s)continue;const k=s.from+' '+s.name;(acc[k]??=[]).push(m)}
for(const k in acc){const v=acc[k],c={},tp={};let mu=0,sp=0,mx=0,mn=9,inf=0;for(const m of v){c[m[2]]=(c[m[2]]||0)+1;tp[m[5]]=(tp[m[5]]||0)+1;mu+=+m[3];sp+=+m[4];mx=Math.max(mx,m[3]);mn=Math.min(mn,m[3]);inf+=+m[6]}
 console.log(k.padEnd(12),JSON.stringify(c),`music ср ${(mu/v.length).toFixed(2)} [${mn}..${mx}] speech ср ${(sp/v.length).toFixed(2)} infer ${(inf/v.length).toFixed(0)}мс`,Object.entries(tp).sort((a,b)=>b[1]-a[1]).slice(0,3).map(x=>x.join(':')).join(', '))}
for(const l of log)if(/phase=|cut |Visualizer|muter|FATAL|START|END/.test(l))console.log((parseFloat(l)-t0).toFixed(2),l.replace(/^.*?: /,'').slice(0,110));
