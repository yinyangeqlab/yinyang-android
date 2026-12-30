package com.yinyangeq.apkmanager;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.*;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private LinearLayout rows;
    private TextView status;
    private Button refresh;
    private Button updateAll;
    private Button saveFiles;
    private TextView saveNote;
    private TextView alertNote;
    private Switch updateAlerts;
    /** Published builds that can be installed or saved, from the list on the screen. */
    private final List<Updates.App> waiting = new ArrayList<>();
    private boolean showingAlertSettings;
    private long generation;
    private boolean checking;
    private boolean first = true;
    private boolean resumed;
    private String pending;
    private ArrayList<String> pendingBatchExport;
    private static final int SAVE_APKS = 25;
    static final String PUBLIC_TITLE = "YYEQ App Manager";
    private static final String[] APPEARANCES = {"System", "Dark", "Light", "Mono", "Mono on White"};
    // The same saved numbers as the other apps.
    private static final int SYSTEM = Rules.SYSTEM, DARK = Rules.DARK, LIGHT = 7, MONO = 8, MONO_WHITE = 9;
    // The website's page, panel, panel line, control line, text, second text and main button colors.
    private int ground, panel, line, edge, ink, muted, main, onMain;
    private boolean paper;
    private int appearance;
    private Button cancel;
    private Button theme;
    /** Large text or a narrow window puts side-by-side controls under each other. */
    private boolean stacked;
    private TextView amount;
    // Survives a rotation or theme change, so the new screen can still cancel the download.
    private static volatile Updates running;
    private String preparing;
    /** The rest of Update All. It outlives the screen, like the install it waits for. Main thread only. */
    private static Batch batch;

    private static final class Batch {
        final ArrayList<Updates.App> left;
        final int total;
        final List<String> problems = new ArrayList<>();
        int updated;

        Batch(List<Updates.App> apps) {
            left = new ArrayList<>(apps);
            total = apps.size();
        }
    }
    private Switch useShizuku;
    private static final int ASK_SHIZUKU = 26;
    private final Shizuku.OnRequestPermissionResultListener shizukuAnswer = (request, result) -> {
        if (request == ASK_SHIZUKU) runOnUiThread(() -> setShizuku(result == PackageManager.PERMISSION_GRANTED,
            Rules.shellNeeds(Rules.Shell.NOT_ALLOWED)));
    };
    private final Shizuku.OnBinderReceivedListener shizukuStarted = () -> runOnUiThread(this::continueShizuku);
    private AlertDialog question;

    private void readAppearance() {
        SharedPreferences saved = getSharedPreferences("appearance", MODE_PRIVATE);
        if (!saved.contains("theme"))
            try {
                PackageInfo app = getPackageManager().getPackageInfo(getPackageName(), 0);
                saved.edit().putInt("theme", Rules.firstTheme(app.firstInstallTime, app.lastUpdateTime)).apply();
            } catch (PackageManager.NameNotFoundException ignored) {}
        appearance = Rules.theme(saved.getInt("theme", SYSTEM));
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        int shown = appearance == SYSTEM ? night ? DARK : LIGHT : appearance;
        int[] colors = shown == MONO
            ? new int[]{0xff000000, 0xff000000, 0xff8c8c8c, 0xffffffff, 0xffffffff, 0xffe0e0e0, 0xffffffff, 0xff000000}
            : shown == MONO_WHITE
            ? new int[]{0xffffffff, 0xffffffff, 0xff6b6b6b, 0xff000000, 0xff000000, 0xff262626, 0xff000000, 0xffffffff}
            : shown == LIGHT
            ? new int[]{0xfff3f5f8, 0xfffafbfc, 0xffd8dadf, 0xffbcc0c6, 0xff131722, 0xff4a5262, 0xff3e4859, 0xffffffff}
            : new int[]{0xff090b10, 0xff17181d, 0xff24262a, 0xff3a3c40, 0xfff1f3f7, 0xffa8afbd, 0xffd9dee8, 0xff12161e};
        ground = colors[0]; panel = colors[1]; line = colors[2]; edge = colors[3];
        ink = colors[4]; muted = colors[5]; main = colors[6]; onMain = colors[7];
        paper = shown == LIGHT || shown == MONO_WHITE;
    }

    private void chooseAppearance() {
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Theme")
            .setSingleChoiceItems(APPEARANCES, appearance - SYSTEM, (dialog, choice) -> {
                getSharedPreferences("appearance", MODE_PRIVATE).edit().putInt("theme", choice + SYSTEM).apply();
                dialog.dismiss();
                if (choice + SYSTEM != appearance) recreate();
            })
            .setNegativeButton("Cancel", null).show();
    }

    private int dialogTheme() {
        return paper ? android.R.style.Theme_Material_Light_Dialog_Alert
            : android.R.style.Theme_Material_Dialog_Alert;
    }

    /** A solid button for the main action. Every other action is a quiet outlined button. */
    private Button button(String text, boolean primary, Runnable action) {
        Button button = new Button(this, null, 0);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setClickable(true);
        button.setMinHeight(dp(48));
        button.setPadding(dp(16), dp(10), dp(16), dp(10));
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
            new int[]{muted, primary ? onMain : ink}));
        StateListDrawable shape = new StateListDrawable();
        shape.addState(new int[]{-android.R.attr.state_enabled}, box(Color.TRANSPARENT, line, 1, 10));
        shape.addState(new int[]{android.R.attr.state_focused}, box(primary ? main : panel, primary ? muted : ink, 3, 10));
        shape.addState(new int[]{}, box(primary ? main : Color.TRANSPARENT, primary ? main : edge, 1, 10));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33808080), shape, null));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private GradientDrawable box(int fill, int stroke, int width, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(width), stroke);
        return shape;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(panel, line, 1, 16));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        return card;
    }

    private static LinearLayout.LayoutParams below(int margin) {
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(-1, -2);
        place.topMargin = margin;
        return place;
    }

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            pending=saved.getString("permission_build");
            pendingBatchExport=saved.getStringArrayList("export_batch");
        }
        Shizuku.addRequestPermissionResultListener(shizukuAnswer);
        Shizuku.addBinderReceivedListener(shizukuStarted);
        readAppearance();
        getWindow().setStatusBarColor(ground);
        getWindow().setNavigationBarColor(ground);
        getWindow().getDecorView().setSystemUiVisibility(paper
            ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(ground);
        screen.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        // Wide windows keep a readable column in the middle.
        FrameLayout centered = new FrameLayout(this);
        scroll.addView(centered);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(12), dp(16), dp(24));
        int available = getResources().getDisplayMetrics().widthPixels;
        centered.addView(page, new FrameLayout.LayoutParams(Math.min(available, dp(640)), -2, Gravity.CENTER_HORIZONTAL));
        setContentView(screen);
        Configuration window = getResources().getConfiguration();
        stacked = window.fontScale >= 1.3f || window.screenWidthDp < 360;
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.brand_header);
        if (appearance >= MONO) {
            ColorMatrix gray = new ColorMatrix();
            gray.setSaturation(0);
            logo.setColorFilter(new ColorMatrixColorFilter(gray));
        }
        header.addView(logo, dp(40), dp(40));
        String title = UpdateChannel.PRIVATE ? getApplicationInfo().loadLabel(getPackageManager()).toString() : PUBLIC_TITLE;
        TextView brand = label(title, 24, ink, true);
        brand.setAccessibilityHeading(true);
        brand.setPaddingRelative(dp(12), 0, 0, 0);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(header);
        status = label("Reading available builds…", 15, muted, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        amount = label("", 14, muted, false);
        amount.setVisibility(View.GONE);
        LinearLayout progress = new LinearLayout(this);
        progress.setOrientation(LinearLayout.VERTICAL);
        progress.addView(status);
        progress.addView(amount);
        // Cancel takes the place of Check Again while something can be canceled.
        refresh = button("Check Again", false, () -> check(true));
        refresh.setContentDescription("Check for updates again");
        cancel = button("Cancel", false, this::cancelTask);
        FrameLayout action = new FrameLayout(this);
        action.addView(refresh);
        action.addView(cancel);
        showCancel(running != null);
        page.addView(beside(progress, action), below(dp(12)));
        if (!UpdateChannel.PRIVATE) {
            updateAll = button("Update All", true, this::updateAll);
            updateAll.setVisibility(View.GONE);
            page.addView(updateAll, below(dp(12)));
        }
        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        page.addView(rows);
        TextView settings = label("Settings", 18, ink, true);
        settings.setAccessibilityHeading(true);
        page.addView(settings, below(dp(24)));
        LinearLayout group = card();
        group.setPadding(0, dp(4), 0, dp(4));
        addAlertControls(group);
        addDivider(group);
        addShizukuControl(group);
        addDivider(group);
        if (!UpdateChannel.PRIVATE) {
            saveFiles = button("Choose", false, this::chooseFiles);
            saveNote = new TextView(this);
            group.addView(setting(saveNote, "Save APK Files", saveFiles));
            showWaiting(false);
            addDivider(group);
        }
        theme = button(APPEARANCES[appearance - SYSTEM], false, this::chooseAppearance);
        TextView look = new TextView(this);
        look.setText("Theme");
        group.addView(setting(look, "Theme", theme));
        page.addView(group, below(dp(8)));
        addBuildLabel(page);
        if (!UpdateChannel.PRIVATE)
            page.addView(label(
                "App Manager checks every APK it downloads: its checksum, app ID, build number and Yin Yang EQ Lab signature.\n\n"
                    + "If you download an APK directly from GitHub instead, App Manager doesn’t check it. "
                    + "You need to verify that it’s authentic yourself.\n\n"
                    + "Android asks before the first install and can skip the question for later updates. "
                    + "Canceling keeps the installed app.",
                14, muted, false));
        Checks.schedule(this);
        offerShizuku();
    }

    private void addBuildLabel(LinearLayout screen) {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            screen.addView(label(PUBLIC_TITLE + " v" + info.versionName + " · Build " + info.getLongVersionCode(), 14, muted, false), below(dp(16)));
        } catch (PackageManager.NameNotFoundException ignored) {}
    }

    /** A title with a quieter line under it, for one row in Settings. */
    private CharSequence titled(String title, String detail) {
        if (detail.isEmpty()) return title;
        SpannableString text = new SpannableString(title + "\n" + detail);
        int start = title.length() + 1;
        text.setSpan(new RelativeSizeSpan(14f / 16), start, text.length(), 0);
        text.setSpan(new ForegroundColorSpan(muted), start, text.length(), 0);
        return text;
    }

    private void settingLook(TextView row) {
        row.setTextSize(16);
        row.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}}, new int[]{muted, ink}));
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        row.setMinHeight(dp(56));
        row.setLineSpacing(dp(2), 1);
        row.setPadding(dp(16), dp(8), dp(16), dp(8));
        StateListDrawable shape = new StateListDrawable();
        shape.addState(new int[]{android.R.attr.state_focused}, box(Color.TRANSPARENT, ink, 3, 10));
        shape.addState(new int[]{}, box(Color.TRANSPARENT, Color.TRANSPARENT, 0, 10));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33808080), shape, box(Color.WHITE, 0, 0, 10)));
    }

    /** A Settings row that opens a choice. Its button sits where the other rows have their switch. */
    private LinearLayout setting(TextView text, String title, Button action) {
        text.setTextSize(16);
        text.setTextColor(ink);
        text.setLineSpacing(dp(2), 1);
        action.setContentDescription(title + ", " + action.getText());
        LinearLayout row = beside(text, action);
        row.setPadding(dp(16), dp(8), dp(16), dp(8));
        return row;
    }

    private Switch settingSwitch() {
        Switch setting = new Switch(this);
        settingLook(setting);
        setting.setSwitchPadding(dp(16));
        ColorStateList knob = new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{main, muted});
        setting.setThumbTintList(knob);
        setting.setTrackTintList(knob);
        return setting;
    }

    private void addDivider(LinearLayout group) {
        View divider = new View(this);
        divider.setBackgroundColor(line);
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        place.setMargins(dp(16), 0, dp(16), 0);
        group.addView(divider, place);
    }

    /** Text with its action at the end of the same line, or below it when there is no room. */
    private LinearLayout beside(View text, View action) {
        LinearLayout row = new LinearLayout(this);
        if (stacked) {
            row.setOrientation(LinearLayout.VERTICAL);
            row.addView(text);
            row.addView(action, below(dp(8)));
            return row;
        }
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams end = new LinearLayout.LayoutParams(-2, -2);
        end.setMarginStart(dp(12));
        row.addView(action, end);
        return row;
    }

    private void showCancel(boolean shown) {
        cancel.setVisibility(shown ? View.VISIBLE : View.GONE);
        refresh.setVisibility(shown ? View.GONE : View.VISIBLE);
    }

    private void addShizukuControl(LinearLayout group) {
        useShizuku = settingSwitch();
        useShizuku.setOnClickListener(v -> {
            if (!useShizuku.isChecked()) {
                setShizuku(false, null);
                return;
            }
            Rules.Shell state = Installs.shizuku(this);
            if (state == Rules.Shell.NOT_ALLOWED) {
                useShizuku.setChecked(false);
                Shizuku.requestPermission(ASK_SHIZUKU);
            } else setShizuku(state == Rules.Shell.READY, Rules.shellNeeds(state));
        });
        showShizuku();
        group.addView(useShizuku);
    }

    /** Asked once, on a new install. */
    private void offerShizuku() {
        if (UpdateChannel.PRIVATE) return;
        try {
            PackageInfo app = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (!Rules.offersShizuku(app.firstInstallTime, app.lastUpdateTime, Installs.answeredShizuku(this))) return;
        } catch (PackageManager.NameNotFoundException gone) {
            return;
        }
        ask("Install Updates with Shizuku?", Rules.SHIZUKU_OFFER, Rules.shizukuAccept(Installs.shizuku(this)),
            this::acceptShizuku, () -> setShizuku(false, null));
    }

    /** Asked once, after a new app is installed, unless the listener already chose something under Update Alerts. */
    private void offerAlerts() {
        if (UpdateChannel.PRIVATE || isDestroyed() || question != null && question.isShowing() || !Checks.shouldOffer(this)) return;
        ask("Get Update Alerts?", Rules.ALERTS_OFFER, "Turn On", () -> saveAlerts(true, null), () -> saveAlerts(false, null));
    }

    /** One question with two equal answers. Closing it any other way counts as no. */
    private void ask(String title, String text, String accept, Runnable yes, Runnable no) {
        question = new AlertDialog.Builder(this, dialogTheme())
            .setTitle(title)
            .setView(answers(text, accept, yes, no))
            .setOnCancelListener(dialog -> no.run())
            .create();
        question.getWindow().setBackgroundDrawable(new InsetDrawable(box(panel, edge, 1, 16), dp(16)));
        question.show();
    }

    /** The text scrolls when it does not fit, so both answers stay in view. */
    private View answers(String text, String accept, Runnable yes, Runnable no) {
        ScrollView scroll = new ScrollView(this);
        TextView reason = label(text, 15, ink, false);
        reason.setPadding(dp(24), dp(12), dp(24), dp(12));
        scroll.addView(reason);
        Button refuse = button("No Thanks", false, () -> {
            question.dismiss();
            no.run();
        });
        Button agree = button(accept, false, () -> {
            question.dismiss();
            yes.run();
        });
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(24), dp(8), dp(24), dp(20));
        if (stacked) {
            row.setOrientation(LinearLayout.VERTICAL);
            row.addView(agree, below(0));
            row.addView(refuse, below(dp(8)));
        } else {
            row.addView(refuse, new LinearLayout.LayoutParams(0, -1, 1));
            LinearLayout.LayoutParams end = new LinearLayout.LayoutParams(0, -1, 1);
            end.setMarginStart(dp(12));
            row.addView(agree, end);
        }
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        all.addView(row);
        return all;
    }

    private void acceptShizuku() {
        Installs.setUpShizuku(this);
        Rules.Shell state = Installs.shizuku(this);
        if (state == Rules.Shell.READY || state == Rules.Shell.NOT_ALLOWED) {
            continueShizuku();
            return;
        }
        Intent open = state == Rules.Shell.STOPPED ? getPackageManager().getLaunchIntentForPackage(Installs.SHIZUKU) : null;
        if (open == null) open = new Intent(Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=" + Installs.SHIZUKU));
        try {
            startActivity(open);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, Rules.shellNeeds(state), Toast.LENGTH_LONG).show();
        }
        showShizuku();
    }

    /** Asks for access once Shizuku runs, after a listener chose it in the first question. */
    private void continueShizuku() {
        if (isDestroyed() || !resumed) return;
        if (Installs.settingUpShizuku(this)) {
            Rules.Shell state = Installs.shizuku(this);
            if (state == Rules.Shell.READY) Installs.useShizuku(this, true);
            else if (state == Rules.Shell.NOT_ALLOWED) {
                Installs.useShizuku(this, true);
                Shizuku.requestPermission(ASK_SHIZUKU);
            }
        }
        showShizuku();
    }

    private void showShizuku() {
        boolean on = Installs.wantsShizuku(this);
        useShizuku.setChecked(on);
        useShizuku.setText(titled("Install with Shizuku", Rules.shellNote(on ? Installs.shizuku(this) : null)));
    }

    private void setShizuku(boolean on, String problem) {
        if (isDestroyed()) return;
        Installs.useShizuku(this, on);
        showShizuku();
        if (!on && problem != null) Toast.makeText(this, problem, Toast.LENGTH_LONG).show();
    }

    private void addAlertControls(LinearLayout group) {
        updateAlerts = settingSwitch();
        updateAlerts.setOnCheckedChangeListener((button, enabled) -> {
            if (showingAlertSettings) return;
            Set<String> selected = Checks.selectedApps(this);
            saveAlerts(enabled, enabled && selected != null && selected.isEmpty() ? null : selected);
        });
        group.addView(updateAlerts);
        if (!UpdateChannel.PRIVATE) {
            alertNote = new TextView(this);
            group.addView(setting(alertNote, "Apps for Alerts", button("Choose", false, this::chooseAlertApps)));
        }
        showAlertSetting();
    }

    private void showAlertSetting() {
        boolean on = Checks.alertsEnabled(this);
        showingAlertSettings = true;
        updateAlerts.setChecked(on);
        updateAlerts.setText(titled("Update Alerts", Rules.alertNote(on,
            getSystemService(NotificationManager.class).areNotificationsEnabled())));
        showingAlertSettings = false;
        if (alertNote == null) return;
        Set<String> selected = Checks.selectedApps(this);
        List<String> names = new ArrayList<>();
        if (selected != null) try {
            for (Updates.App app : new Updates(this).apps.values())
                if (selected.contains(app.id)) names.add(app.label);
        } catch (Exception unreadable) {
            names.clear();
        }
        alertNote.setText(titled("Apps for Alerts", !names.isEmpty() ? String.join(", ", names)
            : on ? "Every installed app" : "Choose which apps you hear about."));
    }

    private void saveAlerts(boolean enabled, Set<String> apps) {
        Checks.setAlerts(this, enabled, apps);
        showAlertSetting();
        if (enabled && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        showAlertSetting();
    }

    private boolean installed(String id) {
        try {
            getPackageManager().getPackageInfo(id, 0);
            return true;
        } catch (PackageManager.NameNotFoundException absent) {
            return false;
        }
    }

    private void chooseAlertApps() {
        List<Updates.App> apps;
        try {
            apps = new ArrayList<>(new Updates(this).apps.values());
        } catch (Exception e) {
            status.setText("Could not open update alert settings.");
            return;
        }
        Set<String> saved = Checks.selectedApps(this);
        Set<String> choices = new HashSet<>(), installed = new HashSet<>();
        CharSequence[] labels = new CharSequence[apps.size()];
        boolean[] checked = new boolean[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            Updates.App app = apps.get(i);
            boolean here = installed(app.id);
            if (here) installed.add(app.id);
            labels[i] = here ? app.label : app.label + " (not installed)";
            checked[i] = saved == null ? here && Checks.alertsEnabled(this) : saved.contains(app.id);
            if (checked[i]) choices.add(app.id);
        }
        new AlertDialog.Builder(this, dialogTheme())
            .setTitle("Apps for Alerts")
            .setMultiChoiceItems(labels, checked, (dialog, index, enabled) -> {
                String id = apps.get(index).id;
                if (enabled) choices.add(id);
                else choices.remove(id);
            })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", (dialog, button) ->
                // Exactly the installed apps means every installed app, so one installed later is included.
                saveAlerts(!choices.isEmpty(), choices.equals(installed) ? null : choices))
            .show();
    }
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        // After a rotation, the new screen opens the installer once the download that is still running is verified.
        out.putString("permission_build",pending==null && isChangingConfigurations()?preparing:pending);
        out.putStringArrayList("export_batch", pendingBatchExport);
    }
    protected void onResume() {
        super.onResume();
        resumed=true;
        continueShizuku();
        showAlertSetting();
        offerAlerts();
        Installs.show(this);
        if (Installs.current() != null) {
            showInstalling(Installs.current(), Installs.cancelable());
            // Android can rebuild this screen during an install.
            long sequence=generation;
            if(rows.getChildCount()==0)Updates.worker.execute(()->showLast(sequence));
            return;
        }
        long last=getPreferences(MODE_PRIVATE).getLong("checked",0);
        check(UpdateChannel.PRIVATE || first || System.currentTimeMillis()-last>60000);
        first=false;
    }
    protected void onPause() {
        resumed=false;
        Installs.hide(this);
        if(UpdateChannel.PRIVATE) {
            generation++;
            checking=false;
            rows.removeAllViews();
        }
        super.onPause();
    }
    private void setBusy(boolean busy) {
        checking=busy;
        refresh.setEnabled(!busy);
        if (busy) {
            // The list keeps its place, so Settings does not move while something runs.
            freeze(rows);
            if (updateAll != null) updateAll.setEnabled(false);
            showWaiting(false);
        } else {
            running = null;
            preparing = null;
            showCancel(false);
            amount.setVisibility(View.GONE);
            theme.setEnabled(true);
        }
    }

    private static void freeze(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof ViewGroup) freeze((ViewGroup) child);
            else if (child instanceof Button) child.setEnabled(false);
        }
    }

    /** Announces a step once. */
    private void step(String text) {
        amount.setVisibility(View.GONE);
        if (!text.contentEquals(status.getText())) status.setText(text);
    }

    /** Shows download progress for one task and lets the listener stop it. */
    private Updates downloader(long sequence) throws Exception {
        Updates[] self = new Updates[1];
        self[0] = new Updates(this, new Updates.Progress() {
            private void post(Runnable change) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && sequence == generation && running == self[0]) change.run();
                });
            }
            @Override public void show(String text) { post(() -> step(text)); }
            @Override public void amount(String text) {
                post(() -> {
                    amount.setText(text);
                    amount.setVisibility(View.VISIBLE);
                });
            }
        });
        runOnUiThread(() -> {
            if (isDestroyed() || sequence != generation) return;
            running = self[0];
            cancel.setEnabled(true);
            showCancel(true);
            // A theme change rebuilds the screen.
            theme.setEnabled(false);
        });
        return self[0];
    }

    private void cancelTask() {
        if (Installs.current() != null) {
            // Android reports a canceled install. If it is already gone, say so here.
            if (!Installs.cancel(this)) finishInstall("The install has already finished or stopped. Check for updates.", Rules.Step.STOPPED);
        } else cancelDownload();
    }

    private void cancelDownload() {
        Updates task = running;
        if (task == null) return;
        cancel.setEnabled(false);
        step("Canceling…");
        running = null;
        preparing = pending = null;
        task.cancel();
    }
    private void check(boolean online) {
        if(checking)return;
        long sequence=++generation;
        setBusy(true);
        boolean empty=rows.getChildCount()==0;
        status.setText(running==null?"Checking for updates…":"Finishing the download…");
        Updates.worker.execute(()->{
            if(empty && online)showLast(sequence);
            try {
                Updates u=new Updates(this);
                String summary=UpdateChannel.CAPTION;
                boolean reached=online;
                try {u.load(UpdateChannel.PRIVATE || online);}
                catch(Exception offline) {
                    if(UpdateChannel.PRIVATE)throw offline;
                    u=new Updates(this);u.load(false);summary=UpdateChannel.OFFLINE;reached=false;
                }
                Updates ready=u;
                if(reached)Checks.notifyReady(this,u,false);
                String note=reached || !online ? updateCount(u) : summary;
                boolean fresh=reached;
                runOnUiThread(()->{
                    if(isDestroyed() || sequence!=generation)return;
                    setBusy(false);status.setText(note);display(ready,true);
                    // A failed check is tried again the next time the app opens.
                    if(fresh)getPreferences(MODE_PRIVATE).edit().putLong("checked",System.currentTimeMillis()).apply();
                    if(pending!=null && resumed)resumeInstall(ready);
                    else if(pending==null && batch!=null){batch=null;display(ready,true);}
                });
            }catch(Exception e){runOnUiThread(()->{
                if(isDestroyed() || sequence!=generation)return;
                pending=null;batch=null;setBusy(false);rows.removeAllViews();
                if(updateAll!=null)updateAll.setVisibility(View.GONE);
                status.setText(UpdateChannel.OFFLINE);
            });}
        });
    }
    /** Shows the last checked list while a check or an install runs, so the page does not jump when it finishes. Runs on the worker. */
    private void showLast(long sequence) {
        if(UpdateChannel.PRIVATE)return;
        try {
            Updates last=new Updates(this);
            last.load(false);
            boolean published=false;
            for(Updates.App a:last.apps.values())published|=a.hash!=null;
            if(!published)return;
            runOnUiThread(()->{
                if(!isDestroyed() && sequence==generation && checking && rows.getChildCount()==0)display(last,false);
            });
        }catch(Exception unreadable){
            // The check or install shows its own result.
        }
    }

    private static String updateCount(Updates u) {
        int waiting=0,troubled=0;
        for(Updates.App a:u.apps.values()) {
            if(a.troubled)troubled++;
            if(a.hash==null)return UpdateChannel.CAPTION;
            if(a.installed!=null && a.wanted() && a.problem==null)waiting++;
        }
        return Rules.summary(waiting,troubled);
    }

    private void prepare(Updates.App selected) {
        long sequence=++generation;
        setBusy(true);
        preparing=selected.hash;
        status.setText((selected.ready?"Verifying ":"Downloading ")+selected.label+"…");
        Updates.worker.execute(()->{
            String problem="Couldn’t download "+selected.label+". Check your connection and try again.";
            try {
                Updates u=downloader(sequence);
                u.load(UpdateChannel.PRIVATE || !selected.ready);
                Updates.App current=u.apps.get(selected.id);
                if(current==null || !selected.hash.equals(current.hash) || !current.wanted() || current.problem!=null) {
                    problem="A different build of "+selected.label+" is available now. Check the version and try again.";
                    throw new java.io.IOException();
                }
                if(u.canceled())throw new Updates.Canceled();
                if(!current.ready){
                    if (UpdateChannel.PRIVATE) u.download(current);
                    else u.stageVerified(current);
                    current.ready=true;
                }
                runOnUiThread(()->{
                    if(isDestroyed() || sequence!=generation)return;
                    // Cancel and this step both run on the main thread, so a tap cannot come between them.
                    Rules.Next next=Rules.afterVerifying(u.canceled(),resumed);
                    if(next==Rules.Next.STOP){
                        settle(sequence,"Canceled. "+current.label+" was not installed.",Rules.Step.CANCELED);
                        return;
                    }
                    setBusy(false);display(u,true);
                    status.setText(next==Rules.Next.INSTALL?"Verified "+current.label:current.label+" is downloaded and verified. Tap Install to continue.");
                    if(next==Rules.Next.INSTALL)install(current);
                    // Update All goes on when the listener comes back.
                    else if(batch!=null)pending=current.hash;
                });
            }catch(Updates.Canceled stopped){
                settle(sequence,"Download canceled. Nothing was changed.",Rules.Step.CANCELED);
            }catch(Updates.Rejected different){
                settle(sequence,selected.label+" was not installed. The download did not match the release’s checksum, app ID, build number or signature.",Rules.Step.FAILED);
            }catch(Exception error){
                settle(sequence,problem,Rules.Step.FAILED);
            }
        });
    }

    /** Puts the last known list back after a failed or canceled download, so it can be tried again. Runs on the worker. */
    private void showSaved(long sequence, String message) {
        Updates known=null;
        if(!UpdateChannel.PRIVATE)try {
            known=new Updates(this);
            known.load(false);
        }catch(Exception unreadable){known=null;}
        Updates list=known;
        runOnUiThread(()->{
            if(isDestroyed() || sequence!=generation)return;
            setBusy(false);
            if(list!=null)display(list,true);
            status.setText(message);
        });
    }
    private void display(Updates u, boolean interactive) {
        rows.removeAllViews();
        waiting.clear();
        List<Updates.App> apps = new ArrayList<>(u.apps.values());
        // Waiting updates come first. App Manager itself comes last when it needs nothing.
        if (!UpdateChannel.PRIVATE)
            Collections.sort(apps, (a, b) -> Integer.compare(place(a), place(b)));
        int updates = updates(apps).size();
        if (updateAll != null) {
            updateAll.setVisibility(updates > 1 || batch != null ? View.VISIBLE : View.GONE);
            updateAll.setText(batch == null ? "Update All" : "Updating " + (batch.total - batch.left.size()) + " of " + batch.total);
            updateAll.setEnabled(interactive && batch == null);
        }
        boolean mainAction = updateAll == null || updateAll.getVisibility() == View.GONE;
        for (Updates.App a : apps) {
            if (UpdateChannel.PRIVATE && a.id.equals(getPackageName()) && !a.wanted() && a.problem == null)
                continue;
            LinearLayout about = new LinearLayout(this);
            about.setOrientation(LinearLayout.VERTICAL);
            TextView name = label(a.label, 18, ink, true);
            name.setAccessibilityHeading(true);
            about.addView(name);
            String launcherLabel = a.installedLauncherLabel == null ? a.launcherLabel : a.installedLauncherLabel;
            if (!UpdateChannel.PRIVATE && !launcherLabel.isEmpty() && !launcherLabel.equals(a.label))
                about.addView(label("App name on this phone: " + launcherLabel, 14, muted, false));
            about.addView(
                label(a.installed == null ? "Not installed" : "Installed: " + a.installed, 14, muted, false));
            boolean offered = a.wanted() && a.problem == null;
            Uri saved = !UpdateChannel.PRIVATE && offered ? Downloads.savedFile(this, a) : null;
            String text = a.problem != null ? a.problem
                : a.current                 ? "Up to date"
                : a.hash == null            ? "Waiting for a published build"
                                 : (a.patched ? "Patched and verified: " : a.ready || saved != null ? "Downloaded and verified: " : "Available: ")
                                    + Updates.displayVersion(a.version, a.code);
            about.addView(label(text, 14, ink, true));
            Button launch = null;
            if (!UpdateChannel.PRIVATE && a.launchable && !getPackageName().equals(a.id)) {
                launch = button("Open App", false, () -> launchInstalled(a));
                launch.setContentDescription("Open App, " + a.label);
                launch.setEnabled(interactive);
            }
            LinearLayout card = card();
            rows.addView(card, below(dp(12)));
            if (!offered) {
                card.addView(launch == null ? about : beside(about, launch));
                continue;
            }
            waiting.add(a);
            card.addView(about);
            Button install = button(UpdateChannel.PRIVATE
                ? (!a.ready ? "Download and Install" : a.installed == null ? "Install" : "Install Update")
                : a.installed == null ? "Install" : "Install Update", mainAction, () -> {
                batch = null;
                prepare(a);
            });
            mainAction = false;
            install.setEnabled(interactive);
            install.setContentDescription(install.getText() + ", " + a.label);
            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            actions.addView(install, stacked ? below(0) : new LinearLayout.LayoutParams(0, -1, 1));
            if (launch != null) {
                LinearLayout.LayoutParams next = stacked ? below(dp(8)) : new LinearLayout.LayoutParams(0, -1, 1);
                if (!stacked) next.setMarginStart(dp(8));
                actions.addView(launch, next);
            }
            card.addView(actions, below(dp(10)));
        }
        showWaiting(interactive);
    }

    private static boolean hasUpdate(Updates.App app) {
        return app.installed != null && app.wanted() && app.problem == null;
    }

    private static List<Updates.App> updates(List<Updates.App> apps) {
        List<Updates.App> found = new ArrayList<>();
        for (Updates.App app : apps)
            if (hasUpdate(app)) found.add(app);
        return found;
    }

    private int place(Updates.App app) {
        return Rules.place(hasUpdate(app), app.id.equals(getPackageName()));
    }

    /** Installs every waiting update in the order of the list. App Manager is last, because updating it closes it. */
    private void updateAll() {
        batch = new Batch(updates(waiting));
        prepare(batch.left.remove(0));
    }

    /** One install ended. Update All goes on with the next app, unless this one was stopped. */
    private void settle(long sequence, String message, Rules.Step step) {
        runOnUiThread(() -> {
            if (isDestroyed() || sequence != generation) return;
            Batch all = batch;
            if (all == null) {
                Updates.worker.execute(() -> showSaved(sequence, message));
                return;
            }
            if (step == Rules.Step.DONE) all.updated++;
            else if (step != Rules.Step.CANCELED) all.problems.add(message);
            if (step == Rules.Step.DONE || step == Rules.Step.FAILED) {
                if (!all.left.isEmpty()) {
                    Updates.App next = all.left.remove(0);
                    Updates.worker.execute(() -> showNext(sequence, next));
                    return;
                }
            }
            batch = null;
            String result = Rules.batchResult(all.updated, all.total, step == Rules.Step.CANCELED, all.problems);
            Updates.worker.execute(() -> showSaved(sequence, result));
        });
    }

    /** Shows what the last install changed, then starts the next one. Runs on the worker. */
    private void showNext(long sequence, Updates.App next) {
        Updates known = null;
        try {
            known = new Updates(this);
            known.load(false);
        } catch (Exception unreadable) {
            known = null;
        }
        Updates list = known;
        runOnUiThread(() -> {
            if (isDestroyed() || sequence != generation) return;
            if (list != null) display(list, false);
            prepare(next);
        });
    }

    /** Saving a file is for later or for another phone, so it is one row in Settings instead of a button on every card. */
    private void showWaiting(boolean interactive) {
        if (saveFiles == null) return;
        saveFiles.setEnabled(interactive && !waiting.isEmpty());
        saveNote.setText(titled("Save APK Files", waiting.isEmpty()
            ? "No new builds to save." : "Keep verified installers in Downloads."));
    }

    private void chooseFiles() {
        List<Updates.App> apps = new ArrayList<>(waiting);
        CharSequence[] labels = new CharSequence[apps.size()];
        boolean[] checked = new boolean[apps.size()];
        Updates.App stored = null;
        Uri place = null;
        for (int i = 0; i < apps.size(); i++) {
            Updates.App app = apps.get(i);
            Uri saved = Downloads.savedFile(this, app);
            labels[i] = saved == null ? app.label : app.label + " (saved)";
            checked[i] = saved == null;
            if (saved != null) {
                stored = app;
                place = saved;
            }
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this, dialogTheme()).setTitle("Save APK Files")
            .setMultiChoiceItems(labels, checked, (view, index, on) -> checked[index] = on)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", (view, button) -> {
                ArrayList<String> hashes = new ArrayList<>();
                for (int i = 0; i < checked.length; i++)
                    if (checked[i]) hashes.add(apps.get(i).hash);
                if (!hashes.isEmpty()) saveFiles(hashes);
            });
        if (stored != null) {
            Updates.App app = stored;
            Uri saved = place;
            dialog.setNeutralButton("Open Folder", (view, button) -> openFolder(app, saved));
        }
        dialog.show();
    }

    private void openFolder(Updates.App app, Uri saved) {
        try {
            Downloads.openFolder(this, app, saved);
        } catch (ActivityNotFoundException | SecurityException e) {
            status.setText("Android could not open the Downloads folder.");
        }
    }

    private void launchInstalled(Updates.App app) {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(app.id);
            if (launch == null) throw new ActivityNotFoundException();
            startActivity(launch);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, "Android could not launch " + app.label + ".", Toast.LENGTH_LONG).show();
            check(false);
        }
    }

    private void saveFiles(ArrayList<String> hashes) {
        if (Build.VERSION.SDK_INT >= 29) {
            saveDownloads(hashes, null);
            return;
        }
        try {
            pendingBatchExport = hashes;
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), SAVE_APKS);
        } catch (ActivityNotFoundException | SecurityException e) {
            pendingBatchExport = null;
            status.setText("Android Files could not open a folder picker.");
        }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (UpdateChannel.PRIVATE) return;
        if (request == SAVE_APKS) {
            ArrayList<String> hashes = pendingBatchExport;
            pendingBatchExport = null;
            if (hashes != null && result == RESULT_OK && data != null && data.getData() != null)
                saveDownloads(hashes, data.getData());
        }
    }
    private void saveDownloads(List<String> hashes, Uri folder) {
        long sequence = ++generation;
        setBusy(true);
        status.setText("Downloading and verifying…");
        Updates.worker.execute(() -> {
            try {
                Updates updates = downloader(sequence);
                updates.load(false);
                int saved = 0;
                boolean stop = false;
                for (Updates.App app : updates.apps.values()) {
                    if (!hashes.contains(app.hash) || !app.wanted() || app.problem != null) continue;
                    try {
                        if (Downloads.savedFile(this, app) == null)
                            Downloads.save(this, updates, app, folder);
                        saved++;
                    } catch (Updates.Canceled stopped) {
                        stop = true;
                        break;
                    } catch (Exception ignored) {
                        // A failed download remains available for retry.
                    }
                }
                String result = stop ? "Download canceled." + (saved > 0 ? " Saved " + saved + " of " + hashes.size() + " files." : " Nothing was saved.")
                    : downloadResult(saved, hashes.size());
                runOnUiThread(() -> {
                    if (isDestroyed() || sequence != generation) return;
                    setBusy(false);
                    display(updates, true);
                    status.setText(result);
                });
            } catch (Exception e) {
                showSaved(sequence, "No files were saved. Check your connection and try again.");
            }
        });
    }

    private static String downloadResult(int saved, int wanted) {
        if (saved == 0) return "No files were saved. Check your connection and try again.";
        if (saved < wanted) return "Saved " + saved + " of " + wanted + " files. Try the others again.";
        return (saved == 1 ? "Verified APK saved." : saved + " verified APKs saved.")
            + " Open Save APK Files to find the folder.";
    }
    /** Shizuku installs when the listener chose it and it is ready. Otherwise Android's own installer service does. */
    private void install(Updates.App a) {
        String missing = null;
        if (Installs.wantsShizuku(this)) {
            missing = Rules.shellNeeds(Installs.shizuku(this));
            if (missing == null) {
                startInstall(a, true);
                return;
            }
            if (batch == null || batch.updated == 0) Toast.makeText(this, missing + " Android will install " + a.label + " instead.", Toast.LENGTH_LONG).show();
        }
        if (!getPackageManager().canRequestPackageInstalls()) {
            try {
                pending = a.hash;
                startActivity(new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException | SecurityException e) {
                pending = null;
                settle(generation, "Android could not open the setting that lets App Manager install apps.", Rules.Step.STOPPED);
            }
            return;
        }
        startInstall(a, false);
    }

    private void startInstall(Updates.App a, boolean shell) {
        long sequence = ++generation;
        Installs.begin(a.label);
        Installs.added = a.installed == null;
        showInstalling(a.label, !shell);
        Updates.worker.execute(() -> {
            try {
                Updates updates = new Updates(this);
                java.io.File apk = updates.file(a);
                // Checked again right before Android gets the file.
                updates.verify(a, apk);
                if (shell) runOnUiThread(() -> Installs.shell(this, apk, a.label));
                else try {
                    Installs.direct(this, apk, a.id, a.label);
                } catch (java.io.IOException | RuntimeException unavailable) {
                    runOnUiThread(() -> {
                        if (isDestroyed() || sequence != generation) return;
                        // Android's install screen reports nothing back, so Update All cannot continue after it.
                        batch = null;
                        finishInstall("Opening Android’s installer for " + a.label + ".", Rules.Step.STOPPED);
                        installScreen(a);
                    });
                }
            } catch (Exception different) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && sequence == generation)
                        finishInstall(a.label + " was not installed. The saved file no longer matches the release.", Rules.Step.FAILED);
                });
            }
        });
    }

    private void showInstalling(String label, boolean cancelable) {
        setBusy(true);
        theme.setEnabled(false);
        status.setText("Installing " + label + "…");
        cancel.setEnabled(true);
        showCancel(cancelable);
    }

    /** Called while this screen is in front, with Android's question or with the result. */
    void installed(Intent result) {
        int code = result.getIntExtra(PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE);
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            ask(result.getParcelableExtra(Intent.EXTRA_INTENT));
            return;
        }
        if (code == PackageInstaller.STATUS_SUCCESS && Installs.added) Checks.offerSoon(this);
        String failure = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        if (failure == null && code == PackageInstaller.STATUS_FAILURE_ABORTED) failure = "ABORTED";
        finishInstall(Rules.installResult(result.getStringExtra(Installs.LABEL),
            code == PackageInstaller.STATUS_SUCCESS, failure), Rules.step(code == PackageInstaller.STATUS_SUCCESS, failure));
        offerAlerts();
    }

    private void ask(Intent question) {
        try {
            startActivity(question);
        } catch (ActivityNotFoundException | SecurityException | NullPointerException e) {
            Installs.cancel(this);
            finishInstall("Android could not show its install question. Nothing was changed.", Rules.Step.STOPPED);
        }
    }

    private void finishInstall(String message, Rules.Step step) {
        Installs.finished();
        long sequence = ++generation;
        settle(sequence, message, step);
    }

    @Override protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuAnswer);
        Shizuku.removeBinderReceivedListener(shizukuStarted);
        // A rotation or a new theme shows the unanswered question again.
        if (question != null) question.dismiss();
        super.onDestroy();
    }

    /** Used only when Android's installer service is not available. */
    private void installScreen(Updates.App a) {
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                pending = a.hash;
                startActivity(new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                return;
            }
            Uri uri = Apks.uri(this, a.hash);
            Intent i = new Intent(Intent.ACTION_VIEW)
                           .setDataAndType(uri, Apks.MIME)
                           .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(ClipData.newRawUri("APK", uri));
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            pending = null;
            status.setText("Android could not open the package installer.");
        }
    }
    private void resumeInstall(Updates u) {
        String hash = pending;
        pending = null;
        String message = "This build is no longer waiting. Check the list and try again.";
        if (!getPackageManager().canRequestPackageInstalls() && !Installs.wantsShizuku(this))
            message = "Android needs your permission before App Manager can install apps. Tap Install to try again.";
        else for (Updates.App a : u.apps.values())
            if (hash.equals(a.hash) && a.wanted() && a.problem == null) {
                if (a.ready) {
                    install(a);
                    return;
                }
                message = "The download did not finish. Tap Install to try again.";
            }
        settle(generation, message, Rules.Step.STOPPED);
    }
    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }
    private TextView label(String s, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setPadding(0, dp(3), 0, dp(3));
        if (bold)
            v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }
}
