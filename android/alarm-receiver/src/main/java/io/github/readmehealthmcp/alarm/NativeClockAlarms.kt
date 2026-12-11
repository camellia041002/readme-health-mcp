/* Copyright (C) 2026 Gadgetbridge contributors. Licensed under AGPL-3.0-or-later. */
package io.github.readmehealthmcp.alarm

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import java.time.Instant
import java.time.ZoneId

internal object NativeClockAlarms {
    data class Outcome(val state: String, val detail: String? = null)

    fun isNextOccurrence(now: Instant, at: Instant, zone: ZoneId): Boolean {
        val requested = at.atZone(zone)
        val sameDay = now.atZone(zone).toLocalDate().atTime(requested.toLocalTime()).atZone(zone)
        val next = if (sameDay.toInstant().isAfter(now)) sameDay
        else sameDay.toLocalDate().plusDays(1).atTime(requested.toLocalTime()).atZone(zone)
        return next.toInstant() == at
    }

    fun clockIntent(context: Context, action: String): Intent? {
        val intent = Intent(action)
        val handler = intent.resolveActivity(context.packageManager)?.takeUnless { it.packageName == "android" }
            ?: return null
        return intent.setComponent(handler).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun nextAlarmAt(context: Context): Long? {
        val clockPackage = clockIntent(context, AlarmClock.ACTION_SET_ALARM)?.component?.packageName ?: return null
        val next = context.getSystemService(AlarmManager::class.java).nextAlarmClock ?: return null
        return if (next.showIntent?.creatorPackage == clockPackage) next.triggerTime / 1000 else null
    }

    fun setAlarm(context: Context, intent: Intent, at: Instant, label: String): Outcome {
        val time = at.atZone(ZoneId.systemDefault())
        val alarms = context.getSystemService(AlarmManager::class.java)
        val before = alarms.nextAlarmClock
        val target = at.toEpochMilli()
        val clockPackage = intent.component?.packageName
        if (before?.triggerTime == target && before.showIntent?.creatorPackage == clockPackage) {
            return Outcome("scheduled", "clock_already_scheduled")
        }
        try {
            // Keep the short-lived API activity out of an existing Clock screen task.
            context.startActivity(intent
                .addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(AlarmClock.EXTRA_HOUR, time.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        } catch (_: RuntimeException) {
            return Outcome("failed", "clock_unavailable")
        }

        // Android exposes only the next alarm. An earlier alarm can hide the new one from this check.
        repeat(8) {
            val next = alarms.nextAlarmClock
            if (next?.triggerTime == target && next.showIntent?.creatorPackage == clockPackage) {
                return Outcome("scheduled")
            }
            try {
                Thread.sleep(250)
            } catch (_: InterruptedException) {
                return Outcome("scheduled", "clock_handoff")
            }
        }
        return Outcome("scheduled", "clock_handoff")
    }
}
