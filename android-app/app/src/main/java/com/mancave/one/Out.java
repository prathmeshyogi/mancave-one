package com.mancave.one;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/**
 * Hands one paper to the app the user chose in Send. It can only read the copy made for that send, only by name,
 * and only an app that was given the link may ask. Nothing can be written through it.
 */
public final class Out extends ContentProvider {
  static File dir(android.content.Context c) { return new File(c.getCacheDir(), "out"); }

  private File file(Uri u) throws FileNotFoundException {
    String n = u.getLastPathSegment();
    if (n == null || n.isEmpty() || n.startsWith(".") || n.contains("/") || n.contains("\\")) throw new FileNotFoundException();
    File f = new File(dir(getContext()), n);
    if (!f.isFile()) throw new FileNotFoundException();
    return f;
  }

  @Override public boolean onCreate() { return true; }
  @Override public String getType(Uri u) {
    String n = String.valueOf(u.getLastPathSegment()), t = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(n.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.US));
    return t == null ? "application/octet-stream" : t;
  }
  @Override public Cursor query(Uri u, String[] cols, String sel, String[] args, String sort) {
    if (cols == null) cols = new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
    MatrixCursor c = new MatrixCursor(cols);
    try {
      File f = file(u); Object[] row = new Object[cols.length];
      for (int n = 0; n < cols.length; n++) row[n] = OpenableColumns.DISPLAY_NAME.equals(cols[n]) ? f.getName() : OpenableColumns.SIZE.equals(cols[n]) ? (Object) f.length() : null;
      c.addRow(row);
    } catch (FileNotFoundException e) { /* an empty answer */ }
    return c;
  }
  @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
    if (!"r".equals(mode)) throw new FileNotFoundException();
    return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
  }
  @Override public Uri insert(Uri u, ContentValues v) { return null; }
  @Override public int delete(Uri u, String s, String[] a) { return 0; }
  @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
