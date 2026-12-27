package com.kgr.q25toolbox.modules

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.util.Log
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import com.kgr.q25toolbox.R
import android.provider.Settings
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.core.SystemSettings
import com.kgr.q25toolbox.core.SystemSettings.Table
import java.io.File
import java.util.concurrent.Executors
import zxingcpp.BarcodeReader

/**
 * QR / Aztec Code Enlarger:
 * Captures screen, detects 2D barcodes (QR Code & Aztec), and displays an exact copy of them
 * maximized fullscreen on a pure white canvas at 100% screen brightness,
 * temporarily turning off Extra Dimming while displayed. Tapping or pressing
 * any key dismisses the overlay and restores the previous display settings.
 */
object QrEnlargerController {

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeView: View? = null
    private var activeWindowManager: WindowManager? = null

    private data class DisplayState(
        val wasExtraDimActive: Boolean,
        val brightnessMode: Int,
        val brightnessVal: Int
    )

    private val stateLock = Any()
    @Volatile private var savedState: DisplayState? = null
    @Volatile private var isProcessing: Boolean = false

    fun isShowing(): Boolean = activeView != null

    fun trigger(service: AccessibilityService) {
        Log.d("Q25Toolbox", "QrEnlarger.trigger called (isShowing=${isShowing()})")
        if (isShowing()) {
            hide("toggle")
            return
        }

        synchronized(stateLock) {
            if (isProcessing) {
                Log.d("Q25Toolbox", "QrEnlarger.trigger: capture/decode already in progress, ignoring")
                return
            }
            isProcessing = true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    service.mainExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            val hwBuffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            val bitmap = try {
                                Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                                    ?.copy(Bitmap.Config.ARGB_8888, false)
                            } catch (t: Throwable) {
                                Log.w("Q25Toolbox", "wrapHardwareBuffer failed", t)
                                null
                            } finally {
                                hwBuffer.close()
                            }

                            if (bitmap != null) {
                                Log.d("Q25Toolbox", "QrEnlarger: takeScreenshot bitmap = ${bitmap.width}x${bitmap.height}")
                                worker.execute { processBitmap(service, bitmap) }
                            } else {
                                Log.w("Q25Toolbox", "QrEnlarger: bitmap was null, falling back to root screencap")
                                processViaRoot(service)
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            Log.w("Q25Toolbox", "takeScreenshot onFailure: errorCode=$errorCode")
                            processViaRoot(service)
                        }
                    }
                )
            } catch (t: Throwable) {
                Log.w("Q25Toolbox", "takeScreenshot exception", t)
                processViaRoot(service)
            }
        } else {
            processViaRoot(service)
        }
    }

    private fun processViaRoot(service: AccessibilityService) {
        worker.execute {
            val tmpPath = "/data/local/tmp/qr_screencap_${System.currentTimeMillis()}.png"
            val res = RootShell.run("screencap -p $tmpPath && chmod 644 $tmpPath")
            if (res.success && File(tmpPath).exists()) {
                val bitmap = BitmapFactory.decodeFile(tmpPath)
                RootShell.run("rm -f $tmpPath")
                if (bitmap != null) {
                    Log.d("Q25Toolbox", "QrEnlarger: root screencap bitmap = ${bitmap.width}x${bitmap.height}")
                    decodeAndShow(service, bitmap, allowRootRetry = false)
                    return@execute
                }
            }
            Log.e("Q25Toolbox", "QrEnlarger: screencap failed")
            isProcessing = false
            mainHandler.post {
                Toast.makeText(service, service.getString(R.string.qr_enlarger_capture_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun processBitmap(service: AccessibilityService, bitmap: Bitmap) =
        decodeAndShow(service, bitmap, allowRootRetry = true)

    /**
     * Decodes [bitmap] and shows the enlarged overlay. On a decode failure the screenshot from
     * AccessibilityService.takeScreenshot gets one retry through root screencap: takeScreenshot can
     * come back without the foreground app's content (FLAG_SECURE and similar filtering), while root
     * screencap sees the real screen - e.g. the Renfe ticket QR decodes from screencap but not from
     * takeScreenshot. The root path passes [allowRootRetry] = false so it can never recurse.
     */
    private fun decodeAndShow(service: AccessibilityService, bitmap: Bitmap, allowRootRetry: Boolean) {
        try {
            val result = decodeBarcode(bitmap)
            Log.d("Q25Toolbox", "QrEnlarger: decoded ${result?.bytes?.size ?: 0} bytes (format=${result?.format})")
            if (result == null) {
                if (allowRootRetry) {
                    Log.w("Q25Toolbox", "QrEnlarger: no barcode in takeScreenshot; retrying via root screencap")
                    processViaRoot(service)
                } else {
                    isProcessing = false
                    mainHandler.post {
                        Toast.makeText(service, service.getString(R.string.qr_enlarger_none_found), Toast.LENGTH_SHORT).show()
                    }
                }
                return
            }

            val enlargedBitmap = renderBarcode(service, bitmap, result)

            isProcessing = false
            mainHandler.post {
                showOverlay(service, enlargedBitmap)
            }
        } catch (t: Throwable) {
            isProcessing = false
            Log.e("Q25Toolbox", "QrEnlarger: decode error", t)
            mainHandler.post {
                Toast.makeText(service, service.getString(R.string.qr_enlarger_render_failed), Toast.LENGTH_SHORT).show()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private val CODE_FORMATS = setOf(BarcodeReader.Format.QR_CODE, BarcodeReader.Format.AZTEC)

    private fun decodeBarcode(bitmap: Bitmap): BarcodeReader.Result? = read(bitmap, CODE_FORMATS)

    private fun read(bitmap: Bitmap, wanted: Set<BarcodeReader.Format>): BarcodeReader.Result? = try {
        val options = BarcodeReader.Options().apply {
            formats = wanted
            tryHarder = true
            tryInvert = true
            tryRotate = true
        }
        BarcodeReader(options).read(bitmap).firstOrNull { it.bytes?.isNotEmpty() == true }
    } catch (t: Throwable) {
        Log.w("Q25Toolbox", "QrEnlarger: decoder failed", t)
        null
    }

    /**
     * The enlarged code, copied module by module from the screen (see [SymbolSampler]); it is never encoded again.
     * A copy is accepted only if it decodes to the same bytes at the same error correction level. If none does, the
     * original pixels are enlarged instead, which is still the same code.
     */
    private fun renderBarcode(context: Context, screen: Bitmap, found: BarcodeReader.Result): Bitmap {
        val metrics = context.resources.displayMetrics
        val target = minOf(metrics.widthPixels, metrics.heightPixels) - 2 * (metrics.density * OVERLAY_PAD_DP).toInt()

        val argb = IntArray(screen.width * screen.height)
        screen.getPixels(argb, 0, screen.width, 0, 0, screen.width, screen.height)
        val normal = LumaImage.fromArgb(screen.width, screen.height, argb)
        val p = found.position
        val quad = Quad(
            p.topLeft.x.toFloat(), p.topLeft.y.toFloat(), p.topRight.x.toFloat(), p.topRight.y.toFloat(),
            p.bottomRight.x.toFloat(), p.bottomRight.y.toFloat(), p.bottomLeft.x.toFloat(), p.bottomLeft.y.toFloat(),
        )
        val sizes = if (found.format == BarcodeReader.Format.AZTEC) SymbolSampler.AZTEC_SIZES else SymbolSampler.QR_SIZES

        // Light-on-dark codes (dark mode) are shown as the usual dark-on-light: many ticket gates cannot read inverted ones.
        for (img in listOf(normal, normal.inverted())) {
            for (grid in SymbolSampler.candidates(img, quad, sizes).take(MAX_CANDIDATES)) {
                val out = drawGrid(grid, target)
                val back = read(out, setOf(found.format))
                if (back != null && back.bytes.contentEquals(found.bytes) && back.ecLevel == found.ecLevel) {
                    Log.d("Q25Toolbox", "QrEnlarger: exact copy, ${grid.size} modules, unclear=${grid.unclear}")
                    return out
                }
                out.recycle()
            }
        }
        Log.w("Q25Toolbox", "QrEnlarger: no module grid verified, enlarging the original pixels")
        return enlargePixels(screen, quad, target)
    }

    /** Black modules on white with a quiet zone, every module a whole number of pixels. */
    private fun drawGrid(grid: ModuleGrid, target: Int): Bitmap {
        val total = grid.size + 2 * QUIET_MODULES
        val scale = (target / total).coerceAtLeast(1)
        val side = total * scale
        val px = IntArray(side * side) { i ->
            val x = (i % side) / scale - QUIET_MODULES
            val y = (i / side) / scale - QUIET_MODULES
            if (x in 0 until grid.size && y in 0 until grid.size && grid[x, y]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888)
    }

    /** The screen area of the code with some of its surroundings, enlarged without smoothing. */
    private fun enlargePixels(screen: Bitmap, q: Quad, target: Int): Bitmap {
        val xs = listOf(q.x0, q.x1, q.x2, q.x3)
        val ys = listOf(q.y0, q.y1, q.y2, q.y3)
        val margin = ((xs.max() - xs.min()) * 0.06f).toInt() + 2
        val l = (xs.min().toInt() - margin).coerceIn(0, screen.width - 1)
        val t = (ys.min().toInt() - margin).coerceIn(0, screen.height - 1)
        val w = (xs.max().toInt() + margin).coerceIn(l + 1, screen.width) - l
        val h = (ys.max().toInt() + margin).coerceIn(t + 1, screen.height) - t
        val scale = (target / maxOf(w, h)).coerceAtLeast(1)
        val crop = Bitmap.createBitmap(screen, l, t, w, h)
        val big = Bitmap.createScaledBitmap(crop, w * scale, h * scale, false)
        // Both calls may hand back their input; the caller recycles the screenshot, so return pixels of our own.
        val out = big.copy(Bitmap.Config.ARGB_8888, false)
        if (big !== crop && big !== screen) big.recycle()
        if (crop !== screen) crop.recycle()
        return out
    }

    private const val QUIET_MODULES = 4
    private const val OVERLAY_PAD_DP = 8
    /** Grids tried per polarity; the right one is first or second in practice, each try is one decode. */
    private const val MAX_CANDIDATES = 8

    private var shownAtMs: Long = 0L

    private fun removeActiveView() {
        val v = activeView
        val wm = activeWindowManager
        activeView = null
        activeWindowManager = null
        if (v != null && wm != null) {
            try {
                wm.removeView(v)
            } catch (_: Throwable) {}
        }
        // The enlarged code is only wanted while the overlay is up: drop the reference so the pixels can go.
        (v as? android.view.ViewGroup)?.let { g -> (g.getChildAt(0) as? android.widget.ImageView)?.setImageDrawable(null) }
    }

    private fun showOverlay(service: AccessibilityService, barcodeBitmap: Bitmap) {
        removeActiveView()

        val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return

        shownAtMs = System.currentTimeMillis()
        Log.d("Q25Toolbox", "QrEnlarger: showing overlay with max brightness")

        // 1. Temporarily save display state, disable Extra Dim, and max out brightness
        worker.execute {
            synchronized(stateLock) {
                if (savedState == null) {
                    val extraDim = ExtraDimController.isActivated()
                    val bMode = SystemSettings.getInt(Table.SYSTEM, Settings.System.SCREEN_BRIGHTNESS_MODE) ?: 0
                    val bVal = SystemSettings.getInt(Table.SYSTEM, Settings.System.SCREEN_BRIGHTNESS) ?: 128
                    savedState = DisplayState(
                        wasExtraDimActive = extraDim,
                        brightnessMode = bMode,
                        brightnessVal = bVal
                    )
                    Log.d("Q25Toolbox", "QrEnlarger: saved display state = $savedState")
                }
            }

            if (ExtraDimController.isActivated()) {
                ExtraDimController.setActivated(false)
            }
            setBrightness(mode = 0, value = 255)
        }

        // 2. Build full-screen white canvas with centered barcode
        val dismissAction = {
            if (System.currentTimeMillis() - shownAtMs > 250) {
                hide("click")
            }
        }

        val container = FrameLayout(service).apply {
            setBackgroundColor(Color.WHITE)
            isClickable = true
            isFocusable = false
            setOnClickListener { dismissAction() }
        }

        val imageView = ImageView(service).apply {
            setImageBitmap(barcodeBitmap)
            // One bitmap pixel = one screen pixel: any further scaling would blur the module edges.
            scaleType = ImageView.ScaleType.CENTER
            isClickable = true
            setOnClickListener { dismissAction() }
        }

        val ivLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        )
        container.addView(imageView, ivLp)

        val windowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            title = "QrEnlarger"
            screenBrightness = 1.0f // Maximum brightness
            gravity = Gravity.CENTER
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                fitInsetsSides = 0
            }
        }

        try {
            wm.addView(container, windowParams)
            activeView = container
            activeWindowManager = wm
        } catch (t: Throwable) {
            Log.e("Q25Toolbox", "QrEnlarger: addView failed", t)
            hide("addView_error")
        }
    }

    fun onKeyEvent(event: KeyEvent): Boolean {
        if (!isShowing()) return false
        if (System.currentTimeMillis() - shownAtMs < 300) return true
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            hide("key_${event.keyCode}")
            return true
        }
        return false
    }

    private fun setBrightness(mode: Int, value: Int) {
        SystemSettings.put(Table.SYSTEM, Settings.System.SCREEN_BRIGHTNESS, value)
        SystemSettings.put(Table.SYSTEM, Settings.System.SCREEN_BRIGHTNESS_MODE, mode)
    }

    fun hide(reason: String = "manual") {
        Log.d("Q25Toolbox", "QrEnlarger.hide: reason=$reason")
        val doHide = {
            removeActiveView()

            // Restore display states
            worker.execute {
                val stateToRestore = synchronized(stateLock) {
                    val s = savedState
                    savedState = null
                    s
                }

                if (stateToRestore != null) {
                    Log.d("Q25Toolbox", "QrEnlarger: restoring display state = $stateToRestore")
                    if (stateToRestore.wasExtraDimActive) {
                        ExtraDimController.setActivated(true)
                    }
                    setBrightness(stateToRestore.brightnessMode, stateToRestore.brightnessVal)
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            doHide()
        } else {
            mainHandler.post(doHide)
        }
    }
}
