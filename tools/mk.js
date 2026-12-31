// Тестовая дорожка 48 кГц стерео: речь / музыка / речь / речь+музыка / природа / музыка / тишина / речь
const fs=require('fs'),path=require('path');const d=path.join(__dirname,'audio');const R=48000;
let seed=7;const rnd=()=>{seed=(seed*1103515245+12345)&0x7fffffff;return seed/0x7fffffff*2-1};
function wav(f){const b=fs.readFileSync(path.join(d,f));let p=12;while(b.toString('ascii',p,p+4)!=='data')p+=8+b.readUInt32LE(p+4);const n=b.readUInt32LE(p+4)/2;const o=new Float32Array(n);for(let i=0;i<n;i++)o[i]=b.readInt16LE(p+8+2*i)/32768;return o}
function music(sec){const n=sec*R,o=new Float32Array(n);const beat=R*60/108/2;
 const ch=[[57,60,64,69],[53,57,60,65],[48,55,60,64],[55,59,62,67]];
 const note=(t0,m,len,amp)=>{const f=440*2**((m-69)/12);for(let i=0;i<len*R&&t0+i<n;i++){const t=i/R,e=Math.exp(-3*t)*Math.min(1,i/200);let v=0;for(let h=1;h<=6;h++)v+=Math.sin(2*Math.PI*f*h*(1+0.0004*h*h)*t)*Math.exp(-h*t*1.5)/h**1.3;o[Math.floor(t0)+i]+=v*e*amp}};
 for(let k=0;k*beat<n;k++){const t0=Math.floor(k*beat),c=ch[Math.floor(k/8)%4];note(t0,c[[0,2,1,3,2,1,3,2][k%8]]+12,1.2,.16);if(k%8==0)for(const m of c)note(t0,m,2.5,.09);if(k%4==0)note(t0,c[0]-24,1.2,.3);
  if(k%4==0)for(let i=0;i<R*.2&&t0+i<n;i++)o[t0+i]+=.5*Math.sin(2*Math.PI*(50*i/R+ (1-Math.exp(-i/R*40))*2.5))*Math.exp(-i/R*18);
  if(k%2==1)for(let i=0;i<R*.05&&t0+i<n;i++)o[t0+i]+=.09*rnd()*Math.exp(-i/R*90)}
 return o}
function nature(sec){const n=sec*R,o=new Float32Array(n);let a=0,b=0;for(let i=0;i<n;i++){const w=rnd();a+=.02*(w-a);b+=.3*(w-b);o[i]=(b*.10+a*.35)*(1+.35*Math.sin(2*Math.PI*.23*i/R));if(rnd()>.9996){const g=.12*Math.abs(rnd());for(let j=0;j<220&&i+j<n;j++)o[i+j]+=g*rnd()*Math.exp(-j/40)}}return o}
const norm=(x,p)=>{let m=0;for(const v of x)m=Math.max(m,Math.abs(v));return x.map(v=>v*p/m)};
const S1=norm(wav('s1.wav'),.6),S2=norm(wav('s2.wav'),.6),M=norm(music(24),.6),N=norm(nature(8),.4);
const seg=[];let t=0;const parts=[];const add=(name,x,sec)=>{const n=sec*R,y=new Float32Array(n);for(let i=0;i<n;i++)y[i]=(x&&i<x.length?x[i]:0)*Math.min(1,i/480,(n-i)/480);parts.push(y);seg.push({name,from:t,to:t+sec});t+=sec};
add('speech',S1,5);add('music',M,6);add('speech',S2,5);
const mix=new Float32Array(9*R);for(let i=0;i<mix.length;i++)mix[i]=.8*S1[i+R]+.45*M[i+5*R];add('mixed',mix,8);
add('nature',N,5);add('music',M.slice(9*R),5);add('silence',null,3);add('speech',S2.slice(3*R),5);
function save(f,ps){const n=ps.reduce((a,p)=>a+p.length,0);const b=Buffer.alloc(44+n*4);b.write('RIFF',0);b.writeUInt32LE(36+n*4,4);b.write('WAVEfmt ',8);b.writeUInt32LE(16,16);b.writeUInt16LE(1,20);b.writeUInt16LE(2,22);b.writeUInt32LE(R,24);b.writeUInt32LE(R*4,28);b.writeUInt16LE(4,32);b.writeUInt16LE(16,34);b.write('data',36);b.writeUInt32LE(n*4,40);let p=44;for(const q of ps)for(const v of q){const s=Math.max(-32768,Math.min(32767,Math.round(v*32767)));b.writeInt16LE(s,p);b.writeInt16LE(s,p+2);p+=4}fs.writeFileSync(path.join(d,f),b)}
save('test.wav',parts);fs.writeFileSync(path.join(d,'segments.json'),JSON.stringify(seg));console.log(t+' s',JSON.stringify(seg));
{const a=new Float32Array(8*R),b=new Float32Array(8*R);for(let i=0;i<8*R;i++){const g=Math.min(1,i/480,(8*R-i)/480);a[i]=.8*S1[i+R]*g;b[i]=.45*M[i+5*R]*g}fs.writeFileSync(path.join(d,'mixS.f32'),Buffer.from(a.buffer));fs.writeFileSync(path.join(d,'mixM.f32'),Buffer.from(b.buffer))}
