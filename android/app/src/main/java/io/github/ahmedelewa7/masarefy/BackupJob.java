package io.github.ahmedelewa7.masarefy;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Sends a backup that couldn't go out, as soon as there is internet, even if the app is closed or the phone restarted. */
public class BackupJob extends JobService {
    private static final int ID = 1;

    static void whenOnline(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(ID) != null) return;
        js.schedule(new JobInfo.Builder(ID, new ComponentName(c, BackupJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(60_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true)
                .build());
    }

    @Override public boolean onStartJob(JobParameters p) {
        Store.retry(this, () -> jobFinished(p, !Store.OK.equals(Store.state(this))));
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) {
        return true;
    }
}
