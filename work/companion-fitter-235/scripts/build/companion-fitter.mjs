import { buildSync } from 'esbuild';
import { createHash } from 'node:crypto';
import { join, resolve } from 'node:path';
import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

/** Version 1 is for apps that already have it. Version 2 makes the website's current All-Band Fit. */
export const COMPANION_FITTER_VERSIONS=[1,2];

export function compileCompanionFitter(assets,version=1) {
  const site=fileURLToPath(new URL('../../site/',import.meta.url));
  const {outputFiles}=buildSync({entryPoints:[join(site,'lib/companion-fitter.js')],absWorkingDir:site,
    bundle:true,minify:true,write:false,format:'esm',target:'es2020',platform:'browser',
    external:['module','fs','path','url','node:*'],tsconfig:join(site,'tsconfig.json'),
    alias:{'@':site,'production-wasm':resolve(assets,'autoeq-wasm.mjs'),'production-bytes':resolve(assets,'autoeq-wasm.wasm')},
    define:{WEBSITE_FITS:String(version===2)},loader:{'.wasm':'binary'}});
  const worker=outputFiles[0].contents;
  return {worker,manifest:{format:1,allBand:true,sha256:createHash('sha256').update(worker).digest('hex'),bytes:worker.length}};
}

export function packageCompanionFitter(assets,dest) {
  mkdirSync(dest,{recursive:true});
  for(const version of COMPANION_FITTER_VERSIONS){
    const {worker,manifest}=compileCompanionFitter(assets,version);
    writeFileSync(join(dest,`companion-v${version}.mjs`),worker);
    writeFileSync(join(dest,`companion-v${version}.json`),JSON.stringify(manifest));
  }
}
