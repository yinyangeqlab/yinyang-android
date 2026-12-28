// Compare the worker extracted from each APK against the independently bundled, recorded live website worker.
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {build} from 'esbuild';
import {readFileSync,writeFileSync} from 'node:fs';
import vm from 'node:vm';
import {execFileSync} from 'node:child_process';
import {Worker} from 'node:worker_threads';
import {fileURLToPath,pathToFileURL} from 'node:url';
import path from 'node:path';
const root=fileURLToPath(new URL('../../',import.meta.url));
const release=path.join(root,JSON.parse(readFileSync(path.join(root,'LIVE_RELEASE.json'))).applicationSnapshot);
const assets=process.env.YINYANG_ENGINE_ASSETS||path.join(release,'dist/client/vendor/peqdb-autoeq');
const site=process.env.YINYANG_FITTER_SITE||path.join(release,'site');
const getHtml=apk=>execFileSync('unzip',['-p',apk,'assets/library.html'],{encoding:'utf8',maxBuffer:16*1024*1024});
const getWorker=apk=>JSON.parse(getHtml(apk).match(/const bundledWorker=(.+?);\n/)[1]);
const apks=process.argv.length>2?process.argv.slice(2):[path.join(root,'android/build/YinYangEQ Q5K Companion App.apk')];
const app=getWorker(apks[0]);
for(const apk of apks.slice(1))assert.equal(app,getWorker(apk));
const {compileCompanionFitter}=await import(new URL('../scripts/build/companion-fitter.mjs',pathToFileURL(site+'/')).href);
const packaged=compileCompanionFitter(assets,2);
assert.equal(packaged.manifest.allBand,true);
assert.equal(packaged.manifest.sha256,createHash('sha256').update(app).digest('hex'));
assert.equal(new TextDecoder().decode(packaged.worker),app);
console.log('PASS website update payload matches the APK’s offline program');
const opts={bundle:true,write:false,format:'esm',platform:'browser',tsconfig:path.join(site,'tsconfig.json'),
  alias:{'@':site,engine:path.join(assets,'autoeq-wasm.mjs'),bytes:path.join(assets,'autoeq-wasm.wasm')},external:['fs','path','url','module','node:*'],loader:{'.wasm':'binary'}};
const web=(await build({...opts,entryPoints:[path.join(site,'lib/autoeq.worker.ts')],plugins:[{name:'offline-reference',setup(b){
 b.onResolve({filter:/^\/vendor\/peqdb-autoeq\/autoeq-wasm.mjs$/},()=>({path:'wasm',namespace:'reference'}));
 b.onLoad({filter:/.*/,namespace:'reference'},()=>({contents:"import factory from 'engine';import wasmBinary from 'bytes';export default opts=>factory({...opts,wasmBinary,locateFile:name=>'https://library.invalid/'+name});",resolveDir:site}));
}}]})).outputFiles[0].text;
const {levelMatchedExportFit,weightAt,correction,automaticChannelCorrection,fitGrid}=await import('data:text/javascript;base64,'+Buffer.from((await build({...opts,stdin:{contents:"export {levelMatchedExportFit,weightAt} from './lib/preference-finalize';export {correction} from './lib/autoeq-fit';export {automaticChannelCorrection} from './lib/channel-balance';export {fitGrid} from './lib/peqdb-engine';",resolveDir:site}})).outputFiles[0].text).toString('base64'));
async function bundle(contents, root=site) {
 const compiled = await build({...opts, stdin:{contents,resolveDir:root}, tsconfig:path.join(root,'tsconfig.json')});
 return import('data:text/javascript;base64,'+Buffer.from(compiled.outputFiles[0].text).toString('base64'));
}
const curves=await bundle("export {response,peqCoefficients} from './lib/autoeq';export {parseCurve} from './lib/curves';export {at,averageChannels} from './lib/channel-balance'");
const html=getHtml(apks[0]);
const gainCode=html.slice(html.indexOf('// Export gain is calculated'),html.indexOf("let measurementSource="));
const {plan,txt,deviceFiles,playbackTarget,phoneRequest}=vm.runInNewContext(gainCode+
 ';({plan:planFitExport,txt:fitText,deviceFiles:fitDeviceFiles,playbackTarget:phoneIemPlaybackTarget,phoneRequest:phoneIemRefitRequest})',{Curves:curves});
const normalIem=[[20,82],[1000,75],[10000,78],[20000,66]];
const trebleNull=[[20,82],[1000,75],[10000,78],[16000,68],[20000,22]];
assert.equal(playbackTarget(normalIem,normalIem),normalIem,'Moderate IEM curves retain the original target');
const limited=playbackTarget(trebleNull,normalIem);
for(const hz of [20,100,1000,8000,10000])
 assert.equal(curves.at(limited,hz),curves.at(normalIem,hz),'Keep the target through 10 kHz');
assert.equal(curves.at(limited,20000)-curves.at(trebleNull,20000),6,'Limit extreme upper-treble boost');
const closeDb=(actual,expected,tol=1e-7)=>assert.ok(Math.abs(actual-expected)<tol,actual+' differs from '+expected);
const gainAt=(bank,hz,rate)=>bank ? bank.preamp+bank.filters.reduce((db,f)=>db+curves.response(hz,f,rate),0) : 0;
const decimal=/Preamp: ([+-]?[\d.]+) dB/;
function parseSections(text) {
 const result=[{preamp:0,filters:[]},{preamp:0,filters:[]},{preamp:0,filters:[]}];
 let channel=0,output=0,outputScope;
 for (const line of text.trim().split(/\r?\n/)) {
   if (/^(?:Channel: L|CH: 0)$/.test(line)) channel=1;
   if (/^(?:Channel: R|CH: 1)$/.test(line)) channel=2;
   if (line==='Channel: L R') channel=0;
   const staged=/^# YinYang-Output-Gain: ([+-]?[\d.]+) (main|match)$/.exec(line);
   if (staged){output=Number(staged[1]);outputScope=staged[2];}
   const gain=decimal.exec(line)?.[1];
   if (gain!==undefined) result[channel].preamp+=Number(gain);
   const f=/^Filter \d+: ON (\w+) Fc ([\d.]+) Hz Gain ([+-]?[\d.]+) dB Q ([\d.]+)$/.exec(line);
   if (f) result[channel].filters.push({type:({LS:'LSC',HS:'HSC'})[f[1]]||f[1],hz:Number(f[2]),gain:Number(f[3]),q:Number(f[4])});
 }
 const preamps=result.map(bank=>bank.preamp);
 if(outputScope==='main')result[0].preamp-=output;
 if(outputScope==='match'){result[1].preamp-=output;result[2].preamp-=output;}
 return {result,output,preamps};
}
let tested=0;
function verifyExport(main,match,device) {
 const hardware=device.startsWith('5k');
 const output=plan(main,match,device);
 const encoded=hardware?deviceFiles(output,device).map(file=>file.text).join('\n'):txt(output);
 const {result:[shared,left,right],output:makeup,preamps}=parseSections(encoded);
 assert.ok(output.headroom>=2-1e-7 || hardware && output.headroom>=.5-1e-7);
 const expectedFilters=bank=>bank?.filters.map(({hz,gain,q,type='PK'})=>hardware?
   {type,hz:Math.round(hz),gain:(Math.round(gain*10)/10||0),q:Math.round(q*1024)/1024}:{type,hz,gain:gain||0,q})??[];
 const shifted=[left,right].map((ear,i)=>{
   assert.deepEqual([...shared.filters,...ear.filters], [...expectedFilters(main),...expectedFilters(match?.[i])]);
   const before=bank=>hardware?Math.round((bank?.preamp??0)*10)/10:bank?.preamp??0;
   const offset=shared.preamp+ear.preamp+makeup-before(main)-before(match?.[i]);
   const filterDb=gainAt(shared,1000,48000)+gainAt(ear,1000,48000)-shared.preamp-ear.preamp;
   closeDb(filterDb+shared.preamp+ear.preamp+makeup,output.gainAt1k[i]);
   closeDb(filterDb+preamps[0]+preamps[i+1],output.gainAt1k[i]);
   const rates=device==='phone'?[48000]:[44100,48000,88200,96000];
   for (const rate of rates) {
     for(let n=0;n<=128;n++){
       const hz=20*1000**(n/128);
       const after=gainAt(shared,hz,rate)+gainAt(ear,hz,rate)+makeup;
       assert.ok(after<=-output.headroom+1e-7);
       if(!hardware) closeDb(after-gainAt(main,hz,rate)-gainAt(match?.[i],hz,rate),offset);
     }
   }
   return offset;
 });
 closeDb(...shifted);
 if (hardware) {
   for (const bank of [shared,left,right]) assert.ok(Math.abs(bank.preamp)<=24);
   assert.equal(makeup,0);
 }
 tested++;
 return output;
}
const dark=[{type:'PK',hz:1000,q:2,gain:-12}];
const muted=[{filters:dark,preamp:-15},{filters:dark,preamp:-14}];
const recovery=verifyExport({filters:dark,preamp:-12},muted,'phone');
assert.ok(recovery.outputGain>0 && recovery.headroom>=2);
const near={filters:[{type:'PK',hz:21700,q:52,gain:18}],preamp:-4};
verifyExport(near,muted,'5k-plus');
verifyExport(near,null,'phone');
assert.throws(()=>plan(near,null,'5k'),/Q range/);
assert.throws(()=>plan({filters:Array(11).fill({hz:100,gain:1,q:1}),preamp:-1},null,'5k'),/10 filters/);
assert.throws(()=>plan({filters:Array(28).fill({hz:100,gain:1,q:1}),preamp:-1},
 Array(2).fill({filters:Array(3).fill({hz:200,gain:1,q:1}),preamp:-1}),'5k-plus'),/30 filters/);
function worker(code){
 const wrapper=`import {parentPort} from 'node:worker_threads';globalThis.self=globalThis;globalThis.process=undefined;globalThis.location={href:'https://library.invalid/'};globalThis.WorkerGlobalScope=class {};globalThis.fetch=()=>{throw Error('Network disabled');};globalThis.postMessage=data=>parentPort.postMessage(data);await import(${JSON.stringify('data:text/javascript;base64,'+Buffer.from(code).toString('base64'))});parentPort.on('message',data=>self.onmessage({data}));`;
 const w=new Worker(new URL('data:text/javascript;base64,'+Buffer.from(wrapper).toString('base64')));
 return {run(data){return new Promise((resolve,reject)=>{function done(reply){if(reply.progress)return;w.off('message',done);w.off('error',fail);if(reply.error)reject(Error(reply.error));else resolve(reply);}
 function fail(e){w.off('message',done);reject(e);}w.on('message',done);w.once('error',fail);w.postMessage(data);});},close:()=>w.terminate()};
}
const raw=Array.from({length:96},(_,i)=>[20*1000**(i/95),5*Math.sin(i/12)+1.3*Math.cos(i/6)]);
const target=[[20,4],[80,2],[1000,0],[4500,3],[20000,-3]];
const a=worker(app),w=worker(web);
try {
 const {result:legacy}=await a.run({raw,target,type:'ie',plus:false,match:null});
 assert.equal(new Set(legacy.options.map(option=>option.method+':'+option.bands)).size,16);
 assert.ok(legacy.options.every(option=>option.method!=='joint'));
 console.log('PASS existing clients still receive the 16 original fits');
 for(const [type,plus] of [['oe',true],['ie',false]]){
  const match=plus?{leftPoints:raw,rightPoints:raw.map(([hz,db],i)=>[hz,db+Math.sin(i/8)]),leftLevelDb:1,rightLevelDb:0}:null;
  const start=performance.now();
  const {result}=await a.run({raw,target,type,plus,match,allBand:true});
  const elapsed=Math.round(performance.now()-start);
  const baseFits=result.options.slice(0,20);
  assert.equal(new Set(baseFits.map(option=>option.method+':'+option.bands)).size,20);
  assert.deepEqual(baseFits.filter(option=>option.method==='joint').map(option=>option.bands).sort((a,b)=>a-b),[10,15,20,30]);
  assert.ok(result.ranked.length);
  if(match)assert.ok(result.matches.some(candidate=>candidate.label.startsWith('All-Band Fit')));
  for(const option of baseFits){
   const {results:[ref]}=await w.run({id:1,request:{raw,targets:[target],kind:'export',method:option.method,bands:option.bands,headphoneType:option.method==='peqdb-smoothed'?type:undefined,sampleRate:48000}});
   assert.deepEqual(option.filters,ref.filters);assert.equal(option.preamp,ref.preamp);assert.equal(option.rms,levelMatchedExportFit(raw,target,ref.filters).rms);
   assert.equal(ref.engine,option.method==='joint'?'joint':option.method.startsWith('peqdb')?'peqdb':'legacy');
  }
  // Stereo error is weighted like website Tuning and measured after removing one overall level shared by both ears, on the rounded device filters.
  const weights=fitGrid.flatMap(hz=>[weightAt(hz),weightAt(hz)]),total=weights.reduce((a,w)=>a+w,0);
  const wanted=correction(raw,target,'export').map(p=>p[1]);
  const delta=fitGrid.map(hz=>match?automaticChannelCorrection(hz,match.leftPoints,match.rightPoints,match.leftLevelDb,match.rightLevelDb):0);
  const along=filters=>fitGrid.map(hz=>filters.reduce((db,f)=>db+curves.response(hz,f,48000),0));
  for(const fit of result.ranked){
   const main=result.user[fit.ui].filters.length;
   const channel=Math.max(...result.matches[fit.mi].channels.map(c=>c.filters.length));
   assert.ok(plus?main<=30 && Math.max(0,main-10)+channel<=20:main<=10 && channel<=10);
   const [l,r]=result.matches[fit.mi].channels,balance=(Math.round(10*l.preamp)-Math.round(10*r.preamp))/20;
   const u=along(result.user[fit.ui].filters),ml=along(l.filters),mr=along(r.filters);
   const errors=wanted.flatMap((w,i)=>[w-u[i]+delta[i]-ml[i]-balance,w-u[i]-delta[i]-mr[i]+balance]);
   const offset=errors.reduce((a,e,i)=>a+weights[i]*e,0)/total;
   closeDb(fit.rms,Math.sqrt(errors.reduce((a,e,i)=>a+weights[i]*(e-offset)**2,0)/total),1e-9);
  }
  console.log('PASS',type,'weighted stereo fit error uses one shared overall level for',result.ranked.length,'device pairs');
  for(const [index,option] of result.options.entries()){
   const fit=result.ranked.find(row=>result.user[row.ui].index===index);
   const main=fit?result.user[fit.ui]:option;
   const ears=plus && fit?result.matches[fit.mi].channels:null;
   for(const device of ['txt','phone','5k','5k-plus']){
    const canUseMain=device!=='5k' || main.filters.length<=10;
    if(canUseMain) verifyExport(main,null,device);
    else assert.throws(()=>plan(main,null,device));
    if(ears){
     const earCount=Math.max(...ears.map(ear=>ear.filters.length));
     const canUseEars=device!=='5k' || earCount<=10;
     const canPair=canUseMain && canUseEars && (device!=='5k-plus' || main.filters.length+earCount<=30);
     if(canUseEars) verifyExport(null,ears,device);
     else assert.throws(()=>plan(null,ears,device));
     if(canPair) verifyExport(main,ears,device);
     else assert.throws(()=>plan(main,ears,device));
    }
   }
  }
  const [best,close]=result.choices.map(i=>result.ranked[i]);assert(best && close);
  assert.equal(best.rms,Math.min(...result.ranked.map(f=>f.rms)));assert.equal(close.peak,Math.min(...result.ranked.filter(f=>f.rms<=best.rms+result.windowDb).map(f=>f.peak)));
  console.log('PASS',type,plus?'5K Plus':'5K','20 identical website results, device limits, local fitting ('+elapsed+' ms)');
 }
 if (process.env.YINYANG_GAIN_ARTIFACTS) {
  const match={leftPoints:raw,rightPoints:raw.map(([hz,db],i)=>[hz,db+Math.sin(i/8)]),leftLevelDb:1,rightLevelDb:0};
  const {result}=await a.run({raw,target,match,plus:true,type:'oe',allBand:true});
  writeFileSync(path.join(process.env.YINYANG_GAIN_ARTIFACTS,'synthetic-fit.json'),JSON.stringify({
   version:2,time:Date.now(),name:'Demo headphone',target:'Demo target',raw,targetPoints:target,result,
   mainOnly:false,choices:result.choices,allowed:result.ranked.map((_,i)=>i),
  }));
 }
 if (process.env.YINYANG_DT270_DIR && process.env.YINYANG_DT270_TARGET) {
  const read=file=>readFileSync(file,'utf8');
  const root=process.env.YINYANG_DT270_DIR;
  const left=curves.parseCurve(read(path.join(root,'Measurements/L Beyer DT270 Pro EEBCR Stock.txt')),false);
  const right=curves.parseCurve(read(path.join(root,'Measurements/R Beyer DT270 Pro EEBCR Stock.txt')),false);
  const raw=curves.averageChannels(left,right);
  const target=curves.parseCurve(read(process.env.YINYANG_DT270_TARGET),false);
  const matchFile=read(path.join(root,'EQ/Beyer DT270 Pro EEBCR Channel Match Qudelix.txt'));
  const {result:[,l,r]}=parseSections(matchFile.replace(/(\r?\n)TYPE: PEQ/g,'$1'));
  const match={channelMatchMode:'custom',channelMatchPreset:{channels:[l,r].map(({preamp,filters})=>({preampDb:preamp,filters}))}};
  const {result}=await a.run({raw,target,match,plus:true,type:'oe',allBand:true});
  for(const bands of [10,15,20,30]){
   const main=result.options.find(o=>o.method==='joint' && o.bands===bands);
   const ears=result.matches[0].channels;
   const phone=verifyExport(main,ears,'phone'), portable=verifyExport(main,ears,'txt');
   const device=bands===10?'5k':'5k-plus';
   const hw=bands<30?verifyExport(main,ears,device):null;
   console.log('DT270 Diamond',bands,{mainRms:main.rms, phoneHeadroom:phone.headroom,phoneMakeup:phone.outputGain,
     gainAt1k:Array.from(phone.gainAt1k),txtHeadroom:portable.headroom,[device+' Headroom']:hw?.headroom});
   if(hw){
    const {result:[shared,left,right]}=parseSections(deviceFiles(hw,device).map(file=>file.text).join('\n'));
    const tonalErrors=[left,right].map((ear,i)=>{
     const levels=Array.from({length:2049},(_,n)=>{
      const hz=20*1000**(n/2048);
      return gainAt(shared,hz,48000)+gainAt(ear,hz,48000)-gainAt(main,hz,48000)-gainAt(ears[i],hz,48000);
     });
     const common=levels.reduce((sum,db)=>sum+db,0)/levels.length;
     return Math.sqrt(levels.reduce((sum,db)=>sum+(db-common)**2,0)/levels.length);
    });
    console.log('DT270 level-aligned Qudelix vs software response RMS L/R',tonalErrors);
    if(process.env.YINYANG_GAIN_ARTIFACTS){
     for(const file of deviceFiles(hw,device))writeFileSync(path.join(process.env.YINYANG_GAIN_ARTIFACTS,'DT270-'+bands+'-'+device+'-'+file.suffix+'.txt'),file.text);
    }
   }
   if(bands===30 && process.env.YINYANG_GAIN_ARTIFACTS){
    const dest=process.env.YINYANG_GAIN_ARTIFACTS;
    writeFileSync(path.join(dest,'DT270-Phone-EQ.txt'),txt(phone,{main:plan(main,null,'phone'),match:plan(null,ears,'phone')}));
    if(process.env.YINYANG_GAIN_WEBSITE){
     const {buildPlatformEq}=await bundle("export {buildPlatformEq} from './lib/platform-eq-export'",process.env.YINYANG_GAIN_WEBSITE);
     const web=buildPlatformEq({contents:'both',destination:'equalizerapo',model:'5k-plus',fit:main,match:match.channelMatchPreset,mainLimit:30},'DT270-website');
     writeFileSync(path.join(dest,'DT270-website-APO.txt'),web.files[0].text);
     console.log('DT270 website APO gain at 1 kHz and modeled headroom',web.gainAt1kHz,web.headroomDb);
    }
   }
  }
 }
 const phoneEars=[
  {preamp:-1.5,filters:[{type:'PK',hz:2000,gain:1.2,q:2}]},
  {preamp:-.5,filters:[{type:'PK',hz:2000,gain:-1.2,q:2}]}
 ];
 // A steep treble drop uses the website's headroom mode: the same filters, scored on the limited target that comes back.
 for(const [measured,wanted,isLimited] of [[trebleNull,normalIem,true],[raw,target,false]]){
  const {result}=await a.run({raw:measured,target:wanted,type:'ie',plus:true,match:null,allBand:true});
  assert.equal(result.version,2);assert.equal(!!result.target,isLimited);assert.equal(Number.isFinite(result.limit),isLimited);
  for(const option of result.options.filter(({method})=>method==='joint')){
   const {results:[ref]}=await w.run({id:1,request:{raw:measured,targets:[wanted],kind:'export',method:'joint',bands:option.bands,sampleRate:48000}});
   assert.deepEqual(option.filters,ref.filters);assert.equal(option.preamp,ref.preamp);
   assert.equal(option.rms,levelMatchedExportFit(measured,result.target??wanted,ref.filters).rms);
  }
 }
 console.log('PASS All-Band Fit and headroom mode match the website');
 async function recommendedPhonePlan(target){
  const {result}=await a.run(phoneRequest(trebleNull,target,phoneEars));
  const {choices:[best]}=await a.run({allowed:result.ranked.map((_,i)=>i)});
  assert.ok(best>=0,'A phone-compatible fit is required');
  const row=result.ranked[best];
  const channels=result.matches[row.mi].channels;
  assert.deepEqual(channels,phoneEars,'Phone refit preserves the selected left/right correction');
  return plan(result.user[row.ui],channels,'phone');
 }
 const directPhone=await recommendedPhonePlan(normalIem);
 // Comparisons saved by earlier versions are still fitted again on the PhoneEQ target.
 const olderPhone=await recommendedPhonePlan(limited);
 assert.ok(Math.min(...directPhone.gainAt1k)>-6,'A steep treble drop must not set the level of the whole preset');
 assert.ok(Math.min(...olderPhone.gainAt1k)>-12);
 for(const phone of [directPhone,olderPhone])assert.ok(phone.headroom>=2-1e-8,'PhoneEQ presets keep peak headroom');
 console.log('PASS PhoneEQ keeps its playback level on a steep treble drop and preserves the selected channel matching');
 console.log('PASS '+tested+' generated exports, filter preservation, stereo balance, headroom, and device limits');
}finally{await Promise.all([a.close(),w.close()]);}
