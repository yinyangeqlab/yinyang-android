package com.superglobalpeq.app

import com.superglobalpeq.app.model.ActiveDspConfig
import com.superglobalpeq.app.model.EqPreset
import com.superglobalpeq.app.model.PresetGain

internal enum class PresetPlaybackMode(val label: String, val short: String = label) {
    MAIN("Main EQ"),
    CHANNEL("Channel Match"),
    BOTH("Main EQ + Channel Match", "Both");

    fun config(preset: EqPreset): ActiveDspConfig {
        val paired = PresetKind.of(preset) == PresetKind.PAIRED
        val playback = when (this) {
            MAIN -> preset.copy(
                leftPreampDb = 0.0, leftBands = emptyList(),
                rightPreampDb = 0.0, rightBands = emptyList(),
                gain = PresetGain(if (paired) preset.gain.mainOnlyDb ?: preset.gain.outputDb else preset.gain.outputDb),
            )
            CHANNEL -> preset.copy(commonPreampDb = 0.0, commonBands = emptyList(),
                gain = PresetGain(if (paired) preset.gain.matchOnlyDb ?: preset.gain.outputDb else preset.gain.outputDb))
            BOTH -> preset
        }
        return ActiveDspConfig(channelSwap = playback.channelSwap, swapPosition = playback.swapPosition, preset = playback)
    }

    companion object {
        fun forPreset(preset: EqPreset, pairedMode: PresetPlaybackMode): PresetPlaybackMode =
            when (PresetKind.of(preset)) {
                PresetKind.MAIN -> MAIN
                PresetKind.CHANNEL -> CHANNEL
                PresetKind.PAIRED -> pairedMode
            }
    }
}
