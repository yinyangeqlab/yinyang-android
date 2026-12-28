package com.yinyangeq.qudelixprobe;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.*;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.*;
import java.util.concurrent.*;
import static com.yinyangeq.qudelixprobe.LabStyle.*;

/** The only exported entry. Candidate discovery performs identity reads only. */
public final class DevicePicker extends AppearanceActivity {
    private static final int NEARBY=401;
    private static final int SAVE_LOCAL_LIBRARY=402, RESTORE_LOCAL_LIBRARY=403;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private DeviceBinding current;
    private UsbDevice pending;
    private int generation;
    private boolean verifying;
    private boolean usingBackup;
    private boolean watchingBluetooth;
    private Set<String> knownBluetoothDevices;
    private String message="";
    private CompanionEditor.Viewport scroll;
    private LinearLayout body, deviceChoices;
    private Button switchDevice;
    private boolean choosingDevice;
    private OnBackInvokedCallback backCallback;
    private final List<Runnable> connectionLabels=new ArrayList<>();
    private final String permission="com.yinyangeq.companion.PICK_USB";
    private final BroadcastReceiver devices=new BroadcastReceiver(){
        public void onReceive(Context c,Intent intent){
            if(permission.equals(intent.getAction())){
                UsbDevice actual=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if(pending==null || !pending.equals(actual))return;
                pending=null;
                if(usb().hasPermission(actual))checkUsb(actual);
                else {message="USB permission is needed to identify this device.";draw();}
            }else {draw();}
        }
    };
    private final BroadcastReceiver bluetoothChanges=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent intent){
            String action=intent.getAction();
            if(BluetoothDevice.ACTION_ACL_CONNECTED.equals(action) || BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)){
                refreshConnectionLabels();
                return;
            }
            if(BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(action)
                    && intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE,BluetoothDevice.ERROR)==BluetoothDevice.BOND_BONDING)
                return;
            refreshBluetooth();
        }
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        current=DeviceBinding.current(this);
        if(b!=null){
            ArrayList<String> addresses=b.getStringArrayList("knownBluetoothDevices");
            if(addresses!=null)knownBluetoothDevices=new HashSet<>(addresses);
            choosingDevice=b.getBoolean("choosingDevice");
        }
        IntentFilter filter=new IntentFilter(permission);filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(devices,filter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(devices,filter);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v,i)->{AppearanceActivity.applyInsets(v,i);return i;});
        scroll=new CompanionEditor.Viewport(this);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        body=CompanionEditor.pageBody(scroll);
        body.setPadding(dp(this,20),dp(this,12),dp(this,20),dp(this,24));
        setContentView(root);draw();
    }
    @Override protected void onResume(){
        super.onResume();
        if(body==null || isFinishing())return;
        IntentFilter filter=new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        // Bluetooth broadcasts can come from a privileged process with a separate UID.
        if(Build.VERSION.SDK_INT>=33)registerReceiver(bluetoothChanges,filter,Context.RECEIVER_EXPORTED);
        else registerReceiver(bluetoothChanges,filter);
        watchingBluetooth=true;
        refreshBluetooth();
    }
    @Override protected void onPause(){
        if(watchingBluetooth){
            unregisterReceiver(bluetoothChanges);
            watchingBluetooth=false;
        }
        super.onPause();
    }
    @Override protected void onSaveInstanceState(Bundle b){
        if(knownBluetoothDevices!=null)
            b.putStringArrayList("knownBluetoothDevices",new ArrayList<>(knownBluetoothDevices));
        b.putBoolean("choosingDevice",choosingDevice);
        super.onSaveInstanceState(b);
    }
    @Override protected void onDestroy(){
        unregisterDeviceBack();
        generation++;unregisterReceiver(devices);io.shutdownNow();super.onDestroy();
    }
    private UsbManager usb(){return getSystemService(UsbManager.class);}
    private boolean allowed(){return Build.VERSION.SDK_INT<31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;}
    private List<BluetoothDevice> pairedQudelixes(BluetoothAdapter adapter){
        List<BluetoothDevice> paired=new ArrayList<>(adapter.getBondedDevices());
        paired.removeIf(device->(current==null || !current.radioMatches(device.getAddress()))
                && !BluetoothPages.model(device.getName(),true)
                && !BluetoothPages.model(device.getName(),false));
        return paired;
    }
    private void refreshBluetooth(){
        BluetoothAdapter adapter=BluetoothPages.adapter(this);
        if(allowed() && adapter!=null && adapter.isEnabled()){
            try{
                Set<String> addresses=new HashSet<>();
                BluetoothDevice newlyPaired=null;
                int newCount=0;
                for(BluetoothDevice device:pairedQudelixes(adapter)){
                    String address=device.getAddress();
                    addresses.add(address);
                    if(knownBluetoothDevices!=null && !knownBluetoothDevices.contains(address)){
                        newlyPaired=device;
                        newCount++;
                    }
                }
                knownBluetoothDevices=addresses;
                if(newCount==1 && current==null && !verifying && pending==null){
                    checkRadio(newlyPaired,BluetoothPages.model(newlyPaired.getName(),true));
                    return;
                }
            }catch(SecurityException ignored){/* Permission changed while reading paired devices. */}
        }
        draw();
    }
    private TextView label(LinearLayout parent,String value,int size,boolean heading){
        TextView view=text(this,value,size,heading?INK:MUTED,heading);
        if(heading && Build.VERSION.SDK_INT>=28)view.setAccessibilityHeading(true);
        view.setPadding(0,dp(this,4),0,dp(this,4));
        parent.addView(view);
        return view;
    }

    @Override boolean observesBluetoothAudio(){return body!=null;}
    @Override void bluetoothAudioChanged(){refreshConnectionLabels();}

    private void refreshConnectionLabels(){
        for(Runnable refresh:connectionLabels)refresh.run();
        updateDeviceBack();
    }

    private Button action(LinearLayout parent,String name,boolean primary,Runnable click){
        Button button=primary?CompanionActions.primary(this,name,click):CompanionActions.secondary(this,name,click);
        button.setEnabled(actionsReady());
        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(-1,-2);
        size.topMargin=dp(this,8);
        parent.addView(button,size);
        return button;
    }

    private boolean actionsReady(){return !usingBackup && !verifying && pending==null;}

    private List<UsbDevice> usbChoices(){
        List<UsbDevice> devices=new ArrayList<>();
        UsbManager manager=usb();
        if(manager!=null)for(UsbDevice device:manager.getDeviceList().values())
            if(PlusUsbProtocol.known(device.getVendorId(),device.getProductId()))devices.add(device);
        devices.sort(Comparator.comparing(UsbDevice::getDeviceName));
        return devices;
    }

    private void draw(){
        if(body==null || isFinishing())return;
        scroll.preservePosition();
        body.removeAllViews();
        connectionLabels.clear();
        switchDevice=null;
        LinearLayout top=new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(top);
        TextView title=text(this,"YYEQ 5K",24,INK,true);
        if(Build.VERSION.SDK_INT>=28)title.setAccessibilityHeading(true);
        top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button settings=CompanionActions.style(new Button(this),false);
        settings.setText("Settings");
        settings.setOnClickListener(this::showSettings);
        top.addView(settings);
        if(!message.isEmpty()){
            TextView feedback=label(body,message,15,false);
            feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        }

        if(current==null)drawAutoEq();
        List<UsbDevice> wired=usbChoices();
        if(current!=null)drawSelected(current,!wired.isEmpty());
        else{
            CompanionActions.sectionTitle(body,"Qudelix");
            switchDevice=action(body,"Choose a device",false,()->setDeviceChoices(!choosingDevice));
        }
        deviceChoices=new LinearLayout(this);
        deviceChoices.setOrientation(LinearLayout.VERTICAL);
        body.addView(deviceChoices,-1,-2);
        setDeviceChoices(choosingDevice);
        if(current!=null)drawAutoEq();
    }

    private void drawAutoEq(){
        CompanionActions.sectionTitle(body,"Auto EQ");
        label(body,"Fit a headphone measurement to a target.",15,false);
        action(body,"Generate EQ",current==null,()->startActivity(new Intent(this,LabActivity.class)
                .putExtra(STANDALONE,true).putExtra("autoEq",true)));
        action(body,"Saved EQs",false,()->{
            Intent library=new Intent(this,LabActivity.class).putExtra(STANDALONE,true);
            DeviceBinding selected=DeviceBinding.current(this);
            startActivity(selected==null?library:selected.tag(library));
        });
    }

    private void showSettings(View anchor){
        PopupMenu popup=new PopupMenu(this,anchor);
        popup.getMenu().add("Theme").setOnMenuItemClickListener(item->{chooseTheme();return true;});
        popup.getMenu().add("Back up local library").setEnabled(actionsReady())
                .setOnMenuItemClickListener(item->{pickLocalBackup(true);return true;});
        popup.getMenu().add("Restore local library").setEnabled(actionsReady())
                .setOnMenuItemClickListener(item->{pickLocalBackup(false);return true;});
        popup.getMenu().add("About YYEQ 5K").setOnMenuItemClickListener(item->{
            new AlertDialog.Builder(this).setTitle("About YYEQ 5K").setMessage(buildVersion(this))
                    .setPositiveButton("Close",null).show();
            return true;
        });
        if(ReportClient.available(this))popup.getMenu().add("Report a bug").setOnMenuItemClickListener(item->{
            org.json.JSONObject data=ReportClient.deviceDiagnostics();
            if(current!=null)ReportClient.field(data,"dac",current.profile.model.label);
            ReportClient.show(this,"companion",data);
            return true;
        });
        popup.show();
    }

    private void drawSelected(DeviceBinding selected,boolean hasUsb){
        LinearLayout card=new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(this,16),dp(this,12),dp(this,16),dp(this,16));
        card.setBackground(box(this,PANEL,LINE,16));
        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(-1,-2);
        size.topMargin=dp(this,12);
        size.bottomMargin=dp(this,4);
        body.addView(card,size);
        label(card,selected.profile.model.label,22,true);
        TextView connection=label(card,"",14,false);
        connection.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        boolean plus=selected.profile.model==DeviceProfile.Model.PLUS;
        String address=selected.bluetooth.isEmpty()?selected.profile.address:selected.bluetooth;
        Button open=action(card,"Reconnect",true,()->openSelected(selected));
        Button offline=action(card,"Edit Phone Draft",false,()->enter(selected));
        switchDevice=action(card,"Switch device",false,()->setDeviceChoices(!choosingDevice));
        Runnable refresh=()->{
            BluetoothDevice device=allowed()?BluetoothPages.paired(this,address,plus):null;
            BluetoothPages.ConnectionState link=device==null?null:
                    BluetoothPages.deviceConnection(this,device,Build.VERSION.SDK_INT>=28?address:null,plus);
            String status=link==null?BluetoothPages.linkedStatus(this,address,plus):"Bluetooth · "+link.label;
            if(plus && hasUsb)status+="\n5K Plus detected over USB";
            if(!status.contentEquals(connection.getText()))connection.setText(status);
            boolean available=plus && hasUsb || link!=null && link.connected;
            open.setText(available?"Open EQ":"Reconnect");
            offline.setVisibility(available?View.GONE:View.VISIBLE);
        };
        connectionLabels.add(refresh);
        refresh.run();
        if(!plus && getSharedPreferences(selected.profile.key+".peq-workbench",MODE_PRIVATE)
                .contains(selected.profile.address+".auditionGroup"))
            label(card,"A comparison EQ may still be playing on the 5K. Open EQ to restore your saved preset.",14,false);
    }

    private void openSelected(DeviceBinding selected){
        boolean plus=selected.profile.model==DeviceProfile.Model.PLUS;
        if(plus && !usbChoices().isEmpty()){
            enter(selected);
            return;
        }
        String address=selected.bluetooth.isEmpty()?selected.profile.address:selected.bluetooth;
        BluetoothDevice device=allowed()?BluetoothPages.paired(this,address,plus):null;
        if(device!=null){
            if(BluetoothPages.deviceConnection(this,device,address,plus).connected)enter(selected);
            else checkRadio(device,plus);
            return;
        }
        setDeviceChoices(true);
    }

    private void setDeviceChoices(boolean expanded){
        choosingDevice=expanded;
        deviceChoices.setVisibility(expanded?View.VISIBLE:View.GONE);
        if(expanded && deviceChoices.getChildCount()==0){
            drawBluetooth(deviceChoices);
            drawUsb(deviceChoices,usbChoices());
            if(current!=null)action(deviceChoices,"Unlink device",false,this::confirmUnlink);
        }
        switchDevice.setText(expanded?"Hide device choices":current==null?"Choose a device":"Switch device");
        if(Build.VERSION.SDK_INT>=30)switchDevice.setStateDescription(expanded?"Expanded":"Collapsed");
        updateDeviceBack();
    }

    private void drawBluetooth(LinearLayout choices){
        CompanionActions.sectionTitle(choices,"Bluetooth");
        BluetoothAdapter adapter=BluetoothPages.adapter(this);
        if(adapter==null){label(choices,"Bluetooth is unavailable on this phone.",14,false);return;}
        if(!allowed()){
            action(choices,"Allow Nearby devices",false,()->requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},NEARBY));
            action(choices,"Bluetooth settings",false,this::openBluetoothSettings);
            return;
        }
        try{
            if(!adapter.isEnabled()){
                action(choices,"Turn on Bluetooth",false,this::systemPairing);
                return;
            }
            List<BluetoothDevice> paired=pairedQudelixes(adapter);
            paired.sort(Comparator.comparing((BluetoothDevice device)->String.valueOf(device.getName()),String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(BluetoothDevice::getAddress));
            for(BluetoothDevice device:paired)bluetoothRow(choices,device,paired.size()==1);
            if(paired.isEmpty()){
                label(choices,"No Qudelix paired.",14,false);
                action(choices,"Pair a Qudelix",false,this::systemPairing);
            }else action(choices,"Bluetooth settings",false,this::openBluetoothSettings);
        }catch(SecurityException ignored){label(choices,"Allow Nearby devices to list paired devices.",14,false);}
    }

    private void bluetoothRow(LinearLayout choices,BluetoothDevice device,boolean onlyPaired){
        String address=device.getAddress();
        boolean selected=current!=null && current.radioMatches(address);
        boolean plus=selected?current.profile.model==DeviceProfile.Model.PLUS:BluetoothPages.model(device.getName(),true);
        String model=(plus?DeviceProfile.Model.PLUS:DeviceProfile.Model.ORIGINAL).label;

        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0,dp(this,6),0,dp(this,6));
        LinearLayout details=new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        row.addView(details,new LinearLayout.LayoutParams(0,-2,1));
        label(details,model,16,true);
        addressLabel(details,address);
        TextView status=label(details,"",14,false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        String outputAddress=Build.VERSION.SDK_INT>=28 || !onlyPaired?address:null;
        Runnable refresh=()->{
            String state=BluetoothPages.deviceConnection(this,device,outputAddress,plus).label+(selected?" · Selected":"");
            if(!state.contentEquals(status.getText()))status.setText(state);
        };
        connectionLabels.add(refresh);
        refresh.run();

        if(!selected){
            Button choose=CompanionActions.secondary(this,"Select",()->checkRadio(device,plus));
            choose.setEnabled(actionsReady());
            choose.setContentDescription("Select "+model+" "+address);
            LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(-2,-2);
            size.setMarginStart(dp(this,8));
            row.addView(choose,size);
        }
        choices.addView(row,-1,-2);
        View divider=new View(this);
        divider.setBackgroundColor(LINE);
        choices.addView(divider,-1,dp(this,1));
    }

    private void addressLabel(LinearLayout into,String address){
        label(into,address,14,false).setTextIsSelectable(true);
    }

    private void drawUsb(LinearLayout choices,List<UsbDevice> devices){
        CompanionActions.sectionTitle(choices,"USB");
        if(devices.isEmpty())label(choices,"Plug in a 5K Plus to connect over USB.",14,false);
        for(UsbDevice device:devices){
            String port=device.getDeviceName();
            String suffix=devices.size()>1?" ("+port.substring(port.lastIndexOf('/')+1)+")":"";
            action(choices,"Use Qudelix 5K Plus"+suffix,false,()->chooseUsb(device));
        }
    }

    private void confirmUnlink(){
        new AlertDialog.Builder(this).setTitle("Unlink "+current.profile.title()+"?")
                .setMessage("Its drafts stay on this phone. Link the same device to open them again.")
                .setPositiveButton("Unlink",(d,w)->unlink()).setNegativeButton("Cancel",null).show();
    }

    private void pickLocalBackup(boolean exporting){
        Intent picker=new Intent(exporting?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(exporting?"application/json":"*/*");
        if(exporting)picker.putExtra(Intent.EXTRA_TITLE,"YYEQ5K-Local-Library.json");
        try{startActivityForResult(picker,exporting?SAVE_LOCAL_LIBRARY:RESTORE_LOCAL_LIBRARY);}
        catch(ActivityNotFoundException missing){message="No Android file picker is available.";draw();}
    }

    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=SAVE_LOCAL_LIBRARY && request!=RESTORE_LOCAL_LIBRARY)return;
        if(result!=RESULT_OK)return;
        Uri uri=data==null?null:data.getData();
        if(uri==null || !"content".equals(uri.getScheme())){
            if(request==RESTORE_LOCAL_LIBRARY){
                Toast.makeText(this,CompanionLocalBackup.INVALID_BACKUP,Toast.LENGTH_LONG).show();
            }
            return;
        }
        usingBackup=true;
        message=request==SAVE_LOCAL_LIBRARY?"Saving library backup…":"Restoring library…";
        draw();
        io.execute(()->{
            String outcome;
            boolean completed=false;
            try{
                CompanionLocalBackup library=new CompanionLocalBackup(this);
                if(request==SAVE_LOCAL_LIBRARY){
                    byte[] contents=library.exportLibrary();
                    try(OutputStream output=getContentResolver().openOutputStream(uri,"wt")){
                        if(output==null)throw new IOException("Could not open the backup destination.");
                        output.write(contents);
                    }
                    outcome=library.leftOut==0?"Library backup saved."
                            :"Library backup saved without "+library.leftOut+(library.leftOut==1?" entry":" entries")+" that could not be read.";
                }else{
                    int count;
                    try(InputStream input=getContentResolver().openInputStream(uri)){
                        if(input==null)throw new IOException("Could not open the backup file.");
                        count=library.restore(input);
                    }
                    outcome=count==0?"No new library entries to restore.":count==1?"Restored 1 library entry.":
                        "Restored "+count+" library entries.";
                }
                completed=true;
            }catch(IOException error){
                outcome=error.getMessage();
                if(outcome==null)outcome="Could not read or write the library backup.";
            }catch(org.json.JSONException | IllegalArgumentException error){
                outcome=CompanionLocalBackup.INVALID_BACKUP;
            }catch(SecurityException error){
                outcome="Open the file picker again to grant access.";
            }
            String note=outcome;
            boolean restoreFailed=request==RESTORE_LOCAL_LIBRARY && !completed;
            main.post(()->{
                if(isFinishing() || isDestroyed())return;
                usingBackup=false;
                message=note;
                draw();
                if(restoreFailed)Toast.makeText(this,note,Toast.LENGTH_LONG).show();
            });
        });
    }
    private void systemPairing(){try{startActivity(BluetoothPages.pairing(this));}
        catch(ActivityNotFoundException|SecurityException e){openBluetoothSettings();}}
    private void openBluetoothSettings(){
        try{startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));}
        catch(ActivityNotFoundException|SecurityException e){message="Open Bluetooth in Android Settings.";draw();}
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] r){
        super.onRequestPermissionsResult(code,p,r);
        if(code==NEARBY)refreshBluetooth();
    }
    private void chooseUsb(UsbDevice d){
        if(usb().hasPermission(d)){checkUsb(d);return;}
        pending=d;message="Allow USB access to verify this device.";draw();
        int flags=PendingIntent.FLAG_UPDATE_CURRENT|(Build.VERSION.SDK_INT>=31?PendingIntent.FLAG_MUTABLE:0);
        try{usb().requestPermission(d,PendingIntent.getBroadcast(this,d.getDeviceId(),new Intent(permission).setPackage(getPackageName()),flags));}
        catch(RuntimeException e){pending=null;message="Could not request USB permission.";draw();}
    }
    private interface Verify {DeviceProfile read() throws IOException;}
    private void checkUsb(UsbDevice d){
        verify("",()->{
            DeviceProfile[] found={null};
            PlusUsbConnection.run(usb(),d,(link,status)->{found[0]=DeviceProfile.plus(PlusDebugCheck.identity(link));return status;});
            return found[0];
        });
    }
    private void checkRadio(BluetoothDevice d,boolean plus){
        verify(d.getAddress(),()->{
            if(d.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IOException("Pair this device in Android first.");
            if(plus){
                DeviceProfile[] found={null};
                PlusBluetooth.run(getApplicationContext(),d,(link,status)->{found[0]=DeviceProfile.plus(PlusDebugCheck.identity(link));return status;});
                return found[0];
            }
            try(BluetoothSocket s=d.createRfcommSocketToServiceRecord(GaiaProbe.SERIAL_PORT)){
                Runnable timeout=()->{try{s.close();}catch(IOException ignored){}};
                main.postDelayed(timeout,8000);
                try{
                    s.connect();
                    try(GaiaProbe.Connection link=new GaiaProbe.Connection(s.getInputStream(),s.getOutputStream(),line->{},s::close)){
                        return DeviceProfile.original(link.readDevice().model,d.getAddress());
                    }
                }finally{main.removeCallbacks(timeout);}
            }
        });
    }
    private void verify(String radio,Verify task){
        if(verifying)return;
        verifying=true;int attempt=++generation;message="Verifying device…";draw();
        io.execute(()->{
            try{
                DeviceProfile profile=task.read();
                main.post(()->{
                    if(attempt!=generation || isFinishing())return;
                    verifying=false;message="";draw();
                    if(current!=null && !current.profile.matches(profile)){
                        new AlertDialog.Builder(this).setTitle("Switch to "+profile.title()+"?")
                            .setMessage("Your "+current.profile.title()+" drafts stay saved on this phone. The app will connect only to the selected device.")
                            .setNegativeButton("Cancel",null).setPositiveButton("Switch device",(d,w)->link(profile,radio)).show();
                    }else link(profile,radio);
                });
            }catch(IOException|SecurityException e){main.post(()->{
                if(attempt!=generation || isFinishing())return;
                verifying=false;message="Could not verify the device. Check power, connection and whether another app is using it.";draw();
            });}
        });
    }
    private void link(DeviceProfile verified,String radio){
        try{DeviceBinding b=DeviceBinding.replace(this,current,verified,radio);enter(b);}
        catch(IOException e){current=DeviceBinding.current(this);message=e.getMessage();draw();}
    }
    private void unlink(){
        try{DeviceBinding.unlink(this,current);current=null;choosingDevice=false;message="";draw();}
        catch(IOException e){current=DeviceBinding.current(this);message=e.getMessage();draw();}
    }
    private void enter(DeviceBinding b){
        current=b;
        choosingDevice=false;
        startActivity(b.editor(this));
    }
    private boolean canNavigateDeviceBack(){
        return choosingDevice && !verifying && pending==null;
    }

    private void updateDeviceBack(){
        if(Build.VERSION.SDK_INT<33)return;
        if(!canNavigateDeviceBack()){
            unregisterDeviceBack();
        }else if(backCallback==null){
            backCallback=()->{
                if(canNavigateDeviceBack())setDeviceChoices(false);
            };
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,backCallback);
        }
    }

    private void unregisterDeviceBack(){
        if(Build.VERSION.SDK_INT>=33 && backCallback!=null){
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backCallback=null;
        }
    }

    @Override public void onBackPressed(){
        if(canNavigateDeviceBack())setDeviceChoices(false);
        else super.onBackPressed();
    }
}
