package com.instakalmcan.xposed.hooks

import com.instakalmcan.xposed.resolver.ResolvedTargets
import com.instakalmcan.xposed.util.HookSafe
import de.robv.android.xposed.XC_MethodHook

/**
 * Requirement 1: Remove the Reels (`CLIPS`) tab from Instagram's bottom navigation bar.
 *
 * Verified in Instagram v460.0.0.45.74:
 * - Tab enum: `LX/03cx` (`__redex_internal_original_name = "IgTab"`), where `CLIPS` (`A08`) has
 *   `fragment_clips` / `clips_viewer_clips_tab`.
 * - Tab builder: `LX/00UI`, whose methods returning `java.util.List` (`A01()`, `A05(UserSession, Z)`)
 *   supply the ordered list of tabs to `LX/00UH`.
 */
object BottomNavHook {
    fun install(classLoader: ClassLoader, targets: ResolvedTargets) {
        HookSafe.runSafe("BottomNavHook") {
            val builderClass = HookSafe.loadClassOrNull(classLoader, targets.tabBarBuilderClass)
            if (builderClass == null) {
                HookSafe.log("BottomNavHook: tabBarBuilderClass not resolved, skipping")
                return
            }

            val igTabClassName = targets.igTabClass
            var hookedCount = 0

            for (method in builderClass.declaredMethods) {
                if (!List::class.java.isAssignableFrom(method.returnType)) continue
                val ok = HookSafe.hookMethodSafe(
                    method = method,
                    context = "BottomNavHook.${method.name}",
                    after = { param ->
                        filterClipsTabResult(param, igTabClassName)
                    },
                )
                if (ok) hookedCount++
            }

            HookSafe.log("BottomNavHook installed on ${builderClass.name} ($hookedCount methods)")
        }
    }

    private fun filterClipsTabResult(param: XC_MethodHook.MethodHookParam, igTabClassName: String?) {
        val list = param.result as? List<*> ?: return
        if (list.isEmpty()) return

        var changed = false
        val filtered = ArrayList<Any?>(list.size)
        for (item in list) {
            if (isClipsTabEnum(item, igTabClassName)) {
                changed = true
            } else {
                filtered.add(item)
            }
        }
        if (changed) {
            param.result = filtered
        }
    }

    private fun isClipsTabEnum(item: Any?, igTabClassName: String?): Boolean {
        if (item == null) return false
        if (igTabClassName != null && item.javaClass.name != igTabClassName) return false
        if (item is Enum<*>) {
            if (item.name == "CLIPS") return true
        }
        return item.toString() == "CLIPS"
    }
}
