package com.yinyangeq.qudelixprobe;

import java.io.IOException;
import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Live EQ editing only. The device's separate named-preset save command is never issued. */
final class PlusApply {
    private static final int MODE = 0x80;
    private final PlusUsbProtocol.Transport io;
    private final int packetSize;

    static boolean supports(PlusUsbProtocol.Status status) {
        return status!=null && PlusSupport.LIVE_EQ.on(status.firmware)
                && status.packetSize>=40 && status.packetSize<=120;
    }

    /** A write stopped and the earlier EQ could not be confirmed. */
    static final class Interrupted extends IOException {
        Interrupted(String message,Throwable cause) { super(message,cause); }
    }

    PlusApply(PlusUsbProtocol.Transport io, PlusUsbProtocol.Status status) throws IOException {
        this.io = io;
        packetSize = status.packetSize;
        if (!supports(status))
            throw new ProtocolException("Live EQ supports 5K Plus firmware 1.0.3 and 1.0.4.");
    }

    static byte[] preset(byte[] previous, PlusPreset.Channel[] channels, int slots) throws IOException {
        int count = slots * channels.length;
        if (previous.length != 16 + 6 * count) throw new ProtocolException("Unexpected preset size.");
        byte[] next = previous.clone();
        next[0] |= 1; // PEQ. Preserve impedance, sensitivity, spatial settings and reserved fields.
        ByteBuffer data = ByteBuffer.wrap(next).order(ByteOrder.LITTLE_ENDIAN);
        for (int ear = 0; ear < channels.length; ear++) {
            PlusPreset.Channel channel = channels[ear];
            if (channel.bands.size() > slots) throw new ProtocolException("The EQ exceeds this bank.");
            data.putShort(12 + 2 * ear, (short) channel.preamp);
            for (int slot = 0; slot < slots; slot++) {
                PlusPreset.Band b = slot < channel.bands.size() ? channel.bands.get(slot) : null;
                int i = ear * slots + slot;
                int params = b == null ? 1024 << 14 : b.type | ((b.gain & 1023) << 4) | (b.q << 14);
                data.putShort(16 + 2 * i, (short) (b == null ? 1000 : b.hz));
                data.putInt(16 + 2 * count + 4 * i, params);
            }
        }
        return next;
    }

    static int length(int id) {
        switch (id) {
            case PlusChannelSwap.DAC: return 8;
            case 0x93: return 76;
            case 0xa3: return 256;
            case 0xb3: return 196;
            default: return 4;
        }
    }

    Map<Integer, byte[]> read(int... ids) throws IOException {
        Map<Integer, byte[]> values = PlusUsbProtocol.read(io, ids);
        for (int id : ids) PlusUsbProtocol.required(values, id, length(id));
        return values;
    }

    void write(int id, byte[] value) throws IOException {
        PlusUsbProtocol.set(io, packetSize, id, value);
    }

    void verify(Map<Integer, byte[]> expected, int... ids) throws IOException {
        Map<Integer, byte[]> actual = read(ids);
        for (int id : ids) if (!Arrays.equals(expected.get(id), actual.get(id)))
            throw new ProtocolException("EQ readback differed for bank 0x" + Integer.toHexString(id) + ".");
    }

    static final int[] WORKING = {MODE, 0x90, 0x93, 0xa0, 0xa3, 0xb0, 0xb3};

    private static int[] active(PlusPreset.Mode mode) {
        return mode == PlusPreset.Mode.LAYERED ? new int[]{MODE, 0x90, 0x93, 0xa0, 0xa3} : new int[]{MODE, 0xb0, 0xb3};
    }

    static Map<Integer,byte[]> plan(Map<Integer,byte[]> before, PlusPreset.Mode mode, PlusPreset.Banks banks) throws IOException {
        return plan(before,mode,banks,true);
    }

    private static Map<Integer,byte[]> plan(Map<Integer,byte[]> before,PlusPreset.Mode mode,
                                           PlusPreset.Banks banks,boolean enable) throws IOException {
        boolean layered = mode == PlusPreset.Mode.LAYERED;
        int[] ids = active(mode);
        Map<Integer, byte[]> after = new LinkedHashMap<>();
        for (Map.Entry<Integer,byte[]> entry : before.entrySet()) after.put(entry.getKey(), entry.getValue().clone());
        after.get(MODE)[0] = (byte) ((before.get(MODE)[0] & 15) | (mode.ordinal() << 4));
        for (int i = 1; i < ids.length; i += 2) {
            int group = ids[i], presetId = ids[i + 1];
            if(enable)after.get(group)[0] |= 16;
            after.get(group)[3] = (byte) 255; // Working edits, outside the named preset slots.
            PlusPreset.Channel[] channels = group == 0xa0 ? banks.match : new PlusPreset.Channel[]{banks.user};
            after.put(presetId, preset(before.get(presetId), channels, group == 0xa0 ? 20 : layered ? 10 : 30));
        }
        return after;
    }

    static final int[] POWER={MODE,0x90,0xa0,0xb0};

    static int availableStages(Map<Integer,byte[]> regulators) throws IOException {
        int mode=(regulators.get(MODE)[0]&255)>>>4;
        if(mode>1)throw new IOException("The current EQ layout does not support these power controls.");
        return mode==0?3:1;
    }

    static int enabledStages(Map<Integer,byte[]> regulators) throws IOException {
        if(availableStages(regulators)==1)return (regulators.get(0xb0)[0]>>4)&1;
        return ((regulators.get(0x90)[0]>>4)&1) | ((regulators.get(0xa0)[0]>>3)&2);
    }

    void power(int shownLayout,int shownState,int wanted) throws IOException {
        Map<Integer,byte[]> before=read(WORKING);
        if(availableStages(before)!=shownLayout || enabledStages(before)!=shownState)
            throw new IOException("EQ power changed on the 5K Plus. Check the current state before retrying.");
        Map<Integer,byte[]> expected=new LinkedHashMap<>(before);
        int[] ids=shownLayout==3?new int[]{0x90,0xa0}:new int[]{0xb0};
        for(int i=0;i<ids.length;i++){
            byte[] selector=before.get(ids[i]).clone();
            selector[0]=(byte)((selector[0]&~16)|(((wanted>>i)&1)<<4));
            expected.put(ids[i],selector);
        }
        try{
            for(int id:ids)if(!Arrays.equals(before.get(id),expected.get(id)))write(id,expected.get(id));
            verify(expected,WORKING);
        }catch(IOException failure){
            try{
                Map<Integer,byte[]> current=read(WORKING);
                for(int id:WORKING){
                    byte[] now=current.get(id);
                    if(!Arrays.equals(now,before.get(id)) && !Arrays.equals(now,expected.get(id)))
                        throw new IOException("The active EQ changed.");
                }
                for(int id:ids)if(!Arrays.equals(before.get(id),current.get(id)))write(id,before.get(id));
                verify(before,WORKING);
            }catch(IOException recovery){
                throw new IOException("EQ power could not be verified. Reconnect to check the 5K Plus.",recovery);
            }
            throw new IOException("The previous EQ power settings were restored. "+failure.getMessage(),failure);
        }
    }

    /**
     * Restores a bank whose selector can name a saved slot. Selecting a slot loads its stored filters,
     * so working filters that differed from the slot have to be written once more.
     */
    private void putBack(int selector,byte[] selection,int data,byte[] filters) throws IOException {
        write(data,filters);
        write(selector,selection);
        if((selection[3]&255)!=255 && !Arrays.equals(filters,read(data).get(data)))write(data,filters);
    }

    /** Apply only working selectors, blocks and mode. No named-slot write is used. */
    void moveWorking(Map<Integer,byte[]> from, Map<Integer,byte[]> to, boolean restore) throws IOException {
        verify(from,WORKING);
        boolean modeChanged=!Arrays.equals(from.get(MODE),to.get(MODE));
        if (modeChanged && !restore) write(MODE,to.get(MODE));
        for (int i=1;i<WORKING.length;i+=2) {
            int selector=WORKING[i], data=WORKING[i+1];
            if (Arrays.equals(from.get(selector),to.get(selector)) && Arrays.equals(from.get(data),to.get(data))) continue;
            // Work with an unsaved selector before the payload. Restore a named selector last.
            if ((to.get(selector)[3]&255)==255) {
                write(selector,to.get(selector)); write(data,to.get(data));
            } else putBack(selector,to.get(selector),data,to.get(data));
        }
        if (modeChanged && restore) write(MODE,to.get(MODE));
        verify(to,WORKING);
    }

    String apply(PlusPreset.Mode mode, PlusPreset.Banks banks) throws IOException { return apply(mode,banks,null); }

    /** Writes the draft and returns the verified sound. With an expected sound, an EQ changed elsewhere is left alone. */
    String apply(PlusPreset.Mode mode, PlusPreset.Banks banks, String expectedSound) throws IOException {
        int[] ids=active(mode);
        Map<Integer,byte[]> before = read(WORKING);
        if (expectedSound != null && !expectedSound.equals(PlusSync.sound(before))) throw new PlusSync.Changed();
        Map<Integer,byte[]> after = plan(before,mode,banks,false);
        // Confirm the initial read immediately before the first write.
        verify(before, ids);
        boolean identical = true;
        for (int id : ids) identical &= Arrays.equals(before.get(id), after.get(id));
        if (identical) return PlusSync.sound(before);
        boolean changedMode = !Arrays.equals(before.get(MODE), after.get(MODE));
        try {
            if (changedMode) write(MODE, after.get(MODE));
            for (int i = 1; i < ids.length; i++) write(ids[i], after.get(ids[i]));
            verify(after, ids);
            return PlusSync.sound(after);
        } catch (IOException failure) {
            try {
                // A split write that stopped leaves its first part in the DAC, which would join it to the next write.
                // Any read clears it.
                read(MODE);
                // Restore the working data and selectors, including a previously unsaved selection.
                for (int i = 1; i < ids.length; i += 2)
                    putBack(ids[i], before.get(ids[i]), ids[i+1], before.get(ids[i+1]));
                if (changedMode) write(MODE, before.get(MODE));
                verify(before, ids);
            } catch (IOException recovery) {
                throw new Interrupted("Apply interrupted. The current EQ could be partially changed. Reconnect and apply the complete phone preset again. " + failure.getMessage(), recovery);
            }
            throw new IOException("Apply failed. The previous EQ was restored and verified. " + failure.getMessage(), failure);
        }
    }
}
