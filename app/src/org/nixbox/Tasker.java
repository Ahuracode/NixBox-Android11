package org.nixbox;

import android.app.*;
import android.content.*;
import android.os.*;
import android.text.InputType;
import android.widget.*;
import java.util.*;

/**
 * A Tasker (and Locale) action plugin, as Termux:Tasker: Tasker > Action > Plugin > NixBox CLI runs a script of ~/.config/nixbox/tasker
 * (or ~/.termux/tasker) with arguments (Tasker's %variables are filled in). With "Wait for the result", Tasker gets %stdout, %stderr and
 * %result (the exit code) and %err when it could not run; otherwise it starts the script and goes on.
 * This class is the screen where the action is set up; Fire runs it.
 */
public class Tasker extends Activity {
    static final String EDIT = "com.twofortyfouram.locale.intent.action.EDIT_SETTING", FIRE = "com.twofortyfouram.locale.intent.action.FIRE_SETTING";
    static final String BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE", BLURB = "com.twofortyfouram.locale.intent.extra.BLURB";
    static final String T_VARS = "net.dinglisch.android.tasker.extras.VARIABLES", T_REPLACE = "net.dinglisch.android.tasker.extras.VARIABLE_REPLACE_KEYS",
        T_TIMEOUT = "net.dinglisch.android.tasker.extras.REQUESTED_TIMEOUT", T_RELEVANT = "net.dinglisch.android.tasker.RELEVANT_VARIABLES";
    static final String K_SCRIPT = "org.nixbox.script", K_ARGS = "org.nixbox.args", K_WAIT = "org.nixbox.wait";
    static final int WAIT_MS = 9000;    // a receiver of an ordered broadcast has about 10 s

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        List<Scripts.Script> all = Scripts.list(this, Scripts.TASKER, false);
        Bundle old = getIntent().getBundleExtra(BUNDLE);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); int pad = Math.round(16 * getResources().getDisplayMetrics().density); l.setPadding(pad, pad, pad, pad);
        TextView help = new TextView(this); l.addView(help);
        Spinner pick = new Spinner(this); List<String> names = new ArrayList<>(); for (Scripts.Script s : all) names.add(s.name);
        pick.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names)); l.addView(pick);
        EditText args = new EditText(this); args.setHint("Arguments (one per line; Tasker %variables work)"); args.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE); l.addView(args);
        CheckBox wait = new CheckBox(this); wait.setText("Wait for the result (%stdout, %stderr, %result; at most 9 s)"); l.addView(wait);
        if (all.isEmpty()) help.setText("No scripts yet. In NixBox:\n  mkdir -p ~/.config/nixbox/tasker\n  nano ~/.config/nixbox/tasker/hello\n  chmod +x ~/.config/nixbox/tasker/hello\nThen open this again.");
        else help.setText("Script of ~/.config/nixbox/tasker or ~/.termux/tasker:");
        if (old != null) { int i = names.indexOf(old.getString(K_SCRIPT)); if (i >= 0) pick.setSelection(i); args.setText(old.getString(K_ARGS, "")); wait.setChecked(old.getBoolean(K_WAIT)); }
        new AlertDialog.Builder(this).setTitle("NixBox CLI: run a script").setView(new ScrollView(this) { { addView(l); } })
            .setPositiveButton("Done", (d, w) -> {
                if (all.isEmpty()) { finish(); return; }
                String name = (String) pick.getSelectedItem(); Bundle out = new Bundle();
                out.putString(K_SCRIPT, name); out.putString(K_ARGS, args.getText().toString()); out.putBoolean(K_WAIT, wait.isChecked());
                out.putString(T_REPLACE, K_ARGS);     // Tasker fills %variables into the arguments
                Intent r = new Intent().putExtra(BUNDLE, out).putExtra(BLURB, name + (args.length() > 0 ? " " + args.getText().toString().replace('\n', ' ') : "") + (wait.isChecked() ? " (waits)" : ""));
                if (wait.isChecked()) { r.putExtra(T_TIMEOUT, WAIT_MS + 1000); r.putExtra(T_RELEVANT, new String[] { "%stdout\nOutput\nWhat the script printed", "%stderr\nErrors\nWhat it printed as errors", "%result\nExit code\n0 when it worked" }); }
                setResult(RESULT_OK, r); finish(); })
            .setNegativeButton("Cancel", (d, w) -> finish()).setOnCancelListener(d -> finish()).show();
    }

    /** Tasker fires the action. */
    public static class Fire extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            if (!FIRE.equals(i.getAction())) return;
            Bundle b = i.getBundleExtra(BUNDLE); if (b == null) return;
            Scripts.Script s = Scripts.find(c, Scripts.TASKER, b.getString(K_SCRIPT), false);
            List<String> args = new ArrayList<>(); for (String a : b.getString(K_ARGS, "").split("\n")) if (!a.isEmpty()) args.add(a);
            boolean wait = b.getBoolean(K_WAIT) && isOrderedBroadcast();
            if (s == null) { if (wait) vars(this, "", "", -1, "no script " + b.getString(K_SCRIPT) + " in ~/.config/nixbox/tasker"); return; }
            Context app = c.getApplicationContext();
            if (!wait) { new Thread(() -> Scripts.run(app, s, args, 0), "tasker " + s.name).start(); return; }
            PendingResult p = goAsync();
            new Thread(() -> { Scripts.Result r = Scripts.run(app, s, args, WAIT_MS);
                Bundle v = new Bundle(); v.putString("%stdout", r.out.trim()); v.putString("%stderr", r.err.trim()); v.putString("%result", String.valueOf(r.code));
                if (r.error != null || r.timedOut) v.putString("%err", r.error != null ? r.error : "still running after " + WAIT_MS / 1000 + " s");
                Bundle extras = new Bundle(); extras.putBundle(T_VARS, v); p.setResultCode(r.error == null && !r.timedOut && r.code == 0 ? Activity.RESULT_OK : Activity.RESULT_FIRST_USER + 1); /* Tasker: OK, or failed */ p.setResultExtras(extras); p.finish(); }, "tasker " + s.name).start();
        }
        private static void vars(BroadcastReceiver r, String out, String err, int code, String error) {
            Bundle v = new Bundle(); v.putString("%stdout", out); v.putString("%stderr", err); v.putString("%result", String.valueOf(code)); v.putString("%err", error);
            Bundle e = new Bundle(); e.putBundle(T_VARS, v); r.setResultCode(Activity.RESULT_FIRST_USER + 1); r.setResultExtras(e);
        }
    }
}
