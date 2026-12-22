package com.kgr.q25toolbox.modules

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The enlarged code must have exactly the modules of the code on screen, whatever its payload, size or scale. */
class SymbolSamplerTest {

    private fun encode(format: BarcodeFormat, bytes: ByteArray, ec: Any?): BitMatrix {
        val hints = mutableMapOf<EncodeHintType, Any>(EncodeHintType.CHARACTER_SET to "ISO-8859-1", EncodeHintType.MARGIN to 0)
        if (ec != null) hints[EncodeHintType.ERROR_CORRECTION] = ec
        return MultiFormatWriter().encode(String(bytes, Charsets.ISO_8859_1), format, 0, 0, hints)
    }

    /** Draws [m] at a fractional [module] size with antialiased edges, on a white 720 px screen. */
    private fun draw(m: BitMatrix, module: Float, ox: Float, oy: Float, wholePixels: Boolean = false): LumaImage {
        val sub = 4
        val side = 720
        // Apps often round every module edge to a whole pixel: modules of 6 and 7 px alternate in the same code.
        if (wholePixels) return LumaImage(side, side, IntArray(side * side) { i ->
            val x = Math.floor(((i % side + 0.5f - Math.round(ox)) / module).toDouble()).toInt()
            val y = Math.floor(((i / side + 0.5f - Math.round(oy)) / module).toDouble()).toInt()
            if (x in 0 until m.width && y in 0 until m.height && m.get(x, y)) 0 else 255
        })
        return LumaImage(side, side, IntArray(side * side) { i ->
            var dark = 0
            for (sy in 0 until sub) for (sx in 0 until sub) {
                val x = Math.floor(((i % side + (sx + 0.5f) / sub - ox) / module).toDouble()).toInt()
                val y = Math.floor(((i / side + (sy + 0.5f) / sub - oy) / module).toDouble()).toInt()
                if (x in 0 until m.width && y in 0 until m.height && m.get(x, y)) dark++
            }
            255 - 255 * dark / (sub * sub)
        })
    }

    private fun assertSame(expected: BitMatrix, got: ModuleGrid, what: String) {
        assertEquals("$what: size", expected.width, got.size)
        for (y in 0 until got.size) for (x in 0 until got.size)
            assertEquals("$what: module $x,$y", expected.get(x, y), got[x, y])
    }

    private fun check(format: BarcodeFormat, sizes: List<Int>, ecs: List<Any?>) {
        val rnd = Random(7)
        for (len in listOf(5, 40, 150, 400)) for (ec in ecs) for (module in listOf(2.6f, 3f, 3.37f, 4.5f, 6.33f)) for (whole in listOf(false, true)) {
            val m = encode(format, rnd.nextBytes(len), ec)
            val w = m.width * module
            if (w > 690) continue
            val ox = 12.3f; val oy = 15.7f
            val img = draw(m, module, ox, oy, whole)
            // Corners rounded and off by up to a pixel, as the native detector reports them.
            fun n(v: Float) = Math.round(v).toFloat() + rnd.nextInt(-1, 2)
            val quad = Quad(n(ox), n(oy), n(ox + w), n(oy), n(ox + w), n(oy + w), n(ox), n(oy + w))
            val best = SymbolSampler.candidates(img, quad, sizes).first()
            assertSame(m, best, "$format len=$len ec=$ec module=$module whole=$whole")
        }
    }

    @Test fun qrModulesAreCopiedExactly() = check(BarcodeFormat.QR_CODE, SymbolSampler.QR_SIZES, listOf("L", "Q"))

    @Test fun aztecModulesAreCopiedExactly() = check(BarcodeFormat.AZTEC, SymbolSampler.AZTEC_SIZES, listOf(23, 50))

    @Test fun aztecSizesFollowTheStandard() {
        assertEquals(listOf(15, 19, 23, 27, 31, 37), SymbolSampler.AZTEC_SIZES.take(6))
        assertEquals(151, SymbolSampler.AZTEC_SIZES.last())
    }

    @Test fun invertedCodeGivesTheSameModules() {
        val m = encode(BarcodeFormat.QR_CODE, ByteArray(60) { (it * 7).toByte() }, "M")
        val img = draw(m, 4f, 20f, 20f).inverted()
        val e = 20f + m.width * 4
        val quad = Quad(20f, 20f, e, 20f, e, e, 20f, e)
        assertSame(m, SymbolSampler.candidates(img.inverted(), quad, SymbolSampler.QR_SIZES).first(), "inverted")
    }

    @Test fun rotatedCodeIsReadInItsOwnOrientation() {
        val m = encode(BarcodeFormat.QR_CODE, ByteArray(30) { it.toByte() }, "M")
        val module = 5f
        val w = m.width * module
        // Rotated by 20 degrees around (360, 360).
        val c = Math.cos(Math.toRadians(20.0)).toFloat(); val s = Math.sin(Math.toRadians(20.0)).toFloat()
        val flat = draw(m, module, 360 - w / 2, 360 - w / 2)
        val img = LumaImage(720, 720, IntArray(720 * 720) { i ->
            val x = i % 720 - 360f; val y = i / 720 - 360f
            flat.at(Math.round(360 + x * c + y * s), Math.round(360 - x * s + y * c))
        })
        fun p(x: Float, y: Float) = 360 + x * c - y * s to 360 + x * s + y * c
        val (a, b, d, e) = listOf(p(-w / 2, -w / 2), p(w / 2, -w / 2), p(w / 2, w / 2), p(-w / 2, w / 2))
        val best = SymbolSampler.candidates(img, Quad(a.first, a.second, b.first, b.second, d.first, d.second, e.first, e.second), SymbolSampler.QR_SIZES)
        assertTrue(best.isNotEmpty())
        assertSame(m, best.first(), "rotated")
    }

    /** Real 720x720 screenshot, with the corners zxing-cpp reports for it (it prints 281x235 440x235 441x395 281x394). */
    @Test fun realScreenshotIsCopiedAndStillDecodes() {
        val px = java.io.DataInputStream(javaClass.classLoader!!.getResourceAsStream("screen_renfe.bin")!!.buffered()).use { d ->
            IntArray(d.readInt() * d.readInt()) { d.readInt() }
        }
        val img = LumaImage.fromArgb(720, 720, px)
        val quad = Quad(281f, 235f, 440f, 235f, 441f, 395f, 281f, 394f)
        val g = SymbolSampler.candidates(img, quad, SymbolSampler.QR_SIZES).first()
        val bits = BitMatrix(g.size)
        for (y in 0 until g.size) for (x in 0 until g.size) if (g[x, y]) bits.set(x, y)
        val r = com.google.zxing.qrcode.decoder.Decoder().decode(bits)
        assertEquals("RENFE-TEST-TICKET-VALID", r.text)
        assertEquals("M", r.ecLevel)
        assertEquals("modules read wrong", 0, r.errorsCorrected)
    }
}
