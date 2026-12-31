# Rebuild the Android release

This release updates YYEQ App Manager to 1.8.1 (build 36). YYEQ 5K stays at 0.20.0 (build 95) and YYEQ PhoneEQ at 0.6.0 (build 28). Use Android SDK Platform 36, Build Tools 36.0.0, JDK 21, [Gradle 9.1.0](https://gradle.org/releases/), Python 3, Node 26.12.0, npm 12.2.1 and esbuild 0.28.2.

To compare all three published APKs with their source, follow [Verify a release](../VERIFY.md). For a local build, put the JDK and Gradle on your path, set `ANDROID_HOME` to your SDK directory and run the following from the repository root.

```sh
export ANDROID_SDK_ROOT="$ANDROID_HOME"
npm install --no-save --package-lock=false --ignore-scripts esbuild@0.28.2
python3 build-support/prepare-engine.py
```

Two runtime files come from the website. The applicable licenses and corresponding source come from the [pinned Companion APK from November 21](https://github.com/yinyangeqlab/yinyang-android/releases/tag/android-20261121-0162). The setup verifies each file against [the hashes](engine-sha256.json) before installing it.

The fitter source pinned in [LIVE_RELEASE.json](../LIVE_RELEASE.json) builds the offline copy. Its fitting code matches website update288. `companion-fitter.js` and its build script add format 2, which includes the updated All-Band Fit and headroom mode. The apps ask the website for a format 2 update and use the bundled fitter when there is none. The [computer export code](../work/platform-export-242/site/lib/platform-eq-export.ts) is pinned separately. The website still serves format 1 for earlier app versions, so keep its request and response compatible with them. An incompatible change requires a new format and app update.

## Build PhoneEQ first

App Manager needs the Shizuku libraries that Gradle downloads for PhoneEQ. Its builder checks the cached files against the pinned SHA-256 values.

```sh
gradle -p android-playback :app:testDebugUnitTest :app:assembleRelease
```

The unsigned APK is written to `android-playback/app/build/outputs/apk/release/app-release-unsigned.apk`. [PhoneEQ source and setup](../android-playback/)

## Build YYEQ 5K and App Manager

Use a fresh checkout for local builds. The builder creates a test key if no signing material exists. A locally signed APK cannot replace a Lab-signed installation.

```sh
python3 apk-manager/public_release.py android-local-rebuild
```

This writes two APKs and `catalog.json` under `apk-manager/build/public/android-local-rebuild/`. Use a fresh output name on subsequent runs. To include PhoneEQ in the catalog, add `--phone-eq /path/to/signed-phone-eq.apk` to that command. The APK must use the same signer as App Manager. The unsigned Gradle output cannot be passed directly.

## Check your build

Review the package name, version and build number with `aapt2 dump badging` and inspect the archive entries with a ZIP reader. Run `node android/sync/test-fitter.mjs path/to/YinYang-Companion.apk` to compare the APK worker with the pinned website source. Set `YINYANG_FITTER_SITE` to a website checkout’s `site` directory to compare its worker as well.

`node android/sync/test-exports.mjs` checks the computer export formats. For a comparison with another website checkout, set `YINYANG_WEBSITE_SITE` to its `site` directory. `apk-manager/test/screens.py` exercises App Manager on an emulator.

After changing a PhoneEQ library or Gradle plugin, read what changed, then refresh the locked checksums:

```sh
gradle -p android-playback --write-verification-metadata sha256 :app:testDebugUnitTest :app:assembleRelease
```

After publishing, scan the three APKs on [VirusTotal](https://www.virustotal.com/) from their public download links, and link each result in the release notes. If a scanner flags one, find out why. Report a false alarm to that scanner's maker, and do not change the app only to avoid being flagged. Also confirm that [Verify release](../VERIFY.md) passed.
