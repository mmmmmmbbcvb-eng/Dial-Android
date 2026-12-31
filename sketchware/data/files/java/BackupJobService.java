package com.my.dial;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** The weekly job: writes one backup in the background, then tells the system it is done. */
public class BackupJobService extends JobService {

    @Override
    public boolean onStartJob(final JobParameters params) {
        if (!BackupManager.enabled(this)) return false;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    BackupManager.writeBackup(BackupJobService.this);
                } catch (Throwable ignored) {
                }
                jobFinished(params, false);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
