package com.psyrob.suite.app;

import android.app.ActivityManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import com.psyrob.suite.BuildConfig;
import com.psyrob.suite.core.MinerEngine;

/**
 * Mining health monitor. While the miner runs it samples the phone every 15 s (CPU time the miner really got, per-thread
 * speed, temperature and thermal state, battery saver, Doze, background limits, network, node, memory, CPU clocks) and
 * writes a log that names the likely reasons for a low hash rate, with a fix for each. A full report goes in every 5 min.
 *
 * Privacy: the log never holds the wallet address, keys, phrase, balances, node addresses, IP addresses or Wi-Fi names.
 * Anything taken from an error message is passed through {@link #scrub} first.
 */
public final class MiningMonitor {
    private static final long SAMPLE_MS = 15_000;
    private static final long REPORT_MS = 5 * 60_000;
    private static final int MAX_LINES = 600;
    /** The log file never grows past this; when it does, the oldest half is deleted automatically. */
    public static final int MAX_BYTES = 128 * 1024;
    private static final int KEEP_BYTES = MAX_BYTES / 2;
    private static final int MAX_LINE_CHARS = 1500;
    private int bytes;
    private int autoCleared;
    private static final String FILE = "mining-monitor.log";

    private static MiningMonitor inst;

    public static synchronized MiningMonitor get(Context c) {
        if (inst == null) inst = new MiningMonitor(c.getApplicationContext());
        return inst;
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final LinkedList<String> lines = new LinkedList<String>();
    private final SimpleDateFormat tf = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);

    // sampling state
    private MinerEngine lastEngine;
    private long lastSampleAt, lastReportAt, lastCpuMs, lastAttempts, miningSince;
    private long[] lastThread;
    private long[] stalledSince;
    private long noJobSince;
    private int lastRejected, lastFound;
    private double onSum, offSum; private int onN, offN;
    private final Map<String, String> active = new LinkedHashMap<String, String>();
    private volatile String headline = "Start mining to check this phone.";
    private volatile JSONObject lastSample = new JSONObject();

    private MiningMonitor(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("monitor", Context.MODE_PRIVATE);
        load();
    }

    // ---------------------------------------------------------------- log

    private synchronized void add(String s) {
        if (s.length() > MAX_LINE_CHARS) s = s.substring(0, MAX_LINE_CHARS) + "…";
        String l = tf.format(new Date()) + "  " + s;
        lines.addLast(l);
        bytes += size(l);
        trim();
        save();
    }

    private static int size(String l) { return l.getBytes(StandardCharsets.UTF_8).length + 1; }

    /** Keeps the log small to save phone storage: at most MAX_LINES lines and MAX_BYTES on disk. */
    private void trim() {
        boolean cut = false;
        while (lines.size() > MAX_LINES) { bytes -= size(lines.removeFirst()); }
        if (bytes > MAX_BYTES) {
            while (bytes > KEEP_BYTES && lines.size() > 1) bytes -= size(lines.removeFirst());
            cut = true;
        }
        if (cut) {
            autoCleared++;
            String n = tf.format(new Date()) + "  older entries deleted automatically to save storage";
            lines.addFirst(n);
            bytes += size(n);
        }
    }

    /** Size of the log on the phone, in bytes. */
    public synchronized int sizeBytes() { return bytes; }

    private void load() {
        File f = new File(ctx.getFilesDir(), FILE);
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) { lines.addLast(l); bytes += size(l); }
            trim();
        } catch (Exception ignored) { }
        if (f.length() > MAX_BYTES * 2L) save(); // an old, oversized log from an earlier version is rewritten small
    }

    private void save() {
        try (FileOutputStream o = new FileOutputStream(new File(ctx.getFilesDir(), FILE))) {
            StringBuilder b = new StringBuilder();
            for (String l : lines) b.append(l).append('\n');
            o.write(b.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    public synchronized void clear() {
        lines.clear();
        bytes = 0;
        save();
        add("log cleared");
    }

    public String headline() { return headline; }

    public synchronized List<String> activeIssues() { return new ArrayList<String>(active.values()); }

    public synchronized List<String> lines() { return new ArrayList<String>(lines); }

    /** The whole log as shared by the copy button: phone summary, current state, then the log (oldest first). */
    public synchronized String export() {
        StringBuilder b = new StringBuilder();
        b.append("PSYROB Suite mining monitor log\n");
        b.append("Copied ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(new Date())).append('\n');
        b.append(deviceSummary()).append('\n');
        b.append("Now: ").append(headline).append('\n');
        if (!active.isEmpty()) { b.append("Active issues:\n"); for (String s : active.values()) b.append(" - ").append(s).append('\n'); }
        b.append("Last sample: ").append(lastSample.toString()).append('\n');
        b.append("No address, keys, phrase, balances, node addresses or IP addresses are included.\n");
        b.append("----------------------------------------\n");
        for (String l : lines) b.append(l).append('\n');
        return b.toString();
    }

    // ---------------------------------------------------------------- lifecycle hooks (MinerService)

    /** Mining started. Notes whether the previous run was ended by the system rather than the Stop button. */
    public void onStart(Settings st, int threads) {
        long hb = prefs.getLong("heartbeat", 0);
        boolean clean = prefs.getBoolean("cleanStop", true);
        if (!clean && hb > 0) {
            long gap = (System.currentTimeMillis() - hb) / 1000;
            issueOnce("KILLED", "The last mining run ended without the Stop button (" + fmtAgo(gap) + " ago). "
                + (DeviceTuning.huawei() ? "EMUI closed the app: allow App launch (manual, all three switches) and turn off battery optimisation in Settings → Keep mining in the background."
                : DeviceTuning.xiaomi() ? "MIUI closed the app: turn on Autostart, set Battery saver to No restrictions and lock the app in Recents."
                : DeviceTuning.samsung() ? "One UI closed the app: add PSYROB Suite to Never sleeping apps (Settings → Battery → Background usage limits) and set its battery use to Unrestricted."
                : "The system closed the app: turn off battery optimisation."));
        }
        prefs.edit().putBoolean("cleanStop", false).putLong("heartbeat", System.currentTimeMillis()).apply();
        add("=== mining started: " + threads + " thread(s), " + (st.chargingOnly() ? "charging only" : "on battery too") + ", "
            + (isDefaultNodes(st) ? "default node" : st.nodeList().size() + " custom node(s)"));
        add(deviceSummary());
        lastEngine = null; lastReportAt = 0; onSum = offSum = 0; onN = offN = 0;
        synchronized (this) { active.clear(); }
        configChecks(st, threads);
    }

    public void onStop(String why) {
        prefs.edit().putBoolean("cleanStop", true).apply();
        add("=== mining stopped (" + why + ")");
        headline = "Not mining.";
        synchronized (this) { active.clear(); }
    }

    /** Called from the service's 5 s tick; samples every 15 s. */
    public void tick(MinerEngine e, Settings st, String pausedReason) {
        long now = System.currentTimeMillis();
        if (e == null) return;
        if (e != lastEngine) { reset(e, now); return; }
        if (now - lastSampleAt < SAMPLE_MS) return;
        try { sample(e, st, pausedReason, now); } catch (Exception ex) { add("monitor error: " + scrub(String.valueOf(ex))); }
    }

    private void reset(MinerEngine e, long now) {
        lastEngine = e;
        lastSampleAt = now;
        lastCpuMs = Process.getElapsedCpuTime();
        lastAttempts = e.attempts.get();
        lastThread = null;
        stalledSince = null;
        miningSince = now;
        noJobSince = 0;
        lastRejected = e.rejected; lastFound = e.found;
    }

    // ---------------------------------------------------------------- sampling and diagnosis

    private void sample(MinerEngine e, Settings st, String paused, long now) {
        JSONObject snap = e.snapshot();
        long wall = now - lastSampleAt;
        long cpu = Process.getElapsedCpuTime();
        double cpuShare = (cpu - lastCpuMs) / (double) (wall * Math.max(1, e.threads));
        long att = e.attempts.get();
        double rate = (att - lastAttempts) * 1000.0 / wall;
        lastSampleAt = now; lastCpuMs = cpu; lastAttempts = att;
        prefs.edit().putLong("heartbeat", now).apply();

        JSONArray per = snap.optJSONArray("threadAttempts");
        double[] perRate = new double[per == null ? 0 : per.length()];
        if (lastThread == null || lastThread.length != perRate.length) { lastThread = new long[perRate.length]; stalledSince = new long[perRate.length]; for (int i = 0; i < perRate.length; i++) lastThread[i] = per.optLong(i); }
        else for (int i = 0; i < perRate.length; i++) { long v = per.optLong(i); perRate[i] = (v - lastThread[i]) * 1000.0 / wall; lastThread[i] = v; }

        String status = snap.optString("status");
        boolean hashing = "Mining".equals(status) && paused == null;
        if (!"Mining".equals(status)) { if (noJobSince == 0) noJobSince = now; } else noJobSince = 0;

        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        boolean screenOn = pm.isInteractive();
        boolean saver = pm.isPowerSaveMode();
        boolean idle = pm.isDeviceIdleMode();
        boolean battOpt = !pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        int thermal = Build.VERSION.SDK_INT >= 29 ? pm.getCurrentThermalStatus() : -1;
        float headroom = Build.VERSION.SDK_INT >= 30 ? pm.getThermalHeadroom(10) : Float.NaN;

        Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        double temp = b == null ? Double.NaN : b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE) / 10.0;
        if (temp < -100) temp = Double.NaN;
        int level = b == null ? -1 : Math.round(100f * b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)));
        int bst = b == null ? -1 : b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = bst == BatteryManager.BATTERY_STATUS_CHARGING || bst == BatteryManager.BATTERY_STATUS_FULL;

        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        boolean bgRestricted = Build.VERSION.SDK_INT >= 28 && am.isBackgroundRestricted();
        ActivityManager.RunningAppProcessInfo me = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(me);
        Runtime rt = Runtime.getRuntime();
        long heapUsed = (rt.totalMemory() - rt.freeMemory()) / (1 << 20), heapMax = rt.maxMemory() / (1 << 20);

        String net = network();
        boolean notif = ((NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE)).areNotificationsEnabled();
        double clock = cpuClockShare();

        if (hashing) { if (screenOn) { onSum += rate; onN++; } else { offSum += rate; offN++; } }

        // best per-thread speed this phone has reached (kept between runs): the yardstick for "low"
        double perThread = rate / Math.max(1, e.threads);
        float best = prefs.getFloat("bestPerThread", 0f);
        if (hashing && now - miningSince > 60_000 && perThread > best) { best = (float) perThread; prefs.edit().putFloat("bestPerThread", best).apply(); }

        JSONObject s = new JSONObject();
        try {
            s.put("status", status).put("hashrate", r2(rate)).put("perThread", r2(perThread)).put("bestPerThread", r2(best)).put("threads", e.threads)
                .put("cpuShare", r2(cpuShare)).put("screenOn", screenOn).put("batteryC", Double.isNaN(temp) ? JSONObject.NULL : temp)
                .put("thermal", thermalName(thermal)).put("headroom", Float.isNaN(headroom) ? JSONObject.NULL : r2(headroom))
                .put("battery", level).put("charging", charging).put("powerSave", saver).put("doze", idle).put("batteryOptimised", battOpt)
                .put("bgRestricted", bgRestricted).put("importance", me.importance).put("net", net).put("nodeMs", snap.optLong("latencyMs"))
                .put("ramFreeMB", mi.availMem / (1 << 20)).put("lowRam", mi.lowMemory).put("heapMB", heapUsed + "/" + heapMax)
                .put("cpuClock", Double.isNaN(clock) ? JSONObject.NULL : r2(clock)).put("found", e.found).put("accepted", e.accepted).put("rejected", e.rejected);
            JSONArray pr = new JSONArray(); for (double v : perRate) pr.put(r2(v)); s.put("perThreadRates", pr);
        } catch (Exception ignored) { }
        lastSample = s;

        // ---- rules: each is a known cause of a low (or zero) rate, with what to do about it
        Map<String, String> found = new LinkedHashMap<String, String>();
        long running = now - miningSince;

        if (paused != null) found.put("PAUSED", "Paused: " + paused + ". 'Mine only while charging' is on.");
        if (net.equals("offline")) found.put("OFFLINE", "No internet connection. The miner needs a node for work; hashing stops when templates cannot be fetched.");
        else if (net.endsWith("no-internet")) found.put("OFFLINE", "Connected to a network without working internet (" + net + ").");
        if (noJobSince > 0 && now - noJobSince > 30_000) {
            String why = "Not hashing for " + fmtAgo((now - noJobSince) / 1000) + ": " + status + ".";
            if ("Node is syncing".equals(status)) why += " The node is catching up with the network; wait or add a second node.";
            else if ("Node unreachable".equals(status) || "Waiting for node".equals(status)) why += " The node does not answer. Check the internet, or add a backup node in Settings → Mining.";
            else if ("Template refused".equals(status)) why += " The node sent work that failed the safety check (wrong network or reward address).";
            else if ("No template".equals(status)) why += " The node did not hand out work.";
            if (e.lastError != null) why += " Last error: " + scrub(e.lastError);
            found.put("NOJOB", why);
        }
        long lat = snap.optLong("latencyMs", -1);
        if (lat > 1500) found.put("NODE_SLOW", "The node answers slowly (" + lat + " ms). New work arrives late, so more found blocks go stale. Try Wi-Fi or a closer node.");
        int newRej = e.rejected - lastRejected, newFound = e.found - lastFound;
        if (e.found >= 3 && e.rejected * 10 >= e.found * 3) found.put("REJECTED", e.rejected + " of " + e.found + " found blocks were refused or stale. Usually a slow link to the node or a node that is behind.");
        lastRejected = e.rejected; lastFound = e.found;
        if (newRej > 0 && newFound == 0 && e.lastError != null) add("submit problem: " + scrub(e.lastError));

        if (thermal >= 2 || (!Double.isNaN(temp) && temp >= 42)) found.put("HOT", "The phone is hot (battery " + fmtTemp(temp) + ", thermal state " + thermalName(thermal) + "). The CPU slows down to cool off. Use fewer threads, remove the case, keep it out of the sun, or mine on a cool surface/fan.");
        else if (!Float.isNaN(headroom) && headroom >= 0.9f) found.put("HOT", "The phone is close to its thermal limit (headroom " + r2(headroom) + "). Throttling is about to start; fewer threads will hold a steadier rate.");
        if (saver) found.put("SAVER", "Battery saver is on. It caps CPU speed and limits background work. Turn it off while mining" + (DeviceTuning.xiaomi() ? " (MIUI: also Settings → Battery → Ultra battery saver)." : DeviceTuning.huawei() ? " (EMUI: Settings → Battery → Power saving mode / Ultra)." : "."));
        if (idle) found.put("DOZE", "The phone is in Doze (deep sleep). Network and CPU are cut back. Turn off battery optimisation for PSYROB Suite.");
        if (battOpt) found.put("BATTOPT", "Battery optimisation is on for PSYROB Suite. The system may slow or stop it with the screen off. Settings → Keep mining in the background → step 1.");
        if (bgRestricted) found.put("BGRESTRICT", "Android has restricted this app's background use. Open App info → Battery and allow background activity.");
        if (Build.VERSION.SDK_INT >= 33 && !notif) found.put("NOTIF", "Notifications are off for the app. The mining notification keeps the miner in the foreground; without it " + (DeviceTuning.xiaomi() ? "MIUI" : "the system") + " closes it sooner. Allow notifications.");
        if (hashing && running > 45_000 && cpuShare < 0.6) {
            found.put("CPU", "The miner gets only " + pct(cpuShare) + " of the CPU time its " + e.threads + " thread(s) ask for"
                + (screenOn ? ". Other apps are busy, or the system keeps the app on slow cores." : " with the screen off. "
                + (DeviceTuning.huawei() ? "EMUI limits background apps: set App launch to manual with Run in background on." : DeviceTuning.xiaomi() ? "MIUI limits background apps: Battery saver → No restrictions and lock the app in Recents." : "The system limits background apps."))
                + " Keeping the app open (Keep screen on) also helps.");
        }
        if (!Double.isNaN(clock) && hashing && clock < 0.6) found.put("CLOCK", "The CPU runs at " + pct(clock) + " of its top speed on average (heat, battery saver or the system's performance mode).");
        if (stalledSince != null && hashing && running > 45_000) {
            int stalled = 0;
            for (int i = 0; i < perRate.length; i++) {
                if (perRate[i] == 0) { if (stalledSince[i] == 0) stalledSince[i] = now; if (now - stalledSince[i] >= 60_000) stalled++; } else stalledSince[i] = 0;
            }
            if (stalled > 0) found.put("STALLED", stalled + " mining thread(s) did no work for over a minute" + (e.deadThreads > 0 ? " (" + e.deadThreads + " stopped: out of memory)" : "") + ". Lower the thread count in Settings → Mining.");
        }
        if (perRate.length > 1 && hashing && running > 45_000) {
            double mx = 0, mn = Double.MAX_VALUE;
            for (double v : perRate) { mx = Math.max(mx, v); mn = Math.min(mn, v); }
            if (mx > 0 && mn < mx * 0.5 && mn > 0) found.put("SLOWCORES", "Threads run at very different speeds (" + r2(mn) + " to " + r2(mx) + " H/s each): some sit on the slow cores. This phone has " + DeviceTuning.bigCores() + " fast cores; " + DeviceTuning.bigCores() + " threads usually give the best rate per watt.");
        }
        if (e.threads > st.cores()) found.put("THREADS", e.threads + " threads on " + st.cores() + " cores: threads fight for the same cores. Use at most " + st.cores() + ".");
        if (st.maxThreads() < Math.min(st.cores(), DeviceTuning.bigCores())) found.put("MEMCAP", "Memory allows only " + st.maxThreads() + " thread(s) (heap " + heapMax + " MB). Close other apps or restart the phone.");
        if (mi.lowMemory) found.put("LOWRAM", "The phone is low on memory (" + mi.availMem / (1 << 20) + " MB free). The system may close the miner. Close other apps.");
        if (heapMax > 0 && heapUsed * 100 / heapMax > 90) found.put("HEAP", "The app is using " + heapUsed + " of " + heapMax + " MB. Fewer threads leave more room.");
        if (!charging && level >= 0 && level <= 20) found.put("BATTLOW", "Battery at " + level + "% and not charging. Phones slow the CPU on low battery and may switch on battery saver.");
        if (hashing && running > 120_000 && best > 0 && perThread < best * 0.6) found.put("DROP", "Rate per thread is " + r2(perThread) + " H/s, " + pct(perThread / best) + " of this phone's best (" + r2(best) + "). See the other issues for why; heat is the most common cause.");
        if (onN >= 4 && offN >= 4) {
            double on = onSum / onN, off = offSum / offN;
            if (off < on * 0.7) found.put("SCREENOFF", "With the screen off the rate falls to " + pct(off / on) + " of the screen-on rate (" + r2(off) + " vs " + r2(on) + " H/s). The system slows background apps; see Settings → Keep mining in the background.");
        }

        // ---- log what changed, then a full report every 5 minutes
        synchronized (this) {
            for (Map.Entry<String, String> x : found.entrySet()) if (!active.containsKey(x.getKey())) add("ISSUE " + x.getKey() + ": " + x.getValue());
            for (String k : new ArrayList<String>(active.keySet())) if (!found.containsKey(k)) add("OK    " + k + " resolved");
            active.clear();
            active.putAll(found);
        }
        headline = found.isEmpty() ? (hashing ? "No problems found. " + r2(rate) + " H/s on " + e.threads + " thread(s)." : "Waiting: " + status)
            : found.size() + " possible cause(s) of a lower rate. Top: " + found.values().iterator().next();
        if (lastReportAt == 0 || now - lastReportAt >= REPORT_MS) {
            lastReportAt = now;
            add("REPORT " + s.toString());
            if (found.isEmpty()) add("REPORT no problems found");
            else for (Map.Entry<String, String> x : found.entrySet()) add("REPORT still active " + x.getKey() + ": " + x.getValue());
        }
    }

    /** Things that can be checked as soon as mining starts. */
    private void configChecks(Settings st, int threads) {
        if (threads > DeviceTuning.bigCores()) add("NOTE  " + threads + " threads but only " + DeviceTuning.bigCores() + " fast cores on the " + DeviceTuning.soc() + "; the extra threads run on slow cores and add heat.");
        if (st.maxThreads() < st.cores()) add("NOTE  memory limits mining to " + st.maxThreads() + " thread(s) on this phone.");
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(ctx.getPackageName())) add("NOTE  battery optimisation is on for the app (the system may stop mining with the screen off).");
        if (st.chargingOnly()) add("NOTE  'Mine only while charging' is on.");
    }

    // ---------------------------------------------------------------- helpers

    private String deviceSummary() {
        String soc = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : Build.HARDWARE;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        ((ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mi);
        return "app " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ") · phone " + Build.MANUFACTURER + " " + Build.MODEL
            + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")" + romName()
            + " · SoC " + soc + " · " + Runtime.getRuntime().availableProcessors() + " cores · RAM " + mi.totalMem / (1 << 20) + " MB · heap " + Runtime.getRuntime().maxMemory() / (1 << 20) + " MB";
    }

    private static String romName() {
        String emui = prop("ro.build.version.emui"), miui = prop("ro.miui.ui.version.name"), harmony = prop("hw_sc.build.platform.version");
        StringBuilder b = new StringBuilder();
        if (!emui.isEmpty()) b.append(" · ").append(emui);
        if (!harmony.isEmpty()) b.append(" · HarmonyOS ").append(harmony);
        if (!miui.isEmpty()) b.append(" · MIUI ").append(miui);
        return b.toString();
    }

    private static String prop(String k) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Object v = c.getMethod("get", String.class, String.class).invoke(null, k, "");
            return v == null ? "" : scrub(v.toString());
        } catch (Throwable t) { return ""; }
    }

    private String network() {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities c = n == null ? null : cm.getNetworkCapabilities(n);
            if (c == null) return "offline";
            String t = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi" : c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "mobile"
                : c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "ethernet" : "other";
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) t += "+vpn";
            if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) t += ",metered";
            if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) t += ",no-internet";
            return t;
        } catch (Exception e) { return "unknown"; }
    }

    /** Average of current / maximum clock over all cores, or NaN when the phone hides it. */
    private static double cpuClockShare() {
        double sum = 0; int n = 0;
        for (int i = 0; i < 16; i++) {
            long cur = readLong("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq"), max = readLong("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            if (cur > 0 && max > 0) { sum += Math.min(1.0, cur / (double) max); n++; }
        }
        return n == 0 ? Double.NaN : sum / n;
    }

    private static long readLong(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) { return Long.parseLong(r.readLine().trim()); } catch (Throwable t) { return -1; }
    }

    /** Remove anything that could identify the user from text that came from outside (errors, properties). */
    static String scrub(String s) {
        if (s == null) return "";
        return s.replaceAll("(?i)\\b[a-z][a-z0-9+.-]*://[^\\s,;)]+", "<url>")
            .replaceAll("(?i)0x[0-9a-f]{8,}", "0x<hex>")
            .replaceAll("\\b[0-9a-fA-F]{32,}\\b", "<hex>")
            .replaceAll("\\b\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?\\b", "<ip>")
            .replaceAll("(?i)(?<![\\w:])[0-9a-f]{1,4}(::?[0-9a-f]{0,4}){2,7}(?![\\w:])", "<ip>")
            .replaceAll("(?i)\\b(?!java\\.|javax\\.|android\\.|org\\.json)[a-z0-9-]+(\\.[a-z0-9-]+)*\\.(com|net|org|io|app|dev|xyz|info|co|me|cloud|local|lan)\\b(:\\d+)?", "<host>")
            .replaceAll("[\\w.+-]+@[\\w-]+\\.[\\w.]+", "<email>");
    }

    private static boolean isDefaultNodes(Settings st) {
        List<String> l = st.nodeList();
        return l.size() == 1 && l.get(0).equals(Settings.DEFAULT_NODE);
    }

    private void issueOnce(String key, String msg) { add("ISSUE " + key + ": " + msg); }

    private static String thermalName(int t) {
        switch (t) {
            case -1: return "n/a"; case 0: return "none"; case 1: return "light"; case 2: return "moderate";
            case 3: return "severe"; case 4: return "critical"; case 5: return "emergency"; case 6: return "shutdown";
            default: return String.valueOf(t);
        }
    }

    private static double r2(double v) { return Math.round(v * 100) / 100.0; }
    private static String pct(double v) { return Math.round(v * 100) + "%"; }
    private static String fmtTemp(double t) { return Double.isNaN(t) ? "unknown" : t + " °C"; }
    private static String fmtAgo(long s) { return s < 120 ? s + " s" : s < 7200 ? (s / 60) + " min" : (s / 3600) + " h"; }
}
