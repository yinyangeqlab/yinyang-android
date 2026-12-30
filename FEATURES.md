# Companion feature guide

## Connect your DAC

On Companion Home, choose a Qudelix 5K or 5K Plus to link it. The companion checks the model before opening device-specific controls. The selected device’s card shows **Open EQ** when connected and **Reconnect** when disconnected. Use **Switch device** to see the Bluetooth and USB choices. The Bluetooth list shows each paired Qudelix’s full address and connection status. In Home, use **Settings → Theme** to change the appearance. **System** follows Android’s light or dark setting. Dark, Light, Mono and Mono on White match the website. Rain, Forest, Neo Green, AMOLED Black and Soft Light are the app’s own. Every theme has a preview. Tap one to see the whole page in it, then tap **Use** to keep it. An update keeps the theme you had.

## Edit and fit EQ

**Main EQ · USR** controls the common response. **Channel Match · SPK** has independent left and right gains. In Both view, the same filter type, frequency and Q share a single row with an editable gain for each ear. Use Left CM or Right CM to change one side’s filter shape. Clear filters removes the bands on the open EQ page. In Channel Match it clears both ears. Reload restores that page’s starting EQ, including an unsaved draft. Loading a preset, file or generated fit is one Undo step, which brings back the earlier filters with their name. **Edit Phone Draft** opens the editor without a DAC.

Use **Master** to bypass both EQ stages and restore the previous combination. **Main** and **Channel Match** show and control each stage’s live state. In layered mode on the 5K Plus, the Channel Match switch also bypasses Main bands above the first ten because they share the SPK bank.

Use **Rename** beside the preset title to change the name proposed when saving to the Qudelix or the phone. Generated fits carry their names into the editor. Open **Presets** to search presets on your phone or in the current device bank. Use a row’s menu to manage that preset. The default preset is labeled in its list.

With a linked DAC, open a phone preset and choose **Preview without saving** or **Compare with current EQ**. Play a track and switch between A and B before choosing a favorite. The original 5K compares Main EQ with Channel Match held fixed. On the 5K Plus, if the two EQs cannot be level-matched, you can continue without loudness matching for that round. **End & restore** returns to the starting EQ. After the reveal, **Save your choice** restores the starting EQ before offering a save to the phone library or a free device slot.

5K Plus live working EQ supports firmware 1.0.3 and 1.0.4. Both versions support named device slots, hardware volume, amplifier gain, DAC profile, Bluetooth input preference, and USB mode settings. Channel Swap works on both versions and moves left and right Channel Match with the outputs. Files and phone presets saved from version 0.19.0 stay on their ear while channels are swapped. Presets stored on the 5K Plus and older phone presets open in the order they were saved. Bluetooth pairing controls, USB input selection, and automatic phone media handoff require firmware 1.0.3.

The app compares the EQ on the 5K Plus with the phone draft before sending it. If they differ, the draft waits until you apply it. The original 5K offers ten independent match filters per ear. The Plus offers up to twenty per ear with up to ten Main EQ filters. With twenty Main filters there is room for ten independent filters per ear. All thirty can serve Main EQ with no channel correction. Twenty left and twenty right amount to twenty mirrored correction pairs.

In **Auto EQ**, search the site headphone index, choose a saved measurement, or attach a file. Open the target catalog in global rank order. **Personal rank** loads tournament rankings from your approved Sync link. **Generate EQ** fits Main PEQ and includes Channel Match when left and right responses are available. Save filters or paired presets as TXT, or open the best two distinct fits in Blind Comparison with a linked DAC. The Plus auditions both stages together. The original 5K compares Main PEQ with its current Channel Match fixed.

Fit error compares each fit's shape with the overall level aligned, as in website Personal EQ Tuning, so a fit that only differs in volume isn't penalized. Choose the preset sections and destination to see the Main EQ preamp, left and right gain at 1 kHz, and estimated peak headroom beside RMS. Generated exports aim for 2 dB of headroom within the format and device limits. Select a Qudelix model to export its hardware banks. The website's computer formats are also available: Equalizer APO, Peace, Easy Effects (JSON or APO TXT), SoundSource and APOMac. These files come from the website's export code. SoundSource and Easy Effects APO TXT accept Main EQ only.

On Companion Home, **Generate EQ** opens Auto EQ without a DAC. Fitting local files works offline. Open the target picker online to download YinYang website targets, AutoEq source curves and their ranks. The picker shows how many targets are saved for offline use. From the results, **Review in Phone EQ** opens a fit in the separate Phone EQ app, and **Save text file** exports it. Phone EQ has the same Auto EQ under **Generate EQ**, including Left and Right measurement files, and saves a reviewed fit straight to its library.

In Phone EQ, **EQ** and **Flat** switch the filters at a matched level while music plays. The graph shows the response of both ears. **Settings** holds the theme, library backup and restore, and bug reports.

## Audio and presets

Adjust hardware and Android media volumes separately. Check the available stream and battery information, input RMS, and gain and DAC modes for your linked model. On the 5K Plus, Audio shows the active Bluetooth format above Android output settings. On Android 13 and later, switching inputs can pause or resume this phone’s media when the companion can identify its audio stream. SPL is an estimate based on headphone specifications. Import or export filters, load a stored device preset, and save Main EQ and Channel Match separately or as a named pair.

## My Collection and updates

In Sync, connect to your existing browser account and open approval in your browser. Compare the displayed codes before approving. If your linked browsers are unavailable, choose **Use Sync ID** and verify with a passkey or recovery code you previously set up in the website’s **Sync & Devices**. An approved writable link can save compatible measurements, EQs and paired preset history. Use My Collection on the website to organize your data or delete a saved version. Ordinary live filter edits stay local to the companion. Disconnect the link from Sync when you finish using the phone.

App Manager lists the unified Companion and its own updates. Firmware updates run in the official Qudelix app.

[Companion downloads, model photos and five-theme gallery](https://yinyangeq.com/q5k4android#install)
