package com.mancave.one;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseCorruptException;
import android.database.sqlite.SQLiteStatement;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One table of small locked rows, one folder of locked pictures, and dated copies of the table.
 * Not thread safe on purpose: everything runs on the app's single storage thread.
 */
final class Store {
  static final int VERSION = 3, KEEP_COPIES = 10, KEEP_UPDATES = 3;
  static final Set<String> KINDS = new HashSet<>(Arrays.asList("film", "album", "song", "need", "want", "note", "money", "goal", "card", "wear", "person", "vault", "collect", "doc", "docpage", "product", "place", "notever"));
  private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,64}");
  private static final int MAX_ROW = 1 << 20, MAX_PIC = 25 << 20; // also the original file of a paper, which is kept the same way
  private static final long DAY = 86400000L;

  final File dir, pics, copies, file;
  private final byte[] key;
  private SQLiteDatabase db;
  /** Said once to the user if something had to be repaired. */
  String notice = "";
  /** The things outside the Vault that could not be read at the last load: kind and id. They stay on the disk as they are, and everything else opens. */
  final Set<String> unread = new HashSet<>();
  /** Which build of the app this is, until the first change has been let through (see first()). */
  private String build = "";
  /** While a backup is read: the names of the pictures it brought that were not here before (MC-070). */
  Set<String> came;

  Store(File dir, byte[] key) throws IOException {
    this.dir = dir; this.key = key;
    pics = new File(dir, "pics"); copies = new File(dir, "copies"); file = new File(dir, "mancave.db");
    Files.createDirectories(pics.toPath()); Files.createDirectories(copies.toPath());
    try { open(); load(false, null); }
    catch (SQLiteDatabaseCorruptException e) { repair(); }
    catch (RuntimeException e) { close(); throw e; }
    if (meta("appkey", "").isEmpty()) setMeta("appkey", me()); // once: from now on a thing that does not open is a damaged thing, never a wrong key
  }
  /** Tells app keys apart and says nothing about them, as keyId does for the Vault. */
  private String me() { try { return keyId(key); } catch (GeneralSecurityException e) { throw new IllegalStateException(e); } }
  /** The build that is running. The first change it makes is preceded by a copy of everything as the build before left it. */
  void build(String now) { build = now; }
  private void first() {
    String now = build; build = ""; if (now.isEmpty() || now.equals(meta("build", ""))) return;
    try { if (total() > 0) copy("before-update"); setMeta("build", now); } catch (RuntimeException e) { /* no room, most likely: tried again at the next start, and saving never waits for it */ }
  }
  private int total() { try (Cursor c = db.rawQuery("SELECT count(*) FROM items", null)) { c.moveToFirst(); return c.getInt(0); } }

  /** Held while the file itself is swapped or moved, and while the daily copy reads it from its own thread. */
  static final Object GATE = new Object();
  /**
   * The saved things as they are now, for the daily copy: its own way in, beside the app's. It never makes, updates, repairs or writes anything;
   * whatever is not plainly sound is an error. Its pictures can still be read after close().
   */
  static Store glance(File dir, byte[] key) throws IOException { return new Store(key, dir); }
  private Store(byte[] key, File dir) throws IOException {
    this.dir = dir; this.key = key; pics = new File(dir, "pics"); copies = new File(dir, "copies"); file = new File(dir, "mancave.db");
    if (!file.isFile()) throw new IOException("nothing saved here");
    db = SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING, d -> { throw new SQLiteDatabaseCorruptException("damaged"); });
    boolean ok = false;
    try (Cursor c = db.rawQuery("PRAGMA quick_check", null)) { ok = c.moveToFirst() && "ok".equals(c.getString(0)) && db.getVersion() > 0 && db.getVersion() <= VERSION; }
    finally { if (!ok) close(); }
    if (!ok) throw new IOException("not sound");
  }
  /** Differs as soon as anything a daily copy holds has changed. The Vault is not looked at. */
  String mark() throws GeneralSecurityException {
    java.security.MessageDigest h = java.security.MessageDigest.getInstance("SHA-256");
    try (Cursor c = db.rawQuery("SELECT kind,id,pos,data FROM items WHERE kind<>'vault' ORDER BY kind,id", null)) {
      while (c.moveToNext()) { h.update((c.getString(0) + "|" + c.getString(1) + "|" + c.getInt(2) + "|").getBytes(StandardCharsets.UTF_8)); h.update(c.getBlob(3)); }
    }
    return hex(h.digest(meta("seeds", "[]").getBytes(StandardCharsets.UTF_8)));
  }
  static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format(Locale.US, "%02x", x)); return s.toString(); }

  private void open() {
    // Android's own answer to a damaged file is to delete it. Here it is only reported, and repair() decides.
    db = SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING,
        d -> { throw new SQLiteDatabaseCorruptException("damaged"); });
    db.execSQL("PRAGMA synchronous=FULL");
    int v = db.getVersion();
    if (v > VERSION) throw new IllegalStateException("saved by a newer version of the app");
    if (v < VERSION) {
      if (v > 0) copy("before-update");
      db.beginTransaction();
      try {
        if (v < 1) {
          db.execSQL("CREATE TABLE items(kind TEXT NOT NULL, id TEXT NOT NULL, pos INTEGER NOT NULL, data BLOB NOT NULL, changed INTEGER NOT NULL, PRIMARY KEY(kind,id)) WITHOUT ROWID");
          db.execSQL("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT NOT NULL) WITHOUT ROWID");
          newLine();
        }
        db.setVersion(VERSION);
        db.setTransactionSuccessful();
      } finally { db.endTransaction(); }
    }
  }

  void close() { if (db != null) db.close(); db = null; }

  /** Puts the damaged file aside, never deletes it, and carries on from the newest good copy. */
  private void repair() throws IOException { synchronized (GATE) { mend(); } }
  private void mend() throws IOException {
    close();
    String when = stamp();
    for (String end : new String[] {"", "-wal", "-shm"}) {
      File f = new File(file.getPath() + end);
      if (f.exists()) Files.move(f.toPath(), new File(dir, "damaged-" + when + ".db" + end).toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
    for (File c : copyFiles()) {
      if (!healthy(c)) continue;
      Files.copy(c.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
      open();
      newLine(); String theirs = meta("vaultkey", ""), here = keyNow();
      notice = "Your things were repaired from an earlier copy" + (theirs.isEmpty() || here.isEmpty() || theirs.equals(here) ? "" : ". Its Vault needs an older key: restore a backup to open it");
      return;
    }
    open();
    notice = "Saved things were damaged. Restore a backup in Settings";
  }

  /**
   * Which run of saving this is: a new word whenever the table was begun anew or repaired from a copy by the app itself. The daily copy compares it
   * with the one it last copied, so such a state never goes over a good copy before he said so (MC-099). Going back to a dated copy keeps the word.
   */
  private void newLine() { setMeta("line", hex(Crypto.random(8))); }

  static boolean healthy(File f) {
    try (SQLiteDatabase d = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READONLY, x -> { throw new SQLiteDatabaseCorruptException("damaged"); });
         Cursor c = d.rawQuery("PRAGMA quick_check", null)) {
      return c.moveToFirst() && "ok".equals(c.getString(0)) && d.getVersion() > 0 && d.getVersion() <= VERSION;
    } catch (RuntimeException e) { return false; }
  }

  /* ---- reading ---- */

  static final class Row { String kind, id, data; byte[] raw; int pos; long changed; }

  /** The vault's rows only come along when its key is handed in, which takes a fingerprint. */
  List<Row> load(boolean vault, byte[] vaultKey) { if (vault) return rows("kind='vault'", null, vaultKey, null); unread.clear(); return own("kind<>'vault'", null, unread); }
  /**
   * Things locked with the app's key. One that does not open is left out, named in bad, and stays on the disk; nothing else is lost with it.
   * With a key that is known to be another one, or when nothing opens and it is not known whose key this is, everything is refused.
   */
  private List<Row> own(String where, String[] args, Set<String> bad) {
    String of = meta("appkey", ""), me = me(); if (!of.isEmpty() && !of.equals(me)) throw new IllegalStateException("wrong key");
    int was = bad.size(); List<Row> l = rows(where, args, key, bad);
    if (l.isEmpty() && bad.size() > was && of.isEmpty()) throw new IllegalStateException("wrong key");
    return l;
  }
  /**
   * The Vault as far as it can be read: a damaged row is counted in bad[0], left out, and stays on the disk as it is (MC-097).
   * Refused when nothing opens, unless this is known to be the key the rows were locked with.
   */
  List<Row> vault(byte[] vaultKey, int[] bad) throws GeneralSecurityException {
    Set<String> no = new HashSet<>(); List<Row> l = rows("kind='vault'", null, vaultKey, no); bad[0] = no.size();
    if (l.isEmpty() && bad[0] > 0 && !keyId(vaultKey).equals(meta("vaultkey", ""))) throw new IllegalStateException("wrong key");
    return l;
  }
  /** Tells Vault keys apart and says nothing about them. */
  static String keyId(byte[] vaultKey) throws GeneralSecurityException { return hex(Dial.id(vaultKey)); }
  /** This key has just opened the Vault, or locked it anew: remembered beside the rows it locks, and beside vault.key as the one this phone has now (MC-096). */
  void present(byte[] vaultKey) throws GeneralSecurityException, IOException {
    String id = keyId(vaultKey); if (!id.equals(meta("vaultkey", ""))) setMeta("vaultkey", id);
    if (!id.equals(keyNow())) writeSafely(new File(dir, "vault.id"), id.getBytes(StandardCharsets.UTF_8));
  }
  private String keyNow() { try { return new String(Files.readAllBytes(new File(dir, "vault.id").toPath()), StandardCharsets.UTF_8); } catch (IOException e) { return ""; } }
  /** What the page starts with: everything but the vault and the earlier versions of notes, which it only gets when it asks. */
  List<Row> page() { return page(new HashSet<>()); }
  List<Row> page(Set<String> bad) { return own("kind NOT IN ('vault','notever')", null, bad); }
  /** One kind of thing, for the phone's own use (reminders). Never the vault. */
  List<Row> kind(String k) { if ("vault".equals(k)) throw new IllegalArgumentException("the vault is locked"); return own("kind=?", new String[] {k}, new HashSet<>()); }
  private List<Row> rows(String where, String[] args, byte[] with, Set<String> bad) {
    List<Row> out = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT kind,id,pos,data,changed FROM items WHERE " + where + " ORDER BY kind,pos", args)) {
      while (c.moveToNext()) {
        Row r = new Row(); r.kind = c.getString(0); r.id = c.getString(1); r.pos = c.getInt(2); r.changed = c.getLong(4);
        try { r.data = new String(Crypto.open(with, c.getBlob(3), r.kind + "|" + r.id), StandardCharsets.UTF_8); }
        catch (GeneralSecurityException e) { if (bad != null) { bad.add(r.kind + "|" + r.id); continue; } throw new IllegalStateException("wrong key"); } // the file itself is sound, so it is refused and left as it is
        out.add(r);
      }
    }
    return out;
  }

  static String json(List<Row> rows) {
    StringBuilder b = new StringBuilder("[");
    for (Row r : rows) b.append(b.length() > 1 ? "," : "").append("{\"k\":\"").append(r.kind).append("\",\"i\":\"").append(r.id).append("note".equals(r.kind) ? "\",\"c\":" + r.changed + ",\"d\":" : "\",\"d\":").append(r.data).append('}');
    // these two are fine in JSON but end a line in older script rules
    return b.append(']').toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
  }

  String meta(String k, String or) {
    try (Cursor c = db.rawQuery("SELECT v FROM meta WHERE k=?", new String[] {k})) { return c.moveToFirst() ? c.getString(0) : or; }
  }
  void setMeta(String k, String v) { db.execSQL("INSERT OR REPLACE INTO meta(k,v) VALUES(?,?)", new Object[] {k, v}); }

  int count(String kind) {
    try (Cursor c = db.rawQuery("SELECT count(*) FROM items WHERE kind=?", new String[] {kind})) { c.moveToFirst(); return c.getInt(0); }
  }

  /* ---- writing: all of a change lands, or none of it ---- */

  void apply(JSONObject change, byte[] vaultKey) throws JSONException, GeneralSecurityException {
    first(); long now = System.currentTimeMillis();
    db.beginTransaction();
    try (SQLiteStatement put = db.compileStatement("INSERT OR REPLACE INTO items(kind,id,pos,data,changed) VALUES(?,?,?,?,?)");
         SQLiteStatement pos = db.compileStatement("UPDATE items SET pos=? WHERE kind=? AND id=?");
         SQLiteStatement del = db.compileStatement("DELETE FROM items WHERE kind=? AND id=?")) {
      JSONArray a = list(change, "put");
      for (int n = 0; n < a.length(); n++) {
        JSONObject o = a.getJSONObject(n); String kind = kind(o), id = id(o), data = o.getString("d");
        if (data.length() > MAX_ROW) throw new JSONException("too long");
        new JSONObject(data);
        put.bindString(1, kind); put.bindString(2, id); put.bindLong(3, o.getInt("p"));
        put.bindBlob(4, Crypto.seal(keyFor(kind, vaultKey), data.getBytes(StandardCharsets.UTF_8), kind + "|" + id)); put.bindLong(5, now);
        put.executeInsert();
      }
      a = list(change, "pos");
      for (int n = 0; n < a.length(); n++) { JSONObject o = a.getJSONObject(n); pos.bindLong(1, o.getInt("p")); pos.bindString(2, kind(o)); pos.bindString(3, id(o)); pos.executeUpdateDelete(); }
      a = list(change, "del");
      for (int n = 0; n < a.length(); n++) { JSONObject o = a.getJSONObject(n); keyFor(kind(o), vaultKey); del.bindString(1, kind(o)); del.bindString(2, id(o)); del.executeUpdateDelete(); }
      if (change.has("seeds")) setMeta("seeds", change.getJSONArray("seeds").toString());
      if (change.optBoolean("vault")) setMeta("vault", "1");
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
  }

  private byte[] keyFor(String kind, byte[] vaultKey) throws GeneralSecurityException {
    if (!"vault".equals(kind)) return key;
    if (vaultKey == null) throw new GeneralSecurityException("the vault is locked");
    return vaultKey;
  }
  private static JSONArray list(JSONObject o, String k) throws JSONException { return o.has(k) ? o.getJSONArray(k) : new JSONArray(); }
  private static String kind(JSONObject o) throws JSONException { String k = o.getString("k"); if (!KINDS.contains(k)) throw new JSONException("kind"); return k; }
  static String id(JSONObject o) throws JSONException { String i = o.getString("i"); if (!ID.matcher(i).matches()) throw new JSONException("id"); return i; }

  /** Swaps in a whole restored set at once. Pictures must already be in place. */
  void replaceAll(JSONObject all, byte[] vaultKey) throws JSONException, GeneralSecurityException {
    first(); db.beginTransaction();
    try {
      db.execSQL(all.optBoolean("vault") ? "DELETE FROM items" : "DELETE FROM items WHERE kind<>'vault'"); // a backup made without the vault leaves the vault alone
      apply(all, vaultKey);
      if (all.optBoolean("vault") && vaultKey != null) setMeta("vaultkey", keyId(vaultKey));
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
  }

  /* ---- how a note was before ---- */

  /** One row per version, named after its note and the moment. The newest ten stay, then one a month, twenty at most. */
  void keepOld(String note, String data) throws JSONException, GeneralSecurityException {
    if (!ID.matcher(note).matches() || note.length() > 50 || data.length() > MAX_ROW) throw new JSONException("version refused");
    new JSONObject(data);
    List<Row> all = olds(note);
    if (!all.isEmpty() && all.get(0).data.equals(data)) return;
    first(); long now = System.currentTimeMillis(); String id = note + "-" + Long.toString(now, 36);
    db.beginTransaction();
    try {
      db.execSQL("INSERT OR REPLACE INTO items(kind,id,pos,data,changed) VALUES('notever',?,0,?,?)", new Object[] {id, Crypto.seal(key, data.getBytes(StandardCharsets.UTF_8), "notever|" + id), now});
      SimpleDateFormat month = new SimpleDateFormat("yyyyMM", Locale.US); Set<String> months = new HashSet<>(); int kept = 1;
      for (int n = 0; n < all.size(); n++) {
        boolean stay = n < 9 || kept < 20 && months.add(month.format(new Date(when(all.get(n)))));
        if (stay) kept++; else db.execSQL("DELETE FROM items WHERE kind='notever' AND id=?", new Object[] {all.get(n).id});
      }
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
  }
  /** Newest first. */
  List<Row> olds(String note) {
    if (!ID.matcher(note).matches()) return new ArrayList<>();
    List<Row> l = own("kind='notever' AND id LIKE ?", new String[] {note + "-%"}, new HashSet<>());
    l.sort((x, y) -> y.id.compareTo(x.id));
    return l;
  }
  static long when(Row r) { try { return Long.parseLong(r.id.substring(r.id.lastIndexOf('-') + 1), 36); } catch (NumberFormatException e) { return r.changed; } }

  /* ---- pictures ---- */

  void savePic(String id, byte[] b) throws IOException, GeneralSecurityException {
    if (!ID.matcher(id).matches() || b.length == 0 || b.length > MAX_PIC) throw new IOException("picture refused");
    File f = new File(pics, id); boolean here = f.exists(); writeSafely(f, Crypto.seal(key, b, "pic|" + id)); if (!here && came != null) came.add(id);
  }
  /** A restore that was given up: the pictures it alone brought go again. Nothing here ever named them. */
  void drop(Set<String> brought) { for (String id : brought) if (ID.matcher(id).matches()) new File(pics, id).delete(); }
  byte[] readPic(String id) throws IOException, GeneralSecurityException {
    if (!ID.matcher(id).matches()) throw new IOException("picture refused");
    return Crypto.open(key, Files.readAllBytes(new File(pics, id).toPath()), "pic|" + id);
  }
  Set<String> usedPics() throws JSONException { return usedPics(load(false, null)); }
  static Set<String> usedPics(List<Row> rows) throws JSONException {
    Set<String> s = new HashSet<>();
    for (Row r : rows) {
      JSONObject o = new JSONObject(r.data); String p = o.optString("pic"); if (!p.isEmpty()) s.add(p);
      if (r.kind.equals("want") || r.kind.equals("collect")) { p = o.optString("raw"); if (!p.isEmpty()) s.add(p); } // the photo as it was, before its background was taken away
      if (r.kind.equals("docpage")) { p = o.optString("or"); if (!p.isEmpty()) s.add(p); } // the file the page was made from (MC-065)
      if (r.kind.equals("place")) { p = o.optString("q"); if (!p.isEmpty()) s.add(p); JSONArray h = o.optJSONArray("ph"); for (int n = 0; h != null && n < h.length(); n++) if (!h.optString(n).isEmpty()) s.add(h.optString(n)); } // a find's small copy and its other pictures
      if (!r.kind.equals("note") && !r.kind.equals("notever")) continue;
      JSONArray l = o.optJSONArray("l"); // a note's photos and link pictures are named in its lines: p the picture, q its small copy
      for (int n = 0; l != null && n < l.length(); n++) { JSONArray a = l.optJSONArray(n); JSONObject x = a == null ? null : a.optJSONObject(2); if (x == null) continue; for (String k : new String[] {"p", "q"}) { p = x.optString(k); if (!p.isEmpty()) s.add(p); } }
    }
    return s;
  }

  /** Writes beside the old file, forces it to the disk, then swaps: a power cut leaves the old one or the new one, never half. */
  static void writeSafely(File to, byte[] b) throws IOException {
    File t = new File(to.getPath() + ".new");
    try (FileOutputStream o = new FileOutputStream(t)) { o.write(b); o.getFD().sync(); }
    Files.move(t.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
  }

  /* ---- dated copies on the phone ---- */

  static String stamp() { return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()); }

  File copy(String why) {
    File f = new File(copies, stamp() + "-" + why + ".db");
    if (f.exists()) return f;
    try { db.execSQL("VACUUM INTO '" + f.getPath().replace("'", "''") + "'"); } catch (RuntimeException e) { f.delete(); throw e; } // half a copy is no copy
    return f;
  }
  /** Newest first. */
  List<File> copyFiles() { return copyFiles(copies); }
  static JSONArray copyList(File dir) { JSONArray a = new JSONArray(); for (File f : copyFiles(new File(dir, "copies"))) a.put(f.getName()); return a; }
  private static List<File> copyFiles(File copies) {
    File[] a = copies.listFiles((d, n) -> n.endsWith(".db"));
    List<File> l = new ArrayList<>(a == null ? Collections.emptyList() : Arrays.asList(a));
    l.sort((x, y) -> y.getName().compareTo(x.getName()));
    return l;
  }
  JSONArray copyList() { JSONArray a = new JSONArray(); for (File f : copyFiles()) a.put(f.getName()); return a; }

  /**
   * Goes back to a dated copy. Its Vault comes along only when it is known to open with the key this phone has now; otherwise the Vault stays
   * as it is, as it does with a backup made without one (MC-096). Answers whether a different Vault was left behind in the copy.
   */
  boolean restoreCopy(String name) throws IOException { synchronized (GATE) { return goBack(name); } }
  private boolean goBack(String name) throws IOException {
    File from = null;
    for (File f : copyFiles()) if (f.getName().equals(name)) from = f;
    if (from == null || !healthy(from)) throw new IOException("that copy can not be used");
    byte[] b = Files.readAllBytes(from.toPath());
    copy("before-restore");
    String here = keyNow(), mine = meta("vaultkey", ""), line = meta("line", ""), had = meta("vault", ""), run = meta("build", ""); List<Row> vault = sealed(); boolean left = false;
    close(); // folds what is still beside the file into it
    byte[] was = Files.readAllBytes(file.toPath()); // exactly what is there now, to go back to
    boolean ok = false;
    try {
      swap(b); open(); load(false, null);
      String theirs = meta("vaultkey", ""); // the second case: the Vault here is already known not to open, so an unknown one can only be better
      boolean fits = !here.isEmpty() && (theirs.equals(here) || theirs.isEmpty() && !mine.isEmpty() && !mine.equals(here));
      db.beginTransaction();
      try {
        if (!fits) {
          left = !same(vault, sealed()); db.execSQL("DELETE FROM items WHERE kind='vault'");
          for (Row r : vault) db.execSQL("INSERT INTO items(kind,id,pos,data,changed) VALUES('vault',?,?,?,?)", new Object[] {r.id, r.pos, r.raw, r.changed});
          setMeta("vaultkey", mine); if (!had.isEmpty()) setMeta("vault", had);
        }
        setMeta("line", line); if (!run.isEmpty()) setMeta("build", run); db.setTransactionSuccessful();
      } finally { db.endTransaction(); }
      ok = true;
    }
    finally {
      if (!ok) { // the copy could not be put in place, or does not open with this phone's key: back to how it was, and open, so saving goes on (MC-033)
        close();
        try { swap(was); } catch (IOException | RuntimeException e) { /* then the file is whichever was last written whole */ }
        open();
      }
    }
    return left;
  }
  /** The Vault's rows still locked, only to carry them over. */
  private List<Row> sealed() {
    List<Row> l = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT id,pos,data,changed FROM items WHERE kind='vault' ORDER BY id", null)) { while (c.moveToNext()) { Row r = new Row(); r.id = c.getString(0); r.pos = c.getInt(1); r.raw = c.getBlob(2); r.changed = c.getLong(3); l.add(r); } }
    return l;
  }
  private static boolean same(List<Row> a, List<Row> b) {
    if (a.size() != b.size()) return false;
    for (int n = 0; n < a.size(); n++) if (!a.get(n).id.equals(b.get(n).id) || !Arrays.equals(a.get(n).raw, b.get(n).raw)) return false;
    return true;
  }
  private void swap(byte[] b) throws IOException {
    for (String end : new String[] {"-wal", "-shm"}) Files.deleteIfExists(new File(file.getPath() + end).toPath());
    writeSafely(file, b);
  }

  /* ---- a store that cannot be opened at all (MC-014, MC-060) ---- */

  /**
   * The same way back when the store itself does not open: the file that is there is put aside, never deleted, and the dated copy takes its place.
   * If the copy does not open either, everything is put back as it was.
   */
  static Store fromCopy(File dir, byte[] key, String name) throws IOException { synchronized (GATE) { return start(dir, key, name); } }
  private static Store start(File dir, byte[] key, String name) throws IOException {
    File from = null, file = new File(dir, "mancave.db"); for (File f : copyFiles(new File(dir, "copies"))) if (f.getName().equals(name)) from = f;
    if (from == null || !healthy(from)) throw new IOException("that copy can not be used");
    String when = "unopened-" + stamp() + ".db", ends[] = {"", "-wal", "-shm"}; Store s = null; boolean ok = false, put = false;
    try {
      for (String end : ends) { File f = new File(file.getPath() + end); if (f.exists()) Files.move(f.toPath(), new File(dir, when + end).toPath()); }
      put = true; writeSafely(file, Files.readAllBytes(from.toPath())); s = new Store(dir, key); ok = s.notice.isEmpty(); if (!ok) throw new IOException("that copy can not be used"); return s; }
    finally {
      if (!ok) { if (s != null) s.close(); for (String end : ends) { File f = new File(file.getPath() + end), was = new File(dir, when + end); if (put) Files.deleteIfExists(f.toPath()); if (was.exists()) Files.move(was.toPath(), f.toPath()); } }
    }
  }

  /** Moves the whole folder, as it is, to a new name beside it, and leaves an empty folder in its place. Nothing is deleted. Answers where it went. */
  static File aside(File dir) throws IOException { synchronized (GATE) { return away(dir); } }
  private static File away(File dir) throws IOException {
    File to = new File(dir.getParentFile(), dir.getName() + "-unreadable-" + stamp());
    for (int n = 2; to.exists(); n++) to = new File(dir.getParentFile(), dir.getName() + "-unreadable-" + stamp() + "-" + n);
    Files.move(dir.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE);
    Files.createDirectories(dir.toPath());
    return to;
  }
  /** The fresh start did not work: what was begun is put aside too, and the old folder goes back to its place, untouched. */
  static void back(File dir, File was) throws IOException { synchronized (GATE) { again(dir, was); } }
  private static void again(File dir, File was) throws IOException {
    if (dir.exists()) {
      File to = new File(dir.getParentFile(), dir.getName() + "-failed-" + stamp());
      for (int n = 2; to.exists(); n++) to = new File(dir.getParentFile(), dir.getName() + "-failed-" + stamp() + "-" + n);
      Files.move(dir.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE);
    }
    Files.move(was.toPath(), dir.toPath(), StandardCopyOption.ATOMIC_MOVE);
  }

  /**
   * Once a day: check the file is sound, copy it, drop the oldest copies and pictures nothing has used for 35 days.
   * True: the file was damaged and another took its place, so what the page knows is no longer what is saved.
   */
  boolean daily() throws JSONException, IOException {
    first(); long now = System.currentTimeMillis(), last = Long.parseLong(meta("daily", "0"));
    if (now - last < DAY && now >= last) return false;
    boolean sound = false; try (Cursor c = db.rawQuery("PRAGMA quick_check", null)) { sound = c.moveToFirst() && "ok".equals(c.getString(0)); } catch (SQLiteDatabaseCorruptException e) { /* not sound */ }
    if (!sound) { repair(); return true; }
    db.execSQL("DELETE FROM items WHERE kind='notever' AND substr(id,1,length(id)-9) NOT IN (SELECT id FROM items WHERE kind='note')"); // versions of notes that are gone
    copy("daily");
    int days = 0, updates = 0; // copies from before an update are counted apart: a run of new builds never pushes the daily ones out, nor the other way round
    for (File f : copyFiles()) if (f.getName().contains("-before-update") ? ++updates > KEEP_UPDATES : ++days > KEEP_COPIES) Files.deleteIfExists(f.toPath());
    JSONObject was = new JSONObject(meta("loose", "{}")), is = new JSONObject(); List<Row> rows = load(false, null); Set<String> used = usedPics(rows); File[] all = pics.listFiles();
    // the small copy of a piece of clothing is named in its "s". it is not in a backup (the page makes it again from the sharp one), but it is in use here
    for (Row r : rows) if (r.kind.equals("wear")) { String s = new JSONObject(r.data).optString("s"); if (s.startsWith("s-")) used.add(s); }
    // a thing that cannot be read may still name its pictures: while there is one, no picture is tidied away and no time counts
    if (all != null && unread.isEmpty()) {
      for (File f : all) {
        if (used.contains(f.getName())) continue;
        long since = was.optLong(f.getName(), now);
        if (now - since > 35 * DAY) Files.deleteIfExists(f.toPath()); else is.put(f.getName(), since);
      }
      setMeta("loose", is.toString());
    } else setMeta("loose", "{}");
    setMeta("daily", Long.toString(now)); return false;
  }
}