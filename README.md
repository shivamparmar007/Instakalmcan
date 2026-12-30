<div align="center">

<img src="docs/assets/logo.png" width="128" height="128" alt="Instakalmcan Logo" />

# Instakalmcan

**Mindful Instagram for Android — disables Reels everywhere except Direct Messages, with DM swipe-lock.**

[![Android CI](https://github.com/shivamparmar007/Instakalmcan/actions/workflows/build.yml/badge.svg)](https://github.com/shivamparmar007/Instakalmcan/actions/workflows/build.yml)
[![Platform](https://img.shields.io/badge/Android-9.0%2B%20(API%2028%2B)-3DDC84?style=flat-square&logo=android&logoColor=white)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](gradle/libs.versions.toml)
[![Framework](https://img.shields.io/badge/LSPosed%20%2F%20LSPatch-Xposed%20API%2082-007ACC?style=flat-square)](app/src/main/AndroidManifest.xml)
[![DexKit](https://img.shields.io/badge/DexKit-2.0.2-FF6F00?style=flat-square)](https://github.com/LuckyPray/DexKit)
[![License](https://img.shields.io/badge/License-MIT-black?style=flat-square)](LICENSE)

</div>

---

**Instakalmcan** is a lightweight Kotlin **LSPosed / Xposed** module (also compatible with **LSPatch** on non-root devices) for the official Android Instagram app (`com.instagram.android`). Instead of blocking video codecs or breaking chat attachments, it cleanly removes Reels discovery entry points across the app while leaving Reels shared by friends in **Direct Messages (DMs)** playable—and locks vertical `ViewPager2` swiping so DM clips cannot turn into an endless Reels rabbit hole.

> [!NOTE]
> Instakalmcan resolves Instagram's obfuscated `X.*` classes dynamically at runtime using **DexKit 2.0** and caches the resolved symbols per app `versionCode`. Built-in verified fallbacks are included for Instagram `v460.0.0.45.74` (`386614125`), and every hook is guarded by fail-safe `try/catch` boundaries so app updates fail gracefully instead of crashing.

---

## Feature Matrix

| Instagram Surface | Instakalmcan Behavior | Hook Module |
| :--- | :--- | :--- |
| **Bottom Navigation Bar** | Filters `IgTab.CLIPS` out of the tab bar builder list so remaining tabs redistribute cleanly with no blank slot. | [`BottomNavHook`](app/src/main/java/com/instakalmcan/xposed/hooks/BottomNavHook.kt) |
| **Home Feed** | Strips `ClipsNetego` / `CLIPS_NETEGO` suggestion carousels and `product_type == "clips"` items from `feed/timeline/` responses before rendering. | [`FeedReelsFilterHook`](app/src/main/java/com/instakalmcan/xposed/hooks/FeedReelsFilterHook.kt) |
| **Explore & Search Grids** | Sanitizes Explore (`X.09W7`) & Search (`SerpRepository`) sections, dropping Clips containers (`X.08U5`), fixed Reels collages, and `"clips"` tiles while keeping photos & carousels intact. | [`ExploreSearchReelsFilterHook`](app/src/main/java/com/instakalmcan/xposed/hooks/ExploreSearchReelsFilterHook.kt) |
| **Direct Messages (DMs)** | Keeps Reels opened from DM threads/inbox playable, detects DM `ClipsViewerSource` / `ClipsViewerDirectData`, and locks vertical `ViewPager2` scrolling. | [`DmReelsViewerHook`](app/src/main/java/com/instakalmcan/xposed/hooks/DmReelsViewerHook.kt) |

---

## How It Works

```mermaid
flowchart LR
    A["Application.onCreate (MainHook)"] --> B["TargetResolver"]
    B -->|"Cache hit (SharedPreferences)"| C["ResolvedTargets"]
    B -->|"Cold start / IG update"| D["DexKit 2.0 (W^X read-only .so)"]
    D --> C
    C --> E["BottomNavHook (Strip IgTab.CLIPS)"]
    C --> F["FeedReelsFilterHook (product_type == clips & ClipsNetego)"]
    C --> G["ExploreSearchReelsFilterHook (Sanitize sections & tiles)"]
    C --> H["DmReelsViewerHook (Playable DM Reel + ViewPager2 lock)"]
```

* **W^X Safe Dynamic Native Loading (Android 14+ / One UI 7+):** [`TargetResolver`](app/src/main/java/com/instakalmcan/xposed/resolver/TargetResolver.kt) extracts `libdexkit.so` into `codeCacheDir`, clears write permissions (`setWritable(false, false)`) before `System.load(...)` to comply with Android's safer dynamic code loading policy, and matches the running process bitness via `Process.is64Bit()`.
* **Pando & GraphQL Inspection:** [`MediaInspect`](app/src/main/java/com/instakalmcan/xposed/util/MediaInspect.kt) evaluates stable field schema hashes (`0x3c79388a` for `"product_type"`, `-0x1478c335` for `"clips_metadata"`), `LiveTreeJNI`, and `ProductType.CLIPS` rather than brittle field names.
* **DM Swipe Lock:** [`DmReelsViewerHook`](app/src/main/java/com/instakalmcan/xposed/hooks/DmReelsViewerHook.kt) checks unobfuscated `ClipsViewerConfig` (`DIRECT`, `DIRECT_SEARCH`, `DIRECT_AD_FEED_OF_ADS`, `SHARED_REELS_INBOX`, `DIRECT_ICEBREAKER`, `CUTOUT_ATTRIBUTION_ON_DIRECT_MESSAGE`, `DIRECT_CROSS_APP_SAVES`, `BLEND`, or non-null `ClipsViewerDirectData`), forces the native lock check (`Ef2()` in v460) to `true`, calls `ViewPager2.setUserInputEnabled(false)`, and prevents callers from re-enabling touch paging.
* **Explore Section Safety:** Rather than nulling items mid-JSON deserialization (which leaves empty `ArrayList`s that fail `X.09X3.<init>` invariant checks), [`ExploreSearchReelsFilterHook`](app/src/main/java/com/instakalmcan/xposed/hooks/ExploreSearchReelsFilterHook.kt) sanitizes sections cleanly at the grid-builder layer (`X.09W7`).

---

## Installation

### Option A: Rooted Device (LSPosed — Recommended)

1. Download the latest `Instakalmcan` APK from [**Releases**](https://github.com/shivamparmar007/Instakalmcan/releases/latest) (or build from source below).
2. Install the APK on your device.
3. Open **LSPosed Manager** → **Modules** → enable **Instakalmcan**.
4. Ensure **Instagram (`com.instagram.android`)** is checked in scope.
5. Force-stop and relaunch Instagram.

### Option B: Unrooted Device (LSPatch Embedded Mode)

Instakalmcan works on unrooted devices by embedding the module APK into an official Instagram APK using [LSPatch](https://github.com/JingMatrix/LSPatch) (`--injectdex` recommended so Instagram's `Ig4aAppComponentFactory` stays intact):

```bash
java -jar lspatch.jar --injectdex -l 2 -m Instakalmcan.apk -o out/ base.apk split_config.xxhdpi.apk
```

> [!IMPORTANT]
> If cloning Instagram side-by-side (`com.instagram.instakalmcan` alongside official `com.instagram.android`) using split APKs, keep `base.apk`'s original `resources.arsc` untouched or preserve split-resident references (such as `tabBarHeight` in `split_config.xxhdpi.apk`) to prevent theme `InflateException` crashes.

---

## Obfuscation-Resilient JADX / APKTool Patterns

For contributors updating or auditing hooks on newer Instagram releases, these are the stable anchors [`TargetResolver`](app/src/main/java/com/instakalmcan/xposed/resolver/TargetResolver.kt) searches for dynamically:

<details>
<summary><strong>Click to expand target patterns (verified on Instagram v460.0.0.45.74 / 386614125)</strong></summary>

| Target | Stable Search Pattern (JADX / APKTool / DexKit) | v460 (`386614125`) Symbol |
| :--- | :--- | :--- |
| **Tab Enum (`IgTab`)** | Strings `"fragment_feed"`, `"fragment_clips"`, `"clips_viewer_clips_tab"`, `"fragment_search"`, `"fragment_profile"` | `X.03cx` (`CLIPS` = `A08`) |
| **Bottom Nav Tab Builder** | Class in `X` using `"default"` with a method returning `IgTab` + methods returning `java.util.List` | `X.00UI` (`A01()`, `A05()`) |
| **Media (`product_type`)** | Class in `X` holding `com.instagram.pando.livetree.LiveTreeJNI` + integer constants `0x3c79388a` (`"product_type"`) & `-0x1478c335` (`"clips_metadata"`) | `X.06xt` (`Byi(int)` / `CnH(int)`) |
| **Feed Item (`XDTFeedItem`)** | Strings `"feedContent"`, `"feedItemType"` + field `com.instagram.api.schemas.ClipsNetego` | `X.08pw` (`A04`, `A08()`, `A09()`) |
| **Feed Response & Parser** | Parser using `"feed_items"`, `"more_available"`, `"auto_load_more_enabled"`; model holding `TextAppFediFeedMetadataImpl`; wrapper returning `List<XDTFeedItem>` | `X.03cc` → `X.00oY` → `X.00oX`, plus `X.04Or` |
| **Explore / Search Item & Parser** | Parser using `"media_location_map"`, `"interest_keyword_recommendation"`, `"account_recs_3up"`, `"media_or_ad"`; item holding `KeywordRecommendations` + `"map_tile_with_pins"`; Clips item holding `PagingInfo` + `"clips"` | `X.0A7J` → `X.0A85` (`X.08U5`) |
| **Explore Grid Builder** | Strings `"video_chaining"`, `"map_tile_with_pins"` (`A0P` tile builder, `A0L` sections, `A0G` dispatcher, `A0B` grid) | `X.09W7` (`section` = `X.08UW`) |
| **Clips Viewer Fragment** | Strings `"Argument not found for ClipsViewerLauncher.KEY_CONFIG"`, `"clipsViewerViewPager"` | `X.0AJC` (`ClipsViewerFragment`) |
| **Clips ViewPager2 Controller** | Class in `X` holding both `androidx.viewpager2.widget.ViewPager2` and `com.instagram.clips.intf.ClipsViewerConfig`; 0-arg `boolean` method reading `ClipsViewerConfig` | `X.0Cgr` (`Ef2()Z`) |
| **DM Entry Point Metadata** | Unobfuscated `com.instagram.clips.intf.ClipsViewerConfig` & `ClipsViewerSource` | Unobfuscated |

</details>

---

## Building from Source

### Prerequisites
* **JDK 17+** (tested with Eclipse Temurin JDK 21)
* **Android SDK Platform 35** (`compileSdk = 35`, `minSdk = 28`, `targetSdk = 35`)

### Build Commands

```bash
git clone https://github.com/shivamparmar007/Instakalmcan.git
cd Instakalmcan

# Build release APK
./gradlew assembleRelease

# Build debug APK
./gradlew assembleDebug
```

Signed/unsigned outputs are generated in `app/build/outputs/apk/`.

---

## Troubleshooting

* **Hooks stopped working after an Instagram app update?**
  Clear Instagram's app cache or force-stop Instagram once so DexKit can re-scan the new APK and refresh `instakalmcan_targets_v2` in `SharedPreferences`. Check Xposed/LSPosed logs for `[Instakalmcan]`.
* **First-launch slowdown?**
  Initial DexKit scanning across ~30 DEX files takes ~2 seconds on cold install and is cached for all subsequent launches of that `versionCode`.

---

## Disclaimer & Credits

> [!WARNING]
> **Instakalmcan** is an independent, educational Xposed module and is **not** affiliated with, endorsed by, or connected to Meta Platforms, Inc. or Instagram. Modifying or hooking third-party applications is done at your own risk. This repository contains only clean-room module source code—no proprietary Instagram binaries or APKs are distributed here.

* Powered by [LuckyPray/DexKit](https://github.com/LuckyPray/DexKit) & [XposedBridge API](https://github.com/rovo89/XposedBridge).
* Licensed under the [MIT License](LICENSE).
