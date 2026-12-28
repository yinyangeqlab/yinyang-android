import type { Point } from "@/lib/curves";
import { fitSampleRate, isPeqdbMethod, sampleRateNote, type FitBands, type FitterMethod } from "./fitter-settings";
import { autoEqReferenceOffset, peqCoefficients, type PeqFilter } from "@/lib/autoeq";

export type FitMethod = FitterMethod;
export type FitPriority = "smooth" | "close";
export type FinalizedVariant = {
  engine?: "peqdb" | "legacy" | "joint";
  engineVersion?: string;
  fallbackReason?: string;
  reducedBoost?: boolean;
  bands: FitBands;
  method: FitMethod;
  priority: FitPriority;
  filters: PeqFilter[];
  preamp: number;
  peakBoost: number;
  rms: number;
  /** The rate the filters were fitted for. Missing on older saved fits, which used 48 kHz. */
  sampleRate?: number;
};

const fitGrid = Array.from({ length: 241 }, (_, i) => 20 * 1000 ** (i / 240));
const clamp = (value: number, low: number, high: number) => Math.max(low, Math.min(high, value));

function at(points: Point[], hz: number) {
  if (hz <= points[0][0]) return points[0][1];
  for (let i = 1; i < points.length; i++) if (hz <= points[i][0]) {
    const [a, y0] = points[i - 1], [b, y1] = points[i];
    return y0 + (y1 - y0) * Math.log(hz / a) / Math.log(b / a);
  }
  return points[points.length - 1][1];
}

function smooth(values: number[], sigma: number) {
  const radius = Math.ceil(sigma * 3);
  return values.map((_, index) => {
    let total = 0, weight = 0;
    for (let offset = -radius; offset <= radius; offset++) {
      const w = Math.exp(-.5 * (offset / sigma) ** 2);
      total += values[clamp(index + offset, 0, values.length - 1)] * w;
      weight += w;
    }
    return total / weight;
  });
}

/** The numbers `response` gives at every fitting frequency, with a filter's coefficients and a rate's sines worked out once. */
const fitWaves = new Map<number, Float64Array>();
function shapeOf(filter: PeqFilter, rate: number) {
  let waves = fitWaves.get(rate);
  if (!waves) {
    waves = new Float64Array(fitGrid.length * 4);
    for (let i = 0; i < fitGrid.length; i++) basisAt(waves, i * 4, fitGrid[i], rate);
    fitWaves.set(rate, waves);
  }
  const { b: [b0, b1, b2], a: [a0, a1, a2] } = peqCoefficients(filter, rate), shape = new Array<number>(fitGrid.length);
  for (let i = 0; i < shape.length; i++) {
    const c = waves[i * 4], s = waves[i * 4 + 1], c2 = waves[i * 4 + 2], s2 = waves[i * 4 + 3];
    const nr = b0 + b1 * c + b2 * c2, ni = -(b1 * s + b2 * s2);
    const dr = a0 + a1 * c + a2 * c2, di = -(a1 * s + a2 * s2);
    shape[i] = 10 * Math.log10((nr * nr + ni * ni) / (dr * dr + di * di));
  }
  return shape;
}

export const weightAt = (hz: number) => hz < 40 ? .8 : hz > 10000 ? .65 : 1;
function loss(target: number[], filters: PeqFilter[], rate: number) {
  const shapes = filters.map(filter => shapeOf(filter, rate));
  return fitGrid.reduce((sum, hz, index) => {
    const actual = shapes.reduce((value, shape) => value + shape[index], 0);
    return sum + weightAt(hz) * (target[index] - actual) ** 2;
  }, 0);
}

function standardFit(target: number[], bands: number, qDivisor: number, rate: number) {
  const q = bands / qDivisor;
  const filters: PeqFilter[] = Array.from(
    { length: bands },
    (_, i) => ({ hz: Math.round(20 * 1000 ** ((i + .5) / bands)), gain: 0, q: +q.toFixed(2) })
  );
  const basis = filters.map(filter => shapeOf({ ...filter, gain: 1 }, rate));
  const prediction = fitGrid.map(() => 0);
  for (let pass = 0; pass < 10; pass++) for (let band = 0; band < bands; band++) {
    const row = basis[band], old = filters[band].gain;
    let top = 0, bottom = .03;
    for (let i = 0; i < fitGrid.length; i++) {
      const w = weightAt(fitGrid[i]);
      top += w * row[i] * (target[i] - prediction[i] + old * row[i]);
      bottom += w * row[i] * row[i];
    }
    const next = clamp(top / bottom, -18, 18);
    filters[band].gain = next;
    for (let i = 0; i < fitGrid.length; i++) prediction[i] += (next - old) * row[i];
  }
  return filters.map(filter => ({ ...filter, gain: +filter.gain.toFixed(2) }));
}

function preciseFit(target: number[], bands: number, priority: FitPriority, rate: number) {
  const filters: PeqFilter[] = [];
  const residual = [...target];
  const qChoices = priority === "smooth" ? [.45, .65, .9, 1.2, 1.7, 2.4] : [.55, .8, 1.2, 1.8, 2.8, 4.2, 6.5, 9];
  for (let band = 0; band < bands; band++) {
    const candidates = residual.map((value, i) => ({ i, score: Math.abs(value) * weightAt(fitGrid[i]) })).sort((a, b) => b.score - a.score);
    const centers: number[] = [];
    for (const candidate of candidates) {
      if (centers.every(i => Math.abs(i - candidate.i) >= 5)) centers.push(candidate.i);
      if (centers.length >= 10) break;
    }
    let best: { filter: PeqFilter; change: number[]; score: number } | null = null;
    for (const index of centers) for (const q of qChoices) {
      const hz = fitGrid[index];
      if (filters.some(filter => Math.abs(Math.log2(filter.hz / hz)) < .12)) continue;
      const basis = shapeOf({ hz, gain: 1, q }, rate);
      let top = 0, bottom = .02;
      for (let i = 0; i < fitGrid.length; i++) {
        const w = weightAt(fitGrid[i]);
        top += w * basis[i] * residual[i];
        bottom += w * basis[i] ** 2;
      }
      const gain = clamp(top / bottom, -18, 18);
      const filter = { hz: Math.round(hz), gain, q };
      const change = shapeOf(filter, rate);
      let improvement = 0;
      for (let i = 0; i < fitGrid.length; i++) improvement += weightAt(fitGrid[i]) * (residual[i] ** 2 - (residual[i] - change[i]) ** 2);
      const score = improvement - (priority === "smooth" ? .025 * q * q : 0);
      if (!best || score > best.score) best = { filter, change, score };
    }
    if (!best || best.score <= 0) {
      const hz = Math.round(20 * 1000 ** ((band + .5) / bands));
      filters.push({ hz, gain: 0, q: 1 });
      continue;
    }
    filters.push(best.filter);
    for (let i = 0; i < residual.length; i++) residual[i] -= best.change[i];
  }
  return filters.map(filter => ({ ...filter, gain: +filter.gain.toFixed(2) }));
}

// Only three fixed sample rates. Reuse the trigonometry for the dense part of
// the safety sweep across presets, with full precision for each refined peak.
const peakGrid = new Map<number, Float64Array>();
function basisAt(basis: Float64Array, offset: number, hz: number, rate: number) {
  const w = 2 * Math.PI * hz / rate;
  basis[offset] = Math.cos(w); basis[offset + 1] = Math.sin(w);
  basis[offset + 2] = Math.cos(2 * w); basis[offset + 3] = Math.sin(2 * w);
}

export function peakBoost(filters: PeqFilter[]) {
  if (!filters.length) return 0;
  let peak = 0;
  const values = new Float64Array(4097), scratch = new Float64Array(4);
  for (const rate of [44100, 48000, 96000]) {
    const sections = filters.map(filter => peqCoefficients(filter, rate));
    let grid = peakGrid.get(rate);
    if (!grid) {
      grid = new Float64Array(values.length * 4);
      for (let i = 0; i < values.length; i++) basisAt(grid, i * 4, 20 * 1000 ** (i / 4096), rate);
      peakGrid.set(rate, grid);
    }
    // Preserve response()'s arithmetic order and the multirate headroom rule.
    function evaluate(basis: Float64Array, offset: number) {
      const c = basis[offset], s = basis[offset+1], c2 = basis[offset+2], s2 = basis[offset+3];
      let sum = 0;
      for (const { b, a } of sections) {
        const nr = b[0] + b[1] * c + b[2] * c2, ni = -(b[1] * s + b[2] * s2);
        const dr = a[0] + a[1] * c + a[2] * c2, di = -(a[1] * s + a[2] * s2);
        sum += 10 * Math.log10((nr * nr + ni * ni) / (dr * dr + di * di));
      }
      return sum;
    }
    const total = (hz: number) => { basisAt(scratch, 0, hz, rate); return evaluate(scratch, 0); };
    for (let i = 0; i < values.length; i++) values[i] = evaluate(grid, i * 4);
    for (let i = 0; i < values.length; i++) {
      if (values[i] <= peak || i > 0 && values[i] < values[i - 1] || i < values.length - 1 && values[i] < values[i + 1]) continue;
      let low = Math.max(0, i - 1), high = Math.min(4096, i + 1);
      for (let step = 0; step < 24; step++) {
        const a = low + (high - low) / 3, b = high - (high - low) / 3;
        if (total(20 * 1000 ** (a / 4096)) < total(20 * 1000 ** (b / 4096))) low = a; else high = b;
      }
      peak = Math.max(peak, values[i], total(20 * 1000 ** (((low + high) / 2) / 4096)));
    }
  }
  return peak;
}

export function finalizeVariant<Bands extends number>(raw: Point[], desired: Point[], bands: Bands, method: FitMethod, priority: FitPriority, reference: "1khz" | "shootout" = "1khz", rate = 48000): Omit<FinalizedVariant, "bands"> & { bands: Bands } {
  if (method === "joint") throw Error("Use the asynchronous Joint Fit export service.");
  if (isPeqdbMethod(method)) throw Error("Use the asynchronous PEQdB export service.");
  if (raw.length < 2 || desired.length < 2) throw new Error("Choose a headphone measurement and a target curve first.");
  const rawAt1k = at(raw, 1000), desiredAt1k = at(desired, 1000);
  const offset = reference === "shootout" ? autoEqReferenceOffset(raw, desired) : desiredAt1k - rawAt1k;
  const correction = fitGrid.map(hz => at(desired, hz) - at(raw, hz) - offset);
  const fitTarget = smooth(correction, priority === "smooth" ? 5.5 : 1.2);
  let filters: PeqFilter[];
  if (method === "standard") {
    const candidates = priority === "close"
      ? [standardFit(smooth(correction, 5.5), bands, 11, rate), ...[11, 9, 7].map(divisor => standardFit(fitTarget, bands, divisor, rate))]
      : [standardFit(fitTarget, bands, 11, rate)];
    filters = candidates.reduce((best, candidate) => loss(correction, candidate, rate) < loss(correction, best, rate) ? candidate : best);
  } else filters = preciseFit(fitTarget, bands, priority, rate);
  const peak = peakBoost(filters);
  const preamp = -Math.ceil((Math.max(0, peak) + .5) * 10) / 10;
  const rms = Math.sqrt(loss(correction, filters, rate) / fitGrid.reduce((sum, hz) => sum + weightAt(hz), 0));
  return {
    bands,
    method,
    priority,
    filters,
    preamp,
    peakBoost: peak,
    rms,
    engine: 'legacy',
    engineVersion: `yinyang-${method}-${priority}@update124;metrics=export-rms-v1`
  };
}

/** Same weighted, 241-point error for every card in the export comparison. */
export function exportFitRms(raw: Point[], desired: Point[], filters: PeqFilter[], rate = 48000) {
  const rawAt1k = at(raw, 1000), desiredAt1k = at(desired, 1000);
  const correction = fitGrid.map(hz => at(desired, hz) - desiredAt1k - (at(raw, hz) - rawAt1k));
  return Math.sqrt(loss(correction, filters, rate) / fitGrid.reduce((sum, hz) => sum + weightAt(hz), 0));
}

/** Compare the shape of generated Tuning fits at the same overall level. */
export function levelMatchedExportFit(raw: Point[], desired: Point[], filters: PeqFilter[], rate = 48000) {
  const reference = at(desired, 1000) - at(raw, 1000);
  const shapes = filters.map(filter => shapeOf(filter, rate));
  const residuals = fitGrid.map((hz, i) => at(raw, hz) - at(desired, hz) + reference + shapes.reduce((sum, shape) => sum + shape[i], 0));
  const weights = fitGrid.map(weightAt);
  const total = weights.reduce((sum, weight) => sum + weight, 0);
  const offset = residuals.reduce((sum, residual, i) => sum + weights[i] * residual, 0) / total;
  const rms = Math.sqrt(residuals.reduce((sum, residual, i) => sum + weights[i] * (residual - offset) ** 2, 0) / total);
  return { rms, offset };
}

const versionFor = (variant: FinalizedVariant) => variant.engineVersion
  ?? `yinyang-${variant.method}-${variant.priority}@update124;metrics=export-rms-v1`;

export function exportPeq(variant: FinalizedVariant) {
  const heading = `# Engine: ${variant.engine ?? "legacy"} ${versionFor(variant)}\n# Preference Tuning Lab · ${variant.bands} bands · ${variant.method} · ${variant.priority}\n# Headroom checked at 44.1, 48, 88.2 and 96 kHz, with at least 2 dB of margin.`;
  return `${heading}\n${sampleRateNote(fitSampleRate(variant))}Preamp: ${variant.preamp.toFixed(1)} dB\n${variant.filters.map((filter, i) => `Filter ${i + 1}: ON ${filter.type ?? "PK"} Fc ${filter.hz} Hz Gain ${filter.gain.toFixed(6)} dB Q ${filter.q.toFixed(6)}`).join("\n")}\n`;
}

export function exportEqualizerApo(variant: FinalizedVariant) {
  return `# Engine: ${variant.engine ?? "legacy"} ${versionFor(variant)}\n# Preference Tuning Lab · ${variant.bands} bands · ${variant.method} · ${variant.priority}\n${sampleRateNote(fitSampleRate(variant))}Preamp: ${variant.preamp.toFixed(1)} dB\n${variant.filters.map((filter, i) => `Filter ${i + 1}: ON ${filter.type ?? "PK"} Fc ${filter.hz} Hz Gain ${filter.gain.toFixed(6)} dB Q ${filter.q.toFixed(6)}`).join("\n")}\n`;
}

export function exportEasyEffects(variant: FinalizedVariant) {
  return `# EasyEffects: open Equalizer and choose Import APO.\n# Set the Equalizer input gain to ${variant.preamp.toFixed(1)} dB if the importer does not apply Preamp.\n${exportEqualizerApo(variant)}`;
}

export const QUDELIX_GUIDE_MAX_BANDS = 20;

export function exportQudelixGuide(variant: FinalizedVariant) {
  const count = variant.filters.length;
  if (count > QUDELIX_GUIDE_MAX_BANDS) throw Error("Choose an EQ with up to 20 filters for this guide.");
  return `Engine: ${variant.engine ?? "legacy"} ${versionFor(variant)}\nPreference Tuning Lab · Qudelix 5K entry guide\n${count} bands · ${variant.method} · ${variant.priority}\nSet PRE GAIN to ${variant.preamp.toFixed(1)} dB. Use a PEQ mode with at least ${count} bands. Enter the listed Peak (PK), Low Shelf (LSC), or High Shelf (HSC) type with its Q; this is a manual-entry guide, not a native preset import.\n\nBand\tType\tFrequency (Hz)\tGain (dB)\tQ\n${variant.filters.map((filter, i) => `${i + 1}\t${filter.type ?? "PK"}\t${filter.hz}\t${filter.gain.toFixed(6)}\t${filter.q.toFixed(6)}`).join("\n")}\n`;
}
