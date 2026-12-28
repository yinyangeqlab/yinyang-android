import type { Point } from "./curves";
import { isHeadroomFit } from "./fitter-settings";
import { at, fitGrid } from "./peqdb-engine";

/**
 * All-Band Fit has two modes, chosen from the curves before fitting.
 * Full mode follows the target to 20 kHz. Headroom mode limits the boost above 10 kHz to the most the correction
 * needs below it, because a steep treble drop in a measurement would otherwise turn down everything else.
 */
export const HEADROOM_SPLIT_HZ = 10_000;
/** Full mode is kept while the whole correction stays within this much boost over 1 kHz. */
export const HEADROOM_CUTOFF_DB = 10;
/** Full mode is also kept when limiting the treble would save less than this, since that gives up treble for almost no level. */
export const HEADROOM_SAVING_DB = 3;

// About 1/6 octave, so a spike too narrow for the filters to follow cannot choose the mode.
const SMOOTHING_STEPS = 3;
function smooth(values: number[]) {
  return values.map((_, index) => {
    const near = values.slice(Math.max(0, index - SMOOTHING_STEPS), index + SMOOTHING_STEPS + 1);
    return near.reduce((sum, value) => sum + value, 0) / near.length;
  });
}

/** The correction at 1 kHz, and the largest boost over it below 10 kHz and up to 20 kHz. */
function boostNeeded(raw: Point[], target: Point[]) {
  const correction = smooth(fitGrid.map(hz => at(target, hz) - at(raw, hz)));
  const reference = at(fitGrid.map((hz, index): Point => [hz, correction[index]]), 1000);
  const boost = correction.map(db => db - reference);
  return {
    reference,
    below: Math.max(...boost.filter((_, index) => fitGrid[index] <= HEADROOM_SPLIT_HZ)),
    full: Math.max(...boost),
  };
}

/**
 * The treble boost limit in dB over 1 kHz, or null for full mode. Targets being compared share one mode and one limit,
 * so neither side keeps treble the other loses.
 */
export function headroomLimit(raw: Point[], targets: Point[][]): number | null {
  const needs = targets.map(target => boostNeeded(raw, target));
  const limit = Math.max(...needs.map(need => need.below));
  return needs.some(({ full }) => full > HEADROOM_CUTOFF_DB && full >= limit + HEADROOM_SAVING_DB) ? limit : null;
}

/** The target with its boost above 10 kHz held to the limit. Below 10 kHz it is unchanged. */
export function limitedTarget(raw: Point[], target: Point[], limit: number): Point[] {
  const { reference } = boostNeeded(raw, target);
  const treble = [...new Set([...fitGrid, ...raw.map(([hz]) => hz), ...target.map(([hz]) => hz)])]
    .filter(hz => hz > HEADROOM_SPLIT_HZ).sort((a, b) => a - b);
  return [
    ...target.filter(([hz]) => hz < HEADROOM_SPLIT_HZ),
    [HEADROOM_SPLIT_HZ, at(target, HEADROOM_SPLIT_HZ)],
    ...treble.map((hz): Point => [hz, Math.min(at(target, hz), at(raw, hz) + reference + limit)]),
  ];
}

/**
 * What generated fits are scored against. Headroom mode scores every fit on its limited target, so one is not ranked
 * first for chasing treble the mode leaves out.
 */
export function scoringTarget(fits: readonly { engineVersion?: string }[], raw: Point[], target: Point[]): { points: Point[]; limit: number | null } {
  const limit = fits.some(isHeadroomFit) ? headroomLimit(raw, [target]) : null;
  return { points: limit === null ? target : limitedTarget(raw, target, limit), limit };
}

export const headroomNote = (limit: number) =>
  `Headroom mode: matching this target above 10 kHz would turn everything else down. Boost there is limited to ${limit.toFixed(1)} dB over 1 kHz, the most needed below 10 kHz. Fits are scored with that limit.`;
