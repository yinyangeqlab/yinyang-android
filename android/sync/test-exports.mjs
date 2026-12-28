// Check that Auto EQ's computer app exports match the pinned website exporter for Main EQ, Channel Match and both.
// Set YINYANG_WEBSITE_SITE to a website checkout's site directory to also compare every exported file with that
// website's own exporter. Its source may be newer than the pinned copy. The files must still be identical.
import {build} from 'esbuild';
import {createHash} from 'node:crypto';
import {readFileSync} from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import vm from 'node:vm';
import assert from 'node:assert/strict';

const here=path.dirname(fileURLToPath(import.meta.url)), root=path.resolve(here,'../..');
const exportSite=process.env.YINYANG_EXPORT_SITE || path.join(root,'work/platform-export-242/site');
// Website update242 (f66cada72efa784dc47afa0b8c5ee5f0e91c084d) site/lib sources.
const pinned={
 'autoeq.ts':'e3c25fe91a52ea8d53734048f2c25fa3ea82bdc62cd88d30c501baf10633322f',
 'fitter-settings.ts':'b3c3b455f3ade7ae355317957b899e13436d16676cab6389abab14e9f04a03bf',
 'platform-eq-export.ts':'d752a8812d8872e29cdd3272dcc7da1d080812327ac3ad1cb3cd31fc334a941c',
 'preference-finalize.ts':'e4f9872e7ce66a973223e81da29f09e00509344e95ac70865cf00357c92182bb',
};
for(const [name,expected] of Object.entries(pinned)){
 const bytes=readFileSync(path.join(exportSite,'lib',name));
 assert.equal(createHash('sha256').update(bytes).digest('hex'),expected,name+' differs from the pinned website source');
}

const entry="export {buildPlatformEq,platformEqIssue,supportsContents,EXPORT_DESTINATIONS} from './platform-eq-export';";
async function exporter(site){
 const bundle=await build({stdin:{contents:entry,resolveDir:path.join(site,'lib')},bundle:true,format:'iife',globalName:'PlatformExports',write:false,tsconfig:path.join(site,'tsconfig.json')});
 return bundle.outputFiles[0].text;
}
// Load the page scripts in the order build.mjs packages them, with only the browser globals they touch at load time.
const context=vm.createContext({
 document:{querySelector:()=>({})},window:{addEventListener(){}},
 bundledWorker:'',publicHeadphones:[],Curves:{},Phone:{},
});
vm.runInContext(await exporter(exportSite),context);
for(const name of ['library.js','eq-gain.js','auto-eq.js'])vm.runInContext(readFileSync(path.join(here,name),'utf8'),context,{filename:name});
const page=code=>vm.runInContext(code,context);

let website=null;
if(process.env.YINYANG_WEBSITE_SITE){
 const site=process.env.YINYANG_WEBSITE_SITE;
 const checkout=vm.createContext({});
 vm.runInContext(await exporter(site),checkout);
 website=vm.runInContext('PlatformExports',checkout);
}

const option={label:'PEQdB-U · 10 bands',method:'peqdb',bands:10,rms:.812,preamp:-5.73,fallback:'',filters:[
 {type:'LSC',hz:105,gain:5.34,q:.71},{type:'PK',hz:210.4,gain:-2.11,q:1.33},{type:'PK',hz:1520,gain:1.87,q:2.4},
 {type:'PK',hz:2950,gain:-3.62,q:3.1},{type:'PK',hz:4800,gain:2.22,q:4.25},{type:'PK',hz:6200,gain:-4.4,q:5.5},
 {type:'PK',hz:7900,gain:1.1,q:2.2},{type:'PK',hz:9800,gain:-1.3,q:1.9},{type:'PK',hz:12100,gain:2.6,q:1.4},
 {type:'HSC',hz:10000,gain:-1.75,q:.71},
]};
const ears=[{preamp:-1.4,filters:[{type:'PK',hz:3200,gain:1.2,q:4},{type:'PK',hz:6100,gain:-.8,q:5}]},
 {preamp:-.6,filters:[{type:'PK',hz:3200,gain:-1.2,q:4},{type:'PK',hz:6100,gain:.8,q:5}]}];
const formats=page('computerFormats');
assert.deepEqual(Array.from(formats),['equalizerapo','peace','easy-effects-json','easyeffects','soundsource','apomac']);
const labels=page('PlatformExports.EXPORT_DESTINATIONS');
assert.deepEqual(Array.from(formats,id=>labels[id]),['Equalizer APO (Windows)','Peace via Equalizer APO (Windows)','Easy Effects (Linux)',
 'Easy Effects APO TXT (Linux)','SoundSource (macOS)','APOMac (macOS 15+)']);
const supports=page('formatSupports');
for(const device of ['phone','5k','5k-plus','txt'])for(const mode of ['main','match','both'])assert(supports(device,mode),device+' '+mode);
const basename=page('computerBasename');
assert.equal(basename('Synthetic stereo headphone - PEQdB · Unsmoothed · 15 bands'),'Synthetic stereo headphone - PEQdB · Unsmoothed · 15 bands');
assert.equal(basename('Sennheiser HD 600 (2020) · Harman over-ear 2018 with bass - PEQdB · Unsmoothed · 15 bands'),
 'Sennheiser HD 600 (2020) · Harman over-ear 2018 with bass…');
// A long name without a late space must not split an emoji's surrogate pair.
assert.equal(basename('Ultrasone '+'X'.repeat(47)+'\u{1F3A7}'+'Y'.repeat(20)),'Ultrasone '+'X'.repeat(47)+'…');
const base=basename('Sennheiser HD 600 (2020) · Harman over-ear 2018 with bass - PEQdB · Unsmoothed · 15 bands');
let count=0;
for(const device of formats)for(const mode of ['main','match','both']){
 const allowed=!['easyeffects','soundsource'].includes(device) || mode==='main';
 assert.equal(supports(device,mode),allowed,device+' '+mode);
 if(!allowed)continue;
 context.args={mode,device,option,ears,base};
 const result=page('computerExport(args.mode,args.device,args.option,args.ears,args.base)');
 assert.equal(result.files.length,1,device+' '+mode+' writes one file');
 const [file]=result.files;
 assert.equal(file.ext,device==='easy-effects-json'?'json':'txt');
 assert(!/\.(?:txt|json)$/.test(file.name),'FitExports adds the extension');
 assert(file.name.length+file.ext.length+1<=90,'fits the Android export filename limit: '+file.name);
 assert(file.text.length<=131072,'fits the Android export file limit');
 assert(result.headroomDb>=.5-1e-9,device+' '+mode+' keeps the minimum headroom');
 if(device==='easy-effects-json')JSON.parse(file.text);
 if(device==='equalizerapo' && mode==='both'){
   for(const line of ['Channel: L R','Channel: L','Channel: R'])assert(file.text.split('\n').includes(line),line);
 }
 if(mode==='match')assert.equal(result.mainPreampDb,undefined);
 else assert(Number.isFinite(result.mainPreampDb));
 if(website){
   const fit=mode==='match'?undefined:{engine:'peqdb',engineVersion:'yyeq-companion-fitter-v1',bands:10,method:'peqdb',priority:'close',
     filters:option.filters,preamp:option.preamp,peakBoost:0,rms:option.rms};
   const match=mode==='main'?undefined:{channels:ears.map(ear=>({preampDb:ear.preamp,filters:ear.filters}))};
   const expected=website.buildPlatformEq({contents:mode,destination:device,model:'5k',fit,match,mainLimit:Infinity},base);
   assert.equal(file.text,expected.files[0].text,device+' '+mode+' text matches the website');
   assert.equal(file.name+'.'+file.ext,expected.files[0].filename,device+' '+mode+' filename matches the website');
   // Compare serialized values because the two exporters run in separate realms.
   assert.equal(JSON.stringify([result.headroomDb,result.mainPreampDb]),JSON.stringify([expected.headroomDb,expected.mainPreampDb]));
   // Update286 stopped returning the gain at 1 kHz, which the app still shows.
   if(expected.gainAt1kHz)assert.equal(JSON.stringify(result.gainAt1kHz),JSON.stringify(expected.gainAt1kHz));
 }
 count++;
}
assert.equal(count,14);
// Joint and fallback fits keep accurate engine labels in formats that write the website heading.
context.args={option:{...option,method:'joint',bands:20},ears};
assert.match(page("computerExport('main','easyeffects',args.option,args.ears,'x').files[0].text"),/^# Engine: joint /m);
context.args={option:{...option,fallback:'PEQdB unavailable'},ears};
assert.match(page("computerExport('main','easyeffects',args.option,args.ears,'x').files[0].text"),/^# Engine: legacy /m);
console.log('PASS '+count+' computer app exports for Main EQ, Channel Match and both'+(website?', byte-identical to '+process.env.YINYANG_WEBSITE_SITE:'')+'.');
