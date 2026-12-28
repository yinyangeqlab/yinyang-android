package com.yinyangeq.qudelixprobe;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.SystemClock;
import org.json.JSONArray;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Serializes account operations across screens, including when Sync has never been opened. */
public final class CompanionAccountSync extends Application implements Application.ActivityLifecycleCallbacks {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static long finishedAt = -1;
    private static String lastChallenge;
    private static Result lastResult;

    static final String SITE = "https://yinyangeq.com";

    static String site(android.content.Context context) {
        return setting(context, "ACCOUNT_SITE", SITE);
    }

    static String setting(android.content.Context context, String key, String fallback) {
        try {
            android.os.Bundle settings = context.getPackageManager().getApplicationInfo(
                context.getPackageName(), android.content.pm.PackageManager.GET_META_DATA).metaData;
            return settings == null ? fallback : settings.getString("com.yinyangeq." + key, fallback);
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
            return fallback;
        }
    }

    enum State { SYNCED, OFFLINE, PAUSED, CANCELLED, WAITING, ERROR, UNLINKED }
    static final class Result {
        final State state;
        final JSONArray pages;
        Result(State state, JSONArray pages) { this.state = state; this.pages = pages; }
    }

    // All callers run on IO.
    static Result check(LibraryGrant grant, String site, boolean force) {
        String secret, challenge;
        try {
            secret = grant.secret();
            if (secret == null) return new Result(State.UNLINKED, null);
            challenge = LibraryGrant.challengeFor(secret);
        } catch (Exception failure) { return new Result(State.ERROR, null); }
        // A pending code is always checked, so returning from the approval page shows its result at once.
        if (!force && grant.linked() && challenge.equals(lastChallenge) && SystemClock.elapsedRealtime() - finishedAt < 30_000)
            return lastResult;

        JSONArray previous = grant.cachedPages();
        Result result;
        try {
            // Pre-update caches lack the addition requested by include=phone-eq.
            JSONArray known = AccountLibraryClient.supportsHandoff(previous) ? previous : null;
            JSONArray pages = new AccountLibraryClient(site, false).fetch(secret, known);
            if (pages != null) {
                AccountLibraryClient.markChanges(previous, pages);
                grant.verified();
                grant.storePages(pages);
            } else pages = previous;
            result = new Result(State.SYNCED, pages);
        } catch (AccountLibraryClient.Failure failure) {
            switch (failure.status) {
                case 410:
                    grant.clear();
                    result = new Result(State.CANCELLED, null);
                    break;
                case 401:
                case 403:
                    grant.dropCache();
                    result = new Result(grant.linked() ? State.PAUSED : State.WAITING, null);
                    break;
                default:
                    result = new Result(failure.status == 400 ? State.ERROR : State.OFFLINE, previous);
            }
        } catch (Exception failure) {
            result = new Result(State.OFFLINE, previous);
        }
        lastChallenge = challenge;
        lastResult = result;
        finishedAt = SystemClock.elapsedRealtime();
        return result;
    }

    static void resetCheck() {
        lastChallenge = null;
        lastResult = null;
        finishedAt = -1;
    }

    @Override public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
    }

    @Override public void onActivityResumed(Activity activity) {
        if (activity instanceof CompanionLibrary) return;
        // Sync stores its link in the current hardware workspace, or in "unlinked"
        // when used without a device. DevicePicker itself bypasses that preference scope.
        LibraryGrant grant;
        if (activity instanceof AppearanceActivity && !(activity instanceof DevicePicker)) {
            grant = new LibraryGrant(activity);
        } else {
            DeviceBinding selected = DeviceBinding.current(this);
            grant = new LibraryGrant(this, selected == null ? "unlinked" : selected.profile.key);
        }
        if (grant.linked()) IO.execute(() -> check(grant, site(this), false));
    }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
    @Override public void onActivityDestroyed(Activity activity) {}
}
