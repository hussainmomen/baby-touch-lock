/*
 * Baby Touch Lock
 * Copyright (C) 2026 Davide Micieli
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.babytouchlock

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * Long-running watchdog. A periodic job survives process death, reboots and OEM task killers, so
 * even if everything else is cleared, the saved lock is re-asserted and re-applied within one
 * interval. No notification, no foreground service: a JobScheduler job is invisible.
 */
class RelockJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        if (PreferencesManager.isLocked(this)) {
            PreferencesManager.setLocked(this, true)
            LockKeepAliveService.start(this)
            BabyTouchLockAccessibilityService.instance?.reapplyPersistedLock()
        }
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    companion object {
        private const val JOB_ID = 4701
        private const val INTERVAL_MS = 15 * 60 * 1000L

        fun schedule(context: Context) {
            try {
                val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
                val component = ComponentName(context, RelockJobService::class.java)
                val info = JobInfo.Builder(JOB_ID, component)
                    .setPeriodic(INTERVAL_MS)
                    .setPersisted(true)
                    .setRequiresDeviceIdle(false)
                    .setRequiresCharging(false)
                    .build()
                scheduler.schedule(info)
            } catch (_: Exception) {
            }
        }
    }
}
