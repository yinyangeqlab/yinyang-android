package com.yinyangeq.apkmanager;

import java.util.Collection;
import java.util.Set;

/** Decisions that need no Android classes, so apk-manager/test.sh can check them. */
final class Rules {
    static final int SYSTEM = 5, DARK = 6, LAST_THEME = 9;

    /** A new install follows Android. An update keeps the dark look that App Manager had before it offered themes. */
    static int firstTheme(long installed, long updated) {
        return installed == updated ? SYSTEM : DARK;
    }

    /** Numbers below 5 are the other apps' older themes, which App Manager never had. */
    static int theme(int saved) {
        return saved < SYSTEM || saved > LAST_THEME ? SYSTEM : saved;
    }

    /** An app that is not installed has no update. It counts only when the listener picked it by name. */
    static boolean alertsFor(String id, boolean installed, Set<String> selected) {
        return selected == null ? installed : selected.contains(id);
    }

    /** Where an app goes in the list: waiting updates first. App Manager comes after the others, as in Update All. */
    static int place(boolean update, boolean manager) {
        return (update ? 0 : 2) + (manager ? 1 : 0);
    }

    /** How one install ended. Update All goes on after DONE and FAILED. */
    enum Step { DONE, FAILED, CANCELED, STOPPED }

    static Step step(boolean success, String failure) {
        return success ? Step.DONE : failure != null && failure.contains("ABORTED") ? Step.CANCELED : Step.FAILED;
    }

    /** The result of Update All. */
    static String batchResult(int updated, int total, boolean canceled, Collection<String> problems) {
        StringBuilder text = new StringBuilder(canceled ? "Canceled. " : "");
        text.append(updated == total ? updated + " apps updated." : updated + " of " + total + " apps updated.");
        // The sentence is about one app, but it would read as if it were about all of them.
        for (String problem : problems) text.append(' ').append(problem.replace(" Nothing was changed.", ""));
        return text.toString();
    }

    enum Notice { REMOVE, KEEP, CORRECT, ANNOUNCE }

    /**
     * What happens to the notification when these builds are waiting.
     * Installing one of two updates corrects the text without announcing the other one again.
     */
    static Notice notice(Collection<String> waiting, String announced) {
        if (waiting.isEmpty()) return Notice.REMOVE;
        for (String hash : waiting)
            if (!announced.contains(hash)) return Notice.ANNOUNCE;
        return String.join("", waiting).equals(announced) ? Notice.KEEP : Notice.CORRECT;
    }

    /** The result of a check. An app that cannot be updated is never reported as up to date. */
    static String summary(int waiting, int troubled) {
        String updates = waiting == 0 ? "No updates for your installed apps."
            : waiting == 1 ? "1 update available." : waiting + " updates available.";
        if (troubled == 0) return updates;
        String trouble = troubled == 1 ? "1 app has a problem. Its card says why."
            : troubled + " apps have a problem. Their cards say why.";
        return waiting == 0 ? trouble : updates + " " + trouble;
    }

    enum Next { STOP, ASK, INSTALL }

    /** A verified APK opens Android's installer only if nobody canceled and the screen is still in front. */
    static Next afterVerifying(boolean canceled, boolean resumed) {
        return canceled ? Next.STOP : resumed ? Next.INSTALL : Next.ASK;
    }

    /** Whether Shizuku can install an app right now. */
    enum Shell { READY, MISSING, OLD, STOPPED, NOT_ALLOWED }

    /** What the listener needs to do before Shizuku can install, or null when it is ready. */
    static String shellNeeds(Shell state) {
        switch (state) {
            case MISSING: return "Shizuku is not installed.";
            case OLD: return "Update Shizuku to use it here.";
            case STOPPED: return "Shizuku is not running. Open Shizuku and start it.";
            case NOT_ALLOWED: return "App Manager is not allowed to use Shizuku.";
            default: return null;
        }
    }

    enum ShizukuStep { NOTHING, EXPLAIN, ASK_ACCESS, USE }

    /**
     * What a new listener sees about Shizuku, once. Someone who updated App Manager already has a way that works.
     * {@code settingUp} is true after they chose to get Shizuku and until it can be asked for access.
     */
    static ShizukuStep shizukuStep(boolean newInstall, boolean answered, boolean settingUp, Shell state) {
        if (!settingUp && (answered || !newInstall)) return ShizukuStep.NOTHING;
        switch (state) {
            case MISSING: return settingUp ? ShizukuStep.NOTHING : ShizukuStep.EXPLAIN;
            case NOT_ALLOWED: return ShizukuStep.ASK_ACCESS;
            case READY: return ShizukuStep.USE;
            default: return ShizukuStep.NOTHING;
        }
    }

    static final String SHIZUKU_OFFER =
        "Shizuku is a free app that lets App Manager install updates without Android asking each time, "
            + "and usually without the Play Protect scan prompt.\n\n"
            + "It gives App Manager extra access, used only to install your apps. App Manager and Play Protect still "
            + "check each app. You may need to start Shizuku again after your phone restarts.\n\n"
            + "Without it, updates still work, but Android may ask you first. You can change this in Settings.";

    /** Asked after a new app, unless the listener already turned alerts on or off. */
    static boolean offersAlerts(boolean addedApp, boolean chosen) {
        return addedApp && !chosen;
    }

    static final String ALERTS_OFFER =
        "App Manager can check for new builds about every hour and send a notification when one is ready for an app "
            + "you installed.\n\n"
            + "You can choose which apps to hear about, or turn this off, in Settings.";

    /** The line under Update Alerts. */
    static String alertNote(boolean on, boolean allowed) {
        return on && !allowed ? "Android blocks notifications from App Manager. Allow them in your phone’s settings to get alerts."
            : "Get a notification when a new build is ready.";
    }

    /** The line under Install with Shizuku. Null means that the setting is off. */
    static String shellNote(Shell state) {
        String kept = "Skips Android’s question and usually the Play Protect scan prompt. "
            + "Play Protect still checks each app.";
        if (state == null) return kept + " Needs the Shizuku app.";
        String missing = shellNeeds(state);
        return missing == null ? kept : missing + " Until then, Android installs your apps.";
    }

    /** Android's package command prints "Success", or "Failure" with a code in brackets. Null means installed. */
    static String shellFailure(String output) {
        String text = output == null ? "" : output.trim();
        if (text.equals("Success") || text.endsWith("\nSuccess")) return null;
        int start = text.indexOf('['), end = text.lastIndexOf(']');
        return start >= 0 && end > start ? text.substring(start + 1, end) : "NO_ANSWER";
    }

    /** The result of an install, for a listener. Android's own code is kept only when nothing plainer is known. */
    static String installResult(String label, boolean success, String failure) {
        if (success) return label + " is installed.";
        String code = failure == null ? "" : failure;
        String kept = " Nothing was changed.";
        if (code.contains("ABORTED")) return "Canceled. " + label + " was not installed.";
        if (code.contains("VERIFICATION")) return "Android or Play Protect blocked " + label + "." + kept;
        if (code.contains("STORAGE")) return "There is not enough free space to install " + label + "." + kept;
        if (code.contains("DOWNGRADE")) return "A newer version of " + label + " is already installed." + kept;
        if (code.contains("UPDATE_INCOMPATIBLE"))
            return "The installed " + label + " has a different signature, so Android can’t update it." + kept;
        if (code.startsWith("SHIZUKU") || code.equals("NO_ANSWER")) return "Shizuku stopped before it confirmed the install. Check for updates to see if "
            + label + " was installed.";
        int end = 0;
        while (end < code.length() && (Character.isUpperCase(code.charAt(end)) || code.charAt(end) == '_')) end++;
        return "Android couldn’t install " + label + (end > 3 ? " (" + code.substring(0, end) + ")." : ".") + kept;
    }

    private Rules() {}
}
