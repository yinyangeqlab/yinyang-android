package com.yinyangeq.apkmanager;

import android.app.*;
import android.app.job.*;
import android.content.*;
import java.util.ArrayList;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Checks extends JobService {
    private static final String CHANNEL = "builds";
    private static final int UPDATE_ID = 71;
    private static final String APPS = "alert_apps";
    private AtomicBoolean canceled;

    static Set<String> selectedApps(Context context) {
        return context.getSharedPreferences("settings", MODE_PRIVATE).getStringSet(APPS, null);
    }

    static synchronized void setAlerts(Context context, boolean enabled, Set<String> packages) {
        context.getSharedPreferences("settings", MODE_PRIVATE).edit()
            .putBoolean("alerts", enabled).putStringSet(APPS, packages).apply();
        preferencesChanged(context);
    }

    static synchronized void preferencesChanged(Context context) {
        context.getSystemService(NotificationManager.class).cancel(UPDATE_ID);
        context.getSharedPreferences("notifications", MODE_PRIVATE).edit().remove("ready").apply();
        schedule(context);
    }

    /** A new app was installed, so the next moment on screen can ask about alerts. A rotation does not lose the question. */
    static void offerSoon(Context context) {
        context.getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("alerts_offer", true).apply();
    }

    static boolean shouldOffer(Context context) {
        SharedPreferences saved = context.getSharedPreferences("settings", MODE_PRIVATE);
        return Rules.offersAlerts(saved.getBoolean("alerts_offer", false), saved.contains("alerts"));
    }

    static boolean alertsEnabled(Context context) {
        if (!context.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("alerts", false)) return false;
        Set<String> apps = selectedApps(context);
        return apps == null || !apps.isEmpty();
    }

    public static final class Reschedule extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) schedule(context);
        }
    }

    static synchronized void schedule(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (!alertsEnabled(c)) {
            jobs.cancel(UPDATE_ID);
            return;
        }
        JobInfo existing = jobs.getPendingJob(UPDATE_ID);
        if (existing == null || !existing.isPersisted()) {
            jobs.schedule(new JobInfo.Builder(UPDATE_ID, new ComponentName(c, Checks.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresStorageNotLow(true)
                    .setPeriodic(60 * 60 * 1000L)
                    .setPersisted(true)
                    .build());
        }
        c.getSystemService(NotificationManager.class)
            .createNotificationChannel(
                new NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT));
    }
    public boolean onStartJob(JobParameters p) {
        if (!alertsEnabled(this)) return false;
        AtomicBoolean stopped = new AtomicBoolean();
        canceled = stopped;
        Updates.worker.execute(() -> {
            boolean retry = false;
            try {
                if (stopped.get())
                    return;
                Updates updates = new Updates(this);
                updates.load(true);
                if (!stopped.get())
                    synchronized (Checks.class) {
                        notifyReady(this, updates, true);
                    }
            } catch (Exception e) {
                retry = true;
            }
            if (!stopped.get())
                jobFinished(p, retry);
        });
        return true;
    }
    public boolean onStopJob(JobParameters p) {
        if (canceled != null)
            canceled.set(true);
        return true;
    }

    /** Matches the notification to the updates that are still waiting. Only the background check announces new ones. */
    static synchronized void notifyReady(Context context, Updates updates, boolean announce) {
        if (!alertsEnabled(context)) return;
        Set<String> selected = selectedApps(context);
        ArrayList<String> waiting = new ArrayList<>();
        ArrayList<Updates.App> pending = new ArrayList<>();
        for (Updates.App a : updates.apps.values())
            if (a.wanted() && a.problem == null && Rules.alertsFor(a.id, a.installed != null, selected)) {
                waiting.add(a.hash);
                pending.add(a);
            }
        SharedPreferences prefs = context.getSharedPreferences("notifications", MODE_PRIVATE);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        Rules.Notice notice = Rules.notice(waiting, prefs.getString("ready", ""));
        if (notice == Rules.Notice.REMOVE) {
            manager.cancel(UPDATE_ID);
            prefs.edit().remove("ready").apply();
            return;
        }
        if (notice == Rules.Notice.KEEP || notice == Rules.Notice.ANNOUNCE && !announce) return;
        if (!manager.areNotificationsEnabled()) return;
        String marker = String.join("", waiting);
        if (notice == Rules.Notice.CORRECT) {
            boolean shown = false;
            for (android.service.notification.StatusBarNotification posted : manager.getActiveNotifications())
                shown |= posted.getId() == UPDATE_ID;
            // A notification that was dismissed stays dismissed.
            if (!shown) {
                prefs.edit().putString("ready", marker).apply();
                return;
            }
        }
        PendingIntent action = PendingIntent.getActivity(
            context, 0, new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder notification = new Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(action)
            .setOnlyAlertOnce(notice == Rules.Notice.CORRECT)
            .setAutoCancel(true);
        if (pending.size() == 1) {
            notification.setContentTitle(UpdateChannel.PRIVATE ? context.getApplicationInfo().loadLabel(context.getPackageManager())
                    : MainActivity.PUBLIC_TITLE)
                .setContentText(pending.get(0).label + " has a new release.");
        } else {
            StringJoiner names = new StringJoiner(" · ");
            Notification.InboxStyle details = new Notification.InboxStyle();
            for (Updates.App app : pending) {
                names.add(app.notificationLabel);
                details.addLine(app.label);
            }
            notification.setContentTitle("Updates available")
                .setContentText(names.toString())
                .setStyle(details);
        }
        manager.notify(UPDATE_ID, notification.build());
        prefs.edit().putString("ready", marker).apply();
    }
}
