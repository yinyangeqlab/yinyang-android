# YinYang Phone EQ

Phone EQ uses the Quve audio engine by nanbeimerco to apply system-wide EQ to Android media and games. **Home** checks Shizuku and shows playback controls once it is running and authorized. Tap **Create EQ**, import an Equalizer APO TXT file or tap **Open in Phone EQ** on a fit in YYEQ5K. Review the filters, name the preset, then tap **Save & select**. Search on-device presets in **Library**, with filters for Main EQ, Channel Match, and Paired EQ. You can browse and save while Shizuku is stopped. When you open a preset from YYEQ5K, **Back to YYEQ5K** returns to the fit. Enable playback notifications, then tap **Start phone EQ**. Use **Stop phone EQ** in the app or **Stop EQ** in its playback notification. [Quve v1.0.2](https://github.com/nanbeimerco/Quve/tree/v1.0.2)

## Create EQ

**Create EQ** is at the top of Home and is also available in Library. It opens the same Auto EQ as YYEQ5K, with no Qudelix or Shizuku setup needed. Tap **Home** inside the creator to return to Phone EQ’s main screen. Choose IEM or Headphone, then search the headphone index, use a file saved on this phone, or add a single measurement or separate **Left ear** and **Right ear** files. Choose a target from the website catalog in global rank order or attach a target file, then tap **Generate EQ**. Left and right responses add Channel Match to the fit.

For a fit, choose **Paired EQ**, **Main EQ** or **Channel Match** under **Preset type**. With **YinYang Phone EQ** as the destination, **Review and save in Phone EQ** opens the review, where **Save & select** adds it to your library. Other destinations save files for Qudelix 5K, Qudelix 5K Plus, EQ TXT and the website's computer formats: Equalizer APO, Peace, Easy Effects (JSON or APO TXT), SoundSource and APOMac. SoundSource and Easy Effects APO TXT accept Main EQ only. **Open last comparison** reopens your most recent results. Open the target picker online to download YinYang website targets, AutoEq source curves and their ranks. The picker shows how many targets are saved for offline use. You can select downloaded targets and fit local measurements offline. Downloading new public headphone measurements requires internet access. Measurements you add stay on this phone.

## Set up Shizuku

Install Shizuku and start it from its Wireless debugging setup. Return to Phone EQ, tap **Allow Shizuku**, and approve access in Android. Start Shizuku again after reboot if your device stops it. [Google Play](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) · [GitHub releases](https://github.com/RikkaApps/Shizuku/releases) · [Official setup guide](https://shizuku.rikka.app/guide/setup/)

Phone EQ needs Android 13 or newer. Playback coverage depends on the phone's audio routing. It stores the confirmed preset on the device and processes audio in memory. The playback notification gives you a Stop action while Phone EQ is active. Playback stops if Shizuku or notification access is lost.

## Report a playback issue

After reproducing the issue, tap **Report a bug** in the upper right, then **Copy details**. Share the report with support. It includes your phone model and Android build, Shizuku and notification access, available audio output types, and Phone EQ’s latest startup trace. The report stays on your phone until you share it.

## Play and export preset sections

Import Main EQ filters without a channel header, or use `Channel: L` and `Channel: R` for a Channel Match preset. A TXT containing both kinds imports as Paired EQ. On a paired preset, choose **Main EQ**, **Channel Match**, or **Both**, then tap **Start phone EQ** or **Apply playback mode**.

Review shows the Main EQ preamp, left and right gain at 1 kHz, and estimated peak headroom at 48 kHz. Generated Phone EQ presets carry gain that is applied after the selected filters. Equalizer APO imports play at their authored gain.

On a selected preset, **Copy filters** copies Equalizer APO text and **Export TXT** saves that text to a location you choose. Both include the entire preset, including its main, left, and right sections.

## Build and license

Use JDK 21, Gradle 9.1.0 and Android SDK Platform 36. Set `ANDROID_HOME` to the SDK and run `gradle :app:testDebugUnitTest :app:assembleRelease` in this directory. The unsigned release APK is `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign the release APK with the established Lab key before distributing it or submitting it for Play Protect review. [Google’s Play Protect developer guidance](https://developers.google.com/android/play-protect/warning-dev-guidance)

Phone EQ uses Quve's stereo DSP, Equalizer APO parser and Shizuku AudioPolicy loopback. The source is available under GNU GPL v3. The EQ creator packages YYEQ5K's Auto EQ page and the PEQdB autoeq-c engine, so the Gradle build runs `../android/sync/build.mjs` with Node and esbuild after staging the engine as described in [Rebuild the Android release](../build-support/README.md). [Credits and license details](NOTICE.md)
