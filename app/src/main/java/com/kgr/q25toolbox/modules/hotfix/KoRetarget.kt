package com.kgr.q25toolbox.modules.hotfix

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Makes a kernel module built for one kernel loadable on another build of the same kernel line.
 *
 * The bundled 50 MP sensor driver was built from LineageOS' source, so its `vermagic` names the Lineage kernel. A
 * ZinwaOS kernel says something else (`5.10.198-android12-9-g...`), and `insmod` refuses a module whose vermagic
 * differs. What the kernel really needs besides that is that every imported symbol has the same CRC (modversions):
 * on ZinwaOS all 117 of them match the stock sensor driver. So when, and only when, those CRCs are identical to the
 * module that is installed, the vermagic string is rewritten to the stock one.
 *
 * CRCs do not see how the compiler guards the stack. Kernels built with clang 12 share one global value,
 * `__stack_chk_guard`; those built with a recent clang keep one per task and do not export it. A module made for the
 * second kind imports nothing extra and would pass the CRC check on the first, so both must use the same scheme.
 *
 * Only `.modinfo` changes. It grows, so it is appended at the end of the file and its section header is repointed;
 * everything else stays byte-identical. Pure function, no root.
 */
object KoRetarget {

    private const val STACK_GUARD = "__stack_chk_guard"

    private class Sec(val name: String, val hdrPos: Int, val off: Int, val size: Int)

    class Info internal constructor(val vermagic: String, val crcs: Map<String, Long>, internal val modinfoHdrPos: Int, internal val modinfo: ByteArray)

    private fun sections(d: ByteArray): List<Sec>? {
        if (d.size < 0x40 || d[0] != 0x7f.toByte() || d[1] != 'E'.code.toByte() || d[2] != 'L'.code.toByte() ||
            d[3] != 'F'.code.toByte() || d[4].toInt() != 2 || d[5].toInt() != 1
        ) return null // ELF64 little endian only
        val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        val shoff = b.getLong(0x28).toInt()
        val shentsize = b.getShort(0x3A).toInt() and 0xFFFF
        val shnum = b.getShort(0x3C).toInt() and 0xFFFF
        val shstrndx = b.getShort(0x3E).toInt() and 0xFFFF
        if (shoff <= 0 || shentsize < 0x40 || shstrndx >= shnum || shoff + shnum * shentsize > d.size) return null
        val strOff = b.getLong(shoff + shstrndx * shentsize + 0x18).toInt()
        return (0 until shnum).map { i ->
            val h = shoff + i * shentsize
            val nameIdx = b.getInt(h)
            var e = strOff + nameIdx
            while (e < d.size && d[e].toInt() != 0) e++
            Sec(String(d, strOff + nameIdx, e - strOff - nameIdx, Charsets.US_ASCII), h, b.getLong(h + 0x18).toInt(), b.getLong(h + 0x20).toInt())
        }
    }

    /** vermagic and imported-symbol CRCs of a module, or null when it is not a module with modversions. */
    fun parse(d: ByteArray): Info? {
        val secs = sections(d) ?: return null
        val mi = secs.firstOrNull { it.name == ".modinfo" } ?: return null
        val ver = secs.firstOrNull { it.name == "__versions" } ?: return null
        if (mi.off + mi.size > d.size || ver.off + ver.size > d.size || ver.size % 64 != 0) return null
        val modinfo = d.copyOfRange(mi.off, mi.off + mi.size)
        val vermagic = String(modinfo, Charsets.ISO_8859_1).split('\u0000')
            .firstOrNull { it.startsWith("vermagic=") }?.removePrefix("vermagic=") ?: return null
        val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        val crcs = HashMap<String, Long>()
        var p = ver.off
        while (p < ver.off + ver.size) {
            var e = p + 8
            while (e < p + 64 && d[e].toInt() != 0) e++
            crcs[String(d, p + 8, e - p - 8, Charsets.US_ASCII)] = b.getLong(p)
            p += 64
        }
        return Info(vermagic, crcs, mi.hdrPos, modinfo)
    }

    /**
     * [patched] with the vermagic of [stock], or null when it must not be loaded there: either one is not a module,
     * or an imported symbol is missing from the stock module or has another CRC, or the stack guards differ. Returns [patched] itself when the
     * vermagic already matches.
     */
    fun retarget(patched: ByteArray, stock: ByteArray): ByteArray? {
        val p = parse(patched) ?: return null
        val s = parse(stock) ?: return null
        if (p.crcs.any { (name, crc) -> s.crcs[name] != crc }) return null
        if ((STACK_GUARD in p.crcs) != (STACK_GUARD in s.crcs)) return null
        if (p.vermagic == s.vermagic) return patched

        val out = ByteArrayOutputStream()
        String(p.modinfo, Charsets.ISO_8859_1).removeSuffix("\u0000").split('\u0000').forEach { item ->
            out.write((if (item.startsWith("vermagic=")) "vermagic=${s.vermagic}" else item).toByteArray(Charsets.ISO_8859_1))
            out.write(0)
        }
        val newInfo = out.toByteArray()

        val pad = (8 - patched.size % 8) % 8
        val res = ByteArray(patched.size + pad + newInfo.size)
        System.arraycopy(patched, 0, res, 0, patched.size)
        System.arraycopy(newInfo, 0, res, patched.size + pad, newInfo.size)
        val b = ByteBuffer.wrap(res).order(ByteOrder.LITTLE_ENDIAN)
        b.putLong(p.modinfoHdrPos + 0x18, (patched.size + pad).toLong()) // sh_offset
        b.putLong(p.modinfoHdrPos + 0x20, newInfo.size.toLong())         // sh_size
        return res
    }
}
