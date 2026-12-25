package com.virlin.app.platform.agent

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.virlin.app.domain.VirlinGraph
import java.util.concurrent.TimeUnit

/**
 * Uploads the agent summary while Virlin is not on screen: once shortly after the app leaves
 * the foreground (so the paused Focus timer is reflected), and every few hours so the summary
 * stays fresh and the free Supabase project is never paused for inactivity. Does nothing unless
 * the user signed in and switched Connect AI agents on.
 */
class AgentSnapshotWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        VirlinGraph.init(applicationContext)
        AgentLink.init(applicationContext)
        if (!AgentLink.state.value.enabled) return Result.success()
        return if (AgentLink.uploadNow()) Result.success() else Result.retry()
    }

    companion object {
        private const val SOON = "virlin_agent_snapshot_soon"
        private const val PERIODIC = "virlin_agent_snapshot_periodic"
        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun enqueueSoon(context: Context) {
            val request = OneTimeWorkRequestBuilder<AgentSnapshotWorker>()
                .setInitialDelay(3, TimeUnit.SECONDS)
                .setConstraints(network)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
        }

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<AgentSnapshotWorker>(6, TimeUnit.HOURS)
                .setConstraints(network)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancelAll(context: Context) {
            WorkManager.getInstance(context).apply {
                cancelUniqueWork(SOON)
                cancelUniqueWork(PERIODIC)
            }
        }
    }
}
