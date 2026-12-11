/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge and is licensed under the GNU Affero
    General Public License, version 3 or later. */
package io.github.readmehealthmcp.alarm

import android.content.Context
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.QuicOptions
import android.net.http.UploadDataProvider
import android.net.http.UploadDataSink
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.HttpsURLConnection

internal class AlarmTransport(context: Context) {
    private val appContext = context.applicationContext
    private var useSharedAlarmConnection = false

    fun poll(connection: AlarmConnection, body: JSONObject): JSONArray {
        val url = URL(connection.serverUrl + "/api/phone-alarms/v1/poll")
        val headers = mapOf("Authorization" to "Bearer ${connection.deviceToken}")
        val timeoutSeconds = if (body.optInt("wait_seconds") > 0) ALARM_TIMEOUT_SECONDS else 10
        val response = postAlarmPoll(url, body.toString(), headers, timeoutSeconds)
        if (response.code !in 200..299) throw IOException("remote_alarm_${category(response.code)}")
        return JSONObject(response.body).getJSONArray("commands")
    }

    private fun postAlarmPoll(url: URL, body: String, headers: Map<String, String>, timeoutSeconds: Int): HttpResponse {
        if (Build.VERSION.SDK_INT >= 34 && !useSharedAlarmConnection) {
            try {
                return PlatformHttpEngine.postAlarm(appContext, url, body, headers, timeoutSeconds.toLong())
            } catch (failure: Exception) {
                if (failure !is ExecutionException && failure !is TimeoutException) throw failure
                useSharedAlarmConnection = true
                Log.i(TAG, "Alarm receiver switched to the alternate HTTPS transport")
            }
        }
        return try {
            postJson(url.toString(), body, headers, readTimeoutMillis = timeoutSeconds * 1_000, connectTimeoutMillis = 8_000)
        } catch (failure: IOException) {
            useSharedAlarmConnection = false
            throw failure
        }
    }

    fun history(connection: AlarmConnection): JSONObject {
        val response = getJson(connection.serverUrl + "/api/phone-alarms/v1/history",
            mapOf("Authorization" to "Bearer ${connection.deviceToken}"), timeoutMillis = 8_000)
        if (response.code !in 200..299) throw IOException("alarm_history_${category(response.code)}")
        return JSONObject(response.body)
    }

    private fun getJson(url: String, headers: Map<String, String>, timeoutMillis: Int = TIMEOUT_MILLIS): HttpResponse {
        val parsedUrl = URL(url)
        require(parsedUrl.protocol == "https" || parsedUrl.protocol == "http")
        val connection = if (Build.VERSION.SDK_INT >= 34) PlatformHttpEngine.open(appContext, parsedUrl)
        else parsedUrl.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            headers.forEach(connection::setRequestProperty)
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            return HttpResponse(code, stream?.use(::readBounded) ?: "")
        } finally {
            connection.disconnect()
        }
    }

    private fun postJson(url: String, body: String, headers: Map<String, String>,
                         readTimeoutMillis: Int = TIMEOUT_MILLIS, connectTimeoutMillis: Int = TIMEOUT_MILLIS): HttpResponse {
        val parsedUrl = URL(url)
        require(parsedUrl.protocol == "https" || parsedUrl.protocol == "http")
        val connection = if (Build.VERSION.SDK_INT >= 34) {
            PlatformHttpEngine.open(appContext, parsedUrl)
        } else {
            parsedUrl.openConnection() as HttpURLConnection
        }
        try {
            require(connection is HttpsURLConnection || parsedUrl.protocol == "http" || Build.VERSION.SDK_INT >= 34)
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.doOutput = true
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            headers.forEach(connection::setRequestProperty)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            return HttpResponse(code, stream?.use(::readBounded) ?: "")
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(input: java.io.InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (output.size() < MAX_RESPONSE_BYTES) {
            val count = input.read(buffer, 0, minOf(buffer.size, MAX_RESPONSE_BYTES - output.size()))
            if (count < 0) break
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private data class HttpResponse(val code: Int, val body: String)

    @RequiresApi(34)
    private object PlatformHttpEngine {
        private val engines = ConcurrentHashMap<String, HttpEngine>()
        private val alarmEngines = ConcurrentHashMap<String, HttpEngine>()
        private val alarmCallbacks = Executors.newSingleThreadExecutor()

        private fun engine(context: Context, url: URL): HttpEngine =
            engines.computeIfAbsent(url.host) { host ->
                HttpEngine.Builder(context)
                    .setEnableHttp2(true)
                    .setEnableQuic(true)
                    .setQuicOptions(QuicOptions.Builder().addAllowedQuicHost(host).build())
                    .addQuicHint(host, url.port.takeIf { it > 0 } ?: url.defaultPort, url.port.takeIf { it > 0 } ?: url.defaultPort)
                    .build()
            }

        fun open(context: Context, url: URL): HttpURLConnection =
            engine(context, url).openConnection(url) as HttpURLConnection

        fun postAlarm(context: Context, url: URL, body: String, headers: Map<String, String>,
                      timeoutSeconds: Long): HttpResponse {
            val result = CompletableFuture<HttpResponse>()
            val bytes = ByteArrayOutputStream()
            val upload = ByteBuffer.wrap(body.toByteArray(Charsets.UTF_8))
            val callback = object : UrlRequest.Callback {
                override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, location: String) {
                    result.complete(HttpResponse(info.httpStatusCode, ""))
                    request.cancel()
                }

                override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                    request.read(ByteBuffer.allocateDirect(4096))
                }

                override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, buffer: ByteBuffer) {
                    buffer.flip()
                    if (bytes.size() + buffer.remaining() > MAX_RESPONSE_BYTES) {
                        result.completeExceptionally(IOException("remote_alarm_response_too_large"))
                        request.cancel()
                        return
                    }
                    val chunk = ByteArray(buffer.remaining())
                    buffer.get(chunk)
                    bytes.write(chunk)
                    buffer.clear()
                    request.read(buffer)
                }

                override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                    result.complete(HttpResponse(info.httpStatusCode, bytes.toString(Charsets.UTF_8.name())))
                }

                override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) {
                    result.completeExceptionally(error)
                }

                override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                    result.cancel(false)
                }
            }
            val provider = object : UploadDataProvider() {
                override fun getLength() = upload.capacity().toLong()

                override fun read(sink: UploadDataSink, destination: ByteBuffer) {
                    val length = minOf(upload.remaining(), destination.remaining())
                    val chunk = ByteArray(length)
                    upload.get(chunk)
                    destination.put(chunk)
                    sink.onReadSucceeded(false)
                }

                override fun rewind(sink: UploadDataSink) {
                    upload.rewind()
                    sink.onRewindSucceeded()
                }
            }
            // Use TCP for idle requests so a suspended QUIC connection cannot hold up delivery.
            val transport = alarmEngines.computeIfAbsent(url.host) {
                HttpEngine.Builder(context).setEnableHttp2(true).setEnableQuic(false).build()
            }
            val builder = transport.newUrlRequestBuilder(url.toString(), alarmCallbacks, callback)
                .setHttpMethod("POST")
                .setCacheDisabled(true)
                .setUploadDataProvider(provider, alarmCallbacks)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json")
            headers.forEach(builder::addHeader)
            val request = builder.build()
            request.start()
            try {
                return result.get(timeoutSeconds, TimeUnit.SECONDS)
            } finally {
                if (!result.isDone) request.cancel()
            }
        }
    }

    companion object {
        private const val TAG = "PhoneAlarmTransport"
        private const val TIMEOUT_MILLIS = 15_000
        private const val ALARM_TIMEOUT_SECONDS = 28
        private const val MAX_RESPONSE_BYTES = 64 * 1024
        private fun category(code: Int) = when (code) {
            401 -> "unauthorized"
            403 -> "forbidden"
            404 -> "not_configured"
            409 -> "conflict"
            in 500..599 -> "temporary_server_error"
            else -> "http_error"
        }
    }
}
