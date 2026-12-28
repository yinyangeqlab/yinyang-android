// Saved-library page: interrupted saves, retries, refreshes and what each device can load. No network or browser.
import {readFileSync} from 'node:fs';
import vm from 'node:vm';
import assert from 'node:assert/strict';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {build} from 'esbuild';

// The same curve reader and headroom calculation that build.mjs packages.
const root=fileURLToPath(new URL('../../',import.meta.url));
const site=process.env.YINYANG_FITTER_SITE || path.join(root,JSON.parse(readFileSync(path.join(root,'LIVE_RELEASE.json'),'utf8')).applicationSnapshot,'site');
const curves=await build({stdin:{contents:"export {parseCurve} from './curves';export {peakBoost} from './preference-finalize';export {peqCoefficients} from './autoeq';",resolveDir:path.join(site,'lib')},
 bundle:true,format:'iife',globalName:'Curves',write:false,tsconfig:path.join(site,'tsconfig.json')});

const sent=[],calls=[],said=[];
const context=vm.createContext({
 document:{querySelector:()=>null},window:{addEventListener(){},scrollY:240,scrollTo(){}},TextEncoder,crypto,
 bundledWorker:'',publicHeadphones:[],PlatformExports:{},clearTimeout,setTimeout,
 Phone:{saveLibrary:payload=>sent.push(JSON.parse(payload)),refresh:()=>calls.push('refresh'),history:offset=>calls.push('history '+offset),fits:()=>true},
});
vm.runInContext(curves.outputFiles[0].text,context);
for(const name of ['library.js','eq-gain.js','auto-eq.js'])vm.runInContext(readFileSync(new URL(name,import.meta.url),'utf8'),context,{filename:name});
context.said=said;
let draws=0;context.drew=()=>draws++;
vm.runInContext('draw=()=>drew();status=message=>said.push(message);resetSyncedRanks=clearAccountSelection=()=>{}',context);
const page=(code,args)=>{context.args=args;return vm.runInContext(code,context);};
const last=()=>said.at(-1);
const row={id:'old',name:'Reference EQ',filters:[{type:'PK',hz:105,gain:3,q:.7}],preamp:-4};
const snapshot=(revision,eqs=[row])=>({eqs,measurements:[],epoch:'e',revision,writable:true});
const receive=data=>page('received(args)',data);

receive(snapshot(1));
assert.equal(draws,1);receive(snapshot(1));assert.equal(draws,1,'An unchanged library keeps the page as it is');
page('receivedOffline(args)',snapshot(1));receive(snapshot(1));assert.equal(draws,3,'Coming back online redraws the offline notice');

// The reply to a backup is lost. Trying again must reuse its ID, which the site stores once.
const backup={action:'backup',model:'5K Plus',main:'Preamp: -1 dB',match:'',name:'Commute',kind:'main'};
page('saveEntry(args)',backup);page("saveFailed(true,'Offline')");
assert.equal(calls.at(-1),'refresh');
page('saveEntry(args)',backup);
assert.match(sent[0].id,/^[a-f0-9-]{36}$/);assert.equal(sent[1].id,sent[0].id);
page("saveFailed(true,'Offline')");receive(snapshot(1));assert.equal(calls.at(-1),'history 0');
page('receivedHistory(0,args)',{history:[],next:null});assert.match(last(),/not in your backups yet/);
page('saveEntry(args)',backup);page("saveFailed(true,'Offline')");receive(snapshot(1));
page('receivedHistory(0,args)',{history:[{id:sent[0].id}],next:null});assert.equal(last(),'Backup saved.');
page('saveEntry(args)',backup);assert.notEqual(sent.at(-1).id,sent[0].id,'A later backup is a new version');
page('saveFinished()');
page('saveEntry(args)',{...backup,main:'Preamp: -2 dB'});page("saveFailed(true,'Offline')");
page('saveEntry(args)',{...backup,main:'Preamp: -3 dB'});assert.notEqual(sent.at(-1).id,sent.at(-2).id,'Changed settings are a new backup');
page('saveFinished()');

// The page runs exactly the calls that AccountLibraryClientTest gets from the Java client for each reply.
const replies=Object.fromEntries(JSON.parse(readFileSync(new URL('save-replies.json',import.meta.url),'utf8')).map(reply=>[reply.case,reply]));
const answer=name=>page(replies[name].script);
const eq={action:'eq',name:'HD650 Harman',filters:[{type:'PK',hz:105,gain:-9,q:.7}],preamp:-4};
const stored=(entry,id)=>({id,name:entry.name,filters:entry.filters,preamp:entry.preamp,channelMatch:entry.match});
const save=(entry,reply)=>{page('saveEntry(args)',entry);answer(reply);};
const notSaved=/^“HD650 Harman” is not in My Collection yet\. Save it again\.$/;
receive(snapshot(1));

// 1. A refused save says why, also after the refresh, and is never called saved.
const browser={...stored(eq,'browser'),filters:[{type:'PK',hz:8000,gain:5,q:2}]};
for(const name of ['older copy on the phone','30 saved EQs']){
 save(eq,name);const reason=JSON.parse(replies[name].body).error;
 assert.equal(last(),reason);assert.equal(calls.at(-1),'refresh');
 page('syncStarted()');assert.equal(last(),reason,'The refresh does not hide the reason');
 receive(snapshot(2,[row,browser]));assert.equal(last(),reason+' Refreshed just now.');
 receive(snapshot(2,[row,browser]));assert.equal(last(),'Synced from your browser account.');
}
save(eq,'30 saved EQs');page('receivedOffline(args)',snapshot(2));assert.match(last(),/^Organize your 30/);receive(snapshot(1));
save(eq,'30 saved EQs');page("syncNote('Sync unavailable. Try again.')");assert.match(last(),/^Organize your 30/);
for(const reply of Object.values(replies).filter(reply=>reply.script.startsWith('saveFailed(false'))){
 page('saveEntry(args)',eq);page(reply.script);assert.equal(last(),JSON.parse(reply.body).error??'My Collection did not accept this. Refresh Sync and try again.');
 assert.equal(page('unconfirmed'),null);receive(snapshot(1));
}

// 2. A lost reply counts as saved only when a new entry has the same filters, preamp and Channel Match.
const ear=gain=>({preampDb:-1,filters:[{type:'PK',hz:6000,gain,q:3}]});
const match=(left,right)=>({channelMatchMode:'custom',channelMatchPreset:{channels:[ear(left),ear(right)]}});
const paired={...eq,match:match(0,-1)};
for(const [entry,found,expected] of [
 [eq,stored(eq,'n'),true],[eq,browser,false],
 [eq,{...stored(eq,'n'),filters:[{...eq.filters[0],q:.71}]},false],[eq,{...stored(eq,'n'),filters:[{...eq.filters[0],type:'LSC'}]},false],
 [eq,{...stored(eq,'n'),preamp:-5},false],[eq,{...stored(eq,'n'),channelMatch:match(0,-1)},false],[eq,{...stored(eq,'n'),name:'Other'},false],
 [paired,stored(paired,'n'),true],[paired,{...stored(paired,'n'),channelMatch:match(0,-2)},false],[paired,{...stored(paired,'n'),channelMatch:undefined},false],
 // The site lowers this preamp for headroom: a 6 dB boost becomes −7.6 dB.
 [{...eq,filters:[{type:'PK',hz:1000,gain:6,q:1}]},{...stored(eq,'n'),filters:[{type:'PK',hz:1000,gain:6,q:1}],preamp:-7.6},true],
 [{...eq,filters:[{type:'PK',hz:1000,gain:6,q:1}]},{...stored(eq,'n'),filters:[{type:'PK',hz:1000,gain:6,q:1}],preamp:-9},false],
]){
 receive(snapshot(1));save(entry,'lost reply');assert.equal(calls.at(-1),'refresh');
 receive(snapshot(2,[row,found]));
 if(expected)assert.equal(last(),'Saved to My Collection.');else assert.match(last(),notSaved);
}
// The phone already had an equal entry, so it proves nothing.
receive(snapshot(1,[row,stored(eq,'old')]));save(eq,'lost reply');receive(snapshot(2,[row,stored(eq,'old')]));assert.match(last(),notSaved);
// A proxy page or a site error is not an answer from My Collection either.
for(const name of ['another server\'s page','site error','sign-in page instead of the site']){save(eq,name);assert.match(last(),/^Checking whether/);receive(snapshot(2,[row,browser]));assert.match(last(),notSaved);}
// Measurements are compared by their points. The site stores levels relative to 1 kHz.
const points=Array.from({length:12},(_,i)=>[20*1.8**i,70+i/2]).filter(([hz])=>hz<=20000);
const measured={action:'measurement',name:'HD650 Harman',device:'HD650',type:'oe',points};
const kept=page("Curves.parseCurve(args.map(p=>p.join(',')).join('\\n'))",points);
for(const [curve,expected] of [[kept,true],[kept.map(([hz,db],i)=>[hz,i===4?db+1:db]),false]]){
 receive(snapshot(1));save(measured,'lost reply');
 receive({...snapshot(2),measurements:[{id:'m',name:'HD650 Harman',type:'oe',points:curve}]});
 if(expected)assert.equal(last(),'Saved to My Collection.');else assert.match(last(),notSaved);
}
// Still offline after the lost reply.
receive(snapshot(3));save(eq,'lost reply');page('receivedOffline(args)',snapshot(3));
assert.match(last(),/Couldn’t confirm whether “HD650 Harman” was saved/);
receive(snapshot(4,[row,stored(eq,'later')]));assert.equal(last(),'Saved to My Collection.');

// 7. A second save waits, so the first one is never lost from view.
receive(snapshot(1));const first={...eq,name:'First'},second={...eq,name:'Second'};
page('saveEntry(args)',first);let count=sent.length;page('saveEntry(args)',second);
assert.equal(sent.length,count,'Only one save runs at a time');assert.match(last(),/^Still saving “First”/);
answer('lost reply');page('saveEntry(args)',second);assert.equal(sent.length,count);assert.match(last(),/^Checking whether “First” was saved/);
receive(snapshot(2,[row,stored(first,'f')]));assert.equal(last(),'Saved to My Collection.');
page('saveEntry(args)',second);assert.equal(sent.length,count+1);assert.equal(sent.at(-1).name,'Second');answer('stored');receive(snapshot(3));

// 3. An expired code that cannot be checked is announced on Sync, and leaves a running fit and its target alone.
const ended=[];context.stopped=()=>ended.push('job');context.cleared=()=>ended.push('target');
vm.runInContext("signedOut();stopJob=()=>stopped();clearAccountSelection=()=>cleared();active='Auto EQ';job={};websiteTarget={name:'Harman'};targetMode='search'",context);
ended.length=0;const before=[draws,said.length];
for(let visit=0;visit<2;visit++){page('syncStarted()');page("requestEnded('expired')");page("syncNote('Sync unavailable. Try again.')");}
assert.deepEqual(ended,[]);assert.deepEqual([draws,said.length],before,'The fit stays on screen');
assert.equal(page('websiteTarget.name'),'Harman');assert.ok(page('!!job'));
page('job=null');page('syncStarted()');page("requestEnded('expired')");assert.deepEqual([draws,said.length],before,'Auto EQ without a link shows no Sync notes');
page("active='Sync'");page("requestEnded('expired')");assert.equal(draws,before[0]+1);assert.equal(page('ended'),'expired');
count=said.length;page('syncStarted()');assert.equal(said.length,count,'A later quiet check leaves the expired notice alone');
// A link that really ended still removes the account's data.
page('linked=true');page("requestEnded('cancel')");assert.deepEqual(ended,['target','job']);assert.equal(page('linked'),false);

// Numbers on screen have at most two decimals.
assert.deepEqual([-4,-3.25,1.005,2.71828,0,-.001].map(value=>page('db(args)',value)),['−4.0 dB','−3.25 dB','+1.0 dB','+2.72 dB','0.0 dB','0.0 dB']);

const bank=n=>({filters:Array(n).fill(row.filters[0]),preamp:0});
const limit=(plus,main,ear)=>page('model=args[0];standalone=false;tooLarge(args[1],args[2])',[plus,main?bank(main):null,ear?[bank(ear),bank(ear)]:null]);
assert.equal(limit(false,10,10),'');assert.match(limit(false,11,0),/The 5K holds 10/);
assert.equal(limit(true,30,0),'');assert.match(limit(true,31,0),/30 in total/);
assert.equal(limit(true,10,20),'');assert.notEqual(limit(true,20,11),'');
context.Phone.fits=()=>false;assert.match(limit(true,3,0),/outside the 5K Plus limits/);
// Paused or removed access must not look like an empty account. Sync turned on again shows everything.
page('accessPaused()');assert.deepEqual([page('library.paused'),last()],[true,'']);
receive(snapshot(4,[row]));assert.equal(page('library.paused'),undefined);assert.equal(page('library.eqs.length'),1);

// Boost below 20 Hz needs preamp too, so a fit that hides its boost there is not the lower-boost choice.
const pk=(hz,gain,q=1)=>({type:'PK',hz,gain,q}),flat={label:'None',channels:[{filters:[],preamp:0},{filters:[],preamp:0}]};
const tilt={label:'Match',channels:[{filters:[pk(3000,2)],preamp:0},{filters:[],preamp:0}]};
const compared=(matches,...fits)=>({windowDb:.15,matches,
 options:fits.map(({filters})=>({label:'Fit',labels:['Lower boost','Least preamp reduction','Target match'],filters})),
 user:fits.map(({filters},index)=>({index,filters,preamp:0,label:'Fit'})),
 ranked:fits.flatMap(({rms,peak},ui)=>matches.map((_,mi)=>({rms:rms+mi/1000,peak,count:1,ui,mi})))});
const recommend=(result,allowed=result.ranked.map((_,i)=>i))=>page('recommendFits(args[0],args[1])',[result,allowed]);
const deep=compared([flat],{rms:.03,peak:6,filters:[pk(100,6)]},{rms:.07,peak:1.5,filters:[pk(12,13,4),pk(100,1.5)]},{rms:.1,peak:4,filters:[pk(100,4)]});
assert.deepEqual([...recommend(deep)],[0,2],'Boost at 12 Hz counts');
assert.ok(deep.ranked[1].peak>12.5 && Math.abs(deep.ranked[0].peak-6)<.01);
assert.deepEqual(deep.options.map(option=>option.labels.join()),['Target match','Target match','Target match,Least preamp reduction']);
assert.deepEqual([...recommend(deep,[0,1])],[0,0],'No lower-boost choice when every other close fit needs more preamp');
assert.deepEqual([...recommend(deep,[])],[-1,-1]);
assert.deepEqual([...recommend(compared([flat],{rms:.03,peak:6,filters:[pk(100,6)]},{rms:.05,peak:5,filters:[pk(100,5.95)]}))],[0,0],'A saving under one preamp step is not offered');
assert.deepEqual([...recommend(compared([flat],{rms:.03,peak:6,filters:[pk(100,6)]},{rms:.3,peak:1,filters:[pk(100,1)]}))],[0,0],'A fit outside the error window is not offered');
const stereo=compared([flat,tilt],{rms:.03,peak:0,filters:[pk(3000,3)]});recommend(stereo);
assert.ok(Math.abs(stereo.ranked[1].peak-5)<.01,'The louder ear sets the boost');
console.log('PASS refused and interrupted saves, one save at a time, expired codes during a fit, quiet refreshes, device limits and recommendations');
