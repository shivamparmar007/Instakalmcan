package com.instakalmcan.xposed

import android.app.Application
import com.instakalmcan.xposed.hooks.BottomNavHook
import com.instakalmcan.xposed.hooks.DmReelsViewerHook
import com.instakalmcan.xposed.hooks.ExploreSearchReelsFilterHook
import com.instakalmcan.xposed.hooks.FeedReelsFilterHook
import com.instakalmcan.xposed.resolver.TargetResolver
import com.instakalmcan.xposed.util.HookSafe
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.atomic.AtomicBoolean

class MainHook : IXposedHookZygoteInit, IXposedHookLoadPackage {
    companion object {
        private val TARGET_PACKAGES = setOf(
            "com.instagram.android",
            "com.instagram.instakalmcan",
            "com.instagram.noreel",
        )
        private val initialized = AtomicBoolean(false)

        @Volatile
        var modulePath: String? = null
            private set
    }

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        modulePath = startupParam.modulePath
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName !in TARGET_PACKAGES) return
        if (lpparam.processName !in TARGET_PACKAGES) return

        HookSafe.runSafe("MainHook.handleLoadPackage") {
            HookSafe.log("Attaching to ${lpparam.packageName} (${lpparam.appInfo.sourceDir})")

            // Pre-resolve MessageDigestSpi so Android 17 ART runtime verifier doesn't reject X.00BP on first startup.
            runCatching {
                Class.forName("java.security.MessageDigestSpi", true, lpparam.classLoader)
                Class.forName("java.security.MessageDigest", true, lpparam.classLoader)
            }

            // Hook Application.onCreate (before) so Context is ready in both LSPosed and LSPatch,
            // and hooks are installed before InstagramAppShell.onCreate initializes tabs/feeds.
            HookSafe.hookAllMethodsSafe(
                clazz = Application::class.java,
                methodName = "onCreate",
                context = "Application.onCreate",
                before = { param ->
                    if (!initialized.compareAndSet(false, true)) return@hookAllMethodsSafe
                    val app = param.thisObject as? Application ?: return@hookAllMethodsSafe
                    val cl = app.classLoader ?: lpparam.classLoader
                    val apkPath = lpparam.appInfo.sourceDir

                    HookSafe.runSafe("Instakalmcan.init") {
                        val targets = TargetResolver.resolve(apkPath, app, modulePath)
                        BottomNavHook.install(cl, targets)
                        FeedReelsFilterHook.install(cl, targets)
                        ExploreSearchReelsFilterHook.install(cl, targets)
                        DmReelsViewerHook.install(cl, targets)
                        HookSafe.log("All Instakalmcan hooks initialized.")
                    }
                },
            )
        }
    }
}
