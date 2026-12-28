package com.yinyangeq.qudelixprobe;

import java.io.IOException;
import java.net.ProtocolException;
import java.util.Arrays;

/** Tracks the saved selection, confirmed working copy and any incomplete hardware transaction. */
final class PeqSession {
    interface Journal {
        void persist(PeqSession session) throws IOException;
    }
    final int group, originalSelector;
    final Peq original;
    Peq confirmed, pending;
    int saveTarget = -1;
    String newSlotName, previousSlotName;
    PeqSession(int group, int selector, Peq original) {
        this.group = group;
        originalSelector = selector;
        this.original = original.copy();
        confirmed = original.copy();
    }
    static Peq block(EqSnapshot s, int g) {
        return new Peq(g, g == 0 ? s.usr : s.spk);
    }
    static int selector(EqSnapshot s, int g) {
        return s.configuration[3 + 9 * g] & 255;
    }
    /** The 5K holds an EQ this editor did not send. The listener decides which one to keep. */
    static final class Changed extends ProtocolException {
        Changed(String message) { super(message); }
    }
    /** A live write or a slot save that the 5K has not confirmed. */
    boolean unfinished() { return pending != null || saveTarget >= 0; }
    /**
     * Where the shown EQ is and whether it is what the listener hears.
     * unverified is a slot whose save was left without checking it, or -1.
     */
    static String place(boolean read, boolean enabled, PeqSession session, Peq draft, int selected, int unverified) {
        if (session != null && session.saveTarget >= 0) return "Save to slot " + (session.saveTarget - 21) + " not confirmed";
        if (session != null && session.pending != null)
            return "Not confirmed · The 5K may be playing only part of this EQ";
        if (!read || session == null) return "Phone draft";
        if (!draft.same(session.confirmed)) return "Phone draft · Not playing";
        String heard = enabled ? "Playing on the 5K" : "On the 5K · EQ is off";
        if (selected >= 22 && selected < 42)
            return heard + (selected == unverified ? " · Slot " + (selected - 21) + " was not checked"
                    : " · Saved in slot " + (selected - 21));
        return heard + (selected == 255 ? " · Not saved in a slot" : "");
    }
    /** What the listener gives up by continuing with the EQ on the 5K, or null when nothing is unfinished. */
    String unfinishedLoss() {
        if (saveTarget >= 0)
            return "The save to slot " + (saveTarget - 21) + " was not confirmed. The slot may hold the new EQ, the earlier one, "
                    + "or an incomplete save, and this app stops checking it.";
        if (pending != null)
            return "The last change was interrupted. The 5K may hold only part of it, and this app stops finishing it."
                    + (savedOrigin() ? " Restore saved device EQ can still bring back the preset selected before." : "");
        return null;
    }
    private boolean savedOrigin() { return originalSelector >= 0 && originalSelector < 42; }
    /**
     * Continue from what the 5K reports. The preset selected before an interrupted write stays the restore point
     * as long as the 5K has not moved to another one.
     */
    static PeqSession adopt(PeqSession earlier, int group, int selected, Peq live) {
        if (earlier == null || selected != 255 || !earlier.savedOrigin()) return new PeqSession(group, selected, live);
        PeqSession next = new PeqSession(group, earlier.originalSelector, earlier.original);
        next.confirmed = live.copy();
        return next;
    }
    /** The slot that holds the active EQ although its save was never checked, or -1. */
    static int unverifiedSlot(PeqSession earlier, int selected) {
        return earlier != null && earlier.saveTarget >= 0 && earlier.saveTarget == selected ? selected : -1;
    }
    private static void check(boolean ok, String message) throws ProtocolException {
        if (!ok)
            throw new ProtocolException(message);
    }
    static boolean legalIntermediate(Peq from, Peq to, Peq live) {
        // The radio may have stopped between any two parameter commands. Reject unrelated edits.
        Peq copy = from.copy();
        if (live.xfeed() == to.xfeed() && live.impedance() == to.impedance()
                && live.sensitivity() == to.sensitivity())
            copy.metadata(to.xfeed(), to.impedance(), to.sensitivity());
        for (int ch = 0; ch < copy.channels; ch++) {
            if (live.pre(ch) == to.pre(ch))
                copy.pre(ch, to.pre(ch));
            for (int b = 0; b < 10; b++)
                if (live.hz(ch, b) == to.hz(ch, b) && live.word(ch, b) == to.word(ch, b))
                    copy.band(ch, b, to.type(ch, b), to.hz(ch, b), to.gain(ch, b), to.q(ch, b));
        }
        return copy.same(live);
    }
    void guard(EqSnapshot s) throws IOException {
        guard(s, true);
    }
    void guard(EqSnapshot s, boolean requireEnabled) throws IOException {
        Peq live = block(s, group);
        int selected = selector(s, group);
        if (selected != originalSelector && selected != 255 && !(saveTarget >= 22 && selected == saveTarget))
            throw new Changed("Another preset is active on the 5K.");
        if (!live.same(confirmed) && !(selected == originalSelector && live.same(original))
                && !(pending != null && legalIntermediate(confirmed, pending, live)))
            throw new Changed("The EQ on the 5K changed outside this app.");
        check((!requireEnabled || (s.configuration[4 + 9 * group] & 1) != 0) && live.parametric(),
                "Enable this PEQ group on the 5K first.");
    }
    int preview(GaiaProbe.Connection link, EqSnapshot start, Peq wanted, Journal journal) throws IOException {
        guard(start,false);
        check(saveTarget < 0, "A save still needs verification. Use Verify save.");
        Peq live = block(start, group);
        // The journal precedes the first write and records the actual starting point on retry.
        confirmed = live;
        pending = wanted.copy();
        journal.persist(this);
        if (!live.same(wanted)) {
            if (live.xfeed() != wanted.xfeed() || live.impedance() != wanted.impedance()
                    || live.sensitivity() != wanted.sensitivity())
                link.metadata(wanted);
            int edits = 0;
            for (int ch = 0; ch < wanted.channels; ch++) {
                if (wanted.pre(ch) < live.pre(ch))
                    link.preamp(wanted, ch);
                for (int b = 0; b < 10; b++)
                    if (live.hz(ch, b) != wanted.hz(ch, b) || live.word(ch, b) != wanted.word(ch, b)) {
                        link.editBand(wanted, ch, b);
                        if (++edits % 4 == 0) {
                            byte[] reported = link.readEqConfiguration();
                            EqSnapshot.checkConfiguration(reported);
                            byte[] expected = start.configuration.clone();
                            int selector = reported[3 + 9 * group] & 255;
                            check(selector == 255 || selector == selector(start, group),
                                    "Preset selection changed during preview.");
                            expected[3 + 9 * group] = (byte) selector;
                            check(Arrays.equals(expected, reported),
                                    "Device configuration changed during preview.");
                        }
                    }
                if (wanted.pre(ch) > live.pre(ch))
                    link.preamp(wanted, ch);
            }
            ReversibleEqTest.settle();
        }
        EqSnapshot actual = link.read();
        verifyTransition(start, actual, wanted);
        int selector = selector(actual, group);
        check(selector == 255 || selector == selector(start, group),
                "Unexpected preset after preview. Read the device again.");
        confirmed = wanted.copy();
        pending = null;
        journal.persist(this);
        return selector;
    }
    void verifyTransition(EqSnapshot start, EqSnapshot actual, Peq wanted) throws IOException {
        byte[] config = start.configuration.clone();
        config[3 + 9 * group] = actual.configuration[3 + 9 * group];
        check(Arrays.equals(config, actual.configuration) && block(actual, group).same(wanted)
                        && block(actual, 1 - group).same(block(start, 1 - group)),
                "5K read-back differs. The hardware operation needs verification.");
    }
    void restore(GaiaProbe.Connection link, EqSnapshot start) throws IOException {
        if (!(selector(start, group) == originalSelector && block(start, group).same(original)))
            guard(start,false);
        check(saveTarget < 0, "Verify the pending save before restoring.");
        check(originalSelector >= 0 && originalSelector < 42,
                "Choose a saved preset first to establish a restore point.");
        link.preset(group, originalSelector, false);
    }
}
