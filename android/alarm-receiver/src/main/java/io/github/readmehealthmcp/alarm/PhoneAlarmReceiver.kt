/* Copyright (C) 2026 Gadgetbridge contributors. Licensed under AGPL-3.0-or-later. */
package io.github.readmehealthmcp.alarm

import android.content.Context
import java.net.URI
import java.security.MessageDigest
import org.json.JSONObject

/** The host app owns pairing and secure storage for this credential. */
class AlarmConnection(serverUrl: String, val deviceToken: String) {
    val serverUrl = serverUrl.trim().trimEnd('/')

    init {
        val uri = URI(this.serverUrl)
        require(uri.host != null && uri.userInfo == null && uri.path.isEmpty() &&
                uri.rawQuery == null && uri.rawFragment == null)
        require(uri.scheme == "https" || (uri.scheme == "http" &&
                uri.host in setOf("localhost", "127.0.0.1", "[::1]", "10.0.2.2")))
        require(deviceToken.isNotBlank())
    }

    internal val scope = MessageDigest.getInstance("SHA-256")
        .digest(("${this.serverUrl}\u0000$deviceToken").toByteArray())
        .joinToString("") { "%02x".format(it) }
}

fun interface AlarmConnectionProvider {
    fun load(): AlarmConnection?
}

object PhoneAlarmReceiver {
    @Volatile private var provider: AlarmConnectionProvider? = null

    /** Set in Application.onCreate, so background starts can also load a pairing. */
    @JvmStatic
    fun configure(connectionProvider: AlarmConnectionProvider) {
        provider = connectionProvider
    }

    internal fun connection(): AlarmConnection? = provider?.load()

    @JvmStatic
    fun enabled(context: Context): Boolean = RemoteAlarmService.enabled(context)

    @JvmStatic
    fun setEnabled(context: Context, enabled: Boolean) = RemoteAlarmService.setEnabled(context, enabled)

    @JvmStatic
    fun startIfEnabled(context: Context) = RemoteAlarmService.startIfEnabled(context)

    /** Read the assistant request history, on a background thread. */
    @JvmStatic
    fun history(context: Context): JSONObject? = connection()?.let { AlarmTransport(context).history(it) }
}
