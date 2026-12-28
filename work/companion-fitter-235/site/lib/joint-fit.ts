import { at, fitGrid } from "./peqdb-engine";
import { response as filterGain, type PeqFilter } from "./autoeq";
import { EQ_SAMPLE_RATES, type FitBands, type JointMode } from "./fitter-settings";
import type { Point } from "./curves";

const DB = 10 / Math.LN10;
const LOG_GAIN = Math.LN10 / 40;
const PEAK_CAP = 6;
/** How much boost outside 20 Hz to 20 kHz counts. Nobody hears it, but every export has to leave room for it. */
const OUTSIDE_WEIGHT = 2;
/** Full mode refines a finished fit again when that boost costs more preamp than this, and uses the result only when it saves this much. */
const OUTSIDE_SAVING_DB = 1;
/** The accuracy one decibel of saved preamp may cost, as typical dB from the target. */
const OUTSIDE_COST = .02;
const outsideFrequencies = (rate: number) => [
  1, 4, 8, 12, 16,
  ...[.1, .3, .5, .7, .9, .99].map(share => 20_000 + share * (rate / 2 - 20_000)),
];
const outsideGrid = (rate: number) => Float64Array.from(outsideFrequencies(rate), hz => Math.log(Math.tan(Math.PI * hz / rate)));
type Outside = { grid: Float64Array; ceiling: number };
const weightsFor = (trebleWeight: number) => fitGrid.map(hz =>
  Math.sqrt((hz <= 10_000 ? 1.7 : 1) * (hz <= 200 ? 2.3 : 1) * (hz >= 5_000 && hz <= 10_000 ? trebleWeight : 1)));
const defaultWeights = weightsFor(1);
// With ten filters, emphasize the lower treble so broad corrections do not crowd it out.
const tenBandWeights = weightsFor(1.75);
// Five filters cannot follow everything, so bass and the range up to 10 kHz come before the top octave.
const fiveBandWeights = fitGrid.map(hz => Math.sqrt(hz <= 200 ? 7 : hz <= 10_000 ? 2.5 : 1));
const FIVE_BANDS = 5;
// Prefer smaller gains when two five-band fits are about as accurate. Many devices stop at ±12 dB.
const FIVE_BAND_GAIN_PENALTY = .3;
const PRESET_GAIN_PENALTY = 1;
const clamp = (x: number, low: number, high: number) => Math.max(low, Math.min(high, x));
type Kind = 0 | 1 | -1;
type Section = { center: number; gain: number; logQ: number; kind: Kind };
type Candidate = { sections: Section[]; cost: number; finished?: Section[] };

// The search is sensitive to the last digit: a rounding change can lead it to another EQ that is just as close. Speed work here
// keeps every operation and its order, and only avoids doing one twice. check_joint_fit_exact.mjs compares the results.
function dot(a: Float64Array, b: Float64Array, length = a.length) {
  let total = 0;
  for (let k = 0; k < length; k++) total += a[k] * b[k];
  return total;
}
/** dot() of one column with four others in one pass. Each sum adds up in dot()'s order, so it gives the same results. */
function dotFour(a: Float64Array, b: Float64Array, c: Float64Array, d: Float64Array, e: Float64Array, length: number, output: Float64Array, at: number) {
  let first = 0, second = 0, third = 0, fourth = 0;
  for (let k = 0; k < length; k++) {
    const value = a[k];
    first += value * b[k];
    second += value * c[k];
    third += value * d[k];
    fourth += value * e[k];
  }
  output[at] = first;
  output[at + 1] = second;
  output[at + 2] = third;
  output[at + 3] = fourth;
}
function mean(values: Float64Array, length = values.length) {
  let total = 0;
  for (let i = 0; i < length; i++) total += values[i];
  return total / length;
}

/**
 * RBJ biquads in bilinear-warped frequencies, equivalent to playback's coefficients. Adds the response in dB to `output`.
 * `shape` keeps the part that slopes() needs again.
 */
function section({ center, gain, logQ, kind }: Section, grid: Float64Array, output: Float64Array, shape?: Float64Array) {
  const a = Math.exp(LOG_GAIN * gain), invQ2 = Math.exp(-2 * logQ);
  const a2 = a * a, inverseA2 = 1 / a2;
  if (kind === 0) for (let i = 0; i < grid.length; i++) {
    const sine = Math.sinh(grid[i] - center);
    const r = 4 * (sine * sine) / invQ2;
    if (shape) shape[i] = r;
    output[i] += DB * Math.log((r + a2) / (r + inverseA2));
  } else for (let i = 0; i < grid.length; i++) {
    const r = Math.exp(2 * kind * (grid[i] - center));
    if (shape) shape[i] = r;
    const p = a - r, u = 1 - a * r, shared = a * r * invQ2;
    output[i] += gain / 2 + DB * Math.log((p * p + shared) / (u * u + shared));
  }
}

/** How the response of one filter changes with its center, gain and log Q. `shape` comes from section(). */
function slopes({ center, gain, logQ, kind }: Section, grid: Float64Array, shape: Float64Array, toCenter: Float64Array, toGain: Float64Array, toWidth: Float64Array) {
  const a = Math.exp(LOG_GAIN * gain), invQ2 = Math.exp(-2 * logQ);
  const a2 = a * a, inverseA2 = 1 / a2, steepness = 4 / invQ2, ripple = a * invQ2;
  if (kind === 0) for (let i = 0; i < grid.length; i++) {
    const r = shape[i], n = r + a2, d = r + inverseA2;
    const slope = DB * (1 / n - 1 / d);
    toCenter[i] = -slope * steepness * Math.sinh(2 * (grid[i] - center));
    toGain[i] = .5 * (a2 / n + inverseA2 / d);
    toWidth[i] = 2 * r * slope;
  } else for (let i = 0; i < grid.length; i++) {
    const r = shape[i];
    const p = a - r, u = 1 - a * r, shared = a * r * invQ2;
    const n = p * p + shared, d = u * u + shared;
    toCenter[i] = -2 * kind * r * DB * ((-2 * p + ripple) / n - (-2 * a * u + ripple) / d);
    toGain[i] = .5 + DB * LOG_GAIN * a * ((2 * p + r * invQ2) / n - (-2 * r * u + r * invQ2) / d);
    toWidth[i] = -2 * shared * DB * (1 / n - 1 / d);
  }
}

/** Room for one fit's shapes, used again for every step of refine(). */
type Shapes = { inside: Float64Array[]; outside: Float64Array[] };

function evaluate(sections: Section[], grid: Float64Array, desired: Float64Array, weights: number[], outside?: Outside, shapes?: Shapes) {
  const response = new Float64Array(grid.length);
  sections.forEach((value, i) => section(value, grid, response, shapes?.inside[i]));
  return score(response, sections, grid, desired, weights, outside, shapes);
}

function score(response: Float64Array, sections: Section[], grid: Float64Array, desired: Float64Array, weights: number[], outside?: Outside, shapes?: Shapes) {
  const residual = new Float64Array(grid.length);
  for (let i = 0; i < grid.length; i++) residual[i] = response[i] - desired[i];
  const offset = mean(residual);
  const error = new Float64Array(grid.length * 2 + (outside?.grid.length ?? 0));
  const activePeaks: number[] = [];
  for (let i = 0; i < grid.length; i++) {
    error[i] = weights[i] * (residual[i] - offset);
    if (response[i] > PEAK_CAP) {
      error[grid.length + activePeaks.length] = 2 * (response[i] - PEAK_CAP);
      activePeaks.push(i);
    }
  }
  // Inactive peak penalties are zero. Keeping the active rows in frequency order preserves the sums.
  const firstRow = grid.length + activePeaks.length;
  let active: number[] = [];
  if (outside) {
    const beyond = new Float64Array(outside.grid.length);
    sections.forEach((value, i) => section(value, outside.grid, beyond, shapes?.outside[i]));
    // The fitted curve peaks near its highest in-band goal. Only boost above that costs extra headroom.
    active = Array.from(beyond.keys()).filter(i => beyond[i] - offset > outside.ceiling);
    active.forEach((point, i) => { error[firstRow + i] = OUTSIDE_WEIGHT * (beyond[point] - offset - outside.ceiling); });
  }
  const rows = firstRow + active.length;
  return { error, rows, activePeaks, active, cost: dot(error, error, rows) };
}

/** The slopes of every error row, three columns per filter, for the sections that evaluate() just scored with these shapes. */
function slopeColumns(sections: Section[], { rows, activePeaks, active }: ReturnType<typeof score>, grid: Float64Array, weights: number[], columns: Float64Array[], shapes: Shapes, outside?: Outside) {
  const firstRow = rows - active.length;
  const beyond = outside && active.length ? Array.from({ length: 3 }, () => new Float64Array(outside.grid.length)) : undefined;
  sections.forEach((value, i) => {
    const own = columns.slice(i * 3, i * 3 + 3);
    slopes(value, grid, shapes.inside[i], own[0], own[1], own[2]);
    if (beyond) slopes(value, outside!.grid, shapes.outside[i], beyond[0], beyond[1], beyond[2]);
    own.forEach((column, k) => {
      const offset = mean(column, grid.length);
      if (beyond) for (let row = 0; row < active.length; row++) column[firstRow + row] = OUTSIDE_WEIGHT * (beyond[k][active[row]] - offset);
      for (let row = 0; row < activePeaks.length; row++) column[grid.length + row] = 2 * column[activePeaks[row]];
      for (let row = 0; row < grid.length; row++) column[row] = weights[row] * (column[row] - offset);
    });
  });
}

function dictionary(grid: Float64Array, weights: number[]) {
  const kinds: Kind[] = [0, 1, -1];
  const qs = [.45, .65, .9, 1.25, 1.8, 2.6, 3.8, 5.5, 8];
  return kinds.flatMap(kind => Array.from({ length: kind ? 49 : 145 }, (_, i) =>
    (kind ? qs.slice(0, 5) : qs).map(q => {
      const center = grid[0] + (grid.at(-1)! - grid[0]) * i / (kind ? 48 : 144);
      const definition = { center, kind, gain: 1, logQ: Math.log(q) };
      const response = new Float64Array(grid.length);
      section(definition, grid, response);
      const offset = mean(response);
      const basis = response.map((value, j) => weights[j] * (value - offset));
      return { definition, basis, power: dot(basis, basis) };
    })).flat());
}

/** Each shape's dot product with the error. */
function projectAll(shapes: ReturnType<typeof dictionary>, error: Float64Array, length: number, output: Float64Array) {
  let i = 0;
  for (; i + 3 < shapes.length; i += 4) dotFour(error, shapes[i].basis, shapes[i + 1].basis, shapes[i + 2].basis, shapes[i + 3].basis, length, output, i);
  for (; i < shapes.length; i++) output[i] = dot(shapes[i].basis, error, length);
}

function seed(initial: Section[], bands: number, grid: Float64Array, desired: Float64Array,
  shapes: ReturnType<typeof dictionary>, weights: number[], allowShelves: boolean) {
  const result = initial.slice();
  const used = new Set<number>();
  const response = new Float64Array(grid.length), projections = new Float64Array(shapes.length);
  for (const value of result) section(value, grid, response);
  while (result.length < bands) {
    const { error } = score(response, result, grid, desired, weights);
    projectAll(shapes, error, grid.length, projections);
    let bestIndex = -1, bestGain = 0, best = -Infinity;
    const kinds = new Set(result.map(value => value.kind));
    for (const [i, { definition, power }] of shapes.entries()) {
      if (used.has(i) || definition.kind && (!allowShelves || kinds.has(definition.kind))) continue;
      const projection = -projections[i];
      const gain = clamp(projection / power, -16, 16);
      const improvement = 2 * projection * gain - power * gain * gain;
      if (improvement > best) { best = improvement; bestIndex = i; bestGain = gain; }
    }
    const next = { ...shapes[bestIndex].definition, gain: bestGain };
    result.push(next);
    section(next, grid, response);
    used.add(bestIndex);
  }
  return result;
}

/** Solve the positive definite damped normal equations by Cholesky factorization. */
function step(normal: Float64Array, gradient: Float64Array, damping: number, locked: boolean[]) {
  const n = gradient.length, lower = new Float64Array(normal.length);
  const answer = new Float64Array(n);
  for (let row = 0; row < n; row++) {
    for (let col = 0; col <= row; col++) {
      let value = locked[row] || locked[col] ? Number(row === col) : normal[row * n + col];
      if (row === col && !locked[row]) value += damping * (value + .01);
      for (let k = 0; k < col; k++) value -= lower[row * n + k] * lower[col * n + k];
      lower[row * n + col] = row === col ? Math.sqrt(value) : value / lower[col * n + col];
    }
    let value = locked[row] ? 0 : -gradient[row];
    for (let k = 0; k < row; k++) value -= lower[row * n + k] * answer[k];
    answer[row] = value / lower[row * n + row];
  }
  for (let row = n - 1; row >= 0; row--) {
    let value = answer[row];
    for (let k = row + 1; k < n; k++) value -= lower[k * n + row] * answer[k];
    answer[row] = value / lower[row * n + row];
  }
  return answer;
}

function refine(initial: Section[], grid: Float64Array, desired: Float64Array, weights: number[],
  { iterations = 105, fixedCenters = false, gainPenalty = 0, outside }: { iterations?: number; fixedCenters?: boolean; gainPenalty?: number; outside?: Outside } = {}): Candidate {
  let sections = initial, damping = .01;
  const size = sections.length * 3;
  const low = sections.flatMap(() => [grid[0], -16, Math.log(.35)]);
  const high = sections.flatMap(({ kind }) => [grid.at(-1)!, 16, Math.log(kind ? 3 : 8)]);
  const columns = Array.from({ length: size }, () => new Float64Array(grid.length * 2 + (outside?.grid.length ?? 0)));
  const normal = new Float64Array(size * size);
  const penalized = (cost: number, values: Section[]) => cost + gainPenalty * values.reduce((total, { gain }) => total + gain * gain, 0);
  const shapes: Shapes = {
    inside: sections.map(() => new Float64Array(grid.length)),
    outside: sections.map(() => new Float64Array(outside?.grid.length ?? 0)),
  };
  let current = evaluate(sections, grid, desired, weights, outside, shapes);
  slopeColumns(sections, current, grid, weights, columns, shapes, outside);
  let currentCost = penalized(current.cost, sections);
  for (let iteration = 0; iteration < iterations; iteration++) {
    const gradient = Float64Array.from(columns, column => dot(column, current.error, current.rows));
    for (let i = 0; i < size; i++) {
      let j = 0;
      for (; j + 3 <= i; j += 4) dotFour(columns[i], columns[j], columns[j + 1], columns[j + 2], columns[j + 3], current.rows, normal, i * size + j);
      for (; j <= i; j++) normal[i * size + j] = dot(columns[i], columns[j], current.rows);
    }
    if (gainPenalty) sections.forEach(({ gain }, i) => {
      gradient[i * 3 + 1] += gainPenalty * gain;
      normal[(i * 3 + 1) * size + i * 3 + 1] += gainPenalty;
    });
    const values = sections.flatMap(value => [value.center, value.gain, value.logQ]);
    const locked = values.map((value, i) => fixedCenters && i % 3 === 0 || value <= low[i] + 1e-9 && gradient[i] > 0 || value >= high[i] - 1e-9 && gradient[i] < 0);
    let accepted = false;
    for (let attempt = 0; attempt < 9; attempt++) {
      const delta = step(normal, gradient, damping, locked);
      const movement = Math.max(1, ...delta.map((value, i) => Math.abs(value) / (i % 3 === 1 ? 5 : .7)));
      const next = values.map((value, i) => clamp(value + delta[i] / movement, low[i], high[i]));
      const trial = sections.map((value, i) => ({ ...value, center: next[i * 3], gain: next[i * 3 + 1], logQ: next[i * 3 + 2] }));
      const scored = evaluate(trial, grid, desired, weights, outside, shapes);
      const trialCost = penalized(scored.cost, trial);
      if (trialCost < currentCost) {
        const improvement = currentCost - trialCost;
        sections = trial;
        current = scored;
        currentCost = trialCost;
        if (improvement < 1e-8 * Math.max(1, currentCost)) return { sections, cost: currentCost };
        slopeColumns(sections, current, grid, weights, columns, shapes, outside);
        damping = Math.max(1e-7, damping / 2.5);
        accepted = true;
        break;
      }
      damping *= 5;
    }
    if (!accepted) break;
  }
  return { sections, cost: currentCost };
}

let prepared: {
  rate: number;
  grid: Float64Array;
  shapes: Map<number[], ReturnType<typeof dictionary>>;
  /** The latest search with each set of weights, and what it found at each number of bands. */
  searches: Map<number[], { desired: Float64Array; limited: boolean; candidates: Map<number, Candidate> }>;
} | undefined;

function solverContext(raw: Point[], target: Point[], rate: number, bandLimit: FitBands, limitOutside = false) {
  if (!prepared || prepared.rate !== rate) {
    const grid = Float64Array.from(fitGrid, hz => Math.log(Math.tan(Math.PI * hz / rate)));
    prepared = { rate, grid, shapes: new Map(), searches: new Map() };
  }
  const { grid } = prepared;
  const weights = bandLimit === FIVE_BANDS ? fiveBandWeights : bandLimit === 10 ? tenBandWeights : defaultWeights;
  let shapes = prepared.shapes.get(weights);
  if (!shapes) {
    shapes = dictionary(grid, weights);
    prepared.shapes.set(weights, shapes);
  }
  const desired = Float64Array.from(fitGrid, hz => at(target, hz) - at(raw, hz));
  const outside = limitOutside ? {
    grid: outsideGrid(rate),
    ceiling: Math.max(...desired),
  } : undefined;
  return { prepared, grid, weights, shapes, desired, outside };
}

function jointSolution(raw: Point[], target: Point[], rate: number, bandLimit: FitBands, limitOutside: boolean) {
  const context = solverContext(raw, target, rate, bandLimit, limitOutside);
  const { prepared, grid, weights, shapes, desired, outside } = context;
  // Louder starts from All-Band Fit's search. The 15-, 20-, and 30-band fits run the same one through their shared band limits.
  const previous = prepared.searches.get(weights);
  const same = previous?.limited === limitOutside && desired.every((value, index) => value === previous.desired[index]);
  const candidates = same ? previous.candidates : new Map<number, Candidate>();
  if (!same) prepared.searches.set(weights, { desired, limited: limitOutside, candidates });
  if (bandLimit === FIVE_BANDS) {
    const best = candidates.get(bandLimit) ?? fiveBandSolution(context);
    candidates.set(bandLimit, best);
    return { best, grid, desired, weights };
  }
  let best: Candidate = { sections: [], cost: Infinity };
  for (let bands = 10; bands <= bandLimit; bands += 5) {
    const cached = candidates.get(bands);
    if (cached) best = cached;
    else {
      const layouts = [seed(best.sections, bands, grid, desired, shapes, weights, true), seed([], bands, grid, desired, shapes, weights, false)];
      if (best.sections.length) layouts.push(seed([], bands, grid, desired, shapes, weights, true));
      best = layouts.map(layout => refine(layout, grid, desired, weights, { outside })).reduce((a, b) => a.cost <= b.cost ? a : b);
      candidates.set(bands, best);
    }
  }
  return { best, grid, desired, weights };
}

type SolverContext = ReturnType<typeof solverContext>;
const lowestCost = (candidates: Candidate[]) => candidates.reduce((a, b) => a.cost <= b.cost ? a : b);

/**
 * The most useful single filters to add next, spaced apart so each one is a different idea.
 * With a free overall level, a low shelf boost and the matching high shelf cut have the same shape.
 * Low shelves stay below 1 kHz and high shelves above it, so rounding never picks between the two.
 */
function nextFilters(sections: Section[], count: number, { prepared, grid, desired, weights, shapes }: SolverContext) {
  const { error } = evaluate(sections, grid, desired, weights);
  const middle = Math.log(Math.tan(Math.PI * 1000 / prepared.rate));
  const projections = new Float64Array(shapes.length);
  projectAll(shapes, error, grid.length, projections);
  const ranked = shapes.flatMap(({ definition, power }, i) => {
    if (definition.kind && (definition.kind * (definition.center - middle) > 0 ||
      sections.filter(value => value.kind === definition.kind).length > 1)) return [];
    const projection = -projections[i];
    const gain = clamp(projection / power, -16, 16);
    return [{ improvement: 2 * projection * gain - power * gain * gain, section: { ...definition, gain } }];
  }).sort((a, b) => b.improvement - a.improvement);
  const chosen: Section[] = [];
  for (const { section: next } of ranked) {
    if (chosen.every(value => value.kind !== next.kind || Math.abs(value.center - next.center) > .35)) chosen.push(next);
    if (chosen.length === count) break;
  }
  return chosen.map(next => [...sections, next]);
}

/** Add one filter at a time, retuning the ones already placed. */
function sequentialSolution(context: SolverContext): Candidate {
  const { grid, desired, weights, outside } = context;
  let best: Candidate = { sections: [], cost: Infinity };
  while (best.sections.length < FIVE_BANDS) {
    best = lowestCost(nextFilters(best.sections, 3, context)
      .map(layout => refine(layout, grid, desired, weights, { gainPenalty: FIVE_BAND_GAIN_PENALTY, outside })));
  }
  return best;
}

/**
 * Five filters leave little room for a poor layout. Try several complete layouts, including the
 * sequential one, then replace each filter in turn while that lowers the error.
 */
function fiveBandSolution(context: SolverContext): Candidate {
  const { grid, desired, weights, shapes, outside } = context;
  const complete = (sections: Section[]) => {
    while (sections.length < FIVE_BANDS) sections = nextFilters(sections, 1, context)[0];
    return sections;
  };
  // Screen every layout briefly and finish only the most promising ones.
  const settle = (layouts: Section[][]) => lowestCost(layouts
    .map(layout => refine(layout, grid, desired, weights, { iterations: 12, gainPenalty: FIVE_BAND_GAIN_PENALTY, outside }))
    .sort((a, b) => a.cost - b.cost).slice(0, 3)
    .map(({ sections }) => refine(sections, grid, desired, weights, { gainPenalty: FIVE_BAND_GAIN_PENALTY, outside })));
  let best = settle([
    seed([], FIVE_BANDS, grid, desired, shapes, weights, false),
    ...nextFilters([], 8, context).map(complete),
    sequentialSolution(context).sections,
  ]);
  for (let round = 0; round < 6; round++) {
    const next = settle(best.sections.flatMap((_, index) => nextFilters(best.sections.filter((_, i) => i !== index), 6, context)));
    if (next.cost >= best.cost * (1 - 1e-4)) break;
    best = next;
  }
  return best;
}

const rounded = (filters: PeqFilter[]) => filters.map(filter =>
  ({ ...filter, hz: Math.round(filter.hz), gain: +filter.gain.toFixed(2), q: +filter.q.toFixed(2) }));

/** Sequential Fit at five bands. */
export function fitFiveBandSequential(raw: Point[], target: Point[], rate: number): PeqFilter[] {
  return rounded(toFilters(sequentialSolution(solverContext(raw, target, rate, FIVE_BANDS)).sections, rate));
}

/** Preset Frequencies at five bands: evenly spaced centers stay put, while gain, width and end shelves adapt. */
export function fitFiveBandPresets(raw: Point[], target: Point[], rate: number): PeqFilter[] {
  const { grid, desired, weights } = solverContext(raw, target, rate, FIVE_BANDS);
  const centers = Array.from({ length: FIVE_BANDS }, (_, i) => Math.round(20 * 1000 ** ((i + .5) / FIVE_BANDS)));
  const layouts = ([0, 1] as const).flatMap(low => ([0, -1] as const).map(high => centers.map((hz, i): Section => ({
    center: Math.log(Math.tan(Math.PI * hz / rate)), kind: i === 0 ? low : i === FIVE_BANDS - 1 ? high : 0, gain: .01, logQ: Math.log(.7),
  }))));
  return rounded(toFilters(lowestCost(layouts.map(layout => refine(layout, grid, desired, weights, { fixedCenters: true, gainPenalty: PRESET_GAIN_PENALTY }))).sections, rate));
}

function toFilters(sections: Section[], rate: number): PeqFilter[] {
  const names = { 0: "PK", 1: "LSC", [-1]: "HSC" } as const;
  return sections.map(value => ({
    type: names[value.kind],
    hz: clamp(rate / Math.PI * Math.atan(Math.exp(value.center)), 20, 20_000),
    gain: value.gain,
    q: Math.exp(value.logQ),
  })).sort((a, b) => a.hz - b.hz);
}

/** Typical distance from the target in dB, at the best overall level. */
function distance(residual: Float64Array) {
  const level = mean(residual);
  return Math.sqrt(mean(residual.map(value => (value - level) ** 2)));
}

/** An EQ that stays below 0 dB everywhere is raised when that wins back at least this much. */
const RAISE_DB = .1;

/**
 * When a low shelf and a high shelf both cut, the whole EQ can sit below 0 dB. That turns the music down for nothing, because
 * exports never use a preamp above 0 dB. A cutting shelf has exactly the shape of the opposite shelf boosting, at another level,
 * so rewriting one wins the volume back and changes nothing else. The smallest one that wins it all back needs the least preamp.
 */
function raise(sections: Section[], grid: Float64Array, rate: number): Section[] {
  const everywhere = Float64Array.from([...outsideGrid(rate), ...grid]), response = new Float64Array(everywhere.length);
  for (const value of sections) section(value, everywhere, response);
  const wasted = -Math.max(...response);
  if (wasted < RAISE_DB) return sections;
  const [cut] = sections.filter(({ kind, gain }) => kind && gain < 0)
    .sort((a, b) => Math.min(-b.gain, wasted) - Math.min(-a.gain, wasted) || b.gain - a.gain);
  if (!cut) return sections;
  return raise(sections.map(value => value === cut ? { ...cut, kind: -cut.kind as Kind, gain: -cut.gain } : value), grid, rate);
}

/** The highest point a download makes room for. It has to be safe at every playback rate, and treble filters change shape with it. */
function downloadPeak(sections: Section[], fittedRate: number) {
  const filters = toFilters(sections, fittedRate);
  return Math.max(0, ...EQ_SAMPLE_RATES.flatMap(rate => [...fitGrid, ...outsideFrequencies(rate)]
    .map(hz => filters.reduce((sum, filter) => sum + filterGain(hz, filter, rate), 0))));
}

/**
 * The solver scores 20 Hz to 20 kHz, so a wide shelf can keep climbing below that and need far more preamp than anything
 * audible does. Start from the finished fit and pull that boost down to its audible peak. The audible fit barely moves.
 */
function trimOutside(fit: Candidate, { grid, desired, weights }: Pick<SolverContext, "grid" | "desired" | "weights">, rate: number): Section[] {
  const beyond = outsideGrid(rate);
  // Peaks over the fit's own level, so a refined fit that settles at another level compares fairly.
  const measure = (sections: Section[]) => {
    const inside = new Float64Array(grid.length), outside = new Float64Array(beyond.length);
    for (const value of sections) { section(value, grid, inside); section(value, beyond, outside); }
    const residual = inside.map((value, i) => value - desired[i]), level = mean(residual);
    // An EQ that only cuts what people hear still reaches 0 dB outside it, and the preamp makes room for that.
    return { level, inside: Math.max(...inside) - level, all: Math.max(0, ...inside, ...outside) - level, error: distance(residual) };
  };
  const best = raise(fit.sections, grid, rate);
  const before = measure(best);
  if (before.all - before.inside <= OUTSIDE_SAVING_DB) return best;
  // All the way down to the audible peak if that is worth it, or else part of the way.
  for (const left of [0, .25, .5, .75]) {
    const refined = raise(refine(best, grid, desired, weights, {
      outside: { grid: beyond, ceiling: before.inside + left * (before.all - before.inside) },
      gainPenalty: best.length === FIVE_BANDS ? FIVE_BAND_GAIN_PENALTY : 0,
    }).sections, grid, rate);
    const after = measure(refined), saved = before.all - after.all;
    if (saved < OUTSIDE_SAVING_DB || after.error - before.error > OUTSIDE_COST * saved) continue;
    if (downloadPeak(refined, rate) - after.level < downloadPeak(best, rate) - before.level) return refined;
  }
  return best;
}

/** The website's finished fit, kept with its search for Louder. Headroom mode already counts boost outside 20 Hz to 20 kHz while it fits. */
const finished = (solution: ReturnType<typeof jointSolution>, rate: number, mode: Exclude<JointMode, "original">) =>
  solution.best.finished ??= mode === "full" ? trimOutside(solution.best, solution, rate) : raise(solution.best.sections, solution.grid, rate);

/** How far Louder may move the target, as typical dB weighted like the fit itself. Chosen on 240 headphone measurements kept apart from the benchmarks. */
const LOUDER_BUDGET_DB = .6;
/** Keeps gains small when a fit is made again to raise its level. */
const LOUDER_GAIN_PENALTY = .1;

/** How far a curve strays from its own level, weighted like a fit. */
function spread(values: Float64Array) {
  const level = mean(values);
  const total = values.reduce((sum, value, i) => sum + (defaultWeights[i] * (value - level)) ** 2, 0);
  return Math.sqrt(total / defaultWeights.reduce((sum, weight) => sum + weight ** 2, 0));
}

/**
 * All-Band Fit, and the same fit with its highest boosts held down so its preamp can be higher. The ceiling comes down until
 * holding the target under it would cost the budget, so a narrow peak gives up more than a broad one.
 * Below 0 dB there is nothing left to win at that fit's level. Then it is also made again at a higher one, with smaller gains.
 */
export function fitHeldEq(raw: Point[], target: Point[], rate: number, bandLimit: FitBands, mode: "full" | "headroom") {
  const solution = jointSolution(raw, target, rate, bandLimit, mode === "headroom");
  const { grid, desired, weights } = solution;
  const full = finished(solution, rate, mode);
  const everywhere = Float64Array.from([...outsideGrid(rate), ...grid]);
  const inside = new Float64Array(grid.length), all = new Float64Array(everywhere.length);
  for (const value of full) { section(value, grid, inside); section(value, everywhere, all); }
  const level = mean(inside.map((value, i) => value - desired[i]));
  let low = Math.min(...desired), high = Math.max(Math.max(...all) - level, ...desired);
  for (let i = 0; i < 40; i++) {
    const middle = (low + high) / 2;
    if (spread(desired.map(value => Math.max(0, value - middle))) > LOUDER_BUDGET_DB) low = middle;
    else high = middle;
  }
  const under = (ceiling: number) => ({ goal: desired.map(value => Math.min(value, ceiling)), outside: { grid: everywhere, ceiling } });
  const { goal, outside } = under(Math.max(high, -level));
  const held = [refine(full, grid, goal, weights, { outside, gainPenalty: bandLimit === FIVE_BANDS ? FIVE_BAND_GAIN_PENALTY : 0 })];
  if (high < -level) {
    const { shapes } = solverContext(raw, target, rate, bandLimit), { goal, outside } = under(high);
    held.push(lowestCost([true, false].map(shelves => refine(seed([], bandLimit, grid, goal, shapes, weights, shelves), grid, goal, weights, { outside, gainPenalty: LOUDER_GAIN_PENALTY }))));
  }
  const finish = (sections: Section[]) => {
    const response = new Float64Array(grid.length);
    for (const value of sections) section(value, grid, response);
    return { filters: toFilters(sections, rate), error: distance(response.map((value, i) => value - desired[i])) };
  };
  return { full: finish(full), held: held.map(({ sections }) => finish(raise(sections, grid, rate))) };
}

/** Headroom mode passes its limited target. The original mode gives the first version's filters, which installed phone apps still use. */
export function fitJointEq(raw: Point[], target: Point[], rate: number, bandLimit: FitBands = 20, mode: JointMode = "full"): PeqFilter[] {
  const solution = jointSolution(raw, target, rate, bandLimit, mode === "headroom");
  return toFilters(mode === "original" ? solution.best.sections : finished(solution, rate, mode), rate);
}
