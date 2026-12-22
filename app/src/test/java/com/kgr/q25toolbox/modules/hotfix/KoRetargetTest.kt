package com.kgr.q25toolbox.modules.hotfix

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KoRetargetTest {
    // The bundled patched sensor driver for the clang 12 kernels (LineageOS 23.2, ZinwaOS).
    private val patched: ByteArray by lazy {
        File("src/main/assets/hotfixes/camera_50mp/imgsensor_isp6s.clang12.ko").readBytes()
    }

    // The same driver for the clang 22 kernels (LineageOS 24, December 2026).
    private val patched22: ByteArray by lazy {
        File("src/main/assets/hotfixes/camera_50mp/imgsensor_isp6s.clang22.ko").readBytes()
    }

    /** Each driver only fits its own kernel line; the second case is the one that symbol CRCs alone would let through. */
    @Test fun driversAreNotInterchangeableBetweenKernelLines() {
        assertNull(KoRetarget.retarget(patched, patched22))
        assertNull(KoRetarget.retarget(patched22, patched))
        val a = KoRetarget.parse(patched)!!.crcs
        val b = KoRetarget.parse(patched22)!!.crcs
        assertTrue("CRCs alone would accept it", b.all { (n, c) -> a[n] == c })
        assertNotNull(KoRetarget.retarget(patched22, patched22))
    }

    @Test fun parsesVermagicAndCrcs() {
        val info = KoRetarget.parse(patched)
        assertNotNull(info)
        assertTrue(info!!.vermagic.startsWith("5.10.198-g2a873a3511ee "))
        assertEquals(117, info.crcs.size)
    }

    @Test fun sameModuleIsReturnedUnchanged() {
        assertArrayEquals(patched, KoRetarget.retarget(patched, patched))
    }

    @Test fun differentCrcIsRefused() {
        val info = KoRetarget.parse(patched)!!
        // flip a bit of the first imported-symbol CRC in a copy used as the "installed" module
        val stock = patched.copyOf()
        val pos = stock.indexOfFirst(patched, info.crcs.keys.first())
        stock[pos - 8] = (stock[pos - 8].toInt() xor 1).toByte()
        assertNull(KoRetarget.retarget(patched, stock))
    }

    @Test fun notAModuleIsRefused() {
        assertNull(KoRetarget.retarget(patched, ByteArray(100)))
        assertNull(KoRetarget.retarget(ByteArray(100), patched))
    }

    // Against the driver pulled from a phone on the clang 22 kernel, when it is on this machine.
    @Test fun onlyTheClang22DriverFitsThatPhone() {
        val stock = File(System.getenv("Q25_STOCK_KO") ?: return).readBytes()
        assertNull(KoRetarget.retarget(patched, stock))
        assertArrayEquals(patched22, KoRetarget.retarget(patched22, stock))
    }

    // Cross-check against the module made with the Python script, when it is on this machine.
    @Test fun matchesTheReferenceBuild() {
        val ref = File(System.getenv("Q25_ZINWA_KO") ?: return)
        if (!ref.exists()) return
        val stockLike = ref.readBytes() // has the Zinwa vermagic and the same CRCs
        assertArrayEquals(stockLike, KoRetarget.retarget(patched, stockLike))
    }

    private fun ByteArray.indexOfFirst(hay: ByteArray, name: String): Int {
        val n = name.toByteArray(Charsets.US_ASCII)
        outer@ for (i in 8 until size - n.size) {
            for (j in n.indices) if (this[i + j] != n[j]) continue@outer
            return i
        }
        error("symbol not found")
    }
}
