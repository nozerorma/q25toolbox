package com.kgr.q25toolbox.modules.hotfix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProximityFixControllerTest {

    @Test
    fun parseConfig_ignoresCommentsAndClampsOutOfRange() {
        val raw = """
            # Comment line
            near_delta = 2500
            far_delta = 2400
            release_drop_min = 40
            release_drop_pct = 95
            unknown_key = 123
        """.trimIndent()

        val parsed = ProxFixConfig.parse(raw)
        assertEquals(1500, parsed.nearDelta)
        // Clamped both to FAR_DELTA_RANGE (<= 1200) and <= nearDelta - 50
        assertEquals(1200, parsed.farDelta)
        assertEquals(100, parsed.releaseDropMin)
        assertEquals(80, parsed.releaseDropPct)
    }

    @Test
    fun parseConfig_enforcesHysteresisGap() {
        val raw = """
            near_delta=300
            far_delta=290
        """.trimIndent()

        val parsed = ProxFixConfig.parse(raw)
        assertEquals(300, parsed.nearDelta)
        assertEquals(250, parsed.farDelta)
    }

    @Test
    fun parseConfig_partialDefaultsToBalancedAndRoundTrips() {
        val cfg = ProxFixConfig(nearDelta = 600, farDelta = 280, releaseDropMin = 350, releaseDropPct = 50)
        val text = cfg.toConfigText()
        val reparsed = ProxFixConfig.parse(text)
        assertEquals(cfg, reparsed)

        val empty = ProxFixConfig.parse("# nothing set\n")
        assertEquals(ProxFixConfig.BALANCED, empty)
        assertTrue(empty.isDefault())
    }

    @Test
    fun presetsAreDistinctAndValid() {
        val presets = listOf(ProxFixConfig.SENSITIVE, ProxFixConfig.BALANCED, ProxFixConfig.CONSERVATIVE)
        assertEquals(3, presets.toSet().size)
        presets.forEach { p ->
            assertEquals(p, p.clamped())
            assertTrue(p.farDelta <= p.nearDelta - 50)
        }
        assertNotEquals(ProxFixConfig.SENSITIVE, ProxFixConfig.BALANCED)
        assertEquals(presets, presets.sortedBy { it.nearDelta })
        assertEquals(1250, ProxFixConfig().nearDelta)
    }

    @Test
    fun parseLiveStatus_nearFarInactiveAndMalformed() {
        val nearText = """
            active=1
            state=NEAR
            raw=3840
            baseline=2614
            peak=4120
            near_thresh=3114
            far_thresh=2854
            ts_ms=987654
        """.trimIndent()
        val near = ProxLiveStatus.parse(nearText)
        assertNotNull(near)
        assertTrue(near!!.active)
        assertTrue(near.isNear)
        assertEquals(3840, near.raw)
        assertEquals(2614, near.baseline)
        assertEquals(4120, near.peak)
        assertEquals(3114, near.nearThresh)
        assertEquals(2854, near.farThresh)
        assertEquals(987654L, near.tsMs)

        val farText = nearText.replace("state=NEAR", "state=FAR")
        val far = ProxLiveStatus.parse(farText)
        assertNotNull(far)
        assertTrue(far!!.active)
        assertFalse(far.isNear)

        val idle = ProxLiveStatus.parse("active=0\nts_ms=123\n")
        assertNotNull(idle)
        assertFalse(idle!!.active)
        assertEquals(123L, idle.tsMs)

        assertNull(ProxLiveStatus.parse(""))
        assertNull(ProxLiveStatus.parse("active=1\nstate=FAR\n"))
    }
}
