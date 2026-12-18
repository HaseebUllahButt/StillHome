package dev.stillhome;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.UUID;

/** Each grant names one random, short-lived copy in a dedicated cache directory. */
public final class ShareProvider extends ContentProvider {
    private static final String ROOT = "content://dev.stillhome.share/";
    static final long HOUR = 3600000;

    private static File directory(Context context) {
        return new File(context.getCacheDir(), "shares");
    }

    static File create(Context context, String name) throws IOException {
        File dir = directory(context);
        if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException();
        if (!name.matches("[A-Za-z0-9_.]+[.](apk|zip)")) throw new IOException();
        File copy = new File(dir, UUID.randomUUID() + "_" + name);
        if (!copy.createNewFile()) throw new IOException();
        return copy;
    }

    static Uri uri(File copy) { return Uri.parse(ROOT + copy.getName()); }

    private static boolean expired(File file) {
        return System.currentTimeMillis() - file.lastModified() >= HOUR;
    }

    static void clean(Context context) {
        File[] files = directory(context).listFiles();
        if (files == null) return;
        for (File file : files) {
            if (expired(file)) {
                context.revokeUriPermission(uri(file), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                file.delete();
            }
        }
    }

    // Reject all aliases, including encoded separators and extra path components.
    private File resolve(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null || !name.matches("[a-f0-9-]{36}_[A-Za-z0-9_.]+[.](apk|zip)")
                || !uri.toString().equals(ROOT + name)) return null;
        File copy = new File(directory(getContext()), name);
        return copy.isFile() && !expired(copy) ? copy : null;
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        if (resolve(uri) == null) return null;
        return uri.toString().endsWith(".zip") ? "application/zip" : "application/vnd.android.package-archive";
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File copy = resolve(uri);
        if (copy == null || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
        File copy = resolve(uri);
        if (copy == null) return null;
        if (columns == null) columns = new String[]{ OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(copy.getName().substring(37));
            else if (OpenableColumns.SIZE.equals(column)) row.add(copy.length());
            else row.add(null);
        }
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String s, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] args) { throw new UnsupportedOperationException(); }
}
