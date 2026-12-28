package org.nixbox;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.media.*;
import android.net.*;
import android.os.*;
import android.app.Service;
import java.lang.Process;
import android.system.Os;
import android.util.Log;
import java.io.*;
import java.net.InetAddress;
import java.nio.file.*;

/** Keeps the Linux system running: unpacks it once, starts it, and gives it the phone's sound, microphone and DNS. */
public class Box extends Service {
    static final String TAG = "nixbox";
    static volatile String status = ""; static volatile Runnable onStatus; static volatile Process linux;
    static String root(Context c) { return "/data/data/" + c.getPackageName() + "/r"; }
    static void say(String s) { status = s; Log.i(TAG, s); Runnable r = onStatus; if (r != null) new Handler(Looper.getMainLooper()).post(r); }
    private String lib(String n) { return getApplicationInfo().nativeLibraryDir + "/lib" + n + ".so"; }

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && "stop".equals(i.getAction())) { stop(); return START_NOT_STICKY; }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("run", "Linux is running", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent end = PendingIntent.getService(this, 1, new Intent(this, Box.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "run").setSmallIcon(R.drawable.icon).setContentTitle("NixBox").setContentText("Linux is running").setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null, "Shut down", end).build()).build();
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        if (checkSelfPermission("android.permission.RECORD_AUDIO") == PackageManager.PERMISSION_GRANTED) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        if (checkSelfPermission("android.permission.CAMERA") == PackageManager.PERMISSION_GRANTED) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
        try { startForeground(1, n, type); } catch (RuntimeException e) { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE); }
        if (thread == null) { thread = new Thread(this::run, "linux"); thread.start(); }
        return START_NOT_STICKY;
    }
    private static Thread thread;
    private void stop() { Process p = linux; linux = null; if (p != null) p.destroy(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); new Handler(Looper.getMainLooper()).postDelayed(() -> { killAll(); android.os.Process.killProcess(android.os.Process.myPid()); }, 300); }
    /** Everything Linux started runs as this app; end all of it but ourselves. */
    private static void killAll() { File[] all = new File("/proc").listFiles(); if (all == null) return; int me = android.os.Process.myPid(); for (File f : all) try { int pid = Integer.parseInt(f.getName()); if (pid != me && Os.stat(f.getPath()).st_uid == android.os.Process.myUid()) Os.kill(pid, 9); } catch (Exception e) { } }

    private void run() {
        try {
            String r = root(this); killAll();
            if (!new File(r, ".complete").exists()) unpack(r);
            dns(r); say("Starting Linux");
            for (String d : new String[] { "run/nixbox", "var/log/nixbox" }) new File(r, d).mkdirs();
            for (String f : new String[] { "speaker", "mic-wanted" }) { File p = new File(r + "/run/nixbox/" + f); if (!p.exists()) Os.mkfifo(p.getPath(), 0600); }
            for (String f : new String[] { "video0", "video1" }) new File(r + "/dev/" + f).createNewFile();
            chip(r);
            if (!Native.listen(r + "/run/nixbox/display")) throw new IOException("cannot listen for the desktop");
            Clip.start(getApplicationContext(), r);
            new Thread(() -> speaker(r), "speaker").start(); new Thread(() -> mic(r), "mic").start(); new Thread(new Cameras(this, r), "cameras").start();
            ProcessBuilder b = new ProcessBuilder(lib("nixbox"), r, "0", "/", "/usr/lib/nixbox/init"); b.redirectErrorStream(true); b.environment().clear();
            b.environment().put("NIXBOX_DPI", "" + getResources().getDisplayMetrics().densityDpi); if (new File(r, "debug").exists()) b.environment().put("NIXBOX_DEBUG", "1");
            Process p = b.start(); linux = p; say("");
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) { for (String l; (l = in.readLine()) != null;) Log.i(TAG, l); }
            int code = p.waitFor(); if (linux == p) say("Linux ended with code " + code);
        } catch (Exception e) { Log.e(TAG, "start", e); say("Could not start: " + e.getMessage()); }
        thread = null;
    }
    /** The names of the chip and of the phone, where Linux programs look for them; Android hides the real files. */
    private static void chip(String r) throws IOException {
        String maker = android.os.Build.SOC_MANUFACTURER; if (maker.equals("QTI")) maker = "Qualcomm";
        String[][] all = { { "sys/devices/soc0/family", maker }, { "sys/devices/soc0/machine", android.os.Build.SOC_MODEL }, { "proc/device-tree/model", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL } };
        for (String[] f : all) if (!f[1].equals(android.os.Build.UNKNOWN)) { File p = new File(r + "/usr/lib/nixbox/" + f[0]); p.getParentFile().mkdirs(); Files.write(p.toPath(), (f[1] + "\n").getBytes()); }
    }
    private void unpack(String r) throws Exception {
        say("Unpacking Linux"); File f = new File(getFilesDir(), "rootfs.tar.zst"); if (!f.canRead()) f = new File(getExternalFilesDir(null), "rootfs.tar.zst"); long total; InputStream in;
        if (f.canRead()) { in = new FileInputStream(f); total = f.length(); }
        else { android.content.res.AssetFileDescriptor a = getAssets().openFd("rootfs.tar.zst"); total = a.getLength(); in = a.createInputStream(); }
        new File(r).mkdirs(); Process p = new ProcessBuilder(lib("unpack"), "-", r).redirectErrorStream(true).start(); byte[] buf = new byte[1 << 20]; long done = 0; int n, last = -1;
        try (OutputStream out = p.getOutputStream()) { while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); done += n; int c = (int) (done * 100 / total); if (c != last) say("Unpacking Linux: " + (last = c) + "%"); } } catch (IOException e) { Log.e(TAG, "unpack", e); }
        in.close(); String err = new String(p.getInputStream().readAllBytes()); if (p.waitFor() != 0) throw new IOException(err.isEmpty() ? "unpacking failed" : err);
        new File(r, ".complete").createNewFile();
    }
    private void dns(String r) {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() { @Override public void onLinkPropertiesChanged(Network n, LinkProperties p) {
            StringBuilder s = new StringBuilder(); for (InetAddress a : p.getDnsServers()) if (!a.isLinkLocalAddress()) s.append("nameserver ").append(a.getHostAddress()).append('\n');
            if (s.length() == 0) s.append("nameserver 1.1.1.1\n"); try { Files.write(Paths.get(r, "etc/resolv.conf"), s.toString().getBytes()); } catch (IOException e) { Log.w(TAG, "dns", e); } } });
    }
    /** A pipe holds 64 KB, a third of a second of sound, which would all be delay: 8 KB is 43 ms. */
    private static void small(FileDescriptor f) { try { Os.fcntlInt(f, 1031 /* F_SETPIPE_SZ */, 8192); } catch (Exception e) { Log.w(TAG, "pipe", e); } }
    private void speaker(String r) {
        int rate = 48000, min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack t = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(min * 2).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
        byte[] b = new byte[3840]; long quiet = 0; boolean playing = false; android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        // read-write, so that the pipe never ends when PulseAudio restarts
        try (RandomAccessFile f = new RandomAccessFile(r + "/run/nixbox/speaker", "rw")) { small(f.getFD()); for (;;) {
            f.readFully(b); boolean silent = true; for (byte x : b) if (x != 0) { silent = false; break; }
            quiet = silent ? quiet + b.length : 0; if (quiet > rate * 4 * 2L) { if (playing) { t.pause(); t.flush(); playing = false; } continue; }
            if (!playing) { t.play(); playing = true; } t.write(b, 0, b.length); } } catch (IOException e) { Log.w(TAG, "speaker", e); }
    }
    private volatile boolean micOn;
    /** The microphone is on only while a Linux program records. */
    private void mic(String r) {
        try (RandomAccessFile f = new RandomAccessFile(r + "/run/nixbox/mic-wanted", "rw")) { for (int c; (c = f.read()) >= 0;) {
            if (c == '0') micOn = false; else if (c == '1' && !micOn) { micOn = true; new Thread(() -> record(r), "record").start(); } } } catch (IOException e) { Log.w(TAG, "mic", e); }
    }
    @android.annotation.SuppressLint("MissingPermission") private void record(String r) {
        int rate = 48000, size = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2; byte[] b = new byte[1920]; AudioRecord a = null;
        try (FileOutputStream f = new FileOutputStream(r + "/run/nixbox/mic")) { small(f.getFD()); a = new AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size); a.startRecording(); while (micOn) { int n = a.read(b, 0, b.length); if (n > 0) f.write(b, 0, n); } } catch (Exception e) { Log.w(TAG, "record", e); } finally { if (a != null) a.release(); micOn = false; }
    }
}
