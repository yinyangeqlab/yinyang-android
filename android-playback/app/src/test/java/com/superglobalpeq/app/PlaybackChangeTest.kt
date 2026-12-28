package com.superglobalpeq.app

import android.content.SharedPreferences
import com.superglobalpeq.app.dsp.EqLoudness
import com.superglobalpeq.app.dsp.FrequencyResponseCalculator
import com.superglobalpeq.app.dsp.PlaybackGain
import com.superglobalpeq.app.dsp.StereoPeqProcessor
import com.superglobalpeq.app.model.ActiveDspConfig
import com.superglobalpeq.app.model.EqPreset
import com.superglobalpeq.app.model.FilterType
import com.superglobalpeq.app.model.PeqBand
import com.superglobalpeq.app.model.PresetGain
import com.superglobalpeq.app.model.SwapPosition
import java.lang.reflect.Proxy
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackChangeTest {
    private val reference = PresetInput.parse("""
        Preamp: -4.0 dB
        Filter 1: ON PK Fc 105 Hz Gain 3.0 dB Q 0.7
        Filter 2: ON PK Fc 2800 Hz Gain -2.5 dB Q 1.4
        Filter 3: ON HSC Fc 10000 Hz Gain 1.5 dB Q 0.7
        Channel: R
        Preamp: -1.0 dB
        Filter 1: ON PK Fc 6000 Hz Gain -1.0 dB Q 3
    """.trimIndent(), "Reference EQ").preset

    private fun tone(frame: Int, hz: Double) = .3 * sin(2 * PI * hz * frame / 48000)

    /** The largest second difference: a smooth tone keeps it small, and a click does not. */
    private fun roughness(change: ActiveDspConfig, first: ActiveDspConfig): Pair<Double, Double> {
        val processor = StereoPeqProcessor()
        processor.updateConfig(first)
        val out = DoubleArray(24000) { frame ->
            if (frame == 12006) processor.updateConfig(change)
            processor.processStereoSampleDouble(tone(frame, 200.0), tone(frame, 200.0)).second
        }
        fun worst(range: IntRange) = range.maxOf { abs(out[it] - 2 * out[it - 1] + out[it - 2]) }
        return maxOf(worst(6000..12000), worst(18000..23999)) to worst(12001..17999)
    }

    @Test fun changingTheEqWhileMusicPlaysDoesNotClick() {
        val main = PresetPlaybackMode.MAIN.config(reference)
        val both = PresetPlaybackMode.BOTH.config(reference)
        val other = ActiveDspConfig(preset = EqPreset(name = "Bass", commonPreampDb = -14.0,
            commonBands = listOf(PeqBand(type = FilterType.LSC, frequencyHz = 90.0, gainDb = 12.0, q = .7))))
        for (change in listOf(main, other, both.copy(bypass = true))) {
            val (steady, changed) = roughness(change, both)
            assertTrue("steady $steady, changed $changed", changed < steady * 1.5)
        }
        val (steady, changed) = roughness(both, other.copy(bypass = true))
        assertTrue("steady $steady, changed $changed", changed < steady * 1.5)
    }

    /** Loud bass shows the shape of the fade itself, which a 200 Hz tone hides. */
    @Test fun changingAStrongBassEqDoesNotClick() {
        val bass = ActiveDspConfig(preset = EqPreset(name = "Sub", commonPreampDb = -12.0,
            commonBands = listOf(PeqBand(frequencyHz = 30.0, gainDb = 12.0, q = 5.0))))
        fun change(hard: Boolean, hz: Double): Double {
            val processor = StereoPeqProcessor().apply { updateConfig(bass) }
            val out = DoubleArray(72000) { frame ->
                if (frame == 48400) {
                    processor.updateConfig(bass.copy(bypass = true))
                    if (hard) processor.resetStates()
                }
                processor.processStereoSampleDouble(tone(frame, hz), tone(frame, hz)).first
            }
            return (48390..60000).maxOf { abs(out[it] - 2 * out[it - 1] + out[it - 2]) }
        }
        for (hz in listOf(20.0, 30.0, 45.0)) {
            val faded = change(false, hz)
            val hard = change(true, hz)
            assertTrue("$hz Hz: $faded of full scale", faded < 3e-5)
            assertTrue("$hz Hz: faded $faded, hard $hard", faded < hard / 300)
        }
    }

    @Test fun graphFactsAndSoundAgreeWhenTheChannelsAreSwapped() {
        for (position in SwapPosition.entries) {
            val swapped = reference.copy(channelSwap = true, swapPosition = position)
            val curves = FrequencyResponseCalculator.calculate(swapped)
            val point = curves.frequenciesHz.indices.minBy { abs(curves.frequenciesHz[it] - 1000) }
            val facts = PlaybackGain.forPlayback(swapped)
            assertEquals(facts.leftDb, curves.totalLeftDb[point].toDouble(), .05)
            assertEquals(facts.rightDb, curves.totalRightDb[point].toDouble(), .05)
            val processor = StereoPeqProcessor().apply { updateConfig(PresetPlaybackMode.BOTH.config(swapped)) }
            var left = 0.0
            var right = 0.0
            repeat(48000) { frame ->
                val out = processor.processStereoSampleDouble(tone(frame, 1000.0), tone(frame, 1000.0))
                if (frame >= 24000) { left = maxOf(left, abs(out.first)); right = maxOf(right, abs(out.second)) }
            }
            assertEquals(facts.leftDb, 20 * log10(left / .3), .05)
            assertEquals(facts.rightDb, 20 * log10(right / .3), .05)
        }
    }

    @Test fun aChangeArrivesCompletelyAndTheLatestOneWins() {
        val processor = StereoPeqProcessor()
        processor.updateConfig(ActiveDspConfig(preset = reference))
        repeat(100) { processor.processStereoSampleDouble(.1, .1) }
        processor.updateConfig(PresetPlaybackMode.MAIN.config(reference))
        repeat(100) { processor.processStereoSampleDouble(.1, .1) }
        val latest = PresetPlaybackMode.CHANNEL.config(reference)
        processor.updateConfig(latest)
        val fresh = StereoPeqProcessor().apply { updateConfig(latest) }
        var last = 0.0 to 0.0
        var expected = 0.0 to 0.0
        for (frame in 0 until 48000) {
            last = processor.processStereoSampleDouble(tone(frame, 700.0), tone(frame, 700.0))
            expected = fresh.processStereoSampleDouble(tone(frame, 700.0), tone(frame, 700.0))
        }
        assertEquals(expected.first, last.first, 1e-9)
        assertEquals(expected.second, last.second, 1e-9)
    }

    @Test fun flatPlaysAtTheLoudnessOfTheEqAndNeverLouderThanThePhone() {
        val flat = StereoPeqProcessor().apply { updateConfig(ActiveDspConfig(bypass = true, preset = reference)) }
        val (left, right) = flat.processStereoSampleDouble(.5, .5)
        assertEquals(left, right, 0.0)
        assertEquals(EqLoudness.flatDb(reference), 20 * log10(left / .5), 1e-9)
        // Preamp -4 dB with a little boost at both ends, and 1 dB less on the right.
        assertEquals(-4.3, EqLoudness.flatDb(reference), .5)
        val preampOnly = EqPreset(name = "Quiet", commonPreampDb = -6.0)
        assertEquals(-6.0, EqLoudness.changeDb(preampOnly), 1e-9)
        // 9 dB too loud, turned down by 11 dB to leave 2 dB of headroom. Flat follows it down.
        assertEquals(-2.0, EqLoudness.flatDb(EqPreset(name = "Loud", commonPreampDb = 3.0,
            gain = PresetGain(outputDb = 6.0))), 1e-9)
        val boosted = EqPreset(name = "Boost", commonBands = listOf(PeqBand(frequencyHz = 1000.0, gainDb = 9.0, q = .3)))
        assertTrue(EqLoudness.flatDb(boosted) <= 0)
        assertTrue(PlaybackGain.forPlayback(boosted).protectionDb < 0)
    }

    @Test fun aBadSampleDoesNotSilenceTheChannel() {
        val processor = StereoPeqProcessor().apply { updateConfig(ActiveDspConfig(preset = reference)) }
        processor.processStereoSampleDouble(Double.NaN, 0.0)
        val power = (0 until 4800).sumOf { processor.processStereoSampleDouble(tone(it, 500.0), 0.0).first.let { v -> v * v } }
        assertTrue(sqrt(power / 4800) > .05)
    }

    @Test fun filtersForOtherSpeakersAreLeftOut() {
        val result = PresetInput.parse("""
            Preamp: -2 dB
            Filter: ON PK Fc 100 Hz Gain 2 dB Q 1
            Channel: C
            Preamp: -9 dB
            Filter: ON PK Fc 200 Hz Gain 9 dB Q 1
            Channel: L C
            Filter: ON PK Fc 300 Hz Gain 1 dB Q 1
            Channel: L R
            Filter: ON PK Fc 400 Hz Gain 1 dB Q 1
            Filter 5: ON None
        """.trimIndent(), "Surround")
        assertEquals(-2.0, result.preset.commonPreampDb, 0.0)
        assertEquals(listOf(100.0, 400.0), result.preset.commonBands.map { it.frequencyHz })
        assertEquals(listOf(300.0), result.preset.leftBands.map { it.frequencyHz })
        assertEquals(3, result.warnings.size)
    }

    @Test fun readsThousandsSeparatorsCommaDecimalsAndMissingQ() {
        fun band(line: String) = PresetInput.parse(line, "x").preset.commonBands.single()
        assertEquals(10000.0, band("Filter 1: ON PK Fc 10,000 Hz Gain -3.0 dB Q 1.00").frequencyHz, 0.0)
        assertEquals(2800.0, band("Filter 1: ON PK Fc 2,800 Hz Gain -3 dB Q 1").frequencyHz, 0.0)
        assertEquals(20.125, band("Filter 1: ON PK Fc 20,125 Hz Gain -3,0 dB Q 1,00").frequencyHz, 0.0)
        assertEquals(105.5, band("Filter 1: ON PK Fc 105,5 Hz Gain -3,0 dB Q 1,00").frequencyHz, 0.0)
        assertEquals(30.0, band("Filter 1: ON NO Fc 60 Hz").q, 0.0)
        assertEquals(.7071, band("Filter 1: ON LP Fc 9000 Hz").q, 0.0)
    }

    @Test fun savingTheSameEqAgainSelectsTheFirstCopy() {
        val library = PresetLibrary(memoryPreferences())
        library.saveAndSelect(reference)
        library.saveAndSelect(EqPreset(name = "Other", commonPreampDb = -1.0))
        library.saveAndSelect(PresetInput.parse(PresetInput.export(reference), "Reference EQ").preset)
        assertEquals(2, library.load().size)
        assertEquals(reference.id, library.selected()?.id)
        library.saveAndSelect(reference.copy(id = "changed", rightPreampDb = -2.0))
        assertEquals(3, library.load().size)
        library.delete("changed")
        assertNull(library.selected())
    }

    @Test fun anAccountEqWithoutItsChannelMatchSaysSoAfterSaving() {
        val library = PresetLibrary(memoryPreferences())
        val main = PresetPlaybackMode.MAIN.config(reference).preset
        library.saveAndSelect(main)
        assertEquals(false, library.selected()?.matchLeftOut)
        // The same filters again, this time from an account EQ that has a Channel Match.
        library.saveAndSelect(main.copy(id = "account", matchLeftOut = true))
        assertEquals(1, library.load().size)
        assertEquals(true, library.selected()?.matchLeftOut)
        val copy = LibraryBackup.read(library.backup().encode().inputStream())
        assertTrue(copy.presets.single().matchLeftOut)
        assertEquals(main.id, copy.selectedId)
    }

    @Test fun numbersShowNoMoreThanTwoDecimals() {
        assertEquals("−2.5 dB", PresetText.setting(-2.5))
        assertEquals("−2.55 dB", PresetText.setting(-2.55))
        assertEquals("+3.0 dB", PresetText.setting(3.0))
        assertEquals("0.0 dB", PresetText.setting(-.001))
        assertEquals("Q 0.71", PresetText.q(.7071))
        assertEquals("Q 0.05", PresetText.q(.0512))
        assertEquals("10,000 Hz", PresetText.hz(10000.0))
    }

    private fun memoryPreferences(): SharedPreferences {
        val values = mutableMapOf<String, Any?>()
        val loader = SharedPreferences::class.java.classLoader
        val editor = Proxy.newProxyInstance(loader, arrayOf(SharedPreferences.Editor::class.java)) { self, method, args ->
            when (method.name) {
                "putString" -> { if (args[1] == null) values.remove(args[0]) else values[args[0] as String] = args[1]; self }
                "remove" -> { values.remove(args[0]); self }
                "commit" -> true
                else -> null
            }
        }
        return Proxy.newProxyInstance(loader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getAll" -> values.toMap()
                "getString" -> values[args[0]] ?: args[1]
                "edit" -> editor
                else -> null
            }
        } as SharedPreferences
    }
}
