package com.psyrob.suite.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.psyrob.suite.BuildConfig;
import com.psyrob.suite.core.Rpc;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Tells the user when a newer PSYROB Suite for Android is offered on the explorer's download page.
 *
 * The explorer serves /downloads/manifest.json; its "android" object names the latest version and the files list holds
 * one entry per Android build (program "android", flavor "modern" or "legacy", versionCode, name). The app never
 * installs anything itself: it shows a message and opens the download in the browser. Android only installs an update
 * signed with the same key as the installed app, so a changed file cannot replace the wallet.
 */
public final class UpdateCheck {
    public static final String MANIFEST = Settings.EXPLORER + "/downloads/manifest.json";
    public static final String PAGE = Settings.EXPLORER + "/run-a-node#android";
    /** Checked when the app opens and again when it comes back after this long. */
    static final long EVERY_MS = 6L * 3600_000L;
    /** "Later" hides the message for this long. */
    static final long SNOOZE_MS = 24L * 3600_000L;

    /** What the explorer offers for this phone's build. */
    public static final class Offer {
        public final String version;
        public final String url;
        public final long bytes;
        public final String sha256;
        Offer(String version, String url, long bytes, String sha256) { this.version = version; this.url = url; this.bytes = bytes; this.sha256 = sha256; }
    }

    private UpdateCheck() {}

    /** The version without the build suffix: "2.0 (Android 7-9)" -> "2.0". */
    public static String plain(String v) {
        if (v == null) return "";
        int sp = v.indexOf(' ');
        return (sp < 0 ? v : v.substring(0, sp)).trim();
    }

    /** Compares dotted versions number by number ("2.10" > "2.9", "2.0" == "2", "2.0.1" > "2.0"). */
    public static int compare(String a, String b) {
        String[] x = plain(a).split("\\."), y = plain(b).split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            long p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    private static long num(String s) {
        StringBuilder d = new StringBuilder();
        for (char c : s.toCharArray()) { if (c >= '0' && c <= '9') d.append(c); else break; }
        try { return d.length() == 0 ? 0 : Long.parseLong(d.toString()); } catch (NumberFormatException e) { return 0; }
    }

    /**
     * Reads the manifest and returns the offer when it is newer than the running build (by version name, or by version
     * code for the same flavor), else null. flavor: BuildConfig.FLAVOR; sdk: the phone's Android API level.
     */
    public static Offer parse(String manifestJson, String installedVersion, int installedCode, String flavor, int sdk) throws Exception {
        JSONObject m = new JSONObject(manifestJson);
        JSONObject a = m.optJSONObject("android");
        if (a == null) return null;
        String latest = plain(a.optString("version", ""));
        if (latest.isEmpty()) return null;
        // the file for this phone: same flavor first, else any APK whose Android range fits this phone
        JSONObject file = null;
        JSONArray files = m.optJSONArray("files");
        for (int pass = 0; pass < 2 && file == null; pass++) {
            for (int i = 0; files != null && i < files.length(); i++) {
                JSONObject f = files.optJSONObject(i);
                if (f == null || !"android".equals(f.optString("program")) || !f.optString("name").endsWith(".apk")) continue;
                if (pass == 0 && !flavor.equals(f.optString("flavor"))) continue;
                if (sdk < f.optInt("minSdk", 0) || (f.has("maxSdk") && sdk > f.optInt("maxSdk"))) continue;
                file = f;
                break;
            }
        }
        boolean newer = compare(latest, installedVersion) > 0
            || (file != null && flavor.equals(file.optString("flavor")) && compare(latest, installedVersion) == 0 && file.optInt("versionCode", 0) > installedCode);
        if (!newer) return null;
        String url = PAGE;
        long bytes = 0;
        String sha = "";
        if (file != null) {
            String name = file.optString("name");
            // only a plain file name on the explorer itself; anything else falls back to the download page
            if (name.matches("[A-Za-z0-9._-]{1,120}\\.apk")) url = Settings.EXPLORER + "/downloads/" + name;
            bytes = file.optLong("bytes", 0);
            sha = file.optString("sha256", "");
            if (!sha.matches("[0-9a-f]{64}")) sha = "";
        }
        return new Offer(latest, url, bytes, sha);
    }

    private static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences("update", Context.MODE_PRIVATE); }

    /** The offer saved by the last successful check, if it is still newer than this build. */
    public static Offer saved(Context c) {
        SharedPreferences p = prefs(c);
        String v = p.getString("version", null);
        if (v == null || compare(v, BuildConfig.VERSION_NAME) < 0) return null;
        if (compare(v, BuildConfig.VERSION_NAME) == 0 && p.getInt("code", 0) <= BuildConfig.VERSION_CODE) return null;
        return new Offer(v, p.getString("url", PAGE), p.getLong("bytes", 0), p.getString("sha256", ""));
    }

    /** True when the message should be shown now (an offer exists and "Later" was not pressed for it recently). */
    public static boolean showBanner(Context c) {
        Offer o = saved(c);
        if (o == null) return false;
        SharedPreferences p = prefs(c);
        return !(o.version.equals(p.getString("snoozedVersion", "")) && System.currentTimeMillis() - p.getLong("snoozedAt", 0) < SNOOZE_MS);
    }

    public static void snooze(Context c) {
        Offer o = saved(c);
        if (o != null) prefs(c).edit().putString("snoozedVersion", o.version).putLong("snoozedAt", System.currentTimeMillis()).apply();
    }

    public static long lastCheck(Context c) { return prefs(c).getLong("checkedAt", 0); }

    public static boolean due(Context c) { return System.currentTimeMillis() - lastCheck(c) > EVERY_MS; }

    /** Fetches the manifest (call off the main thread) and saves the result. Returns the offer or null when up to date. */
    public static Offer check(Context c) throws Exception {
        String body = Rpc.get(MANIFEST);
        int code = BuildConfig.VERSION_CODE;
        Offer o = parse(body, BuildConfig.VERSION_NAME, code, BuildConfig.FLAVOR, android.os.Build.VERSION.SDK_INT);
        SharedPreferences.Editor e = prefs(c).edit().putLong("checkedAt", System.currentTimeMillis());
        if (o == null) e.remove("version").remove("url").remove("bytes").remove("sha256").remove("code");
        else {
            // the version code of the offered file, so a same-name rebuild for this flavor is recognised too
            int offeredCode = 0;
            try {
                JSONArray files = new JSONObject(body).optJSONArray("files");
                for (int i = 0; files != null && i < files.length(); i++) {
                    JSONObject f = files.optJSONObject(i);
                    if (f != null && o.url.endsWith("/" + f.optString("name"))) offeredCode = f.optInt("versionCode", 0);
                }
            } catch (Exception ignored) {}
            e.putString("version", o.version).putString("url", o.url).putLong("bytes", o.bytes).putString("sha256", o.sha256).putInt("code", offeredCode);
        }
        e.apply();
        return o;
    }
}
