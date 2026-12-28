package com.yinyangeq.qudelixprobe;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Matches the DAC output order and the complete working SPK bank on a linked 5K Plus.
 * The bank is exchanged in 30-band mode too. It is silent there, and it would otherwise feed
 * the wrong ears as soon as Main EQ with Channel Match returns, in this app or another one.
 */
final class PlusChannelSwap {
    static final int DAC = 0x40;
    private static final int OUTPUT_SWAP_BIT = 1 << 5;
    private static final int MODE = 0x80, MATCH_SELECTOR = 0xa0, MATCH = 0xa3;
    static final int[] STATE = {DAC, MODE, 0x90, 0x93, MATCH_SELECTOR, MATCH, 0xb0, 0xb3};
    private static final int CUSTOM = 255;
    private static final int SLOTS = 20, PREAMPS = 12, FREQUENCIES = 16, PARAMETERS = 16 + 4 * SLOTS;

    interface Journal {
        byte[] load() throws IOException;
        void save(byte[] bytes) throws IOException;
        /** The state saved by the verified swap that moved Channel Match off a named slot, or null. */
        default byte[] origin() throws IOException { return null; }
    }

    static boolean swapped(byte[] dac) {
        return (dac[0] & OUTPUT_SWAP_BIT) != 0;
    }

    static Map<Integer, byte[]> target(Map<Integer, byte[]> before) throws IOException {
        int mode = (before.get(MODE)[0] & 255) >>> 4;
        if (mode > 1) throw new IOException("Unknown 5K Plus EQ layout.");

        Map<Integer, byte[]> after = new LinkedHashMap<>(before);
        byte[] dac = before.get(DAC).clone();
        dac[0] ^= OUTPUT_SWAP_BIT;
        after.put(DAC, dac);

        byte[] original = before.get(MATCH);
        // PEQ and GEQ share this layout. Carry the stored filter words as-is.
        byte[] match = original.clone();
        exchange(match, PREAMPS, 2);
        exchange(match, FREQUENCIES, 2 * SLOTS);
        exchange(match, PARAMETERS, 4 * SLOTS);
        if (!Arrays.equals(original, match)) {
            after.put(MATCH_SELECTOR, selecting(before.get(MATCH_SELECTOR), CUSTOM));
            after.put(MATCH, match);
        }
        return after;
    }

    private static byte[] selecting(byte[] selector, int slot) {
        byte[] next = selector.clone();
        next[3] = (byte) slot;
        return next;
    }

    private static int slot(Map<Integer, byte[]> state) { return state.get(MATCH_SELECTOR)[3] & 255; }

    /** The slot to select again, or CUSTOM unless the device still holds exactly what the earlier swap left behind. */
    private static int returningSlot(Map<Integer, byte[]> before, byte[] origin, String identity) {
        if (origin == null || slot(before) != CUSTOM) return CUSTOM;
        try {
            Map<Integer, byte[]> first = decode(origin, identity), left = target(first);
            boolean untouched = swapped(before.get(DAC)) == swapped(left.get(DAC))
                    && Arrays.equals(before.get(MATCH), left.get(MATCH));
            return untouched ? slot(first) : CUSTOM;
        } catch (IOException otherDevice) { return CUSTOM; }
    }

    private static void exchange(byte[] block, int start, int length) {
        byte[] left = Arrays.copyOfRange(block, start, start + length);
        System.arraycopy(block, start + length, block, start, length);
        System.arraycopy(left, 0, block, start + length, length);
    }

    static final class Result {
        final boolean swapped, layered, slotRestored;
        /** The active filters before and after, as PlusSync identifies them. */
        final String soundBefore, soundAfter;
        /** Keep until the reverse swap. Null means there is no named slot to return to. */
        final byte[] origin;
        Result(Map<Integer, byte[]> before, Map<Integer, byte[]> after, String identity) throws IOException {
            swapped = swapped(after.get(DAC));
            layered = ((after.get(MODE)[0] & 255) >>> 4) == 0;
            soundBefore = PlusSync.sound(before);
            soundAfter = PlusSync.sound(after);
            slotRestored = slot(before) == CUSTOM && slot(after) != CUSTOM;
            origin = slot(before) != CUSTOM && slot(after) == CUSTOM ? encode(identity, before) : null;
        }
    }

    /** Leaves the journal until the caller has committed the companion's corresponding draft. */
    static Result run(PlusApply device, String identity, boolean shownSwapped, Journal journal) throws IOException {
        byte[] saved = journal.load();
        Map<Integer, byte[]> live = device.read(STATE);
        Map<Integer, byte[]> before = saved == null ? live : decode(saved, identity);
        Map<Integer, byte[]> after = target(before);
        int returning = after.get(MATCH) == before.get(MATCH) ? CUSTOM : returningSlot(before, journal.origin(), identity);
        // The routing is written last. Once it has arrived, the choice between the slot and custom was already checked.
        if (saved != null && !Arrays.equals(before.get(DAC), live.get(DAC)) && slot(live) == CUSTOM) returning = CUSTOM;
        if (returning != CUSTOM) after.put(MATCH_SELECTOR, selecting(after.get(MATCH_SELECTOR), returning));
        if (saved == null && swapped(live.get(DAC)) != shownSwapped)
            throw new IOException("Channel routing changed on the Plus. Check the current setting again.");

        // Selecting the named slot was the last thing to arrive, and the slot had been saved over. Its filters are
        // stored on the DAC, so replacing them in the working bank loses nothing.
        boolean slotChanged = saved != null && returning != CUSTOM
                && Arrays.equals(live.get(MATCH_SELECTOR), after.get(MATCH_SELECTOR))
                && Arrays.equals(live.get(DAC), before.get(DAC))
                && !Arrays.equals(live.get(MATCH), before.get(MATCH)) && !Arrays.equals(live.get(MATCH), after.get(MATCH));
        for (int tag : STATE) {
            byte[] actual = live.get(tag);
            if (tag == MATCH && slotChanged) continue;
            if (!Arrays.equals(actual, before.get(tag)) && !Arrays.equals(actual, after.get(tag)))
                throw new IOException("Settings on the 5K Plus changed outside this swap. Review the current device settings.");
        }
        device.verify(live, STATE);
        if (saved == null) journal.save(encode(identity, before));
        if (returning != CUSTOM) {
            if (!slotChanged && saved != null && Arrays.equals(live.get(DAC), before.get(DAC))
                    && Arrays.equals(live.get(MATCH_SELECTOR), after.get(MATCH_SELECTOR))) {
                // The working filters are right, but an interrupted run cannot tell whether they came from the slot.
                // Leave the slot, so that selecting it below loads its stored filters again.
                byte[] custom = selecting(after.get(MATCH_SELECTOR), CUSTOM);
                device.write(MATCH_SELECTOR, custom);
                live.put(MATCH_SELECTOR, custom);
            }
            if (!slotChanged) {
                write(device, live, after, MATCH);
                // Selecting the slot loads it from the DAC's storage. The slot can have been saved over since the first swap.
                write(device, live, after, MATCH_SELECTOR);
                slotChanged = !Arrays.equals(device.read(MATCH).get(MATCH), after.get(MATCH));
            }
            if (slotChanged) {
                // Filters first: until the selector turns custom, every state in between is recognized on a retry.
                after.put(MATCH_SELECTOR, selecting(after.get(MATCH_SELECTOR), CUSTOM));
                device.write(MATCH, after.get(MATCH));
                device.write(MATCH_SELECTOR, after.get(MATCH_SELECTOR));
            }
        } else {
            write(device, live, after, MATCH_SELECTOR);
            write(device, live, after, MATCH);
        }
        write(device, live, after, DAC);
        device.verify(after, STATE);
        return new Result(before, after, identity);
    }

    private static void write(PlusApply device, Map<Integer, byte[]> live, Map<Integer, byte[]> after, int tag) throws IOException {
        if (!Arrays.equals(live.get(tag), after.get(tag))) device.write(tag, after.get(tag));
    }

    /** The routing before an unfinished swap, or null when the record cannot be read. */
    static Boolean routingBefore(byte[] journal) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(journal))) {
            in.readUTF();
            byte[] dac = new byte[PlusApply.length(DAC)];
            in.readFully(dac);
            return swapped(dac);
        } catch (IOException unreadable) { return null; }
    }

    private static byte[] encode(String identity, Map<Integer, byte[]> before) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeUTF(identity);
            for (int tag : STATE) out.write(before.get(tag));
        }
        return bytes.toByteArray();
    }

    private static Map<Integer, byte[]> decode(byte[] bytes, String identity) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (!identity.equals(in.readUTF())) throw new IOException("Reconnect the same 5K Plus to finish its channel swap.");
            Map<Integer, byte[]> snapshot = new LinkedHashMap<>();
            for (int tag : STATE) {
                byte[] entry = new byte[PlusApply.length(tag)];
                in.readFully(entry);
                snapshot.put(tag, entry);
            }
            if (in.read() != -1) throw new IOException("Invalid channel swap recovery record.");
            return snapshot;
        }
    }
}
