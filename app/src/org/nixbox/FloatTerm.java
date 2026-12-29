package org.nixbox;

import android.app.Service;
import android.content.*;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

/**
 * A terminal in a small window over other apps (as Termux:Float), with its own session. Drag the bar to move it, ⤡ to resize it, – to
 * shrink it to its bar, ▢ to open NixBox, ✕ to close it. It takes the keyboard only after a tap on it and gives it back after a tap
 * elsewhere, so the app below keeps working. Needs "Appear on top" (SYSTEM_ALERT_WINDOW); runs in the app's process, which the
 * foreground service of Linux keeps alive.
 */
public class FloatTerm extends Service implements TerminalViewClient, TerminalSessionClient {
    private static final int BG = 0xf0101418, BAR = 0xff1b232b, TEXT = 0xffdfe6ec;
    private WindowManager wm; private LinearLayout root; private TerminalView term; private WindowManager.LayoutParams lp; private TerminalSession session;
    private boolean small; private int fullHeight; private final Handler ui = new Handler(Looper.getMainLooper());
    static volatile boolean open;

    @Override public IBinder onBind(Intent i) { return null; }
    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && "close".equals(i.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (root != null) return START_NOT_STICKY;
        if (!android.provider.Settings.canDrawOverlays(this)) { Toast.makeText(this, "NixBox: allow \"Appear on top\" first", Toast.LENGTH_LONG).show(); stopSelf(); return START_NOT_STICKY; }
        Box.begin(this, false);
        wm = getSystemService(WindowManager.class); show(); open = true;
        return START_NOT_STICKY;
    }
    private TextView button(String t, String what, View.OnClickListener l) {
        TextView b = new TextView(this); b.setText(t); b.setTextColor(TEXT); b.setTextSize(16); b.setGravity(Gravity.CENTER); b.setContentDescription(what); b.setOnClickListener(l); return b;
    }
    private void show() {
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(BG); bg.setCornerRadius(dp(8)); bg.setStroke(dp(1), 0xff26313b); root.setBackground(bg);
        LinearLayout bar = new LinearLayout(this); bar.setBackgroundColor(BAR); bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this); title.setText("  NixBox"); title.setTextColor(TEXT); title.setTextSize(13);
        bar.addView(title, new LinearLayout.LayoutParams(0, dp(34), 1)); title.setGravity(Gravity.CENTER_VERTICAL);
        TextView resize = button("⤡", "Resize: drag", null), shrink = button("–", "Shrink to the bar", v -> shrink()), app = button("▢", "Open NixBox", v -> openApp()), close = button("✕", "Close the floating terminal", v -> stopSelf());
        for (TextView b : new TextView[] { resize, shrink, app, close }) bar.addView(b, new LinearLayout.LayoutParams(dp(38), dp(34)));
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        term = new TerminalView(this, null); term.setTerminalViewClient(this); term.setTextSize(dp(11)); term.setTypeface(Extras.typeface(this)); term.setBackgroundColor(Extras.background(this));
        term.setFocusable(true); term.setFocusableInTouchMode(true);
        root.addView(term, new LinearLayout.LayoutParams(-1, 0, 1));
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        lp = new WindowManager.LayoutParams(Math.min(m.widthPixels - dp(16), dp(360)), fullHeight = Math.min(m.heightPixels / 2, dp(320)),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START; lp.x = dp(8); lp.y = dp(80); lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        drag(bar, false); drag(title, false); drag(resize, true);
        // a tap outside: give the keyboard back to the app below
        root.setOnTouchListener((v, e) -> { if (e.getAction() == MotionEvent.ACTION_OUTSIDE) focus(false); return false; });
        wm.addView(root, lp);
        session = new TerminalSession(Box.shell(this, 0), 3000, this); term.attachSession(session);
    }
    /** Moves the window (or, with resize, changes its size) with the finger. */
    private void drag(View v, boolean resize) {
        float[] start = new float[4];
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: start[0] = e.getRawX(); start[1] = e.getRawY(); start[2] = resize ? lp.width : lp.x; start[3] = resize ? lp.height : lp.y; return true;
            case MotionEvent.ACTION_MOVE:
                if (resize) { lp.width = Math.max(dp(200), (int) (start[2] + e.getRawX() - start[0])); if (!small) lp.height = fullHeight = Math.max(dp(140), (int) (start[3] + e.getRawY() - start[1])); }
                else { lp.x = (int) (start[2] + e.getRawX() - start[0]); lp.y = (int) (start[3] + e.getRawY() - start[1]); }
                wm.updateViewLayout(root, lp); return true;
            case MotionEvent.ACTION_UP: if (Math.abs(e.getRawX() - start[0]) < dp(4) && Math.abs(e.getRawY() - start[1]) < dp(4)) x.performClick(); return true;
            }
            return false; });
    }
    private void shrink() { small = !small; term.setVisibility(small ? View.GONE : View.VISIBLE); lp.height = small ? WindowManager.LayoutParams.WRAP_CONTENT : fullHeight; if (small) focus(false); wm.updateViewLayout(root, lp); }
    private void openApp() { focus(false); Intent i = new Intent(this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); }
    /** With focus the window gets the keyboard (and Back); without, touches outside it and the keyboard go to the app below. */
    private void focus(boolean on) {
        if (root == null) return; boolean has = (lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0; if (has == on) { if (on) keyboard(); return; }
        if (on) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE; else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        wm.updateViewLayout(root, lp);
        if (on) keyboard(); else getSystemService(InputMethodManager.class).hideSoftInputFromWindow(term.getWindowToken(), 0);
    }
    private void keyboard() { term.requestFocus(); ui.postDelayed(() -> getSystemService(InputMethodManager.class).showSoftInput(term, 0), 100); }
    @Override public void onDestroy() {
        open = false;
        if (session != null) session.finishIfRunning();
        try { if (root != null) wm.removeView(root); } catch (RuntimeException e) { Log.w("nixbox", "float", e); }
        root = null; super.onDestroy();
    }

    // ---- TerminalViewClient ----
    @Override public float onScale(float scale) { return 1.0f; }
    @Override public void onSingleTapUp(MotionEvent e) { focus(true); }
    @Override public boolean shouldBackButtonBeMappedToEscape() { return false; }
    @Override public boolean shouldEnforceCharBasedInput() { return true; }
    @Override public boolean shouldUseCtrlSpaceWorkaround() { return false; }
    @Override public boolean isTerminalViewSelected() { return true; }
    @Override public void copyModeChanged(boolean copyMode) { }
    @Override public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession s) {
        if (keyCode == KeyEvent.KEYCODE_BACK) { focus(false); return true; }
        if (keyCode == KeyEvent.KEYCODE_ENTER && s != null && !s.isRunning()) { stopSelf(); return true; }
        return false;
    }
    @Override public boolean onKeyUp(int keyCode, KeyEvent e) { return keyCode == KeyEvent.KEYCODE_BACK; }
    @Override public boolean onLongPress(MotionEvent event) { return false; }
    @Override public boolean readControlKey() { return false; }
    @Override public boolean readAltKey() { return false; }
    @Override public boolean readShiftKey() { return false; }
    @Override public boolean readFnKey() { return false; }
    @Override public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession s) { return false; }
    @Override public void onEmulatorSet() { }
    // ---- TerminalSessionClient ----
    @Override public void onTextChanged(TerminalSession s) { if (term != null) term.onScreenUpdated(); }
    @Override public void onTitleChanged(TerminalSession s) { }
    @Override public void onSessionFinished(TerminalSession s) { }
    @Override public void onCopyTextToClipboard(TerminalSession s, String text) { getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("NixBox", text)); }
    @Override public void onPasteTextFromClipboard(TerminalSession s) {
        ClipData c = getSystemService(ClipboardManager.class).getPrimaryClip(); if (s == null || c == null || c.getItemCount() == 0) return;
        CharSequence t = c.getItemAt(0).coerceToText(this); if (t != null && s.getEmulator() != null) s.getEmulator().paste(t.toString());
    }
    @Override public void onBell(TerminalSession s) { }
    @Override public void onColorsChanged(TerminalSession s) { if (term != null) term.invalidate(); }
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
