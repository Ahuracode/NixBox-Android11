package org.nixbox;

import android.content.Context;
import android.os.Build;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** One text file with everything that helps to find out why something failed on a phone: the device, the checks, the app's log, Linux's logs. */
final class Logs {
    private static final int TAIL = 64 * 1024;
    static File collect(Context c) {
        File out = new File(c.getExternalFilesDir(null), "logs/nixbox-logs.txt"); out.getParentFile().mkdirs();
        String r = Box.root(c);
        try (Writer w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
            w.write("NixBox CLI logs, " + new Date() + "\n");
            try { w.write("app " + c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName + ", Linux " + (Box.installed(c) ? Box.version(c) : "not installed") + (Box.running() ? ", running" : ", not running") + "\n"); } catch (Exception e) { w.write("app ?\n"); }
            w.write("phone " + Build.MANUFACTURER + " " + Build.MODEL + " (" + Build.DEVICE + "), Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + "), " + Build.HARDWARE + ", ABIs " + String.join(",", Build.SUPPORTED_ABIS) + "\n");
            w.write("kernel " + System.getProperty("os.version") + "\n\n");
            section(w, "Compatibility checks", tail(new File(c.getFilesDir(), "compat.txt")));
            section(w, "How Android treats NixBox (memory, battery, standby)", standing(c));
            section(w, "Why the app ended before (Android's record, newest first)", exits(c));
            section(w, "App log (logcat of this app)", logcat());
            File[] logs = new File(r, "var/log/nixbox").listFiles(); if (logs != null) { Arrays.sort(logs); for (File f : logs) if (f.isFile()) section(w, "Linux: /var/log/nixbox/" + f.getName(), tail(f)); }
            File[] sv = new File(r, "var/log/nixbox/sv").listFiles(); if (sv != null) { Arrays.sort(sv); for (File f : sv) if (f.isFile()) section(w, "Service log: " + f.getName(), tail(f)); }
            section(w, "pkg log (~/.local/pkg/pacman.log)", tail(new File(r, "home/nixbox/.local/pkg/pacman.log")));
        } catch (IOException e) { Box.say("logs: " + e.getMessage()); }
        return out;
    }
    private static void section(Writer w, String title, String body) throws IOException { w.write("===== " + title + " =====\n"); w.write(body == null || body.isEmpty() ? "(empty)\n" : body.endsWith("\n") ? body : body + "\n"); w.write("\n"); }
    static String tail(File f) {
        if (!f.canRead()) return null; long n = f.length();
        try (RandomAccessFile in = new RandomAccessFile(f, "r")) { long from = Math.max(0, n - TAIL); in.seek(from); byte[] b = new byte[(int) (n - from)]; in.readFully(b); return (from > 0 ? "…\n" : "") + new String(b, StandardCharsets.UTF_8); }
        catch (IOException e) { return "(" + e.getMessage() + ")"; }
    }
    /** Lines of Android's own window and input machinery (and the debugger retries of a debuggable build): left out, they hide the rest. */
    static final java.util.regex.Pattern NOISE = java.util.regex.Pattern.compile("^\\S+ \\S+ [VDI]/(SurfaceControl|ViewRootImpl[^(]*|InputMethodManager|InputTransport|DecorView|InsetsSourceConsumer|AbsListView|ActivityThread|LoadedApk|NetworkSecurityConfig|TetheringManager|ConnectivityManager)\\(|failed to connect to jdwp control socket|ion +\\(.*ioctl");
    /** This app's own lines in Android's log: an app may read those without any permission. */
    static String logcat() {
        try { Process p = new ProcessBuilder("logcat", "-d", "-v", "time", "--pid=" + android.os.Process.myPid()).redirectErrorStream(true).start();
            byte[] b = Device.readAll(p.getInputStream()); p.waitFor(); StringBuilder o = new StringBuilder(); int left = 0;
            for (String l : new String(b, StandardCharsets.UTF_8).split("\n")) { if (NOISE.matcher(l).find()) { left++; continue; } o.append(l).append('\n'); }
            if (left > 0) o.append("(").append(left).append(" lines of Android's window, input and debugger machinery left out)\n");
            String s = o.toString(); return s.length() > 4 * TAIL ? "…\n" + s.substring(s.length() - 4 * TAIL) : s; }
        catch (Exception e) { return "(logcat: " + e.getMessage() + ")"; }
    }
    /** Memory, battery optimization, power saving and the standby bucket: Samsung's "sleeping apps" put NixBox in a low bucket. */
    static String standing(Context c) {
        StringBuilder s = new StringBuilder();
        android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class); android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo(); am.getMemoryInfo(m);
        s.append("memory: ").append(m.availMem / 1_000_000).append(" MB free of ").append(m.totalMem / 1_000_000).append(" MB").append(m.lowMemory ? " (LOW: Android is ending apps)" : "").append(", app limit ").append(am.getMemoryClass()).append(" MB heap\n");
        android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
        s.append("battery optimization: ").append(pm.isIgnoringBatteryOptimizations(c.getPackageName()) ? "off for NixBox (good)" : "ON for NixBox: Samsung may end Linux in the background (menu: Battery: let NixBox run unrestricted)").append('\n');
        s.append("power saving: ").append(pm.isPowerSaveMode() ? "on" : "off").append(", kept awake: ").append(Box.wakeLocked() ? "yes" : "no").append('\n');
        android.app.usage.UsageStatsManager u = c.getSystemService(android.app.usage.UsageStatsManager.class);
        if (u != null) { int b = u.getAppStandbyBucket(); s.append("standby bucket: ").append(b <= 10 ? "active" : b <= 20 ? "working set" : b <= 30 ? "frequent" : b <= 40 ? "rare (jobs and alarms held back)" : "restricted (Android limits NixBox hard)").append(" (").append(b).append(")\n"); }
        s.append("background restricted: ").append(am.isBackgroundRestricted() ? "YES (Settings > Apps > NixBox CLI > Battery: allow background activity)" : "no").append('\n');
        return s.toString();
    }
    /** Android 11 keeps why the app's process ended (killed for memory, by the user, a crash, ...): the reason Linux had to start again. */
    static String exits(Context c) {
        StringBuilder s = new StringBuilder(); java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        try {
            for (android.app.ApplicationExitInfo e : c.getSystemService(android.app.ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 12))
                s.append(f.format(new Date(e.getTimestamp()))).append("  ").append(reason(e.getReason())).append(e.getDescription() != null ? " (" + e.getDescription() + ")" : "")
                 .append(", was ").append(importance(e.getImportance())).append(", ").append(e.getPss() / 1024).append(" MB PSS\n");
        } catch (RuntimeException x) { s.append("(").append(x.getMessage()).append(")\n"); }
        return s.toString();
    }
    private static String reason(int r) {
        switch (r) {
        case android.app.ApplicationExitInfo.REASON_LOW_MEMORY: return "ended for low memory";
        case android.app.ApplicationExitInfo.REASON_SIGNALED: return "ended by a signal (often Samsung's app killer or memory)";
        case android.app.ApplicationExitInfo.REASON_USER_REQUESTED: return "ended by the user (swiped away, Force stop or Shut down)";
        case android.app.ApplicationExitInfo.REASON_USER_STOPPED: return "stopped by the user";
        case android.app.ApplicationExitInfo.REASON_CRASH: return "CRASH (Java)";
        case android.app.ApplicationExitInfo.REASON_CRASH_NATIVE: return "CRASH (native)";
        case android.app.ApplicationExitInfo.REASON_ANR: return "not responding (ANR)";
        case android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "ended for using too much (CPU in the background)";
        case android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "ended with a process it depended on";
        case android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "ended after a permission change";
        case android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "failed to start";
        case android.app.ApplicationExitInfo.REASON_EXIT_SELF: return "ended itself (Shut down Linux, or an update)";
        case android.app.ApplicationExitInfo.REASON_OTHER: return "ended by the system (other: often an update or Samsung)";
        default: return "unknown reason " + r;
        }
    }
    private static String importance(int i) {
        return i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND ? "on screen" : i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE ? "a foreground service"
            : i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE ? "visible" : i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE ? "a background service" : i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED ? "cached (in the background)" : "gone";
    }
}
