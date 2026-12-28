import type { Point } from "./curves";
import type { HeadphoneMeasurement } from "./measurement";
import { presetResponse } from "./peq-preset";

// A measured magnitude response has no acoustic phase information. The matched
// response is therefore checked against the measured magnitude model only.
const LENGTH = 8192;
/** The match impulse is centered, so it delays the sound by half its length. */
export const CHANNEL_MATCH_DELAY_FRAMES = LENGTH / 2;
export type ChannelMatch = Pick<HeadphoneMeasurement, "leftPoints" | "rightPoints" | "leftLevelDb" | "rightLevelDb" | "channelMatchMode" | "channelMatchPreset">;

/** The first point at or above `hz`. A caller whose frequencies only rise goes on `from` the last one. */
function pointAbove(points: Point[], hz: number, from = 1) {
  let i = from;
  while (i < points.length && !(hz <= points[i][0])) i++;
  return i;
}

export function at(points: Point[], hz: number, i = pointAbove(points, hz)) {
  if (hz <= points[0][0]) return points[0][1];
  if (i >= points.length) return points[points.length - 1][1];
  const [x0, y0] = points[i - 1], [x1, y1] = points[i];
  return y0 + (y1 - y0) * Math.log(hz / x0) / Math.log(x1 / x0);
}

export function automaticChannelCorrection(hz: number, left: Point[], right: Point[], leftLevelDb: number, rightLevelDb: number, leftPoint?: number, rightPoint?: number) {
  return ((at(right, hz, rightPoint) + rightLevelDb) - (at(left, hz, leftPoint) + leftLevelDb)) / 2;
}

export function averageChannels(left: Point[], right: Point[]): Point[] {
  return Array.from({ length: 121 }, (_, i) => {
    const hz = 20 * 1000 ** (i / 120);
    return [hz, (at(left, hz) + at(right, hz)) / 2];
  });
}

function inverseFft(real: Float64Array, imag: Float64Array) {
  const n = real.length;
  for (let i = 1, j = 0; i < n; i++) {
    let bit = n >> 1;
    for (; j & bit; bit >>= 1) j ^= bit;
    j ^= bit;
    if (i < j) { [real[i], real[j]] = [real[j], real[i]]; [imag[i], imag[j]] = [imag[j], imag[i]]; }
  }
  for (let size = 2; size <= n; size *= 2) {
    const angle = 2 * Math.PI / size;
    for (let base = 0; base < n; base += size) for (let j = 0; j < size / 2; j++) {
      const cosine = Math.cos(angle * j), sine = Math.sin(angle * j);
      const even = base + j, odd = even + size / 2;
      const tr = real[odd] * cosine - imag[odd] * sine;
      const ti = real[odd] * sine + imag[odd] * cosine;
      real[odd] = real[even] - tr; imag[odd] = imag[even] - ti;
      real[even] += tr; imag[even] += ti;
    }
  }
  for (let i = 0; i < n; i++) { real[i] /= n; imag[i] /= n; }
}

export function channelBalance(measurement: ChannelMatch | undefined, sampleRate: number, customAllowed = true) {
  const left = measurement?.leftPoints, right = measurement?.rightPoints;
  const supplied = customAllowed && measurement?.channelMatchMode === "custom" && measurement.channelMatchPreset;
  if ((!left?.length || !right?.length) && !supplied) return null;
  const levels = [measurement?.leftLevelDb ?? 0, measurement?.rightLevelDb ?? 0];
  let leftPoint = 1, rightPoint = 1;
  function correction(channel: number, hz: number) {
    if (supplied) return presetResponse(hz, supplied, channel as 0 | 1, sampleRate);
    leftPoint = pointAbove(left!, hz, leftPoint); rightPoint = pointAbove(right!, hz, rightPoint);
    return (channel === 0 ? 1 : -1) * automaticChannelCorrection(hz, left!, right!, levels[0], levels[1], leftPoint, rightPoint);
  }
  const impulses: [Float32Array, Float32Array] = [new Float32Array(LENGTH), new Float32Array(LENGTH)];
  let maxBoostDb = 0;
  for (let channel = 0; channel < 2; channel++) {
    const real = new Float64Array(LENGTH), imag = new Float64Array(LENGTH);
    leftPoint = rightPoint = 1;
    for (let bin = 0; bin <= LENGTH / 2; bin++) {
      const hz = bin * sampleRate / LENGTH;
      const db = hz < 20 || hz > 20000 ? 0 : correction(channel, hz);
      maxBoostDb = Math.max(maxBoostDb, db);
      real[bin] = 10 ** (Math.max(-40, Math.min(40, db)) / 20);
      if (bin > 0 && bin < LENGTH / 2) real[LENGTH - bin] = real[bin];
    }
    inverseFft(real, imag);
    for (let i = 0; i < LENGTH; i++) {
      const source = (i + LENGTH / 2) % LENGTH;
      const window = .5 - .5 * Math.cos(2 * Math.PI * i / (LENGTH - 1));
      impulses[channel][i] = real[source] * window;
    }
  }
  return { impulses, maxBoostDb, supplied: !!supplied };
}
