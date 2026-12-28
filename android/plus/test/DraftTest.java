package com.yinyangeq.qudelixprobe;

import java.io.IOException;
import java.util.*;

/** The activity's hold, apply, load, keep and swap-finish decisions, with a simulated 5K Plus and saved settings. */
final class DraftTest {
    private static final PlusPreset.Mode MODE=PlusPreset.Mode.LAYERED;
    private static final PlusPreset.Channel FLAT=PlusPreset.Channel.flat();

    private static PlusPreset.Channel eq(int hz,int gain) {
        return new PlusPreset.Channel(-60,Collections.singletonList(new PlusPreset.Band(5,hz,gain,1434)));
    }

    /** One phone and one DAC. The settings outlive the screen, like SharedPreferences. */
    private static final class Phone {
        final Map<String,Object> saved=new HashMap<>();
        final ApplyTest.Device dac=new ApplyTest.Device();
        PlusPreset.Channel main;
        PlusSync.Verdict verdict;

        Phone(PlusPreset.Channel start) throws IOException {
            main=start;
            driver().apply(MODE,plan());
            save(new PlusHold(saved).received("start"));
            connect();
            ApplyTest.expect(verdict==PlusSync.Verdict.MATCHES && !new PlusHold(saved).waiting());
        }
        PlusApply driver() throws IOException {
            return new PlusApply(dac,new PlusUsbProtocol.Status("1.0.4",MODE,null,null,120));
        }
        PlusPreset.Banks plan() { return PlusPreset.playbackBanks(MODE,main,FLAT,FLAT); }
        void save(Map<String,Object> change) {
            for(Map.Entry<String,Object> entry:change.entrySet())
                if(entry.getValue()==null)saved.remove(entry.getKey());else saved.put(entry.getKey(),entry.getValue());
        }
        String now() throws IOException { return PlusSync.sound(driver().read(PlusApply.WORKING)); }
        boolean onDac() throws IOException { return PlusSync.matches(driver().read(PlusApply.WORKING),MODE,main,FLAT,FLAT); }
        void edit(PlusPreset.Channel next) { main=next;save(new PlusHold(saved).edited("edit","lease")); }
        /** Reads the DAC as a new screen does, and sends the draft only when that is allowed. */
        void connect() throws IOException {
            dac.lost=false;dac.failAt=0;dac.queue.clear();
            String now=now();
            verdict=new PlusHold(saved).judge(onDac(),now);
            if(verdict==PlusSync.Verdict.MATCHES)save(PlusHold.matched(now,"lease"));
            if(verdict==PlusSync.Verdict.SEND)send();
        }
        void send() throws IOException {
            long revision=new PlusHold(saved).revision(PlusHold.WAITING);
            Map<String,Object> start=new PlusHold(saved).begin(revision);
            ApplyTest.expect(start!=null);
            save(start);
            try { save(PlusHold.sent(driver().apply(MODE,plan(),(String)saved.get(PlusHold.VERIFIED)))); }
            catch(IOException failure) { save(new PlusHold(saved).stopped(revision,failure)); }
        }
    }

    private static void holds() throws IOException {
        // Keep on phone survives a screen that is rotated or stopped while the question is open.
        for(boolean online:new boolean[]{true,false}) {
            Phone phone=new Phone(eq(1000,20));
            phone.main=eq(3000,-40);
            phone.save(new PlusHold(phone.saved).received("library"));
            // No answer is recorded here. The next small edit must not send the imported draft.
            if(online)phone.connect();
            phone.edit(eq(3000,-41));
            int writes=phone.dac.writes;
            phone.connect();
            ApplyTest.expect(phone.verdict==PlusSync.Verdict.HOLD && phone.dac.writes==writes);
            ApplyTest.expect(new PlusHold(phone.saved).begin(new PlusHold(phone.saved).revision(PlusHold.WAITING))==null);
            // Use EQ or Apply phone draft sends it.
            phone.save(new PlusHold(phone.saved).chosen("library","lease",phone.now()));
            phone.connect();
            ApplyTest.expect(phone.verdict==PlusSync.Verdict.SEND && phone.onDac());
            phone.connect();
            ApplyTest.expect(phone.verdict==PlusSync.Verdict.MATCHES);
        }

        // Nothing was written: the edit still waits and goes out after reconnecting.
        Phone dropped=new Phone(eq(1000,20));
        dropped.edit(eq(1000,25));
        dropped.dac.lost=true;
        dropped.send();
        ApplyTest.expect(new PlusHold(dropped.saved).waiting() && !new PlusHold(dropped.saved).interrupted());
        dropped.connect();
        ApplyTest.expect(dropped.verdict==PlusSync.Verdict.SEND && dropped.onDac());

        // The write failed and the earlier EQ was read back: same.
        Phone restored=new Phone(eq(1000,20));
        restored.edit(eq(1000,25));
        String earlier=restored.now();
        restored.dac.badAckAt=restored.dac.fragmentCount+1;
        restored.send();
        ApplyTest.expect(earlier.equals(restored.now()) && new PlusHold(restored.saved).waiting());
        restored.connect();
        ApplyTest.expect(restored.verdict==PlusSync.Verdict.SEND && restored.onDac());

        // A newer edit made meanwhile keeps its own number.
        PlusHold newer=new PlusHold(Collections.singletonMap(PlusHold.WAITING,9L));
        ApplyTest.expect(!newer.stopped(8,new IOException()).containsKey(PlusHold.WAITING) && newer.begin(8)==null);

        // The link dropped inside the write: the listener decides, also after a restart.
        Phone partial=new Phone(eq(1000,20));
        partial.edit(eq(1000,25));
        partial.dac.failAt=partial.dac.writes+1;
        partial.send();
        ApplyTest.expect(new PlusHold(partial.saved).interrupted() && !new PlusHold(partial.saved).waiting());
        partial.connect();
        partial.edit(eq(1000,26));
        int writes=partial.dac.writes;
        partial.connect();
        ApplyTest.expect(partial.verdict==PlusSync.Verdict.HOLD && partial.dac.writes==writes);

        // Another app changed the EQ between the check and the write.
        Phone outside=new Phone(eq(1000,20));
        outside.edit(eq(1000,25));
        outside.dac.state.get(0x93)[12]^=2;
        writes=outside.dac.writes;
        outside.send();
        ApplyTest.expect(outside.dac.writes==writes && new PlusHold(outside.saved).waiting());
        outside.connect();
        ApplyTest.expect(outside.verdict==PlusSync.Verdict.HOLD);

        // A verified EQ stays verified through a channel swap, and an unverified one stays unverified.
        PlusHold known=new PlusHold(Collections.singletonMap(PlusHold.VERIFIED,"a"));
        ApplyTest.expect("b".equals(known.swapped("a","b").get(PlusHold.VERIFIED)) && known.swapped("c","b").isEmpty());
    }

    private static String file(PlusPreset.Channel... channels) { return PlusPreset.file(channels,channels.length==2?20:30); }

    private static Map<String,String> draft(String name,PlusPreset.Mode mode,String main,String match) {
        Map<String,String> draft=new LinkedHashMap<>();
        draft.put("name",name);draft.put("usrName",name+" main");draft.put("spkName",name+" match");
        draft.put("mode",mode.name());draft.put("shared",main);draft.put(PlusHistory.MATCH,match);draft.put("tuningId","id-"+name);
        return draft;
    }

    private static void history() {
        String a=file(eq(1000,20)), b=file(eq(2000,-15)), left=file(eq(500,10),eq(700,-10)), right=file(eq(700,-10),eq(500,10));
        Map<String,String> phone=draft("Phone",PlusPreset.Mode.LAYERED,a,left), device=draft("Device",PlusPreset.Mode.SHARED,b,right);

        // An unsent draft with earlier edits is replaced by a pair. One Undo on either stage returns all of it.
        for(int stage=0;stage<2;stage++) {
            PlusHistory h=new PlusHistory();
            h.edited(0,"older main");h.edited(1,"older match");
            h.replaced(phone,0,1);
            h.edited(1-stage,"edit after the load");
            ApplyTest.expect(phone.equals(h.next(true,stage).draft));
            h.moved(true,stage,b,device);
            ApplyTest.expect("older main".equals(h.next(true,0).filters) && "older match".equals(h.next(true,1).filters));
            // Redo from either stage brings back the load with everything done to it.
            ApplyTest.expect(device.equals(h.next(false,0).draft) && device.equals(h.next(false,1).draft));
            h.moved(false,1-stage,a,phone);
            ApplyTest.expect(h.next(false,0)==null && h.next(false,1)==null && phone.equals(h.next(true,0).draft));
            ApplyTest.expect(h.loads.size()==1);
        }

        // A load of one stage leaves the other stage's own steps alone. A new edit ends Redo for every stage of a load.
        PlusHistory h=new PlusHistory();
        h.edited(1,"match step");
        h.replaced(phone,0);
        ApplyTest.expect("match step".equals(h.next(true,1).filters));
        h.replaced(device,0,1);
        h.moved(true,0,a,phone);
        h.edited(1,left);
        ApplyTest.expect(h.next(false,0)==null && h.next(false,1)==null && phone.equals(h.next(true,0).draft) && h.loads.size()==1);

        // Saving a preset starts its own stage over only.
        h.replaced(device,0,1);
        h.forget(0);
        ApplyTest.expect(h.next(true,0)==null && device.equals(h.next(true,1).draft));

        // Old steps and drafts are dropped together, and a step never points at a missing draft.
        h=new PlusHistory();
        for(int i=0;i<100;i++){h.replaced(draft("Load "+i,MODE,a,left),i%3);if(i%2==0)h.edited(i%3,"edit "+i);}
        ApplyTest.expect(h.loads.size()==PlusHistory.LOADS);
        for(int stage=0;stage<3;stage++)for(String step:h.undo.get(stage))
            ApplyTest.expect(!PlusHistory.isLoad(step) || h.loads.containsKey(step.substring(5)));
        h.loads.clear();h.prune();
        for(int stage=0;stage<3;stage++)for(String step:h.undo.get(stage))ApplyTest.expect(!PlusHistory.isLoad(step));

        // After a channel swap, every reachable Channel Match belongs to the other ear. Twice is where it started.
        h=new PlusHistory();
        Map<String,String> starting=new LinkedHashMap<>(phone);
        starting.put(PlusHistory.MATCH_START,right);
        h.edited(1,left);h.replaced(starting,0,1);h.edited(1,right);h.edited(0,a);h.edited(1,"damaged");
        h.exchangeEars();
        ApplyTest.expect(left.equals(h.next(true,1).filters) && a.equals(h.next(true,0).filters));
        Map<String,String> swapped=h.loads.values().iterator().next();
        ApplyTest.expect(right.equals(swapped.get(PlusHistory.MATCH)) && left.equals(swapped.get(PlusHistory.MATCH_START))
                && a.equals(swapped.get("shared")) && "Phone".equals(swapped.get("name")));
        ApplyTest.expect(PlusHistory.exchangeEars(swapped).equals(starting));
        // The names and the 30-band filters stay. Only the ears move, also while 30-band EQ plays.
        ApplyTest.expect(PlusHistory.exchangeEars(device).equals(draft("Device",PlusPreset.Mode.SHARED,b,left)));
        // A phone preset or file keeps each filter on its ear while the outputs are swapped, in and out.
        ApplyTest.expect(left.equals(PlusHistory.onEars(left,false)) && right.equals(PlusHistory.onEars(left,true)));
        ApplyTest.expect(left.equals(PlusHistory.onEars(PlusHistory.onEars(left,true),true)) && PlusHistory.onEars("",true).isEmpty());
    }

    private static void affected() {
        String a=file(eq(1000,20)), b=file(eq(2000,-15)), left=file(eq(500,10),eq(700,-10)), right=file(eq(700,-10),eq(500,10));
        Map<String,String> before=draft("Phone",PlusPreset.Mode.LAYERED,a,left);
        before.put("inactiveMain",b);
        ApplyTest.expect(PlusHistory.affected(before,new LinkedHashMap<>(before),0).length==0);
        Map<String,String> after=new LinkedHashMap<>(before);
        after.put("shared",b);
        ApplyTest.expect(Arrays.equals(PlusHistory.affected(before,after,0),new int[]{0}));
        // Saving Channel Match to a slot also takes over the Main EQ on the DAC. Its Undo covers both.
        ApplyTest.expect(Arrays.equals(PlusHistory.affected(before,after,1),new int[]{0,1}));
        after=new LinkedHashMap<>(before);
        after.put("inactiveMain",a);
        ApplyTest.expect(Arrays.equals(PlusHistory.affected(before,after),new int[]{2}));
        // The mode is part of the draft, so Undo has to be there whichever stage is on screen.
        after=draft("Phone",PlusPreset.Mode.SHARED,b,left);
        after.put("inactiveMain",a);
        ApplyTest.expect(Arrays.equals(PlusHistory.affected(before,after,2),new int[]{0,1,2}));
        // A name alone still belongs to the loaded stage.
        after=new LinkedHashMap<>(before);
        after.put("spkName","Other");
        ApplyTest.expect(Arrays.equals(PlusHistory.affected(before,after,1),new int[]{1}));
    }

    static void run() throws IOException {
        holds();
        history();
        affected();
        System.out.println("PASS held and waiting drafts across restarts, failed and interrupted sends, undo of whole loads, and drafts after a channel swap.");
    }
}
