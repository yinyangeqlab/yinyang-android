# YYEQ 5K feature guide

[Install the Android apps](README.md#install-or-update) · [Explore the screenshots and themes](https://yinyangeq.com/android#companion-gallery) · [Use PhoneEQ without a DAC](android-playback/README.md)

## Connect your DAC

Link one DAC at a time. For Bluetooth, pair it in Android first. On Home, select the device and check its Bluetooth address. YYEQ 5K identifies the model before opening the controls and keeps drafts for that unit. Choose **Open EQ** when connected, **Reconnect** to reconnect or **Switch device** to choose another DAC.

| Device | How the app connects | Firmware supported by these controls |
| --- | --- | --- |
| Original Qudelix 5K | Bluetooth, even when the DAC plays USB audio | 3.2.9 |
| Qudelix 5K Plus | Bluetooth or USB | 1.0.3 and 1.0.4 |

Both Plus firmware versions support live EQ, named preset slots, volume, amplifier gain, DAC profile, Bluetooth input preference, USB mode and Channel Swap. **Only 1.0.3** enables pairing controls, USB input selection, input meters and automatic phone media handoff in this app. Choosing a USB mode and selecting USB as the active input are separate controls.

Use the official Qudelix app to update firmware. On an original 5K with an unverified firmware version, the compatibility check reads device information and leaves editing locked.

## Main EQ and Channel Match

Main EQ shapes both ears together. Channel Match corrects each ear separately. Choose the model that will play the preset before exporting it.

| Device | Main EQ bands | Channel Match bands per ear |
| --- | ---: | ---: |
| Original 5K | 10 | 10 |
| 5K Plus | 10 | 20 |
| 5K Plus | 20 | 10 |
| 5K Plus | 30 | 0 |

**If you get two files, use both.** Load USR into the Main EQ bank and SPK into the Channel Match bank. On the Plus, each Main EQ band above ten takes one slot in each ear’s SPK bank when using both stages. For example, with 20 Main EQ bands and 10 corrections per ear, USR holds the first 10 Main filters. SPK holds the other 10 on both sides plus each ear’s corrections. Turning off SPK also turns off those extra Main filters. A Main-only Plus preset can use the dedicated 30-band bank.

**Channel Swap** exchanges the audio outputs and moves the left and right corrections with them. It leaves polarity unchanged. On the Plus, files and phone presets saved with YYEQ 5K 0.19.0 or later keep their ear assignments when swapped. Presets stored on the Plus and older phone presets open in their saved order.

## Edit and compare presets

In **Channel Match → Both**, the same filter type, frequency and Q share a single row with an editable gain for each ear. Use Left CM or Right CM to change one side’s filter shape. Clear filters removes the bands on the open EQ page. In Channel Match it clears both ears. Reload restores that page’s starting EQ, including an unsaved draft. Loading a preset, file or generated fit is one Undo step, which brings back the earlier filters with their name. **Edit Phone Draft** opens the editor without a DAC.

Use **Master** to bypass both EQ stages and restore the previous combination. **Main** and **Channel Match** show and control each stage’s live state. On the Plus, the app compares the device EQ with the phone draft before sending it. If they differ, the draft waits until you apply it.

Use **Rename** beside the preset title to change the name proposed when saving to the Qudelix or the phone. Generated fits carry their names into the editor. Open **Presets** to search presets on your phone or in the current device bank. Use a row’s menu to manage that preset. The default preset is labeled in its list.

With a linked DAC, open a phone preset and choose **Preview without saving** or **Compare with current EQ**. Play a track and switch between A and B before choosing a favorite. The original 5K compares Main EQ with Channel Match held fixed. On the 5K Plus, if the two EQs cannot be level-matched, you can continue without loudness matching for that round. **End & restore** returns to the starting EQ. After the reveal, **Save your choice** restores the starting EQ before offering a save to the phone library or a free device slot.

## Generate an EQ

Choose **Generate EQ** on YYEQ 5K Home, even without a DAC. In PhoneEQ the entry is **Create EQ**. You can fit local files offline. Open the target picker online to download website targets, AutoEq source curves and ranks. The picker shows how many targets are available offline.

In **Auto EQ**, search the site headphone index, choose a saved measurement, or attach a file. Open the target catalog in global rank order. **Personal rank** loads tournament rankings from your approved Sync link. **Generate EQ** fits Main PEQ and includes Channel Match when left and right responses are available. Save filters or paired presets as TXT, or open two distinct recommended fits in Blind Comparison with a linked DAC. The Plus auditions both stages together. The original 5K compares Main PEQ with its current Channel Match fixed.

The Android apps compare All-Band Fit, Preset Frequencies, Sequential Fit and two YinYang-tuned PEQdB methods (unsmoothed and smoothed) at 10, 15, 20 and 30 bands. Device limits determine which fits you can load. Fit error compares shapes after aligning the overall level, so a difference in volume alone adds no error. Choose the preset sections and destination to see the Main EQ preamp, left and right gain at 1 kHz, and estimated peak headroom beside RMS. Generated exports aim for 2 dB of headroom within the format and device limits. Select a Qudelix model to export its hardware banks. You can also export to Equalizer APO, Peace, Easy Effects (JSON or APO TXT), SoundSource and APOMac. SoundSource and Easy Effects APO TXT accept Main EQ only.

To use a fit in the separate PhoneEQ app, choose **YYEQ PhoneEQ** under **Destination**. If offered, choose **Prepare fit for PhoneEQ**, then **Review in PhoneEQ**. When you start in PhoneEQ itself, choose **Review and save in PhoneEQ**. Review the selected sections before you tap **Save & Select**.

## Audio and appearance

Adjust hardware and Android media volumes separately. Check the available stream and battery information, input RMS, and gain and DAC modes for your linked model. On the 5K Plus, Audio shows the active Bluetooth format above Android output settings. On Android 13 or later, a supported input change can pause or resume this phone’s media when YYEQ 5K can identify its audio stream. SPL is an estimate based on headphone specifications.

In **Settings → Theme**, choose **System** to follow Android or preview Rain, Forest, Neo Green, AMOLED Black, Soft Light, Dark, Light, Mono or Mono on White. Tap **Use** to keep the preview. Both EQ apps offer the same choices.

## My Collection and local backups

In Sync, connect to your existing browser account and open approval in your browser. Compare the displayed codes before approving. If your linked browsers are unavailable, choose **Use Sync ID** and verify with a passkey or recovery code you previously set up in the website’s **Sync & Devices**. An approved writable link can save compatible measurements, EQs and paired preset history. Use My Collection on the website to organize your data or delete a saved version. Editing filters does not upload them to My Collection. Disconnect the link from Sync when you finish using the phone.

Approve each Android app separately. [PhoneEQ’s Account EQs](android-playback/README.md#open-saved-website-eqs) gives it read-only access to saved EQs and their channel matches.

To keep a separate copy of your phone presets and measurements, choose **Settings → Back up local library** on Home. Use **Restore local library** to load a backup.
