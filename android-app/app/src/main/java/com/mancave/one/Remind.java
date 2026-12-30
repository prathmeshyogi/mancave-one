package com.mancave.one;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reminders for the dates of My People, only where one was switched on.
 * A small locked list is kept beside the saved things, so the phone can remind while the app is closed
 * without opening the store. One alarm is set for the next reminder; when it rings, the next one is set.
 */
public class Remind extends BroadcastReceiver {
  static final String CHANNEL = "dates", OPEN = "com.mancave.one.PERSON", WHO = "person";
  private static final String LABEL = "remind", LAST = "last";
  private static final int HOUR = 9; // reminders show in the morning

  /** One reminder. what is empty for a birthday. lead: days before the date. from: when it was switched on. */
  static final class One { String key, person, name, what; int y, m, d, lead; boolean once; long from; }

  /* ---- reading people ---- */

  static List<One> read(List<Store.Row> people, ZoneId z) {
    List<One> out = new ArrayList<>();
    for (Store.Row r : people) {
      try {
        JSONObject o = new JSONObject(r.data); String name = o.optString("t");
        add(out, r.id, name, "", o.optString("b"), false, o.optString("rb"), z);
        JSONObject d = o.optJSONObject("d"); JSONArray up = d == null ? null : d.optJSONArray("up");
        for (int n = 0; up != null && n < up.length(); n++) {
          JSONArray a = up.optJSONArray(n);
          if (a != null && a.length() >= 4) add(out, r.id, name, a.optString(0), a.optString(1), "once".equals(a.optString(2)), a.optString(3), z);
        }
      } catch (JSONException e) { /* one unreadable person must not cost the others their reminders */ }
    }
    return out;
  }

  private static void add(List<One> out, String id, String name, String what, String iso, boolean once, String lead, ZoneId z) {
    if (!lead.equals("0") && !lead.equals("1") && !lead.equals("7")) return;
    LocalDate day; try { day = Instant.parse(iso).atZone(z).toLocalDate(); } catch (RuntimeException e) { return; }
    One o = new One(); o.person = id; o.name = name; o.what = what; o.y = day.getYear(); o.m = day.getMonthValue(); o.d = day.getDayOfMonth(); o.once = once; o.lead = Integer.parseInt(lead);
    o.key = id + "|" + what + "|" + (once ? o.y : 0) + "-" + o.m + "-" + o.d + "|" + o.lead;
    out.add(o);
  }

  /* ---- when ---- */

  /** The date in a given year. 29 February lands on 1 March in other years, as the page shows it. */
  static LocalDate on(One o, int year) { return LocalDate.of(year, o.m, 1).plusDays(o.d - 1); }

  /** When the reminder next shows, after a moment. Long.MAX_VALUE: never again. */
  static long fire(One o, long after, ZoneId z) {
    int y0 = Instant.ofEpochMilli(after).atZone(z).getYear();
    for (int y = o.once ? o.y : y0 - 1; y <= (o.once ? o.y : y0 + 2); y++) {
      long t = on(o, y).minusDays(o.lead).atTime(HOUR, 0).atZone(z).toInstant().toEpochMilli();
      if (t > after) return t;
    }
    return Long.MAX_VALUE;
  }

  static final class Plan { final List<One> show = new ArrayList<>(); final List<Long> left = new ArrayList<>(); long next = Long.MAX_VALUE; }

  /**
   * What is due now and when the next one is. last: when this was last worked out.
   * A reminder never shows for a morning before it was switched on, nor once its day has passed.
   */
  static Plan plan(List<One> all, long last, long now, ZoneId z) {
    Plan p = new Plan(); LocalDate today = Instant.ofEpochMilli(now).atZone(z).toLocalDate();
    for (One o : all) {
      long t = fire(o, Math.max(last, o.from), z);
      if (t <= now) {
        LocalDate day = Instant.ofEpochMilli(t).atZone(z).toLocalDate().plusDays(o.lead);
        if (!day.isBefore(today)) { p.show.add(o); p.left.add(ChronoUnit.DAYS.between(today, day)); }
        t = fire(o, now, z);
      }
      p.next = Math.min(p.next, t);
    }
    return p;
  }

  /** Title and line of the notification: the name and what the date is, nothing more. */
  static String[] words(One o, long left) {
    String when = left <= 0 ? "Today" : left == 1 ? "Tomorrow" : left == 7 ? "In a week" : "In " + left + " days";
    return o.what.isEmpty() ? new String[] {o.name + "\u2019s birthday", when} : new String[] {o.what, o.name + " \u00b7 " + when};
  }

  /* ---- the locked list ---- */

  static String pack(List<One> all) throws JSONException {
    JSONArray a = new JSONArray();
    for (One o : all) a.put(new JSONObject().put("k", o.key).put("p", o.person).put("n", o.name).put("w", o.what).put("y", o.y).put("m", o.m).put("d", o.d).put("l", o.lead).put("o", o.once).put("f", o.from));
    return a.toString();
  }
  static List<One> unpack(String s) throws JSONException {
    List<One> out = new ArrayList<>(); JSONArray a = new JSONArray(s);
    for (int n = 0; n < a.length(); n++) {
      JSONObject j = a.getJSONObject(n); One o = new One();
      o.key = j.getString("k"); o.person = j.getString("p"); o.name = j.getString("n"); o.what = j.getString("w"); o.y = j.getInt("y"); o.m = j.getInt("m"); o.d = j.getInt("d"); o.lead = j.getInt("l"); o.once = j.getBoolean("o"); o.from = j.getLong("f");
      out.add(o);
    }
    return out;
  }
  static void save(File f, byte[] key, List<One> all) throws IOException, GeneralSecurityException, JSONException {
    Store.writeSafely(f, Crypto.seal(key, pack(all).getBytes(StandardCharsets.UTF_8), LABEL));
  }
  static List<One> load(File f, byte[] key) throws IOException, GeneralSecurityException, JSONException {
    if (!f.exists()) return new ArrayList<>();
    return unpack(new String(Crypto.open(key, Files.readAllBytes(f.toPath()), LABEL), StandardCharsets.UTF_8));
  }

  /* ---- on the phone ---- */

  private static File dir(Context c) { return new File(c.getFilesDir(), "store"); }
  private static File file(Context c) { return new File(dir(c), "remind.bin"); }

  static void channel(Context c) {
    c.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, "Dates", NotificationManager.IMPORTANCE_DEFAULT));
  }
  /** Can a reminder be seen at all: the phone allows this app's notifications, and the Dates kind is not switched off. */
  static boolean allowed(Context c) {
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    if (!nm.areNotificationsEnabled()) return false;
    NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
    return ch == null || ch.getImportance() != NotificationManager.IMPORTANCE_NONE;
  }

  /** After people were saved, removed or restored: the list is written again and the next alarm set. Runs on the storage thread. */
  static synchronized void sync(Context c, Store s) throws IOException, GeneralSecurityException, JSONException {
    File f = file(c); List<One> now = read(s.kind("person"), ZoneId.systemDefault());
    if (now.isEmpty() && !f.exists()) return;
    byte[] key = Crypto.appKey(dir(c)); long t = System.currentTimeMillis(); Map<String, Long> since = new HashMap<>();
    try { for (One o : load(f, key)) since.put(o.key, o.from); } catch (Exception e) { /* a list that cannot be read is simply written anew */ }
    for (One o : now) { Long was = since.get(o.key); o.from = was == null || was > t ? t : was; }
    if (now.isEmpty()) Files.deleteIfExists(f.toPath()); else save(f, key, now);
    tick(c, now);
  }

  /** The alarm rang, the phone restarted, the app was updated or the clock changed. */
  @Override public void onReceive(Context context, Intent i) {
    final Context c = context.getApplicationContext(); final PendingResult r = goAsync();
    new Thread(() -> {
      try { wake(c); } catch (Exception e) { android.util.Log.w("MancaveOne", "remind: " + e.getClass().getSimpleName()); } // never the contents
      finally { r.finish(); }
    }).start();
  }
  static synchronized void wake(Context c) throws IOException, GeneralSecurityException, JSONException {
    File f = file(c); if (!f.exists()) return;
    tick(c, load(f, Crypto.appKey(dir(c))));
  }

  private static void tick(Context c, List<One> all) {
    SharedPreferences p = c.getSharedPreferences("remind", Context.MODE_PRIVATE);
    long now = System.currentTimeMillis(), last = Math.min(now, p.getLong(LAST, now));
    Plan pl = plan(all, last, now, ZoneId.systemDefault());
    for (int n = 0; n < pl.show.size(); n++) show(c, pl.show.get(n), pl.left.get(n));
    p.edit().putLong(LAST, now).apply();
    PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(c, Remind.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    AlarmManager am = c.getSystemService(AlarmManager.class);
    if (pl.next == Long.MAX_VALUE) am.cancel(pi); else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, pl.next, pi);
  }

  /** Tapping it opens that person. */
  static void show(Context c, One o, long left) {
    channel(c); String[] w = words(o, left);
    Intent open = new Intent(c, Main.class).setAction(OPEN).setData(Uri.parse("mancave:person/" + o.person)).putExtra(WHO, o.person);
    PendingIntent pi = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    Notification n = new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_remind).setContentTitle(w[0]).setContentText(w[1])
        .setCategory(Notification.CATEGORY_EVENT).setContentIntent(pi).setAutoCancel(true).build();
    c.getSystemService(NotificationManager.class).notify(o.key.hashCode(), n);
  }
}
