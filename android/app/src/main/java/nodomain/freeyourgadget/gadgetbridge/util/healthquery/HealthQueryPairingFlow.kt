/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge and is licensed under the GNU Affero
    General Public License, version 3 or later. */
package nodomain.freeyourgadget.gadgetbridge.util.healthquery

import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal enum class PairingIssue {
    DNS, TIMEOUT, TLS, NETWORK, HOST, EXPIRED, HTTP, RESPONSE, STORAGE
}

// Never attach a response, URL, nested exception or enrollment token to a UI result.
internal class PairingFailure(val issue: PairingIssue, val status: Int? = null) : IOException(issue.name)

internal object HealthQueryPairingFlow {
    fun connect(exchange: () -> HealthQueryConnection, save: (HealthQueryConnection) -> Unit): PairingFailure? {
        val connection = try {
            exchange()
        } catch (failure: PairingFailure) {
            return failure
        } catch (error: Exception) {
            val causes = generateSequence<Throwable>(error) { it.cause }.take(5).toList()
            return PairingFailure(when {
                causes.any { it is SSLException } -> PairingIssue.TLS
                causes.any { it is UnknownHostException } -> PairingIssue.DNS
                causes.any { it is SocketTimeoutException } -> PairingIssue.TIMEOUT
                else -> PairingIssue.NETWORK
            })
        }
        return try {
            save(connection)
            null
        } catch (_: Exception) {
            PairingFailure(PairingIssue.STORAGE)
        }
    }

    fun decode(url: String, status: Int, body: String): HealthQueryConnection {
        val data = runCatching { JSONObject(body) }.getOrNull()
        if (status !in 200..299) {
            val issue = when {
                status == 400 && body.trim() == "Invalid host header" -> PairingIssue.HOST
                status == 401 && data?.opt("detail") ==
                    "Enrollment credential is invalid, expired, or already used" -> PairingIssue.EXPIRED
                else -> PairingIssue.HTTP
            }
            throw PairingFailure(issue, status)
        }
        fun field(key: String) = (data?.opt(key) as? String).orEmpty()
        val token = field("device_token").ifBlank { field("token") }
        val id = field("device_id")
        if (token.isBlank() || id.isBlank()) throw PairingFailure(PairingIssue.RESPONSE)
        return HealthQueryConnection(url, token, id)
    }
}
