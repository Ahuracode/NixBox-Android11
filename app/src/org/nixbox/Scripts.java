package org.nixbox;

import android.app.*;
import android.content.*;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

/**
 * The user's scripts that Android starts: at boot (~/.config/nixbox/boot, or Termux's ~/.termux/boot), from the home screen widget and
 * shortcuts (~/.shortcuts, and ~/.shortcuts/tasks for ones without a terminal, as in Termux:Widget) and from Tasker (~/.config/nixbox/tasker,
 * or ~/.termux/tasker). Only scripts in those folders run: another app can name a script, never a command. The folders use Termux's
 * names too, so the scripts people already have work unchanged.
 */
final class Scripts {
    static final String TAG = "nixbox-scripts";
    static final String HOME = "/home/nixbox";
    static final String[] BOOT = { ".config/nixbox/boot", ".termux/boot" }, SHORTCUTS = { ".shortcuts" }, TASKER = { ".config/nixbox/tasker", ".termux/tasker" };

    /** A script found in one of the folders: its name relative to the folder (tasks/NAME for a background one) and its path inside Linux. */
    static final class Script { final String name, guest; final boolean background; Script(String n, String g, boolean b) { name = n; guest = g; background = b; } }

    private static File host(Context c, String rel) { return new File(Box.root(c) + HOME + "/" + rel); }

    /** The scripts of the folders, sorted by name; with tasks, also those in DIR/tasks (they run without a terminal). */
    static List<Script> list(Context c, String[] dirs, boolean tasks) {
        List<Script> out = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (String d : dirs) {
            add(out, seen, host(c, d), d, "", false);
            if (tasks) add(out, seen, host(c, d + "/tasks"), d, "tasks/", true);
        }
        out.sort(Comparator.comparing(s -> s.name.toLowerCase(Locale.ROOT)));
        return out;
    }
    private static void add(List<Script> out, Set<String> seen, File dir, String rel, String prefix, boolean bg) {
        String[] names = dir.list(); if (names == null) return;
        for (String n : names) {
            if (n.startsWith(".")) continue; File f = new File(dir, n);
            // a regular file (or a link Linux resolves; the host cannot follow absolute Linux links, so those are taken as they are)
            if (f.isDirectory()) continue;
            if (seen.add(prefix + n)) out.add(new Script(prefix + n, HOME + "/" + rel + "/" + prefix + n, bg));
        }
    }
    /** The script NAME in the folders, or null: NAME is a plain file name or tasks/NAME, never a path that leaves the folder. */
    static Script find(Context c, String[] dirs, String name, boolean tasks) {
        if (!valid(name)) return null;
        for (Script s : list(c, dirs, tasks)) if (s.name.equals(name)) return s;
        return null;
    }
    static boolean valid(String name) {
        if (name == null || name.isEmpty() || name.length() > 200) return false;
        String n = name.startsWith("tasks/") ? name.substring(6) : name;
        return !n.isEmpty() && !n.contains("/") && !n.contains("\0") && !n.equals(".") && !n.equals("..") && !n.startsWith(".");
    }

    /** A random token in the app's preferences: home screen shortcuts carry it, so no other app can make NixBox start a terminal. */
    static String token(Context c) {
        SharedPreferences p = Extras.prefs(c); String t = p.getString("runToken", null);
        if (t == null) { byte[] b = new byte[18]; new SecureRandom().nextBytes(b); t = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE); p.edit().putString("runToken", t).apply(); }
        return t;
    }

    /** What a background script left. */
    static final class Result { int code = -1; String out = "", err = ""; boolean timedOut; String error; }

    /**
     * Runs a script as the user nixbox without a terminal, once Linux is ready (starting it when it is not running), with args as its
     * arguments; waits at most timeoutMs (0: no limit). What it prints goes to /var/log/nixbox/scripts.log too. Call off the main thread.
     */
    static Result run(Context c, Script s, List<String> args, long timeoutMs) {
        Result r = new Result();
        try {
            if (!Box.running()) Box.begin(c, false);
            long wait = timeoutMs > 0 ? Math.max(1000, timeoutMs) : 15 * 60_000L;
            if (!Box.await(m -> { }, wait)) { r.error = "Linux is not ready"; return r; }
            String root = Box.root(c);
            List<String> cmd = new ArrayList<>(Arrays.asList(Box.lib(c, "nixbox"), root, "1000", HOME, "/bin/bash", "-lc", "if [ -x \"$0\" ]; then exec \"$0\" \"$@\"; else exec bash \"$0\" \"$@\"; fi", s.guest));
            cmd.addAll(args);
            ProcessBuilder b = new ProcessBuilder(cmd);
            Map<String, String> e = b.environment(); e.clear();
            e.put("HOME", HOME); e.put("USER", "nixbox"); e.put("LOGNAME", "nixbox"); e.put("SHELL", Box.loginShell(c)); e.put("LANG", "en_US.UTF-8");
            e.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/bin"); e.put("TZ", TimeZone.getDefault().getID()); e.put("NIXBOX_SCRIPT", s.name);
            java.lang.Process p = b.start(); p.getOutputStream().close();
            ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
            Thread a = pump(p.getInputStream(), out), z = pump(p.getErrorStream(), err);
            if (timeoutMs > 0) { if (!p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) { r.timedOut = true; p.destroy(); } }
            else p.waitFor();
            a.join(2000); z.join(2000);
            r.code = r.timedOut ? -1 : p.exitValue();
            r.out = out.toString(StandardCharsets.UTF_8.name()); r.err = err.toString(StandardCharsets.UTF_8.name());
            log(root, s.name + " " + String.join(" ", args) + (r.timedOut ? " (still running after " + timeoutMs + " ms, ended)" : " exit " + r.code) + "\n" + r.out + r.err);
        } catch (Exception x) { Log.e(TAG, "run " + s.name, x); r.error = String.valueOf(x.getMessage()); }
        return r;
    }
    private static Thread pump(InputStream in, ByteArrayOutputStream to) {
        Thread t = new Thread(() -> { byte[] b = new byte[8192]; try (InputStream i = in) { for (int n; (n = i.read(b)) > 0; ) synchronized (to) { if (to.size() < (1 << 20)) to.write(b, 0, Math.min(n, (1 << 20) - to.size())); } } catch (IOException ignored) { } }, "script-out");
        t.setDaemon(true); t.start(); return t;
    }
    private static synchronized void log(String root, String s) {
        File f = new File(root, "var/log/nixbox/scripts.log");
        try { if (f.length() > 1 << 20) { File old = new File(f.getPath() + ".1"); old.delete(); f.renameTo(old); }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8)) { w.write(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss ", Locale.ROOT).format(new Date()) + s + (s.endsWith("\n") ? "" : "\n")); } }
        catch (IOException e) { Log.w(TAG, "log", e); }
    }

    /** A background script from the widget or a shortcut: runs in a thread; a notification says how it ended. */
    static void background(Context c, Script s) {
        Context app = c.getApplicationContext();
        new Thread(() -> { Result r = run(app, s, Collections.emptyList(), 0);
            String text = r.error != null ? r.error : ("exit " + r.code + (r.out.isEmpty() && r.err.isEmpty() ? "" : ": " + tail(r.out + r.err, 400)));
            Bridge.notify(app, s.name.substring(s.name.indexOf('/') + 1) + (r.code == 0 ? " finished" : " failed"), text, PendingIntent.getActivity(app, 0, new Intent(app, Main.class), PendingIntent.FLAG_IMMUTABLE), ("task" + s.name).hashCode());
        }, "task " + s.name).start();
    }
    static String tail(String s, int n) { s = s.trim(); return s.length() <= n ? s : "…" + s.substring(s.length() - n); }

    /** The boot scripts, one after another (each may start a service with nbsv or a job of its own and end). */
    static void boot(Context c) {
        List<Script> all = list(c, BOOT, false); if (all.isEmpty()) return;
        Log.i(TAG, "boot: " + all.size() + " script(s)");
        for (Script s : all) { Result r = run(c, s, Collections.emptyList(), 10 * 60_000L); if (r.code != 0) Log.w(TAG, "boot script " + s.name + ": " + (r.error != null ? r.error : "exit " + r.code)); }
    }
}
