/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge and is licensed under the GNU Affero
    General Public License, version 3 or later. */
package nodomain.freeyourgadget.gadgetbridge.activities

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.MaterialToolbar
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.SelfHostedHealthPreferencesActivity
import io.github.readmehealthmcp.alarm.PhoneAlarmReceiver
import org.json.JSONObject

class PhoneAlarmHistoryActivity : AppCompatActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val nextRefresh = Runnable { refreshHistory(showSpinner = false) }
    private val clockTime = DateTimeFormatter.ofPattern("HH:mm")
    private lateinit var dateFormat: DateTimeFormatter
    private lateinit var refresh: SwipeRefreshLayout
    private lateinit var connection: TextView
    private lateinit var message: TextView
    private lateinit var records: LinearLayout
    private var visible = false
    private var loading = false
    private var shownRecords = emptyList<AlarmEntry>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_phone_alarm_history)
        window.statusBarColor = color(R.color.heartbeat_background)
        window.navigationBarColor = color(R.color.heartbeat_background)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        dateFormat = DateTimeFormatter.ofPattern(getString(R.string.readme_clock_history_date_pattern))
        findViewById<MaterialToolbar>(R.id.alarm_history_toolbar).setNavigationOnClickListener { finish() }
        findViewById<View>(R.id.alarm_history_settings).setOnClickListener {
            startActivity(Intent(this, SelfHostedHealthPreferencesActivity::class.java)
                .putExtra(SelfHostedHealthPreferencesActivity.EXTRA_SHOW_ALARM_RECEIVER, true))
        }
        connection = findViewById(R.id.alarm_history_connection)
        message = findViewById(R.id.alarm_history_message)
        records = findViewById(R.id.alarm_history_records)
        refresh = findViewById(R.id.alarm_history_refresh)
        refresh.setColorSchemeResources(R.color.primary_light)
        refresh.setOnRefreshListener { refreshHistory(showSpinner = true) }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        refreshHistory(showSpinner = shownRecords.isEmpty())
    }

    override fun onStop() {
        visible = false
        ui.removeCallbacks(nextRefresh)
        super.onStop()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun refreshHistory(showSpinner: Boolean) {
        if (loading) return
        loading = true
        ui.removeCallbacks(nextRefresh)
        refresh.isRefreshing = showSpinner
        executor.execute {
            val result = runCatching {
                PhoneAlarmReceiver.history(this)
            }
            runOnUiThread {
                loading = false
                if (!visible || isDestroyed) return@runOnUiThread
                refresh.isRefreshing = false
                val history = result.getOrNull()
                connection.setText(when {
                    !PhoneAlarmReceiver.enabled(this) -> R.string.readme_clock_history_disabled
                    !Settings.canDrawOverlays(this) -> R.string.readme_clock_history_permission_needed
                    history?.optBoolean("receiver_online") == true -> R.string.readme_clock_history_online
                    else -> R.string.readme_clock_history_offline
                })
                when {
                    history != null -> render(history)
                    result.exceptionOrNull()?.message in setOf("alarm_history_not_configured", "alarm_history_forbidden") ->
                        showMessage(R.string.readme_clock_history_not_configured)
                    result.isFailure -> showMessage(R.string.readme_clock_history_unavailable)
                    else -> {
                        shownRecords = emptyList()
                        records.removeAllViews()
                        showMessage(R.string.readme_clock_history_unpaired)
                    }
                }
                ui.postDelayed(nextRefresh, 15_000L)
            }
        }
    }

    private fun render(history: JSONObject) {
        val requests = history.optJSONArray("requests")
        val entries = if (requests == null) emptyList() else (0 until requests.length())
            .mapNotNull { requests.optJSONObject(it)?.let { row -> AlarmEntry.fromJson(row) } }
        if (entries == shownRecords && entries.isNotEmpty()) {
            message.visibility = View.GONE
            return
        }
        shownRecords = entries
        records.removeAllViews()
        if (entries.isEmpty()) {
            showMessage(R.string.readme_clock_history_empty)
            return
        }
        message.visibility = View.GONE
        entries.groupBy { it.submittedAt.toLocalDate() }.forEach { (date, sameDay) ->
            val heading = TextView(this).apply {
                text = dayLabel(date)
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(color(R.color.readme_clock_meta))
                setPadding(dp(4), dp(12), 0, dp(9))
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
            }
            records.addView(heading)
            sameDay.forEach(::addEntry)
        }
    }

    private fun addEntry(entry: AlarmEntry) {
        val row = layoutInflater.inflate(R.layout.item_phone_alarm_history, records, false)
        row.findViewById<TextView>(R.id.alarm_history_ring_time).apply {
            text = entry.alarmAt.format(clockTime)
            contentDescription = getString(R.string.readme_clock_history_rings_at, text)
        }
        row.findViewById<TextView>(R.id.alarm_history_ring_day).apply {
            val ringDay = entry.alarmAt.toLocalDate()
            text = dayLabel(ringDay)
            visibility = if (ringDay == entry.submittedAt.toLocalDate()) View.GONE else View.VISIBLE
        }
        row.findViewById<TextView>(R.id.alarm_history_label).apply {
            text = entry.label
            visibility = if (entry.label.isBlank()) View.GONE else View.VISIBLE
        }
        row.findViewById<TextView>(R.id.alarm_history_sender).setText(entry.source.ifBlank { getString(R.string.readme_clock_history_agent) })
        val submitted = entry.submittedAt.format(clockTime)
        val receipt = entry.receiptAt
        row.findViewById<TextView>(R.id.alarm_history_receipt).text =
            if (entry.state == "scheduled" && receipt != null) {
                val received = if (receipt.toLocalDate() == entry.submittedAt.toLocalDate()) receipt.format(clockTime)
                else "${receipt.format(dateFormat)} ${receipt.format(clockTime)}"
                getString(R.string.readme_clock_history_confirm_time, submitted, received)
            } else getString(R.string.readme_clock_history_submit_time, submitted)
        val (status, tint) = when (entry.state) {
            "scheduled" -> R.string.readme_clock_history_confirmed to R.color.readme_clock_confirmed
            "handed_off" -> R.string.readme_clock_history_handed_off to R.color.readme_clock_handed_off
            "pending" -> R.string.readme_clock_history_pending to R.color.readme_clock_meta
            "failed" -> R.string.readme_clock_history_failed to R.color.readme_clock_failed
            "cancelled" -> R.string.readme_clock_history_cancelled to R.color.readme_clock_meta
            else -> R.string.readme_clock_history_unconfirmed to R.color.readme_clock_unconfirmed
        }
        row.findViewById<TextView>(R.id.alarm_history_state).apply {
            setText(status)
            setTextColor(color(tint))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(ColorUtils.blendARGB(Color.WHITE, color(tint), .12f))
            }
        }
        records.addView(row)
    }

    private fun dayLabel(day: LocalDate): String {
        val today = LocalDate.now()
        return when (day) {
            today -> getString(R.string.readme_clock_history_today)
            today.plusDays(1) -> getString(R.string.readme_clock_history_tomorrow)
            today.minusDays(1) -> getString(R.string.readme_clock_history_yesterday)
            else -> day.format(dateFormat)
        }
    }

    private fun showMessage(reason: Int) {
        message.setText(reason)
        message.visibility = View.VISIBLE
    }

    private fun color(id: Int) = ContextCompat.getColor(this, id)
    private fun dp(size: Int) = (size * resources.displayMetrics.density + 0.5f).toInt()

    private data class AlarmEntry(
        val source: String,
        val state: String,
        val label: String,
        val alarmAt: ZonedDateTime,
        val submittedAt: ZonedDateTime,
        val receiptAt: ZonedDateTime?,
    ) {
        companion object {
            fun fromJson(row: JSONObject): AlarmEntry? {
                val zone = ZoneId.systemDefault()
                fun date(key: String): ZonedDateTime? = row.optLong(key, 0).takeIf { it > 0 }
                    ?.let { Instant.ofEpochSecond(it).atZone(zone) }
                return AlarmEntry(
                    row.optString("source"), row.optString("state"), row.optString("label"),
                    date("alarm_at") ?: return null, date("created_at") ?: return null, date("receipt_at"),
                )
            }
        }
    }
}
