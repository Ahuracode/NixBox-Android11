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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The only screen: a text terminal. It opens straight into a login shell of the Linux system; more sessions with +, the menu (⋮)
 * has the rest. No desktop, no GPU: the terminal is drawn with Android's own text views.
 */
public class Main extends Activity implements TerminalViewClient, TerminalSessionClient {
    private static final int BG = 0xff101418, BAR = 0xff1b232b, KEY = 0xff26313b, ON = 0xff12756c, TEXT = 0xffdfe6ec;
    private TerminalView term; private LinearLayout tabs; private int current; private float fontPx;
    private boolean ctrl, alt; private TextView ctrlKey, altKey; private final Handler ui = new Handler(Looper.getMainLooper());
    /** Whether the screen is shown: Android lets an app read the clipboard and start activities only then (Bridge asks). */
    static volatile boolean visible;
    /** The activity while it is on screen (Bridge shows dialogs and asks for permissions through it), else null. */
    static volatile Main shown;
    static final String ACTION_SCRIPT = "org.nixbox.cli.a31.SCRIPT_TAB";
    private LinearLayout keys; private List<int[]> found = new ArrayList<>(); private int foundAt = -1; private String findText = "";
    private static final int PICK_BACKUP = 11, PICK_RESTORE = 12, PICK_ROOTFS = 13;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setDecorFitsSystemWindows(false); getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        Extras.applyTheme(this); com.termux.view.TerminalRenderer.sBidi = Extras.bidi(this);
        setContentView(layout());
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, 1);   // Android 13+: the notification of the service
        SharedPreferences box = getSharedPreferences("box", 0); boolean update = box.getBoolean("update", false); if (update) box.edit().remove("update").apply();
        Box.begin(this, update);
        // after Android ended the app: as many tabs as there were (their programs could not survive; with tmux they did not either)
        if (Box.sessions.isEmpty()) { int n = Math.max(1, Math.min(8, getPreferences(0).getInt("tabs", 1))); for (int i = 0; i < n; i++) add(); show(Math.min(getPreferences(0).getInt("current", 0), Box.sessions.size() - 1)); }
        else show(Math.min(getPreferences(0).getInt("current", 0), Box.sessions.size() - 1));
        installed(getIntent()); script(getIntent());
        // after an update of the app: look once whether a newer Linux came with it (the termux-* commands and zsh live in Linux)
        try { long code = getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode(); SharedPreferences pr = Extras.prefs(this);
            if (pr.getLong("seenCode", 0) != code) { boolean first = pr.getLong("seenCode", 0) == 0; pr.edit().putLong("seenCode", code).apply(); if (!first && Box.installed(this)) ui.postDelayed(this::updates, 1500); } }
        catch (Exception e) { Log.w("nixbox", "version", e); }
        // Samsung ends apps it thinks are idle; on the Galaxy A31 that ends Linux. Ask once, at the first start.
        if (!Extras.prefs(this).getBoolean("askedBattery", false) && !getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) {
            Extras.prefs(this).edit().putBoolean("askedBattery", true).apply();
            new AlertDialog.Builder(this).setTitle("Keep Linux running").setMessage("Samsung phones end apps they think are idle, and Linux with them (your programs, sshd, downloads). Let NixBox CLI run unrestricted? Android asks you next.\n\nThe menu has it too: Battery.")
                .setPositiveButton("Allow", (d, w) -> unrestricted()).setNegativeButton("Not now", null).show();
        }
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); installed(i); script(i); }
    /** A shortcut or the widget asked for a script of ~/.shortcuts in a new tab (RunScript checked it; the token is checked again here). */
    private void script(Intent i) {
        if (i == null || !ACTION_SCRIPT.equals(i.getAction())) return; setIntent(new Intent());
        String path = i.getStringExtra(RunScript.NAME), token = i.getStringExtra(RunScript.TOKEN);
        if (path == null || token == null || !Extras.constantEquals(token, Scripts.token(this)) || !path.startsWith(Scripts.HOME + "/.shortcuts/") || !Scripts.valid(path.substring((Scripts.HOME + "/.shortcuts/").length()))) return;
        TerminalSession s = new TerminalSession(Box.shell(this, Box.sessions.size() + 1, path), 5000, this); Box.sessions.add(s); show(Box.sessions.size() - 1);
    }
    @Override protected void onDestroy() { if (shown == this) shown = null; super.onDestroy(); }
    // ---- Android permissions that Linux commands need (termux-location, wifi scan): asked while NixBox is on screen ----
    private final Map<Integer, java.util.concurrent.CountDownLatch> asked = new HashMap<>(); private int askNo = 100;
    /** Asks the user for permissions and waits for the answer; false when NixBox is not on screen or they said no. Not on the main thread. */
    static boolean ask(String... perms) {
        Main m = shown; if (m == null) return false;
        boolean all = true; for (String p : perms) all &= m.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; if (all) return true;
        java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1); int[] code = new int[1];
        m.runOnUiThread(() -> { synchronized (m.asked) { code[0] = ++m.askNo; m.asked.put(code[0], l); } m.requestPermissions(perms, code[0]); });
        try { l.await(120, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { return false; }
        boolean ok = false; for (String p : perms) ok |= m.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; return ok;
    }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { java.util.concurrent.CountDownLatch l; synchronized (asked) { l = asked.remove(code); } if (l != null) l.countDown(); }
    @Override protected void onResume() { super.onResume(); visible = true; shown = this; for (TerminalSession s : Box.sessions) s.updateTerminalSessionClient(this); term.onScreenUpdated(); }
    @Override protected void onPause() { visible = false; if (shown == this) shown = null; getPreferences(0).edit().putInt("tabs", Box.sessions.size()).putInt("current", current).putFloat("font", fontPx).apply(); super.onPause(); }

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
        term.setFocusable(true); term.setFocusableInTouchMode(true); term.setBackgroundColor(Extras.background(this));
        // the text size makes the renderer; the typeface can only be set on one that exists (it crashed at the first start when set before)
        fontPx = getPreferences(0).getFloat("font", dp(13)); term.setTextSize(Math.round(fontPx)); term.setTypeface(Extras.typeface(this));
        all.addView(term, new LinearLayout.LayoutParams(-1, 0, 1));
        // keys a phone keyboard lacks
        keys = new LinearLayout(this); keys.setPadding(dp(2), dp(3), dp(2), dp(3)); keys.setBackgroundColor(BAR); fillKeys();
        HorizontalScrollView ks = new HorizontalScrollView(this); ks.setHorizontalScrollBarEnabled(false); ks.setFillViewport(true); ks.addView(keys, new FrameLayout.LayoutParams(-1, -2));
        all.addView(ks, new LinearLayout.LayoutParams(-1, -2));
        // Android 11 and later: the layout handles the system bars and the keyboard itself (WindowInsets.Type exists since API 30)
        all.setOnApplyWindowInsetsListener((v, ins) -> { Insets s = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime()); v.setPadding(s.left, s.top, s.right, s.bottom); return WindowInsets.CONSUMED; });
        return all;
    }
    /** The row of extra keys, from ~/.config/nixbox/keys (Extras.DEFAULT_KEYS when there is none). */
    private void fillKeys() {
        keys.removeAllViews(); ctrlKey = altKey = null; List<String[]> k = Extras.keys(this);
        for (String[] e : k) {
            TextView t; String label = e[0], send = e[1], special = e[2];
            if ("CTRL".equals(special)) t = ctrlKey = key(label, v -> { ctrl = !ctrl; mark(); });
            else if ("ALT".equals(special)) t = altKey = key(label, v -> { alt = !alt; mark(); });
            else if ("PASTE".equals(special)) t = key(label, v -> onPasteTextFromClipboard(session()));
            else if ("COPY".equals(special)) t = key(label, v -> copyScreen());
            else if ("FIND".equals(special)) t = key(label, v -> find());
            else t = key(label, v -> { TerminalSession s = session(); if (s != null) { if (send.startsWith("\u001b[") && send.length() == 3 && s.getEmulator() != null && s.getEmulator().isCursorKeysApplicationMode()) s.write("\u001bO" + send.substring(2)); else s.write(alt ? "\u001b" + send : send); } alt = false; mark(); });
            // ESC, CTRL, ALT, TAB were as big as the arrows (found on a Galaxy A31): words get a smaller size than single signs
            float size = Extras.prefs(this).getInt("keyText", 12); t.setTextSize(label.codePointCount(0, label.length()) > 1 && !label.matches("[←↓↑→]") ? size - 2 : size + 1);
            t.setAllCaps(false); t.setMaxLines(1); t.setPadding(0, 0, 0, 0);
            t.setContentDescription(special != null ? special.toLowerCase(java.util.Locale.ROOT) + " key" : "key " + label);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(k.size() > 12 ? dp(48) : 0, dp(40), label.length() > 1 && !label.matches("[←↓↑→]") ? 1.4f : 1); p.setMargins(dp(2), 0, dp(2), 0); keys.addView(t, p);
        }
        if (ctrlKey != null || altKey != null) mark();
    }
    private void mark() { for (TextView t : new TextView[] { ctrlKey, altKey }) { if (t == null) continue; GradientDrawable d = new GradientDrawable(); d.setColor((t == ctrlKey ? ctrl : alt) ? ON : KEY); d.setCornerRadius(dp(6)); t.setBackground(d); } }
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
        u.add(0, 1, 0, "New session"); u.add(0, 2, 0, "Close this session"); u.add(0, 3, 0, "Paste"); u.add(0, 9, 0, "Find in output");
        u.add(0, 10, 0, "Settings"); u.add(0, 11, 0, "Logs"); u.add(0, 17, 0, "Floating terminal"); u.add(0, 18, 0, "Script shortcut on the home screen");
        u.add(0, 12, 0, Box.wakeLocked() ? "Keep running: on (tap to turn off)" : "Keep running (wake lock)");
        if (!getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) u.add(0, 13, 0, "Battery: let NixBox run unrestricted");
        u.add(0, 14, 0, "Back up home folder"); u.add(0, 15, 0, "Restore home folder"); u.add(0, 16, 0, "Install Linux from a file");
        u.add(0, 4, 0, "Compatibility report"); u.add(0, 5, 0, "Storage used"); u.add(0, 6, 0, "Check for updates"); u.add(0, 19, 0, "Reinstall Linux (keeps your home folder)");
        if (!Environment.isExternalStorageManager()) u.add(0, 7, 0, "Allow phone storage (~/Android)");
        u.add(0, 8, 0, "Shut down Linux");
        m.setOnMenuItemClickListener(it -> { switch (it.getItemId()) {
            case 1: add(); break; case 2: close(current); break; case 3: onPasteTextFromClipboard(session()); break;
            case 4: report(); break; case 5: storage(); break; case 6: updates(); break;
            case 7: try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); } catch (ActivityNotFoundException e) { toast("Not available on this phone"); } break;
            case 8: startService(new Intent(this, Box.class).setAction("stop")); finishAndRemoveTask(); break;
            case 9: find(); break; case 10: settings(); break; case 11: logs(); break;
            case 12: startService(new Intent(this, Box.class).setAction(Box.wakeLocked() ? "unlock" : "lock")); break;
            case 13: unrestricted(); break;
            case 19: new AlertDialog.Builder(this).setTitle("Reinstall Linux").setMessage("Downloads the newest Linux of NixBox CLI and puts it in place of this one. Your home folder (with what pkg installed), password and SSH keys stay; changes elsewhere (sudo pacman, /etc) are replaced. A backup of your home folder is made first.")
                .setPositiveButton("Reinstall", (d, w) -> { startService(new Intent(this, Box.class).setAction("stop")); getSharedPreferences("box", 0).edit().putBoolean("update", true).apply(); toast("Linux shuts down; open the app again to reinstall it."); finishAndRemoveTask(); }).setNegativeButton("Cancel", null).show(); break;
            case 17: floating(); break; case 18: pinScript(); break;
            case 14: pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zstd").putExtra(Intent.EXTRA_TITLE, "nixbox-home-" + new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new java.util.Date()) + ".tar.zst"), PICK_BACKUP); break;
            case 15: pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_RESTORE); break;
            case 16: pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_ROOTFS); break;
        } return true; });
        m.show();
    }
    private void pick(Intent i, int code) { try { startActivityForResult(i, code); } catch (ActivityNotFoundException e) { toast("This phone has no file picker"); } }
    @SuppressWarnings("deprecation") @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data); if (result != RESULT_OK || data == null || data.getData() == null) return; Uri u = data.getData();
        if (code == PICK_BACKUP) Backup.backup(this, u, this::say);
        else if (code == PICK_RESTORE) new AlertDialog.Builder(this).setTitle("Restore home folder").setMessage("Files from the backup replace the ones of the same name in /home/nixbox; other files stay. Go on?")
            .setPositiveButton("Restore", (d, w) -> Backup.restore(this, u, this::say)).setNegativeButton("Cancel", null).show();
        else if (code == PICK_ROOTFS) Backup.installRootfs(this, u, this::say, () -> { startService(new Intent(this, Box.class).setAction("stop")); getSharedPreferences("box", 0).edit().putBoolean("update", true).apply(); toast("Linux shuts down; open the app again to install it."); finishAndRemoveTask(); });
    }
    /** Samsung puts apps to sleep and ends them: an exemption from battery optimization keeps Linux running (Android asks the user). */
    @android.annotation.SuppressLint("BatteryLife") private void unrestricted() {
        try { startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
        catch (ActivityNotFoundException e) { try { startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (ActivityNotFoundException x) { toast("Not available on this phone"); } }
        say("Also on Samsung: Settings > Battery > Background usage limits: keep NixBox CLI out of \"Sleeping apps\" and \"Deep sleeping apps\".");
    }
    // ---- finding text in the output ----
    private void find() {
        TerminalSession s = session(); if (s == null || s.getEmulator() == null) return;
        EditText in = new EditText(this); in.setSingleLine(); in.setText(findText); in.setSelectAllOnFocus(true);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Find in output").setView(in)
            .setPositiveButton("Older", null).setNeutralButton("Newer", null).setNegativeButton("Done", (x, y) -> term.setHighlight(-1, -1, -1)).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> step(in.getText().toString(), -1, d));
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> step(in.getText().toString(), 1, d)); });
        d.show();
    }
    private void step(String what, int dir, AlertDialog d) {
        TerminalSession s = session(); if (s == null || s.getEmulator() == null) return;
        if (!what.equals(findText) || found.isEmpty()) {
            findText = what; com.termux.terminal.TerminalBuffer b = s.getEmulator().getScreen(); int first = -b.getActiveTranscriptRows(), cols = s.getEmulator().mColumns; List<String> rows = new ArrayList<>();
            for (int r = first; r < s.getEmulator().mRows; r++) rows.add(b.getSelectedText(0, r, cols, r, false, false));
            found = Extras.find(rows, first, what, true); foundAt = found.size();
        }
        if (found.isEmpty()) { d.setTitle("Not found"); term.setHighlight(-1, -1, -1); return; }
        foundAt = Math.max(0, Math.min(found.size() - 1, foundAt + dir)); int[] f = found.get(foundAt);
        d.setTitle((foundAt + 1) + " of " + found.size()); term.setHighlight(f[0], f[1], f[2]);
    }
    private void copyScreen() {
        TerminalSession s = session(); if (s == null || s.getEmulator() == null) return;
        onCopyTextToClipboard(s, s.getEmulator().getScreen().getTranscriptTextWithoutJoinedLines()); toast("The output is on the clipboard");
    }
    // ---- logs: what the app and Linux wrote, to read here and to share ----
    private void logs() {
        say("Collecting the logs…");
        new Thread(() -> { File f = Logs.collect(this); String text = Extras.read(f); ui.post(() -> {
            TextView v = new TextView(this); v.setTypeface(Typeface.MONOSPACE); v.setTextSize(11); v.setTextIsSelectable(true); v.setPadding(dp(12), dp(8), dp(12), dp(8));
            String t = text == null ? "(no logs)" : text; v.setText(t.length() > 200_000 ? "…" + t.substring(t.length() - 200_000) : t);
            ScrollView sv = new ScrollView(this); sv.addView(v); sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
            new AlertDialog.Builder(this).setTitle("Logs").setView(sv)
                .setPositiveButton("Share", (d, w) -> { try { Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, Shared.uri(this, Box.root(this), f)).putExtra(Intent.EXTRA_SUBJECT, "NixBox CLI logs").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Share the logs")); } catch (Exception e) { toast("Cannot share: " + e.getMessage()); } })
                .setNeutralButton("Copy", (d, w) -> onCopyTextToClipboard(session(), v.getText().toString())).setNegativeButton("Close", null).show(); }); }, "logs").start();
    }
    // ---- floating terminal, shortcuts ----
    private boolean overlay() {
        if (android.provider.Settings.canDrawOverlays(this)) return true;
        try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))); } catch (ActivityNotFoundException e) { toast("Not available on this phone"); }
        say("Allow \"Appear on top\" for NixBox CLI, then choose Floating terminal again."); return false;
    }
    private void floating() { if (!overlay()) return; startService(new Intent(this, FloatTerm.class)); moveTaskToBack(true); }
    /** A home screen icon for one script of ~/.shortcuts (Android 8+ pins it after asking the user). */
    private void pinScript() {
        List<Scripts.Script> all = Scripts.list(this, Scripts.SHORTCUTS, true);
        if (all.isEmpty()) { say("No scripts in ~/.shortcuts yet. For example:\n  mkdir -p ~/.shortcuts/tasks\n  printf '#!/bin/sh\\nhtop\\n' > ~/.shortcuts/htop; chmod +x ~/.shortcuts/htop\nScripts in ~/.shortcuts/tasks run without a terminal (a notification says how they ended).\nThere is a widget too: long press the home screen, Widgets, NixBox CLI."); return; }
        String[] names = new String[all.size()]; for (int i = 0; i < names.length; i++) names[i] = all.get(i).name;
        new AlertDialog.Builder(this).setTitle("Shortcut for which script?").setItems(names, (d, w) -> {
            Scripts.Script s = all.get(w); android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
            if (sm == null || !sm.isRequestPinShortcutSupported()) { toast("This launcher does not take shortcuts; use the widget"); return; }
            Intent run = new Intent(this, RunScript.class).setAction(RunScript.ACTION).putExtra(RunScript.NAME, s.name).putExtra(RunScript.TOKEN, Scripts.token(this));
            String label = s.name.substring(s.name.indexOf('/') + 1);
            sm.requestPinShortcut(new android.content.pm.ShortcutInfo.Builder(this, "script:" + s.name).setShortLabel(label.length() > 24 ? label.substring(0, 24) : label).setLongLabel(label)
                .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.icon)).setIntent(run).build(), null);
        }).show();
    }
    // ---- settings ----
    private void settings() {
        android.content.SharedPreferences p = Extras.prefs(this);
        String[] items = { "Colours: " + Extras.THEMES[Extras.theme(this)], "Persian and Arabic text (right to left): " + (Extras.bidi(this) ? "on" : "off"),
            "Font: " + (p.getBoolean("customFont", false) ? "~/.config/nixbox/font.ttf" : "Android's monospace"), "Sessions in tmux (keep them when a tab closes): " + (Extras.tmux(this) ? "on" : "off"),
            "Edit the extra keys (~/.config/nixbox/keys)", "Reload keys and font",
            "Start Linux when the phone starts: " + (p.getBoolean("bootStart", false) ? "on" : "off") + " (boot scripts in ~/.config/nixbox/boot start it anyway)",
            "Allow location (termux-location, Wi-Fi scan)", "Let NixBox show windows over other apps (floating terminal, dialogs from Linux)", "Size of the extra keys' labels: " + p.getInt("keyText", 12) };
        new AlertDialog.Builder(this).setTitle("Settings").setItems(items, (d, w) -> { switch (w) {
            case 0: new AlertDialog.Builder(this).setTitle("Colours").setSingleChoiceItems(Extras.THEMES, Extras.theme(this), (x, t) -> { p.edit().putInt("theme", t).apply(); x.dismiss(); restyle(); }).show(); break;
            case 1: p.edit().putBoolean("bidi", !Extras.bidi(this)).apply(); com.termux.view.TerminalRenderer.sBidi = Extras.bidi(this); term.invalidate(); break;
            case 2: if (!p.getBoolean("customFont", false) && !Extras.fontFile(this).canRead()) { say("Put a .ttf or .otf font at ~/.config/nixbox/font.ttf first, e.g.:\n  mkdir -p ~/.config/nixbox && cp Vazirmatn-Code.ttf ~/.config/nixbox/font.ttf\nA monospace font with Persian letters looks best."); break; }
                p.edit().putBoolean("customFont", !p.getBoolean("customFont", false)).apply(); restyle(); break;
            case 3: p.edit().putBoolean("tmux", !Extras.tmux(this)).apply(); say("New sessions " + (Extras.tmux(this) ? "run in tmux (installed with pkg i tmux when missing). Closing a tab keeps its session: a new tab with the same number returns to it." : "run bash directly.")); break;
            case 4: { File k = Extras.keysFile(this); if (!k.exists()) try { Box.write(k, Extras.DEFAULT_KEYS); } catch (java.io.IOException e) { toast(e.getMessage()); }
                TerminalSession s = session(); if (s != null) s.write("nano ~/.config/nixbox/keys\r"); break; }
            case 5: restyle(); break;
            case 6: p.edit().putBoolean("bootStart", !p.getBoolean("bootStart", false)).apply(); say("Linux " + (p.getBoolean("bootStart", false) ? "starts" : "does not start") + " when the phone starts" + (Scripts.list(this, Scripts.BOOT, false).isEmpty() ? "." : " (it starts anyway while there are boot scripts).") + "\nOn Samsung, NixBox must not be a \"Deep sleeping app\" for this."); break;
            case 7: new Thread(() -> { boolean ok = ask(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION); ui.post(() -> say(ok ? "Location allowed." : "Location not allowed.")); }, "ask").start(); break;
            case 8: overlay(); break;
            case 9: { String[] sz = { "10 (small)", "11", "12 (normal)", "13", "14 (large)" };
                new AlertDialog.Builder(this).setTitle("Labels of the extra keys").setSingleChoiceItems(sz, Math.max(0, Math.min(4, p.getInt("keyText", 12) - 10)), (x, i) -> { p.edit().putInt("keyText", 10 + i).apply(); x.dismiss(); fillKeys(); }).show(); break; }
        } }).show();
    }
    private void restyle() {
        Extras.applyTheme(this); for (TerminalSession s : Box.sessions) if (s.getEmulator() != null) s.getEmulator().mColors.reset();
        term.setBackgroundColor(Extras.background(this)); term.setTypeface(Extras.typeface(this)); fillKeys(); term.invalidate();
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
    /** A tap on a link opens it in the phone's browser; elsewhere a tap brings the keyboard. */
    @Override public void onSingleTapUp(MotionEvent e) {
        TerminalSession s = session(); String url = null;
        if (s != null && s.getEmulator() != null) { int[] cr = term.getColumnAndRow(e, true); int cols = s.getEmulator().mColumns;
            try { url = Extras.urlAt(s.getEmulator().getScreen().getSelectedText(0, cr[1], cols, cr[1], false, false), cr[0]); } catch (RuntimeException x) { url = null; } }
        if (url != null) { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); return; } catch (ActivityNotFoundException x) { toast("No app opens " + url); } }
        keyboard(true);
    }
    @Override public boolean shouldBackButtonBeMappedToEscape() { return false; }
    @Override public boolean shouldEnforceCharBasedInput() { return true; }
    @Override public boolean shouldUseCtrlSpaceWorkaround() { return false; }
    @Override public boolean isTerminalViewSelected() { return true; }
    @Override public void copyModeChanged(boolean copyMode) { }
    /** Keys of a hardware (Bluetooth, USB) keyboard: Ctrl+Shift+V/C paste and copy, Ctrl+Shift+T/W new and close tab, Ctrl+Tab next tab, Ctrl+= and Ctrl+- the font. */
    private boolean shortcut(int keyCode, KeyEvent e) {
        if (e == null || !e.isCtrlPressed()) return false; boolean shift = e.isShiftPressed();
        if (shift && keyCode == KeyEvent.KEYCODE_V) { onPasteTextFromClipboard(session()); return true; }
        if (shift && keyCode == KeyEvent.KEYCODE_C) { copyScreen(); return true; }
        if (shift && keyCode == KeyEvent.KEYCODE_T) { add(); return true; }
        if (shift && keyCode == KeyEvent.KEYCODE_W) { close(current); return true; }
        if (shift && keyCode == KeyEvent.KEYCODE_F) { find(); return true; }
        if (keyCode == KeyEvent.KEYCODE_TAB && Box.sessions.size() > 1) { show((current + (shift ? Box.sessions.size() - 1 : 1)) % Box.sessions.size()); return true; }
        if (!shift && (keyCode == KeyEvent.KEYCODE_EQUALS || keyCode == KeyEvent.KEYCODE_PLUS || keyCode == KeyEvent.KEYCODE_MINUS)) { onScale(keyCode == KeyEvent.KEYCODE_MINUS ? 0.85f : 1.15f); return true; }
        return false;
    }
    @Override public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession session) {
        if (shortcut(keyCode, e)) return true;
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
