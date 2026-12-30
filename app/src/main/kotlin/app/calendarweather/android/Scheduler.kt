package app.calendarweather.android

import android.content.Context
import android.util.Log
import androidx.work.*
import app.calendarweather.core.Schedule
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Old install(): hourly process_today and daily 01:00 process_future; plus a 15 minute change poll. */
object Scheduler {
    private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun ensure(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork("hourly", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<HourlyWorker>(1, TimeUnit.HOURS).setConstraints(net).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build())
        wm.enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(net).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build())
        Thread {
            // a failure here must neither crash the process nor stay silent; the next app start tries again
            try {
                val pending = wm.getWorkInfosByTag("daily").get().any { !it.state.isFinished }
                if (!pending) scheduleDaily(context, "daily-a")
            } catch (e: Exception) { Log.e(TAG, "could not check or schedule the daily job: ${e.javaClass.simpleName}") }
        }.start()
    }

    /** One-time work with the delay to the next local 01:00. Workers alternate names so a running one is never replaced. */
    fun scheduleDaily(context: Context, name: String) {
        val delay = Schedule.delayUntilNextDailyRun(ZonedDateTime.now())
        WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<DailyWorker>().setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
                .setConstraints(net).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).addTag("daily").setInputData(workDataOf("name" to name)).build())
    }

    fun runNow(context: Context, action: Action) {
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<ActionWorker>().setConstraints(net).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).setInputData(workDataOf("action" to action.name)).build())
    }

    fun syncNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork("sync-now", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(net).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build())
    }
}

/** Reports the real outcome to WorkManager: a failed run is retried with backoff, three attempts at most. */
private suspend fun CoroutineWorker.runAndReport(action: Action): ListenableWorker.Result {
    val r = Runner.run(applicationContext, action)
    return when (r.status) {
        Status.OK, Status.PARTIAL -> ListenableWorker.Result.success()
        Status.NOT_SIGNED_IN -> ListenableWorker.Result.failure()
        Status.FAILED -> if (runAttemptCount < 3) ListenableWorker.Result.retry() else ListenableWorker.Result.failure()
    }
}

class HourlyWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result = runAndReport(Action.HOURLY)
}

class SyncWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result = runAndReport(Action.SYNC)
}

class ActionWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result = runAndReport(Action.valueOf(inputData.getString("action")!!))
}

class DailyWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val next = if (inputData.getString("name") == "daily-a") "daily-b" else "daily-a"
        Scheduler.scheduleDaily(applicationContext, next) // before the run, so a crash cannot end the chain
        return runAndReport(Action.DAILY)
    }
}
