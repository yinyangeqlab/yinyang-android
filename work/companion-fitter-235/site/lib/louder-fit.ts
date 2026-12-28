import type { PeqFilter } from "./autoeq";
import type { Point } from "./curves";
import { eqLoudness } from "./eq-loudness";
import { filterResponse } from "./eq-response";
import type { FitBands } from "./fitter-settings";
import { fitHeldEq } from "./joint-fit";
import { LOUDER_GAIN_DB } from "./louder-mode";

/** How loud typical music plays with the EQ set as loud as its boosts allow without clipping, in dB. */
export function loudnessBelowClipping(filters: PeqFilter[], rate: number) {
  const gainAt = filterResponse(filters, rate), top = rate / 2 - 1;
  let peak = 0;
  // Boost that nobody hears still takes headroom, so this looks well below 20 Hz and up to the highest frequency there is.
  for (let i = 0; i <= 2048; i++) peak = Math.max(peak, gainAt(.1 * (top / .1) ** (i / 2048)));
  return eqLoudness([{ preampDb: 0, filters }], rate) - peak;
}

/** The accuracy one decibel of loudness may cost when a fit is made again, as typical dB from the target. */
const LOUDER_COST = .3;

/** All-Band Fit with some accuracy given up for loudness. In headroom mode, `target` is the limited one. */
export function fitLouderEq(raw: Point[], target: Point[], rate: number, bands: FitBands, mode: "full" | "headroom"): PeqFilter[] {
  const measure = (fit: { filters: PeqFilter[]; error: number }) => ({ ...fit, loudness: loudnessBelowClipping(fit.filters, rate) });
  const { full, held } = fitHeldEq(raw, target, rate, bands, mode);
  let best = measure(full);
  for (const [i, fit] of held.entries()) {
    const next = measure(fit), gain = next.loudness - best.loudness;
    // The first is already held to a budget. A fit made again has to earn what it costs.
    if (gain >= LOUDER_GAIN_DB && (i === 0 || next.error - best.error <= LOUDER_COST * gain)) best = next;
  }
  return best.filters;
}
