package com.mancave.one;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.AEADBadTagException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The second way into the Vault: the three dial numbers. The Vault's one key lies in a second locked box, "vault.numbers", that opens only with the
 * numbers and this phone's key hardware together. The numbers are saved nowhere; a try is right when the box opens.
 * The first box, vault.key, is never touched here. Design and reasons: docs\backend\VAULT_TWO_WAYS.md.
 * Box: "MCVN" 1, rounds (int), salt (16), key id (16), then nonce, locked key and tag (60). Everything before the nonce is tied in as the label.
 * The slow steps hold nothing up: they run on a thread of their own (one after another), and only the short steps that read or write the files are locked,
 * so the storage thread never waits for them.
 */
final class Dial {
  /** Few on purpose (MC-104): the slow work comes before the hardware step, so it adds next to nothing. What protects three numbers is this phone's chip and the waits. A backup file has only its password, and keeps its 600,000. */
  static final int ROUNDS = 50000, FREE = 4;
  private static final byte[] MAGIC = {'M', 'C', 'V', 'N', 1};
  private static final int HEAD = 5 + 4 + 16 + 16, SIZE = HEAD + 60, MARK = 0x4D435654;
  private static final String LABEL = "mancave.vault.numbers";
  private static final long MIN = 60000L;

  /** Time since the phone was started, and which start it was. The clock on the wall is never asked: it can be changed. */
  interface Clock { long up(); int boot(); }
  /** key: the Vault's key when it opened. Otherwise why: "wrong", "wait", "none" or "fault", how long to wait now, and whether the next wrong one brings a wait. */
  static final class Answer { byte[] key; String why = ""; long wait; boolean last; Answer() {} Answer(String why) { this.why = why; } }

  final File box, tries; final String name; final int rounds; final Clock clock;
  private byte[] was; // the box as it was before the last change, sealed, for Undo. gone when the Vault closes
  Dial(File box, File tries, String name, int rounds, Clock clock) { this.box = box; this.tries = tries; this.name = name; this.rounds = rounds; this.clock = clock; }

  boolean on() { return box.exists(); }

  /** The dial counts a number only when it ends somewhere else than it began, and it begins at 0. Others could be chosen but never dialled. */
  static boolean dialable(int[] n) { return inRange(n) && n[0] != 0 && n[1] != n[0] && n[2] != n[1]; }
  private static boolean inRange(int[] n) { if (n == null || n.length != 3) return false; for (int x : n) if (x < 0 || x > 99) return false; return true; }

  /* ---- wrong tries ---- */

  static long waitFor(int wrong) { return wrong <= FREE ? 0 : wrong == 5 ? MIN / 2 : wrong == 6 ? MIN : wrong == 7 ? 5 * MIN : wrong == 8 ? 15 * MIN : 60 * MIN; }

  /** wrong tries in a row, which start of the phone, time since that start. A list that is gone or damaged counts as nine: never as none. */
  private long[] tried() {
    try {
      ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(tries.toPath()));
      if (b.remaining() == 24 && b.getInt() == MARK) { int n = b.getInt(), boot = b.getInt(); long up = b.getLong(); if (n >= 0 && b.getInt() == ~n) return new long[] {n, boot, up}; }
    } catch (IOException | RuntimeException e) { /* counted as nine, below */ }
    return new long[] {9, Integer.MIN_VALUE, 0};
  }
  private void count(int n, int boot, long up) throws IOException { Store.writeSafely(tries, ByteBuffer.allocate(24).putInt(MARK).putInt(n).putInt(boot).putLong(up).putInt(~n).array()); }
  private void count(int n) throws IOException { count(n, clock.boot(), clock.up()); }
  /** What is left of the wait. After a restart of the phone only the time since then counts, so a restart never makes it shorter. */
  private long left(long[] t) {
    long all = waitFor((int) t[0]); if (all == 0) return 0;
    long now = clock.up(), since = t[1] == clock.boot() && now >= t[2] ? now - t[2] : now;
    return Math.max(0, all - since);
  }
  long left() { return on() ? left(tried()) : 0; }
  /** It was opened with the fingerprint: whoever tried before, he is here now. */
  synchronized void cleared() throws IOException { if (on() && tried()[0] != 0) count(0); }

  /* ---- the box ---- */

  /** Says which Vault key a box is for, and nothing about the key: it is 256 random bits. */
  static byte[] id(byte[] vaultKey) throws GeneralSecurityException { Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(vaultKey, "HmacSHA256")); return Arrays.copyOf(m.doFinal("mancave vault key id".getBytes(StandardCharsets.UTF_8)), 16); }

  /** Slow work from the numbers, then one step only this phone's key hardware can do (NIST SP 800-108, counter mode, one block). So no other machine can try the numbers. */
  private byte[] boxKey(int[] n, byte[] salt, int rounds, boolean mayCreate) throws GeneralSecurityException, IOException {
    char[] c = new char[6]; for (int i = 0; i < 3; i++) { c[2 * i] = (char) ('0' + n[i] / 10); c[2 * i + 1] = (char) ('0' + n[i] % 10); }
    byte[] slow = null;
    try {
      slow = Backup.key(c, salt, rounds).getEncoded();
      Mac m = Mac.getInstance("HmacSHA256"); m.init(Crypto.numbersKey(name, mayCreate));
      m.update((byte) 1); m.update(LABEL.getBytes(StandardCharsets.UTF_8)); m.update((byte) 0); m.update(slow); return m.doFinal(new byte[] {0, 0, 1, 0});
    } finally { Arrays.fill(c, '\0'); if (slow != null) Arrays.fill(slow, (byte) 0); }
  }
  private static String label(byte[] f) { return LABEL + Store.hex(Arrays.copyOf(f, HEAD)); }
  private static boolean sound(byte[] f) {
    if (f.length != SIZE || !Arrays.equals(Arrays.copyOf(f, 5), MAGIC)) return false;
    int r = ByteBuffer.wrap(f).getInt(5); return r >= 1000 && r <= 5000000;
  }
  private byte[] pack(int[] n, byte[] vaultKey, boolean mayCreate) throws GeneralSecurityException, IOException {
    byte[] salt = Crypto.random(16), head = ByteBuffer.allocate(HEAD).put(MAGIC).putInt(rounds).put(salt).put(id(vaultKey)).array(), k = boxKey(n, salt, rounds, mayCreate);
    try { byte[] body = Crypto.seal(k, vaultKey, label(head)), f = Arrays.copyOf(head, SIZE); System.arraycopy(body, 0, f, HEAD, body.length); return f; } finally { Arrays.fill(k, (byte) 0); }
  }
  private byte[] unpack(byte[] f, int[] n) throws GeneralSecurityException, IOException {
    if (!sound(f)) throw new IOException("not a box");
    byte[] k = boxKey(n, Arrays.copyOfRange(f, 9, 25), ByteBuffer.wrap(f).getInt(5), false);
    try { return Crypto.open(k, Arrays.copyOfRange(f, HEAD, SIZE), label(f)); } finally { Arrays.fill(k, (byte) 0); }
  }

  /** Only while the Vault is open. The new box is opened again in memory before anything on the disk changes. */
  void make(int[] n, byte[] vaultKey) throws GeneralSecurityException, IOException {
    if (!dialable(n) || vaultKey == null || vaultKey.length != 32) throw new GeneralSecurityException("refused");
    synchronized (this) { if (on() && !Crypto.has(name)) putAside(); } // the phone lost the hardware key: the old box can never open again
    byte[] f = checked(n, vaultKey, true);
    synchronized (this) { byte[] old = on() ? Files.readAllBytes(box.toPath()) : null; count(0); swap(f, old); was = old; }
  }
  /** A new box, opened again in memory: only then is it one. */
  private byte[] checked(int[] n, byte[] vaultKey, boolean mayCreate) throws GeneralSecurityException, IOException {
    byte[] f = pack(n, vaultKey, mayCreate), k = unpack(f, n);
    try { if (!MessageDigest.isEqual(k, vaultKey)) throw new GeneralSecurityException("does not open"); return f; } finally { Arrays.fill(k, (byte) 0); }
  }
  private void swap(byte[] f, byte[] old) throws IOException {
    Store.writeSafely(box, f);
    if (!Arrays.equals(Files.readAllBytes(box.toPath()), f)) { if (old != null) Store.writeSafely(box, old); else putAside(); throw new IOException("not written"); }
  }
  /** Whether the box was made with another amount of slow work than is used now. */
  synchronized boolean stale() { try { byte[] f = Files.readAllBytes(box.toPath()); return sound(f) && ByteBuffer.wrap(f).getInt(5) != rounds; } catch (IOException e) { return false; } }
  /**
   * These numbers have just opened a stale box with this key: the same lock is made again with the amount of work used now (MC-104). Made and checked
   * first; until then, and if anything fails, the old box stays. It is no change of his: there is nothing to undo, and no count is touched.
   */
  boolean renew(int[] n, byte[] vaultKey) throws GeneralSecurityException, IOException {
    byte[] old; synchronized (this) { if (!stale()) return false; old = Files.readAllBytes(box.toPath()); }
    if (vaultKey == null || !MessageDigest.isEqual(Arrays.copyOfRange(old, 25, HEAD), id(vaultKey))) return false;
    byte[] f = checked(n, vaultKey, false);
    synchronized (this) { if (!on() || !Arrays.equals(Files.readAllBytes(box.toPath()), old)) return false; swap(f, old); return true; }
  }
  /** The numbers as they were before the last change. */
  synchronized boolean undo() throws IOException { if (was == null) return false; Store.writeSafely(box, was); was = null; return true; }
  synchronized void closed() { was = null; }

  /** The try is counted on the disk before it is made, so stopping the app in between gives nothing away. Tries never run side by side. */
  Answer open(int[] n) {
    byte[] f; long[] t; int now; Answer a = new Answer();
    synchronized (this) {
      if (!on()) return new Answer("none");
      try { f = Files.readAllBytes(box.toPath()); } catch (IOException e) { return new Answer("fault"); }
      if (!sound(f) || !inRange(n)) return new Answer("fault");
      t = tried(); a.wait = left(t); if (a.wait > 0) { a.why = "wait"; return a; }
      now = (int) Math.min(t[0] + 1, 1000000);
      try { count(now); } catch (IOException e) { return new Answer("fault"); }
    }
    try { a.key = unpack(f, n); }
    catch (AEADBadTagException e) { a.why = "wrong"; a.wait = left(tried()); a.last = now == FREE; return a; }
    catch (Exception e) { synchronized (this) { if (tried()[0] == now) try { count((int) t[0], (int) t[1], t[2]); } catch (IOException x) { /* one try too many was counted */ } } return new Answer("fault"); } // the phone failed, not he
    synchronized (this) { try { count(0); } catch (IOException e) { /* the next good opening clears it */ } }
    return a;
  }

  /** This key has just opened the Vault's rows. A box made for another key would lead nowhere: it is put aside, never deleted. */
  synchronized void settle(byte[] vaultKey) throws GeneralSecurityException, IOException {
    if (!on()) return;
    byte[] f = Files.readAllBytes(box.toPath()); if (!sound(f) || !MessageDigest.isEqual(Arrays.copyOfRange(f, 25, HEAD), id(vaultKey))) putAside();
  }
  /** Whether the box is for the Vault key with this id (Store.keyId). */
  boolean fits(String id) { try { byte[] f = Files.readAllBytes(box.toPath()); return sound(f) && Store.hex(Arrays.copyOfRange(f, 25, HEAD)).equals(id); } catch (IOException e) { return false; } }
  synchronized void putAside() throws IOException { was = null; Files.move(box.toPath(), new File(box.getPath() + ".old-" + System.currentTimeMillis()).toPath()); }
}