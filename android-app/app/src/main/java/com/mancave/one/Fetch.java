package com.mancave.one;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Looks up a link the user shared or pasted: its title and its picture. Only public https sites are asked, nothing about
 * the user is sent, and pictures wait here in memory until the page has taken them.
 */
final class Fetch {
  private static final String UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";
  /** These sites show their public preview only to a plain reader that does not say it is a browser. */
  private static final String PLAIN = "LinkPreview/1.0";
  private static final Pattern READER = Pattern.compile("(^|\\.)(instagram\\.com|wikipedia\\.org)$"), AIRBNB = Pattern.compile("^Redirecting to (www\\.airbnb\\.[a-z]{2,3}(?:\\.[a-z]{2})?)$");
  private static final Pattern TT = Pattern.compile("tt\\d{7,9}");
  private static final int PAGE = 700 << 10, PIC = 12 << 20, KEEP = 2;
  private final Map<String, byte[]> pics = new LinkedHashMap<>();

  /** Keeps a picture for the page to load, and gives the name it is under. */
  synchronized String hold(byte[] b) {
    String id = "p" + Long.toString(System.nanoTime(), 36);
    pics.put(id, b);
    while (pics.size() > KEEP) pics.remove(pics.keySet().iterator().next());
    return id;
  }
  synchronized byte[] pic(String id) { return pics.get(id); }
  synchronized void clear() { pics.clear(); }

  /** {t, y, img, url} as far as they were found, or {bad:true}. */
  JSONObject look(String link) {
    JSONObject r = new JSONObject(); String[] end = new String[1];
    try {
      try {
        URL u = new URL(link); String host = String.valueOf(u.getHost()).toLowerCase(Locale.US), img = "";
        Matcher tt = TT.matcher(link);
        if ((host.equals("imdb.com") || host.endsWith(".imdb.com")) && tt.find()) {
          String id = tt.group();
          JSONArray d = new JSONObject(new String(get("https://v3.sg.media-imdb.com/suggestion/t/" + id + ".json", PAGE, false, end), StandardCharsets.UTF_8)).optJSONArray("d");
          for (int k = 0; d != null && k < d.length(); k++) {
            JSONObject o = d.getJSONObject(k);
            if (!id.equals(o.optString("id"))) continue;
            r.put("t", o.optString("l")); if (o.optInt("y") > 0) r.put("y", o.optInt("y"));
            JSONObject i = o.optJSONObject("i"); if (i != null) img = i.optString("imageUrl");
            break;
          }
          if (img.endsWith("._V1_.jpg")) img = img.substring(0, img.length() - 4) + "UX600_.jpg"; // a poster-sized copy, not the full scan
        } else {
          String html = new String(get(link, PAGE, false, end), StandardCharsets.UTF_8), t = meta(html, "og:title");
          if (t.isEmpty()) t = meta(html, "twitter:title");
          if (t.isEmpty()) { Matcher m = Pattern.compile("<title[^>]*>([^<]{1,300})</title>", Pattern.CASE_INSENSITIVE).matcher(html); if (m.find()) t = plain(m.group(1)); }
          Matcher on = AIRBNB.matcher(t.isEmpty() ? "" : t); // airbnb.com only says which country's Airbnb has the page
          if (host.endsWith("airbnb.com") && on.find()) { html = new String(get(new URL("https", on.group(1), u.getFile()).toString(), PAGE, false, end), StandardCharsets.UTF_8); t = meta(html, "og:title"); }
          String say = meta(html, "og:description"); if (!say.isEmpty()) r.put("d", say.length() > 300 ? say.substring(0, 300) : say);
          img = meta(html, "og:image"); if (img.isEmpty()) img = meta(html, "og:image:secure_url"); if (img.isEmpty()) img = meta(html, "twitter:image");
          if (!img.isEmpty()) img = new URL(new URL(end[0]), img).toString();
          String shot = photo(end[0]); if (!shot.isEmpty()) { img = shot; r.put("pic", true); }
          if (!t.isEmpty()) r.put("t", t.length() > 200 ? t.substring(0, 200) : t);
          String site = meta(html, "og:site_name"); if (!site.isEmpty()) r.put("s", site.length() > 60 ? site.substring(0, 60) : site);
          r.put("url", end[0]);
        }
        if (!img.isEmpty()) try { r.put("img", "/got/" + hold(get(img, PIC, true, end))); } catch (Exception e) { /* the title alone is still useful */ }
      } catch (Exception e) { android.util.Log.w("MancaveOne", "look: " + e.getClass().getSimpleName()); r.put("bad", true); if (end[0] != null) r.put("url", end[0]); }
    } catch (Exception e) { /* put on a fresh object cannot fail */ }
    return r;
  }

  /** Google's Share on a photo is a link whose address names the photo itself. That photo, or "". */
  static String photo(String at) {
    Matcher m = Pattern.compile("^https://(?:www\\.)?google\\.[a-z.]{2,6}/imgres\\?(?:[^#]*&)?imgurl=([^&#]+)").matcher(at == null ? "" : at);
    if (!m.find()) return "";
    try { String p = java.net.URLDecoder.decode(m.group(1), "UTF-8"); if (p.startsWith("http://")) p = "https://" + p.substring(7); return p.startsWith("https://") ? p : ""; } catch (Exception e) { return ""; }
  }

  private static String meta(String html, String name) {
    Matcher m = Pattern.compile("<meta\\b[^>]*\\b(?:property|name)\\s*=\\s*[\"']" + Pattern.quote(name) + "[\"'][^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
    while (m.find()) {
      Matcher c = Pattern.compile("\\bcontent\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", Pattern.CASE_INSENSITIVE).matcher(m.group());
      if (c.find()) { String v = plain(c.group(1) != null ? c.group(1) : c.group(2)); if (!v.isEmpty()) return v; }
    }
    return "";
  }
  private static String plain(String s) {
    Matcher m = Pattern.compile("&#(x?)([0-9a-fA-F]{1,6});").matcher(s); StringBuffer b = new StringBuffer();
    while (m.find()) {
      String one = "";
      try { int cp = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16); if (Character.isValidCodePoint(cp) && cp > 31) one = new String(Character.toChars(cp)); } catch (NumberFormatException e) { /* left out */ }
      m.appendReplacement(b, Matcher.quoteReplacement(one));
    }
    m.appendTail(b);
    return b.toString().replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&").replace('\n', ' ').replace('\r', ' ').trim();
  }

  /** Public https only: never this phone or the network it sits on. */
  private static boolean allowed(URL u) throws IOException {
    if (!"https".equals(u.getProtocol()) || u.getHost() == null || u.getHost().isEmpty()) return false;
    for (InetAddress a : InetAddress.getAllByName(u.getHost())) if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress() || a.isMulticastAddress()) return false;
    return true;
  }

  /** A file of the app's own releases, whole or not at all. */
  static byte[] plainFile(String link, int max) throws IOException { return get(link, max, false, true, new String[1]); }
  private static byte[] get(String link, int max, boolean picture, String[] end) throws IOException { return get(link, max, picture, picture, end); }
  private static byte[] get(String link, int max, boolean picture, boolean whole, String[] end) throws IOException {
    URL u = new URL(link);
    for (int hop = 0; hop < 6; hop++) {
      if (!allowed(u)) throw new IOException("not allowed"); if (!picture) end[0] = u.toString(); // how far a short link led is worth knowing, even if the page itself says nothing
      HttpURLConnection c = (HttpURLConnection) u.openConnection();
      try {
        c.setConnectTimeout(8000); c.setReadTimeout(9000); c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", READER.matcher(u.getHost().toLowerCase(Locale.US)).find() ? PLAIN : UA); c.setRequestProperty("Accept", picture ? "image/*" : "text/html,application/json;q=0.9,*/*;q=0.5"); c.setRequestProperty("Accept-Language", "en");
        int code = c.getResponseCode();
        if (code >= 300 && code < 400) { String to = c.getHeaderField("Location"); if (to == null) throw new IOException("no way on"); u = new URL(u, to); continue; }
        if (code != 200) throw new IOException("status " + code);
        if (picture && !String.valueOf(c.getContentType()).toLowerCase(Locale.US).startsWith("image/")) throw new IOException("not a picture");
        if (!picture) end[0] = u.toString();
        try (InputStream i = c.getInputStream()) { return read(i, max, whole); }
      } finally { c.disconnect(); }
    }
    throw new IOException("too many turns");
  }

  /** whole: more than max is refused. Otherwise reading just stops there. */
  static byte[] read(InputStream i, int max, boolean whole) throws IOException {
    ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384]; int n, cap = whole ? max + 1 : max;
    while (o.size() < cap && (n = i.read(b, 0, Math.min(b.length, cap - o.size()))) > 0) o.write(b, 0, n);
    if (whole && (o.size() > max || o.size() == 0)) throw new IOException(o.size() == 0 ? "empty" : "too big");
    return o.toByteArray();
  }
}
