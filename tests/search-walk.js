/* Walks through search as a person would, in the preview (http://localhost:8765/). It waits for each thing to happen, so it also works while the window is hidden.
   Made-up samples only. Paste into the page, then: await walk() */
(function(){
 var M=document.querySelector('iframe').contentWindow,D=M.document,$=function(i){return D.getElementById(i)},R=M.mancave.rooms;
 /* a hidden window hardly draws. this keeps the app's own clock running */
 function steady(w){if(!w||w._steady)return;w._steady=1;var c=new MessageChannel(),L=[],id=0,on=false,last=0;function go(){if(!on){on=true;c.port2.postMessage(0)}}c.port1.onmessage=function(){on=false;var t=w.performance.now();if(L.length&&t-last>=15){last=t;var N=L;L=[];N.forEach(function(x){try{x[1](t)}catch(e){console.error(e)}})}if(L.length)go()};w.requestAnimationFrame=function(f){L.push([++id,f]);go();return id};w.cancelAnimationFrame=function(i){L=L.filter(function(x){return x[0]!==i})}}
 function nap(){return new Promise(function(r){var c=new MessageChannel(),t=performance.now();c.port1.onmessage=function(){performance.now()-t>30?r():c.port2.postMessage(0)};c.port2.postMessage(0)})}
 async function until(what,f,ms){var t=performance.now();while(performance.now()-t<(ms||5000)){var v=false;try{v=f()}catch(e){}if(v)return true;await nap()}bad.push('waited in vain: '+what);return false}
 var bad=[],ok=[];window.walked={ok:ok,bad:bad};function yes(what,v){(v?ok:bad).push(what)}
 function shown(){return[].map.call(D.querySelectorAll('#results .tl:not(.no)'),function(b){return b.getAttribute('aria-label')})}
 function esc(){M.dispatchEvent(new M.KeyboardEvent('keydown',{key:'Escape'}))}
 async function type(v){$('q').value=v;$('q').dispatchEvent(new M.Event('input'));for(var i=0;i<4;i++)await nap()}
 async function tap(name){var b=[].filter.call(D.querySelectorAll('#results .tl:not(.no)'),function(b){return b.getAttribute('aria-label').indexOf(name)===0})[0];if(!b){bad.push('no find called '+name+' among '+shown());return false}b.click();return true}
 function open(){return M.mancave.cave().open&&M.mancave.cave().p===1}function shut(){return!M.mancave.cave().open}function at(s){return M.mancave.at().section===s&&!M.mancave.at().moving}
 /* a person looks at what opened before closing it. the app notices an opened thing once a frame, so closing it in the very instant it opens is something only a script can do */
 async function look(){for(var i=0;i<12;i++)await nap()}
 async function visit(q,name,page,opened,close){await type(q);if(!await tap(name))return;await until(name+' opens',function(){return shut()&&at(page)&&opened()});await look();await close();await until(name+': back in the search',open);yes(name+': same words waiting',$('q').value===q&&shown().some(function(s){return s.indexOf(name)===0}))}
 window.walk=async function(){[M].concat(['notes','wear','people'].map(R.win)).forEach(steady);(function g(){if(M.gsap)M.gsap.ticker.tick();if(!walked.end)M.requestAnimationFrame(g)})();var kept=M.localStorage.getItem('mancave-recent'),nw=R.win('notes'),pw=R.win('people'),ww=R.win('wear');M.localStorage.removeItem('mancave-recent');
  $('oo').click();yes('typing works from the first moment',D.activeElement===$('q'));await until('search opens',open);
  yes('the vault is only a door',M.FIND.all().filter(function(e){return e.s===1}).length===0);await type('vault');yes('vault shows its door only',shown().length===1);
  await type('coffee');await visit('coffee','Road trip','Notes',function(){return!nw.document.getElementById('note').hidden&&nw.CSS.highlights.get('find')},async function(){yes('the word is lit in the note',Array.from(nw.CSS.highlights.get('find')||[]).some(function(r){return/coffee/i.test(r.toString())}));nw.demo.shut()});
  await visit('coffee','Maya','My People',function(){return pw.demo.at().open},async function(){pw.demo.hide()});
  await visit('charger','Phone charger','Needs',function(){return D.querySelector('.item.open')},async function(){esc()});
  await visit('goal bike','Bike','Finance',function(){return!$('edit').hidden},async function(){esc()});
  /* a find you walked away from must not open later */
  await type('bike');await tap('Bike');M.mancave.goTo(0);await until('home again',function(){return at('Home')});for(var j=0;j<140;j++)await nap();yes('nothing opens after you left',$('edit').hidden&&at('Home')&&shut());$('oo').click();await until('search opens again',open);
  
  await visit('sneakers','Shoes','Wear',function(){return ww.demo.at().wall==='Shoes'},async function(){M.mancave.again()});
  await visit('Watch','Watch','Watch',function(){return true},async function(){M.mancave.goTo(0);await until('home',function(){return at('Home')});$('oo').click();await type('Watch')});
  await type('camera');await tap('Film camera');await until('want opens on top',function(){return!$('want').hidden});yes('search stays underneath',M.mancave.cave().open);esc();await until('want shuts',function(){return $('want').hidden});yes('still in the search',M.mancave.cave().open&&$('q').value==='camera');
  await type('intersteller');await tap('Interstellar');await until('film opens on top',function(){return M.mancave.at().detail});esc();await until('film shuts',function(){return!M.mancave.at().detail});yes('still in the search after a film',M.mancave.cave().open);
  $('cx').click();for(var i=0;i<4;i++)await nap();var rec=[].map.call(D.querySelectorAll('#recent button'),function(b){return b.textContent});yes('last searches show, newest first: '+rec,rec[0]==='intersteller'&&rec.length===7&&rec.indexOf('vault')<0);
  D.querySelector('#recent button').click();for(i=0;i<4;i++)await nap();yes('a last search runs again',$('q').value==='intersteller'&&shown()[0].indexOf('Interstellar')===0);$('cx').click();
  D.querySelector('#recent button:last-child').click();yes('cleared',M.localStorage.getItem('mancave-recent')===null&&$('recent').hidden);$('toast').lastChild.click();yes('undo brings them back',!!M.localStorage.getItem('mancave-recent'));
  /* changes while it is open */
  var o=nw.demo.N.filter(function(o){return o.t==='Road trip'})[0];await type('good coffee');yes('found before',shown().some(function(s){return/^Road trip/.test(s)}));o.lk=1;await until('a locked note loses its words',function(){return!shown().some(function(s){return/^Road trip/.test(s)})});await type('road trip');yes('its title is still found, with no line',shown()[0]==='Road trip, Notes');
  await type('');yes('a search that finds nothing now is not offered',M.FIND.search('good coffee').length===0);delete o.lk;o.del=Date.now();await type('road trip');await until('a removed note is gone',function(){return!shown().some(function(s){return/^Road trip/.test(s)})});delete o.del;await until('and back after undo',function(){return shown().some(function(s){return/^Road trip/.test(s)})});
  o.ar=1;await until('archived is marked',function(){return shown().indexOf('Road trip, Notes, archived')>=0});delete o.ar;
  await type('50000');yes('amounts are not found',!shown().length);yes('nothing found is said plainly: '+$('cnone').textContent,!$('cnone').hidden);await type('<img src=x onerror=alert(1)>');yes('odd signs do no harm',!D.querySelector('#cnone img,#results img[src=x]'));
  await type('coffee');esc();await until('search shuts',shut);yes('and leaves you where you were',at('Home'));
  /* locked while the search is shut: its words and the last search that only it answered go at once */
  M.localStorage.setItem('mancave-recent',JSON.stringify(['good coffee']));o.lk=1;M.mancave.hush();await until('a locked note takes its last search with it',function(){return M.localStorage.getItem('mancave-recent')===null&&!D.querySelector('#results .tl.w')});delete o.lk;M.mancave.hush();for(j=0;j<20;j++)await nap();
  /* from another page, holding Home */
  M.mancave.goTo(3);await until('music',function(){return at('Music')});var h=$('home');h.dispatchEvent(new M.PointerEvent('pointerdown',{bubbles:true,button:0}));await until('holding Home opens search',open);h.dispatchEvent(new M.PointerEvent('pointerup',{bubbles:true}));h.click();for(i=0;i<6;i++)await nap();yes('letting go does not go Home',open()&&at('Music')&&D.activeElement===$('q'));esc();await until('shuts',shut);yes('and you are still in Music',at('Music'));
  h.dispatchEvent(new M.PointerEvent('pointerdown',{bubbles:true,button:0}));h.dispatchEvent(new M.PointerEvent('pointerup',{bubbles:true}));h.click();await until('a short tap still goes Home',function(){return at('Home')});
  /* the notes page's own find gives the same answer */
  var a=M.FIND.search('cofee',6).map(function(r){return r.e.d.t});M.mancave.goTo(6);await until('notes',function(){return at('Notes')});var nq=nw.document.querySelector('input[type=search]')||nw.document.getElementById('q');yes('notes find is there',!!nq);
  if(kept===null)M.localStorage.removeItem('mancave-recent');else M.localStorage.setItem('mancave-recent',kept);M.mancave.goTo(0);walked.end=true;return{ok:ok.length,bad:bad,same:a}}
})();
