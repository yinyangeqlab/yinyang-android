'use strict';
const main=document.querySelector('main');
let syncView='library',libraryType='eq',backupName='',backupKind='';
let library={eqs:[],measurements:[]}, model=false, job, jobUrl, output, linked=false, linkCode='', active='Sync';
let standalone=false;
// 'companion' in YYEQ5K, 'phone-eq' when YYEQ PhoneEQ hosts the generator.
let host='companion';
let localMeasurement,localTarget,localLeft,localRight,localKind='';
const el=(tag,value,parent=main)=>{const n=document.createElement(tag);if(value!=null)n.textContent=value;parent.append(n);return n;};
function btn(label,fn,parent=main){const b=el('button',label,parent);b.onclick=fn;return b;}
function status(msg){document.querySelector('#status').textContent=msg;}
function init(plus,paired,bg,ink,panel,line,theme,autoEq=false,accent,muted,tint,withoutDevice=false,hostApp='companion'){
  active=autoEq?'Auto EQ':'Sync';
  standalone=withoutDevice;host=hostApp==='phone-eq'?'phone-eq':'companion';
  model=plus;linked=paired;Object.entries({bg,ink,panel,line,accent,muted,tint}).forEach(([k,v])=>{if(v)document.body.style.setProperty('--'+k,v);});
  document.body.style.colorScheme=theme;draw();
}
let workerSource=bundledWorker;
function fitterUpdate(source){workerSource=source||bundledWorker;}
let staged, linkIssued=0, ended='', approvalTimer;
function stagePage(first,data){
 if(first)staged={eqs:[],measurements:[],epoch:data.epoch,revision:data.revision,writable:data.writable===true};
 staged.eqs.push(...data.eqs);staged.measurements.push(...data.measurements);
}
/** Redraws after new data without moving the page under the listener's finger. */
function redraw(){const top=window.scrollY;draw();window.scrollTo(0,top);}
const fitting=()=>active==='Auto EQ' && !!(job || output);
const unsure=()=>'Couldn’t confirm whether “'+unconfirmed.name+'” was saved. Refresh when you’re online.';
/** The page keeps the result of a save on screen while the library refreshes. */
function syncStarted(){
 if(!refused && !unconfirmed && !justSaved && !ended && !fitting() && (linked || active!=='Auto EQ'))status('Reading saved audio settings…');
}
/** The library did not change. A refused or unconfirmed save matters more than the note. */
function syncNote(note){
 const text=refused || (unconfirmed?.uncertain?unsure():'');refused='';
 if(text)status(text);
 else if(!fitting() && (linked || active!=='Auto EQ'))status(note);
}
function receivedOffline(data){
 if(!data)return;
 const keepFit=fitting(),note=refused || (unconfirmed?.uncertain?unsure():justSaved?'Saved to My Collection.':'');
 library={...data,writable:false,offline:true};if(!keepFit)redraw();
 if(note || !keepFit)status(note || 'Using the library saved on this phone.');
 justSaved=false;refused='';
}
function received(data){
 const keepFit=fitting();
 const same=linked && !library.offline && data.revision!=null && library.epoch===data.epoch && library.revision===data.revision && library.writable===data.writable;
 let note=justSaved?'Saved to My Collection.':refused?refused+' Refreshed just now.':'';
 if(unconfirmed?.uncertain){
   if(unconfirmed.kind!=='backup'){
     note=arrived(data,unconfirmed)?'Saved to My Collection.':'“'+unconfirmed.name+'” is not in My Collection yet. Save it again.';unconfirmed=null;
   }else if(data.writable)note='Checking your backups…';
   else{note='Couldn’t confirm whether “'+unconfirmed.name+'” was backed up. This link can no longer read your backups.';unconfirmed=null;}
 }
 library=data;linked=true;linkCode='';ended='';clearTimeout(approvalTimer);
 if(!keepFit && !same)redraw();
 if(note || !keepFit)status(note || 'Synced from your browser account.');
 justSaved=false;refused='';if(library.writable)Phone.history(0);
}
function signedOut(){unconfirmed=null;refused='';resetSyncedRanks();clearAccountSelection();syncView='library';libraryType='eq';backupName='';backupKind='';historyRows=[];historyNext=null;stopJob();library={eqs:[],measurements:[]};linked=false;linkCode='';ended='';clearTimeout(approvalTimer);draw();}
function pairing(code,issued){
 clearTimeout(approvalTimer);ended='';linkCode=code;linkIssued=issued;draw();
 approvalTimer=setTimeout(()=>{if(!linked && linkCode===code)Phone.expireRequest();},Math.max(0,issued+600000-Date.now()));
}
/** A code ended before it was approved. The page never had account data, so a running fit and its target stay. */
function requestEnded(reason){
 if(linked)signedOut();
 linkCode='';clearTimeout(approvalTimer);ended=reason;
 if(active!=='Auto EQ')draw();
}
function stopJob(){
 if(job){job.terminate();job=null;}
 if(jobUrl){URL.revokeObjectURL(jobUrl);jobUrl=null;}
 output=null;
}
const someMatch=m=>m && (m.channelMatchPreset || (m.leftPoints?.length && m.rightPoints?.length));
function peq(bank){
  const fs=bank.filters;const rows=(fs.length?fs:[{hz:1000,gain:0,q:1,type:'PK'}]).map((f,i)=>
    'Filter '+(i+1)+': '+(fs.length?'ON':'OFF')+' '+(f.type||'PK')+' Fc '+f.hz+' Hz Gain '+f.gain+' dB Q '+f.q);
  return 'Preamp: '+Math.round(bank.preamp*10)/10+' dB\n'+rows.join('\n');
}
function channelPeq(channels){return channels.map((c,i)=>'Channel: '+(i?'R':'L')+'\n'+peq(c)).join('\n');}
/** At most two decimals on screen. The saved value stays exact. */
const short=value=>Math.round(value*100)/100;
const db=value=>{const shown=short(value),size=String(Math.abs(shown));return (shown<0?'−':shown>0?'+':'')+(size.includes('.')?size:size+'.0')+' dB';};
/** Why the linked 5K cannot hold this EQ, or nothing when it can. */
function tooLarge(main,ears){
  if(standalone)return '';
  const flat={filters:[],preamp:0},name=model?'5K Plus':'5K';
  const used=main?.filters.length||0,each=ears?Math.max(...ears.map(ear=>ear.filters.length)):0;
  if(model?used>30 || Math.max(0,used-10)+each>20:used>10 || each>10)
    return 'Uses '+used+(ears?' main and '+each+' left/right filters.':' filters.')+(model?' The 5K Plus holds 30 in total.':' The 5K holds 10.');
  return Phone.fits(peq(main||flat),channelPeq(ears||[flat,flat]))?'':'Uses values outside the '+name+' limits.';
}
function use(title,shared,channels,graph){
  const match=channels&&channelPeq(channels);
  Phone.draft(JSON.stringify({name:title,shared:shared?peq(shared):'',match:match||'',graph}));
}
function draftButton(label,load,parent){
 const button=btn(label,load,parent);button.disabled=standalone;return button;
}
function showTab(autoEq){
 const next=autoEq?'Auto EQ':'Sync';
 if(active!==next){stopJob();active=next;draw();window.scrollTo(0,0);}
}
function draw(){
 main.replaceChildren();main.className=active==='Auto EQ'?'auto-eq':'sync';
 if(!standalone)el('h1',active);

 const msg=el('p','');msg.id='status';msg.setAttribute('role','status');
 if(active==='Auto EQ'){
   fitForm();
   if(linked){
     const browse=btn('Saved EQs and Channel Match',()=>{
       syncView='library';libraryType='eq';Phone.openSavedLibrary();
     });
     browse.className='sync-text';browse.disabled=!!job;
   }
   return;
 }
 if(!linked){
   const section=el('section');section.className='sync-link';
   if(linkCode){
     el('h2','Compare your code',section);
     el('p','Open the request in your browser. Approve with your existing Sync account, or choose Use Sync ID with your passkey or recovery code.',section);
     const code=el('strong',linkCode.slice(0,4)+' '+linkCode.slice(4),section);code.className='sync-code';
     el('small','Expires at '+new Date(linkIssued+600000).toLocaleTimeString([],{hour:'numeric',minute:'2-digit'}),section);
     btn('Open approval in browser',()=>Phone.openApproval(),section).className='sync-primary';
     btn('Share approval link',()=>Phone.shareApproval(),section);
     const more=el('details',null,section);el('summary','Other linking options',more);
     btn('Open in-app browser',()=>Phone.approvalInApp(),more);
     btn('Check approval',()=>Phone.refresh(),more);
     btn('Get new code',()=>Phone.link(),more);
     btn('Wrong code or cancel',()=>Phone.cancelRequest(),section);
   }else{
     const messages={cancel:['Request cancelled','Do not approve the old code. Get a new code to link your account.'],
       expired:['Code expired','Get a new code to start again.']};
     const copy=messages[ended]||['Link your library','Read your saved audio settings and choose presets or measurements to send to My Collection. Your link lasts until you disconnect or revoke it.'];
     el('h2',copy[0],section);el('p',copy[1],section);
     btn(ended?'Get new code':'Connect to an existing Sync account',()=>Phone.link(),section).className='sync-primary';
   }
   btn('Report issue',()=>Phone.reportIssue(),section).className='sync-text';
   return;
 }
 const controls=el('div');controls.className='sync-controls';
 el('strong',library.paused?'Sync unavailable':library.offline?'Offline copy':'Account linked',controls);
 btn('Refresh',()=>Phone.refresh(),controls);
 const account=el('details',null,controls);el('summary','Account settings',account);
 btn('Manage browser devices',()=>Phone.browserDevices(),account);
 btn('Manage in My Collection',()=>Phone.collection(),account);
 btn('Disconnect',()=>Phone.disconnect(),account);
 if(library.paused){
   el('p','The site did not let this phone read your library. Your saved EQs stay in your account. If Sync is paused, turn it on in your browser, then tap Refresh. If this phone was removed, disconnect and link it again.');
   return;
 }
 segments(main,'Sync activity',[['library','Library'],['backup','Preset Backups']],syncView,value=>{syncView=value;draw();});
 if(syncView==='backup'){
   if(library.writable)backupPanel();
   else el('p',library.offline?'Connect to the internet to save a backup or view its history.':'To enable backups on an older link, disconnect and approve a new code.');
   return;
 }
 const matches=[...library.measurements.map(m=>[m.name,m]),...library.eqs.map(e=>[e.name,e.channelMatch])].filter(([,m])=>someMatch(m));
 const groups=[['eq','Saved EQs',library.eqs.length],['measurement','Measurements',library.measurements.length],['match','Channel Match',matches.length]];
 const categories=el('div');categories.className='library-categories';categories.setAttribute('aria-label','Library type');categories.setAttribute('role','group');
 for(const [key,title,count] of groups){
   const b=btn(title,()=>{libraryType=key;draw();},categories);
   b.setAttribute('aria-pressed',String(libraryType===key));b.setAttribute('aria-label',title+', '+count);
 }
 const [,title,count]=groups.find(([key])=>key===libraryType);
 el('h2',title+' ('+count+')');
 if(count && libraryType==='eq')el('p',(library.offline?'Copy from your last sync. Not playing.':'Saved in your account. Not playing.')+(standalone?' Choose your Qudelix on the start screen to load one.':''));
 if(!count){el('p',libraryType==='eq'?'No EQs are saved to your account yet.':'No '+(libraryType==='match'?'channel matches':'measurements')+' are saved to your account yet.');return;}
 const ears=m=>m.channelMatchPreset.channels.map(c=>({filters:c.filters,preamp:c.preampDb}));
 if(libraryType==='eq')for(const e of library.eqs){
   const a=el('article');el('strong',e.name,a);
   el('small',['Preamp '+db(e.preamp),e.filters.length+(e.filters.length===1?' filter':' filters'),
     someMatch(e.channelMatch)?'Channel Match':'',e.phoneChange].filter(Boolean).join(' · '),a).className='eq-numbers';
   if(e.phoneEq?.matchOmitted)el('small','PhoneEQ opens this EQ without its Channel Match.',a);
   if(e.phoneEq){
     const open=btn('Open in PhoneEQ',()=>Phone.openPhoneEq(e.name,e.phoneEq.text),a);
     open.className='open-phone-eq';
     open.setAttribute('aria-label','Open '+e.name+' in PhoneEQ');
     open.disabled=!e.phoneEq.text;
     if(open.disabled)el('small','This EQ is unavailable in PhoneEQ.',a);
   }
   const paired=e.channelMatch?.channelMatchPreset;
   const load=draftButton(paired?'Load EQ Only':'Load EQ',()=>use(e.name,e,null),a),limit=tooLarge(e,null);
   if(limit){load.disabled=true;el('small',limit,a);}
   if(paired){
     const both=draftButton('Load EQ and Channel Match',()=>use(e.name,e,ears(e.channelMatch)),a),pairLimit=tooLarge(e,ears(e.channelMatch));
     if(pairLimit){both.disabled=true;if(!limit)el('small',pairLimit+' Load the EQ only.',a);}
   }else if(someMatch(e.channelMatch))el('small','Its Channel Match is a measurement. Generate filters for it in Auto EQ.',a);
 }
 if(libraryType==='measurement')for(const m of library.measurements){
   const a=el('article');el('strong',m.name,a);el('small',[m.device,m.points.length+' frequency points'].filter(Boolean).join(' · '),a);
   btn('Use in Auto EQ',()=>{clearSelection();resetTarget();measurementSource='search';localKind=m.type||'';websiteMeasurement=m;searchOrigin='library';selectedMeasurement=m.id;confirmed=null;restoreOpened=false;Phone.openAutoEq();},a);
 }
 if(libraryType==='match')for(const [name,m] of matches){
   const a=el('article');el('strong',name,a);
   if(m.channelMatchPreset)draftButton('Load Channel Match',()=>use(name,null,ears(m)),a);
   if(m.leftPoints?.length && m.rightPoints?.length)el('small','Paired response available for Auto EQ.',a);
 }
}
function select(label,list,onchange){const wrap=el('label',label);const s=el('select',null,wrap);
 list.forEach(([name],i)=>{const o=el('option',name,s);o.value=i});s.onchange=onchange;return s;}
let historyRows=[],historyNext=null,justSaved=false;
// The save that the site has not confirmed yet. A retry must not store the same thing twice.
let unconfirmed=null;
// The site's reason for refusing the last save, shown again after the refresh that follows it.
let refused='';
function saveEntry(data){
 if(!library.writable){status('Reconnect with permission to save.');return;}
 const key=JSON.stringify(data);
 if(unconfirmed && !unconfirmed.uncertain){status('Still saving “'+unconfirmed.name+'”. Save again when it finishes.');return;}
 // The site ignores a backup whose ID it already has. Anything else waits until the first save is found or ruled out.
 if(unconfirmed && !(unconfirmed.kind==='backup' && unconfirmed.key===key)){
   status('Checking whether “'+unconfirmed.name+'” was saved…');Phone.refresh();return;
 }
 const id=unconfirmed?unconfirmed.id:crypto.randomUUID();
 const payload=JSON.stringify({...data,...(data.action==='backup'?{id}:{}),epoch:library.epoch,revision:library.revision});
 if(new TextEncoder().encode(payload).length>450000){status('This entry is too large to upload. The file is available on this phone.');return;}
 const list=data.action==='eq'?'eqs':'measurements';
 refused='';
 unconfirmed={key,id,kind:data.action,name:data.name,list,known:data.action==='backup'?[]:library[list].map(row=>row.id),data,uncertain:false};
 status('Saving to My Collection…');Phone.saveLibrary(payload);
}
const near=(a,b)=>Math.abs(a-b)<1e-6;
const sameFilters=(a,b)=>a.length===b.length && a.every((f,i)=>(f.type||'PK')===(b[i].type||'PK') && near(f.hz,b[i].hz) && near(f.gain,b[i].gain) && near(f.q,b[i].q));
function sameMatch(sent,stored){
 const a=sent?.channelMatchPreset?.channels,b=stored?.channelMatchPreset?.channels;
 return !a || !b?!a && !b:a.length===b.length && a.every((ear,i)=>near(ear.preampDb,b[i].preampDb) && sameFilters(ear.filters,b[i].filters));
}
/** The site lowers a preamp that leaves too little headroom (safeLibraryEq), so that value also counts as this EQ. */
function samePreamp(sent,stored){
 return near(sent.preamp,stored.preamp) || near(stored.preamp,Math.min(sent.preamp,-Math.ceil((Math.max(0,Curves.peakBoost(sent.filters))+1.5)*10)/10));
}
/** The site keeps a curve as its own reader returns it: 20 Hz to 20 kHz, level relative to 1 kHz. */
function sameCurve(sent,stored){
 if(!sent || !stored)return !sent && !stored;
 const read=Curves.parseCurve(sent.map(point=>point.join(',')).join('\n'));
 return read.length===stored.length && read.every(([hz,level],i)=>Math.abs(hz-stored[i][0])<.01 && Math.abs(level-stored[i][1])<.001);
}
/** True when the refreshed library holds an entry that was not there before the save and has the same contents. */
function arrived(library,{data,list,known}){
 return library[list].some(row=>{
   if(known.includes(row.id) || row.name!==data.name.trim())return false;
   try{return list==='eqs'?sameFilters(data.filters,row.filters) && samePreamp(data,row) && sameMatch(data.match,row.channelMatch):
     sameCurve(data.points,row.points) && sameCurve(data.match?.leftPoints,row.leftPoints) && sameCurve(data.match?.rightPoints,row.rightPoints) && sameMatch(data.match,row);}
   catch{return false;}
 });
}
function saveFinished(){justSaved=true;unconfirmed=null;status('Saved to My Collection.');}
/** The site refused the save, or nobody could say what happened to it. An outdated library is refreshed for the next try. */
function saveFailed(uncertain,reason,stale=false){
 if(!uncertain){
   unconfirmed=null;status(reason);
   if(stale){refused=reason;Phone.refresh();}
   return;
 }
 if(unconfirmed)unconfirmed.uncertain=true;
 status('Checking whether it was saved…');Phone.refresh();
}
function accessPaused(){refused='';resetSyncedRanks();clearAccountSelection();stopJob();library={eqs:[],measurements:[],paused:true};historyRows=[];historyNext=null;draw();status('');}
function receivedHistory(offset,data){
 if(!offset && unconfirmed?.uncertain && unconfirmed.kind==='backup'){
   const saved=data.history.some(row=>row.id===unconfirmed.id);
   status(saved?'Backup saved.':'“'+unconfirmed.name+'” is not in your backups yet. Back it up again.');
   if(saved)unconfirmed=null;
 }
 historyRows=offset?[...historyRows,...data.history]:data.history;historyNext=data.next;
 const list=document.querySelector('#phone-history');if(list)renderHistory(list);
}
/** Reading the backups runs behind other work, so a failure stays quiet unless they are on screen or being checked. */
function historyFailed(reason){
 if(unconfirmed?.uncertain)status(unsure());
 else if(active==='Sync' && syncView==='backup')status(reason);
}
function renderHistory(list){
 list.replaceChildren();if(!historyRows.length)el('p','No preset backups yet.',list);
 for(const row of historyRows){
  const entry=el('article',null,list);el('strong',row.name,entry);
  el('small',(row.versionRank===1?'Current':'Previous')+' · '+row.model+' · '+new Date(row.savedAt).toLocaleString(),entry);
  const restore=(main,match)=>Phone.draft(JSON.stringify({name:row.name,shared:main,match}));
  if(row.main)draftButton('Load '+(row.mainName||'Main EQ')+' (USR)',()=>restore(row.main,''),entry);
  if(row.match)draftButton('Load '+(row.matchName||'Channel Match')+' (SPK)',()=>restore('',row.match),entry);
  if(row.main && row.match)draftButton('Load pair',()=>restore(row.main,row.match),entry);
 }
 if(historyNext!=null)btn('Load more versions',()=>Phone.history(historyNext),list);
}
function backupPanel(){
 el('h2','Back up a preset');
 const draft=JSON.parse(Phone.editorPreset()),kinds=[];
 if(draft.main&&draft.match)kinds.push(['Paired Main EQ and Channel Match','pair']);
 if(draft.main)kinds.push(['Main EQ (USR)','main']);
 if(draft.match)kinds.push(['Channel Match (SPK)','match']);
 if(kinds.length){
  const kind=select('Stages to back up',kinds,()=>{backupKind=kinds[kind.selectedIndex][1];}),label=el('label','Backup name'),name=el('input',null,label);
  const previous=kinds.findIndex(([,key])=>key===backupKind);if(previous>=0)kind.selectedIndex=previous;
  name.maxLength=100;name.value=backupName||draft.mainName||draft.matchName||'';
  name.oninput=()=>{backupName=name.value;};
  const backUp=btn('Back up preset',()=>{if(!name.value.trim()){name.focus();status('Enter a backup name.');return;}
   saveEntry({...draft,action:'backup',model:model?'5K Plus':'5K',name:name.value.trim(),kind:kinds[kind.selectedIndex][1]});});
  backUp.className='sync-primary';
  el('small','Use the same name and preset type to keep a version history. Edits stay on this phone until you save.');
 }else el('p',standalone?'Link a Qudelix to back up its editor settings.':'Open Filters, then Sync, to back up the current editor settings.');
 el('h2','Preset history');const list=el('div');list.id='phone-history';renderHistory(list);
}
