package com.instakalmcan.xposed.util

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Field
import java.lang.reflect.Method

object HookSafe {
    private const val TAG = "[Instakalmcan]"

    fun log(msg: String) {
        runCatching { XposedBridge.log("$TAG $msg") }
    }

    fun logError(context: String, t: Throwable) {
        runCatching {
            XposedBridge.log("$TAG [$context] ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    inline fun runSafe(context: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            logError(context, t)
        }
    }

    fun loadClassOrNull(classLoader: ClassLoader, name: String?): Class<*>? {
        if (name.isNullOrBlank()) return null
        return try {
            XposedHelpers.findClass(name, classLoader)
        } catch (_: Throwable) {
            null
        }
    }

    fun hookAllMethodsSafe(
        clazz: Class<*>,
        methodName: String,
        context: String,
        before: ((XC_MethodHook.MethodHookParam) -> Unit)? = null,
        after: ((XC_MethodHook.MethodHookParam) -> Unit)? = null,
    ): Int {
        return try {
            val unhooks = XposedBridge.hookAllMethods(
                clazz,
                methodName,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (before != null) runSafe("$context.before") { before(param) }
                    }

                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (after != null) runSafe("$context.after") { after(param) }
                    }
                },
            )
            unhooks.size
        } catch (t: Throwable) {
            logError("$context.hook($methodName)", t)
            0
        }
    }

    fun hookAllConstructorsSafe(
        clazz: Class<*>,
        context: String,
        after: (XC_MethodHook.MethodHookParam) -> Unit,
    ): Int {
        return try {
            val unhooks = XposedBridge.hookAllConstructors(
                clazz,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runSafe("$context.ctor.after") { after(param) }
                    }
                },
            )
            unhooks.size
        } catch (t: Throwable) {
            logError("$context.hookCtor", t)
            0
        }
    }

    fun hookMethodSafe(
        method: Method,
        context: String,
        before: ((XC_MethodHook.MethodHookParam) -> Unit)? = null,
        after: ((XC_MethodHook.MethodHookParam) -> Unit)? = null,
    ): Boolean {
        return try {
            XposedBridge.hookMethod(
                method,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (before != null) runSafe("$context.before") { before(param) }
                    }

                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (after != null) runSafe("$context.after") { after(param) }
                    }
                },
            )
            true
        } catch (t: Throwable) {
            logError("$context.hookMethod(${method.name})", t)
            false
        }
    }

    fun allFields(clazz: Class<*>): List<Field> {
        val result = ArrayList<Field>()
        var cur: Class<*>? = clazz
        while (cur != null && cur != Any::class.java) {
            runCatching {
                for (f in cur.declaredFields) {
                    f.isAccessible = true
                    result.add(f)
                }
            }
            cur = cur.superclass
        }
        return result
    }

    fun findFieldByTypeName(target: Any, typeName: String): Any? {
        for (f in allFields(target.javaClass)) {
            if (f.type.name == typeName) {
                val value = runCatching { f.get(target) }.getOrNull()
                if (value != null) return value
            }
        }
        return null
    }
}
