/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge and is licensed under the GNU Affero
    General Public License, version 3 or later. */
package nodomain.freeyourgadget.gadgetbridge.util.healthquery

import java.io.IOException
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.*
import org.junit.Test

class HealthQueryPairingFlowTest {
    private val url = "https://health.example.com"
    private val valid = """{"device_token":"sample","device_id":"demo"}"""

    private fun failed(code: Int, body: String): PairingFailure =
        requireNotNull(HealthQueryPairingFlow.connect(
            { HealthQueryPairingFlow.decode(url, code, body) }, { fail("unexpected save") }
        ))

    @Test fun distinguishesKnownErrorsFromProxyRejections() {
        val expired = """{"detail":"Enrollment credential is invalid, expired, or already used"}"""
        assertEquals(PairingIssue.EXPIRED, failed(401, expired).issue)
        assertEquals(PairingIssue.HOST, failed(400, "Invalid host header").issue)
        for (code in listOf(301, 400, 401, 403, 404, 421, 500)) {
            val failure = failed(code, "private proxy response")
            assertEquals(PairingIssue.HTTP, failure.issue)
            assertEquals(code, failure.status)
            assertFalse(failure.toString().contains("private"))
        }
    }

    @Test fun rejectsMalformedSuccessWithoutSaving() {
        for (body in listOf("<html>", "{}", """{"device_id":"demo","device_token":null}"""))
            assertEquals(PairingIssue.RESPONSE, failed(200, body).issue)
    }

    @Test fun networkCausesAreBoundedAndRedacted() {
        for ((cause, issue) in listOf(UnknownHostException() to PairingIssue.DNS,
            SSLHandshakeException("private") to PairingIssue.TLS,
            SocketTimeoutException() to PairingIssue.TIMEOUT, IOException() to PairingIssue.NETWORK)) {
            val failure = requireNotNull(HealthQueryPairingFlow.connect(
                { throw IOException("private", cause) }, { fail("unexpected save") }
            ))
            assertEquals(issue, failure.issue)
            assertNull(failure.cause)
            assertFalse(failure.toString().contains("private"))
        }
    }

    @Test fun storageFailureDoesNotRetryExchange() {
        var attempts = 0
        val failure = HealthQueryPairingFlow.connect(
            { attempts++; HealthQueryPairingFlow.decode(url, 200, valid) },
            { throw IOException("private") }
        )
        assertEquals(1, attempts)
        assertEquals(PairingIssue.STORAGE, failure?.issue)
    }

    @Test fun savesOnceAndAcceptsLegacyTokenField() {
        for (body in listOf(valid, valid.replace("device_token", "token"))) {
            val saved = mutableListOf<HealthQueryConnection>()
            assertNull(HealthQueryPairingFlow.connect(
                { HealthQueryPairingFlow.decode(url, 200, body) }, { saved.add(it) }
            ))
            assertEquals(listOf(HealthQueryConnection(url, "sample", "demo")), saved)
        }
    }
}
