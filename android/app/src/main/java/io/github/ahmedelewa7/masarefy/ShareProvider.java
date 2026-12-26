package io.github.ahmedelewa7.masarefy;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Hands exported files (backup, CSV) to the app the user picks in the share sheet. Read-only. */
public class ShareProvider extends ContentProvider {
    private static File dir(Context c) {
        return new File(c.getCacheDir(), "shared");
    }

    /** Writes the file, replacing earlier exports, and returns a uri for it. */
    static Uri write(Context c, String name, String text) throws IOException {
        File dir = dir(c);
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
        String safe = new File(name).getName();
        try (FileOutputStream out = new FileOutputStream(new File(dir, safe))) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return new Uri.Builder().scheme("content").authority(c.getPackageName() + ".share").appendPath(safe).build();
    }

    private File file(Uri uri) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        File f = name == null ? null : new File(dir(getContext()), new File(name).getName());
        if (f == null || !f.isFile()) throw new FileNotFoundException(String.valueOf(uri));
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        return String.valueOf(uri.getLastPathSegment()).endsWith(".csv") ? "text/csv" : "text/plain";
    }

    @Override public Cursor query(Uri uri, String[] projection, String sel, String[] args, String sort) {
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        try {
            File f = file(uri);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
                else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
            }
            c.addRow(row);
        } catch (FileNotFoundException ignored) {
            // an old uri: return no rows
        }
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
