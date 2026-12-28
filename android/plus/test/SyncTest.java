package com.yinyangeq.qudelixprobe;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

final class SyncTest {
    private static PlusPreset.Channel bands(int count,int hz,int preamp) {
        return new PlusPreset.Channel(preamp,Collections.nCopies(count,new PlusPreset.Band(5,hz,30,717)));
    }

    private static PlusApply driver(ApplyTest.Device device) throws IOException {
        return new PlusApply(device,new PlusUsbProtocol.Status("1.0.4",PlusPreset.Mode.LAYERED,null,null,120));
    }

    static void run() throws IOException {
        // The reference journey EQ: -4.0 dB, three filters, right ear -1.0 dB with one filter.
        PlusPreset.Channel main=new PlusPreset.Channel(-40,Arrays.asList(new PlusPreset.Band(5,105,30,717),
                new PlusPreset.Band(5,2800,-25,1434),new PlusPreset.Band(4,10000,15,717)));
        PlusPreset.Channel left=PlusPreset.Channel.flat();
        PlusPreset.Channel right=new PlusPreset.Channel(-10,Collections.singletonList(new PlusPreset.Band(5,6000,-10,3072)));
        for(PlusPreset.Mode mode:PlusPreset.Mode.values()) {
            ApplyTest.Device device=new ApplyTest.Device();
            PlusApply apply=driver(device);
            String earlier=PlusSync.sound(apply.read(PlusApply.WORKING));
            ApplyTest.expect(!PlusSync.matches(apply.read(PlusApply.WORKING),mode,main,left,right));
            String verified=apply.apply(mode,PlusPreset.playbackBanks(mode,main,left,right),earlier);
            ApplyTest.expect(verified.equals(PlusSync.sound(apply.read(PlusApply.WORKING))) && !verified.equals(earlier));
            ApplyTest.expect(PlusSync.matches(apply.read(PlusApply.WORKING),mode,main,left,right));
            // Switches and slot selection are not a different EQ.
            for(int id:new int[]{0x90,0xa0,0xb0}){device.state.get(id)[0]^=16;device.state.get(id)[3]=5;}
            ApplyTest.expect(verified.equals(PlusSync.sound(apply.read(PlusApply.WORKING))));
            ApplyTest.expect(PlusSync.matches(apply.read(PlusApply.WORKING),mode,main,left,right));
            // One changed preamp step elsewhere is.
            byte[] outside=device.state.get(mode==PlusPreset.Mode.LAYERED?0xa3:0xb3);
            outside[12]^=1;
            int writes=device.writes;
            try{apply.apply(mode,PlusPreset.playbackBanks(mode,main,left,right),verified);throw new AssertionError("Overwrote an outside edit");}
            catch(PlusSync.Changed kept){ApplyTest.expect(device.writes==writes);}
            ApplyTest.expect(!PlusSync.matches(apply.read(PlusApply.WORKING),mode,main,left,right));
        }
        // Another phone swapped the outputs and exchanged the match filters. The draft follows, unless only the routing moved.
        ApplyTest.Device elsewhere=new ApplyTest.Device();
        driver(elsewhere).apply(PlusPreset.Mode.LAYERED,PlusPreset.playbackBanks(PlusPreset.Mode.LAYERED,main,right,left));
        Map<Integer,byte[]> exchanged=driver(elsewhere).read(PlusApply.WORKING);
        boolean stale=PlusSync.sameEars(exchanged,PlusPreset.Mode.LAYERED,main,left,right);
        ApplyTest.expect(!stale && PlusSync.turned(false,true,stale) && PlusSync.matches(exchanged,PlusPreset.Mode.LAYERED,main,right,left));
        boolean fits=PlusSync.sameEars(exchanged,PlusPreset.Mode.LAYERED,main,right,left);
        ApplyTest.expect(fits && !PlusSync.turned(false,true,fits));
        // A draft from a version that did not record the routing stays as it is.
        ApplyTest.expect(!PlusSync.turned(null,true,false) && !PlusSync.turned(true,true,false));

        // Graphic EQ is named as such. Only the banks that play count, and applying a draft returns to parametric EQ.
        for(PlusPreset.Mode mode:PlusPreset.Mode.values())for(int bank:new int[]{0x93,0xa3,0xb3}) {
            ApplyTest.Device sliders=new ApplyTest.Device();
            PlusApply apply=driver(sliders);
            apply.apply(mode,PlusPreset.playbackBanks(mode,main,left,right));
            for(int other:new int[]{0x93,0xa3,0xb3})sliders.state.get(other)[0]|=1;
            ApplyTest.expect(!PlusSync.graphic(apply.read(PlusApply.WORKING)));
            sliders.state.get(bank)[0]&=~1;
            boolean playing=(bank==0xb3)==(mode==PlusPreset.Mode.SHARED);
            ApplyTest.expect(PlusSync.graphic(apply.read(PlusApply.WORKING))==playing);
            ApplyTest.expect(PlusSync.matches(apply.read(PlusApply.WORKING),mode,main,left,right)!=playing);
            apply.apply(mode,PlusPreset.playbackBanks(mode,main,left,right));
            ApplyTest.expect(!PlusSync.graphic(apply.read(PlusApply.WORKING)));
            ApplyTest.expect(PlusSync.matches(apply.read(PlusApply.WORKING),mode,main,left,right));
        }
        // Loading a slot shows the stored filters in the draft, without the headroom adjustment of a live edit.
        ApplyTest.Device loud=new ApplyTest.Device();
        PlusPreset.Channel hot=bands(12,1000,0), ear=bands(3,4000,20);
        driver(loud).apply(PlusPreset.Mode.LAYERED,PlusPreset.banks(PlusPreset.Mode.LAYERED,hot,ear,ear,false));
        ApplyTest.expect(PlusSync.matches(driver(loud).read(PlusApply.WORKING),PlusPreset.Mode.LAYERED,hot,ear,ear));
        ApplyTest.expect(!PlusSync.matches(driver(loud).read(PlusApply.WORKING),PlusPreset.Mode.SHARED,hot,ear,ear));

        // The link drops during each write: the draft waits for the listener, and applying it again finishes the job.
        for(int write=1;write<=4;write++) {
            ApplyTest.Device cut=new ApplyTest.Device();
            String before=PlusSync.sound(driver(cut).read(PlusApply.WORKING));
            PlusPreset.Banks plan=PlusPreset.playbackBanks(PlusPreset.Mode.LAYERED,main,left,right);
            cut.failAt=write;
            try{driver(cut).apply(PlusPreset.Mode.LAYERED,plan,before);throw new AssertionError("Dropped link reported success");}
            catch(PlusApply.Interrupted expected){ApplyTest.expect(cut.writes==write);}
            cut.lost=false;
            java.util.Map<Integer,byte[]> live=driver(cut).read(PlusApply.WORKING);
            String now=PlusSync.sound(live);
            boolean same=PlusSync.matches(live,PlusPreset.Mode.LAYERED,main,left,right);
            ApplyTest.expect(PlusSync.judge(same,false,false,true,now,before)==(same?PlusSync.Verdict.MATCHES:PlusSync.Verdict.HOLD));
            driver(cut).apply(PlusPreset.Mode.LAYERED,plan,now);
            ApplyTest.expect(PlusSync.matches(driver(cut).read(PlusApply.WORKING),PlusPreset.Mode.LAYERED,main,left,right));
        }

        ApplyTest.expect(PlusSync.judge(true,true,true,true,"a",null)==PlusSync.Verdict.MATCHES);
        ApplyTest.expect(PlusSync.judge(false,true,false,false,"a","a")==PlusSync.Verdict.SEND);
        ApplyTest.expect(PlusSync.judge(false,true,false,false,"a","b")==PlusSync.Verdict.HOLD);
        ApplyTest.expect(PlusSync.judge(false,true,false,false,"a",null)==PlusSync.Verdict.HOLD); // Upgraded app, nothing verified yet.
        ApplyTest.expect(PlusSync.judge(false,false,false,false,"a","a")==PlusSync.Verdict.HOLD);
        ApplyTest.expect(PlusSync.judge(false,true,true,false,"a","a")==PlusSync.Verdict.HOLD);
        ApplyTest.expect(PlusSync.judge(false,true,false,true,"a","a")==PlusSync.Verdict.HOLD);

        for(PlusSupport feature:PlusSupport.values()) {
            for(String unknown:new String[]{null,"","1.0.2","1.0.5","1.0.40","2.0.0"})ApplyTest.expect(!feature.on(unknown));
            ApplyTest.expect(feature.on("1.0.3"));
            PlusUsbProtocol.Status next=new PlusUsbProtocol.Status("1.0.5",PlusPreset.Mode.LAYERED,null,null,120);
            ApplyTest.expect(!feature.on(next) && feature.blocker(next).contains("1.0.5"));
        }
        ApplyTest.expect(PlusSupport.unavailable("1.0.3").isEmpty() && PlusSupport.unavailable("1.0.5").startsWith("Live EQ"));
        ApplyTest.expect(PlusSupport.CHANNEL_SWAP.on("1.0.4") && !PlusSupport.PAIRING.on("1.0.4") && !PlusSupport.USB_INPUT.on("1.0.4"));
        System.out.println("PASS draft and device comparison, outside edits kept, waiting edits judged, per-operation firmware support.");
    }
}
