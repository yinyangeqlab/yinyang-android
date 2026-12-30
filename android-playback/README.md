# YYEQ PhoneEQ

PhoneEQ uses the Quve audio engine by nanbeimerco to apply system-wide EQ to Android media and games. **Home** checks Shizuku and shows playback controls once it is running and authorized. Tap **Create EQ**, import an Equalizer APO TXT file or tap **Open in PhoneEQ** on a fit in YYEQ5K. Review the filters, name the preset, then tap **Save & Select**. Search on-device presets in **Library**, with filters for Main EQ, Channel Match, and Paired EQ. You can browse and save while Shizuku is stopped. When you open a preset from YYEQ5K, **Back to YYEQ 5K** returns to the fit. Allow playback notifications, then tap **Start PhoneEQ**. While it plays, **EQ** and **Flat** compare the EQ with the phone's own sound at the same loudness, in the app or its notification. **Stop** returns to normal playback, and stays within reach while you browse or review. If the headphones in use are disconnected, PhoneEQ asks the player to pause. [Quve v1.0.2](https://github.com/nanbeimerco/Quve/tree/v1.0.2)

## Create EQ

**Create EQ** is on Home and is also available in Library. It opens the same Auto EQ as YYEQ5K, with no Qudelix or Shizuku setup needed. Tap **Back** to return to PhoneEQ. Choose IEM or Headphone, then search the headphone index, use a file saved on this phone, or add a single measurement or separate **Left ear** and **Right ear** files. Choose a target from the website catalog in global rank order or attach a target file, then tap **Generate EQ**. Left and right responses add Channel Match to the fit.

For a fit, choose **Paired EQ**, **Main EQ** or **Channel Match** under **Preset type**. With **YYEQ PhoneEQ** as the destination, **Review and save in PhoneEQ** opens the review, where **Save & Select** adds it to your library. Other destinations save files for Qudelix 5K, Qudelix 5K Plus, EQ TXT and the website's computer formats: Equalizer APO, Peace, Easy Effects (JSON or APO TXT), SoundSource and APOMac. SoundSource and Easy Effects APO TXT accept Main EQ only. **Open last comparison** reopens your most recent results. Open the target picker online to download YinYang website targets, AutoEq source curves and their ranks. The picker shows how many targets are saved for offline use. You can select downloaded targets and fit local measurements offline. Downloading new public headphone measurements requires internet access. Measurements you add stay on this phone.

## Set up Shizuku

Install Shizuku and start it from its Wireless debugging setup. Return to PhoneEQ, tap **Allow Access**, and approve access in Android. Start Shizuku again after reboot if your device stops it. [Google Play](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) · [GitHub releases](https://github.com/RikkaApps/Shizuku/releases) · [Official setup guide](https://shizuku.rikka.app/guide/setup/)

PhoneEQ needs Android 13 or newer. Playback coverage depends on the phone's audio routing. It stores the confirmed preset on the device and processes audio in memory. The playback notification gives you a Stop action while PhoneEQ is active. Playback stops if Shizuku or notification access is lost, and Home says why.

## Report a playback issue

After reproducing the issue, open **Settings**, tap **Report a Bug**, then **Copy Details**. Share the report with support. It includes your phone model and Android build, Shizuku and notification access, available audio output types, and PhoneEQ’s latest startup trace. The report stays on your phone until you share it.

## Play and export preset sections

Import Main EQ filters without a channel header, or use `Channel: L` and `Channel: R` for a Channel Match preset. A TXT containing both kinds imports as Paired EQ. Filters for other speakers, such as `Channel: C`, are left out and counted in the review. On a paired preset, choose **Main EQ**, **Channel Match** or **Both**, then tap **Start PhoneEQ**. While that preset plays, choosing a section applies it right away. During **Flat**, Flat goes on at the loudness of the new section.

Review shows a graph of the change for each ear, the Main EQ preamp, whether Channel Match is included, the level at 1 kHz and the estimated headroom at 48 kHz. Generated PhoneEQ presets carry gain that is applied after the selected filters. Equalizer APO imports play at their authored gain, turned down only when they would clip. If an account EQ was saved without its Channel Match, Home and Library keep saying so.

On a selected preset, **Copy Filters** copies Equalizer APO text and **Export TXT** saves that text to a location you choose. Both include the entire preset, including its main, left, and right sections.

## Themes and backups

**Settings** holds the theme (System, Dark, Light, Mono, Mono on White, Rain, Forest, Neo Green, AMOLED Black and Soft Light, each with a preview), **Back Up Library** and **Restore Library**.

## Build and license

Use JDK 21, Gradle 9.1.0 and Android SDK Platform 36. Set `ANDROID_HOME` to the SDK and run `gradle :app:testDebugUnitTest :app:assembleRelease` in this directory. The unsigned release APK is `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign the release APK with the established Lab key before distributing it or submitting it for Play Protect review. [Google’s Play Protect developer guidance](https://developers.google.com/android/play-protect/warning-dev-guidance)

PhoneEQ uses Quve's stereo DSP, Equalizer APO parser and Shizuku AudioPolicy loopback. The source is available under GNU GPL v3. The EQ creator packages YYEQ5K's Auto EQ page and the PEQdB autoeq-c engine, so the Gradle build runs `../android/sync/build.mjs` with Node and esbuild after staging the engine as described in [Rebuild the Android release](../build-support/README.md). [Credits and license details](NOTICE.md)
