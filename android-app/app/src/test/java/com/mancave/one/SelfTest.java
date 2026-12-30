package com.mancave.one;

import android.app.Activity;
import android.app.Instrumentation;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Only in the test copy of the app. Works in its own folder with its own keys. */
public class SelfTest extends Instrumentation {
  private interface Check { void run() throws Exception; }
  private final StringBuilder out = new StringBuilder();
  private int good, bad;
  private File base;
  private final byte[] key = Crypto.random(32), vault = Crypto.random(32);

  private Bundle args;
  @Override public void onCreate(Bundle b) { super.onCreate(b); args = b; start(); }
  private static final java.time.ZoneId IST = java.time.ZoneId.of("Asia/Kolkata");
  private static long at(int y, int m, int d, int h, int min) { return java.time.LocalDateTime.of(y, m, d, h, min).atZone(IST).toInstant().toEpochMilli(); }
  private static Remind.One rem(int y, int m, int d, int lead, boolean once, String what) { Remind.One o = new Remind.One(); o.key = what + m + d + lead; o.person = "p1"; o.name = "Asha"; o.what = what; o.y = y; o.m = m; o.d = d; o.lead = lead; o.once = once; return o; }

  private void check(String name, Check c) {
    try { c.run(); good++; out.append("ok    ").append(name).append('\n'); }
    catch (Throwable t) { bad++; out.append("FAIL  ").append(name).append("  ").append(t).append('\n'); }
  }
  private static void yes(boolean b, String why) { if (!b) throw new AssertionError(why); }
  private static void fails(Check c) { boolean f = false; try { c.run(); } catch (Exception e) { f = true; } yes(f, "should have been refused"); }
  private static JSONObject row(String k, String i, int p, String d) throws Exception { return new JSONObject().put("k", k).put("i", i).put("p", p).put("d", d); }
  private static JSONObject put(JSONObject... r) throws Exception { return new JSONObject().put("put", new JSONArray(Arrays.asList(r))); }
  private static void wipe(File f) { File[] a = f.listFiles(); if (a != null) for (File x : a) wipe(x); f.delete(); }
  private File dir(String n) { File f = new File(base, n); wipe(f); f.mkdirs(); return f; }
  private static String need(String t) { return "{\"t\":\"" + t + "\",\"done\":false}"; }

  /* ---- the daily copy (MC-060), in its own folder "Documents/Mancave self test", with its own store, key, password and settings ---- */

  private static final String PASS = "made up words 1", NUMBERS = "mancave.test.numbers";
  /** A pretend phone: how long it has been on, and how often it was started. */
  private static final class Sham implements Dial.Clock { long up = 1000; int boot = 7; @Override public long up() { return up; } @Override public int boot() { return boot; } }
  private static Dial dial(File d, Sham c) { return new Dial(new File(d, "vault.numbers"), new File(d, "vault.tries"), NUMBERS, 1000, c); }
  private static boolean holds(byte[] in, byte[] what) { outer: for (int i = 0; i + what.length <= in.length; i++) { for (int k = 0; k < what.length; k++) if (in[i + k] != what[k]) continue outer; return true; } return false; }
  private final class Trial extends Daily {
    long now = at(2026, 1, 1, 8, 0), room = Long.MAX_VALUE / 4; int stopAfter = -1; boolean let = true; Runnable mid;
    @Override void reading() { if (mid != null) mid.run(); }
    Trial(File d) { super(getTargetContext(), d, new File(d, "daily.key"), "mancave.test.daily", getTargetContext().getSharedPreferences("selftest-daily", 0), "Mancave self test", () -> SelfTest.this.key); }
    @Override long now() { return now; }
    @Override long room() { return room; }
    @Override boolean allowed(android.net.Uri u) { return let; }
    @Override java.io.OutputStream through(java.io.OutputStream o) {
      if (stopAfter < 0) return o;
      return new java.io.FilterOutputStream(o) { int left = stopAfter; @Override public void write(byte[] b, int a, int n) throws java.io.IOException { if ((left -= n) < 0) throw new java.io.IOException("broken", new android.system.ErrnoException("write", android.system.OsConstants.ENOSPC)); out.write(b, a, n); } };
    }
    String err() { return p.getString("err", ""); }
    String dErr() { return p.getString("dErr", ""); }
    void go() { run(false, null); }
    byte[] newest() throws Exception { return bytes(mine(false).get(0).uri); }
    byte[] bytes(android.net.Uri u) throws Exception { try (java.io.InputStream i = c.getContentResolver().openInputStream(u)) { return Fetch.read(i, 60 << 20, true); } }
    /** Another phone: a fresh store with a key of its own, and only the password. */
    Store open(byte[] f, String where, String pass) throws Exception { Store n = new Store(dir(where), vault); n.replaceAll(Backup.read(new ByteArrayInputStream(f), pass.toCharArray(), n), null); return n; }
    void clean() { for (boolean b : new boolean[] {true, false}) for (Mine m : mine(b)) c.getContentResolver().delete(m.uri, null, null); turnOff(); TestDoc.how = ""; TestDoc.file(c).delete(); new File(android.os.Environment.getExternalStorageDirectory(), "Documents/Mancave self test").delete(); }
  }
  private Store things(File d, int n) throws Exception {
    Store s = new Store(d, key); JSONArray a = new JSONArray(); for (int i = 0; i < n; i++) a.put(row("need", "n" + i, i, need("ZZ Test " + i)));
    s.savePic("p1", Crypto.random(1500000)); a.put(row("want", "w1", 0, "{\"t\":\"ZZ Test bike\",\"got\":0,\"pic\":\"p1\"}"));
    s.apply(new JSONObject().put("put", a).put("seeds", new JSONArray().put("want:ZZ")), null);
    s.apply(put(row("vault", "v1", 0, "{\"t\":\"ZZVAULTWORD\",\"l\":[[\"a\",\"ZZVAULTWORD\"]]}")), vault); return s;
  }
  private interface Do { void run(Trial t, Store s) throws Exception; }
  private void daily(String name, Do f) {
    check("daily copy: " + name, () -> { File d = dir("daily"); Store s = things(d, 12); Trial t = new Trial(d); t.clean(); try { t.turnOn(PASS.toCharArray()); f.run(t, s); } finally { t.clean(); s.close(); } });
  }
  private static JSONObject gone(int from, int to) throws Exception { JSONArray a = new JSONArray(); for (int n = from; n < to; n++) a.put(new JSONObject().put("k", "need").put("i", "n" + n)); return new JSONObject().put("del", a); }

  private void dailyChecks() {
    daily("made, read back, and restored elsewhere with the password alone, thing by thing", (t, s) -> {
      t.go(); yes(t.err().isEmpty(), t.err()); yes(t.mine(false).size() == 1 && t.mine(true).isEmpty(), "files");
      byte[] f = t.newest(); Store n = t.open(f, "daily2", PASS); List<Store.Row> a = s.load(false, null), b = n.load(false, null); yes(a.size() == 13 && a.size() == b.size(), "count");
      for (int i = 0; i < a.size(); i++) yes(a.get(i).kind.equals(b.get(i).kind) && a.get(i).id.equals(b.get(i).id) && a.get(i).pos == b.get(i).pos && a.get(i).data.equals(b.get(i).data), "row " + i);
      yes(Arrays.equals(s.readPic("p1"), n.readPic("p1")), "picture"); yes(n.meta("seeds", "").contains("want:ZZ"), "seeds"); n.close();
    });
    daily("the Vault is not inside", (t, s) -> {
      t.go(); byte[] f = t.newest(); JSONObject all = Backup.read(new ByteArrayInputStream(f), PASS.toCharArray(), null);
      yes(!all.getBoolean("vault") && !all.toString().contains("ZZVAULTWORD") && !all.toString().contains("\"vault\",\"i\""), "found"); for (int i = 0; i < all.getJSONArray("put").length(); i++) yes(!"vault".equals(all.getJSONArray("put").getJSONObject(i).getString("k")), "row");
      Store n = t.open(f, "daily2", PASS); yes(n.count("vault") == 0, "restored"); n.close(); yes(s.count("vault") == 1, "the Vault itself was touched");
      long at = t.p.getLong("at", 0); t.now += 86400000L; s.apply(put(row("vault", "v2", 1, "{\"t\":\"x\",\"l\":[]}")), vault); t.go(); yes(t.p.getLong("at", 0) == at, "a Vault change made a copy");
    });
    daily("wrong password, a cut file and a changed byte are refused", (t, s) -> {
      t.go(); byte[] f = t.newest(); boolean w = false; try { Backup.read(new ByteArrayInputStream(f), "not the words".toCharArray(), null); } catch (Backup.WrongPassword e) { w = true; } yes(w, "wrong password");
      fails(() -> Backup.read(new ByteArrayInputStream(Arrays.copyOf(f, f.length - 900)), PASS.toCharArray(), null)); fails(() -> Backup.read(new ByteArrayInputStream(Arrays.copyOf(f, 35 + 4 + (1 << 20) + 16)), PASS.toCharArray(), null));
      byte[] x = f.clone(); x[x.length / 2] ^= 1; fails(() -> Backup.read(new ByteArrayInputStream(x), PASS.toCharArray(), null));
    });
    daily("nothing changed, no copy; a removed copy is made again", (t, s) -> {
      t.go(); String u = t.p.getString("uri", ""); t.now += 86400000L; t.go(); yes(t.mine(false).size() == 1 && t.p.getString("uri", "").equals(u) && t.p.getLong("ok", 0) == t.now, "made for nothing");
      s.apply(new JSONObject().put("pos", new JSONArray().put(new JSONObject().put("k", "need").put("i", "n1").put("p", 40))), null); t.now += 1000; t.go(); yes(!t.p.getString("uri", "").equals(u), "a new order was not seen");
      String gone = t.p.getString("uri", ""); t.c.getContentResolver().delete(android.net.Uri.parse(gone), null, null); t.now += 1000; t.go(); String again = t.p.getString("uri", ""); yes(t.err().isEmpty() && !again.equals(gone), "not made again " + t.err());
      Store n = t.open(t.bytes(android.net.Uri.parse(again)), "daily2", PASS); yes(n.load(false, null).size() == 13, "does not open whole"); n.close(); List<Daily.Mine> l = t.mine(false); yes(l.size() == 2 && !l.get(0).day.equals(l.get(1).day), "copies " + l.size());
    });
    daily("seven days are kept, one a day, and nothing else in the folder is touched", (t, s) -> {
      android.content.ContentValues v = new android.content.ContentValues(); v.put("_display_name", "ZZ Test mine.mancave"); v.put("mime_type", "application/octet-stream"); v.put("relative_path", t.folder()); android.net.Uri other = t.c.getContentResolver().insert(android.provider.MediaStore.Files.getContentUri("external_primary"), v);
      try {
        try (java.io.OutputStream o = t.c.getContentResolver().openOutputStream(other)) { o.write(1); }
        for (int n = 0; n < 9; n++) { s.apply(put(row("need", "n1", 1, need("ZZ day " + n))), null); t.now += 86400000L; t.go(); yes(t.err().isEmpty(), n + t.err()); }
        List<Daily.Mine> l = t.mine(false); yes(l.size() == 7 && l.get(0).day.equals("2026-01-10") && l.get(6).day.equals("2026-01-04"), "kept " + l.size());
        s.apply(put(row("need", "n1", 1, need("ZZ same day"))), null); t.now += 60000L; t.go(); l = t.mine(false); yes(l.size() == 7 && l.get(6).day.equals("2026-01-04"), "two on one day pushed an older day out");
        Store n = t.open(t.newest(), "daily2", PASS); boolean in = false; for (Store.Row r : n.load(false, null)) in |= r.data.contains("ZZ same day"); n.close(); yes(in, "the newest is not the newest"); yes(t.bytes(other).length == 1, "another file was removed");
      } finally { t.c.getContentResolver().delete(other, null, null); }
    });
    daily("no space, a broken write or a stop keeps the old copy and leaves no half one", (t, s) -> {
      t.go(); byte[] was = t.newest(); s.apply(put(row("need", "n1", 1, need("ZZ later"))), null); t.now += 86400000L;
      t.room = 1000; t.go(); yes(t.err().equals("space"), "space " + t.err()); t.room = Long.MAX_VALUE / 4;
      t.stopAfter = 1200000; t.go(); yes(t.err().equals("space"), "broken " + t.err()); t.stopAfter = -1;
      int[] n = new int[1]; t.run(false, () -> ++n[0] > 2); yes(t.err().equals("stopped"), "stop " + t.err());
      yes(t.mine(false).size() == 1 && t.mine(true).isEmpty() && Arrays.equals(was, t.newest()), "the old copy"); t.go(); yes(t.err().isEmpty() && t.mine(false).size() == 2, "after it");
    });
    daily("an unfinished file from a phone that went off is cleared, never counted", (t, s) -> {
      t.go(); android.content.ContentValues v = new android.content.ContentValues(); v.put("_display_name", "Mancave self test daily 2026-01-02 08-00-00.mancave"); v.put("mime_type", "application/octet-stream"); v.put("relative_path", t.folder()); v.put("is_pending", 1); t.c.getContentResolver().insert(android.provider.MediaStore.Files.getContentUri("external_primary"), v);
      yes(t.mine(true).size() == 1 && t.mine(false).size() == 1, "set up"); s.apply(put(row("need", "n1", 1, need("ZZ later"))), null); t.now += 86400000L * 3; t.go(); yes(t.mine(true).isEmpty() && t.mine(false).size() == 2, "left behind");
    });
    daily("far less than before is refused until it is asked for; a store that cannot open copies nothing", (t, s) -> {
      t.go(); byte[] was = t.newest(); t.now += 86400000L; s.apply(gone(0, 12), null); t.go(); yes(t.err().equals("few") && t.mine(false).size() == 1 && Arrays.equals(was, t.newest()), "few " + t.err());
      t.run(true, null); yes(t.err().isEmpty() && t.mine(false).size() == 2, "anyway " + t.err());
      s.apply(put(row("need", "n1", 1, need("ZZ later"))), null); s.close(); t.now += 86400000L; File db = new File(t.store, "mancave.db"), off = new File(t.store, "off.db");
      Files.move(db.toPath(), off.toPath()); t.go(); yes(t.err().equals("closed") && !db.exists(), "missing " + t.err() + db.exists());
      Files.write(db.toPath(), Crypto.random(40000)); byte[] junk = Files.readAllBytes(db.toPath()); t.go(); yes(t.err().equals("closed") && Arrays.equals(junk, Files.readAllBytes(db.toPath())), "damaged"); yes(t.mine(false).size() == 2, "copies"); Files.move(off.toPath(), db.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      new File(new File(t.store, "pics"), "p1").renameTo(new File(t.store, "p1")); t.go(); yes(t.err().equals("few"), "all pictures gone " + t.err()); yes(Daily.few(10, 4) && !Daily.few(10, 5) && !Daily.few(4, 1) && Daily.few(1, 0) && !Daily.few(0, 0), "rule");
    });
    daily("a change saved while the copy reads is in that copy; if it never rests there is no copy (MC-098)", (t, s) -> {
      int[] n = {0}; t.mid = () -> { if (n[0]++ == 0) try { s.apply(put(row("need", "n1", 1, need("ZZ in between"))), null); } catch (Exception e) { throw new AssertionError(e); } };
      t.go(); yes(t.err().isEmpty() && n[0] == 2, "read " + n[0] + " times, " + t.err()); Store o = t.open(t.newest(), "daily2", PASS); boolean in = false; for (Store.Row r : o.load(false, null)) in |= r.data.contains("ZZ in between"); o.close(); yes(in, "left out");
      byte[] was = t.newest(); long at = t.p.getLong("at", 0); t.mid = () -> { try { s.apply(put(row("need", "n1", 1, need("ZZ again " + n[0]++))), null); } catch (Exception e) { throw new AssertionError(e); } };
      t.now += 86400000L; t.go(); yes(t.err().equals("other") && t.p.getLong("at", 0) == at && Arrays.equals(was, t.newest()), "a copy of two moments"); t.mid = null; t.go(); yes(t.err().isEmpty() && t.p.getLong("at", 0) > at, "afterwards " + t.err());
    });
    daily("after a repair or a fresh start no copy here or in the second place is written over until he says so (MC-099)", (t, s) -> {
      t.place(TestDoc.AT); t.go(); byte[] was = t.newest(), far = t.bytes(TestDoc.AT); s.copy("daily"); s.apply(put(row("need", "n1", 1, need("ZZ newest"))), null); s.close(); File db = new File(t.store, "mancave.db");
      for (int k = 0; k < 2; k++) { // first a dated copy to repair from, then none: the samples come in
        if (k == 1) for (File f : new File(t.store, "copies").listFiles()) yes(f.delete(), "setup");
        try (RandomAccessFile r = new RandomAccessFile(db, "rw")) { r.write(Crypto.random((int) r.length())); }
        Store n = new Store(t.store, key); yes(!n.notice.isEmpty(), "not repaired"); JSONArray a = new JSONArray(); for (int i = 0; i < 13; i++) a.put(row("need", "s" + k + i, i, need("ZZ sample " + i))); n.apply(new JSONObject().put("put", a), null);
        t.now += 86400000L; t.go(); yes(t.err().equals("mended") && Arrays.equals(was, t.newest()) && Arrays.equals(far, t.bytes(TestDoc.AT)), k + " was written over " + t.err());
        n.restoreCopy(n.copy("again" + k).getName()); t.go(); yes(t.err().equals("mended"), k + " going back to a copy counted as his yes");
        t.run(true, null); yes(!t.err().equals("mended") && Arrays.equals(t.newest(), t.bytes(TestDoc.AT)) && !Arrays.equals(was, t.newest()), k + " anyway " + t.err()); was = t.newest(); far = t.bytes(TestDoc.AT);
        n.apply(put(row("need", "z" + k, 40, need("ZZ later"))), null); t.now += 86400000L; t.go(); yes(t.err().isEmpty() && !Arrays.equals(was, t.newest()), k + " afterwards " + t.err()); was = t.newest(); far = t.bytes(TestDoc.AT); n.close();
      }
    });
    daily("a copy dated years ahead takes none of the seven days (MC-102)", (t, s) -> {
      long real = t.now; t.now += 4000L * 86400000L; t.go(); t.now = real; for (int n = 0; n < 8; n++) { s.apply(put(row("need", "n1", 1, need("ZZ day " + n))), null); t.now += 86400000L; t.go(); }
      List<Daily.Mine> l = t.mine(false); yes(l.size() == 8 && l.get(0).day.compareTo("2030") > 0 && l.get(7).day.equals("2026-01-03"), "kept " + l.size());
    });
    daily("one unreadable picture is said, and the last whole copy is never tidied away", (t, s) -> {
      s.savePic("p2", new byte[9]); s.savePic("p3", new byte[9]); s.apply(put(row("want", "w2", 1, "{\"t\":\"ZZ\",\"got\":0,\"pic\":\"p2\"}"), row("want", "w3", 2, "{\"t\":\"ZZ\",\"got\":0,\"pic\":\"p3\"}")), null); t.go(); String whole = t.mine(false).get(0).name; Files.write(new File(s.pics, "p2").toPath(), new byte[40]);
      for (int n = 0; n < 9; n++) { s.apply(put(row("need", "n1", 1, need("ZZ day " + n))), null); t.now += 86400000L; t.go(); }
      yes(t.err().isEmpty() && t.p.getInt("missed", 0) == 1, "missed " + t.err()); List<Daily.Mine> l = t.mine(false); yes(l.size() == 8 && l.get(7).name.equals(whole), "kept " + l.size());
    });
    daily("the key is locked on the disk, a new password counts from then on, off leaves the copies", (t, s) -> {
      t.go(); byte[] first = t.newest(); byte[] onDisk = Files.readAllBytes(t.lock.toPath()), salt = Arrays.copyOfRange(first, 12, 28); yes(onDisk.length == 12 + 52 + 16 && !new String(onDisk, "ISO-8859-1").contains(new String(salt, "ISO-8859-1")), "readable"); yes(!t.p.getAll().toString().contains(PASS), "the password was kept");
      t.turnOn("other made up 2".toCharArray()); t.now += 86400000L; t.go(); yes(t.mine(false).size() == 2, "no copy after a new password"); fails(() -> t.open(t.newest(), "daily2", PASS)); t.open(t.newest(), "daily2", "other made up 2").close(); t.open(first, "daily2", PASS).close();
      Files.write(t.lock.toPath(), new byte[80]); t.go(); yes(t.err().equals("password"), "lost key " + t.err()); t.turnOff(); yes(!t.lock.exists() && t.p.getAll().isEmpty() && t.mine(false).size() == 2, "off"); t.go(); yes(t.mine(false).size() == 2, "ran while off");
    });
    daily("the second place gets the same file, over the one before, longer or shorter", (t, s) -> {
      t.place(TestDoc.AT); t.go(); yes(t.dErr().isEmpty() && t.p.getBoolean("dSure", false) && Arrays.equals(t.newest(), t.bytes(TestDoc.AT)), "first " + t.dErr()); t.open(t.bytes(TestDoc.AT), "daily2", PASS).close();
      s.apply(new JSONObject().put("del", new JSONArray().put(new JSONObject().put("k", "want").put("i", "w1"))).put("put", new JSONArray().put(row("want", "w2", 0, "{\"t\":\"ZZ\",\"got\":0,\"pic\":\"p2\"}"))), null); s.savePic("p2", new byte[9]); t.now += 86400000L; t.go();
      yes(t.dErr().isEmpty() && t.bytes(TestDoc.AT).length < 100000 && Arrays.equals(t.newest(), t.bytes(TestDoc.AT)), "a longer tail stayed");
    });
    daily("what cannot be read on the phone never replaces the better copy in the second place, until he says so", (t, s) -> {
      t.place(TestDoc.AT); t.go(); byte[] far = t.bytes(TestDoc.AT); byte[] pic = Files.readAllBytes(new File(s.pics, "p1").toPath()); Files.write(new File(s.pics, "p1").toPath(), new byte[40]); s.savePic("p2", new byte[9]); s.apply(put(row("want", "w2", 1, "{\"t\":\"ZZ\",\"got\":0,\"pic\":\"p2\"}"), row("need", "n1", 1, need("ZZ later"))), null); t.now += 86400000L; t.go();
      yes(t.err().isEmpty() && t.p.getInt("missed", 0) == 1 && t.dErr().equals("worse") && Arrays.equals(far, t.bytes(TestDoc.AT)), "written over " + t.err() + " " + t.dErr());
      t.run(true, null); yes(t.dErr().isEmpty() && Arrays.equals(t.newest(), t.bytes(TestDoc.AT)), "anyway " + t.dErr()); s.apply(put(row("need", "n1", 1, need("ZZ last"))), null); t.now += 86400000L; t.go(); yes(t.dErr().isEmpty() && Arrays.equals(t.newest(), t.bytes(TestDoc.AT)), "asked again for the same " + t.dErr());
      Files.write(new File(s.pics, "p1").toPath(), pic); s.apply(put(row("need", "n1", 1, need("ZZ whole"))), null); t.now += 86400000L; t.go(); yes(t.dErr().isEmpty() && t.p.getInt("missed", 9) == 0, "whole again");
    });
    daily("the second place: what goes wrong is known, tried again, and never costs the phone's copy", (t, s) -> {
      t.place(TestDoc.AT); TestDoc.how = "cutonce"; t.go(); yes(t.dErr().isEmpty() && Arrays.equals(t.newest(), t.bytes(TestDoc.AT)), "not written again " + t.dErr());
      String[][] all = {{"cut", "cut"}, {"offline", "busy"}, {"denied", "gone"}, {"away", "gone"}};
      for (String[] h : all) { s.apply(put(row("need", "n1", 1, need("ZZ " + h[0]))), null); t.now += 86400000L; TestDoc.how = h[0]; t.go(); yes(t.dErr().equals(h[1]) && t.err().isEmpty(), h[0] + ": " + t.dErr() + t.err()); t.open(t.newest(), "daily2", PASS).close(); }
      TestDoc.how = ""; t.go(); yes(t.dErr().isEmpty() && Arrays.equals(t.newest(), t.bytes(TestDoc.AT)), "not tried again");
      TestDoc.how = "blind"; s.apply(put(row("need", "n1", 1, need("ZZ blind"))), null); t.now += 86400000L; t.go(); yes(t.dErr().isEmpty() && !t.p.getBoolean("dSure", true), "said to be checked"); TestDoc.how = "";
      t.let = false; t.go(); yes(t.dErr().equals("gone"), "permission taken away " + t.dErr()); t.let = true; t.place(null); yes(t.p.getString("place", "").isEmpty() && t.dErr().isEmpty(), "unpicked");
    });
  }
  /** am instrument -e pass WORDS: the newest copy the real job of this test app made, opened elsewhere and compared with what the app holds. Only counts are written down. */
  private void jobCheck(String pass) {
    check("daily copy: the one the job itself made comes back whole", () -> {
      Daily t = Daily.of(getTargetContext()); List<Daily.Mine> l = t.mine(false); yes(!l.isEmpty(), "no copy found"); byte[] k = Crypto.random(32); Store n = new Store(dir("job"), k); JSONObject all;
      try (java.io.InputStream i = getTargetContext().getContentResolver().openInputStream(l.get(0).uri)) { all = Backup.read(i, pass.toCharArray(), n); } n.replaceAll(all, null);
      Store s = Store.glance(t.store, t.key.get()); List<Store.Row> a = s.load(false, null), b = n.load(false, null); yes(a.size() == b.size() && !all.getBoolean("vault") && n.count("vault") == 0, a.size() + " and " + b.size());
      java.util.Map<String, String> m = new java.util.HashMap<>(); for (Store.Row r : b) m.put(r.kind + "|" + r.id, r.data); for (Store.Row r : a) yes(r.data.equals(m.get(r.kind + "|" + r.id)), "a row differs"); int pics = 0; for (String id : s.usedPics()) { yes(Arrays.equals(s.readPic(id), n.readPic(id)), "a picture differs"); pics++; }
      out.append("      ").append(a.size()).append(" rows and ").append(pics).append(" pictures the same\n"); s.close(); n.close();
    });
  }

  @Override public void onStart() {
    base = new File(getTargetContext().getCacheDir(), "selftest");
    String part = args == null ? null : args.getString("part"), pass = args == null ? null : args.getString("pass");
    if (pass != null) { jobCheck(pass); done(); return; }
    if ("same".equals(part)) { sameCheck(); done(); return; }
    if (!"daily".equals(part)) originalChecks(); if ("orig".equals(part)) { done(); return; }
    if (!"old".equals(part)) dailyChecks();
    if ("daily".equals(part)) { done(); return; }
    check("saved things are there after reopening, in order", () -> {
      File d = dir("a"); Store s = new Store(d, key);
      s.apply(put(row("need", "x1", 1, need("second")), row("need", "x2", 0, need("first \u20b9 \u0939\u093f " + (char) 0x2028))), null); s.close();
      s = new Store(d, key); List<Store.Row> r = s.load(false, null);
      yes(r.size() == 2 && r.get(0).data.contains("first") && r.get(1).data.contains("second"), "order");
      yes(Store.json(r).indexOf(0x2028) < 0, "line mark"); new JSONArray(Store.json(r)); s.close();
    });
    check("a change lands whole or not at all", () -> {
      Store s = new Store(dir("b"), key); s.apply(put(row("need", "x1", 0, need("one"))), null);
      fails(() -> s.apply(put(row("need", "x2", 1, need("two")), row("need", "x3", 2, "{broken")), null));
      yes(s.load(false, null).size() == 1, "half a change was kept"); s.close();
    });
    check("wrong kinds, ids and sizes are refused", () -> {
      Store s = new Store(dir("c"), key); String up = ".." + File.separator;
      fails(() -> s.apply(put(row("other", "x", 0, "{}")), null)); fails(() -> s.apply(put(row("need", up + "x", 0, "{}")), null));
      fails(() -> s.apply(put(row("need", "x", 0, need(new String(new char[1100000]).replace('\0', 'a')))), null));
      fails(() -> s.savePic(up + "app", new byte[4])); fails(() -> s.readPic(up + "mancave.db")); s.close();
    });
    check("nothing readable on the disk", () -> {
      File d = dir("d"); Store s = new Store(d, key); s.apply(put(row("need", "x1", 0, need("SECRETWORD"))), null); s.savePic("p1", "SECRETWORD".getBytes()); File c = s.copy("t");
      File[] all = {new File(d, "mancave.db"), new File(d, "mancave.db-wal"), new File(new File(d, "pics"), "p1"), c};
      for (File f : all) if (f.exists()) yes(!new String(Files.readAllBytes(f.toPath()), "ISO-8859-1").contains("SECRETWORD"), f.getName());
      s.close();
    });
    check("the vault needs its own key to read, write and delete", () -> {
      Store s = new Store(dir("e"), key); String d = "{\"t\":\"Bank\",\"l\":[[\"Password\",\"sample\"]]}";
      fails(() -> s.apply(put(row("vault", "v1", 0, d)), null)); s.apply(put(row("vault", "v1", 0, d)), vault);
      yes(s.load(false, null).isEmpty(), "came along without the key"); fails(() -> s.load(true, key)); yes(s.load(true, vault).get(0).data.contains("Bank"), "does not open");
      JSONObject del = new JSONObject().put("del", new JSONArray().put(new JSONObject().put("k", "vault").put("i", "v1")));
      fails(() -> s.apply(del, null)); yes(s.count("vault") == 1, "deleted while locked"); s.apply(del, vault); yes(s.count("vault") == 0, "not deleted"); s.close();
    });
    check("one damaged Vault thing: the others open, are saved and backed up, and it stays on the disk (MC-097)", () -> {
      File d = dir("v1"); Store s = new Store(d, key); String z = "{\"t\":\"ZZ Test\",\"l\":[]}"; s.apply(put(row("vault", "a", 0, z), row("vault", "b", 1, z), row("vault", "c", 2, z)), vault); s.close();
      byte[] junk = Crypto.random(80); try (SQLiteDatabase q = SQLiteDatabase.openDatabase(new File(d, "mancave.db").getPath(), null, 0)) { q.execSQL("UPDATE items SET data=? WHERE id='b'", new Object[] {junk}); }
      s = new Store(d, key); int[] n = new int[1]; List<Store.Row> l = s.vault(vault, n); yes(l.size() == 2 && n[0] == 1 && l.get(1).id.equals("c"), "readable " + l.size() + ", not " + n[0]); Store q = s; fails(() -> q.vault(key, new int[1]));
      s.apply(put(row("vault", "a", 0, z.replace("Test", "Test 2"))).put("del", new JSONArray().put(new JSONObject().put("k", "vault").put("i", "c"))), vault); yes(s.vault(vault, n).size() == 1 && n[0] == 1 && s.count("vault") == 2, "a save took it away");
      ByteArrayOutputStream o = new ByteArrayOutputStream(); int[] m = new int[1]; Backup.write(s, o, "good password".toCharArray(), vault, m); JSONObject all = Backup.read(new ByteArrayInputStream(o.toByteArray()), "good password".toCharArray(), null); yes(m[0] == 1 && all.getBoolean("vault") && all.getJSONArray("put").length() == 1, "backup");
      s.apply(new JSONObject().put("del", new JSONArray().put(new JSONObject().put("k", "vault").put("i", "a"))), vault); fails(() -> q.vault(vault, new int[1])); s.present(vault); yes(s.vault(vault, n).isEmpty() && n[0] == 1, "the known key was refused"); s.close();
      try (SQLiteDatabase r = SQLiteDatabase.openDatabase(new File(d, "mancave.db").getPath(), null, 0); android.database.Cursor c = r.rawQuery("SELECT data FROM items WHERE id='b'", null)) { yes(c.moveToFirst() && Arrays.equals(c.getBlob(0), junk), "the damaged one was changed"); }
    });
    check("a dated copy whose Vault has another key leaves the present Vault alone; one with the same key brings its Vault (MC-096)", () -> {
      File d = dir("v2"); Store s = new Store(d, key); byte[] old = Crypto.random(32); String z = "{\"t\":\"ZZ Test\",\"l\":[]}"; int[] n = new int[1];
      s.apply(put(row("need", "x", 0, need("before")), row("vault", "a", 0, z)), old); String unknown = s.copy("a").getName(); s.present(old); String before = s.copy("b").getName();
      s.replaceAll(put(row("need", "x", 0, need("after")), row("vault", "n1", 0, z), row("vault", "n2", 1, z)).put("vault", true), vault); s.present(vault); String now = s.copy("c").getName();
      for (String c : new String[] {before, unknown}) { yes(s.restoreCopy(c), "not said"); yes(s.load(false, null).get(0).data.contains("before") && s.vault(vault, n).size() == 2 && n[0] == 0, "the Vault no longer opens"); }
      s.apply(new JSONObject().put("del", new JSONArray().put(new JSONObject().put("k", "vault").put("i", "n1"))), vault); yes(!s.restoreCopy(now) && s.vault(vault, n).size() == 2 && s.load(false, null).get(0).data.contains("after"), "a removed Vault thing did not come back"); s.close();
      s = new Store(d, key); yes(s.vault(vault, n).size() == 2, "after reopening"); s.close();
    });
    check("a swapped or altered row is noticed", () -> {
      byte[] c = Crypto.seal(key, "hello".getBytes(), "need|a"); yes(new String(Crypto.open(key, c, "need|a")).equals("hello"), "open");
      fails(() -> Crypto.open(key, c, "need|b")); byte[] x = c.clone(); x[x.length - 1] ^= 1; fails(() -> Crypto.open(key, x, "need|a")); fails(() -> Crypto.open(vault, c, "need|a"));
    });
    check("a damaged file is put aside and repaired from a copy", () -> {
      File d = dir("f"); Store s = new Store(d, key); s.apply(put(row("need", "x1", 0, need("kept"))), null); s.copy("daily"); s.close();
      try (RandomAccessFile r = new RandomAccessFile(new File(d, "mancave.db"), "rw")) { r.write(Crypto.random((int) r.length())); }
      s = new Store(d, key); yes(s.load(false, null).size() == 1 && !s.notice.isEmpty(), "not repaired"); s.close();
      yes(d.listFiles((p, n) -> n.startsWith("damaged-")).length > 0, "damaged file was lost");
    });
    check("a wrong key never empties or overwrites the file", () -> {
      File d = dir("g"); Store s = new Store(d, key); s.apply(put(row("need", "x1", 0, need("kept"))), null); s.close();
      fails(() -> new Store(d, vault).close());
      s = new Store(d, key); yes(s.load(false, null).size() == 1, "lost"); s.close();
    });
    check("a file from a newer version is left alone", () -> {
      File d = dir("h"); Store s = new Store(d, key); s.close();
      SQLiteDatabase q = SQLiteDatabase.openDatabase(new File(d, "mancave.db").getPath(), null, 0); q.setVersion(99); q.close();
      fails(() -> new Store(d, key).close()); yes(new File(d, "mancave.db").exists(), "gone");
    });
    check("going back to a dated copy, and back again", () -> {
      Store s = new Store(dir("i"), key); s.apply(put(row("need", "x1", 0, need("old"))), null); String was = s.copy("daily").getName(); s.apply(put(row("need", "x1", 0, need("new"))), null);
      s.restoreCopy(was); yes(s.load(false, null).get(0).data.contains("old"), "old"); String b = null; for (File f : s.copyFiles()) if (f.getName().contains("before-restore")) b = f.getName();
      s.restoreCopy(b); yes(s.load(false, null).get(0).data.contains("new"), "new"); fails(() -> s.restoreCopy("mancave.db")); s.close();
    });
    check("daily care keeps ten copies and drops only long unused pictures", () -> {
      Store s = new Store(dir("j"), key); s.savePic("used", new byte[9]); s.savePic("s-small", new byte[9]); s.apply(put(row("wear", "c", 0, "{\"k\":\"Tops\",\"s\":\"s-small\"}")), null); s.savePic("loose", new byte[9]); s.savePic("fresh", new byte[9]); s.apply(put(row("want", "w", 0, "{\"t\":\"a\",\"got\":0,\"pic\":\"used\"}")), null);
      for (int n = 0; n < 14; n++) Files.write(new File(s.copies, "2020010" + (n % 10) + "-00000" + (n / 10) + "-daily.db").toPath(), new byte[1]);
      s.setMeta("loose", "{\"loose\":1000,\"s-small\":1000}"); s.daily(); yes(s.readPic("s-small").length == 9 && !s.usedPics().contains("s-small"), "the small copy"); yes(s.copyFiles().size() == Store.KEEP_COPIES, "copies " + s.copyFiles().size());
      yes(s.readPic("used").length == 9 && s.readPic("fresh").length == 9 && !new File(s.pics, "loose").exists(), "pictures"); s.close();
    });
    check("earlier versions of a note: kept, thinned, hidden from the page, gone with the note", () -> {
      File d = dir("r"); Store s = new Store(d, key); String id = "11111111-2222-3333-4444-555555555555", other = "11111111-2222-3333-4444-666666666666"; s.savePic("oldpic", new byte[9]);
      s.apply(put(row("note", id, 0, "{\"t\":\"n\",\"l\":[]}"), row("note", other, 1, "{\"t\":\"o\",\"l\":[]}")), null);
      s.keepOld(other, "{\"t\":\"o0\",\"l\":[]}");
      for (int n = 0; n < 14; n++) { s.keepOld(id, "{\"t\":\"v" + n + "\",\"l\":[]" + (n == 13 ? ",\"pic\":\"oldpic\"" : "") + "}"); Thread.sleep(3); }
      s.keepOld(id, s.olds(id).get(0).data);
      List<Store.Row> v = s.olds(id); yes(v.size() >= 10 && v.size() <= 11, "count " + v.size()); yes(v.get(0).data.contains("v13") && v.get(9).data.contains("v4"), "order");
      yes(s.olds(other).size() == 1, "mixed up"); yes(s.page().size() == 2 && s.load(false, null).size() == 3 + v.size(), "page"); yes(s.usedPics().contains("oldpic"), "picture");
      yes(Store.json(s.page()).contains("\"c\":"), "date"); fails(() -> s.keepOld("../x", "{}"));
      ByteArrayOutputStream o = new ByteArrayOutputStream(); Backup.write(s, o, "good password".toCharArray(), null); Store b = new Store(dir("s"), key); b.replaceAll(Backup.read(new ByteArrayInputStream(o.toByteArray()), "good password".toCharArray(), b), null);
      yes(b.olds(id).size() == v.size() && b.readPic("oldpic").length == 9, "backup"); b.close();
      s.apply(new JSONObject().put("del", new JSONArray().put(new JSONObject().put("k", "note").put("i", id))), null); s.daily(); yes(s.olds(id).isEmpty() && s.olds(other).size() == 1, "not tidied"); s.close();
    });
    check("a find's cover, small copy and other pictures are kept, tidied when not used, and backed up", () -> {
      Store s = new Store(dir("ex1"), key); for (String p : new String[] {"c1", "q1", "h1", "h2", "left"}) s.savePic(p, new byte[9]);
      s.apply(put(row("place", "11111111-2222-3333-4444-888888888888", 0, "{\"id\":\"x\",\"sec\":\"eat\",\"t\":\"ZZ cafe\",\"r\":3.5,\"pic\":\"c1\",\"q\":\"q1\",\"ph\":[\"h1\",\"h2\"]}")), null);
      Store w = new Store(dir("raw"), key); w.savePic("cut1", new byte[9]); w.savePic("raw1", new byte[9]); w.savePic("raw2", new byte[9]);
      w.apply(put(row("want", "11111111-2222-3333-4444-777777777771", 0, "{\"t\":\"ZZ lamp\",\"pic\":\"cut1\",\"raw\":\"raw1\"}"), row("collect", "11111111-2222-3333-4444-777777777772", 0, "{\"t\":\"ZZ car\",\"pic\":\"cut1\",\"raw\":\"raw2\"}")), null);
      yes(w.usedPics().size() == 3 && w.usedPics().contains("raw1") && w.usedPics().contains("raw2"), "the photo as it was"); w.close();
      java.util.Set<String> u = s.usedPics(); yes(u.size() == 4 && u.contains("c1") && u.contains("q1") && u.contains("h1") && u.contains("h2"), "used " + u);
      s.setMeta("loose", "{\"q1\":1000,\"h2\":1000,\"left\":1000}"); s.daily(); yes(s.readPic("q1").length == 9 && s.readPic("h2").length == 9 && !new File(s.pics, "left").exists(), "tidied wrongly");
      ByteArrayOutputStream o = new ByteArrayOutputStream(); yes(Backup.write(s, o, "good password".toCharArray(), null) == 0, "missed"); Store b = new Store(dir("ex2"), key); b.replaceAll(Backup.read(new ByteArrayInputStream(o.toByteArray()), "good password".toCharArray(), b), null);
      yes(b.usedPics().equals(u) && b.readPic("c1").length == 9 && b.readPic("q1").length == 9 && b.readPic("h1").length == 9 && b.readPic("h2").length == 9, "backup"); b.close(); s.close();
    });
    check("photos in the lines of a note, and of how it was before, are kept and backed up", () -> {
      Store s = new Store(dir("v"), key); String id = "11111111-2222-3333-4444-777777777777"; for (String p : new String[] {"a1", "a2", "b1", "old1", "gone"}) s.savePic(p, new byte[9]);
      s.apply(put(row("note", id, 0, "{\"t\":\"n\",\"l\":[[\"i\",\"cap\",{\"p\":\"a1\",\"q\":\"a2\",\"r\":1.5}],[\"c\",\"x\",true],[\"p\",\"y\",false,[[0,1,\"b\"]]],[\"u\",\"https://example.com\",{\"t\":\"T\",\"p\":\"b1\"}]]}")), null);
      s.keepOld(id, "{\"t\":\"n\",\"l\":[[\"i\",\"\",{\"p\":\"old1\"}]]}"); java.util.Set<String> u = s.usedPics(); yes(u.size() == 4 && u.contains("a1") && u.contains("a2") && u.contains("b1") && u.contains("old1"), "used " + u);
      s.setMeta("loose", "{\"a1\":1000,\"old1\":1000,\"gone\":1000}"); s.daily(); yes(s.readPic("a1").length == 9 && s.readPic("old1").length == 9 && !new File(s.pics, "gone").exists(), "tidied wrongly");
      ByteArrayOutputStream o = new ByteArrayOutputStream(); yes(Backup.write(s, o, "good password".toCharArray(), null) == 0, "missed"); Store b = new Store(dir("w"), key); b.replaceAll(Backup.read(new ByteArrayInputStream(o.toByteArray()), "good password".toCharArray(), b), null);
      yes(b.readPic("a2").length == 9 && b.readPic("b1").length == 9 && b.readPic("old1").length == 9, "backup"); b.close(); s.close();
    });
    check("things saved by the last version open in this one, with a copy kept first", () -> {
      File d = dir("t"); Store s = new Store(d, key); s.apply(put(row("note", "n1", 0, "{\"t\":\"kept\",\"l\":[[\"p\",\"words\"]]}")), null); s.close();
      SQLiteDatabase q = SQLiteDatabase.openDatabase(new File(d, "mancave.db").getPath(), null, 0); q.setVersion(2); q.close();
      s = new Store(d, key); yes(s.page().size() == 1 && s.page().get(0).data.contains("words"), "lost"); boolean c = false; for (File f : s.copyFiles()) c |= f.getName().contains("before-update"); yes(c, "no copy"); s.close();
    });
    check("a note as long as a book is saved", () -> {
      Store s = new Store(dir("u"), key); StringBuilder b = new StringBuilder("{\"t\":\"long\",\"l\":["); for (int n = 0; n < 5000; n++) b.append(n > 0 ? "," : "").append("[\"p\",\"a line of forty letters or thereabouts\"]");
      s.apply(put(row("note", "n1", 0, b.append("]}").toString())), null); yes(s.page().get(0).data.length() > 200000, "cut"); s.close();
    });
    ByteArrayOutputStream file = new ByteArrayOutputStream(); byte[] big = Crypto.random(2600000);
    check("a backup opens on another phone with the password", () -> {
      Store s = new Store(dir("k"), key); s.savePic("p1", big);
      s.apply(put(row("want", "w", 0, "{\"t\":\"Bike\",\"got\":0,\"pic\":\"p1\"}"), row("vault", "v", 0, "{\"t\":\"Bank\",\"l\":[]}")).put("seeds", new JSONArray().put("want:Bike")), vault);
      Backup.write(s, file, "good password".toCharArray(), vault); s.close();
      byte[] k2 = Crypto.random(32), v2 = Crypto.random(32); Store n = new Store(dir("l"), k2);
      n.replaceAll(Backup.read(new ByteArrayInputStream(file.toByteArray()), "good password".toCharArray(), n), v2);
      yes(Arrays.equals(n.readPic("p1"), big) && n.load(true, v2).size() == 1 && n.load(false, null).size() == 1 && n.meta("seeds", "").contains("Bike"), "not the same"); n.close();
    });
    check("wrong password, cut, altered and foreign files are refused", () -> {
      byte[] f = file.toByteArray(); boolean w = false;
      try { Backup.read(new ByteArrayInputStream(f), "bad password".toCharArray(), null); } catch (Backup.WrongPassword e) { w = true; }
      yes(w, "wrong password");
      fails(() -> Backup.read(new ByteArrayInputStream(Arrays.copyOf(f, f.length / 2)), "good password".toCharArray(), null));
      byte[] x = f.clone(); x[f.length - 40] ^= 1; fails(() -> Backup.read(new ByteArrayInputStream(x), "good password".toCharArray(), null));
      fails(() -> Backup.read(new ByteArrayInputStream(Crypto.random(500)), "good password".toCharArray(), null));
      // cut exactly between two pieces, where every piece left is itself sound
      byte[] cut = Arrays.copyOf(f, 35 + 4 + (1 << 20) + 16); fails(() -> Backup.read(new ByteArrayInputStream(cut), "good password".toCharArray(), null));
    });
    check("a backup without the vault leaves the vault alone", () -> {
      Store s = new Store(dir("m"), key); s.apply(put(row("need", "n", 0, need("a")), row("vault", "v", 0, "{\"t\":\"B\",\"l\":[]}")), vault); ByteArrayOutputStream o = new ByteArrayOutputStream();
      Backup.write(s, o, "good password".toCharArray(), null); s.replaceAll(Backup.read(new ByteArrayInputStream(o.toByteArray()), "good password".toCharArray(), s), null);
      yes(s.count("vault") == 1 && s.count("need") == 1, "vault lost"); s.close();
    });
    // MC-033, MC-014, MC-060a: added 2026-12-29, compiled only. Not yet run on a phone.
    check("a dated copy this phone's key cannot open is refused, and everything is as it was (MC-033)", () -> {
      Store s = new Store(dir("x1"), key); s.apply(put(row("need", "x1", 0, need("mine"))), null);
      Store o = new Store(dir("x2"), vault); o.apply(put(row("need", "y1", 0, need("another key"))), null); File c = o.copy("daily"); o.close();
      String name = "20200101-000000-daily.db"; Files.copy(c.toPath(), new File(s.copies, name).toPath());
      fails(() -> s.restoreCopy(name));
      yes(s.load(false, null).size() == 1 && s.load(false, null).get(0).data.contains("mine"), "not as it was");
      s.apply(put(row("need", "x2", 1, need("saved afterwards"))), null); yes(s.count("need") == 2, "saving stopped"); s.close();
      Store again = new Store(new File(base, "x1"), key); yes(again.count("need") == 2, "after reopening"); again.close();
    });
    check("a store that cannot be opened is moved aside whole, and a backup restores into a fresh one (MC-014, MC-060)", () -> {
      File d = dir("y1"); Store s = new Store(d, key); s.apply(put(row("need", "x1", 0, need("old phone state"))), null); s.savePic("oldpic", new byte[9]); s.close();
      Files.write(new File(d, "app.key").toPath(), new byte[60]);
      File was = Store.aside(d);
      yes(d.isDirectory() && d.list().length == 0, "the new folder is not empty"); yes(new File(was, "mancave.db").exists() && new File(new File(was, "pics"), "oldpic").exists() && new File(was, "app.key").length() == 60, "the old files were not kept whole");
      byte[] k2 = Crypto.random(32), v2 = Crypto.random(32); Store n = new Store(d, k2);
      n.replaceAll(Backup.read(new ByteArrayInputStream(file.toByteArray()), "good password".toCharArray(), n), v2);
      yes(Arrays.equals(n.readPic("p1"), big) && n.load(true, v2).size() == 1 && n.load(false, null).size() == 1, "not restored"); n.close();
      Store old = new Store(was, key); yes(old.load(false, null).get(0).data.contains("old phone state") && old.readPic("oldpic").length == 9, "the old store no longer opens with its key"); old.close();
    });
    check("a fresh start that fails puts the old folder back in its place (MC-014)", () -> {
      File d = dir("z1"); Store s = new Store(d, key); s.apply(put(row("need", "x1", 0, need("kept"))), null); s.close();
      File was = Store.aside(d); Files.write(new File(d, "half").toPath(), new byte[3]); Store.back(d, was);
      yes(!was.exists() && !new File(d, "half").exists(), "not put back"); s = new Store(d, key); yes(s.load(false, null).get(0).data.contains("kept"), "lost"); s.close();
      File[] put = base.listFiles((p, x) -> x.startsWith("z1-failed-")); yes(put != null && put.length == 1 && new File(put[0], "half").exists(), "what was begun was deleted instead of put aside");
    });
    check("the phone's hardware key works and stays the same", () -> { File d = dir("n"); byte[] a = Crypto.appKey(d); yes(a.length == 32 && Arrays.equals(a, Crypto.appKey(d)), "differs"); });
    check("the vault's hardware key does nothing without a fingerprint", () -> { File f = new File(dir("o"), "vault.key"); fails(() -> Crypto.dataKey(Crypto.keyCipher("mancave.test.vault", f, true), f)); yes(!f.exists(), "file made"); });
    check("a lost vault key is noticed, and a restore can start a new one", () -> {
      File d = dir("q"), f = new File(d, "vault.key"); Files.write(f.toPath(), Crypto.random(60)); String n = "mancave.test.lost";
      boolean lost = false; try { Crypto.keyCipher(n, f, true); } catch (android.security.keystore.KeyPermanentlyInvalidatedException e) { lost = true; }
      yes(lost, "not noticed"); Crypto.replaceLostKey(n, f); Crypto.keyCipher(n, f, true);
      yes(!f.exists() && d.listFiles().length == 1, "old file not kept"); Crypto.replaceLostKey(n, f);
    });
    // The Vault's second way in (Dial): added 2026-12-29. Made-up numbers, keys of its own, few rounds except in the timed one.
    check("dial numbers: only the exact three open it, and nothing readable is kept", () -> {
      File d = dir("n1"); Sham c = new Sham(); Dial l = dial(d, c); int[] n = {12, 34, 56}; yes(l.open(n).why.equals("none") && l.left() == 0, "before any were set");
      l.make(n, vault); yes(Arrays.equals(l.open(n).key, vault), "does not open");
      for (int i = 0; i < 3; i++) for (int by : new int[] {-1, 1}) { int[] x = n.clone(); x[i] += by; Dial.Answer a = l.open(x); yes(a.key == null && a.why.equals("wrong"), "a neighbour opened it"); yes(l.open(n).key != null, "the right ones after a wrong one"); }
      yes(l.open(new int[] {34, 12, 56}).key == null, "another order opened it"); l.cleared();
      yes(d.list().length == 2, "files " + Arrays.toString(d.list()));
      for (File f : d.listFiles()) { byte[] b = Files.readAllBytes(f.toPath()); yes(!holds(b, vault) && !holds(b, new byte[] {12, 34, 56}) && !holds(b, "123456".getBytes()), "readable in " + f.getName()); }
    });
    check("dial numbers: what cannot be dialled is refused and leaves the old ones", () -> {
      File d = dir("n2"); Dial l = dial(d, new Sham()); int[] n = {12, 34, 56}; l.make(n, vault);
      for (int[] x : new int[][] {{0, 1, 2}, {5, 5, 6}, {5, 6, 6}, {5, 6}, {5, 6, 100}, {-1, 6, 7}}) fails(() -> l.make(x, vault)); fails(() -> l.make(new int[] {1, 2, 3}, null)); fails(() -> l.make(new int[] {1, 2, 3}, new byte[5]));
      yes(Dial.dialable(new int[] {5, 0, 5}) && l.open(n).key != null, "the old ones");
    });
    check("dial numbers: four free tries, then growing waits that a restart or the clock cannot shorten", () -> {
      File d = dir("n3"); Sham c = new Sham(); Dial l = dial(d, c); int[] n = {12, 34, 56}, x = {1, 2, 3}; l.make(n, vault); long s = 1000, m = 60 * s; long[] want = {0, 0, 0, 0, 30 * s, m, 5 * m, 15 * m, 60 * m, 60 * m, 60 * m};
      for (int k = 0; k < want.length; k++) {
        Dial.Answer a = l.open(x); yes(a.why.equals("wrong") && a.wait == want[k] && a.last == (k == 3), "try " + (k + 1) + " " + a.why + " " + a.wait); if (want[k] == 0) continue;
        a = l.open(n); yes(a.key == null && a.why.equals("wait") && a.wait == want[k], "the right ones got in during a wait"); c.up += want[k] - 1; yes(dial(d, c).left() == 1, "after closing the app"); c.up += 1; yes(l.left() == 0, "never ends");
      }
      l.open(x); c.up += 50 * m; c.boot++; c.up = 2 * m; yes(l.left() == 58 * m, "a restart " + l.left()); c.up = 50 * m; yes(l.left() == 10 * m, "since the restart"); c.boot++; c.up = 0; yes(l.left() == 60 * m, "a second restart"); c.up = 60 * m; yes(l.open(n).key != null && l.left() == 0, "after the wait");
      for (int k = 0; k < 4; k++) yes(l.open(x).wait == 0, "it did not start again"); yes(l.open(x).wait > 0, "fifth"); l.cleared(); yes(l.left() == 0, "the fingerprint did not clear it");
    });
    check("dial numbers: a try is counted before it is made, and a lost or damaged count is never a fresh start", () -> {
      File d = dir("n4"); Sham c = new Sham(); Dial l = dial(d, c); int[] n = {12, 34, 56}; l.make(n, vault); c.up = 5000;
      yes(l.tries.delete() && l.left() > 59 * 60000L && l.open(n).why.equals("wait"), "a deleted count"); Files.write(l.tries.toPath(), Crypto.random(24)); yes(l.left() > 59 * 60000L, "a damaged count"); l.cleared(); yes(l.open(n).key != null, "not cleared");
      yes(l.tries.delete() && new File(l.tries.getPath() + ".new").mkdir(), "setup"); c.up = 61 * 60000L; Dial.Answer a = l.open(n); yes(a.key == null && a.why.equals("fault"), "it was tried without being counted"); yes(new File(l.tries.getPath() + ".new").delete(), "setup"); yes(l.open(n).key != null, "afterwards");
    });
    check("dial numbers: a broken box or a lost hardware key is not his mistake, and nothing is made anew or deleted", () -> {
      File d = dir("n5"); Dial l = dial(d, new Sham()); int[] n = {12, 34, 56}; l.make(n, vault); byte[] f = Files.readAllBytes(l.box.toPath());
      Files.write(l.box.toPath(), Arrays.copyOf(f, 60)); for (int k = 0; k < 6; k++) yes(l.open(n).why.equals("fault"), "cut"); yes(l.left() == 0, "counted");
      for (int k = 0; k < f.length; k += 7) { byte[] x = f.clone(); x[k] ^= 1; Files.write(l.box.toPath(), x); yes(l.open(n).key == null, "altered at " + k); l.cleared(); }
      Files.write(l.box.toPath(), f); Crypto.drop(NUMBERS); for (int k = 0; k < 6; k++) yes(l.open(n).why.equals("fault"), "no key"); yes(l.left() == 0 && !Crypto.has(NUMBERS) && Arrays.equals(Files.readAllBytes(l.box.toPath()), f), "made anew or changed");
      l.make(n, vault); yes(l.open(n).key != null && d.listFiles((p, x) -> x.startsWith("vault.numbers.old-")).length == 1, "setting them again");
    });
    check("dial numbers: change, Undo, and a box for another Vault key is put aside", () -> {
      File d = dir("n6"); Dial l = dial(d, new Sham()); int[] n = {12, 34, 56}, o = {65, 43, 21}; l.make(n, vault); yes(!l.undo(), "undo of the first"); l.make(o, vault); yes(l.open(o).key != null && l.open(n).key == null, "changed");
      yes(l.undo() && l.open(n).key != null && l.open(o).key == null && !l.undo(), "undo"); l.make(o, vault); l.closed(); yes(!l.undo(), "undo after the Vault closed");
      l.settle(vault); yes(l.on() && l.fits(Store.keyId(vault)) && !l.fits(Store.keyId(key)), "a good box was put aside, or is taken for another"); l.settle(key); yes(!l.on() && d.listFiles((p, x) -> x.startsWith("vault.numbers.old-")).length == 1, "not put aside, or deleted");
    });
    check("dial numbers: made while a write fails, the fingerprint's file and the old numbers stay as they were", () -> {
      File d = dir("n7"), v = new File(d, "vault.key"); byte[] first = Crypto.random(60); Files.write(v.toPath(), first); Dial l = dial(d, new Sham()); int[] n = {12, 34, 56}, o = {65, 43, 21};
      for (File at : new File[] {l.tries, l.box}) { File block = new File(at.getPath() + ".new"); yes(block.mkdir(), "setup"); fails(() -> l.make(n, vault)); yes(!l.on(), "half made"); yes(block.delete(), "setup"); }
      l.make(n, vault); File block = new File(l.box.getPath() + ".new"); yes(block.mkdir(), "setup"); fails(() -> l.make(o, vault)); yes(block.delete() && l.open(n).key != null, "the old ones");
      yes(Arrays.equals(Files.readAllBytes(v.toPath()), first), "vault.key was touched");
    });
    check("dial numbers: a backup holds none of it", () -> {
      File d = dir("n8"); Store s = new Store(d, key); s.apply(put(row("need", "a", 0, need("a")), row("vault", "v", 0, "{\"t\":\"ZZ Test Bank\",\"l\":[]}")), vault); Dial l = dial(d, new Sham()); l.make(new int[] {12, 34, 56}, vault); ByteArrayOutputStream o = new ByteArrayOutputStream(); Backup.write(s, o, "good password".toCharArray(), vault);
      Store b = new Store(dir("n9"), key); JSONObject all = Backup.read(new ByteArrayInputStream(o.toByteArray()), "good password".toCharArray(), b); yes(!all.toString().contains("numbers") && !all.toString().contains("tries") && all.getJSONArray("put").length() == 2, "in the backup"); yes(!new File(base, "n9/vault.numbers").exists(), "came along"); b.close(); s.close();
    });
    // The whole list, 2026-12-29: compiled on the PC; a phone has to run them.
    check("dial numbers: a box made with more work opens, is made again with less, and Undo never offers the old one (MC-104)", () -> {
      File d = dir("r1"); Sham c = new Sham(); int[] n = {12, 34, 56}; Dial was = new Dial(new File(d, "vault.numbers"), new File(d, "vault.tries"), NUMBERS, 3000, c), l = dial(d, c); was.make(n, vault); byte[] old = Files.readAllBytes(l.box.toPath());
      yes(l.stale() && !was.stale() && Arrays.equals(l.open(n).key, vault), "the older box does not open"); yes(!l.renew(n, key) && Arrays.equals(old, Files.readAllBytes(l.box.toPath())), "made for another key");
      File block = new File(l.box.getPath() + ".new"); yes(block.mkdir(), "setup"); fails(() -> l.renew(n, vault)); yes(block.delete() && Arrays.equals(old, Files.readAllBytes(l.box.toPath())) && l.open(n).key != null, "the old box did not stay");
      yes(l.renew(n, vault) && !l.stale() && !l.renew(n, vault), "not made again"); yes(Arrays.equals(l.open(n).key, vault) && l.open(new int[] {12, 34, 57}).key == null, "the new box"); yes(!l.undo(), "Undo offers the old box");
    });
    check("one thing that cannot be read: the rest opens, it stays on the disk through later saves, a backup says so, no picture is tidied away", () -> {
      File d = dir("r2"); Store s = new Store(d, key); s.savePic("p1", new byte[9]); s.apply(put(row("need", "a", 0, need("one")), row("need", "b", 1, need("two")), row("want", "w", 0, "{\"t\":\"ZZ\",\"got\":0,\"pic\":\"p1\"}")), null); s.close(); byte[] junk = Crypto.random(80);
      try (SQLiteDatabase q = SQLiteDatabase.openDatabase(new File(d, "mancave.db").getPath(), null, 0)) { q.execSQL("UPDATE items SET data=? WHERE id IN ('b','w')", new Object[] {junk}); }
      s = new Store(d, key); java.util.Set<String> no = new java.util.HashSet<>(); yes(s.page(no).size() == 1 && no.size() == 2 && no.contains("want|w") && s.notice.isEmpty(), "readable");
      s.apply(put(row("need", "a", 0, need("changed"))), null); s.setMeta("loose", "{\"p1\":1000}"); s.daily(); yes(s.count("need") == 2 && s.count("want") == 1, "a save took it away"); yes(s.readPic("p1").length == 9, "its picture was tidied away");
      ByteArrayOutputStream o = new ByteArrayOutputStream(); int[] m = new int[2]; Backup.write(s, o, "good password".toCharArray(), null, m); yes(m[1] == 2 && Backup.read(new ByteArrayInputStream(o.toByteArray()), "good password".toCharArray(), null).getJSONArray("put").length() == 1, "backup " + m[1]); s.close();
      try (SQLiteDatabase r = SQLiteDatabase.openDatabase(new File(d, "mancave.db").getPath(), null, 0); android.database.Cursor c = r.rawQuery("SELECT data FROM items WHERE id='b'", null)) { yes(c.moveToFirst() && Arrays.equals(c.getBlob(0), junk), "it was changed"); }
      try (SQLiteDatabase q = SQLiteDatabase.openDatabase(new File(d, "mancave.db").getPath(), null, 0)) { q.execSQL("UPDATE items SET data=?", new Object[] {junk}); }
      s = new Store(d, key); yes(s.page().isEmpty() && s.count("need") == 2, "all unreadable with the known key"); s.close(); fails(() -> new Store(d, vault).close());
    });
    check("saved things that do not open at all: one of the phone's copies takes their place, and what was there is put aside", () -> {
      File d = dir("r3"); Store s = new Store(d, key); s.apply(put(row("need", "a", 0, need("kept"))), null); String name = s.copy("daily").getName(); s.close(); File db = new File(d, "mancave.db");
      try (SQLiteDatabase q = SQLiteDatabase.openDatabase(db.getPath(), null, 0)) { q.setVersion(99); } fails(() -> new Store(d, key).close()); yes(Store.copyList(d).toString().contains(name), "not listed");
      byte[] was = Files.readAllBytes(db.toPath()); fails(() -> Store.fromCopy(d, vault, name).close()); yes(Arrays.equals(was, Files.readAllBytes(db.toPath())) && d.listFiles((p, x) -> x.startsWith("unopened-")).length == 0, "with another key it was not put back"); fails(() -> Store.fromCopy(d, key, "mancave.db").close());
      s = Store.fromCopy(d, key, name); yes(s.page().get(0).data.contains("kept"), "not the copy"); s.apply(put(row("need", "b", 1, need("later"))), null); s.close(); yes(d.listFiles((p, x) -> x.startsWith("unopened-") && x.endsWith(".db")).length == 1, "the old file was not kept"); s = new Store(d, key); yes(s.count("need") == 2, "after reopening"); s.close();
    });
    check("a new build keeps a copy of everything before its first change, once, and three of those are kept", () -> {
      File d = dir("r4"); Store s = new Store(d, key); s.build("1"); s.apply(put(row("need", "a", 0, need("one"))), null); yes(s.copyFiles().isEmpty(), "a copy of nothing"); s.close();
      for (int n = 2; n < 7; n++) { s = new Store(d, key); s.build("" + n); yes(s.copyFiles().size() == n - 2, "at the start"); s.apply(put(row("need", "a", 0, need("build " + n))), null); s.apply(put(row("need", "b", 1, need("again"))), null); yes(s.copyFiles().size() == n - 1, "copies " + s.copyFiles().size()); s.close(); Thread.sleep(1100); }
      s = new Store(d, key); s.build("6"); s.apply(put(row("need", "a", 0, need("same build"))), null); yes(s.copyFiles().size() == 5, "the same build"); String last = s.copyFiles().get(0).getName(); s.setMeta("daily", "0"); s.daily(); int kept = 0; for (File f : s.copyFiles()) if (f.getName().contains("before-update")) kept++; yes(kept == 3, "kept " + kept);
      s.restoreCopy(last); yes(s.load(false, null).get(0).data.contains("build 5"), "not as the build before left it"); s.close();
    });
    check("a restore given up takes back only the pictures it brought", () -> {
      Store s = new Store(dir("r5"), key); s.savePic("mine", new byte[9]); java.util.Set<String> came = new java.util.HashSet<>(); s.came = came; s.savePic("mine", new byte[9]); s.savePic("theirs", new byte[9]); s.came = null; s.savePic("later", new byte[9]); s.drop(came);
      yes(s.readPic("mine").length == 9 && s.readPic("later").length == 9 && !new File(s.pics, "theirs").exists(), "pictures"); s.close();
    });
    check("a backup over an older file: it takes its place, and when that fails the older file comes back", () -> {
      android.content.ContentResolver r = getTargetContext().getContentResolver(); File d = dir("r6"), f = new File(d, "made"), at = TestDoc.file(getTargetContext()); byte[] mine = Crypto.random(90000), old = Crypto.random(120000); Files.write(f.toPath(), mine);
      try {
        TestDoc.how = ""; Files.write(at.toPath(), new byte[0]); yes(Backup.filled(r, TestDoc.AT) == 0, "empty"); yes(Backup.place(r, f, TestDoc.AT).isEmpty() && Arrays.equals(mine, Files.readAllBytes(at.toPath())), "new");
        Files.write(at.toPath(), old); yes(Backup.filled(r, TestDoc.AT) == 1 && Backup.place(r, f, TestDoc.AT).isEmpty() && Arrays.equals(mine, Files.readAllBytes(at.toPath())), "over"); Files.write(at.toPath(), old); TestDoc.how = "cutonce"; yes(Backup.place(r, f, TestDoc.AT).isEmpty() && Arrays.equals(mine, Files.readAllBytes(at.toPath())), "tried again");
        TestDoc.how = "cuttwice"; Files.write(at.toPath(), old); yes(Backup.place(r, f, TestDoc.AT).equals("back") && Arrays.equals(old, Files.readAllBytes(at.toPath())), "the older file did not come back");
        TestDoc.how = "offline"; fails(() -> Backup.place(r, f, TestDoc.AT)); yes(Arrays.equals(old, Files.readAllBytes(at.toPath())), "touched"); TestDoc.how = ""; yes(d.list().length == 1, "left behind");
      } finally { TestDoc.how = ""; at.delete(); }
    });
    check("a backup cut short while it went over an older file is finished at the next start (MC-116)", () -> {
      android.content.ContentResolver r = getTargetContext().getContentResolver(); File d = dir("r7"), f = new File(d, "made"), old = new File(d, "made.old"), note = new File(d, "made.at"), at = TestDoc.file(getTargetContext()); byte[] mine = Crypto.random(90000), was = Crypto.random(120000), half = Arrays.copyOf(mine, 40000), other = Crypto.random(5000);
      byte[] mixed = was.clone(); System.arraycopy(mine, 0, mixed, 0, 40000); byte[] turning = Arrays.copyOf(was, 30000); long[] t = new long[1];
      Check cut = () -> { TestDoc.how = ""; Files.write(f.toPath(), mine); Files.write(old.toPath(), was); Backup.note(note, TestDoc.AT, Backup.sum(new ByteArrayInputStream(mine)), Backup.sum(new ByteArrayInputStream(was)), false); };
      try {
        for (byte[] there : new byte[][] {new byte[0], half, mixed, turning}) { cut.run(); Files.write(at.toPath(), there); String how = Backup.mend(r, d, t); yes(how.equals("back") && Arrays.equals(was, Files.readAllBytes(at.toPath())) && !old.exists() && !note.exists(), "half of " + there.length + ": " + how); Backup.tidy(d, () -> false); yes(d.list().length == 0, "left behind"); }
        yes(t[0] == 0, "said to have landed"); cut.run(); Files.write(at.toPath(), mine); yes(Backup.mend(r, d, t).equals("whole") && t[0] > 0 && Arrays.equals(mine, Files.readAllBytes(at.toPath())) && !old.exists(), "the new one had landed whole");
        cut.run(); Files.write(at.toPath(), was); yes(Backup.mend(r, d, t).equals("same") && Arrays.equals(was, Files.readAllBytes(at.toPath())) && !old.exists(), "not begun yet");
        cut.run(); Files.write(at.toPath(), other); yes(Backup.mend(r, d, t).equals("kept") && Arrays.equals(other, Files.readAllBytes(at.toPath())), "something newer was written over"); Backup.tidy(d, () -> false); yes(Arrays.equals(was, Files.readAllBytes(old.toPath())) && note.exists() && f.exists(), "the kept one was tidied away");
        TestDoc.how = "offline"; fails(() -> Backup.saveKept(r, d, TestDoc.AT)); yes(old.exists() && note.exists(), "gone although it was not saved"); TestDoc.how = ""; Files.write(at.toPath(), new byte[0]); yes(Backup.saveKept(r, d, TestDoc.AT).isEmpty() && Arrays.equals(was, Files.readAllBytes(at.toPath())) && !old.exists() && !note.exists(), "saved elsewhere");
        cut.run(); Files.write(at.toPath(), half); for (String no : new String[] {"offline", "denied"}) { TestDoc.how = no; yes(Backup.mend(r, d, t).equals("kept") && old.exists() && note.exists(), no); } TestDoc.how = ""; yes(Backup.mend(r, d, t).equals("back") && Arrays.equals(was, Files.readAllBytes(at.toPath())), "the next start");
        Files.write(f.toPath(), mine); Files.write(at.toPath(), was); TestDoc.how = "cut"; yes(Backup.place(r, f, TestDoc.AT).equals("kept") && Backup.waits(f) && Arrays.equals(was, Files.readAllBytes(old.toPath())), "a place that never works"); TestDoc.how = ""; yes(Backup.mend(r, d, t).equals("back") && Arrays.equals(was, Files.readAllBytes(at.toPath())), "put back afterwards");
        Files.write(old.toPath(), was); Files.write(f.toPath(), mine); Backup.tidy(d, () -> true); yes(d.list().length == 2, "tidied while one is being made"); Backup.tidy(d, () -> false); yes(d.list().length == 0, "nothing was written over yet, so nothing waits");
      } finally { TestDoc.how = ""; at.delete(); }
    });
    check("dial numbers: how long one opening takes", () -> {
      Dial l = new Dial(new File(dir("n10"), "vault.numbers"), new File(base, "n10/vault.tries"), NUMBERS, Dial.ROUNDS, new Sham()); int[] n = {12, 34, 56}; l.make(n, vault); long t = System.nanoTime(); yes(l.open(n).key != null, "does not open"); long ms = (System.nanoTime() - t) / 1000000;
      android.security.keystore.KeyInfo i = (android.security.keystore.KeyInfo) javax.crypto.SecretKeyFactory.getInstance("HmacSHA256", "AndroidKeyStore").getKeySpec(Crypto.numbersKey(NUMBERS, false), android.security.keystore.KeyInfo.class);
      out.append("      one opening ").append(ms).append(" ms, key hardware level ").append(i.getSecurityLevel()).append(" (2 strongest chip, 1 ordinary secure part, 0 none)\n"); yes(i.getSecurityLevel() != 0, "the key is not in hardware"); yes(ms < 1500, "slow");
      Crypto.drop(NUMBERS);
    });
    check("2000 things: open and save stay quick", () -> {
      File d = dir("p"); Store s = new Store(d, key); JSONArray a = new JSONArray(); for (int n = 0; n < 2000; n++) a.put(row("need", "n" + n, n, need("thing number " + n)));
      long t = System.nanoTime(); s.apply(new JSONObject().put("put", a), null); long w = (System.nanoTime() - t) / 1000000; s.close();
      t = System.nanoTime(); s = new Store(d, key); s.load(false, null); long r = (System.nanoTime() - t) / 1000000;
      t = System.nanoTime(); s.apply(put(row("need", "n5", 5, need("changed"))), null); long one = (System.nanoTime() - t) / 1000000; s.close();
      out.append("      save all ").append(w).append(" ms, open ").append(r).append(" ms, one change ").append(one).append(" ms\n"); yes(r < 1500 && one < 100, "slow");
    });

    check("new versions: only a proper version file counts, and only the exact file is taken", () -> {
      String h = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"; Update.Found f = Update.read("5000 1.2 " + h + " 3\r\nMade-up news");
      yes(f != null && f.code == 5000 && f.name.equals("1.2") && f.what.equals("Made-up news"), "not read");
      yes(Update.whole("abc".getBytes(), f) && !Update.whole("abd".getBytes(), f) && !Update.whole("ab".getBytes(), f), "fingerprint");
      for (String s : new String[] {null, "", "<html>", "5000 1.2 " + h, "0 1.2 " + h + " 3", "5000 v1 " + h + " 3", "5000 1.2/3 " + h + " 3", "5000 1.2 " + h + " 999999999"}) yes(Update.read(s) == null, "took " + s);
      long d = 86400000L; yes(Update.due(0, 0, 9 * d) && !Update.due(9 * d - 5000, 0, 9 * d) && !Update.due(0, 9 * d - 5000, 9 * d) && Update.due(20 * d, 20 * d, 9 * d), "when to look");
      String w = "# 1.4\r\nFour\nmore\n\n# 1.3\nThree\n\n# 1.2\nTwo\n";
      yes(Update.since(w, "1.2").equals("1.4\nFour\nmore\n\n1.3\nThree"), "skipped versions: " + Update.since(w, "1.2")); yes(Update.since(w, "").equals("1.4\nFour\nmore"), "only the newest"); yes(Update.since(w, "1.4").isEmpty() && Update.since("", "1.2").isEmpty(), "nothing new");
    });
    check("reminders: only for dates where one is switched on", () -> {
      Store s = new Store(dir("r"), key);
      String p = "{\"t\":\"Asha\",\"b\":\"1995-03-04T18:30:00.000Z\",\"rb\":\"1\",\"d\":{\"up\":[[\"Call back\",\"p\"],[\"Anniversary\",\"2020-06-09T18:30:00.000Z\"],[\"Trip\",\"2027-01-19T18:30:00.000Z\",\"once\",\"7\"],[\"Name day\",\"2021-02-28T18:30:00.000Z\",\"\",\"0\"],[\"Odd\",\"2021-02-28T18:30:00.000Z\",\"\",\"3\"]],\"gifts\":[],\"notes\":[],\"more\":[]}}";
      s.apply(put(row("person", "p1", 0, p), row("person", "p2", 1, "{\"t\":\"Ravi\",\"b\":\"1990-01-01T18:30:00.000Z\",\"d\":{\"up\":[]}}"), row("person", "p3", 2, "{\"t\":\"No dates\"}")), null);
      List<Remind.One> l = Remind.read(s.kind("person"), IST); yes(l.size() == 3, "found " + l.size());
      Remind.One b = l.get(0), t = l.get(1), n = l.get(2);
      yes(b.what.isEmpty() && b.name.equals("Asha") && b.person.equals("p1") && b.m == 3 && b.d == 5 && b.lead == 1 && !b.once, "birthday");
      yes(t.what.equals("Trip") && t.once && t.y == 2027 && t.m == 1 && t.d == 20 && t.lead == 7, "once date");
      yes(n.what.equals("Name day") && !n.once && n.m == 3 && n.d == 1 && n.lead == 0, "yearly date");
      fails(() -> s.kind("vault")); s.close();
    });
    check("reminders: the right morning, every year or once", () -> {
      Remind.One b = rem(1995, 3, 5, 1, false, "");
      yes(Remind.fire(b, at(2026, 3, 3, 12, 0), IST) == at(2026, 3, 4, 9, 0), "day before"); yes(Remind.fire(b, at(2026, 3, 4, 9, 0), IST) == at(2027, 3, 4, 9, 0), "next year");
      yes(Remind.fire(rem(2000, 1, 3, 7, false, ""), at(2026, 12, 1, 0, 0), IST) == at(2026, 12, 27, 9, 0), "a week before, across the new year");
      Remind.One t = rem(2027, 1, 20, 7, true, "Trip");
      yes(Remind.fire(t, at(2026, 12, 1, 0, 0), IST) == at(2027, 1, 13, 9, 0), "once"); yes(Remind.fire(t, at(2027, 1, 13, 9, 0), IST) == Long.MAX_VALUE, "once comes back");
      Remind.One leap = rem(2000, 2, 29, 0, false, "");
      yes(Remind.fire(leap, at(2027, 1, 1, 0, 0), IST) == at(2027, 3, 1, 9, 0) && Remind.fire(leap, at(2028, 1, 1, 0, 0), IST) == at(2028, 2, 29, 9, 0), "29 February");
    });
    check("reminders: shown once, not for a date just switched on, not after its day", () -> {
      Remind.One b = rem(1995, 3, 5, 1, false, ""); b.from = at(2026, 1, 1, 0, 0); List<Remind.One> l = Arrays.asList(b);
      Remind.Plan a = Remind.plan(l, at(2026, 3, 3, 12, 0), at(2026, 3, 4, 9, 2), IST);
      yes(a.show.size() == 1 && a.left.get(0) == 1 && a.next == at(2027, 3, 4, 9, 0), "due");
      yes(Remind.plan(l, at(2026, 3, 4, 9, 2), at(2026, 3, 4, 10, 0), IST).show.isEmpty(), "shown twice");
      yes(Remind.plan(l, at(2026, 3, 3, 12, 0), at(2026, 3, 4, 8, 59), IST).show.isEmpty() && Remind.plan(l, at(2026, 3, 3, 12, 0), at(2026, 3, 4, 8, 59), IST).next == at(2026, 3, 4, 9, 0), "too early");
      b.from = at(2026, 3, 4, 9, 30); yes(Remind.plan(l, at(2026, 3, 3, 12, 0), at(2026, 3, 4, 10, 0), IST).show.isEmpty(), "shown right after switching on");
      Remind.One w = rem(1995, 3, 5, 7, false, ""); w.from = at(2026, 1, 1, 0, 0); l = Arrays.asList(w); // the phone was off for days
      Remind.Plan late = Remind.plan(l, at(2026, 2, 20, 0, 0), at(2026, 3, 3, 8, 0), IST); yes(late.show.size() == 1 && late.left.get(0) == 2, "late but still ahead");
      Remind.Plan gone = Remind.plan(l, at(2026, 2, 20, 0, 0), at(2026, 3, 7, 8, 0), IST); yes(gone.show.isEmpty() && gone.next == at(2027, 2, 26, 9, 0), "after the day");
      yes(Remind.words(b, 1)[0].equals("Asha\u2019s birthday") && Remind.words(b, 1)[1].equals("Tomorrow") && Remind.words(b, 0)[1].equals("Today") && Remind.words(w, 7)[1].equals("In a week"), "birthday words");
      String[] d = Remind.words(rem(2027, 1, 20, 7, true, "Trip"), 2); yes(d[0].equals("Trip") && d[1].equals("Asha \u00b7 In 2 days"), "date words");
    });
    check("reminders: the list on the disk is locked and comes back the same", () -> {
      File f = new File(dir("s"), "remind.bin"); Remind.One b = rem(1995, 3, 5, 1, false, "SECRETWORD"); b.from = 77; Remind.save(f, key, Arrays.asList(b));
      yes(!new String(Files.readAllBytes(f.toPath()), "ISO-8859-1").contains("SECRETWORD") && !new String(Files.readAllBytes(f.toPath()), "ISO-8859-1").contains("Asha"), "readable");
      List<Remind.One> l = Remind.load(f, key); yes(l.size() == 1 && Remind.pack(l).equals(Remind.pack(Arrays.asList(b))) && l.get(0).from == 77, "differs");
      fails(() -> Remind.load(f, vault)); yes(Remind.load(new File(f.getPath() + "x"), key).isEmpty(), "missing file");
    });
    if (args != null && "1".equals(args.getString("remind"))) check("a sample reminder really shows, with only the name and the date", () -> {
      Remind.One o = rem(1995, 3, 5, 1, false, ""); o.name = "Sample"; o.person = "none"; android.app.NotificationManager nm = getTargetContext().getSystemService(android.app.NotificationManager.class);
      yes(Remind.allowed(getTargetContext()), "notifications are not allowed for the test app"); Remind.show(getTargetContext(), o, 1); Thread.sleep(1500); boolean seen = false;
      for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) if (n.getId() == o.key.hashCode()) {
        Bundle e = n.getNotification().extras; seen = "Sample\u2019s birthday".contentEquals(e.getCharSequence(android.app.Notification.EXTRA_TITLE)) && "Tomorrow".contentEquals(e.getCharSequence(android.app.Notification.EXTRA_TEXT)) && n.getNotification().contentIntent != null && Remind.CHANNEL.equals(n.getNotification().getChannelId());
      }
      nm.cancel(o.key.hashCode()); yes(seen, "not shown");
    });

    done();
  }
  /**
   * -e part same: what a restore brought back against what was there. Reads copies only: the newest before-restore copy with the pictures of files/zz-safety, and the store as it is now.
   * Says kinds, field names, lengths and times; never words, never the Vault.
   */
  private void sameCheck() {
    check("what is here now against the copy from before the restore", () -> {
      File real = new File(getTargetContext().getFilesDir(), "store"), old = null; for (File c : new File(real, "copies").listFiles()) if (c.getName().endsWith("-before-restore.db") && (old == null || c.getName().compareTo(old.getName()) > 0)) old = c;
      yes(old != null, "no copy"); File a = dir("sa"), b = dir("sb"); byte[] k = Crypto.appKey(real);
      Files.copy(old.toPath(), new File(a, "mancave.db").toPath()); for (String n : new String[] {"mancave.db", "mancave.db-wal", "mancave.db-shm"}) if (new File(real, n).exists()) Files.copy(new File(real, n).toPath(), new File(b, n).toPath());
      java.util.Map<String, Store.Row> was = new java.util.TreeMap<>(), now = new java.util.TreeMap<>(); Store s = Store.glance(a, k); for (Store.Row r : s.load(false, null)) was.put(r.kind + "|" + r.id, r); s.close(); s = Store.glance(b, k); List<Store.Row> L = s.load(false, null); for (Store.Row r : L) now.put(r.kind + "|" + r.id, r); s.close();
      int same = 0; for (String i : was.keySet()) { Store.Row p = was.get(i), q = now.get(i); if (q == null) { out.append("      gone now: ").append(p.kind).append('\n'); continue; }
        if (p.data.equals(q.data) && p.pos == q.pos && p.changed == q.changed) { same++; continue; }
        out.append("      differs: ").append(p.kind).append(p.pos == q.pos ? "" : " place " + p.pos + ">" + q.pos).append(p.changed == q.changed ? "" : " changed " + p.changed + ">" + q.changed); JSONObject o = new JSONObject(p.data), w = new JSONObject(q.data); java.util.Set<String> f = new java.util.TreeSet<>(); o.keys().forEachRemaining(f::add); w.keys().forEachRemaining(f::add);
        for (String n : f) if (!String.valueOf(o.opt(n)).equals(String.valueOf(w.opt(n)))) out.append(' ').append(n).append(o.opt(n) instanceof Number || w.opt(n) instanceof Number || o.opt(n) instanceof Boolean ? "=" + o.opt(n) + ">" + w.opt(n) : " length " + String.valueOf(o.opt(n)).length() + ">" + String.valueOf(w.opt(n)).length()); out.append('\n'); }
      for (String i : now.keySet()) if (!was.containsKey(i)) out.append("      new now: ").append(now.get(i).kind).append('\n');
      int pics = 0; File before = new File(getTargetContext().getFilesDir(), "zz-safety/pics"), here = new File(real, "pics"); for (String i : here.list()) { if (!new File(before, i).exists()) { out.append("      picture not there before\n"); continue; } yes(Arrays.equals(Crypto.open(k, Files.readAllBytes(new File(before, i).toPath()), "pic|" + i), Crypto.open(k, Files.readAllBytes(new File(here, i).toPath()), "pic|" + i)), "a picture differs"); pics++; }
      for (String i : Store.usedPics(L)) yes(new File(here, i).exists(), "a used picture is missing"); for (String i : before.list()) yes(new File(here, i).exists(), "a picture is gone"); Arrays.fill(k, (byte) 0);
      out.append("      ").append(same).append(" of ").append(was.size()).append(" things exactly the same, ").append(pics).append(" pictures the same inside\n");
    });
  }
  /** The original file of a paper (MC-065): kept whole, never tidied away while a page names it, in the backup and back out of it. */
  private void originalChecks() {
    check("a paper's original file: 25 MB whole, kept while used, tidied when not, through a backup byte for byte", () -> {
      Store s = new Store(dir("or"), key); byte[] big = Crypto.random(25 << 20), page = Crypto.random(9000); s.savePic("orig", big); s.savePic("pg", page); s.savePic("left", new byte[9]); fails(() -> s.savePic("over", new byte[(25 << 20) + 1]));
      s.apply(put(row("doc", "d", 0, "{\"id\":\"d1\",\"t\":\"ZZ paper\",\"g\":\"Papers\",\"at\":1}"), row("docpage", "p", 0, "{\"d\":\"d1\",\"pic\":\"pg\",\"or\":\"orig\",\"on\":\"ZZ policy.pdf\",\"om\":\"application/pdf\",\"oc\":12}")), null);
      yes(s.usedPics().contains("orig") && s.usedPics().contains("pg"), "not in use"); s.setMeta("loose", "{\"orig\":1000,\"left\":1000}"); s.daily(); yes(Arrays.equals(s.readPic("orig"), big), "tidied away or changed"); yes(!new File(s.pics, "left").exists(), "the loose one stayed");
      File f = new File(dir("orf"), "b.mancave"); try (java.io.OutputStream o = new java.io.BufferedOutputStream(new java.io.FileOutputStream(f))) { yes(Backup.write(s, o, PASS.toCharArray(), null) == 0, "missed"); } s.close();
      Store n = new Store(dir("orn"), vault); try (java.io.InputStream i = new java.io.FileInputStream(f)) { n.replaceAll(Backup.read(i, PASS.toCharArray(), n), null); }
      yes(Arrays.equals(n.readPic("orig"), big) && Arrays.equals(n.readPic("pg"), page), "not the same after a restore"); JSONObject o = null; for (Store.Row r : n.load(false, null)) if (r.kind.equals("docpage")) o = new JSONObject(r.data); yes(o != null && o.getString("on").equals("ZZ policy.pdf") && o.getInt("oc") == 12, "its name"); n.close(); wipe(new File(base, "or")); wipe(new File(base, "orf")); wipe(new File(base, "orn"));
    });
    check("names of sent originals: safe, with their ending, no two alike", () -> {
      java.util.Set<String> t = new java.util.HashSet<>(); String h = "\u092a\u0949\u0932\u093f\u0938\u0940.pdf";
      yes(Fetch.photo("https://www.google.com/imgres?imgurl=https://example.com/p.jpg?w%3D500%26h%3D1&tbnid=x").equals("https://example.com/p.jpg?w=500&h=1") && Fetch.photo("https://www.google.com/search?q=imgurl=x").isEmpty() && Fetch.photo("https://example.com/imgres?imgurl=https://example.com/b").isEmpty(), "a shared Google photo"); yes(MainActivity.fileName("ZZ policy 2026.pdf", "application/pdf", t).equals("ZZ policy 2026.pdf"), "plain"); yes(MainActivity.fileName("zz POLICY 2026.pdf", "application/pdf", t).equals("zz POLICY 2026 2.pdf"), "twice"); yes(MainActivity.fileName(h, "application/pdf", t).equals(h), "Hindi");
      String w = MainActivity.fileName("../..\\a/b:c?.jpg", "image/jpeg", t); yes(!w.contains("/") && !w.contains("\\") && !w.startsWith(".") && w.endsWith(".jpg"), w); yes(MainActivity.fileName("", "application/pdf", t).equals("Document.pdf"), "none"); String l = MainActivity.fileName(new String(new char[300]).replace('\0', 'a') + ".png", "image/png", t); yes(l.length() == 84 && l.endsWith(".png"), "long " + l.length());
    });
  }
  private void done() {
    wipe(base);
    Bundle b = new Bundle(); b.putString("stream", "\n" + out + good + " passed, " + bad + " failed\n"); finish(bad == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, b);
  }
}
