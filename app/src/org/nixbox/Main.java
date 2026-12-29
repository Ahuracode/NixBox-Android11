package org.nixbox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The only screen: a text terminal. It opens straight into a login shell of the Linux system; more sessions with +, the menu (⋮)
 * has the rest. No desktop, no GPU: the terminal is drawn with Android's own text views.
 */
public class Main extends Activity implements TerminalViewClient, TerminalSessionClient {
    private static final int BG = 0xff101418, BAR = 0xff1b232b, KEY = 0xff26313b, ON = 0xff12756c, TEXT = 0xffdfe6ec;
    private TerminalView term; private LinearLayout tabs; private int current; private float fontPx;
    private boolean ctrl, alt; private TextView ctrlKey, altKey; private final Handler ui = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setDecorFitsSystemWindows(false); getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        setContentView(layout());
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, 1);   // Android 13+: the notification of the service
        SharedPreferences box = getSharedPreferences("box", 0); boolean update = box.getBoolean("update", false); if (update) box.edit().remove("update").apply();
        Box.begin(this, update);
        if (Box.sessions.isEmpty()) add(); else show(Math.min(getPreferences(0).getInt("current", 0), Box.sessions.size() - 1));
        installed(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); installed(i); }
    @Override protected void onResume() { super.onResume(); for (TerminalSession s : Box.sessions) s.updateTerminalSessionClient(this); term.onScreenUpdated(); }
    @Override protected void onPause() { getPreferences(0).edit().putInt("current", current).putFloat("font", fontPx).apply(); super.onPause(); }

    // ---- The screen ----
    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private TextView key(String label, View.OnClickListener l) {
        TextView t = new TextView(this); t.setText(label); t.setTextColor(TEXT); t.setTextSize(14); t.setGravity(Gravity.CENTER); t.setTypeface(Typeface.MONOSPACE);
        GradientDrawable d = new GradientDrawable(); d.setColor(KEY); d.setCornerRadius(dp(6)); t.setBackground(d); t.setOnClickListener(l); t.setMinHeight(dp(40)); return t;
    }
    private View layout() {
        LinearLayout all = new LinearLayout(this); all.setOrientation(LinearLayout.VERTICAL); all.setBackgroundColor(BG);
        LinearLayout top = new LinearLayout(this); top.setBackgroundColor(BAR); top.setGravity(Gravity.CENTER_VERTICAL); top.setPadding(dp(4), dp(2), dp(4), dp(2));
        HorizontalScrollView hs = new HorizontalScrollView(this); hs.setHorizontalScrollBarEnabled(false); tabs = new LinearLayout(this); hs.addView(tabs);
        top.addView(hs, new LinearLayout.LayoutParams(0, -2, 1));
        TextView plus = key("+", v -> add()); plus.setContentDescription("New terminal session"); top.addView(plus, new LinearLayout.LayoutParams(dp(44), dp(36)));
        TextView menu = key("⋮", this::menu); menu.setContentDescription("Menu"); LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(44), dp(36)); mp.leftMargin = dp(4); top.addView(menu, mp);
        all.addView(top, new LinearLayout.LayoutParams(-1, -2));
        term = new TerminalView(this, null); term.setTerminalViewClient(this); term.setKeepScreenOn(true);
        term.setFocusable(true); term.setFocusableInTouchMode(true); term.setBackgroundColor(BG);
        // the text size makes the renderer; the typeface can only be set on one that exists (it crashed at the first start when set before)
        fontPx = getPreferences(0).getFloat("font", dp(13)); term.setTextSize(Math.round(fontPx)); term.setTypeface(Typeface.MONOSPACE);
        all.addView(term, new LinearLayout.LayoutParams(-1, 0, 1));
        // keys a phone keyboard lacks
        LinearLayout keys = new LinearLayout(this); keys.setPadding(dp(2), dp(3), dp(2), dp(3)); keys.setBackgroundColor(BAR);
        String[][] k = { { "ESC", "\u001b" }, { "TAB", "\t" }, { "CTRL", null }, { "ALT", null }, { "-", "-" }, { "/", "/" }, { "|", "|" }, { "←", "\u001b[D" }, { "↓", "\u001b[B" }, { "↑", "\u001b[A" }, { "→", "\u001b[C" } };
        for (String[] e : k) {
            TextView t;
            if (e[0].equals("CTRL")) t = ctrlKey = key(e[0], v -> { ctrl = !ctrl; mark(); });
            else if (e[0].equals("ALT")) t = altKey = key(e[0], v -> { alt = !alt; mark(); });
            else { String send = e[1]; t = key(e[0], v -> { TerminalSession s = session(); if (s != null) { if (send.startsWith("\u001b[") && s.getEmulator() != null && s.getEmulator().isCursorKeysApplicationMode()) s.write("\u001bO" + send.substring(2)); else s.write(alt ? "\u001b" + send : send); } alt = false; mark(); }); }
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(40), e[0].length() > 1 && !e[0].matches("[←↓↑→]") ? 1.4f : 1); p.setMargins(dp(2), 0, dp(2), 0); keys.addView(t, p);
        }
        all.addView(keys, new LinearLayout.LayoutParams(-1, -2));
        // Android 11 and later: the layout handles the system bars and the keyboard itself (WindowInsets.Type exists since API 30)
        all.setOnApplyWindowInsetsListener((v, ins) -> { Insets s = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime()); v.setPadding(s.left, s.top, s.right, s.bottom); return WindowInsets.CONSUMED; });
        return all;
    }
    private void mark() { for (TextView t : new TextView[] { ctrlKey, altKey }) { GradientDrawable d = new GradientDrawable(); d.setColor((t == ctrlKey ? ctrl : alt) ? ON : KEY); d.setCornerRadius(dp(6)); t.setBackground(d); } }
    private TerminalSession session() { return current < Box.sessions.size() ? Box.sessions.get(current) : null; }
    private void tabs() {
        tabs.removeAllViews();
        for (int i = 0; i < Box.sessions.size(); i++) {
            int n = i; TerminalSession s = Box.sessions.get(i); String title = s.getTitle();
            TextView t = key((i + 1) + (title != null && !title.isEmpty() ? " " + (title.length() > 18 ? title.substring(0, 18) + "…" : title) : "") + (s.isRunning() ? "" : " ✕"), v -> show(n));
            t.setPadding(dp(10), 0, dp(10), 0); if (i == current) { GradientDrawable d = new GradientDrawable(); d.setColor(ON); d.setCornerRadius(dp(6)); t.setBackground(d); }
            t.setOnLongClickListener(v -> { close(n); return true; }); t.setContentDescription("Session " + (i + 1) + (i == current ? ", shown" : "") + ". Long press to close.");
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(36)); p.rightMargin = dp(4); tabs.addView(t, p);
        }
    }
    private void add() {
        TerminalSession s = new TerminalSession(Box.shell(this, Box.sessions.size() + 1), 5000, this);
        Box.sessions.add(s); show(Box.sessions.size() - 1);
    }
    private void show(int i) { current = i; TerminalSession s = session(); if (s != null) { term.attachSession(s); term.requestFocus(); } tabs(); }
    private void close(int i) {
        if (i >= Box.sessions.size()) return; TerminalSession s = Box.sessions.remove(i); s.finishIfRunning();
        if (Box.sessions.isEmpty()) add(); else show(Math.min(current, Box.sessions.size() - 1));
    }
    private void keyboard(boolean on) { InputMethodManager m = getSystemService(InputMethodManager.class); if (on) { term.requestFocus(); m.showSoftInput(term, 0); } else m.hideSoftInputFromWindow(term.getWindowToken(), 0); }
    private boolean keyboardShown() { WindowInsets i = term.getRootWindowInsets(); return i != null && i.isVisible(WindowInsets.Type.ime()); }
    /** Back hides the keyboard, then leaves the app; Linux keeps running in its service. (onBackPressed works on every version; no Android 13 back API.) */
    @Override public void onBackPressed() { if (keyboardShown()) keyboard(false); else moveTaskToBack(true); }

    private void menu(View at) {
        PopupMenu m = new PopupMenu(this, at); Menu u = m.getMenu();
        u.add(0, 1, 0, "New session"); u.add(0, 2, 0, "Close this session"); u.add(0, 3, 0, "Paste");
        u.add(0, 4, 0, "Compatibility report"); u.add(0, 5, 0, "Storage used"); u.add(0, 6, 0, "Check for updates");
        if (!Environment.isExternalStorageManager()) u.add(0, 7, 0, "Allow phone storage (~/Android)");
        u.add(0, 8, 0, "Shut down Linux");
        m.setOnMenuItemClickListener(it -> { switch (it.getItemId()) {
            case 1: add(); break; case 2: close(current); break; case 3: onPasteTextFromClipboard(session()); break;
            case 4: report(); break; case 5: storage(); break; case 6: updates(); break;
            case 7: try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); } catch (ActivityNotFoundException e) { toast("Not available on this phone"); } break;
            case 8: startService(new Intent(this, Box.class).setAction("stop")); finishAndRemoveTask(); break;
        } return true; });
        m.show();
    }
    private void say(String s) { TerminalSession t = session(); if (t != null) t.appendLocal("\r\n\u001b[36m" + s.replace("\n", "\r\n") + "\u001b[0m\r\n"); else toast(s); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private void report() {
        new Thread(() -> { String r = String.join("\n", Device.checks(this, 0)) + "\nLinux: " + (Box.installed(this) ? Box.version(this) : "not installed") + (Box.running() ? ", running" : ", not running");
            ui.post(() -> say("Compatibility report\n" + r)); }, "report").start();
    }
    /** Real sizes, measured now on this phone: the app, Linux, what pkg installed, temporary files. */
    private void storage() {
        new Thread(() -> { String r = Box.root(this); StringBuilder s = new StringBuilder("Storage used (measured now)\n");
            s.append("App (APK): ").append(mb(new File(getApplicationInfo().sourceDir).length())).append('\n');
            long all = Usage.size(new File(r)), home = Usage.size(new File(r, "home")), pkg = Usage.size(new File(r, "home/nixbox/.local/pkg")), tmp = Usage.size(new File(r, "tmp")) + Usage.size(new File(r, "var/tmp")), cache = Usage.size(new File(r, "var/cache/pacman/pkg"));
            s.append("Linux, all: ").append(mb(all)).append('\n').append("  packages you installed (pkg, ~/.local/pkg): ").append(mb(pkg)).append('\n').append("  home folder in all: ").append(mb(home)).append('\n')
             .append("  temporary (/tmp, /var/tmp): ").append(mb(tmp)).append('\n').append("  pacman download cache: ").append(mb(cache)).append('\n').append("Free on this phone: ").append(mb(getFilesDir().getUsableSpace()));
            ui.post(() -> say(s.toString())); }, "storage").start();
    }
    private static String mb(long b) { return String.format(java.util.Locale.ROOT, "%.1f MB", b / 1e6); }
    private void updates() {
        say("Asking GitHub for the newest release of " + Release.REPO + "…");
        new Thread(() -> { try {
            Release a = Release.latest(this, "apk"), r = Release.latest(this, "rootfs"); long mine = getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
            ui.post(() -> {
                String linux = Box.installed(this) ? Box.version(this) : "";
                List<String> news = new ArrayList<>(); if (a.code > mine) news.add("App " + a.version + " (" + Math.round(a.size / 1e6) + " MB)"); if (!r.version.equals(linux)) news.add("Linux " + r.version + " (" + Math.round(r.size / 1e6) + " MB)");
                if (news.isEmpty()) { say("App and Linux are up to date (Linux " + linux + ")."); return; }
                AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle("Updates").setMessage(String.join("\n", news) + "\n\nA new Linux keeps your home folder (with what pkg installed), your password and SSH keys; changes elsewhere (sudo pacman, /etc) are replaced.");
                if (a.code > mine) d.setPositiveButton("Update app", (x, y) -> app(a));
                if (!r.version.equals(linux)) d.setNeutralButton("Update Linux", (x, y) -> { startService(new Intent(this, Box.class).setAction("stop")); getSharedPreferences("box", 0).edit().putBoolean("update", true).apply(); toast("Linux shuts down; open the app again to update it."); finishAndRemoveTask(); });
                d.setNegativeButton("Not now", null).show(); });
        } catch (Exception e) { ui.post(() -> say("Could not check: " + e.getMessage())); } }, "updates").start();
    }
    private void app(Release r) {
        new Thread(() -> { File f = new File(getCacheDir(), "update.apk"); try { r.get(f, p -> { if (p % 10 == 0) ui.post(() -> say("Downloading the app: " + p + "%")); }); Release.install(this, f); } catch (Exception e) { ui.post(() -> say("Could not update: " + e.getMessage())); } finally { f.delete(); } }, "app").start();
    }
    /** Android's answer to an update of the app: usually, that the user has to agree first. */
    @SuppressWarnings("deprecation") private void installed(Intent i) {
        if (!"installed".equals(i.getAction())) return; int s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1); Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);   // the typed getParcelableExtra is Android 13+
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION && ask != null) startActivity(ask); else if (s != PackageInstaller.STATUS_SUCCESS) say("Not installed: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
    }

    // ---- TerminalViewClient ----
    @Override public float onScale(float scale) { if (scale < 0.9f || scale > 1.1f) { fontPx = Math.max(dp(7), Math.min(dp(32), fontPx * scale)); term.setTextSize(Math.round(fontPx)); return 1.0f; } return scale; }
    @Override public void onSingleTapUp(MotionEvent e) { keyboard(true); }
    @Override public boolean shouldBackButtonBeMappedToEscape() { return false; }
    @Override public boolean shouldEnforceCharBasedInput() { return true; }
    @Override public boolean shouldUseCtrlSpaceWorkaround() { return false; }
    @Override public boolean isTerminalViewSelected() { return true; }
    @Override public void copyModeChanged(boolean copyMode) { }
    @Override public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession session) {
        if (keyCode == KeyEvent.KEYCODE_ENTER && session != null && !session.isRunning()) { int i = Box.sessions.indexOf(session); if (i >= 0) close(i); return true; }
        return false;
    }
    @Override public boolean onKeyUp(int keyCode, KeyEvent e) { return false; }
    @Override public boolean onLongPress(MotionEvent event) { return false; }
    @Override public boolean readControlKey() { boolean c = ctrl; if (c) { ctrl = false; ui.post(this::mark); } return c; }
    @Override public boolean readAltKey() { boolean a = alt; if (a) { alt = false; ui.post(this::mark); } return a; }
    @Override public boolean readShiftKey() { return false; }
    @Override public boolean readFnKey() { return false; }
    @Override public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession session) { return false; }
    @Override public void onEmulatorSet() { }
    // ---- TerminalSessionClient ----
    @Override public void onTextChanged(TerminalSession s) { if (s == session()) term.onScreenUpdated(); }
    @Override public void onTitleChanged(TerminalSession s) { tabs(); }
    @Override public void onSessionFinished(TerminalSession s) { tabs(); }
    @Override public void onCopyTextToClipboard(TerminalSession s, String text) { getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("NixBox", text)); }
    @Override public void onPasteTextFromClipboard(TerminalSession s) {
        ClipData c = getSystemService(ClipboardManager.class).getPrimaryClip(); if (s == null || c == null || c.getItemCount() == 0) return;
        CharSequence t = c.getItemAt(0).coerceToText(this); if (t != null && s.getEmulator() != null) s.getEmulator().paste(t.toString());
    }
    @Override public void onBell(TerminalSession s) { }
    @Override public void onColorsChanged(TerminalSession s) { if (s == session()) term.invalidate(); }
    @Override public void onTerminalCursorStateChange(boolean state) { }
    @Override public Integer getTerminalCursorStyle() { return null; }
    @Override public void logError(String tag, String message) { Log.e(tag, message); }
    @Override public void logWarn(String tag, String message) { Log.w(tag, message); }
    @Override public void logInfo(String tag, String message) { Log.i(tag, message); }
    @Override public void logDebug(String tag, String message) { }
    @Override public void logVerbose(String tag, String message) { }
    @Override public void logStackTraceWithMessage(String tag, String message, Exception e) { Log.e(tag, message, e); }
    @Override public void logStackTrace(String tag, Exception e) { Log.e(tag, "", e); }
}
