/* Copyright (C) 2026 Gadgetbridge contributors. Licensed under AGPL-3.0-or-later. */
package io.github.readmehealthmcp.alarm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class NativeClockAlarmsTest {
    @Test
    fun acceptsOnlyTheNextLocalOccurrence() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = Instant.parse("2026-12-05T15:30:30Z")

        assertTrue(NativeClockAlarms.isNextOccurrence(now, Instant.parse("2026-12-05T23:00:00Z"), zone))
        assertFalse(NativeClockAlarms.isNextOccurrence(now, Instant.parse("2026-12-06T23:00:00Z"), zone))
        assertFalse(NativeClockAlarms.isNextOccurrence(now, Instant.parse("2026-12-05T15:30:00Z"), zone))
        assertTrue(NativeClockAlarms.isNextOccurrence(now, Instant.parse("2026-12-06T15:30:00Z"), zone))
    }
}
