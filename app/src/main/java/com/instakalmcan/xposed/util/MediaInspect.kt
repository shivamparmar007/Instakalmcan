package com.instakalmcan.xposed.util

import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Safely inspects obfuscated Instagram models (`Media`, `XDTFeedItem`, `ExploreSectionItem`)
 * using stable Pando/GraphQL schema hashes and structural reflection with full try/catch guards.
 */
object MediaInspect {
    /** Java String.hashCode() of "product_type" (verified in LX/06xt & LiveTreeJNI). */
    const val HASH_PRODUCT_TYPE: Int = 0x3c79388a

    /** Java String.hashCode() of "clips_metadata" (verified in LX/06xt & LiveTreeJNI). */
    const val HASH_CLIPS_METADATA: Int = -0x1478c335

    private val byiMethodCache = ConcurrentHashMap<Class<*>, Method?>()
    private val mediaGetterCache = ConcurrentHashMap<Class<*>, Method?>()

    /**
     * Checks whether a Media instance (`LX/06xt` or Pando TreeJNI) represents a Reel (`clips`).
     */
    fun isClipsMedia(media: Any?): Boolean {
        if (media == null) return false
        return try {
            // 1. Primary: stable Pando/TreeJNI hash lookup Byi(0x3c79388a) -> product_type string
            val productType = readHashField(media, HASH_PRODUCT_TYPE) as? String
            if (productType != null) {
                return productType.equals("clips", ignoreCase = true)
            }

            // 2. Secondary: check LiveTreeJNI field directly if present on Media wrapper
            val liveTree = HookSafe.findFieldByTypeName(media, "com.instagram.pando.livetree.LiveTreeJNI")
            if (liveTree != null) {
                val treeProductType = try {
                    val m = liveTree.javaClass.getMethod("getStringValueByHashCode", Int::class.javaPrimitiveType)
                    m.invoke(liveTree, HASH_PRODUCT_TYPE) as? String
                } catch (_: Throwable) {
                    null
                }
                if (treeProductType != null) {
                    return treeProductType.equals("clips", ignoreCase = true)
                }
            }

            // 3. Tertiary: check clips_metadata hash (-0x1478c335) when product_type is absent
            val clipsMetadata = readHashField(media, HASH_CLIPS_METADATA)
            if (clipsMetadata != null) return true

            // 4. Fallback: ProductType enum field on Media or inner MediaData holder
            hasClipsProductTypeEnum(media)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Checks whether an `XDTFeedItem` (`LX/08pw`) is a Reels unit (`ClipsNetego` / `CLIPS_NETEGO`)
     * or wraps a Reel (`product_type == "clips"`).
     */
    fun isClipsFeedItem(
        feedItem: Any?,
        clipsNetegoClassName: String = "com.instagram.api.schemas.ClipsNetego",
        mediaClassName: String? = null,
    ): Boolean {
        if (feedItem == null) return false
        return try {
            val clazz = feedItem.javaClass

            // Check ClipsNetego field or CLIPS_NETEGO feedItemType enum
            for (f in HookSafe.allFields(clazz)) {
                val typeName = f.type.name
                if (typeName == clipsNetegoClassName || typeName.endsWith(".ClipsNetego")) {
                    if (f.get(feedItem) != null) return true
                }
                if (f.type.isEnum) {
                    val enumVal = f.get(feedItem) as? Enum<*>
                    if (enumVal != null && enumVal.name.contains("CLIPS", ignoreCase = true)) {
                        return true
                    }
                }
            }

            // Check primary Media on XDTFeedItem (via A09()-style no-arg Media getter)
            if (mediaClassName != null) {
                val getter = mediaGetterCache.computeIfAbsent(clazz) { c ->
                    c.declaredMethods.firstOrNull { m ->
                        m.parameterCount == 0 && m.returnType.name == mediaClassName
                    }?.apply { isAccessible = true }
                }
                val primaryMedia = getter?.invoke(feedItem)
                if (isClipsMedia(primaryMedia)) return true

                // Also inspect direct Media fields on XDTFeedItem
                for (f in HookSafe.allFields(clazz)) {
                    if (f.type.name == mediaClassName) {
                        val m = f.get(feedItem)
                        if (isClipsMedia(m)) return true
                    }
                }
            } else {
                // Generic fallback if mediaClassName wasn't resolved
                for (f in HookSafe.allFields(clazz)) {
                    val v = f.get(feedItem) ?: continue
                    if (v.javaClass.name.startsWith("X.") && hasHashLookup(v.javaClass)) {
                        if (isClipsMedia(v)) return true
                    }
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Checks whether an Explore/Search item (`LX/0A85`) is a Clips/Reels container (`LX/08U5`)
     * or wraps a Reel (`product_type == "clips"`).
     */
    fun isClipsExploreItem(
        exploreItem: Any?,
        clipsItemClassName: String? = null,
        mediaClassName: String? = null,
    ): Boolean {
        if (exploreItem == null) return false
        return try {
            for (f in HookSafe.allFields(exploreItem.javaClass)) {
                val value = f.get(exploreItem) ?: continue
                if (f.type.isEnum) {
                    val name = (value as? Enum<*>)?.name ?: ""
                    if (name == "CLIPS" || name == "REELS") return true
                }
                if (clipsItemClassName != null && value.javaClass.name == clipsItemClassName) {
                    return true
                }
                if (mediaClassName != null && value.javaClass.name == mediaClassName) {
                    if (isClipsMedia(value)) return true
                } else if (value.javaClass.name.startsWith("X.") && hasHashLookup(value.javaClass)) {
                    if (isClipsMedia(value)) return true
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun readHashField(obj: Any, hash: Int): Any? {
        val m = findHashLookupMethod(obj.javaClass) ?: return null
        return try {
            m.invoke(obj, hash)
        } catch (_: Throwable) {
            null
        }
    }

    private fun hasHashLookup(clazz: Class<*>): Boolean = findHashLookupMethod(clazz) != null

    private fun findHashLookupMethod(clazz: Class<*>): Method? {
        return byiMethodCache.computeIfAbsent(clazz) { c ->
            // Prefer String CnH(int) or Object Byi(int) on TreeJNI / Media wrappers
            val methods = c.methods
            methods.firstOrNull { m ->
                m.parameterCount == 1 &&
                    m.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    m.returnType == Any::class.java &&
                    !m.isSynthetic
            } ?: methods.firstOrNull { m ->
                m.parameterCount == 1 &&
                    m.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    (m.returnType == Any::class.java || m.returnType == String::class.java)
            }
        }
    }

    private fun hasClipsProductTypeEnum(target: Any, depth: Int = 0): Boolean {
        if (depth > 1) return false
        for (f in HookSafe.allFields(target.javaClass)) {
            val typeName = f.type.name
            val value = runCatching { f.get(target) }.getOrNull() ?: continue
            if (typeName == "com.instagram.model.mediatype.ProductType") {
                val e = value as? Enum<*>
                if (e?.name == "CLIPS" || value.toString().equals("clips", ignoreCase = true)) {
                    return true
                }
            }
            if (depth == 0 && typeName.startsWith("X.") && !f.type.isEnum) {
                if (hasClipsProductTypeEnum(value, depth + 1)) return true
            }
        }
        return false
    }
}
