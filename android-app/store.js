/* Runs before the page. Hands each section what was saved, then watches for changes and saves only what changed. */
window.MCS=(function(){
 var app=window.MancaveApp,S=window.MANCAVE_SAVED;if(!app||!S)return null;
 var broken=!!S.broken,ids=new WeakMap(),seedOf=new WeakMap(),seedWas=new WeakMap(),bad=new Map(),solo=false,picOf=new WeakMap(),picBusy=new Map(),last=new Map(),get={},hooks={},n=0,waiting=null,timer=0,again=0,fails=0,ready=false,vaultOpen=false,vaultDone=null,vaultBy='',vaultSeeds=null,seeds=new Set(S.seeds),kept=S.seeds.join('\n'),rows={},bk=+S.backup||0;
 S.rows.forEach(function(r){(rows[r.k]=rows[r.k]||[]).push(r)});
 function uid(){return crypto.randomUUID()}
 function idOf(o){var i=ids.get(o);if(!i)ids.set(o,i=uid());return i}
 function pick(o,ks){var r={};ks.forEach(function(k){if(o[k]!==undefined&&o[k]!==null)r[k]=o[k]});return r}
 function plain(ks,fix){return{out:function(o){return pick(o,ks)},back:function(d){var o=pick(d,ks);if(fix)fix(o);return o}}}
 var music=plain(['t','m','sp','cv','a','b'],function(o){o.m=o.m||'';o.on=false});
 /* how each kind of thing is written down. lists of samples come in under a name, at the first start only */
 var DAYS=/^\d{4}-\d\d-\d\dT[\d:.]+Z$/,shown=new WeakMap(),sent=new WeakMap();
 /* The page gets its own copy of a saved thing. Text stays text, whatever it looks like (MC-062): only the few fields that
    really are dates are turned back into dates. They are: a person's birthday, the dates among "coming up" (a promise has 'p' there),
    the day a gift was given, the day a note about them was written; and the day a piece of clothing was last worn. */
 function clone(v){if(Array.isArray(v))return v.map(clone);if(v&&typeof v==='object'){var r={};Object.keys(v).forEach(function(k){r[k]=clone(v[k])});return r}return v}
 function day(v){return typeof v==='string'&&DAYS.test(v)?new Date(v):v}
 function dayAt(L,k){if(Array.isArray(L))L.forEach(function(r){if(Array.isArray(r)&&r.length>k)r[k]=day(r[k])})}
 function personDays(o){if(o.b!==undefined)o.b=day(o.b);var d=o.d;if(d&&typeof d==='object'){dayAt(d.up,1);dayAt(d.gifts,2);dayAt(d.notes,1)}}
 function wearDays(o){if(o.l!==undefined)o.l=day(o.l)}
 /* things that can carry a photo: notes, clothes, people */
 function photod(ks,days){return{photo:true,out:function(o){var r=pick(o,ks);if(picOf.has(o))r.pic=picOf.get(o);return r},back:function(d){var o=clone(pick(d,ks));if(days)days(o);if(d.pic){o.img='/pic/'+d.pic;picOf.set(o,d.pic);shown.set(o,o.img)}return o}}}
 function photo(o){if(o.img===shown.get(o))return;if(!o.img){picOf.delete(o);shown.delete(o);picBusy.delete(o);sent.delete(o);return}var k0=/^\/pic\/([\w-]+)$/.exec(String(o.img));if(k0){picBusy.delete(o);picOf.set(o,k0[1]);shown.set(o,o.img);return}if(picBusy.has(o)&&sent.get(o)===o.img)return;var u=String(o.img),k=u.indexOf(';base64,');if(k<0)return;var id=uid();picOf.delete(o);picBusy.set(o,id);sent.set(o,o.img);app.savePic(id,u.slice(k+8))}
 var PLACE=['id','sec','t','w','m','u','who','wn','wd','pr','pd','dish','tags','been','r','rm','pw','lk','at'],KIND={
  wear:photod(['k','s','c','o','w','l'],wearDays),person:photod(['t','n','h','c','g','b','d','f','rb'],personDays),
  film:photod(['t','r','me','c','a','b','y','on','go','w']),album:music,song:music,need:plain(['t','done']),goal:plain(['n','t','s']),card:plain(['name','num','who','exp','cvv','q']),money:plain(['a','d']),
  note:photod(['t','l','k','g','pin','ct','at','ar','del','col','c','op','rp','src','lk']),
  vault:{out:function(o){return{t:o[0],l:o[1]}},back:function(d){return[d.t,d.l]}},
  doc:plain(['id','t','g','at'],function(o){o.t=o.t||'Untitled'}),
  docpage:{out:function(o){var r=pick(o,['d','or','on','om','oc']);/* or: the original file this page was made from, on its name, om its type, oc how many pages that file has */if(picOf.has(o))r.pic=picOf.get(o);return r},back:function(d){var o=pick(d,['d','or','on','om','oc']);if(d.pic){picOf.set(o,d.pic);o.s='/pic/'+d.pic}else o.s='data:image/svg+xml,%3Csvg xmlns=%22http://www.w3.org/2000/svg%22 width=%22300%22 height=%22400%22/%3E';return o}},
  product:{out:function(o){var r=pick(o,['id','sec','p','t','b','sz','un','r','at','x']);if(picOf.has(o))r.pic=picOf.get(o);return r},back:function(d){var o=pick(d,['id','sec','p','t','b','sz','un','r','at','x']);o.t=o.t||'Untitled';o.x=o.x||{};if(d.pic){picOf.set(o,d.pic);o.s='/pic/'+d.pic}return o}},
  /* a find: its cover is pic, the cover's small copy q, more pictures ph. all by their names on the phone */
   place:{out:function(o){var r=pick(o,PLACE),n=function(u){var m=/^\/pic\/([\w-]+)$/.exec(String(u||''));return m?m[1]:''},P;if(picOf.has(o)){r.pic=picOf.get(o);if(n(o.q))r.q=n(o.q)}P=(o.ph||[]).map(n).filter(Boolean);if(P.length)r.ph=P;return r},back:function(d){var o=pick(d,PLACE);o.sec=o.sec||'visit';if(d.pic){picOf.set(o,d.pic);o.s='/pic/'+d.pic;if(d.q)o.q='/pic/'+d.q}if(d.ph&&d.ph.length)o.ph=d.ph.map(function(i){return'/pic/'+i});return o}},
   collect:{out:function(o){var r=pick(o,['t','at','n','gr','raw']);if(picOf.has(o))r.pic=picOf.get(o);return r},back:function(d){var o=pick(d,['t','at','n','gr','raw']);o.t=o.t||'Untitled';if(d.pic){picOf.set(o,d.pic);o.s='/pic/'+d.pic}else o.s='data:image/svg+xml,%3Csvg xmlns=%22http://www.w3.org/2000/svg%22 width=%22300%22 height=%22300%22/%3E';return o}},
  want:{out:function(o){var r=pick(o,['t','got','wide','at','u','raw']);if(picOf.has(o))r.pic=picOf.get(o);else if(seedOf.has(o))r.seed=seedOf.get(o);return r},
   back:function(d,by){var o=pick(d,['t','got','wide','at','u','raw']),s=d.seed&&by[d.seed];o.got=o.got||0;if(d.pic){picOf.set(o,d.pic);o.s='/pic/'+d.pic}else{if(d.seed)seedOf.set(o,d.seed);/* the name stays even when this version has no such picture, so nothing is lost for good */if(s){seedWas.set(o,[d.seed,s.s]);o.s=s.s;o.cut=s.cut}else o.s='data:image/svg+xml,%3Csvg xmlns=%22http://www.w3.org/2000/svg%22 width=%22300%22 height=%22400%22/%3E'}return o}}};
 function name(kind,o){return kind+':'+(o.t||o.n||o.name||o[0]||'')}
 function back(kind,r,by){var o=KIND[kind].back(r.d,by);ids.set(o,r.i);if(kind==='note'&&r.c&&!o.at)o.at=r.c;/* notes from before dates were kept: the day the phone last wrote them */return o}
 /* how a note was before. these never come with the page, only when asked for */
 var oldN=0,oldWait={},old={keep:function(o,s){if(broken)return;var d={t:s.t,l:s.l};if(s.pic)d.pic=s.pic;app.keepOld(idOf(o),JSON.stringify(d))},list:function(o,cb){oldWait[++oldN]=cb;app.olds(oldN,idOf(o))}};
 /* what the page starts with */
 function load(kind,list){
  var by={};list.forEach(function(o){var k=name(kind,o);by[k]=o;if(kind==='want'){seedOf.set(o,k);seedWas.set(o,[k,o.s])}});
  if(broken)return list;
  if(S.first){list.forEach(function(o){seeds.add(name(kind,o))});return list}
  /* samples come in at the very first start only: an update must never put made-up things among someone's own */
  return(rows[kind]||[]).map(function(r){return back(kind,r,by)})}
 function one(kind,o){/* it is on the phone but could not be read: then it starts empty, never with the sample's numbers */if(!broken&&!S.first&&!(rows[kind]&&rows[kind][0])&&S.hurt&&S.hurt.indexOf(kind)>=0)Object.keys(o).forEach(function(k){if(typeof o[k]==='number')o[k]=0});if(!broken&&!S.first&&rows[kind]&&rows[kind][0]){Object.assign(o,KIND[kind].back(rows[kind][0].d));ids.set(o,rows[kind][0].i)}return o}

 /* what is different from what is known to be on the phone */
 /* A page that fails here must never cost the others their saving, and must never look like a removal (MC-059):
    each kind, and each thing in it, is read on its own. What could not be read keeps the rows the phone already has. */
 var tripped=new Set(),owed={trip:false,held:0},dog=0,HOLD=4,heldBack=new Set(),seenGone=new Set(),meant=new Set(),born=new Set();
 function diff(){var c={put:[],pos:[],del:[]},now=new Map(),any=false,half=new Set(),hurt={};/* a new paper lands whole: it waits until the last of its pages is on the phone */try{if(get.docpage)get.docpage().forEach(function(p){if(picBusy.has(p)&&!picOf.has(p))half.add(p.d)})}catch(e){hurt.docpage=1}
  Object.keys(get).forEach(function(kind){if(kind==='vault'&&!vaultOpen){last.forEach(function(v,k){if(v.k==='vault')now.set(k,v)});return}
   var L;try{L=get[kind]();if(!Array.isArray(L))throw 0}catch(e){hurt[kind]=1;return}
   L.forEach(function(o,p){try{if(KIND[kind].photo)photo(o);if(picBusy.has(o)&&!picOf.has(o)&&!seedOf.has(o)){var z=kind+'|'+idOf(o);if(last.has(z))now.set(z,last.get(z));return}/* its picture lands first */
    var i=idOf(o),d=JSON.stringify(KIND[kind].out(o)),key=kind+'|'+i,was=last.get(key);if(bad.get(key)===d){if(was)now.set(key,was);return}if(!was&&(kind==='doc'&&half.has(o.id)||kind==='docpage'&&half.has(o.d)))return;now.set(key,{k:kind,i:i,p:p,d:d});
    if(!was)born.add(key);if(!was||was.d!==d){c.put.push({k:kind,i:i,p:p,d:d});any=true}else if(was.p!==p){c.pos.push({k:kind,i:i,p:p});any=true}}catch(e){hurt[kind]=1}})});
  /* a kind that could not be read whole: every row of it that is known stays as it is */
  Object.keys(hurt).forEach(function(kind){if(!tripped.has(kind)){tripped.add(kind);owed.trip=true}});
  /* What is on the phone but no longer in a list is a removal. Removing is one thing at a time in this app, so many rows of one kind
     going missing in the same look is far more likely a list that came back short than a wish (MC-061). Those are held: the rows stay
     on the phone and the owner is told. Never held: a removal the page said it meant (removed), a thing first saved since the app was
     opened (Undo of an add or an import), and a removal already let through. When in doubt the rows are kept. */
  var gone={};
  last.forEach(function(v,k){if(now.has(k)){heldBack.delete(k);seenGone.delete(k);meant.delete(v.i);return}
   if(hurt[v.k]||heldBack.has(k)){now.set(k,v);return}
   if(seenGone.has(k)||meant.has(v.i)||born.has(k)){seenGone.add(k);c.del.push({k:v.k,i:v.i});any=true;return}
   (gone[v.k]=gone[v.k]||[]).push(k)});
  Object.keys(gone).forEach(function(kind){var G=gone[kind],all=0;last.forEach(function(v){if(v.k===kind)all++});
   if(G.length>=HOLD||G.length>1&&G.length===all){G.forEach(function(k){heldBack.add(k);now.set(k,last.get(k))});owed.held+=G.length}
   else G.forEach(function(k){seenGone.add(k);c.del.push({k:kind,i:last.get(k).i});any=true})});
  c.seeds=Array.from(seeds);var sj=c.seeds.join('\n');if(!any&&sj===kept)return null;if(vaultOpen)c.vault=true;return{c:c,now:now,sj:sj}}
 /* what the owner has to be told, said once, in plain words */
 function tell(){try{var m=[];if(owed.trip){owed.trip=false;m.push('Some changes could not be saved. Close the app and open it again')}
   if(owed.held){m.push('To be safe, '+(owed.held===1?'1 thing was':owed.held+' things were')+' not removed from the phone. Open the app again to see them');owed.held=0}
   if(m.length&&hooks.say){hooks.say(m[0]);if(m[1])setTimeout(function(){try{hooks.say(m[1])}catch(e){}},5200)}}catch(e){}}
 function look(){try{return diff()}catch(e){if(!tripped.has('*')){tripped.add('*');owed.trip=true}return false}finally{tell()}}
 /* the phone is handed a change. if the door itself fails, that is a save that failed, not a saver that stops */
 function send(k,text){clearTimeout(dog);dog=setTimeout(function(){if(waiting&&waiting.n===k)sync()},STALE+500);try{app.save(k,text)}catch(e){done(k,false)}}
 var STALE=60000;/* an answer that has not come in a minute is not coming: ask again. the same change twice does no harm */
 function sync(){if(!ready||broken)return;if(waiting){if(Date.now()-waiting.at<STALE){look();/* while the phone is busy (a long backup) it still notes what goes, one thing at a time, so that is never taken for a list that came back short */return}waiting=null}var d=look();if(!d){if(d===null)solo=false;return}if(solo&&d.c.put.length){var r=d.c.put[0];waiting={n:++n,one:r,at:Date.now()};return send(n,JSON.stringify({put:[r],pos:[],del:[]}))}solo=false;waiting={n:++n,now:d.now,sj:d.sj,at:Date.now()};send(n,JSON.stringify(d.c))}
 function done(k,ok){if(!waiting||waiting.n!==k)return;var w=waiting;waiting=null;clearTimeout(dog);if(w.one){var k1=w.one.k+'|'+w.one.i;if(ok)last.set(k1,w.one);else{if(!bad.size)setTimeout(function(){bad.clear();fails=1;sync()},60000);bad.set(k1,w.one.d)}return soon(10)}
  if(ok){last=w.now;kept=w.sj;fails=0;return soon(60)}
  if(++fails>=2)solo=true;if(fails===2||fails%5===0)hooks.say('Something could not be saved. Still trying');setTimeout(sync,Math.min(30000,1000*Math.pow(2,fails)))}
 function flush(){if(!ready||broken)return true;var d=look();if(!d)return d===null;var ok=false;try{ok=!!app.saveNow(JSON.stringify(d.c))}catch(e){}if(ok){last=d.now;kept=d.sj;waiting=null}return ok}
 function soon(ms){clearTimeout(timer);timer=setTimeout(sync,ms)}
 /* a tap, a key or a drag is the only way anything changes. some changes land after a short animation, so it looks twice */
 function touched(){soon(350);clearTimeout(again);again=setTimeout(sync,1600)}
 ['click','pointerup','keyup','input','change'].forEach(function(e){addEventListener(e,touched,{capture:true,passive:true})});
 document.addEventListener('visibilitychange',function(){if(document.hidden)flush()});addEventListener('pagehide',flush);

 function watch(g,h){get=g;hooks=h;
  if(!broken&&!S.first)S.rows.forEach(function(r){last.set(r.k+'|'+r.i,{k:r.k,i:r.i,p:-1,d:JSON.stringify(r.d)})});
  /* positions were stored in this order */
  var seen={};last.forEach(function(v){v.p=seen[v.k]=(seen[v.k]===undefined?-1:seen[v.k])+1});
  vaultSeeds=g.vault().slice();g.vault().length=0;ready=true;rows=S.rows=null;
  if(broken)h.say('Your saved things could not be opened. Close the app and open it again'+(S.copies&&S.copies.length?'. If that does not help: Settings, Restore':''));else{setTimeout(sync,1500);if(!S.first)setTimeout(keepOwn,8000)}
  if(!broken&&S.unread)h.say((S.unread===1?'1 thing':S.unread+' things')+' could not be read. Nothing was removed from the phone')}
 /* the phone had to put an older table in place of a damaged one while this page was up. what the page holds is newer: all of it is saved again.
    'go': it is, and the page may load anew. 'stay': something is still being written or typed, so the page stays */
 function mended(){if(!ready||broken)return 'stay';last.forEach(function(v,k){if(v.k!=='vault')last.delete(k)});kept='';waiting=null;var ok=flush(),busy=true;try{busy=!!(hooks.typing&&hooks.typing())}catch(e){}if(ok&&!busy&&!picBusy.size&&!lone.size&&!bad.size)return 'go';soon(10);return 'stay'}

 /* a new photo: the picture is on the phone before the want points at it */
 var told=new Map();function picture(o,url,cb){if(broken)return;var k0=/^\/pic\/([\w-]+)$/.exec(String(url));if(k0){picBusy.delete(o);seedOf.delete(o);picOf.set(o,k0[1]);if(cb)cb(true);return soon(10)}var sw=seedWas.get(o);if(sw&&sw[1]===url){picBusy.delete(o);picOf.delete(o);seedOf.set(o,sw[0]);return soon(10)}var id=uid();if(cb)told.set(id,cb);picBusy.set(o,id);seedOf.delete(o);
  fetch(url).then(function(r){return r.blob()}).then(function(b){return new Promise(function(y,x){var f=new FileReader();f.onload=function(){y(f.result)};f.onerror=x;f.readAsDataURL(b)})}).then(function(u){app.savePic(id,u.slice(u.indexOf(',')+1))}).catch(function(){picDone(id,false)})}
 /* a photo that came inside the app is saved as his own, so the thing keeps it whatever a later version brings. quiet: he did nothing */
 var own=new Set();function keepOwn(){if(broken||!ready||!get.want)return;get.want().forEach(function(o){var w=seedWas.get(o);if(!seedOf.has(o)||picOf.has(o)||picBusy.has(o)||o.cut||!w||w[1]!==o.s||!/^data:image\/(jpeg|png|webp);base64,/.test(o.s))return;var id=uid();own.add(id);picBusy.set(o,id);app.savePic(id,o.s.slice(o.s.indexOf(',')+1))})}
 /* a picture that belongs to a line of a note. the phone does one thing after another, so it is there before the note that names it */
 var doors={},doorN=0,lone=new Map();function addPic(id,u,cb){if(broken)return;var k=u.indexOf(';base64,');if(k<0)return cb(false);lone.set(id,cb);app.savePic(id,u.slice(k+8))}
 /* the original file of a paper, byte for byte: a File he picked, or the place of something another app shared. cb(id), or cb('') when it could not be kept */
 function file(x,cb){if(broken)return cb('');var id=uid();lone.set(id,function(ok){cb(ok?id:'')});if(typeof x==='string'){try{app.keepFile(id,x)}catch(e){picDone(id,false)}return}
  var f=new FileReader();f.onerror=function(){picDone(id,false)};f.onload=function(){var u=String(f.result),k=u.indexOf(';base64,');if(k<0)return picDone(id,false);try{app.savePic(id,u.slice(k+8))}catch(e){picDone(id,false)}};f.readAsDataURL(x)}
 function picDone(id,ok){if(own.delete(id)&&!ok){picBusy.forEach(function(v,o){if(v===id)picBusy.delete(o)});return}var c=told.get(id);if(c){told.delete(id);setTimeout(function(){c(!!ok,ok?id:'')},0)}var g=lone.get(id);if(g){lone.delete(id);g(ok);return soon(10)}picBusy.forEach(function(v,o){if(v!==id)return;picBusy.delete(o);if(ok){picOf.set(o,id);if(sent.has(o))shown.set(o,sent.get(o));return soon(10)}
   /* the picture is not on the phone. a thing that was never saved and is nothing without its picture (a paper's page, a piece) is taken
      back by the page, so no blank one is written (MC-069). a thing that is already saved stays, with the picture it had */
   var i=ids.get(o),old=picOf.has(o)||seedOf.has(o)||!!i&&Object.keys(get).some(function(k){return last.has(k+'|'+i)}),out=false;
   if(!old&&hooks.lost)try{out=hooks.lost(o)===true}catch(e){}
   hooks.say(out?'That photo could not be saved, so it was not added. Add it again':'That photo could not be saved. Add it again');soon(10)})}

 /* a photo without its background, made on the phone. from: a canvas. cb(picture, why). an answer that never comes is a no */
 var cuts={},cutN=0;function canCut(){try{return !broken&&!!(app.canCut&&app.canCut())}catch(e){return false}}
 function cutOut(from,cb){var n=++cutN;cuts[n]=cb;setTimeout(function(){cutDone(n,'','wait')},45000);try{var u=from.toDataURL('image/jpeg',.95);/* far quicker to write than webp */app.cutOut(n,u.slice(u.indexOf(',')+1))}catch(e){cutDone(n,'','fail')}}
 function cutDone(n,u,why){var cb=cuts[n];if(!cb)return;delete cuts[n];cb(u,why)}
 /* small facts that belong with the saved things and their backup, such as the highest collectible number ever given */
 function mark(k,v){var p='#'+k+'=',was='';seeds.forEach(function(s){if(s.indexOf(p)===0)was=s.slice(p.length)});if(v===undefined)return was;if(String(v)===was)return;seeds.delete(p+was);seeds.add(p+v)}

 return{canCut:canCut,cutOut:cutOut,cutDone:cutDone,file:file,addPic:addPic,old:old,olds:function(n,L){var g=oldWait[n];delete oldWait[n];if(g)g(L)},mark:mark,picId:function(o){return picOf.get(o)||''},picNow:function(o){return picBusy.has(o)?'':picOf.get(o)||''},/* the picture it has now, not the one before it while a new one is still on its way */load:load,one:one,touched:touched,same:function(a,b){if(ids.has(a))ids.set(b,ids.get(a))},watch:watch,done:done,sync:sync,flush:flush,picture:picture,
  /* the page took these out on purpose, however many they are (a paper and its pages, notes removed for good) */
  removed:function(L){(Array.isArray(L)?L:[L]).forEach(function(o){var i=o&&typeof o==='object'?ids.get(o):'';if(i)meant.add(i)})},noPicture:function(o){picOf.delete(o);picBusy.delete(o);soon(10)},picDone:picDone,copies:S.copies,broken:broken,
  say:function(t){if(hooks.say)hooks.say(t)},picked:function(){hooks.picked()},
  /* which saved thing this is, when the phone asks for one by name. when the last backup was made by hand */
  id:function(o){return ids.get(o)||''},backupAt:function(){return bk},backedUp:function(t){bk=+t||bk;if(hooks.backed)hooks.backed()},
  /* a reminder was switched on: the phone asks, once, whether it may show notifications. cb(false) when it may not */
  remindAsk:function(cb){if(!app.remindAsk)return cb(true);var k=++doorN;doors[k]=cb;app.remindAsk(k)},remindOk:function(){return!app.remindOk||app.remindOk()},
  state:function(){return{busy:picBusy.size+lone.size,ready:ready,waiting:!!waiting,kept:last.size,bad:bad.size,fails:fails,vault:vaultOpen,dirty:(function(){try{return!!diff()}catch(e){return false}})()}},
  mended:mended,
  /* whether this thing, as it was last looked at, is on the phone */
  has:function(o){var i=ids.get(o);return!!i&&!picBusy.has(o)&&Object.keys(get).some(function(k){return last.has(k+'|'+i)})},
  /* the vault: nothing of it is in the page until the phone has checked it is you */
  door:function(cb){var k=++doorN;doors[k]=cb;app.door(k)},doorOpen:function(k,ok){var g=doors[k];delete doors[k];if(g)g(ok)},
  isOpen:function(){return vaultOpen},
  openVault:function(cb){if(broken)return cb(false);if(vaultDone)return;vaultDone=cb;vaultBy='finger';app.openVault()},
  vault:function(r,x){var cb=vaultDone,V=get.vault();vaultDone=null;if(!r)return cb&&cb(false);if(!cb)return vaultOpen?0:app.closeVault();/* a second answer never shuts what is open */
   V.length=0;last.forEach(function(v,k){if(v.k==='vault')last.delete(k)});
   if(!r.length&&!S.vault)vaultSeeds.forEach(function(o){V.push(o)});
   r.forEach(function(x,p){V.push(back('vault',x));last.set('vault|'+x.i,{k:'vault',i:x.i,p:p,d:JSON.stringify(x.d)})});
   S.vault=true;vaultOpen=true;cb(true,x);soon(50)},
  /* the other way in: the three dial numbers. they are only handed over, never kept here. cb(true, how it stands) or cb(false, why, how long to wait, whether the next wrong one brings a wait) */
  vaultDoor:function(){try{return JSON.parse(app.vaultDoor()||'null')}catch(e){return null}},
  openNumbers:function(a,cb){if(broken)return cb(false,'fault');if(vaultDone)return cb(false,'busy');vaultDone=cb;vaultBy='dial';try{app.openNumbers(a[0],a[1],a[2])}catch(e){vaultDone=null;cb(false,'fault')}},
  vaultNo:function(why,ms,last){if(vaultBy==='finger'&&why!=='lost')return;/* a late word about numbers he gave up is not the finger's answer (MC-094) */var cb=vaultDone;vaultDone=null;if(cb)cb(false,why,ms,last)},
  cancelNumbers:function(){vaultDone=null;app.cancelNumbers()},
  makeNumbers:function(a,cb){var k=++doorN;doors[k]=cb;app.makeNumbers(k,a[0],a[1],a[2])},undoNumbers:function(cb){var k=++doorN;doors[k]=cb;app.undoNumbers(k)},againFinger:function(cb){var k=++doorN;doors[k]=cb;app.againFinger(k)},cover:function(on){if(app.cover)app.cover(!!on)},
  closeVault:function(){if(!vaultOpen)return;if(!flush())hooks.say('The last Vault change could not be saved');vaultOpen=false;get.vault().length=0;last.forEach(function(v){if(v.k==='vault')v.d=''});app.closeVault()},
  /* the daily copy. the phone does it by itself; the page only switches it and tells how it went */
  daily:function(){try{return JSON.parse(app.dailyState()||'null')}catch(e){return null}},dailyIs:function(s){if(hooks.daily)hooks.daily(s)},dailyOn:function(p){flush();app.dailyOn(p)},dailyPick:function(){app.dailyPick()},dailyUnpick:function(){app.dailyUnpick()},dailyNow:function(any){flush();app.dailyNow(!!any)},dailyOff:function(){app.dailyOff()},
  /* new versions of the app. the phone looks and downloads; the page only tells and asks */
  upd:function(){try{return app.updState?JSON.parse(app.updState()||'null'):null}catch(e){return null}},updIs:function(s){if(hooks.upd)hooks.upd(s)},updLook:function(){app.updLook()},updGet:function(){keepOwn();flush();app.updGet()},updTell:function(on){app.updTell(!!on)},updSeen:function(){app.updSeen()},
  backup:function(p){flush();app.backup(p)},pick:function(){app.pickBackup()},restore:function(p){flush();app.restore(p)},restoreCopy:function(f){flush();ready=false;app.restoreCopy(f)},goOn:function(){ready=true;soon(10)}}})();