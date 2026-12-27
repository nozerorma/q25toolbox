package com.kgr.q25toolbox.modules

import com.kgr.q25toolbox.modules.LocationIdleController.GpsUse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IdleOffTest {
    private val min = 60_000L
    private val quarter = 15 * min

    /** Shortened from a Q25 on Android 17. */
    private val dump = """
        |Location Manager State:
        |    gps provider:
        |      service: ProviderRequest[OFF]
        |      mStarted=false   (changed +2m5s489ms ago)
        |      mBatchingEnabled=false
        |  Historical Aggregate Location Provider Data:
        |    passive:
        |      1000/android[twilight]: min/max interval = passive/passive, total/active/foreground duration = +16h7m12s884ms/+16h7m12s884ms/+16h7m12s884ms, locations = 5
        |    gps:
        |      10154/com.google.android.gms[fused_location_provider]: min/max interval = 0s/5s, total/active/foreground duration = +2m46s737ms/+2m46s661ms/+2m46s688ms, locations = 5
        |      10190/net.example: min/max interval = 30s/30s, total/active/foreground duration = +30m17s460ms/+2m18s276ms/+2m8s267ms, locations = 1
        |    network:
        |      1000/android[GnssService]: min/max interval = 0s/0s, total/active/foreground duration = +9h0m0s0ms/+9h0m0s0ms/+9h0m0s0ms, locations = 1
        |  Historical Aggregate Gnss Measurement Provider Data:
    """.trimMargin()

    @Test fun readsGpsUseOnly() {
        assertEquals(GpsUse(false, 125_489, 166_661 + 138_276), LocationIdleController.parse(dump))
        assertEquals(true, LocationIdleController.parse(dump.replace("mStarted=false", "mStarted=true"))?.running)
        assertEquals("no history, no change time", GpsUse(false, null, -1), LocationIdleController.parse("mStarted=false\n"))
        assertNull(LocationIdleController.parse(""))
    }

    @Test fun durations() {
        assertEquals(2 * 86_400_000L + 3 * 3_600_000L + 4 * min + 5_006, LocationIdleController.duration("+2d3h4m5s6ms"))
        assertEquals(36, LocationIdleController.duration("+36ms"))
        assertEquals(0, LocationIdleController.duration("0"))
    }

    @Test fun unusedForTheWholeTimeout() {
        assertEquals(0, LocationIdleController.waitMore(GpsUse(false, quarter, 0), -1, quarter))
        assertEquals("a widget's two seconds just now", 0, LocationIdleController.waitMore(GpsUse(false, 1000, 102_000), 100_000, quarter))
    }

    @Test fun inUse() {
        assertEquals(quarter, LocationIdleController.waitMore(GpsUse(true, 5 * min, 0), 0, quarter))
        assertEquals("stopped 5 min ago: the other 10", 10 * min, LocationIdleController.waitMore(GpsUse(false, 5 * min, 9 * min), min, quarter))
        assertEquals("never less than a minute", min, LocationIdleController.waitMore(GpsUse(false, quarter - 1, 9 * min), 0, quarter))
    }

    @Test fun historyLostOrMissingIsNotTakenForUnused() {
        assertEquals("shorter than before: restarted", 14 * min, LocationIdleController.waitMore(GpsUse(false, min, 0), 9 * min, quarter))
        assertEquals(quarter, LocationIdleController.waitMore(GpsUse(false, null, -1), -1, quarter))
    }

    @Test fun readsTheTimeoutOfTheOldScripts() {
        assertEquals(30, IdleOff.timeout("#!/system/bin/sh\n# after 30 min\nTIMEOUT=30\nidle=0\n[ 1 -ge \"\$TIMEOUT\" ]\n"))
        assertNull(IdleOff.timeout(""))
        assertNull(IdleOff.timeout("TIMEOUT=__TIMEOUT_MIN__"))
    }
}
