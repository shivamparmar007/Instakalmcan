package com.instakalmcan.xposed.resolver

import android.content.Context
import android.content.pm.PackageInfo
import android.os.Build
import com.instakalmcan.xposed.util.HookSafe
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.util.zip.ZipFile

data class ResolvedTargets(
    val igTabClass: String? = null,
    val tabBarBuilderClass: String? = null,
    val mediaClass: String? = null,
    val feedItemClass: String? = null,
    val feedResponseClass: String? = null,
    val feedTimelineResponseClass: String? = null,
    val feedParserClass: String? = null,
    val groupedFeedParserClass: String? = null,
    val exploreItemClass: String? = null,
    val exploreClipsItemClass: String? = null,
    val exploreItemParserClass: String? = null,
    val exploreGridBuilderClass: String? = null,
    val clipsViewerFragmentClass: String? = null,
    val clipsViewerViewPagerCtrlClass: String? = null,
    val clipsViewerLockMethodName: String? = null,
)

/**
 * Resolves obfuscated Instagram classes dynamically using DexKit and caches results
 * per Instagram `versionCode` in app SharedPreferences so cold starts stay fast.
 */
object TargetResolver {
    private const val PREF_NAME = "instakalmcan_targets_v2"
    private const val KEY_VERSION = "ig_version_code"

    // Verified exact classes for Instagram v460.0.0.45.74 (versionCode = 386614125L)
    private const val V460_VERSION_CODE = 386614125L
    private val V460_FALLBACK = ResolvedTargets(
        igTabClass = "X.03cx",
        tabBarBuilderClass = "X.00UI",
        mediaClass = "X.06xt",
        feedItemClass = "X.08pw",
        feedResponseClass = "X.00oX",
        feedTimelineResponseClass = "X.00oY",
        feedParserClass = "X.03cc",
        groupedFeedParserClass = "X.04Or",
        exploreItemClass = "X.0A85",
        exploreClipsItemClass = "X.08U5",
        exploreItemParserClass = "X.0A7J",
        exploreGridBuilderClass = "X.09W7",
        clipsViewerFragmentClass = "X.0AJC",
        clipsViewerViewPagerCtrlClass = "X.0Cgr",
        clipsViewerLockMethodName = "Ef2",
    )

    fun resolve(apkPath: String, context: Context?, modulePath: String? = null): ResolvedTargets {
        val versionCode = readVersionCode(context)
        if (context != null && versionCode > 0) {
            val cached = loadFromCache(context, versionCode)
            if (cached != null) {
                HookSafe.log("Loaded cached targets for versionCode=$versionCode")
                return cached
            }
        }

        val resolved = runCatching {
            loadDexKitLibrary(context, modulePath)
            DexKitBridge.create(apkPath).use { bridge ->
                queryWithDexKit(bridge)
            }
        }.onFailure {
            HookSafe.logError("TargetResolver.dexkit", it)
        }.getOrNull()

        val finalTargets = mergeWithFallback(resolved, versionCode)
        if (context != null && versionCode > 0 && resolved != null) {
            saveToCache(context, versionCode, finalTargets)
        }
        return finalTargets
    }

    @Volatile
    private var dexkitLoaded = false

    private fun loadDexKitLibrary(context: Context?, modulePath: String?) {
        if (dexkitLoaded) return
        val apkSource = modulePath ?: runCatching {
            context?.packageManager?.getApplicationInfo("com.instakalmcan.xposed", 0)?.sourceDir
        }.getOrNull()
        if (context != null && !apkSource.isNullOrBlank()) {
            val outFile = File(context.codeCacheDir, "instakalmcan_libdexkit.so")
            if (extractLibFromApk(apkSource, outFile)) {
                System.load(outFile.absolutePath)
                dexkitLoaded = true
                return
            }
        }
        System.loadLibrary("dexkit")
        dexkitLoaded = true
    }

    private fun extractLibFromApk(apkPath: String, outFile: File): Boolean {
        return runCatching {
            ZipFile(apkPath).use { zip ->
                val is64 = android.os.Process.is64Bit()
                val supported = (Build.SUPPORTED_ABIS ?: arrayOf("arm64-v8a", "armeabi-v7a"))
                    .filter { abi -> if (is64) abi.contains("64") else !abi.contains("64") }
                val candidates = supported.ifEmpty {
                    if (is64) listOf("arm64-v8a", "x86_64") else listOf("armeabi-v7a", "x86")
                }
                val entry = candidates.firstNotNullOfOrNull { abi ->
                    zip.getEntry("lib/$abi/libdexkit.so")
                } ?: return false

                if (!outFile.exists() || outFile.length() != entry.size || outFile.canWrite()) {
                    val tmpFile = File(outFile.parentFile, "${outFile.name}.tmp")
                    if (tmpFile.exists()) tmpFile.delete()
                    zip.getInputStream(entry).use { input ->
                        tmpFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    // Android 14+ enforces W^X: dynamically loaded .so files must be read-only.
                    tmpFile.setReadable(true, false)
                    tmpFile.setExecutable(true, false)
                    tmpFile.setWritable(false, false)
                    if (outFile.exists()) outFile.delete()
                    check(tmpFile.renameTo(outFile)) {
                        "Failed to rename ${tmpFile.absolutePath} to ${outFile.absolutePath}"
                    }
                    outFile.setWritable(false, false)
                }
                true
            }
        }.getOrDefault(false)
    }

    private fun queryWithDexKit(bridge: DexKitBridge): ResolvedTargets {
        val igTab = bridge.findClass {
            searchPackages("X")
            matcher {
                usingStrings(
                    "fragment_feed",
                    "fragment_clips",
                    "clips_viewer_clips_tab",
                    "fragment_search",
                    "fragment_profile",
                )
            }
        }.firstOrNull()

        val tabBuilder = if (igTab != null) {
            bridge.findClass {
                searchPackages("X")
                matcher {
                    usingStrings("default")
                    methods {
                        add {
                            usingStrings("default")
                            returnType = igTab.name
                        }
                    }
                }
            }.firstOrNull()
        } else null

        val mediaClass = bridge.findClass {
            searchPackages("X")
            matcher {
                fields {
                    addForType("com.instagram.pando.livetree.LiveTreeJNI")
                }
                methods {
                    add {
                        usingNumbers(0x3c79388a, -0x1478c335)
                    }
                }
            }
        }.firstOrNull()

        val feedItem = bridge.findClass {
            searchPackages("X")
            matcher {
                usingStrings("feedContent", "feedItemType")
                fields {
                    addForType("com.instagram.api.schemas.ClipsNetego")
                }
            }
        }.firstOrNull()

        val feedParser = bridge.findClass {
            searchPackages("X")
            matcher {
                usingStrings("feed_items", "more_available", "auto_load_more_enabled")
                methods {
                    add {
                        returnType = "java.lang.Object"
                    }
                }
            }
        }.firstOrNull()

        val feedTimelineResp = bridge.findClass {
            searchPackages("X")
            matcher {
                methods {
                    add { returnType = "long" }
                    add { returnType = "boolean" }
                }
                fields {
                    addForType("com.instagram.api.schemas.TextAppFediFeedMetadataImpl")
                }
            }
        }.firstOrNull()

        val feedResponse = if (feedTimelineResp != null) {
            bridge.findClass {
                searchPackages("X")
                matcher {
                    fields {
                        addForType(feedTimelineResp.name)
                        addForType("java.util.List")
                    }
                    methods {
                        add {
                            paramCount(0)
                            returnType = "java.util.List"
                        }
                    }
                }
            }.firstOrNull()
        } else null

        val groupedFeedParser = bridge.findClass {
            searchPackages("X")
            matcher {
                usingStrings("feed_items", "show_group_text", "pagination_source")
                methods {
                    add { returnType = "java.lang.Object" }
                }
            }
        }.firstOrNull()

        val exploreItem = bridge.findClass {
            searchPackages("X")
            matcher {
                usingStrings("map_tile_with_pins")
                fields {
                    addForType("com.instagram.model.keyword.KeywordRecommendations")
                }
            }
        }.firstOrNull()

        val exploreItemParser = bridge.findClass {
            searchPackages("X")
            matcher {
                usingStrings(
                    "media_location_map",
                    "interest_keyword_recommendation",
                    "account_recs_3up",
                    "media_or_ad",
                )
            }
        }.firstOrNull()

        val exploreGridBuilder = bridge.findClass {
            searchPackages("X")
            matcher {
                usingStrings("video_chaining", "map_tile_with_pins")
            }
        }.firstOrNull()

        val clipsViewerFragment = bridge.findClass {
            searchPackages("X")
            matcher {
                usingStrings(
                    "Argument not found for ClipsViewerLauncher.KEY_CONFIG",
                    "clipsViewerViewPager",
                )
            }
        }.firstOrNull()

        val viewPagerCtrl = bridge.findClass {
            searchPackages("X")
            matcher {
                fields {
                    addForType("androidx.viewpager2.widget.ViewPager2")
                    addForType("com.instagram.clips.intf.ClipsViewerConfig")
                }
            }
        }.firstOrNull()

        val lockMethod = viewPagerCtrl?.findMethod {
            matcher {
                paramCount(0)
                returnType = "boolean"
            }
        }?.firstOrNull { m ->
            m.usingFields.any { it.field.descriptor.contains("ClipsViewerConfig") }
        }

        val exploreClipsItem = bridge.findClass {
            searchPackages("X")
            matcher {
                fields {
                    addForType("com.instagram.api.schemas.PagingInfo")
                }
                methods {
                    add {
                        usingStrings("clips")
                    }
                }
            }
        }.firstOrNull()?.name

        return ResolvedTargets(
            igTabClass = igTab?.name,
            tabBarBuilderClass = tabBuilder?.name,
            mediaClass = mediaClass?.name,
            feedItemClass = feedItem?.name,
            feedResponseClass = feedResponse?.name,
            feedTimelineResponseClass = feedTimelineResp?.name,
            feedParserClass = feedParser?.name,
            groupedFeedParserClass = groupedFeedParser?.name,
            exploreItemClass = exploreItem?.name,
            exploreClipsItemClass = exploreClipsItem,
            exploreItemParserClass = exploreItemParser?.name,
            exploreGridBuilderClass = exploreGridBuilder?.name,
            clipsViewerFragmentClass = clipsViewerFragment?.name,
            clipsViewerViewPagerCtrlClass = viewPagerCtrl?.name,
            clipsViewerLockMethodName = lockMethod?.name,
        )
    }

    private fun mergeWithFallback(resolved: ResolvedTargets?, versionCode: Long): ResolvedTargets {
        val fb = if (versionCode == V460_VERSION_CODE || resolved == null) V460_FALLBACK else ResolvedTargets()
        if (resolved == null) return fb
        return ResolvedTargets(
            igTabClass = resolved.igTabClass ?: fb.igTabClass,
            tabBarBuilderClass = resolved.tabBarBuilderClass ?: fb.tabBarBuilderClass,
            mediaClass = resolved.mediaClass ?: fb.mediaClass,
            feedItemClass = resolved.feedItemClass ?: fb.feedItemClass,
            feedResponseClass = resolved.feedResponseClass ?: fb.feedResponseClass,
            feedTimelineResponseClass = resolved.feedTimelineResponseClass ?: fb.feedTimelineResponseClass,
            feedParserClass = resolved.feedParserClass ?: fb.feedParserClass,
            groupedFeedParserClass = resolved.groupedFeedParserClass ?: fb.groupedFeedParserClass,
            exploreItemClass = resolved.exploreItemClass ?: fb.exploreItemClass,
            exploreClipsItemClass = resolved.exploreClipsItemClass ?: fb.exploreClipsItemClass,
            exploreItemParserClass = resolved.exploreItemParserClass ?: fb.exploreItemParserClass,
            exploreGridBuilderClass = resolved.exploreGridBuilderClass ?: fb.exploreGridBuilderClass,
            clipsViewerFragmentClass = resolved.clipsViewerFragmentClass ?: fb.clipsViewerFragmentClass,
            clipsViewerViewPagerCtrlClass = resolved.clipsViewerViewPagerCtrlClass ?: fb.clipsViewerViewPagerCtrlClass,
            clipsViewerLockMethodName = resolved.clipsViewerLockMethodName ?: fb.clipsViewerLockMethodName,
        )
    }

    private fun readVersionCode(context: Context?): Long {
        if (context == null) return -1L
        return runCatching {
            val info: PackageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        }.getOrDefault(-1L)
    }

    private fun loadFromCache(context: Context, versionCode: Long): ResolvedTargets? {
        return runCatching {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            if (prefs.getLong(KEY_VERSION, -1L) != versionCode) return null
            ResolvedTargets(
                igTabClass = prefs.getString("igTabClass", null),
                tabBarBuilderClass = prefs.getString("tabBarBuilderClass", null),
                mediaClass = prefs.getString("mediaClass", null),
                feedItemClass = prefs.getString("feedItemClass", null),
                feedResponseClass = prefs.getString("feedResponseClass", null),
                feedTimelineResponseClass = prefs.getString("feedTimelineResponseClass", null),
                feedParserClass = prefs.getString("feedParserClass", null),
                groupedFeedParserClass = prefs.getString("groupedFeedParserClass", null),
                exploreItemClass = prefs.getString("exploreItemClass", null),
                exploreClipsItemClass = prefs.getString("exploreClipsItemClass", null),
                exploreItemParserClass = prefs.getString("exploreItemParserClass", null),
                exploreGridBuilderClass = prefs.getString("exploreGridBuilderClass", null),
                clipsViewerFragmentClass = prefs.getString("clipsViewerFragmentClass", null),
                clipsViewerViewPagerCtrlClass = prefs.getString("clipsViewerViewPagerCtrlClass", null),
                clipsViewerLockMethodName = prefs.getString("clipsViewerLockMethodName", null),
            )
        }.getOrNull()
    }

    private fun saveToCache(context: Context, versionCode: Long, t: ResolvedTargets) {
        runCatching {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putLong(KEY_VERSION, versionCode)
                .putString("igTabClass", t.igTabClass)
                .putString("tabBarBuilderClass", t.tabBarBuilderClass)
                .putString("mediaClass", t.mediaClass)
                .putString("feedItemClass", t.feedItemClass)
                .putString("feedResponseClass", t.feedResponseClass)
                .putString("feedTimelineResponseClass", t.feedTimelineResponseClass)
                .putString("feedParserClass", t.feedParserClass)
                .putString("groupedFeedParserClass", t.groupedFeedParserClass)
                .putString("exploreItemClass", t.exploreItemClass)
                .putString("exploreClipsItemClass", t.exploreClipsItemClass)
                .putString("exploreItemParserClass", t.exploreItemParserClass)
                .putString("exploreGridBuilderClass", t.exploreGridBuilderClass)
                .putString("clipsViewerFragmentClass", t.clipsViewerFragmentClass)
                .putString("clipsViewerViewPagerCtrlClass", t.clipsViewerViewPagerCtrlClass)
                .putString("clipsViewerLockMethodName", t.clipsViewerLockMethodName)
                .apply()
        }
    }
}
