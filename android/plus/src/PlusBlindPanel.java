package com.yinyangeq.qudelixprobe;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.util.Base64;
import android.widget.*;
import org.json.*;
import java.io.IOException;
import java.util.*;

/** Setup stays in the device's private workspace. Screen readers see the same blind labels as listeners. */
final class PlusBlindPanel implements PlusBlindRound.Journal {
    static final int FIRST_FILE=15, SECOND_FILE=16;
    static final String ROUND="plusBlindRoundV1";
    private static final String PRESET_FLOW="presetAuditionFlow";
    private static final String PREVIEW="presetSinglePreview";
    private static final String MATCH="blindMatchLevels";
    private static final String LIVE="@device", EDITOR="@editor";
    private final PlusActivity host;
    private final SharedPreferences prefs;
    String notice="";
    private boolean conflict, canContinueUnmatched;

    PlusBlindPanel(PlusActivity host, SharedPreferences prefs) { this.host=host;this.prefs=prefs; }
    boolean active() { return prefs.contains(ROUND); }
    boolean previewing() { return prefs.getBoolean(PREVIEW,false); }
    public void save(byte[] bytes) throws IOException {
        if(!prefs.edit().putString(ROUND,Base64.encodeToString(bytes,Base64.NO_WRAP)).commit())
            throw new IOException("The comparison could not be saved safely on this phone.");
    }
    public void clear() throws IOException {
        if(!prefs.edit().remove(ROUND).remove(PREVIEW).remove(PRESET_FLOW).commit()) throw new IOException("The working EQ was verified. Retry to clear the saved round.");
    }
    private PlusBlindRound read() throws IOException {
        String value=prefs.getString(ROUND,null);
        if(value==null)throw new IOException("This comparison has already ended.");
        try {return PlusBlindRound.read(Base64.decode(value,Base64.DEFAULT));}
        catch(IllegalArgumentException e){throw new IOException("The saved comparison could not be opened.",e);}
    }

    private String sourceKey(int slot) {return "blindSource"+slot;}
    private String value(int slot){return prefs.getString(sourceKey(slot), slot==0?LIVE:EDITOR);}
    private String label(String value) {
        if(LIVE.equals(value))return "Starting device EQ";
        if(EDITOR.equals(value))return "Current editor draft";
        try{return new JSONObject(value).getString("name");}
        catch(JSONException e){return "Choose a source again";}
    }
    private PlusBlindRound.Choice choice(String value,String editor) throws IOException {
        if(LIVE.equals(value))return PlusBlindRound.Choice.device();
        boolean draft=EDITOR.equals(value);
        try {
            JSONObject data=PlusActivity.forDevice(new JSONObject(draft?editor:value),prefs.getBoolean("channelsSwapped",false));
            PlusPreset.Mode mode=PlusPreset.Mode.valueOf(data.getString("mode"));
            PlusPreset.Channel main=PlusPreset.parse(data.getString("shared"),false,30)[0];
            PlusPreset.Channel[] ears=mode==PlusPreset.Mode.LAYERED?
                    PlusPreset.parse(data.getString("match"),true,20):new PlusPreset.Channel[]{PlusPreset.Channel.flat(),PlusPreset.Channel.flat()};
            String name=data.optString("name","");
            if(draft)name=name.isEmpty()?"Editor draft":"Editor draft · "+name;
            return new PlusBlindRound.Choice(name,mode,PlusPreset.banks(mode,main,ears[0],ears[1],true));
        } catch(JSONException | IllegalArgumentException error){throw new IOException("Choose a supported Plus PEQ. "+error.getMessage(),error);}
    }
    private void select(int slot){
        List<String> titles=new ArrayList<>(Arrays.asList("Starting device EQ","Current editor draft","Import Main EQ file…"));
        List<String> named=new ArrayList<>();
        for(String key:prefs.getAll().keySet())if(key.startsWith("preset:"))named.add(key.substring(7));
        named.sort(String.CASE_INSENSITIVE_ORDER);
        titles.addAll(named);
        new AlertDialog.Builder(host).setTitle("Select source "+(slot+1)).setItems(titles.toArray(new String[0]),(dialog,index)->{
            if(index==2){host.blindFile(slot);return;}
            String selected=index==0?LIVE:index==1?EDITOR:prefs.getString("preset:"+named.get(index-3),null);
            if(selected!=null&&!active()){prefs.edit().putString(sourceKey(slot),selected).apply();notice="";canContinueUnmatched=false;host.refreshBlind();}
        }).setNegativeButton("Cancel",null).show();
    }

    void file(int slot,String name,String input) throws IOException {
        if(active())throw new IOException("End the active round before changing its sources.");
        try {
            PlusPreset.Channel main=PlusPreset.parse(input,false,30)[0];
            String selected=new JSONObject().put("name",name).put("mode",PlusPreset.Mode.SHARED.name())
                    .put("shared",PlusPreset.file(new PlusPreset.Channel[]{main},30)).toString();
            prefs.edit().putString(sourceKey(slot),selected).apply();
            notice="";canContinueUnmatched=false;host.refreshBlind();
        } catch(IllegalArgumentException | JSONException error){throw new IOException(error.getMessage(),error);}
    }
    void generatedFits(String payload) throws IOException {
        if(active())throw new IOException("End the active round before changing its sources.");
        try {
            FitPair fits = new FitPair(payload);
            SharedPreferences.Editor edit = prefs.edit();
            for (int i = 0; i < 2; i++) {
                PlusPreset.Mode mode = fits.match[i].isEmpty() ? PlusPreset.Mode.SHARED : PlusPreset.Mode.LAYERED;
                JSONObject preset = new JSONObject().put("name",fits.names[i]).put("mode",mode.name())
                        .put("shared",fits.main[i]).put("match",fits.match[i]).put(PlusActivity.BY_EAR,true);
                choice(preset.toString(), "");
                edit.putString(sourceKey(i), preset.toString());
            }
            if(!edit.commit())throw new IOException("Could not save the comparison sources.");
            canContinueUnmatched=false;
            notice = "Two generated presets ready.";
        } catch(JSONException error) {throw new IOException("Could not read these generated presets.",error);}
    }
    void fromPreset(String name,String payload,boolean preview) throws IOException {
        if(active())throw new IOException("End and restore the current comparison first.");
        try {
            String preset=new JSONObject(payload).put("name",name).toString();
            choice(preset,"");
            if(!prefs.edit().putString(sourceKey(0),LIVE).putString(sourceKey(1),preset)
                    .putBoolean(PRESET_FLOW,true).putBoolean(PREVIEW,preview).commit())
                throw new IOException("The comparison setup could not be saved.");
            notice="";canContinueUnmatched=false;
        } catch(JSONException error){throw new IOException("The phone preset could not be opened.",error);}
    }

    void abandonPresetSetup(){
        if(!active()){
            prefs.edit().remove(PRESET_FLOW).remove(PREVIEW).apply();
            canContinueUnmatched=false;
        }
    }

    void startPresetPreview(){start(true,false);}

    private void saveChoice(PlusBlindRound state){
        try{
            int winner=state.round.source(state.round.favorite);
            String payload=value(winner);
            if(LIVE.equals(payload)){
                Map<Integer,byte[]> starting=state.startingEq();
                boolean layered=((starting.get(0x80)[0]&255)>>>4)==0;
                int physical=layered?0:2;
                PlusPreset.Channel[] main=PlusLibrary.decode(physical,starting.get(PlusLibrary.base(physical)+3));
                PlusPreset.Channel[] match=layered?PlusLibrary.decode(1,starting.get(0xa3)):
                        new PlusPreset.Channel[]{PlusPreset.Channel.flat(),PlusPreset.Channel.flat()};
                payload=new JSONObject().put("name",state.names[winner])
                        .put("mode",(layered?PlusPreset.Mode.LAYERED:PlusPreset.Mode.SHARED).name())
                        .put("shared",PlusPreset.file(main,30)).put("match",PlusPreset.file(match,20)).toString();
            }
            saveAs(payload);
        }catch(IOException | JSONException error){host.blindMessage(error.getMessage());}
    }

    /** Restores the starting EQ first, so a canceled save never leaves the audition playing. */
    private void saveAs(String payload){
        new AlertDialog.Builder(host).setTitle("Save this EQ")
                .setItems(new String[]{"On this phone","On 5K Plus"},(dialog,index)->end(()->host.saveAudition(payload,index==1)))
                .setNegativeButton("Cancel",null).show();
    }

    private void button(LinearLayout parent,String label,boolean primary,boolean enabled,Runnable action){
        Button b=primary?CompanionActions.primary(host,label,action):CompanionActions.secondary(host,label,action);
        b.setEnabled(enabled);host.add(parent,b,5);
    }
    private void pair(LinearLayout parent,String left,String right,boolean enabled,java.util.function.IntConsumer click){
        LinearLayout row=host.row();host.add(parent,row,5);
        for(int i=0;i<2;i++){
            final int side=i;Button b=CompanionActions.secondary(host,i==0?left:right,()->click.accept(side));
            b.setEnabled(enabled);host.shareRow(row,b,i==0);
        }
    }
    void render(LinearLayout body,boolean ready,boolean busy) {
        boolean preview=prefs.getBoolean(PREVIEW,false);
        host.add(body,host.text(preview?"Preset Preview":"Blind Comparison",26,LabStyle.INK,true),8);
        String modeled="Estimates stereo PEQ level at 48 kHz and turns levels down to match. Hardware volume stays fixed.";
        String unchecked="Hardware volume stays fixed. The two EQs can have different playback levels.";
        if(!active() && preview){
            host.add(body,host.text(label(value(1)),19,LabStyle.INK,true),8);
            button(body,"Preview without saving",true,ready&&!busy,this::startPresetPreview);
        }else if(!active()){
            host.add(body,host.text("Choose two EQs. Their A and B labels are shuffled for each round.",15,LabStyle.MUTED,false),8);
            for(int i=0;i<2;i++){final int slot=i;button(body,"Source "+(i+1)+" · "+label(value(i)),false,!busy,()->select(slot));}
            Switch toggle=new Switch(host);toggle.setText("Loudness match");LabStyle.toggle(toggle);
            toggle.setChecked(prefs.getBoolean(MATCH,true));toggle.setEnabled(!busy);
            toggle.setOnCheckedChangeListener((v,on)->{
                prefs.edit().putBoolean(MATCH,on).apply();
                notice="";canContinueUnmatched=false;host.refreshBlind();
            });host.add(body,toggle,8);
            host.add(body,host.text(toggle.isChecked()?modeled:unchecked,14,LabStyle.MUTED,false),6);
            if(canContinueUnmatched){
                CompanionPresetPicker.detail(body,notice);
                CompanionPresetPicker.detail(body,"The two EQs may sound different in volume. Your hardware volume stays fixed.");
                button(body,"Continue without loudness match",true,ready&&!busy,()->start(false,false));
            }else button(body,"Start blind round",true,ready&&!busy,this::start);
        }else try{
            PlusBlindRound state=read();
            if(preview){
                host.add(body,host.text(label(value(1)),19,LabStyle.INK,true),8);
                host.add(body,host.text(state.interrupted()?"This preview was interrupted, so the sound on your 5K Plus may be incomplete."
                        :"Playing on your 5K Plus for now. Its saved presets are unchanged. End the preview to bring back the EQ you had.",14,LabStyle.MUTED,false),8);
            }else if(state.round.hidden()){
                host.add(body,host.text("Play any track. Switch EQ while it keeps playing.",16,LabStyle.INK,false),8);
            }else{
                int ia=state.round.source(0), ib=state.round.source(1);
                String a=state.names[ia], b=state.names[ib];
                if(state.levelMatched){a+=Peq.fmt(" · %.1f dB trim",-state.attenuation[ia]/10.0);b+=Peq.fmt(" · %.1f dB trim",-state.attenuation[ib]/10.0);}
                host.add(body,host.text("You preferred "+(state.round.favorite==0?"A":"B"),19,LabStyle.INK,true),8);
                host.add(body,host.text("A · "+a+"\nB · "+b,16,LabStyle.INK,false),4);
            }
            if(!preview)host.add(body,host.text(state.levelMatched?"Loudness match on · "+modeled:unchecked,14,LabStyle.MUTED,false),8);
            if(state.interrupted())host.add(body,host.text("The last change was interrupted. Restore the EQ you had, with the same 5K Plus connected.",15,LabStyle.MUTED,false),8);
            else if(!preview){
                CompanionPresetPicker.hear(body,state.playing(),ready&&!busy,this::hear);
                if(state.round.hidden()){
                    host.add(body,host.text("Hear both sides to vote and reveal the EQs.",14,LabStyle.MUTED,false),8);
                    pair(body,"Prefer A","Prefer B",ready&&!busy&&state.round.heardMask==3,this::choose);
                }else if(prefs.getBoolean(PRESET_FLOW,false)){
                    CompanionPresetPicker.detail(body,"Saving first restores the starting EQ.");
                    button(body,"Save your choice…",true,ready&&!busy,()->saveChoice(state));
                }
            }
            if(preview && !state.interrupted())button(body,"Save this EQ…",false,ready&&!busy,()->saveAs(value(1)));
            button(body,preview?"End Preview":"End & Restore",preview||state.round.hidden(),ready&&!busy,
                    prefs.getBoolean(PRESET_FLOW,false)?()->end(host::returnToPresets):this::end);
        }catch(IOException error){
            conflict=true;
            host.add(body,host.text("The saved round could not be read. You can keep the current device EQ.",15,LabStyle.MUTED,false),6);
        }
        if(!ready){
            host.add(body,host.text(active()?"The EQ you had is saved on this phone. Reconnect the same 5K Plus to restore it."
                    :host.eqBlocker()==null?"Wait for your 5K Plus.":host.eqBlocker(),14,LabStyle.MUTED,false),8);
            button(body,"Reconnect linked Plus",false,!busy,host::blindReconnect);
        }
        if(!notice.isEmpty() && !canContinueUnmatched)host.add(body,host.text(notice,14,LabStyle.MUTED,false),8);
        if(active()&&conflict)button(body,"Keep device EQ and close round…",false,!busy,this::keepDevice);
    }
    private void start(){start(false,prefs.getBoolean(MATCH,true));}

    private void start(boolean preview,boolean matchLevel) {
        String first=value(0),second=value(1),draft=host.blindDraft();
        conflict=false;canContinueUnmatched=false;
        host.blindJob((device,identity)->{
            if(active())throw new IOException("A comparison already exists.");
            PlusBlindRound session=PlusBlindRound.start(device,identity,choice(first,draft),choice(second,draft),matchLevel,this);
            if(preview){
                session.hear(session.round.source(0)==1?0:1,device,identity,this);
                return "Temporary EQ verified on the 5K Plus.";
            }
            return "Starting EQ saved. Choose A or B to listen.";
        },null,error->canContinueUnmatched=error instanceof PlusBlindLevel.Unavailable);
    }
    private void hear(int letter) {
        host.blindJob((device,identity)->{
            read().hear(letter,device,identity,this);
            return "Playing "+(letter==0?"A":"B")+" · EQ verified.";
        });
    }
    private void choose(int letter) {
        try{read().choose(letter,this);notice="";host.refreshBlind();}
        catch(IOException e){host.blindMessage(e.getMessage());}
    }
    void end() { end(null); }
    void end(Runnable onRestored) {
        host.blindJob((device,identity)->{
            try{read().end(device,identity,this);}
            catch(PlusBlindRound.ExternalEdit e){host.runOnUiThread(()->conflict=true);throw e;}
            return "Starting EQ restored and verified.";
        },onRestored);
    }
    private void keepDevice(){
        new AlertDialog.Builder(host).setTitle("Keep the current device EQ?")
                .setMessage("Close this round and discard its saved starting EQ. The hardware stays exactly as it is.")
                .setNegativeButton("Cancel",null).setPositiveButton("Keep device EQ",(d,w)->{
                    try{clear();conflict=false;notice="Round closed. Current device EQ kept.";host.recheckDeviceEq();host.refreshBlind();}
                    catch(IOException e){host.blindMessage(e.getMessage());}
                }).show();
    }
}
