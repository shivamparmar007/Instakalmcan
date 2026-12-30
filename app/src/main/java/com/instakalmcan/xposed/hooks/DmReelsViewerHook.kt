package com.instakalmcan.xposed.hooks

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import com.instakalmcan.xposed.resolver.ResolvedTargets
import com.instakalmcan.xposed.util.HookSafe
import java.util.Collections
import java.util.WeakHashMap

/**
 * Requirement 3 (Direct Messages Exception + Scroll Lock):
 * - Keeps Reels opened from DM inbox or chat threads fully playable.
 * - Detects DM entry points via `ClipsViewerConfig` (`ClipsViewerSource` / `ClipsViewerDirectData`)
 *   and locks `ViewPager2` scrolling so the user cannot swipe to recommended Reels.
 *
 * Verified in Instagram v460.0.0.45.74:
 * - `ClipsViewerSource` enum values for DM entry points: `DIRECT`, `DIRECT_SEARCH`,
 *   `DIRECT_AD_FEED_OF_ADS`, `SHARED_REELS_INBOX`, `DIRECT_ICEBREAKER`,
 *   `CUTOUT_ATTRIBUTION_ON_DIRECT_MESSAGE`, `BLEND`.
 * - `LX/0Cgr` (`ClipsViewerViewPager` controller) has `Ef2(): Boolean` which directly controls
 *   `ViewPager2.setUserInputEnabled(!Ef2())`, and holds `ClipsViewerConfig` + `ViewPager2`.
 * - `LX/0AJC` (`ClipsViewerFragment`) exposes `ClipsViewerConfig` and `ViewPager2`.
 */
object DmReelsViewerHook {
    private val lockedViewPagers: MutableSet<Any> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val dmSourceNames = setOf(
        "DIRECT",
        "DIRECT_SEARCH",
        "DIRECT_AD_FEED_OF_ADS",
        "SHARED_REELS_INBOX",
        "DIRECT_ICEBREAKER",
        "CUTOUT_ATTRIBUTION_ON_DIRECT_MESSAGE",
        "DIRECT_CROSS_APP_SAVES",
        "BLEND",
    )

    fun install(classLoader: ClassLoader, targets: ResolvedTargets) {
        HookSafe.runSafe("DmReelsViewerHook") {
            hookViewPager2SetUserInputEnabled(classLoader)
            hookViewPagerController(classLoader, targets)
            hookClipsViewerFragment(classLoader, targets)
        }
    }

    private fun hookViewPager2SetUserInputEnabled(classLoader: ClassLoader) {
        val vp2Class = HookSafe.loadClassOrNull(classLoader, "androidx.viewpager2.widget.ViewPager2") ?: return
        HookSafe.hookAllMethodsSafe(
            clazz = vp2Class,
            methodName = "setUserInputEnabled",
            context = "VP2.setUserInputEnabled",
            before = { param ->
                val vp = param.thisObject ?: return@hookAllMethodsSafe
                if (lockedViewPagers.contains(vp)) {
                    param.args[0] = false
                }
            },
        )
    }

    private fun hookViewPagerController(classLoader: ClassLoader, targets: ResolvedTargets) {
        val ctrlClass = HookSafe.loadClassOrNull(classLoader, targets.clipsViewerViewPagerCtrlClass) ?: return

        // 1. Force native swipe-lock check (Ef2()Z in v460) to return true for DM entry points
        val lockMethodName = targets.clipsViewerLockMethodName
        if (!lockMethodName.isNullOrBlank()) {
            HookSafe.hookAllMethodsSafe(
                clazz = ctrlClass,
                methodName = lockMethodName,
                context = "ClipsCtrl.$lockMethodName",
                after = { param ->
                    val ctrl = param.thisObject ?: return@hookAllMethodsSafe
                    val config = HookSafe.findFieldByTypeName(
                        ctrl,
                        "com.instagram.clips.intf.ClipsViewerConfig",
                    )
                    if (isDmEntryPoint(config)) {
                        param.result = true
                        lockControllerViewPager(ctrl)
                    }
                },
            )
        }

        // 2. Also inspect controller methods/constructors so any ViewPager2 attached is locked immediately
        HookSafe.hookAllConstructorsSafe(ctrlClass, "ClipsCtrl.ctor") { param ->
            val ctrl = param.thisObject ?: return@hookAllConstructorsSafe
            val config = HookSafe.findFieldByTypeName(ctrl, "com.instagram.clips.intf.ClipsViewerConfig")
            if (isDmEntryPoint(config)) {
                lockControllerViewPager(ctrl)
            }
        }

        for (m in ctrlClass.declaredMethods) {
            if (m.parameterTypes.any { it.name == "androidx.viewpager2.widget.ViewPager2" } ||
                m.returnType == Void.TYPE && m.parameterCount == 0
            ) {
                HookSafe.hookMethodSafe(
                    method = m,
                    context = "ClipsCtrl.${m.name}",
                    after = { param ->
                        val ctrl = param.thisObject ?: return@hookMethodSafe
                        val config = HookSafe.findFieldByTypeName(
                            ctrl,
                            "com.instagram.clips.intf.ClipsViewerConfig",
                        )
                        if (isDmEntryPoint(config)) {
                            lockControllerViewPager(ctrl)
                        }
                    },
                )
            }
        }
        HookSafe.log("DmReelsViewerHook controller hooked: ${ctrlClass.name}")
    }

    private fun hookClipsViewerFragment(classLoader: ClassLoader, targets: ResolvedTargets) {
        val fragClass = HookSafe.loadClassOrNull(classLoader, targets.clipsViewerFragmentClass) ?: return
        val vp2Class = HookSafe.loadClassOrNull(classLoader, "androidx.viewpager2.widget.ViewPager2")

        HookSafe.hookAllMethodsSafe(
            clazz = fragClass,
            methodName = "onViewCreated",
            context = "ClipsViewerFragment.onViewCreated",
            after = { param ->
                val fragment = param.thisObject ?: return@hookAllMethodsSafe
                val config = resolveConfigFromFragment(fragment) ?: return@hookAllMethodsSafe
                if (!isDmEntryPoint(config)) return@hookAllMethodsSafe

                // Lock ViewPager2 via getter or view tree traversal
                for (m in fragClass.declaredMethods) {
                    if (m.parameterCount == 0 && m.returnType.name == "androidx.viewpager2.widget.ViewPager2") {
                        runCatching {
                            val vp = m.invoke(fragment)
                            if (vp != null) lockViewPager(vp)
                        }
                    }
                }
                val rootView = param.args.firstOrNull() as? View
                if (rootView != null && vp2Class != null) {
                    findAndLockViewPager2(rootView, vp2Class)
                }
            },
        )
        HookSafe.log("DmReelsViewerHook fragment hooked: ${fragClass.name}")
    }

    private fun resolveConfigFromFragment(fragment: Any): Any? {
        // Prefer zero-arg method returning ClipsViewerConfig (e.g., A1Q() in v460)
        for (m in fragment.javaClass.declaredMethods) {
            if (m.parameterCount == 0 && m.returnType.name == "com.instagram.clips.intf.ClipsViewerConfig") {
                val cfg = runCatching { m.invoke(fragment) }.getOrNull()
                if (cfg != null) return cfg
            }
        }
        // Fallback: check fragment arguments Bundle for KEY_CONFIG parcelable
        val args = runCatching {
            fragment.javaClass.getMethod("getArguments").invoke(fragment) as? Bundle
        }.getOrNull() ?: return null
        for (key in args.keySet()) {
            @Suppress("DEPRECATION")
            val v = runCatching { args.getParcelable<android.os.Parcelable>(key) }.getOrNull()
            if (v != null && v.javaClass.name == "com.instagram.clips.intf.ClipsViewerConfig") {
                return v
            }
        }
        return null
    }

    private fun lockControllerViewPager(ctrl: Any) {
        val vp = HookSafe.findFieldByTypeName(ctrl, "androidx.viewpager2.widget.ViewPager2") ?: return
        lockViewPager(vp)
    }

    private fun lockViewPager(vp: Any) {
        lockedViewPagers.add(vp)
        runCatching {
            val m = vp.javaClass.getMethod("setUserInputEnabled", Boolean::class.javaPrimitiveType)
            m.invoke(vp, false)
        }
    }

    private fun findAndLockViewPager2(view: View, vp2Class: Class<*>) {
        if (vp2Class.isInstance(view)) {
            lockViewPager(view)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findAndLockViewPager2(view.getChildAt(i), vp2Class)
            }
        }
    }

    /**
     * Returns true if [clipsViewerConfig] originates from Direct Messages.
     */
    fun isDmEntryPoint(clipsViewerConfig: Any?): Boolean {
        if (clipsViewerConfig == null) return false
        return try {
            val source = HookSafe.findFieldByTypeName(
                clipsViewerConfig,
                "com.instagram.clips.intf.ClipsViewerSource",
            )
            if (source != null) {
                val enumName = (source as? Enum<*>)?.name ?: source.toString()
                if (enumName in dmSourceNames ||
                    enumName.contains("DIRECT", ignoreCase = true) ||
                    enumName.contains("INBOX", ignoreCase = true)
                ) {
                    return true
                }
            }
            // Also check ClipsViewerDirectData != null on ClipsViewerConfig
            val directData = HookSafe.findFieldByTypeName(
                clipsViewerConfig,
                "com.instagram.clips.intf.ClipsViewerDirectData",
            )
            directData != null
        } catch (_: Throwable) {
            false
        }
    }
}
