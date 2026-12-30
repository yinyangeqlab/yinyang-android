package com.yinyangeq.qudelixprobe;

import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.os.Build;

abstract class AppearanceActivity extends Activity {
    static final String STANDALONE = "standaloneAutoEq";
    private DeviceBinding binding;
    private ButtonLayoutPanel buttonLayout;
    private boolean resolvedBinding;
    final DeviceBinding binding(){
        if(!resolvedBinding){binding=DeviceBinding.forIntent(this,getIntent());resolvedBinding=true;}
        return binding;
    }
    final boolean standalone(){return getIntent().getBooleanExtra(STANDALONE,false);}
    private String workspace(){
        DeviceBinding b=binding();return b==null?"unlinked":b.profile.key;
    }
    final void addButtonLayoutPreview(LinearLayout parent, boolean plus) {
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        if (buttonLayout == null) buttonLayout = new ButtonLayoutPanel(this, plus);
        if (buttonLayout.getParent() instanceof ViewGroup)
            ((ViewGroup) buttonLayout.getParent()).removeView(buttonLayout);
        parent.addView(buttonLayout, -1, -2);
    }
    @Override public android.content.SharedPreferences getSharedPreferences(String name,int mode){
        if("appearance".equals(name) || this instanceof DevicePicker)return super.getSharedPreferences(name,mode);
        return super.getSharedPreferences(workspace()+"."+name,mode);
    }
    private java.io.File scopedDirectory(java.io.File root){
        java.io.File dir=new java.io.File(root,workspace());
        if(!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())throw new IllegalStateException("Cannot open the device workspace.");
        return dir;
    }
    @Override public java.io.File getFilesDir(){return scopedDirectory(super.getFilesDir());}
    @Override public java.io.File getNoBackupFilesDir(){return scopedDirectory(super.getNoBackupFilesDir());}
    @Override public void startActivityForResult(android.content.Intent intent,int code,Bundle options){
        android.content.ComponentName target=intent.getComponent();
        if(!(this instanceof DevicePicker) && target!=null && getPackageName().equals(target.getPackageName()) && binding()!=null)
            binding().tag(intent);
        if(standalone() && target!=null && TuningActivity.class.getName().equals(target.getClassName()))
            intent.putExtra(STANDALONE,true);
        super.startActivityForResult(intent,code,options);
    }
    @SuppressWarnings("deprecation")
    static void applyInsets(View view, WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets area = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(area.left, area.top, area.right, area.bottom);
        } else {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
        }
    }

    static final int RAIN = 0, SOFT_LIGHT = 2, FOREST = 3, SYSTEM = 5, DARK = 6, LIGHT = 7, MONO_BLACK = 8, MONO_WHITE = 9;
    private int applied, chosen;
    private boolean openingTab;
    @SuppressWarnings("deprecation")
    final void openTab(android.content.Intent intent,int request){
        if(openingTab || isFinishing())return;
        openingTab=true;
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION).putExtra("companionTab",true);
        try{
            startActivityForResult(intent,request,android.app.ActivityOptions.makeCustomAnimation(this,0,0).toBundle());
        }catch(RuntimeException failure){openingTab=false;throw failure;}
    }
    @Override protected void onActivityResult(int request,int result,android.content.Intent data) {
        super.onActivityResult(request,result,data);
        openingTab=false;
    }
    @SuppressWarnings("deprecation")
    final void closeTab(){finish();overridePendingTransition(0,0);}

    private static int chosenTheme(Context c) {
        android.content.SharedPreferences store=c.getSharedPreferences("appearance",MODE_PRIVATE);
        if(!store.contains("theme"))store.edit().putInt("theme",startingTheme(c)).apply();
        int saved=store.getInt("theme",SYSTEM);
        return ThemePage.known(saved)?saved:SYSTEM;
    }
    /** Only a new install starts on System. An update keeps the look the app had, which was AMOLED Black. */
    private static int startingTheme(Context c) {
        try{
            android.content.pm.PackageInfo app=c.getPackageManager().getPackageInfo(c.getPackageName(),0);
            return app.firstInstallTime==app.lastUpdateTime?SYSTEM:1;
        }catch(android.content.pm.PackageManager.NameNotFoundException impossible){return SYSTEM;}
    }
    /** The palette in use. System resolves to Dark or Light. */
    static int theme(Context c) {
        int chosen=chosenTheme(c);
        if(chosen!=SYSTEM)return chosen;
        int night=c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return night==android.content.res.Configuration.UI_MODE_NIGHT_NO?LIGHT:DARK;
    }
    /** An open screen keeps the palette it was drawn with, also after Android changes between day and night. */
    static boolean light(Context c) { int theme=c instanceof AppearanceActivity?((AppearanceActivity)c).applied:theme(c); return lightTheme(theme); }
    static boolean lightTheme(int theme) { return theme==LIGHT || theme==MONO_WHITE || theme==SOFT_LIGHT; }
    static int artwork(int theme) { return theme == RAIN ? R.drawable.theme_rain : theme == FOREST ? R.drawable.theme_forest : 0; }
    static boolean hasScenery(int theme) { return artwork(theme) != 0; }

    @Override public void setContentView(View root) {
        if (hasScenery(applied)) {
            root.setBackground(new ScenicSurface(this, LabStyle.look(applied)));
        }
        super.setContentView(root);
    }

    static String[] stages(Context c) {
        return new String[]{"Main EQ", "Channel Match"};
    }
    static String[] stageTabs(Context c) {
        return new String[]{"Main EQ · USR", "Channel Match · SPK"};
    }
    @Override protected void onCreate(Bundle b) {
        chosen=chosenTheme(this);
        applied=theme(this);
        setTheme(applied==MONO_BLACK ? R.style.AppMono : applied==MONO_WHITE ? R.style.AppMonoWhite
                : light(this) ? R.style.AppLight : R.style.AppDark);
        LabStyle.palette(applied);
        super.onCreate(b);
        routeBack();
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(LabStyle.BG));
        if(Build.VERSION.SDK_INT>=34 && getIntent().getBooleanExtra("companionTab",false)){
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN,0,0);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE,0,0);
        }
        getWindow().setStatusBarColor(systemBarColor(this));
        getWindow().setNavigationBarColor(systemBarColor(this));
        View decor=getWindow().getDecorView();
        int flags=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        int shown=decor.getSystemUiVisibility();
        decor.setSystemUiVisibility(light(this)?shown|flags:shown&~flags);
    }
    static int systemBarColor(Context c) { return LabStyle.BG; }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && android.os.Build.VERSION.SDK_INT>=30 && getWindow().getInsetsController()!=null) {
            int mask=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    |android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(light(this)?mask:0,mask);
        }
    }
    /** Android 16 no longer calls onBackPressed for apps that target it, so each screen's own Back needs this callback. */
    private void routeBack() {
        if(Build.VERSION.SDK_INT>=33 && !(this instanceof DevicePicker))
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::onBackPressed);
    }
    @Override protected void onStart() {
        super.onStart();
        if(!(this instanceof DevicePicker) && !(standalone() && (this instanceof LabActivity || this instanceof TuningActivity))){
            DeviceBinding b=binding();
            boolean plus=this instanceof PlusActivity || this instanceof PlusLab;
            if(b==null || !b.active(this) || (!(this instanceof TuningActivity) && plus!=(b.profile.model==DeviceProfile.Model.PLUS))){
                DeviceBinding.manage(this);return;
            }
        }
        // Auto EQ and the Lab keep unfinished work in their page, so only a theme picked by the listener restarts them.
        boolean keepsPage=this instanceof LabActivity || this instanceof TuningActivity || this instanceof PlusLab;
        if (keepsPage?chosen!=chosenTheme(this):applied!=theme(this)) recreate();
        else LabStyle.palette(applied);
    }
    boolean observesHardwareDisconnects() { return false; }
    void hardwareDisconnected(String address,int transport) {}
    boolean observesBluetoothAudio() { return false; }
    void bluetoothAudioChanged() {}

    private boolean observing;
    private AudioManager observedAudio;
    private final AudioDeviceCallback audioDevices=new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) { bluetoothAudioChanged(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) { bluetoothAudioChanged(); }
    };
    private final android.content.BroadcastReceiver disconnects=new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c,android.content.Intent intent) {
            if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(intent.getAction())) {
                BluetoothDevice device=intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                int transport=intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT,BluetoothDevice.TRANSPORT_AUTO);
                if(device!=null)hardwareDisconnected(device.getAddress(),transport);
            } else if (intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE,-1)==android.bluetooth.BluetoothAdapter.STATE_OFF) {
                hardwareDisconnected(null,BluetoothDevice.TRANSPORT_AUTO);
            }
        }
    };

    @Override protected void onResume() {
        super.onResume();openingTab=false;
        if(observesBluetoothAudio()){
            observedAudio=getSystemService(AudioManager.class);
            if(observedAudio!=null)observedAudio.registerAudioDeviceCallback(audioDevices,null);
        }
        if(!observesHardwareDisconnects())return;
        android.content.IntentFilter events=new android.content.IntentFilter(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED);
        events.addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED);
        if(android.os.Build.VERSION.SDK_INT>=33)registerReceiver(disconnects,events,Context.RECEIVER_EXPORTED);
        else registerReceiver(disconnects,events);
        observing=true;
    }
    @Override protected void onPause() {
        if(observing) { unregisterReceiver(disconnects); observing=false; }
        if(observedAudio!=null){
            observedAudio.unregisterAudioDeviceCallback(audioDevices);
            observedAudio=null;
        }
        super.onPause();
    }

    void chooseTheme() { chooseTheme(chosenTheme(this)); }
    private void chooseTheme(int shown) {
        if(themePage!=null && themePage.isShowing())return;
        themePage=new ThemePage(this,chosenTheme(this),shown,LabStyle::look,stages(this),id->{
            getSharedPreferences("appearance",MODE_PRIVATE).edit().putInt("theme",id).apply();
            recreate();
        });
        themePage.show();
    }
    private ThemePage themePage;
    private static final String THEME_PAGE="themePage";
    /** Turning the phone keeps the theme page open on the theme being looked at. */
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if(themePage!=null && themePage.isShowing())state.putInt(THEME_PAGE,themePage.shown());
    }
    @Override protected void onPostCreate(Bundle state) {
        super.onPostCreate(state);
        if(state!=null && state.containsKey(THEME_PAGE))chooseTheme(state.getInt(THEME_PAGE));
    }
    @Override protected void onDestroy() {
        if(themePage!=null)themePage.dismiss();
        super.onDestroy();
    }

}
