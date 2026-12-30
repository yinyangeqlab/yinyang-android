"""Build and verify the two public GitHub release assets. All output stays local."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

import delta

ROOT = Path(__file__).resolve().parent
SIGNING = ROOT / "state/public-signing"
ENDPOINT = "https://github.com/yinyangeqlab/yinyang-android/releases"
ANDROID = "{http://schemas.android.com/apk/res/android}"
ET.register_namespace("android", ANDROID[1:-1])
COMPANION = "com.yinyangeq.android.companion"
MANAGER = "com.yinyangeq.android.manager"
PHONE_EQ = "com.yinyangeq.android.playback"
PHONE_EQ_ASSET = "YinYang-Phone-EQ.apk"
PHONE_EQ_MANIFEST = ROOT.parent / "android-playback/app/src/main/AndroidManifest.xml"
COMPANION_TITLE = "YYEQ 5K"
MANAGER_TITLE = "YYEQ App Manager"
MANAGER_LAUNCHER_LABEL = "YYEQ App Manager"
PHONE_EQ_TITLE = "YYEQ PhoneEQ"
COMPANION_DOWNLOAD_NAME = "YinYangEQ Q5K Companion App.apk"
SHIZUKU_APP = "moe.shizuku.privileged.api"
# The versions Phone EQ declares. Its Gradle build puts them in the local cache.
SHIZUKU = {
    "aidl": "33fe7191cdd69fcb66d649264f3b0c47acb2f3d6343afc05b98dbbff6f221963",
    "api": "4def9bde498ef8626614c2fc5db9af4749c86f16f6c33e3f5658d35e70bab59b",
    "provider": "b0f18cd9812464ec171c53cac93a819fe411718a3965c311f01eb4de265381b3",
    "shared": "4659642c9339be0a26e9c65bb8648f7ad6d8f4a465f557993ccbc78802381635",
}
APPS = (
    (COMPANION, COMPANION_TITLE, "YinYang-Companion.apk", ROOT.parent / "android", 26, "YYEQ 5K"),
    (MANAGER, MANAGER_TITLE, "YinYang-APK-Manager.apk", ROOT, 28, "App Manager"),
)


def signing_material():
    key = SIGNING / "release.p12"
    password = SIGNING / "release.pass"
    if not SIGNING.exists():
        with tempfile.TemporaryDirectory(dir=ROOT / "state") as temp:
            staged = Path(temp) / "signing"
            staged.mkdir(mode=0o700)
            (staged / password.name).write_text(secrets.token_urlsafe(40) + "\n")
            subprocess.run(["keytool", "-genkeypair", "-keystore", staged / key.name, "-storetype", "PKCS12",
                            "-storepass:file", staged / password.name, "-alias", "lab", "-keyalg", "RSA",
                            "-keysize", "3072", "-validity", "10000", "-dname", "CN=Yin Yang EQ Lab"], check=True)
            staged.rename(SIGNING)
    if not key.is_file() or not password.is_file():
        raise SystemExit("Restore the original public release key and password before building.")
    cert = subprocess.check_output(["keytool", "-exportcert", "-keystore", key,
                                    "-storepass:file", password, "-alias", "lab"])
    return key, password, hashlib.sha256(cert).hexdigest()


def shizuku_jars(destination):
    """The Shizuku client's classes, from the checked library files that the Phone EQ build uses."""
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1/dev.rikka.shizuku"
    jars = []
    for name, digest in SHIZUKU.items():
        found = [f for f in cache.glob(f"{name}/13.1.5/*/{name}-13.1.5.aar") if delta.digest(f) == digest]
        if not found:
            raise SystemExit(f"Shizuku {name} 13.1.5 is missing. Build Phone EQ once, then build App Manager.")
        jar = destination / f"shizuku-{name}.jar"
        with zipfile.ZipFile(found[0]) as library:
            jar.write_bytes(library.read("classes.jar"))
        jars.append(jar)
    return jars


def application_label(source):
    return ET.parse(source).getroot().find("application").attrib[ANDROID + "label"]


def manifest(source, app_id, destination):
    tree = ET.parse(source)
    root = tree.getroot()
    original = root.attrib["package"]
    root.set("package", app_id)
    app = root.find("application")
    if app_id == COMPANION:
        ET.SubElement(app, "meta-data", {
            ANDROID + "name": "com.yinyangeq.REPORT_ENDPOINT",
            ANDROID + "value": "https://reports.yinyangeq.com",
        })
    for component in app:
        name = component.get(ANDROID + "name", "")
        if name.startswith("."):
            component.set(ANDROID + "name", original + name)
    if app_id == MANAGER:
        app.set(ANDROID + "label", MANAGER_LAUNCHER_LABEL)
        queries = root.find("queries")
        queries.clear()
        ET.SubElement(queries, "package", {ANDROID + "name": COMPANION})
        ET.SubElement(queries, "package", {ANDROID + "name": PHONE_EQ})
        ET.SubElement(queries, "package", {ANDROID + "name": SHIZUKU_APP})
        for provider in app.findall("provider"):
            authority = provider.get(ANDROID + "authorities")
            provider.set(ANDROID + "authorities", authority.replace(original, MANAGER, 1))
    tree.write(destination, encoding="utf-8", xml_declaration=True)
    return original, app.get(ANDROID + "label")


def build_apk(app, key, password, pin, output):
    app_id, _, asset, source, minimum, _ = app
    sdk = Path(os.environ.get("ANDROID_SDK_ROOT", "/opt/android-sdk"))
    tools = sdk / "build-tools/36.0.0"
    platform = sdk / "platforms/android-36/android.jar"
    with tempfile.TemporaryDirectory(dir=output) as temp:
        work = Path(temp)
        for directory in ("assets", "java", "classes", "dex"):
            (work / directory).mkdir()
        shutil.copytree(source / "brand", work / "res")
        original, label = manifest(source / "AndroidManifest.xml", app_id, work / "AndroidManifest.xml")
        if app_id == MANAGER:
            (work / "res/xml").mkdir(exist_ok=True)
            (work / "res/xml/transport.xml").write_text(
                '<network-security-config><base-config cleartextTrafficPermitted="false">'
                '<trust-anchors><certificates src="system"/></trust-anchors>'
                '</base-config></network-security-config>')
            pins = [
                dict(package=package, label=title, asset=asset, signer=pin, notificationLabel=short_label,
                     launcherLabel=MANAGER_LAUNCHER_LABEL if package == MANAGER
                     else application_label(source / "AndroidManifest.xml"))
                for package, title, asset, source, _, short_label in APPS
            ]
            next(app for app in pins if app["package"] == COMPANION)["downloadName"] = COMPANION_DOWNLOAD_NAME
            pins.append(dict(package=PHONE_EQ, label=PHONE_EQ_TITLE, asset=PHONE_EQ_ASSET,
                             signer=pin, notificationLabel=PHONE_EQ_TITLE, downloadName=PHONE_EQ_ASSET,
                             launcherLabel=application_label(PHONE_EQ_MANIFEST), minSdk=33))
            (work / "assets/release-feed.json").write_text(json.dumps(dict(public=True, endpoint=ENDPOINT, apps=pins)))
        if app_id == MANAGER:
            code, version = "36", "1.8.1"
        else:
            versions = re.search(r"--version-code (\d+) --version-name ([\d.]+)", (source / "build.sh").read_text())
            code, version = versions.groups()

        def run(*args):
            subprocess.run(args, cwd=work, check=True)

        if app_id == COMPANION:
            run("node", source / "sync/build.mjs", work / "assets")
        run(tools / "aapt2", "compile", "--dir", "res", "-o", "resources.zip")
        run(tools / "aapt2", "link", "resources.zip", "-A", "assets", "-I", platform,
            "--manifest", "AndroidManifest.xml", "--java", "java", "--custom-package", original,
            "--version-code", code, "--version-name", version, "-o", "base.apk")
        libraries = shizuku_jars(work) if app_id == MANAGER else []
        run("javac", "--release", "8", "-Xlint:-options", "-cp", os.pathsep.join(map(str, [platform, *libraries])), "-d", "classes",
            *sorted((source / "src").glob("*.java")),
            *(sorted((source / "plus/src").glob("*.java")) if app_id == COMPANION else []),
            *([source / "channel/public/UpdateChannel.java"] if app_id == MANAGER else []), *work.glob("java/**/R.java"))
        run("jar", "cf", "code.jar", "-C", "classes", ".")
        if app_id == MANAGER:
            # Keep the components named by the manifest and strip private delivery code.
            (work / "keep.pro").write_text(
                "-dontobfuscate\n"
                f"-keep class {original}.MainActivity {{ public <init>(); public <methods>; protected <methods>; }}\n"
                f"-keep class {original}.Checks {{ public <init>(); public <methods>; }}\n"
                f"-keep class {original}.Checks$Reschedule {{ public <init>(); public <methods>; }}\n"
                f"-keep class {original}.Apks {{ public <init>(); public <methods>; }}\n"
                f"-keep class {original}.Installs$Result {{ public <init>(); public <methods>; }}\n"
                # Shizuku starts this class by name.
                f"-keep class {original}.ShellInstall {{ public <init>(); }}\n"
                "-keep class rikka.shizuku.ShizukuProvider { public <init>(); public <methods>; }\n"
                "-keep class moe.shizuku.api.BinderContainer { *; }\n"
                "-dontwarn androidx.annotation.**\n"
            )
            run("java", "-cp", tools / "lib/d8.jar", "com.android.tools.r8.R8",
                "--lib", platform, "--min-api", str(minimum), "--output", "dex",
                "--pg-conf", "keep.pro", "code.jar", *libraries)
        else:
            run(tools / "d8", "--lib", platform, "--min-api", str(minimum), "--output", "dex", "code.jar")
        run("jar", "uf", "base.apk", "-C", "dex", "classes.dex")
        run(tools / "zipalign", "-f", "4", "base.apk", "aligned.apk")
        run(tools / "apksigner", "sign", "--ks", key, "--ks-key-alias", "lab", "--ks-pass",
            "file:" + str(password), "--v4-signing-enabled", "false", "--out", "release.apk", "aligned.apk")
        completed = work / "release.apk"
        certs = subprocess.check_output([tools / "apksigner", "verify", "--print-certs", completed], text=True)
        if re.findall(r"Signer #\d+ certificate SHA-256 digest: ([a-f0-9]+)", certs) != [pin]:
            raise ValueError("Release signing verification failed")
        info = subprocess.check_output([tools / "aapt2", "dump", "badging", completed], text=True)
        if (f"package: name='{app_id}' versionCode='{code}'" not in info
                or f"application-label:'{label}'" not in info or "application-debuggable" in info):
            raise ValueError("Unexpected manifest in public release")
        if app_id == MANAGER:
            expected_permissions = {
                "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.POST_NOTIFICATIONS", "android.permission.REQUEST_INSTALL_PACKAGES",
                "android.permission.RECEIVE_BOOT_COMPLETED",
                "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
                "moe.shizuku.manager.permission.API_V23",
            }
            if set(re.findall(r"uses-permission: name='([^']+)'", info)) != expected_permissions:
                raise ValueError("Unexpected public Manager permissions")
        with zipfile.ZipFile(completed) as apk:
            assets = [n for n in apk.namelist() if n.startswith("assets/")]
            if set(assets) != ({"assets/release-feed.json"} if app_id == MANAGER else {
                    "assets/"+n for n in ("library.html","COPYING","LICENSE","RUNTIME-NOTICES.txt","source.tar.gz","fitter-version.txt","headphone-catalog.json")}):
                raise ValueError("Unexpected public assets")
            if app_id == MANAGER and json.loads(apk.read(assets[0])) != dict(public=True, endpoint=ENDPOINT, apps=pins):
                raise ValueError("Unexpected public channel configuration")
            if app_id == MANAGER:
                code_bytes = apk.read("classes.dex")
                if b"ApkPatch;" in code_bytes:
                    raise ValueError("Private APK delivery code remains in the public Manager")
                forbidden = ["tailscale", ".ts.net", "org.sharur.remote", "dev.alacarte.remote",
                             "pairing.json", "private-feed.json", "bearer ", "BEGIN PRIVATE KEY"]
                personal = ROOT / "state/pairing.json"
                if personal.is_file():
                    pairing = json.loads(personal.read_text())
                    forbidden.extend([pairing["token"], pairing["endpoint"]])
                needles = [item.lower().encode(encoding) for item in forbidden
                           for encoding in ("utf-8", "utf-16le") if item]
                for entry in apk.namelist():
                    data = entry.lower().encode() + apk.read(entry).lower()
                    if any(needle in data for needle in needles):
                        raise ValueError("Public Manager contains private channel material")
            if any(n.endswith((".p12", ".crt", ".key")) for n in apk.namelist()):
                raise ValueError("Unexpected key or certificate resource")
        run(tools / "zipalign", "-c", "4", completed)
        completed.replace(output / asset)
    return dict(package=app_id, code=int(code), version=version, bytes=(output/asset).stat().st_size,
                sha256=delta.digest(output / asset))


def add_phone_eq(apk, pin, output):
    sdk = Path(os.environ.get("ANDROID_SDK_ROOT", "/opt/android-sdk"))
    tools = sdk / "build-tools/36.0.0"
    dest = output / PHONE_EQ_ASSET
    shutil.copyfile(apk, dest)
    certificates = subprocess.check_output([tools / "apksigner", "verify", "--print-certs", dest], text=True)
    if re.findall(r"Signer #\d+ certificate SHA-256 digest: ([a-f0-9]+)", certificates) != [pin]:
        raise ValueError("Phone EQ must use the Lab release signature")
    info = subprocess.check_output([tools / "aapt2", "dump", "badging", dest], text=True)
    match = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", info, re.MULTILINE)
    label = application_label(PHONE_EQ_MANIFEST)
    if (not match or match[1] != PHONE_EQ or "minSdkVersion:'33'" not in info
            or f"application-label:'{label}'" not in info or "application-debuggable" in info):
        raise ValueError("Unexpected Phone EQ release manifest")
    return dict(package=PHONE_EQ, code=int(match[2]), version=match[3],
                bytes=dest.stat().st_size, sha256=delta.digest(dest))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag", help="Immutable release or local review tag")
    parser.add_argument("--manager-only", action="store_true", help="Build one locally reviewed Manager without a publication catalog")
    parser.add_argument("--phone-eq", type=Path, help="Include a signed Phone EQ APK in the optional app catalog")
    parser.add_argument("--previous", type=Path, help="Directory containing the previous published release assets")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", args.tag):
        parser.error("Invalid release tag")
    if args.phone_eq and args.manager_only:
        parser.error("Phone EQ requires a publication catalog")
    os.umask(0o077)
    (ROOT / "state").mkdir(exist_ok=True)
    releases = ROOT / "build/public"
    releases.mkdir(exist_ok=True, parents=True)
    output = releases / args.tag
    if output.exists():
        parser.error("Output already exists. Use a fresh preview or release tag.")
    key, password, pin = signing_material()
    with tempfile.TemporaryDirectory(dir=releases) as tmp:
        staging = Path(tmp) / "assets"
        staging.mkdir()
        rows = []
        for app in (APPS[1:] if args.manager_only else APPS):
            row = build_apk(app, key, password, pin, staging)
            if args.previous and (args.previous / app[2]).is_file():
                patch = delta.build(args.previous / app[2], staging / app[2], staging)
                if patch:
                    row["patch"] = patch
            rows.append(row)
        if not args.manager_only:
            catalog = dict(schema=1, tag=args.tag, apps=rows)
            if args.phone_eq:
                catalog["additionalApps"] = [add_phone_eq(args.phone_eq.resolve(), pin, staging)]
            (staging / "catalog.json").write_text(json.dumps(catalog, indent=2) + "\n")
        staging.rename(output)
    print("Verified release assets in", output)


if __name__ == "__main__":
    main()
