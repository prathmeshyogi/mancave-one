/* Tests for the part of the page that saves (android-app\store.js), with a made-up phone behind it. Made-up things only.
   This file is one function. Give it the text of store.js; it answers with what failed:
     var T=eval(textOfThisFile); var r=await T(textOfStoreJs);   ->  {ran:.., ok:.., failed:[{name:.., why:..}]}
   Nothing here touches the real page, the real phone or real time: the saver runs inside a made-up window with its own clock.
   The phone here does what Store.apply does: a change lands whole or not at all, kinds and ids are checked, the vault needs to be open. */
(function(SRC){
 var KINDS=['film','album','song','need','want','collect','doc','docpage','product','place','note','wear','person','vault','money','goal','card'],
  GROWS={film:1,album:1,song:1,want:1,collect:1,doc:1,docpage:1,product:1,place:1},UN=0;
 function phone(){return{rows:new Map(),seeds:null,vault:false,pics:new Map(),olds:[]}}
 function world(ph,opt){opt=opt||{};
  var W={ph:ph||phone(),now:17e11,T:[],tn:0,said:[],saves:[],nows:[],picAsked:[],lost:[],L:{},ev:{},dev:{},open:false,refuse:null,quiet:false,throwSave:false,picFail:false,picQuiet:false,fetchFail:false,finger:true,get:null,onLost:null},M;
  function setT(f,ms){var a=[].slice.call(arguments,2);W.T.push({at:W.now+(+ms||0),f:f,a:a,id:++W.tn});return W.tn}
  function clearT(id){W.T=W.T.filter(function(t){return t.id!==id})}
  /* the made-up clock: runs everything that falls due, in order */
  W.tick=function(ms){var end=W.now+ms,guard=0;for(;;){var due=W.T.filter(function(t){return t.at<=end}).sort(function(a,b){return a.at-b.at||a.id-b.id})[0];if(!due)break;if(++guard>20000)throw new Error('the clock never comes to rest');clearT(due.id);W.now=Math.max(W.now,due.at);due.f.apply(null,due.a)}W.now=end};
  function FD(a){return arguments.length?new Date(a):new Date(W.now)}FD.now=function(){return W.now};
  function apply(json){var c=JSON.parse(json),R=new Map(W.ph.rows);if(W.refuse&&W.refuse(c))return false;
   try{(c.put||[]).forEach(function(r){if(KINDS.indexOf(r.k)<0||!/^[A-Za-z0-9-]{1,64}$/.test(r.i)||typeof r.p!=='number')throw 0;if(r.k==='vault'&&!W.open)throw 0;var d=JSON.parse(r.d);if(!d||typeof d!=='object'||Array.isArray(d))throw 0;R.set(r.k+'|'+r.i,{k:r.k,i:r.i,p:r.p,d:r.d})});
    (c.pos||[]).forEach(function(r){var x=R.get(r.k+'|'+r.i);if(x)R.set(r.k+'|'+r.i,{k:x.k,i:x.i,p:r.p,d:x.d})});
    (c.del||[]).forEach(function(r){if(KINDS.indexOf(r.k)<0)throw 0;if(r.k==='vault'&&!W.open)throw 0;R.delete(r.k+'|'+r.i)})}catch(e){return false}
   W.ph.rows=R;if(c.seeds)W.ph.seeds=c.seeds;if(c.vault)W.ph.vault=true;return true}
  function rowsOf(vault){var a=[];W.ph.rows.forEach(function(r){if((r.k==='vault')===vault)a.push(r)});a.sort(function(x,y){return x.k<y.k?-1:x.k>y.k?1:x.p-y.p});return a.map(function(r){var o={k:r.k,i:r.i,d:JSON.parse(r.d)};if(r.k==='note')o.c=W.now;return o})}
  W.app={save:function(n,j){W.saves.push(JSON.parse(j));if(W.throwSave)throw new Error('bridge');if(W.quiet)return;setT(function(){M.done(n,apply(j))},1)},
   saveNow:function(j){W.nows.push(JSON.parse(j));if(W.throwSave)throw new Error('bridge');return apply(j)},
   savePic:function(id,b){W.picAsked.push(id);if(W.picQuiet)return;setT(function(){var ok=!W.picFail;if(ok)W.ph.pics.set(id,b);M.picDone(id,ok)},1)},
   keepOld:function(i,d){W.ph.olds.push([i,d])},olds:function(n){setT(function(){M.olds(n,[])},1)},
   door:function(k){setT(function(){M.doorOpen(k,W.finger)},1)},
   openVault:function(){setT(function(){if(!W.finger)return M.vault(null);W.open=true;M.vault(rowsOf(true))},1)},
   closeVault:function(){W.open=false},backup:function(){},pickBackup:function(){},restore:function(){},restoreCopy:function(){}};
  function fetchFake(u){return W.fetchFail?Promise.reject(new Error('no')):Promise.resolve({blob:function(){return Promise.resolve({u:u})}})}
  function FR(){}FR.prototype.readAsDataURL=function(){this.result='data:image/jpeg;base64,TUFERVVQ';this.onload()};
  W.boot=function(s){s=s||{};
   var win={MancaveApp:W.app,MANCAVE_SAVED:opt.broken?{broken:true,seeds:[],rows:[],copies:opt.copies||[]}:{unread:opt.unread||0,hurt:opt.hurt||[],first:W.ph.seeds===null,seeds:W.ph.seeds||[],vault:W.ph.vault,backup:0,copies:[],rows:rowsOf(false)}};
   W.doc={hidden:false,addEventListener:function(e,f){(W.dev[e]=W.dev[e]||[]).push(f)}};
   M=W.M=new Function('window','document','addEventListener','setTimeout','clearTimeout','crypto','fetch','FileReader','Date',SRC+'\n;return window.MCS')(win,W.doc,function(e,f){(W.ev[e]=W.ev[e]||[]).push(f)},setT,clearT,{randomUUID:function(){return 'id-'+(++UN)}},fetchFake,FR,FD);
   KINDS.forEach(function(k){if(k==='vault'){W.L.vault=(s.vault||[]).slice();return}if(k==='money'){W.L.money=[M.one('money',s.money||{a:1000,d:0})];return}W.L[k]=M.load(k,(s[k]||[]).slice(),!!GROWS[k])});
   var g={};KINDS.forEach(function(k){g[k]=function(){return W.get&&W.get[k]?W.get[k]():W.L[k]}});
   M.watch(g,{say:function(t){W.said.push(t)},backed:function(){},picked:function(){},typing:function(){return!!W.typing},lost:function(o){W.lost.push(o);return W.onLost?W.onLost(o):false}});return W};
  W.touch=function(){(W.ev.click||[]).forEach(function(f){f({})})};
  W.settle=function(){W.touch();W.tick(2500)};
  W.hide=function(){W.doc.hidden=true;(W.dev.visibilitychange||[]).forEach(function(f){f()});W.doc.hidden=false};
  W.again=function(s){return world(W.ph,opt).boot(s)};
  W.count=function(k){var n=0;W.ph.rows.forEach(function(r){if(r.k===k)n++});return n};
  W.rows=function(k){var a=[];W.ph.rows.forEach(function(r){if(r.k===k)a.push(r)});a.sort(function(x,y){return x.p-y.p});return a.map(function(r){return JSON.parse(r.d)})};
  W.sent=function(){return W.saves.length+W.nows.length};
  W.heard=function(re){return W.said.filter(function(t){return re.test(t)}).length};
  return W}
 function samples(){var notes=[];for(var i=0;i<10;i++)notes.push({t:'Made-up note '+i,l:[['p','Made-up line '+i]],at:17e11-i});
  return{film:[{t:'Made-up film A',r:7.1,me:0,c:1,a:10,b:20},{t:'Made-up film B',r:6,me:0,c:2,a:11,b:21}],album:[{t:'Made-up album',m:'Nobody',a:1,b:2,on:false}],song:[{t:'Made-up song',m:'Nobody',sp:'https://open.spotify.com/track/x',cv:'https://image-cdn-ak.spotifycdn.com/image/x',a:1,b:2,on:false}],
   need:[{t:'Made-up need 1',done:false},{t:'Made-up need 2',done:false},{t:'Made-up need 3',done:true}],want:[{t:'Made-up want',s:'data:image/svg+xml,made-up',cut:'data:image/svg+xml,made-up',got:0}],goal:[{n:'Made-up goal',t:50000,s:100}],card:[{name:'Made-up card',q:0}],note:notes,vault:[['Made-up bank',[['Login','sample-user']]]]}}
 /* a world that has been started once with the samples and then opened again, as on any day after the first */
 function later(){var W=world().boot(samples());W.tick(3000);return W.again(samples())}
 function yes(c,why){if(!c)throw new Error(why)}
 function eq(a,b,why){a=JSON.stringify(a);b=JSON.stringify(b);if(a!==b)throw new Error(why+': '+a+' is not '+b)}
 function micro(){var p=Promise.resolve();for(var i=0;i<20;i++)p=p.then(function(){});return p}
 var STAMP='2026-12-29T11:55:00Z',ODD='2026-99-99T99:99:99Z';
 /* one of every kind, with every field the saver knows */
 function full(){var d=new Date(Date.UTC(1990,0,1,18,30));return{
  film:{t:'Made-up film',r:7.5,me:6,c:3,a:12,b:34,y:2001,on:true,go:true,w:2},album:{t:'Made-up album',m:'Nobody',sp:'https://open.spotify.com/album/x',cv:'https://image-cdn-ak.spotifycdn.com/image/y',a:5,b:6},
  song:{t:'Made-up song',m:'Nobody',sp:'https://open.spotify.com/track/x',cv:'https://image-cdn-ak.spotifycdn.com/image/z',a:7,b:8},need:{t:'Made-up need',done:true},goal:{n:'Made-up goal',t:9000,s:10},
  card:{name:'Made-up card',num:'0000 0000 0000 0000',who:'NOBODY',exp:'00/00',cvv:'000',q:1},
  note:{t:'Made-up note',l:[['p','words',false,[[0,1,'b']]],['c','a box',true],['u','https://example.com',{t:'T'}]],k:'x',g:['Made-up label'],pin:true,ct:1700000000000,at:1700000000001,ar:1,del:1700000000002,col:'Made-up group',c:2,op:1700000000003,rp:40,src:'keep',lk:1},
  doc:{id:'doc-1',t:'Made-up paper',g:'Papers',at:1700000000000},docpage:{d:'doc-1'},product:{id:'pr-1',sec:'frag',p:'own',t:'Made-up scent',b:'Nobody',sz:'50',un:'ml',r:4,at:1700000000000,x:{conc:'EDP',notes:['a','b'],las:'2026-12-01'}},
  place:{id:'pl-1',sec:'eat',t:'Made-up cafe',w:'Made-up town',m:'why',u:[{u:'https://example.com/a',s:'Example',g:'/g/1'}],who:[['Nobody','p1']],wn:'March',wd:'2027-03-01',pr:'100',pd:'2026-12-30',dish:[{t:'Made-up dish',h:'hot',r:4.5,ok:1}],tags:['x'],been:1,r:3.5,rm:'again',pw:'their words',lk:2,at:1700000000000},
  collect:{t:'Made-up piece',at:1700000000000,n:7,gr:true},want:{t:'Made-up want',got:1700000000000,wide:true,at:1700000000001,u:'https://example.com/x'},
  wear:{k:'Tops',s:'tee',c:'#112233',o:['Daily'],w:3,l:d},
  person:{t:'Made-up person',n:'A made-up phrase',h:2,c:['#111111','#222222','#333333'],g:'#444444',b:d,d:{up:[['Made-up promise','p'],['Made-up day',d,'once','7'],['Made-up yearly',d,'','1']],gifts:[['Made-up idea','Idea'],['Made-up gift','Given',d]],notes:[['Made-up words',d]],more:[['Made-up fact','Made-up value']]},f:1,rb:'1'}}}
 var FIELDS={film:['t','r','me','c','a','b','y','on','go','w'],album:['t','m','sp','cv','a','b'],song:['t','m','sp','cv','a','b'],need:['t','done'],goal:['n','t','s'],card:['name','num','who','exp','cvv','q'],note:['t','l','k','g','pin','ct','at','ar','del','col','c','op','rp','src','lk'],doc:['id','t','g','at'],docpage:['d'],product:['id','sec','p','t','b','sz','un','r','at','x'],place:['id','sec','t','w','m','u','who','wn','wd','pr','pd','dish','tags','been','r','rm','pw','lk','at'],collect:['t','at','n','gr'],want:['t','got','wide','at','u'],wear:['k','s','c','o','w','l'],person:['t','n','h','c','g','b','d','f','rb']};

 var TESTS=[
 /* ---------- how it behaves today, and must go on behaving ---------- */
 ['first start: every sample becomes a row once, nothing is deleted, the closed vault is not written',function(){
  var W=world().boot(samples());W.tick(3000);eq(W.saves.length,1,'saves');eq(W.saves[0].del.length,0,'deleted');
  eq([W.count('film'),W.count('need'),W.count('note'),W.count('want'),W.count('money'),W.count('vault')],[2,3,10,1,1,0],'rows');
  yes(W.ph.seeds.indexOf('film:Made-up film A')>=0,'sample names not kept');eq(W.rows('want')[0].seed,'want:Made-up want','a sample want keeps its built-in picture by name')}],
 ['nothing changed: nothing is sent, on any touch or on leaving',function(){
  var W=later();W.tick(5000);W.settle();W.settle();W.hide();eq(W.sent(),0,'sent');eq(W.count('note'),10,'notes')}],
 ['one changed thing sends only that thing',function(){
  var W=later();W.L.need[1].t='Made-up need, changed';W.settle();eq(W.saves.length,1,'saves');var c=W.saves[0];eq([c.put.length,c.pos.length,c.del.length],[1,0,0],'change');eq(W.rows('need')[1].t,'Made-up need, changed','on the phone')}],
 ['moving, removing and adding send only what moved, went or came',function(){
  var W=later(),L=W.L.need,a=L[0];L[0]=L[1];L[1]=a;W.settle();var c=W.saves[0];eq([c.put.length,c.pos.length,c.del.length],[0,2,0],'move');eq(W.rows('need')[0].t,'Made-up need 2','order');
  L.splice(2,1);W.settle();c=W.saves[1];eq([c.put.length,c.pos.length,c.del.length],[0,0,1],'remove');eq(W.count('need'),2,'left');
  L.unshift({t:'Made-up need, new',done:false});W.settle();c=W.saves[2];eq(c.put.length,1,'add');eq(W.rows('need').map(function(o){return o.t}),['Made-up need, new','Made-up need 2','Made-up need 1'],'all');eq(W.count('film'),2,'another kind was touched')}],
 ['every kind and every field comes back the same after a restart, and then nothing is sent',function(){
  var W=world().boot({}),F=full();W.tick(3000);Object.keys(FIELDS).forEach(function(k){F[k].zz='not a saved field';W.L[k].push(F[k])});W.settle();
  var V=W.again({});Object.keys(FIELDS).forEach(function(k){var o=V.L[k][0];yes(o,k+' did not come back');FIELDS[k].forEach(function(f){eq(o[f],F[k][f],k+'.'+f)});yes(o.zz===undefined,k+': a field that is not listed was kept')});
  V.tick(5000);V.settle();V.hide();eq(V.sent(),0,'sent after a restart')}],
 ['a row the phone refuses: the others are saved, the owner is told (once in the first half minute; it is tried again every minute), saving goes on',function(){
  var W=later();W.refuse=function(c){return c.put.some(function(r){return /POISON/.test(r.d)})};W.L.need[0].t='POISON';W.L.need[1].t='Made-up need, fine';W.L.film[0].r=9;W.settle();W.tick(30000);
  eq(W.rows('need').map(function(o){return o.t}).sort(),['Made-up need 1','Made-up need 3','Made-up need, fine'],'needs');eq(W.rows('film')[0].r,9,'film');eq(W.heard(/could not be saved\. Still trying/),1,'told');eq(W.count('note'),10,'notes')}],
 ['leaving the app writes at once',function(){
  var W=later();W.L.need[0].t='Made-up need, last word';W.hide();eq(W.nows.length,1,'written at once');eq(W.rows('need')[0].t,'Made-up need, last word','on the phone');W.tick(5000);W.settle();eq(W.saves.length,0,'sent twice')}],
 ['a photo goes to the phone before the thing that shows it',function(){
  var W=later(),o={t:'Made-up note with a photo',l:[],img:'data:image/jpeg;base64,QUJD',at:1};W.picQuiet=true;W.L.note.unshift(o);W.settle();eq(W.picAsked.length,1,'asked');eq(W.count('note'),10,'the note went first');
  W.M.picDone(W.picAsked[0],true);W.tick(200);eq(W.count('note'),11,'note');eq(W.rows('note')[0].pic,W.picAsked[0],'names its picture');W.settle();eq(W.picAsked.length,1,'sent twice');
  var V=W.again(samples());eq(V.L.note[0].img,'/pic/'+W.picAsked[0],'after a restart')}],
 ['a new piece with a picture is saved once its picture is',function(){
  var W=later(),o={t:'Made-up piece',s:'blob:made-up',at:1};W.M.picture(o,o.s);W.L.collect.unshift(o);
  return micro().then(function(){eq(W.picAsked.length,1,'asked');W.settle();eq(W.count('collect'),1,'row');eq(W.rows('collect')[0].pic,W.picAsked[0],'picture');yes(W.ph.pics.has(W.picAsked[0]),'bytes');eq(W.again(samples()).L.collect[0].s,'/pic/'+W.picAsked[0],'after a restart')})}],
 ['a find keeps its cover, its small copy and its other pictures by name, and gives them up when told',function(){
  var W=later(),o={id:'pl-9',sec:'eat',t:'Made-up cafe',s:'blob:made-up',at:1};W.M.picture(o,o.s);W.L.place.unshift(o);
  return micro().then(function(){W.settle();var id=W.picAsked[0];eq(W.rows('place')[0].pic,id,'cover');o.q='/pic/small1';o.ph=['/pic/more1','data:image/png;base64,AAAA','/pic/more2'];W.M.touched();W.settle();
   var r=W.rows('place')[0];eq([r.q,r.ph],['small1',['more1','more2']],'names');var b=W.again(samples()).L.place[0];eq([b.s,b.q,b.ph],['/pic/'+id,'/pic/small1',['/pic/more1','/pic/more2']],'after a restart');
   delete o.s;delete o.q;delete o.ph;W.M.noPicture(o);W.M.touched();W.settle();r=W.rows('place')[0];eq([r.pic,r.q,r.ph],[undefined,undefined,undefined],'given up')})}],
 ['whoever set a cover hears whether it arrived, and what it has now is not the one before',function(){
  var W=later(),o={id:'pl-8',sec:'eat',t:'Made-up cafe',s:'blob:1',at:1},H=[];W.M.picture(o,o.s,function(ok){H.push(ok)});W.L.place.unshift(o);
  return micro().then(function(){W.settle();eq(H,[true],'arrived');var a=W.picAsked[0];eq(W.M.picNow(o),a,'now');W.picFail=true;W.M.picture(o,'blob:2',function(ok){H.push(ok)});eq([W.M.picNow(o),W.M.picId(o)],['',a],'on its way');return micro()}).then(function(){W.settle();eq(H,[true,false],'refused')})}],
 ['a new paper lands whole: nothing of it is written until its last page is on the phone',function(){
  var W=later(),d={id:'doc-a',t:'Made-up paper',g:'Papers',at:1},p=[{d:'doc-a',s:'blob:1'},{d:'doc-a',s:'blob:2'}];W.picQuiet=true;W.L.doc.unshift(d);p.forEach(function(x){W.M.picture(x,x.s);W.L.docpage.push(x)});
  return micro().then(function(){eq(W.picAsked.length,2,'asked');W.settle();W.M.picDone(W.picAsked[0],true);W.settle();eq([W.count('doc'),W.count('docpage')],[0,0],'half a paper');
   W.M.picDone(W.picAsked[1],true);W.settle();eq([W.count('doc'),W.count('docpage')],[1,2],'whole paper')})}],
 ['the vault: not in the page or in any save while closed, saved when open, never deleted by closing',function(){
  var W=world().boot(samples()),ok=null;W.tick(3000);eq(W.L.vault.length,0,'in the page while closed');W.M.openVault(function(y){ok=y});W.tick(5);yes(ok===true,'did not open');eq(W.L.vault.length,1,'samples');W.settle();eq(W.count('vault'),1,'saved');yes(W.ph.vault,'marked');
  W.M.closeVault();eq(W.L.vault.length,0,'left in the page');W.settle();W.L.need[0].t='Made-up need, while closed';W.settle();eq(W.count('vault'),1,'deleted by closing');
  var V=W.again(samples());V.tick(3000);V.settle();eq(V.sent(),0,'sent');eq(V.count('vault'),1,'after a restart');V.finger=false;ok=null;V.M.openVault(function(y){ok=y});V.tick(5);yes(ok===false&&V.L.vault.length===0,'opened without the fingerprint');
  V.finger=true;V.M.openVault(function(y){ok=y});V.tick(5);eq(V.L.vault.map(function(s){return s[0]}),['Made-up bank'],'opened');V.L.vault.length=0;V.settle();eq(V.count('vault'),0,'removed while open')}],
 ['small facts kept with the saved things travel with them',function(){
  var W=later();W.M.mark('col-no',7);W.settle();yes(W.ph.seeds.indexOf('#col-no=7')>=0,'not saved');eq(W.again(samples()).M.mark('col-no'),'7','after a restart')}],
 ['a removed sample never returns, and an update never adds samples to what is his',function(){
  var W=later();W.L.film.splice(0,1);W.settle();var s=samples();s.film.push({t:'Made-up film C',r:5,me:0,c:3,a:1,b:1});s.song=[{t:'Another made-up song',m:'Nobody',a:1,b:1,on:false}];var V=W.again(s);eq(V.L.film.map(function(o){return o.t}),['Made-up film B'],'films');eq(V.L.song.map(function(o){return o.t}),['Made-up song'],'songs');V.tick(3000);eq(V.sent(),0,'sent')}],
 ['a want whose photo came inside the app gets that photo as its own, and keeps it when a later version has no such photo',function(){
  function P(){var s=samples();s.want=[{t:'Made-up photo want',s:'data:image/jpeg;base64,UEhPVE8',got:0}];return s}
  var W=world().boot(P());W.tick(3000);eq(W.rows('want')[0].seed,'want:Made-up photo want','by name at first');W=W.again(P());W.tick(12000);var r=W.rows('want')[0];eq([r.seed,W.ph.pics.get(r.pic)],[undefined,'UEhPVE8'],'its own picture');
  var V=W.again(samples());eq(V.L.want.length,1,'wants');eq(V.L.want[0].s,'/pic/'+r.pic,'after the update');V.tick(12000);eq(V.sent(),0,'sent')}],
 ['a want whose photo is not in this version keeps the name of it, so the photo comes back with a version that has it. a photo that cannot be saved is tried again, quietly',function(){
  function P(){var s=samples();s.want=[{t:'Made-up photo want',s:'data:image/jpeg;base64,UEhPVE8',got:0}];return s}
  var W=world().boot(P());W.tick(3000);var V=W.again(samples());V.tick(12000);V.L.want[0].got=5;V.settle();eq([V.rows('want')[0].seed,V.rows('want')[0].got],['want:Made-up photo want',5],'the name was lost');
  var X=world(V.ph);X.picFail=true;X.boot(P());X.tick(12000);eq([X.L.want[0].s,X.rows('want')[0].seed,X.said.length],['data:image/jpeg;base64,UEhPVE8','want:Made-up photo want',0],'a failed save');var Y=X.again(P());Y.tick(12000);yes(!!Y.rows('want')[0].pic,'not tried again')}],
  ['saved things that cannot be opened: nothing is ever written over them',function(){
  var W=world(null,{broken:true}).boot(samples());W.tick(3000);W.L.need[0].t='x';W.settle();W.hide();eq(W.sent(),0,'sent');eq(W.heard(/could not be opened/),1,'told')}],

 /* ---------- MC-059: an error inside the saver ---------- */
 ['MC-059 one thing that cannot be written down does not stop the rest, and is never taken for a removal',function(){
  var W=later();W.L.film[0].on=W.L.film[0];W.L.need[0].t='Made-up need, after the trip';W.L.film[1].t='Made-up film B, changed';W.settle();
  eq(W.rows('need')[0].t,'Made-up need, after the trip','another kind');eq(W.count('film'),2,'films');eq(W.rows('film')[1].t,'Made-up film B, changed','the same kind');eq(W.rows('film')[0].t,'Made-up film A','the one that tripped');
  W.settle();W.L.need[1].t='Made-up need, later';W.settle();W.hide();eq(W.rows('need')[1].t,'Made-up need, later','later changes');eq(W.heard(/could not be saved/),1,'told once');yes(typeof W.M.state().dirty==='boolean','state');
  delete W.L.film[0].on;W.L.film[0].t='Made-up film A, mended';W.settle();eq(W.rows('film')[0].t,'Made-up film A, mended','saved again once it is mended')}],
 ['MC-059 a page whose list fails keeps all its rows; the other pages still save',function(){
  var W=world().boot({}),F=full();W.tick(3000);W.L.wear.push(F.wear);W.L.person.push(F.person);W.settle();var V=W.again({});
  V.get={wear:function(){throw new Error('made-up failure')},person:function(){return null}};V.L.need.push({t:'Made-up need',done:false});V.settle();V.settle();V.hide();
  eq([V.count('wear'),V.count('person'),V.count('need')],[1,1,1],'rows');eq(V.heard(/could not be saved/),1,'told once');V.get=null;V.settle();eq([V.count('wear'),V.count('person')],[1,1],'after it works again')}],
 ['MC-059 something that is not a thing in a list does not stop saving or delete anything',function(){
  var W=later();W.L.need.push(null);W.L.need.push('made-up text');W.L.need[0].t='Made-up need, still saved';W.L.film[0].r=1;W.settle();eq(W.rows('need')[0].t,'Made-up need, still saved','need');eq(W.count('need'),3,'needs');eq(W.rows('film')[0].r,1,'film')}],
 ['MC-059 leaving the app with one failed kind still writes the others',function(){
  var W=later();W.L.film[0].on=W.L.film[0];W.L.need[0].t='Made-up need, on leaving';W.hide();eq(W.rows('need')[0].t,'Made-up need, on leaving','need');eq(W.count('film'),2,'films')}],
 ['MC-059 a phone bridge that fails is tried again; saving is not stuck',function(){
  var W=later();W.throwSave=true;W.L.need[0].t='Made-up need, bridge';W.settle();W.settle();W.throwSave=false;W.tick(120000);W.settle();eq(W.rows('need')[0].t,'Made-up need, bridge','saved in the end');yes(!W.M.state().waiting,'still waiting')}],
 ['MC-059 a phone that never answers is asked again after a minute',function(){
  var W=later();W.quiet=true;W.L.need[0].t='Made-up need, no answer';W.settle();eq(W.rows('need')[0].t,'Made-up need 1','not yet');W.quiet=false;W.tick(70000);W.settle();eq(W.rows('need')[0].t,'Made-up need, no answer','saved in the end');eq(W.count('need'),3,'needs')}],

 /* ---------- MC-062: text that looks like a time stamp ---------- */
 ['MC-062 text that looks like a time stamp stays text, in every kind',function(){
  var W=world().boot({}),F=full();W.tick(3000);F.note.l=[['p',STAMP],['p',ODD]];F.note.t=STAMP;F.film.t=STAMP;F.person.d.more=[['Made-up fact',STAMP]];F.person.d.up[0][0]=STAMP;F.person.n=ODD;F.wear.s=STAMP;
  ['note','film','person','wear'].forEach(function(k){W.L[k].push(F[k])});W.settle();var V=W.again({}),n=V.L.note[0],p=V.L.person[0];
  eq([n.t,n.l[0][1],n.l[1][1],V.L.film[0].t,p.d.more[0][1],p.d.up[0][0],p.n,V.L.wear[0].s],[STAMP,STAMP,ODD,STAMP,STAMP,STAMP,ODD,STAMP],'text');yes(typeof n.l[0][1]==='string'&&n.l[0][1].trim()===STAMP,'not text any more');
  V.tick(5000);V.settle();V.hide();eq(V.sent(),0,'written back changed');eq(V.rows('note')[0].l,[['p',STAMP],['p',ODD]],'on the phone')}],
 ['MC-062 the fields that are dates still come back as dates',function(){
  var W=world().boot({}),F=full();W.tick(3000);W.L.person.push(F.person);W.L.wear.push(F.wear);W.settle();var V=W.again({}),p=V.L.person[0],D=function(x){return x instanceof Date&&!isNaN(x)};
  yes(D(p.b),'birthday');yes(p.d.up[0][1]==='p','a promise');yes(D(p.d.up[1][1])&&D(p.d.up[2][1]),'dates');yes(p.d.gifts[0].length===2&&D(p.d.gifts[1][2]),'gift');yes(D(p.d.notes[0][1]),'note');yes(D(V.L.wear[0].l),'last worn');
  eq(+p.b,+F.person.b,'the same moment');V.tick(5000);V.settle();eq(V.sent(),0,'sent')}],

 /* ---------- MC-061 and MC-072: things that are missing from a list ---------- */
 ['MC-061 a list that comes back short does not delete what is missing; the rest still saves; the owner is told once',function(){
  var W=later();W.get={note:function(){return W.L.note.slice(0,3)}};W.L.need[0].t='Made-up need, same pass';W.settle();eq(W.count('note'),10,'notes');eq(W.rows('need')[0].t,'Made-up need, same pass','need');eq(W.heard(/not removed/),1,'told');
  W.L.note[0].t='Made-up note, changed while held';W.settle();W.settle();W.hide();eq(W.count('note'),10,'notes later');eq(W.rows('note')[0].t,'Made-up note, changed while held','changes still save');eq(W.heard(/not removed/),1,'told once');
  W.get=null;W.settle();eq(W.count('note'),10,'when the list is whole again');eq(W.sent()>0,true,'');W.L.note.splice(9,1);W.settle();eq(W.count('note'),9,'one removed on purpose afterwards');eq(W.again(samples()).L.note.length,9,'after a restart')}],
 ['MC-061 a list that comes back empty deletes nothing, and the rows are there at the next start',function(){
  var W=later();W.get={note:function(){return[]},film:function(){return[]}};W.settle();W.hide();eq([W.count('note'),W.count('film')],[10,2],'rows');var V=W.again(samples());eq([V.L.note.length,V.L.film.length],[10,2],'after a restart')}],
 ['MC-061 removing one, two or three things in the ordinary way still works',function(){
  var W=later();W.L.note.splice(0,1);W.settle();eq(W.count('note'),9,'one');W.L.note.splice(0,2);W.settle();eq(W.count('note'),7,'two');W.L.note.splice(0,3);W.settle();eq(W.count('note'),4,'three');
  W.L.goal.splice(0,1);W.settle();eq(W.count('goal'),0,'the only one of its kind');eq(W.heard(/not removed/),0,'told')}],
 ['MC-061 removals made one at a time while the phone is refusing are not mistaken for a mass removal',function(){
  var W=later();W.refuse=function(){return true};for(var i=0;i<6;i++){W.L.note.splice(0,1);W.settle()}W.refuse=null;W.tick(120000);W.settle();eq(W.count('note'),4,'notes');eq(W.heard(/not removed/),0,'told')}],
 ['MC-061 things added since the app was opened can be taken back together (Undo of an import)',function(){
  var W=later(),N=[];for(var i=0;i<8;i++)N.push({t:'Made-up import '+i,l:[],at:i+1});N.forEach(function(o){W.L.note.unshift(o)});W.settle();eq(W.count('note'),18,'added');
  W.L.note=W.L.note.filter(function(o){return N.indexOf(o)<0});W.settle();eq(W.count('note'),10,'taken back');eq(W.heard(/not removed/),0,'told')}],
 ['MC-061 MC-072 a removal the page says it means goes through, however many (old removed notes, a paper with many pages)',function(){
  var W=later(),old=W.L.note.slice(2,9);W.M.removed(old);W.L.note=W.L.note.filter(function(o){return old.indexOf(o)<0});W.settle();eq(W.count('note'),3,'notes');eq(W.heard(/not removed/),0,'told');
  W.M.removed(W.L.film[0]);W.M.removed(null);W.M.removed([{},'x']);W.L.film.splice(0,1);W.settle();eq(W.count('film'),1,'one thing')}],
 ['MC-061 a removal that was meant, then undone, is guarded again',function(){
  var W=later(),old=W.L.note.slice(0,6);W.M.removed(old);var keep=W.L.note;W.L.note=keep.filter(function(o){return old.indexOf(o)<0});W.L.note=keep;W.settle();eq(W.count('note'),10,'undone before saving');
  W.get={note:function(){return keep.slice(6)}};W.settle();eq(W.count('note'),10,'missing later, not meant');eq(W.heard(/not removed/),1,'told')}],

 /* ---------- 2026-12-29, the whole list ---------- */
 ['things removed one at a time while the phone is busy with a backup are removed, not held back',function(){
  var W=later();W.quiet=true;W.L.need[0].t='Made-up need, during a backup';W.settle();for(var i=0;i<6;i++){W.L.note.splice(0,1);W.settle()}eq(W.count('note'),10,'not yet');W.quiet=false;W.tick(130000);W.settle();
  eq(W.count('note'),4,'notes');eq(W.heard(/not removed/),0,'told');eq(W.rows('need')[0].t,'Made-up need, during a backup','the change before')}],
 ['a list that comes back short while the phone is busy is still held back',function(){
  var W=later();W.quiet=true;W.L.need[0].t='x';W.settle();W.get={note:function(){return W.L.note.slice(0,3)}};W.settle();W.quiet=false;W.tick(130000);W.settle();eq(W.count('note'),10,'notes');eq(W.heard(/not removed/),1,'told')}],
 ['a thing that could not be read is told; the money that could not be read is empty, not the sample',function(){
  var W=later(),V;W.ph.rows.forEach(function(r,k){if(r.k==='money')W.ph.rows.delete(k)});V=world(W.ph,{unread:2,hurt:['money','need']}).boot(samples());eq(V.L.money[0],{a:0,d:0},'money');eq(V.heard(/^2 things could not be read/),1,'told');V.tick(4000);V.settle();eq(V.count('need'),3,'needs')}],
 ['saved things that cannot be opened: with copies on the phone it says where they are',function(){
  var W=world(null,{broken:true,copies:['20261229-080000-daily.db']}).boot(samples());eq(W.heard(/Settings, Restore/),1,'told')}],
 ['after a repair everything the page holds is saved again; the Vault is not touched; with something typed the page stays',function(){
  var W=later(),v=W.ph.rows.size;W.L.need[0].t='Made-up need, the newest';W.ph.rows=new Map();eq(W.M.mended(),'go','answer');eq([W.ph.rows.size,W.count('note')],[v,10],'rows');eq(W.rows('need')[0].t,'Made-up need, the newest','newest');W.typing=true;eq(W.M.mended(),'stay','typing');W.typing=false;W.refuse=function(){return true};eq(W.M.mended(),'stay','refused');W.refuse=null;W.tick(60000);eq(W.count('note'),10,'afterwards')}],
 ['whether one thing is on the phone is only said when it is',function(){
  var W=later(),o={t:'Made-up need, asked',done:false};W.L.need.unshift(o);yes(!W.M.has(o),'before');W.settle();yes(W.M.has(o),'after');var p={t:'Made-up piece',s:'blob:made-up',at:1};W.picQuiet=true;W.M.picture(p,p.s);W.L.collect.unshift(p);return micro().then(function(){W.settle();yes(!W.M.has(p),'without its picture');W.M.picDone(W.picAsked[0],true);W.settle();yes(W.M.has(p),'with it')})}],

 /* ---------- MC-069: a picture that could not be saved ---------- */
 ['MC-069 a new piece whose picture cannot be saved is not created, and the owner is told',function(){
  var W=later(),o={t:'Untitled',s:'blob:made-up',at:1};W.picFail=true;W.onLost=function(x){var k=W.L.collect.indexOf(x);if(k<0)return false;W.L.collect.splice(k,1);return true};W.M.picture(o,o.s);W.L.collect.unshift(o);
  return micro().then(function(){W.settle();W.settle();W.hide();eq(W.lost.length,1,'the page was not asked to take it back');yes(W.lost[0]===o,'another thing');eq(W.count('collect'),0,'a blank piece was saved');eq(W.heard(/so it was not added/),1,'told');eq(W.again(samples()).L.collect.length,0,'after a restart')})}],
 ['MC-069 a new paper whose pages cannot be saved is not created; one that loses a page keeps the others',function(){
  var W=later(),d={id:'doc-b',t:'Untitled',g:'Papers',at:1},p=[{d:'doc-b',s:'blob:1'},{d:'doc-b',s:'blob:2'}];W.picQuiet=true;
  W.onLost=function(x){var k=W.L.docpage.indexOf(x);if(k<0)return false;W.L.docpage.splice(k,1);if(!W.L.docpage.some(function(q){return q.d===x.d}))W.L.doc=W.L.doc.filter(function(q){return q.id!==x.d});return true};
  W.L.doc.unshift(d);p.forEach(function(x){W.M.picture(x,x.s);W.L.docpage.push(x)});
  return micro().then(function(){W.settle();W.M.picDone(W.picAsked[0],true);W.M.picDone(W.picAsked[1],false);W.settle();eq([W.count('doc'),W.count('docpage')],[1,1],'the page that failed was kept blank');eq(W.rows('docpage')[0].pic,W.picAsked[0],'the good page');
   var e={id:'doc-c',t:'Untitled',g:'Papers',at:2},q={d:'doc-c',s:'blob:3'};W.L.doc.unshift(e);W.M.picture(q,q.s);W.L.docpage.push(q);return micro().then(function(){W.M.picDone(W.picAsked[2],false);W.settle();W.hide();eq([W.count('doc'),W.count('docpage')],[1,1],'a blank paper was saved');eq(W.heard(/so it was not added/),2,'told')})})}],
 ['MC-069 a picture that cannot be read from the page at all is handled the same way',function(){
  var W=later(),o={t:'Untitled',s:'blob:made-up',at:1};W.fetchFail=true;W.onLost=function(x){W.L.collect.splice(W.L.collect.indexOf(x),1);return true};W.M.picture(o,o.s);W.L.collect.unshift(o);
  return micro().then(function(){W.settle();eq(W.lost.length,1,'asked');eq(W.count('collect'),0,'saved blank')})}],
 ['MC-069 a new picture for a thing that is already saved: the thing stays, with the picture it had',function(){
  var W=later(),o={t:'Made-up piece',s:'blob:made-up',at:1};W.onLost=function(){throw new Error('must not be asked')};W.M.picture(o,o.s);W.L.collect.unshift(o);
  return micro().then(function(){W.settle();var first=W.picAsked[0];eq(W.rows('collect')[0].pic,first,'saved');W.picFail=true;o.s='blob:another';W.M.picture(o,o.s);return micro().then(function(){W.settle();W.hide();
   eq(W.lost.length,0,'asked to take back a saved thing');eq(W.count('collect'),1,'removed');eq(W.rows('collect')[0].pic,first,'its picture');eq(W.heard(/could not be saved\. Add it again/),1,'told')})})}],
 ['MC-069 a page that does not take the thing back gets the old message, and nothing is hidden from saving',function(){
  var W=later(),o={t:'Made-up want',s:'blob:made-up',got:0,at:1};W.picFail=true;W.M.picture(o,o.s);W.L.want.unshift(o);
  return micro().then(function(){W.settle();eq(W.lost.length,1,'asked');eq(W.heard(/could not be saved\. Add it again/),1,'told');eq(W.count('want'),2,'the thing on the screen is not on the phone')})}]
 ];
 var failed=[],ok=0,p=Promise.resolve();
 TESTS.forEach(function(t){p=p.then(function(){return t[1]()}).then(function(){ok++},function(e){failed.push({name:t[0],why:String(e&&e.message||e)})})});
 return p.then(function(){return{ran:TESTS.length,ok:ok,failed:failed}})})
