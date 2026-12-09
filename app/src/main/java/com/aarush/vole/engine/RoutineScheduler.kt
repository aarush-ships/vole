package com.aarush.vole.engine

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.aarush.vole.data.db.RoutineEntity
import java.util.concurrent.TimeUnit

object RoutineScheduler {
    private const val UNIQUE_WORK_NAME = "vole_proactive_routines"

    fun sync(ctx: Context, enabledRoutines: List<RoutineEntity>) {
        val wm = WorkManager.getInstance(ctx.applicationContext)
        if (enabledRoutines.isEmpty()) {
            wm.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }
        val minHours = enabledRoutines.minOf { it.intervalHours }.coerceIn(1L, 168L)
        val req = PeriodicWorkRequestBuilder<RoutineWorker>(minHours, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        wm.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            req
        )
    }
}
