package com.superglobalpeq.app

import com.superglobalpeq.app.dsp.EqualizerApoParser
import com.superglobalpeq.app.dsp.BiquadCoefficients
import com.superglobalpeq.app.dsp.StereoPeqProcessor
import com.superglobalpeq.app.dsp.PlaybackGain
import com.superglobalpeq.app.model.ActiveDspConfig
import com.superglobalpeq.app.model.EqPresetBaseline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

class PairedPresetTest {
    @Test fun classifiesMainChannelAndPairedExports() {
        val main = "Preamp: -2 dB\nFilter 1: ON PK Fc 1000 Hz Gain 1 dB Q 1"
        val channel = "Channel: L\nPreamp: -1 dB\nChannel: R\nPreamp: 0 dB"
        assertEquals(PresetKind.MAIN, PresetKind.of(PresetInput.parse(main, "Main").preset))
        assertEquals(PresetKind.CHANNEL, PresetKind.of(PresetInput.parse(channel, "Channel").preset))
        assertEquals(PresetKind.PAIRED, PresetKind.of(PresetInput.parse("$main\n$channel", "Pair").preset))
    }

    @Test fun preservesFilterSettingsAcrossTheCompanionRange() {
        val imported = PresetInput.parse(
            """
            Preamp: -40 dB
            Filter 1: ON PK Fc 1000 Hz Gain 35 dB Q 0.009765625
            Channel: L
            Filter 1: ON LSC Fc 22000 Hz Gain -35 dB Q 63
            """.trimIndent(),
            "Full filter range"
        )
        val common = imported.preset.commonBands.single()
        val left = imported.preset.leftBands.single()
        assertEquals(35.0, common.gainDb, 0.0)
        assertEquals(0.009765625, common.q, 0.0)
        assertEquals(-35.0, left.gainDb, 0.0)
        assertEquals(63.0, left.q, 0.0)
        assertTrue(BiquadCoefficients.fromBand(common).magnitudeDbAt(2000.0, 48000.0) > 34.0)
        assertThrows(IllegalArgumentException::class.java) {
            PresetInput.parse("Filter 1: ON PK Fc 1000 Hz Gain 0 dB Q 64", "Out of range")
        }
    }

    @Test fun rejectsUnsupportedInputAndBoundsSharedNames() {
        assertEquals("From YYEQ5K", PresetInput.title("From\u202e YYEQ5K\n"))
        assertThrows(IllegalArgumentException::class.java) {
            PresetInput.parse("Include: /other.txt", "Unsupported")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PresetInput.parse("Preamp: 100 dB", "Excessive gain")
        }
        assertThrows(IOException::class.java) {
            PresetInput.read(ByteArray(PresetInput.LIMIT + 1).inputStream())
        }
    }

    @Test fun commonAndEarSectionsDriveIndependentOutput() {
        val imported = EqualizerApoParser.parse(
            """
            Preamp: -6 dB
            Filter 1: ON PK Fc 1000 Hz Gain 0 dB Q 1

            Channel: L
            Preamp: -6 dB
            Filter 1: ON PK Fc 700 Hz Gain 0 dB Q 1

            Channel: R
            Preamp: 0 dB
            Filter 1: ON PK Fc 1300 Hz Gain 0 dB Q 1
            """.trimIndent(),
            "Paired fixture"
        )
        assertTrue(imported.warnings.isEmpty())
        val preset = imported.preset
        assertEquals(1000.0, preset.commonBands.single().frequencyHz, 0.0)
        assertEquals(700.0, preset.leftBands.single().frequencyHz, 0.0)
        assertEquals(1300.0, preset.rightBands.single().frequencyHz, 0.0)
        val processor = StereoPeqProcessor()
        processor.updateConfig(ActiveDspConfig(preset = preset))
        var samples = ShortArray(0)
        repeat(20) {
            samples = ShortArray(960) { 8000 }
            processor.processInterleavedPcm16(samples, samples.size)
        }
        assertEquals(2010.0, samples[958].toDouble(), 12.0)
        assertEquals(4010.0, samples[959].toDouble(), 12.0)
    }

    @Test fun exportRoundTripsFilterPrecisionChannelSectionsAndSwap() {
        val source = PresetInput.parse(
            """
            # Quve-ChannelSwap: true
            # Quve-SwapPosition: AFTER_INDEPENDENT_EQ
            Preamp: -1.234 dB
            Filter 1: ON PK Fc 1000.125 Hz Gain 1.2345 dB Q 0.009765625
            Channel: L
            Filter 1: OFF PK Fc 99.5 Hz Gain -4.1234 dB Q 0.7071067811865476
            Channel: R
            Preamp: -2.375 dB
            """.trimIndent(), "Precise paired preset"
        ).preset
        val imported = PresetInput.parse(EqualizerApoParser.export(source), "Reimported")
        assertTrue(imported.warnings.isEmpty())
        val baseline = EqPresetBaseline.fromPreset(source)
        assertEquals(baseline, EqPresetBaseline.fromPreset(imported.preset).copy(
            commonBands = imported.preset.commonBands.mapIndexed { index, band ->
                band.copy(id = baseline.commonBands[index].id)
            },
            leftBands = imported.preset.leftBands.mapIndexed { index, band ->
                band.copy(id = baseline.leftBands[index].id)
            },
        ))
    }

    @Test fun pairedPlaybackCanApplyEitherSectionOrBothWithoutChangingThePreset() {
        val source = PresetInput.parse(
            """
            Preamp: -4 dB
            Filter 1: ON PK Fc 1000 Hz Gain 1 dB Q 1
            Channel: L
            Preamp: -2 dB
            Filter 1: ON PK Fc 100 Hz Gain 1 dB Q 1
            Channel: R
            Preamp: -1 dB
            """.trimIndent(), "Paired"
        ).preset
        val main = PresetPlaybackMode.MAIN.config(source).preset
        val channel = PresetPlaybackMode.CHANNEL.config(source).preset
        assertEquals(PresetKind.MAIN, PresetKind.of(main))
        assertEquals(PresetKind.CHANNEL, PresetKind.of(channel))
        assertEquals(source.commonBands, main.commonBands)
        assertEquals(source.commonPreampDb, main.commonPreampDb, 0.0)
        assertEquals(source.leftBands, channel.leftBands)
        assertEquals(source.leftPreampDb, channel.leftPreampDb, 0.0)
        assertEquals(source.rightPreampDb, channel.rightPreampDb, 0.0)
        assertEquals(source, PresetPlaybackMode.BOTH.config(source).preset)
        assertEquals(PresetPlaybackMode.MAIN, PresetPlaybackMode.forPreset(main, PresetPlaybackMode.BOTH))
        assertEquals(PresetPlaybackMode.CHANNEL, PresetPlaybackMode.forPreset(channel, PresetPlaybackMode.MAIN))
        assertEquals(PresetKind.CHANNEL, PresetKind.of(
            PresetInput.parse(EqualizerApoParser.export(channel), "Channel Match only").preset
        ))
    }

    @Test fun websiteGainsPlayExactlyOnceAndGeneratedGainFollowsPlaybackMode() {
        val source = """
            Channel: L R
            Preamp: -7 dB
            Filter 1: ON PK Fc 1000 Hz Gain 4 dB Q 1

            Channel: L
            Preamp: -2 dB
            Filter 2: ON PK Fc 1000 Hz Gain -3 dB Q 1

            Channel: R
            Preamp: -3 dB
            Filter 3: ON PK Fc 1000 Hz Gain 2 dB Q 1
        """.trimIndent()
        val website = PresetInput.parse(source, "Website").preset
        assertEquals(0.0, website.gain.outputDb, 0.0)
        val generated = PresetInput.parse(
            "# YinYang-Output-Gain: 2 main\n# YinYang-Section-Gains: 1 0.5\n" +
                source.replace("Preamp: -7 dB", "Preamp: -5 dB"), "Phone export"
        ).preset
        assertEquals(website.commonPreampDb, generated.commonPreampDb, 0.0)
        assertEquals(website.leftPreampDb, generated.leftPreampDb, 0.0)
        assertEquals(website.rightPreampDb, generated.rightPreampDb, 0.0)
        val exported = PresetInput.export(generated)
        assertEquals(generated.gain, PresetInput.parse(exported, "Round trip").preset.gain)
        val plain = PresetInput.parse(exported.lineSequence().filterNot { it.startsWith("#") }.joinToString("\n"), "APO").preset
        assertEquals(0.0, plain.gain.outputDb, 0.0)
        assertEquals(PlaybackGain.estimate(generated).leftDb, PlaybackGain.estimate(plain).leftDb, 1e-12)
        assertEquals(PlaybackGain.estimate(generated).rightDb, PlaybackGain.estimate(plain).rightDb, 1e-12)
        assertEquals(1.0, PresetPlaybackMode.MAIN.config(generated).preset.gain.outputDb, 0.0)
        assertEquals(0.5, PresetPlaybackMode.CHANNEL.config(generated).preset.gain.outputDb, 0.0)
        assertEquals(2.0, PresetPlaybackMode.BOTH.config(generated).preset.gain.outputDb, 0.0)
        for ((input, expected) in listOf(website to Pair(-8.0, -4.0), generated to Pair(-6.0, -2.0))) {
            val gain = PlaybackGain.estimate(input)
            assertEquals(expected.first, gain.leftDb, 1e-8)
            assertEquals(expected.second, gain.rightDb, 1e-8)
            val processor = StereoPeqProcessor()
            processor.updateConfig(PresetPlaybackMode.BOTH.config(input))
            val samples = ShortArray(48000 * 2) { i ->
                (12000 * kotlin.math.sin((i / 2) * 2 * Math.PI / 48)).toInt().toShort()
            }
            processor.processInterleavedPcm16(samples, samples.size)
            for (ear in 0..1) {
                val peak = (samples.size - 96 + ear until samples.size step 2).maxOf { samples[it].toInt() }
                val db = 20 * kotlin.math.log10(peak / 12000.0)
                assertEquals(if (ear == 0) gain.leftDb else gain.rightDb, db, .004)
            }
        }
    }

    @Test fun exportFilenameKeepsOneExtensionAndRemovesPathSeparators() {
        assertEquals("Fit-Left.txt", PresetInput.exportFilename("Fit/Left.TXT"))
        assertEquals("Phone EQ preset.txt", PresetInput.exportFilename("..."))
    }

    @Test fun protectsPlaybackWhenAnImportedPairOnlyHasHeadroomTogether() {
        val imported = PresetInput.parse(
            """
            Channel: L R
            Preamp: -4 dB
            Filter 1: ON PK Fc 1000 Hz Gain 9 dB Q 1
            Channel: L
            Preamp: -8 dB
            Channel: R
            Preamp: -9 dB
            """.trimIndent(), "Paired APO export"
        ).preset
        val main = PresetPlaybackMode.MAIN.config(imported)
        val raw = PlaybackGain.estimate(main.preset)
        assertEquals(-5.0, raw.headroomDb, 1e-8)
        val protected = PlaybackGain.forPlayback(main.preset)
        assertEquals(-7.0, protected.protectionDb, 1e-8)
        assertEquals(2.0, protected.headroomDb, 1e-8)
        val paired = PresetPlaybackMode.BOTH.config(imported)
        assertEquals(PlaybackGain.estimate(paired.preset), PlaybackGain.forPlayback(paired.preset))
        val match = PresetPlaybackMode.CHANNEL.config(imported)
        assertEquals(PlaybackGain.estimate(match.preset), PlaybackGain.forPlayback(match.preset))
        val processor = StereoPeqProcessor()
        processor.updateConfig(main)
        val amplitude = 32760
        val samples = ShortArray(4800 * 2) { i -> (amplitude * sin((i / 2) * 2 * Math.PI / 48)).toInt().toShort() }
        processor.processInterleavedPcm16(samples, samples.size)
        for (ear in 0..1) {
            val peak = (samples.size - 96 + ear until samples.size step 2).maxOf { abs(samples[it].toInt()) }
            assertEquals(protected.leftDb, 20 * log10(peak / amplitude.toDouble()), .004)
        }
    }
}
