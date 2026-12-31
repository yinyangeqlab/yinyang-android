# YYEQ PhoneEQ

PhoneEQ applies parametric EQ to Android media and games using the [Quve audio engine](https://github.com/nanbeimerco/Quve/tree/v1.0.2) by nanbeimerco. You need Android 13 or later. No Qudelix is required.

1. On **Home**, tap **Create EQ** or **Import TXT**, or open a preset from **Library**. You can do this before setting up Shizuku.
2. Review the filters, name the preset and tap **Save & Select**. If you came from YYEQ 5K, **Back to YYEQ 5K** returns to the fit.
3. [Set up Shizuku](#set-up-shizuku), allow playback notifications and tap **Start PhoneEQ**.
4. Compare **EQ** and **Flat** in the app or its notification. Flat bypasses the filters with level matching. **Stop** returns to normal playback. If your headphones disconnect, PhoneEQ asks the player to pause.

## Create EQ

**Create EQ** is on Home and is also available in Library. It opens the same Auto EQ as YYEQ 5K, with no Qudelix or Shizuku setup needed. Tap **Back** to return to PhoneEQ. Choose IEM or Headphone, then search the headphone index, use a file saved on this phone, or add a single measurement or separate **Left ear** and **Right ear** files. Choose a target from the website catalog in global rank order or attach a target file, then tap **Generate EQ**. Left and right responses add Channel Match to the fit.

For a fit, choose **Paired EQ**, **Main EQ** or **Channel Match** under **Preset type**. With **YYEQ PhoneEQ** as the destination, tap **Prepare fit for PhoneEQ** if shown. Choose **Review and save in PhoneEQ** here, or **Review in PhoneEQ** if you started in YYEQ 5K. **Save & Select** adds the reviewed fit to your library. Other destinations save files for Qudelix 5K, Qudelix 5K Plus, EQ TXT and the website's computer formats: Equalizer APO, Peace, Easy Effects (JSON or APO TXT), SoundSource and APOMac. SoundSource and Easy Effects APO TXT accept Main EQ only. **Open last comparison** reopens your most recent results. Open the target picker online to download YinYang website targets, AutoEq source curves and their ranks. The picker shows how many targets are saved for offline use. You can select downloaded targets and fit local measurements offline. Downloading new public headphone measurements requires internet access. Measurements you add stay on this phone.

## Open saved website EQs

In **Library → Account EQs**, tap **Link Account**, then **Open Approval in Browser**. Compare the codes before approving. PhoneEQ needs its own approval even if YYEQ 5K is already linked. Use **Check Again** to refresh the list.

PhoneEQ reads saved EQs and their channel matches and keeps a copy for offline use. It cannot change your website library. Check the review for **Channel Match left out** before saving. **Disconnect** ends access once confirmed. Presets you saved locally remain on the phone. [Linked apps and privacy](https://yinyangeq.com/privacy#privacy-linked-android-apps)

## Set up Shizuku

Install Shizuku and start it from its Wireless debugging setup. PhoneEQ requires Wireless debugging mode. If Shizuku is running with root access, restart it with Wireless debugging. Return to PhoneEQ, tap **Allow Access** and approve the request in Shizuku. If prompted to grant access manually, turn on **YYEQ PhoneEQ** under **Authorized applications**. Start Shizuku again after reboot if your device stops it. [Google Play](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) · [GitHub releases](https://github.com/RikkaApps/Shizuku/releases) · [Official setup guide](https://shizuku.rikka.app/guide/setup/)

PhoneEQ needs Android 13 or newer. Playback coverage depends on the phone's audio routing. It stores the confirmed preset on the device and processes audio in memory. The playback notification gives you a Stop action while PhoneEQ is active. Playback stops if Shizuku or notification access is lost, and Home says why.

## Report a playback issue

After reproducing the issue, open **Settings → Report a Bug**. **Copy Details** copies the phone model, Android build, Shizuku and notification status, available outputs and startup trace to your clipboard. You decide where to share them.

In release builds, **Review Report** opens a separate in-app report. Check the diagnostics before tapping **Send report**. **My reports** shows updates and lets you delete a submission. [What the service stores](https://yinyangeq.com/privacy#privacy-android-reporting)

## Play and export preset sections

Import Main EQ filters without a channel header, or use `Channel: L` and `Channel: R` for a Channel Match preset. A TXT containing both kinds imports as Paired EQ. Filters for other speakers, such as `Channel: C`, are left out and counted in the review. On a paired preset, choose **Main EQ**, **Channel Match** or **Both**, then tap **Start PhoneEQ**. While that preset plays, choosing a section applies it right away. During **Flat**, Flat goes on at the loudness of the new section.

Review shows a graph of the change for each ear, the Main EQ preamp, whether Channel Match is included, the level at 1 kHz and the estimated headroom at 48 kHz. Generated PhoneEQ presets carry gain that is applied after the selected filters. Equalizer APO imports play at their authored gain, turned down only when they would clip. If an account EQ was saved without its Channel Match, Home and Library keep saying so.

On a selected preset, **Copy Filters** copies Equalizer APO text and **Export TXT** saves that text to a location you choose. Both include the entire preset, including its main, left, and right sections.

Website exports in **YYEQ PhoneEQ** format can include a left/right swap. They omit polarity inversion. PhoneEQ 0.6.0 has no polarity control.

## Themes and backups

**Settings** holds the theme (System, Dark, Light, Mono, Mono on White, Rain, Forest, Neo Green, AMOLED Black and Soft Light, each with a preview), **Back Up Library** and **Restore Library**.

## Build and license

First [stage the offline engine and install esbuild](../build-support/README.md) from the repository root. Use JDK 21, Gradle 9.1.0 and Android SDK Platform 36. Set `ANDROID_HOME` to the SDK and run `gradle :app:testDebugUnitTest :app:assembleRelease` in this directory. The unsigned release APK is `app/build/outputs/apk/release/app-release-unsigned.apk`. Use a test key for local builds. A locally signed APK cannot update a Lab-signed installation.

PhoneEQ uses Quve's stereo DSP, Equalizer APO parser and Shizuku AudioPolicy loopback. The source is available under GNU GPL v3. The EQ creator packages YYEQ 5K's Auto EQ page and the PEQdB autoeq-c engine, so the Gradle build runs `../android/sync/build.mjs` with Node and esbuild after staging the engine as described in [Rebuild the Android release](../build-support/README.md). [Credits and license details](NOTICE.md)
