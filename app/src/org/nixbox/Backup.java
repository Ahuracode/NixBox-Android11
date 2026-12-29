package org.nixbox;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.*;
import java.lang.Process;
import android.util.Log;
import java.io.*;
import java.util.*;
import java.util.function.Consumer;

/**
 * The home folder into one file and back (tar + zstd of Linux itself, run through NixBox), and a root file system from a file instead of
 * the download. Files go where the user picks them (Android's file picker), so no storage permission is needed.
 */
final class Backup {
    private static final String TAG = "nixbox-backup";
    /** Runs a command line of Linux (bash -c) as the user nixbox, with stdin and stdout for the caller. */
    static Process linux(Context c, String script) throws IOException {
        String r = Box.root(c);
        ProcessBuilder b = new ProcessBuilder(Box.lib(c, "nixbox"), r, "1000", "/home/nixbox", "/bin/bash", "-c", script);
        Map<String, String> e = b.environment(); e.clear(); e.put("HOME", "/home/nixbox"); e.put("USER", "nixbox"); e.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/bin"); e.put("LANG", "C.UTF-8");
        return b.start();
    }
    private static long pump(InputStream in, OutputStream out, Consumer<Long> progress) throws IOException {
        byte[] b = new byte[1 << 18]; long n = 0, shown = 0; for (int k; (k = in.read(b)) > 0; ) { out.write(b, 0, k); n += k; if (n - shown >= 20_000_000) { progress.accept(shown = n); } } return n;
    }
    private static void bg(Activity a, Consumer<String> say, String name, Callable job) {
        new Thread(() -> { try { String r = job.run(); a.runOnUiThread(() -> say.accept(r)); } catch (Exception e) { Log.e(TAG, name, e); a.runOnUiThread(() -> say.accept(name + " failed: " + e.getMessage())); } }, name).start();
    }
    interface Callable { String run() throws Exception; }

    static final String TAR = "cd /home && tar --numeric-owner -cpf - nixbox | zstd -q -T0 -3";
    /** Writes the backup to out; the number of bytes written. */
    static long write(Context c, OutputStream out, Consumer<Long> progress) throws Exception {
        Process p = linux(c, "set -o pipefail; " + TAR); p.getOutputStream().close();
        Thread err = drain(p.getErrorStream()); long n; try (InputStream in = p.getInputStream()) { n = pump(in, out, progress); }
        int code = p.waitFor(); err.join(2000); if (code != 0) throw new IOException("tar ended with code " + code + ": " + errors.trim()); return n;
    }
    private static volatile String errors = "";
    private static Thread drain(InputStream e) { errors = ""; Thread t = new Thread(() -> { try { errors = new String(Device.readAll(e), "UTF-8"); } catch (IOException x) { } }, "stderr"); t.start(); return t; }

    static void backup(Activity a, Uri to, Consumer<String> say) {
        say.accept("Backing up /home/nixbox…");
        bg(a, say, "Backup", () -> { long n; try (OutputStream out = a.getContentResolver().openOutputStream(to, "wt")) { if (out == null) throw new IOException("cannot write there");
            n = write(a, out, b -> a.runOnUiThread(() -> say.accept("  " + b / 1_000_000 + " MB"))); }
            return "Backup done: " + String.format(Locale.ROOT, "%.1f MB", n / 1e6) + " (tar.zst of /home/nixbox)."; });
    }
    static void restore(Activity a, Uri from, Consumer<String> say) {
        say.accept("Restoring /home/nixbox…");
        bg(a, say, "Restore", () -> {
            // only what lies in nixbox/ is taken out; tar refuses absolute names and .. on its own
            Process p = linux(a, "set -o pipefail; zstd -q -d -c | tar --no-same-owner -xpf - -C /home nixbox"); Thread err = drain(p.getErrorStream());
            try (InputStream in = a.getContentResolver().openInputStream(from); OutputStream out = p.getOutputStream()) { if (in == null) throw new IOException("cannot read it"); pump(in, out, b -> { }); }
            int code = p.waitFor(); err.join(2000); if (code != 0) throw new IOException("not a NixBox backup, or damaged (code " + code + "): " + errors.trim());
            return "Restored. Open a new session to see the files."; });
    }
    /** Before Linux is replaced: a copy of the home folder in the app's own storage, the last two kept. Null when there was no room. */
    static File auto(Context c) {
        File d = new File(c.getExternalFilesDir(null), "backups"); d.mkdirs();
        long home = Usage.size(new File(Box.root(c), "home")); if (d.getUsableSpace() < home + 300_000_000L) { Log.w(TAG, "no room for a backup before the update"); return null; }
        File f = new File(d, "home-before-update-" + new java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.ROOT).format(new Date()) + ".tar.zst");
        try (OutputStream out = new FileOutputStream(f)) { write(c, out, n -> { }); } catch (Exception e) { Log.w(TAG, "backup before update", e); f.delete(); return null; }
        File[] all = d.listFiles((x, n) -> n.startsWith("home-before-update-")); if (all != null && all.length > 2) { Arrays.sort(all); for (int i = 0; i < all.length - 2; i++) all[i].delete(); }
        return f;
    }
    /** A root file system the user downloaded: checked for zstd and kept for the next start, which installs it (as an update). */
    static void installRootfs(Activity a, Uri from, Consumer<String> say, Runnable then) {
        say.accept("Reading the file…");
        bg(a, say, "Install from file", () -> {
            File to = new File(a.getFilesDir(), "rootfs.tar.zst"), part = new File(a.getFilesDir(), "rootfs.tar.zst.copy");
            try (InputStream in = a.getContentResolver().openInputStream(from); OutputStream out = new FileOutputStream(part)) {
                if (in == null) throw new IOException("cannot read it"); byte[] m = new byte[4]; if (in.read(m) != 4 || (m[0] & 0xff) != 0x28 || (m[1] & 0xff) != 0xb5 || (m[2] & 0xff) != 0x2f || (m[3] & 0xff) != 0xfd) throw new IOException("this is not a .tar.zst file (rootfs-cli.tar.zst of a release)");
                out.write(m); pump(in, out, b -> { }); }
            catch (Exception e) { part.delete(); throw e; }
            if (!part.renameTo(to)) throw new IOException("cannot keep the file"); a.runOnUiThread(then); return "The file will be installed at the next start; your home folder stays.";
        });
    }
}
