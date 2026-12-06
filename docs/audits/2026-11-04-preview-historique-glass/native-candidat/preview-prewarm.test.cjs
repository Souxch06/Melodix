'use strict';
// Simulated page: checks the silent warm-up flow. Not a Spotify benchmark.
const {test}=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const src=fs.readFileSync(path.join(__dirname,'preview-prewarm.js'),'utf8');
function setup(opts={}){
 const timers=[],media=[{muted:false},{muted:false}],calls=[];let playing=false;
 const doc={querySelectorAll:()=>media,querySelector:s=>opts.remote&&/connect-bar/.test(s)?{}:null,addEventListener(){},removeEventListener(){}};
 const w={setTimeout:(f,ms)=>{timers.push({f,ms});return timers.length},clearTimeout(){},
  actPlayPause:t=>{calls.push(t?'play':'pause');playing=!!t},actSeek:p=>calls.push('seek:'+p),
  __sfTogglePlayback:()=>{calls.push('toggle');return true},actSkipForward:()=>calls.push('next'),playFromUri:()=>calls.push('uri'),__sfMarkUserPlaybackIntent:()=>{}};
 if(opts.intentOnPause){const ap=w.actPlayPause;w.actPlayPause=t=>{w.__sfMarkUserPlaybackIntent();ap(t);};}
 if(opts.detached){function M(){this.muted=false;this.paused=true;}M.prototype.play=function(){this.paused=false;return 1;};w.HTMLMediaElement=M;w.detached=new M();const ap=w.actPlayPause;w.actPlayPause=t=>{ap(t);if(t)w.detached.play();else w.detached.paused=true;};}
 if(opts.toggle)w.__sfTogglePlayback=opts.toggle(w);
 // Same semantics as the protected bridge's actPlayPause: true/false force, no argument toggles the page state,
 // the intent is always recorded, the button is clicked only when the state differs.
 if(opts.bridge){let tick=0;w.actPlayPause=function(p){w.lastArgs=Array.prototype.slice.call(arguments);if(w.noButton)return;const cur=playing;const t=p===null||p===undefined?!cur:Boolean(p);
  calls.push(t?'play':'pause');w.__sfUserRequestedPause=!t;if(t)w.__sfLastPlayRequestAt=++tick;if(cur!==t){playing=t;media.forEach(m=>{m.paused=!t;});}};w.pageNotStarted=()=>{playing=false;};}
 const env={playPauseButton:()=>({}),readNowPlaying:()=>({title:opts.title?opts.title():'T'}),previewPlaybackState:()=>w.__sfPrewarmActive?'paused':(playing?'playing':'paused'),
  previewRealText:s=>s||'',previewSeekObservation:()=>42000,publishPlayerState:()=>calls.push('publish')};
 new Function('window','document',...Object.keys(env),src)(w,doc,...Object.values(env));
 const run=()=>{const t=timers.shift();t.f();};
 return {w,media,calls,timers,run};
}
// Runs the pending settle checks: sound returns only after 4 paused readings in a row.
function calm(x,n=4){for(let k=0;k<n;k++){const t=x.timers.filter(t=>t.ms===400||t.ms===250).pop();x.timers.splice(x.timers.indexOf(t),1);t.f();}}
test('warm-up: muted play, pause after 3 s, position restored; sound back only on the user\'s own action (1022321)',()=>{
 const x=setup();x.run();
 assert.deepEqual(x.calls,['play']);assert.ok(x.media.every(m=>m.muted));assert.equal(x.w.__sfPrewarmActive,true);
 x.timers.find(t=>t.ms===3000).f();
 assert.deepEqual(x.calls,['play','pause','seek:42000']);assert.equal(x.w.__sfPrewarmActive,true,'still paused until the pause lands');assert.ok(x.media.every(m=>m.muted));
 calm(x,1);assert.ok(x.media.every(m=>m.muted),'one paused reading is not enough');calm(x,3);assert.equal(x.w.__sfPrewarmActive,false,'pause reported');
 assert.ok(x.media.every(m=>m.muted),'no automatic unmute: Spotify may resume by itself');
 x.w.actSkipForward();assert.ok(x.media.every(m=>!m.muted),'user action brings sound back');
});
test('the warm-up\'s own pause does not count as a user action',()=>{
 const x=setup({intentOnPause:true});x.run();x.timers.find(t=>t.ms===3000).f();calm(x);assert.ok(x.media.every(m=>m.muted));
});
test('a play tap during the warm-up keeps playing and unmutes at once',()=>{
 const x=setup();x.run();assert.equal(x.w.__sfTogglePlayback(true),true);
 assert.deepEqual(x.calls,['play','publish']);x.timers.find(t=>t.ms===0).f();assert.ok(x.media.every(m=>!m.muted));
 x.timers.filter(t=>t.ms===3000).forEach(t=>t.f());assert.deepEqual(x.calls,['play','publish'],'no late pause');
});
test('playback on another device: no warm-up',()=>{
 const x=setup({remote:true});x.run();assert.deepEqual(x.calls,[]);assert.ok(x.media.every(m=>!m.muted));
});
test('an ad (title gone) during the warm-up stops it at once and restores sound',()=>{
 let title='T';const x=setup({title:()=>title});x.run();assert.deepEqual(x.calls,['play']);
 title='';x.timers.find(t=>t.ms===250).f();
 assert.deepEqual(x.calls,['play','pause','seek:42000']);
 calm(x,1);assert.ok(x.media.every(m=>m.muted),'one paused reading is not enough');calm(x,3);assert.equal(x.w.__sfPrewarmActive,false);assert.ok(x.media.every(m=>!m.muted));
});
test('sound comes back only once the page media is really paused (user report 1022302)',()=>{
 const x=setup();x.run();x.media.forEach(m=>{m.paused=false;});
 x.timers.find(t=>t.ms===3000).f();x.timers.find(t=>t.ms===400).f();
 assert.ok(x.media.every(m=>m.muted),'still playing: stays muted');assert.deepEqual(x.calls.filter(c=>c==='pause').length,2,'pause asked again');
 x.media.forEach(m=>{m.paused=true;});calm(x);
 assert.equal(x.w.__sfPrewarmActive,false);assert.ok(x.media.every(m=>m.muted));x.w.__sfTogglePlayback(true);assert.ok(x.media.every(m=>!m.muted));
});
test('page refuses to pause: stays muted until the user taps Play/Pause',()=>{
 const x=setup();x.run();x.media.forEach(m=>{m.paused=false;});
 x.timers.find(t=>t.ms===3000).f();x.timers.find(t=>t.ms===400).f();
 for(let k=0;k<12;k++){const t=x.timers.filter(t=>t.ms===250).pop();if(t)t.f();}
 assert.ok(x.media.every(m=>m.muted));x.w.__sfTogglePlayback(false);assert.ok(x.media.every(m=>!m.muted));
});
test('audio element outside the DOM is muted too (user report 1022305)',()=>{
 const x=setup({detached:true});x.run();
 assert.equal(x.w.detached.muted,true,'detached element muted before it plays');
 x.timers.find(t=>t.ms===3000).f();calm(x);
 assert.equal(x.w.__sfPrewarmActive,false);x.w.playFromUri('spotify:track:x');assert.equal(x.w.detached.muted,false,'sound back on the user\'s action');
});
// D1: MediaSession / notification (actPlayPause(true|false)) and PiP (actPlayPause()) reach the bridge directly.
const muted=x=>x.media.every(m=>m.muted),unmuted=x=>x.media.every(m=>!m.muted);
function holding(){const x=setup({bridge:true});x.run();x.timers.find(t=>t.ms===3000).f();calm(x);assert.ok(muted(x));assert.equal(x.w.__sfPrewarmActive,false);return x;}
test('MediaSession Play during the warm-up keeps the buffered playback and unmutes, no second click',()=>{
 const x=setup({bridge:true});x.run();assert.deepEqual(x.calls,['play']);assert.ok(muted(x),'own play does not unmute');
 x.w.actPlayPause(true);assert.deepEqual(x.calls,['play','publish']);x.timers.find(t=>t.ms===0).f();assert.ok(unmuted(x));
 x.timers.filter(t=>t.ms===3000).forEach(t=>t.f());assert.deepEqual(x.calls,['play','publish'],'no late pause');
});
test('MediaSession Play after the warm-up (holding) plays and brings the sound back',()=>{
 const x=holding();x.w.actPlayPause(true);assert.equal(x.calls.at(-1),'play');assert.ok(x.media.every(m=>m.paused===false));assert.ok(unmuted(x));
});
test('MediaSession Pause never brings the sound back',()=>{
 const x=holding();x.w.actPlayPause(false);assert.equal(x.calls.at(-1),'pause');assert.ok(muted(x));
 const y=setup({bridge:true});y.run();y.w.actPlayPause(false);assert.deepEqual(y.calls,['play','pause']);assert.ok(muted(y),'pause during the warm-up');
 y.timers.find(t=>t.ms===3000).f();calm(y);assert.ok(muted(y),'still muted once the warm-up ends');
});
test('no play-pause button: the bridge records nothing, the sound stays off',()=>{
 const x=holding();x.w.noButton=true;x.w.actPlayPause(true);x.w.actPlayPause();assert.ok(muted(x));
});
test('PiP toggle (no argument) keeps the page toggle: never turned into a play',()=>{
 const x=holding();x.w.actPlayPause();assert.deepEqual(x.w.lastArgs,[],'argument passed through unchanged');
 assert.equal(x.calls.at(-1),'play','page paused: the toggle plays');assert.ok(unmuted(x));
 const y=setup({bridge:true});y.run();y.w.actPlayPause();assert.deepEqual(y.w.lastArgs,[]);
 assert.deepEqual(y.calls,['play','pause'],'page playing muted: the toggle pauses');assert.ok(muted(y));assert.ok(!y.timers.some(t=>t.ms===0),'no release scheduled');
});
test('PiP toggle during the warm-up while the page has not started yet: the page plays, warm-up ends, sound back',()=>{
 const x=setup({bridge:true});x.run();x.w.pageNotStarted();x.w.actPlayPause();assert.deepEqual(x.w.lastArgs,[]);
 assert.deepEqual(x.calls,['play','play']);x.timers.find(t=>t.ms===0).f();assert.ok(unmuted(x));
 x.timers.filter(t=>t.ms===3000).forEach(t=>t.f());assert.deepEqual(x.calls,['play','play'],'no late pause');
});
test('after the warm-up is over the wrapper is inert: the page\'s own mute is left alone',()=>{
 const x=holding();x.w.actPlayPause(true);assert.ok(unmuted(x));x.media.forEach(m=>{m.muted=true;});
 x.w.actPlayPause(false);x.w.actPlayPause(true);x.w.actPlayPause();assert.ok(muted(x));
});
test('the warm-up\'s own plays and pauses never bring the sound back',()=>{
 const x=setup({bridge:true});x.run();x.media.forEach(m=>{m.paused=false;});x.timers.find(t=>t.ms===3000).f();
 for(let k=0;k<12;k++){const t=x.timers.filter(t=>t.ms===400||t.ms===250).pop();if(t){x.timers.splice(x.timers.indexOf(t),1);t.f();}x.media.forEach(m=>{m.paused=false;});}
 assert.ok(x.calls.filter(c=>c==='pause').length>=2);assert.ok(muted(x));
});
test('Glass taps and skips unchanged; actPlayPause untouched when no warm-up ran',()=>{
 const x=holding();x.w.actSkipForward();assert.ok(unmuted(x));assert.equal(x.calls.at(-1),'next');
 const y=setup({bridge:true});y.run();assert.equal(y.w.__sfTogglePlayback(true),true);assert.deepEqual(y.calls,['play','publish']);
 // Glass in holding: the toggle wrapper unmutes first, then the page toggle reaches actPlayPause once.
 const z=setup({bridge:true,toggle:w=>()=>{w.actPlayPause(true);return true;}});z.run();z.timers.find(t=>t.ms===3000).f();calm(z);
 const before=z.calls.length;z.w.__sfTogglePlayback(true);assert.deepEqual(z.calls.slice(before),['play']);assert.ok(unmuted(z));
 const r=setup({bridge:true,remote:true});const orig=r.w.actPlayPause;r.run();assert.equal(r.w.actPlayPause,orig);
});
