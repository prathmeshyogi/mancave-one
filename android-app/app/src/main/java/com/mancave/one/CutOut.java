package com.mancave.one;

import android.content.Context;
import android.graphics.Bitmap;

/** Takes the background out of a photo, on the phone itself. The tool is only in builds made with it (app\src\cutout); without it nothing in the app offers this. */
abstract class CutOut {
  /** cut: the thing alone, trimmed; or null, and then why: "none" nothing found, "wait" the phone is still fetching the tool, "fail". */
  interface Done { void end(Bitmap cut, String why); }
  abstract void cut(Bitmap photo, Done done);

  private static final String TOOL = "com.mancave.one.GoogleCut";
  private static CutOut one;
  static boolean here() { try { Class.forName(TOOL, false, CutOut.class.getClassLoader()); return true; } catch (ClassNotFoundException | LinkageError e) { return false; } }
  static synchronized CutOut of(Context c) throws ReflectiveOperationException { if (one == null) one = (CutOut) Class.forName(TOOL).getDeclaredConstructor(Context.class).newInstance(c.getApplicationContext()); return one; }
}