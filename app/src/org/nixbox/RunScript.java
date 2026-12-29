package org.nixbox;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

/**
 * What the home screen widget and the shortcuts open: runs one script of ~/.shortcuts, in a new terminal tab, or without a terminal for
 * ~/.shortcuts/tasks. It shows nothing itself. The intent must carry the app's token (Scripts.token): Android lets any app start an
 * exported activity, and only NixBox's own widget and the shortcuts it made know the token.
 */
public class RunScript extends Activity {
    static final String ACTION = "org.nixbox.cli.a31.RUN_SCRIPT", NAME = "script", TOKEN = "token";
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent i = getIntent(); String name = i.getStringExtra(NAME), token = i.getStringExtra(TOKEN);
        if (token == null || !Extras.constantEquals(token, Scripts.token(this))) { Log.w("nixbox", "RunScript: wrong token"); finish(); return; }
        Scripts.Script s = Scripts.find(this, Scripts.SHORTCUTS, name, true);
        if (s == null) { Toast.makeText(this, "NixBox: no script ~/.shortcuts/" + name, Toast.LENGTH_LONG).show(); finish(); return; }
        if (s.background) { Scripts.background(this, s); Toast.makeText(this, "NixBox: " + s.name + " runs", Toast.LENGTH_SHORT).show(); }
        else startActivity(new Intent(this, Main.class).setAction(Main.ACTION_SCRIPT).putExtra(NAME, s.guest).putExtra(TOKEN, token).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
