package org.nixbox;

import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import android.widget.RemoteViews;

/** The home screen widget: the scripts of ~/.shortcuts (and ~/.shortcuts/tasks), one tap runs one; ↻ reads the folder again. */
public class Widget extends AppWidgetProvider {
    static final int MUTABLE = 0x02000000;     // PendingIntent.FLAG_MUTABLE (Android 12); Android 11's PendingIntents are mutable by default
    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
            Intent list = new Intent(c, WidgetList.class).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
            list.setData(Uri.parse(list.toUri(Intent.URI_INTENT_SCHEME)));      // one list per widget
            v.setRemoteAdapter(R.id.widget_list, list); v.setEmptyView(R.id.widget_list, R.id.widget_empty);
            Intent run = new Intent(c, RunScript.class).setAction(RunScript.ACTION).putExtra(RunScript.TOKEN, Scripts.token(c));
            v.setPendingIntentTemplate(R.id.widget_list, PendingIntent.getActivity(c, id, run, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? MUTABLE : 0)));
            Intent again = new Intent(c, Widget.class).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
            v.setOnClickPendingIntent(R.id.widget_refresh, PendingIntent.getBroadcast(c, 0, again, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            v.setOnClickPendingIntent(R.id.widget_title, PendingIntent.getActivity(c, 0, new Intent(c, Main.class), PendingIntent.FLAG_IMMUTABLE));
            m.updateAppWidget(id, v);
        }
        m.notifyAppWidgetViewDataChanged(ids, R.id.widget_list);
    }
    /** After a change of ~/.shortcuts (the menu's "Refresh widget", or `nixbox-bridge widget-refresh`). */
    static void refresh(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c); int[] ids = m.getAppWidgetIds(new ComponentName(c, Widget.class));
        if (ids.length > 0) new Widget().onUpdate(c, m, ids);
    }
}
