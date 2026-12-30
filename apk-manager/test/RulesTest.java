package com.yinyangeq.apkmanager;

import com.yinyangeq.apkmanager.Rules.*;
import java.util.*;

public final class RulesTest {
    private static int checks;

    private static void same(Object expected, Object actual) {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) {
        // Notifications
        List<String> none = Collections.emptyList(), one = Arrays.asList("aa"), other = Arrays.asList("bb");
        List<String> both = Arrays.asList("aa", "bb");
        same(Notice.ANNOUNCE, Rules.notice(one, ""));
        same(Notice.KEEP, Rules.notice(one, "aa"));
        same(Notice.ANNOUNCE, Rules.notice(both, "aa"));
        same(Notice.KEEP, Rules.notice(both, "aabb"));
        same(Notice.CORRECT, Rules.notice(one, "aabb"));
        same(Notice.CORRECT, Rules.notice(other, "aabb"));
        same(Notice.ANNOUNCE, Rules.notice(Arrays.asList("bb", "cc"), "aabb"));
        same(Notice.REMOVE, Rules.notice(none, "aabb"));
        same(Notice.REMOVE, Rules.notice(none, ""));
        // Which apps can raise one
        Set<String> picked = Collections.singleton("app");
        same(true, Rules.alertsFor("app", true, null));
        same(false, Rules.alertsFor("app", false, null));
        same(true, Rules.alertsFor("app", false, picked));
        same(false, Rules.alertsFor("another", true, picked));
        // Result of a check
        same("No updates for your installed apps.", Rules.summary(0, 0));
        same("1 update available.", Rules.summary(1, 0));
        same("1 app has a problem. Its card says why.", Rules.summary(0, 1));
        same("2 updates available. 2 apps have a problem. Their cards say why.", Rules.summary(2, 2));
        // Canceling while a staged APK is verified never opens the installer
        same(Next.STOP, Rules.afterVerifying(true, true));
        same(Next.STOP, Rules.afterVerifying(true, false));
        same(Next.INSTALL, Rules.afterVerifying(false, true));
        same(Next.ASK, Rules.afterVerifying(false, false));
        // Shizuku
        same(true, Rules.shellNeeds(Rules.Shell.READY) == null);
        for (Rules.Shell state : Rules.Shell.values())
            if (state != Rules.Shell.READY) same(true, Rules.shellNeeds(state).endsWith("."));
        same(true, Rules.shellFailure("Success\n") == null);
        same(true, Rules.shellFailure("Streaming\nSuccess\n") == null);
        same("INSTALL_FAILED_VERIFICATION_FAILURE", Rules.shellFailure("Failure [INSTALL_FAILED_VERIFICATION_FAILURE]\n"));
        for (String unclear : new String[]{null, "", "Not a Success story", "Error: closed"})
            same("NO_ANSWER", Rules.shellFailure(unclear));
        same(true, Rules.shellNote(null).endsWith("Needs the Shizuku app."));
        same(true, Rules.shellNote(Rules.Shell.READY).endsWith("still checks each app."));
        same("Shizuku is not running. Open Shizuku and start it. Until then, Android installs your apps.", Rules.shellNote(Rules.Shell.STOPPED));
        // Without Shizuku a new listener gets one explanation. With it, only Shizuku's own question.
        same(Rules.ShizukuStep.EXPLAIN, Rules.shizukuStep(true, false, false, Rules.Shell.MISSING));
        same(Rules.ShizukuStep.ASK_ACCESS, Rules.shizukuStep(true, false, false, Rules.Shell.NOT_ALLOWED));
        same(Rules.ShizukuStep.USE, Rules.shizukuStep(true, false, false, Rules.Shell.READY));
        for (Rules.Shell state : new Rules.Shell[]{Rules.Shell.STOPPED, Rules.Shell.OLD})
            same(Rules.ShizukuStep.NOTHING, Rules.shizukuStep(true, false, false, state));
        // Nothing appears again after an answer, or for someone who updated App Manager
        for (Rules.Shell state : Rules.Shell.values()) {
            same(Rules.ShizukuStep.NOTHING, Rules.shizukuStep(true, true, false, state));
            same(Rules.ShizukuStep.NOTHING, Rules.shizukuStep(false, false, false, state));
        }
        // After Get Shizuku, access is asked for once it runs, also when App Manager was updated meanwhile
        same(Rules.ShizukuStep.NOTHING, Rules.shizukuStep(true, true, true, Rules.Shell.MISSING));
        same(Rules.ShizukuStep.NOTHING, Rules.shizukuStep(true, true, true, Rules.Shell.STOPPED));
        same(Rules.ShizukuStep.ASK_ACCESS, Rules.shizukuStep(false, true, true, Rules.Shell.NOT_ALLOWED));
        same(Rules.ShizukuStep.USE, Rules.shizukuStep(true, true, true, Rules.Shell.READY));
        // Alerts are offered after a new app, never to someone who already chose
        same(true, Rules.offersAlerts(true, false));
        same(false, Rules.offersAlerts(true, true));
        same(false, Rules.offersAlerts(false, false));
        same(true, Rules.alertNote(true, false).startsWith("Android blocks"));
        same(Rules.alertNote(false, false), Rules.alertNote(true, true));
        // List order
        same(true, Rules.place(true, false) < Rules.place(true, true));
        same(true, Rules.place(true, true) < Rules.place(false, false));
        same(true, Rules.place(false, false) < Rules.place(false, true));
        // Update All
        same(Rules.Step.DONE, Rules.step(true, null));
        same(Rules.Step.CANCELED, Rules.step(false, "INSTALL_FAILED_ABORTED: User rejected permissions"));
        same(Rules.Step.FAILED, Rules.step(false, "INSTALL_FAILED_VERIFICATION_FAILURE"));
        same(Rules.Step.FAILED, Rules.step(false, null));
        same("3 apps updated.", Rules.batchResult(3, 3, false, Collections.<String>emptyList()));
        same("Canceled. 1 of 3 apps updated.", Rules.batchResult(1, 3, true, Collections.<String>emptyList()));
        same("2 of 3 apps updated. Android or Play Protect blocked A.",
            Rules.batchResult(2, 3, false, Arrays.asList(Rules.installResult("A", false, "INSTALL_FAILED_VERIFICATION_FAILURE"))));
        // Install results
        same("YYEQ 5K is installed.", Rules.installResult("YYEQ 5K", true, "INSTALL_SUCCEEDED"));
        same("Canceled. A was not installed.", Rules.installResult("A", false, "INSTALL_FAILED_ABORTED: User rejected permissions"));
        same("Android or Play Protect blocked A. Nothing was changed.", Rules.installResult("A", false, "INSTALL_FAILED_VERIFICATION_FAILURE"));
        same("There is not enough free space to install A. Nothing was changed.", Rules.installResult("A", false, "INSTALL_FAILED_INSUFFICIENT_STORAGE"));
        same("A newer version of A is already installed. Nothing was changed.", Rules.installResult("A", false, "INSTALL_FAILED_VERSION_DOWNGRADE: x"));
        same(true, Rules.installResult("A", false, "INSTALL_FAILED_UPDATE_INCOMPATIBLE: x").contains("different signature"));
        same("Android couldn’t install A (INSTALL_FAILED_OLDER_SDK). Nothing was changed.", Rules.installResult("A", false, "INSTALL_FAILED_OLDER_SDK: Failed parse"));
        same("Android couldn’t install A. Nothing was changed.", Rules.installResult("A", false, null));
        // An unclear end never claims that nothing changed
        for (String unclear : new String[]{"SHIZUKU_STOPPED", "SHIZUKU_NO_ANSWER", "NO_ANSWER"})
            same(false, Rules.installResult("A", false, unclear).contains("Nothing was changed"));
        // Themes
        same(5, Rules.firstTheme(1000, 1000));
        same(6, Rules.firstTheme(1000, 2000));
        for (int saved : new int[]{-1, 0, 4, 10}) same(5, Rules.theme(saved));
        for (int saved = 5; saved <= 9; saved++) same(saved, Rules.theme(saved));
        System.out.println("PASS App Manager alerts, check results, cancel, installs and themes (" + checks + " checks)");
    }
}
