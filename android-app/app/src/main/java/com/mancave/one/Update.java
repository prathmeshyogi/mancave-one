package com.mancave.one;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * New versions of the app. At most once a day it reads one small public file on GitHub: number, name, fingerprint and size of the newest version.
 * Nothing about the phone or its owner is sent. Nothing is downloaded until the owner taps Update, and Android itself asks before installing.
 */
final class Update {
  static final String OPEN = "com.mancave.one.UPDATE";
  private static final String FROM = "https://github.com/prathmeshyogi/mancave-one/releases/", CHANNEL = "updates", FILE = "Mancave One.apk";
  private static final int JOB = 41, NOTE = 41, BIG = 60 << 20;
  private static final long DAY = 20 * 3600000L, AGAIN = 3600000L;
  private static final Object ONE = new Object();
  private static volatile String busy = "";

  /* ---- what the small file says ---- */

  static final class Found { int code, size; String name, sha, what; }
  private static final Pattern LINE = Pattern.compile("(\\d{1,9}) (\\d{1,4}(?:\\.\\d{1,4}){1,2}) ([0-9a-f]{64}) (\\d{1,9})");

  /** First line: number, name, sha-256, size. The rest: what is new, in plain words. Null when it is anything else. */
  static Found read(String text) {
    if (text == null) return null;
    String[] p = text.replace("\r", "").replace("\uFEFF", "").split("\n", 2); Matcher m = LINE.matcher(p[0].trim());
    if (!m.matches()) return null;
    Found f = new Found(); f.code = Integer.parseInt(m.group(1)); f.name = m.group(2); f.sha = m.group(3); f.size = Integer.parseInt(m.group(4));
    if (f.code <= 0 || f.size <= 0 || f.size > BIG) return null;
    f.what = p.length > 1 ? p[1].trim() : ""; if (f.what.length() > 400) f.what = f.what.substring(0, 400).trim();
    return f;
  }
  /** Is it time to look? at: the last look that worked. tried: the last try. A clock that was set back must not stop it for good. */
  static boolean due(long at, long tried, long now) { return (at > now || now - at >= DAY) && (tried > now || now - tried >= AGAIN); }
  static boolean whole(byte[] b, Found f) throws GeneralSecurityException {
    if (b.length != f.size) return false;
    StringBuilder s = new StringBuilder(); for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x & 255));
    return s.toString().equals(f.sha);
  }

  /* ---- what the phone remembers ---- */

  private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("update", Context.MODE_PRIVATE); }
  private static PackageInfo own(Context c) { try { return c.getPackageManager().getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES); } catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); } }
  private static Found known(Context c) { Found f = read(prefs(c).getString("file", "")); return f != null && f.code > own(c).getLongVersionCode() ? f : null; }

  /** For the page. */
  static String state(Context c) {
    try {
      SharedPreferences p = prefs(c); Found f = known(c);
      JSONObject o = new JSONObject().put("v", own(c).versionName).put("at", p.getLong("at", 0)).put("busy", busy).put("err", p.getString("err", "")).put("tell", p.getBoolean("tell", false) && seen(c));
      if (f != null) o.put("name", f.name).put("what", f.what).put("size", f.size);
      return o.toString();
    } catch (JSONException e) { return "null"; }
  }

  /* ---- looking ---- */

  /** Never throws. asked: he tapped Check, so it looks now. */
  static void look(Context c, boolean asked) {
    synchronized (ONE) {
      SharedPreferences p = prefs(c); long now = System.currentTimeMillis();
      if (!asked && !due(p.getLong("at", 0), p.getLong("tried", 0), now)) { tell(c); return; }
      busy = "look"; SharedPreferences.Editor e = p.edit().putLong("tried", now);
      try {
        String s = new String(Fetch.plainFile(FROM + "latest/download/version.txt", 4096), StandardCharsets.UTF_8);
        if (read(s) == null) throw new IOException("not a version file");
        e.putString("file", s).putLong("at", now).remove("err");
      } catch (IOException | RuntimeException x) { if (asked) e.putString("err", "net"); }
      finally { e.apply(); busy = ""; }
      tell(c);
    }
  }

  /** Downloads the version that was found and checks it. The file to install, or null; then err says why. */
  static File fetch(Context c) {
    synchronized (ONE) {
      Found f = known(c); if (f == null) return null;
      String err = "net"; File out = new File(Out.dir(c), FILE);
      busy = "get";
      try {
        byte[] b = Fetch.plainFile(FROM + "download/v" + f.name + "/MancaveOne.apk", BIG);
        err = "bad"; if (!whole(b, f)) return null;
        err = "space"; Files.createDirectories(out.getParentFile().toPath()); Files.write(out.toPath(), b);
        err = "bad"; if (!ours(c, out, f)) { out.delete(); return null; }
        err = ""; return out;
      } catch (IOException | GeneralSecurityException | RuntimeException | OutOfMemoryError x) { out.delete(); return null; }
      finally { SharedPreferences.Editor e = prefs(c).edit(); if (err.isEmpty()) e.remove("err"); else e.putString("err", err); e.apply(); busy = ""; }
    }
  }
  /** The same app, newer, and signed with the same key. Android checks this again when it installs. */
  private static boolean ours(Context c, File f, Found want) {
    PackageInfo n = c.getPackageManager().getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNING_CERTIFICATES), me = own(c);
    if (n == null || !c.getPackageName().equals(n.packageName) || n.getLongVersionCode() != want.code || n.getLongVersionCode() <= me.getLongVersionCode()) return false;
    return n.signingInfo == null || me.signingInfo == null || names(n.signingInfo.getApkContentsSigners()).equals(names(me.signingInfo.getApkContentsSigners()));
  }
  private static Set<Signature> names(Signature[] s) { return new HashSet<>(Arrays.asList(s == null ? new Signature[0] : s)); }

  /* ---- telling, only where it was switched on ---- */

  static void wish(Context c, boolean on) { if (on) channel(c); prefs(c).edit().putBoolean("tell", on).apply(); if (on) tell(c); else c.getSystemService(NotificationManager.class).cancel(NOTE); }
  private static void channel(Context c) { c.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, "New versions", NotificationManager.IMPORTANCE_LOW)); }
  private static boolean seen(Context c) {
    NotificationManager m = c.getSystemService(NotificationManager.class); if (!m.areNotificationsEnabled()) return false;
    NotificationChannel h = m.getNotificationChannel(CHANNEL); return h == null || h.getImportance() != NotificationManager.IMPORTANCE_NONE;
  }
  /** Once for each new version. */
  private static void tell(Context c) {
    SharedPreferences p = prefs(c); Found f = known(c); NotificationManager m = c.getSystemService(NotificationManager.class);
    if (f == null) { m.cancel(NOTE); return; }
    if (!p.getBoolean("tell", false) || p.getInt("told", 0) >= f.code || !seen(c)) return;
    channel(c);
    PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, Main.class).setAction(OPEN), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    m.notify(NOTE, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_remind).setContentTitle("Mancave One " + f.name + " is ready").setContentText("Tap to update. Your things stay.").setContentIntent(open).setAutoCancel(true).build());
    p.edit().putInt("told", f.code).apply();
  }

  /** The phone wakes it about once a day, also when the app is closed. */
  static void ensure(Context c) {
    JobScheduler s = c.getSystemService(JobScheduler.class);
    if (s.getPendingJob(JOB) == null) s.schedule(new JobInfo.Builder(JOB, new ComponentName(c, UpdateJob.class)).setPeriodic(86400000L, 43200000L).setPersisted(true).build());
  }

  private Update() {}
}
