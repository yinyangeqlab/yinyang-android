"""Check that the published Android apps contain only what this repository's source builds.

    python3 build-support/verify_release.py android-20261229-0200-manager-180

Clones the release tag, builds all three apps with a throwaway key, downloads the published apps and compares every
file inside them. Only the signature may differ, because the Lab signing key is private. See VERIFY.md.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from urllib.request import urlopen
import zipfile

REPOSITORY = "https://github.com/yinyangeqlab/yinyang-android"
# SHA-256 of the Lab certificate. Every published app carries this signature.
LAB_SIGNER = "4ab8a718107fa0f9b1f4d44c930e395f0113bd8df6c18a643b1547f79b357b07"
MANAGER = "YinYang-APK-Manager.apk"
APPS = {"com.yinyangeq.android.companion": "YinYang-Companion.apk",
        "com.yinyangeq.android.playback": "YinYang-Phone-EQ.apk",
        "com.yinyangeq.android.manager": MANAGER}
SIGNATURE = re.compile(r"META-INF/(MANIFEST\.MF|[^/]+\.(SF|RSA|DSA|EC))")
FEED = "assets/release-feed.json"


def contents(apk):
    """Every file in an APK except its signature."""
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError(f"{apk.name} holds two files with one name")
        return {name: archive.read(name) for name in names if not SIGNATURE.fullmatch(name)}


def feed(data, signer):
    """App Manager's app list with its signer checked and removed. A rebuild names its own throwaway key there."""
    value = json.loads(data)
    if any(app.pop("signer", None) != signer for app in value["apps"]):
        raise ValueError("App Manager trusts an unexpected signer")
    return value


def signers(apk, tools):
    text = subprocess.check_output([tools / "apksigner", "verify", "--print-certs", apk], text=True)
    return re.findall(r"^Signer .*certificate SHA-256 digest: ([a-f0-9]+)", text, re.MULTILINE)


def compare(published, rebuilt, tools):
    """Return the number of matching files and a list of problems."""
    problems = []
    if signers(published, tools) != [LAB_SIGNER]:
        problems.append("not signed with the Lab key")
    ours, theirs = contents(rebuilt), contents(published)
    if published.name == MANAGER and FEED in ours and FEED in theirs:
        own = signers(rebuilt, tools)
        try:
            same = len(own) == 1 and feed(theirs[FEED], LAB_SIGNER) == feed(ours[FEED], own[0])
        except ValueError as error:
            same = False
            problems.append(str(error))
        if same:
            theirs[FEED] = ours[FEED]
    problems += [f"only in the published app: {name}" for name in sorted(theirs.keys() - ours.keys())]
    problems += [f"missing from the published app: {name}" for name in sorted(ours.keys() - theirs.keys())]
    problems += [f"different: {name}" for name in sorted(ours.keys() & theirs.keys()) if ours[name] != theirs[name]]
    return sum(theirs.get(name) == data for name, data in ours.items()), problems


def rebuild(tag, work, sdk):
    source = work / "source"
    subprocess.run(["git", "clone", "-q", "-c", "advice.detachedHead=false", "--depth", "1", "--branch", tag,
                    REPOSITORY + ".git", source], check=True)
    commit = subprocess.check_output(["git", "-C", source, "rev-parse", "HEAD"], text=True).strip()
    env = {**os.environ, "ANDROID_HOME": str(sdk), "ANDROID_SDK_ROOT": str(sdk)}

    def run(*command):
        subprocess.run(command, cwd=source, env=env, check=True, stdout=sys.stderr)

    run("npm", "install", "--no-save", "--package-lock=false", "--ignore-scripts", "--prefer-offline", "esbuild@0.28.2")
    run(sys.executable, "build-support/prepare-engine.py")
    run(os.environ.get("GRADLE", "gradle"), "-q", "-p", "android-playback", ":app:assembleRelease")
    run(sys.executable, "apk-manager/public_release.py", "rebuild")
    built = source / "apk-manager/build/public/rebuild"
    shutil.copyfile(source / "android-playback/app/build/outputs/apk/release/app-release-unsigned.apk",
                    built / "YinYang-Phone-EQ.apk")
    return commit, built


def download(tag, folder):
    folder.mkdir()
    for name in ["catalog.json", *APPS.values()]:
        with urlopen(f"{REPOSITORY}/releases/download/{tag}/{name}", timeout=60) as response:
            (folder / name).write_bytes(response.read())
    return folder


def check(published, rebuilt, tools):
    catalog = json.loads((published / "catalog.json").read_text())
    listed = {APPS[app["package"]]: app["sha256"] for app in catalog["apps"] + catalog.get("additionalApps", [])}
    lines, passed = [], True
    for name in APPS.values():
        digest = hashlib.sha256((published / name).read_bytes()).hexdigest()
        matching, problems = compare(published / name, rebuilt / name, tools)
        if listed.get(name) != digest:
            problems.append("SHA-256 differs from catalog.json")
        passed &= not problems
        lines += [f"{'PASS' if not problems else 'FAIL'} {name}: {matching} files match the source",
                  f"     SHA-256 {digest}", *(f"     {problem}" for problem in problems)]
    return passed, lines


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("tag", help="A release tag from the releases page")
    args = parser.parse_args()
    if not re.fullmatch(r"android-[A-Za-z0-9.-]{1,70}", args.tag):
        parser.error("Not a release tag")
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "/opt/android-sdk")
    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        published = download(args.tag, work / "published")
        commit, rebuilt = rebuild(args.tag, work, sdk)
        passed, lines = check(published, rebuilt, sdk / "build-tools/36.0.0")
    print(f"{args.tag}, source commit {commit}", *lines,
          "The published apps match the public source." if passed else "The published apps do NOT match the public source.",
          sep="\n")
    sys.exit(not passed)


if __name__ == "__main__":
    main()
