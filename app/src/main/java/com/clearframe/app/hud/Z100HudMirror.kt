package com.clearframe.app

import android.content.Context
import android.graphics.*
import android.util.Log
import java.lang.reflect.Array as JArray
import java.lang.reflect.Method

/**
 * Reflection-only helper around Vuzix Ultralite SDK to mirror a bitmap to the Z100 HUD.
 *
 * Behavior:
 *  - Starts only when the device is connected AND controlled by this app
 *  - Draws background via both known overloads (Bitmap,int,int) and (Bitmap, Point[])
 *  - Always calls commit() after a successful draw
 *  - Tolerates missing SDK at runtime
 */
class Z100HudMirror(context: Context) {

    companion object {
        private const val TAG = "Z100HudMirror"

        private const val CLS_SDK = "com.vuzix.ultralite.UltraliteSDK"
        private const val CLS_SDK_CANVAS = "com.vuzix.ultralite.UltraliteSDK\$Canvas"
        private const val CLS_LVGL_IMAGE = "com.vuzix.ultralite.LVGLImage"
        private const val CLS_LAYOUT = "com.vuzix.ultralite.Layout"
    }

    private val appContext = context.applicationContext

    private var sdkClass: Class<*>? = null
    private var sdk: Any? = null

    // SDK methods
    private var mSdk_get: Method? = null
    private var mSdk_isAvailable: Method? = null
    private var mSdk_isConnected: Method? = null
    private var mSdk_isControlled: Method? = null
    private var mSdk_isControlledByMe: Method? = null
    private var mSdk_requestControl: Method? = null
    private var mSdk_releaseControl: Method? = null
    private var mSdk_getCanvas: Method? = null
    private var mSdk_getLayout: Method? = null
    private var mSdk_setLayout_any: Method? = null

    // Canvas methods
    private var canvasClass: Class<*>? = null
    private var mCanvas_clear: Method? = null
    private var mCanvas_clearBg: Method? = null
    private var mCanvas_commit_void: Method? = null
    private var mCanvas_commit_cb: Method? = null
    private var mCanvas_drawBg_BitmapXY: Method? = null
    private var mCanvas_drawBg_BitmapQuad: Method? = null
    private var mCanvas_drawBg_LvglXY: Method? = null
    private var mCanvas_drawBg_LvglQuad: Method? = null

    private var pointArrayClass: Class<*>? = null

    @Volatile
    private var started: Boolean = false

    init {
        reflectSdk()
    }

    /**
     * Initialize and (if possible) obtain control over the HUD stream.
     * @return true if the HUD stream is ready for drawing by us.
     */
    @Synchronized
    fun start(): Boolean {
        if (sdk == null) {
            Log.e(TAG, "SDK not available (class not found).")
            return false
        }

        val available = invokeBool(sdk, mSdk_isAvailable, false)
        Log.i(TAG, "isAvailable() -> $available")
        if (!available) {
            Log.i(TAG, "HUD start failed (SDK not available). Tap Start HUD when the glasses are ready.")
            return false
        }

        val connected = invokeBool(sdk, mSdk_isConnected, false)
        Log.i(TAG, "isConnected() -> $connected")
        if (!connected) {
            Log.i(TAG, "HUD start failed (not connected). Tap Start HUD when the glasses are ready.")
            return false
        }

        val requested = invokeBool(sdk, mSdk_requestControl, false)
        Log.i(TAG, "requestControl() -> $requested")

        val controlledByMe = waitForControl(2500)
        val controlled = invokeBool(sdk, mSdk_isControlled, false)

        val layout = invoke(sdk, mSdk_getLayout)
        Log.i(TAG, "Chosen layout = ${layout?.toString() ?: "n/a"}")

        // Open channel with a no-op clear + commit
        val canvas = getCanvas()
        if (canvas != null) {
            safeInvoke(canvas, mCanvas_clearBg)
            safeInvoke(canvas, mCanvas_commit_void)
            Log.i(TAG, "commit() ok")
        }

        started = connected && controlledByMe && controlled
        Log.i(TAG, "HUD stream ${if (started) "started." else "start incomplete (no control)."}")
        return started
    }

    /**
     * Push a bitmap to the HUD as the background and commit.
     * Returns true if any draw path confirmed before commit.
     * Z100 expects 640x400; scales/letterboxes if needed.
     */
    @Synchronized
    fun pushBitmap(input: Bitmap?): Boolean {
        Log.i("MainActivity", "HUD push " + (input?.let { "${it.width}x${it.height}" } ?: "null bitmap"))
        if (!ensureReady()) return false

        val bmp = ensure640x400ARGB(input) ?: return false

        val canvas = getCanvas()
        if (canvas == null) {
            Log.w(TAG, "Canvas is null.")
            return false
        }

        // Always start from clean background to avoid stale state
        safeInvoke(canvas, mCanvas_clearBg)

        var ok = false

        // 1) Try Bitmap,int,int
        ok = ok or invokeDrawBitmapXY(canvas, bmp, 0, 0)

        // 2) Try Bitmap,Point[] (CW)
        if (!ok) ok = ok or invokeDrawBitmapQuad(canvas, bmp, quadCW(640, 400))

        // 3) Try Bitmap,Point[] (CCW)
        if (!ok) ok = ok or invokeDrawBitmapQuad(canvas, bmp, quadCCW(640, 400))

        if (!ok) {
            Log.w(TAG, "All draw paths attempted; nothing confirmed.")
            return false
        }

        var committed = safeInvoke(canvas, mCanvas_commit_void) != InvokeResult.EXCEPTION
        if (!committed && mCanvas_commit_cb != null) {
            committed = safeInvoke(canvas, mCanvas_commit_cb, null) != InvokeResult.EXCEPTION
        }
        return committed
    }

    /** Create and push a 640x400 checkerboard (bring-up). */
    fun pushCheckerboard(): Boolean {
        val b = Bitmap.createBitmap(640, 400, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val paint = Paint()
        val size = 40
        for (y in 0 until 400 step size) {
            var flip = ((y / size) % 2 == 0)
            for (x in 0 until 640 step size) {
                paint.color = if (flip) Color.BLACK else Color.WHITE
                c.drawRect(x.toFloat(), y.toFloat(), (x + size).toFloat(), (y + size).toFloat(), paint)
                flip = !flip
            }
        }
        return pushBitmap(b)
    }

    /** Stop sending; releases control if we own it. */
    @Synchronized
    fun stop() {
        val mine = invokeBool(sdk, mSdk_isControlledByMe, false)
        if (mine && mSdk_releaseControl != null) {
            safeInvoke(sdk, mSdk_releaseControl)
        }
        started = false
    }

    /* -------------------- Internals -------------------- */

    private fun ensureReady(): Boolean {
        if (!started) {
            Log.i(TAG, "HUD start failed (no control)")
            return false
        }
        val connected = invokeBool(sdk, mSdk_isConnected, false)
        val mine = invokeBool(sdk, mSdk_isControlledByMe, false)
        if (!connected || !mine) {
            Log.w(TAG, "Not connected/controlled anymore (connected=$connected, byMe=$mine)")
            return false
        }
        return true
    }

    private fun waitForControl(timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        var byMe = invokeBool(sdk, mSdk_isControlledByMe, false)
        var any = invokeBool(sdk, mSdk_isControlled, false)

        while (!(byMe && any) && System.currentTimeMillis() < end) {
            sleep(100)
            byMe = invokeBool(sdk, mSdk_isControlledByMe, false)
            any = invokeBool(sdk, mSdk_isControlled, false)
        }

        Log.i(TAG, "isControlledByMe() -> $byMe")
        Log.i(TAG, "isControlled() -> $any")
        return byMe && any
    }

    private fun getCanvas(): Any? {
        if (sdk == null || mSdk_getCanvas == null) return null
        val c = invoke(sdk, mSdk_getCanvas)
        if (c == null) Log.w(TAG, "getCanvas() returned null")
        return c
    }

    private fun invokeDrawBitmapXY(canvas: Any, bmp: Bitmap, x: Int, y: Int): Boolean {
        val m = mCanvas_drawBg_BitmapXY ?: return false
        val r = invoke(canvas, m, bmp, x, y)
        val ok = (r is Boolean) && r
        Log.i(TAG, "Attempt drawBackground(Bitmap,int,int) ${bmp.width}x${bmp.height} at $x,$y -> $ok")
        return ok
    }

    private fun invokeDrawBitmapQuad(canvas: Any, bmp: Bitmap, quad: Array<Point>): Boolean {
        val m = mCanvas_drawBg_BitmapQuad ?: return false

        val arr = JArray.newInstance(Point::class.java, quad.size)
        quad.forEachIndexed { i, p -> JArray.set(arr, i, p) }

        val desc = "${quad[0].x},${quad[0].y} | ${quad[1].x},${quad[1].y} | ${quad[2].x},${quad[2].y} | ${quad[3].x},${quad[3].y}"

        val r = invoke(canvas, m, bmp, arr)
        val ok = (r is Boolean) && r
        Log.i(TAG, "Attempt drawBackground(Bitmap,Point[]) ${bmp.width}x${bmp.height} quad=$desc -> $ok")
        return ok
    }

    private fun quadCW(w: Int, h: Int) = arrayOf(
        Point(0, 0),
        Point(w - 1, 0),
        Point(w - 1, h - 1),
        Point(0, h - 1)
    )

    private fun quadCCW(w: Int, h: Int) = arrayOf(
        Point(0, 0),
        Point(0, h - 1),
        Point(w - 1, h - 1),
        Point(w - 1, 0)
    )

    private fun ensure640x400ARGB(input: Bitmap?): Bitmap? {
        if (input == null) return null
        if (input.width == 640 && input.height == 400 && input.config == Bitmap.Config.ARGB_8888) {
            return input
        }

        val out = Bitmap.createBitmap(640, 400, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)

        val sx = 640f / input.width
        val sy = 400f / input.height
        val s = minOf(sx, sy)
        val dw = (input.width * s).toInt()
        val dh = (input.height * s).toInt()
        val dx = (640 - dw) / 2
        val dy = (400 - dh) / 2

        c.drawColor(Color.BLACK)
        val scaled = Bitmap.createScaledBitmap(input, dw, dh, true)
        c.drawBitmap(scaled, dx.toFloat(), dy.toFloat(), null)
        return out
    }

    /* -------------------- Reflection setup -------------------- */

    private fun reflectSdk() {
        try {
            sdkClass = Class.forName(CLS_SDK)
            mSdk_get = sdkClass!!.getMethod("get", Context::class.java)
            sdk = mSdk_get!!.invoke(null, appContext)

            mSdk_isAvailable = optMethod(sdkClass!!, "isAvailable")
            mSdk_isConnected = optMethod(sdkClass!!, "isConnected")
            mSdk_isControlled = optMethod(sdkClass!!, "isControlled")
            mSdk_isControlledByMe = optMethod(sdkClass!!, "isControlledByMe")
            mSdk_requestControl = optMethod(sdkClass!!, "requestControl")
            mSdk_releaseControl = optMethod(sdkClass!!, "releaseControl")
            mSdk_getCanvas = optMethod(sdkClass!!, "getCanvas")
            mSdk_getLayout = optMethod(sdkClass!!, "getLayout")

            mSdk_setLayout_any = findFirstSetLayout(sdkClass!!)

            canvasClass = Class.forName(CLS_SDK_CANVAS)
            mCanvas_clear = optMethod(canvasClass!!, "clear")
            mCanvas_clearBg = optMethod(canvasClass!!, "clearBackground")
            mCanvas_commit_void = optMethod(canvasClass!!, "commit") // no-arg
            mCanvas_commit_cb = findCommitWithCallback(canvasClass!!)

            mCanvas_drawBg_BitmapXY = optMethod(
                canvasClass!!,
                "drawBackground",
                Bitmap::class.java,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!
            )

            pointArrayClass = JArray.newInstance(Point::class.java, 0).javaClass
            mCanvas_drawBg_BitmapQuad = optMethod(
                canvasClass!!,
                "drawBackground",
                Bitmap::class.java,
                pointArrayClass!!
            )

            // Optional LVGL overloads
            try {
                val lvgl = Class.forName(CLS_LVGL_IMAGE)
                mCanvas_drawBg_LvglXY = optMethod(
                    canvasClass!!, "drawBackground",
                    lvgl, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!
                )
                mCanvas_drawBg_LvglQuad = optMethod(
                    canvasClass!!, "drawBackground",
                    lvgl, pointArrayClass!!
                )
            } catch (_: Throwable) {
                // LVGLImage may not be on classpath
            }

            Log.i(TAG, "Ultralite SDK reflected OK. Canvas draw=drawBackground(Bitmap,Point[]), commit=commit()")
        } catch (t: Throwable) {
            Log.e(TAG, "Ultralite SDK reflection failed", t)
            sdk = null
        }
    }

    private fun optMethod(cls: Class<*>, name: String, vararg sig: Class<*>): Method? =
        try { cls.getMethod(name, *sig) } catch (_: NoSuchMethodException) { null }

    private fun findFirstSetLayout(sdkCls: Class<*>): Method? =
        try {
            val layout = Class.forName(CLS_LAYOUT)
            optMethod(sdkCls, "setLayout", layout, Int::class.javaPrimitiveType!!)
                ?: optMethod(sdkCls, "setLayout", layout, Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!)
                ?: optMethod(
                    sdkCls, "setLayout", layout,
                    Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!,
                    Boolean::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!
                )
        } catch (_: Throwable) { null }

    private fun findCommitWithCallback(canvasCls: Class<*>): Method? =
        canvasCls.methods.firstOrNull { it.name == "commit" && it.parameterTypes.size == 1 }

    private enum class InvokeResult { OK, NULL, EXCEPTION }

    private fun invoke(target: Any?, m: Method?, vararg args: Any?): Any? {
        if (target == null || m == null) return null
        return try {
            m.invoke(target, *args)
        } catch (t: Throwable) {
            Log.w(TAG, "Invoke failed: ${m.name}", t)
            null
        }
    }

    private fun invokeBool(target: Any?, m: Method?, def: Boolean): Boolean {
        val r = invoke(target, m)
        return if (r is Boolean) r else def
    }

    private fun safeInvoke(target: Any?, m: Method?, vararg args: Any?): InvokeResult {
        if (target == null || m == null) return InvokeResult.NULL
        return try {
            m.invoke(target, *args)
            InvokeResult.OK
        } catch (t: Throwable) {
            Log.w(TAG, "Invoke failed: ${m.name}", t)
            InvokeResult.EXCEPTION
        }
    }

    private fun sleep(ms: Long) {
        try { Thread.sleep(ms) } catch (_: InterruptedException) {}
    }
}

