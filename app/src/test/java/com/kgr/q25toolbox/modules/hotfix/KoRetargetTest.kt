package com.kgr.q25toolbox.modules.hotfix

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KoRetargetTest {
    // The bundled patched sensor driver (built for the Lineage kernel).
    private val patched: ByteArray by lazy {
        File("src/main/assets/hotfixes/camera_50mp/imgsensor_isp6s.ko").readBytes()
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
