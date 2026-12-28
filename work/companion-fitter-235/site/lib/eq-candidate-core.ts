import type { Point } from "./curves";
import type { HeadphoneMeasurement } from "./measurement";
import type { FinalizedVariant } from "./preference-finalize";
import { exportFitRms } from "./preference-finalize";
import { FIT_BANDS, FIT_METHODS, JOINT_FITTER, isJointMethod, type FitBands, type FitterMethod } from "./fitter-settings";

/** What a page can show before the rest is made: the closest fit at this band count, then the same with its louder version. */
export type EarlyFits = { bands: FitBands; show: (fits: FinalizedVariant[]) => void };

export async function collectEqCandidates(fitAutoEqAsync: typeof import("./autoeq-client").fitAutoEqAsync, raw: Point[], target: Point[], signal: AbortSignal, onProgress: (count: number) => void = () => {}, headphoneType?: HeadphoneMeasurement["type"], tuning = false, helpers: readonly (typeof fitAutoEqAsync)[] = [], methods: readonly FitterMethod[] = FIT_METHODS, sampleRate = 48000, bandLimits: readonly FitBands[] = FIT_BANDS, early?: EarlyFits) {
  const candidates: FinalizedVariant[] = [];
  const settings = methods.flatMap(method => bandLimits.map(bands => ({ method, bands })));
  const otherJointFits = bandLimits.filter(bands => bands !== JOINT_FITTER.bands).map(bands => ({ ...JOINT_FITTER, bands }));
  const requested = tuning ? [JOINT_FITTER, ...otherJointFits, ...settings] : settings;
  // Keep the original order for ties and exports, independent of completion time.
  const lanes = [fitAutoEqAsync, ...helpers];
  // The 30-band search takes longest, so the first helper starts it immediately. The 5- and 10-band searches share nothing
  // with the larger ones, so a second helper takes them. Louder starts from the same search as All-Band Fit, so each of its
  // fits runs where that search was made.
  const laneOf = (method: FitterMethod, bands: FitBands) => {
    if (!helpers.length || !isJointMethod(method)) return 0;
    if (bands === 30) return 1;
    return bands <= 10 && helpers.length > 1 ? 2 : 0;
  };
  // The early ones are made first. The results keep their own order.
  const isEarly = ({ method, bands }: Pick<FinalizedVariant, "method" | "bands">) => isJointMethod(method) && bands === early?.bands;
  const queue = [...requested.entries()].sort(([, a], [, b]) => Number(isEarly(b)) - Number(isEarly(a)));
  let completed = 0;
  const controller = new AbortController();
  const cancel = () => controller.abort();
  if (signal.aborted) cancel();
  else signal.addEventListener("abort", cancel, { once: true });
  try {
    await Promise.all(lanes.map(async (run, lane) => {
      for (const [index, { method, bands }] of queue) {
        if (lane !== laneOf(method, bands)) continue;
        if (controller.signal.aborted) throw new DOMException("EQ calculation cancelled.", "AbortError");
        try {
          const request = { raw, targets: [target], kind: "export" as const, method, bands,
            headphoneType: method === "peqdb-smoothed" || method === "peqdb-standard" ? headphoneType : undefined, sampleRate };
          const [fit] = await run(request, controller.signal).catch(error => {
            // Worker quotas should only cost speed, never one of the options.
            if (!lane || controller.signal.aborted) throw error;
            return fitAutoEqAsync(request, controller.signal);
          });
          if (controller.signal.aborted) throw new DOMException("EQ calculation cancelled.", "AbortError");
          candidates[index] = { ...fit, bands, method, priority: "close", rms: exportFitRms(raw, target, fit.filters, sampleRate) };
        } catch (error) {
          // Keep established export choices if Joint Fit isn't supported.
          if (!isJointMethod(method) || controller.signal.aborted) throw error;
        }
        if (candidates[index] && isEarly({ method, bands })) {
          const ready = candidates.filter(isEarly);
          if (ready.some(fit => fit.method === JOINT_FITTER.method)) early!.show(ready);
        }
        onProgress(++completed);
      }
    }));
    return candidates.filter(Boolean);
  } finally {
    signal.removeEventListener("abort", cancel);
    cancel();
  }
}
