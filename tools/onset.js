// node onset.js <имя> [live|loud]: сколько проходит от вступления голоса поверх музыки до возврата звука
const fs=require('fs'),path=require('path');const d=__dirname,n=process.argv[2],track=process.argv[3]||'live',R=48000,W=480;
const env=(f,o)=>{const b=fs.readFileSync(f),m=Math.floor((b.length-o)/4/W),e=new Float64Array(m);for(let i=0;i<m;i++){let s=0;for(let k=0;k<W;k++){const v=(b.readInt16LE(o+4*(i*W+k))+b.readInt16LE(o+4*(i*W+k)+2))/65536;s+=v*v}e[i]=s/W}return e};
const a=env(path.join(d,'audio/'+track+'.wav'),44),b=env(path.join(d,'out',n+'.raw'),0),marks=JSON.parse(fs.readFileSync(path.join(d,'audio/'+track+'.json')));
let best=-1,lag=0;for(let L=0;L<150;L++){let s=0,q=1e-12;for(let i=0;i<380;i++){const y=Math.sqrt(b[i+L]||0);s+=Math.sqrt(a[i])*y;q+=y*y}s/=Math.sqrt(q);if(s>best){best=s;lag=L}}
const sum=(e,i,k)=>{let s=0;for(let j=i;j<i+k;j++)s+=e[j]||0;return s+1e-12};const gain=(i,k)=>10*Math.log10(sum(b,i+lag,k)/sum(a,i,k));
const med=x=>[...x].sort((p,q)=>p-q)[x.length>>1];const lat=[],back=[];let leak=0,tot=0;
marks.forEach((m,i)=>{const o=Math.round(m.at*100),e=Math.round(m.end*100),next=i+1<marks.length?Math.round(marks[i+1].at*100):e+30;let j=o;while(j<e+100&&!(gain(j,5)>-9&&gain(j+5,5)>-9))j++;const l=j>=e+100?NaN:(j-o)/100;
 const muted=gain(o-30,25);let k=e;while(k<next&&gain(k,10)>-20)k++;if(i+1<marks.length)back.push((k-e)/100);
 const s=(i?Math.round(marks[i-1].end*100)+170:Math.round(400+150));for(let q=s;q<o-5;q+=5){tot++;if(gain(q,5)>-20)leak++}
 let hole=0;for(let q=j;q+5<=e;q+=5)if(gain(q,5)<-15)hole++;
 lat.push(l);console.log(`${String(i+1).padStart(2)} ${m.tune.padEnd(8)}${m.voice} ${(m.over>0?"+":"")+m.over} дБ  до голоса ${muted.toFixed(0).padStart(4)} дБ  звук вернулся через ${Number.isNaN(l)?'НЕ ВЕРНУЛСЯ':l.toFixed(2)+' с'}${hole?'  провалы '+(hole*.05).toFixed(2)+' с':''}`)});
const ok=lat.filter(x=>x===x);console.log(`${n}: возврат голоса медиана ${med(ok).toFixed(2)} с, худший ${Math.max(...ok).toFixed(2)} с, не вернулся ${lat.length-ok.length}; музыка снова заглушена через ${med(back).toFixed(2)} с после речи; прорывы в паузах ${(100*leak/tot).toFixed(1)}%`);
const L=fs.readFileSync(path.join(d,'out',n+'.log'),'utf8');if(/FATAL/.test(L))console.log('ПАДЕНИЕ в журнале');
