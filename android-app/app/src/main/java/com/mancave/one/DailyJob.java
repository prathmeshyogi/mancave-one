package com.mancave.one;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** The phone calls this once a day, or at once after "Copy now". The work is in Daily, on a thread of its own that gives way to everything else. */
public class DailyJob extends JobService {
  private final java.util.Map<Integer, java.util.concurrent.atomic.AtomicBoolean> stop = new java.util.concurrent.ConcurrentHashMap<>();
  @Override public boolean onStartJob(JobParameters j) {
    java.util.concurrent.atomic.AtomicBoolean s = new java.util.concurrent.atomic.AtomicBoolean(); stop.put(j.getJobId(), s); boolean anyway = j.getExtras().getBoolean("anyway");
    new Thread(() -> {
      android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
      try { Daily.of(this).run(anyway, s::get); } finally { jobFinished(j, false); }
    }).start();
    return true;
  }
  /** The phone needs the time back. The unfinished file is dropped, the older copies stay, and it is tried again. */
  @Override public boolean onStopJob(JobParameters j) { java.util.concurrent.atomic.AtomicBoolean s = stop.get(j.getJobId()); if (s != null) s.set(true); return true; }
}