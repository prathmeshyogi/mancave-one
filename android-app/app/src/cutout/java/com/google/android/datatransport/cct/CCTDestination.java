package com.google.android.datatransport.cct;

import com.google.android.datatransport.Encoding;
import com.google.android.datatransport.runtime.EncodedDestination;
import java.util.*;

/** An empty stand-in for Google's statistics address. The cut-out tool only starts when this name exists; no sender belongs to it, so nothing is ever sent. */
public final class CCTDestination implements EncodedDestination {
  public static final CCTDestination INSTANCE = new CCTDestination();
  @Override public String getName() { return "cct"; }
  @Override public byte[] getExtras() { return null; }
  @Override public Set<Encoding> getSupportedEncodings() { return new HashSet<>(Arrays.asList(Encoding.of("proto"), Encoding.of("json"))); }
}