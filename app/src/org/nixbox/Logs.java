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
    /** This app's own lines in Android's log: an app may read those without any permission. */
    static String logcat() {
        try { Process p = new ProcessBuilder("logcat", "-d", "-v", "time", "--pid=" + android.os.Process.myPid()).redirectErrorStream(true).start();
            byte[] b = Device.readAll(p.getInputStream()); p.waitFor(); String s = new String(b, StandardCharsets.UTF_8); return s.length() > 4 * TAIL ? "…\n" + s.substring(s.length() - 4 * TAIL) : s; }
        catch (Exception e) { return "(logcat: " + e.getMessage() + ")"; }
    }
}
