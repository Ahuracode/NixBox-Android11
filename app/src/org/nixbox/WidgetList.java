package org.nixbox;

import android.content.*;
import android.widget.*;
import java.util.*;

/** The rows of the widget: one per script, ⚙ in front of the ones that run without a terminal. */
public class WidgetList extends RemoteViewsService {
    @Override public RemoteViewsFactory onGetViewFactory(Intent i) {
        Context c = getApplicationContext();
        return new RemoteViewsFactory() {
            List<Scripts.Script> all = new ArrayList<>();
            @Override public void onCreate() { }
            @Override public void onDataSetChanged() { all = Scripts.list(c, Scripts.SHORTCUTS, true); }
            @Override public void onDestroy() { }
            @Override public int getCount() { return all.size(); }
            @Override public RemoteViews getViewAt(int n) {
                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_item); if (n >= all.size()) return v;
                Scripts.Script s = all.get(n); String label = s.background ? "⚙ " + s.name.substring(6) : s.name;
                v.setTextViewText(R.id.widget_item, label);
                v.setOnClickFillInIntent(R.id.widget_item, new Intent().putExtra(RunScript.NAME, s.name));
                return v;
            }
            @Override public RemoteViews getLoadingView() { return null; }
            @Override public int getViewTypeCount() { return 1; }
            @Override public long getItemId(int n) { return n < all.size() ? all.get(n).name.hashCode() : n; }
            @Override public boolean hasStableIds() { return true; }
        };
    }
}
