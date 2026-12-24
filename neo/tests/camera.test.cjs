const {test}=require('node:test');
const assert=require('node:assert/strict');
const {cameraPresentation:present}=require('../src/main/assets/app.js');
test('Native video surface remains exposed when the stream stalls, with stale label',()=>{
 const s=present({mode:'neo',linked:false,videoEnabled:true,videoLive:false,videoEverDisplayed:true});
 assert.equal(s.visible,true);assert.equal(s.live,false);assert.match(s.label,/GAMBAR TERHENTI/);
});
test('Open-Loop cannot hide paused video or a keyframe wait behind a generic UDP label',()=>{
 assert.equal(present({mode:'neo',openLoop:true,linked:true,videoEnabled:false}).label,'VIDEO DIJEDA');
 assert.match(present({mode:'neo',openLoop:true,linked:true,videoPackets:50}).label,/MENUNGGU KEYFRAME/);
});
test('Only fresh native display observation may label the image live',()=>{
 assert.equal(present({mode:'neo',linked:true,videoLive:false}).live,false);
 assert.equal(present({mode:'neo',linked:false,videoLive:true}).live,false);
 assert.equal(present({mode:'neo',linked:true,videoLive:true,videoWidth:1920,videoHeight:1080}).live,true);
});
test('Simulator and deliberate pause keep their own backgrounds',()=>{
 assert.equal(present({mode:'demo',videoLive:true}).visible,false);
 assert.equal(present({mode:'neo',videoEnabled:false}).visible,false);
});
test('O4 RC-N3 mode renders honest unplugged, keyframe-wait, bootstrap, and live labels',()=>{
 assert.match(present({mode:'o4',linked:false,videoEnabled:true}).label,/O4 TERPUTUS/);
 assert.match(present({mode:'o4',linked:true,videoEnabled:true,videoPackets:120,waitConfig:false}).label,/MENUNGGU KEYFRAME/);
 assert.match(present({mode:'o4',linked:true,videoEnabled:true,videoLive:true,videoBootstrap:true,videoWidth:1920,videoHeight:1080}).label,/HEVC KONTINU/);
 assert.equal(present({mode:'o4',linked:true,videoEnabled:true,videoLive:true,videoWidth:1920,videoHeight:1080}).live,true);
});
