package com.kgr.q25toolbox.modules.hotfix

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream

class BinaryPatcherTest {

    private fun buildPatch(stock: ByteArray, target: ByteArray, spans: List<Pair<Int, ByteArray>>): ByteArray {
        val raw = ByteArrayOutputStream()
        raw.write("Q25P".toByteArray(Charsets.US_ASCII))
        raw.write(BinaryPatcher.sha256Bytes(stock))
        raw.write(BinaryPatcher.sha256Bytes(target))
        val hdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(stock.size)
            .putInt(spans.size)
            .array()
        raw.write(hdr)
        for ((off, data) in spans) {
            val sh = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(off)
                .putInt(data.size)
                .array()
            raw.write(sh)
            raw.write(data)
        }
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(raw.toByteArray()) }
        return gz.toByteArray()
    }

    @Test
    fun roundTripAppliesSpansAndVerifiesSha256() {
        val stock = ByteArray(128) { it.toByte() }
        val target = stock.copyOf()
        target[10] = 0x7A
        target[11] = 0x7B
        target[100] = 0x11
        val patch = buildPatch(
            stock,
            target,
            listOf(10 to byteArrayOf(0x7A, 0x7B), 100 to byteArrayOf(0x11))
        )
        val result = BinaryPatcher.applyGzipPatch(stock, ByteArrayInputStream(patch))
        assertArrayEquals(target, result)
    }

    @Test
    fun rejectsWrongStockBytes() {
        val stock = ByteArray(64) { 1 }
        val target = ByteArray(64) { if (it == 5) 9 else 1 }
        val patch = buildPatch(stock, target, listOf(5 to byteArrayOf(9)))
        val wrongStock = ByteArray(64) { 2 }
        assertThrows(IllegalStateException::class.java) {
            BinaryPatcher.applyGzipPatch(wrongStock, ByteArrayInputStream(patch))
        }
    }

    @Test
    fun rejectsCorruptOutputSha() {
        val stock = ByteArray(64) { 1 }
        val target = ByteArray(64) { if (it == 5) 9 else 1 }
        val badTarget = ByteArray(64) { if (it == 5) 8 else 1 }
        val patch = buildPatch(stock, badTarget, listOf(5 to byteArrayOf(9)))
        assertThrows(IllegalStateException::class.java) {
            BinaryPatcher.applyGzipPatch(stock, ByteArrayInputStream(patch))
        }
    }
}
