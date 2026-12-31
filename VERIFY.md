# Check the apps yourself

You can confirm that the published YYEQ apps contain what this repository's source builds. You don't have to trust our word or our computer.

## What is checked

GitHub's computers build every new release again from its public source and compare each file with the apps people download. Open [Verify release](https://github.com/yinyangeqlab/yinyang-android/actions/workflows/verify-release.yml) to see the results.

To run the same check on Linux, install the tools listed in [build-support](build-support/README.md), then run:

```sh
python3 build-support/verify_release.py android-20261229-0200-manager-181
```

The script clones the tag, downloads the published APKs and checks their SHA-256 hashes against the release catalog. It builds YYEQ 5K and App Manager with a temporary key and PhoneEQ as an unsigned release APK. It compares the files inside each APK and reports additions, removals and differences. Two details need separate checks.

- **The signature.** Only the Lab has the signing key. The check confirms that each published app has the Lab certificate, SHA-256 `4ab8a718107fa0f9b1f4d44c930e395f0113bd8df6c18a643b1547f79b357b07`.
- **The signer named in App Manager.** App Manager installs only apps signed with that certificate, so a rebuild names its own key. The check confirms that the published App Manager names the Lab certificate.

## Check an APK you downloaded yourself

App Manager checks the files it downloads. It can't check an APK you download directly from GitHub, so check that one before you install it. With `apksigner` from the Android SDK build tools:

```sh
apksigner verify --print-certs YinYang-Phone-EQ.apk
```

The command must finish without an error, and the certificate SHA-256 digest it prints must be the Lab certificate shown above. If either is different, don't install the file.

## Code from other people

- PhoneEQ and App Manager use the Shizuku 13.1.5 client. Its files, and every other library Gradle downloads to build PhoneEQ, must match a SHA-256 checksum in this repository or the build stops.
- The PEQdB fitter uses WebAssembly compiled from autoeq-c. The build uses a compiled copy that must match its [SHA-256 checksum](build-support/engine-sha256.json). This check does not compile it again. Its source, our changes and the build command are in `assets/source.tar.gz` inside YYEQ 5K.

## What the apps can do

| App | Android permissions |
| --- | --- |
| YYEQ 5K | Internet, network state, Bluetooth, audio settings |
| PhoneEQ | Internet, network state, media playback service, notifications, Shizuku |
| App Manager | Internet, network state, install apps, update apps it installed, notifications, start after a reboot, Shizuku |

None requests contacts, location, microphone or camera access. The two EQ apps use Android’s file picker for imports and exports. App Manager downloads installers from GitHub.

PhoneEQ has to read the sound other apps play to change it. It does this through Shizuku while you have it playing, and sends the result straight to your headphones or speaker. You can read that code in [AudioLoopbackUserService.kt](android-playback/app/src/main/java/com/superglobalpeq/app/service/AudioLoopbackUserService.kt).

## VirusTotal results

See the [latest release notes](https://github.com/yinyangeqlab/yinyang-android/releases/latest) for links to the current APK scans. The following example applies only to older files. No scanner flagged any of the three apps in release `android-20261228-0190` on December 28, 2026: [YYEQ 5K](https://www.virustotal.com/gui/file/0632601537256ace61ccf11bc250397852a2a9af3181f550e1c5a38b966c931c), [PhoneEQ](https://www.virustotal.com/gui/file/9354c5dceab18530a70db9353791d73584d6b32e440f1d90b934c2a1141a5801) and [App Manager](https://www.virustotal.com/gui/file/d3fa1ffc329988bef5ca28932cd3bb2dabb992de9c81ce6cf4f8f2e1c3a28b33). Results can change as scanners update.

VirusTotal also adds labels that describe an app. They are not detections:

- **obfuscated** (YYEQ 5K and PhoneEQ): an automated rule about function names. We do not rename or hide our code. Android's build tools add functions of their own, some with random-looking names such as `$r8$lambda$nsAa5Mo…`, which is the likely reason. The check above rebuilds the same code file from this source.
- **reflection** (all three apps): the apps, or the Shizuku client inside them, look up some Android features by name because Android has no public function for them.
- **Audio Capture** (in PhoneEQ's behavior report): PhoneEQ reads the sound other apps play so it can change it, as described above.

## What this does not prove

A match means the compared files agree with a rebuild of that tag using the pinned inputs, including the precompiled engine. The check does not compare whole signed APKs byte for byte. It does not show that the public code is safe or free of mistakes. Anyone can read the source, and you can report a problem in [Issues](https://github.com/yinyangeqlab/yinyang-android/issues).
