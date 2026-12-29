package org.nixbox;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.*;
import android.os.*;
import java.lang.Process;
import android.system.Os;
import android.util.Log;
import android.widget.Toast;
import com.termux.terminal.TerminalSession;
import java.io.*;
import java.net.InetAddress;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

/**
 * Keeps Linux running in a foreground service: unpacks it once (downloading it from the GitHub releases of NixBox-CLI-A31),
 * starts its init (/usr/lib/nixbox/init, which runs the nbsv services), restarts the init when it is killed, keeps the DNS
 * servers in /etc/resolv.conf, and holds the terminal sessions while the activity comes and goes.
 */
public class Box extends Service {
    static final String TAG = "nixbox";
    /** The terminal sessions; touched on the main thread only. */
    static final List<TerminalSession> sessions = new ArrayList<>();
    static volatile String status = "";
    private static final Object lock = new Object();
    private static volatile boolean ready, failed, stopping;
    private static volatile Process init;
    private static Thread thread;
    private static boolean update; private static volatile boolean bootPending;
    /** Something the terminal says once before the shell (an update that did not happen). */
    static volatile String notice;
    static Context app;
    private static PowerManager.WakeLock wake; private static android.net.wifi.WifiManager.WifiLock wifi;
    /** Whether the phone is kept awake for Linux (the menu's "Keep running"): long jobs, sshd and downloads go on with the screen off. */
    static boolean wakeLocked() { return wake != null && wake.isHeld(); }

    static String root(Context c) { return "/data/data/" + c.getPackageName() + "/r"; }
    static String lib(Context c, String n) { return c.getApplicationInfo().nativeLibraryDir + "/lib" + n + ".so"; }
    static void say(String s) { synchronized (lock) { status = s; lock.notifyAll(); } if (!s.isEmpty()) Log.i(TAG, s); }
    /** Whether Linux is installed. */
    static boolean installed(Context c) { return new File(root(c), ".complete").exists() || new File(root(c) + ".old/.complete").exists(); }
    static String version(Context c) { String v = Device.read(root(c) + "/usr/lib/nixbox/version"); return v.isEmpty() ? "?" : v; }
    static boolean running() { return ready && init != null; }

    static void begin(Context c, boolean wantUpdate) {
        app = c.getApplicationContext(); update = wantUpdate;
        Intent i = new Intent(c, Box.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i, int flags, int id) {
        app = getApplicationContext();
        if (i != null && "stop".equals(i.getAction())) { stop(); return START_NOT_STICKY; }
        if (i != null && "boot".equals(i.getAction())) bootPending = true;     // the phone started: run the boot scripts once Linux is ready
        if (i != null && ("lock".equals(i.getAction()) || "unlock".equals(i.getAction()))) Extras.prefs(this).edit().putBoolean("wakeLock", "lock".equals(i.getAction())).apply();
        keepAwake(Extras.wakeLock(this));
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("run", "Linux is running", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent end = PendingIntent.getService(this, 1, new Intent(this, Box.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        boolean awake = wakeLocked();
        PendingIntent toggle = PendingIntent.getService(this, 2, new Intent(this, Box.class).setAction(awake ? "unlock" : "lock"), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "run").setSmallIcon(R.drawable.icon).setContentTitle("NixBox CLI").setContentText(awake ? "Linux is running, the phone is kept awake" : "Linux is running")
            .setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null, awake ? "Allow sleep" : "Keep awake", toggle).build())
            .addAction(new Notification.Action.Builder(null, "Shut down", end).build()).build();
        // Android 14 wants a type for every foreground service; Android 11 to 13 take the one in the manifest
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE); else startForeground(1, n);
        synchronized (Box.class) { if (thread == null) { stopping = false; thread = new Thread(this::run, "linux"); thread.start(); } }
        return START_NOT_STICKY;
    }

    /** Ends Linux: the sessions, the services (TERM to init), then everything the app's user still runs. */
    /** A partial wake lock (the CPU runs with the screen off) and a Wi-Fi lock; Samsung's sleeping apps need the battery exemption too. */
    private void keepAwake(boolean on) {
        synchronized (Box.class) {
            if (on && !wakeLocked()) {
                wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nixbox:linux"); wake.setReferenceCounted(false); wake.acquire();
                android.net.wifi.WifiManager wm = getApplicationContext().getSystemService(android.net.wifi.WifiManager.class);
                if (wm != null) { wifi = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "nixbox:linux"); wifi.setReferenceCounted(false); wifi.acquire(); }
                Log.i(TAG, "kept awake");
            } else if (!on) { if (wake != null && wake.isHeld()) wake.release(); if (wifi != null && wifi.isHeld()) wifi.release(); wake = null; wifi = null; }
        }
    }
    void stop() {
        stopping = true; keepAwake(false); for (TerminalSession s : new ArrayList<>(sessions)) s.finishIfRunning();
        Process p = init; init = null; ready = false; if (p != null) p.destroy();
        stopForeground(true); stopSelf();
        new Handler(Looper.getMainLooper()).postDelayed(() -> { killAll(); android.os.Process.killProcess(android.os.Process.myPid()); }, 800);
    }
    /** Everything Linux started runs as this app; end all of it but ourselves, and look again: a program can start another one meanwhile. */
    static void killAll() {
        int me = android.os.Process.myPid(); for (int i = 0; i < 40; i++) {
            File[] all = new File("/proc").listFiles(); if (all == null) return; int left = 0;
            for (File f : all) try { int pid = Integer.parseInt(f.getName()); if (pid != me && Os.stat(f.getPath()).st_uid == android.os.Process.myUid() && !Device.read(f + "/stat").matches("(?s).*\\) [ZX] .*")) { left++; Os.kill(pid, 9); } } catch (Exception e) { }
            if (left == 0) return; SystemClock.sleep(25); }
        Log.w(TAG, "some programs of Linux do not end");
    }

    /**
     * Waits until Linux is ready, printing each new status line through out. False when it could not start (the reason was printed).
     * Called on a session's starter thread.
     */
    static boolean await(Consumer<String> out, long timeoutMs) {
        long end = SystemClock.uptimeMillis() + timeoutMs; String shown = null;
        synchronized (lock) {
            while (!ready && !failed) {
                if (!status.equals(shown)) { shown = status; if (!shown.isEmpty()) out.accept(shown); }
                long left = end - SystemClock.uptimeMillis(); if (left <= 0) { out.accept("Linux did not become ready in " + timeoutMs / 1000 + " s"); return false; }
                try { lock.wait(Math.min(left, 500)); } catch (InterruptedException e) { return false; }
            }
            if (failed && !status.equals(shown)) out.accept(status);
        }
        return ready;
    }

    private void run() {
        String r = root(this);
        try {
            killAll();
            long need = installed(this) ? 0 : 600_000_000L;
            List<String> checks = Device.checks(this, need); write(new File(getFilesDir(), "compat.txt"), String.join("\n", checks) + "\n");
            for (String c : checks) Log.i(TAG, "check: " + c);
            if (Device.failed(checks)) { StringBuilder s = new StringBuilder("This phone cannot run NixBox CLI:"); for (String c : checks) if (c.startsWith("FAIL")) s.append("\r\n  ").append(c); failed = true; say(s.toString()); return; }
            Swap.settle(new File(r)); if (update && new File(r, ".complete").exists()) replace(r); else if (!new File(r, ".complete").exists()) unpack(r);
            dns(r); stand_ins(r);
            for (int tries = 0; !stopping; tries++) {
                long began = SystemClock.uptimeMillis(); new File(r, "run/nixbox/ready").delete(); new File(r, "run/nixbox").mkdirs(); new File(r, "var/log/nixbox").mkdirs();
                ProcessBuilder b = new ProcessBuilder(lib(this, "nixbox"), r, "0", "/", "/usr/lib/nixbox/init"); b.redirectErrorStream(true);
                Map<String, String> e = b.environment(); e.clear(); e.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/bin"); e.put("TZ", TimeZone.getDefault().getID());
                if (new File(r, "debug").exists()) e.put("NIXBOX_DEBUG", "1");
                say(tries == 0 ? "" : "Restarting Linux (its init ended)...");
                Process p = b.start(); init = p;
                Thread log = new Thread(() -> { try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) { for (String l; (l = in.readLine()) != null; ) Log.i(TAG, "init: " + l); } catch (IOException ignored) { } }, "init-log"); log.start();
                for (int i = 0; i < 300 && !new File(r, "run/nixbox/ready").exists() && p.isAlive(); i++) SystemClock.sleep(100);
                if (p.isAlive() && new File(r, "run/nixbox/ready").exists()) { Bridge.start(this, r); synchronized (lock) { ready = true; failed = false; status = ""; lock.notifyAll(); } Log.i(TAG, "Linux is ready");
                    if (bootPending) { bootPending = false; Context app = getApplicationContext(); new Thread(() -> Scripts.boot(app), "boot-scripts").start(); } }
                int code = p.waitFor(); ready = false; init = null;
                if (stopping) break;
                Log.w(TAG, "init ended with code " + code);
                if (SystemClock.uptimeMillis() - began < 10000 && tries >= 2) { failed = true; say("Linux ended three times within seconds (code " + code + "). See " + r + "/var/log/nixbox/init.log"); break; }
            }
        } catch (Exception e) { Log.e(TAG, "start", e); failed = true; say("Could not start Linux: " + e.getMessage()); }
        synchronized (Box.class) { thread = null; }
    }

    /** What Android hides from apps, where Linux programs look for it: the name of the phone (device tree model). */
    private static void stand_ins(String r) throws IOException {
        write(new File(r + "/usr/lib/nixbox/proc/device-tree/model"), Build.MANUFACTURER + " " + Build.MODEL + "\n");
    }
    static void write(File f, String s) throws IOException { File d = f.getParentFile(); if (d != null) d.mkdirs(); try (FileOutputStream o = new FileOutputStream(f)) { o.write(s.getBytes("UTF-8")); } }

    private void unpack(String r) throws Exception { unpack(r, false); }
    private void unpack(String r, boolean keep) throws Exception {
        say("Unpacking Linux"); File f = new File(getFilesDir(), "rootfs.tar.zst"); if (!f.canRead()) f = new File(getExternalFilesDir(null), "rootfs.tar.zst"); long total; InputStream in;
        if (f.canRead()) { in = new FileInputStream(f); total = f.length(); }
        else { InputStream a; long n0; try { android.content.res.AssetFileDescriptor d = getAssets().openFd("rootfs.tar.zst"); n0 = d.getLength(); a = d.createInputStream(); } catch (FileNotFoundException e) { f = download(); n0 = f.length(); a = new FileInputStream(f); } total = n0; in = a; }
        new File(r).mkdirs(); Process p = new ProcessBuilder(lib(this, "unpack"), "-", r).redirectErrorStream(true).start(); byte[] buf = new byte[1 << 20]; long done = 0; int n, last = -1;
        try (OutputStream out = p.getOutputStream()) { while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); done += n; int c = (int) (done * 100 / total); if (c != last && c % 5 == 0) say("Unpacking Linux: " + (last = c) + "%"); } } catch (IOException e) { Log.e(TAG, "unpack", e); }
        in.close(); String err = new String(Device.readAll(p.getInputStream())); int code = p.waitFor(); if (code != 0) throw new IOException("unpacking Linux failed with code " + code + (err.trim().isEmpty() ? "" : "\n" + err.trim()));
        new File(getFilesDir(), "rootfs.tar.zst").delete(); if (!keep) new File(r, ".complete").createNewFile();
    }
    /** The newest Linux of NixBox-CLI-A31 on GitHub, into the app's own files. */
    private File download() throws IOException {
        say("Looking for Linux on GitHub (Ahuracode/NixBox-CLI-A31)"); Release l = Release.latest(this, "rootfs"); // the download, Linux unpacked from it (latest.json says how big), and room to work: 0.3.1 asked for size * 7 + 200 MB, 769 MB,
        // which a Galaxy A31 with 712 MB free could not give although 570 MB were enough
        long free = getFilesDir().getUsableSpace(), need = l.size + l.extracted + 120_000_000L;
        if (free < need) throw new IOException("Linux needs " + need / 1000_000 + " MB of free storage, and " + free / 1000_000 + " MB are free");
        File f = new File(getFilesDir(), "rootfs.tar.zst"); int[] last = { -1 }; l.get(f, p -> { if (p != last[0] && p % 5 == 0) { last[0] = p; say("Downloading Linux " + l.version + ": " + p + "% of " + Math.round(l.size / 1e6) + " MB"); } }); return f;
    }
    private void replace(String r) throws Exception {
        File old = new File(r + ".old");
        // before the old system is put aside, nothing is lost: a failure here (no network, too little storage) starts the old Linux
        File saved;
        try { if (!new File(getFilesDir(), "rootfs.tar.zst").canRead()) download();     // a file the user chose (Install Linux from a file), or the newest release
              say("Backing up your home folder first"); saved = Backup.auto(this); }
        catch (Exception e) { Log.e(TAG, "update", e); new File(getFilesDir(), "rootfs.tar.zst").delete(); String m = "Linux was not updated: " + e.getMessage() + ". Your Linux starts as it was.";
              notice = m; new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(this, m, Toast.LENGTH_LONG).show()); return; }
        Log.i(TAG, saved == null ? "no backup before the update" : "backup before the update: " + saved);
        Swap.move(new File(r), old, "cannot put the old system aside");
        try {
            unpack(r, true); say("Keeping your files"); for (String s : new String[] { "etc/passwd", "etc/shadow", "etc/group", "etc/gshadow", "etc/hostname", "etc/machine-id", "etc/localtime" }) copy(old, r, s);
            String[] keys = new File(old, "etc/ssh").list((d, n) -> n.startsWith("ssh_host_")); if (keys != null) for (String s : keys) copy(old, r, "etc/ssh/" + s);
            File[] en = new File(old, "etc/nixbox/sv").listFiles(); if (en != null) for (File d : en) if (new File(d, "enabled").exists() && new File(r, "etc/nixbox/sv/" + d.getName()).isDirectory()) new File(r, "etc/nixbox/sv/" + d.getName() + "/enabled").createNewFile();
            killAll(); Swap.home(old, new File(r), m -> Log.w(TAG, m)); new File(r, ".complete").createNewFile();
        } catch (Exception e) { Log.e(TAG, "replace", e); killAll(); Swap.settle(new File(r)); throw e; }
        Swap.settle(new File(r));
    }
    private static void copy(File from, String to, String name) throws IOException { Path a = new File(from, name).toPath(), b = Paths.get(to, name); if (Files.exists(a, LinkOption.NOFOLLOW_LINKS)) Files.copy(a, b, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS); }
    private void dns(String r) {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() { @Override public void onLinkPropertiesChanged(Network n, LinkProperties p) {
            StringBuilder s = new StringBuilder(); for (InetAddress a : p.getDnsServers()) if (!a.isLinkLocalAddress()) s.append("nameserver ").append(a.getHostAddress()).append('\n');
            if (s.length() == 0) s.append("nameserver 1.1.1.1\nnameserver 8.8.8.8\n"); try { Files.write(Paths.get(r, "etc/resolv.conf"), s.toString().getBytes()); } catch (IOException e) { Log.w(TAG, "dns", e); } } });
    }

    /** Starts a login shell as the user nixbox on a new pseudo terminal, after the banner and once Linux is ready. */
    /** The login shell of the user nixbox, from /etc/passwd (zsh since 0.3.0; chsh changes it); bash when it names nothing that exists. */
    static String loginShell(Context c) {
        String r = root(c);
        for (String l : Device.read(r + "/etc/passwd").split("\n")) { String[] f = l.split(":", -1);
            if (f.length >= 7 && f[0].equals("nixbox") && f[6].startsWith("/") && !f[6].contains("..") && new File(r + f[6]).exists()) return f[6]; }
        return "/bin/bash";
    }
    static TerminalSession.Starter shell(Context c, int number) { return shell(c, number, null); }
    /** script: a script of ~/.shortcuts (Linux path) to run in this terminal instead of an interactive shell; Enter closes it after. */
    static TerminalSession.Starter shell(Context c, int number, String script) {
        return (session, rows, cols) -> {
            session.appendLocal(Device.banner());
            session.appendLocal("Initializing Linux...\r\n");
            if (!await(s -> session.appendLocal("  " + s.replace("\n", "\r\n") + "\r\n"), 15 * 60_000L)) return null;
            String n = notice; if (n != null) { notice = null; session.appendLocal("\033[33m" + n + "\033[0m\r\n"); }
            session.appendLocal("Starting shell...\r\n\r\n");
            String r = root(c);
            String sh = loginShell(c);
            List<String> cmd = new ArrayList<>(Arrays.asList(lib(c, "nbpty"), "" + rows, "" + cols, lib(c, "nixbox"), r, "1000", "/home/nixbox"));
            if (script != null)    // a shortcut: the script, then a line saying how it ended
                cmd.addAll(Arrays.asList("/bin/bash", "--login", "-c", "if [ -x \"$0\" ]; then \"$0\"; else bash \"$0\"; fi; c=$?; printf '\\n\\033[2m[%s ended with %d; Enter closes this tab]\\033[0m' \"${0##*/}\" $c", script));
            // tmux: the session lives on when its tab is closed; a tab with the same number returns to it
            else if (Extras.tmux(c)) cmd.addAll(Arrays.asList(sh, "--login", "-c", "command -v tmux >/dev/null || { echo 'Installing tmux...'; pkg i tmux; }; command -v tmux >/dev/null && exec tmux new-session -A -s tab" + number + "; exec " + sh + " --login"));
            else cmd.addAll(Arrays.asList(sh, "--login"));
            ProcessBuilder b = new ProcessBuilder(cmd);
            Map<String, String> e = b.environment(); e.clear();
            e.put("HOME", "/home/nixbox"); e.put("USER", "nixbox"); e.put("LOGNAME", "nixbox"); e.put("SHELL", sh);
            e.put("TERM", "xterm-256color"); e.put("COLORTERM", "truecolor"); e.put("LANG", "en_US.UTF-8"); e.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/bin");
            e.put("TZ", TimeZone.getDefault().getID()); e.put("NIXBOX_SESSION", "" + number);
            if (new File(r, "debug").exists()) e.put("NIXBOX_DEBUG", "1");
            b.redirectErrorStream(true);
            return b.start();
        };
    }
}
