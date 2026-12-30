package com.yinyangeq.apkmanager;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.*;
import java.io.*;
import rikka.shizuku.Shizuku;

/** Installs one verified APK, either through Android's installer service or through Shizuku. */
final class Installs {
    static final String LABEL = "label";
    private static final String SETTINGS = "installs", USE_SHIZUKU = "shizuku", ANSWERED = "shizuku_answered", SETTING_UP = "shizuku_setup";
    static final String SHIZUKU = "moe.shizuku.privileged.api";
    /** Shizuku needs this version to run a helper such as ShellInstall. */
    private static final int HELPER_VERSION = 10;
    private static final int CONNECT_MS = 20000;
    private static volatile int session = -1;
    // These outlive the screen, so a rotation during an install keeps its result and Android's question.
    private static String label;
    private static Intent waiting;
    private static MainActivity screen;

    /** Not exported, so only Android's installer and this app can report a result. Runs on the main thread. */
    public static final class Result extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (label == null) return;
            waiting = intent;
            deliver();
        }
    }

    /** The screen in front, or null. All of this runs on the main thread. */
    static void show(MainActivity activity) {
        screen = activity;
        deliver();
    }

    static void hide(MainActivity activity) {
        if (screen == activity) screen = null;
    }

    private static void deliver() {
        if (screen == null || waiting == null) return;
        Intent result = waiting;
        waiting = null;
        screen.installed(result);
    }

    /** The app being installed, or null. */
    /** The app that is being installed was not on this phone before. */
    static boolean added;

    static String current() {
        return label;
    }

    static boolean cancelable() {
        return session != -1;
    }

    static void begin(String app) {
        label = app;
        waiting = null;
        session = -1;
    }

    private static Intent result(Context ctx, String app) {
        return new Intent(ctx, Result.class).putExtra(LABEL, app);
    }

    private Installs() {}

    static boolean wantsShizuku(Context ctx) {
        return ctx.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean(USE_SHIZUKU, false);
    }

    static void useShizuku(Context ctx, boolean on) {
        ctx.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit().putBoolean(USE_SHIZUKU, on)
            .putBoolean(ANSWERED, true).remove(SETTING_UP).apply();
    }

    static boolean answeredShizuku(Context ctx) {
        return ctx.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean(ANSWERED, false);
    }

    /** True from choosing Shizuku until it runs and can be asked for access, even if Android closes App Manager meanwhile. */
    static boolean settingUpShizuku(Context ctx) {
        return ctx.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean(SETTING_UP, false);
    }

    /** Shizuku shows its own question once. Its answer turns the setting on or off. */
    static void askedShizuku(Context ctx) {
        ctx.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit().putBoolean(ANSWERED, true).remove(SETTING_UP).apply();
    }

    static void setUpShizuku(Context ctx) {
        useShizuku(ctx, true);
        ctx.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit().putBoolean(SETTING_UP, true).apply();
    }

    static Rules.Shell shizuku(Context ctx) {
        if (!Shizuku.pingBinder()) {
            try {
                ctx.getPackageManager().getPackageInfo(SHIZUKU, 0);
                return Rules.Shell.STOPPED;
            } catch (PackageManager.NameNotFoundException absent) {
                return Rules.Shell.MISSING;
            }
        }
        try {
            if (Shizuku.isPreV11() || Shizuku.getVersion() < HELPER_VERSION) return Rules.Shell.OLD;
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                ? Rules.Shell.READY : Rules.Shell.NOT_ALLOWED;
        } catch (RuntimeException stopped) {
            return Rules.Shell.STOPPED;
        }
    }

    /** Sends the result to the screen. {@code failure} is null after an install. */
    private static void report(Context ctx, String label, String failure) {
        ctx.sendBroadcast(result(ctx, label)
            .putExtra(PackageInstaller.EXTRA_STATUS, failure == null
                ? PackageInstaller.STATUS_SUCCESS : PackageInstaller.STATUS_FAILURE)
            .putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, failure)
            .putExtra(LABEL, label));
    }

    /**
     * Android asks the first time. Later updates of an app that App Manager installed can go through without a question.
     * Android decides, so the caller must always be ready to show its question.
     */
    static void direct(Context ctx, File apk, String id, String label) throws IOException {
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo old : installer.getMySessions()) abandon(installer, old.getSessionId());
        PackageInstaller.SessionParams params =
            new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(id);
        params.setSize(apk.length());
        params.setInstallReason(PackageManager.INSTALL_REASON_USER);
        if (Build.VERSION.SDK_INT >= 31)
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int created = installer.createSession(params);
        session = created;
        try (PackageInstaller.Session open = installer.openSession(created)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = open.openWrite("base.apk", 0, apk.length())) {
                copy(in, out);
                open.fsync(out);
            }
            open.commit(PendingIntent.getBroadcast(ctx, created, result(ctx, label), PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
        } catch (IOException | RuntimeException e) {
            abandon(installer, created);
            throw e;
        }
    }

    /** Stops an install that waits for an answer. Android then reports it as canceled. */
    static boolean cancel(Context ctx) {
        int open = session;
        session = -1;
        return open != -1 && abandon(ctx.getPackageManager().getPackageInstaller(), open);
    }

    static void finished() {
        begin(null);
    }

    private static boolean abandon(PackageInstaller installer, int id) {
        try {
            installer.abandonSession(id);
            return true;
        } catch (RuntimeException gone) {
            return false;
        }
    }

    /** Call on the main thread, after {@link #shizuku} returned READY. */
    static void shell(Context context, File apk, String label) {
        Context ctx = context.getApplicationContext();
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
            new ComponentName(ctx.getPackageName(), ShellInstall.NAME))
            .daemon(false).processNameSuffix("install").version(1);
        Handler main = new Handler(Looper.getMainLooper());
        boolean[] connected = new boolean[1];
        ServiceConnection[] link = new ServiceConnection[1];
        Runnable late = () -> {
            if (connected[0]) return;
            connected[0] = true;
            release(args, link[0]);
            report(ctx, label, "SHIZUKU_NO_ANSWER");
        };
        link[0] = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                if (connected[0]) return;
                connected[0] = true;
                main.removeCallbacks(late);
                new Thread(() -> {
                    String failure;
                    try {
                        failure = Rules.shellFailure(send(service, apk));
                    } catch (IOException | RemoteException | RuntimeException e) {
                        failure = "SHIZUKU_STOPPED";
                    }
                    release(args, link[0]);
                    report(ctx, label, failure);
                }).start();
            }
            @Override public void onServiceDisconnected(ComponentName name) {}
        };
        main.postDelayed(late, CONNECT_MS);
        try {
            Shizuku.bindUserService(args, link[0]);
        } catch (RuntimeException stopped) {
            main.removeCallbacks(late);
            late.run();
        }
    }

    private static void release(Shizuku.UserServiceArgs args, ServiceConnection link) {
        try {
            Shizuku.unbindUserService(args, link, true);
        } catch (RuntimeException stopped) {
            // Shizuku has already ended the helper.
        }
    }

    private static String send(IBinder service, File apk) throws IOException, RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        ParcelFileDescriptor pipe;
        try {
            data.writeInterfaceToken(ShellInstall.NAME);
            data.writeLong(apk.length());
            data.writeInt(android.os.Process.myUid() / 100000);
            service.transact(ShellInstall.OPEN, data, reply, 0);
            reply.readException();
            pipe = ParcelFileDescriptor.CREATOR.createFromParcel(reply);
        } finally {
            data.recycle();
            reply.recycle();
        }
        try (InputStream in = new FileInputStream(apk);
             OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe)) {
            copy(in, out);
        } catch (IOException ended) {
            // Android stopped reading. Its answer below says why.
        }
        data = Parcel.obtain();
        reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShellInstall.NAME);
            service.transact(ShellInstall.FINISH, data, reply, 0);
            reply.readException();
            return reply.readString();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
    }
}
