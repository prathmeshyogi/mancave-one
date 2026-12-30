package com.mancave.one;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One file that can leave the phone. It opens on any phone with the password alone.
 * Layout: "MANCAVE1", rounds (int), salt (16), nonce start (7), then pieces: length (int) and AES-256-GCM bytes.
 * Key: PBKDF2-HMAC-SHA256. Nonce: start + piece number (4) + 1 for the last piece, else 0, so pieces can not be cut, moved or dropped.
 * Inside is an ordinary zip: data.json and pics/ID.jpg.
 */
final class Backup {
  static final int ROUNDS = 600000;
  private static final byte[] MAGIC = "MANCAVE1".getBytes(StandardCharsets.US_ASCII);
  private static final int PIECE = 1 << 20, MAX_FILES = 100000;
  private static final long MAX_TOTAL = 8L << 30;
  private Backup() {}

  static final class WrongPassword extends IOException { WrongPassword() { super("wrong password"); } }

  /** What locks a file: the key made from a password, with the salt it was made with. The daily copy keeps this, never the password. */
  static final class Lock {
    final int rounds; final byte[] salt; final SecretKeySpec k;
    private Lock(int rounds, byte[] salt, SecretKeySpec k) { this.rounds = rounds; this.salt = salt; this.k = k; }
    static Lock of(char[] pass) throws GeneralSecurityException { byte[] salt = Crypto.random(16); return new Lock(ROUNDS, salt, key(pass, salt, ROUNDS)); }
    byte[] pack() { return ByteBuffer.allocate(52).putInt(rounds).put(salt).put(k.getEncoded()).array(); }
    static Lock unpack(byte[] b) throws IOException {
      if (b.length != 52) throw new IOException("not a key"); ByteBuffer f = ByteBuffer.wrap(b); int r = f.getInt(); byte[] s = new byte[16], k = new byte[32]; f.get(s); f.get(k);
      SecretKeySpec made = new SecretKeySpec(k, "AES"); Arrays.fill(k, (byte) 0); return new Lock(r, s, made);
    }
  }

  static SecretKeySpec key(char[] pass, byte[] salt, int rounds) throws GeneralSecurityException {
    PBEKeySpec p = new PBEKeySpec(pass, salt, rounds, 256);
    try { return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(p).getEncoded(), "AES"); } finally { p.clearPassword(); }
  }
  private static Cipher cipher(int mode, SecretKeySpec k, byte[] start, int n, boolean last) throws GeneralSecurityException {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(mode, k, new GCMParameterSpec(128, ByteBuffer.allocate(12).put(start).putInt(n).put((byte) (last ? 1 : 0)).array()));
    return c;
  }

  private static final class Out extends OutputStream {
    final DataOutputStream to; final SecretKeySpec k; final byte[] start, buf = new byte[PIECE]; int len, n;
    Out(OutputStream o, Lock l) throws IOException {
      start = Crypto.random(7); k = l.k; to = new DataOutputStream(o);
      to.write(MAGIC); to.writeInt(l.rounds); to.write(l.salt); to.write(start);
    }
    private void piece(boolean last) throws IOException {
      try { byte[] b = cipher(Cipher.ENCRYPT_MODE, k, start, n++, last).doFinal(buf, 0, len); to.writeInt(b.length); to.write(b); len = 0; }
      catch (GeneralSecurityException e) { throw new IOException(e); }
    }
    @Override public void write(int b) throws IOException { if (len == PIECE) piece(false); buf[len++] = (byte) b; }
    @Override public void write(byte[] b, int at, int c) throws IOException {
      while (c > 0) { if (len == PIECE) piece(false); int m = Math.min(c, PIECE - len); System.arraycopy(b, at, buf, len, m); len += m; at += m; c -= m; }
    }
    void finish() throws IOException { piece(true); to.flush(); }
  }

  private static final class In extends InputStream {
    final DataInputStream from; final SecretKeySpec k; final byte[] start = new byte[7]; byte[] buf = new byte[0]; int at, n; boolean ended;
    /** Opens with the password, or with the lock it was made with. */
    In(InputStream i, char[] pass, Lock l) throws IOException, GeneralSecurityException {
      from = new DataInputStream(i); byte[] m = new byte[MAGIC.length]; from.readFully(m);
      if (!Arrays.equals(m, MAGIC)) throw new IOException("not a Mancave backup");
      int rounds = from.readInt(); if (rounds < 100000 || rounds > 5000000) throw new IOException("not a Mancave backup");
      byte[] salt = new byte[16]; from.readFully(salt); from.readFully(start);
      if (l != null && (l.rounds != rounds || !Arrays.equals(l.salt, salt))) throw new WrongPassword();
      k = l != null ? l.k : key(pass, salt, rounds);
      next();
    }
    private void next() throws IOException {
      int c = from.readInt(); if (c < 16 || c > PIECE + 16) throw new IOException("damaged backup");
      byte[] b = new byte[c]; from.readFully(b);
      try { buf = cipher(Cipher.DECRYPT_MODE, k, start, n, false).doFinal(b); }
      catch (GeneralSecurityException e) {
        try { buf = cipher(Cipher.DECRYPT_MODE, k, start, n, true).doFinal(b); ended = true; }
        catch (GeneralSecurityException x) { if (n == 0) throw new WrongPassword(); throw new IOException("damaged backup"); }
      }
      n++; at = 0;
    }
    @Override public int read() throws IOException { byte[] one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : one[0] & 255; }
    @Override public int read(byte[] b, int o, int c) throws IOException {
      if (c == 0) return 0;
      while (at == buf.length) { if (ended) return -1; next(); }
      int m = Math.min(c, buf.length - at); System.arraycopy(buf, at, b, o, m); at += m; return m;
    }
    /** A cut-off file ends before its last piece, and that must not pass for a whole one. */
    void end() throws IOException { byte[] b = new byte[8192]; while (read(b, 0, b.length) >= 0) { } if (from.read() >= 0) throw new IOException("damaged backup"); }
  }

  /** Answers how many pictures could not be read. One bad picture must never cost the whole backup. */
  static int write(Store s, OutputStream to, char[] pass, byte[] vaultKey) throws IOException, GeneralSecurityException, JSONException { return write(s, to, pass, vaultKey, new int[1]); }
  /** bad[0]: how many things in the Vault could not be read; bad[1], when there is one: how many others. They are not in the file, and stay on the phone. */
  static int write(Store s, OutputStream to, char[] pass, byte[] vaultKey, int[] bad) throws IOException, GeneralSecurityException, JSONException {
    List<Store.Row> rows = s.load(false, null); if (bad.length > 1) bad[1] = s.unread.size(); java.util.Set<String> pics = Store.usedPics(rows); if (vaultKey != null) rows.addAll(s.vault(vaultKey, bad));
    return write(rows, pics, s.meta("seeds", "[]"), vaultKey != null, s, to, Lock.of(pass), new java.util.HashSet<>());
  }
  /** The same file from things already read. The store is only asked for its pictures, so it may be closed. lost: gets the names of the pictures that could not be read. */
  static int write(List<Store.Row> rows, java.util.Set<String> pics, String seeds, boolean vault, Store s, OutputStream to, Lock lock, java.util.Set<String> lost) throws IOException, JSONException {
    JSONArray put = new JSONArray();
    for (Store.Row r : rows) put.put(new JSONObject().put("k", r.kind).put("i", r.id).put("p", r.pos).put("d", r.data));
    JSONObject all = new JSONObject().put("format", 1).put("made", System.currentTimeMillis()).put("put", put).put("seeds", new JSONArray(seeds)).put("vault", vault);
    Out o = new Out(to, lock); ZipOutputStream z = new ZipOutputStream(o);
    z.putNextEntry(new ZipEntry("data.json")); z.write(all.toString().getBytes(StandardCharsets.UTF_8)); z.closeEntry();
    z.setLevel(0);
    int missed = 0;
    for (String id : pics) {
      byte[] b; try { b = s.readPic(id); } catch (IOException | GeneralSecurityException e) { missed++; lost.add(id); continue; }
      z.putNextEntry(new ZipEntry("pics/" + id + ".jpg")); z.write(b); z.closeEntry();
    }
    z.finish(); o.finish(); return missed;
  }

  /* ---- a finished file goes to the place he chose ---- */

  static byte[] sum(InputStream i) throws IOException, GeneralSecurityException { java.security.MessageDigest h = java.security.MessageDigest.getInstance("SHA-256"); byte[] b = new byte[1 << 16]; int n; while ((n = i.read(b)) > 0) h.update(b, 0, n); return h.digest(); }
  private static void copy(InputStream i, OutputStream o) throws IOException { if (i == null || o == null) throw new IOException("no answer"); byte[] b = new byte[1 << 16]; int n; while ((n = i.read(b)) > 0) o.write(b, 0, n); o.flush(); }
  private static OutputStream over(android.content.ContentResolver r, android.net.Uri to) throws IOException { return r.openOutputStream(to, "wt"); }
  /** 0: nothing is in it, as in a file the phone's own screen has just made. 1: something is. -1: it does not say. */
  static int filled(android.content.ContentResolver r, android.net.Uri u) {
    try (InputStream i = r.openInputStream(u)) { if (i != null) return i.read() < 0 ? 0 : 1; } catch (IOException | RuntimeException e) { /* asked in another way */ }
    try (android.database.Cursor c = r.query(u, new String[] {"_size"}, null, null, null)) { int n = c == null ? -1 : c.getColumnIndex("_size"); if (n >= 0 && c.moveToFirst() && !c.isNull(n)) return c.getLong(n) > 0 ? 1 : 0; } catch (RuntimeException e) { /* it does not say */ }
    return -1;
  }
  /** For a place that will not show what is in a file: was it made or changed a moment ago, as one the phone's own screen has just made is? */
  private static boolean fresh(android.content.ContentResolver r, android.net.Uri u) {
    try (android.database.Cursor c = r.query(u, new String[] {"last_modified"}, null, null, null)) { int n = c == null ? -1 : c.getColumnIndex("last_modified"); return n >= 0 && c.moveToFirst() && !c.isNull(n) && Math.abs(System.currentTimeMillis() - c.getLong(n)) < 600000; } catch (RuntimeException e) { return false; }
  }
  /**
   * Puts the finished and checked file f where he chose, and reads it back. An older file there is first kept beside f, and goes back if this does not work.
   * Throws when nothing was touched yet. Otherwise: "" it is there, "back" it did not work and the older file is as it was, "new" it did not work and there was no older one,
   * "kept" it did not work and the older one is still beside f, for mend() to put back, "harmed" it did not work and nobody could tell what was there.
   * While it is written over, a note says where the older one belongs (MC-116): closed in the middle, mend() finishes the job.
   */
  static String place(android.content.ContentResolver r, File f, android.net.Uri to) throws IOException, GeneralSecurityException {
    synchronized (PLACING) {
      byte[] want = sum(f); int is = filled(r, to); if (is < 0 && !fresh(r, to)) throw new IOException("it may hold something, and cannot be read");
      if (is != 1) { for (int go = 0; go < 2; go++) if (put(r, f, to, want)) return ""; return is == 0 ? "new" : "harmed"; }
      File old = new File(f.getPath() + OLD), note = new File(f.getPath() + NOTE); boolean noted = false;
      try {
        try (InputStream i = r.openInputStream(to); java.io.FileOutputStream o = new java.io.FileOutputStream(old)) { copy(i, o); o.getFD().sync(); }
        byte[] was = sum(old); try (InputStream i = r.openInputStream(to)) { if (i == null || !Arrays.equals(was, sum(i))) throw new IOException("it changed while it was read"); }
        boolean took = false; for (android.content.UriPermission p : r.getPersistedUriPermissions()) took |= p.getUri().equals(to) && p.isWritePermission() && p.isReadPermission();
        if (!took) try { r.takePersistableUriPermission(to, RW); took = true; } catch (RuntimeException e) { took = false; } else took = false; // took: it was asked for here, so it is also given back here
        note(note, to, want, was, took); noted = true;
        boolean there = put(r, f, to, want) || put(r, f, to, want); if (!there && !put(r, old, to, was) && !put(r, old, to, was)) return "kept";
        if (there) for (File n : notes(f.getParentFile())) if (!n.equals(note) && to.toString().equals(read(n).optString("u"))) done(r, n); // an older cut on the same file no longer matters: he has a whole one there now
        done(r, note); return there ? "" : "back";
      } finally { if (!noted) { note.delete(); old.delete(); } } // nothing was written over yet
    }
  }

  private static final Object PLACING = new Object();
  private static final String OLD = ".old", NOTE = ".at";
  private static final int RW = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
  private static byte[] sum(File f) throws IOException, GeneralSecurityException { try (InputStream i = new java.io.FileInputStream(f)) { return sum(i); } }
  static void note(File note, android.net.Uri to, byte[] want, byte[] was, boolean took) throws IOException {
    try { Store.writeSafely(note, new JSONObject().put("u", to.toString()).put("new", Store.hex(want)).put("was", Store.hex(was)).put("took", took).put("at", System.currentTimeMillis()).toString().getBytes(StandardCharsets.UTF_8)); } catch (JSONException e) { throw new IOException("note"); }
  }
  private static List<File> notes(File dir) { File[] a = dir.listFiles((d, n) -> n.endsWith(NOTE)); return a == null ? new java.util.ArrayList<>() : Arrays.asList(a); }
  private static JSONObject read(File note) { try { return new JSONObject(new String(java.nio.file.Files.readAllBytes(note.toPath()), StandardCharsets.UTF_8)); } catch (IOException | JSONException e) { return new JSONObject(); } }
  private static File of(File note, String end) { String p = note.getPath(); return new File(p.substring(0, p.length() - NOTE.length()) + end); }
  /** The older file is where it belongs, or no longer needed. The note goes first: a kept file without one was never written over. */
  private static void done(android.content.ContentResolver r, File note) {
    JSONObject o = read(note); note.delete(); of(note, OLD).delete();
    if (o.optBoolean("took")) try { r.releasePersistableUriPermission(android.net.Uri.parse(o.optString("u")), RW); } catch (RuntimeException e) { /* it was already gone */ }
  }
  /** Whether what is at that place is only our own cut writing: the beginning of a, and, where the place does not cut a file short first, the rest of b. */
  private static boolean cut(InputStream there, File a, File b) throws IOException {
    if (!a.isFile() || !b.isFile()) return false;
    try (InputStream t = new BufferedInputStream(there, 1 << 16); InputStream x = new BufferedInputStream(new java.io.FileInputStream(a), 1 << 16); InputStream y = new BufferedInputStream(new java.io.FileInputStream(b), 1 << 16)) {
      boolean first = true; int c;
      while ((c = t.read()) >= 0) { int p = x.read(), q = y.read(); if (first && c != p) first = false; if (!first && c != q) return false; }
      return true;
    }
  }
  /**
   * After a start: backups that were being written over an older file when the app was closed (MC-116). Never throws, says nothing about where.
   * "" there were none; "whole" the new one had landed; "same" the older file was still, or again, as it was; "back" it was put back now;
   * "kept" it could not be put back, or something else is there now: it stays here, and nothing there is touched. at[0]: when the one that landed was begun.
   */
  static String mend(android.content.ContentResolver r, File dir, long[] at) {
    synchronized (PLACING) {
      List<String> order = Arrays.asList("", "whole", "same", "back", "kept"); int worst = 0;
      for (File n : notes(dir)) {
        String how = "kept";
        try {
          JSONObject o = read(n); File old = of(n, OLD), made = of(n, ""); String was = o.optString("was"), u = o.optString("u");
          if (!old.isFile()) { done(r, n); continue; }
          if (!was.isEmpty() && was.equals(Store.hex(sum(old)))) {
            android.net.Uri to = android.net.Uri.parse(u); String is; try (InputStream i = r.openInputStream(to)) { if (i == null) throw new IOException("no answer"); is = Store.hex(sum(i)); }
            if (is.equals(o.optString("new"))) { how = "whole"; at[0] = Math.max(at[0], o.optLong("at")); }
            else if (is.equals(was)) how = "same";
            else {
              boolean ours; try (InputStream i = r.openInputStream(to)) { ours = cut(i, made, old); } if (!ours) try (InputStream i = r.openInputStream(to)) { ours = cut(i, old, made) || !made.isFile() && begins(r, to, old); }
              byte[] w = sum(old); if (ours && (put(r, old, to, w) || put(r, old, to, w))) how = "back";
            }
            if (!how.equals("kept")) done(r, n);
          }
        } catch (IOException | GeneralSecurityException | RuntimeException e) { /* that place does not answer, or may no longer be asked: kept */ }
        worst = Math.max(worst, order.indexOf(how));
      }
      return order.get(worst);
    }
  }
  private static boolean begins(android.content.ContentResolver r, android.net.Uri to, File old) throws IOException { try (InputStream i = r.openInputStream(to)) { return cut(i, old, old); } }
  /** Everything in the folder that no note needs. busy: a backup is being made right now, then nothing. The list is made first, so one that begins meanwhile is not in it. */
  static void tidy(File dir, java.util.function.BooleanSupplier busy) {
    synchronized (PLACING) {
      File[] all = dir.listFiles(); if (all == null || busy.getAsBoolean()) return; java.util.Set<String> need = new java.util.HashSet<>();
      for (File n : all) if (n.getName().endsWith(NOTE)) for (String end : new String[] {"", OLD, NOTE}) need.add(of(n, end).getName());
      for (File f : all) if (!need.contains(f.getName())) f.delete();
    }
  }
  /** He chose another place for an older file that waits here. "" it is there, and no longer waits; otherwise as place(), and it still waits. */
  static String saveKept(android.content.ContentResolver r, File dir, android.net.Uri to) throws IOException, GeneralSecurityException {
    synchronized (PLACING) {
      for (File n : notes(dir)) { File old = of(n, OLD); if (!old.isFile()) continue; String how = place(r, old, to); if (how.isEmpty() && n.exists()) done(r, n); return how; }
      return "none";
    }
  }
  /** Whether something of this backup still waits to be put back. */
  static boolean waits(File f) { return new File(f.getPath() + NOTE).exists(); }
  private static boolean put(android.content.ContentResolver r, File f, android.net.Uri to, byte[] want) {
    try {
      try (InputStream i = new java.io.FileInputStream(f); OutputStream o = over(r, to)) { copy(i, o); }
      for (int n = 0; n < 2; n++) { try (InputStream i = r.openInputStream(to)) { if (i != null && Arrays.equals(want, sum(i))) return true; } if (n == 0) Thread.sleep(1500); } // some places need a moment
    } catch (IOException | GeneralSecurityException | RuntimeException e) { /* tried again, or told */ } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    return false;
  }

  /** Reads the whole file and checks every piece. With a store it also puts the pictures in place; nothing else is touched. */
  static JSONObject read(InputStream from, char[] pass, Store into) throws IOException, GeneralSecurityException, JSONException { return read(from, pass, null, into, null); }
  /** Reads the whole file with the lock it was made with, changes nothing, and counts its pictures. */
  static JSONObject check(InputStream from, Lock lock, int[] pics) throws IOException, GeneralSecurityException, JSONException { return read(from, null, lock, null, pics); }
  private static JSONObject read(InputStream from, char[] pass, Lock lock, Store into, int[] pics) throws IOException, GeneralSecurityException, JSONException {
    In i = new In(new BufferedInputStream(from), pass, lock); ZipInputStream z = new ZipInputStream(i); JSONObject all = null; ZipEntry e; int files = 0; long total = 0;
    byte[] b = new byte[65536];
    while ((e = z.getNextEntry()) != null) {
      if (++files > MAX_FILES) throw new IOException("damaged backup");
      ByteArrayOutputStream o = new ByteArrayOutputStream(); int c;
      while ((c = z.read(b)) > 0) { total += c; if (total > MAX_TOTAL) throw new IOException("damaged backup"); o.write(b, 0, c); }
      String n = e.getName();
      if (n.equals("data.json")) all = new JSONObject(new String(o.toByteArray(), StandardCharsets.UTF_8));
      else if (n.startsWith("pics/") && n.endsWith(".jpg")) { if (pics != null) pics[0]++; if (into != null) into.savePic(n.substring(5, n.length() - 4), o.toByteArray()); }
    }
    i.end();
    if (all == null || all.optInt("format") != 1) throw new IOException("not a Mancave backup");
    return all;
  }
}