package com.vexon.vpn;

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

/**
 * Minimal content provider used only to hand a just-exported .vxn file to the share sheet / "save as".
 * Serves files from getCacheDir()/vxn_exports/ only (nothing else, no path traversal: basename is re-derived).
 * Written by hand instead of androidx's FileProvider so the project needs no AndroidX dependency.
 */
public class VxnFileProvider extends ContentProvider {
    public static final String AUTHORITY = "com.vexon.vpn.fileprovider";

    public static Uri uriFor(Context ctx, File file) {
        return Uri.parse("content://" + AUTHORITY + "/vxn/" + Uri.encode(file.getName()));
    }

    private File fileFor(Uri uri) {
        String name = new File(uri.getPath() == null ? "" : uri.getPath()).getName(); // strip any path, keep basename only
        return new File(new File(getContext().getCacheDir(), "vxn_exports"), name);
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) { return "application/octet-stream"; }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        File f = fileFor(uri);
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        c.addRow(new Object[]{f.getName(), f.length()});
        return c;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
