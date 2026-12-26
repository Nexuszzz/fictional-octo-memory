(function(root){
  'use strict';
  class PressedKeys {
    constructor(){this.pointers=new Map();this.keyboard=new Set();}
    down(id,key){if(/^[WASDRF]$/.test(key))this.pointers.set(id,key);}
    up(id){this.pointers.delete(id);}
    key(key,down){if(/^[WASDRF]$/.test(key)){if(down)this.keyboard.add(key);else this.keyboard.delete(key);}}
    clear(){this.pointers.clear();this.keyboard.clear();}
    value(){return [...new Set([...this.pointers.values(),...this.keyboard])].sort().join('');}
  }
  function cameraPresentation(state){
    if(state.mode==='demo')return {visible:false,live:false,label:'SIMULATOR · BUKAN VIDEO KAMERA'};
    if(state.videoEnabled===false)return {visible:false,live:false,label:'VIDEO DIJEDA'};
    const live=!!state.videoLive&&!!state.linked;
    const label=live?(state.videoBootstrap?`KAMERA NEO · ${state.videoWidth}×${state.videoHeight} · HEVC KONTINU`:`KAMERA NEO · ${state.videoWidth}×${state.videoHeight} · HEVC`):
      state.videoEverDisplayed?'GAMBAR TERHENTI · BUKAN VIDEO LANGSUNG':
      !state.linked?(state.mode==='o4'?'O4 TERPUTUS · COLOK USB-C RC-N3':'KONEKSI TERPUTUS · HUBUNGKAN NEO'):
      state.videoPacketAge>2000?'ALIRAN KAMERA TERHENTI':
      state.videoPackets>0?(state.waitConfig?'VIDEO MASUK · MENUNGGU KONFIGURASI HEVC':'VIDEO MASUK · MENUNGGU KEYFRAME / TAMPILAN'):'MENUNGGU VIDEO KAMERA NEO';
    return {visible:true,live,label};
  }
  if(typeof module!=='undefined'&&module.exports)module.exports={PressedKeys,cameraPresentation};
  if(!root.document)return;
  const $=id=>document.getElementById(id),keys=new PressedKeys(),yawPointers=new Map();
  let state={mode:'demo',step:0,enabled:false,linked:false,openLoop:true,forceLanding:false,gamepad:'',simFlying:false,gain:.25,x:0,y:0,height:0,tx:0,rx:0,age:-1,axes:[0,0,0,0],logs:[]};
  let panel=false,hold=null,holdStart=0,holdPointer=null,deviceSignature='',lastNative=performance.now();
  const native=!!root.NeoNative;
  function post(action,data={}){if(native)root.NeoNative.post(JSON.stringify({action,...data}));else browserAction(action,data);}
  function toast(text){$('toast').textContent=text;$('toast').hidden=false;clearTimeout(toast.timer);toast.timer=setTimeout(()=>$('toast').hidden=true,3000);}
  function currentYaw(){let sum=0;for(const v of yawPointers.values())sum+=v;return Math.max(-1,Math.min(1,sum));}
  function paintKeys(){
    document.querySelectorAll('[data-key]').forEach(b=>b.classList.toggle('pressed',keys.value().includes(b.dataset.key)));
    const y=currentYaw();
    document.querySelectorAll('[data-yaw]').forEach(b=>b.classList.toggle('pressed',y===Number(b.dataset.yaw)));
  }
  function cancelHold(){if(hold!==null)cancelAnimationFrame(hold);hold=null;holdPointer=null;$('hold-progress').style.transform='scaleX(0)';}
  function clearControls(){keys.clear();yawPointers.clear();paintKeys();cancelHold();post('input',{keys:''});post('yaw',{value:0});}
  root.clearControls=clearControls;
  function openPanel(){clearControls();panel=true;post('panel',{open:true});$('panel').hidden=false;$('backdrop').hidden=false;$('open-panel').setAttribute('aria-expanded','true');}
  root.closePanel=function(){if(panel){clearControls();panel=false;post('panel',{open:false});$('panel').hidden=true;$('backdrop').hidden=true;$('open-panel').setAttribute('aria-expanded','false');}else post('neutral');};
  function allowKeys(){return !panel&&!document.hidden&&state.enabled&&(state.mode==='demo'||state.ready);}
  document.querySelectorAll('[data-key]').forEach(button=>{
    button.addEventListener('pointerdown',e=>{e.preventDefault();if(!allowKeys()){toast('Aktifkan kontrol terlebih dahulu.');return;}button.setPointerCapture(e.pointerId);keys.down(e.pointerId,button.dataset.key);paintKeys();post('input',{keys:keys.value()});});
    const release=e=>{keys.up(e.pointerId);paintKeys();post('input',{keys:keys.value()});};
    button.addEventListener('pointerup',release);button.addEventListener('pointercancel',release);button.addEventListener('lostpointercapture',release);
    button.addEventListener('pointermove',e=>{if(!keys.pointers.has(e.pointerId))return;const r=button.getBoundingClientRect();if(e.clientX<r.left-56||e.clientX>r.right+56||e.clientY<r.top-56||e.clientY>r.bottom+56)release(e);});
    button.addEventListener('contextmenu',e=>e.preventDefault());
  });
  document.querySelectorAll('[data-yaw]').forEach(button=>{
    button.addEventListener('pointerdown',e=>{e.preventDefault();if(!allowKeys()){toast('Aktifkan kontrol terlebih dahulu.');return;}button.setPointerCapture(e.pointerId);yawPointers.set(e.pointerId,Number(button.dataset.yaw));paintKeys();post('yaw',{value:currentYaw()});});
    const release=e=>{yawPointers.delete(e.pointerId);paintKeys();post('yaw',{value:currentYaw()});};
    button.addEventListener('pointerup',release);button.addEventListener('pointercancel',release);button.addEventListener('lostpointercapture',release);
    button.addEventListener('contextmenu',e=>e.preventDefault());
  });
  root.hardwareKey=function(key,down){key=key.toUpperCase();if(key===' '){if(down){clearControls();post('neutral');}return;}if(!allowKeys()&&down)return;keys.key(key,down);paintKeys();post('input',{keys:keys.value()});};
  document.addEventListener('keydown',e=>{if(/^[wasdrf ]$/i.test(e.key)){e.preventDefault();root.hardwareKey(e.key,true);}});
  document.addEventListener('keyup',e=>{if(/^[wasdrf ]$/i.test(e.key)){e.preventDefault();root.hardwareKey(e.key,false);}});
  document.addEventListener('visibilitychange',clearControls);root.addEventListener('blur',clearControls);document.addEventListener('contextmenu',e=>e.preventDefault());
  $('mode-demo').onclick=()=>{clearControls();post('mode',{value:'demo'});root.closePanel();};
  if($('mode-o4'))$('mode-o4').onclick=()=>{clearControls();post('mode',{value:'o4'});openPanel();};
  $('mode-neo').onclick=()=>{clearControls();post('mode',{value:'neo'});openPanel();};
  $('open-panel').onclick=openPanel;$('close-panel').onclick=root.closePanel;$('backdrop').onclick=root.closePanel;
  $('arm').onclick=()=>{clearControls();post('arm');};$('neutral').onclick=()=>{clearControls();post('neutral');};
  $('takeoff').addEventListener('pointerdown',e=>{
    e.preventDefault();if(!allowKeys()){toast('Aktifkan kontrol sebelum takeoff.');return;}if(holdPointer!==null)return;
    clearControls();holdPointer=e.pointerId;$('takeoff').setPointerCapture(e.pointerId);holdStart=performance.now();
    function progress(t){const fraction=Math.min(1,(t-holdStart)/1000);$('hold-progress').style.transform=`scaleX(${fraction})`;if(fraction>=1){cancelHold();post('takeoff');}else hold=requestAnimationFrame(progress);}
    hold=requestAnimationFrame(progress);
  });
  ['pointerup','pointercancel','lostpointercapture'].forEach(name=>$('takeoff').addEventListener(name,cancelHold));
  $('land').onclick=()=>{clearControls();post('land');};
  $('force-land').onclick=()=>{clearControls();post('forceLand');};
  $('open-loop-toggle').onclick=()=>{clearControls();post('openLoop',{enabled:!state.openLoop});};
  $('gain-button').onclick=openPanel;
  $('join-wifi').onclick=()=>{clearControls();post('joinWifi');};
  $('ai-toggle').onclick=()=>post('aiToggle',{enabled:!state.aiEnabled});
  $('video-toggle').onclick=()=>post('video',{enabled:state.videoEnabled===false});
  $('video-recover').onclick=()=>post('recoverVideo');
  document.querySelectorAll('[data-gain]').forEach(b=>b.onclick=()=>{clearControls();post('gain',{value:Number(b.dataset.gain)});});
  for(const action of ['scan','wifi','credentials','connect','disconnect','export','guide'])$(action).onclick=()=>{clearControls();post(action);};
  $('release-wifi').onclick=()=>{clearControls();post('releaseWifi');};
  $('rcn3-probe').onclick=()=>{clearControls();post('rcn3Probe');};
  $('rcn3-idr').onclick=()=>{clearControls();post('rcn3Idr',{route:$('rcn3-route').value});};
  $('rcn3-software').onclick=()=>post('rcn3Software',{enabled:state.rcn3Software===false});
  if($('rcn3-auto-gdr'))$('rcn3-auto-gdr').onclick=()=>{clearControls();post('rcn3AutoGdr',{enabled:state.rcn3AutoGdr===false});};
  if($('rcn3-auto-idr'))$('rcn3-auto-idr').onclick=()=>{clearControls();post('rcn3AutoIdr',{enabled:state.rcn3AutoIdr===false});};
  if($('rcn3-bootstrap'))$('rcn3-bootstrap').onclick=()=>{clearControls();post('rcn3Bootstrap',{enabled:!state.rcn3Bootstrap});};
  if($('rcn3-control'))$('rcn3-control').onclick=()=>{clearControls();post('rcn3Control',{enabled:state.rcn3ControlEnabled===false});};
  $('rcn3-stop').onclick=()=>{clearControls();post('rcn3Stop');};
  if($('return-hub'))$('return-hub').onclick=()=>{clearControls();post('hub');};
  root.receiveNative=function(next){
    lastNative=performance.now();if(!next.enabled||next.mode!==state.mode||(!next.linked&&next.mode==='neo')){keys.clear();yawPointers.clear();paintKeys();cancelHold();}
    state=next;render();
  };
  let lastNotice=0;
  $('share').onclick=()=>{clearControls();post('share');};
  for(const action of ['photo','record','sound','boxes','voice','profile','gallery'])
    $(action).onclick=()=>post(action);
  document.querySelectorAll('[data-format]').forEach(el=>el.onclick=()=>post('captureMode',{value:el.dataset.format}));
  function renderMedia(){
    const live=state.mode!=='demo'&&state.videoLive&&state.linked;
    const busy=state.recording||state.saving, mode=state.captureMode||'AI';
    $('photo').disabled=!live||!!state.photoBusy;
    $('record').disabled=!!state.saving||(!live&&!state.recording);
    $('record').classList.toggle('on',!!state.recording);
    $('record').setAttribute('aria-label',state.recording?'Hentikan rekaman':'Rekam video');
    $('sound').setAttribute('aria-pressed',state.sound!==false);
    $('sound').classList.toggle('silent',state.sound===false);
    const sec=Math.floor((state.recordMs||0)/1000);
    $('rec-time').hidden=!busy;
    $('rec-time').textContent=state.saving?'Menyimpan…':state.preparing?'Menyiapkan…':'● '+String(Math.floor(sec/60)).padStart(2,'0')+':'+String(sec%60).padStart(2,'0');
    $('capture-label').hidden=!live;
    $('capture-label').textContent=mode==='KEDUANYA'?'ASLI + AI':mode;
    $('people-count').hidden=!live||!state.aiEnabled;
    $('people-count').textContent=state.peopleCount>=0?state.peopleCount+' orang':'AI menunggu';
    if(state.mediaNotice&&lastNotice!==state.mediaNotice){lastNotice=state.mediaNotice;toast(state.mediaMessage);}
    if(!panel)return;
    $('boxes').textContent=state.boxes===false?'Kotak disembunyikan':'Kotak terlihat';
    $('boxes').setAttribute('aria-pressed',state.boxes!==false);
    $('voice').textContent=state.voice==='ORIGINAL'?'Suara Asli':'Suara Hari Ibu';
    $('profile').disabled=!!busy;
    $('profile').hidden=mode==='ASLI';
    $('profile').textContent='Video AI · '+(state.profile||'Lancar');
    document.querySelectorAll('[data-format]').forEach(el=>{
      el.disabled=!!busy;el.setAttribute('aria-pressed',mode===el.dataset.format);
    });
    $('format-note').textContent=mode==='ASLI'?'Tanpa kotak. Video mengikuti resolusi kamera.':
      (mode==='AI'?'Satu file dengan hasil deteksi. ':'Dua file terpisah, Asli dan AI. ')+'Foto atau rekaman menyalakan AI. Video tanpa audio.';
    $('media-status').textContent=state.mediaStatus||'Tersimpan di Galeri HP';
    $('share-status').textContent=state.share||'Kamera tidak dibagikan';$('share').textContent=state.sharing?'Lihat kode atau berhenti':'Bagikan kamera';
    $('gallery').disabled=!state.hasMedia||!!busy||!!state.enabled||!!state.motors;
    $('recovery-status').textContent='Pemulihan otomatis video · '+(state.recoveries||0)+' kali';
  }
  function render(){
    renderMedia();
    $('ai-toggle').textContent=state.aiEnabled?'AI ON':'AI OFF';
    $('ai-toggle').classList.toggle('active',!!state.aiEnabled);
    $('ai-toggle').disabled=state.mode==='demo';
    $('ai-status').textContent=state.aiStatus||'AI Orang: OFF';
    const demo=state.mode==='demo',o4=state.mode==='o4';
    document.body.classList.toggle('o4-mode',o4);
    $('mode-demo').classList.toggle('selected',demo);
    if($('mode-o4')){$('mode-o4').classList.toggle('selected',o4);$('mode-o4').setAttribute('aria-pressed',o4);}
    $('mode-neo').classList.toggle('selected',!demo&&!o4);
    $('mode-demo').setAttribute('aria-pressed',demo);$('mode-neo').setAttribute('aria-pressed',!demo&&!o4);
    $('link-badge').textContent=demo?'SIMULATOR':o4?(state.linked?'O4 RC-N3 · FPV':'O4 RC-N3 · USB?'):state.linked?(state.openLoop?'NEO 1 · OPEN-LOOP':'NEO 1 · UDP ACK'):'NEO 1 · OFFLINE';$('link-badge').classList.toggle('live',!demo);
    const step=demo||o4?0:Number(state.step||0);
    document.querySelectorAll('#pipeline-steps [data-step]').forEach(el=>{const n=Number(el.dataset.step);el.classList.toggle('done',step>=n);el.classList.toggle('active',!demo&&!o4&&step===n-1);});
    const presentation=cameraPresentation(state),camera=presentation.live;
    document.body.classList.toggle('camera-visible',presentation.visible);
    document.body.classList.toggle('camera-live',camera);
    $('stage-label').textContent=demo?'SIMULASI LOKAL':o4?'O4 RC-N3 / USB-C':(state.openLoop?'NEO 1 / OPEN-LOOP':'NEO 1 / MANUAL');$('stage-caption').textContent=demo?'Latihan input sebelum menghubungkan drone.':(state.phase||'Menunggu sesi Neo');
    document.body.classList.toggle('video-frozen',!demo&&presentation.visible&&!camera&&!!state.videoEverDisplayed);
    $('center-text').textContent=presentation.label;$('app').classList.toggle('live-field',!demo);
    $('sim-drone').style.transform=demo?`translate(${state.x*8}px,${-state.y*8}px) scale(${1+state.height*.025})`:'none';
    $('height-label').textContent=demo?'TINGGI SIM.':(o4?'TINGGI O4':'TINGGI LIVE');$('height').innerHTML=demo?`${Number(state.height||0).toFixed(1)} <small>m</small>`:state.telemetryFresh&&Number.isFinite(state.liveHeight)?`${state.liveHeight.toFixed(1)} <small>m</small>`:(state.openLoop?'OPEN-LOOP':'— <small>belum diukur</small>');
    $('packets-label').textContent=demo?'POSISI SIM.':(o4?'O4 USB-C':'PAKET UDP');$('packets').innerHTML=demo?`${Number(state.x||0).toFixed(1)} / ${Number(state.y||0).toFixed(1)} <small>m</small>`:o4?`${Number(state.o4Mbps||0).toFixed(1)} <small>Mbps ·</small> ${state.o4AccessUnits||0} <small>AU</small>`:`${state.tx} <small>TX /</small> ${state.rx} <small>RX</small>`;
    if(render.gain!==state.gain){render.gain=state.gain;$('gain-button').innerHTML=`${Math.round(state.gain*100)}<small>%</small><i></i>`;document.querySelectorAll('[data-gain]').forEach(b=>b.classList.toggle('selected',Math.abs(Number(b.dataset.gain)-state.gain)<.001));}
    $('arm').classList.toggle('armed',state.enabled);$('arm').querySelector('span').textContent=state.enabled?'Kunci kontrol':'Aktifkan kontrol';
    const startBlocked=state.telemetryFresh&&state.startReason!==0;
    $('arm').disabled=!demo&&(o4||!state.ready||startBlocked);
    const blocked=!demo&&!state.launchReady;
    if(blocked&&holdPointer!==null)cancelHold();
    $('takeoff').disabled=o4||blocked||!state.enabled||(!demo&&(!state.ready||startBlocked||state.motors));
    $('land').disabled=demo?!state.simFlying:o4?true:!(state.negotiated||(state.openLoop&&state.linked));
    $('land').textContent=state.forceLanding?'Mendarat…':'Land';
    $('force-land').disabled=demo?!state.simFlying:(o4||!state.linked||!state.enabled);
    $('open-loop-toggle').disabled=demo||o4||!!state.enabled||!!state.motors;
    $('open-loop-toggle').textContent=state.openLoop?'Mode Open-Loop: AKTIF (Eksperimental)':'Mode Open-Loop: NONAKTIF (Mode Ketat)';
    $('open-loop-toggle').classList.toggle('accent',!!state.openLoop);
    $('video-toggle').disabled=demo||o4;$('video-recover').disabled=demo||!(o4?state.o4Active:(state.negotiated||(state.openLoop&&state.linked)));
    $('video-toggle').textContent=state.videoEnabled===false?'Aktifkan video':'Jeda video';
    $('video-status').textContent=demo?'Video hanya untuk sesi Neo asli':`${camera?state.videoStatus:presentation.label} · ${state.videoPackets||0} paket`;
    $('gamepad-status').textContent=state.gamepad?`Gamepad Android: ${state.gamepad}`:'Gamepad Android: belum terdeteksi (gerakkan stik)';
    $('video-frames').textContent=state.videoFrames||0;$('video-drops').textContent=state.videoDrops||0;
    $('battery').textContent=!demo&&state.batteryFresh&&Number.isFinite(state.battery)?`${state.battery}%`:'—';
    $('session-phase').textContent=demo?'Simulator offline':`${state.phase||'Belum tersambung'}${state.telemetryFresh&&state.startReason!==0?' · FC start reason 0x'+Number(state.startReason).toString(16).padStart(2,'0'):''}`;
    const axes=state.axes||[0,0,0,0];$('meter-x').style.width=`${Math.min(100,Math.hypot(...axes)*250)}%`;
    const yawLabel=currentYaw()<0?'YAW-L':currentYaw()>0?'YAW-R':'';
    $('input-value').textContent=o4?(/RC-N3/i.test(state.gamepad||'')&&Math.hypot(...axes)>0.02?'STIK O4':'RADIO O4'):(state.forceLanding?'FORCE LAND':([keys.value(),yawLabel].filter(Boolean).join('+')||(Math.hypot(...axes)>0.01?(/RC-N3/i.test(state.gamepad||'')?'RC-N3':'GAMEPAD'):'NETRAL')));
    const launchNote=!demo&&!o4&&state.linked&&!state.motors&&state.enabled&&blocked?state.launchReason:'';
    $('status-text').textContent=o4?(camera?'O4 FPV · '+(state.fps||0)+' fps · '+Number(state.o4Mbps||0).toFixed(1)+' Mbps'+(state.batteryFresh?' · '+state.battery+'%':''):state.status||'O4 RC-N3 · colok kabel USB-C'):(state.command&&/dikunci|Land|ditolak|mendarat/i.test(state.command)?state.command:
      launchNote||state.command||(!demo&&state.negotiated&&camera?'WLM aktif · kamera '+(state.fps||0)+' fps'+(state.ackAge>=0?' · ACK '+state.ackAge+' ms':''):state.status)||'Siap');
    $('ble-status').textContent=state.bleStatus||'Bluetooth belum digunakan';$('tx').textContent=state.tx;$('rx').textContent=state.rx;$('age').textContent=state.age>=0?`${state.age} ms`:'—';$('credentials').hidden=!state.credentials;
    if(panel&&state.logs)$('logs').textContent=(state.logs||[]).join('\n')||'Belum ada catatan.';
    const devices=state.devices||[];const signature=JSON.stringify(devices);if(signature!==deviceSignature){deviceSignature=signature;$('devices').replaceChildren();for(const device of devices){const b=document.createElement('button');b.className='device';b.textContent=device.name;const sub=document.createElement('small');sub.textContent=device.address;b.append(sub);b.onclick=()=>post('pair',{address:device.address});$('devices').append(b);}}
    $('wifi-status').textContent=state.wifiStatus||'Wi-Fi belum diminta';
    $('join-wifi').disabled=demo||o4||!state.credentials||!!state.wifiRequest||state.linked;
    $('join-wifi').textContent=state.wifiConnected?'Wi-Fi Neo tersambung':state.wifiRequest?'Menunggu Android menyambungkan Wi-Fi':state.wifiDirectSupported===false?'Lihat Wi-Fi untuk sambungan manual':'2. Hubungkan Wi-Fi Neo langsung';
    $('connect').disabled=demo||o4||state.linked;$('disconnect').disabled=demo||o4||!state.linked;$('release-wifi').disabled=demo||o4||(!state.wifiConnected&&!state.wifiRequest&&!state.credentials&&!state.linked);$('scan').disabled=demo||o4;
    if($('rcn3-status'))$('rcn3-status').textContent=state.rcn3Status||'Belum terdeteksi · colok kabel USB-C port atas RC-N3';
    if($('rcn3-sticks'))$('rcn3-sticks').textContent=state.rcn3Sticks||'Stik RC-N3: menunggu paket 06/05 (gerakkan stik untuk uji)';
    $('o4-controls').hidden=!o4;
    $('o4-note').hidden=!o4;
    if(o4){
      $('rcn3-idr').disabled=!state.rcn3Active;
      $('rcn3-idr').textContent=$('rcn3-route').value==='link'?'Minta IDR O4':'Kirim ke kamera';
      $('rcn3-auto-idr').textContent=state.rcn3AutoIdr===false?'Auto IDR: OFF':`Auto IDR: ON · ${state.rcn3Attempts||0}/6`;
      $('rcn3-auto-idr').classList.toggle('accent',state.rcn3AutoIdr!==false);
      if($('rcn3-auto-gdr')){$('rcn3-auto-gdr').textContent=state.rcn3AutoGdr===false?'Auto-GDR (<1 dtk): OFF':'Auto-GDR (<1 dtk): ON';$('rcn3-auto-gdr').classList.toggle('accent',state.rcn3AutoGdr!==false);}
      $('rcn3-software').textContent='Decoder GDR · '+(state.rcn3Software===false?'Sistem':'Software');
      $('rcn3-software').disabled=!!state.rcn3Bootstrap;
      $('rcn3-bootstrap').disabled=!state.rcn3Active||state.waitConfig||state.rcn3Key;
      $('rcn3-bootstrap').textContent=state.rcn3Bootstrap?'P-frame Cache (GDR): ON':'P-frame Cache (GDR): OFF';
      $('rcn3-bootstrap').classList.toggle('accent',!!state.rcn3Bootstrap);
      $('rcn3-cache').textContent=state.rcn3GdrStatus||('Konfigurasi HEVC · '+state.rcn3Config);
    }
    if($('o4-meta'))$('o4-meta').textContent=`TX IDR: ${state.rcn3IdrSent||0} · Balasan: ${state.rcn3LastReply||'—'} · O4 ${Number(state.o4Mbps||0).toFixed(1)} Mbps (${state.o4AccessUnits||0} AU). 0 perintah terbang dikirim lewat USB-C.`;
    if($('rcn3-control')){$('rcn3-control').textContent=state.rcn3ControlEnabled!==false?'Stik ke Mode Wi-Fi/Sim: AKTIF':'Stik ke Mode Wi-Fi/Sim: NONAKTIF';$('rcn3-control').classList.toggle('accent',state.rcn3ControlEnabled!==false);}
    if($('rcn3-stop'))$('rcn3-stop').disabled=!state.rcn3Active;
    if($('return-hub'))$('return-hub').disabled=!!state.enabled||!!state.motors;
  }
  let simKeys='',simTouched=0,simLanding=false,previewTime=performance.now();
  function browserAction(action,data){
    switch(action){
      case 'input':simKeys=data.keys;simTouched=performance.now();break;
      case 'yaw':break;
      case 'mode':state={...state,mode:data.value,enabled:false,simFlying:false,x:0,y:0,height:0,command:'',status:data.value==='demo'?'Simulator siap':'Kontrol asli memerlukan APK Android'};simKeys='';break;
      case 'openLoop':state.openLoop=!!data.enabled;state.command=state.openLoop?'Mode Open-Loop aktif':'Mode Open-Loop nonaktif';break;
      case 'arm':if(state.mode==='demo'){state.enabled=!state.enabled;state.command=state.enabled?'Kontrol aktif · tahan tombol arah':'Kontrol dikunci';}else toast('Gunakan APK Android untuk Bluetooth dan UDP.');break;
      case 'neutral':simKeys='';state.command='Input netral';break;
      case 'gain':state.gain=data.value;break;
      case 'takeoff':if(state.mode==='demo'&&state.enabled){state.simFlying=true;state.height=.8;simLanding=false;state.command='Simulator mengudara';}break;
      case 'land':case 'forceLand':simLanding=true;state.command='Simulator mendarat';break;
      case 'guide':toast('WASD bergerak, RF naik–turun, ↺/↻ yaw. Live Neo hanya tersedia di APK Android.');break;
      case 'export':{const blob=new Blob(['Moontopia 1.0.0 · browser simulator\nTidak ada sesi drone.'],{type:'text/plain'});const url=URL.createObjectURL(blob),a=document.createElement('a');a.href=url;a.download='moontopia-preview.txt';a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);break;}
      default:toast('Fitur koneksi ini tersedia di APK Android.');
    }
    render();
  }
  setInterval(()=>{
    if(native&&performance.now()-lastNative>1500){if(state.enabled)post('neutral');keys.clear();yawPointers.clear();cancelHold();state.enabled=false;state.linked=false;state.videoLive=false;state.command='Respons aplikasi terhenti · kontrol dikunci';paintKeys();render();}
    if(native){if(!state.enabled)return;post('input',{keys:allowKeys()?keys.value():''});if(allowKeys()&&currentYaw()!==0)post('yaw',{value:currentYaw()});}
    else{
      const t=performance.now(),dt=Math.min(.1,(t-previewTime)/1000);previewTime=t;
      if(!panel&&!document.hidden&&state.enabled){simKeys=keys.value();simTouched=t;}
      const active=state.enabled&&t-simTouched<250&&!panel&&!document.hidden?simKeys:'';
      const axis=(p,n)=>(active.includes(p)?1:0)-(active.includes(n)?1:0);let roll=axis('D','A'),pitch=axis('W','S'),norm=Math.max(1,Math.hypot(roll,pitch));state.axes=[roll/norm*state.gain,pitch/norm*state.gain,axis('R','F')*state.gain,currentYaw()*state.gain];
      if(state.simFlying){state.x=Math.max(-20,Math.min(20,state.x+state.axes[0]*dt*4));state.y=Math.max(-20,Math.min(20,state.y+state.axes[1]*dt*4));state.height=Math.max(0,Math.min(10,state.height+(simLanding?-.6:state.axes[2]*2)*dt));if(state.height===0){state.simFlying=false;simLanding=false;state.enabled=false;state.command='Simulator mendarat · kontrol dikunci';}}
      render();
    }
  },40);
  render();
})(typeof window==='undefined'?globalThis:window);
