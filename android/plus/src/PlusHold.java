package com.yinyangeq.qudelixprobe;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the phone draft may do without asking: go to the 5K Plus by itself, or wait for the listener.
 * Each method returns the settings to save in one commit. A null value removes a setting.
 */
final class PlusHold {
    static final String DRAFT="draft", LEASE="editLease", EDIT="editRevision";
    /** The edit that still has to reach the DAC. */
    static final String WAITING="pendingRevision";
    /** The filters this app last read back from the DAC. */
    static final String VERIFIED="verifiedDeviceEq";
    /** The listener has not chosen to send this draft. */
    static final String KEPT="draftKeptOnPhone";
    /** A write started and its result was never confirmed. */
    static final String OPEN="applyInterrupted";

    private final Map<String,?> stored;

    PlusHold(Map<String,?> stored) { this.stored=stored; }

    long revision(String key) {
        Object value=stored.get(key);
        return value instanceof Number?((Number)value).longValue():0;
    }
    private boolean set(String key) { return Boolean.TRUE.equals(stored.get(key)); }
    boolean waiting() { return stored.containsKey(WAITING); }
    boolean interrupted() { return set(OPEN); }

    Map<String,Object> edited(String draft,String lease) {
        Map<String,Object> change=new LinkedHashMap<>();
        long next=revision(EDIT)+1;
        change.put(DRAFT,draft);change.put(LEASE,lease);
        change.put(EDIT,next);change.put(WAITING,next);
        return change;
    }

    /** A whole draft arrived that the listener has not chosen to hear. The hold is saved with it, before any question is asked. */
    Map<String,Object> received(String draft) {
        Map<String,Object> change=new LinkedHashMap<>();
        change.put(DRAFT,draft);change.put(EDIT,revision(EDIT)+1);
        change.put(WAITING,null);change.put(KEPT,true);
        return change;
    }

    /** The listener chose this draft over the EQ on the DAC. Without one, nothing different was seen there. */
    Map<String,Object> chosen(String draft,String lease,String replacing) {
        Map<String,Object> change=edited(draft,lease);
        change.put(KEPT,null);
        if(replacing!=null){change.put(VERIFIED,replacing);change.put(OPEN,null);}
        return change;
    }

    PlusSync.Verdict judge(boolean matches,String now) {
        Object verified=stored.get(VERIFIED);
        return PlusSync.judge(matches,waiting(),set(KEPT),interrupted(),now,verified==null?null:verified.toString());
    }

    /** The DAC was read and holds this draft. */
    static Map<String,Object> matched(String now,String lease) {
        Map<String,Object> change=new LinkedHashMap<>();
        change.put(VERIFIED,now);change.put(LEASE,lease);
        for(String settled:new String[]{WAITING,KEPT,OPEN})change.put(settled,null);
        return change;
    }

    /** Null when a newer edit took over or the draft is held. Otherwise saved before the first write. */
    Map<String,Object> begin(long revision) {
        if(revision(WAITING)!=revision || set(KEPT) || interrupted())return null;
        Map<String,Object> change=new LinkedHashMap<>();
        change.put(WAITING,null);change.put(OPEN,true);
        return change;
    }

    static Map<String,Object> sent(String verified) {
        Map<String,Object> change=new LinkedHashMap<>();
        change.put(VERIFIED,verified);change.put(OPEN,null);
        return change;
    }

    /** Only an unconfirmed write stays open. After every other failure the DAC has its earlier EQ, so the edit waits again. */
    Map<String,Object> stopped(long revision,IOException failure) {
        Map<String,Object> change=new LinkedHashMap<>();
        if(failure instanceof PlusApply.Interrupted)return change;
        change.put(OPEN,null);
        if(!waiting())change.put(WAITING,revision);
        return change;
    }

    /** A verified channel swap exchanged the active filters. An EQ that was verified before it still is. */
    Map<String,Object> swapped(String before,String after) {
        Map<String,Object> change=new LinkedHashMap<>();
        if(before.equals(stored.get(VERIFIED)))change.put(VERIFIED,after);
        return change;
    }
}
