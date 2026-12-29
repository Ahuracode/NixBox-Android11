package org.nixbox;

import android.content.*;
import android.util.Log;

/**
 * After the phone starts (and the user unlocked it once: the app's files are encrypted until then), starts Linux when the user asked for
 * it in Settings ("Start Linux when the phone starts") or has boot scripts (~/.config/nixbox/boot or ~/.termux/boot, as Termux:Boot).
 * Android 11 lets a boot receiver start a foreground service. Samsung delivers it only when NixBox is not among the "Deep sleeping apps".
 */
public class Boot extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
        if (!Box.installed(c)) return;
        boolean scripts = !Scripts.list(c, Scripts.BOOT, false).isEmpty();
        if (!scripts && !Extras.prefs(c).getBoolean("bootStart", false)) return;
        Log.i("nixbox", "phone started: starting Linux" + (scripts ? " and the boot scripts" : ""));
        Box.app = c.getApplicationContext();
        try { c.startForegroundService(new Intent(c, Box.class).setAction("boot")); } catch (RuntimeException e) { Log.e("nixbox", "cannot start at boot", e); }
    }
}
