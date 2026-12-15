// MOCK bench: runs PLAYLIST_API_PROBE_JS (extracted from the Java source) against FAKE Platform objects. Proves: names only, caps, no throw, no calls.
const fs=require('fs'),vm=require('vm'),assert=require('assert');
const src=fs.readFileSync(__dirname+'/../../src/com/melodix/nativeui/MelodixNativeUi.java','utf8');
const m=src.match(/PLAYLIST_API_PROBE_JS = ((?:"(?:[^"\\]|\\.)*"\s*\+?\s*)+);/);
const js=eval(m[1].replace(/\n/g,' '));
function run(P){const w={Melodix:P===undefined?undefined:{Platform:P}};return JSON.parse(vm.runInNewContext(js,{window:w,Object,JSON,String}));}
let called=0;class PL{getContents(){called++;}add(){called++;}}
const r=run({PlaylistAPI:new PL(),PlayerAPI:{play(){called++;},token:'SECRET'},Other:{LibraryAPI:{get(){called++;}}}});
assert.strictEqual(called,0);assert(r.fns.includes('P.PlaylistAPI.getContents'));assert(r.fns.includes('P.Other.LibraryAPI.get'));
assert(!r.fns.some(x=>/play$|SECRET/.test(x)));assert(!JSON.stringify(r).includes('SECRET'));
const big={};for(let i=0;i<150;i++)big['f'+i]=()=>0;assert.strictEqual(run({PlaylistAPI:big}).fns.length,100); // cap raised 60 -> 100 when the probe widened to Connect/social/lyrics/offline
assert.strictEqual(run(undefined).platform,false);
assert.strictEqual(run({get PlaylistAPI(){throw new Error('x')}}).platform,true);
console.log('api probe MOCK ok');
