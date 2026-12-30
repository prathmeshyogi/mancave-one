package com.mancave.one;

import android.net.Uri;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.regex.Pattern;

/** Album covers come from Spotify once, then live on the phone: no internet needed and nothing asked twice. */
final class Covers {
  private static final Pattern HOSTS = Pattern.compile("(?:[a-z0-9-]+\\.)*(?:scdn\\.co|spotifycdn\\.com)");
  private static final int MAX = 4 << 20;
  private final File dir;
  Covers(File dir) { this.dir = dir; dir.mkdirs(); }

  boolean wants(Uri u) { return "https".equals(u.getScheme()) && u.getHost() != null && HOSTS.matcher(u.getHost()).matches(); }

  WebResourceResponse get(Uri u) {
    try {
      StringBuilder n = new StringBuilder();
      for (byte b : MessageDigest.getInstance("SHA-256").digest(u.toString().getBytes(StandardCharsets.UTF_8))) n.append(String.format("%02x", b));
      File f = new File(dir, n.toString());
      byte[] body = f.exists() ? Files.readAllBytes(f.toPath()) : fetch(u);
      if (!f.exists()) Store.writeSafely(f, body);
      WebResourceResponse r = new WebResourceResponse("image/jpeg", null, new ByteArrayInputStream(body));
      r.setResponseHeaders(Collections.singletonMap("Cache-Control", "private, max-age=31536000"));
      return r;
    } catch (Exception e) {
      return new WebResourceResponse("text/plain", "utf-8", 504, "No answer", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }
  }

  private static byte[] fetch(Uri u) throws Exception {
    HttpURLConnection c = (HttpURLConnection) new URL(u.toString()).openConnection();
    try {
      c.setConnectTimeout(8000); c.setReadTimeout(8000); c.setInstanceFollowRedirects(false);
      if (c.getResponseCode() != 200 || !String.valueOf(c.getContentType()).startsWith("image/")) throw new java.io.IOException("no cover");
      ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384]; int n;
      try (InputStream i = c.getInputStream()) { while ((n = i.read(b)) > 0) { o.write(b, 0, n); if (o.size() > MAX) throw new java.io.IOException("too big"); } }
      return o.toByteArray();
    } finally { c.disconnect(); }
  }
}