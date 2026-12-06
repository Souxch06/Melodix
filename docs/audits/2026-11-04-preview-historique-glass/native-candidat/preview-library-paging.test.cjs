'use strict';
// Real patched Preview shell and settings asset; fake Spotify HTTP and native bridge only.
const {test}=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const {JSDOM,VirtualConsole}=require('jsdom');
const root=process.env.MELODIX_CANDIDATE_ROOT;if(!root)throw Error('MELODIX_CANDIDATE_ROOT required');
const shell=fs.readFileSync(path.join(root,'assets/native_ui_shell.js'),'utf8');
// The reader is evaluated from melodix_settings.js right after the shell, as the app does.
const extra=fs.readFileSync(path.join(root,'assets/melodix_settings.js'),'utf8');
const tick=()=>new Promise(r=>setImmediate(r));
const ticks=async n=>{for(let i=0;i<n;i++)await tick()};
const img=w=>({url:'https://i.scdn.co/image/'+w,width:w});
const album=n=>({item:{_uri:'spotify:album:A'+n,data:{__typename:'Album',uri:'spotify:album:A'+n,name:'Album '+n,artists:{items:[{profile:{name:'Band'}},{profile:{name:'Guest'}}]},coverArt:{sources:[img(64),img(300)]}}}});
const artist=n=>({item:{_uri:'spotify:artist:R'+n,data:{__typename:'Artist',uri:'spotify:artist:R'+n,profile:{name:'Artist '+n},visuals:{avatarImage:{sources:[img(160)]}}}}});
const resp=(items,total)=>({ok:true,status:200,json:async()=>({data:{me:{libraryV3:{items,...(total===undefined?{}:{totalCount:total})}}}})});
const fail=status=>({ok:false,status});
function setup(fetch){
 const dom=new JSDOM('<!doctype html><main id="main-view"></main>',{url:'https://open.spotify.com/search',runScripts:'outside-only',virtualConsole:new VirtualConsole()});
 const w=dom.window,events=[],calls=[];let bridge=0;
 w.AndBridge={onNativeUiData:(id,data)=>events.push({id,data:JSON.parse(data)}),onNativeUiReady(){},onNativeUiRoute(){}};
 w.fetch=(url,opts)=>{calls.push({url,opts,vars:JSON.parse(opts.body).variables});return fetch(url,opts,calls.length)};
 // Only the retry (800/1600 ms) and token waits (400 ms) run.
 w.setInterval=()=>1;w.clearInterval=()=>{};w.setTimeout=(fn,ms)=>{if(ms===800||ms===1600||ms===400)setImmediate(()=>{if(w.onWait)w.onWait();fn()});return 1};w.clearTimeout=()=>{};
 w.MutationObserver=class{observe(){}disconnect(){}};
 w.eval(shell);w.eval(extra);w.spotAuthToken='Bearer synthetic';w.__sfMelodixBridgeStarted=true;w.__sfMelodixBridgeCompleted=true;
 w.fetchMediaItems=()=>{bridge++;return Promise.resolve()};
 return {w,calls,bridge:()=>bridge,open:k=>w.__sfOpenLibraryCategory(k),rows:k=>events.filter(e=>e.id==='media:'+k).map(e=>e.data),close:()=>dom.window.close()};
}
const last=(f,k)=>f.rows(k).at(-1);
// The shell's sender adds its own presentation fields (section); compare what the reader produces.
const own=r=>({title:r.title,subtitle:r.subtitle,image:r.image,uri:r.uri});
test('albums: 120 saved albums in three filtered pages, real fields only, no info row at the end',async()=>{
 const f=setup((u,o)=>{const x=JSON.parse(o.body).variables.offset;assert.equal(u,'https://api-partner.spotify.com/pathfinder/v2/query');return Promise.resolve(resp(Array.from({length:Math.min(50,120-x)},(_,i)=>album(x+i)),120))});try{
  f.open('albums');await ticks(20);
  assert.deepEqual(f.calls.map(c=>c.vars.offset),[0,50,100]);
  assert.deepEqual(f.calls[0].vars.filters,['Albums']);assert.equal(JSON.parse(f.calls[0].opts.body).operationName,'libraryV3');
  const rows=last(f,'albums');assert.equal(rows.length,120);
  assert.deepEqual(own(rows[0]),{title:'Album 0',subtitle:'Band, Guest',image:'https://i.scdn.co/image/300',uri:'spotify:album:A0'});
  assert.equal(rows[119].uri,'spotify:album:A119');assert.equal(f.bridge(),0);
  assert.match(f.rows('albums')[0][0].title,/Chargement/);// loading state before the first page
  assert.ok(f.rows('albums').some(r=>r.length===51&&/Chargement des albums/.test(r[50].title)));// first page shown while the rest loads
 }finally{f.close()}
});
test('artists: Artists filter, other item types and duplicates are left out',async()=>{
 const other={item:{data:{uri:'spotify:collection:tracks',name:'Titres likés'}}};
 const f=setup(()=>Promise.resolve(resp([other,artist(1),artist(1),album(9),artist(2)],5)));try{
  f.open('artists');await ticks(8);
  assert.deepEqual(f.calls[0].vars.filters,['Artists']);
  assert.deepEqual(last(f,'artists').map(own),[{title:'Artist 1',subtitle:'Artiste',image:'https://i.scdn.co/image/160',uri:'spotify:artist:R1'},{title:'Artist 2',subtitle:'Artiste',image:'https://i.scdn.co/image/160',uri:'spotify:artist:R2'}]);
 }finally{f.close()}
});
test('a confirmed empty library is said so, per category',async()=>{
 for(const [k,msg] of [['albums','Aucun album enregistré'],['artists','Aucun artiste suivi']]){
  const f=setup(()=>Promise.resolve(resp([],0)));try{f.open(k);await ticks(6);assert.equal(last(f,k).length,1);assert.equal(last(f,k)[0].title,msg);assert.equal(last(f,k)[0].uri,'')}finally{f.close()}
 }
});
test('401/403 is a refusal: one request, the HTTP code is shown, Réessayer reopens the same category',async()=>{
 for(const status of [401,403]){let n=0;const f=setup(()=>Promise.resolve(++n===1?fail(status):resp([album(1)],1)));try{
  f.open('albums');await ticks(30);
  assert.equal(f.calls.length,1);const rows=last(f,'albums');
  assert.equal(rows[0].title,'Liste des albums indisponible');assert.match(rows[0].subtitle,new RegExp('refusé l’accès \\(HTTP '+status));assert.equal(rows[1].uri,'melodix:retry-collection');
  f.w.__sfRetryCollection();await ticks(8);
  assert.equal(f.calls.length,2);assert.equal(last(f,'albums')[0].uri,'spotify:album:A1');assert.equal(f.bridge(),0);
 }finally{f.close()}}
});
test('an expired stored token (401) is renewed once from Spotify\'s next token',async()=>{
 const f=setup((u,o)=>Promise.resolve(o.headers.Authorization==='Bearer fresh'?resp([artist(3)],1):fail(401)));try{
  f.w.onWait=()=>{f.w.spotAuthToken='Bearer fresh'};f.open('artists');await ticks(30);
  assert.deepEqual(f.calls.map(c=>c.opts.headers.Authorization),['Bearer synthetic','Bearer fresh']);assert.equal(last(f,'artists')[0].uri,'spotify:artist:R3');
 }finally{f.close()}
});
test('429, 5xx and a lost network are retried twice; a lasting failure is disclosed with its cause',async()=>{
 for(const [bad,cause] of [[()=>Promise.resolve(fail(429)),/a répondu HTTP 429/],[()=>Promise.resolve(fail(503)),/a répondu HTTP 503/],[()=>Promise.reject(new TypeError('Failed to fetch')),/Réseau/]]){
  let n=0;const f=setup(()=>++n<3?bad():Promise.resolve(resp([album(1)],1)));try{f.open('albums');await ticks(20);assert.equal(f.calls.length,3);assert.equal(last(f,'albums')[0].uri,'spotify:album:A1')}finally{f.close()}
  const g=setup(bad);try{g.open('albums');await ticks(20);assert.equal(g.calls.length,3);assert.equal(last(g,'albums')[0].title,'Liste des albums indisponible');assert.match(last(g,'albums')[0].subtitle,cause);assert.equal(last(g,'albums').at(-1).uri,'melodix:retry-collection')}finally{g.close()}
 }
});
test('a later page failure keeps the observed albums and says the list is incomplete',async()=>{
 let n=0;const f=setup(()=>Promise.resolve(++n===1?resp(Array.from({length:50},(_,i)=>album(i)),80):fail(403)));try{
  f.open('albums');await ticks(12);const rows=last(f,'albums');
  assert.equal(rows.length,52);assert.equal(rows[49].uri,'spotify:album:A49');assert.equal(rows[50].title,'Liste incomplète');assert.match(rows[50].subtitle,/HTTP 403/);
 }finally{f.close()}
});
test('a filter Spotify does not accept (400 or GraphQL error) hands over to the bridge\'s read, once for the session',async()=>{
 for(const reply of [fail(400),{ok:true,status:200,json:async()=>({errors:[{message:'bad filter'}]})}]){
  const f=setup(()=>Promise.resolve(reply));try{
   f.open('albums');await ticks(8);assert.equal(f.calls.length,1);assert.equal(f.bridge(),1);
   f.open('albums');await ticks(8);assert.equal(f.calls.length,1);assert.equal(f.bridge(),2);
   assert.equal(f.rows('albums').some(r=>r.some(x=>/indisponible/.test(x.title))),false);
  }finally{f.close()}
 }
});
test('switching category or account blocks a late reply; playlists still use the bridge',async()=>{
 for(const cancel of [f=>f.open('artists'),f=>{f.w.spotAuthToken='Bearer another'}]){
  let resolve;const f=setup((u,o,n)=>n===1?new Promise(r=>{resolve=r}):Promise.resolve(resp([],0)));try{
   f.open('albums');await tick();cancel(f);resolve(resp([album(1)],1));await ticks(10);
   assert.equal(f.rows('albums').some(r=>r.some(x=>x.uri==='spotify:album:A1')),false);
  }finally{f.close()}
 }
 const f=setup(()=>Promise.resolve(resp([],0)));try{f.open('playlists');await ticks(4);assert.equal(f.calls.length,0);assert.equal(f.bridge(),1)}finally{f.close()}
});
