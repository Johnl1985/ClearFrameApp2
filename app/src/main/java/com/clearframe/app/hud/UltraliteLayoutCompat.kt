package com.clearframe.app.hud

import android.util.Log
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Reflection helpers to reach UltraliteSDK/Canvas even if obfuscated.
 * Now detects SDK via getSdk(), sdk field, assignable field type, or this$0.
 */
object UltraliteLayoutCompat {
    private const val TAG = "UltraliteLayoutCompat"

    // Lazy resolve types we care about
    private val SDK_CLS: Class<*>? by lazy { runCatching { Class.forName("com.vuzix.ultralite.UltraliteSDK") }.getOrNull() }
    private val LAYOUT_CLS: Class<*>? by lazy { runCatching { Class.forName("com.vuzix.ultralite.Layout") }.getOrNull() }

    // ---------------- Public API ----------------

    /** Try to apply layout on whatever object you have (SDK preferred). */
    fun applyLayout(target: Any?, layout: Any?): Boolean {
        if (target == null || layout == null) return false

        // Prefer invoking on SDK
        val sdk = findSdk(target)
        if (sdk != null) {
            findAndInvokeSetLayout(sdk, layout)?.let { return it }
        }

        // Fall back to the object itself and then its outer owner
        findAndInvokeSetLayout(target, layout)?.let { return it }
        findOuterOwner(target)?.let { owner ->
            findAndInvokeSetLayout(owner, layout)?.let { return it }
        }

        Log.w(TAG, "applyLayout: no workable setLayout(...) on SDK/target/owner")
        return false
    }

    /** Try to make HUD visible (ensureVisible / show / setVisible(true) / etc.). */
    fun ensureVisible(target: Any?): Boolean {
        if (target == null) return false

        val sdk = findSdk(target)
        if (sdk != null && invokeVisibility(sdk) == true) return true
        if (invokeVisibility(target) == true) return true
        findOuterOwner(target)?.let { owner ->
            if (invokeVisibility(owner) == true) return true
        }

        Log.w(TAG, "ensureVisible: no visibility method found")
        return false
    }

    /** One-off debugging helper: dump declared & public methods. */
    fun dumpApi(label: String, target: Any?) {
        if (target == null) { Log.w(TAG, "dumpApi($label): null"); return }
        val c = target.javaClass
        Log.i(TAG, "── dumpApi[$label] class=${c.name}")
        c.declaredMethods.sortedBy { it.name }.forEach { Log.i(TAG, "  declared ${sig(it)}") }
        c.methods.sortedBy { it.name }.forEach { m ->
            if (m.declaringClass != c) Log.i(TAG, "  inherited ${sig(m)} from ${m.declaringClass.name}")
            else Log.i(TAG, "  public   ${sig(m)}")
        }
        c.declaredFields.forEach { f ->
            if (f.name == "this$0") {
                f.isAccessible = true
                Log.i(TAG, "  field this$0(outer) -> ${runCatching { f.get(target)?.javaClass?.name }.getOrNull()}")
            }
        }
    }

    /** Public resolver for other helpers. */
    fun findSdk(any: Any?): Any? = findSdkInternal(any)
    fun findCanvas(any: Any?): Any? = findCanvasInternal(any)

    // Back-compat for older references
    fun findOuterSdk(inner: Any?): Any? = findOuterOwner(inner)

    // ---------------- Internals ----------------

    private fun isSdk(obj: Any?): Boolean =
        obj != null && SDK_CLS?.isAssignableFrom(obj.javaClass) == true

    private fun findSdkInternal(any: Any?): Any? {
        if (any == null) return null
        if (isSdk(any)) return any

        val c = any.javaClass

        // 1) Direct getter getSdk()
        try {
            (c.methods + c.declaredMethods)
                .firstOrNull { it.name.equals("getSdk", true) && it.parameterCount == 0 }
                ?.let { m ->
                    m.isAccessible = true
                    val v = m.invoke(any)
                    if (isSdk(v)) return v
                }
        } catch (_: Throwable) {}

        // 2) Field literally named "sdk"
        try {
            c.declaredFields.firstOrNull { it.name.equals("sdk", true) }?.let { f ->
                f.isAccessible = true
                val v = f.get(any)
                if (isSdk(v)) return v
            }
        } catch (_: Throwable) {}

        // 3) Any field whose type is assignable to UltraliteSDK
        try {
            c.declaredFields.firstOrNull { f -> SDK_CLS?.isAssignableFrom(f.type) == true }?.let { f ->
                f.isAccessible = true
                val v = f.get(any)
                if (isSdk(v)) return v
            }
        } catch (_: Throwable) {}

        // 4) Outer owner chain (e.g., inner classes)
        findOuterOwner(any)?.let { outer ->
            val v = findSdkInternal(outer)
            if (isSdk(v)) return v
        }

        return null
    }

    private fun findCanvasInternal(any: Any?): Any? {
        if (any == null) return null
        val c = any.javaClass

        // getCanvas()
        try {
            (c.methods + c.declaredMethods)
                .firstOrNull { it.name == "getCanvas" && it.parameterCount == 0 }
                ?.let { m -> m.isAccessible = true; return m.invoke(any) }
        } catch (_: Throwable) {}

        // field named "canvas"
        try {
            c.declaredFields.firstOrNull { it.name.equals("canvas", true) }?.let { f ->
                f.isAccessible = true
                return f.get(any)
            }
        } catch (_: Throwable) {}

        return null
    }

    /** Try to get outer owner via synthetic inner-class field this$0. */
    private fun findOuterOwner(inner: Any?): Any? = runCatching {
        val f: Field = inner!!.javaClass.getDeclaredField("this$0")
        f.isAccessible = true
        f.get(inner)
    }.getOrNull()

    private fun findAndInvokeSetLayout(owner: Any, layout: Any): Boolean? {
        val cls = owner.javaClass
        val candidates = (cls.declaredMethods + cls.methods)
            .filter { it.name == "setLayout" }
            .distinctBy { sig(it) }

        if (candidates.isEmpty()) {
            Log.d(TAG, "setLayout: none on ${cls.name}")
            return null
        }

        for (m in candidates) {
            try {
                m.isAccessible = true
                val p = m.parameterTypes
                val args = when (p.size) {
                    1 -> arrayOf(matchLayoutArg(layout, p[0]) ?: continue)
                    2 -> {
                        val a0 = matchLayoutArg(layout, p[0]) ?: continue
                        val a1 = defaultArgFor(p[1]) ?: continue
                        arrayOf(a0, a1)
                    }
                    3 -> {
                        val a0 = matchLayoutArg(layout, p[0]) ?: continue
                        val a1 = defaultArgFor(p[1]) ?: continue
                        val a2 = defaultArgFor(p[2]) ?: continue
                        arrayOf(a0, a1, a2)
                    }
                    4 -> {
                        val a0 = matchLayoutArg(layout, p[0]) ?: continue
                        val a1 = defaultArgFor(p[1]) ?: continue
                        val a2 = defaultArgFor(p[2]) ?: continue
                        val a3 = defaultArgFor(p[3]) ?: continue
                        arrayOf(a0, a1, a2, a3)
                    }
                    else -> continue
                }
                m.invoke(owner, *args)
                Log.i(TAG, "setLayout OK via ${sig(m)} on ${cls.name}")
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "setLayout failed via ${sig(m)}: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
        return false
    }

    private fun invokeVisibility(owner: Any): Boolean? {
        val names = listOf("ensureVisible", "show", "setVisible", "setVisibility", "activate", "requestFocus")
        val methods = (owner.javaClass.declaredMethods + owner.javaClass.methods)
            .filter { it.name in names }
            .distinctBy { sig(it) }

        if (methods.isEmpty()) return null

        for (m in methods) {
            try {
                m.isAccessible = true
                val p = m.parameterTypes
                val args = when (p.size) {
                    0 -> emptyArray()
                    1 -> arrayOf(defaultArgFor(p[0]) ?: continue)
                    2 -> {
                        val a = defaultArgFor(p[0]) ?: continue
                        val b = defaultArgFor(p[1]) ?: continue
                        arrayOf(a, b)
                    }
                    else -> continue
                }
                m.invoke(owner, *args)
                Log.i(TAG, "visibility OK via ${sig(m)} on ${owner.javaClass.name}")
                return true
            } catch (_: Throwable) { /* try next */ }
        }
        return false
    }

    private fun matchLayoutArg(layout: Any, paramType: Class<*>): Any? {
        val l = layout.javaClass
        return when {
            paramType.isAssignableFrom(l) -> layout
            (paramType.isEnum && l.isEnum && short(paramType) == short(l)) -> layout
            (short(paramType) == "Layout" && (l.name.contains("Layout") || LAYOUT_CLS?.isAssignableFrom(l) == true)) -> layout
            else -> null
        }
    }

    private fun defaultArgFor(t: Class<*>): Any? = when {
        t == java.lang.Boolean.TYPE || t == java.lang.Boolean::class.java -> true
        t == java.lang.Integer.TYPE || t == java.lang.Integer::class.java -> 0
        t == java.lang.Long.TYPE    || t == java.lang.Long::class.java    -> 0L
        t == java.lang.Float.TYPE   || t == java.lang.Float::class.java   -> 0f
        t == java.lang.Double.TYPE  || t == java.lang.Double::class.java  -> 0.0
        t.isEnum -> t.enumConstants?.firstOrNull()
        Modifier.isAbstract(t.modifiers) -> null
        else -> runCatching { t.getDeclaredConstructor().apply { isAccessible = true }.newInstance() }.getOrNull()
    }

    private fun sig(m: Method): String =
        "${Modifier.toString(m.modifiers)} ${m.returnType.name} ${m.name}(${m.parameterTypes.joinToString(","){ it.name }})"

    private fun short(c: Class<*>) = c.name.substringAfterLast('.')
}

