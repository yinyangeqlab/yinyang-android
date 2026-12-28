package com.yinyangeq.qudelixprobe;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Compares the phone draft with the filters the 5K Plus is using, so a draft never replaces edits made elsewhere. */
final class PlusSync {
    enum Verdict { MATCHES, SEND, HOLD }

    static final class Changed extends IOException {
        Changed() { super("The EQ on the 5K Plus changed outside this app. Nothing was sent."); }
    }

    /** True while an active bank holds graphic EQ. It uses the same registers, but its sliders are not parametric filters. */
    static boolean graphic(Map<Integer,byte[]> working) {
        int mode=mode(working);
        return mode!=1 && ((working.get(0x93)[0]&1)==0 || (working.get(0xa3)[0]&1)==0) || mode==1 && (working.get(0xb3)[0]&1)==0;
    }

    private static int mode(Map<Integer,byte[]> working) { return (working.get(0x80)[0]&255)>>>4; }

    /** Identifies the active filters. Slot selection and the on/off switches leave it unchanged. */
    static String sound(Map<Integer,byte[]> working) {
        try {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            int mode=mode(working);
            digest.update((byte)mode);
            if(mode!=1){digest.update(working.get(0x93));digest.update(working.get(0xa3));}
            if(mode!=0)digest.update(working.get(0xb3));
            return Base64.getEncoder().encodeToString(digest.digest());
        } catch(NoSuchAlgorithmException missing) { throw new AssertionError(missing); }
    }

    static boolean matches(Map<Integer,byte[]> working,PlusPreset.Mode mode,PlusPreset.Channel main,
                           PlusPreset.Channel left,PlusPreset.Channel right) {
        if(mode(working)!=mode.ordinal())return false;
        // A loaded slot arrives exactly as stored. Edits from this app also carry the headroom adjustment.
        return holds(working,mode,main,left,right,false) || holds(working,mode,main,left,right,true);
    }

    /** True while Channel Match sits on the outputs exactly as in the draft. In 30-band EQ it is stored but silent. */
    static boolean sameEars(Map<Integer,byte[]> working,PlusPreset.Mode mode,PlusPreset.Channel main,
                            PlusPreset.Channel left,PlusPreset.Channel right) {
        if(mode==PlusPreset.Mode.LAYERED)return matches(working,mode,main,left,right);
        try { return bank(working,1,left,right); }
        catch(IllegalArgumentException | IOException unreadable) { return false; }
    }

    /** The draft was made for the other routing, and the filters on the DAC do not show that it still fits. */
    static boolean turned(Boolean known,boolean now,boolean sameEars) { return known!=null && known!=now && !sameEars; }

    private static boolean holds(Map<Integer,byte[]> working,PlusPreset.Mode mode,PlusPreset.Channel main,
                                 PlusPreset.Channel left,PlusPreset.Channel right,boolean playback) {
        try {
            PlusPreset.Banks plan=playback?PlusPreset.playbackBanks(mode,main,left,right)
                    :PlusPreset.banks(mode,main,left,right,false);
            if(mode==PlusPreset.Mode.SHARED)return bank(working,2,plan.user);
            return bank(working,0,plan.user) && bank(working,1,plan.match);
        } catch(IllegalArgumentException | IOException unreadable) { return false; }
    }

    private static boolean bank(Map<Integer,byte[]> working,int group,PlusPreset.Channel... wanted) throws IOException {
        byte[] raw=working.get(PlusLibrary.base(group)+3);
        if((raw[0]&1)==0)return false;
        PlusPreset.Channel[] actual=PlusLibrary.decode(group,raw);
        for(int ear=0;ear<wanted.length;ear++) {
            List<PlusPreset.Band> a=actual[ear].bands, b=wanted[ear].bands;
            if(actual[ear].preamp!=wanted[ear].preamp || a.size()!=b.size())return false;
            for(int i=0;i<a.size();i++) {
                PlusPreset.Band x=a.get(i), y=b.get(i);
                if(x.type!=y.type || x.hz!=y.hz || x.gain!=y.gain || x.q!=y.q)return false;
            }
        }
        return true;
    }

    /** A waiting edit may continue only from the EQ this app last verified. Everything else needs the listener's choice. */
    static Verdict judge(boolean matches,boolean waiting,boolean keptOnPhone,boolean interrupted,String now,String lastVerified) {
        if(matches)return Verdict.MATCHES;
        return waiting && !keptOnPhone && !interrupted && now.equals(lastVerified)?Verdict.SEND:Verdict.HOLD;
    }
}
