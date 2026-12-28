import android.os.SystemClock;
import android.view.*;
import java.util.*;

/** Real fingers from adb, for tests: each argument is one finger "x,y,downMs,upMs[,jitter]", times from the start; fingers may overlap. */
public class Fingers {
    public static void main(String[] a) throws Exception {
        Class<?> g = Class.forName("android.hardware.input.InputManagerGlobal"); Object im = g.getMethod("getInstance").invoke(null); java.lang.reflect.Method inject = g.getMethod("injectInputEvent", InputEvent.class, int.class);
        int n = a.length; float[][] f = new float[n][]; int end = 0; for (int i = 0; i < n; i++) { String[] s = a[i].split(","); f[i] = new float[5]; for (int k = 0; k < s.length; k++) f[i][k] = Float.parseFloat(s[k]); end = Math.max(end, (int) f[i][3]); }
        List<Integer> down = new ArrayList<>(); long t0 = SystemClock.uptimeMillis(), first = t0; Random r = new Random(1);
        for (int t = 0; t <= end + 8; t += 8) {
            while (SystemClock.uptimeMillis() < t0 + t) Thread.sleep(1);
            for (int i = 0; i < n; i++) { if (down.contains(i) && t >= f[i][3]) { send(im, inject, first, f, down, MotionEvent.ACTION_UP, i, r); down.remove((Integer) i); }
                if (!down.contains(i) && t >= f[i][2] && t < f[i][3]) { down.add(i); if (down.size() == 1) first = SystemClock.uptimeMillis(); send(im, inject, first, f, down, MotionEvent.ACTION_DOWN, i, r); } }
            if (!down.isEmpty()) send(im, inject, first, f, down, MotionEvent.ACTION_MOVE, -1, r);
        }
    }
    static void send(Object im, java.lang.reflect.Method inject, long first, float[][] f, List<Integer> down, int act, int who, Random r) throws Exception {
        int n = down.size(); MotionEvent.PointerProperties[] p = new MotionEvent.PointerProperties[n]; MotionEvent.PointerCoords[] c = new MotionEvent.PointerCoords[n];
        for (int k = 0; k < n; k++) { int i = down.get(k); p[k] = new MotionEvent.PointerProperties(); p[k].id = i; p[k].toolType = MotionEvent.TOOL_TYPE_FINGER; c[k] = new MotionEvent.PointerCoords(); float j = act == MotionEvent.ACTION_MOVE ? f[i][4] : 0; c[k].x = f[i][0] + (r.nextFloat() - .5f) * j; c[k].y = f[i][1] + (r.nextFloat() - .5f) * j; c[k].pressure = 1; c[k].size = .1f; }
        int a = act; if (who >= 0 && n > 1) a = (act == MotionEvent.ACTION_DOWN ? MotionEvent.ACTION_POINTER_DOWN : MotionEvent.ACTION_POINTER_UP) | down.indexOf(who) << 8;
        MotionEvent e = MotionEvent.obtain(first, SystemClock.uptimeMillis(), a, n, p, c, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0); inject.invoke(im, e, 0); e.recycle();
    }
}
