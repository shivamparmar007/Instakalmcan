package com.instakalmcan.xposed.hooks

import com.instakalmcan.xposed.resolver.ResolvedTargets
import com.instakalmcan.xposed.util.HookSafe
import com.instakalmcan.xposed.util.MediaInspect

/**
 * Requirement 2 (Home Feed): Strips Reels (`product_type == "clips"`) and `clips_netego`
 * suggestion units from Home Feed (`feed/timeline/`) responses before they reach the feed
 * cache or RecyclerView/Compose/Litho adapters.
 *
 * Verified in Instagram v460.0.0.45.74:
 * - `LX/03cc`: JSON parser for `feed/timeline/` (`feed_items` -> `LX/00oY`).
 * - `LX/00oX`: Home Feed response wrapper (`<init>(LX/00oY)` and `A00(): List<LX/08pw>`).
 * - `LX/04Or`: Grouped feed items parser (`LX/04Os`).
 * - `LX/08pw`: `XDTFeedItem`, holding `ClipsNetego`, `feedItemType` (`LX/05ef`), and `Media` (`LX/06xt`).
 */
object FeedReelsFilterHook {
    fun install(classLoader: ClassLoader, targets: ResolvedTargets) {
        HookSafe.runSafe("FeedReelsFilterHook") {
            var installedAny = false

            // 1. Hook FeedResponse (LX/00oX) constructors and list getter
            val feedRespClass = HookSafe.loadClassOrNull(classLoader, targets.feedResponseClass)
            if (feedRespClass != null) {
                HookSafe.hookAllConstructorsSafe(feedRespClass, "FeedResp.ctor") { param ->
                    stripFeedItemsFields(param.thisObject, targets)
                }
                for (m in feedRespClass.declaredMethods) {
                    if (m.parameterCount == 0 && List::class.java.isAssignableFrom(m.returnType)) {
                        HookSafe.hookMethodSafe(
                            method = m,
                            context = "FeedResp.${m.name}",
                            after = { param ->
                                val list = param.result as? List<*> ?: return@hookMethodSafe
                                val filtered = filterFeedItemList(list, targets)
                                if (filtered != null) param.result = filtered
                            },
                        )
                    }
                }
                installedAny = true
            }

            // 2. Hook FeedTimelineResponse parser (LX/03cc)
            val feedParserClass = HookSafe.loadClassOrNull(classLoader, targets.feedParserClass)
            if (feedParserClass != null) {
                HookSafe.hookAllMethodsSafe(
                    clazz = feedParserClass,
                    methodName = "parseFromJsonParser",
                    context = "FeedParser.parse",
                    after = { param ->
                        stripFeedItemsFields(param.result, targets)
                    },
                )
                HookSafe.hookAllMethodsSafe(
                    clazz = feedParserClass,
                    methodName = "unsafeParseFromJson",
                    context = "FeedParser.unsafeParse",
                    after = { param ->
                        stripFeedItemsFields(param.result, targets)
                    },
                )
                installedAny = true
            }

            // 3. Hook GroupedFeedParser (LX/04Or -> LX/04Os)
            val groupedParserClass = HookSafe.loadClassOrNull(classLoader, targets.groupedFeedParserClass)
            if (groupedParserClass != null) {
                HookSafe.hookAllMethodsSafe(
                    clazz = groupedParserClass,
                    methodName = "parseFromJsonParser",
                    context = "GroupedFeedParser.parse",
                    after = { param ->
                        stripFeedItemsFields(param.result, targets)
                    },
                )
                installedAny = true
            }

            HookSafe.log("FeedReelsFilterHook active=$installedAny")
        }
    }

    private fun stripFeedItemsFields(container: Any?, targets: ResolvedTargets) {
        if (container == null) return
        val feedItemName = targets.feedItemClass
        for (field in HookSafe.allFields(container.javaClass)) {
            if (!List::class.java.isAssignableFrom(field.type)) continue
            val list = runCatching { field.get(container) as? List<*> }.getOrNull() ?: continue
            if (list.isEmpty()) continue
            val sample = list.firstOrNull { it != null } ?: continue
            val looksLikeFeedItem = (feedItemName != null && sample.javaClass.name == feedItemName) ||
                hasFeedItemSignature(sample)
            if (!looksLikeFeedItem) continue

            val filtered = filterFeedItemList(list, targets) ?: continue
            runCatching { field.set(container, filtered) }
        }
    }

    private fun filterFeedItemList(list: List<*>, targets: ResolvedTargets): List<Any?>? {
        if (list.isEmpty()) return null
        var changed = false
        val out = ArrayList<Any?>(list.size)
        for (item in list) {
            if (MediaInspect.isClipsFeedItem(item, mediaClassName = targets.mediaClass)) {
                changed = true
            } else {
                out.add(item)
            }
        }
        return if (changed) out else null
    }

    private fun hasFeedItemSignature(obj: Any): Boolean {
        val fields = HookSafe.allFields(obj.javaClass)
        return fields.any { f -> f.type.name.endsWith(".ClipsNetego") }
    }
}
