package org.nixbox;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.util.Base64;
import android.util.Log;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

/**
 * Linux programs ask Android for things through this: the commands clip-copy, clip-paste, open (xdg-open), share, notify and battery in
 * /usr/bin talk to it over a local TCP socket (bash's /dev/tcp, so they need no extra program). Only 127.0.0.1, and every request carries a
 * secret the app writes into the Linux system at each start (/var/lib/nixbox/bridge, mode 600): other apps on the phone cannot use it.
 * A request is one line, "SECRET COMMAND ARG..." with each argument base64; the answer is one line, "OK BASE64" or "ERR MESSAGE".
 */
final class Bridge {
    static final String TAG = "nixbox-bridge";
    private static ServerSocket server;
    private static String secret;

    static synchronized void start(Context c, String root) {
        if (server != null) { publish(root); return; }
        try {
            server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            byte[] b = new byte[24]; new SecureRandom().nextBytes(b); secret = Base64.encodeToString(b, Base64.NO_WRAP | Base64.URL_SAFE);
            publish(root);
            Context app = c.getApplicationContext();
            Thread t = new Thread(() -> { while (true) { try { Socket s = server.accept(); new Thread(() -> serve(app, root, s), "bridge-call").start(); } catch (IOException e) { Log.w(TAG, "accept", e); return; } } }, "bridge");
            t.setDaemon(true); t.start();
            Log.i(TAG, "listening on 127.0.0.1:" + server.getLocalPort());
        } catch (IOException e) { Log.e(TAG, "cannot start", e); }
    }
    /** Where Linux finds the bridge; written again after each start of init, which empties /run. */
    static synchronized void publish(String root) {
        if (server == null) return;
        try { File f = new File(root, "var/lib/nixbox/bridge"); Box.write(f, server.getLocalPort() + " " + secret + "\n"); f.setReadable(false, false); f.setReadable(true, true); f.setWritable(false, false); f.setWritable(true, true); }
        catch (IOException e) { Log.w(TAG, "publish", e); }
    }

    private static void serve(Context c, String root, Socket s) {
        try (Socket so = s; BufferedReader in = new BufferedReader(new InputStreamReader(so.getInputStream(), StandardCharsets.US_ASCII), 1 << 16);
             Writer out = new OutputStreamWriter(so.getOutputStream(), StandardCharsets.UTF_8)) {
            so.setSoTimeout(30000);     // reading the request; the answer may take minutes (a dialog, speech)
            String line = readLine(in, 8 << 20); if (line == null) return;
            String[] w = line.trim().split(" ");
            if (w.length < 2 || !constantEquals(w[0], secret)) { out.write("ERR not allowed\n"); return; }
            List<String> a = new ArrayList<>(); for (int i = 2; i < w.length; i++) a.add(w[i].equals("-") ? "" : new String(Base64.decode(w[i], Base64.DEFAULT), StandardCharsets.UTF_8));
            String r;
            try { r = call(c, root, w[1], a); out.write("OK " + Base64.encodeToString(r.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP) + "\n"); }
            catch (Exception e) { out.write("ERR " + String.valueOf(e.getMessage()).replace('\n', ' ') + "\n"); }
        } catch (IOException e) { Log.w(TAG, "call", e); }
    }
    private static String readLine(BufferedReader in, int max) throws IOException {
        StringBuilder b = new StringBuilder(); for (int ch; (ch = in.read()) >= 0; ) { if (ch == '\n') return b.toString(); if (b.length() >= max) throw new IOException("request too long"); b.append((char) ch); }
        return b.length() > 0 ? b.toString() : null;
    }
    private static boolean constantEquals(String a, String b) { if (a == null || b == null || a.length() != b.length()) return false; int d = 0; for (int i = 0; i < a.length(); i++) d |= a.charAt(i) ^ b.charAt(i); return d == 0; }

    /** Runs a call on the main thread (Android's clipboard and activities want it) and waits for its answer. */
    private static String onMain(java.util.concurrent.Callable<String> f) throws Exception {
        Object[] r = new Object[2]; java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> { try { r[0] = f.call(); } catch (Exception e) { r[1] = e; } done.countDown(); });
        if (!done.await(20, java.util.concurrent.TimeUnit.SECONDS)) throw new IOException("Android did not answer");
        if (r[1] != null) throw (Exception) r[1]; return (String) r[0];
    }

    static String call(Context c, String root, String cmd, List<String> a) throws Exception {
        switch (cmd) {
        case "copy": { String t = a.isEmpty() ? "" : a.get(0); return onMain(() -> { c.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("NixBox", t)); return ""; }); }
        case "paste": return onMain(() -> {
            // Android 10 and later give the clipboard only to the app on screen: NixBox has to be open
            ClipData d = c.getSystemService(ClipboardManager.class).getPrimaryClip();
            if (d == null) { if (!Main.visible) throw new IOException("the clipboard can be read only while NixBox is on screen"); return ""; }
            if (d.getItemCount() == 0) return ""; CharSequence t = d.getItemAt(0).coerceToText(c); return t == null ? "" : t.toString(); });
        case "open": case "share": {
            if (a.isEmpty()) throw new IOException("usage: " + cmd + " URL|FILE");
            String what = a.get(0), cwd = a.size() > 1 ? a.get(1) : "/home/nixbox"; Intent i; Uri u; String type;
            if (what.matches("(?i)^(https?|ftp|mailto|tel|geo|market|intent):.*")) { u = Uri.parse(what); type = null; }
            else { File f = Shared.guest(root, what.startsWith("/") ? what : cwd + "/" + what); if (!f.exists()) throw new FileNotFoundException(what + ": no such file");
                u = Shared.uri(c, root, f); type = mime(f.getName()); }
            if (cmd.equals("open")) { i = new Intent(Intent.ACTION_VIEW); if (type != null) i.setDataAndType(u, type); else i.setData(u); }
            else { i = new Intent(Intent.ACTION_SEND); if (type == null) { i.setType("text/plain"); i.putExtra(Intent.EXTRA_TEXT, what); } else { i.setType(type); i.putExtra(Intent.EXTRA_STREAM, u); i.setClipData(ClipData.newRawUri("", u)); }
                i = Intent.createChooser(i, "Share"); }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent go = i; return onMain(() -> {
                // Android 10+ lets an app start an activity only while it is on screen; otherwise the notification carries it
                if (Main.visible) { try { c.startActivity(go); } catch (ActivityNotFoundException e) { throw new IOException("no app on this phone opens it"); } return ""; }
                notify(c, "NixBox: " + cmd, what, PendingIntent.getActivity(c, what.hashCode(), go, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT), what.hashCode()); return "sent as a notification (NixBox is not on screen)"; });
        }
        case "notify": {
            String title = a.isEmpty() ? "NixBox" : a.get(0), text = a.size() > 1 ? a.get(1) : ""; int id = a.size() > 2 ? parse(a.get(2), 0) : 0;
            Intent open = new Intent(c, Main.class); notify(c, title, text, PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE), id == 0 ? (title + text).hashCode() : id); return "";
        }
        case "battery": {
            Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); if (b == null) throw new IOException("no battery information");
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100), st = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1), plug = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            String status = st == BatteryManager.BATTERY_STATUS_CHARGING ? "charging" : st == BatteryManager.BATTERY_STATUS_FULL ? "full" : st == BatteryManager.BATTERY_STATUS_DISCHARGING ? "discharging" : st == BatteryManager.BATTERY_STATUS_NOT_CHARGING ? "not charging" : "unknown";
            PowerManager pm = c.getSystemService(PowerManager.class);
            return "percent: " + (level < 0 ? "?" : Math.round(level * 100f / scale)) + "\nstatus: " + status + "\nplugged: " + (plug == BatteryManager.BATTERY_PLUGGED_AC ? "ac" : plug == BatteryManager.BATTERY_PLUGGED_USB ? "usb" : plug == BatteryManager.BATTERY_PLUGGED_WIRELESS ? "wireless" : "no")
                + "\ntemperature: " + b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0 + " C\nvoltage: " + b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000.0 + " V\npower saver: " + (pm.isPowerSaveMode() ? "on" : "off")
                + "\nbattery optimization for NixBox: " + (pm.isIgnoringBatteryOptimizations(c.getPackageName()) ? "off (unrestricted)" : "on") + "\n";
        }
        case "ping": return "pong";
        }
        String r = Api.call(c, root, cmd, a); if (r != null) return r;
        throw new IOException("unknown command " + cmd);
    }
    private static int parse(String s, int d) { try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return d; } }
    static String mime(String name) { int dot = name.lastIndexOf('.'); String t = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT)); return t != null ? t : "application/octet-stream"; }
    static void notify(Context c, String title, String text, PendingIntent tap, int id) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("linux", "Notifications from Linux programs", NotificationManager.IMPORTANCE_DEFAULT));
        Notification n = new Notification.Builder(c, "linux").setSmallIcon(R.drawable.icon).setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(tap).setAutoCancel(true).build();
        nm.notify("linux", id, n);
    }
}
