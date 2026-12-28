package com.superglobalpeq.app

import com.superglobalpeq.app.PlaybackDecisions.Outcome
import com.superglobalpeq.app.dsp.EqLoudness
import com.superglobalpeq.app.dsp.StereoPeqProcessor
import com.superglobalpeq.app.model.ActiveDspConfig
import kotlin.math.log10
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSessionTest {
    private val preset = PresetInput.parse("""
        Preamp: -4.0 dB
        Filter 1: ON PK Fc 105 Hz Gain 3.0 dB Q 0.7
        Channel: R
        Preamp: -6.0 dB
    """.trimIndent(), "Reference EQ").preset
    private fun session(mode: PresetPlaybackMode, name: String = preset.name, id: String = preset.id) =
        PlaybackSession(mode.config(preset).toJsonString(), name, id, mode)
    private val both = session(PresetPlaybackMode.BOTH)
    private val other = session(PresetPlaybackMode.MAIN, "Other EQ", "other")

    private fun PlaybackDecisions.send() = checkNotNull(attempt())
    private fun PlaybackDecisions.confirm(attempt: PlaybackDecisions.Attempt = send()) = answered(attempt, true, true, null)
    private fun playing(session: PlaybackSession = both) =
        PlaybackDecisions().apply { play(session); assertEquals(Outcome.Playing(session), confirm()) }

    /** What the screen does when the listener taps a section. */
    private fun PlaybackDecisions.choose(mode: PresetPlaybackMode) =
        status.section(preset.id, mode) { mode.config(preset).toJsonString() }?.also(::play)

    @Test fun aSectionChosenDuringFlatIsTheOneThatPlaysAfterwards() {
        val decisions = playing()
        assertTrue(decisions.listen(flat = true))
        decisions.confirm()
        assertTrue(decisions.status.flat)

        val chosen = checkNotNull(decisions.choose(PresetPlaybackMode.MAIN))
        val attempt = decisions.send()
        assertSame(chosen, attempt.session)
        val sent = ActiveDspConfig.fromJsonString(attempt.session.settings())
        assertTrue("Flat goes on", sent.bypass)
        val flat = StereoPeqProcessor().apply { updateConfig(sent) }.processStereoSampleDouble(.5, .5).first
        val main = PresetPlaybackMode.MAIN.config(preset).preset
        assertEquals("Flat has the loudness of the new section", EqLoudness.flatDb(main), 20 * log10(flat / .5), 1e-9)
        assertTrue(EqLoudness.flatDb(main) - EqLoudness.flatDb(preset) > 1)
        decisions.confirm(attempt)
        assertEquals(PresetPlaybackMode.MAIN, decisions.status.activeMode)

        assertTrue(decisions.listen(flat = false))
        val back = decisions.send()
        val heard = ActiveDspConfig.fromJsonString(back.session.settings())
        assertFalse(heard.bypass)
        assertTrue("The Channel Match of the old section is gone", heard.preset.rightPreampDb == 0.0)
        decisions.confirm(back)
        assertEquals("Playing · Reference EQ · Main EQ", decisions.status.message)
    }

    @Test fun aSectionChosenWhileTheLastChangeIsOnItsWayIsNotLost() {
        val decisions = playing()
        decisions.listen(flat = true)
        val flat = decisions.send()
        decisions.choose(PresetPlaybackMode.CHANNEL)
        val section = decisions.send()
        assertEquals(Outcome.Superseded, decisions.confirm(flat))
        assertTrue(decisions.status.busy)
        decisions.confirm(section)
        assertTrue(decisions.status.flat)
        assertEquals(PresetPlaybackMode.CHANNEL, decisions.status.activeMode)
        assertNull("Choosing it again changes nothing", decisions.choose(PresetPlaybackMode.CHANNEL))
        assertNull("Another preset is only played on request", decisions.status.section("other", PresetPlaybackMode.MAIN) { "" })
        assertNull(PlaybackDecisions().choose(PresetPlaybackMode.MAIN))
    }

    @Test fun aFailedSwitchKeepsTheEarlierSoundAndSaysSo() {
        val decisions = playing()
        decisions.play(other)
        assertEquals("The earlier EQ is heard until the new one is confirmed", preset.id, decisions.status.activePresetId)
        assertEquals(Outcome.Kept(both), decisions.answered(decisions.send(), false, true, "Bad filter"))
        assertEquals("Could not play Other EQ. Reference EQ is still on.", decisions.status.message)
        assertEquals(both, decisions.status.active)
        assertFalse(decisions.status.busy)

        decisions.listen(flat = true)
        assertEquals("EQ and Flat work on the EQ that is still on", preset.id, decisions.send().session.presetId)
        decisions.confirm()
        decisions.play(other)
        decisions.answered(decisions.send(), false, true, null)
        assertEquals("Could not play Other EQ. Flat is still on.", decisions.status.message)

        decisions.choose(PresetPlaybackMode.MAIN)
        decisions.answered(decisions.send(), false, true, null)
        assertEquals("Could not switch. The earlier sound is still on.", decisions.status.message)
    }

    @Test fun aFailureNamesTheEqTheHelperReallyHas() {
        val decisions = playing()
        decisions.play(other)
        val first = decisions.send()
        decisions.play(session(PresetPlaybackMode.MAIN, "Third EQ", "third"))
        val second = decisions.send()
        // The helper took the first switch although the listener had already asked for another one.
        assertEquals(Outcome.Superseded, decisions.confirm(first))
        assertEquals(Outcome.Kept(other), decisions.answered(second, false, true, null))
        assertEquals("Could not play Third EQ. Other EQ is still on.", decisions.status.message)
    }

    @Test fun aFailureWithoutSoundEndsPlayback() {
        val starting = PlaybackDecisions().apply { play(both) }
        assertEquals(Outcome.Ended("Audio routing could not start. No route."),
            starting.answered(starting.send(), false, false, "No route."))
        val decisions = playing()
        decisions.play(other)
        assertEquals(Outcome.Ended("Audio routing could not start on this device."),
            decisions.answered(decisions.send(), false, false, null))
    }

    @Test fun nothingThatArrivesAfterStopBringsTheEqBack() {
        val decisions = playing()
        decisions.play(other)
        val late = decisions.send()
        assertTrue(decisions.stop())
        assertFalse("A second Stop does not start over", decisions.stop())
        assertEquals("Stopping PhoneEQ…", decisions.status.message)
        assertEquals(Outcome.Superseded, decisions.confirm(late))
        assertFalse(decisions.isLatest(late))
        assertFalse(decisions.play(both))
        assertFalse(decisions.listen(flat = true))
        assertNull(decisions.attempt())
        assertFalse(decisions.status.running)

        assertTrue(decisions.stopped(PlaybackDecisions.OFF, confirmed = true))
        assertEquals(PlaybackStatus(PlaybackDecisions.OFF), decisions.status)
        assertFalse(decisions.status.explains)
    }

    @Test fun aStopThatIsConfirmedTooLateStaysUnconfirmed() {
        val decisions = playing()
        decisions.stop()
        assertTrue(decisions.stopped(PlaybackDecisions.OFF, confirmed = false))
        assertFalse(decisions.stopped(PlaybackDecisions.OFF, confirmed = true))
        assertEquals(PlaybackDecisions.UNCONFIRMED, decisions.status.message)
        assertTrue(decisions.status.explains)
    }

    @Test fun theReasonIsKeptWhenAndroidEndsPhoneEq() {
        val off = PlaybackStatus(PlaybackDecisions.OFF)
        val note = checkNotNull(PlaybackDecisions.interruption(off, "Reference EQ"))
        assertEquals("PhoneEQ was closed while playing Reference EQ. The EQ is off.", note.message)
        assertTrue(note.explains)
        assertNull("It was off", PlaybackDecisions.interruption(off, null))
        assertNull("It is on", PlaybackDecisions.interruption(playing().status, "Reference EQ"))
        assertNull("The reason is already shown", PlaybackDecisions.interruption(note, "Reference EQ"))

        val ended = playing().apply { abandoned() }
        assertEquals("Android stopped PhoneEQ. The EQ is off.", ended.status.message)
        assertFalse(ended.play(both))
    }

    @Test fun losingTheHeadphonesInUsePausesMedia() {
        val headphones = 4
        val bluetooth = 8
        val speaker = 2
        val private = setOf(headphones, bluetooth)
        assertTrue(PlaybackDecisions.lostPrivateOutput(headphones, private, setOf(speaker, bluetooth)))
        assertFalse("Still connected", PlaybackDecisions.lostPrivateOutput(headphones, private, setOf(speaker, headphones)))
        assertFalse("Not in use", PlaybackDecisions.lostPrivateOutput(speaker, private, emptySet()))
        assertFalse("Not known yet", PlaybackDecisions.lostPrivateOutput(-1, private, setOf(speaker)))
    }
}
