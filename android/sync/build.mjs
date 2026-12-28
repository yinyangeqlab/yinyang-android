import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath,pathToFileURL} from 'node:url';
import {build} from 'esbuild';
const here=path.dirname(fileURLToPath(import.meta.url)), workspace=path.resolve(here,'../..');
const live=JSON.parse(fs.readFileSync(path.join(workspace,'LIVE_RELEASE.json'),'utf8'));
const release=path.join(workspace,live.applicationSnapshot);
const candidate=path.join(workspace,'work/companion-readonly-sync/site');
const source=process.env.YINYANG_FITTER_SITE || (fs.existsSync(path.join(release,'site/lib/companion-fitter.js'))?path.join(release,'site'):candidate);
const engine=process.env.YINYANG_ENGINE_ASSETS || path.join(release,'dist/client/vendor/peqdb-autoeq');
const {compileCompanionFitter}=await import(pathToFileURL(path.join(source,'../scripts/build/companion-fitter.mjs')).href);
const {worker,manifest}=compileCompanionFitter(engine,2);
const dest=process.argv[2];fs.mkdirSync(dest,{recursive:true});
fs.writeFileSync(path.join(dest,'fitter-version.txt'),manifest.sha256);
const parser=await build({stdin:{contents:"export {parseCurve} from './curves';export {response,peqCoefficients} from './autoeq';export {averageChannels,at} from './channel-balance';export {peakBoost} from './preference-finalize';",resolveDir:path.join(source,'lib')},absWorkingDir:workspace,bundle:true,format:'iife',globalName:'Curves',write:false,tsconfig:path.join(source,'tsconfig.json')});
// Website export formats come from a separate pinned snapshot so the fitter worker stays unchanged.
const exportSite=process.env.YINYANG_EXPORT_SITE || path.join(workspace,'work/platform-export-242/site');
const exportsBundle=await build({stdin:{contents:"export {buildPlatformEq,platformEqIssue,supportsContents,EXPORT_DESTINATIONS} from './platform-eq-export';",resolveDir:path.join(exportSite,'lib')},absWorkingDir:workspace,bundle:true,format:'iife',globalName:'PlatformExports',write:false,tsconfig:path.join(exportSite,'tsconfig.json')});
const publicEntries=['autoeq-catalog.json','jaysaudio-catalog.json'].flatMap(file=>
  JSON.parse(fs.readFileSync(path.join(source,'data',file),'utf8')).entries);
fs.writeFileSync(path.join(dest,'headphone-catalog.json'),JSON.stringify(publicEntries));
const headphoneRows=publicEntries.map(({name,source,rig,type},i)=>({key:'bundled-headphone:'+i,name,credit:[source,rig].filter(Boolean).join(' · '),type}));
const script='const publicHeadphones='+JSON.stringify(headphoneRows).replace(/</g,'\\u003c')+';\n'+parser.outputFiles[0].text+'\n'+exportsBundle.outputFiles[0].text+'\n'+['library.js','eq-gain.js','auto-eq.js'].map(name=>fs.readFileSync(path.join(here,name),'utf8')).join('\n');
const css=fs.readFileSync(path.join(here,'library.css'),'utf8');
const html='<!doctype html><meta name="viewport" content="width=device-width, initial-scale=1"><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="default-src &apos;none&apos;; script-src &apos;unsafe-inline&apos; &apos;wasm-unsafe-eval&apos;; worker-src blob:; style-src &apos;unsafe-inline&apos;; connect-src &apos;none&apos;"><style>'+css+'</style><main></main><script>const bundledWorker='+JSON.stringify(new TextDecoder().decode(worker)).replace(/</g,'\\u003c')+';\n'+script+'</script>';
fs.writeFileSync(path.join(dest,'library.html'),html);
for(const name of ['LICENSE','COPYING','RUNTIME-NOTICES.txt','source.tar.gz'])fs.copyFileSync(path.join(engine,name),path.join(dest,name));
