import { FIT_BANDS, LOUDER_METHOD, hasFreeLevel, isJointMethod, jointFitterVersion, louderFitterVersion, validFitter, isPeqdbMethod, isPeqdbStudioMethod, type FitBands, type FitterMethod, type JointMode } from "./fitter-settings";
import { fitAutoEq, autoEqReferenceOffset, peqCoefficients, type PeqFilter } from './autoeq';
import { finalizeVariant, peakBoost } from './preference-finalize';
import { at, fitGrid, validatePoints, type SmoothMode } from './peqdb-engine';
import { fitFiveBandPresets, fitFiveBandSequential } from './joint-fit';
import type { Point } from './curves';

export const PEQDB_VERSION = 'fdc0db772164387c2df8739742594197c6851fc3';
export type AutoEqRequest = { raw: Point[]; targets: Point[][]; kind: 'shootout' | 'export'; bands: FitBands; method?: FitterMethod; headphoneType?: "ie" | "oe"; sampleRate: number; legacyPriority?: 'smooth' | 'close' };
export type AutoEqFit = { filters: PeqFilter[]; preamp: number; peakBoost: number; rms: number; engine: 'peqdb' | 'legacy' | 'joint'; engineVersion: string; sampleRate: number; smoothing: SmoothMode | 'legacy'; fallbackReason?: string; method?: FitterMethod; bands?: FitBands };

export function validateRequest(request: AutoEqRequest) {
  validatePoints(request.raw);
  if (request.headphoneType !== undefined && request.headphoneType !== "ie" && request.headphoneType !== "oe") throw Error("Unsupported headphone type.");
  if (!['shootout', 'export'].includes(request.kind) || !FIT_BANDS.includes(request.bands) || request.method !== undefined && !validFitter(request) || !request.method && request.kind === 'shootout' && request.bands !== 10 ||
      !Number.isFinite(request.sampleRate) || request.sampleRate < 3000 || request.sampleRate > 768000 || request.targets.length < 1 || request.targets.length > 3 || request.legacyPriority !== undefined && !['smooth', 'close'].includes(request.legacyPriority)) throw Error('Unsupported EQ request.');
  request.targets.forEach(validatePoints);
  if (isJointMethod(request.method) && (request.sampleRate < 44_100 || request.sampleRate > 192_000)) throw Error("Joint Fit requires a playback sample rate from 44.1 to 192 kHz.");
}

export function correction(raw: Point[], target: Point[], kind: AutoEqRequest['kind']): Point[] {
  const delta = fitGrid.map(hz => at(target, hz) - at(raw, hz));
  const offset = kind === 'shootout' ? autoEqReferenceOffset(raw, target) : at(target, 1000) - at(raw, 1000);
  return fitGrid.map((hz, i) => [hz, delta[i] - offset]);
}

export const fitSmoothing = (request: AutoEqRequest): SmoothMode =>
  request.method === 'peqdb-smoothed' || request.method === 'peqdb-standard' ? request.headphoneType ?? 'ie' : 'none';

const peqdbConfiguration = (request: AutoEqRequest) => {
  const smoothing = fitSmoothing(request);
  if (isPeqdbStudioMethod(request.method)) return `${request.method}${smoothing === 'none' ? '' : `-${smoothing}`}-v1`;
  return `${smoothing === 'none' ? 'unsmoothed' : `smoothed-${smoothing}`}-fixed-reference-v1`;
};

/** Our own fitters use a separate algorithm at five bands, which leaves the overall level free. */
function ownFitterVersion(request: AutoEqRequest) {
  const method = request.method && !isPeqdbMethod(request.method) ? request.method : undefined;
  if (request.bands === 5) return `yinyang-${method ?? 'precise'}-five-band-v1`;
  const priority = request.legacyPriority ?? 'close';
  return method ? `yinyang-${method}-${priority}@listening-fitter-v1`
    : `yinyang-${request.kind === 'shootout' ? 'shootout' : `precise-${priority}`}@update124;metrics=autoeq-fit-v1`;
}

function fitOwn(request: AutoEqRequest, target: Point[]): PeqFilter[] {
  if (request.bands === 5) {
    const rate = Math.min(192_000, Math.max(44_100, request.sampleRate));
    return (request.method === 'standard' ? fitFiveBandPresets : fitFiveBandSequential)(request.raw, target, rate);
  }
  const priority = request.legacyPriority ?? 'close';
  // Exports are fitted for the chosen rate. Listening tests keep their original 48 kHz design, so their results stay comparable.
  const rate = request.kind === 'export' ? Math.min(192_000, Math.max(44_100, request.sampleRate)) : 48_000;
  if (request.method) return finalizeVariant(request.raw, target, request.bands, request.method === 'standard' ? 'standard' : 'precise', priority, request.kind === 'shootout' ? 'shootout' : '1khz', rate).filters;
  return request.kind === 'shootout' ? fitAutoEq(request.raw, target).filters : finalizeVariant(request.raw, target, request.bands, 'precise', priority, '1khz', rate).filters;
}

function jointVersion({ method, bands }: AutoEqRequest, mode: JointMode = "full") {
  return method === LOUDER_METHOD ? louderFitterVersion(mode === "headroom" ? mode : "full") : jointFitterVersion(bands, mode);
}

export function describeFit(request: AutoEqRequest, target: Point[], filters: PeqFilter[], engine: AutoEqFit['engine'], fallbackReason?: string, mode?: JointMode): AutoEqFit {
  if (filters.length < 1 || filters.length > request.bands || filters.some(f => !['PK', 'LSC', 'HSC'].includes(f.type ?? 'PK') || ![f.hz, f.gain, f.q].every(Number.isFinite) || f.hz < 20 || f.hz >= request.sampleRate / 2 || Math.abs(f.gain) > 24 || f.q < .1 || f.q > 20)) throw Error('The EQ engine returned invalid filters.');
  const desired = correction(request.raw, target, request.kind);
  // The sum of response() for every filter, with the same arithmetic, but each filter's coefficients are worked out only once.
  const sections = filters.map(filter => peqCoefficients(filter, request.sampleRate));
  const gainAt = (hz: number) => {
    const w = 2 * Math.PI * hz / request.sampleRate, c = Math.cos(w), s = Math.sin(w), c2 = Math.cos(2 * w), s2 = Math.sin(2 * w);
    return sections.reduce((sum, { b, a }) => {
      const nr = b[0] + b[1] * c + b[2] * c2, ni = b[1] * s + b[2] * s2;
      const dr = a[0] + a[1] * c + a[2] * c2, di = a[1] * s + a[2] * s2;
      return sum + 10 * Math.log10((nr * nr + ni * ni) / (dr * dr + di * di));
    }, 0);
  };
  let peak = peakBoost(filters);
  for (let i = 0; i <= 4096; i++) peak = Math.max(peak, gainAt(20 * (Math.min(20000, request.sampleRate * .49) / 20) ** (i / 4096)));
  const residual = desired.map(([hz, db]) => db - gainAt(hz));
  const offset = hasFreeLevel({ engine, method: request.method, bands: request.bands }) ? residual.reduce((sum, value) => sum + value, 0) / residual.length : 0;
  const rms = Math.sqrt(residual.reduce((sum, value) => sum + (value - offset) ** 2, 0) / desired.length);
  if (![peak, rms].every(Number.isFinite)) throw Error('The EQ engine returned an invalid response.');
  return { filters, peakBoost: peak, preamp: -Math.ceil((Math.max(0, peak) + (request.kind === 'shootout' ? 1 : .5)) * 10) / 10,
    rms, engine, ...(request.method ? { method: request.method, bands: request.bands } : {}), engineVersion: engine === 'joint' ? jointVersion(request, mode) : engine === 'peqdb' ? `${PEQDB_VERSION}:${peqdbConfiguration(request)}` : ownFitterVersion(request), sampleRate: request.sampleRate,
    smoothing: engine === 'joint' ? 'none' : engine === 'peqdb' ? fitSmoothing(request) : 'legacy', ...(fallbackReason ? { fallbackReason } : {}) };
}

export function legacyBatch(request: AutoEqRequest, reason: string): AutoEqFit[] {
  validateRequest(request);
  if (isJointMethod(request.method)) throw Error("Joint Fit could not prepare EQ for this comparison.");
  return request.targets.map(target => {
    const fitted = fitOwn(request, target);
    const filters = (fitted.length ? fitted : [{ hz: 1000, gain: 0, q: 1 }]).map(f => ({ ...f, hz: Math.min(f.hz, request.sampleRate * .49) }));
    return describeFit(request, target, filters, 'legacy', request.method && !isPeqdbMethod(request.method) ? undefined : reason);
  });
}
