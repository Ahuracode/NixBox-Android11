package org.nixbox;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/**
 * Hands files of the Linux system to other apps (open, share, logs) as content:// addresses, which Android requires since 7: an app may not
 * pass file:// paths. Not exported: an app reaches a file only through an address NixBox gave it with a read grant.
 */
public final class Shared extends ContentProvider {
    static String authority(Context c) { return c.getPackageName() + ".files"; }
    /** The file on the phone for a path inside Linux (/home/nixbox/x, or /android/storage/x for the phone's shared storage). */
    static File guest(String root, String path) throws IOException {
        String p = new File(path).getCanonicalPath();      // resolves .. (not links: the guest's own links point into the guest)
        if (p.equals("/android/storage") || p.startsWith("/android/storage/")) return new File("/storage/emulated/0" + p.substring(16));
        return new File(root + p);
    }
    static Uri uri(Context c, String root, File f) throws IOException {
        String p = f.getCanonicalPath(), r = new File(root).getCanonicalPath();
        if (!p.startsWith(r + "/") && !p.startsWith(c.getExternalFilesDir(null).getCanonicalPath() + "/") && !p.startsWith("/storage/emulated/0/")) throw new IOException("outside Linux");
        return new Uri.Builder().scheme("content").authority(authority(c)).path(p).build();
    }
    private File file(Uri u) throws FileNotFoundException {
        try { File f = new File(u.getPath()).getCanonicalFile(); String r = new File(Box.root(getContext())).getCanonicalPath(), x = getContext().getExternalFilesDir(null).getCanonicalPath();
            String p = f.getPath(); if (p.startsWith(r + "/") || p.startsWith(x + "/") || p.startsWith("/storage/emulated/0/")) return f; }
        catch (IOException e) { throw new FileNotFoundException(e.getMessage()); }
        throw new FileNotFoundException("outside Linux");
    }
    @Override public boolean onCreate() { return true; }
    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public String getType(Uri u) { return Bridge.mime(u.getLastPathSegment() == null ? "" : u.getLastPathSegment()); }
    @Override public Cursor query(Uri u, String[] cols, String sel, String[] args, String sort) {
        File f; try { f = file(u); } catch (FileNotFoundException e) { return null; }
        if (cols == null) cols = new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        MatrixCursor m = new MatrixCursor(cols, 1); Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) row[i] = OpenableColumns.DISPLAY_NAME.equals(cols[i]) ? f.getName() : OpenableColumns.SIZE.equals(cols[i]) ? (Object) f.length() : null;
        m.addRow(row); return m;
    }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
