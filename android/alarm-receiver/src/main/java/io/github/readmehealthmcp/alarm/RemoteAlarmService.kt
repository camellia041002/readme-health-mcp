/* Copyright (C) 2026 Gadgetbridge contributors. Licensed under AGPL-3.0-or-later. */
package io.github.readmehealthmcp.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.IBinder
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.random.Random

class RemoteAlarmService : Service() {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!enabled(this) || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(
                CHANNEL, getString(R.string.phone_alarm_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val open = NativeClockAlarms.clockIntent(this, AlarmClock.ACTION_SHOW_ALARMS)
            ?: packageManager.getLaunchIntentForPackage(packageName)
        val show = open?.let { PendingIntent.getActivity(this, 0, it,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) }
        startForeground(6511, NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.phone_alarm_listening))
            .setContentIntent(show).setOngoing(true).setSilent(true).build())
        running = true
        executor.execute(::listen)
        return START_STICKY
    }

    private fun listen() {
        val transport = AlarmTransport(this)
        var results = JSONArray()
        var previousScope: String? = null
        var backoff = 2_000L
        var connected = false
        var probe = false
        while (running && enabled(this)) {
            val connection = runCatching(PhoneAlarmReceiver::connection).getOrNull() ?: break
            val journal = getSharedPreferences("phone_alarm_requests_" + connection.scope, MODE_PRIVATE)
            if (previousScope != connection.scope) {
                previousScope = connection.scope
                results = pendingReceipts(journal)
            }
            try {
                val ready = Settings.canDrawOverlays(this)
                val body = JSONObject().put("wait_seconds", if (ready && !probe && results.length() == 0) 18 else 0)
                    .put("ready", ready).put("native_clock", true).put("results", results)
                    .put("clock", JSONObject().put("next_alarm_at", NativeClockAlarms.nextAlarmAt(this) ?: JSONObject.NULL))
                val commands = transport.poll(connection, body)
                acknowledgeReceipts(journal, results)
                if (!running || !enabled(this) || !ready) break
                if (!connected) Log.i("ReadMeClockLink", "ReadMe alarm receiver connected")
                connected = true
                probe = false
                val next = JSONArray()
                for (index in 0 until commands.length()) {
                    if (!running || !enabled(this)) break
                    val receipt = handle(journal, commands.getJSONObject(index))
                    next.put(receipt)
                    Log.i("ReadMeClockLink", "Clock receipt state=${receipt.optString("state")} detail=${receipt.optString("detail")}")
                }
                results = if (next.length() == 0 && results.length() > 0) pendingReceipts(journal) else next
                backoff = 2_000L
            } catch (_: InterruptedException) {
                break
            } catch (failure: Exception) {
                if (!running) break
                connected = false
                probe = true
                val cause = failure.cause ?: failure
                val code = cause.message?.takeIf { it.matches(Regex("remote_alarm_[a-z_]+")) }
                    ?: cause.javaClass.simpleName
                Log.w("ReadMeClockLink", "ReadMe alarm receiver reconnecting: $code")
                try {
                    Thread.sleep(backoff + Random.nextLong(500))
                } catch (_: InterruptedException) {
                    break
                }
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        }
        stopSelf()
    }

    private fun handle(journal: SharedPreferences, command: JSONObject): JSONObject {
        val id = UUID.fromString(command.getString("command_id")).toString()
        journal.getString(id, null)?.let { return JSONObject(it).getJSONObject("result") }
        val now = Instant.now()
        val at = Instant.ofEpochSecond(command.getLong("alarm_at"))
        if (now.epochSecond >= command.getLong("deliver_until") ||
            !NativeClockAlarms.isNextOccurrence(now, at, ZoneId.systemDefault())) {
            return result(id, "failed", "outside_clock_window")
        }
        if (!Settings.canDrawOverlays(this)) return result(id, "failed", "clock_permission")
        val clock = NativeClockAlarms.clockIntent(this, AlarmClock.ACTION_SET_ALARM)
            ?: return result(id, "failed", "clock_unavailable")
        val editor = journal.edit()
        val oldest = now.minusSeconds(172_800L).epochSecond
        journal.all.forEach { (key, stored) ->
            if (stored is String && JSONObject(stored).optLong("at") < oldest) editor.remove(key)
        }
        // Journal before launching the Clock so a lost response cannot create a second alarm.
        val uncertain = result(id, "failed", "clock_unconfirmed")
        if (!editor.putString(id, entry(now, uncertain)).commit()) return uncertain
        val outcome = NativeClockAlarms.setAlarm(this, clock, at, command.optString("label"))
        val response = result(id, outcome.state, outcome.detail)
        journal.edit().putString(id, entry(now, response)).commit()
        return response
    }

    private fun pendingReceipts(journal: SharedPreferences): JSONArray = JSONArray(journal.all.values.asSequence()
        .filterIsInstance<String>()
        .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
        .filter { it.optBoolean(PENDING_UPLOAD) }
        .mapNotNull { it.optJSONObject("result") }
        .take(12)
        .toList())

    private fun acknowledgeReceipts(journal: SharedPreferences, results: JSONArray) {
        if (results.length() == 0) return
        val editor = journal.edit()
        for (index in 0 until results.length()) {
            val id = results.getJSONObject(index).getString("command_id")
            val stored = journal.getString(id, null) ?: continue
            val entry = JSONObject(stored)
            if (entry.remove(PENDING_UPLOAD) != null) editor.putString(id, entry.toString())
        }
        editor.apply()
    }

    private fun entry(now: Instant, result: JSONObject) =
        JSONObject().put("at", now.epochSecond).put("result", result).put(PENDING_UPLOAD, true).toString()

    private fun result(id: String, state: String, detail: String?) =
        JSONObject().put("command_id", id).put("state", state).put("detail", detail ?: JSONObject.NULL)

    override fun onDestroy() {
        running = false
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "readme_remote_alarm_status"
        private const val PREFS = "readme_remote_alarms"
        private const val ENABLED = "enabled"
        private const val PENDING_UPLOAD = "pending_upload"

        fun enabled(context: Context) = context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(ENABLED, false)

        fun setEnabled(context: Context, checked: Boolean) {
            context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(ENABLED, checked).apply()
            if (checked) {
                startIfEnabled(context)
            } else {
                RemoteAlarmRecoveryWorker.cancel(context)
                context.stopService(Intent(context, RemoteAlarmService::class.java))
            }
        }

        @JvmStatic
        fun startIfEnabled(context: Context) {
            if (!enabled(context)) return
            RemoteAlarmRecoveryWorker.schedule(context)
            requestStart(context)
        }

        internal fun requestStart(context: Context): Boolean {
            if (!enabled(context) || !Settings.canDrawOverlays(context) ||
                runCatching(PhoneAlarmReceiver::connection).getOrNull() == null) return true
            return runCatching {
                ContextCompat.startForegroundService(context, Intent(context, RemoteAlarmService::class.java))
            }.onFailure {
                Log.w("ReadMeClockLink", "ReadMe alarm receiver start deferred: ${it.javaClass.simpleName}")
            }.isSuccess
        }
    }
}

class RemoteClockStartupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            RemoteAlarmService.startIfEnabled(context)
        }
    }
}
