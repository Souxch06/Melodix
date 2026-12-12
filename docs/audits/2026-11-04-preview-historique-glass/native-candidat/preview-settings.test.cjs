'use strict';
const test=require('node:test');const assert=require('node:assert');const fs=require('fs');const path=require('path');
// Minimal fake of Spotify's preferences page: headings and controls in document order.
function setup(opts={}){
 const order=[];let path_='/playlist/P1';const timers=[];const sent=[];const storage={};
 const node=(o)=>{o.compareDocumentPosition=(other)=>order.indexOf(other)>order.indexOf(o)?4:2;o.getAttribute=(k)=>o.attrs&&o.attrs[k]||null;order.push(o);return o;};
 node({tag:'H2',textContent:'Lecture'});
 const cross=node({tagName:'INPUT',id:'cf',checked:false,attrs:{},clicks:0,click(){this.checked=!this.checked;this.clicks++;}});
 const norm=node({tagName:'BUTTON',attrs:{'role':'switch','aria-checked':'true','aria-label':'Normaliser le volume'},click(){this.attrs['aria-checked']=this.attrs['aria-checked']==='true'?'false':'true';}});
 node({tag:'H2',textContent:'Qualité audio'});
 const q=node({tagName:'SELECT',attrs:{'aria-label':'Qualité du streaming'},options:[{value:'a',textContent:'Automatique'},{value:'h',textContent:'Élevée'}],selectedIndex:0,events:0,dispatchEvent(){this.events++;}});
 node({tag:'H2',textContent:'Langue'});
 const lang=node({tagName:'SELECT',attrs:{'aria-label':'Langue'},options:Array.from({length:30},(_,i)=>({value:'l'+i,textContent:'L'+i})),selectedIndex:0});
 node({tag:'H2',textContent:'Contenu'});
 const locked=node({tagName:'INPUT',id:'ex',checked:true,disabled:true,attrs:{}});
 node({tag:'H2',textContent:'Qualité audio'});
 const vol=['Fort','Normal'].map((l,i)=>node({tagName:'INPUT',type:'radio',name:'vl',checked:i===1,attrs:{'aria-label':l},clicks:0,click(){vol.forEach(r=>r.checked=false);this.checked=true;this.clicks++;},closest:()=>({getAttribute:k=>k==='aria-label'?'Niveau du volume':null,querySelector:()=>null})}));
 const labels={cf:{textContent:'Fondu enchaîné'},ex:{textContent:'Contenu explicite'}};
 const controls=[cross,norm,q,lang,locked,...vol];
 const main={querySelectorAll:(s)=>s.startsWith('h1')?order.filter(o=>o.tag):path_!=='/preferences'?[]:s==='input[type="radio"]'?vol:controls};
 const w={localStorage:{getItem:k=>storage[k]||null,setItem:(k,v)=>storage[k]=v},CSS:{escape:s=>s},
  location:{get pathname(){return path_;}},
  history:{state:null,pushState(_,__,p){path_=p;},back(){path_='/playlist/P1';}},
  PopStateEvent:function(){},Event:function(){},dispatchEvent(){},
  HTMLSelectElement:{prototype:{}},setTimeout:(f)=>{timers.push(f);return timers.length;}};
 Object.defineProperty(w.HTMLSelectElement.prototype,'value',{set(v){this.selectedIndex=this.options.findIndex(o=>o.value===v);},configurable:true});
 const document={querySelector:(s)=>s==='main'?main:s.startsWith('label')?labels[/"(.*)"/.exec(s)[1]]||null:null,getElementById:()=>null,body:main};
 const toggled=[];
 const base=[{title:'Mon compte',uri:'spotify:settings:account_info'},{title:'Normaliser le volume (local)',uri:'spotify:settings:normalize_volume',settingValue:'ON'},{title:'Shuffle (deviné)',uri:'spotify:settings:shuffle',settingValue:'OFF'},{title:'Se déconnecter',uri:'spotify:settings:logout'},{title:'Gapless',settingValue:'Indisponible',uri:''},{title:'Melodix • Client Spotify Natif',uri:'spotify:settings:about'}];
 const src=fs.readFileSync(path.join(__dirname,'preview-settings.js'),'utf8');
 w.__sfToggleSpotifySetting=(u)=>toggled.push(u);
 // realBase: the shipped Glass base (d0f206b0) defines no __sfNativeSettingsRequest of its own.
 if(!opts.realBase)w.__sfNativeSettingsRequest=()=>w.__sfRequestSpotifySettings();
 new Function('window','document','sendNativeUiData','buildSpotifySettingsRows',src)(w,document,(k,rows)=>sent.push([k,rows]),()=>base.map(r=>Object.assign({},r)));
 const run=()=>{for(let i=0;i<200&&timers.length;i++)timers.shift()();};
 run();// installs the wrappers
 if(opts.dom){const {JSDOM}=require('jsdom');const jd=new JSDOM('<!doctype html><html><body></body></html>').window.document;
  // The settings screen is real DOM: draw it in jsdom, keep the fake Spotify page for reading controls.
  w.setInterval=()=>0;w.clearInterval=()=>{};w.navigator=w.navigator||{onLine:true};w.addEventListener=w.addEventListener||(()=>{});document.createElement=(t)=>jd.createElement(t);document.createTextNode=(t)=>jd.createTextNode(t);document.getElementById=(i)=>jd.getElementById(i);document.documentElement=jd.documentElement;}
 return {doc:document,w,sent,run,cross,norm,q,lang,locked,vol,toggled,storage,path:()=>path_};
}
// The screen is a list of categories (like the official app); this opens each one and collects its rows.
function flat(x){
 const top=x.sent.at(-1)[1].filter(r=>/^spotify:settings:cat/.test(r.uri));const out=[];
 for(const c of top){x.w.__sfToggleSpotifySetting(c.uri);out.push(...x.sent.at(-1)[1].slice(1));x.w.__sfToggleSpotifySetting('spotify:settings:back');}
 return out;
}
test('settings: real Spotify preferences are read, listed by section, and the WebView goes back',()=>{
 const x=setup();x.w.__sfNativeSettingsRequest(1);
 assert.equal(x.sent[0][1].find(r=>/Chargement/.test(r.title)).uri,'','loading row first, not tappable');
 x.run();const rows=flat(x);
 assert.deepEqual(rows.map(r=>r.title),['Mon compte','Se déconnecter','Minuteur de veille','Fondu enchaîné','Normaliser le volume','Qualité du streaming','Niveau du volume','Langue','Contenu explicite','Melodix • Client Spotify Natif']);
 assert.equal(rows[3].section,'Lecture');assert.equal(rows[5].section,'Qualité audio');
 assert.equal(rows[3].settingValue,'OFF');assert.equal(rows[4].settingValue,'ON');assert.equal(rows[5].settingValue,'Automatique');
 const by=(n)=>rows.find(r=>r.title===n);
 assert.ok(by('Langue').uri.startsWith('spotify:settings:sp'),'language list is changeable from Melodix (user request)');assert.equal(by('Contenu explicite').uri,'','a control Spotify disables is not tappable');
 assert.equal(by('Niveau du volume').settingValue,'Normal','radio group read as one setting with its checked option');
 assert.ok(rows.every(r=>/^mdx-icon:/.test(r.image)),'every row has an icon');
 assert.ok(!rows.some(r=>r.settingValue==='Indisponible'),'old fake rows removed');
 assert.equal(x.path(),'/playlist/P1','back where it was');
});
test('settings: a tap changes exactly that setting and nothing on its own',()=>{
 const x=setup();x.w.__sfNativeSettingsRequest(1);x.run();
 assert.equal(x.cross.clicks,0,'reading never changes anything');
 const uri=flat(x).find(r=>r.title==='Fondu enchaîné').uri;x.w.__sfToggleSpotifySetting(uri);x.run();
 assert.equal(x.cross.checked,true);assert.equal(x.norm.attrs['aria-checked'],'true','other switch untouched');
 assert.equal(flat(x).find(r=>r.title==='Fondu enchaîné').settingValue,'ON');
 x.w.__sfToggleSpotifySetting(flat(x).find(r=>r.title==='Qualité du streaming').uri);
 const pick=x.sent.at(-1)[1];assert.equal(pick[0].uri,'spotify:settings:back','a list opens its picker');assert.equal(x.q.events,0,'opening the picker changes nothing');
 x.w.__sfToggleSpotifySetting(pick.find(r=>r.title==='Élevée').uri);x.run();
 assert.equal(x.q.selectedIndex,1);assert.equal(x.q.events,1);
 x.w.__sfToggleSpotifySetting('spotify:settings:logout');assert.deepEqual(x.toggled,['spotify:settings:logout'],'Melodix rows keep their own action');
 x.w.__sfToggleSpotifySetting('spotify:settings:sp6');x.run();assert.equal(x.locked.checked,true,'locked setting never clicked');
 assert.equal(x.path(),'/playlist/P1');
});
test('settings: a refresh elsewhere never moves the hidden page',()=>{
 const x=setup();x.w.__sfRequestSpotifySettings();x.run();assert.equal(x.path(),'/playlist/P1');assert.equal(x.cross.clicks,0);
 assert.ok(x.sent.at(-1)[1].some(r=>/Chargement/.test(r.title)),'no read without opening Settings');
});
test('settings: sleep timer cycles and pauses when it ends',()=>{
 const x=setup();let paused=0;x.w.actPlayPause=(p)=>{if(p===false)paused++;};
 x.w.clearTimeout=()=>{};x.w.__sfToggleSpotifySetting('spotify:settings:melodix-sleep');
 assert.equal(flat(x).find(r=>r.title==='Minuteur de veille').settingValue,'15 min');
 x.run();assert.equal(paused,1);
});
test('settings: with the real Glass base (no own settings request), opening Settings reads the real Spotify preferences',()=>{
 const x=setup({realBase:true});
 assert.doesNotThrow(()=>x.w.__sfNativeSettingsRequest(1),'opening Settings must not depend on a base function the Glass base lacks');
 assert.ok(x.sent.length>=1&&x.sent[0][1].some(r=>/Chargement/.test(r.title)),'a loading row is sent at once');
 x.run();const rows=flat(x);
 assert.ok(rows.some(r=>r.title==='Fondu enchaîné')&&rows.some(r=>r.title==='Qualité du streaming'),'real Spotify settings are listed');
 assert.equal(x.path(),'/playlist/P1','back where it was');
});
test('settings: the sleep timer row uses an id the native tap handler forwards',()=>{
 const x=setup();x.w.__sfRequestSpotifySettings();
 const row=flat(x).find(r=>r.title==='Minuteur de veille');
 assert.ok(row.uri.startsWith('spotify:settings:'),'native openNativeRow only forwards spotify:settings:* to __sfToggleSpotifySetting');
 x.w.clearTimeout=()=>{};x.w.__sfToggleSpotifySetting(row.uri);
 assert.equal(flat(x).find(r=>r.title==='Minuteur de veille').settingValue,'15 min');
});
test('settings: language and radio options are chosen from a picker, back leaves without change',()=>{
 const x=setup();x.w.__sfNativeSettingsRequest(1);x.run();
 const cat=x.sent.at(-1)[1].find(r=>r.title==='Contenu et affichage');assert.ok(cat,'official-app category');assert.equal(cat.settingValue,'›');
 x.w.__sfToggleSpotifySetting(cat.uri);assert.equal(x.sent.at(-1)[1][0].title,'Retour aux paramètres');
 x.w.__sfToggleSpotifySetting(x.sent.at(-1)[1].find(r=>r.title==='Langue').uri);
 let pick=x.sent.at(-1)[1];assert.equal(pick.length,31);assert.equal(pick.find(r=>r.title==='L0').settingValue,'Actuel');
 assert.equal(pick.find(r=>r.title==='L5').subtitle,'Spotify se rechargera');
 x.w.__sfToggleSpotifySetting('spotify:settings:back');assert.ok(x.sent.at(-1)[1].some(r=>r.title==='Langue'),'back to the list');assert.equal(x.lang.selectedIndex,0);
 const cur=()=>x.sent.at(-1)[1];
 x.w.__sfToggleSpotifySetting(cur().find(r=>r.title==='Langue').uri);
 x.w.__sfToggleSpotifySetting(cur().find(r=>r.title==='L5').uri);x.run();assert.equal(x.lang.selectedIndex,5);
 assert.ok(cur().some(r=>r.title==='Langue'),'after a choice, back on its category page');
 x.w.__sfToggleSpotifySetting('spotify:settings:back');
 x.w.__sfToggleSpotifySetting(flat(x).find(r=>r.title==='Niveau du volume').uri);
 x.w.__sfToggleSpotifySetting(cur().find(r=>r.title==='Fort').uri);x.run();
 assert.equal(x.vol[0].checked,true);assert.equal(x.vol[0].clicks,1);assert.equal(flat(x).find(r=>r.title==='Niveau du volume').settingValue,'Fort');
 assert.equal(x.path(),'/playlist/P1');
});
test('settings: base rows that only change a local value or guess the player state are not shown',()=>{
 const x=setup();x.w.__sfNativeSettingsRequest(1);x.run();const rows=flat(x);
 assert.ok(!rows.some(r=>/local|deviné/.test(r.title)),'no fake or guessed rows');
 assert.ok(rows.some(r=>r.title==='Normaliser le volume'),'the real Spotify setting stays');
});
test('settings: storage actions get their own category, summaries stay short',()=>{
 const x=setup();x.w.__sfNativeSettingsRequest(1);x.run();
 const top=x.sent.at(-1)[1];
 assert.ok(top.every(r=>r.subtitle.split(' • ').every(t=>t.length<=28)),'short summaries');
 const before=top.map(r=>r.title);assert.ok(!before.includes('Stockage'),'no empty category');
});
test('web settings: opens over the page, switches and sleep picker act, Back closes it',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};const routes=[];x.w.AndBridge={onNativeUiRoute:(r)=>routes.push(r)};x.w.clearTimeout=()=>{};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=()=>x.doc.getElementById('mdx-ws');
 assert.ok(root(),'page shown');assert.deepEqual(routes,['web-settings']);
 const rows=()=>[...root().querySelectorAll('.rw')];
 rows().find(r=>/Lecture/.test(r.textContent)).click();
 rows().find(r=>/Minuteur/.test(r.textContent)).click();
 rows().find(r=>/^30 minutes/.test(r.textContent)).click();
 assert.ok(rows().find(r=>/Minuteur/.test(r.textContent)).textContent.includes('30 min'),'timer set');
 x.w.__mdxWebSettingsBack();assert.ok(root(),'first Back goes up a level');x.w.__mdxWebSettingsBack();
 assert.equal(root(),null);assert.deepEqual(routes,['web-settings','web-close']);
});
test('web settings: sleep picker checks the running duration',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};x.w.clearTimeout=()=>{};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const rows=()=>[...x.doc.getElementById('mdx-ws').querySelectorAll('.rw')];
 rows().find(r=>/Lecture/.test(r.textContent)).click();rows().find(r=>/Minuteur/.test(r.textContent)).click();
 rows().find(r=>/^45 minutes/.test(r.textContent)).click();rows().find(r=>/Minuteur/.test(r.textContent)).click();
 assert.deepEqual(rows().filter(r=>r.querySelector('.ck')).map(r=>r.textContent.replace('✓','')),['45 minutes']);
});
test('web settings: logout asks first, Annuler does nothing',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 rows().find(r=>/Compte/.test(r.textContent)).click();
 const out=rows().find(r=>/connecter/.test(r.textContent));
 const n=x.toggled.length;out.click();assert.equal(x.toggled.length,n,'not logged out yet');
 root.querySelector('.asc').click();assert.equal(x.toggled.length,n);assert.equal(root.querySelector('.as'),null);
 out.click();root.querySelector('.as .dg').click();assert.equal(x.toggled.length,n+1);
});
test('web settings: a switch change reports what Spotify applied; search finds a list by its choice',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 rows().find(r=>/Lecture/.test(r.textContent)).click();
 const toasts=[],add=root.appendChild.bind(root);root.appendChild=(n)=>{if(n.className==='tt')toasts.push(n.textContent);return add(n);};
 rows().find(r=>/Fondu/.test(r.textContent)).click();x.run();
 assert.equal(x.cross.checked,true);assert.deepEqual(toasts,['Enregistré']);
 x.w.__mdxWebSettingsBack();const inp=root.querySelector('.sr input');inp.value='l5';inp.oninput();
 assert.ok(rows().some(r=>/^Langue/.test(r.textContent)),'Langue found by one of its options');
});
test('web settings: a language change asks first (Spotify reloads)',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 rows().find(r=>/Contenu/.test(r.textContent)).click();rows().find(r=>/^Langue/.test(r.textContent)).click();
 const before=x.lang.selectedIndex;rows().find(r=>r.textContent==='L5').click();x.run();
 assert.equal(x.lang.selectedIndex,before,'nothing changed before confirming');
 root.querySelector('.as .dg').click();x.run();assert.equal(x.lang.selectedIndex,5);
});
test('web settings: switches announce their state, search clears, sleep offers 5 min and 2 h',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};x.w.clearTimeout=()=>{};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 const inp=root.querySelector('.sr input');inp.value='zzz';inp.oninput();
 assert.equal(root.querySelector('.cx').style.visibility,'visible');root.querySelector('.cx').click();assert.equal(inp.value,'');
 rows().find(r=>/Lecture/.test(r.textContent)).click();
 const f=rows().find(r=>/Fondu/.test(r.textContent));assert.equal(f.getAttribute('role'),'switch');assert.equal(f.getAttribute('aria-checked'),'false');
 assert.ok(/\d+ réglages?$/.test([...root.querySelectorAll('.ft')].pop().textContent));
 rows().find(r=>/Minuteur/.test(r.textContent)).click();
 const labels=rows().map(r=>r.textContent.replace('✓',''));assert.ok(labels.includes('5 minutes')&&labels.includes('2 heures'));
});
test('web settings: a switch row shows the switch only, no ON/OFF text',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 rows().find(r=>/Lecture/.test(r.textContent)).click();
 const f=rows().find(r=>/Fondu/.test(r.textContent));assert.ok(f.querySelector('.sw'));assert.equal(f.querySelector('.vl'),null);
});
test('web settings: search counts results and names their category; going back keeps the scroll',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),pg=()=>root.querySelector('.pg'),rows=()=>[...pg().querySelectorAll('.rw')];
 const inp=pg().querySelector('.sr input');inp.value='fondu';inp.oninput();
 assert.equal(pg().querySelector('.hd').textContent,'1 résultat');assert.ok(/Lecture/.test(rows()[0].querySelector('.st').textContent));
 inp.value='';inp.oninput();pg().scrollTop=120;const kept=pg().scrollTop;
 rows().find(r=>/Lecture/.test(r.textContent)).click();x.w.__mdxWebSettingsBack();
 assert.equal(pg().scrollTop,kept);
});
test('web settings: search highlights the match and suggests words when empty',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const pg=()=>x.doc.getElementById('mdx-ws').querySelector('.pg'),inp=pg().querySelector('.sr input');
 inp.value='fondu';inp.oninput();assert.equal(pg().querySelector('mark').textContent,'Fondu');
 inp.value='zzz';inp.oninput();const chips=[...pg().querySelectorAll('.sg .chip')];assert.ok(chips.length>=3);
 chips.find(c=>c.textContent==='langue').click();assert.equal(inp.value,'langue');assert.ok(pg().querySelector('mark'));
});
test('web settings: offline banner',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};x.w.navigator.onLine=false;
 x.w.__sfNativeSettingsRequest(1);x.run();
 assert.ok(/Hors connexion/.test(x.doc.getElementById('mdx-ws').querySelector('.off').textContent));
});
test('web settings: advanced row opens Melodix native settings',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};const routes=[];x.w.AndBridge={onNativeUiRoute:(r)=>routes.push(r)};
 x.w.__sfNativeSettingsRequest(1);x.run();
 [...x.doc.getElementById('mdx-ws').querySelectorAll('.rw')].find(r=>/avancés/.test(r.textContent)).click();
 assert.deepEqual(routes,['web-settings','melodix-prefs']);
});
test('web settings: Melodix switches read and write through the bridge',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};
 const prefs={KeepScreenOn:false,HPAP:false,HPAS:true,BTAP:false,BTAS:false,SwipeStop:true,ForcePortrait:false,HideStatusBar:false};
 x.w.AndBridge={onNativeUiRoute(){},mdxGetPrefs:()=>JSON.stringify(prefs),mdxSetPref:(k,v)=>{prefs[k]=v;}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 rows().find(r=>/^Melodix/.test(r.textContent)).click();
 const hpas=()=>rows().find(r=>/débranché/.test(r.textContent));
 assert.equal(hpas().getAttribute('aria-checked'),'true');
 hpas().click();assert.equal(prefs.HPAS,false);assert.equal(hpas().getAttribute('aria-checked'),'false');
});
test('web settings: no Melodix row without the bridge',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 assert.ok(![...x.doc.getElementById('mdx-ws').querySelectorAll('.rw')].some(r=>/^Melodix/.test(r.textContent)));
});
test('web settings: Melodix choices (autoplay mode, auto stop) go through the bridge',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};
 const prefs={HPAS:true,APlayMode:'disabled',AutoShut:0};
 x.w.AndBridge={onNativeUiRoute(){},mdxGetPrefs:()=>JSON.stringify(prefs),mdxSetPref(){},mdxSetChoice:(k,v)=>{prefs[k]=k==='AutoShut'?Number(v):v;}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 rows().find(r=>/^Melodix/.test(r.textContent)).click();
 rows().find(r=>/Arrêt auto/.test(r.textContent)).click();rows().find(r=>r.textContent==='30 min').click();
 assert.equal(prefs.AutoShut,30);assert.ok(rows().find(r=>/Arrêt auto/.test(r.textContent)).textContent.includes('30 min'));
 rows().find(r=>/automatique au démarrage/.test(r.textContent)).click();rows().find(r=>r.textContent==='Permanente').click();
 assert.equal(prefs.APlayMode,'permanent');
});
test('web settings: search finds Melodix settings, the Melodix row sums up what is on',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};
 const prefs={HPAS:true,BTAS:false,HPAP:false,BTAP:false,KeepScreenOn:false,TakeControl:true,APlayMode:'disabled',AutoShut:30};
 x.w.AndBridge={onNativeUiRoute(){},mdxGetPrefs:()=>JSON.stringify(prefs),mdxSetPref(){},mdxSetChoice(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 assert.ok(/pause au débranchement.*arrêt auto 30 min/.test(rows().find(r=>/^Melodix/.test(r.textContent)).textContent));
 const inp=root.querySelector('.sr input');inp.value='casque';inp.oninput();
 assert.ok(rows().some(r=>/casque est débranché/.test(r.textContent)));
 rows().find(r=>/casque est débranché/.test(r.textContent)).click();assert.ok(rows().some(r=>/casque est branché/.test(r.textContent)),'Melodix page opened');
 assert.ok(!rows().some(r=>/contrôle du lecteur/.test(r.textContent)),'inert TakeControl not offered');
 x.w.__mdxWebSettingsBack();const inp2=root.querySelector('.sr input');inp2.value='contrôle du lecteur';inp2.oninput();
 assert.ok(!rows().some(r=>/contrôle du lecteur/.test(r.textContent)),'search does not offer TakeControl');
});
test('web settings: a switch tap asks the app for a haptic tick (navigator.vibrate lacks the VIBRATE permission)',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};let ticks=0,vibrates=0;
 x.w.navigator={onLine:true,vibrate:()=>{vibrates++;return true;}};
 const prefs={HPAS:true};
 x.w.AndBridge={onNativeUiRoute(){},mdxHaptic:()=>{ticks++;},mdxGetPrefs:()=>JSON.stringify(prefs),mdxSetPref:(k,v)=>{prefs[k]=v;}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 rows().find(r=>/Lecture/.test(r.textContent)).click();
 rows().find(r=>/Fondu/.test(r.textContent)).click();x.run();
 assert.equal(ticks,1,'Spotify switch');assert.equal(x.cross.checked,true);
 x.w.__mdxWebSettingsBack();rows().find(r=>/^Melodix/.test(r.textContent)).click();
 rows().find(r=>/débranché/.test(r.textContent)).click();
 assert.equal(ticks,2,'Melodix switch');assert.equal(prefs.HPAS,false);assert.equal(vibrates,0);
});
test('web settings: without the haptic bridge (older app) a switch still changes, silently',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};let vibrates=0;
 x.w.navigator={onLine:true,vibrate:()=>{vibrates++;return true;}};
 x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.pg .rw')];
 rows().find(r=>/Lecture/.test(r.textContent)).click();
 const f=()=>rows().find(r=>/Fondu/.test(r.textContent));f().click();x.run();
 assert.equal(x.cross.checked,true);assert.equal(f().getAttribute('aria-checked'),'true');assert.equal(vibrates,0);
});
test('web settings (Glass): same theme as the app panels, glass cards, square glass back button, neutral switch',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const css=x.doc.getElementById('mdx-ws-css').textContent,root=x.doc.getElementById('mdx-ws');
 // native_shell_background: #181818 > #0a0716 > #06050d with the blue #3b5bdb glow bottom left.
 assert.match(css,/--shell:[^;]*rgba\(59,91,219,\.53\)[^;]*linear-gradient\(180deg,#181818,#0a0716 50%,#06050d\)/);
 assert.match(css,/#mdx-ws \.pg\{[^}]*background:var\(--shell\)/,'every page carries the shell background');
 assert.match(css,/--card:rgba\(255,255,255,\.07\)/);assert.match(css,/#mdx-ws \.gr\{[^}]*background:var\(--shine\),var\(--card\);border:1px solid var\(--edge\)/,'glass cards');
 assert.match(css,/#mdx-ws \.bk\{[^}]*width:48px;height:48px[^}]*border-radius:14px/,'square glass back button, as in the shell header');
 assert.match(css,/\.sw\.on\{background:var\(--on\)/);assert.match(css,/--on:#f5f5f7/);
 assert.doesNotMatch(css,/prefers-color-scheme/,'one dark Glass look, like the rest of the app');
 assert.doesNotMatch(css,/#f2f2f7|#007aff|#34c759|#1ed760|#1db954/i,'no iOS light palette, no Spotify green');
 const ic=root.querySelector('.ic');assert.equal(ic.style.background,'','icon colour is only a tint');assert.ok(ic.style.getPropertyValue('--tint'));
 assert.ok(root.querySelector('.bk span').textContent,'the back label stays for screen readers');
});
test('web settings (iOS): the sleep row shows its value and a chevron, never a switch, and opens its picker',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};x.w.clearTimeout=()=>{};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),rows=()=>[...root.querySelectorAll('.rw')];
 rows().find(r=>/Lecture/.test(r.textContent)).click();
 const sl=()=>rows().find(r=>/Minuteur/.test(r.textContent));
 assert.equal(sl().querySelector('.sw'),null,'no switch');assert.notEqual(sl().getAttribute('role'),'switch');
 assert.equal(sl().querySelector('.vl').textContent,'Désactivé');assert.ok(sl().querySelector('.cv'),'chevron');
 sl().click();assert.equal(root.querySelector('.bt').textContent,'Minuteur de veille');
 assert.equal(root.querySelector('.bk span').textContent,'Lecture','back names the category it returns to');
});
test('web settings (iOS): navigation titles and back labels follow the stack',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};
 x.w.AndBridge={onNativeUiRoute(){},mdxGetPrefs:()=>JSON.stringify({KeepScreenOn:false,HPAP:false,HPAS:true,BTAP:false,BTAS:false,SwipeStop:true,ForcePortrait:false,HideStatusBar:false}),mdxSetPref(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const root=x.doc.getElementById('mdx-ws'),q=s=>root.querySelector(s),rows=()=>[...root.querySelectorAll('.pg .rw')];
 assert.equal(q('h1').textContent,'Paramètres');assert.equal(q('.bk span').textContent,'Melodix');
 rows().find(r=>/Lecture/.test(r.textContent)).click();
 assert.equal(q('.bt').textContent,'Lecture');assert.equal(q('.bk span').textContent,'Paramètres');
 x.w.__mdxWebSettingsBack();assert.equal(q('h1').textContent,'Paramètres');
 rows().find(r=>/^Melodix/.test(r.textContent)).click();
 assert.equal(q('.bt').textContent,'Melodix');assert.equal(q('.bk span').textContent,'Paramètres');
 x.w.__mdxWebSettingsBack();assert.equal(q('h1').textContent,'Paramètres');
});
test('web settings (iOS): Melodix rows carry their own icon, not the Lecture one',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};
 x.w.AndBridge={onNativeUiRoute(){},mdxGetPrefs:()=>JSON.stringify({KeepScreenOn:false,HPAP:false,HPAS:true,BTAP:false,BTAS:false,SwipeStop:true,ForcePortrait:false,HideStatusBar:false}),mdxSetPref(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const rows=[...x.doc.getElementById('mdx-ws').querySelectorAll('.pg .rw')],ic=r=>r.querySelector('.ic').innerHTML;
 const mx=rows.find(r=>/^Melodix/.test(r.textContent)),lec=rows.find(r=>/^Lecture/.test(r.textContent));
 assert.notEqual(ic(mx),ic(lec));
 const src=fs.readFileSync(path.join(__dirname,'preview-settings.js'),'utf8');assert.doesNotMatch(src.split('\n').filter(l=>!/^\s*\/\//.test(l)).join('\n'),/TakeControl/,'TakeControl stays out (only the comment explaining why)');
});
test('web settings (iOS): the page fits the visible viewport, scaled only where the WebView lays out wider than the screen',()=>{
 const mk=(vv,inner,screenW)=>{const x=setup({dom:true});let rs=null;x.w.innerWidth=inner;x.w.innerHeight=780;x.w.screen={width:screenW};
  x.w.visualViewport=Object.assign({height:780,offsetLeft:0,offsetTop:0,addEventListener:(e,f)=>{if(e==='resize')rs=f;}},vv);
  x.w.AndBridge={onNativeUiRoute(){}};x.w.__sfNativeSettingsRequest(1);x.run();return {st:x.doc.getElementById('mdx-ws').style,w:x.w,rs:()=>rs};};
 // Mobile page whose layout overflows (innerWidth 812) but shows 360 px: no zoom, 360 px wide.
 let a=mk({width:360},812,360);assert.equal(a.st.transform,'');assert.equal(a.st.width,'360px');
 // Desktop-width layout (980) on a 392 px screen: scaled up so the text keeps its phone size.
 let b=mk({width:980},980,392);assert.match(b.st.transform,/^scale\(2\.5/);assert.equal(b.st.width,'392px');
 // Rotation / keyboard: the resize listener refits.
 Object.assign(a.w.visualViewport,{width:780,height:360});a.w.screen.width=780;a.rs()();assert.equal(a.st.width,'780px');assert.equal(a.st.height,'360px');
});
test('web settings (motion): push and pop slide like iOS; the page being left is only a picture, then goes',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);
 const root=x.doc.getElementById('mdx-ws'),pgs=()=>[...root.querySelectorAll('.pg')],hosts=()=>[...root.querySelectorAll('.lvh')];
 assert.ok(pgs()[0].classList.contains('rise'),'first open: content rises in');
 x.run();assert.ok(!pgs()[0].classList.contains('rise'),'fresh values do not replay it');
 [...root.querySelectorAll('.pg .rw')].find(r=>/Lecture/.test(r.textContent)).click();
 assert.equal(pgs().length,1,'one page to find and tap');assert.ok(pgs()[0].classList.contains('in'),'push slides in from the right');
 assert.equal(hosts().length,1);const sh=hosts()[0].shadowRoot.querySelector('.pg');
 assert.ok(sh.classList.contains('lv')&&!sh.classList.contains('bw'),'the old page drifts left under it');
 assert.equal(hosts()[0].getAttribute('aria-hidden'),'true');assert.equal(hosts()[0].style.zIndex,'0');
 x.run();assert.equal(hosts().length,0,'removed once its slide is over');
 x.w.__mdxWebSettingsBack();
 assert.ok(pgs()[0].classList.contains('pin'),'pop: the previous page comes back from the left');
 assert.ok(hosts()[0].shadowRoot.querySelector('.pg.lv.bw'),'the left page slides away to the right, on top');assert.equal(hosts()[0].style.zIndex,'2');
 x.run();assert.equal(hosts().length,0);
 // Fresh values on the same page neither slide it nor leave a picture behind.
 x.w.__sfRequestSpotifySettings();x.run();
 assert.equal(hosts().length,0);assert.ok(!['in','pin','rise'].some(c=>pgs()[0].classList.contains(c)),'no slide on a refresh');
});
test('web settings (motion): reduced motion turns every animation off, the overlay included',()=>{
 const x=setup({dom:true});x.w.innerWidth=412;x.w.screen={width:412};x.w.AndBridge={onNativeUiRoute(){}};
 x.w.__sfNativeSettingsRequest(1);x.run();
 const css=x.doc.getElementById('mdx-ws-css').textContent;
 const rm=/@media \(prefers-reduced-motion: reduce\)\{([^@]*?\})\}/.exec(css);assert.ok(rm);
 assert.match(rm[1],/#mdx-ws,#mdx-ws \*\{animation:none!important;transition:none!important\}/);assert.match(rm[1],/\.lvh\{display:none\}/);
});
