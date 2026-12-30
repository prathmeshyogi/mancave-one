package com.mancave.one;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Once a day the phone calls this to look for a new version. The work is in Update. */
public class UpdateJob extends JobService {
  @Override public boolean onStartJob(JobParameters j) {
    new Thread(() -> { try { Update.look(getApplicationContext(), false); } finally { jobFinished(j, false); } }).start();
    return true;
  }
  @Override public boolean onStopJob(JobParameters j) { return false; }
}
