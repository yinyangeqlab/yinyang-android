/** Louder, as the pages describe it. The fitting itself is in louder-fit.ts, which only the EQ worker loads. */

/** Below this the difference is not worth any accuracy, so Louder gives the All-Band Fit unchanged. */
export const LOUDER_GAIN_DB = .5;
export const LOUDER_MEANING = "holds back the EQ’s highest boosts, so its preamp turns your music down less. The strongest boosts fall short of the target.";
