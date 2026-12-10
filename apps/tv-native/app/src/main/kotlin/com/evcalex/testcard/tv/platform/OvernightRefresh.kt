package com.evcalex.testcard.tv.platform

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.evcalex.testcard.core.importing.nextOvernight
import com.evcalex.testcard.core.nowMs
import com.evcalex.testcard.tv.TestcardApp
import com.evcalex.testcard.tv.refreshAll
import com.evcalex.testcard.tv.ui.home.movieShelves
import com.evcalex.testcard.tv.ui.home.seriesShelves
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Refreshes every source at about four in the morning, while the TV sits in standby, so opening the app never waits on an
 * import and the lists are never a day old. Android's own job scheduler wakes the app for it: nothing runs in between.
 */
object OvernightRefresh {
    private const val JOB_ID = 4_004

    /** Asks for the next overnight run. [replace] false leaves one already asked for alone (a launch asks every time). */
    fun schedule(context: Context, replace: Boolean) {
        val jobs = context.getSystemService(JobScheduler::class.java) ?: return
        if (!replace && jobs.getPendingJob(JOB_ID) != null) return
        val wait = Math.max(0L, nextOvernight(nowMs()) - nowMs())
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, OvernightRefreshJob::class.java))
            .setMinimumLatency(wait)
            // Within two hours of four, network or not: a provider that cannot be reached is just a failed refresh, kept on its source.
            .setOverrideDeadline(wait + 2 * 60 * 60 * 1000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            // Kept across a restart of the TV.
            .setPersisted(true)
            .build()
        runCatching { jobs.schedule(job) }
    }

    fun cancel(context: Context) {
        context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
    }
}

class OvernightRefreshJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = (application as TestcardApp).controller
        work = app.scope.launch {
            try {
                withTimeoutOrNull(RUN_FOR_MS) {
                    while (!app.ready) delay(200)
                    if (!app.autoRefresh) return@withTimeoutOrNull
                    app.refreshAll()
                    // The new catalogue's Home rows are built now, so the first launch after does not rank it all again.
                    app.settle()
                    val sourceId = app.sourcePick?.takeIf { id -> app.sources.any { it.id == id } }
                    runCatching { app.movieShelves(sourceId) }
                    runCatching { app.seriesShelves(sourceId) }
                    // They are saved in the background: give that a moment before the app may be put away again.
                    delay(3_000)
                }
            } finally {
                jobFinished(params, false)
                if (app.autoRefresh) OvernightRefresh.schedule(applicationContext, replace = true)
            }
        }
        return true
    }

    /** Android wants the time back (the TV was woken, say): the imports carry on in the app; only the wait for them stops. */
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }

    private companion object {
        const val RUN_FOR_MS = 45L * 60 * 1000
    }
}
