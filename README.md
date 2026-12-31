# YinYang EQ for Android

Use **YYEQ 5K** to control a Qudelix 5K or 5K Plus, or **YYEQ PhoneEQ** to equalize media and games on your phone without a DAC. Both apps can create EQ presets offline from your own measurements and targets. **YYEQ App Manager** installs and updates them.

| App | What you need | Version in [this release](https://github.com/yinyangeqlab/yinyang-android/releases/tag/android-20261229-0200-manager-181) |
| --- | --- | --- |
| [YYEQ App Manager](https://github.com/yinyangeqlab/yinyang-android/releases/latest/download/YinYang-APK-Manager.apk) | Android 9 or later. Shizuku is optional. | 1.8.1 · Build 36 |
| [YYEQ 5K](FEATURES.md) | Android 8 or later. See [supported firmware](FEATURES.md#connect-your-dac) for DAC controls. | 0.20.0 · Build 95 |
| [YYEQ PhoneEQ](android-playback/README.md) | Android 13 or later. Playback requires Shizuku. | 0.6.0 · Build 28 |

[Android setup and screenshots](https://yinyangeq.com/android) · [Latest release and APKs](https://github.com/yinyangeqlab/yinyang-android/releases/latest) · [Verify a download](VERIFY.md#check-an-apk-you-downloaded-yourself)

## Install or update

1. [Download App Manager](https://github.com/yinyangeqlab/yinyang-android/releases/latest/download/YinYang-APK-Manager.apk) and install it. Android may ask for permission to install apps from this source.
2. Open App Manager and choose **YYEQ 5K** or **YYEQ PhoneEQ**. Tap **Install** or **Install Update** and follow the Android prompts. **Update All** is available when at least two updates are waiting.
3. Tap **Open App**. You can turn on update alerts after installing an app. **Settings → Save APK Files** keeps verified installers in Downloads.

App Manager checks each installer it downloads against the expected checksum, package ID, build number and Lab signing certificate. It also checks for its own updates. On Android 8, use the **YinYang-Companion.apk** asset from the latest release for YYEQ 5K. If you download any APK yourself, [check its signature](VERIFY.md#check-an-apk-you-downloaded-yourself) before installing it.

### When you need Shizuku

- **App Manager** can use Android’s normal installer. On a fresh install without Shizuku, App Manager explains the option until you answer. Dismissing the question with Back leaves it unanswered. If Shizuku is already installed, it can ask for access itself once running. Change your choice in **Settings → Install with Shizuku**.
- **PhoneEQ** lets you create, import and save presets without Shizuku. For playback, [start Shizuku with Wireless debugging](android-playback/README.md#set-up-shizuku), authorize PhoneEQ and allow playback notifications.
- **YYEQ 5K** controls the DAC directly over Bluetooth, or over USB on the 5K Plus. It works without Shizuku. Yin Yang EQ Lab develops it independently of Qudelix. Use the official Qudelix app for firmware updates.

## Create, move and back up presets

Start with **Generate EQ** on YYEQ 5K Home or **Create EQ** in PhoneEQ. To use a fit from YYEQ 5K in PhoneEQ, select **YYEQ PhoneEQ** as the destination, choose **Review in PhoneEQ**, then **Save & Select**. If prompted, choose **Prepare fit for PhoneEQ** first.

- [YYEQ 5K guide](FEATURES.md) covers device presets, blind comparisons, Channel Swap and exporting both USR and SPK files.
- [PhoneEQ guide](android-playback/README.md) covers playback, importing TXT files and opening saved website EQs.
- Before uninstalling, save a backup outside the app. Use **Settings → Back up local library** in YYEQ 5K or **Settings → Back Up Library** in PhoneEQ.

YYEQ 5K uses the original Companion package for both models. The older Plus preview is a separate install. Export any presets you want to keep before switching, then link your DAC in YYEQ 5K and import them.

## Support and listening

Both EQ apps offer optional bug reporting. Review the diagnostics before sending. Open **My reports** to check progress or delete a report before its 90-day expiry. [Reporting privacy](https://yinyangeq.com/privacy#privacy-android-reporting) · [Linked apps and Sync](https://yinyangeq.com/privacy#privacy-linked-android-apps)

Check volume, routing and EQ before listening. Begin at low volume and run measurement sweeps with the IEM seated in the coupler and out of your ears. Frequency response and SPL accuracy depend on the recording path and calibration.

## Source and build

[YYEQ 5K](android/) · [PhoneEQ](android-playback/) · [App Manager](apk-manager/) · [Report service](report-helper/) · [Build instructions](build-support/README.md) · [Compare a release with the source](VERIFY.md)

## License and credits

Copyright © 2026 Yin Yang EQ Lab. The Lab’s original YYEQ 5K and App Manager code is licensed under Apache 2.0. PhoneEQ adapts Quve by nanbeimerco and is available under GNU GPL v3. Third-party components retain their respective licenses. [Apache 2.0 license](LICENSE) · [License scope](LICENSE_SCOPE.md) · [PhoneEQ credits](android-playback/NOTICE.md)
