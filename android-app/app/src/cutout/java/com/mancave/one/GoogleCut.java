package com.mancave.one;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import com.google.android.gms.common.moduleinstall.*;
import com.google.mlkit.common.MlKit;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.segmentation.subject.*;
import java.nio.FloatBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Google's subject tool. It works on the phone, and only starts the first time it is asked for. The colours stay the photo's own: only see-through is added. */
final class GoogleCut extends CutOut {
  private static final int BIG = 1400; private static final long WAIT = 25000;
  private final Context c; private final SubjectSegmenter tool; private final ExecutorService run = Executors.newSingleThreadExecutor(); private final Handler main = new Handler(Looper.getMainLooper());
  GoogleCut(Context c) { this.c = c; MlKit.initialize(c); tool = SubjectSegmentation.getClient(new SubjectSegmenterOptions.Builder().setExecutor(run).enableForegroundConfidenceMask().build()); }

  @Override void cut(Bitmap photo, Done end) {
    boolean[] over = {false}; Done done = (b, why) -> { synchronized (over) { if (over[0]) return; over[0] = true; } end.end(b, why); };
    ModuleInstallClient k = ModuleInstall.getClient(c);
    k.areModulesAvailable(tool).addOnSuccessListener(r -> {
      if (r.areModulesAvailable()) { twice(photo, done); return; }
      // the phone fetches the tool once, through Google Play. it goes on with that when this gives up waiting
      main.postDelayed(() -> done.end(null, "wait"), WAIT); boolean[] on = {false}; Runnable go = () -> { if (on[0]) return; on[0] = true; synchronized (over) { if (over[0]) return; } twice(photo, done); };
      k.installModules(ModuleInstallRequest.newBuilder().addApi(tool).setListener(s -> { if (s.getInstallState() == ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED) go.run(); }).build())
        .addOnSuccessListener(x -> { if (x.areModulesAlreadyInstalled()) go.run(); }).addOnFailureListener(e -> done.end(null, "wait"));
    }).addOnFailureListener(e -> done.end(null, "fail"));
  }

  /** First to find the thing in the photo, then once more on just that part, enlarged, so the edge is finer. */
  private void twice(Bitmap p, Done done) {
    int w = p.getWidth(), h = p.getHeight();
    mask(p, done, m -> {
      int[] b = box(m, w, h); if (b == null) { done.end(null, "none"); return; }
      int gap = Math.max(8, Math.max(b[2] - b[0], b[3] - b[1]) / 10), x = Math.max(0, b[0] - gap), y = Math.max(0, b[1] - gap), cw = Math.min(w, b[2] + gap + 1) - x, ch = Math.min(h, b[3] + gap + 1) - y;
      float k = Math.min(3f, (float) BIG / Math.max(cw, ch)); Bitmap near = Bitmap.createScaledBitmap(Bitmap.createBitmap(p, x, y, cw, ch), Math.max(1, Math.round(cw * k)), Math.max(1, Math.round(ch * k)), true).copy(Bitmap.Config.ARGB_8888, true);
      int nw = near.getWidth(), nh = near.getHeight();
      mask(near, done, n -> {
        int[] e = box(n, nw, nh); if (e == null) { done.end(null, "none"); return; }
        int[] px = new int[nw * nh]; near.getPixels(px, 0, nw, 0, 0, nw, nh);
        for (int i = 0; i < px.length; i++) px[i] = (px[i] & 0xffffff) | (Math.round(Math.min((px[i] >>> 24) / 255f, Math.max(0, Math.min(1, (n[i] - .4f) / .35f))) * 255) << 24);
        done.end(Bitmap.createBitmap(px, e[1] * nw + e[0], nw, e[2] - e[0] + 1, e[3] - e[1] + 1, Bitmap.Config.ARGB_8888), "");
      });
    });
  }
  private void mask(Bitmap b, Done done, Consumer<float[]> then) {
    tool.process(InputImage.fromBitmap(b, 0)).addOnSuccessListener(run, r -> {
      try { FloatBuffer m = r.getForegroundConfidenceMask(); if (m == null) { done.end(null, "none"); return; } float[] f = new float[b.getWidth() * b.getHeight()]; m.rewind(); m.get(f); then.accept(f); }
      catch (RuntimeException | OutOfMemoryError e) { done.end(null, "fail"); }
    }).addOnFailureListener(e -> done.end(null, "fail"));
  }
  /** The part of the picture that belongs to the thing; null when there is next to nothing. */
  private static int[] box(float[] m, int w, int h) {
    int a = w, b = h, c = -1, d = -1; for (int i = 0; i < m.length; i++) if (m[i] > .5f) { int x = i % w, y = i / w; if (x < a) a = x; if (x > c) c = x; if (y < b) b = y; d = y; }
    return c - a < 8 || d - b < 8 ? null : new int[] {a, b, c, d};
  }
}