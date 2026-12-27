package org.nixbox;
import android.view.Surface;
final class Native {
    static { System.loadLibrary("nbdisplay"); }
    /** Listens for the X server at this socket. */
    static native boolean listen(String path);
    /** The surface to show on, or null while there is none. */
    static native void surface(Surface s, int w, int h, int mhz);
    static native void send(int type, int a, int b, int c, int d);
    static native long frames();
    static final int TOUCH = 2, MOVE = 3, REL = 4, BUTTON = 5, SCROLL = 6, KEY = 7;
}
