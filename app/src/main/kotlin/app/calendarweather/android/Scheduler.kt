package app.calendarweather.android

import android.content.Context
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
            PeriodicWorkRequestBuilder<HourlyWorker>(1, TimeUnit.HOURS).setConstraints(net).build())
        wm.enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(net).build())
        Thread {
            val pending = wm.getWorkInfosByTag("daily").get().any { !it.state.isFinished }
            if (!pending) scheduleDaily(context, "daily-a")
        }.start()
    }

    /** One-time work with the delay to the next local 01:00. Workers alternate names so a running one is never replaced. */
    fun scheduleDaily(context: Context, name: String) {
        val delay = Schedule.delayUntilNextDailyRun(ZonedDateTime.now())
        WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<DailyWorker>().setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
                .setConstraints(net).addTag("daily").setInputData(workDataOf("name" to name)).build())
    }

    fun runNow(context: Context, action: Action) {
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<ActionWorker>().setConstraints(net).setInputData(workDataOf("action" to action.name)).build())
    }

    fun syncNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork("sync-now", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(net).build())
    }
}

class HourlyWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { Runner.run(applicationContext, Action.HOURLY); return Result.success() }
}

class SyncWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { Runner.run(applicationContext, Action.SYNC); return Result.success() }
}

class ActionWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        Runner.run(applicationContext, Action.valueOf(inputData.getString("action")!!)); return Result.success()
    }
}

class DailyWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val next = if (inputData.getString("name") == "daily-a") "daily-b" else "daily-a"
        Scheduler.scheduleDaily(applicationContext, next) // before the run, so a crash cannot end the chain
        Runner.run(applicationContext, Action.DAILY)
        return Result.success()
    }
}
