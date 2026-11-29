package com.yinyangeq.qudelixprobe;

import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import java.lang.reflect.Method;

final class BluetoothPages {
    static final String PAIR="android.settings.BLUETOOTH_PAIRING_SETTINGS";
    static final String SAMSUNG_DEVICE="com.samsung.settings.DEVICE_PROFILES_SETTINGS";
    static final String DEVICE="android.settings.BLUETOOTH_DEVICE_DETAIL_SETTINGS";
    private static final Method DEVICE_CONNECTED=findConnectionMethod();
    static BluetoothAdapter adapter(Context c){
        BluetoothManager manager=c.getSystemService(BluetoothManager.class);return manager==null?null:manager.getAdapter();
    }
    static Intent pairing(Context c){
        BluetoothAdapter a=adapter(c);
        try{if(a!=null && !a.isEnabled())return new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);}catch(SecurityException ignored){}
        Intent i=new Intent(PAIR);return i.resolveActivity(c.getPackageManager())!=null?i:new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
    }
    static boolean model(String name,boolean plus){
        return plus?AndroidAudioOptions.isPlusName(name):name!=null && name.replaceAll("[^A-Za-z0-9]","").equalsIgnoreCase("Qudelix5K");
    }
    static BluetoothDevice paired(Context c,String address,boolean plus){
        try{
            BluetoothAdapter a=adapter(c);if(a==null || !a.isEnabled())return null;
            BluetoothDevice one=null;int count=0;
            for(BluetoothDevice d:a.getBondedDevices()){
                if(d.getAddress().equalsIgnoreCase(address))return d;
                if(model(d.getName(),plus)){one=d;count++;}
            }
            return address==null && count==1?one:null;
        }catch(SecurityException noAccess){return null;}
    }
    static Intent details(Context c,BluetoothDevice device){
        if(device==null)return null;
        for(String action:new String[]{SAMSUNG_DEVICE,DEVICE}){
            Intent i=new Intent(action).putExtra(BluetoothDevice.EXTRA_DEVICE,device).putExtra("device_address",device.getAddress());
            Bundle args=new Bundle();args.putString("device_address",device.getAddress());i.putExtra(":settings:show_fragment_args",args);
            if(i.resolveActivity(c.getPackageManager())!=null)return i;
        }
        return null;
    }
    static String linkedStatus(Context c,String address,boolean plus){
        BluetoothAdapter a=adapter(c);if(a==null)return "Bluetooth unavailable";
        if(Build.VERSION.SDK_INT>=31 && c.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)
            return "Bluetooth · Allow Nearby devices to check pairing";
        try{if(!a.isEnabled())return "Bluetooth is off";}catch(SecurityException unavailable){return "Nearby devices permission required";}
        BluetoothDevice device=paired(c,address==null || address.isEmpty()?null:address,plus);
        if(device==null)return "Bluetooth · Not paired with this phone";
        return "Bluetooth · "+pairedStatus(c,device.getAddress(),plus);
    }
    static String pairedStatus(Context c,String address,boolean plus){
        if(hasAudioOutput(c,address,plus))return "Paired · Audio connected";
        return Build.VERSION.SDK_INT>=28?"Paired · No Bluetooth audio":"Paired";
    }
    private static Method findConnectionMethod(){
        if(Build.VERSION.SDK_INT<36 || Build.VERSION.SDK_INT_FULL<=Build.VERSION_CODES_FULL.BAKLAVA)return null;
        // The public 36.1 method is newer than the SDK 36 build tools pinned for this app.
        try{return BluetoothDevice.class.getMethod("isConnected",int.class);}
        catch(NoSuchMethodException | SecurityException unavailable){return null;}
    }

    private static Boolean deviceLink(BluetoothDevice device){
        if(DEVICE_CONNECTED!=null)try{
            return Boolean.TRUE.equals(DEVICE_CONNECTED.invoke(device,BluetoothDevice.TRANSPORT_BREDR))
                    || Boolean.TRUE.equals(DEVICE_CONNECTED.invoke(device,BluetoothDevice.TRANSPORT_LE));
        }catch(ReflectiveOperationException | SecurityException unavailable){
            // Older Bluetooth stacks can still report Bluetooth audio outputs.
        }
        return null;
    }

    enum ConnectionState{
        CONNECTED("Connected",true), DISCONNECTED("Disconnected",false),
        AUDIO_CONNECTED("Audio connected",true), AUDIO_UNAVAILABLE("No Bluetooth audio",false);

        final String label;
        final boolean connected;
        ConnectionState(String label,boolean connected){this.label=label;this.connected=connected;}
    }

    static ConnectionState deviceConnection(Context context,BluetoothDevice device,String audioAddress,boolean plus){
        Boolean connected=deviceLink(device);
        if(connected!=null)return connected?ConnectionState.CONNECTED:ConnectionState.DISCONNECTED;
        return hasAudioOutput(context,audioAddress,plus)?ConnectionState.AUDIO_CONNECTED:ConnectionState.AUDIO_UNAVAILABLE;
    }

    private static boolean hasAudioOutput(Context c,String address,boolean plus){
        AudioManager manager=c.getSystemService(AudioManager.class);
        if(manager!=null)for(AudioDeviceInfo d:manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
            int t=d.getType();
            if(t!=AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && t!=AudioDeviceInfo.TYPE_BLE_HEADSET && t!=AudioDeviceInfo.TYPE_BLE_SPEAKER)continue;
            String output = Build.VERSION.SDK_INT >= 28 ? d.getAddress() : "";
            boolean exact = BluetoothAdapter.checkBluetoothAddress(output) && !"02:00:00:00:00:00".equals(output);
            boolean known = BluetoothAdapter.checkBluetoothAddress(address);
            if (known ? exact && address.equalsIgnoreCase(output) : model(String.valueOf(d.getProductName()),plus))
                return true;
        }
        return false;
    }
}
