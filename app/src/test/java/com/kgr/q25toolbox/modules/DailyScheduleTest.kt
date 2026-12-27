package com.kgr.q25toolbox.modules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DailyScheduleTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val night = 22 * 60 to 7 * 60

    @Test fun windowAcrossMidnight() {
        val (s, e) = night
        assertTrue(DailySchedule.isOn(22 * 60, s, e)); assertTrue(DailySchedule.isOn(0, s, e)); assertTrue(DailySchedule.isOn(7 * 60 - 1, s, e))
        assertFalse(DailySchedule.isOn(7 * 60, s, e)); assertFalse(DailySchedule.isOn(12 * 60, s, e))
    }

    @Test fun windowInsideOneDay() {
        assertTrue(DailySchedule.isOn(600, 540, 660)); assertFalse(DailySchedule.isOn(660, 540, 660)); assertFalse(DailySchedule.isOn(0, 540, 660))
    }

    @Test fun nextEdgeIsTheNearestOne() {
        val (s, e) = night
        assertEquals(at("2026-12-27T22:00:00"), DailySchedule.nextEdge(at("2026-12-27T18:44:00"), s, e, zone))
        assertEquals("exactly on an edge: the following one", at("2026-12-28T07:00:00"), DailySchedule.nextEdge(at("2026-12-27T22:00:00"), s, e, zone))
        assertEquals(at("2026-12-28T07:00:00"), DailySchedule.nextEdge(at("2026-12-28T03:00:00"), s, e, zone))
        assertEquals("same time twice: a day later", at("2026-12-28T10:00:00"), DailySchedule.nextEdge(at("2026-12-27T10:00:00"), 600, 600, zone))
    }

    /** Clocks go back at 03:00 on 25 October 2026, so that night lasts an hour longer. */
    @Test fun nextEdgeFollowsTheClockWhenTheHourChanges() {
        val from = at("2026-10-24T22:00:00")
        assertEquals(10 * 3_600_000L, DailySchedule.nextEdge(from, night.first, night.second, zone) - from)
    }

    @Test fun readsTheWindowOfTheOldScript() {
        val script = "#!/system/bin/sh\nSTART_MINUTES=1290\nEND_MINUTES=395\n[ \"\$START_MINUTES\" -lt 5 ]\n"
        assertEquals(1290, DailySchedule.minutes(script, "START_MINUTES"))
        assertEquals(395, DailySchedule.minutes(script, "END_MINUTES"))
        assertNull(DailySchedule.minutes("", "START_MINUTES"))
        assertNull(DailySchedule.minutes("START_MINUTES=9999", "START_MINUTES"))
    }
}
