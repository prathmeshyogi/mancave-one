package com.mancave.one;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.util.Base64;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedDispatcher;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import org.json.JSONObject;

/** Shows the Mancave One page packed inside the app, and is its only way to storage, keys, files and the fingerprint reader. */
public class MainActivity extends Activity {
  private static final String HOST = "appassets.androidplatform.net", HOME = "https://" + HOST + "/index.html";
  private static final int PHOTO = 1, SAVE = 2, OPEN = 3, NOTIFY = 4, PLACE = 5, KEEP = 6, STRONG = BiometricManager.Authenticators.BIOMETRIC_STRONG | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService net = Executors.newSingleThreadExecutor(); // lookups for shared links, so saving never waits for the internet
  private final ExecutorService side = Executors.newSingleThreadExecutor(); // switching the daily copy on takes a second of work: saving must not wait for it. no thread until it is used
  private final ExecutorService door = Executors.newSingleThreadExecutor(); // the slow work of the dial numbers, one after another, so saving never waits for it
  private final Runnable copyTold = () -> side(this::tellDaily);
  private volatile boolean swapped; // other things have just taken the place of what the page knows: until it has loaded again, nothing from it is saved over them
  private static final java.util.concurrent.atomic.AtomicInteger making = new java.util.concurrent.atomic.AtomicInteger(); // backups being made right now
  private final Fetch fetch = new Fetch();
  private volatile String shared; // what another app sent, until the page takes it
  private final java.util.Map<String, byte[]> sheets = Collections.synchronizedMap(new java.util.LinkedHashMap<>()); // a PDF's pages as pictures, until the page has taken them
  private volatile Future<Store> opening; // replaced only when a backup is restored over a store that could not be opened
  private WebView web;
  private FrameLayout root;
  private boolean over, leaving; // over: the keyboard lies on top of search instead of squeezing the page
  private int covered;
  private Covers covers;
  private ValueCallback<Uri[]> photo;
  private FrameLayout splash;
  private char[] pass;      // only between typing it and the backup being done
  private Uri from;         // the backup file picked to restore
  private volatile boolean vaultLost; // the phone's lock was removed, and the vault's key went with it
  private volatile byte[] vaultKey; // only while the vault is open
  private final java.util.concurrent.atomic.AtomicInteger numbersTurn = new java.util.concurrent.atomic.AtomicInteger(); // which try of the numbers counts: an answer that comes after he left is thrown away
  private Dial dial; // the vault's second way in
  private synchronized Dial dial() {
    if (dial == null) dial = new Dial(new File(getFilesDir(), "store/vault.numbers"), new File(getFilesDir(), "vault.tries"), "mancave.vault.numbers", Dial.ROUNDS, new Dial.Clock() {
      @Override public long up() { return android.os.SystemClock.elapsedRealtime(); }
      @Override public int boot() { return android.provider.Settings.Global.getInt(getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1); }
    });
    return dial;
  }

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    File dir = new File(getFilesDir(), "store");
    // starts before the page does, so the page never waits for it
    opening = io.submit(() -> { java.nio.file.Files.createDirectories(dir.toPath()); Store s = new Store(dir, Crypto.appKey(dir)); s.build(Long.toString(getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode())); return s; });
    covers = new Covers(new File(getFilesDir(), "covers"));
    getWindow().setDecorFitsSystemWindows(false);
    root = new FrameLayout(this);
    root.setBackgroundColor(Color.rgb(9, 9, 13));
    setContentView(root);
    // the one opening: the logo drawn here at full size, over the page until it is ready. Android's own part is plain dark
    getSplashScreen().setOnExitAnimationListener(android.window.SplashScreenView::remove);
    splash = new FrameLayout(this); splash.setBackgroundColor(Color.rgb(9, 9, 13)); splash.setClickable(true);
    android.widget.ImageView logo = new android.widget.ImageView(this); logo.setImageResource(R.drawable.splash_wordmark);
    int size = Math.round(288 * getResources().getDisplayMetrics().density);
    splash.addView(logo, new FrameLayout.LayoutParams(size, size, android.view.Gravity.CENTER));
    addContentView(splash, new FrameLayout.LayoutParams(-1, -1)); main.postDelayed(this::unveil, 6000);
    root.setOnApplyWindowInsetsListener((v, w) -> {
      Insets i = w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
      int kb = w.getInsets(WindowInsets.Type.ime()).bottom;
      if (kb == 0 && leaving) over = leaving = false;
      v.setPadding(i.left, i.top, i.right, over ? i.bottom : Math.max(i.bottom, kb));
      int cover = over ? Math.max(0, kb - i.bottom) : 0;
      if (cover != covered && web != null) {
        covered = cover;
        web.evaluateJavascript("window.mancaveKb&&mancaveKb(" + Math.round(cover / getResources().getDisplayMetrics().density) + ")", null);
      }
      return WindowInsets.CONSUMED;
    });
    show();
    if (android.os.Build.VERSION.SDK_INT >= 33) {
      getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
    }
    work(() -> { wipe(Out.dir(this), 0); new File(getCacheDir(), "in.pdf").delete(); }); // copies made for an earlier Send, or a reading that was cut short. backups: see mend()
    Daily.told = copyTold;
    work(this::remind); // alarms do not outlive an update or a stopped app
    shortcut();
    take(getIntent());
  }

  /* ---- reminders for dates ---- */

  private int asking = -1; // the page's question that waits for the phone's "allow notifications?"
  /** People changed, or the app started: the phone's list of reminders follows. On the storage thread. */
  private void remind() { try { Remind.sync(this, opening.get()); } catch (Exception e) { log("remind", e); } }
  @Override public void onRequestPermissionsResult(int code, String[] asked, int[] got) {
    super.onRequestPermissionsResult(code, asked, got);
    if (code != NOTIFY || asking < 0) return;
    int n = asking; asking = -1;
    tell("doorOpen", String.valueOf(n), String.valueOf(got.length > 0 && got[0] == android.content.pm.PackageManager.PERMISSION_GRANTED && Remind.allowed(this)));
  }

  /* ---- the daily copy ---- */

  private void side(Runnable r) { try { side.execute(r); } catch (java.util.concurrent.RejectedExecutionException e) { /* the app is closing */ } }
  private void tellDaily() { tell("dailyIs", Daily.of(this).state()); }

  /* ---- new versions, see Update ---- */

  private void tellUpdate() { tell("updIs", Update.state(this)); }
  private void looking(boolean asked) {
    if (net.isShutdown()) return;
    net.execute(() -> { try { Update.ensure(this); Update.look(this, asked); } catch (RuntimeException e) { log("update", e); } tellUpdate(); });
  }
  /** Downloaded and checked, then Android's own installer takes over and asks him. */
  private void install() {
    if (net.isShutdown()) return;
    net.execute(() -> {
      File f = Update.fetch(this); tellUpdate(); if (f == null) return;
      Uri u = new Uri.Builder().scheme("content").authority(getPackageName() + ".out").appendPath(f.getName()).build();
      main.post(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); } catch (RuntimeException e) { log("install", e); say("This phone could not open the installer"); } });
    });
  }

  private static final long SENT = 30 * 60000L; // how long a sent copy may stay for the app that took it
  private static void wipe(File dir, long older) { File[] all = dir.listFiles(); long now = System.currentTimeMillis(); if (all != null) for (File f : all) if (Math.abs(now - f.lastModified()) >= older) f.delete(); }
  private final Runnable wipeSent = () -> work(() -> wipe(Out.dir(this), SENT));
  /** Once a day, also for an app that is never closed. It waits until the app is up and quiet, and Store ignores calls less than a day apart. */
  private final Runnable daily = () -> work(() -> { try { Store s = opening.get(); boolean mended = s.daily(); String n = s.notice; s.notice = ""; if (mended) { remind(); again(n); } else if (!n.isEmpty()) say(n); } catch (Exception e) { log("daily", e); } side(this::mend); side(() -> { if (!Daily.of(this).on()) return; Daily.ensure(this); tellDaily(); }); looking(false); });

  /**
   * The table was damaged and an older copy took its place while the page was up. What the page knows is newer: it is saved again first, then the page
   * loads anew, so both sides hold the same. With something half typed the loading waits for the next start.
   */
  private void again(String notice) {
    main.post(() -> { if (web != null) web.evaluateJavascript("window.MCS&&MCS.mended?MCS.mended():''", r -> {
      if (r != null && r.contains("stay")) { say(notice); return; }
      reload(); main.postDelayed(() -> say(notice), 6000);
    }); });
  }

  /* ---- papers ---- */

  /** Each page of a PDF as a picture the page can load. Empty when it cannot be read: locked, broken, or not a PDF. */
  private volatile boolean isDark = true;
  private volatile int pdfAll; // how many pages the last PDF really had
  private org.json.JSONArray pdfPages(byte[] pdf) {
    org.json.JSONArray out = new org.json.JSONArray(); File f = new File(getCacheDir(), "in.pdf");
    try {
      java.nio.file.Files.write(f.toPath(), pdf);
      try (android.graphics.pdf.PdfRenderer r = new android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY))) {
        pdfAll = r.getPageCount();
        for (int n = 0; n < r.getPageCount() && n < 40; n++) {
          try (android.graphics.pdf.PdfRenderer.Page pg = r.openPage(n)) {
            float k = 2000f / Math.max(1, Math.max(pg.getWidth(), pg.getHeight()));
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(Math.max(1, Math.round(pg.getWidth() * k)), Math.max(1, Math.round(pg.getHeight() * k)), android.graphics.Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            pg.render(b, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, o); b.recycle();
            String id = "s" + Long.toString(System.nanoTime(), 36); sheets.put(id, o.toByteArray()); out.put("/sheet/" + id);
          }
        }
      }
    } catch (Exception | OutOfMemoryError e) { log("pdf", e instanceof Exception ? (Exception) e : null); }
    finally { f.delete(); }
    return out;
  }

  /** One page goes out as a picture, several as one PDF. The copy lives in the app's own cache and is wiped at the next start or send. */
  private void sendOut(String name, String ids) {
    try {
      org.json.JSONArray a = new org.json.JSONArray(ids); if (a.length() == 0 || a.length() > 80) return;
      File dir = Out.dir(this); java.nio.file.Files.createDirectories(dir.toPath()); wipe(dir, 0);
      String safe = name == null ? "" : name.replaceAll("[^\\p{L}\\p{N} _-]", "").trim(); if (safe.isEmpty()) safe = "Document"; if (safe.length() > 50) safe = safe.substring(0, 50);
      Store st = opening.get(); File f; String type;
      if (a.length() == 1) { f = new File(dir, safe + ".jpg"); type = "image/jpeg"; java.nio.file.Files.write(f.toPath(), st.readPic(a.getString(0))); }
      else {
        f = new File(dir, safe + ".pdf"); type = "application/pdf";
        try (Pdf d = new Pdf(new java.io.FileOutputStream(f))) { for (int n = 0; n < a.length(); n++) d.page(st.readPic(a.getString(n))); }
      }
      main.postDelayed(wipeSent, SENT + 5000);
      Uri u = new Uri.Builder().scheme("content").authority(getPackageName() + ".out").appendPath(f.getName()).build();
      Intent s = new Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      s.setClipData(android.content.ClipData.newRawUri(f.getName(), u));
      main.post(() -> { try { startActivity(Intent.createChooser(s, null)); } catch (ActivityNotFoundException e) { say("No app can take that"); } });
    } catch (Exception | OutOfMemoryError e) { log("send", e instanceof Exception ? (Exception) e : null); say("That could not be sent"); }
  }

  private void sendWords(String title, String text, String pic) {
    try {
      Intent s = new Intent(Intent.ACTION_SEND).setType("text/plain");
      if (!text.isEmpty()) s.putExtra(Intent.EXTRA_TEXT, text);
      if (title != null && !title.isEmpty()) s.putExtra(Intent.EXTRA_SUBJECT, title);
      if (pic != null && !pic.isEmpty()) {
        File dir = Out.dir(this); java.nio.file.Files.createDirectories(dir.toPath()); wipe(dir, 0);
        java.util.ArrayList<Uri> all = new java.util.ArrayList<>(); android.content.ClipData clip = null; String[] ids = pic.split(",");
        for (int n = 0; n < ids.length && n < 30; n++) {
          File f = new File(dir, ids.length == 1 ? "Note.jpg" : "Note " + (n + 1) + ".jpg"); java.nio.file.Files.write(f.toPath(), opening.get().readPic(ids[n]));
          Uri u = new Uri.Builder().scheme("content").authority(getPackageName() + ".out").appendPath(f.getName()).build(); all.add(u);
          if (clip == null) clip = android.content.ClipData.newRawUri("Note", u); else clip.addItem(new android.content.ClipData.Item(u));
        }
        main.postDelayed(wipeSent, SENT + 5000);
        s.setType("image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).setClipData(clip);
        if (all.size() == 1) s.putExtra(Intent.EXTRA_STREAM, all.get(0)); else s.setAction(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, all);
      }
      main.post(() -> { try { startActivity(Intent.createChooser(s, null)); } catch (RuntimeException e) { log("send", e); say("That could not be sent"); } });
    } catch (Exception | OutOfMemoryError e) { log("send", e instanceof Exception ? (Exception) e : null); say("That could not be sent"); }
  }

  /* ---- things shared from other apps ---- */

  @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); take(i); }
  /** Text, a link or one picture. It is copied in at once, then the page asks what it is for. */
  private static final String NEW_NOTE = "com.mancave.one.NEW_NOTE";
  /** Holding the app's icon offers "New note". */
  /* ---- the home screen icon: Symbol (MainActivity) or Simple (IconSimple), see the manifest ---- */
  private android.content.ComponentName iconName(boolean simple) { return new android.content.ComponentName(this, simple ? "com.mancave.one.IconSimple" : "com.mancave.one.MainActivity"); }
  private boolean simpleIcon() { return getPackageManager().getComponentEnabledSetting(iconName(true)) == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED; }
  /** The new one goes on before the old one goes off, so there is never a moment without an icon. */
  private boolean wearIcon(boolean simple) {
    if (simple == simpleIcon()) return true;
    android.content.pm.PackageManager m = getPackageManager(); int on = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, off = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, live = android.content.pm.PackageManager.DONT_KILL_APP;
    try { m.setComponentEnabledSetting(iconName(simple), on, live); m.setComponentEnabledSetting(iconName(!simple), off, live); } catch (RuntimeException e) { log("icon", e); return false; }
    main.post(this::shortcut); return true;
  }
  private void shortcut() {
    try {
      getSystemService(android.content.pm.ShortcutManager.class).setDynamicShortcuts(Collections.singletonList(new android.content.pm.ShortcutInfo.Builder(this, "note").setShortLabel("New note")
          .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.shortcut_note)).setIntent(new Intent(this, Main.class).setAction(NEW_NOTE)).build()));
    } catch (RuntimeException e) { log("shortcut", e); }
  }
  private void take(Intent i) {
    if (i != null && Remind.OPEN.equals(i.getAction()) && (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) { // a reminder was tapped
      String who = i.getStringExtra(Remind.WHO); i.setAction(Intent.ACTION_MAIN);
      if (who != null && who.matches("[A-Za-z0-9-]{1,64}")) { shared = "{\"person\":\"" + who + "\"}"; js("window.mancaveShare&&mancaveShare()"); }
      return;
    }
    if (i != null && Update.OPEN.equals(i.getAction()) && (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) { i.setAction(Intent.ACTION_MAIN); shared = "{\"update\":true}"; js("window.mancaveShare&&mancaveShare()"); return; }
    if (i != null && NEW_NOTE.equals(i.getAction()) && (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) { i.setAction(Intent.ACTION_MAIN); shared = "{\"fresh\":true}"; js("window.mancaveShare&&mancaveShare()"); return; }
    if (i != null && Intent.ACTION_SEND_MULTIPLE.equals(i.getAction()) && (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) { takeMany(i); return; }
    if (i == null || !Intent.ACTION_SEND.equals(i.getAction()) || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
    CharSequence text = null; String subject = null; Uri pic = null;
    try { text = i.getCharSequenceExtra(Intent.EXTRA_TEXT); subject = i.getStringExtra(Intent.EXTRA_SUBJECT); pic = i.getParcelableExtra(Intent.EXTRA_STREAM); } catch (RuntimeException e) { log("share", e); }
    Uri small = null; if (pic == null && i.getClipData() != null && i.getClipData().getItemCount() > 0) small = i.getClipData().getItemAt(0).getUri(); final Uri th = small != null && "content".equals(small.getScheme()) ? small : null; // browsers put a small picture beside a link
    i.setAction(Intent.ACTION_MAIN); // a rebuilt screen must not take it twice
    final String t = text == null ? "" : text.toString(), s = subject == null ? "" : subject; final Uri p = pic;
    String ty = i.getType(); if (p != null && ty == null) try { ty = getContentResolver().getType(p); } catch (RuntimeException e) { log("share", e); }
    final boolean paper = "application/pdf".equals(ty);
    net.execute(() -> {
      try {
        JSONObject o = new JSONObject();
        if (!t.isEmpty()) o.put("text", t);
        if (!s.isEmpty()) o.put("subject", s.length() > 200 ? s.substring(0, 200) : s);
        if (p != null && paper) {
          try (InputStream in = getContentResolver().openInputStream(p)) { sheets.clear(); byte[] whole = Fetch.read(in, 25 << 20, true); org.json.JSONArray pages = pdfPages(whole); if (pages.length() > 0) o.put("pages", pages).put("all", pdfAll).put("file", held(whole, p)); else o.put("lost", true).put("paper", true); }
          catch (Exception | OutOfMemoryError e) { log("shared paper", e instanceof Exception ? (Exception) e : null); o.put("lost", true).put("paper", true); }
        } else if (p != null) {
          try (InputStream in = getContentResolver().openInputStream(p)) { o.put("img", held(Fetch.read(in, 25 << 20, true), p)); }
          catch (Exception | OutOfMemoryError e) { log("shared picture", e instanceof Exception ? (Exception) e : null); o.put("lost", true); }
        }
        if (th != null && !t.isEmpty()) try (InputStream in = getContentResolver().openInputStream(th)) { o.put("thumb", held(Fetch.read(in, 12 << 20, true), th)); } catch (Exception | OutOfMemoryError e) { /* only an extra: the link is what was shared */ }
        if (o.length() == 0) return;
        shared = o.toString();
        js("window.mancaveShare&&mancaveShare()");
      } catch (Exception e) { log("share", e); }
    });
  }

  /* ---- the original file of a paper (MC-065) ---- */
  private final java.util.Map<String, String[]> named = new java.util.concurrent.ConcurrentHashMap<>(); // what a shared file is called, and its type
  private String held(byte[] b, Uri u) { String at = "/got/" + fetch.hold(b); if (named.size() > 40) named.clear(); named.put(at, called(u)); return at; }
  private String[] called(Uri u) {
    String n = "", t = null;
    try (android.database.Cursor c = getContentResolver().query(u, new String[] {android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst() && c.getString(0) != null) n = c.getString(0); } catch (RuntimeException e) { /* it has no name */ }
    try { t = getContentResolver().getType(u); } catch (RuntimeException e) { /* nor a type */ }
    return new String[] {n.length() > 200 ? n.substring(n.length() - 200) : n, t == null ? "" : t};
  }
  private byte[] sharedFile(String from) throws IOException {
    if (from.startsWith("/got/")) { byte[] b = fetch.pic(from.substring(5)); if (b != null) return b; }
    if (from.startsWith("/many/")) { Uri u = many.get(from.substring(6)); if (u != null) try (InputStream in = getContentResolver().openInputStream(u)) { return Fetch.read(in, 25 << 20, true); } }
    throw new IOException("no longer there");
  }
  /** A name another app and a file system can take, with its ending kept, and no two alike. */
  static String fileName(String n, String type, java.util.Set<String> taken) {
    n = n == null ? "" : n.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").replaceAll("^[. ]+|[. ]+$", "");
    int k = n.lastIndexOf('.'); String end = k > 0 && n.length() - k <= 6 && n.substring(k + 1).matches("[A-Za-z0-9]+") ? n.substring(k) : ""; if (!end.isEmpty()) n = n.substring(0, k);
    if (end.isEmpty()) { String x = "application/pdf".equals(type) ? "pdf" : android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type); end = x == null ? "" : "." + x; }
    if (n.isEmpty()) n = "Document"; if (n.length() > 80) n = n.substring(0, 80).trim();
    String all = n + end; for (int i = 2; !taken.add(all.toLowerCase(java.util.Locale.ROOT)); i++) all = n + " " + i + end; return all;
  }
  /** The files just as they came in, byte for byte. list: [{i: id, n: name, m: type}]. */
  private void sendFiles(String list) {
    try {
      org.json.JSONArray a = new org.json.JSONArray(list); if (a.length() == 0 || a.length() > 80) return;
      File dir = Out.dir(this); java.nio.file.Files.createDirectories(dir.toPath()); wipe(dir, 0);
      java.util.ArrayList<Uri> all = new java.util.ArrayList<>(); android.content.ClipData clip = null; java.util.Set<String> taken = new java.util.HashSet<>(); String type = null;
      for (int n = 0; n < a.length(); n++) {
        JSONObject o = a.getJSONObject(n); String t = o.optString("m"); if (!t.matches("[a-z]+/[A-Za-z0-9.+-]{1,80}")) t = "application/octet-stream";
        File f = new File(dir, fileName(o.optString("n"), t, taken)); java.nio.file.Files.write(f.toPath(), opening.get().readPic(o.getString("i")));
        Uri u = new Uri.Builder().scheme("content").authority(getPackageName() + ".out").appendPath(f.getName()).build(); all.add(u); type = type == null || type.equals(t) ? t : "*/*";
        if (clip == null) clip = android.content.ClipData.newRawUri(f.getName(), u); else clip.addItem(new android.content.ClipData.Item(u));
      }
      main.postDelayed(wipeSent, SENT + 5000);
      Intent s = new Intent(all.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); s.setClipData(clip);
      if (all.size() == 1) s.putExtra(Intent.EXTRA_STREAM, all.get(0)); else s.putParcelableArrayListExtra(Intent.EXTRA_STREAM, all);
      main.post(() -> { try { startActivity(Intent.createChooser(s, null)); } catch (ActivityNotFoundException e) { say("No app can take that"); } });
    } catch (Exception | OutOfMemoryError e) { log("send file", e instanceof Exception ? (Exception) e : null); say("The original could not be sent"); }
  }

  /** Several photos at once. They are read one by one as the page asks for them, so twenty big ones never sit in memory together. */
  private final java.util.Map<String, Uri> many = new java.util.concurrent.ConcurrentHashMap<>();
  private void takeMany(Intent i) {
    try {
      java.util.ArrayList<Uri> all = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM); CharSequence text = i.getCharSequenceExtra(Intent.EXTRA_TEXT); i.setAction(Intent.ACTION_MAIN);
      if (all == null || all.isEmpty()) return;
      many.clear(); org.json.JSONArray a = new org.json.JSONArray(); String run = Long.toString(System.nanoTime(), 36);
      for (Uri u : all) { if (u == null || !"content".equals(u.getScheme()) || a.length() >= 20) continue; String id = run + "-" + a.length(); many.put(id, u); a.put("/many/" + id); }
      JSONObject o = new JSONObject(); if (a.length() > 0) o.put("pages", a).put("photos", true).put("all", all.size()); else o.put("lost", true); if (text != null && text.length() > 0) o.put("text", text.toString());
      shared = o.toString(); js("window.mancaveShare&&mancaveShare()");
    } catch (Exception e) { log("share many", e); }
  }

  private void unveil() {
    View v = splash; splash = null;
    if (v != null) v.animate().alpha(0f).setDuration(260).withEndAction(() -> ((android.view.ViewGroup) v.getParent()).removeView(v)).start();
  }

  private void show() {
    web = new WebView(this);
    web.setBackgroundColor(Color.rgb(9, 9, 13));
    web.setOverScrollMode(View.OVER_SCROLL_NEVER);
    web.setVerticalScrollBarEnabled(false);
    root.addView(web, new FrameLayout.LayoutParams(-1, -1));
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setUseWideViewPort(true);
    s.setLoadWithOverviewMode(true);
    s.setTextZoom(100);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    s.setGeolocationEnabled(false);
    s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
    web.addJavascriptInterface(new Bridge(), "MancaveApp");
    web.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest q) { return answer(q.getUrl()); }
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest q) {
        Uri to = q.getUrl();
        if (HOST.equals(to.getHost())) return false;
        if ("https".equals(to.getScheme()) || "http".equals(to.getScheme())) {
          try { startActivity(new Intent(Intent.ACTION_VIEW, to)); } catch (ActivityNotFoundException e) { say("No app can open that link"); }
        }
        return true;
      }
      /* Android may stop the page to free memory. Put a new one up instead of crashing; everything is already saved. */
      @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
        log("page " + (d.didCrash() ? "crashed" : "stopped"), null);
        forget(); root.removeView(v); v.destroy(); show();
        return true;
      }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> done, FileChooserParams p) {
        if (photo != null) photo.onReceiveValue(null);
        photo = done;
        boolean papers = false, zip = false; String[] acc = p.getAcceptTypes(); if (acc != null) for (String x : acc) if (x != null) { papers |= x.contains("pdf"); zip |= x.contains("zip"); }
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(papers || zip ? "*/*" : "image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
        if (papers) pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"image/*", "application/pdf"});
        else if (zip) pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/zip", "application/x-zip-compressed", "application/octet-stream"}); // some file apps do not know a zip by name
        if (start(pick, PHOTO)) return true;
        photo = null;
        return false;
      }
    });
    web.loadUrl(HOME);
  }

  /* ---- what the page is allowed to load ---- */

  private WebResourceResponse answer(Uri u) {
    if (!HOST.equals(u.getHost())) return covers.wants(u) ? covers.get(u) : null;
    String p = String.valueOf(u.getPath());
    try {
      if (p.equals("/index.html")) return reply("text/html", getAssets().open("index.html"));
      if (p.equals("/saved.js")) return reply("text/javascript", new ByteArrayInputStream(saved().getBytes(StandardCharsets.UTF_8)));
      if (p.startsWith("/pic/")) return reply("image/jpeg", new ByteArrayInputStream(opening.get().readPic(p.substring(5))));
      if (p.startsWith("/sheet/")) { byte[] b = sheets.get(p.substring(7)); if (b != null) return reply("image/jpeg", new ByteArrayInputStream(b)); }
      if (p.startsWith("/many/")) { Uri m = many.get(p.substring(6)); if (m != null) try (InputStream in = getContentResolver().openInputStream(m)) { return reply("image/jpeg", new ByteArrayInputStream(Fetch.read(in, 25 << 20, true))); } }
      if (p.startsWith("/got/")) { byte[] b = fetch.pic(p.substring(5)); if (b != null) return reply("image/jpeg", new ByteArrayInputStream(b)); }
    } catch (Exception e) { log("load " + (p.startsWith("/pic/") ? "picture" : p), e); }
    return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
  }
  private static WebResourceResponse reply(String type, InputStream b) {
    WebResourceResponse r = new WebResourceResponse(type, "utf-8", b);
    r.setResponseHeaders(Collections.singletonMap("Cache-Control", type.startsWith("image") ? "private, max-age=86400" : "no-store"));
    return r;
  }

  /** Everything but the vault, ready before the page draws its first frame. */
  private String saved() {
    try {
      return io.submit(() -> {
        swapped = false; Store s = opening.get(); java.util.Set<String> bad = new java.util.TreeSet<>(); List<Store.Row> page = s.page(bad); long told = num(s.meta("unreadsaid", "0"));
        if (bad.size() != told) s.setMeta("unreadsaid", String.valueOf(bad.size())); // said when there are more than before, not at every start
        org.json.JSONArray kinds = new org.json.JSONArray(); for (String b : bad) kinds.put(b.substring(0, b.indexOf('|')));
        return "window.MANCAVE_SAVED={first:" + s.meta("seeds", "").isEmpty() + ",seeds:" + s.meta("seeds", "[]") + ",vault:" + s.meta("vault", "").equals("1")
            + ",backup:" + num(s.meta("backup", "0")) + ",copies:" + s.copyList() + ",unread:" + (bad.size() > told ? bad.size() : 0) + ",hurt:" + kinds + ",rows:" + Store.json(page) + "}";
      }).get();
    } catch (Exception e) {
      // saving stays off in this state, so whatever is on the phone is not written over
      log("open", e);
      return "window.MANCAVE_SAVED={broken:true,seeds:[],rows:[],copies:" + Store.copyList(new File(getFilesDir(), "store")) + "}";
    }
  }

  private static long num(String v) { try { return Long.parseLong(v); } catch (NumberFormatException e) { return 0; } }

  /* ---- talking back to the page ---- */

  private void js(String s) { main.post(() -> { if (web != null) web.evaluateJavascript(s, null); }); }
  private void tell(String fn, String... args) {
    StringBuilder b = new StringBuilder("window.MCS&&MCS." + fn + "(");
    for (int n = 0; n < args.length; n++) b.append(n > 0 ? "," : "").append(args[n]);
    js(b.append(")").toString());
  }
  private void say(String text) { tell("say", JSONObject.quote(text)); }
  private static void log(String what, Exception e) { android.util.Log.w("MancaveOne", what + (e == null ? "" : ": " + e.getClass().getSimpleName())); } // never the contents

  private boolean start(Intent i, int code) {
    try { startActivityForResult(i, code); return true; } catch (ActivityNotFoundException e) { say("This phone has no app for that"); return false; }
  }

  /* ---- the vault key ---- */

  private interface Then { void go(byte[] key) throws Exception; }

  /** Asks for a fingerprint or the phone's PIN, then hands over the vault's key on the storage thread. Null means it was refused. */
  private void withVault(String title, boolean restoring, Then then) {
    File f = new File(getFilesDir(), "store/vault.key");
    if (getSystemService(BiometricManager.class).canAuthenticate(STRONG) != BiometricManager.BIOMETRIC_SUCCESS) { say("Set a screen lock on this phone first"); run(then, null); return; }
    vaultLost = false;
    if (!restoring && !f.exists()) { work(() -> { // a missing key may only be made anew when there is nothing it should have opened
      boolean empty = false; try { empty = !dial().on() && opening.get().count("vault") == 0; } catch (Exception e) { log("vault key", e); }
      if (empty) { main.post(() -> ask(title, false, f, then)); return; }
      vaultLost = true; if (!dial().on()) say("The Vault's key is missing. Restore a backup to open the Vault"); go(then, null);
    }); return; }
    ask(title, restoring, f, then);
  }
  private void ask(String title, boolean restoring, File f, Then then) {
    Cipher c;
    try {
      if (restoring && again().exists()) Crypto.replaceLostKey("mancave.vault", f); // "Use fingerprint again" was begun and never finished: the file no longer fits the key (MC-095). It is kept aside
      try { c = Crypto.keyCipher("mancave.vault", f, true); }
      catch (KeyPermanentlyInvalidatedException e) {
        log("vault key", e);
        if (!restoring) { vaultLost = true; if (!dial().on()) say("The phone's lock changed. Restore a backup to open the Vault"); run(then, null); return; }
        Crypto.replaceLostKey("mancave.vault", f); // what it locked is lost either way; the backup brings its own copy
        c = Crypto.keyCipher("mancave.vault", f, true);
      }
    } catch (Exception e) { log("vault key", e); say("The Vault could not be opened"); run(then, null); return; }
    new BiometricPrompt.Builder(this).setTitle(title).setAllowedAuthenticators(STRONG).build()
        .authenticate(new BiometricPrompt.CryptoObject(c), new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
          @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
            work(() -> {
              byte[] k = null;
              try { k = Crypto.dataKey(r.getCryptoObject().getCipher(), f); } catch (Exception e) {
                log("vault key", e); boolean unfit = e instanceof javax.crypto.AEADBadTagException; // the file was locked with another key: it never opens again
                if (unfit && dial().on()) useless();
                if (unfit && restoring) { try { Crypto.replaceLostKey("mancave.vault", f); main.post(() -> ask(title, true, f, then)); return; } catch (Exception x) { log("vault key", x); } } // once: after this there is no file to misfit
                if (!restoring && dial().on()) vaultLost = true; else say("The Vault could not be opened");
              }
              go(then, k);
            });
          }
          @Override public void onAuthenticationError(int code, CharSequence s) { run(then, null); }
        });
  }
  /** The storage thread, unless the app is already closing. */
  private void work(Runnable r) { try { io.execute(r); } catch (java.util.concurrent.RejectedExecutionException e) { /* the app is closing */ } }
  private void atDoor(Runnable r) { try { door.execute(r); } catch (java.util.concurrent.RejectedExecutionException e) { /* the app is closing */ } }
  private void run(Then t, byte[] k) { work(() -> go(t, k)); }
  private void go(Then t, byte[] k) { try { t.go(k); } catch (Exception e) { log("step", e); say("That did not work. Nothing was changed"); } }

  /** The one end of both ways in: the rows come along, and only a key that opens them counts. On the storage thread. */
  private boolean opened(byte[] k, boolean numbers) {
    String rows; int[] bad = new int[1];
    try { rows = Store.json(opening.get().vault(k, bad)); }
    catch (Exception e) {
      log("vault", e); boolean other = e instanceof IllegalStateException && otherKey(k); Arrays.fill(k, (byte) 0);
      if (!numbers && numbersFit() && e instanceof IllegalStateException) { useless(); tell("vaultNo", "\"lost\"", "0", "false"); return false; } // the fingerprint led to a key that is not this Vault's
      say(other ? "This Vault is locked with an older key. Go back to a newer copy, or restore a backup" : "The Vault could not be opened"); tell("vault", "null"); return false;
    }
    try { opening.get().present(k); } catch (Exception e) { log("vault key id", e); }
    try { dial().settle(k); if (!numbers) { dial().cleared(); java.nio.file.Files.deleteIfExists(again().toPath()); } } catch (Exception e) { log("vault numbers", e); }
    vaultKey = k;
    main.post(this::coverUp);
    tell("vault", rows, "{\"on\":" + dial().on() + ",\"dead\":" + (numbers && fingerDead()) + "}");
    if (bad[0] > 0) say(unread(bad[0]) + ". Nothing of it was removed from the phone");
    return true;
  }
  private static String unread(int n) { return n == 1 ? "1 thing in the Vault could not be read" : n + " things in the Vault could not be read"; }
  /** The rows are known to be locked with another key than this one. */
  private boolean otherKey(byte[] k) { try { String of = opening.get().meta("vaultkey", ""); return !of.isEmpty() && !of.equals(Store.keyId(k)); } catch (Exception e) { return false; } }
  /** The numbers lead to the key of these rows, as far as is known. */
  private boolean numbersFit() { try { String of = opening.get().meta("vaultkey", ""); return dial().on() && (of.isEmpty() || dial().fits(of)); } catch (Exception e) { return false; } }
  /** The fingerprint's box leads nowhere: remembered, so that "Use fingerprint again" is offered. */
  private void useless() { try { Store.writeSafely(again(), new byte[0]); } catch (IOException x) { log("vault again", x); } }
  /** There while the fingerprint's own box is being made again, or was found to be of no use. */
  private File again() { return new File(getFilesDir(), "store/vault.key.again"); }
  /** The phone's lock was removed once: its key for the fingerprint is gone for good. */
  private boolean fingerDead() {
    File f = new File(getFilesDir(), "store/vault.key"); if (!f.exists() || again().exists()) return true;
    try { Crypto.keyCipher("mancave.vault", f, true); return false; } catch (KeyPermanentlyInvalidatedException | java.security.UnrecoverableKeyException e) { return true; } catch (Exception e) { return false; }
  }
  private volatile boolean makingAgain;
  /** Opened with the numbers after the phone's lock had changed: the same Vault key gets a new box for the fingerprint. The old file is kept, the numbers' box is not touched. */
  private void fingerAgain(int n) {
    if (makingAgain) { tell("doorOpen", String.valueOf(n), "false"); return; } // a second one would take the key away from the first (MC-100)
    if (getSystemService(BiometricManager.class).canAuthenticate(STRONG) != BiometricManager.BIOMETRIC_SUCCESS) { say("Set a screen lock on this phone first"); tell("doorOpen", String.valueOf(n), "false"); return; }
    makingAgain = true;
    work(() -> {
      byte[] open = vaultKey, k = open == null ? null : open.clone(); File f = new File(getFilesDir(), "store/vault.key"); // its own copy: asking for the phone's PIN may close the Vault meanwhile
      if (k == null || !dial().on() || !fingerDead()) { if (k != null) Arrays.fill(k, (byte) 0); makingAgain = false; tell("doorOpen", String.valueOf(n), "false"); return; }
      Runnable no = () -> { makingAgain = false; Arrays.fill(k, (byte) 0); tell("doorOpen", String.valueOf(n), "false"); };
      try {
        Store.writeSafely(again(), new byte[0]);
        if (f.exists()) java.nio.file.Files.copy(f.toPath(), new File(f.getPath() + ".lost-" + System.currentTimeMillis()).toPath());
        Cipher c = Crypto.freshCipher("mancave.vault");
        main.post(() -> new BiometricPrompt.Builder(this).setTitle("Use fingerprint again").setAllowedAuthenticators(STRONG).build()
            .authenticate(new BiometricPrompt.CryptoObject(c), new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
              @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                work(() -> {
                  try { Crypto.lockIn(r.getCryptoObject().getCipher(), k, f); java.nio.file.Files.deleteIfExists(again().toPath()); vaultLost = false; makingAgain = false; Arrays.fill(k, (byte) 0); tell("doorOpen", String.valueOf(n), "true"); }
                  catch (Exception e) { log("vault again", e); no.run(); }
                });
              }
              @Override public void onAuthenticationError(int code, CharSequence s) { work(no); }
            }));
      } catch (Exception e) { log("vault again", e); no.run(); }
    });
  }

  /** Wipes the vault key from memory and lets the screen be captured again. */
  private void forget() {
    numbersTurn.incrementAndGet();
    work(() -> { byte[] k = vaultKey; vaultKey = null; dial().closed(); if (k != null) Arrays.fill(k, (byte) 0); });
    main.post(this::uncover);
  }
  /* The cover: no screenshot, and nothing in the picture among recent apps. That picture is taken while the app is being left, so a cover that is
     no longer needed then is only lifted once the app is in front again. All on the main thread. */
  private boolean leftFront, coverOwed;
  private void coverUp() { coverOwed = false; getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); }
  private void uncover() { if (leftFront) coverOwed = true; else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE); }
  @Override protected void onPause() { super.onPause(); leftFront = true; }
  @Override protected void onResume() { super.onResume(); leftFront = false; if (coverOwed) { coverOwed = false; if (vaultKey == null) uncover(); } }
  private final Runnable forgetSoon = this::forget;
  /* While this app is in front it can see whether the clipboard still holds what it put there, and leaves anything newer alone. From behind, Android does not let it look: then the secret goes first (MC-032). */
  private final Runnable wipeClip = () -> { try {
    android.content.ClipboardManager c = getSystemService(android.content.ClipboardManager.class);
    if (hasWindowFocus()) { android.content.ClipDescription d = c.getPrimaryClipDescription(); if (d == null || d.getExtras() == null || !d.getExtras().getBoolean("mancave.secret")) return; }
    c.clearPrimaryClip(); } catch (RuntimeException e) { log("clip", e); } };
  @Override protected void onStart() { super.onStart(); main.removeCallbacks(forgetSoon); wipeSent.run(); main.removeCallbacks(daily); main.postDelayed(daily, 6000); }
  @Override protected void onStop() {
    super.onStop();
    if (photo == null) main.postDelayed(forgetSoon, 1500); // the page locks itself and saves first; this makes sure of it. not while a photo is being picked for a note
  }

  /* ---- backups ---- */

  @Override protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    Uri one = result == RESULT_OK && data != null ? data.getData() : null;
    if (code == PHOTO && photo != null) {
      android.content.ClipData many = result == RESULT_OK && data != null ? data.getClipData() : null; Uri[] all = one == null ? null : new Uri[] {one};
      if (many != null && many.getItemCount() > 0) { all = new Uri[many.getItemCount()]; for (int n = 0; n < all.length; n++) all[n] = many.getItemAt(n).getUri(); }
      photo.onReceiveValue(all); photo = null;
    }
    if (code == OPEN && one != null) { from = one; tell("picked"); }
    if (code == PLACE && one != null) side(() -> {
      int rw = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION; Daily d = Daily.of(this);
      if (!d.on()) { dropEmpty(one); return; }
      try { getContentResolver().takePersistableUriPermission(one, rw); } catch (RuntimeException e) { log("place", e); dropEmpty(one); say("That place can not be used every day. Choose another"); return; }
      d.place(one); tellDaily(); Daily.soon(this, false);
    });
    if (code == SAVE) { if (one == null) wipePass(); else export(one); }
    if (code == KEEP && one != null) side(() -> {
      String how = "none"; try { how = Backup.saveKept(getContentResolver(), new File(getFilesDir(), "making"), one); } catch (Exception e) { log("older backup", e); dropEmpty(one); }
      if (how.equals("new")) drop(one); say(how.isEmpty() ? "The older backup is saved" : "It could not be saved there. It is still kept here");
    });
  }
  private void wipePass() { if (pass != null) Arrays.fill(pass, '\0'); pass = null; }

  private void export(Uri to) {
    char[] p = pass; pass = null;
    if (p == null) { say("Start the backup again"); side(() -> dropEmpty(to)); return; } // Android closed the app while he was choosing
    work(() -> {
      boolean vault;
      try { vault = opening.get().count("vault") > 0; } catch (Exception e) { log("backup", e); Arrays.fill(p, '\0'); say("The backup was not made"); side(() -> dropEmpty(to)); return; }
      // made and checked whole in the app's own folder. only then is the chosen place touched, so a backup that fails or is given up costs nothing that was there
      Then t = given -> {
        byte[] k = given; int[] bad = new int[2]; File f = null; boolean handed = false; making.incrementAndGet();
        try {
          if (vault && k != null) try { opening.get().vault(k, bad); } catch (IllegalStateException e) { // the finger led to another key: as with a lost one, everything else is still backed up (MC-101)
            log("backup vault", e); if (numbersFit()) useless(); Arrays.fill(k, (byte) 0); k = null; vaultLost = true;
          }
          if (vault && k == null && !vaultLost) { say("Backup stopped. The Vault needs your fingerprint"); side(() -> dropEmpty(to)); return; }
          File dir = new File(getFilesDir(), "making"); java.nio.file.Files.createDirectories(dir.toPath()); f = File.createTempFile("backup", "", dir);
          int missed; try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { missed = Backup.write(opening.get(), o, p, k, bad); o.getFD().sync(); }
          String lost = missed == 0 ? "" : missed == 1 ? ". 1 picture could not be read" : ". " + missed + " pictures could not be read"; if (bad[0] > 0) lost += ". " + unread(bad[0]); if (bad[1] > 0) lost += ". " + (bad[1] == 1 ? "1 thing" : bad[1] + " things") + " could not be read";
          String done = ((vault && k == null ? "Backup saved without the Vault" + (numbersFit() ? ". Open the Vault with your numbers and tap Use fingerprint again" : ". Its key on this phone does not open it") : "Backup saved and checked") + lost);
          File g = f; handed = true; side(() -> handOver(g, to, p, done));
        } catch (Exception | OutOfMemoryError e) { log("backup", e instanceof Exception ? (Exception) e : null); say(Daily.full(e) ? "This phone has no space to make the backup" : "The backup was not made"); side(() -> dropEmpty(to)); }
        finally { if (k != null) Arrays.fill(k, (byte) 0); if (!handed) { Arrays.fill(p, '\0'); if (f != null) f.delete(); making.decrementAndGet(); } }
      };
      if (vault) main.post(() -> withVault("Include the Vault", false, t)); else go(t, null);
    });
  }
  private boolean mended;
  /** Once after a start, when the app is up and quiet, off the storage thread: a backup that was cut short while it went over an older file (MC-116). */
  private void mend() {
    if (mended) return; mended = true; File dir = new File(getFilesDir(), "making"); long[] at = new long[1]; String how = Backup.mend(getContentResolver(), dir, at); Backup.tidy(dir, () -> making.get() > 0);
    if (at[0] > 0) work(() -> { try { Store s = opening.get(); if (num(s.meta("backup", "0")) < at[0]) { s.setMeta("backup", String.valueOf(at[0])); tell("backedUp", String.valueOf(at[0])); } } catch (Exception e) { log("backup", e); } });
    if (how.equals("whole")) say("Your last backup was saved, although the app was closed");
    else if (how.equals("same") || how.equals("back")) say("The last backup was cut short. The older file is as it was");
    else if (how.equals("kept")) main.post(this::offerKept);
  }
  /** The older file could not go back by itself. It waits here, whatever he answers, and is asked for again at the next start. */
  private void offerKept() {
    if (isFinishing() || isDestroyed()) return;
    new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Your older backup is safe").setMessage("The last backup was cut short, and the older file could not be put back where it was. It is kept in this app. Save it somewhere now?")
      .setNegativeButton("Later", null).setPositiveButton("Save it", (d, w) -> { start(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "Mancave One older backup.mancave"), KEEP); }).show();
  }
  /** Off the storage thread: only a file that opens again, whole, goes to the place he chose (Backup.place). */
  private void handOver(File f, Uri to, char[] p, String done) {
    boolean touched = false;
    try {
      try (InputStream i = new java.io.FileInputStream(f)) { Backup.read(i, p, null); }
      Backup.mend(getContentResolver(), f.getParentFile(), new long[1]); // an earlier cut first: the older file has to be whole before it is kept again
      String how = Backup.place(getContentResolver(), f, to); touched = true;
      if (how.isEmpty()) { long at = System.currentTimeMillis(); work(() -> { try { opening.get().setMeta("backup", Long.toString(at)); } catch (Exception e) { log("backup", e); } }); tell("backedUp", Long.toString(at)); say(done); }
      else if (how.equals("new")) { drop(to); say("The backup could not be saved there. Choose another place"); }
      else say(how.equals("back") ? "The backup could not be saved there. The older file is as it was" : how.equals("kept") ? "The backup could not be saved there. The older file is kept in this app, and is put back at the next start" : "The backup could not be saved there, and the older file may be damaged. Back up again in another place");
    } catch (Exception | OutOfMemoryError e) { log("backup", e instanceof Exception ? (Exception) e : null); if (!touched) dropEmpty(to); say(Daily.full(e) ? "This phone has no space to make the backup" : "The backup was not made"); }
    finally { Arrays.fill(p, '\0'); if (!Backup.waits(f)) f.delete(); making.decrementAndGet(); }
  }
  /** Only a file with nothing in it, as the phone's own screen makes one before anything is written. An older file he chose is never removed. */
  private void dropEmpty(Uri u) { if (Backup.filled(getContentResolver(), u) == 0) drop(u); }
  /** The Vault was just put back, sealed with this key: the key works again, and numbers made for another one go aside. */
  private void settled(Store s, byte[] k) { try { s.present(k); } catch (Exception e) { log("vault key id", e); } try { dial().settle(k); java.nio.file.Files.deleteIfExists(again().toPath()); } catch (Exception e) { log("vault numbers", e); } }
  private void drop(Uri u) { try { android.provider.DocumentsContract.deleteDocument(getContentResolver(), u); } catch (Exception e) { log("tidy", e); } }

  private void restore(Uri u, char[] p) {
    work(() -> {
      Store open = null; try { open = opening.get(); } catch (Exception e) { log("open", e); }
      if (open == null) { try { restoreFresh(u, p.clone()); } finally { Arrays.fill(p, '\0'); } return; }
      Store s = open; java.util.Set<String> came = new java.util.HashSet<>(); boolean handed = false;
      try {
        JSONObject all; s.came = came;
        try (InputStream i = getContentResolver().openInputStream(u)) { all = Backup.read(i, p, s); } finally { s.came = null; }
        Then t = k -> {
          boolean ok = false;
          try {
            if (all.optBoolean("vault") && k == null) { say("Restore stopped. Nothing was changed"); return; }
            swapped = true; // whatever the page still saves was written before this line, and is in the copy; nothing of it goes over what comes back
            s.copy("before-restore");
            s.replaceAll(all, k); ok = true;
          } finally { if (!ok) { swapped = false; s.drop(came); } } // pictures that only came with this file
          if (k != null) { settled(s, k); Arrays.fill(k, (byte) 0); }
          remind();
          reload();
        };
        handed = true;
        if (all.optBoolean("vault")) main.post(() -> withVault("Restore the Vault", true, t)); else go(t, null);
      } catch (Backup.WrongPassword e) { say("That password does not open this backup"); }
      catch (Exception e) { log("restore", e); say("This file could not be read. Nothing was changed"); }
      finally { Arrays.fill(p, '\0'); if (!handed) s.drop(came); }
    });
  }
  /**
   * The saved things on this phone cannot be opened, but a backup file can still be restored (MC-014, MC-060).
   * Nothing is touched until the file has opened with the password and every piece of it has been checked. Then the old folder is moved
   * aside whole, never deleted, and a new one is started with a new data key; the phone's hardware keys are left as they are.
   * If any step fails, the old folder is put back in its place. On the storage thread. The password copy is wiped here.
   */
  private void restoreFresh(Uri u, char[] p) {
    boolean handed = false;
    try {
      JSONObject all;
      try (InputStream i = getContentResolver().openInputStream(u)) { all = Backup.read(i, p, null); }
      Then t = k -> {
        try {
          if (all.optBoolean("vault") && k == null) { say("Restore stopped. Nothing was changed"); return; }
          File dir = new File(getFilesDir(), "store"), was = Store.aside(dir); Store s = null; boolean ok = false;
          try {
            File vk = new File(was, "vault.key"); // the key the fingerprint has just opened: the restored Vault is sealed with it
            if (k != null && vk.exists()) java.nio.file.Files.copy(vk.toPath(), new File(dir, "vault.key").toPath());
            File vn = new File(was, "vault.numbers"); if (k != null && vk.exists() && vn.exists()) java.nio.file.Files.copy(vn.toPath(), new File(dir, "vault.numbers").toPath());
            s = new Store(dir, Crypto.appKey(dir));
            JSONObject again;
            try (InputStream i = getContentResolver().openInputStream(u)) { again = Backup.read(i, p, s); }
            s.replaceAll(again, k); if (k != null) settled(s, k);
            ok = true;
          } finally { if (!ok) { if (s != null) s.close(); Store.back(dir, was); } }
          opening = java.util.concurrent.CompletableFuture.completedFuture(s);
          remind();
          reload();
        } finally { Arrays.fill(p, '\0'); if (k != null) Arrays.fill(k, (byte) 0); }
      };
      handed = true;
      if (all.optBoolean("vault")) main.post(() -> withVault("Restore the Vault", true, t)); else go(t, null);
    } catch (Backup.WrongPassword e) { say("That password does not open this backup"); }
    catch (Exception e) { log("restore", e); say("This file could not be read. Nothing was changed"); }
    finally { if (!handed) Arrays.fill(p, '\0'); }
  }
  private void reload() { main.post(() -> { forget(); web.loadUrl(HOME); }); }

  /* ---- leaving ---- */

  @Override public void onBackPressed() { back(); }
  /** Back closes whatever is open, then goes Home, then leaves without closing the app. */
  private void back() { web.evaluateJavascript("window.mancaveBack?mancaveBack():false", r -> { if (!"true".equals(r)) moveTaskToBack(true); }); }

  @Override protected void onDestroy() {
    if (main.hasCallbacks(wipeClip)) wipeClip.run(); // a copied Vault value must not outlive the app
    main.removeCallbacksAndMessages(null);
    if (Daily.told == copyTold) Daily.told = null;
    side.shutdown();
    root.removeView(web); web.destroy(); web = null;
    work(() -> { try { opening.get().close(); } catch (Exception e) { log("close", e); } });
    io.shutdown(); door.shutdown(); net.shutdownNow();
    super.onDestroy();
  }

  /** The only doors the page has. Each checks what it is given. */
  private final class Bridge {
    /** The strips behind the clock and the gesture bar match the page. */
    /** An opened paper or piece is on a dark sheet whatever the mode: the strips behind the clock and gesture bar take its colour (rgb), and go back with -1. */
    @JavascriptInterface public void night(int rgb) {
      if (rgb < 0) { dark(isDark); return; }
      main.post(() -> {
        int c = Color.rgb((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255);
        root.setBackgroundColor(c);
        if (web != null) web.setBackgroundColor(c);
        int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        WindowInsetsController k = getWindow().getInsetsController();
        if (k != null) k.setSystemBarsAppearance(0, bars);
      });
    }
    @JavascriptInterface public void dark(boolean on) {
      isDark = on;
      main.post(() -> {
        int c = on ? Color.rgb(23, 23, 26) : Color.rgb(242, 242, 243);
        root.setBackgroundColor(c);
        if (web != null) web.setBackgroundColor(c);
        int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        WindowInsetsController k = getWindow().getInsetsController();
        if (k != null) k.setSystemBarsAppearance(on ? 0 : bars, bars);
      });
    }
    /** 1: the keyboard lies over the page. 0: back to normal once it has gone. 2: back to normal now. */
    /** The page is drawn: the opening may go. */
    @JavascriptInterface public void shown() { main.post(MainActivity.this::unveil); }
    @JavascriptInterface public void keys(int how) {
      main.post(() -> {
        leaving = how == 0 && over;
        if (how == 1) over = true;
        if (how == 2) over = false;
        root.requestApplyInsets();
      });
    }
    /** The same strips part way through a change: p goes from 0 to 1 with the page. */
    @JavascriptInterface public void tint(boolean on, float p) {
      float q = p >= 0 ? Math.min(p, 1) : 0, x = on ? 1 - q : q;
      main.post(() -> root.setBackgroundColor(Color.rgb(Math.round(23 + 219 * x), Math.round(23 + 219 * x), Math.round(26 + 217 * x))));
    }
    private boolean write(String change) {
      if (swapped) return false;
      try { opening.get().apply(new JSONObject(change), vaultKey); } catch (Exception | OutOfMemoryError e) { log("save", e instanceof Exception ? (Exception) e : null); return false; } // always an answer: the page must never wait for ever
      if (change.contains("\"k\":\"person\"")) remind();
      return true;
    }
    /** A reminder was switched on. The phone asks to show notifications only now, the first time; the answer comes back as doorOpen(n, yes or no). */
    @JavascriptInterface public void remindAsk(int n) {
      main.post(() -> {
        Remind.channel(MainActivity.this);
        if (Remind.allowed(MainActivity.this)) { tell("doorOpen", String.valueOf(n), "true"); return; }
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED) { tell("doorOpen", String.valueOf(n), "false"); return; } // switched off in the phone's settings
        if (asking >= 0) tell("doorOpen", String.valueOf(asking), "false");
        asking = n; requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, NOTIFY);
      });
    }
    @JavascriptInterface public boolean remindOk() { return Remind.allowed(MainActivity.this); }
    @JavascriptInterface public void save(int n, String change) { work(() -> tell("done", String.valueOf(n), String.valueOf(write(change)))); }
    /** Used only while the app is being left: it must be on the disk before the phone may stop the app. */
    @JavascriptInterface public boolean saveNow(String change) {
      try { return io.submit(() -> write(change)).get(4, TimeUnit.SECONDS); } catch (Exception e) { log("save", e); return false; }
    }
    @JavascriptInterface public void savePic(String id, String b64) {
      work(() -> {
        boolean ok = false;
        try { opening.get().savePic(id, Base64.decode(b64, Base64.DEFAULT)); ok = true; } catch (Exception | OutOfMemoryError e) { log("picture", e instanceof Exception ? (Exception) e : null); }
        tell("picDone", JSONObject.quote(id), String.valueOf(ok));
      });
    }
    @JavascriptInterface public void openVault() {
      main.post(() -> withVault("Open the Vault", false, k -> {
        if (k != null) opened(k, false);
        else if (vaultLost && dial().on()) tell("vaultNo", "\"lost\"", "0", "false");
        else tell("vault", "null");
      }));
    }
    /** For the dial: whether the numbers are a way in, and how long they still have to wait. Never how often someone tried. */
    @JavascriptInterface public String vaultDoor() { return "{\"on\":" + dial().on() + ",\"wait\":" + dial().left() + "}"; }
    /** The three numbers alone. They are only tried here; the answer is vault(rows) or vaultNo(why, wait, next one brings a wait). */
    @JavascriptInterface public void openNumbers(int a, int b, int c) {
      int mine = numbersTurn.incrementAndGet(); int[] n = {a, b, c};
      atDoor(() -> {
        if (numbersTurn.get() != mine) return;
        Dial.Answer r = dial().open(n);
        if (r.key == null) { if (numbersTurn.get() == mine) tell("vaultNo", JSONObject.quote(r.why), String.valueOf(r.wait), String.valueOf(r.last)); return; }
        work(() -> { // whether he is still waiting is looked at here, on the thread that also closes the Vault
          if (numbersTurn.get() != mine) { Arrays.fill(r.key, (byte) 0); return; }
          byte[] k = dial().stale() ? r.key.clone() : null; boolean in = opened(r.key, true); if (k == null) return;
          if (!in) { Arrays.fill(k, (byte) 0); return; }
          atDoor(() -> { try { dial().renew(n, k); } catch (Exception e) { log("vault numbers", e); } finally { Arrays.fill(k, (byte) 0); } }); // the old box stays when this fails
        });
      });
    }
    @JavascriptInterface public void cancelNumbers() { numbersTurn.incrementAndGet(); }
    /** New numbers, only while the Vault is open. The answer comes back as doorOpen(n, yes or no), like the ones below. */
    @JavascriptInterface public void makeNumbers(int n, int a, int b, int c) {
      work(() -> {
        byte[] open = vaultKey; if (open == null) { tell("doorOpen", String.valueOf(n), "false"); return; }
        byte[] k = open.clone(); // its own copy: closing the Vault wipes the other
        atDoor(() -> {
          boolean ok = false; try { dial().make(new int[] {a, b, c}, k); ok = true; } catch (Exception e) { log("vault numbers", e); } finally { Arrays.fill(k, (byte) 0); }
          String said = String.valueOf(ok); work(() -> { if (vaultKey != open) dial().closed(); tell("doorOpen", String.valueOf(n), said); }); // closed meanwhile: then there is no Undo either
        });
      });
    }
    @JavascriptInterface public void undoNumbers(int n) {
      work(() -> { boolean ok = false; try { ok = vaultKey != null && dial().undo(); } catch (Exception e) { log("vault numbers", e); } tell("doorOpen", String.valueOf(n), String.valueOf(ok)); });
    }
    @JavascriptInterface public void againFinger(int n) { main.post(() -> fingerAgain(n)); }
    /** Something from the Vault: other apps and the keyboard are told not to show or keep it, and it is gone in 45 seconds even if this app is no longer in front. */
    @JavascriptInterface public void copySecret(String s) {
      if (s == null || s.length() > 4000) return;
      main.post(() -> {
        android.content.ClipboardManager c = getSystemService(android.content.ClipboardManager.class); android.content.ClipData d = android.content.ClipData.newPlainText("", s);
        android.os.PersistableBundle b = new android.os.PersistableBundle(); b.putBoolean("android.content.extra.IS_SENSITIVE", true); b.putBoolean("mancave.secret", true); d.getDescription().setExtras(b);
        c.setPrimaryClip(d); main.removeCallbacks(wipeClip); main.postDelayed(wipeClip, 45000);
      });
    }
    /** A new note asked for from outside the page: the keyboard comes up without a tap. */
    @JavascriptInterface public void typing() { main.post(() -> { if (web == null) return; web.requestFocus(); getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(web, 0); }); }
    @JavascriptInterface public void closeVault() { forget(); }
    /** A locked note: the same check the phone itself uses. It has no key of its own, so a changed screen lock never costs a note. */
    @JavascriptInterface public void door(int n) {
      main.post(() -> {
        if (getSystemService(BiometricManager.class).canAuthenticate(STRONG) != BiometricManager.BIOMETRIC_SUCCESS) { say("Set a screen lock on this phone first"); tell("doorOpen", String.valueOf(n), "false"); return; }
        new BiometricPrompt.Builder(MainActivity.this).setTitle("Locked note").setAllowedAuthenticators(STRONG).build()
            .authenticate(new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
              @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) { tell("doorOpen", String.valueOf(n), "true"); }
              @Override public void onAuthenticationError(int code, CharSequence s) { tell("doorOpen", String.valueOf(n), "false"); }
            });
      });
    }
    /** While a locked note is open, or the dial is being turned, the screen cannot be captured or shown among recent apps. */
    @JavascriptInterface public void cover(boolean on) { main.post(() -> { if (on) coverUp(); else if (vaultKey == null) uncover(); }); }
    /** A PDF the user picked: its pages come back as pictures, mancavePdf(n, [...]). An empty list means it could not be read. */
    @JavascriptInterface public void pdf(int n, String b64) {
      if (b64 == null || b64.length() > 36 << 20 || net.isShutdown()) { js("window.mancavePdf&&mancavePdf(" + n + ",[])"); return; }
      net.execute(() -> {
        org.json.JSONArray a = new org.json.JSONArray();
        try { sheets.clear(); a = pdfPages(Base64.decode(b64, Base64.DEFAULT)); } catch (RuntimeException | OutOfMemoryError e) { log("pdf", null); }
        js("window.mancavePdf&&mancavePdf(" + n + "," + a + "," + pdfAll + ")");
      });
    }
    /** A paper is open: the screen goes to full brightness so it can be read or scanned, and back when it closes. */
    @JavascriptInterface public void bright(boolean on) {
      main.post(() -> { WindowManager.LayoutParams a = getWindow().getAttributes(); a.screenBrightness = on ? 1f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE; getWindow().setAttributes(a); });
    }
    /** Send a paper to another app. ids are its pages, in order. */
    @JavascriptInterface public void send(String name, String ids) { if (ids != null && ids.length() < 8000) work(() -> sendOut(name, ids)); }
    /** The original files of a paper, just as they came in. */
    @JavascriptInterface public void sendFiles(String list) { if (list != null && list.length() < 60000) work(() -> MainActivity.this.sendFiles(list)); }
    /** Something another app shared is kept as it is, under this id, like a picture. The answer is picDone. */
    @JavascriptInterface public void keepFile(String id, String from) {
      work(() -> {
        boolean ok = false; try { opening.get().savePic(id, sharedFile(String.valueOf(from))); ok = true; } catch (Exception | OutOfMemoryError e) { log("original", e instanceof Exception ? (Exception) e : null); }
        tell("picDone", JSONObject.quote(id), String.valueOf(ok));
      });
    }
    /** The page asks for a photo without its background. The answer goes to cutDone: the picture, or nothing and why. */
    @JavascriptInterface public boolean canCut() { return CutOut.here(); }
    @JavascriptInterface public void cutOut(int n, String b64) {
      if (b64 == null || b64.length() > 36 << 20 || side.isShutdown()) { tell("cutDone", String.valueOf(n), "''", "'fail'"); return; }
      side(() -> {
        CutOut.Done end = (b, why) -> {
          String u = ""; if (b != null) { java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); b.compress(android.graphics.Bitmap.CompressFormat.WEBP_LOSSY, 92, o); u = "data:image/webp;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP); }
          tell("cutDone", String.valueOf(n), JSONObject.quote(u), JSONObject.quote(why));
        };
        try {
          byte[] x = Base64.decode(b64, Base64.DEFAULT); android.graphics.Bitmap p = android.graphics.BitmapFactory.decodeByteArray(x, 0, x.length);
          if (p == null) { end.end(null, "fail"); return; }
          CutOut.of(MainActivity.this).cut(p, end);
        } catch (Exception | OutOfMemoryError | LinkageError e) { log("cut-out", e instanceof Exception ? (Exception) e : null); end.end(null, "fail"); }
      });
    }
    @JavascriptInterface public String icon() { return simpleIcon() ? "simple" : "symbol"; }
    @JavascriptInterface public boolean setIcon(String name) { return wearIcon("simple".equals(name)); }
    /** What a shared file is called: [name, type]. */
    @JavascriptInterface public String fileInfo(String from) {
      String[] a = named.get(String.valueOf(from)); if (a == null && from != null && from.startsWith("/many/")) { Uri u = many.get(from.substring(6)); if (u != null) a = called(u); }
      org.json.JSONArray r = new org.json.JSONArray(); r.put(a == null ? "" : a[0]).put(a == null ? "" : a[1]); return r.toString();
    }
    /** A note as plain words, with its photo when it has one. */
    @JavascriptInterface public void sendNote(String title, String text, String pic) { if (text != null && text.length() <= 300000) work(() -> sendWords(title, text, pic)); }
    /** How a note was before its last change. */
    @JavascriptInterface public void keepOld(String note, String data) { if (note != null && data != null) work(() -> { if (swapped) return; try { opening.get().keepOld(note, data); } catch (Exception e) { log("version", e); } }); }
    @JavascriptInterface public void olds(int n, String note) {
      work(() -> {
        org.json.JSONArray a = new org.json.JSONArray();
        try { for (Store.Row r : opening.get().olds(note)) a.put(new JSONObject().put("at", Store.when(r)).put("d", new JSONObject(r.data))); } catch (Exception e) { log("versions", e); }
        tell("olds", String.valueOf(n), a.toString());
      });
    }
    /** The page has every sheet of the PDF it asked for: they need not stay in memory. */
    @JavascriptInterface public void pagesTaken() { sheets.clear(); }
    /** What another app shared, once. Empty when there is nothing. */
    @JavascriptInterface public String shared() { String s = shared; shared = null; return s == null ? "" : s; }
    /** Title and picture of a link the user shared or pasted. The answer comes back as mancaveLooked(n, {...}). */
    @JavascriptInterface public void look(int n, String link) {
      if (link == null || link.length() > 2000 || net.isShutdown()) return;
      net.execute(() -> js("window.mancaveLooked&&mancaveLooked(" + n + "," + fetch.look(link) + ")"));
    }
    /** Kept, or closed: back to the app the user came from. Mancave stays as it was underneath. */
    @JavascriptInterface public void leave() { main.post(() -> { fetch.clear(); moveTaskToBack(true); }); }
    @JavascriptInterface public void backup(String password) {
      if (password == null || password.length() < 8) { say("Use at least 8 letters or numbers"); return; }
      main.post(() -> {
        wipePass(); pass = password.toCharArray();
        if (!start(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, "Mancave One " + new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date()) + ".mancave"), SAVE)) wipePass();
      });
    }
    /** The daily copy: switch on or change its password, choose the second place, copy now, switch off. dailyIs(state) answers each. */
    @JavascriptInterface public String dailyState() { return Daily.of(MainActivity.this).state(); }
    @JavascriptInterface public void dailyOn(String password) {
      if (password == null || password.length() < 8) { say("Use at least 8 letters or numbers"); return; }
      char[] p = password.toCharArray();
      side(() -> {
        try { Daily.of(MainActivity.this).turnOn(p); Daily.ensure(MainActivity.this); tellDaily(); Daily.soon(MainActivity.this, false); }
        catch (Exception e) { log("daily", e); tellDaily(); say("That did not work. Nothing was changed"); } finally { Arrays.fill(p, '\0'); }
      });
    }
    @JavascriptInterface public void dailyPick() {
      main.post(() -> start(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "Mancave One daily.mancave")
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), PLACE));
    }
    @JavascriptInterface public void dailyUnpick() { side(() -> { Daily.of(MainActivity.this).place(null); tellDaily(); }); }
    @JavascriptInterface public void dailyNow(boolean anyway) { side(() -> { if (Daily.of(MainActivity.this).on()) Daily.soon(MainActivity.this, anyway); else tellDaily(); }); }
    @JavascriptInterface public void dailyOff() { side(() -> { Daily.cancel(MainActivity.this); Daily.of(MainActivity.this).turnOff(); tellDaily(); }); }
    /** New versions: how it stands, look now, download and install, tell with a notification or not. updIs(state) answers. */
    @JavascriptInterface public String updState() { return Update.state(MainActivity.this); }
    @JavascriptInterface public void updLook() { looking(true); }
    @JavascriptInterface public void updGet() { install(); }
    @JavascriptInterface public void updSeen() { Update.seenNews(MainActivity.this); }
    @JavascriptInterface public void updTell(boolean on) { net.execute(() -> { Update.wish(MainActivity.this, on); tellUpdate(); }); }
    @JavascriptInterface public void pickBackup() { main.post(() -> start(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), OPEN)); }
    @JavascriptInterface public void restore(String password) { main.post(() -> { Uri u = from; from = null; if (u != null) MainActivity.this.restore(u, password.toCharArray()); }); }
    @JavascriptInterface public void restoreCopy(String name) {
      work(() -> { try {
        swapped = true; Store s = null; try { s = opening.get(); } catch (Exception e) { log("open", e); }
        boolean left = false; File dir = new File(getFilesDir(), "store");
        if (s != null) left = s.restoreCopy(name);
        else { if (!new File(dir, "app.key").exists()) throw new IOException("no key"); opening = java.util.concurrent.CompletableFuture.completedFuture(Store.fromCopy(dir, Crypto.appKey(dir), name)); } // the saved things do not open, one of the phone's own copies does
        remind(); reload(); if (left) main.postDelayed(() -> say("The Vault stayed as it is now. The one in that copy may need an older key"), 6000); } catch (Exception e) { swapped = false; log("restore copy", e); tell("goOn"); say("That copy could not be used. Nothing was changed"); } });
    }
  }
}