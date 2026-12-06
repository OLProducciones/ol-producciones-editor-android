package com.olproducciones.editor;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Sirve el APK descargado (files externos/update.apk) al instalador del paquete, sin AndroidX. */
public class ApkProvider extends ContentProvider {
  @Override public boolean onCreate() { return true; }

  File f() { return new File(getContext().getExternalFilesDir(null), "update.apk"); }

  @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    return ParcelFileDescriptor.open(f(), ParcelFileDescriptor.MODE_READ_ONLY);
  }

  @Override public String getType(Uri uri) { return "application/vnd.android.package-archive"; }

  @Override public Cursor query(Uri uri, String[] proj, String sel, String[] args, String ord) {
    MatrixCursor c = new MatrixCursor(new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE });
    File f = f();
    c.addRow(new Object[] { "update.apk", f.exists() ? f.length() : 0 });
    return c;
  }

  @Override public Uri insert(Uri uri, ContentValues v) { return null; }
  @Override public int delete(Uri uri, String s, String[] a) { return 0; }
  @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
