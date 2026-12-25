package com.plasticbuild.pb40print;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** Grants read access to exactly one verified APK in the private cache. */
public final class UpdateProvider extends ContentProvider {
  static final Uri URI = Uri.parse("content://com.plasticbuild.pb40print.updates/PB40-Print-Service.apk");
  static final String MIME = "application/vnd.android.package-archive";

  static File target(Context context) {
    return new File(context.getCacheDir(), "PB40-Print-Service-update.apk");
  }

  @Override
  public boolean onCreate() {
    return true;
  }

  @Override
  public String getType(Uri uri) {
    return URI.equals(uri) ? MIME : null;
  }

  @Override
  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    if (!URI.equals(uri) || !"r".equals(mode)) throw new FileNotFoundException();
    return ParcelFileDescriptor.open(target(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
  }

  @Override
  public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
    if (!URI.equals(uri)) throw new IllegalArgumentException();
    if (columns == null)
      columns = new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
    MatrixCursor cursor = new MatrixCursor(columns, 1);
    MatrixCursor.RowBuilder row = cursor.newRow();
    for (String name : columns) {
      if (OpenableColumns.DISPLAY_NAME.equals(name)) row.add("PB40-Print-Service.apk");
      else if (OpenableColumns.SIZE.equals(name)) row.add(target(getContext()).length());
      else row.add(null);
    }
    return cursor;
  }

  @Override
  public Uri insert(Uri uri, ContentValues values) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int update(Uri uri, ContentValues values, String s, String[] a) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int delete(Uri uri, String s, String[] a) {
    throw new UnsupportedOperationException();
  }
}
