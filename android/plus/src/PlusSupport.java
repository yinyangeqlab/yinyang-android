package com.yinyangeq.qudelixprobe;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Which operations were read back successfully on a real 5K Plus, by firmware. Add a version only with that evidence. */
enum PlusSupport {
    LIVE_EQ("Live EQ","1.0.3","1.0.4"),
    PRESET_SLOTS("Presets on the 5K Plus","1.0.3","1.0.4"),
    LEVELS("Volume and output settings","1.0.3","1.0.4"),
    BLUETOOTH_INPUT("Bluetooth input choice","1.0.3","1.0.4"),
    USB_MODE("USB mode","1.0.3","1.0.4"),
    CHANNEL_SWAP("Channel Swap","1.0.3","1.0.4"),
    USB_INPUT("USB DAC input choice","1.0.3"),
    PAIRING("Pairing control","1.0.3"),
    METER("Input level meters","1.0.3"),
    PHONE_MEDIA("Phone media handoff","1.0.3");

    final String label;
    private final List<String> verified;

    PlusSupport(String label,String... verified) {
        this.label=label;
        this.verified=Collections.unmodifiableList(Arrays.asList(verified));
    }

    boolean on(String firmware) { return firmware!=null && verified.contains(firmware); }

    boolean on(PlusUsbProtocol.Status status) { return PlusApply.supports(status) && on(status.firmware); }

    /** The operations that stay off on this firmware, for the Device page. */
    static String unavailable(String firmware) {
        StringBuilder names=new StringBuilder();
        for(PlusSupport operation:values())if(!operation.on(firmware))
            names.append(names.length()==0?"":", ").append(operation.label);
        return names.toString();
    }

    /** Null while the operation is available. */
    String blocker(PlusUsbProtocol.Status status) {
        if(status==null)return "Connect your 5K Plus first.";
        if(on(status))return null;
        if(on(status.firmware))return label+" is unavailable on this connection. Reconnect your 5K Plus.";
        String versions=String.join(" and ",verified);
        return label+": available on firmware "+versions+". Your 5K Plus runs "+status.firmware+".";
    }
}
