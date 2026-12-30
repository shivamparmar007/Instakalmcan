package com.instakalmcan.xposed.hooks

import com.instakalmcan.xposed.resolver.ResolvedTargets
import com.instakalmcan.xposed.util.HookSafe
import com.instakalmcan.xposed.util.MediaInspect
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * Requirement 2 (Explore & Search): Strips Clips/Reels containers and `product_type == "clips"`
 * media items from `discover/topical_explore/` and Search (`SerpRepository`) grids before rendering,
 * without corrupting fixed-slot layout lists or passing empty `List`s into `LX/09X3.<init>`.
 *
 * Verified in Instagram v460.0.0.45.74:
 * - `LX/09W7`: Explore grid section builder (`A0L` section list, `A0G` section dispatcher, `A0B` grid
 *   builder, `A0M` nested sections, `A0P` tile builder returning `LX/0U13`).
 * - NOTE: Do NOT return `null` from `LX/0A7J` during JSON parsing; doing so produces empty non-null
 *   `ArrayList`s in `LX/0A7H.A0D`, causing `LX/09W7.A0G` -> `LX/09WK.A00()` -> `LX/09X3.<init>`
 *   to throw `IllegalStateException: Check failed.`. Filter at the `LX/08UW`/`LX/09W7` level instead,
 *   setting emptied `List` fields to `null` and skipping empty sections cleanly.
 */
object ExploreSearchReelsFilterHook {
    private val flexGridLayouts = setOf(
        "MEDIA_GRID",
        "MEDIA_GRID_WITH_AD",
        "TRAY",
        "TABS",
    )

    fun install(classLoader: ClassLoader, targets: ResolvedTargets) {
        HookSafe.runSafe("ExploreSearchReelsFilterHook") {
            var count = 0
            val gridBuilderClass = HookSafe.loadClassOrNull(classLoader, targets.exploreGridBuilderClass)
            val exploreItemName = targets.exploreItemClass
            if (gridBuilderClass == null || exploreItemName == null) {
                HookSafe.log("ExploreSearchReelsFilterHook: missing grid builder or item class, skipping")
                return
            }

            // Identify public tile builder (A0P) -> gives tile return class (LX/0U13) and section class (LX/08UW)
            val tileBuilderMethod = gridBuilderClass.declaredMethods.firstOrNull { m ->
                Modifier.isPublic(m.modifiers) &&
                    m.parameterCount >= 7 &&
                    m.parameterTypes.count { it.name == exploreItemName } >= 2 &&
                    m.returnType != Void.TYPE &&
                    m.returnType != Any::class.java &&
                    !List::class.java.isAssignableFrom(m.returnType)
            } ?: gridBuilderClass.declaredMethods.firstOrNull { m ->
                m.parameterCount >= 7 &&
                    m.parameterTypes.count { it.name == exploreItemName } >= 2 &&
                    m.returnType != Void.TYPE &&
                    m.returnType != Any::class.java &&
                    !List::class.java.isAssignableFrom(m.returnType)
            }
            val nestedListMethod = gridBuilderClass.declaredMethods.firstOrNull { m ->
                m.returnType == List::class.java &&
                    m.parameterCount == 3 &&
                    m.parameterTypes[1].name.startsWith("X.")
            }

            val tileReturnClassName = tileBuilderMethod?.returnType?.name
            val sectionClassName = nestedListMethod?.parameterTypes?.getOrNull(1)?.name
                ?: tileBuilderMethod?.parameterTypes?.firstOrNull { p ->
                    p.name.startsWith("X.") &&
                        p.name != exploreItemName &&
                        p.name != tileBuilderMethod.parameterTypes.getOrNull(1)?.name
                }?.name

            // 1. Hook tile builder (A0P): inspect ONLY the tile item param (args[2]), never fallback args[3]
            if (tileBuilderMethod != null) {
                val tileArgIdx = tileBuilderMethod.parameterTypes.indexOfFirst { it.name == exploreItemName }
                if (tileArgIdx >= 0 && HookSafe.hookMethodSafe(
                        method = tileBuilderMethod,
                        context = "ExploreTile.${tileBuilderMethod.name}",
                        before = { param ->
                            val item = param.args.getOrNull(tileArgIdx) ?: return@hookMethodSafe
                            if (isClipsItem(item, targets)) {
                                param.result = null
                            }
                        },
                    )
                ) {
                    count++
                }
            }

            // 2. Hook section-list builder (A0L: returns ArrayList, takes List<LX/08UW>)
            for (m in gridBuilderClass.declaredMethods) {
                if (m.returnType == ArrayList::class.java &&
                    sectionClassName != null &&
                    m.parameterTypes.any { List::class.java.isAssignableFrom(it) }
                ) {
                    val listArgIdx = m.parameterTypes.indexOfFirst { List::class.java.isAssignableFrom(it) }
                    if (listArgIdx >= 0 && HookSafe.hookMethodSafe(
                            method = m,
                            context = "ExploreSectionList.${m.name}",
                            before = { param ->
                                val raw = param.args.getOrNull(listArgIdx) as? List<*> ?: return@hookMethodSafe
                                val sanitized = sanitizeSectionList(raw, sectionClassName, exploreItemName, targets, gridMode = false)
                                param.args[listArgIdx] = sanitized
                            },
                        )
                    ) {
                        count++
                    }
                }
            }

            // 3. Hook single-section dispatchers / grid builders (A0G, A0B, A01..A0A, A0H..A0K, A0M)
            if (sectionClassName != null) {
                for (m in gridBuilderClass.declaredMethods) {
                    if (m == tileBuilderMethod) continue
                    if (tileReturnClassName != null && m.returnType.name == tileReturnClassName) continue
                    if (m.returnType == Void.TYPE || m.returnType.isPrimitive) continue
                    if (m.returnType == ArrayList::class.java) continue

                    val secArgIdx = m.parameterTypes.indexOfFirst { it.name == sectionClassName }
                    if (secArgIdx < 0) continue

                    val isNestedListMethod = m.returnType == List::class.java
                    val isDirectGridBuilder = !isNestedListMethod &&
                        m.returnType != Any::class.java &&
                        m.parameterTypes.any { it.name == "kotlin.jvm.functions.Function0" }

                    if (HookSafe.hookMethodSafe(
                            method = m,
                            context = "ExploreSection.${m.name}",
                            before = { param ->
                                val section = param.args.getOrNull(secArgIdx) ?: return@hookMethodSafe
                                // When A0G receives non-zero column/tab override (first primitive Int != 0),
                                // it delegates straight to A0B (gridMode = true) rather than layout-switch.
                                val usesGridOverride = isDirectGridBuilder || (
                                    m.returnType == Any::class.java &&
                                        hasNonZeroGridOverride(param.args)
                                    )
                                val hasRenderableContent = sanitizeSection(
                                    section = section,
                                    sectionClassName = sectionClassName,
                                    exploreItemName = exploreItemName,
                                    targets = targets,
                                    gridMode = usesGridOverride,
                                    visited = HashSet(),
                                )
                                if (!hasRenderableContent && !isNestedListMethod) {
                                    param.result = null
                                }
                            },
                        )
                    ) {
                        count++
                    }
                }
            }

            HookSafe.log(
                "ExploreSearchReelsFilterHook installed ($count hooks, tile=${tileBuilderMethod?.name}, section=$sectionClassName)",
            )
        }
    }

    private fun hasNonZeroGridOverride(args: Array<Any?>): Boolean {
        for (a in args) {
            if (a is Int) {
                return a != 0
            }
        }
        return false
    }

    private fun sanitizeSectionList(
        sections: List<*>,
        sectionClassName: String,
        exploreItemName: String,
        targets: ResolvedTargets,
        gridMode: Boolean,
    ): ArrayList<Any?> {
        val out = ArrayList<Any?>(sections.size)
        for (sec in sections) {
            if (sec == null) continue
            if (sec.javaClass.name != sectionClassName) {
                out.add(sec)
                continue
            }
            if (sanitizeSection(sec, sectionClassName, exploreItemName, targets, gridMode, HashSet())) {
                out.add(sec)
            }
        }
        return out
    }

    private fun sanitizeSection(
        section: Any,
        sectionClassName: String,
        exploreItemName: String,
        targets: ResolvedTargets,
        gridMode: Boolean,
        visited: MutableSet<Int>,
    ): Boolean {
        val identity = System.identityHashCode(section)
        if (!visited.add(identity)) return true

        val sectionFields = HookSafe.allFields(section.javaClass)

        // Detect layout enum (LX/0A7B) on LX/08UW
        var layoutEnumName: String? = null
        var layoutContent: Any? = null

        for (f in sectionFields) {
            val value = runCatching { f.get(section) }.getOrNull() ?: continue
            if (f.type.isEnum) {
                val name = (value as? Enum<*>)?.name ?: value.toString()
                if (name.contains("CLIPS", ignoreCase = true) || name.contains("REELS", ignoreCase = true)) {
                    return false
                }
                layoutEnumName = name
            } else if (f.type.name.startsWith("X.") && hasExploreContentShape(value)) {
                layoutContent = value
            }
        }

        if (layoutContent == null) return true

        val contentFields = HookSafe.allFields(layoutContent.javaClass)
        val allowPartialFiltering = gridMode || (layoutEnumName != null && layoutEnumName in flexGridLayouts)

        var sawAnyMedia = false
        var hasRemainingMedia = false

        for (f in contentFields) {
            val value = runCatching { f.get(layoutContent) }.getOrNull() ?: continue

            // Nested sections List<LX/08UW> (e.g., A0E on A07H)
            if (List::class.java.isAssignableFrom(f.type)) {
                val list = value as? List<*> ?: continue
                if (list.isEmpty()) {
                    // Never pass empty non-null List into grid builders (prevents Check failed.)
                    runCatching { f.set(layoutContent, null) }
                    continue
                }
                val sample = list.firstOrNull { it != null }
                if (sample != null && sample.javaClass.name == sectionClassName) {
                    val keptSections = sanitizeSectionList(
                        sections = list,
                        sectionClassName = sectionClassName,
                        exploreItemName = exploreItemName,
                        targets = targets,
                        gridMode = false,
                    )
                    if (keptSections.isEmpty()) {
                        runCatching { f.set(layoutContent, null) }
                    } else {
                        runCatching { f.set(layoutContent, keptSections) }
                        hasRemainingMedia = true
                    }
                    sawAnyMedia = true
                    continue
                }

                if (sample != null && sample.javaClass.name == exploreItemName) {
                    sawAnyMedia = true
                    if (allowPartialFiltering) {
                        val kept = ArrayList<Any?>(list.size)
                        for (item in list) {
                            if (item != null && !isClipsItem(item, targets)) {
                                kept.add(item)
                            }
                        }
                        if (kept.isEmpty()) {
                            runCatching { f.set(layoutContent, null) }
                        } else {
                            if (kept.size != list.size) {
                                runCatching { f.set(layoutContent, kept) }
                            }
                            hasRemainingMedia = true
                        }
                    } else {
                        // Fixed multi-slot composite layouts (one_by_two, two_by_two, etc.):
                        // do not resize tuples; drop the collage row cleanly if any slot is Clips.
                        val anyClips = list.any { it != null && isClipsItem(it, targets) }
                        if (anyClips) {
                            return false
                        }
                        hasRemainingMedia = true
                    }
                    continue
                }
            }

            // Single fallback section LX/08UW (e.g., A09)
            if (value.javaClass.name == sectionClassName) {
                sanitizeSection(value, sectionClassName, exploreItemName, targets, gridMode = false, visited)
                continue
            }

            // Direct LX/0A85 item slot (e.g., full_item / big slot in two_by_two)
            if (value.javaClass.name == exploreItemName) {
                sawAnyMedia = true
                if (!gridMode && isClipsItem(value, targets)) {
                    return false
                }
                if (!isClipsItem(value, targets)) {
                    hasRemainingMedia = true
                }
            }
        }

        // In gridMode (A0B), also make sure non-list single items don't falsely drop valid A0D grids,
        // and reject sections where all media lists were emptied.
        if (gridMode) {
            val hasNonEmptyItemList = contentFields.any { f ->
                List::class.java.isAssignableFrom(f.type) &&
                    ((runCatching { f.get(layoutContent) }.getOrNull() as? List<*>)?.any {
                        it != null && it.javaClass.name == exploreItemName
                    } == true)
            }
            return hasNonEmptyItemList
        }

        return !sawAnyMedia || hasRemainingMedia
    }

    private fun hasExploreContentShape(obj: Any): Boolean {
        var listCount = 0
        for (f in HookSafe.allFields(obj.javaClass)) {
            if (List::class.java.isAssignableFrom(f.type)) {
                listCount++
                if (listCount >= 2) return true
            }
        }
        return false
    }

    private fun isClipsItem(item: Any?, targets: ResolvedTargets): Boolean {
        return MediaInspect.isClipsExploreItem(
            exploreItem = item,
            clipsItemClassName = targets.exploreClipsItemClass,
            mediaClassName = targets.mediaClass,
        )
    }
}
