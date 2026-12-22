package com.kgr.q25toolbox.modules

import kotlin.math.abs

/** Grayscale image, one 0..255 value per pixel, row by row. */
class LumaImage(val width: Int, val height: Int, val luma: IntArray) {
    fun at(x: Int, y: Int): Int = luma[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]
    fun inverted() = LumaImage(width, height, IntArray(luma.size) { 255 - luma[it] })

    companion object {
        fun fromArgb(width: Int, height: Int, argb: IntArray) = LumaImage(width, height, IntArray(argb.size) {
            val p = argb[it]
            (299 * (p shr 16 and 0xFF) + 587 * (p shr 8 and 0xFF) + 114 * (p and 0xFF)) / 1000
        })
    }
}

/** Outer corners of a 2D code, in the code's own orientation (pixel units, edges not pixel centres). */
data class Quad(
    val x0: Float, val y0: Float, // top left
    val x1: Float, val y1: Float, // top right
    val x2: Float, val y2: Float, // bottom right
    val x3: Float, val y3: Float, // bottom left
)

/** The modules of a code: true = dark. */
class ModuleGrid(val size: Int, private val dark: BooleanArray, /** Share of modules whose centre is neither dark nor light. */ val unclear: Float) {
    operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]
}

/**
 * Reads the modules of a QR / Aztec code straight from the screen pixels, so that the enlarged code is the very same
 * symbol: same version, mask, error correction level, encoding modes and payload bytes.
 *
 * Encoding the decoded text again cannot guarantee that. Tickets carry binary payloads, which do not survive the trip
 * through a String, and even for plain text an encoder picks its own version, mask and character-set header.
 *
 * The number of modules per side is not known beforehand, so every size the format allows is tried. The right one is
 * the smallest whose module centres are all plainly dark or plainly light: a coarser grid puts centres on top of module
 * edges, a finer one only splits real modules. The caller confirms the choice by decoding it.
 */
object SymbolSampler {

    /** Up to this share of unclear centres a size still counts as fitting (screens round module edges to whole pixels). */
    private const val MAX_UNCLEAR = 0.03f

    val QR_SIZES = (21..177 step 4).toList()

    /** Compact: 11 + 4 per layer. Full: 14 + 4 per layer plus the reference grid lines, every 16 modules from the centre. */
    val AZTEC_SIZES = ((1..4).map { 11 + 4 * it } + (1..32).map { l ->
        val base = 14 + 4 * l
        base + 1 + 2 * ((base / 2 - 1) / 15)
    }).distinct().sorted()

    /** Candidate grids for the dark-on-light code inside [quad], most likely first. */
    fun candidates(img: LumaImage, quad: Quad, sizes: List<Int>): List<ModuleGrid> {
        val q = snapToEdges(img, quad)
        val thr = threshold(img, q) ?: return emptyList()
        val grids = sizes.sorted().mapNotNull { sample(img, q, it, thr) }
        val (fitting, others) = grids.partition { it.unclear <= MAX_UNCLEAR }
        return fitting + others.sortedBy { it.unclear }
    }

    /** Midpoint between the darkest and lightest pixel around the code; null when there is no usable contrast. */
    private fun threshold(img: LumaImage, q: Quad): Int? {
        var lo = 255
        var hi = 0
        for (y in minOf(q.y0, q.y1, q.y2, q.y3).toInt()..maxOf(q.y0, q.y1, q.y2, q.y3).toInt())
            for (x in minOf(q.x0, q.x1, q.x2, q.x3).toInt()..maxOf(q.x0, q.x1, q.x2, q.x3).toInt()) {
                val v = img.at(x, y)
                if (v < lo) lo = v
                if (v > hi) hi = v
            }
        return if (hi - lo < 40) null else (lo + hi) / 2
    }

    /**
     * A code on a screen is almost always upright, and the detector reports its corners only to about a pixel. Then
     * each side can be moved onto the real border: outwards while the next line still has dark pixels, inwards while
     * the border line has none. A rotated or skewed code is returned unchanged.
     */
    internal fun snapToEdges(img: LumaImage, q: Quad): Quad {
        val xs = floatArrayOf(q.x0, q.x1, q.x2, q.x3)
        val ys = floatArrayOf(q.y0, q.y1, q.y2, q.y3)
        val l0 = xs.min(); val r0 = xs.max(); val t0 = ys.min(); val b0 = ys.max()
        val side = minOf(r0 - l0, b0 - t0)
        val tol = maxOf(2.5f, side * 0.02f)
        val upright = (0..3).all { i ->
            minOf(xs[i] - l0, r0 - xs[i]) <= tol && minOf(ys[i] - t0, b0 - ys[i]) <= tol
        }
        if (!upright || side < 11) return q
        val thr = threshold(img, q) ?: return q

        var l = Math.round(l0); var r = Math.round(r0) - 1 // inclusive pixel bounds
        var t = Math.round(t0); var b = Math.round(b0) - 1
        fun darkCol(x: Int) = x in 0 until img.width && (t..b).any { img.at(x, it) < thr }
        fun darkRow(y: Int) = y in 0 until img.height && (l..r).any { img.at(it, y) < thr }
        val limit = maxOf(3, (side * 0.04f).toInt())
        fun settle(start: Int, out: Int, dark: (Int) -> Boolean): Int {
            var p = start
            var n = 0
            if (dark(p)) while (n++ < limit && dark(p + out)) p += out
            else while (n++ < limit && !dark(p)) p -= out
            return p
        }
        l = settle(l, -1, ::darkCol); r = settle(r, 1, ::darkCol)
        t = settle(t, -1, ::darkRow); b = settle(b, 1, ::darkRow)

        // Antialiasing says where inside its pixel the border lies: how dark the darkest pixel of a line gets is how
        // much of that line the code covers.
        val light = maxOf(img.at(l - 2, t - 2), img.at(r + 2, b + 2), thr + 1)
        val darkest = (t..b).minOf { y -> (l..r).minOf { img.at(it, y) } }
        fun cover(min: Int) = ((light - min).toFloat() / (light - darkest)).coerceIn(0f, 1f)
        fun colCover(x: Int) = cover((t..b).minOf { img.at(x, it) })
        fun rowCover(y: Int) = cover((l..r).minOf { img.at(it, y) })
        // Total covered width of the border line and the one outside it, measured from the inner edge of the former.
        val lf = l + 1 - colCover(l) - colCover(l - 1); val rf = r + colCover(r) + colCover(r + 1)
        val tf = t + 1 - rowCover(t) - rowCover(t - 1); val bf = b + rowCover(b) + rowCover(b + 1)

        // Same corner order as before, on the settled borders.
        fun sx(x: Float) = if (x - l0 < r0 - x) lf else rf
        fun sy(y: Float) = if (y - t0 < b0 - y) tf else bf
        return Quad(sx(q.x0), sy(q.y0), sx(q.x1), sy(q.y1), sx(q.x2), sy(q.y2), sx(q.x3), sy(q.y3))
    }

    /** Reads [n] x [n] modules; null if they would be smaller than 1.5 pixels. */
    private fun sample(img: LumaImage, q: Quad, n: Int, thr: Int): ModuleGrid? {
        val side = minOf(
            Math.hypot((q.x1 - q.x0).toDouble(), (q.y1 - q.y0).toDouble()),
            Math.hypot((q.x3 - q.x0).toDouble(), (q.y3 - q.y0).toDouble()),
        )
        if (side / n < 1.5) return null

        // Perspective map from the unit square to the quad.
        val dx1 = q.x1 - q.x2; val dx2 = q.x3 - q.x2; val dx3 = q.x0 - q.x1 + q.x2 - q.x3
        val dy1 = q.y1 - q.y2; val dy2 = q.y3 - q.y2; val dy3 = q.y0 - q.y1 + q.y2 - q.y3
        val den = dx1 * dy2 - dx2 * dy1
        if (abs(den) < 1e-6f) return null
        val g = (dx3 * dy2 - dx2 * dy3) / den
        val h = (dx1 * dy3 - dx3 * dy1) / den
        val a = q.x1 - q.x0 + g * q.x1; val bb = q.x3 - q.x0 + h * q.x3
        val d = q.y1 - q.y0 + g * q.y1; val e = q.y3 - q.y0 + h * q.y3

        val dark = BooleanArray(n * n)
        var unclear = 0
        val probes = floatArrayOf(0.3f, 0.5f, 0.7f)
        fun pixel(u: Float, v: Float): Int {
            val w = g * u + h * v + 1
            return img.at(((a * u + bb * v + q.x0) / w).toInt(), ((d * u + e * v + q.y0) / w).toInt())
        }
        for (my in 0 until n) for (mx in 0 until n) {
            var sum = 0
            var darkProbes = 0
            for (py in probes) for (px in probes) {
                val p = pixel((mx + px) / n, (my + py) / n)
                sum += p
                if (p < thr) darkProbes++
            }
            // The centre decides together with its neighbours; one antialiased probe cannot flip a module.
            dark[my * n + mx] = sum / 9 < thr
            if (darkProbes in 1..8) unclear++
        }
        return ModuleGrid(n, dark, unclear.toFloat() / (n * n))
    }
}
