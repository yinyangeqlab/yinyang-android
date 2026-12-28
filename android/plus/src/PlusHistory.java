package com.yinyangeq.qudelixprobe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Undo and Redo for the three stages. A filter edit is a step of its own stage. A load is one step shared by
 * every stage it replaced, and returns the whole earlier draft: filters, names, library link and EQ mode.
 */
final class PlusHistory {
    static final int STAGES=3, STEPS=40, LOADS=8;
    private static final String LOAD="load:";
    /** Oldest step first. */
    final List<List<String>> undo=lists(), redo=lists();
    /** Whole drafts by number, oldest first. */
    final Map<String,Map<String,String>> loads=new LinkedHashMap<>();

    private static List<List<String>> lists() {
        List<List<String>> stages=new ArrayList<>();
        for(int i=0;i<STAGES;i++)stages.add(new ArrayList<>());
        return stages;
    }

    /** Either one stage's filters or a whole draft. */
    static final class Step {
        final String filters;
        final Map<String,String> draft;
        private Step(String filters,Map<String,String> draft) { this.filters=filters;this.draft=draft; }
    }

    static boolean isLoad(String step) { return step.startsWith(LOAD); }

    void edited(int stage,String previous) {
        push(undo.get(stage),previous);
        clear(redo,stage);
        prune();
    }

    /** One Undo on any of these stages brings the whole earlier draft back. */
    void replaced(Map<String,String> before,int... stages) {
        if(stages.length==0)return;
        String step=add(before);
        for(int stage:stages){clear(redo,stage);push(undo.get(stage),step);}
        prune();
    }

    /** Starts one stage over. Another stage that shares a load can still undo it. */
    void forget(int stage) {
        undo.get(stage).clear();clear(redo,stage);
        prune();
    }

    Step next(boolean back,int stage) {
        List<String> steps=(back?undo:redo).get(stage);
        if(steps.isEmpty())return null;
        String step=steps.get(steps.size()-1);
        return isLoad(step)?new Step(null,loads.get(step.substring(LOAD.length()))):new Step(step,null);
    }

    /** Call once the step from next() is in place. The filters and draft are the ones it replaced. */
    void moved(boolean back,int stage,String filters,Map<String,String> draft) {
        List<List<String>> from=back?undo:redo, to=back?redo:undo;
        List<String> steps=from.get(stage);
        String step=steps.get(steps.size()-1);
        if(isLoad(step)) {
            String opposite=add(draft);
            for(int other=0;other<STAGES;other++) {
                int at=from.get(other).indexOf(step);
                if(at<0)continue;
                // Later edits of another stage are part of the draft that Redo returns.
                List<String> all=from.get(other);
                all.subList(at,all.size()).clear();
                push(to.get(other),opposite);
            }
        }else{
            steps.remove(steps.size()-1);
            push(to.get(stage),filters);
        }
        prune();
    }

    /** After a channel swap every step belongs to the other ear. A step that cannot be read is dropped. */
    void exchangeEars() {
        for(List<List<String>> side:Arrays.asList(undo,redo)) {
            List<String> exchanged=new ArrayList<>();
            for(String step:side.get(1)) {
                String next=isLoad(step)?step:exchangeEars(step);
                if(next!=null)exchanged.add(next);
            }
            side.set(1,exchanged);
        }
        for(Map.Entry<String,Map<String,String>> load:loads.entrySet())load.setValue(exchangeEars(load.getValue()));
    }

    static String exchangeEars(String match) {
        try {
            PlusPreset.Channel[] ears=PlusPreset.parse(match,true,20);
            return PlusPreset.file(new PlusPreset.Channel[]{ears[1],ears[0]},20);
        } catch(IllegalArgumentException unreadable) { return null; }
    }

    /** Channel Match for the other storage order. Text without two ears, such as an empty stage, is unchanged. */
    static String onEars(String match,boolean swapped) {
        String exchanged=swapped?exchangeEars(match):null;
        return exchanged==null?match:exchanged;
    }

    static final String MATCH="match", MATCH_START="reload:1";

    /** The same draft with Channel Match and its starting filters on the other ears. */
    static Map<String,String> exchangeEars(Map<String,String> draft) {
        Map<String,String> next=new LinkedHashMap<>(draft);
        for(String key:new String[]{MATCH,MATCH_START}) {
            if(!next.containsKey(key))continue;
            String ears=exchangeEars(next.get(key));
            if(ears!=null)next.put(key,ears);
            else if(key.equals(MATCH_START))next.put(key,"");
        }
        return next;
    }

    /** One stage's filters in a whole draft. Main EQ and 30-band EQ trade places with the EQ mode. */
    private static String filters(Map<String,String> draft,int stage) {
        if(stage==1)return draft.get(MATCH);
        return draft.get((stage==0)==PlusPreset.Mode.LAYERED.name().equals(draft.get("mode"))?"shared":"inactiveMain");
    }

    /** The stages whose Undo returns the earlier draft: those that were loaded or changed, and all of them when the mode changed. */
    static int[] affected(Map<String,String> before,Map<String,String> after,int... loaded) {
        int[] stages=new int[STAGES];
        int count=0;
        if(!before.equals(after))for(int stage=0;stage<STAGES;stage++) {
            boolean touched=!before.get("mode").equals(after.get("mode"))
                    || !java.util.Objects.equals(filters(before,stage),filters(after,stage));
            for(int group:loaded)touched|=group==stage;
            if(touched)stages[count++]=stage;
        }
        return Arrays.copyOf(stages,count);
    }

    private String add(Map<String,String> draft) {
        long last=0;
        for(String id:loads.keySet())last=Math.max(last,Long.parseLong(id));
        String id=Long.toString(last+1);
        loads.put(id,new LinkedHashMap<>(draft));
        return LOAD+id;
    }

    private static void push(List<String> steps,String step) {
        while(steps.size()>=STEPS)steps.remove(0);
        steps.add(step);
    }

    /** After a new edit, a load that this stage could redo is gone for the others too. */
    private void clear(List<List<String>> side,int stage) {
        List<String> dropped=new ArrayList<>(side.get(stage));
        side.get(stage).clear();
        for(String step:dropped)if(isLoad(step))drop(side,step);
    }

    private static void drop(List<List<String>> side,String step) {
        for(List<String> steps:side) {
            int at=steps.indexOf(step);
            if(at>=0)steps.subList(0,at+1).clear();
        }
    }

    /** Also call after reading saved steps, which can name a draft that is no longer there. */
    void prune() {
        for(List<List<String>> side:Arrays.asList(undo,redo))for(List<String> steps:side)
            for(String step:new ArrayList<>(steps))
                if(isLoad(step) && !loads.containsKey(step.substring(LOAD.length())))drop(side,step);
        while(true) {
            loads.keySet().removeIf(id->!used(LOAD+id));
            if(loads.size()<=LOADS)return;
            String oldest=LOAD+loads.keySet().iterator().next();
            drop(undo,oldest);drop(redo,oldest);
        }
    }

    private boolean used(String step) {
        for(List<List<String>> side:Arrays.asList(undo,redo))for(List<String> steps:side)if(steps.contains(step))return true;
        return false;
    }
}
