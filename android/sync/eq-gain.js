// Export gain is calculated after fitting and never feeds the fit scores or Blind Comparison.
const EXPORT_RATES = [44100, 48000, 88200, 96000];
const REFERENCE_RATE = 48000;
const TARGET_HEADROOM = 2;

// Prevent an extreme IEM treble null from setting the playback level for the whole preset.
function phoneIemPlaybackTarget(raw, target) {
 const startHz = 10000, endHz = 20000, maxBoost = 6;
 const offset = Curves.at(target, 1000) - Curves.at(raw, 1000);
 const frequencies = [...new Set([
   ...target.map(([hz]) => hz),
   ...raw.filter(([hz]) => hz >= startHz && hz <= endHz).map(([hz]) => hz),
   ...Array.from({length: 121}, (_, i) => startHz * 2 ** (i / 120)),
 ])].sort((a, b) => a - b);
 const treble = frequencies.filter(hz => hz > startHz && hz <= endHz);
 const boostAt = hz => Curves.at(target, hz) - Curves.at(raw, hz) - offset;
 if (!treble.some(hz => boostAt(hz) > 12)) return target;
 return frequencies.map(hz => {
   const level = Curves.at(target, hz);
   if (hz <= startHz || hz > endHz) return [hz, level];
   const blend = Math.min(1, Math.log(hz / startHz) / Math.log(1.2));
   return [hz, level - blend * Math.max(0, boostAt(hz) - maxBoost)];
 });
}

function phoneIemRefitRequest(raw, target, ears) {
 const match = ears ? {channelMatchMode:'custom',channelMatchPreset:{
   channels:ears.map(ear=>({filters:ear.filters,preampDb:ear.preamp}))
 }} : null;
 return {raw,target,match,plus:true,type:'ie',allBand:true};
}

function exportCoefficients(filter, rate) {
 if (filter.type !== 'LP' && filter.type !== 'HP') return Curves.peqCoefficients(filter, rate);
 const w = 2 * Math.PI * filter.hz / rate, c = Math.cos(w), a = Math.sin(w) / (2 * filter.q);
 const low = filter.type === 'LP', edge = (1 + (low ? -c : c)) / 2;
 return { b: [edge, (low ? 2 : -2) * edge, edge], a: [1 + a, -2 * c, 1 - a] };
}

function cascade(filters, rate) {
 const coeffs = filters.map(filter => exportCoefficients(filter, rate));
 return hz => {
   const w = 2 * Math.PI * hz / rate;
   const c = Math.cos(w), s = Math.sin(w), c2 = Math.cos(2 * w), s2 = Math.sin(2 * w);
   let db = 0;
   for (const {a, b} of coeffs) {
     const nr = b[0] + b[1] * c + b[2] * c2, ni = b[1] * s + b[2] * s2;
     const dr = a[0] + a[1] * c + a[2] * c2, di = a[1] * s + a[2] * s2;
     db += 10 * Math.log10((nr * nr + ni * ni) / (dr * dr + di * di));
   }
   return db;
 };
}

function peakAtRate(filters, rate) {
 if (!filters.length) return 0;
 const level = cascade(filters, rate);
 const step = Math.log(rate / .2) / 4096;
 const frequency = index => .1 * Math.exp(step * index);
 const samples = Array.from({length: 4097}, (_, i) => level(frequency(i)));
 let peak = Math.max(level(0), level(rate / 2), ...samples, ...filters.map(filter => level(filter.hz)));
 for (let i = 1; i < samples.length - 1; i++) {
   if (samples[i] <= samples[i - 1] || samples[i] <= samples[i + 1]) continue;
   let low = i - 1, high = i + 1;
   for (let n = 0; n < 16; n++) {
     const a = low + (high - low) / 3, b = high - (high - low) / 3;
     if (level(frequency(a)) < level(frequency(b))) low = a;
     else high = b;
   }
   peak = Math.max(peak, level(frequency((low + high) / 2)));
 }
 return peak;
}

// The fitter counts boost from 20 Hz to 20 kHz. The export also makes room for boost outside that range, so recommendations count it too.
function measureFitPeaks(result) {
 if (result.exportPeaks) return;
 const step = Math.log(REFERENCE_RATE / .2) / 4096;
 const spectrum = filters => {
   const level = cascade(filters.map(filter => ({...filter, type: filter.type || 'PK'})), REFERENCE_RATE);
   return Float64Array.from({length: 4097}, (_, i) => level(.1 * Math.exp(step * i)));
 };
 const peakOf = (...parts) => {
   let peak = 0;
   for (let i = 0; i <= 4096; i++) peak = Math.max(peak, parts.reduce((sum, part) => sum + part[i], 0));
   return peak;
 };
 const main = result.user.map(fit => spectrum(fit.filters));
 const ears = result.matches.map(match => match.channels.map(ear => spectrum(ear.filters)));
 for (const fit of result.ranked) fit.peak = Math.max(...ears[fit.mi].map(ear => peakOf(main[fit.ui], ear)));
 const alone = result.options.map((option, i) => {
   const loaded = result.user.findIndex(fit => fit.index === i);
   return peakOf(loaded < 0 ? spectrum(option.filters) : main[loaded]);
 });
 const least = Math.min(...alone);
 result.options.forEach((option, i) => {
   option.labels = option.labels.filter(label => label !== 'Lower boost' && label !== 'Least preamp reduction');
   if (alone[i] < least + .05) option.labels.push('Least preamp reduction');
 });
 result.exportPeaks = true;
}

function recommendFits(result, allowed) {
 measureFitPeaks(result);
 const fits = allowed.map(index => ({index, ...result.ranked[index]}));
 fits.sort((a, b) => a.rms - b.rms || a.peak - b.peak || a.count - b.count);
 const best = fits[0];
 if (!best) return [-1, -1];
 const [close] = fits.filter(fit => fit.rms <= best.rms + (result.windowDb ?? .15))
   .sort((a, b) => a.peak - b.peak || a.rms - b.rms || a.count - b.count);
 // Preamps move in 0.1 dB steps, so a smaller saving changes nothing.
 return [best.index, best.peak - close.peak < .1 ? best.index : close.index];
}

const tenthsDown = db => Math.floor((db + 1e-8) * 10) / 10;
const quantized = (value, steps) => Math.round(value * steps) / steps;

function exportBank(bank, device) {
 if (!bank) return null;
 if (!Number.isFinite(bank.preamp)) throw Error('This preset has an invalid preamp.');
 const hardware = device === '5k' || device === '5k-plus';
 const filters = bank.filters.filter(filter => filter.type !== 'OFF').map(filter => {
   const type = ({LS: 'LSC', HS: 'HSC', PEQ: 'PK'})[filter.type] || filter.type || 'PK';
   const {hz, gain, q} = filter;
   if (!['PK', 'LSC', 'HSC', 'LP', 'HP'].includes(type) ||
       ![hz, gain, q].every(Number.isFinite) || hz < 10 || hz > 22000 ||
       Math.abs(gain) > 50 || q <= 0) throw Error('This preset contains an unsupported filter.');
   const result = hardware ? {type, hz: Math.round(hz), gain: quantized(gain, 10), q: quantized(q, 1024)}
     : {type, hz, gain, q};
   if (device !== 'txt' && (result.q < 10 / 1024 || result.q > (device === '5k' ? 15 : 63))) {
     throw Error('A filter is outside this device’s Q range.');
   }
   return result;
 });
 const preamp = hardware ? quantized(bank.preamp, 10) : bank.preamp;
 const min = hardware ? -24 : device === 'phone' ? -60 : -Infinity;
 if (preamp < min || device !== 'txt' && preamp > 24) throw Error('A preamp is outside this device’s gain range.');
 return {filters, preamp};
}

function planFitExport(mainBank, matchBanks, device) {
 let main = exportBank(mainBank, device);
 let match = matchBanks?.map(bank => exportBank(bank, device));
 const hardware = device === '5k' || device === '5k-plus';
 const rates = device === 'phone' ? [REFERENCE_RATE] : EXPORT_RATES;
 const maxMatch = Math.max(0, ...(match?.map(bank => bank.filters.length) ?? []));
 const count = main?.filters.length ?? 0;
 if (device === '5k' && (count > 10 || maxMatch > 10)) throw Error('The 5K supports 10 filters in Main EQ and 10 per side in Channel Match.');
 if (device === '5k-plus' && (maxMatch > 20 || count + maxMatch > 30)) {
   throw Error('The 5K Plus supports 30 filters per side, including up to 20 Channel Match filters.');
 }
 if (device === 'phone' && count + (match?.reduce((n, bank) => n + bank.filters.length, 0) ?? 0) > 160) {
   throw Error('PhoneEQ accepts up to 160 filters.');
 }
 const chains = [0, 1].map(i => ({
   filters: [...(main?.filters ?? []), ...(match?.[i].filters ?? [])],
   preamp: (main?.preamp ?? 0) + (match?.[i].preamp ?? 0),
 }));
 const peak = Math.max(...chains.flatMap(bank => rates.map(rate => peakAtRate(bank.filters, rate) + bank.preamp)));
 const shift = tenthsDown(-TARGET_HEADROOM - peak);
 const change = (bank, db) => ({...bank, preamp: hardware ? quantized(bank.preamp + db, 10) : bank.preamp + db});
 let outputGain = 0, applied = 0;
 if (device === 'phone') {
   if (shift < -60) throw Error('This preset needs more attenuation than PhoneEQ allows.');
   // Both chains use 64-bit DSP until final conversion. Apply the common gain after the filters.
   outputGain = applied = Math.min(24, shift);
 } else {
   let remaining = shift;
   if (main) {
     const delta = remaining < 0 ? Math.max(remaining, hardware ? -24 - main.preamp : -Infinity)
       : Math.min(remaining, Math.max(0, -main.preamp));
     main = change(main, delta);
     remaining -= delta;
   }
   if (match) {
     const delta = remaining < 0 ? Math.max(remaining, hardware ? -24 - Math.min(...match.map(ear => ear.preamp)) : -Infinity)
       : Math.min(remaining, Math.max(0, -Math.max(...match.map(ear => ear.preamp))));
     match = match.map(ear => change(ear, delta));
     remaining -= delta;
   }
   applied = shift - remaining;
 }
 // The Plus runs a physical USR bank upstream of the per-ear banks.
 if (device === '5k-plus' && main && match && (main.preamp || main.filters.length)) {
   const usr = main.filters.slice(0, 10);
   const usrPeak = Math.max(...rates.map(rate => peakAtRate(usr, rate))) + main.preamp;
   const reduction = Math.max(0, -tenthsDown(-1.5 - usrPeak));
   if (main.preamp - reduction < -24 - 1e-8) throw Error('The 5K Plus Main EQ bank needs more attenuation than it supports.');
   const restored = Math.min(reduction, 24 - Math.max(...match.map(ear => ear.preamp)));
   main = change(main, -reduction);
   match = match.map(ear => change(ear, restored));
   applied += restored - reduction;
 }
 const headroom = -peak - applied;
 if (hardware && headroom < .5 - 1e-8) throw Error('This preset needs more headroom than the device preamps allow.');
 return {
   main, match, outputGain, headroom,
   gainAt1k: chains.map(bank => bank.preamp + cascade(bank.filters, REFERENCE_RATE)(1000) + applied),
 };
}

function exportNumber(value) {
 const text = String(value);
 return text.includes('e') ? value.toFixed(20).replace(/\.?0+$/, '') : text;
}

function bankText(bank, slots = 0, first = 1, hardware = false) {
 const rows = bank.filters.map((filter, i) => {
   const type = hardware ? filter.type.replace(/^(LS|HS)C$/, '$1') : filter.type;
   return 'Filter '+(first+i)+': ON '+type+' Fc '+exportNumber(filter.hz)+' Hz Gain '+exportNumber(filter.gain)+' dB Q '+exportNumber(filter.q);
 });
 for (let i = rows.length; i < slots; i++) rows.push('Filter '+(first+i)+': OFF PK Fc 1000 Hz Gain 0 dB Q 1');
 return ['Preamp: '+exportNumber(bank.preamp)+' dB', ...rows].join('\n');
}

function fitText(plan, phoneModes) {
 const sections = [];
 let first = 1;
 const output = plan.outputGain;
 // Plain APO readers get the same total gain from the preamps. PhoneEQ moves it to the output.
 if (output) sections.push('# YinYang-Output-Gain: '+exportNumber(output)+' '+(plan.main?'main':'match'));
 if (plan.main) {
   sections.push(bankText({...plan.main, preamp: plan.main.preamp + output}));
   first += plan.main.filters.length;
 }
 for (const [i, ear] of (plan.match ?? []).entries()) {
   const preamp = ear.preamp + (plan.main ? 0 : output);
   sections.push('Channel: '+(i ? 'R' : 'L')+'\n'+bankText({...ear, preamp}, 0, first));
   first += ear.filters.length;
 }
 const mainGain = phoneModes?.main.outputGain, matchGain = phoneModes?.match.outputGain;
 if (mainGain !== undefined) sections.unshift('# YinYang-Section-Gains: '+exportNumber(mainGain)+' '+exportNumber(matchGain));
 // A flat generated fit still needs a filter row to be importable as an intentional preset.
 if (!plan.match && !plan.main.filters.length && !plan.main.preamp && !plan.outputGain) {
   sections.push('Filter 1: OFF PK Fc 1000 Hz Gain 0 dB Q 1');
 }
 return sections.join('\n\n')+'\n';
}

function fitDeviceFiles({main, match}, device) {
 const plus = device === '5k-plus';
 const files = [];
 if (main) {
   const slots = plus && !match ? 30 : 10;
   const overflow = main.filters.slice(slots);
   if (match && overflow.length) match = match.map(ear => ({...ear, filters: [...overflow, ...ear.filters]}));
   files.push({suffix: slots === 30 ? '30-band' : 'USR', text: 'TYPE: PEQ\n'+bankText({...main, filters: main.filters.slice(0, slots)}, slots, 1, true)+'\n'});
 }
 if (match) files.push({
   suffix: 'SPK',
   text: 'TYPE: PEQ\n'+match.map((ear, i) =>
     (plus ? 'CH: '+i : 'Channel: '+(i ? 'R' : 'L'))+'\n'+bankText(ear, plus ? 20 : 10, 1, true)).join('\n\n')+'\n',
 });
 return files.map(file => ({...file, text: file.text.replace(/\n/g, '\r\n')}));
}
