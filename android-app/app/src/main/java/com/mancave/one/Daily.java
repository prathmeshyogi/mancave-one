package com.mancave.one;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.system.ErrnoException;
import android.system.OsConstants;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The daily copy (MC-060). Off until it is switched on. Once a day, and only if something changed, one sealed backup file goes to a folder
 * of the phone that stays when the app is removed, and the same bytes go over one document picked once, such as on Drive.
 * It is the same file Back up makes, so Restore opens it with the password alone. The Vault is never in it.
 * A copy counts only after it was read back and opened. Until then every older copy stays as it is.
 */
class Daily {
  static final int JOB = 60, NOW = 61, KEEP = 7;
  private static final Object ONE = new Object();
  static volatile boolean busy;
  /** The open app, if there is one: told whenever something here changed. */
  static volatile Runnable told;

  interface Stop { boolean now(); }
  interface Key { byte[] get() throws GeneralSecurityException, IOException; }
  /** What went wrong, as one short word the page turns into a sentence. Never anything from inside a copy. */
  static final class Bad extends IOException { final String why; Bad(String why) { super(why); this.why = why; } }

  final Context c; final File store, lock; final SharedPreferences p; final String name, keyName; final Key key;

  Daily(Context c, File store, File lock, String keyName, SharedPreferences p, String name, Key key) { this.c = c; this.store = store; this.lock = lock; this.keyName = keyName; this.p = p; this.name = name; this.key = key; }
  static Daily of(Context any) {
    Context c = any.getApplicationContext(); File dir = new File(c.getFilesDir(), "store");
    return new Daily(c, dir, new File(c.getFilesDir(), "daily.key"), "mancave.daily", c.getSharedPreferences("daily", Context.MODE_PRIVATE), String.valueOf(c.getApplicationInfo().loadLabel(c.getPackageManager())),
        () -> { if (!new File(dir, "app.key").exists()) throw new IOException("no key"); return Crypto.appKey(dir); }); // a missing key is never made anew here
  }

  boolean on() { return p.getBoolean("on", false); }

  /* ---- switching on and off ---- */

  /** Also changes the password. Copies made before still open with the one they were made with. */
  void turnOn(char[] pass) throws GeneralSecurityException, IOException {
    synchronized (ONE) {
      byte[] k = Backup.Lock.of(pass).pack();
      try { Crypto.keep(keyName, lock, k); } finally { Arrays.fill(k, (byte) 0); }
      p.edit().putBoolean("on", true).remove("mark").remove("dMark").remove("err").remove("dErr").commit();
    }
  }
  /** Copies already made are left where they are. */
  void turnOff() {
    synchronized (ONE) {
      release(p.getString("place", "")); p.edit().clear().commit();
      try { Crypto.forget(keyName, lock); } catch (GeneralSecurityException | IOException e) { lock.delete(); }
    }
  }
  /** The document that gets the second copy. Null: only the phone. What was in the old place stays there. */
  void place(Uri u) {
    synchronized (ONE) {
      String was = p.getString("place", ""); if (u == null || !u.toString().equals(was)) release(was);
      SharedPreferences.Editor e = p.edit().remove("dMark").remove("dErr").remove("dAt").remove("dOk").remove("dSure").remove("dLack");
      if (u == null) e.remove("place"); else e.putString("place", u.toString());
      e.commit();
    }
  }
  private void release(String u) { if (!u.isEmpty()) try { c.getContentResolver().releasePersistableUriPermission(Uri.parse(u), Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (RuntimeException e) { /* it was already gone */ } }

  private static ComponentName job(Context c) { return new ComponentName(c, DailyJob.class); }
  /** Makes sure the phone will do it daily. Costs nothing when it already knows. */
  static void ensure(Context c) {
    JobScheduler s = c.getSystemService(JobScheduler.class);
    if (s.getPendingJob(JOB) == null) s.schedule(new JobInfo.Builder(JOB, job(c)).setPeriodic(86400000L, 43200000L).setPersisted(true).setRequiresBatteryNotLow(true).build());
  }
  /** At once, and it goes on when the app is left. anyway: also when far less is saved than before. */
  static void soon(Context c, boolean anyway) {
    PersistableBundle b = new PersistableBundle(); b.putBoolean("anyway", anyway);
    c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(NOW, job(c)).setExpedited(true).setExtras(b).build());
  }
  static void cancel(Context c) { JobScheduler s = c.getSystemService(JobScheduler.class); s.cancel(JOB); s.cancel(NOW); }

  /** For the page: times and short words only. */
  String state() {
    try {
      String d = p.getString("place", "");
      return new JSONObject().put("on", on()).put("busy", busy).put("at", p.getLong("at", 0)).put("ok", p.getLong("ok", 0)).put("err", p.getString("err", "")).put("missed", p.getInt("missed", 0)).put("bad", p.getInt("bad", 0)).put("folder", "Documents, " + name)
          .put("place", d.isEmpty() ? "" : drive(Uri.parse(d)) ? "drive" : "other").put("dAt", p.getLong("dAt", 0)).put("dOk", p.getLong("dOk", 0)).put("dErr", p.getString("dErr", "")).put("dSure", p.getBoolean("dSure", false)).toString();
    } catch (JSONException e) { return "null"; }
  }
  private static boolean drive(Uri u) { return String.valueOf(u.getAuthority()).startsWith("com.google.android.apps.docs"); }

  /* ---- making a copy ---- */

  /** Never throws. What happened is in state(). */
  void run(boolean anyway, Stop stop) {
    synchronized (ONE) {
      if (!on()) return;
      busy = true; tellPage();
      try { go(anyway, stop); }
      catch (Bad e) { p.edit().putString("err", e.why).commit(); }
      catch (Exception | OutOfMemoryError e) { p.edit().putString("err", full(e) ? "space" : "other").commit(); }
      finally { busy = false; tellPage(); }
    }
  }
  private static void tellPage() { Runnable r = told; if (r != null) r.run(); }

  /** Everything gone, or more than half of it. Small numbers may halve without a word. */
  static boolean few(int was, int is) { return was > 0 && is == 0 || was >= 10 && is * 2 < was; }

  private void go(boolean anyway, Stop stop) throws Exception {
    Backup.Lock l; byte[] k = null;
    try { k = Crypto.kept(keyName, lock); l = Backup.Lock.unpack(k); } catch (Exception e) { throw new Bad("password"); } finally { if (k != null) Arrays.fill(k, (byte) 0); }
    Store s; List<Store.Row> rows; String mark, seeds, line; Set<String> pics, lack; // lack: what is on the phone but cannot be read, so it is not in this copy
    try {
      synchronized (Store.GATE) {
        s = Store.glance(store, key.get());
        try {
          for (int n = 1; ; n++) { // the app may save meanwhile: what was read counts only when nothing changed from before it until after it (MC-098)
            mark = s.mark(); rows = s.load(false, null); lack = new HashSet<>(s.unread); reading(); seeds = s.meta("seeds", "[]"); line = s.meta("line", ""); if (mark.equals(s.mark())) break;
            if (n == 5) throw new Bad("other");
          }
        } finally { s.close(); }
      }
      pics = Store.usedPics(rows);
    } catch (Bad e) { throw e; } catch (Exception e) { throw new Bad("closed"); }
    int things = 0, there = 0; long size = 0; for (Store.Row r : rows) { if (!"notever".equals(r.kind)) things++; size += r.data.length() * 2L; } // an older version of a note is not a thing
    for (String id : pics) { File f = new File(s.pics, id); if (f.isFile()) { there++; size += f.length(); } }
    if (things == 0 && p.getInt("things", 0) == 0) throw new Bad("none");
    // begun anew or repaired by the app itself since the last copy: that one may be the better one, so he decides (MC-099)
    if (!anyway && p.getLong("at", 0) > 0 && !line.equals(p.getString("line", "")) && !mark.equals(p.getString("mark", ""))) throw new Bad("mended");
    if (!anyway && (few(p.getInt("things", 0), things) || few(p.getInt("pics", 0), there))) throw new Bad("few");

    if (!mark.equals(p.getString("mark", "")) || !whole(p.getString("uri", ""), p.getLong("size", -1))) phone(l, s, rows, pics, lack, seeds, mark, line, things, size, anyway, stop);
    else p.edit().putLong("ok", now()).putString("line", line).remove("err").commit();

    String d = p.getString("place", ""); if (d.isEmpty()) return;
    try { second(Uri.parse(d), mark, anyway, stop); p.edit().putLong("dOk", now()).remove("dErr").commit(); }
    catch (Bad e) { p.edit().putString("dErr", e.why).commit(); }
    catch (SecurityException e) { p.edit().putString("dErr", "gone").commit(); }
    catch (Exception e) { p.edit().putString("dErr", full(e) ? "space" : "busy").commit(); }
  }

  /* ---- on the phone ---- */

  private static final Uri FILES = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
  String folder() { return "Documents/" + name + "/"; }
  long now() { return System.currentTimeMillis(); }
  long room() { return c.getFilesDir().getUsableSpace(); }
  /** Only so a test can break it. */
  OutputStream through(OutputStream o) { return o; }
  /** The same: something happens in the middle of reading. */
  void reading() {}

  private void phone(Backup.Lock l, Store s, List<Store.Row> rows, Set<String> pics, Set<String> lack, String seeds, String mark, String line, int things, long size, boolean anyway, Stop stop) throws Exception {
    ContentResolver r = c.getContentResolver();
    for (Mine m : mine(true)) r.delete(m.uri, null, null); // begun and never finished, when the phone was switched off or the app stopped
    if (room() < size + size / 10 + (50L << 20)) throw new Bad("space");
    ContentValues v = new ContentValues(); v.put(MediaStore.MediaColumns.DISPLAY_NAME, name + " daily " + new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(new Date(now())) + ".mancave");
    v.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream"); v.put(MediaStore.MediaColumns.RELATIVE_PATH, folder()); v.put(MediaStore.MediaColumns.IS_PENDING, 1);
    Uri to = r.insert(FILES, v); if (to == null) throw new Bad("other");
    boolean ok = false;
    try {
      Tap t; int missed, bad = lack.size();
      try (ParcelFileDescriptor f = r.openFileDescriptor(to, "rw"); FileOutputStream o = new FileOutputStream(f.getFileDescriptor())) {
        t = new Tap(through(o), stop); missed = Backup.write(rows, pics, seeds, false, s, t, l, lack); t.flush(); o.getFD().sync();
      }
      // only a copy that opens again, whole, is a copy
      MessageDigest h = MessageDigest.getInstance("SHA-256"); int[] n = new int[1]; JSONObject all;
      try (InputStream i = new DigestInputStream(new Halt(r.openInputStream(to), stop), h)) { all = Backup.check(i, l, n); }
      String hash = Store.hex(t.h.digest());
      if (!hash.equals(Store.hex(h.digest())) || all.optBoolean("vault") || all.getJSONArray("put").length() != rows.size() || n[0] != pics.size() - missed) throw new Bad("other");
      if (!anyway && missed > 0 && few(p.getInt("pics", 0), n[0])) throw new Bad("few"); // the picture files are there, but most no longer open
      v.clear(); v.put(MediaStore.MediaColumns.IS_PENDING, 0); if (r.update(to, v, null, null) != 1 || !whole(to.toString(), t.n)) throw new Bad("other");
      ok = true; long at = now();
      SharedPreferences.Editor e = p.edit().putString("uri", to.toString()).putString("mark", mark).putString("line", line).putString("hash", hash).putLong("size", t.n).putLong("at", at).putLong("ok", at).putInt("things", things).putInt("pics", n[0]).putInt("missed", missed).putInt("bad", bad).putStringSet("lack", lack).remove("err");
      if (lack.isEmpty()) e.putString("full", to.toString());
      e.commit();
    } finally { if (!ok) try { r.delete(to, null, null); } catch (RuntimeException e) { /* it is still marked unfinished, and the next run removes it */ } }
    try { tidy(); } catch (RuntimeException e) { /* a few copies too many do no harm */ }
  }

  private boolean whole(String u, long size) {
    if (u.isEmpty()) return false;
    try (ParcelFileDescriptor f = c.getContentResolver().openFileDescriptor(Uri.parse(u), "r")) { return f != null && f.getStatSize() == size; } catch (Exception e) { return false; }
  }

  static final class Mine { Uri uri; String name, day; }
  /** Only files this app made itself, in its folder, still under the name it gave them. Newest first. A copy that was renamed or moved is left alone. */
  List<Mine> mine(boolean unfinished) {
    List<Mine> l = new ArrayList<>(); Pattern is = Pattern.compile(Pattern.quote(name) + " daily (\\d{4}-\\d\\d-\\d\\d) \\d\\d-\\d\\d-\\d\\d(?: \\(\\d+\\))?\\.mancave");
    Bundle q = new Bundle(); q.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "relative_path=? AND owner_package_name=?"); q.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, new String[] {folder(), c.getPackageName()});
    if (unfinished) q.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY);
    try (Cursor a = c.getContentResolver().query(FILES, new String[] {"_id", "_display_name"}, q, null)) {
      while (a != null && a.moveToNext()) {
        Mine m = new Mine(); m.uri = ContentUris.withAppendedId(FILES, a.getLong(0)); m.name = String.valueOf(a.getString(1)); Matcher x = is.matcher(m.name); if (!x.matches()) continue;
        m.day = x.group(1); l.add(m);
      }
    }
    l.sort((x, y) -> y.name.compareTo(x.name)); return l;
  }
  /** The newest copy of each of the last seven days that had one. Never the one just made, nor the last one with every picture in it. */
  private void tidy() {
    Set<String> days = new HashSet<>(); String last = p.getString("uri", ""), full = p.getString("full", "");
    String soon = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(now() + 86400000L));
    for (Mine m : mine(false)) {
      if (m.day.compareTo(soon) > 0) continue; // made while the phone's date was wrong: it takes none of the seven days, and stays (MC-102)
      boolean stay = !days.contains(m.day) && days.size() < KEEP; if (stay) days.add(m.day);
      if (!stay && !same(m.uri, last) && !same(m.uri, full)) c.getContentResolver().delete(m.uri, null, null);
    }
  }
  private static boolean same(Uri a, String b) { return !b.isEmpty() && String.valueOf(a.getLastPathSegment()).equals(Uri.parse(b).getLastPathSegment()); }

  /* ---- the picked place ---- */

  boolean allowed(Uri u) { for (UriPermission x : c.getContentResolver().getPersistedUriPermissions()) if (x.isWritePermission() && x.getUri().equals(u)) return true; return false; }

  /** The same bytes as the phone's copy. Writing goes straight over what is there, so it is read back wherever the place allows it, and tried twice. */
  private void second(Uri to, String mark, boolean anyway, Stop stop) throws Exception {
    ContentResolver r = c.getContentResolver();
    if (!allowed(to) || removed(to)) throw new Bad("gone");
    if (mark.equals(p.getString("dMark", ""))) return;
    // the copy that is there holds something this one does not, because it can no longer be read on the phone: that one stays until he says so
    Set<String> none = new HashSet<>(), lack = new HashSet<>(p.getStringSet("lack", none));
    if (!anyway && p.getLong("dAt", 0) > 0 && p.contains("dMark") && !p.getStringSet("dLack", none).containsAll(lack)) throw new Bad("worse");
    for (int go = 0; ; go++) {
      p.edit().putBoolean("dSure", false).remove("dMark").commit(); // from here on the old one is being written over
      try (InputStream i = r.openInputStream(Uri.parse(p.getString("uri", ""))); OutputStream o = new Out2(through(open(to)), stop)) { byte[] b = new byte[1 << 16]; int n; while ((n = i.read(b)) > 0) o.write(b, 0, n); o.flush(); }
      String want = p.getString("hash", ""), got = hash(to, stop); if (got != null && !got.equals(want)) { Thread.sleep(2000); got = hash(to, stop); } // some places need a moment
      if (got == null || got.equals(want)) { p.edit().putString("dMark", mark).putStringSet("dLack", lack).putLong("dAt", now()).putBoolean("dSure", got != null).commit(); return; }
      if (go == 1) throw new Bad("cut");
    }
  }
  private OutputStream open(Uri to) throws IOException {
    ContentResolver r = c.getContentResolver(); OutputStream o;
    try { o = r.openOutputStream(to, "wt"); } catch (IllegalArgumentException | UnsupportedOperationException e) { o = r.openOutputStream(to, "rwt"); } // both start by emptying it: an old, longer tail must never stay
    if (o == null) throw new Bad("busy"); return o;
  }
  /** Null: this place does not let it be read, so nobody knows. */
  private String hash(Uri u, Stop stop) throws Exception {
    MessageDigest h = MessageDigest.getInstance("SHA-256"); InputStream i;
    try { i = c.getContentResolver().openInputStream(u); } catch (IOException | RuntimeException e) { return null; }
    if (i == null) return null;
    try (InputStream in = new Halt(i, stop)) { byte[] b = new byte[1 << 16]; int n; while ((n = in.read(b)) > 0) h.update(b, 0, n); }
    return Store.hex(h.digest());
  }
  /** Only when the place itself says so. No answer is not an answer. */
  private boolean removed(Uri u) {
    try (Cursor a = c.getContentResolver().query(u, null, null, null, null)) {
      if (a == null) return false; if (!a.moveToFirst()) return true;
      int f = a.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS); return f >= 0 && (a.getInt(f) & DocumentsContract.Document.FLAG_SUPPORTS_WRITE) == 0;
    } catch (SecurityException e) { return true; } catch (RuntimeException e) { return false; }
  }

  /* ---- small helpers ---- */

  static boolean full(Throwable e) { for (int n = 0; e != null && n < 8; n++, e = e.getCause()) if (e instanceof ErrnoException && (((ErrnoException) e).errno == OsConstants.ENOSPC || ((ErrnoException) e).errno == OsConstants.EDQUOT)) return true; return false; }
  private static void halt(Stop s) throws Bad { if (s != null && s.now()) throw new Bad("stopped"); }
  private static class Out2 extends OutputStream {
    final OutputStream o; final Stop s; Out2(OutputStream o, Stop s) { this.o = o; this.s = s; }
    @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }
    @Override public void write(byte[] b, int at, int n) throws IOException { halt(s); o.write(b, at, n); }
    @Override public void flush() throws IOException { o.flush(); }
    @Override public void close() throws IOException { o.close(); }
  }
  /** Counts and remembers what really went out. */
  private static final class Tap extends Out2 {
    final MessageDigest h; long n; Tap(OutputStream o, Stop s) throws GeneralSecurityException { super(o, s); h = MessageDigest.getInstance("SHA-256"); }
    @Override public void write(byte[] b, int at, int c) throws IOException { super.write(b, at, c); h.update(b, at, c); n += c; }
  }
  private static final class Halt extends java.io.FilterInputStream {
    final Stop s; Halt(InputStream i, Stop s) { super(i); this.s = s; }
    @Override public int read() throws IOException { halt(s); return super.read(); }
    @Override public int read(byte[] b, int at, int n) throws IOException { halt(s); return super.read(b, at, n); }
  }
}