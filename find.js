/* The one finder behind every search in Mancave. It knows nothing about pages: each page says what it has through add().
   Everything here lives in memory only. Nothing is written down, so a removed or locked thing leaves no trace, and a restore needs no repair.
   add({s:page, list:function(){objects}, doc:function(o){return{t:title, sub:[strings beside the name], x:[lines of text], k:[words for this kind of thing], st:[states], low:how far it steps back, pic:anything that changes when its picture does}}})
   The Vault never calls add(). */
var FIND=(function(){
 var RAW=/[\p{L}\p{M}\p{N}]+(?:['\u2019\-][\p{L}\p{M}\p{N}]+)*/gu,PAGES=[],DOCS=new Map(),VOC=new Map(),ver=0,memo=new Map(),ORDER=[];
 function norm(s){return String(s||'').normalize('NFD').replace(/[\u0300-\u036f]/g,'').normalize('NFC').toLowerCase()}
 /* one written word can be looked up in more than one way: t-shirt is also t, shirt and tshirt */
 function split(raw){var n=norm(raw).replace(/['\u2019]/g,''),p=n.split('-').filter(Boolean);return p.length>1?p.concat(p.join('')):p}
 function words(s){var out=[];(String(s||'').match(RAW)||[]).forEach(function(r){out.push.apply(out,split(r))});return out}
 function stem(t){var n=t.length;if(n>4&&/ies$/.test(t))return t.slice(0,-3)+'y';if(n>4&&/(ches|shes|sses|xes|zes)$/.test(t))return t.slice(0,-2);if(n>3&&/s$/.test(t)&&!/(ss|us|is)$/.test(t))return t.slice(0,-1);return t}
 /* names written by ear: dhurandhar and durandar, phool and fool */
 function ear(t){return t.replace(/([bdgjkt])h/g,'$1').replace(/ph/g,'f').replace(/w/g,'v').replace(/ee|ii/g,'i').replace(/oo|uu/g,'u').replace(/aa/g,'a').replace(/(.)\1+/g,'$1')}

 /* words that mean the same thing */
 var SAME=[['perfume','fragrance','scent','cologne','attar','ittar'],['film','movie','cinema'],['series','show','tv'],['song','track','gana','gaana'],['trouser','pant','bottom'],['jean','denim'],['trainer','sneaker','shoe','footwear','joota','joote'],['jacket','coat','blazer'],['sweater','jumper','pullover'],['hoodie','sweatshirt'],['tshirt','tee'],['clothes','clothing','kapde','wear','outfit'],['moisturizer','moisturiser'],['cafe','coffee shop'],['headphone','earphone','headset'],['earbud','airpod'],['phone','mobile','smartphone'],['laptop','notebook'],['charger','adapter'],['bike','motorcycle','motorbike'],['car','gaadi'],['trip','travel','vacation','holiday'],['fridge','refrigerator'],['sofa','couch'],['trash','garbage','dustbin','bin'],['bag','backpack','rucksack'],['wallet','purse'],['sunglass','shades','goggles'],['speaker','boombox'],['doc','document','paper'],['id','identity'],['licence','license'],['certificate','cert'],['goal','target'],['friend','dost','yaar'],['gift','present'],['present','gift'],['colour','color'],['grey','gray'],['favourite','favorite'],['paneer','cottage cheese'],['chai','tea'],['collectible','collectable','figurine'],['people','person'],['razor','shaver'],['umbrella','chhata'],['mom','mum','mother','mummy','maa'],['dad','father','papa']],FAM=new Map();
 SAME.forEach(function(g){g.forEach(function(w){var L=FAM.get(w)||[];g.forEach(function(v){if(v!==w&&L.indexOf(v)<0)L.push(v)});FAM.set(w,L)})});
 /* a few wider words, only for things that are named (needs, wants, clothes). never for a film or a bottle: that would be guessing */
 var WIDE={winter:'jacket coat sweater hoodie pullover cardigan thermal glove scarf beanie muffler heater',summer:'shorts linen sandal sunscreen sunglass cap cooler fan',rain:'raincoat umbrella poncho gumboot',monsoon:'raincoat umbrella poncho gumboot',grooming:'razor trimmer shaver comb shampoo conditioner moisturizer deodorant toothbrush toothpaste facewash beard soap',gym:'dumbbell protein shaker yoga running treadmill'};
 /* mancave's own states, said the way people say them */
 var STATE={};[['new','to watch|watch later|unwatched|not watched|havent watched|have not watched|never watched|not seen|havent seen|have not seen|unseen|yet to watch|want to watch|still to watch|not yet watched|not yet seen|not watched yet|not seen yet'],['now','watching|currently watching|in progress'],['had','watched|seen|already watched|already seen'],['got','got|bought|yours|already got|already bought'],['open','still want|still wanted|still need|still needed|not got|havent got|have not got|not bought|havent bought|have not bought|to buy|to get'],['own','owned|own'],['wish','wishlist|wish list'],['tried','tried|tried before'],['pin','pinned'],['arch','archived|archive'],['grail','grail|grails'],['been','been|been there|visited|already been|went there'],['togo','not been|havent been|have not been|not visited|to visit|want to go|want to visit|to go'],['lock','locked']].forEach(function(r){r[1].split('|').forEach(function(p){STATE[p]=r[0]})});
 /* small words carry no meaning alone. soft words help when they match and are let go when they do not */
 var STOP=new Set('a an the to for of in on at with and or my me i is are was it its that this some something anything from about by which what where when how do did have has had not havent want need can could would ive im all every yet left who there'.split(' ')),SOFT=new Set('thing things stuff item items quote quotes idea ideas recipe recipes wear clothes outfit product products entry entries place places saved'.split(' '));
 /* how much a find counts, by where it was found */
 var TITLE=1,SUB=.8,TEXT=.55,KIND=.3;

 /* letters added, lost, swapped or changed, never counting past k. also answers for the best start of b, so a slip is forgiven while still typing */
 function slips(a,b,k){var n=a.length,m=b.length,p2=null,p=[],c,i,j,best=99,low;if(n-m>k)return[99,99];for(j=0;j<=m;j++)p[j]=j;for(i=1;i<=n;i++){c=[i];low=i;for(j=1;j<=m;j++){c[j]=Math.min(p[j]+1,c[j-1]+1,p[j-1]+(a[i-1]===b[j-1]?0:1));if(i>1&&j>1&&a[i-1]===b[j-2]&&a[i-2]===b[j-1])c[j]=Math.min(c[j],p2[j-2]+1);if(c[j]<low)low=c[j]}if(low>k)return[99,99];p2=p;p=c}for(j=0;j<=m;j++)best=Math.min(best,p[j]);return[p[m],best]}
 function swapped(a,b){if(a.length!==b.length)return false;var i=0;while(i<a.length&&a[i]===b[i])i++;return i<a.length-1&&a[i]===b[i+1]&&a[i+1]===b[i]&&a.slice(i+2)===b.slice(i+2)}
 /* 0 when too far. short words stay strict: dune is never tune, done or june */
 function near(w,t){var n=w.length,k=n>=8?2:1,d;if(n<4||t.length<3||Math.abs(t.length-n)>k&&t.length<n)return 0;
  if(n===4)return swapped(w,t)||t.length===5&&t[0]===w[0]&&slips(w,t,1)[0]===1?.5:0;
  if(w[0]!==t[0]&&n<7&&!(w[0]===t[1]&&w[1]===t[0]))return 0;d=slips(w,t,k);if(d[0]<=k)return d[0]===1?.6:.45;if(n>=5&&d[1]<=k&&t.length>n)return d[1]===1?.5:n>=9?.38:0;return 0}

 /* ---- keeping up: only what changed is read again ---- */
 function forget(e){e.tk.forEach(function(v,t){var r=VOC.get(t);if(!r)return;r.in.delete(e);if(!r.in.size)VOC.delete(t)})}
 function learn(e){var d=e.d,tk=e.tk=new Map();function put(L,w){L.forEach(function(t){if(t&&!(tk.get(t)>=w)&&tk.size<30000)tk.set(t,w)})}
  put(words(d.t),TITLE);(d.sub||[]).forEach(function(s){put(words(s),SUB)});(d.x||[]).forEach(function(s){put(words(s),TEXT)});put(d.k||[],KIND);
  e.nt=words(d.t).join(' ');e.nx=' '+(d.sub||[]).concat(d.x||[]).map(function(s){return words(s).join(' ')}).join(' ')+' ';e.st=new Set(d.st||[]);
  tk.forEach(function(v,t){var r=VOC.get(t);if(!r)VOC.set(t,r={in:new Set(),st:stem(t),ear:ear(t)});r.in.add(e)})}
 function sync(only){var n=0,moved=false,left=new Set();DOCS.forEach(function(e,o){if(only===undefined||e.s===only)left.add(o)});var L=[];
  PAGES.forEach(function(P){if(only!==undefined&&P.s!==only)return;var A=[];try{A=P.list()||[]}catch(x){}A.forEach(function(o){var d=P.doc(o);if(!d)return;var sig=JSON.stringify(d),e=DOCS.get(o);left.delete(o);
    if(!e){e={o:o,s:P.s,P:P};DOCS.set(o,e)}else if(e.sig===sig){L.push(e);return}else forget(e);e.d=d;e.sig=sig;learn(e);L.push(e);n++})});
  left.forEach(function(o){forget(DOCS.get(o));DOCS.delete(o);n++});
  if(only===undefined){moved=L.length!==ORDER.length||L.some(function(e,i){return e!==ORDER[i]});ORDER=L;L.forEach(function(e,i){e.i=i})}else L.forEach(function(e,i){if(e.i===undefined)e.i=1e6+i});
  if(n){memo.clear()}if(n||moved)ver++;return ver}

 /* ---- one word against every word there is ---- */
 function look(w){var hit=memo.get(w);if(hit)return hit;var out=new Map(),strong=false,s=stem(w),n=w.length;
  VOC.forEach(function(r,t){var v=0;if(t===w)v=1;else if(n>2&&r.st===s)v=.95;else if(t.length>n&&t.indexOf(w)===0)v=.8+.12*n/t.length;else if(n>3&&s!==w&&t.length>s.length&&t.indexOf(s)===0)v=.75;if(v){strong=true;out.set(t,v)}else if(n>2&&t.length>n&&t.indexOf(w)>0)out.set(t,.4+.1*n/t.length)});
  /* spelling is only forgiven when nothing is spelled that way, and never for a word the list above knows: sneakers is no slip for speaker */
  if(!strong&&n>3&&!FAM.has(w)&&!FAM.has(s)){var e=ear(w);VOC.forEach(function(r,t){var v=e.length>2&&r.ear===e?.7:near(w,t)||(e.length>5?near(e,r.ear)*.9:0);if(v>(out.get(t)||0))out.set(t,v)})}
  if(memo.size>400)memo.clear();memo.set(w,out);out.strong=strong;return out}
 function family(w){var F=FAM.get(w)||FAM.get(stem(w));if(F)return F;if(w.length<5||look(w).strong)return[];var best=null,b=0;FAM.forEach(function(L,k){var v=k.indexOf(' ')<0&&Math.abs(k.length-w.length)<=2?near(w,k):0;if(v>b){b=v;best=k}});return best?[best].concat(FAM.get(best)):[]}
 /* which things hold this word, how well, and through which of their own words */
 function holds(w,mul,put){var short=w.length<3;look(w).forEach(function(v,t){VOC.get(t).in.forEach(function(e){var f=e.tk.get(t);/* a very short word is found inside text only as that exact word: ac, d, 12 */if(short&&f<TITLE&&(v<1||STOP.has(w)))return;/* half a page's name must not bring the whole page */if(f===KIND&&v<.95&&(v<.8||t.length-w.length>2)&&(v>=.8||v<.45))return;if(v<.5&&v>=.4&&!(f===TITLE||w.length>4))return;put(e,v*f*mul,[t])})})}
 function unit(u){var M=new Map();function put(e,v,ts,st){var a=M.get(e);if(!a||v>a.v)M.set(e,{v:v,ts:ts,st:st})}
  function phrase(p,mul){var ws=p.split(' ');if(ws.length===1)return holds(ws[0],mul,put);var all=null;ws.forEach(function(w){var m=new Map();holds(w,mul,function(e,v,ts){var a=m.get(e);if(!a||v>a.v)m.set(e,{v:v,ts:ts})});if(!all)all=m;else all.forEach(function(a,e){var b=m.get(e);if(!b)all.delete(e);else all.set(e,{v:Math.min(a.v,b.v),ts:a.ts.concat(b.ts)})})});all.forEach(function(a,e){put(e,a.v,a.ts)})}
  phrase(u.w,1);if(u.st)DOCS.forEach(function(e){if(e.st.has(u.st))put(e,.6,[],true)});
  if(!u.st){(u.w.indexOf(' ')<0?family(u.w):FAM.get(u.w)||[]).forEach(function(f){phrase(f,.8)});var W=WIDE[u.w];if(W)W.split(' ').forEach(function(f){look(f).forEach(function(v,t){if(v<.95)return;VOC.get(t).in.forEach(function(e){if(e.P.wide&&e.tk.get(t)!==TEXT)put(e,.35*v,[t])})})})}
  return M}
 /* the question, cut into the pieces that must each be true */
 function parse(q){var T=words(q.replace(/-/g,' ')),U=[],i=0,n,p;while(i<T.length){for(n=Math.min(4,T.length-i);n>0;n--){p=T.slice(i,i+n).join(' ');if(STATE[p]&&Object.prototype.hasOwnProperty.call(STATE,p)){U.push({w:p,st:STATE[p],n:n});break}if(n>1&&FAM.has(p)){U.push({w:p,n:n});break}
    /* head phones is headphones */if(n===2&&T[i].length>2&&T[i+1].length>2&&(VOC.has(T[i]+T[i+1])||VOC.has(T[i]+T[i+1]+'s'))&&!VOC.has(T[i])){U.push({w:T[i]+T[i+1],n:2});break}
    if(n===1){U.push({w:p,n:1,stop:STOP.has(p),soft:SOFT.has(p)});break}}i+=U[U.length-1].n}return{U:U,s:T.join(' ')}}
 function search(q,only){var P=parse(q),U=P.U,need;if(!U.length)return[];need=U.filter(function(u){return!u.stop&&!u.soft});/* "things i want" has nothing left but the page it means */if(!need.length)need=U.filter(function(u){return u.w==='want'||u.w==='need'});if(!need.length)need=U.filter(function(u){return!u.stop});if(!need.length)need=U;
  var got=new Map(),R=[],s=P.s;need.forEach(function(u,k){var M=unit(u);if(!k)M.forEach(function(a,e){if(only===undefined||e.s===only)got.set(e,{v:a.v,ts:a.ts.slice(),n:1})});else got.forEach(function(g,e){var a=M.get(e);if(!a)return got.delete(e);g.v+=a.v;g.ts=g.ts.concat(a.ts)})});
  if(!got.size)return R;U.forEach(function(u){if(need.indexOf(u)>=0||u.stop&&u.w.length<3)return;unit(u).forEach(function(a,e){var g=got.get(e);if(g&&a.v>.25)g.b=(g.b||0)+.06*a.v})});
  got.forEach(function(g,e){var v=g.v/need.length+(g.b||0),nt=e.nt;if(nt===s)v+=1;else if(nt.indexOf(s)===0)v+=.5;else if((' '+nt).indexOf(' '+s)>=0)v+=.25;else if(s.indexOf(' ')>0&&e.nx.indexOf(' '+s)>=0)v+=.2;R.push({e:e,o:e.o,s:e.s,v:v*(e.d.low||1),ts:g.ts})});
  R.sort(function(a,b){return Math.abs(b.v-a.v)>1e-6?b.v-a.v:a.e.i-b.e.i});return R}

 /* ---- why it was found: the line, with the found words marked ---- */
 function marks(text,set){var out=[],m;RAW.lastIndex=0;while((m=RAW.exec(text)))if(split(m[0]).some(function(t){return set.has(t)}))out.push([m.index,m.index+m[0].length]);return out}
 function cut(text,M,a,z){var P=[],at=a;M.forEach(function(m){if(m[0]<a||m[1]>z)return;if(m[0]>at)P.push([text.slice(at,m[0]),0]);P.push([text.slice(m[0],m[1]),1]);at=m[1]});if(at<z)P.push([text.slice(at,z),0]);return P}
 /* only when the name itself does not already show it */
 function why(r,room){var d=r.e.d,set=new Set(r.ts),best=null;if(!r.ts.length)return null;var inName=marks(d.t,set).length,all=new Set();r.ts.forEach(function(t){if(r.e.tk.get(t)<=TEXT&&r.e.tk.get(t)>KIND)all.add(t)});if(!all.size)return null;
  (d.x||[]).forEach(function(x,i){var M=marks(x,all);if(!M.length)return;var n=new Set(M.map(function(m){return norm(x.slice(m[0],m[1]))})).size;if(!best||n>best.n)best={n:n,i:i,x:x,M:M}});if(!best)return null;
  var x=best.x,f=best.M[0],a=Math.max(0,f[0]-34),z;if(a>0){var sp=x.indexOf(' ',a);a=sp>=0&&sp<f[0]?sp+1:f[0]}z=Math.min(x.length,a+(room||130));if(z<x.length){var e2=x.lastIndexOf(' ',z);if(e2>f[1])z=e2}
  return{line:best.i,text:x,word:x.slice(f[0],f[1]),parts:(a>0?[['\u2026',0]]:[]).concat(cut(x,best.M,a,z),z<x.length?[['\u2026',0]]:[]),name:inName>0}}
 function name(r){return cut(r.e.d.t,marks(r.e.d.t,new Set(r.ts)),0,r.e.d.t.length)}
 return{add:function(p){PAGES.push(p)},sync:sync,search:search,why:why,name:name,all:function(){return ORDER},has:function(o){return DOCS.get(o)},words:words,size:function(){return{things:DOCS.size,words:VOC.size}}}})();
