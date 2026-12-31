// Насколько слабее музыка относительно голоса на участке «речь + музыка» (16-24 с)
const fs=require('fs'),p=require('path'),d=__dirname,R=48000;const f32=f=>{const b=fs.readFileSync(p.join(d,'audio',f));return new Float32Array(b.buffer,b.byteOffset,b.length/4)};
const S=f32('mixS.f32'),M=f32('mixM.f32');
// энергия по полосам через БПФ-проекцию: y ~ a*s + b*m в каждой полосе
function fft(re,im){const n=re.length;for(let i=1,j=0;i<n;i++){let b=n>>1;for(;j&b;b>>=1)j^=b;j^=b;if(i<j){[re[i],re[j]]=[re[j],re[i]];[im[i],im[j]]=[im[j],im[i]]}}for(let l=2;l<=n;l<<=1){const w=-2*Math.PI/l;for(let i=0;i<n;i+=l)for(let k=0;k<l/2;k++){const c=Math.cos(w*k),s=Math.sin(w*k),a=i+k,b=a+l/2,x=re[b]*c-im[b]*s,y=re[b]*s+im[b]*c;re[b]=re[a]-x;im[b]=im[a]-y;re[a]+=x;im[a]+=y}}}
var sE=0,mE=0;
for(const n of process.argv.slice(2)){const b=fs.readFileSync(p.join(d,'out',n+'.raw'));const Y=i=>(b.readInt16LE(4*i)+b.readInt16LE(4*i+2))/65536;const T=b.length/4;
 // точный сдвиг: грубо по 1/8 отсчётов, затем уточнение
 let best=[-1,0];const t0=3*R,len=2*R;const go=(lo,hi,st,q)=>{for(let L=lo;L<hi;L+=st){let c=0,e=1e-9;for(let i=t0;i<t0+len;i+=q){const y=Y(16*R+i+L);c+=(S[i]+M[i])*y;e+=y*y}c=Math.abs(c)/Math.sqrt(e);if(c>best[0])best=[c,L]}};
 go(0,R*.6,4,7);const L0=best[1];best=[-1,0];go(Math.max(0,L0-6),L0+7,1,1);const L=best[1];
 const N=2048;let ss=0,mm=0,os=0,om=0;const w=new Float32Array(N).map((_,i)=>.5-.5*Math.cos(2*Math.PI*i/N));
 for(let i=2*R;i+N<7.5*R;i+=N/2){const g=x=>{const re=new Float32Array(N),im=new Float32Array(N);for(let k=0;k<N;k++)re[k]=x(i+k)*w[k];fft(re,im);return[re,im]};const[a,ai]=g(k=>S[k]),[m,mi]=g(k=>M[k]),[y,yi]=g(k=>Y(16*R+k+L));
  for(let k=5;k<300;k++){const es=a[k]**2+ai[k]**2,em=m[k]**2+mi[k]**2,eo=y[k]**2+yi[k]**2;ss+=es;mm+=em;if(es>10*em)os+=eo/es*es,(sE+=es);else if(em>10*es)om+=eo,(mE+=em)}}
 console.log(`${n}: сдвиг ${(L/48).toFixed(0)} мс; голос ${(10*Math.log10(os/sE)).toFixed(1)} дБ, музыка ${(10*Math.log10(om/mE)).toFixed(1)} дБ (0 = без изменений)`);sE=0;mE=0}
