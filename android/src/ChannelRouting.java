package com.yinyangeq.qudelixprobe;

import java.io.IOException;
import java.util.Arrays;

/** Idempotent routing change paired with the temporary speaker EQ, including recovery after lost replies. */
final class ChannelRouting {
    /** Which stored Channel Match records have to change sides, so each filter stays on its ear. */
    static final class Turn {
        /** records covers the Undo and Redo steps, the reload point and an unfinished blind round. */
        final boolean records, draft, confirmed;
        /** Nothing was edited here, so the stored copy of the 5K is replaced by what it reports now. */
        final boolean copyDevice;
        private Turn(boolean records, boolean draft, boolean confirmed, boolean copyDevice) {
            this.records = records;
            this.draft = draft;
            this.confirmed = confirmed;
            this.copyDevice = copyDevice;
        }
    }
    /**
     * Compares the 5K's outputs with the order the stored records were made for.
     * stored is null when the outputs were never read on this phone; session is null before the first reading.
     */
    static Turn follow(Boolean stored, boolean reported, boolean staged, Peq draft, PeqSession session, Peq live) {
        if (Boolean.TRUE.equals(stored) == reported) return new Turn(false, false, false, false);
        Peq confirmed = session == null ? null : session.confirmed;
        boolean unfinished = session != null && session.unfinished();
        boolean edited = draft != null && !draft.same(confirmed);
        // This draft was read from the 5K, so it and its steps already have the order the 5K reports.
        if (stored == null && !edited && draft != null && draft.same(live)) return new Turn(false, false, false, false);
        if (session != null && !staged && !unfinished && !edited && confirmed.same(session.original))
            return new Turn(true, false, false, true);
        // Another controller exchanged the outputs and the filters together: the same EQ in the new order.
        boolean together = confirmed != null && confirmed.parametric() && !confirmed.same(live)
                && confirmed.swapChannels().same(live);
        boolean turnDraft = draft != null && draft.parametric() && (edited || !draft.same(live));
        // An unfinished write or save keeps its exact recovery copy until it is resolved.
        return new Turn(true, turnDraft, together && !unfinished, false);
    }

    private static void checkContext(EqSnapshot baseline, EqSnapshot state) throws IOException {
        byte[] expected = baseline.configuration.clone();
        int selected = PeqSession.selector(state, 1);
        expected[12] = state.configuration[12];
        if (!Arrays.equals(expected, state.configuration) || !Arrays.equals(baseline.usr, state.usr))
            throw new IOException("Device settings changed during the channel swap. Review the current 5K settings.");
        if (selected != 255 && selected != PeqSession.selector(baseline, 1) && PeqSession.selector(baseline, 1) != 255)
            throw new IOException("The selected Channel Match preset changed.");
    }

    static void apply(GaiaProbe.Connection link, EqSnapshot baseline, EqSnapshot current,
            PeqSession session, boolean target, PeqSession.Journal journal) throws IOException {
        checkContext(baseline, current);
        Peq start = PeqSession.block(baseline, 1);
        Peq wanted = start.swapChannels();
        Peq actual = PeqSession.block(current, 1);
        if (!PeqSession.legalIntermediate(start, wanted, actual))
            throw new IOException("Channel Match changed outside the swap. Read the 5K before continuing.");
        if (actual.same(wanted)) {
            session.guard(current, false);
            session.confirmed = wanted.copy();
            session.pending = null;
            journal.persist(session);
        } else {
            session.preview(link, current, wanted, journal);
        }
        if (link.channelsSwapped() != target)
            link.routeChannels(target);
        if (restoreSelector(baseline, session, wanted) && PeqSession.selector(link.read(), 1) != session.originalSelector)
            link.preset(1, session.originalSelector, false);
    }

    private static boolean restoreSelector(EqSnapshot baseline, PeqSession session, Peq wanted) {
        return PeqSession.selector(baseline, 1) == 255 && session.originalSelector >= 0
                && session.originalSelector < 42 && wanted.same(session.original);
    }

    static void verify(GaiaProbe.Connection link, EqSnapshot baseline, EqSnapshot after,
            PeqSession session, boolean target) throws IOException {
        Peq wanted = PeqSession.block(baseline, 1).swapChannels();
        checkContext(baseline, after);
        int selected = PeqSession.selector(after, 1);
        if (selected != 255 && selected != PeqSession.selector(baseline, 1)
                && !(restoreSelector(baseline, session, wanted) && selected == session.originalSelector))
            throw new IOException("The selected Channel Match preset changed during verification.");
        if (!wanted.same(PeqSession.block(after, 1)) || link.channelsSwapped() != target
                || (restoreSelector(baseline, session, wanted) && PeqSession.selector(after, 1) != session.originalSelector))
            throw new IOException("5K routing or Channel Match needs verification. Tap Finish channel swap.");
    }
}
