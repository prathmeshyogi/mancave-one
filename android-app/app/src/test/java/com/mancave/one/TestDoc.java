package com.mancave.one;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;

/** Only in the test copy of the app: a made-up place for the second daily copy, which can be told to misbehave the way a real one might. */
public class TestDoc extends ContentProvider {
  static final Uri AT = Uri.parse("content://com.mancave.one.test.doc/copy");
  static volatile String how = ""; // cut, cutonce, blind, denied, away, offline
  static File file(android.content.Context c) { return new File(c.getCacheDir(), "testdoc.bin"); }
  private boolean wrote; private int cuts;
  @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
    if (how.equals("denied")) throw new SecurityException("no");
    if (how.equals("offline")) throw new FileNotFoundException("no");
    boolean w = mode.contains("w"); File f = file(getContext()); if (w) wrote = true;
    if (!w && how.equals("blind")) throw new FileNotFoundException("not for reading");
    if (!w && wrote && how.startsWith("cut")) { wrote = false; if (how.equals("cutonce")) how = ""; if (how.equals("cuttwice")) { if (++cuts == 2) { cuts = 0; how = ""; } } try (RandomAccessFile r = new RandomAccessFile(f, "rw")) { r.setLength(r.length() / 2); } catch (IOException e) { throw new FileNotFoundException("test"); } }
    if (!w) wrote = false; // a cut belongs to the read right after a write, never to a later look at an older file
    return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode));
  }
  @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { if (how.equals("denied")) throw new SecurityException("no"); MatrixCursor m = new MatrixCursor(new String[] {"document_id"}); if (!how.equals("away")) m.addRow(new Object[] {"copy"}); return m; }
  @Override public boolean onCreate() { return true; }
  @Override public String getType(Uri u) { return "application/octet-stream"; }
  @Override public Uri insert(Uri u, ContentValues v) { return null; }
  @Override public int delete(Uri u, String s, String[] a) { return 0; }
  @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}