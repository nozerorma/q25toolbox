package com.kgr.q25toolbox.modules.hotfix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class PowerProfileFixTest {
    @Test fun recognisesThePlaceholderProfile() {
        assertTrue(PowerProfileFix.isPlaceholder("Power Profile: \n    screen.full.display0=0.1 \n    screen.full=0.1 \n"))
        assertFalse(PowerProfileFix.isPlaceholder("    screen.full.display0=110.0 \n"))
        assertFalse(PowerProfileFix.isPlaceholder("Unknown option: --power-profile"))
    }

    /** Android indexes one table with the other, so a missing value would break the statistics service. */
    @Test fun profileTablesMatch() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("../overlay/power_profile/res/xml/power_profile.xml"))
        val arrays = doc.getElementsByTagName("array").let { l -> (0 until l.length).map { l.item(it) as org.w3c.dom.Element } }
            .associate { it.getAttribute("name") to it.getElementsByTagName("value").length }
        val items = doc.getElementsByTagName("item").let { l -> (0 until l.length).map { l.item(it) as org.w3c.dom.Element } }
            .associate { it.getAttribute("name") to it.textContent.toDouble() }
        assertEquals(24, arrays["cpu.core_speeds.cluster0"])
        assertEquals(16, arrays["cpu.core_speeds.cluster1"])
        for (c in 0..1) assertEquals(arrays["cpu.core_speeds.cluster$c"], arrays["cpu.core_power.cluster$c"])
        assertTrue(items.getValue("screen.full.display0") >= 10.0)
    }
}
