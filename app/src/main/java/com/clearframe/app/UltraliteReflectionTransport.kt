package com.clearframe.app

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.clearframe.app.hud.LinkStatus
import java.lang.reflect.Method

/**
 * Reflection-based bridge to Vuzix Ultralite-style APIs.
 * It compiles without the vendor SDK and degrades to logs if nothing is found.
 *
 * Public API (used by Z100HudMirror / UI):
 *   - connect(context): Boolean
 *   - requestControl(): Boolean
 *   - pingText(title, msg): Unit
 *   - sendImage(bitmap): Unit   (not used by UI yet, but ready)
 *   - status(): LinkStatus?
 *   - disconnect(): Unit
 */
object UltraliteReflectionTransport {
    private const val TAG = "ULT_REFLECT"

    // ---------- Class & method candidates (broad) ----------
    private val classCandidates = listOf(
        "com.vuzix.ultralite.UltraliteSDK",
        "com.vuzix.ultralite.UltraliteManager",
        "com.vuzix.ultralite.Ultralite",
        "com.vuzix.glasses.ultralite.UltraliteManager",
        "com.vuzix.glasses.ultralite.UltraliteSDK",
        "com.vuzix.connect.UltraliteManager",
        "com.vuzix.hud.UltraliteManager"
    )

    private val initNames = setOf(
        "initialize","initialise","init","start","connect","open","bind","link",
        "enable","acquire","activate","attach","startSession","connectToDevice","bindService"
    )
    private val connectNames = setOf("connect","open","bind","start")
    private val linkNames    = setOf("link","startSession","connectToDevice","attach")
    private val reqCtrlNames = setOf("requestControl","acquire","takeControl","enableControl")
    private val discNames    = setOf("disconnect","stop","close","release")

    private val textNames    = setOf("sendText","sendNotification","showText","toast","notify")
    private val isConnNames  = setOf("isConnected","getConnected","connected")
    private val isLinkNames  = setOf("isLinked","getLinked","linked")
    private val isCtrlNames  = setOf("isControlledByMe","isControlled","getControlledByMe")

    private val frameNames   = listOf("sendFrame","sendImage","display","displayFrame","pushFrame","render")

    // ---------- Resolved reflection artifacts ----------
    private var sdk: Any? = null
    private var mInit: Method? = null
    private var mConnect: Method? = null
    private var mLink: Method? = null
    private var mReqCtrl: Method? = null
    private var mDisconnect: Method? = null
    private var mSendText: Method? = null
    private var mSendImage: Method? = null
    private var mIsConnected: Method? = null
    private var mIsLinked: Method? = null
    private var mIsControlled: Method? = null

    // ---------- Public API ----------
    fun connect(context: Context): Boolean {
        ensureSdk()
        val s = sdk ?: run {
            Log.i(TAG, "No SDK classes present; log-only mode.")
            return false
        }

        // Optional generic init(Context)
        mInit = mInit ?: findByNames(s.javaClass, initNames, preferContext = true)
        invokeMaybe(s, mInit, context)

        // Try to connect/bind/open
        mConnect = mConnect ?: findByNames(s.javaClass, connectNames, allowZeroParam = true, preferContext = true)
        invokeMaybe(s, mConnect, context)

        // Try link/startSession/etc
        mLink = mLink ?: findByNames(s.javaClass, linkNames, allowZeroParam = true, preferContext = true)
        invokeMaybe(s, mLink, context)

        // Resolve getters
        mIsConnected = mIsConnected ?: findGetter(s.javaClass, isConnNames)
        mIsLinked    = mIsLinked    ?: findGetter(s.javaClass, isLinkNames)
        mIsControlled= mIsControlled?: findGetter(s.javaClass, isCtrlNames)

        return status()?.connected == true
    }

    fun requestControl(): Boolean {
        val s = sdk ?: return false
        mReqCtrl = mReqCtrl ?: findByNames(s.javaClass, reqCtrlNames, allowZeroParam = true, preferContext = false)
        val r = invokeMaybe(s, mReqCtrl)
        return (r as? Boolean) ?: (status()?.controlledByMe == true)
    }

    fun pingText(title: String, msg: String) {
        val s = sdk ?: run { Log.i(TAG, "pingText: no SDK instance"); return }
        mSendText = mSendText ?: findTextSender(s.javaClass)
        if (mSendText == null) { Log.i(TAG, "No text/notification method found"); return }
        try {
            when (mSendText!!.parameterCount) {
                1 -> mSendText!!.invoke(s, msg)
                2 -> mSendText!!.invoke(s, title, msg)
                else -> mSendText!!.invoke(s, title, msg) // best effort
            }
        } catch (t: Throwable) {
            Log.w(TAG, "pingText failed", t)
        }
    }

    fun sendImage(bitmap: Bitmap) {
        val s = sdk ?: run { Log.i(TAG, "sendImage: no SDK instance"); return }
        mSendImage = mSendImage ?: findFrameSender(s.javaClass)
        if (mSendImage == null) { Log.i(TAG, "No frame/image method found"); return }
        try {
            val p = mSendImage!!.parameterTypes.first()
            if (Bitmap::class.java.isAssignableFrom(p)) {
                mSendImage!!.invoke(s, bitmap)
            } else {
                val baos = java.io.ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
                mSendImage!!.invoke(s, baos.toByteArray())
            }
        } catch (t: Throwable) {
            Log.w(TAG, "sendImage failed", t)
        }
    }

    fun status(): LinkStatus? {
        val s = sdk ?: return LinkStatus(false, false, false)
        fun callBool(m: Method?): Boolean =
            try { (m?.invoke(s) as? Boolean) ?: false } catch (_: Throwable) { false }
        return LinkStatus(
            connected      = callBool(mIsConnected),
            linked         = callBool(mIsLinked),
            controlledByMe = callBool(mIsControlled)
        )
    }

    fun disconnect() {
        val s = sdk ?: return
        mDisconnect = mDisconnect ?: findByNames(s.javaClass, discNames, allowZeroParam = true)
        invokeMaybe(s, mDisconnect)
    }

    // ---------- Internals ----------
    private fun ensureSdk() {
        if (sdk != null) return
        for (cn in classCandidates) {
            try {
                val clazz = Class.forName(cn)
                sdk = try {
                    clazz.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
                } catch (_: Throwable) {
                    // Some managers expose a static singleton (e.g., getInstance/get())
                    clazz.methods.firstOrNull {
                        (it.name.equals("getInstance", true) || it.name.equals("get", true))
                                && it.parameterCount == 0
                    }?.invoke(null)
                }
                if (sdk != null) {
                    Log.i(TAG, "Using SDK class: $cn")
                    break
                }
            } catch (_: Throwable) {
                // try next
            }
        }
        if (sdk == null) Log.i(TAG, "No Ultralite class found; staying in log-only mode.")
    }

    private fun findByNames(
        cl: Class<*>,
        names: Collection<String>,
        allowZeroParam: Boolean = false,
        preferContext: Boolean = false
    ): Method? {
        // Prefer Context-arg if requested
        if (preferContext) {
            cl.methods.firstOrNull { m ->
                names.any { it.equals(m.name, true) } &&
                        m.parameterCount == 1 &&
                        Context::class.java.isAssignableFrom(m.parameterTypes[0])
            }?.let { return it.apply { isAccessible = true } }
        }
        // Otherwise, any matching name (optionally zero-arg)
        return cl.methods.firstOrNull { m ->
            names.any { it.equals(m.name, true) } &&
                    (if (allowZeroParam) m.parameterCount in 0..1 else m.parameterCount == 1)
        }?.apply { isAccessible = true }
    }

    private fun findGetter(cl: Class<*>, names: Collection<String>): Method? =
        cl.methods.firstOrNull { m ->
            names.any { it.equals(m.name, true) } &&
                    m.parameterCount == 0 &&
                    (m.returnType == java.lang.Boolean.TYPE || m.returnType == java.lang.Boolean::class.java)
        }?.apply { isAccessible = true }

    private fun findTextSender(cl: Class<*>): Method? =
        cl.methods.firstOrNull { m ->
            textNames.any { it.equals(m.name, true) } && m.parameterCount in 1..3
        }?.apply { isAccessible = true }

    private fun findFrameSender(cl: Class<*>): Method? {
        for (name in frameNames) {
            cl.methods.firstOrNull { m ->
                m.name.equals(name, true) &&
                        m.parameterCount == 1 &&
                        (Bitmap::class.java.isAssignableFrom(m.parameterTypes[0]) ||
                                ByteArray::class.java.isAssignableFrom(m.parameterTypes[0]))
            }?.let { return it.apply { isAccessible = true } }
        }
        return null
    }

    private fun invokeMaybe(target: Any, method: Method?, vararg args: Any?): Any? =
        try { method?.invoke(target, *args) } catch (t: Throwable) {
            Log.w(TAG, "invoke ${method?.name} failed", t); null
        }
}

