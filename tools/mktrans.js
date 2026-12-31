// Дорожка переходов: музыка -> голос поверх музыки, много раз, разными голосами, мелодиями и громкостями.
// node mktrans.js [сколько вступлений] [имя] (0 вступлений: все мелодии подряд, без голоса) -> audio/<имя>.wav (48 кГц стерео) и audio/<имя>.json (моменты вступления)
// OVER=0,-3,-6: на сколько дБ голос громче музыки, по очереди
const fs=require('fs'),path=require('path');const d=path.join(__dirname,'audio'),R=48000;const N=+(process.argv[2]??42),name=process.argv[3]||'trans';
function wav(f){const b=fs.readFileSync(f);let p=12,ch=1,r=R,bits=16;for(;;){const id=b.toString('ascii',p,p+4),n=b.readUInt32LE(p+4);if(id==='fmt '){ch=b.readUInt16LE(p+10);r=b.readUInt32LE(p+12);bits=b.readUInt16LE(p+22)}if(id==='data'){if(bits!==16)throw f+': '+bits+' бит';p+=8;const m=Math.floor(Math.min(n,b.length-p)/2/ch),x=new Float32Array(m);for(let i=0;i<m;i++){let s=0;for(let c=0;c<ch;c++)s+=b.readInt16LE(p+2*(i*ch+c));x[i]=s/ch/32768}
 if(r===R)return x;const k=r/R,o=new Float32Array(Math.floor((m-2)/k));for(let i=0;i<o.length;i++){const q=i*k,j=Math.floor(q);o[i]=x[j]+(x[j+1]-x[j])*(q-j)}return o}p+=8+n+(n&1)}}
const rms=(x,a=0,b=x.length)=>{let s=0;for(let i=a;i<b;i++)s+=x[i]*x[i];return Math.sqrt(s/(b-a))};
const M='C:/Windows/Media/';const trim=x=>{const w=R/20,e=[];for(let i=0;i+w<=x.length;i+=w)e.push(rms(x,i,i+w));const th=.2*Math.max(...e);let a=0,b=e.length;while(e[a]<th)a++;while(e[b-1]<th)b--;return x.slice(a*w,b*w)};
const tunes=['Ring05','Ring08','Ring09','Ring03','Alarm05','Ring10','Ring04','Alarm06','Alarm07','Alarm08','Ring01','Ring07','Alarm01','Alarm09'].map(n=>[n,trim(wav(M+n+'.wav'))]);
// своя мелодия из mk.js лежит в готовой дорожке: участок 5-11 с
{const t=wav(path.join(d,'test.wav'));tunes.splice(3,0,['synth',t.slice(5*R,11*R)])}
// реплики: режем речь по паузам
const lines=[];for(let v=1;v<=6;v++){const x=wav(path.join(d,`v${v}.wav`)),w=R/100;let on=-1,quiet=0;const e=[];for(let i=0;i+w<=x.length;i+=w)e.push(rms(x,i,i+w)>.006);for(let i=0;i<=e.length;i++){if(e[i]){if(on<0)on=i;quiet=0}else if(on>=0&&(++quiet>=20||i===e.length)){if(i-quiet-on>70)lines.push([`v${v}`,x.slice(on*w,(i-quiet)*w)]);on=-1}}}
// чередуем голоса
const by={};for(const l of lines)(by[l[0]]??=[]).push(l[1]);const order=[];for(let k=0;order.length<lines.length;k++)for(const v in by)if(by[v][k])order.push([v,by[v][k]]);
const DB=(process.env.OVER||'10,5,0').split(',').map(Number);const parts=[],marks=[];let t=0;
// 4 с одной речи в начале: по ним analyze-скрипты совмещают запись с исходником
if(N){const s=wav(path.join(d,"v1.wav")),y=new Float32Array(4*R),g=10**(-20/20)/rms(s);for(let k=0;k<y.length;k++)y[k]=s[k]*g*Math.min(1,(y.length-k)/960);parts.push(y);t=4}
for(let i=0;i<N;i++){const [mn,m]=tunes[i%tunes.length],[vn,s]=order[i%order.length],over=DB[i%3];const gap=2.6+(i*7%10)/10,len=Math.min(2.6,s.length/R),n=Math.round((gap+len+.3)*R),y=new Float32Array(n);
 const gm=10**(-27/20)/rms(m),gs=10**((-27+over)/20)/rms(s);for(let k=0;k<n;k++)y[k]=m[k%m.length]*gm;const o=Math.round(gap*R);for(let k=0;k<len*R;k++)y[o+k]+=(s[k]||0)*gs*Math.min(1,(len*R-k)/960);
 marks.push({at:+(t+gap).toFixed(3),end:+(t+gap+len).toFixed(3),tune:mn,voice:vn,over});parts.push(y);t+=n/R}
if(!N)for(const [mn,m] of tunes){const y=new Float32Array(7*R),g=10**(-24/20)/rms(m);for(let k=0;k<y.length;k++)y[k]=m[k%m.length]*g;marks.push({tune:mn,from:t});parts.push(y);t+=7}
for(const y of parts)for(const v of y)if(v!==v)throw 'NaN в дорожке';
const n=parts.reduce((a,p)=>a+p.length,0),b=Buffer.alloc(44+n*4);b.write('RIFF',0);b.writeUInt32LE(36+n*4,4);b.write('WAVEfmt ',8);b.writeUInt32LE(16,16);b.writeUInt16LE(1,20);b.writeUInt16LE(2,22);b.writeUInt32LE(R,24);b.writeUInt32LE(R*4,28);b.writeUInt16LE(4,32);b.writeUInt16LE(16,34);b.write('data',36);b.writeUInt32LE(n*4,40);
let p=44;for(const q of parts)for(const v of q){const s=Math.max(-32768,Math.min(32767,Math.round(v*32767)));b.writeInt16LE(s,p);b.writeInt16LE(s,p+2);p+=4}
fs.writeFileSync(path.join(d,name+'.wav'),b);fs.writeFileSync(path.join(d,name+'.json'),JSON.stringify(marks));console.log(`${name}.wav: ${t.toFixed(1)} с, вступлений ${N}, реплик ${lines.length}, мелодий ${tunes.length}`);
