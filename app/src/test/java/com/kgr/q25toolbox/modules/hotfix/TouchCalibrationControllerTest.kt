package com.kgr.q25toolbox.modules.hotfix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

class TouchCalibrationControllerTest {

    @Test
    fun solveAffine_fitsRealQ25NinePointDataset() {
        val rawSpan = 2493f
        val screen = 720f
        fun px(raw: Int) = raw * screen / rawSpan

        val samples = listOf(
            CalibrationSample(40f, 40f, px(192), px(138)),
            CalibrationSample(360f, 40f, px(1268), px(102)),
            CalibrationSample(680f, 40f, px(2419), px(102)),
            CalibrationSample(40f, 360f, px(211), px(1226)),
            CalibrationSample(360f, 360f, px(1289), px(1242)),
            CalibrationSample(680f, 360f, px(2392), px(1260)),
            CalibrationSample(40f, 680f, px(174), px(2330)),
            CalibrationSample(360f, 680f, px(1318), px(2329)),
            CalibrationSample(680f, 680f, px(2351), px(2349))
        )

        val fit = TouchCalibrationController.solveAffine(samples, screen, screen, rawSpan, rawSpan)
        assertNotNull(fit)
        fit!!
        assertTrue("Expected rmsBefore > 14px, got ${fit.rmsBeforePx}", fit.rmsBeforePx > 14f)
        assertTrue("Expected rmsAfter < 8.5px, got ${fit.rmsAfterPx}", fit.rmsAfterPx < 8.5f)
        assertEquals(1.009f, fit.matrix.xScale, 0.005f)
        assertEquals(-62.33f, fit.matrix.xOffset, 1.5f)
        assertEquals(22.55f, fit.matrix.yOffset, 1.5f)
        assertFalse(fit.matrix.isIdentity())
    }

    @Test
    fun solveAffine_rejectsDegenerateOrInsaneInputs() {
        val collinear = listOf(
            CalibrationSample(40f, 40f, 50f, 50f),
            CalibrationSample(360f, 40f, 360f, 50f),
            CalibrationSample(680f, 40f, 680f, 50f)
        )
        assertNull(TouchCalibrationController.solveAffine(collinear, 720f, 720f, 2493f, 2493f))

        val tooFew = listOf(
            CalibrationSample(40f, 40f, 50f, 50f),
            CalibrationSample(680f, 680f, 680f, 680f)
        )
        assertNull(TouchCalibrationController.solveAffine(tooFew, 720f, 720f, 2493f, 2493f))

        val absurdShift = listOf(
            CalibrationSample(40f, 40f, 500f, 40f),
            CalibrationSample(680f, 40f, 700f, 40f),
            CalibrationSample(40f, 680f, 500f, 680f),
            CalibrationSample(680f, 680f, 700f, 680f)
        )
        assertNull(TouchCalibrationController.solveAffine(absurdShift, 720f, 720f, 2493f, 2493f))
    }

    @Test
    fun affineCsvRoundTrip_independentOfLocale() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val m = AffineCalibration.Q25_PRESET
            val csv = m.toCsv()
            val parsed = AffineCalibration.fromCsv(csv)
            assertNotNull(parsed)
            assertTrue(parsed!!.approxEquals(m))
            assertTrue(AffineCalibration.IDENTITY.isIdentity())
            assertNull(AffineCalibration.fromCsv("1.0,2.0"))
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun parseTouchInspectionFromDumpsys_parsesIdentityAndCalibrated() {
        val sample = """
            Event Hub State:
              Devices:
                1: mtk-tpd
                  Descriptor: 84931e976ab60191371c1c95baf408538ca4c4c5
                2: s2716b_ts
                  Classes: TOUCH | TOUCH_MT
                  Path: /dev/input/event4
                  Descriptor: 954faadc99bb5a7c1d0537b923e0490c90b47e98
            Input Reader State (Nums of device: 7):
              Device 6: mtk-tpd
                Raw Touch Axes:
                  X: min=0, max=720, flat=0, fuzz=0, resolution=0
                  Y: min=0, max=720, flat=0, fuzz=0, resolution=0
                Affine Transformation:
                  X scale: 1.000
                  X ymix: 0.000
                  X offset: 0.000
                  Y xmix: 0.000
                  Y scale: 1.000
                  Y offset: 0.000
              Device 5: s2716b_ts
                Touch Input Mapper (mode - DIRECT):
                  Raw Touch Axes:
                    X: min=0, max=2492, flat=0, fuzz=0, resolution=0
                    Y: min=0, max=2492, flat=0, fuzz=0, resolution=0
                  Affine Transformation:
                    X scale: 1.009
                    X ymix: 0.006
                    X offset: -62.330
                    Y xmix: -0.002
                    Y scale: 0.997
                    Y offset: 22.550
                  Viewport INTERNAL: displayId=0
            UnwantedInteractionBlocker:
        """.trimIndent()

        val parsed = TouchCalibrationController.parseTouchInspectionFromDumpsys(sample)
        assertNotNull(parsed)
        parsed!!
        assertEquals("954faadc99bb5a7c1d0537b923e0490c90b47e98", parsed.device.descriptor)
        assertEquals(2492, parsed.device.rawMaxX)
        assertEquals(2492, parsed.device.rawMaxY)
        assertEquals(2493f, parsed.device.rawSpanX, 0.01f)
        assertTrue(parsed.liveAffine.approxEquals(AffineCalibration.Q25_PRESET))
        assertFalse(parsed.liveAffine.isIdentity())
    }

    @Test
    fun parseDexTransactionCode_resolvesFrameworkJarIfPresent() {
        val jar = File("/tmp/framework.jar")
        if (!jar.exists()) return
        var found: Int? = null
        ZipFile(jar).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.name.endsWith(".dex")) continue
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                val code = TouchCalibrationController.parseDexTransactionCode(
                    bytes,
                    "Landroid/hardware/input/IInputManager\$Stub;",
                    "TRANSACTION_setTouchCalibrationForInputDevice"
                )
                if (code != null) {
                    found = code
                    break
                }
            }
        }
        assertEquals(18, found)
    }

    @Test
    fun oneEuroConfig_clampsBoundsAndMatchesPresets() {
        assertTrue(OneEuroConfig.STOCK.isStockDefault())
        assertFalse(OneEuroConfig.SMOOTH.isStockDefault())
        assertFalse(OneEuroConfig.RESPONSIVE.isStockDefault())

        assertEquals(OneEuroConfig.STOCK, OneEuroConfig.STOCK.clamped())
        assertEquals(OneEuroConfig.SMOOTH, OneEuroConfig.SMOOTH.clamped())
        assertEquals(OneEuroConfig.RESPONSIVE, OneEuroConfig.RESPONSIVE.clamped())

        val tooLow = OneEuroConfig(-100, -50, 0, -10).clamped()
        assertEquals(200, tooLow.minCutoff)
        assertEquals(0, tooLow.beta)
        assertEquals(200, tooLow.dCutoff)
        assertEquals(0, tooLow.deadzone)

        val tooHigh = OneEuroConfig(99999, 99999, 99999, 99999).clamped()
        assertEquals(5000, tooHigh.minCutoff)
        assertEquals(20000, tooHigh.beta)
        assertEquals(5000, tooHigh.dCutoff)
        assertEquals(3000, tooHigh.deadzone)
    }

    @Test
    fun buildOneEuroBootSnippet_writesClampedValues() {
        val snippet = TouchCalibrationController.buildOneEuroBootSnippet(
            OneEuroConfig(minCutoff = 9000, beta = 12000, dCutoff = 100, deadzone = 800)
        )
        assertTrue(snippet.contains(TouchCalibrationController.ONE_EURO_SYSFS_DIR))
        assertTrue(snippet.contains("echo 5000 > '${TouchCalibrationController.ONE_EURO_SYSFS_DIR}/one_euro_min_cutoff'"))
        assertTrue(snippet.contains("echo 12000 > '${TouchCalibrationController.ONE_EURO_SYSFS_DIR}/one_euro_beta'"))
        assertTrue(snippet.contains("echo 200 > '${TouchCalibrationController.ONE_EURO_SYSFS_DIR}/one_euro_d_cutoff'"))
        assertTrue(snippet.contains("echo 800 > '${TouchCalibrationController.ONE_EURO_SYSFS_DIR}/one_euro_deadzone'"))
    }
}
