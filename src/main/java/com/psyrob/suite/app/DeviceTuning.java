package com.psyrob.suite.app;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import android.app.ActivityManager;

import java.io.BufferedReader;
import java.io.FileReader;

/**
 * Phone tuning, detected at run time so one build fits every phone: the brand (for the vendor screens that stop
 * EMUI, MIUI and One UI from killing the miner in the background), the number of fast CPU cores, and a safe default
 * thread count for budget and mid-range phones.
 */
public final class DeviceTuning {
    private DeviceTuning() {}

    private static String brand() { return (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(java.util.Locale.ROOT); }

    public static boolean huawei() { String m = brand(); return m.contains("huawei") || m.contains("honor"); }

    public static boolean xiaomi() { String m = brand(); return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco"); }

    public static boolean samsung() { return brand().contains("samsung"); }

    /** "Samsung SM-A155F" and the like. */
    public static String deviceName() {
        String man = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER;
        String model = Build.MODEL == null ? "" : Build.MODEL;
        if (model.toLowerCase(java.util.Locale.ROOT).startsWith(man.toLowerCase(java.util.Locale.ROOT))) return model;
        return (man.isEmpty() ? "" : Character.toUpperCase(man.charAt(0)) + man.substring(1) + " ") + model;
    }

    /** Chip name where Android reports it (Android 12+), otherwise the hardware name. */
    public static String soc() {
        String s = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) s = Build.SOC_MODEL;
        if (s == null || s.isEmpty() || "unknown".equalsIgnoreCase(s)) s = Build.HARDWARE;
        return s == null ? "unknown" : s;
    }

    private static int bigCores = -1;

    /** Cores whose top clock is within 85 % of the fastest core. Phones with one cluster of equal cores count half. */
    public static synchronized int bigCores() {
        if (bigCores > 0) return bigCores;
        int n = Runtime.getRuntime().availableProcessors();
        long[] f = new long[n];
        long top = 0;
        for (int i = 0; i < n; i++) {
            f[i] = readLong("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            top = Math.max(top, f[i]);
        }
        int big = 0;
        if (top > 0) for (long v : f) if (v >= top * 85 / 100) big++;
        if (big == 0 || big == n) big = Math.max(1, n / 2);
        bigCores = big;
        return big;
    }

    /** True on phones Android itself calls low-RAM, or with under 3 GB. */
    public static boolean lowMemoryPhone(Context c) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return false;
        if (am.isLowRamDevice()) return true;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.totalMem > 0 && mi.totalMem < 3L * 1024 * 1024 * 1024;
    }

    /** Recommended mining threads: the fast cores, at most 4, and at most 2 on low-memory phones. */
    public static int recommendedThreads(Context c) {
        int t = Math.min(4, bigCores());
        if (lowMemoryPhone(c)) t = Math.min(t, 2);
        return Math.max(1, t);
    }

    private static long readLong(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            return Long.parseLong(r.readLine().trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * EMUI's PowerGenie releases wake locks of apps it does not know while the screen is off; it leaves this tag alone
     * (see dontkillmyapp.com/huawei). Elsewhere the app's own tag is used.
     */
    public static String wakeLockTag() { return huawei() ? "LocationManagerService" : "PSYROBSuite:mining"; }

    public static boolean ignoringBatteryOptimizations(Context c) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
    }

    /** Ask Android to stop optimising this app's battery use (standard dialog). */
    @SuppressLint("BatteryLife")
    public static void requestIgnoreBatteryOptimizations(Context c) {
        Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + c.getPackageName()));
        if (!launch(c, i)) launch(c, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
    }

    /** Label of the vendor background screen for this phone. */
    public static String backgroundLabel() {
        if (huawei()) return "App launch: manage manually";
        if (xiaomi()) return "Autostart";
        if (samsung()) return "Never sleeping apps";
        return "App settings";
    }

    /** Opens EMUI "App launch" or MIUI "Autostart"; falls back to the app's info page. */
    public static void openBackgroundSettings(Context c) {
        boolean ok = false;
        if (huawei()) {
            ok = launch(c, cmp("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"))
                || launch(c, cmp("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"))
                || launch(c, cmp("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"));
        } else if (xiaomi()) {
            ok = launch(c, cmp("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"));
        } else if (samsung()) {
            // One UI 3-6: Battery > Background usage limits (Never sleeping apps); older paths as fallbacks
            ok = launch(c, cmp("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"))
                || launch(c, cmp("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"))
                || launch(c, cmp("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity"));
        }
        if (!ok) openAppInfo(c);
    }

    /** MIUI battery saver for this app ("No restrictions"). */
    public static void openMiuiBatterySaver(Context c) {
        Intent i = cmp("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
            .putExtra("package_name", c.getPackageName()).putExtra("package_label", "PSYROB Suite");
        if (!launch(c, i)) openAppInfo(c);
    }

    public static void openAppInfo(Context c) {
        launch(c, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.getPackageName())));
    }

    private static Intent cmp(String pkg, String cls) { return new Intent().setComponent(new ComponentName(pkg, cls)); }

    private static boolean launch(Context c, Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
