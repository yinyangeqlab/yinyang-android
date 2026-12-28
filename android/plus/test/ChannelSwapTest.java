package com.yinyangeq.qudelixprobe;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ChannelSwapTest {
    private static final String ID = "plus-1234567890A2";
    private static final int DAC = PlusChannelSwap.DAC, SPK = 0xa3, SELECTOR = 0xa0;

    private static final class Recovery implements PlusChannelSwap.Journal {
        byte[] bytes, origin;
        boolean fail;
        Recovery() {}
        Recovery(byte[] origin) { this.origin = origin; }
        public byte[] load() { return bytes; }
        public byte[] origin() { return origin; }
        public void save(byte[] value) throws IOException {
            if (fail) throw new IOException("Storage unavailable");
            bytes = value;
        }
    }

    private static PlusPreset.Channel channel(int count, int offset, int preamp) {
        List<PlusPreset.Band> filters = new ArrayList<>();
        for (int i=0;i<count;i++)
            filters.add(new PlusPreset.Band(5,offset+i*41,2-i,1000+i*11));
        return new PlusPreset.Channel(preamp,filters);
    }

    private static ApplyTest.Device fixture(int main, int left, int right, boolean layered) throws IOException {
        ApplyTest.Device device = new ApplyTest.Device();
        PlusPreset.Channel shared = channel(main,100,-33);
        PlusPreset.Channel l = channel(left,1750,-12), r = channel(right,4000,-27);
        PlusPreset.Mode layout = layered ? PlusPreset.Mode.LAYERED : PlusPreset.Mode.SHARED;
        PlusPreset.Banks banks = PlusPreset.banks(layout,shared,l,r,false);
        device.state.get(0x80)[0] = (byte)(layered ? 1 : 17);
        device.state.put(DAC,new byte[]{5,0x30,4,0x21,(byte)128,0,0x24,1});
        device.state.put(0x93,PlusApply.preset(device.state.get(0x93),
                new PlusPreset.Channel[]{layered ? banks.user : channel(8,600,-35)},10));
        device.state.put(SPK,PlusApply.preset(device.state.get(SPK),layered ? banks.match : new PlusPreset.Channel[]{l,r},20));
        device.state.put(0xb3,PlusApply.preset(device.state.get(0xb3),
                new PlusPreset.Channel[]{layered ? channel(30,500,-48) : banks.user},30));
        device.state.get(SELECTOR)[3]=9;
        return device;
    }

    private static PlusApply driver(ApplyTest.Device device, String firmware, int packetSize) throws IOException {
        return new PlusApply(device, new PlusUsbProtocol.Status(firmware,PlusPreset.Mode.LAYERED,null,null,packetSize));
    }

    private static void same(byte[] a, byte[] b, String context) {
        if (!Arrays.equals(a,b)) throw new AssertionError(context);
    }

    private static void checkChannels(byte[] actual, byte[] original) {
        same(Arrays.copyOfRange(actual,0,12),Arrays.copyOfRange(original,0,12),"SPK attributes");
        for (int[] fields : new int[][]{{12,2},{16,40},{96,80}}) {
            int from=fields[0], lanes=fields[1];
            same(Arrays.copyOfRange(actual,from,from+lanes),
                    Arrays.copyOfRange(original,from+lanes,from+2*lanes),"Old R is new L");
            same(Arrays.copyOfRange(actual,from+lanes,from+2*lanes),
                    Arrays.copyOfRange(original,from,from+lanes),"Old L is new R");
        }
    }

    private static void exercise(int main, int left, int right, boolean layered) throws IOException {
        ApplyTest.Device device = fixture(main,left,right,layered);
        Map<Integer,byte[]> before = new HashMap<>(device.state);
        PlusApply driver = driver(device,"1.0.3",left%2==0?40:120);
        Recovery saved = new Recovery();
        PlusChannelSwap.Result result = PlusChannelSwap.run(driver,ID,false,saved);
        ApplyTest.expect(result.swapped && result.layered==layered && saved.bytes!=null);
        byte[] routing = before.get(DAC).clone();
        routing[0] ^= 0x20;
        same(device.state.get(DAC),routing,"Only Plus routing bit changes");
        // The silent Match bank follows the routing in 30-band mode too.
        checkChannels(device.state.get(SPK),before.get(SPK));
        ApplyTest.expect(device.state.get(SELECTOR)[3]==(byte)255);
        for (int tag : PlusChannelSwap.STATE) {
            if (tag==DAC || tag==SPK || tag==SELECTOR) continue;
            same(before.get(tag),device.state.get(tag),"Unrelated state remains exact");
        }
        int writes=device.writes;
        ApplyTest.expect(PlusChannelSwap.run(driver,ID,false,saved).swapped && device.writes==writes);
        ApplyTest.expect(!PlusChannelSwap.run(driver,ID,true,new Recovery()).swapped);
        for (int tag : PlusChannelSwap.STATE) {
            if (tag==SELECTOR) continue; // The modified working SPK is an unsaved preset.
            same(before.get(tag),device.state.get(tag),"Reversing the swap restores working values");
        }
    }

    private static void interrupts() throws IOException {
        for (int write=1;write<=3;write++) {
            ApplyTest.Device device = fixture(12,0,18,true);
            Map<Integer,byte[]> original = new HashMap<>(device.state);
            Recovery pending = new Recovery();
            device.failAt=write;
            try { PlusChannelSwap.run(driver(device,"1.0.3",40),ID,false,pending); throw new AssertionError("Interrupted write reported success"); }
            catch (IOException expected) { ApplyTest.expect(pending.bytes!=null); }
            device.lost=false;
            try { PlusChannelSwap.run(driver(device,"1.0.3",40),"plus-1234567890AA",false,pending); throw new AssertionError("Wrong device accepted"); }
            catch (IOException expected) { ApplyTest.expect(device.writes==write); }
            ApplyTest.expect(PlusChannelSwap.run(driver(device,"1.0.3",40),ID,false,pending).swapped);
            checkChannels(device.state.get(SPK),original.get(SPK));
            same(original.get(0x93),device.state.get(0x93),"Recovery leaves USR intact");
        }
        ApplyTest.Device device=fixture(10,10,20,true);
        Recovery pending = new Recovery();
        device.failAt=1;
        try { PlusChannelSwap.run(driver(device,"1.0.3",120),ID,false,pending); throw new AssertionError(); }
        catch(IOException expected) { ApplyTest.expect(pending.bytes!=null); }
        device.lost=false;
        device.state.get(0x93)[34]^=1;
        try { PlusChannelSwap.run(driver(device,"1.0.3",120),ID,false,pending); throw new AssertionError("External edit accepted"); }
        catch(IOException expected) { ApplyTest.expect(device.writes==1); }
    }

    /** A named slot survives a round trip, and is never guessed when the device or bank no longer matches. */
    private static void namedSlots() throws IOException {
        for (String firmware : new String[]{"1.0.3","1.0.4"}) {
            // Named slot 9 with different ears: swapped as custom, then the named slot returns.
            ApplyTest.Device d = fixture(10,4,11,true);
            byte[] stored = d.state.get(SPK).clone();
            d.flash.put(SELECTOR*256+9,stored);
            Map<Integer,byte[]> original = new HashMap<>(d.state);
            PlusApply driver = driver(d,firmware,40);
            PlusChannelSwap.Result out = PlusChannelSwap.run(driver,ID,false,new Recovery());
            ApplyTest.expect(out.origin!=null && !out.slotRestored && d.state.get(SELECTOR)[3]==(byte)255);
            d.state.get(SELECTOR)[0] ^= 16; // Turning Channel Match off and on is no reason to lose the slot.
            byte power = d.state.get(SELECTOR)[0];
            PlusChannelSwap.Result back = PlusChannelSwap.run(driver,ID,true,new Recovery(out.origin));
            ApplyTest.expect(back.slotRestored && back.origin==null && !back.swapped && d.state.get(SELECTOR)[3]==9);
            ApplyTest.expect(d.state.get(SELECTOR)[0]==power);
            d.state.get(SELECTOR)[0] ^= 16;
            for (int tag : PlusChannelSwap.STATE) same(original.get(tag),d.state.get(tag),"A round trip restores every byte");

            // Interrupted at each write of the return trip, then finished.
            for (int write=1;write<=3;write++) {
                d = fixture(10,4,11,true);
                d.flash.put(SELECTOR*256+9,stored);
                driver = driver(d,firmware,120);
                Recovery pending = new Recovery(PlusChannelSwap.run(driver,ID,false,new Recovery()).origin);
                d.failAt = d.writes+write;
                try { PlusChannelSwap.run(driver,ID,true,pending); throw new AssertionError(); }
                catch (IOException expected) { ApplyTest.expect(pending.bytes!=null); }
                d.lost = false;
                ApplyTest.expect(PlusChannelSwap.run(driver(d,firmware,120),ID,false,pending).slotRestored);
                for (int tag : PlusChannelSwap.STATE) same(original.get(tag),d.state.get(tag),"Interrupted return restores every byte");
            }

            // The slot was saved over in between: keep the right filters and leave the selection custom.
            d = fixture(10,4,11,true);
            d.flash.put(SELECTOR*256+9,stored);
            driver = driver(d,firmware,40);
            byte[] origin = PlusChannelSwap.run(driver,ID,false,new Recovery()).origin;
            d.flash.put(SELECTOR*256+9,new byte[256]);
            back = PlusChannelSwap.run(driver,ID,true,new Recovery(origin));
            ApplyTest.expect(!back.slotRestored && d.state.get(SELECTOR)[3]==(byte)255);
            same(stored,d.state.get(SPK),"Filters are right even when the slot changed");

            // Filters edited in between, another device, or a device that was custom to begin with.
            for (int change=0;change<3;change++) {
                d = fixture(10,4,11,true);
                d.flash.put(SELECTOR*256+9,stored);
                if (change==2) d.state.get(SELECTOR)[3]=(byte)255;
                driver = driver(d,firmware,40);
                origin = PlusChannelSwap.run(driver,ID,false,new Recovery()).origin;
                ApplyTest.expect((origin==null)==(change==2));
                if (change==0) d.state.get(SPK)[12]^=2;
                back = PlusChannelSwap.run(driver,change==1?"plus-1234567890AA":ID,true,new Recovery(origin));
                ApplyTest.expect(!back.slotRestored && d.state.get(SELECTOR)[3]==(byte)255);
            }
        }
    }

    /** Swap in one EQ mode, change the mode, restore in the other: each correction stays on its ear throughout. */
    private static void acrossModes() throws IOException {
        for (boolean layered : new boolean[]{true,false}) for (int cut=0;cut<=3;cut++) {
            ApplyTest.Device d = fixture(10,4,11,layered);
            d.flash.put(SELECTOR*256+9,d.state.get(SPK).clone());
            Map<Integer,byte[]> original = new HashMap<>(d.state);
            PlusApply driver = driver(d,"1.0.4",120);
            Recovery pending = new Recovery();
            if (cut>0) {
                d.failAt = cut;
                try { PlusChannelSwap.run(driver,ID,false,pending); throw new AssertionError("Interrupted swap reported success"); }
                catch (IOException expected) { ApplyTest.expect(pending.bytes!=null && !PlusChannelSwap.routingBefore(pending.bytes)); }
                d.lost = false;
            }
            PlusChannelSwap.Result out = PlusChannelSwap.run(driver,ID,false,pending);
            ApplyTest.expect(out.swapped && out.origin!=null);
            // The active sound is fingerprinted so that a verified EQ stays verified after the exchange.
            ApplyTest.expect(out.soundBefore.equals(PlusSync.sound(original)) && out.soundAfter.equals(PlusSync.sound(d.state)));
            ApplyTest.expect(layered != out.soundBefore.equals(out.soundAfter));
            d.state.get(0x80)[0] ^= 16; // The mode changes, in this app or in another one.
            checkChannels(d.state.get(SPK),original.get(SPK));
            PlusChannelSwap.Result back = PlusChannelSwap.run(driver,ID,true,new Recovery(out.origin));
            ApplyTest.expect(!back.swapped && back.slotRestored);
            d.state.get(0x80)[0] ^= 16;
            for (int tag : PlusChannelSwap.STATE) same(original.get(tag),d.state.get(tag),"A round trip across modes restores every byte");
        }
    }

    /** The named slot was saved over, and the link drops at any write of the swap back. */
    private static void overwrittenSlotInterrupted() throws IOException {
        for (boolean layered : new boolean[]{true,false}) for (int first=1;first<=5;first++) for (int second=0;second<=6;second++) {
            ApplyTest.Device d = fixture(10,4,11,layered);
            byte[] stored = d.state.get(SPK).clone();
            d.flash.put(SELECTOR*256+9,stored);
            Map<Integer,byte[]> original = new HashMap<>(d.state);
            PlusApply driver = driver(d,"1.0.4",120);
            Recovery pending = new Recovery(PlusChannelSwap.run(driver,ID,false,new Recovery()).origin);
            byte[] other = stored.clone();
            other[12] ^= 6;
            d.flash.put(SELECTOR*256+9,other);
            d.failAt = d.writes+first;
            try { PlusChannelSwap.run(driver,ID,true,pending); throw new AssertionError("Interrupted write reported success"); }
            catch (IOException expected) { ApplyTest.expect(pending.bytes!=null); }
            d.lost = false;
            boolean shown = PlusChannelSwap.swapped(d.state.get(DAC));
            PlusChannelSwap.Result back = null;
            if (second>0) {
                d.failAt = d.writes+second;
                try { back = PlusChannelSwap.run(driver,ID,shown,pending); }
                catch (IOException again) { d.lost = false; }
                d.failAt = 0;
            }
            if (back==null) back = PlusChannelSwap.run(driver,ID,shown,pending);
            ApplyTest.expect(!back.swapped && !back.slotRestored && d.state.get(SELECTOR)[3]==(byte)255);
            for (int tag : PlusChannelSwap.STATE) if (tag!=SELECTOR)
                same(original.get(tag),d.state.get(tag),"The swap back finishes after cuts at "+first+" and "+second);
            same(other,d.flash.get(SELECTOR*256+9),"The saved slot is left alone");
        }
        // A real outside edit of the custom bank is still refused.
        ApplyTest.Device d = fixture(10,4,11,true);
        Recovery pending = new Recovery();
        d.failAt = 1;
        try { PlusChannelSwap.run(driver(d,"1.0.4",120),ID,false,pending); throw new AssertionError(); }
        catch (IOException expected) { d.lost = false; }
        d.state.get(SPK)[12] ^= 6;
        int writes = d.writes;
        try { PlusChannelSwap.run(driver(d,"1.0.4",120),ID,false,pending); throw new AssertionError("Outside edit accepted"); }
        catch (IOException expected) { ApplyTest.expect(d.writes==writes); }
        ApplyTest.expect(PlusChannelSwap.routingBefore(new byte[]{1})==null);
    }

    private static void bluetooth() throws IOException {
        for (String firmware : new String[]{"1.0.3","1.0.4"}) for (int vendor : new int[]{PlusGaia.V3,PlusGaia.LEGACY}) {
            ApplyTest.Device device = fixture(10,20,20,true);
            PlusUsbProtocol.Transport bt = new PlusUsbProtocol.Transport() {
                public void send(byte[] report) throws IOException {
                    byte[] frame = PlusGaia.encode(report,vendor);
                    ApplyTest.expect((frame[0] & 255)==0xf0 && (frame[1] & 255)==(vendor & 255));
                    byte[] raw = new byte[128];
                    raw[0] = 8;
                    raw[1] = (byte)(frame.length - 1);
                    raw[2] = (byte)128;
                    System.arraycopy(frame,2,raw,3,frame.length-2);
                    device.send(raw);
                }
                public byte[] receive(int timeout) throws IOException {
                    byte[] report = device.receive(timeout);
                    int prefix = vendor == PlusGaia.LEGACY ? 5 : 4;
                    byte[] frame = new byte[prefix + report.length - 4];
                    frame[0] = (byte)(vendor >> 8);
                    frame[1] = (byte)vendor;
                    frame[2] = report[2];
                    frame[3] = report[3];
                    System.arraycopy(report,4,frame,prefix,report.length-4);
                    return PlusGaia.decode(frame,vendor);
                }
            };
            PlusApply driver = new PlusApply(bt,new PlusUsbProtocol.Status(firmware,PlusPreset.Mode.LAYERED,null,null,80));
            byte[] initial = device.state.get(SPK);
            ApplyTest.expect(PlusChannelSwap.run(driver,ID,false,new Recovery()).swapped);
            checkChannels(device.state.get(SPK),initial);
            ApplyTest.expect(!PlusChannelSwap.run(driver,ID,true,new Recovery()).swapped);
            same(device.state.get(SPK),initial,"Bluetooth swap reversed");
        }
    }

    static void run() throws IOException {
        int count=0;
        for (int l=0;l<=20;l++) for (int r=0;r<=20;r++) {
            for (int main=0;main<=30-Math.max(l,r);main++) {
                exercise(main,l,r,true);
                count++;
            }
        }
        for (int main=0;main<=30;main++) exercise(main,20,0,false);
        interrupts();
        namedSlots();
        acrossModes();
        overwrittenSlotInterrupted();
        bluetooth();
        ApplyTest.Device d=fixture(0,0,0,true);
        Recovery storage=new Recovery();
        storage.fail=true;
        try { PlusChannelSwap.run(driver(d,"1.0.3",120),ID,false,storage); throw new AssertionError(); }
        catch (IOException expected) { ApplyTest.expect(d.writes==0); }
        try { PlusChannelSwap.run(driver(d,"1.0.3",120),ID,true,new Recovery()); throw new AssertionError(); }
        catch (IOException expected) { ApplyTest.expect(d.writes==0); }
        ApplyTest.Device flat=fixture(0,0,0,true);
        PlusPreset.Channel neutral=PlusPreset.Channel.flat();
        flat.state.put(SPK,PlusApply.preset(flat.state.get(SPK),new PlusPreset.Channel[]{neutral,neutral},20));
        byte[] empty=flat.state.get(SPK);
        ApplyTest.expect(PlusChannelSwap.run(driver(flat,"1.0.3",120),ID,false,new Recovery()).swapped);
        ApplyTest.expect(flat.writes==1 && flat.state.get(SELECTOR)[3]==9);
        same(flat.state.get(SPK),empty,"Empty symmetric SPK remains untouched");
        ApplyTest.Device geq=fixture(10,0,20,true);
        byte[] initial=geq.state.get(SPK);
        initial[0]&=~1;
        ApplyTest.expect(PlusChannelSwap.run(driver(geq,"1.0.3",120),ID,false,new Recovery()).swapped);
        checkChannels(geq.state.get(SPK),initial);
        System.out.println("PASS Plus output/SPK swap across "+count+" layered allocations and all 31 shared counts, USB and both Bluetooth frames, named slot restoration on 1.0.3 and 1.0.4, EQ mode changes between swaps, overwritten slots, and recovery failures.");
    }
}
