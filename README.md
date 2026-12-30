# YinYangEQ for Android

One companion supports the original Qudelix 5K and the Qudelix 5K Plus. Link one DAC at a time. The app identifies the model before loading its controls and keeps local drafts for that unit. Yin Yang EQ Lab develops this independent app.

| Download | Android version | Release |
| --- | --- | --- |
| [YYEQ App Manager](https://github.com/yinyangeqlab/yinyang-android/releases/latest/download/YinYang-APK-Manager.apk) | 9 or later | v1.8.0 · Build 35 |
| [YYEQ PhoneEQ](https://github.com/yinyangeqlab/yinyang-android/releases/latest/download/YinYang-Phone-EQ.apk) | 13 or later, with Shizuku | v0.6.0 · Build 28 |

[Android page and theme gallery](https://yinyangeq.com/android#install) · [Feature guide](FEATURES.md)

## Install or update

In App Manager, choose **YYEQ 5K** (v0.20.0 · Build 95). Choose **Install** or **Install Update**, or **Update All** when two or more updates are waiting. Android may ask you to allow App Manager to install apps, and asks before the first install. It can skip that question for later updates. Follow any Play Protect prompts. If you use Shizuku, **Settings → Install with Shizuku** installs without Android’s question and usually without the Play Protect scan prompt. Play Protect still checks each app on your phone. App Manager asks about Shizuku once, the first time you open it, and explains both choices. After you install a new app, it asks once whether you want update alerts. **Settings → Save APK Files** keeps verified installers in Downloads. **Open App** starts an installed app.

App Manager checks each APK’s SHA-256 checksum, package ID, build number, and Yin Yang EQ Lab signature. These checks help protect you if someone uploads a tampered APK. We recommend updating only through App Manager, which also checks for its own updates. If you download an APK directly from GitHub instead, App Manager doesn’t check it, so you need to [verify that it’s authentic yourself](VERIFY.md#check-an-apk-you-downloaded-yourself). You can also [check that the apps match this source](VERIFY.md).

Choose **YYEQ PhoneEQ** in App Manager or download its APK directly for system-wide equalization of Android media and games. Start Shizuku with wireless debugging, then allow Phone EQ in Shizuku. To use a Companion fit in the separate Phone EQ app, select **YYEQ PhoneEQ** as the fit destination, pick Main EQ, Channel Match, or Paired EQ, and choose **Review in Phone EQ**. [Setup and Quve credits](android-playback/)

Companion offers five fitting methods, including All-Band Fit, which the website also uses. It checks for a compatible fitter update when you open Auto EQ online and can generate EQ offline with its bundled fitter. Your measurement and target stay on the device during fitting.

Android lists the three apps as **YYEQ App Manager**, **YYEQ 5K**, and **YYEQ PhoneEQ**. Phone EQ can back up saved presets from **Library**. Companion can back up saved presets and measurements from **Settings → Back up local library**. Save a backup to a shared folder before uninstalling if you want to restore it later.

The unified app uses the original release Companion package. If you have phone-only presets in an earlier app, export them before switching. The separate Plus preview uses a different package. Install the unified app alongside it, link your DAC and import any exported presets you want to keep.

Both apps offer optional in-app bug reporting. Review the diagnostics before sending, then use **My reports** for updates or to delete a report before its 90-day expiry. [Android reporting privacy notice](https://yinyangeq.com/privacy#privacy-android-reporting)

## Source and build

This tag includes the native [YYEQ5K source](android/), [App Manager source](apk-manager/), and [Phone EQ source](android-playback/). It also includes the pinned website inputs used by the offline EQ engine. See the [build instructions](build-support/README.md) for the toolchain and exact engine inputs.

## Use at your own risk

Check volume, routing and EQ before listening. Begin at low volume and run measurement sweeps with the IEM seated in the coupler and out of your ears. Frequency response and SPL accuracy depend on the recording path and calibration.

## License and credits

Copyright © 2026 Yin Yang EQ Lab. The Companion and App Manager’s original code is licensed under Apache 2.0. Phone EQ adapts Quve by nanbeimerco and is available under GNU GPL v3. Third-party components retain their respective licenses. [Apache 2.0 license](LICENSE) · [License scope](LICENSE_SCOPE.md) · [Phone EQ credits](android-playback/NOTICE.md)
