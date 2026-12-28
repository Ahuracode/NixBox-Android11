import android.content.*;
import android.net.Uri;
import android.os.Looper;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;

/** The phone's clipboard from adb, for tests/clip.sh: save FILE, restore FILE, text STRING, image URI, show (type, size and hash, not the text). */
public class Phone {
    public static void main(String[] a) throws Exception {
        Looper.prepareMainLooper(); Class<?> t = Class.forName("android.app.ActivityThread"); Context sys = (Context) t.getMethod("getSystemContext").invoke(t.getMethod("systemMain").invoke(null));
        Context c = new ContextWrapper(sys) { @Override public String getOpPackageName() { return "com.android.shell"; } @Override public String getPackageName() { return "com.android.shell"; } @Override public Context getApplicationContext() { return this; } };
        java.lang.reflect.Constructor<?> k = ClipboardManager.class.getDeclaredConstructors()[0]; k.setAccessible(true); ClipboardManager m = (ClipboardManager) k.newInstance(c, new android.os.Handler(Looper.getMainLooper()));
        ClipData p = m.getPrimaryClip(); CharSequence s = p == null || p.getItemCount() == 0 ? null : p.getItemAt(0).getText();
        if (a[0].equals("save")) Files.write(Paths.get(a[1]), s == null ? new byte[0] : s.toString().getBytes("UTF-8"));
        else if (a[0].equals("restore")) { String b = new String(Files.readAllBytes(Paths.get(a[1])), "UTF-8"); if (b.isEmpty()) m.clearPrimaryClip(); else m.setPrimaryClip(ClipData.newPlainText("", b)); }
        else if (a[0].equals("text")) m.setPrimaryClip(ClipData.newPlainText("test", a[1]));
        else if (a[0].equals("image")) m.setPrimaryClip(new ClipData("test", new String[] { "image/png" }, new ClipData.Item(Uri.parse(a[1]))));
        else { if (p == null) { System.out.println("empty"); System.exit(0); } Uri u = p.getItemAt(0).getUri(); byte[] h = MessageDigest.getInstance("SHA-256").digest(s == null ? new byte[0] : s.toString().getBytes("UTF-8"));
            StringBuilder x = new StringBuilder(); for (int i = 0; i < 8; i++) x.append(String.format("%02x", h[i])); System.out.println(p.getDescription().getMimeType(0) + " " + (u != null ? "" + u : (s == null ? 0 : s.toString().getBytes("UTF-8").length) + " " + x)); }
        System.exit(0);
    }
}
