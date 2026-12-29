package org.nixbox;

import android.content.Context;
import android.os.Build;
import android.os.StatFs;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** What the phone is (for the banner) and whether it can run NixBox CLI (runtime compatibility checks). Only real, measured values. */
final class Device {
    private Device() { }

    static String read(String path) {
        try (InputStream in = new FileInputStream(path)) { return new String(readAll(in), StandardCharsets.UTF_8).trim(); } catch (IOException | RuntimeException e) { return ""; }
    }
    static byte[] readAll(InputStream in) throws IOException { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192]; for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); return o.toByteArray(); }

    /** An Android system property, through the getprop tool (no hidden API). */
    static String prop(String name) {
        try { Process p = new ProcessBuilder("/system/bin/getprop", name).redirectErrorStream(true).start(); String v = new String(readAll(p.getInputStream()), StandardCharsets.UTF_8).trim(); p.waitFor(); return v; }
        catch (IOException | InterruptedException e) { return ""; }
    }

    static String model() {
        String m = Build.MODEL, n = known(m);
        return n == null ? m : m + " (" + n + ")";
    }
    private static String known(String model) {
        if (model.startsWith("SM-A315")) return "Samsung Galaxy A31";
        return null;
    }

    /** The system on a chip: Build.SOC_* exists from Android 12; before, the board platform property (mt6768 on the Galaxy A31). */
    static String soc() {
        String id = "", maker = "";
        if (Build.VERSION.SDK_INT >= 31) { id = Build.SOC_MODEL; maker = Build.SOC_MANUFACTURER; }
        if (id.isEmpty() || id.equals(Build.UNKNOWN)) id = prop("ro.soc.model");
        if (id.isEmpty()) id = prop("ro.board.platform");
        if (id.isEmpty()) id = Build.HARDWARE;
        String low = id.toLowerCase(Locale.ROOT), name = null;
        if (low.equals("mt6768")) name = "MediaTek Helio P65";
        if (name == null && (maker.isEmpty() || maker.equals(Build.UNKNOWN)) && low.startsWith("mt")) maker = "MediaTek";
        String up = id.toUpperCase(Locale.ROOT);
        return name != null ? name + " (" + up + ")" : ((maker.isEmpty() || maker.equals(Build.UNKNOWN) ? "" : maker + " ") + up);
    }

    /** "8 cores: 2 x 2.0 GHz + 6 x 1.7 GHz", from the kernel's cpufreq files where Android shows them. */
    static String cores() {
        int n = Runtime.getRuntime().availableProcessors(); TreeMap<Long, Integer> by = new TreeMap<>(Collections.reverseOrder());
        for (int i = 0; i < 16; i++) { String f = read("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq"); if (f.isEmpty()) continue; try { by.merge(Long.parseLong(f), 1, Integer::sum); } catch (NumberFormatException e) { } }
        StringBuilder s = new StringBuilder(n + " cores");
        if (!by.isEmpty()) { s.append(": "); boolean first = true; for (Map.Entry<Long, Integer> e : by.entrySet()) { if (!first) s.append(" + "); first = false; s.append(e.getValue()).append(" x ").append(String.format(Locale.ROOT, "%.1f GHz", e.getKey() / 1e6)); } }
        return s.toString();
    }
    static String arch() { String a = System.getProperty("os.arch"); return a == null ? "?" : a; }
    static String android() { return Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"; }
    static String kernel() { String k = System.getProperty("os.version"); return k == null ? "?" : k; }

    /** The kernel version as numbers, e.g. {4, 14, 186}. */
    static int[] kernelVersion() {
        int[] v = new int[3]; String[] p = kernel().split("[^0-9]+");
        for (int i = 0, j = 0; i < p.length && j < 3; i++) if (!p[i].isEmpty()) try { v[j++] = Integer.parseInt(p[i]); } catch (NumberFormatException e) { }
        return v;
    }

    /** The banner of every terminal, with the values of this phone. */
    static String banner() {
        return "\u001b[1mNixBox CLI\u001b[0m\r\n==========\r\n"
            + "Device: " + model() + "\r\n"
            + "CPU: " + soc() + ", " + cores() + "\r\n"
            + "Architecture: " + arch() + "\r\n"
            + "Android: " + android() + "\r\n"
            + "Kernel: " + kernel() + "\r\n"
            + "GPU: Disabled\r\n";
    }

    /** Checks made before Linux starts. Each line starts with OK, NOTE or FAIL; any FAIL stops the start. */
    static List<String> checks(Context c, long needBytes) {
        List<String> r = new ArrayList<>();
        boolean arm64 = Arrays.asList(Build.SUPPORTED_64_BIT_ABIS).contains("arm64-v8a");
        r.add((arm64 ? "OK   " : "FAIL ") + "64-bit ARM (arm64-v8a): " + String.join(",", Build.SUPPORTED_ABIS));
        r.add((Build.VERSION.SDK_INT >= 30 ? "OK   " : "FAIL ") + "Android " + android() + (Build.VERSION.SDK_INT >= 30 ? "" : ": needs Android 11 (API 30) or later"));
        String sec = ""; for (String l : read("/proc/self/status").split("\n")) if (l.startsWith("Seccomp:")) sec = l.substring(8).trim();
        r.add((sec.isEmpty() ? "FAIL " : "OK   ") + "seccomp in the kernel" + (sec.isEmpty() ? ": not found in /proc/self/status" : " (this app's mode: " + sec + ")"));
        int[] k = kernelVersion(); boolean old = k[0] < 4 || (k[0] == 4 && k[1] < 17);
        r.add((k[0] < 4 || (k[0] == 4 && k[1] < 9) ? "FAIL " : old ? "NOTE " : "OK   ") + "kernel " + kernel() + (old ? ": older than 4.17, MAP_FIXED_NOREPLACE is checked by NixBox; newer system calls (openat2, faccessat2, close_range, clone3, rseq, pidfd) answer ENOSYS or are emulated" : ""));
        File lib = new File(c.getApplicationInfo().nativeLibraryDir, "libnixbox.so");
        r.add((lib.canExecute() ? "OK   " : "FAIL ") + "native runtime " + lib + (lib.canExecute() ? "" : ": missing or not executable (install the APK again)"));
        File ptmx = new File("/dev/ptmx"); r.add((ptmx.canRead() && ptmx.canWrite() ? "OK   " : "FAIL ") + "pseudo terminals (/dev/ptmx)");
        if (needBytes > 0) { long free = new StatFs(c.getFilesDir().getPath()).getAvailableBytes(); r.add((free >= needBytes ? "OK   " : "FAIL ") + "free storage: " + free / 1_000_000 + " MB" + (free >= needBytes ? "" : ", needs " + needBytes / 1_000_000 + " MB")); }
        return r;
    }
    static boolean failed(List<String> checks) { for (String s : checks) if (s.startsWith("FAIL")) return true; return false; }
}
