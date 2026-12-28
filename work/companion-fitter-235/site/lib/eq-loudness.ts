/** How much louder or quieter an EQ makes music, so EQs can be compared by what is heard instead of by their preamps. */
import type { PeqFilter } from "./autoeq";
import { automaticChannelCorrection, type ChannelMatch } from "./channel-balance";
import { filterResponse } from "./eq-response";
import { MUSIC_SPECTRUM } from "./music-spectrum";
import { loudnessChange } from "./passage-loudness";
import { presetResponse } from "./peq-preset";

/** Said wherever the number needs explaining. */
export const LOUDNESS_MEANING = "is how much louder or quieter an EQ makes typical music, preamp included. It’s an estimate: a song with more or less bass can differ by about 1 dB, sometimes more.";
export const LOUDNESS_NOTE = `Loudness change ${LOUDNESS_MEANING}`;
export type LoudnessStage = { preampDb: number; filters: readonly PeqFilter[] };
/** Left and right, in dB. */
export type EarLoudness = readonly [left: number, right: number];

const change = (gainAt: (hz: number) => number) => loudnessChange(MUSIC_SPECTRUM, MUSIC_SPECTRUM.map(([hz]) => gainAt(hz)));

/** The loudness change through one or more stages in a row, in dB, for typical music. */
export function eqLoudness(stages: readonly LoudnessStage[], rate = 48000) {
  return stages.reduce((sum, stage) => sum + stage.preampDb, 0) + change(filterResponse(stages.flatMap(stage => [...stage.filters]), rate));
}

/** What Channel Match changes in one ear at a frequency, in dB, over the range playback corrects. */
export function channelMatchGain(match: ChannelMatch, ear: 0 | 1, rate = 48000): ((hz: number) => number) | null {
  const { channelMatchPreset: preset, leftPoints: left, rightPoints: right, leftLevelDb = 0, rightLevelDb = 0 } = match;
  const gain = match.channelMatchMode === "custom" && preset ? (hz: number) => presetResponse(hz, preset, ear, rate)
    : left?.length && right?.length ? (hz: number) => (ear ? -1 : 1) * automaticChannelCorrection(hz, left, right, leftLevelDb, rightLevelDb) : null;
  return gain && (hz => hz < 20 || hz > 20000 ? 0 : gain(hz));
}
const LEVEL_GRID = Array.from({ length: 481 }, (_, i) => Math.min(20000, 20 * 1000 ** (i / 480)));

/** A saved EQ on its own, and with its Channel Match when it has one. Nothing when its filters can't run at its rate. */
export function savedEqLoudness({ filters, preamp, sampleRate = 48000, channelMatch }: { filters: readonly PeqFilter[]; preamp: number; sampleRate?: number; channelMatch?: ChannelMatch }): { main: number; ears?: EarLoudness } | null {
  try {
    const gainAt = filterResponse([...filters], sampleRate), main = preamp + change(gainAt);
    const [left, right] = channelMatch ? [channelMatchGain(channelMatch, 0, sampleRate), channelMatchGain(channelMatch, 1, sampleRate)] : [];
    if (!left || !right) return { main };
    // Playback turns both ears down by the largest boost the match makes, so it can't clip.
    const room = Math.max(0, ...LEVEL_GRID.filter(hz => hz < sampleRate / 2).flatMap(hz => [left(hz), right(hz)]));
    const ear = (match: (hz: number) => number) => preamp - room + change(hz => gainAt(hz) + match(hz));
    return { main, ears: [ear(left), ear(right)] };
  } catch { return null; }
}

/** Left and right as one figure. The loudness standard adds the power of both ears, so the louder ear counts for more. */
export const bothEars = ([left, right]: EarLoudness) => 10 * Math.log10((10 ** (left / 10) + 10 ** (right / 10)) / 2);

/** A level change as every page shows it: one decimal, a real minus sign, and a plus when it gets louder. A line never breaks inside it. */
export function signedDb(db: number) {
  const size = Math.abs(db).toFixed(1);
  return `${size === "0.0" ? "" : db < 0 ? "−" : "+"}${size}\u00a0dB`;
}
/** One figure when both ears read the same, otherwise one for each. */
export function loudnessText([left, right]: EarLoudness) {
  return signedDb(left) === signedDb(right) ? signedDb(left) : `L\u00a0${signedDb(left)} · R\u00a0${signedDb(right)}`;
}
