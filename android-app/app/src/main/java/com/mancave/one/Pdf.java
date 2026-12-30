package com.mancave.one;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A PDF of photos, one a page. Android's own writer keeps photos unpacked, which makes many megabytes a page; here each stays a JPEG. */
final class Pdf implements Closeable {
  private static final int LONG = 1800, QUALITY = 80, WIDE = 595; // 595 points is the width of A4
  private final OutputStream out;
  private final List<Long> at = new ArrayList<>(); // where each object starts. 1 is the catalogue, 2 the list of pages
  private final List<Integer> kids = new ArrayList<>();
  private long pos;

  Pdf(OutputStream out) throws IOException {
    this.out = out; at.add(0L); at.add(0L);
    put("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
  }

  private void put(byte[] b) throws IOException { out.write(b); pos += b.length; }
  private void put(String s) throws IOException { put(s.getBytes(StandardCharsets.ISO_8859_1)); }
  private int begin() throws IOException { at.add(pos); int n = at.size(); put(n + " 0 obj\n"); return n; }

  void page(byte[] picture) throws IOException {
    Bitmap b = BitmapFactory.decodeByteArray(picture, 0, picture.length); if (b == null) throw new IOException("a page could not be read");
    float k = Math.min(1f, LONG / (float) Math.max(b.getWidth(), b.getHeight()));
    if (k < 1) { Bitmap s = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true); if (s != b) b.recycle(); b = s; }
    int w = b.getWidth(), h = b.getHeight(), tall = Math.max(1, Math.round(WIDE * (float) h / w));
    ByteArrayOutputStream j = new ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, QUALITY, j); b.recycle();
    int img = begin();
    put(String.format(Locale.US, "<</Type/XObject/Subtype/Image/Width %d/Height %d/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length %d>>\nstream\n", w, h, j.size()));
    put(j.toByteArray()); put("\nendstream\nendobj\n");
    String draw = String.format(Locale.US, "q %d 0 0 %d 0 0 cm /P Do Q", WIDE, tall);
    int ink = begin(); put("<</Length " + draw.length() + ">>\nstream\n" + draw + "\nendstream\nendobj\n");
    kids.add(begin());
    put(String.format(Locale.US, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 %d %d]/Resources<</XObject<</P %d 0 R>>>>/Contents %d 0 R>>\nendobj\n", WIDE, tall, img, ink));
  }

  @Override public void close() throws IOException {
    try {
      at.set(0, pos); put("1 0 obj\n<</Type/Catalog/Pages 2 0 R>>\nendobj\n");
      StringBuilder s = new StringBuilder(); for (int n : kids) s.append(n).append(" 0 R ");
      at.set(1, pos); put("2 0 obj\n<</Type/Pages/Count " + kids.size() + "/Kids[" + s + "]>>\nendobj\n");
      long table = pos; put("xref\n0 " + (at.size() + 1) + "\n0000000000 65535 f \n");
      for (long p : at) put(String.format(Locale.US, "%010d 00000 n \n", p));
      put("trailer\n<</Size " + (at.size() + 1) + "/Root 1 0 R>>\nstartxref\n" + table + "\n%%EOF\n");
    } finally { out.close(); }
  }
}