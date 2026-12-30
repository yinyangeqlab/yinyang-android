#!/usr/bin/env python3
"""Draw every App Manager screen on an emulator, check the layout and run the main flows. Never uses a real phone.

    python3 apk-manager/test/screens.py                 build, draw, check and run the flows
    python3 apk-manager/test/screens.py --pictures      pictures and measurements only
    python3 apk-manager/test/screens.py --source DIR    draw another checkout, for a before picture

It builds in a temporary folder with a new throwaway key, starts its own read-only emulators and closes them.
Nothing is downloaded: the test copy takes its "downloads" from files the harness puts on the emulator.
Pictures and report.json go to build/screens/. ImageMagick, when installed, also makes one overview picture.
"""
import argparse, hashlib, json, os, re, shutil, subprocess, sys, tempfile, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parents[1]
SDK = Path(os.environ.get("ANDROID_SDK_ROOT", "/opt/android-sdk"))
TOOLS, PLATFORM = SDK / "build-tools/36.0.0", SDK / "platforms/android-36/android.jar"
MANAGER, FIVE_K, PHONE_EQ = "com.yinyangeq.android.manager", "com.yinyangeq.android.companion", "com.yinyangeq.android.playback"
SHIZUKU = "moe.shizuku.privileged.api"  # Only an empty stand-in with this name is installed, never the real app.
LABELS = {FIVE_K: "YYEQ 5K", PHONE_EQ: "YYEQ PhoneEQ", SHIZUKU: "Shizuku stand-in", MANAGER: "YYEQ App Manager"}
SYSTEM_SCREENS = ("com.android.packageinstaller", "com.google.android.packageinstaller",
    "com.android.permissioncontroller", "com.google.android.permissioncontroller")
THEMES = {"dark": 6, "light": 7, "mono": 8, "mono-white": 9}
DENSITY = 320  # Two pixels for each dp, so measurements stay simple.
PAGE = 3400    # Tall enough, in dp, to draw the whole page without scrolling.

FLOWS = ("install", "all", "shizuku", "alerts")

# What is installed, which builds the saved release offers, and which of them are already downloaded.
STATES = {
    "updates": dict(installed={FIVE_K: 1, PHONE_EQ: 1}, offered={FIVE_K: 2, PHONE_EQ: 2, MANAGER: 99}, ready=[FIVE_K]),
    "new": dict(installed={}, offered={FIVE_K: 2, PHONE_EQ: 2, MANAGER: 36}, ready=[]),
    "current": dict(installed={FIVE_K: 2, PHONE_EQ: 2}, offered={FIVE_K: 2, PHONE_EQ: 2, MANAGER: 36}, ready=[]),
    "problem": dict(installed={FIVE_K: "other-key", PHONE_EQ: 1}, offered={FIVE_K: 2, PHONE_EQ: 2, MANAGER: 36}, ready=[]),
    "no-release": dict(installed={FIVE_K: 1}, offered={}, ready=[]),
}
# name: state, width in dp, text size, theme
VIEWS = {
    "updates": ("updates", 411, 1.0, "dark"), "updates-light": ("updates", 411, 1.0, "light"),
    "updates-mono": ("updates", 411, 1.0, "mono"), "updates-mono-white": ("updates", 411, 1.0, "mono-white"),
    "updates-narrow": ("updates", 320, 1.0, "dark"), "updates-narrow-large-text": ("updates", 320, 2.0, "light"),
    "updates-large-text": ("updates", 411, 1.5, "dark"), "updates-wide": ("updates", 900, 1.0, "light"),
    "new": ("new", 411, 1.0, "light"), "current": ("current", 411, 1.0, "dark"),
    "problem": ("problem", 411, 1.0, "light"), "no-release": ("no-release", 411, 1.0, "dark"),
}


def run(*args, **options):
    return subprocess.run([str(a) for a in args], check=True, capture_output=True, text=True, **options).stdout


class Fixtures:
    """The Manager under test and tiny stand-ins for the other two apps, all signed with a new throwaway key."""

    def __init__(self, source, work):
        self.work, self.root = work, work / "source"
        skip = shutil.ignore_patterns("build", "state", "node_modules", "__pycache__")
        shutil.copytree(source, self.root / "apk-manager", ignore=skip)
        for name in ("android/AndroidManifest.xml", "android-playback/app/src/main/AndroidManifest.xml"):
            (self.root / name).parent.mkdir(parents=True)
            shutil.copy(source.parent / name, self.root / name)
        # Only the network request is replaced. Checking, saving and installing stay as released.
        updates = self.root / "apk-manager/src/Updates.java"
        text, request = updates.read_text(), "        HttpsURLConnection c = channel.open(path);\n        active = c;\n"
        load = "    void load(boolean online) throws Exception {\n"
        if text.count(request) != 1 or text.count(load) != 1:
            raise SystemExit("Updates.fetch or load changed. Update the offline download in screens.py.")
        text = text.replace(load, load + '        if (new File(dir, "offline-YinYang-Companion.apk").exists()) online = false;\n')
        updates.write_text(text.replace(request, """        File offline = new File(dir, "offline-" + path.substring(path.lastIndexOf('/') + 1));
        if (offline.exists()) {
            java.nio.file.Files.copy(offline.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return;
        }
""" + request))
        run(sys.executable, "public_release.py", "screens", "--manager-only", cwd=self.root / "apk-manager")
        self.manager = self.root / "apk-manager/build/public/screens/YinYang-APK-Manager.apk"
        signing = self.root / "apk-manager/state/public-signing"
        self.keys = {"lab": (signing / "release.p12", "file:" + str(signing / "release.pass"))}
        other = work / "other.p12"
        run("keytool", "-genkeypair", "-keystore", other, "-storetype", "PKCS12", "-storepass", "throwaway", "-alias", "lab",
            "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=Someone else")
        self.keys["other-key"] = (other, "pass:throwaway")
        (work / "A.java").write_text("package t; public class A extends android.app.Activity {}")
        run("javac", "-d", work, "-cp", PLATFORM, "--release", "17", work / "A.java")
        run(TOOLS / "d8", "--min-api", "28", "--lib", PLATFORM, "--output", work, work / "t/A.class")
        wanted = [(app, code, "lab") for app in (FIVE_K, PHONE_EQ) for code in (1, 2)] + [(FIVE_K, 1, "other-key"), (SHIZUKU, 1, "lab")]
        with ThreadPoolExecutor(6) as pool:
            self.apps = dict(zip([(a, "other-key" if k != "lab" else c) for a, c, k in wanted], pool.map(lambda w: self.app(*w), wanted)))

    def app(self, package, code, key):
        folder = self.work / f"{package}-{code}-{key}"
        folder.mkdir()
        (folder / "AndroidManifest.xml").write_text(
            f'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{package}" '
            f'android:versionCode="{code}" android:versionName="0.{code}.0"><uses-sdk android:minSdkVersion="28" '
            f'android:targetSdkVersion="36"/><application android:label="{LABELS[package]}"><activity android:name="t.A" '
            'android:exported="true"><intent-filter><action android:name="android.intent.action.MAIN"/>'
            '<category android:name="android.intent.category.LAUNCHER"/></intent-filter></activity></application></manifest>')
        run(TOOLS / "aapt2", "link", "-o", folder / "a.apk", "-I", PLATFORM, "--manifest", folder / "AndroidManifest.xml")
        run("jar", "uf", folder / "a.apk", "-C", self.work, "classes.dex")
        run(TOOLS / "zipalign", "-f", "4", folder / "a.apk", folder / "b.apk")
        store, password = self.keys[key]
        run(TOOLS / "apksigner", "sign", "--ks", store, "--ks-key-alias", "lab", "--ks-pass", password,
            "--v4-signing-enabled", "false", "--out", folder / "app.apk", folder / "b.apk")
        return folder / "app.apk"

    def offer(self, package, code):
        apk = self.apps.get((package, code))
        data = apk.read_bytes() if apk else self.manager.read_bytes() if code == 36 else b"not downloaded"
        return dict(package=package, code=code, version="1.8.1" if code == 36 else f"0.{code}.0", bytes=len(data),
                    sha256=hashlib.sha256(data).hexdigest())


class Emulator:
    def __init__(self, avd, port, log):
        self.serial = f"emulator-{port}"
        home = Path(os.environ.get("ANDROID_EMULATOR_HOME_SDK", Path.home() / "Android/Sdk"))
        self.process = subprocess.Popen([home / "emulator/emulator", "-avd", avd, "-port", str(port), "-read-only", "-no-window",
            "-no-audio", "-no-snapshot-save", "-gpu", "host"], stdin=subprocess.DEVNULL, stdout=log, stderr=log,
            env={**os.environ, "ANDROID_SDK_ROOT": str(home), "ANDROID_HOME": str(home)})

    def adb(self, *args, check=True):
        result = subprocess.run(["adb", "-s", self.serial, *map(str, args)], stdin=subprocess.DEVNULL, capture_output=True, text=True)
        if check and result.returncode:
            raise RuntimeError(" ".join(map(str, args))[:80] + ": " + (result.stderr or result.stdout).strip()[-300:])
        return result.stdout

    def shell(self, *args, check=False):
        return self.adb("shell", *args, check=check)

    def boot(self):
        end = time.time() + 120
        while self.shell("getprop", "sys.boot_completed").strip() != "1":
            if time.time() > end or self.process.poll() is not None:
                raise SystemExit("The emulator did not start. See emulator.log.")
            time.sleep(1)
        self.adb("root", check=False)
        self.adb("wait-for-device")
        self.user = self.shell("am", "get-current-user").strip()
        self.shell("cmd", "connectivity", "airplane-mode", "enable")
        for name in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            self.shell("settings", "put", "global", name, "0")

    def close(self):
        self.adb("emu", "kill", check=False)
        try:
            self.process.wait(20)
        except subprocess.TimeoutExpired:
            self.process.kill()

    def nodes(self):
        self.shell("uiautomator", "dump", "/data/local/tmp/screen.xml")
        found = []
        for node in re.findall(r"<node[^>]*>", self.shell("cat", "/data/local/tmp/screen.xml")):
            value = lambda key: (re.search(rf' {key}="([^"]*)"', node) or ["", ""])[1].replace("&#10;", "\n").replace("&amp;", "&")
            left, top, right, bottom = map(int, re.findall(r"\d+", value("bounds")))
            found.append(dict(text=value("text"), package=value("package"), click=value("clickable") == "true",
                on=value("checked") == "true", enabled=value("enabled") == "true", kind=value("class").split(".")[-1],
                left=left / 2, top=top / 2, right=right / 2, bottom=bottom / 2))
        return found


class Screens:
    def __init__(self, emulator, fixtures, out):
        self.e, self.f, self.out = emulator, fixtures, out
        self.state, self.failures, self.report = None, [], {}
        self.data = f"/data/user/{emulator.user}/{MANAGER}"

    def expect(self, name, passed, detail=""):
        print(("PASS " if passed else "FAIL ") + name + ("" if passed or not detail else ": " + str(detail)), flush=True)
        if not passed:
            self.failures.append(name)
            self.picture(f"failed-{len(self.failures)}")
            print("     on screen: " + " | ".join(n["text"].replace("\n", " / ") for n in self.e.nodes() if n["text"])[:700], flush=True)

    def put(self, name, folder="files"):
        """Copies a local file into the Manager's private storage."""
        local, target = name
        self.e.adb("push", local, "/data/local/tmp/item")
        self.e.shell("mkdir", "-p", f"{self.data}/{folder}")
        self.e.shell("cp", "/data/local/tmp/item", f"{self.data}/{folder}/{target}")

    def text_file(self, content, target, folder):
        local = self.f.work / "item.txt"
        local.write_text(content)
        self.put((local, target), folder)

    def own(self):
        owner = self.e.shell("stat", "-c", "%u:%g", self.data).strip()
        self.e.shell("chown", "-R", owner, self.data)
        self.e.shell("restorecon", "-R", self.data)

    def prepare(self, name):
        self.e.shell("am", "force-stop", MANAGER)
        if name == self.state:
            return
        self.state, state = name, STATES[name]
        if MANAGER not in self.e.shell("pm", "list", "packages", "--user", self.e.user) or not self.report.get("installed"):
            self.e.shell("pm", "uninstall", MANAGER)
            self.e.adb("install", self.f.manager)
            self.e.shell("cmd", "appops", "set", "--user", self.e.user, "--uid", MANAGER, "REQUEST_INSTALL_PACKAGES", "allow")
            self.e.shell("pm", "grant", "--user", self.e.user, MANAGER, "android.permission.POST_NOTIFICATIONS")
            self.report["installed"] = True
        for package in (FIVE_K, PHONE_EQ):
            self.e.shell("pm", "uninstall", package)
            if package in state["installed"]:
                self.e.adb("install", self.f.apps[package, state["installed"][package]])
        self.e.shell("rm", "-rf", f"{self.data}/files", f"{self.data}/shared_prefs")
        if state["offered"]:
            rows = [self.f.offer(*item) for item in state["offered"].items()]
            required = [r for r in rows if r["package"] != PHONE_EQ]
            optional = [r for r in rows if r["package"] == PHONE_EQ]
            self.text_file(json.dumps(dict(schema=1, tag="screens", apps=required, additionalApps=optional)), "catalog.json", "files")
            for package, asset in ((FIVE_K, "YinYang-Companion.apk"), (PHONE_EQ, "YinYang-Phone-EQ.apk")):
                self.put((self.f.apps[package, 2], "offline-" + asset), "files/apks")
            for package in state["ready"]:
                self.put((self.f.apps[package, state["offered"][package]], self.f.offer(package, state["offered"][package])["sha256"] + ".apk"), "files/apks")

    def open(self, state, width=411, scale=1.0, theme="dark", height=PAGE, answered=True):
        self.prepare(state)
        self.text_file(f'<map><int name="theme" value="{THEMES[theme]}" /></map>', "appearance.xml", "shared_prefs")
        self.e.shell("rm", "-f", f"{self.data}/shared_prefs/installs.xml")
        if answered:
            self.text_file('<map><boolean name="shizuku_answered" value="true" /></map>', "installs.xml", "shared_prefs")
        self.own()
        self.e.shell("wm", "density", DENSITY)
        self.e.shell("wm", "size", f"{width * 2}x{height * 2}")
        self.e.shell("settings", "put", "system", "font_scale", scale)
        if answered:
            self.start()
        else:
            self.launch()

    def launch(self):
        self.e.shell("am", "start", "-W", "--user", self.e.user, "-f", "0x14000000", "-n", f"{MANAGER}/com.yinyangeq.apkmanager.MainActivity")

    def start(self):
        self.e.shell("am", "start", "-W", "--user", self.e.user, "-f", "0x14000000", "-n", f"{MANAGER}/com.yinyangeq.apkmanager.MainActivity")
        return self.wait(lambda s: any(n["text"] == "Settings" for n in s) and not any("Checking for" in n["text"] or "Reading" in n["text"] for n in s))

    def wait(self, ready, seconds=12):
        end = time.time() + seconds
        while True:
            screen = [n for n in self.e.nodes() if n["package"] == MANAGER or n["package"] in SYSTEM_SCREENS]
            if ready(screen) or time.time() > end:
                return screen
            time.sleep(.2)

    def picture(self, name):
        with open(self.out / f"{name}.png", "wb") as file:
            subprocess.run(["adb", "-s", self.e.serial, "exec-out", "screencap", "-p"], stdin=subprocess.DEVNULL, stdout=file, check=True)

    def measure(self, name):
        state, width, scale, theme = VIEWS[name]
        self.open(state, width, scale, theme)
        screen = [n for n in self.wait(lambda s: s) if n["package"] == MANAGER]
        self.picture(name)
        controls = [n for n in screen if n["click"] and n["bottom"] > n["top"]]
        words = [n for n in screen if n["text"]]
        top = min(n["top"] for n in words)
        installs = [n for n in controls if n["text"].startswith(("Install", "Update All")) and n["kind"] == "Button"]
        settings = next((n["top"] for n in words if n["text"] == "Settings"), None)
        problems = []
        for n in controls:
            title = n["text"].split("\n")[0]
            if n["bottom"] - n["top"] < 47.5 or n["right"] - n["left"] < 47.5:
                problems.append(f"{title} is smaller than 48 dp")
            if n["left"] < 0 or n["right"] > width + .5:
                problems.append(f"{title} leaves the screen")
        for i, a in enumerate(controls):
            for b in controls[i + 1:]:
                if min(a["right"], b["right"]) - max(a["left"], b["left"]) > .5 and min(a["bottom"], b["bottom"]) - max(a["top"], b["top"]) > .5:
                    problems.append(f"{a['text'][:20]!r} overlaps {b['text'][:20]!r}")
        bottom = max(n["bottom"] for n in words)
        if not any("Canceling keeps the installed app" in n["text"] for n in words) or bottom > PAGE - 120:
            problems.append("The page is taller than the picture")
        self.report[name] = dict(page=round(bottom - top), settings=round(settings - top) if settings else None,
            firstInstall=round(installs[0]["bottom"] - top) if installs else None, controls=len(controls), problems=problems)
        self.expect(f"layout {name}", not problems, "; ".join(problems))

    def tap(self, title):
        for screen in (self.wait(lambda s: any(self.names(n, title) and n["enabled"] for n in s), 6),):
            for n in screen:
                if self.names(n, title) and n["enabled"]:
                    self.e.shell("input", "tap", int(n["left"] + n["right"]), int(n["top"] + n["bottom"]))
                    return True
        self.expect(f"button {title}", False, "not found")
        return False

    @staticmethod
    def names(node, title):
        return node["text"].split("\n")[0].lower() == title.lower()

    def shows(self, text, seconds=12):
        match = lambda s: any(text.lower() in n["text"].lower() for n in s)
        return match(self.wait(match, seconds))

    def position(self, title):
        return next((round(n["top"]) for n in self.wait(lambda s: any(self.names(n, title) for n in s), 4) if self.names(n, title)), None)

    def version(self, package):
        found = re.search(re.escape(package) + r" versionCode:(\d+)", self.e.shell("pm", "list", "packages", "--user", self.e.user, "--show-versioncode"))
        return int(found[1]) if found else 0

    def flow_install(self):
        """One app at a time, saving, alerts and theme."""
        self.open("updates")
        before = self.position("Settings")
        # The first Install Update belongs to the first card, so tap the one on the 5K card.
        self.tap_on_card("YYEQ 5K", "Install Update")
        self.expect("Android asks before the first update", self.shows("want to update") or self.shows("Update", 1))
        self.start_during_install()
        self.expect("the list stays in place while installing", self.position("Settings") == before, f"{before} to {self.position('Settings')}")
        self.picture("flow-installing")
        self.tap("Cancel")
        self.expect("Cancel keeps the installed app", self.shows("Canceled.") and self.version(FIVE_K) == 1)
        self.tap_on_card("YYEQ 5K", "Install Update")
        self.wait(self.asking)
        self.tap("Update")
        self.expect("the update installs", self.shows("YYEQ 5K is installed.") and self.version(FIVE_K) == 2, self.version(FIVE_K))
        self.expect("the updated app moves below the waiting update", self.position("YYEQ PhoneEQ") < self.position("YYEQ 5K"))
        self.picture("flow-installed")
        self.tap("Update Alerts")
        self.expect("alerts start with every installed app", self.shows("Every installed app", 4))
        self.tap_on_card("Apps for Alerts", "Choose")
        self.expect("alert apps open", self.shows("Save", 4))
        self.picture("flow-alert-apps")
        self.tap("YYEQ PhoneEQ")
        self.tap("Save")
        self.expect("one app can be left out of alerts", self.shows("YYEQ App Manager, YYEQ 5K", 4) and not self.shows("Every installed app", 1))
        self.tap("Install with Shizuku")
        time.sleep(.5)
        switch = next((n for n in self.wait(lambda s: s) if self.names(n, "Install with Shizuku")), None)
        self.expect("Shizuku stays off without the Shizuku app", switch is not None and not switch["on"])
        self.tap_on_card("Save APK Files", "Choose")
        self.expect("only waiting builds can be saved", self.shows("YYEQ PhoneEQ", 4) and not any(
            n["kind"] == "CheckedTextView" and n["text"] == "YYEQ 5K" for n in self.wait(lambda s: s)))
        self.picture("flow-save")
        self.tap("YYEQ App Manager")
        self.tap("Save")
        self.expect("a chosen file is saved", self.shows("Verified APK saved."))
        files = self.e.shell("find", f"/data/media/{self.e.user}/Download", "-name", "*.apk").split("\n")
        self.expect("only that file is in Downloads", len([f for f in files if f.strip()]) == 1, files)
        self.tap_on_card("Save APK Files", "Choose")
        self.expect("a saved file is marked and its folder can be opened", self.shows("YYEQ PhoneEQ (saved)", 4) and self.shows("Open Folder", 1))
        self.tap("Cancel")
        self.tap_on_card("YYEQ PhoneEQ", "Install Update")
        self.wait(self.asking)
        self.tap("Update")
        self.expect("an update downloads and installs", self.shows("YYEQ PhoneEQ is installed.") and self.version(PHONE_EQ) == 2, self.version(PHONE_EQ))
        self.tap_on_card("Theme", "Dark")
        self.tap("Mono")
        self.expect("the theme changes", self.position("Theme") is not None and self.position("Mono") is not None)
        self.no_crash()

    def flow_all(self):
        """Update All, with App Manager's own download missing on purpose, and alerts for apps that are not installed."""
        self.open("updates")
        self.tap("Update All")
        self.wait(self.asking)
        self.start_during_install()
        self.expect("Update All shows its progress", self.shows("Updating 1 of 3", 4))
        self.picture("flow-update-all")
        self.tap("Cancel")
        self.expect("Cancel stops Update All", self.shows("Canceled. 0 of 3 apps updated.") and self.version(FIVE_K) == self.version(PHONE_EQ) == 1)
        self.tap("Update All")
        for app in (FIVE_K, PHONE_EQ):
            self.wait(self.asking)
            self.tap("Update")
            self.wait(lambda s: self.version(app) == 2)
        self.expect("Update All goes on after each app and names a failure", self.shows("2 of 3 apps updated. Couldn’t download YYEQ App Manager.", 20)
            and self.version(FIVE_K) == self.version(PHONE_EQ) == 2)
        self.expect("Update All leaves when one update is waiting", self.position("Update All") is None)
        self.picture("flow-update-all-done")
        self.open("new")
        self.tap_on_card("Apps for Alerts", "Choose")
        self.expect("apps that are not installed say so and start unchecked", self.shows("YYEQ 5K (not installed)", 4) and not any(
            n["kind"] == "CheckedTextView" and n["on"] for n in self.wait(lambda s: s)))
        self.picture("flow-alert-apps-new")
        self.tap("YYEQ 5K (not installed)")
        self.tap("Save")
        switch = next((n for n in self.wait(lambda s: any(self.names(n, "Update Alerts") and n["on"] for n in s), 4) if self.names(n, "Update Alerts")), None)
        self.expect("choosing an app turns alerts on for it", switch is not None and switch["on"] and self.shows("YYEQ 5K", 1) and not self.shows("Every installed app", 1))
        self.no_crash()

    def flow_shizuku(self):
        """The question a new listener gets, both answers, and that it is asked once."""
        question = "Install Updates with Shizuku?"
        switch = lambda: next((n for n in self.wait(lambda s: any(self.names(n, "Install with Shizuku") for n in s), 6)
            if self.names(n, "Install with Shizuku")), None)
        for number, (width, scale, theme) in enumerate([(411, 1.0, "dark"), (320, 2.0, "light"), (411, 1.0, "mono"), (411, 1.0, "mono-white")]):
            self.open("new", width, scale, theme, 820, answered=False)
            self.expect(f"a new listener is asked, {theme}", self.shows(question) and self.position("No Thanks") is not None
                and self.position("Get Shizuku") is not None)
            small = [n["text"] for n in self.wait(lambda s: s) if n["kind"] == "Button" and n["bottom"] - n["top"] < 47.5]
            self.expect(f"the answers are at least 48 dp tall, {theme}", not small, small)
            self.picture(f"flow-shizuku-{theme}")
        self.open("new", answered=False)
        self.shows(question)
        self.e.shell("am", "force-stop", MANAGER)
        self.launch()
        self.expect("an unanswered question comes back", self.shows(question))
        self.tap("No Thanks")
        self.expect("No Thanks leaves Shizuku off", switch() is not None and not switch()["on"])
        self.e.shell("am", "force-stop", MANAGER)
        self.start()
        self.expect("it is not asked again", not self.shows(question, 2))
        self.open("new", answered=False)
        self.shows(question)
        self.e.shell("input", "keyevent", "BACK")
        self.expect("Back closes it", switch() is not None and not switch()["on"] and not self.shows(question, 1))
        self.e.shell("am", "force-stop", MANAGER)
        self.launch()
        self.expect("and without an answer it comes back", self.shows(question))
        self.open("new", answered=False)
        self.tap("Get Shizuku")
        time.sleep(1)
        self.launch()
        self.expect("yes without the Shizuku app says what is missing", self.shows("Shizuku is not installed. Until then, Android installs your apps.")
            and switch()["on"])
        self.picture("flow-shizuku-missing")
        self.e.shell("am", "force-stop", MANAGER)
        self.start()
        self.expect("it is not asked again after Get Shizuku", not self.shows(question, 2))
        self.open("new", answered=False)
        self.shows(question)
        self.e.shell("input", "keyevent", "HOME")
        self.e.adb("install", self.f.apps[SHIZUKU, 1])
        self.launch()
        self.expect("the question closes once Shizuku is installed", switch() is not None and not self.shows(question, 1))
        self.open("new", answered=False)
        self.expect("someone who already has Shizuku never sees it", switch() is not None and not switch()["on"]
            and not self.shows(question, 2))
        self.e.shell("pm", "uninstall", SHIZUKU)
        self.e.adb("install", "-r", self.f.manager)
        self.e.shell("rm", "-f", f"{self.data}/shared_prefs/installs.xml")
        self.launch()
        self.expect("someone who updated App Manager is not asked", switch() is not None and not self.shows(question, 2))
        self.no_crash()

    def flow_alerts(self):
        """The question after a new app, both answers, and what the page says when Android blocks notifications."""
        question = "Get Update Alerts?"
        row = lambda: next((n for n in self.wait(lambda s: any(self.names(n, "Update Alerts") for n in s), 6) if self.names(n, "Update Alerts")), None)
        ask = ("pm", "revoke", "--user", self.e.user, MANAGER, "android.permission.POST_NOTIFICATIONS")
        unset = ("pm", "clear-permission-flags", "--user", self.e.user, MANAGER, "android.permission.POST_NOTIFICATIONS", "user-set", "user-fixed")

        def add(app, package):
            self.tap_on_card(app, "Install")
            self.wait(lambda s: any(n["package"] in SYSTEM_SCREENS and n["text"].lower() == "install" for n in s))
            self.tap("Install")
            self.wait(lambda s: self.version(package) == 2)
            self.expect(f"{app} installs", self.version(package) == 2)

        self.open("new")
        self.e.shell(*ask)
        self.e.shell(*unset)
        self.start()
        self.expect("nothing is asked before an install", not self.shows(question, 2))
        add("YYEQ 5K", FIVE_K)
        self.expect("a new app brings the question", self.shows(question, 5))
        self.picture("flow-alerts-question")
        self.e.shell("am", "force-stop", MANAGER)
        self.launch()
        self.expect("an unanswered question comes back", self.shows(question))
        self.tap("Turn On")
        self.expect("Android asks for permission", bool(self.wait(lambda s: any("permissioncontroller" in n["package"] for n in s), 6)))
        self.picture("flow-alerts-permission")
        refuse = next((n for n in self.wait(lambda s: s) if "permissioncontroller" in n["package"] and n["text"].lower().startswith("don")), None)
        self.expect("Android offers to refuse", refuse is not None)
        if refuse:
            self.e.shell("input", "tap", int(refuse["left"] + refuse["right"]), int(refuse["top"] + refuse["bottom"]))
        self.expect("the page says that Android blocks notifications", self.shows("Android blocks notifications", 6) and row()["on"])
        self.picture("flow-alerts-blocked")
        self.e.shell("pm", "grant", "--user", self.e.user, MANAGER, "android.permission.POST_NOTIFICATIONS")
        self.launch()
        self.expect("the note goes away once Android allows them", self.shows("Get a notification when a new build is ready.", 6) and row()["on"]
            and self.shows("Every installed app", 2))
        add("YYEQ PhoneEQ", PHONE_EQ)
        self.expect("someone with alerts is not asked again", not self.shows(question, 2))
        self.state = None  # Removes both apps and every saved choice.
        self.open("new", 320, 2.0, "light")
        add("YYEQ 5K", FIVE_K)
        self.e.shell("wm", "size", "640x1640")
        self.expect("both answers show with large text", self.shows(question, 6) and self.position("Turn On") is not None and self.position("No Thanks") is not None)
        self.picture("flow-alerts-large-text")
        self.tap("No Thanks")
        self.e.shell("wm", "size", f"640x{PAGE * 2}")
        self.expect("No Thanks leaves alerts off", row() is not None and not row()["on"])
        add("YYEQ PhoneEQ", PHONE_EQ)
        self.expect("it is not asked again", not self.shows(question, 2))
        self.no_crash()

    def no_crash(self):
        crash = self.e.adb("logcat", "-d", "-b", "crash", check=False)
        self.expect("no crash", MANAGER not in crash, crash[-600:])

    @staticmethod
    def asking(screen):
        return any(n["package"] in SYSTEM_SCREENS and n["text"].lower() == "update" for n in screen)

    def start_during_install(self):
        self.e.shell("am", "start", "-W", "--user", self.e.user, "-f", "0x14000000", "-n", f"{MANAGER}/com.yinyangeq.apkmanager.MainActivity")
        self.wait(lambda s: any("Installing" in n["text"] for n in s), 6)

    def tap_on_card(self, app, title):
        screen = self.wait(lambda s: any(self.names(n, title) and n["enabled"] for n in s), 8)
        name = next(n for n in screen if self.names(n, app))
        button = next(n for n in screen if self.names(n, title) and n["bottom"] > name["bottom"])
        self.e.shell("input", "tap", int(button["left"] + button["right"]), int(button["top"] + button["bottom"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--source", type=Path, default=HERE, help="apk-manager folder to draw")
    parser.add_argument("--out", type=Path, default=HERE / "build/screens")
    parser.add_argument("--pictures", action="store_true", help="skip the flows")
    parser.add_argument("--only", nargs="*", help="draw only these views")
    parser.add_argument("--flow", choices=FLOWS, help="run only this flow")
    parser.add_argument("--avd", default="yyeq_audit")
    parser.add_argument("--port", type=int, default=5582)
    args = parser.parse_args()
    out = args.out.resolve()
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    # Pictures and flows do not depend on each other, so each gets its own emulator.
    flows = []
    if not args.pictures and not args.flow and args.only is None:
        for number, name in enumerate(FLOWS, 1):
            flows.append(subprocess.Popen([sys.executable, __file__, "--source", args.source, "--out", out / f"flow-{name}", "--avd", args.avd,
                "--port", str(args.port + 2 * number), "--flow", name], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True))
    with tempfile.TemporaryDirectory() as temp, open(out / "emulator.log", "w") as log:
        emulator = Emulator(args.avd, args.port, log)
        try:
            with ThreadPoolExecutor(1) as pool:
                building = pool.submit(Fixtures, args.source.resolve(), Path(temp))
                emulator.boot()
                screens = Screens(emulator, building.result(), out)
            for name in [] if args.flow else args.only or VIEWS:
                screens.measure(name)
            if args.flow:
                getattr(screens, "flow_" + args.flow)()
        finally:
            emulator.close()
    screens.report.pop("installed", None)
    for name, flow in zip(FLOWS, flows):
        print(flow.communicate()[0], end="")
        if flow.returncode:
            screens.failures.append(f"flow {name}")
    if shutil.which("montage") and screens.report:
        subprocess.run(["montage", *[out / f"{name}.png" for name in screens.report], "-tile", "4x", "-geometry", "x1500+16+16",
            "-background", "#777", out / "overview.png"], check=False)
    (out / "report.json").write_text(json.dumps(screens.report, indent=1) + "\n")
    if screens.report:
        print(f"{'view':28}{'page':>6}{'settings':>10}{'install':>9}{'controls':>10}   (dp)")
    for name, row in screens.report.items():
        print(f"{name:28}{row['page']:>6}{str(row['settings']):>10}{str(row['firstInstall']):>9}{row['controls']:>10}")
    print("FAILED: " + ", ".join(screens.failures) if screens.failures else "PASS " + (f"flow {args.flow}" if args.flow else "all App Manager screens" + (" and flows" if flows else "")))
    sys.exit(bool(screens.failures))


if __name__ == "__main__":
    main()
