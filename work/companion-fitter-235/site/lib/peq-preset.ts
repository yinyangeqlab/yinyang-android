export type PresetFilter = { type: "PK" | "LSC" | "HSC"; hz: number; gain: number; q: number };
export type ChannelMatchPreset = { channels: [{ preampDb: number; filters: PresetFilter[] }, { preampDb: number; filters: PresetFilter[] }] };

export const MIN_PRESET_Q = 0.01;
export const MAX_PRESET_Q = 20;

export function isPresetQ(value: unknown): value is number {
  return typeof value === "number" && Number.isFinite(value) && value >= MIN_PRESET_Q && value <= MAX_PRESET_Q;
}

export function peakingHalfGainEdges(hz: number, q: number, sampleRate = 48000): [number, number] {
  const center = Math.tan(Math.PI * hz / sampleRate);
  const ratio = (Math.hypot(2, 1 / q) + 1 / q) / 2;
  const toHz = (value: number) => Math.atan(value) * sampleRate / Math.PI;
  return [toHz(center / ratio), toHz(center * ratio)];
}

/** One line of an EQ text file. `q` is missing where the file leaves it out. */
export type EqLine = { line: number; text: string } & (
  | { kind: "type" } | { kind: "off" } | { kind: "other" }
  | { kind: "channel"; layout: "CH" | "Channel"; sides: (0 | 1)[] }
  | { kind: "preamp"; db: number }
  | { kind: "filter"; type: PresetFilter["type"]; hz: number; gain: number; q?: number });

const filterType = (name: string): PresetFilter["type"] => /^P/i.test(name) ? "PK" : /^L/i.test(name) ? "LSC" : "HSC";

/**
 * Reads a parametric EQ as Equalizer APO, Peace, Qudelix, PEQdB or REW writes it, without its comments and empty lines.
 * LS/HS without slope modifiers are center-frequency shelves (APO reference). Each importer keeps its own limits, and must
 * refuse an "other" line: it is a setting that cannot be reproduced here.
 */
export function readEqLines(text: string): EqLine[] {
  const number = "([-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+))";
  const preampLine = new RegExp(`^Preamp:\\s*${number}\\s*dB$`, "i");
  const filterLine = new RegExp(`^Filter(?:\\s+\\d+)?:\\s*ON\\s+(PK|PEQ|LS|LSC|HS|HSC)\\s+Fc\\s+${number}\\s*Hz\\s+Gain\\s+${number}\\s*dB(?:\\s+Q\\s+${number})?$`, "i");
  const rows: EqLine[] = [];
  let rewHeading = false;
  for (const [index, raw] of text.split(/\r?\n/).entries()) {
    const setting = raw.split("#")[0].trim(), at = { line: index + 1, text: setting };
    if (!setting) continue;
    // Between this line and its filters REW writes its version, the date, notes and the name of the measurement.
    if (!rows.length && !rewHeading && /^Filter Settings file$/i.test(setting)) { rewHeading = true; continue; }
    if (/^Filter\b/i.test(setting)) rewHeading = false;
    const ch = /^CH:\s*([01])$/i.exec(setting), channel = /^Channel:\s*(ALL|L|R|L\s+R|1|2|1\s+2)$/i.exec(setting);
    const preamp = preampLine.exec(setting), filter = filterLine.exec(setting);
    if (ch) rows.push({ ...at, kind: "channel", layout: "CH", sides: [ch[1] === "0" ? 0 : 1] });
    else if (channel) rows.push({ ...at, kind: "channel", layout: "Channel", sides: /^[L1]$/i.test(channel[1]) ? [0] : /^[R2]$/i.test(channel[1]) ? [1] : [0, 1] });
    else if (preamp) rows.push({ ...at, kind: "preamp", db: Number(preamp[1]) });
    else if (filter) rows.push({ ...at, kind: "filter", type: filterType(filter[1]), hz: Number(filter[2]), gain: Number(filter[3]), q: filter[4] === undefined ? undefined : Number(filter[4]) });
    else if (/^TYPE:\s*PEQ$/i.test(setting)) rows.push({ ...at, kind: "type" });
    else if (/^Filter(?:\s+\d+)?:\s*(?:OFF\b|ON\s+None$)/i.test(setting)) rows.push({ ...at, kind: "off" });
    // REW writes none of these there. Skipping one would change the sound without a word.
    else if (!rewHeading || /^(?:Preamp\b|(?:CH|Channel|GraphicEQ|Convolution|Include|Copy|Delay|Device|Stage|If|Eval)\s*:)/i.test(setting)) rows.push({ ...at, kind: "other" });
  }
  return rows;
}

export function parseChannelMatchPreset(text: string): ChannelMatchPreset {
  if (text.length > 200_000) throw new Error("Preset file exceeds 200 KB.");
  const rows = readEqLines(text), sections = rows.filter(row => row.kind === "channel");
  if (!sections.length || sections.some(row => row.sides.length !== 1)) {
    throw new Error("This is not a two-channel channel-match preset. Choose the Qudelix/PEQdB TXT with CH: 0 and CH: 1 sections; put frequency/level files in the Left and Right response fields.");
  }
  const channels: ChannelMatchPreset["channels"] = [{ preampDb: 0, filters: [] }, { preampDb: 0, filters: [] }];
  const seen = [false, false], preamps = [false, false];
  let channel = -1;
  for (const row of rows) {
    if (row.kind === "channel") { channel = row.sides[0]; seen[channel] = true; continue; }
    if (row.kind === "type") continue;
    if (channel < 0) throw new Error("The preset must begin with CH: 0 or CH: 1.");
    if (row.kind === "preamp") { channels[channel].preampDb += row.db; preamps[channel] = true; continue; }
    if (row.kind === "other") throw new Error(`Unsupported preset line: ${row.text.slice(0, 70)}. Choose a two-channel Qudelix/PEQdB PEQ export.`);
    if (row.kind === "off") continue;
    const { type, hz, gain, q } = row;
    if (hz < 20 || hz > 20000 || Math.abs(gain) > 40 || !isPresetQ(q)) throw new Error(`Each channel-match filter needs 20–20,000 Hz, −40 to +40 dB gain and Q ${MIN_PRESET_Q}–${MAX_PRESET_Q}.`);
    if (channels[channel].filters.length >= 32) throw new Error("Use at most 32 filters per channel.");
    channels[channel].filters.push({ type, hz, gain, q });
  }
  if (!seen.every(Boolean) || !preamps.every(Boolean)) throw new Error("The preset needs CH: 0 and CH: 1 sections, each with a preamp. A single-channel EQ or frequency-response export cannot be used as a channel-match preset.");
  if (channels.some(row => Math.abs(row.preampDb) > 40)) throw new Error("Preset preamp exceeds 40 dB.");
  // A Qudelix 5K Plus file holds the Main EQ filters its own bank had no room for in front of the match, the same on both sides.
  const [left, right] = channels.map(row => JSON.stringify(row.filters.find(filter => filter.gain)));
  if (rows[0].kind === "type" && left && left === right) throw new Error("This file also holds Main EQ filters. Export Channel Match only.");
  return { channels };
}

// RBJ/W3C Audio EQ Cookbook magnitude response for PK, low shelf and high shelf.
export function presetFilterResponse(hz: number, filter: PresetFilter, sampleRate: number) {
  const center = Math.min(filter.hz, sampleRate * .49);
  const omega = 2 * Math.PI * center / sampleRate, c = Math.cos(omega);
  const alpha = Math.sin(omega) / (2 * filter.q), A = 10 ** (filter.gain / 40), root = Math.sqrt(A);
  let b0: number, b1: number, b2: number, a0: number, a1: number, a2: number;
  if (filter.type === "PK") {
    b0 = 1 + alpha * A; b1 = -2 * c; b2 = 1 - alpha * A;
    a0 = 1 + alpha / A; a1 = -2 * c; a2 = 1 - alpha / A;
  } else if (filter.type === "LSC") {
    b0 = A * ((A + 1) - (A - 1) * c + 2 * root * alpha);
    b1 = 2 * A * ((A - 1) - (A + 1) * c);
    b2 = A * ((A + 1) - (A - 1) * c - 2 * root * alpha);
    a0 = (A + 1) + (A - 1) * c + 2 * root * alpha;
    a1 = -2 * ((A - 1) + (A + 1) * c);
    a2 = (A + 1) + (A - 1) * c - 2 * root * alpha;
  } else {
    b0 = A * ((A + 1) + (A - 1) * c + 2 * root * alpha);
    b1 = -2 * A * ((A - 1) + (A + 1) * c);
    b2 = A * ((A + 1) + (A - 1) * c - 2 * root * alpha);
    a0 = (A + 1) - (A - 1) * c + 2 * root * alpha;
    a1 = 2 * ((A - 1) - (A + 1) * c);
    a2 = (A + 1) - (A - 1) * c - 2 * root * alpha;
  }
  const w = 2 * Math.PI * Math.min(hz, sampleRate / 2) / sampleRate;
  const C = Math.cos(w), S = Math.sin(w), C2 = Math.cos(2 * w), S2 = Math.sin(2 * w);
  const nr = b0 + b1 * C + b2 * C2, ni = b1 * S + b2 * S2;
  const dr = a0 + a1 * C + a2 * C2, di = a1 * S + a2 * S2;
  return 10 * Math.log10(Math.max(1e-24, (nr * nr + ni * ni) / (dr * dr + di * di)));
}

export function presetResponse(hz: number, preset: ChannelMatchPreset, channel: 0 | 1, sampleRate: number) {
  const row = preset.channels[channel];
  return row.preampDb + row.filters.reduce((sum, filter) => sum + presetFilterResponse(hz, filter, sampleRate), 0);
}

/** Visible span where one tuning filter changes the response by at least minimumDb. */
export function tuningFilterEffectRange(filter: PresetFilter, fromHz: number, toHz: number, minimumDb: number, sampleRate: number): [number, number] | null {
  const upperHz = Math.min(toHz, sampleRate / 2);
  if (fromHz >= upperHz || Math.abs(filter.gain) < minimumDb) return null;
  const changesResponse = (hz: number) => Math.abs(presetFilterResponse(hz, filter, sampleRate)) >= minimumDb;
  // Tuning shelves cap Q at the smooth, monotonic shelf limit.
  const strongestHz = filter.type === "LSC" ? fromHz : filter.type === "HSC" ? upperHz
    : Math.max(fromHz, Math.min(upperHz, filter.hz, sampleRate * .49));
  if (!changesResponse(strongestHz)) return null;
  function edge(boundaryHz: number) {
    if (changesResponse(boundaryHz)) return boundaryHz;
    let outside = boundaryHz;
    let inside = strongestHz;
    for (let step = 0; step < 24; step++) {
      const midpoint = Math.sqrt(outside * inside);
      if (changesResponse(midpoint)) inside = midpoint;
      else outside = midpoint;
    }
    return inside;
  }
  return [edge(fromHz), edge(upperHz)];
}
