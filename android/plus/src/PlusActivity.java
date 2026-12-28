package com.yinyangeq.qudelixprobe;

import android.bluetooth.BluetoothDevice;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.Switch;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

import static com.yinyangeq.qudelixprobe.LabStyle.*;

public final class PlusActivity extends AppearanceActivity {
    private static final int[] FREQUENCY_COLORS = {
        0xffec6463, 0xfff79d58, 0xffe8c954, 0xffa5d05a, 0xff66cac2, 0xff73b8f0, 0xffa59af6, 0xffda8ad8
    };
    private static final int LAB_RESULT=20;
    private String officialFirmware, debugReport="";
    private ProbeLog log;
    private PlusDebugCheck reversible;
    private PlusBlindPanel blind;
    private boolean blindBusy, channelSwapBusy;
    private static final String SWAP_JOURNAL = "channelSwapJournal", SWAP_ORIGIN = "channelSwapOrigin", SWAPPED = "channelsSwapped";
    static final String BY_EAR = "byEar";
    /** The last filters this app verified on the DAC, a draft the listener chose not to send, and an unfinished write. */
    private static final int BLIND_PAGE=5;
    private int debugTab;
    private static final int IMPORT_SHARED = 11, IMPORT_MATCH = 12, EXPORT = 13;
    private static final String[] PREAMP_LABELS = {"Preamp", "Left preamp", "Right preamp"};
    private static final String[] TYPES = {"Low pass", "High pass", "Low shelf", "High shelf", "Peak"};
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private PlusPreset.Channel[] draft = {PlusPreset.Channel.flat(), PlusPreset.Channel.flat(), PlusPreset.Channel.flat()};
    private PlusPreset.Channel inactiveMain;
    private PlusPreset.Mode mode = PlusPreset.Mode.LAYERED;
    private SharedPreferences storage;
    private String name = "";
    private int powerState=-1, powerStages=3;
    private int page, currentBank;
    private String awaitingExport;
    private CompanionEditor.Viewport scroll;
    private LinearLayout eqBody;
    private CompanionEditor.StickyStages eqStages;
    private EqGraphInputs graphInputs;
    private PlusConnection connection;
    private PlusLevels levels;
    private PlusAudioPanel audioPanel;
    private FilterTable.SyncStatus syncLabel;
    private CompanionResponse responsePlot;
    private Button undoEdit, redoEdit;
    private final android.os.Handler editHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable flushEdit=this::syncPending;
    private String syncMessage = "Phone draft · Connect to apply to your 5K Plus.";
    private long queuedRevision;
    private boolean applying, libraryBusy;
    private boolean eqChecked, checkingEq, eqHeld, graphicEq;
    private String deviceEq;
    private volatile int sessionEpoch;
    private boolean inputPending;
    private PhoneMediaHandoff phoneMedia;
    private final String[] stageNames = {"", "", ""};
    private TextView deviceInfo;
    private boolean missingShown;

    private PlusLibrary catalogue;
    private int pairFirst=-1;
    private boolean presetsOpen, showFactory, loadTogether, pairedPage;
    private boolean phonePresets=true;
    private String presetQuery="";
    private PairFiles pairFiles;
    private boolean requestCatalogue;
    private boolean loadingLinkedEq;
    private String initialEqMessage="Connect your linked 5K Plus to read its active EQ.";
    private AlertDialog applyDraftPrompt;


    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        pairFiles = new PairFiles(this, this::showPairMessage, state);
        graphInputs = new EqGraphInputs(this,getSharedPreferences("eq-response-inputs",MODE_PRIVATE),io,()->render(true));
        pairedPage = state != null && state.getBoolean("pairedPage");
        phoneMedia=new PhoneMediaHandoff(this);
        storage = getSharedPreferences("plus-presets-v1", MODE_PRIVATE);
        if(binding()!=null && !binding().lease.equals(storage.getString("editLease","")))
            storage.edit().remove(PlusHold.WAITING).remove(PlusHold.VERIFIED).apply();
        log=new ProbeLog(getFilesDir()); reversible=new PlusDebugCheck(this);
        blind=new PlusBlindPanel(this,storage);
        if(loadDraft(storage.getString("draft", ""),true))ensureReloadPoints();
        if (state != null) {
            presetsOpen=state.getBoolean("presetsOpen");
            phonePresets=state.getBoolean("phonePresets",true);
            presetQuery=state.getString("presetQuery","");
            page = state.getInt("page");
            if(page==1){page=0;presetsOpen=true;}
            currentBank = state.getInt("bank") == 0 ? 0 : 1;
            awaitingExport = state.getString("export");
        }
        if(blind.active() || (state==null && getIntent().getBooleanExtra("blind",false)))page=BLIND_PAGE;
        else if(swapPending())page=3;
        connection = new PlusConnection(this, new PlusConnection.Listener() {
            public void changed() {
                if(applyDraftPrompt!=null)applyDraftPrompt.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(writable());
                log.record(connection.status==null ? "Device discovery or disconnection" : "5K Plus connected · firmware "+connection.status.firmware);
                if (connection.status == null) {
                    inputPending=false;powerState=-1;
                    catalogue=null;requestCatalogue=false;sessionEpoch++;blindBusy=false;channelSwapBusy=false;loadingLinkedEq=false; libraryBusy = false; levels = null; queuedRevision = 0; applying = false;
                    eqChecked=false;checkingEq=false;eqHeld=false;graphicEq=false;deviceEq=null;
                    syncMessage = storage.contains("pendingRevision") ? "Phone draft · Waiting for your 5K Plus." : "Phone draft · Connect to apply to your 5K Plus.";
                } else {
                    missingShown=false;

                    checkFirmwareNotice();
                    readPower();
                    if(!writable())syncMessage=PlusSupport.LIVE_EQ.blocker(connection.status);
                    if(blind.active())page=BLIND_PAGE;else if(storage.contains("draft"))checkDeviceEq();else firstLinkedEq();
                }
                render(true);
            }
            public void levels(PlusLevels next) {
                levels = next;pairingState();
                if (!Boolean.valueOf(next.channelsSwapped).equals(draftRouting()) && !swapPending() && !channelSwapBusy) {
                    if (storage.contains("draft")) checkDeviceEq();
                    else storage.edit().putBoolean(SWAPPED,next.channelsSwapped).apply();
                }
                if (audioPanel != null) {
                    audioPanel.update(next, connection.status, connection.batteryEta);
                    updateChannelSwap();
                }
                updateDeviceInfo();
            }
            public void missing(String message) {
                if(missingShown)return;missingShown=true;
                toast(message);
            }
            public void error(String message) { log.record(message); toast(message); }
        });
        render(false);
    }

    @Override protected void onStart() {
        super.onStart(); if(isFinishing())return;officialFirmware=PlusFirmware.latest(this); connection.start();
    }
    @Override protected void onStop() {
        editHandler.removeCallbacks(flushEdit);
        sessionEpoch++;inputPending=false;
        blindBusy=false;channelSwapBusy=false;
        connection.stop();
        super.onStop();
    }
    @Override boolean observesHardwareDisconnects(){return true;}
    @Override void hardwareDisconnected(String address,int transport){connection.bluetoothDisconnected(address,transport);}
    @Override boolean observesBluetoothAudio(){return true;}
    @Override public void onRequestPermissionsResult(int request, String[] perms, int[] results) {
        super.onRequestPermissionsResult(request, perms, results);
        if (request == PlusConnection.NEARBY) connection.permissionResult();
    }
    private void retryDiscovery(){missingShown=false;connection.retry();}
    private boolean writable() { return PlusApply.supports(connection.status); }
    private boolean supports(PlusSupport operation) { return operation.on(connection.status); }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        pairFiles.saveState(state);
        state.putBoolean("pairedPage",pairedPage);
        state.putInt("page", page);
        state.putBoolean("presetsOpen",presetsOpen);
        state.putBoolean("phonePresets",phonePresets);
        state.putString("presetQuery",presetQuery);
        state.putInt("bank", currentBank);
        state.putString("export", awaitingExport);
    }

    @Override protected void onDestroy() {
        connection.destroy();
        // Finish an in-flight apply and its readback even if Android rotates the screen.
        io.shutdown();
        super.onDestroy();
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    TextView text(String content, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(content);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private Button button(String title, boolean highlighted, Runnable action) {
        return highlighted ? CompanionActions.primary(this, title, action) : CompanionActions.secondary(this, title, action);
    }

    void add(LinearLayout root, View child, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(gap);
        root.addView(child, lp);
    }

    void shareRow(LinearLayout root, View child, boolean first) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = first ? 0 : dp(7);
        root.addView(child, lp);
    }

    private void render(boolean keepScroll) {
        if(keepScroll && page==0 && eqBody!=null){
            scroll.preservePosition();
            eqBody.removeAllViews();
            renderEq(eqBody);
            return;
        }
        pairingButton=null;pairingDetail=null;eqBody=null;undoEdit=null;redoEdit=null;
        audioPanel = null; syncLabel = null; deviceInfo = null; bluetoothAudioStatus = null;
        connection.audio(page == 3);
        int y = keepScroll && scroll != null ? scroll.getScrollY() : 0;
        LinearLayout screen = column();
        screen.setBackgroundColor(BG);
        screen.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets system = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(system.left, system.top, system.right, Math.max(system.bottom, keyboard.bottom));
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        LinearLayout header=column();
        LabStyle.modelHeader(this,header,true,()->{
            if(applying || blindBusy)toast("Wait for the device operation to finish before changing theme.");
            else chooseTheme();
        },()->navigate(DIAGNOSTICS));
        if(page==0 || page==BLIND_PAGE) LabStyle.eqMenu(this,header,page==BLIND_PAGE?LabStyle.BLIND:EQ,this::navigate);
        if(page!=0)screen.addView(header);

        android.widget.FrameLayout pane=new android.widget.FrameLayout(this);
        screen.addView(pane,new LinearLayout.LayoutParams(-1,0,1));
        scroll=new CompanionEditor.Viewport(this);
        scroll.setFillViewport(true);
        pane.addView(scroll,-1,-1);
        LinearLayout container=CompanionEditor.pageBody(scroll);
        if(page==0){
            container.addView(header);
            eqStages=new CompanionEditor.StickyStages(pane,scroll,container);
        }else eqStages=null;
        LinearLayout body=column();
        container.addView(body,-1,-2);
        body.setPadding(dp(14),dp(6),dp(14),dp(18));
        if (page == 0) {eqBody=body;renderEq(body);}
        if (page == 2) {
            add(body, text("Device", 24, INK, true), 6);
            renderDevice(body);
        }

        if (page == 3) {
            add(body, text("Audio", 24, INK, true), 6);

            audioPanel = new PlusAudioPanel(this, this::adjustVolume, this::changeDac, this::changeInput, this::chooseUsbMode, this::askChannelSwap, connection.label.endsWith(" · USB"), connection.address());
            body.addView(audioPanel);
            audioPanel.update(levels, connection.status, connection.batteryEta);
            audioPanel.inputPending(inputPending);
            updateChannelSwap();
        }
        if (page==4) renderDebug(body);
        if (page==BLIND_PAGE) blind.render(body,writable(),blindBusy||applying||libraryBusy);
        LabStyle.nav(this,screen,page==2 ? HEADPHONES : page==3 ? AUDIO : page==4 ? DIAGNOSTICS : EQ,
                this::navigate);
        setContentView(screen);
        screen.requestApplyInsets();
        if(y>0)scroll.restorePosition(y);
    }

    private void navigate(int dest) {
        if(channelSwapBusy){toast("Wait for the channel swap to finish.");return;}
        if(dest==LabStyle.BLIND){if(page!=BLIND_PAGE){page=BLIND_PAGE;render(false);}return;}
        if(blind.active() || blindBusy){toast("End and restore the comparison before opening another screen.");return;}
        if(page==BLIND_PAGE)blind.abandonPresetSetup();
        if(dest==WEBSITE){openTab(new Intent(this,TuningActivity.class).putExtra("plus",true),LAB_RESULT);return;}
        if(dest==LAB || dest==TUNING) {
            Intent open=new Intent(this,PlusLab.class).putExtra("autoEq",dest==TUNING);
            int g=mode==PlusPreset.Mode.LAYERED?0:2;
            open.putExtra("main",PlusPreset.file(new PlusPreset.Channel[]{draft[0]},30)).putExtra("mainName",stageNames[g].isEmpty()?name:stageNames[g]);
            if(mode==PlusPreset.Mode.LAYERED)open.putExtra("match",PlusPreset.file(phoneEars(),20)).putExtra("matchName",stageNames[1].isEmpty()?name:stageNames[1]);
            openTab(open,LAB_RESULT); return;
        }
        int next=dest==DIAGNOSTICS ? 4 : dest==HEADPHONES ? 2 : dest==AUDIO ? 3 : 0;
        if(page!=next){page=next;render(false);}
    }
    @Override public void onBackPressed(){
        if(page==BLIND_PAGE && (blind.active()||blindBusy)){
            AlertDialog.Builder prompt=new AlertDialog.Builder(this).setTitle(blind.previewing()?"Leave this preview?":"Leave this comparison?")
                .setMessage(blind.active()?"Your 5K Plus keeps the EQ it is playing now until you restore the one you had. That EQ stays saved on this phone."
                        :"Your 5K Plus is still busy with this comparison.")
                .setNegativeButton("Stay",null);
            if(writable() && blind.active() && !blindBusy)
                prompt.setPositiveButton("Restore & leave",(d,w)->blind.end(()->navigate(EQ)));
            prompt.setNeutralButton("Leave for later",(d,w)->moveTaskToBack(true)).show();
            return;
        }
        if(page==BLIND_PAGE){blind.abandonPresetSetup();navigate(EQ);return;}
        if(page==0 && presetsOpen){togglePresetPicker();return;}
        if(page==4){navigate(HEADPHONES);return;}
        super.onBackPressed();
    }
    private void checkFirmwareNotice() {
        String installed=connection.status.firmware;
        if (officialFirmware==null || PlusFirmware.compare(officialFirmware,installed)<=0 ||
                !storage.getBoolean("firmwareNotices",true) || officialFirmware.equals(storage.getString("noticed",""))) return;
        storage.edit().putString("noticed",officialFirmware).apply();
        new AlertDialog.Builder(this).setTitle("Firmware "+officialFirmware+" available")
            .setMessage("Your 5K Plus runs "+installed+". Open Qudelix to install the update."
                    +(PlusSupport.LIVE_EQ.on(officialFirmware)?"":"\n\nThis app has not been checked with "+officialFirmware
                    +" yet. Live EQ and device presets stay off on that version until an app update supports it."))
            .setPositiveButton("Open Qudelix",(d,w)->openOfficial()).setNegativeButton("Later",null).show();
    }
    private void fillFirmware(LinearLayout f) {
        CompanionActions.sectionTitle(f,"Firmware");
        String current=connection.status==null ? "Connect the Plus to read its version." : "Installed on the Plus · "+connection.status.firmware;
        add(f,text(current,15,INK,false),6);
        add(f,text(officialFirmware==null ? "Update the official Qudelix app to check available firmware." :
                "Available in the installed Qudelix app · "+officialFirmware,14,MUTED,false),4);
        android.widget.Switch toggle=new android.widget.Switch(this);
        toggle.setText("Notify when newer firmware is available");
        LabStyle.toggle(toggle); toggle.setChecked(storage.getBoolean("firmwareNotices",true));
        toggle.setOnCheckedChangeListener((v,on)->{
            storage.edit().putBoolean("firmwareNotices",on).remove("noticed").apply();
            if(on && connection.status!=null) checkFirmwareNotice();
        }); add(f,toggle,6);
        if(connection.status!=null){
            String off=PlusSupport.unavailable(connection.status.firmware);
            add(f,text(writable()?off.isEmpty()?"Every control in this app has been checked on this firmware."
                    :"Not yet checked on this firmware, so turned off: "+off+"."
                    :PlusSupport.LIVE_EQ.blocker(connection.status)+" You can still edit and save presets on this phone.",14,MUTED,false),6);
        }
        add(f,button("Open Qudelix app",false,this::openOfficial),4);
    }
    private void renderDebug(LinearLayout body) {
        add(body,text("Debug",26,INK,true),6);
        String[] groups={"Device tests","Simulations","Logs"};
        LinearLayout tabs=row();add(body,tabs,5);
        for(int i=0;i<groups.length;i++){
            final int tab=i;shareRow(tabs,button(groups[i],i==debugTab,()->{debugTab=tab;render(false);}),i==0);
        }
        if(debugTab==0) {
            add(body,button("Check device and active banks",true,this::diagnostics),8);
            add(body,button("Read and export active EQ",false,this::exportLive),8);
            add(body,button(reversible.pending() ? "Check EQ restoration" : "Reversible EQ test",false,this::reversibleTest),8);
        } else if(debugTab==1) {
            add(body,button("Run offline simulation",false,()->simulate(false)),8);
            add(body,button("Simulate a dropped connection",false,()->simulate(true)),8);
        } else {
            if (ReportClient.available(this)) add(body,button("Report a bug",false,()-> {
                org.json.JSONObject data = ReportClient.deviceDiagnostics();
                ReportClient.field(data, "dac", "Qudelix 5K Plus");
                if (connection.status != null) ReportClient.field(data, "firmware", connection.status.firmware);
                ReportClient.field(data, "mode", mode.name());
                ReportClient.field(data, "stage", currentBank == 0 ? "Main EQ" : "Channel Match");
                ReportClient.field(data, "events", log.reportEvents());
                ReportClient.show(this, "companion", data);
            }),8);
            add(body,button("View debug log",false,()-> {
                try { new AlertDialog.Builder(this).setTitle("Debug log").setMessage(log.snapshot(null)).setPositiveButton("Close",null).show(); }
                catch(IOException e){showError(e.getMessage());}
            }),8);
            add(body,button("Export debug log",false,()-> {
                try { writeDocument("Q5K-plus-debug.txt",log.snapshot(null)); }
                catch(IOException e){showError(e.getMessage());}
            }),8);
        }
        if(!debugReport.isEmpty()) add(body,text(debugReport,15,INK,false),10);
    }
    private void diagnosticResult(String report) {
        debugReport=report; log.record(report); if(page==4)render(true);
    }
    private void simulate(boolean drop) {
        try {
            if(drop) {
                PlusUsbProtocol.status(new PlusUsbProtocol.Transport(){
                    public void send(byte[] report) {}
                    public byte[] receive(int timeout)throws IOException { throw new IOException("Simulated device disconnect"); }
                });
            } else {
                List<PlusPreset.Band> flat=Collections.nCopies(20,new PlusPreset.Band(5,1000,0,1024));
                PlusPreset.Banks banks=PlusPreset.banks(PlusPreset.Mode.LAYERED,new PlusPreset.Channel(0,flat),
                        PlusPreset.Channel.flat(),PlusPreset.Channel.flat(),false);
                diagnosticResult("Offline routing verified · "+banks.user.bands.size()+" USR, "+banks.match[0].bands.size()+" left and "+banks.match[1].bands.size()+" right.");
            }
        } catch(IOException e) { diagnosticResult("Disconnect simulation · "+e.getMessage()+". The handshake ended before any writes."); }
    }
    private void diagnostics() {
        if(connection.status==null){connection.retry();toast("Connect the Plus and run the check again.");return;}
        connection.enqueue((link,state)->{
            long start=System.nanoTime();
            try {
                PlusLevels.read(link);
                for(int id:new int[]{0,1,2}) PlusLibrary.decode(id,PlusUsbProtocol.required(
                        PlusUsbProtocol.read(link,PlusLibrary.base(id)+3),PlusLibrary.base(id)+3,PlusLibrary.size(id)));
                String result=Peq.fmt("Firmware %s · volume, input and all three working banks read in %.0f ms.",state.firmware,(System.nanoTime()-start)/1e6);
                runOnUiThread(()->{if(!isDestroyed())diagnosticResult(result);});
            } catch(IOException e){runOnUiThread(()->{if(!isDestroyed())diagnosticResult("Read check failed · "+e.getMessage());});}
        });
    }
    private void reversibleTest() {
        new AlertDialog.Builder(this).setTitle("Reversible EQ check")
            .setMessage("Pause playback and unplug headphones. The check changes each working bank by 0.1 dB, reads it back and restores the original EQ.")
            .setNegativeButton("Cancel",null).setPositiveButton("Run check",(d,w)->libraryTask("Checking working EQ banks…",(link,packet)->{
                try {
                    String result=reversible.run(link,PlusUsbProtocol.status(link));
                    return () -> { syncText("Working EQ verified and restored."); diagnosticResult(result); };
                } catch (IOException failure) {
                    return () -> { syncText(failure.getMessage()); diagnosticResult("Reversible EQ check failed. "+failure.getMessage()); };
                }
            })).show();
    }
    private void exportLive() {
        new AlertDialog.Builder(this).setTitle("Export active hardware bank").setItems(PlusLibrary.GROUPS,(d,g)->
            libraryTask((link,packet)->{
                int base=PlusLibrary.base(g);
                PlusPreset.Channel[] values=PlusLibrary.decode(g,PlusUsbProtocol.required(PlusUsbProtocol.read(link,base+3),base+3,PlusLibrary.size(g)));
                String file=PlusPreset.file(g==1 && channelsSwapped()?new PlusPreset.Channel[]{values[1],values[0]}:values,PlusLibrary.bands(g));
                return () -> writeDocument("Q5K-plus-"+new String[]{"USR","SPK","30-band"}[g]+".txt",file);
            })).show();
    }
    private void writeDocument(String filename,String contents) {
        awaitingExport=contents;
        try {
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE,filename),EXPORT);
        } catch(android.content.ActivityNotFoundException e) { awaitingExport=null;toast("No document picker is available."); }
    }
    private void stageTabs() {
        int active = pairedPage ? 2 : mode == PlusPreset.Mode.SHARED ? 0 : currentBank;
        eqStages.show(active,this::selectEqStage);
    }

    private void selectEqStage(int stage) {
        if (libraryBusy || blind.active() || blindBusy || swapPending() || channelSwapBusy) return;
        if (stage==1 && mode==PlusPreset.Mode.SHARED) {
            editPairedStage(stage);
            return;
        }
        pairedPage=stage==2;
        if (!pairedPage) currentBank=stage;
        pairFirst=-1;
        loadTogether=false;
        presetsOpen=false;
        render(false);
    }

    private void editPairedStage(int stage) {
        if (libraryBusy || applying || blind.active() || blindBusy || swapPending() || channelSwapBusy) return;
        if (mode==PlusPreset.Mode.LAYERED) {
            selectEqStage(stage);
            return;
        }
        String target=stage==0?"the paired Main EQ":"Channel Match";
        new AlertDialog.Builder(this).setTitle("Edit "+target+"?")
                .setMessage("Switch the 5K Plus to Main EQ with Channel Match. Your 30-band draft is kept on this phone.")
                .setPositiveButton("Switch mode",(dialog,which)->changeEqMode(PlusPreset.Mode.LAYERED,stage))
                .setNegativeButton("Cancel",null).show();
    }

    private void changeEqMode(PlusPreset.Mode next, int stage) {
        if (libraryBusy || applying || blind.active() || blindBusy || swapPending() || channelSwapBusy) return;
        if (next!=mode) {
            try { PlusPreset.playbackBanks(next,mainFor(next),draft[1],draft[2]); }
            catch(IllegalArgumentException error) { showError(error.getMessage()); return; }
            switchMode(next);
            saveDraft();
        }
        pairedPage=false;
        currentBank=stage;
        presetsOpen=false;
        pairFirst=-1;
        loadTogether=false;
        render(false);
    }

    private void chooseEqMode() {
        new AlertDialog.Builder(this).setTitle("EQ mode")
                .setSingleChoiceItems(new String[]{"Main EQ with Channel Match","30-band Main only"},
                        mode==PlusPreset.Mode.LAYERED?0:1,(dialog,which)->{
                            dialog.dismiss();
                            changeEqMode(which==0?PlusPreset.Mode.LAYERED:PlusPreset.Mode.SHARED,0);
                        }).setNegativeButton("Cancel",null).show();
    }

    private void showPairMessage(String message) {
        new AlertDialog.Builder(this).setTitle("Paired EQ").setMessage(message)
                .setPositiveButton("Close",null).show();
    }

    private void importPair(PairFiles.Pair file) {
        PlusPreset.Channel[] channels = file.forPlus();
        PlusPreset.Channel main = channels[0];
        PlusPreset.Channel[] match = {channels[1],channels[2]};
        String title=PairFiles.uniqueTitle(file.title,candidate->storage.contains("preset:"+candidate));
        try {
            String saved=new JSONObject().put("name",title).put("mode",PlusPreset.Mode.LAYERED.name())
                    .put("usrName",title).put("spkName",title).put(BY_EAR,true)
                    .put("shared",PlusPreset.file(new PlusPreset.Channel[]{main},Math.max(1,main.bands.size())))
                    .put("match",PlusPreset.file(match,Math.max(1,Math.max(match[0].bands.size(),match[1].bands.size()))))
                    .toString();
            storage.edit().putString("preset:"+title,saved).apply();
            showPairMessage(title+" saved on this phone. Use Load preset to open the pair.");
            if (page==0) render(true);
        } catch (JSONException impossible) {
            throw new IllegalArgumentException("Could not save the paired EQ.",impossible);
        }
    }

    private void exportPair() {
        try {
            PlusPreset.Channel main=mainFor(PlusPreset.Mode.LAYERED);
            PlusPreset.playbackBanks(PlusPreset.Mode.LAYERED,main,draft[1],draft[2]);
            String mainText=PlusPreset.file(new PlusPreset.Channel[]{main},Math.max(1,main.bands.size()));
            String matchText=PlusPreset.file(phoneEars(),
                    Math.max(1,Math.max(draft[1].bands.size(),draft[2].bands.size())));
            pairFiles.write(new PairFiles.Pair(name,mainText,matchText));
        } catch(IllegalArgumentException incompatible) {
            showPairMessage(incompatible.getMessage());
        }
    }

    private void renderPair(LinearLayout body) {
        boolean layered=mode==PlusPreset.Mode.LAYERED;
        boolean ready=!libraryBusy && !blind.active() && !blindBusy && !swapPending() && !channelSwapBusy;
        CompanionEditor.presetName(body,presetTitle(PlusLibrary.PAIR),ready,()->renameDraft(PlusLibrary.PAIR));
        drawPower(body,ready);
        renderHeldDraft(body,ready);
        CompanionEditor.presetActions(body,false,ready,this::togglePresetPicker,"Save pair to 5K Plus",layered && ready && writable(),()->saveDevicePreset(PlusLibrary.PAIR),
                layered && ready,()->saveNamed(PlusLibrary.PAIR));
        CompanionEditor.files(body,ready,ready,pairFiles::pick,this::exportPair);
        if(!layered) add(body,text("30-band Main only is active. This graph shows the saved layered drafts.",14,MUTED,false),6);
        CompanionEditor.graph(body,ResponseTraces.Stage.PAIR,graphInputs,PlusPreset.response(mainFor(PlusPreset.Mode.LAYERED),48000),
                PlusPreset.response(draft[1],48000),PlusPreset.response(draft[2],48000));
        CompanionEditor.pairStage(body,"Main EQ",stageNames[0].isEmpty()?"Main EQ draft":stageNames[0],()->editPairedStage(0));
        CompanionEditor.pairStage(body,"Channel Match",stageNames[1].isEmpty()?"Channel Match draft":stageNames[1],()->editPairedStage(1));
    }

    private String presetTitle(int group){
        if(group==PlusLibrary.PAIR)return name.isEmpty()?"Paired EQ":name;
        return stageNames[group].isEmpty() ? (name.isEmpty()?"Phone draft":name) : stageNames[group];
    }

    private void renameDraft(int group){
        PresetShelf.askName(this,"Rename active EQ",presetTitle(group),"Done",48,title->{
            renameDraft(group,title);
            storage.edit().putString("draft",draftJson()).apply();
            render(true);
            return true;
        });
    }

    private void renameDraft(int group,String title){
        if(group==PlusLibrary.PAIR)name=title;
        else stageNames[group]=title;
    }

    private void drawPower(LinearLayout body,boolean ready){
        boolean sharedBanks=powerStages==3 && (powerState>=0 || mode==PlusPreset.Mode.LAYERED);
        CompanionEditor.eqPower(body,powerState,powerStages,ready && writable() && !reversible.pending(),this::togglePower);
        if(sharedBanks)add(body,text("Main switches the USR bank (the first 10 Main bands). Channel Match switches SPK, which also holds any additional Main bands.",13,MUTED,false),2);
    }

    private void readPower(){
        if(!writable())return;
        int epoch=sessionEpoch;
        connection.enqueue((link,state)->{
            int[] power=readPower(link);
            runOnUiThread(()->{
                if(!isDestroyed() && epoch==sessionEpoch && updatePower(power) && page==0)render(true);
            });
        });
    }

    private static int[] readPower(PlusUsbProtocol.Transport link){
        try{
            java.util.Map<Integer,byte[]> config=PlusUsbProtocol.read(link,PlusApply.POWER);
            for(int id:PlusApply.POWER)PlusUsbProtocol.required(config,id,4);
            return new int[]{PlusApply.enabledStages(config),PlusApply.availableStages(config)};
        }catch(IOException error){return new int[]{-1,3};}
    }

    private boolean updatePower(int[] power){
        boolean changed=powerState!=power[0] || powerStages!=power[1];
        powerState=power[0];powerStages=power[1];
        return changed;
    }

    private void togglePower(int stage){
        if(powerState<0 || !writable() || reversible.pending())return;
        PlusUsbProtocol.Status connected=connection.status;
        int shown=powerState, available=powerStages;
        String key="powerRestore:"+available;
        int wanted=stage!=0?shown^stage:shown!=0?0:storage.getInt(key,available);
        libraryTask("Setting EQ power…",(link,packet)->{
            new PlusApply(link,connected).power(available,shown,wanted);
            return ()->{
                if(stage==0 && shown!=0)storage.edit().putInt(key,shown).apply();
                if(stage!=0)storage.edit().remove(key).apply();
                syncText(wanted==0?"EQ bypassed.":wanted==3?"Main and Match enabled.":wanted==1?"Main enabled.":"Channel Match enabled.");
            };
        });
    }

    private void firstLinkedEq(){loadLinkedEq(false);}

    /** With replace, the phone draft makes way for the EQ on the DAC and stays reachable through Undo. */
    private void loadLinkedEq(boolean replace){
        if(loadingLinkedEq || blind.active() || blindBusy || !writable() || (!replace && storage.contains("draft")))return;
        if(replace && (graphicEq || applying || libraryBusy || swapPending() || channelSwapBusy || reversible.pending()))return;
        loadingLinkedEq=true;int epoch=sessionEpoch;
        long shown=storage.getLong("editRevision",0);
        if(!connection.enqueue((link,state)->{
            try{
                int g=state.mode==PlusPreset.Mode.SHARED?2:0;
                int shared=PlusLibrary.base(g)+3,match=PlusLibrary.base(1)+3;
                java.util.Map<Integer,byte[]> blocks=PlusUsbProtocol.read(link,shared,match,PlusLibrary.base(g),PlusLibrary.base(1));
                String mainTitle=PlusLibrary.activeName(link,g,PlusUsbProtocol.required(blocks,PlusLibrary.base(g),4));
                String matchTitle=PlusLibrary.activeName(link,1,PlusUsbProtocol.required(blocks,PlusLibrary.base(1),4));
                PlusPreset.Channel main=PlusLibrary.decode(g,PlusUsbProtocol.required(blocks,shared,PlusLibrary.size(g)))[0];
                PlusPreset.Channel[] ears=PlusLibrary.decode(1,PlusUsbProtocol.required(blocks,match,PlusLibrary.size(1)));
                java.util.Map<Integer,byte[]> live=new PlusApply(link,state).read(PlusApply.WORKING);
                int layout=(live.get(0x80)[0]&255)>>>4;
                if(layout!=(g==2?1:0))throw new IOException("The EQ mode changed. Try again.");
                runOnUiThread(()->{
                    if(isDestroyed() || epoch!=sessionEpoch || !binding().active(this))return;
                    loadingLinkedEq=false;
                    if(replace?storage.getLong("editRevision",0)!=shown:storage.contains("draft")){render(true);return;}
                    PlusPreset.Mode wanted=g==2?PlusPreset.Mode.SHARED:PlusPreset.Mode.LAYERED;
                    java.util.Map<String,String> before=wholeDraft();
                    if(replace)switchMode(wanted);else mode=wanted;
                    draft=new PlusPreset.Channel[]{main,ears[0],ears[1]};
                    stageNames[g]=mainTitle;stageNames[1]=matchTitle;
                    if(replace)name="";
                    SharedPreferences.Editor change=storage.edit();
                    replacedDraft(before,change,g,1);
                    change.putString("draft",draftJson()).remove(PlusHold.WAITING).apply();
                    ensureReloadPoints();
                    settleDeviceEq(live);
                    if(replace)toast("Editing the EQ on your 5K Plus. Undo brings back your phone draft.");
                    render(true);
                });
            }catch(IOException e){runOnUiThread(()->{
                if(isDestroyed() || epoch!=sessionEpoch)return;
                loadingLinkedEq=false;initialEqMessage="Could not read the linked device’s active EQ. "+e.getMessage();
                if(replace)toast(initialEqMessage);
                render(true);
            });}
        }))loadingLinkedEq=false;
    }
    private void renderEq(LinearLayout body) {
        syncLabel=null;
        undoEdit=redoEdit=null;
        if(!storage.contains("draft")){
            eqStages.hide();
            add(body,text(loadingLinkedEq?"Reading active EQ from your linked 5K Plus…":
                    connection.status!=null && !writable()?PlusSupport.LIVE_EQ.blocker(connection.status):initialEqMessage,15,INK,false),8);
            if(writable() && !loadingLinkedEq)add(body,button("Read active EQ",false,()->{firstLinkedEq();render(true);}),8);
            add(body,button("Import paired EQ",false,pairFiles::pick),8);
            if(presetsOpen)renderPresetPicker(body);
            else add(body,button("Presets",false,this::togglePresetPicker),8);
            return;
        }
        boolean layered = mode == PlusPreset.Mode.LAYERED;
        int bank = layered ? currentBank : 0;
        PlusPreset.Channel channel = draft[bank];
        int used = channel.bands.size();
        int limit = !layered ? 30 : bank == 0
                ? PlusPreset.sharedCapacity(draft[1], draft[2]) : PlusPreset.matchCapacity(draft[0]);
        int saveGroup=layered?bank:2;
        if (presetsOpen) {
            eqStages.hide();
            renderPresetPicker(body);
            return;
        }
        stageTabs();
        if (pairedPage) { renderPair(body); return; }
        boolean ready=!libraryBusy && !blind.active() && !blindBusy && !swapPending() && !channelSwapBusy;
        CompanionEditor.presetName(body,presetTitle(saveGroup),ready,()->renameDraft(saveGroup));
        drawPower(body,ready);
        syncLabel=new FilterTable.SyncStatus(this,"5K Plus");
        syncText(syncMessage);
        add(body,syncLabel,0);
        renderHeldDraft(body,ready);
        if(bank==0) {
            Button modeButton=CompanionActions.buttonForSize(this,
                    layered?"EQ mode · Main EQ with Channel Match":"EQ mode · 30-band Main only",false,this::chooseEqMode);
            LabStyle.quiet(modeButton);
            modeButton.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            modeButton.setMinHeight(dp(48));
            modeButton.setEnabled(!libraryBusy && !applying && !blindBusy);
            add(body,modeButton,6);
            ((LinearLayout.LayoutParams)modeButton.getLayoutParams()).bottomMargin=dp(8);
        }
        CompanionEditor.presetActions(body,false,ready,this::togglePresetPicker,
                "Save to 5K Plus",writable(),()->nameDevicePreset(saveGroup),true,()->saveNamed(saveGroup));
        eqFiles(body,bank);
        responsePlot=CompanionEditor.graph(body,bank==0?ResponseTraces.Stage.MAIN:ResponseTraces.Stage.MATCH,graphInputs,
                bank==0?PlusPreset.response(draft[0],48000):null,responseChannels(bank));

        undoEdit=CompanionEditor.historyAction(this,"Undo",false,true,()->moveEdit(true));
        redoEdit=CompanionEditor.historyAction(this,"Redo",true,true,()->moveEdit(false));
        showHistoryState();
        boolean canEditPage=!libraryBusy && !blind.active() && !blindBusy;
        CompanionEditor.bandHeading(body,"Bands",bank==0?used+" of "+limit+" bands":null,undoEdit,redoEdit,
                canEditPage,()->reloadStage(saveGroup),
                canEditPage && (used>0 || bank!=0 && !draft[2].bands.isEmpty()),()->clearFilters(saveGroup));
        for(int i=bank==0?0:1;i<=(bank==0?0:2);i++){
            if(i>0 && !CompanionEditor.visibleEar(storage,i-1))continue;
            final int ch=i;FilterTable.pre(body,PREAMP_LABELS[ch],draft[ch].preamp,true,val->{
                draft[ch]=new PlusPreset.Channel(Peq.number(val,-24,24,10,"Preamp"),draft[ch].bands);saveInline();});
        }
        if (bank == 0) FilterTable.preampScope(body,layered);


        if (bank != 0) {
            matchColumns(body, limit);
            return;
        }
        if(used>0)FilterTable.headers(body);
        for(int i=0;i<used;i++) inlineBand(body,bank,i);
        if(used<limit)add(body,button("Add filter",false,()->{
            draft[bank]=draft[bank].replace(used,new PlusPreset.Band(5,1000,0,1024));saveFilterEdit(false);render(true);}),8);
        LinearLayout slots = column();
        CompanionActions.sectionTitle(slots,"Band allocation");
        add(slots, text(layered
                ? Peq.fmt("Main EQ %d    ·    Left %d    ·    Right %d", draft[0].bands.size(), draft[1].bands.size(), draft[2].bands.size())
                : Peq.fmt("Main EQ %d / 30", used), 15, INK, true), 6);
        add(slots, text(layered
                ? "Your channel match leaves room for " + PlusPreset.sharedCapacity(draft[1], draft[2])
                    + " Main EQ bands. Each Main EQ band after 10 uses one slot in each ear."
                : "All 30 slots serve both ears. Left and right match drafts are kept on this phone.", 14, MUTED, false), 5);
        add(body, slots, 0);
    }
    private void eqFiles(LinearLayout body,int bank){
        CompanionEditor.files(body,true,true,()->pick(bank==0 ? IMPORT_SHARED : IMPORT_MATCH),()->chooseExport(bank));
    }

    private void inlineBand(LinearLayout parent,int bank,int index){
        PlusPreset.Band b=draft[bank].bands.get(index);
        String[] types=TYPES;
        FilterTable.row(parent,String.valueOf(index+1),types,b.type-1,b.hz,b.gain,b.q,true,(type,hz,gain,q)->{
            PlusPreset.Band next=PlusPreset.Band.input(type+1,hz,gain,q);
            draft[bank]=draft[bank].replace(index,next);
            saveInline();
        },()->{
            draft[bank]=draft[bank].replace(index,null);
            saveFilterEdit(false);render(true);
        });
    }
    private void matchColumns(LinearLayout body,int limit) {
        String usage=Peq.fmt("Left %d/%d   ·   Right %d/%d   ·   Main EQ capacity %d",
                draft[1].bands.size(),limit,draft[2].bands.size(),limit,PlusPreset.sharedCapacity(draft[1],draft[2]));
        CompanionEditor.matches(body,storage,usage,true,new CompanionEditor.Matches() {
            public int slots(int ear){return draft[ear+1].bands.size();}
            public boolean active(int ear,int i){return true;}
            public boolean canAdd(int lane){return slots(lane)<limit;}
            public void add(int lane){PlusPreset.Band b=new PlusPreset.Band(5,1000,0,1024);
                draft[lane+1]=draft[lane+1].replace(slots(lane),b);
                saveFilterEdit(false);render(true);}
            public void table(LinearLayout into,int ear,int i){inlineBand(into,ear+1,i);}
            public boolean sameShape(int i){
                PlusPreset.Band l=draft[1].bands.get(i),r=draft[2].bands.get(i);
                return l.type==r.type && l.hz==r.hz && l.q==r.q;
            }
            public void paired(CompanionEditor.MatchRow row,int i){
                PlusPreset.Band l=draft[1].bands.get(i),r=draft[2].bands.get(i);
                FilterTable.pairedRow(row,String.valueOf(i+1),TYPES,l.type-1,l.hz,l.gain,r.gain,l.q,true,
                    (type,hz,left,right,q)->{
                        PlusPreset.Band leftBand=PlusPreset.Band.input(type+1,hz,left,q);
                        PlusPreset.Band rightBand=PlusPreset.Band.input(type+1,hz,right,q);
                        draft[1]=draft[1].replace(i,leftBand);
                        draft[2]=draft[2].replace(i,rightBand);
                        saveInline();
                    },scope->{
                        if(scope!=FilterTable.Removal.RIGHT)draft[1]=draft[1].replace(i,null);
                        if(scope!=FilterTable.Removal.LEFT)draft[2]=draft[2].replace(i,null);
                        saveFilterEdit(false);render(true);
                    });
            }
        },()->render(true));
    }
    private void chooseExport(int bank){
        boolean match=bank!=0;
        new AlertDialog.Builder(this).setTitle("Export "+(match?"Channel Match":"Main EQ"))
            .setItems(new String[]{"Editable filter file","Qudelix device bank file"},(d,i)->{
                if(i==1){exportBank(match);return;}
                writeDocument(match?"Q5K-plus-channel-match.txt":"Q5K-plus-PEQ.txt",
                    PlusPreset.file(match?phoneEars():new PlusPreset.Channel[]{draft[0]},match?20:30));
            }).setNegativeButton("Cancel",null).show();
    }
    private void togglePresetPicker(){
        if (libraryBusy || applying || blindBusy || blind.active()) return;
        presetsOpen=!presetsOpen;
        if(!presetsOpen){pairFirst=-1;loadTogether=false;}
        render(false);
    }

    private void renderPresetPicker(LinearLayout body){
        int stage=mode==PlusPreset.Mode.SHARED?2:pairedPage?0:currentBank;
        CompanionPresetPicker.render(body,"5K Plus",presetTitle(pairedPage?PlusLibrary.PAIR:stage),
                connection.status==null?"Editor draft · 5K Plus disconnected":"Editor EQ · "+PlusLibrary.GROUPS[stage],
                phonePresets,presetQuery,this::togglePresetPicker,phone->{
                    phonePresets=phone;presetQuery="";pairFirst=-1;render(true);
                },query->presetQuery=query,(list,query)->{
                    if(phonePresets)renderPhonePresets(list,query);
                    else renderDevicePresets(list,stage,query);
                });
        boolean ready=!libraryBusy && !applying && !blindBusy;
        int group=pairedPage?PlusLibrary.PAIR:stage;
        CompanionEditor.files(body,ready,ready,pairedPage?pairFiles::pick:()->pick(stage==1?IMPORT_MATCH:IMPORT_SHARED),
                pairedPage?this::exportPair:()->chooseExport(stage==1?1:0));
        add(body,button("Save editor preset…",false,()->choosePresetDestination(group)),8);
    }

    private void renderPhonePresets(LinearLayout list,String query){
        PresetShelf shelf=new PresetShelf(storage,"preset:");
        boolean ready=!libraryBusy && !applying && !blindBusy;
        int count=0;
        for(String saved:shelf.names())if(CompanionPresetPicker.matches(saved,query)){
            count++;
            CompanionPresetPicker.row(list,saved,saved.equals(shelf.preferred())?"Default":"",ready,
                    ()->choosePhonePreset(saved),()->shelf.manage(this,saved,()->render(true),title->{
                        if(!saved.equals(name))return;
                        name=title;
                        storage.edit().putString("draft",draftJson()).apply();
                    }));
        }
        if(count==0)CompanionPresetPicker.detail(list,query.trim().isEmpty()?"No presets saved on this phone.":"No matching presets.");
        if(CompanionPresetPicker.isPreview(this) && shelf.names().isEmpty()){
            add(list,button("Add two demo presets",false,()->{
                try{
                    SharedPreferences.Editor edit=storage.edit();
                    for(int i=0;i<2;i++){
                        String title=CompanionPresetPicker.DEMO_NAMES[i];
                        String flat=PlusPreset.file(new PlusPreset.Channel[]{PlusPreset.Channel.flat(),PlusPreset.Channel.flat()},20);
                        JSONObject preset=new JSONObject().put("name",title).put("mode",PlusPreset.Mode.LAYERED.name())
                                .put("shared",CompanionPresetPicker.demoFilter(i)).put("match",flat)
                                .put("phoneTitleStage",PlusLibrary.PAIR);
                        edit.putString("preset:"+title,preset.toString());
                    }
                    edit.apply();presetQuery="";render(true);
                }catch(JSONException error){showError(error.getMessage());}
            }),8);
        }
    }

    private void choosePhonePreset(String saved){
        String data=storage.getString("preset:"+saved,null);
        if(data==null || libraryBusy || applying || blind.active() || blindBusy)return;
        String[] actions=writable()?new String[]{"Compare with current EQ","Preview without saving","Open in editor"}
                :new String[]{"Open in editor"};
        new AlertDialog.Builder(this).setTitle(saved).setItems(actions,(dialog,which)->{
            if(actions[which].equals("Open in editor")){openPhonePreset(saved);return;}
            boolean preview=which==1;
            try{
                blind.fromPreset(saved,data,preview);
                page=BLIND_PAGE;render(false);
                if(preview)blind.startPresetPreview();
            }catch(IOException error){showError(error.getMessage());}
        }).setNegativeButton("Cancel",null).show();
    }

    private void renderDevicePresets(LinearLayout list,int stage,String query) {
        int group=loadTogether && pairFirst!=-1?1:stage;
        CompanionPresetPicker.detail(list,loadTogether && pairFirst!=-1 && catalogue!=null?
                "Choose a channel match for "+catalogue.title(0,pairFirst):PlusLibrary.GROUPS[group]);
        if(catalogue==null){
            if(writable() && !applying && !requestCatalogue && !libraryBusy){
                requestCatalogue=true;
                list.post(()->{
                    if(page!=0 || !presetsOpen || phonePresets || !writable()){requestCatalogue=false;return;}
                    loadCatalogue();
                });
            }
            CompanionPresetPicker.detail(list,writable()?"Reading device presets…":"Connect a supported 5K Plus to read stored presets.");
            if(writable()){
                Button refresh=button("Refresh presets",false,this::loadCatalogue);
                refresh.setEnabled(!libraryBusy);
                add(list,refresh,4);
            }
            return;
        }
        if(stage==0){
            CheckBox together=new CheckBox(this);together.setText("Load Main EQ with a channel match");
            together.setChecked(loadTogether);
            together.setOnCheckedChangeListener((v,on)->{loadTogether=on;pairFirst=-1;render(true);});
            list.addView(together);
        }
        int preferred=storage.getInt("defaultSlot:"+group,-1);
        int count=0;
        for(int i=0;i<20;i++)if(catalogue.names[group][i]!=null && CompanionPresetPicker.matches(catalogue.names[group][i],query)){
            int slot=i;count++;
            String detail="Slot "+(slot+1)+(slot==preferred?" · Default":"");
            CompanionPresetPicker.row(list,catalogue.names[group][slot],detail,!libraryBusy && !applying,
                    ()->openListed(group,slot),()->manageDeviceSlot(group,slot));
        }
        if(count==0)CompanionPresetPicker.detail(list,query.trim().isEmpty()?"No saved custom presets in this bank.":"No matching saved presets.");
        Switch factoryToggle=new Switch(this);factoryToggle.setText("Factory presets");
        factoryToggle.setChecked(showFactory);list.addView(factoryToggle);
        LinearLayout factoryList=column();list.addView(factoryList);
        String[] factory=group==1?new String[]{"Flat"}:PlusLibrary.FACTORY;
        for(int i=0;i<factory.length;i++)if(CompanionPresetPicker.matches(factory[i],query)){
            int slot=PlusLibrary.factory(i);add(factoryList,button(factory[i],false,()->openListed(group,slot)),1);
        }
        factoryList.setVisibility(showFactory?View.VISIBLE:View.GONE);
        factoryToggle.setOnCheckedChangeListener((v,on)->{showFactory=on;factoryList.setVisibility(on?View.VISIBLE:View.GONE);});
        if(writable())add(list,button("Refresh presets",false,this::loadCatalogue),4);
    }

    private void choosePresetDestination(int group) {
        String[] places=writable()?new String[]{"On 5K Plus","On this phone"}:new String[]{"On this phone"};
        new AlertDialog.Builder(this).setTitle("Save preset").setItems(places,(dialog,index)->{
            if(places[index].equals("On 5K Plus"))nameDevicePreset(group);else saveNamed(group);
        }).setNegativeButton("Cancel",null).show();
    }

    private void openPhonePreset(String saved){
        if(libraryBusy || applying || blind.active() || blindBusy || swapPending())return;
        String serialized=storage.getString("preset:"+saved,"");
        try{serialized=forDevice(new JSONObject(serialized),channelsSwapped()).toString();}catch(JSONException unreadable){serialized="";}
        java.util.Map<String,String> before=wholeDraft();
        if(loadDraft(serialized)){
            name=saved;
            try {
                int stage=new JSONObject(serialized).optInt("phoneTitleStage",PlusLibrary.PAIR);
                if(stage>=0 && stage<=PlusLibrary.PAIR)renameDraft(stage,saved);
            }catch(JSONException ignored){}
            SharedPreferences.Editor change=storage.edit();
            replacedDraft(before,change,mode==PlusPreset.Mode.SHARED?new int[]{2}:new int[]{0,1});
            loadTogether=false;pairFirst=-1;presetsOpen=false;saveDraft(false,change);render(false);
        }else showError("“"+saved+"” could not be opened. It is still saved on this phone.");
    }

    private void manageDeviceSlot(int group,int slot){
        if(catalogue==null || !writable() || reversible.pending())return;
        String title=catalogue.title(group,slot);
        int preferred=storage.getInt("defaultSlot:"+group,-1);
        String[] choices={"Edit filters","Rename","Move to slot…",slot==preferred?"Clear default":"Set as default","Reset to Flat","Remove preset"};
        new AlertDialog.Builder(this).setTitle(title).setItems(choices,(d,i)->{
            switch(i){
                case 0:
                    loadTogether=false;pairFirst=-1;
                    openListed(group,slot);break;
                case 1:PresetShelf.askName(this,"Rename device preset",title,"Save name",32,value->{
                    if(!title.equals(value))libraryTask("Renaming preset…",(link,packet)->{
                        PlusLibrary.rename(link,packet,group,slot,title,value);
                        PlusLibrary updated=PlusLibrary.read(link);
                        int active=PlusUsbProtocol.required(PlusUsbProtocol.read(link,PlusLibrary.base(group)),PlusLibrary.base(group),4)[3]&255;
                        return ()->{
                            catalogue=updated;
                            if(active==22+slot && title.equals(stageNames[group])){
                                stageNames[group]=value;
                                storage.edit().putString("draft",draftJson()).apply();
                            }
                            syncText("Preset name saved.");
                        };
                    });
                    return true;
                });break;
                case 2:chooseSlotDestination(group,slot,title);break;
                case 3:storage.edit().putInt("defaultSlot:"+group,slot==preferred?-1:slot).apply();render(true);break;
                case 4:confirmSlotChange(group,slot,-1,title,false);break;
                case 5:confirmSlotChange(group,slot,-1,title,true);break;
                default:break;
            }
        }).setNegativeButton("Cancel",null).show();
    }

    private void chooseSlotDestination(int group,int source,String title){
        java.util.ArrayList<Integer> slots=new java.util.ArrayList<>();
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();
        for(int i=0;i<20;i++)if(catalogue.names[group][i]==null){
            slots.add(i);labels.add("Slot "+(i+1));
        }
        if(slots.isEmpty()){toast("No free slot in this bank.");return;}
        new AlertDialog.Builder(this).setTitle("Move "+title).setItems(labels.toArray(new String[0]),
                (d,i)->confirmSlotChange(group,source,slots.get(i),title,true)).setNegativeButton("Cancel",null).show();
    }

    private void confirmSlotChange(int group,int slot,int destination,String title,boolean remove){
        String action=destination>=0?"Move":remove?"Remove":"Reset to Flat";
        String detail=destination>=0?"The filters and name will move to slot "+(destination+1)+"."
                :remove?"This clears the saved slot.":"This replaces the saved filters with Flat.";
        new AlertDialog.Builder(this).setTitle(action+" · "+title)
                .setMessage(detail+" Pause your audio first. The 5K Plus selects presets temporarily to verify the change.")
                .setNegativeButton("Cancel",null).setPositiveButton(action,(d,i)->libraryTask(action+"…",(link,packet)->{
                    int tag=PlusLibrary.base(group);
                    int previous=PlusUsbProtocol.required(PlusUsbProtocol.read(link,tag),tag,4)[3]&255;
                    PlusLibrary.organize(link,packet,group,slot,destination,title,remove);
                    PlusLibrary updated=PlusLibrary.read(link);
                    boolean updatedWorking=previous==22+slot && destination<0;
                    PlusPreset.Channel[][] result=updatedWorking?PlusLibrary.current(link,group):null;
                    return ()->{
                        catalogue=updated;
                        if(remove && storage.getInt("defaultSlot:"+group,-1)==slot)
                            storage.edit().putInt("defaultSlot:"+group,destination).apply();
                        if(updatedWorking && title.equals(stageNames[group]) && (group==2)==(mode==PlusPreset.Mode.SHARED)){
                            java.util.Map<String,String> before=wholeDraft();
                            if(group==1){draft[1]=result[1][0];draft[2]=result[1][1];}
                            else draft[0]=result[group][0];
                            stageNames[group]=remove?"Flat":title;
                            SharedPreferences.Editor change=storage.edit();
                            replacedDraft(before,change,group);
                            change.putString("draft",draftJson()).apply();
                        }
                        syncText(destination>=0?"Preset moved to slot "+(destination+1)+".":remove?"Slot cleared.":"Slot reset to Flat.");
                    };
                })).show();
    }

    private void loadCatalogue(){
        if(!writable() || libraryBusy || applying){requestCatalogue=false;return;}requestCatalogue=true;
        libraryTask((link,packet)->{PlusLibrary c=PlusLibrary.read(link);return ()->{catalogue=c;if(page==0 && presetsOpen)render(true);};});
    }
    private void openListed(int group,int slot){
        if(!writable() || libraryBusy || catalogue==null || reversible.pending())return;
        if(loadTogether && group==0){pairFirst=slot;render(true);return;}
        int[] selected={pairFirst,-1,-1};selectSlot(catalogue,loadTogether?PlusLibrary.PAIR:group,group,selected,slot);
    }
    private Button pairingButton;
    private TextView pairingDetail;
    private void pairingState(){
        if(pairingButton==null)return;
        boolean available=supports(PlusSupport.PAIRING) && levels!=null && levels.hasPairingStatus;
        pairingButton.setEnabled(available);
        if (!available) {
            pairingButton.setText("Turn off automatic pairing");
            if (pairingDetail != null) pairingDetail.setText(supports(PlusSupport.PAIRING)
                    ? "Reading Bluetooth pairing status from your 5K Plus…"
                    : PlusSupport.PAIRING.blocker(connection.status));
            return;
        }
        boolean automatic = levels.automaticPairing;
        boolean open = levels.pairing;
        pairingButton.setText(automatic ? "Turn off automatic pairing"
                : open ? "Close pairing mode on 5K Plus" : "Turn on automatic pairing");
        String status = open ? "Your 5K Plus is in Bluetooth pairing mode. New devices can pair."
                : "Bluetooth pairing mode is closed on your 5K Plus.";
        String explanation = automatic
                ? "Turning off automatic pairing closes pairing mode and keeps the 5K Plus from opening it automatically."
                : open ? "Automatic pairing is off. Close pairing mode to stop accepting new devices now."
                : "Automatic pairing is off. You can start pairing manually on the 5K Plus to add a new device.";
        if (pairingDetail != null) pairingDetail.setText(status + " " + explanation
                + " Previously paired devices can still reconnect.");
    }
    private void changePairing(){
        if(!supports(PlusSupport.PAIRING) || levels==null || !levels.hasPairingStatus)return;
        boolean enable=!levels.automaticPairing && !levels.pairing;
        if(connection.enqueue((link,state)->{
            try{PlusUsbProtocol.automaticPairing(link,state.packetSize,enable);}
            catch(IOException e){runOnUiThread(()->toast(e.getMessage()));}
        }))pairingButton.setEnabled(false);
    }
    private TextView bluetoothAudioStatus;
    @Override void bluetoothAudioChanged(){
        if(bluetoothAudioStatus==null)return;
        String address=binding()!=null && !binding().bluetooth.isEmpty()?binding().bluetooth:connection.address();
        String state=BluetoothPages.linkedStatus(this,address,true);
        bluetoothAudioStatus.setText(state);
        bluetoothAudioStatus.setVisibility(state.equalsIgnoreCase(connection.label)?View.GONE:View.VISIBLE);
    }

    private void renderDevice(LinearLayout body) {
        LinearLayout status = LabStyle.card(this, body);
        add(status, text(connection.label, 15, INK, true), 8);
        bluetoothAudioStatus=text("",14,MUTED,false);
        add(status,bluetoothAudioStatus,4);
        bluetoothAudioChanged();
        if (connection.status == null && !connection.searching)
            add(status, button("Connect", true, this::retryDiscovery), 8);
        if(binding()!=null){
            DeviceProfile profile=binding().profile;
            add(status,text(profile.model.label,15,INK,true),4);
            TextView mac=text(profile.bluetoothMacLabel(),14,MUTED,false);
            mac.setTextIsSelectable(true);
            add(status,mac,4);
        }
        Button manage=button("Bluetooth & devices",false,()->DeviceBinding.manage(this));
        manage.setEnabled(!applying && !libraryBusy);add(status,manage,8);
        if (connection.status != null) {
            pairingButton=button("Turn off automatic pairing",false,this::changePairing);
            add(status,pairingButton,6);pairingState();
            pairingDetail=text("",14,MUTED,false);
            add(status,pairingDetail,4);pairingState();
            CompanionActions.sectionTitle(status,"Device status");
            deviceInfo = text("",15,INK,false);
            add(status,deviceInfo,8); updateDeviceInfo();

        }
        addButtonLayoutPreview(body, true);
        fillFirmware(LabStyle.card(this, body));
    }

    private void updateDeviceInfo() {
        if (deviceInfo == null || connection.status == null) return;
        PlusUsbProtocol.Status r = connection.status;
        String input = r.inputLabel() + (r.sampleRate>0 ? Peq.fmt(" · %.1f kHz",r.sampleRate/1000.0) : "")
                + (r.bits>0 ? " · "+r.bits+" bit" : "");
        deviceInfo.setText(r.mode.deviceLabel+(r.percent>=0 ? "\nBattery · "+r.percent+"%\n"+connection.batteryEta : "")
                +"\nInput · "+input+(r.output.isEmpty() ? "" : "\nOutput · "+r.output));
    }

    private interface HardwareTask { Runnable run(PlusUsbProtocol.Transport link,int packet) throws IOException; }

    private void libraryTask(HardwareTask task){libraryTask("Reading device presets…",task);}

    private void libraryTask(String message,HardwareTask task) {
        if(swapPending() || channelSwapBusy){toast("Finish the channel swap in Audio first.");return;}
        if(blind.active() || blindBusy){toast("End and restore the comparison first.");return;}
        if (!writable()) { toast(PlusSupport.LIVE_EQ.blocker(connection.status)); return; }
        if (libraryBusy || applying) { toast("Wait for the current device operation to finish."); return; }
        int epoch=sessionEpoch;
        libraryBusy=true;
        syncText(message);
        render(true);
        if(!connection.enqueue((link,state) -> {
            Runnable result;
            try {
                if(blind.active())throw new IOException("End and restore the comparison first.");
                result=task.run(link,state.packetSize);
            }
            catch(IOException | IllegalArgumentException e) { result=() -> showError(e.getMessage()); }
            final Runnable done=result;
            int[] power=readPower(link);
            java.util.Map<Integer,byte[]> read=null;
            try{read=new PlusApply(link,state).read(PlusApply.WORKING);}
            catch(IOException unread){/* The next sync checks again before writing. */}
            final java.util.Map<Integer,byte[]> live=read;
            runOnUiThread(() -> {
                if (isDestroyed() || epoch!=sessionEpoch || connection.status==null) return;
                libraryBusy=false;
                boolean changed=updatePower(power);
                done.run();
                if(live==null)eqChecked=false;
                else if(storage.contains("draft"))settleDeviceEq(live);
                if(changed || page==0)render(true);
                syncPending();
            });
        })){
            libraryBusy=false;
            syncText("Connect the 5K Plus to continue.");
            render(true);
        }
    }

    private void selectSlot(PlusLibrary library,int choice,int group,int[] selected,int slot) {
            selected[group]=slot;

            libraryTask((link,packet)-> {
                PlusPreset.Channel[][] banks=PlusLibrary.load(link,packet,choice,selected);
                return () -> {
                    java.util.Map<String,String> before=wholeDraft();
                    String mapping = choice==PlusLibrary.PAIR ? storage.getString(PlusLibrary.pairKey(banks),"") : "";
                    switchMode(choice==2 ? PlusPreset.Mode.SHARED : PlusPreset.Mode.LAYERED);
                    if (choice==2) draft[0]=banks[2][0];
                    else { draft[0]=banks[0][0]; draft[1]=banks[1][0]; draft[2]=banks[1][1]; }
                    if (!mapping.isEmpty()) loadDraft(mapping);
                    for(int g:PlusLibrary.groups(choice)) stageNames[g]=library.title(g,selected[g]);
                    if(mapping.isEmpty())name=choice==PlusLibrary.PAIR?stageNames[0]:"";
                    pairFirst=-1;loadTogether=false;presetsOpen=false; currentBank=choice==1 ? 1 : 0; page=0;
                    SharedPreferences.Editor change=storage.edit();
                    boolean canUndo=replacedDraft(before,change,PlusLibrary.groups(choice));
                    change.putString("draft",draftJson()).remove(PlusHold.WAITING).apply();
                    if(canUndo)toast("Loaded. Undo brings back your earlier draft.");
                    syncText("Loaded from the 5K Plus."); render(false);
                };
            });
    }

    private void nameDevicePreset(int stage) {
        if(stage==2 || stage==PlusLibrary.PAIR){saveDevicePreset(stage);return;}
        new AlertDialog.Builder(this).setTitle("Save to 5K Plus")
            .setItems(new String[]{PlusLibrary.GROUPS[stage],"Main EQ and Channel Match together"},(d,i)->saveDevicePreset(i==1?PlusLibrary.PAIR:stage))
            .setNegativeButton("Cancel",null).show();
    }
    private void saveDevicePreset(int group){
        if(group==PlusLibrary.PAIR){saveDevicePreset(group,-1,null);return;}
        if(!writable()){toast(PlusSupport.PRESET_SLOTS.blocker(connection.status));return;}
        libraryTask((link,packet)->{
            PlusLibrary listed=PlusLibrary.read(link);
            int tag=PlusLibrary.base(group);
            int active=(PlusUsbProtocol.required(PlusUsbProtocol.read(link,tag),tag,4)[3]&255)-22;
            return ()->chooseSaveSlot(group,listed,active);
        });
    }

    private void chooseSaveSlot(int group,PlusLibrary listed,int active){
        java.util.ArrayList<Integer> slots=new java.util.ArrayList<>();
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();
        if(active>=0 && active<20 && listed.names[group][active]!=null){
            slots.add(active);labels.add("Replace slot "+(active+1)+" · "+listed.names[group][active]);
        }
        slots.add(-1);labels.add("Save in a free slot");
        for(int i=0;i<20;i++)if(i!=active && listed.names[group][i]!=null){
            slots.add(i);labels.add("Replace slot "+(i+1)+" · "+listed.names[group][i]);
        }
        new AlertDialog.Builder(this).setTitle("Save to 5K Plus").setItems(labels.toArray(new String[0]),(d,i)->{
            int slot=slots.get(i);
            saveDevicePreset(group,slot,slot<0?null:listed.names[group][slot]);
        }).setNegativeButton("Cancel",null).show();
    }

    private void saveDevicePreset(int group,int target,String previousName) {
        if(reversible.pending()){toast("Finish the EQ restoration check in Debug first.");return;}
        if (!writable()) { toast(PlusSupport.PRESET_SLOTS.blocker(connection.status)); return; }
        if (group==0 && draft[0].bands.size()>10) {
            showError("This USR bank holds 10 physical filters. Save a USR + SPK pair to retain the shared overflow, or save a 30-band EQ."); return;
        }
        PlusPreset.Channel[][] banks=new PlusPreset.Channel[3][];
        try {
            PlusPreset.Banks routed = PlusPreset.playbackBanks(group==2 ? PlusPreset.Mode.SHARED : PlusPreset.Mode.LAYERED,
                group==1 ? PlusPreset.Channel.flat() : draft[0], group==0 ? PlusPreset.Channel.flat() : draft[1],
                group==0 ? PlusPreset.Channel.flat() : draft[2]);
            if(group==2) banks[2]=new PlusPreset.Channel[]{routed.user};
            else { banks[0]=new PlusPreset.Channel[]{routed.user}; banks[1]=routed.match; }
        } catch(IllegalArgumentException e) { showError(e.getMessage()); return; }
        EditText field=new EditText(this); field.setSingleLine(true);
        field.setText(presetTitle(group));field.setSelectAllOnFocus(true);
        LinearLayout fields=form(); labelled(fields,"Preset name",field);
        String what=group==PlusLibrary.PAIR ? "USR + SPK pair" : PlusLibrary.GROUPS[group];
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Save "+what)
                .setMessage(target<0?"This saves the selected EQ in a free device slot.":
                        "This replaces "+previousName+" in slot "+(target+1)+".")
                .setView(fields).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
        d.setOnShowListener(ignored -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String title=field.getText().toString().trim();
            if(title.isEmpty() || title.getBytes(StandardCharsets.UTF_8).length>32) { field.setError("Use 1–32 UTF-8 bytes."); return; }
            if(!writable()){toast(PlusSupport.PRESET_SLOTS.blocker(connection.status));return;}
            d.dismiss(); libraryTask((link,packet)-> {
                int slot=PlusLibrary.save(link,packet,group,title,banks,target,previousName);
                PlusPreset.Channel[][] physical=PlusLibrary.current(link,group);
                return () -> { catalogue=null;requestCatalogue=false;pairFirst=-1;loadTogether=false;
                    java.util.Map<String,String> before=wholeDraft();
                    switchMode(group==2 ? PlusPreset.Mode.SHARED : PlusPreset.Mode.LAYERED);
                    if(group==2) draft[0]=physical[2][0];
                    else if(group!=PlusLibrary.PAIR) { draft[0]=physical[0][0]; draft[1]=physical[1][0]; draft[2]=physical[1][1]; }
                    currentBank=group==1 ? 1 : 0;
                    for (int g:PlusLibrary.groups(group)) stageNames[g]=title;
                    if(group==PlusLibrary.PAIR)name=title;
                    String serialized=draftJson();
                    SharedPreferences.Editor save=storage.edit().putString("draft",serialized);
                    replacedDraft(before,save,PlusLibrary.groups(group));
                    if(group==PlusLibrary.PAIR)save.putString(PlusLibrary.pairKey(banks),serialized);
                    save.apply();
                    toast("Verified "+what+" in slot "+(slot+1)+"."); render(false);
                };
            });
        })); d.show();
    }

    private LinearLayout form() {
        LinearLayout fields = column();
        fields.setPadding(dp(20), dp(6), dp(20), dp(8));
        fields.setFocusableInTouchMode(true);
        return fields;
    }

    private void labelled(LinearLayout view, String label, EditText field) {
        field.setId(View.generateViewId());
        TextView caption = text(label, 14, INK, false);
        caption.setLabelFor(field.getId());
        add(view, caption, 10);
        add(view, field, 0);
    }

    private void rememberStages(int... groups){
        SharedPreferences.Editor change=storage.edit();
        PlusHistory history=history();
        for(int g:groups){
            history.forget(g);
            change.putString("reload:"+g,stageText(g));
        }
        saveHistory(change,history);
        change.apply();
    }
    private SharedPreferences workbench(){return getSharedPreferences("peq-workbench",MODE_PRIVATE);}
    /** Everything that one Undo of a load returns. */
    private java.util.Map<String,String> wholeDraft(){
        java.util.Map<String,String> saved=new java.util.LinkedHashMap<>();
        try{
            JSONObject data=new JSONObject(draftJson());
            for(java.util.Iterator<String> keys=data.keys();keys.hasNext();){String key=keys.next();saved.put(key,data.getString(key));}
        }catch(JSONException error){throw new IllegalStateException(error);}
        for(int g=0;g<PlusHistory.STAGES;g++)saved.put("reload:"+g,storage.getString("reload:"+g,""));
        saved.put("tuningId",workbench().getString("receivedTuningId",""));
        if(eqHeld || storage.getBoolean(PlusHold.KEPT,false))saved.put("held","1");
        return saved;
    }
    /** Call after replacing the draft and its names. Returns true when one Undo brings the earlier draft back. */
    private boolean replacedDraft(java.util.Map<String,String> before,SharedPreferences.Editor change,int... loaded){
        PlusHistory history=history();
        int[] stages=storage.contains("draft")?PlusHistory.affected(before,wholeDraft(),loaded):new int[0];
        history.replaced(before,stages);
        saveHistory(change,history);
        for(int g:loaded)change.putString("reload:"+g,stageText(g));
        return stages.length>0;
    }
    private void restoreDraft(java.util.Map<String,String> saved,PlusHistory history){
        SharedPreferences.Editor change=storage.edit();
        saveHistory(change,history);
        for(int g=0;g<PlusHistory.STAGES;g++)change.putString("reload:"+g,saved.getOrDefault("reload:"+g,""));
        workbench().edit().putString("receivedTuningId",saved.getOrDefault("tuningId","")).apply();
        editHandler.removeCallbacks(flushEdit);
        synchronized(storage){
            PlusHold hold=new PlusHold(storage.getAll());
            // A draft that was waiting for the listener's choice returns the same way.
            save(change,saved.containsKey("held")?hold.received(draftJson()):hold.edited(draftJson(),binding().lease));
            change.apply();
        }
        syncText("Phone draft · Connect to apply to your 5K Plus.");
        recheckDeviceEq();
        if(!checkingEq)syncPending();
    }
    private static void save(SharedPreferences.Editor edit,java.util.Map<String,Object> change){
        for(java.util.Map.Entry<String,Object> entry:change.entrySet()){
            Object value=entry.getValue();
            if(value==null)edit.remove(entry.getKey());
            else if(value instanceof Boolean)edit.putBoolean(entry.getKey(),(Boolean)value);
            else if(value instanceof Long)edit.putLong(entry.getKey(),(Long)value);
            else edit.putString(entry.getKey(),value.toString());
        }
    }
    private void rememberPreset(){if(mode==PlusPreset.Mode.SHARED)rememberStages(2);else rememberStages(0,1);}
    private PlusPreset.Channel mainFor(PlusPreset.Mode layout){
        if(layout==mode)return draft[0];
        if(inactiveMain!=null)return inactiveMain;
        String known=storage.getString("reload:"+(layout==PlusPreset.Mode.SHARED?2:0),"");
        if(!known.isEmpty()){
            try{return PlusPreset.parse(known,false,30)[0];}
            catch(IllegalArgumentException malformed){/* Start from the current draft. */}
        }
        // Older versions used the same Main draft on both tabs. Snapshot it once when upgrading.
        return layout==PlusPreset.Mode.LAYERED && draft[0].bands.size()>PlusPreset.sharedCapacity(draft[1],draft[2])
                ? PlusPreset.Channel.flat() : draft[0];
    }
    private void switchMode(PlusPreset.Mode layout){
        if(layout==mode)return;
        PlusPreset.Channel previous=draft[0];
        draft[0]=mainFor(layout);
        inactiveMain=previous;
        mode=layout;
    }
    private void ensureReloadPoints(){
        if(inactiveMain==null)inactiveMain=mainFor(mode==PlusPreset.Mode.LAYERED?PlusPreset.Mode.SHARED:PlusPreset.Mode.LAYERED);
        SharedPreferences.Editor edit=storage.edit();
        for(int g=0;g<3;g++){
            String key="reload:"+g;
            if(!storage.getString(key,"").isEmpty())continue;
            String original=editSteps("undo:"+g).optString(0,"");
            if(PlusHistory.isLoad(original))original="";
            edit.putString(key,original.isEmpty()?stageText(g):original);
        }
        edit.apply();
    }
    private void clearFilters(int g){
        if(g!=editStage() || libraryBusy || blind.active() || blindBusy)return;
        ensureReloadPoints();
        if(g==1){
            draft[1]=draft[1].clearFilters();
            draft[2]=draft[2].clearFilters();
        }else draft[0]=draft[0].clearFilters();
        saveFilterEdit(false);
        render(true);
    }
    private void reloadStage(int g){
        if(g!=editStage() || libraryBusy || blind.active() || blindBusy)return;
        ensureReloadPoints();
        String source=storage.getString("reload:"+g,"");
        try{
            if(source.equals(stageText(g))){toast("Starting filters already loaded.");return;}
            PlusPreset.Channel[] saved=PlusPreset.parse(source,g==1,g==1?20:30),next=draft.clone();
            if(g==1){next[1]=saved[0];next[2]=saved[1];}else next[0]=saved[0];
            PlusPreset.playbackBanks(mode,next[0],next[1],next[2]);
            draft=next;saveFilterEdit(false);render(true);
        }catch(IllegalArgumentException error){showError(error.getMessage());}
    }
    private String draftJson() {
        try {
            return new JSONObject().put("name", name).put("mode", mode.name()).put("usrName",stageNames[0]).put("spkName",stageNames[1]).put("allName",stageNames[2])
                .put("shared", PlusPreset.file(new PlusPreset.Channel[]{draft[0]}, 30))
                .put("inactiveMain", PlusPreset.file(new PlusPreset.Channel[]{mainFor(
                        mode==PlusPreset.Mode.LAYERED?PlusPreset.Mode.SHARED:PlusPreset.Mode.LAYERED)}, 30))
                .put("match", PlusPreset.file(new PlusPreset.Channel[]{draft[1], draft[2]}, 20)).toString();
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    private boolean loadDraft(String value) { return loadDraft(value,false); }
    private boolean loadDraft(String value,boolean restoreWorkspace) {
        if (value.isEmpty()) return false;
        try {
            JSONObject data = new JSONObject(value);
            PlusPreset.Channel shared = PlusPreset.parse(data.getString("shared"), false, 30)[0];
            PlusPreset.Channel[] match = PlusPreset.parse(data.getString("match"), true, 20);
            PlusPreset.Mode layout=PlusPreset.Mode.valueOf(data.getString("mode"));
            if(restoreWorkspace){
                String inactive=data.optString("inactiveMain","");
                try{inactiveMain=inactive.isEmpty()?null:PlusPreset.parse(inactive,false,30)[0];}
                catch(IllegalArgumentException malformed){inactiveMain=null;}
                mode=layout;
            }else switchMode(layout);
            name = data.getString("name");
            stageNames[0]=data.optString("usrName"); stageNames[1]=data.optString("spkName"); stageNames[2]=data.optString("allName");
            draft = new PlusPreset.Channel[]{shared, match[0], match[1]};
            currentBank = 0;
            return true;
        } catch (IllegalArgumentException | JSONException error) {
            return false;
        }
    }

    private void saveInline(){
        int bank=mode==PlusPreset.Mode.LAYERED?currentBank:0;
        responsePlot.update(bank==0?PlusPreset.response(draft[0],48000):null,responseChannels(bank));
        saveFilterEdit(true);
    }

    private PeqResponse[] responseChannels(int bank) {
        return bank==0?new PeqResponse[0]
                :new PeqResponse[]{PlusPreset.response(draft[1],48000),PlusPreset.response(draft[2],48000)};
    }
    private int editStage(){return mode==PlusPreset.Mode.SHARED?2:currentBank;}
    private org.json.JSONArray editSteps(String key) {
        try {return new org.json.JSONArray(storage.getString(key,"[]"));}
        catch(JSONException malformed){return new org.json.JSONArray();}
    }
    private static final String LOADS="draftLoads";
    private PlusHistory history() {
        PlusHistory history=new PlusHistory();
        for(int g=0;g<PlusHistory.STAGES;g++){
            org.json.JSONArray back=editSteps("undo:"+g), forward=editSteps("redo:"+g);
            for(int i=0;i<back.length();i++)history.undo.get(g).add(back.optString(i,""));
            for(int i=0;i<forward.length();i++)history.redo.get(g).add(forward.optString(i,""));
        }
        try{
            org.json.JSONArray loads=new org.json.JSONArray(storage.getString(LOADS,"[]"));
            for(int i=0;i<loads.length();i++){
                JSONObject entry=loads.getJSONObject(i), saved=entry.getJSONObject("draft");
                java.util.Map<String,String> draft=new java.util.LinkedHashMap<>();
                for(java.util.Iterator<String> keys=saved.keys();keys.hasNext();){String key=keys.next();draft.put(key,saved.getString(key));}
                history.loads.put(Long.toString(entry.getLong("id")),draft);
            }
        }catch(JSONException malformed){/* Steps without their draft are dropped below. */}
        history.prune();
        return history;
    }
    private static void saveHistory(SharedPreferences.Editor change,PlusHistory history) {
        for(int g=0;g<PlusHistory.STAGES;g++){
            change.putString("undo:"+g,new org.json.JSONArray(history.undo.get(g)).toString());
            change.putString("redo:"+g,new org.json.JSONArray(history.redo.get(g)).toString());
        }
        try{
            org.json.JSONArray loads=new org.json.JSONArray();
            for(java.util.Map.Entry<String,java.util.Map<String,String>> load:history.loads.entrySet())
                loads.put(new JSONObject().put("id",Long.parseLong(load.getKey())).put("draft",new JSONObject(load.getValue())));
            change.putString(LOADS,loads.toString());
        }catch(JSONException error){throw new IllegalStateException(error);}
    }
    private String stageText(int stage) {
        return PlusPreset.file(stage==1?new PlusPreset.Channel[]{draft[1],draft[2]}:
                new PlusPreset.Channel[]{mainFor(stage==2?PlusPreset.Mode.SHARED:PlusPreset.Mode.LAYERED)},stage==1?20:30);
    }
    private void showHistoryState(){
        if(undoEdit==null || redoEdit==null)return;
        int stage=editStage();
        undoEdit.setEnabled(!libraryBusy && editSteps("undo:"+stage).length()>0);
        redoEdit.setEnabled(!libraryBusy && editSteps("redo:"+stage).length()>0);
    }
    private void saveFilterEdit(boolean typing) {
        int stage=editStage();
        SharedPreferences.Editor change=storage.edit();
        try {
            JSONObject before=new JSONObject(storage.getString("draft","{}"));
            String previous=before.optString(stage==1?"match":"shared");
            if(!previous.isEmpty() && !previous.equals(stageText(stage))){
                if(storage.getString("reload:"+stage,"").isEmpty())change.putString("reload:"+stage,previous);
                PlusHistory history=history();
                history.edited(stage,previous);
                saveHistory(change,history);
            }
        } catch(JSONException malformed){change.remove("undo:"+stage).remove("redo:"+stage);}
        saveDraft(typing,change);
        showHistoryState();
    }
    private void moveEdit(boolean undo){
        if(libraryBusy || blind.active() || blindBusy)return;
        int stage=editStage();
        PlusHistory history=history();
        PlusHistory.Step step=history.next(undo,stage);
        if(step==null)return;
        java.util.Map<String,String> current=wholeDraft();
        String filters=stageText(stage);
        try {
            if(step.draft!=null){
                int shown=currentBank;
                if(!loadDraft(new JSONObject(step.draft).toString(),true)){showError("The earlier draft could not be read.");return;}
                currentBank=mode==PlusPreset.Mode.LAYERED?shown:0;
                history.moved(undo,stage,filters,current);
                restoreDraft(step.draft,history);
                render(true);
                return;
            }
            PlusPreset.Channel[] recovered=PlusPreset.parse(step.filters,stage==1,stage==1?20:30);
            PlusPreset.Channel[] next=draft.clone();
            if(stage==1){next[1]=recovered[0];next[2]=recovered[1];}else next[0]=recovered[0];
            PlusPreset.playbackBanks(mode,next[0],next[1],next[2]);
            SharedPreferences.Editor change=storage.edit();
            history.moved(undo,stage,filters,current);
            saveHistory(change,history);
            draft=next;
            saveDraft(false,change);
            render(true);
        }catch(IllegalArgumentException problem){showError(problem.getMessage());}
    }
    private void saveDraft(){saveDraft(false,storage.edit());}
    private void saveDraft(boolean typing,SharedPreferences.Editor change) {
        synchronized (storage) {
            save(change,new PlusHold(storage.getAll()).edited(draftJson(),binding().lease));
            change.apply();
        }
        editHandler.removeCallbacks(flushEdit);
        if(typing && writable()){
            syncText("Syncing EQ…");editHandler.postDelayed(flushEdit,180);
        }else syncPending();
    }

    private void saveNamed(int group) {
        EditText value = new EditText(this);
        value.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        value.setText(presetTitle(group));
        value.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(48)});
        LinearLayout fields = form();
        labelled(fields, "Preset name", value);
        AlertDialog prompt = new AlertDialog.Builder(this).setTitle("Save preset on this phone").setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        prompt.setOnShowListener(ignored -> prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String entered = value.getText().toString().trim();
            if (entered.isEmpty()) { value.setError("Enter a preset name."); return; }
            if (storage.contains("preset:" + entered)) {
                new AlertDialog.Builder(this).setTitle("Replace " + entered + "?").setNegativeButton("Cancel", null)
                    .setPositiveButton("Replace", (dialog, which) -> saveNamed(group,entered, prompt)).show();
            } else saveNamed(group,entered, prompt);
        }));
        prompt.show();
    }

    private void saveNamed(int group,String entered, AlertDialog prompt) {
        name=entered;renameDraft(group,entered);rememberPreset();
        String serialized = draftJson();
        try{
            String entry=forPhone(new JSONObject(serialized),draftRouting()).put("phoneTitleStage",group).toString();
            storage.edit().putString("preset:" + name,entry).putString("draft",serialized).apply();
        }catch(JSONException error){throw new IllegalStateException(error);}
        prompt.dismiss();
        toast("Preset saved on this phone.");
        render(true);
    }

    private void pick(int request) {
        Intent file = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain");
        startActivityForResult(file, request);
    }

    private void exportBank(boolean matching) {
        try {
            PlusPreset.Banks plan = PlusPreset.playbackBanks(mode, draft[0], draft[1], draft[2]);
            PlusPreset.Channel[] channels = matching ? channelsSwapped() ? new PlusPreset.Channel[]{plan.match[1],plan.match[0]} : plan.match : new PlusPreset.Channel[]{plan.user};
            int slots = matching ? 20 : mode == PlusPreset.Mode.LAYERED ? 10 : 30;
            awaitingExport = PlusPreset.file(channels, slots);
            String bank = matching ? "spk" : mode == PlusPreset.Mode.LAYERED ? "usr" : "b30";
            String filename = presetTitle(matching?1:mode==PlusPreset.Mode.SHARED?2:0).replaceAll("[^A-Za-z0-9_-]+", "-");
            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "x5k.plus." + bank + "." + filename + ".txt");
            startActivityForResult(save, EXPORT);
        } catch (IllegalArgumentException error) {
            showError(error.getMessage());
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (pairFiles.result(request,result,data,io,this::importPair) || graphInputs.result(request,result,data)) return;
        if(request==PlusBlindPanel.FIRST_FILE || request==PlusBlindPanel.SECOND_FILE){
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            Uri uri=data.getData();
            io.execute(()->{
                try{
                    String fileName="Imported Main EQ";
                    try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
                        if(cursor!=null && cursor.moveToFirst() && !cursor.isNull(0))fileName=cursor.getString(0);
                    }
                    String contents=readText(uri), title=fileName.length()>128?fileName.substring(0,128):fileName;
                    runOnUiThread(()->{if(isDestroyed())return;try{blind.file(request-PlusBlindPanel.FIRST_FILE,title,contents);}
                        catch(IOException e){showError(e.getMessage());}});
                }catch(IOException | RuntimeException e){runOnUiThread(()->{if(!isDestroyed())showError("Could not open the comparison file. "+e.getMessage());});}
            });
            return;
        }
        if (request == PlusConnection.ENABLE_RADIO) { connection.enabledRadio(result == RESULT_OK); return; }
        if(request==LAB_RESULT && result==RESULT_OK && data!=null) {
            if(data.hasExtra(FitPair.EXTRA)){
                try{
                    blind.generatedFits(data.getStringExtra(FitPair.EXTRA));
                    navigate(LabStyle.BLIND);
                }catch(IOException error){showError(error.getMessage());}
                return;
            }
            String tuning=data.getStringExtra("tuningText");
            if(tuning==null) navigate(data.getIntExtra("nav",EQ));
            else try {
                String match=data.getStringExtra("matchText");
                PlusPreset.Channel[] next=draft.clone();
                boolean generated=data.getBooleanExtra("generated",false);
                java.util.Map<String,String> before=wholeDraft();
                PlusPreset.Mode layout=match!=null && !match.isEmpty()?PlusPreset.Mode.LAYERED
                    :generated?PlusPreset.Mode.SHARED:mode;
                next[0]=mainFor(layout);
                if(match!=null && !match.isEmpty()){
                    PlusPreset.Channel[] ears=PlusPreset.parse(PlusHistory.onEars(match,channelsSwapped()),true,20);next[1]=ears[0];next[2]=ears[1];
                }
                if(!tuning.isEmpty())next[0]=PlusPreset.parse(tuning,false,30)[0];
                PlusPreset.playbackBanks(layout,next[0],next[1],next[2]);
                switchMode(layout);draft=next;
                String title=data.getStringExtra("tuningName");
                name=title==null || title.trim().isEmpty()?"Library EQ":title;
                if(!tuning.isEmpty())stageNames[mode==PlusPreset.Mode.SHARED?2:0]=name;
                if(match!=null && !match.isEmpty())stageNames[1]=name;
                currentBank=tuning.isEmpty()?1:0;page=0;pairedPage=false;
                graphInputs.useFit(data.getStringExtra("graphInputs"));
                int main=mode==PlusPreset.Mode.SHARED?2:0;
                boolean paired=match!=null && !match.isEmpty();
                SharedPreferences.Editor change=storage.edit();
                replacedDraft(before,change,tuning.isEmpty()?paired?new int[]{1}:new int[0]:paired?new int[]{main,1}:new int[]{main});
                // Held in the same commit: rotating or closing the app is not an answer to the question below.
                save(change,new PlusHold(storage.getAll()).received(draftJson()));
                change.apply();
                boolean[] sending={false};
                String id=data.getStringExtra("tuningId");
                if(id!=null && !id.isEmpty())workbench().edit().putString("receivedTuningId",id).apply();
                syncText("Library draft loaded."); render(false);
                applyDraftPrompt=new AlertDialog.Builder(this).setTitle("Apply this draft to the Plus?").setMessage(name)
                    .setPositiveButton("Use EQ",(d,w)->{
                        if(!writable())return;
                        sending[0]=true;
                        sendDraft();
                    })
                    .setNegativeButton("Keep on phone",null).setOnDismissListener(d->{
                        applyDraftPrompt=null;
                        if(!sending[0] && !isDestroyed() && !isChangingConfigurations())recheckDeviceEq();
                    }).show();
                applyDraftPrompt.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(writable());
            } catch(IllegalArgumentException e) {showError(e.getMessage());}
            return;
        }
        if (request != IMPORT_SHARED && request != IMPORT_MATCH && request != EXPORT) return;
        String pending = awaitingExport;
        if (request == EXPORT) awaitingExport = null;
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        int limit = mode == PlusPreset.Mode.SHARED ? 30 : request == IMPORT_MATCH
            ? PlusPreset.matchCapacity(draft[0]) : PlusPreset.sharedCapacity(draft[1], draft[2]);
        io.execute(() -> {
            try {
                if (request == EXPORT) {
                    if (pending == null) throw new IOException("Prepare the preset export again.");
                    try (OutputStream output = getContentResolver().openOutputStream(uri)) {
                        if (output == null) throw new IOException("The selected file could not be opened.");
                        output.write(pending.getBytes(StandardCharsets.UTF_8));
                    }
                    runOnUiThread(() -> toast("Preset file exported."));
                } else {
                    boolean stereo = request == IMPORT_MATCH;
                    PlusPreset.Channel[] imported = PlusPreset.parse(readText(uri), stereo, limit);
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        java.util.Map<String,String> before=wholeDraft();
                        if (stereo) { boolean swapped = channelsSwapped(); draft[1] = imported[swapped ? 1 : 0]; draft[2] = imported[swapped ? 0 : 1]; }
                        else draft[0] = imported[0];
                        SharedPreferences.Editor change=storage.edit();
                        replacedDraft(before,change,stereo?1:mode==PlusPreset.Mode.SHARED?2:0);
                        currentBank = stereo ? 1 : 0;
                        page = 0;
                        saveDraft(false,change);
                        render(false);
                        toast(stereo ? "Left and right match imported." : "Main EQ imported.");
                    });
                }
            } catch (IOException | IllegalArgumentException error) {
                runOnUiThread(() -> showError(error.getMessage()));
            }
        });
    }

    private String readText(Uri uri) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("The selected file could not be opened.");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] block = new byte[4096];
            int count;
            while ((count = input.read(block)) != -1) {
                if (bytes.size() + count > 100000) throw new IOException("Choose a preset text file under 100 KB.");
                bytes.write(block, 0, count);
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void syncText(String message) {
        syncMessage = message;
        if(syncLabel==null)return;
        if("Syncing EQ…".equals(message))syncLabel.syncing();
        else if("EQ verified on the 5K Plus.".equals(message))syncLabel.verified();
        else syncLabel.message(message);
    }

    /** Compare before sending anything: the filters can have changed in another app or on another phone. */
    private void checkDeviceEq(){
        if(checkingEq || connection.status==null || !writable() || !storage.contains("draft"))return;
        if(blind.active() || blindBusy || swapPending() || channelSwapBusy || reversible.pending() || libraryBusy)return;
        checkingEq=true;
        syncText("Checking the EQ on your 5K Plus…");
        int epoch=sessionEpoch;
        if(!connection.enqueue((link,state)->{
            java.util.Map<Integer,byte[]> read=null;
            boolean routed=false;
            String problem="";
            try{
                PlusApply device=new PlusApply(link,state);
                routed=PlusChannelSwap.swapped(device.read(PlusChannelSwap.DAC).get(PlusChannelSwap.DAC));
                read=device.read(PlusApply.WORKING);
            }catch(IOException error){problem=error.getMessage();}
            final java.util.Map<Integer,byte[]> live=read;
            final boolean swapped=routed;
            final String failure=problem;
            runOnUiThread(()->{
                if(isDestroyed() || epoch!=sessionEpoch)return;
                checkingEq=false;
                if(live==null){syncText("Couldn’t read the EQ on your 5K Plus. Your phone draft is saved. "+failure);return;}
                if(!followRouting(live,swapped)){syncText("Your phone draft could not be saved.");return;}
                settleDeviceEq(live);
                syncPending();
                if(page==0)render(true);
            });
        }))checkingEq=false;
    }

    /** Another phone or app may have swapped the outputs. The draft then changes sides too, so each filter stays on its ear. */
    private boolean followRouting(java.util.Map<Integer,byte[]> live,boolean swapped){
        Boolean known=draftRouting();
        if(Boolean.valueOf(swapped).equals(known))return true;
        PlusPreset.Channel[] previous=draft;
        SharedPreferences.Editor change=storage.edit().putBoolean(SWAPPED,swapped);
        if(PlusSync.turned(known,swapped,PlusSync.sameEars(live,mode,draft[0],draft[1],draft[2])))exchangeDraftEars(change);
        if(change.commit())return true;
        draft=previous;
        return false;
    }

    private void settleDeviceEq(java.util.Map<Integer,byte[]> live){
        String now=PlusSync.sound(live);
        PlusSync.Verdict verdict=new PlusHold(storage.getAll()).judge(PlusSync.matches(live,mode,draft[0],draft[1],draft[2]),now);
        eqChecked=true;
        deviceEq=now;
        graphicEq=PlusSync.graphic(live);
        eqHeld=verdict==PlusSync.Verdict.HOLD;
        if(verdict==PlusSync.Verdict.MATCHES){
            SharedPreferences.Editor change=storage.edit();
            save(change,PlusHold.matched(now,binding().lease));
            change.apply();
            queuedRevision=0;
            syncText("EQ verified on the 5K Plus.");
        }else if(eqHeld)syncText(heldMessage());
    }

    private String heldMessage(){
        return storage.getBoolean(PlusHold.OPEN,false)
                ?"The last EQ change was interrupted. Your 5K Plus may be playing an incomplete EQ."
                :graphicEq?"Your 5K Plus is using its graphic EQ, which this app can’t edit. This draft is saved on your phone."
                :"Your 5K Plus is playing a different EQ. This draft is saved on your phone.";
    }

    private void renderHeldDraft(LinearLayout body,boolean ready) {
        if(connection.status==null || !eqHeld)return;
        boolean available=ready && !applying && !checkingEq && writable() && !reversible.pending();
        if(pairedPage)add(body,text(heldMessage(),14,INK,false),6);
        Button apply=button("Apply phone draft",true,this::applyHeldDraft);
        apply.setEnabled(available);
        add(body,apply,6);
        if(graphicEq)return;
        Button open=button("Edit the EQ on the 5K Plus",false,()->loadLinkedEq(true));
        open.setEnabled(available && !loadingLinkedEq);
        add(body,open,6);
    }

    private void applyHeldDraft(){
        if(!eqHeld || deviceEq==null || !writable() || applying || libraryBusy || reversible.pending())return;
        sendDraft();
        render(true);
    }

    /** The listener chose the phone draft. While it was held, that includes replacing the EQ read from the DAC. */
    private void sendDraft(){
        SharedPreferences.Editor change=storage.edit();
        synchronized(storage){
            save(change,new PlusHold(storage.getAll()).chosen(draftJson(),binding().lease,eqHeld?deviceEq:null));
            change.apply();
        }
        eqHeld=false;
        editHandler.removeCallbacks(flushEdit);
        syncPending();
    }

    private void syncPending() {
        if(libraryBusy)return;
        if(swapPending() || channelSwapBusy){syncText("Finish the channel swap in Audio first.");return;}
        if(blind.active() || blindBusy){syncText("A blind comparison is active.");return;}
        long revision = storage.getLong("pendingRevision", 0);
        if (reversible.pending()) { syncText("Open Debug to finish the EQ restoration check."); return; }
        if (connection.status != null && eqHeld) { syncText(heldMessage()); return; }
        if (revision == 0 || revision == queuedRevision) return;
        if (connection.status == null) { syncText("Phone draft · Waiting for your 5K Plus."); return; }
        if (!writable()) { syncText(PlusSupport.LIVE_EQ.blocker(connection.status)); return; }
        if (!eqChecked) { checkDeviceEq(); return; }
        PlusPreset.Mode layout = mode;
        PlusPreset.Banks plan;
        try { plan = PlusPreset.playbackBanks(layout, draft[0], draft[1], draft[2]); }
        catch (IllegalArgumentException error) { syncText(error.getMessage()); return; }
        queuedRevision = revision;
        applying = true;
        syncText("Syncing EQ…");
        connection.enqueue((link, state) -> {
            // A replaced edit can be skipped. A started write must finish verification or rollback.
            synchronized (storage) {
                java.util.Map<String,Object> begin=blind.active()?null:new PlusHold(storage.getAll()).begin(revision);
                if (begin == null) {
                    runOnUiThread(() -> { if (!isDestroyed() && queuedRevision == revision) { applying=false; queuedRevision=0; eqChecked=false; } });
                    return;
                }
                // On disk before the first write, so a stopped app never presents a partial EQ as settled.
                SharedPreferences.Editor change=storage.edit();
                save(change,begin);
                if (!change.commit()) throw new IOException("Your phone could not save the sync state. Nothing was sent.");
            }
            try {
                String verified=new PlusApply(link, state).apply(layout, plan, storage.getString(PlusHold.VERIFIED,null));
                SharedPreferences.Editor change=storage.edit();
                save(change,PlusHold.sent(verified));
                change.apply();
                int[] power=readPower(link);
                runOnUiThread(() -> {
                    if (!isDestroyed() && queuedRevision == revision) {
                        applying=false;
                        deviceEq=verified;
                        if(updatePower(power) && page==0)render(true);
                        if(storage.getLong("editRevision",0)==revision && connection.status!=null)syncText("EQ verified on the 5K Plus.");
                    }
                });
            } catch (PlusSync.Changed outside) {
                // Nothing was written. Keep the edit and let the listener decide.
                stopped(revision,outside);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    applying=false;queuedRevision=0;eqChecked=false;
                    checkDeviceEq();
                });
            } catch (IOException error) {
                stopped(revision,error);
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        applying = false; syncText("Sync failed. " + error.getMessage());
                        showError("EQ sync failed. " + error.getMessage());
                    }
                });
                throw error;
            }
        });
    }

    private void stopped(long revision,IOException failure){
        synchronized(storage){
            SharedPreferences.Editor change=storage.edit();
            save(change,new PlusHold(storage.getAll()).stopped(revision,failure));
            change.apply();
        }
    }

    void returnToPresets(){
        page=0;presetsOpen=true;render(false);
    }

    void saveAudition(String payload,boolean device){
        returnToPresets();
        try{
            JSONObject value=forDevice(new JSONObject(payload),channelsSwapped());
            boolean layered=PlusPreset.Mode.valueOf(value.getString("mode"))==PlusPreset.Mode.LAYERED;
            PlusPreset.Channel main=PlusPreset.parse(value.getString("shared"),false,30)[0];
            PlusPreset.Channel[] ears=layered?PlusPreset.parse(value.getString("match"),true,20):
                    new PlusPreset.Channel[]{PlusPreset.Channel.flat(),PlusPreset.Channel.flat()};
            value.put("match",PlusPreset.file(ears,20));
            String proposed=value.getString("name");
            PresetShelf.askName(this,device?"Save to 5K Plus · Free slot":"Save on this phone",proposed,"Save",device?32:48,title->{
                if(device){
                    if(!writable()){toast("Reconnect your 5K Plus before saving.");return false;}
                    if(title.getBytes(StandardCharsets.UTF_8).length>32){toast("Use at most 32 UTF-8 bytes.");return false;}
                    final int group=layered?PlusLibrary.PAIR:2;
                    PlusPreset.Banks routed=PlusPreset.playbackBanks(layered?PlusPreset.Mode.LAYERED:PlusPreset.Mode.SHARED,main,ears[0],ears[1]);
                    PlusPreset.Channel[][] banks=new PlusPreset.Channel[3][];
                    if(layered){banks[0]=new PlusPreset.Channel[]{routed.user};banks[1]=routed.match;}
                    else banks[2]=new PlusPreset.Channel[]{routed.user};
                    libraryTask("Saving preset…",(link,packet)->{
                        int slot=PlusLibrary.create(link,packet,group,title,banks);
                        return ()->{
                            catalogue=null;requestCatalogue=false;
                            java.util.Map<String,String> before=wholeDraft();
                            switchMode(layered?PlusPreset.Mode.LAYERED:PlusPreset.Mode.SHARED);
                            draft=new PlusPreset.Channel[]{main,ears[0],ears[1]};
                            currentBank=0;
                            name=title;
                            for(int bank:PlusLibrary.groups(group))stageNames[bank]=title;
                            String serialized=draftJson();
                            SharedPreferences.Editor saved=storage.edit().putString("draft",serialized);
                            boolean canUndo=replacedDraft(before,saved,PlusLibrary.groups(group));
                            if(layered)saved.putString(PlusLibrary.pairKey(banks),serialized);
                            saved.apply();
                            toast("Preset verified in slot "+(slot+1)+"."+(canUndo?" Undo brings back your earlier draft.":""));
                        };
                    });
                }else{
                    Runnable save=()->{
                        try{
                            JSONObject entry=forPhone(new JSONObject(value.toString()),draftRouting())
                                    .put("name",title).put("phoneTitleStage",layered?PlusLibrary.PAIR:2);
                            storage.edit().putString("preset:"+title,entry.toString()).apply();
                            phonePresets=true;presetQuery="";render(true);
                            toast("Preset saved on this phone.");
                        }catch(JSONException error){showError(error.getMessage());}
                    };
                    if(storage.contains("preset:"+title))
                        new AlertDialog.Builder(this).setTitle("Replace "+title+"?").setNegativeButton("Cancel",null)
                                .setPositiveButton("Replace",(dialog,which)->save.run()).show();
                    else save.run();
                }
                return true;
            });
        }catch(JSONException | IllegalArgumentException error){showError(error.getMessage());}
    }

    String eqBlocker(){return PlusSupport.LIVE_EQ.blocker(connection.status);}
    void refreshBlind(){if(page==BLIND_PAGE && !isDestroyed())render(true);}
    String blindDraft(){return draftJson();}
    void blindFile(int slot){pick(PlusBlindPanel.FIRST_FILE+slot);}
    void blindMessage(String message){blind.notice=message;refreshBlind();}
    void blindReconnect(){if(connection.status==null)retryDiscovery();else blindMessage(writable()?"5K Plus connected.":PlusSupport.LIVE_EQ.blocker(connection.status));}
    interface BlindJob{String run(PlusApply device,String identity)throws IOException;}
    void blindJob(BlindJob job){blindJob(job,null);}
    void blindJob(BlindJob job,Runnable onSuccess){blindJob(job,onSuccess,null);}
    void blindJob(BlindJob job,Runnable onSuccess,java.util.function.Consumer<Exception> onFailure){
        if(swapPending() || channelSwapBusy){blindMessage("Finish the channel swap in Audio first.");return;}
        if(!writable()){blindMessage(PlusSupport.LIVE_EQ.blocker(connection.status));return;}
        if(blindBusy || libraryBusy || applying || loadingLinkedEq || checkingEq || (!blind.active() && !eqHeld && storage.contains("pendingRevision"))){
            blindMessage("Wait for the current EQ operation to finish.");return;
        }
        if(reversible.pending()){blindMessage("Open Debug and finish the saved EQ restoration check first.");return;}
        int epoch=sessionEpoch;
        blindBusy=true;blind.notice="Checking the working EQ…";refreshBlind();
        if(!connection.enqueue((link,state)->{
            String result;
            Exception failure=null;
            try{
                DeviceProfile actual=DeviceProfile.plus(PlusDebugCheck.identity(link));
                binding().require(this,actual);
                result=job.run(new PlusApply(link,state),actual.key);
            }catch(IOException | IllegalArgumentException error){
                failure=error;
                result=error.getMessage()==null?"Comparison interrupted. Reconnect the same Plus.":error.getMessage();
            }
            final String status=result;
            final Exception problem=failure;
            runOnUiThread(()->{
                if(isDestroyed() || epoch!=sessionEpoch)return;
                blindBusy=false;
                if(problem!=null && onFailure!=null)onFailure.accept(problem);
                blindMessage(status);
                if(!blind.active())recheckDeviceEq();
                if(problem==null && onSuccess!=null){toast(status);onSuccess.run();}
            });
        })){blindBusy=false;blindMessage("Reconnect the linked Plus to continue.");}
    }

    void recheckDeviceEq(){eqChecked=false;checkDeviceEq();}

    private boolean swapPending() { return storage.contains(SWAP_JOURNAL); }

    private boolean canSwapChannels() {
        return swapBlocker() == null;
    }

    /** Why the swap cannot start, in words for the Audio page. */
    private String swapBlocker() {
        String unsupported = PlusSupport.CHANNEL_SWAP.blocker(connection.status);
        if (unsupported != null) return unsupported;
        if (levels == null || applying || libraryBusy || checkingEq) return "Wait for the 5K Plus to finish.";
        if (levels.voice) return "Channel Swap is available after the call.";
        if (blind.active() || blindBusy) return "End and restore the comparison first.";
        if (reversible.pending()) return "Open Debug to finish the EQ restoration check.";
        if (!swapPending() && storage.contains("pendingRevision")) return "Apply your phone draft first.";
        return null;
    }

    private void updateChannelSwap() {
        if (audioPanel != null) audioPanel.routing(swapBlocker(),swapPending(),channelSwapBusy,levels);
    }

    private void askChannelSwap() {
        if (!canSwapChannels() || channelSwapBusy) return;
        boolean shown = levels.channelsSwapped;
        if (swapPending()) { swapChannels(shown); return; }
        new AlertDialog.Builder(this).setTitle(shown ? "Restore normal channels?" : "Swap left and right?")
                .setMessage(levels.status(connection.status).mode == PlusPreset.Mode.SHARED
                        ? "The 5K Plus changes its output routing. Left and right Channel Match are swapped too, ready for when you leave 30-band EQ. The 30-band EQ and presets stored on the 5K Plus stay as they are."
                        : "The 5K Plus changes its output routing and swaps left and right Channel Match, including preamps. Main EQ and presets stored on the 5K Plus stay as they are.")
                .setNegativeButton("Cancel",null).setPositiveButton("Continue",(d,w)->swapChannels(shown)).show();
    }

    private void swapChannels(boolean shown) {
        if (!canSwapChannels() || channelSwapBusy) return;
        channelSwapBusy = true;
        updateChannelSwap();
        int epoch = sessionEpoch;
        if (!connection.enqueue((link,state)->{
            PlusChannelSwap.Result outcome = null;
            String problem = null;
            try {
                if (PlusLevels.read(link).voice) throw new IOException("Wait for the call to finish.");
                DeviceProfile actual = DeviceProfile.plus(PlusDebugCheck.identity(link));
                binding().require(this,actual);
                outcome = PlusChannelSwap.run(new PlusApply(link,state),actual.key,shown,new PlusChannelSwap.Journal(){
                    public byte[] load() throws IOException {
                        String value = storage.getString(SWAP_JOURNAL,null);
                        if (value == null) return null;
                        try { return java.util.Base64.getDecoder().decode(value); }
                        catch (IllegalArgumentException bad) { throw new IOException("Unreadable channel swap recovery record.",bad); }
                    }
                    public byte[] origin() {
                        try { return java.util.Base64.getDecoder().decode(storage.getString(SWAP_ORIGIN,"")); }
                        catch (IllegalArgumentException unreadable) { return null; }
                    }
                    public void save(byte[] bytes) throws IOException {
                        if (!storage.edit().putString(SWAP_JOURNAL,java.util.Base64.getEncoder().encodeToString(bytes)).commit())
                            throw new IOException("Could not save channel swap recovery.");
                    }
                });
            } catch (IOException error) { problem = error.getMessage(); }
            final PlusChannelSwap.Result verified = outcome;
            final String failure = problem;
            runOnUiThread(()->{
                if (isDestroyed() || epoch != sessionEpoch) return;
                channelSwapBusy = false;
                if (verified == null) showSwapProblem(failure);
                else finishChannelSwap(verified);
                updateChannelSwap();
            });
        })) {
            channelSwapBusy = false;
            updateChannelSwap();
            toast("Reconnect your 5K Plus.");
        }
    }

    private void showSwapProblem(String message) {
        AlertDialog.Builder problem = new AlertDialog.Builder(this).setTitle("Channel swap could not finish")
                .setMessage(message == null ? "Reconnect your 5K Plus and check its channel routing." : message)
                .setPositiveButton("Close",null);
        if (swapPending()) problem.setNeutralButton("Keep device settings",(d,w)->new AlertDialog.Builder(this)
                .setTitle("Keep the settings now on the 5K Plus?")
                .setMessage("This deletes the copy of your Channel Match filters from before the swap, so the swap can no longer be finished or undone. Left and right may not match the routing. Check both before you listen.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Delete copy and keep",(confirm,button)->keepSwappedSettings()).show());
        problem.show();
    }

    /** Closes an unfinished swap. The phone draft follows the routing that is really on the DAC. */
    private void keepSwappedSettings() {
        if (channelSwapBusy || !swapPending()) return;
        Boolean before;
        try { before = PlusChannelSwap.routingBefore(java.util.Base64.getDecoder().decode(storage.getString(SWAP_JOURNAL,""))); }
        catch (IllegalArgumentException unreadable) { before = null; }
        final Boolean earlier = before;
        int epoch = sessionEpoch;
        channelSwapBusy = true;
        if (!connection.enqueue((link,state)->{
            Boolean read = null;
            try { read = PlusChannelSwap.swapped(new PlusApply(link,state).read(PlusChannelSwap.DAC).get(PlusChannelSwap.DAC)); }
            catch (IOException unread) { /* Nothing is deleted until the routing is known. */ }
            final Boolean now = read;
            runOnUiThread(()->{
                if (isDestroyed() || epoch != sessionEpoch) return;
                channelSwapBusy = false;
                if (now == null) { showError("The routing on your 5K Plus could not be read. The copy is kept."); updateChannelSwap(); return; }
                SharedPreferences.Editor change = storage.edit().remove(SWAP_JOURNAL).remove(SWAP_ORIGIN);
                PlusPreset.Channel[] previous = draft;
                if (earlier != null && !earlier.equals(now)) exchangeDraftEars(change);
                change.putBoolean(SWAPPED,now);
                if (!change.commit()) { draft = previous; showError("Could not close the channel swap."); }
                else recheckDeviceEq();
                updateChannelSwap();
            });
        })) { channelSwapBusy = false; toast("Reconnect your 5K Plus first."); }
        updateChannelSwap();
    }

    /**
     * The draft and the hardware banks are stored by output. Files, generated fits and phone presets are stored by ear,
     * so Channel Match changes sides on the way in and out while the outputs are swapped.
     * This is the routing the draft was made for. Null until a 5K Plus has been read once.
     */
    private Boolean draftRouting() { return storage.contains(SWAPPED) ? (Boolean) storage.getBoolean(SWAPPED,false) : null; }
    private boolean channelsSwapped() { return Boolean.TRUE.equals(draftRouting()); }
    private PlusPreset.Channel[] phoneEars() {
        return channelsSwapped() ? new PlusPreset.Channel[]{draft[2],draft[1]} : new PlusPreset.Channel[]{draft[1],draft[2]};
    }
    /** Without a known routing the preset stays unmarked, so it opens exactly as it was saved. */
    static JSONObject forPhone(JSONObject preset,Boolean swapped) throws JSONException {
        if (swapped == null) { preset.remove(BY_EAR); return preset; }
        return preset.put("match",PlusHistory.onEars(preset.optString("match"),swapped)).put(BY_EAR,true);
    }
    /** Presets saved before this mark existed may be in either order, so they open as they always did. */
    static JSONObject forDevice(JSONObject preset,boolean swapped) throws JSONException {
        if (!preset.optBoolean(BY_EAR)) return preset;
        preset.remove(BY_EAR);
        return preset.put("match",PlusHistory.onEars(preset.optString("match"),swapped));
    }

    /** The phone draft, its starting filters and every Undo step follow the ears, in either EQ mode. */
    private void exchangeDraftEars(SharedPreferences.Editor change) {
        if (!storage.contains("draft")) return;
        draft = new PlusPreset.Channel[]{draft[0],draft[2],draft[1]};
        PlusHistory history = history();
        history.exchangeEars();
        saveHistory(change,history);
        String start = PlusHistory.exchangeEars(storage.getString(PlusHistory.MATCH_START,""));
        if (start == null) change.remove(PlusHistory.MATCH_START); else change.putString(PlusHistory.MATCH_START,start);
        change.putString("draft",draftJson());
    }

    private void finishChannelSwap(PlusChannelSwap.Result result) {
        SharedPreferences.Editor change = storage.edit().remove(SWAP_JOURNAL);
        if (result.origin == null) change.remove(SWAP_ORIGIN);
        else change.putString(SWAP_ORIGIN,java.util.Base64.getEncoder().encodeToString(result.origin));
        PlusPreset.Channel[] previous = draft;
        exchangeDraftEars(change);
        change.putBoolean(SWAPPED,result.swapped);
        save(change,new PlusHold(storage.getAll()).swapped(result.soundBefore,result.soundAfter));
        if (!change.commit()) {
            draft = previous;
            showError("Routing verified. Finish the swap again to update your phone draft.");
            return;
        }
        toast((result.swapped ? "Swapped channels verified." : "Normal channels verified.")
                + (result.slotRestored ? " Channel Match is back on its saved preset." : ""));
        recheckDeviceEq();
    }

    private void chooseUsbMode(PlusLevels shown,int target){
        if(!supports(PlusSupport.USB_MODE) || !UsbMode.supported(target) || shown.usbMode==target)return;
        int epoch=sessionEpoch;
        new AlertDialog.Builder(this).setTitle("Switch USB mode to "+UsbMode.values()[target].label+"?")
            .setMessage("USB audio may briefly disconnect. If the control link closes, reconnect to read the active mode.")
            .setNegativeButton("Cancel",null).setPositiveButton("Switch",(d,w)->{
                if(epoch!=sessionEpoch || !writable()){toast("Reconnect and check the current USB mode.");return;}
                if(applying || libraryBusy || reversible.pending() || channelSwapBusy || swapPending()){toast("Finish the current device operation before changing USB mode.");return;}
                connection.enqueue((link,state)->{
                    try{
                        shown.setUsbMode(link,state.packetSize,target);
                        runOnUiThread(()->{if(epoch==sessionEpoch)toast("Verified USB mode · "+UsbMode.values()[target].label);});
                    }catch(IOException e){
                        runOnUiThread(()->{if(epoch==sessionEpoch)toast("USB mode unverified. "+e.getMessage());});
                    }
                });
            }).show();
    }
    private void changeInput(PlusLevels shown,int source) {
        boolean handoff = supports(PlusSupport.PHONE_MEDIA);
        if (inputPending || !supports(source == PlusLevels.USB_INPUT ? PlusSupport.USB_INPUT : PlusSupport.BLUETOOTH_INPUT)) return;
        int epoch=sessionEpoch;
        String address=connection.address();
        markInputPending(true);
        boolean enqueued=connection.enqueue((link,state)->{
            if(epoch!=sessionEpoch)return;
            String result;
            try {
                PlusLevels fresh=PlusLevels.read(link);
                if(fresh.voice)throw new IOException("Wait for the call to finish.");
                int phoneTransport=handoff ? phoneMedia.routedTransport(address) : 0;
                long playingPhone=handoff ? fresh.activePhonePeer(phoneTransport) : 0;
                long targetPeer=fresh.bluetoothInputPeer(source);
                boolean resumePhone=handoff && targetPeer!=0 && targetPeer==fresh.phonePeer(phoneTransport)
                        && targetPeer==shown.bluetoothInputPeer(source) && !fresh.playingSelectedInput(shown,source);
                boolean resumed=resumePhone && epoch==sessionEpoch && hasWindowFocus()
                        && phoneMedia.send(address,phoneTransport,false);
                if(resumed) {
                    // Let Android start feeding the chosen source before asking the DAC to select it.
                    android.os.SystemClock.sleep(400);
                    if(epoch!=sessionEpoch)return;
                    fresh=PlusLevels.read(link);
                }
                fresh.selectInput(link,state.packetSize,shown,source);
                PlusLevels after=PlusLevels.read(link);
                boolean paused=false;
                if(playingPhone!=0 && playingPhone!=targetPeer && after.activePhonePeer(phoneTransport)==playingPhone
                        && epoch==sessionEpoch && hasWindowFocus()) {
                    // Give firmware the first opportunity to perform the switch.
                    android.os.SystemClock.sleep(180);
                    if(epoch!=sessionEpoch)return;
                    after=PlusLevels.read(link);
                    paused=epoch==sessionEpoch && hasWindowFocus() && after.activePhonePeer(phoneTransport)==playingPhone
                            && phoneMedia.send(address,phoneTransport,true);
                }
                if(resumed || paused) {
                    after=awaitInput(link,fresh,after,source,epoch);
                }
                boolean switched=after.playingSelectedInput(fresh,source);
                String target=source==PlusLevels.USB_INPUT ? "USB DAC" : "Bluetooth "+source;
                String active=after.status(state).inputLabel();
                if(switched)result="Active input · "+active;
                else if(after.voice)result="Input saved. Wait for the call to finish.";
                else if(after.playing)result="Preferred input saved. Still playing "+active+".";
                else result="Start playback on "+target+".";
            }catch(IOException e){result=e.getMessage();}
            String message=result;
            runOnUiThread(()->{
                if(epoch!=sessionEpoch)return;
                markInputPending(false);
                toast(message);
            });
        });
        if(!enqueued)markInputPending(false);
    }
    private PlusLevels awaitInput(PlusUsbProtocol.Transport link,PlusLevels selected,PlusLevels after,int input,int epoch)
            throws IOException {
        for(int i=0;i<6 && epoch==sessionEpoch && !after.voice && !after.playingSelectedInput(selected,input);i++) {
            android.os.SystemClock.sleep(200);
            if(epoch!=sessionEpoch)break;
            after=PlusLevels.read(link);
        }
        return after;
    }
    private void markInputPending(boolean pending) {
        inputPending=pending;
        if(audioPanel!=null)audioPanel.inputPending(pending);
    }
    private void changeDac(PlusLevels shown, boolean amp, int choice) {
        if (!supports(PlusSupport.LEVELS)) return;
        if (channelSwapBusy || swapPending()) { toast("Finish the channel swap first."); return; }
        connection.enqueue((link,state) -> {
            try {
                if (PlusLevels.read(link).voice) throw new IOException("Wait for the call to finish.");
                shown.setDac(link,state.packetSize,amp,choice);
            } catch (IOException e) { runOnUiThread(() -> toast(e.getMessage())); }
        });
    }
    private void adjustVolume(PlusLevels shown, int target) {
        if (!supports(PlusSupport.LEVELS) || shown == null) return;
        connection.enqueue((link,state) -> {
            try { PlusLevels.read(link).setGain(link, state.packetSize, shown, target); }
            catch (IOException e) { runOnUiThread(() -> toast(e.getMessage())); }
        });
    }

    private void openOfficial() {
        Intent app = getPackageManager().getLaunchIntentForPackage("com.qudelix.qudelix");
        if (app == null) app = new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.qudelix.qudelix"));
        try {
            startActivity(app);
        } catch (android.content.ActivityNotFoundException error) {
            toast("The Qudelix app or a compatible browser is unavailable.");
        }
    }

    private void toast(String message) {
        if (!isDestroyed()) Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void showError(String message) {
        if (!isDestroyed()) new AlertDialog.Builder(this).setTitle("Preset needs attention").setMessage(message)
            .setPositiveButton("OK", null).show();
    }

}
