package com.kgr.q25toolbox.modules.hotfix

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Pure-Kotlin reader for Q25P gzipped binary delta patches.
 * Verifies magic, exact stock size, stock SHA-256, span bounds, and target SHA-256.
 */
object BinaryPatcher {

    private val MAGIC = byteArrayOf('Q'.code.toByte(), '2'.code.toByte(), '5'.code.toByte(), 'P'.code.toByte())
    private const val HEADER_SIZE = 76 // 4 magic + 32 stockSha + 32 targetSha + 4 size + 4 spanCount

    fun sha256Bytes(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256Hex(bytes: ByteArray): String =
        sha256Bytes(bytes).joinToString("") { "%02x".format(it) }

    fun applyGzipPatch(stockBytes: ByteArray, patchStream: InputStream): ByteArray {
        val raw = GZIPInputStream(patchStream).use { it.readBytes() }
        require(raw.size >= HEADER_SIZE) { "Patch too short: ${raw.size} bytes" }
        for (i in 0 until 4) {
            require(raw[i] == MAGIC[i]) { "Invalid patch magic" }
        }

        val stockSha = raw.copyOfRange(4, 36)
        val targetSha = raw.copyOfRange(36, 68)
        val hdr = ByteBuffer.wrap(raw, 68, 8).order(ByteOrder.LITTLE_ENDIAN)
        val expectedSize = hdr.getInt()
        val spanCount = hdr.getInt()

        require(expectedSize == stockBytes.size) {
            "Stock size mismatch: got ${stockBytes.size}, expected $expectedSize"
        }
        require(spanCount >= 0) { "Negative span count: $spanCount" }
        check(sha256Bytes(stockBytes).contentEquals(stockSha)) {
            "Stock SHA-256 mismatch (got ${sha256Hex(stockBytes)})"
        }

        val out = stockBytes.copyOf()
        var pos = HEADER_SIZE
        val spanHdr = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until spanCount) {
            require(pos + 8 <= raw.size) { "Truncated span header at index $i" }
            spanHdr.position(pos)
            val offset = spanHdr.getInt()
            val length = spanHdr.getInt()
            pos += 8
            require(offset >= 0 && length >= 0 && offset.toLong() + length.toLong() <= out.size.toLong()) {
                "Out-of-bounds span #$i: offset=$offset len=$length size=${out.size}"
            }
            require(pos + length <= raw.size) {
                "Truncated span #$i payload: need $length bytes at $pos/${raw.size}"
            }
            System.arraycopy(raw, pos, out, offset, length)
            pos += length
        }
        require(pos == raw.size) { "Trailing patch bytes: $pos != ${raw.size}" }
        check(sha256Bytes(out).contentEquals(targetSha)) {
            "Patched SHA-256 mismatch (got ${sha256Hex(out)})"
        }
        return out
    }
}
