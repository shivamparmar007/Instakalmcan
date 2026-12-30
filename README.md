<div align="center">

<img src="docs/assets/logo.png" width="120" height="120" alt="Instakalmcan logo" />

# Instakalmcan

**Android Instagram mod module (works without root or LSPosed Manager via LSPatch) that strips Reels everywhere except DMs, and stops DM clips from swiping to recommended videos.**

[![Android CI](https://github.com/shivamparmar007/Instakalmcan/actions/workflows/build.yml/badge.svg)](https://github.com/shivamparmar007/Instakalmcan/actions/workflows/build.yml)
[![Android](https://img.shields.io/badge/Android-9%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](gradle/libs.versions.toml)
[![DexKit](https://img.shields.io/badge/DexKit-2.0.2-FF6F00?style=flat-square)](https://github.com/LuckyPray/DexKit)
[![License](https://img.shields.io/badge/License-MIT-black?style=flat-square)](LICENSE)

</div>

I built this because I wanted to still open videos people send me in Instagram DMs without having the Reels tab, Feed suggestions, and Explore recommendations constantly pulling me into short-form feeds.

Instead of disabling video playback entirely, Instakalmcan filters Reels out at the tab builder, feed response, and Explore grid layers. When you open a Reel from a DM thread, it still plays normally, but vertical swiping in the Reels pager is locked so you can watch the clip and back out.

## What it changes

| Area | What happens | Code |
| :--- | :--- | :--- |
| Bottom navigation | Drops the `CLIPS` tab so the remaining tabs space out normally without a blank slot. | [`BottomNavHook.kt`](app/src/main/java/com/instakalmcan/xposed/hooks/BottomNavHook.kt) |
| Home feed | Removes `ClipsNetego` suggestion blocks and items where `product_type == "clips"` from `feed/timeline/` responses. | [`FeedReelsFilterHook.kt`](app/src/main/java/com/instakalmcan/xposed/hooks/FeedReelsFilterHook.kt) |
| Explore & Search | Filters Reels containers (`X.08U5`) and `"clips"` grid tiles inside `X.09W7` without breaking multi-column layout invariants. | [`ExploreSearchReelsFilterHook.kt`](app/src/main/java/com/instakalmcan/xposed/hooks/ExploreSearchReelsFilterHook.kt) |
| Direct Messages | Lets Reels opened from DMs play normally, then locks `ViewPager2` swiping so you cannot scroll to recommended Reels. | [`DmReelsViewerHook.kt`](app/src/main/java/com/instakalmcan/xposed/hooks/DmReelsViewerHook.kt) |

## Setup (No Root / No Manager App Required)

`Instakalmcan` embeds directly into an Instagram APK with [LSPatch](https://github.com/JingMatrix/LSPatch), so users can install and run the patched Instagram app right away without root or LSPosed Manager on the phone:

1. Download `Instakalmcan-v1.0.0.apk` from [Releases](https://github.com/shivamparmar007/Instakalmcan/releases/latest) (or build it from source below) along with [LSPatch](https://github.com/JingMatrix/LSPatch).
2. Grab your official Instagram APK (e.g. `base.apk` + `split_config.xxhdpi.apk`, or an unsplit APK).
3. Embed `Instakalmcan` with `--injectdex` (keeps Instagram's `Ig4aAppComponentFactory` intact) and `-l 2`:

```bash
java -jar lspatch.jar --injectdex -l 2 -m Instakalmcan-v1.0.0.apk -o out/ base.apk split_config.xxhdpi.apk
```

4. Install the generated APK(s) from `out/` (`adb install-multiple` for split APKs, or tap to install for single APKs) and open Instagram as usual.

*(Tip: if you want to run it side-by-side alongside Play Store Instagram under a cloned package name like `com.instagram.instakalmcan`, replace only `AndroidManifest.xml` and icons rather than recompiling `base.apk`'s `resources.arsc` with apktool on its own. Split installs store theme dimensions like `tabBarHeight` inside `split_config.xxhdpi.apk`, and recompiling `base.apk` alone can turn those lookups into `@null` and cause an `InflateException`. If you already run a rooted Xposed environment, the same module APK also works directly with `com.instagram.android` in scope.)*

## How it handles app updates

Instagram re-obfuscates its `X.*` class names on every release, so hardcoding names breaks quickly. On cold start, [`TargetResolver`](app/src/main/java/com/instakalmcan/xposed/resolver/TargetResolver.kt) loads DexKit 2.0 to scan for stable strings, field types, and Pando schema hashes (`0x3c79388a` for `"product_type"`, `-0x1478c335` for `"clips_metadata"`), then caches what it finds per `versionCode`. Verified fallbacks for `v460.0.0.45.74` (`386614125`) are also built in.

```mermaid
flowchart LR
    A["Application.onCreate"] --> B["TargetResolver"]
    B -->|"Same versionCode"| C["Cached targets"]
    B -->|"First launch / update"| D["DexKit 2.0 scan (read-only .so)"]
    D --> C
    C --> E["BottomNavHook"]
    C --> F["FeedReelsFilterHook"]
    C --> G["ExploreSearchReelsFilterHook"]
    C --> H["DmReelsViewerHook"]
```

A couple of practical notes from testing on Android 14+ / One UI:

* Android's dynamic code loading checks reject writable `.so` files in `code_cache`, so `TargetResolver` clears write bits (`setWritable(false, false)`) on the extracted `libdexkit.so` before loading it.
* In `ExploreSearchReelsFilterHook`, filtering happens at the `X.09W7` grid-builder layer instead of returning `null` from `X.0A7J` during JSON parsing. Returning `null` mid-deserialization can leave empty non-null `ArrayList`s on `X.0A7H`, which triggers an `IllegalStateException: Check failed.` in `X.09X3.<init>`.
* All hooks are wrapped in `try/catch` helpers (`HookSafe`), so if Meta changes an internal signature in a future update, that hook logs an `[Instakalmcan]` error and backs off rather than crash-looping the app.

<details>
<summary>JADX / APKTool patterns used for target lookup (verified on v460.0.0.45.74 / 386614125)</summary>

| Target | Pattern searched in DEX | v460 (`386614125`) |
| :--- | :--- | :--- |
| Tab enum (`IgTab`) | Strings `"fragment_feed"`, `"fragment_clips"`, `"clips_viewer_clips_tab"`, `"fragment_search"`, `"fragment_profile"` | `X.03cx` (`CLIPS` = `A08`) |
| Bottom nav builder | Class in `X` using `"default"` with a method returning `IgTab` and methods returning `List` | `X.00UI` (`A01()`, `A05()`) |
| `Media` model | Class in `X` with `LiveTreeJNI` field and ints `0x3c79388a` (`"product_type"`) & `-0x1478c335` (`"clips_metadata"`) | `X.06xt` (`Byi(int)` / `CnH(int)`) |
| `XDTFeedItem` | Strings `"feedContent"`, `"feedItemType"` + `com.instagram.api.schemas.ClipsNetego` field | `X.08pw` (`A04`, `A08()`, `A09()`) |
| Feed response & parsers | Parser using `"feed_items"`, `"more_available"`, `"auto_load_more_enabled"`; model with `TextAppFediFeedMetadataImpl`; wrapper returning `List<XDTFeedItem>` | `X.03cc` -> `X.00oY` -> `X.00oX`, `X.04Or` |
| Explore / Search item | Parser using `"media_location_map"`, `"interest_keyword_recommendation"`, `"account_recs_3up"`, `"media_or_ad"`; item holding `KeywordRecommendations`; Clips container holding `PagingInfo` + `"clips"` | `X.0A7J` -> `X.0A85` (`X.08U5`) |
| Explore grid builder | Strings `"video_chaining"`, `"map_tile_with_pins"` (`A0P` tile builder, `A0L` sections, `A0G` dispatcher, `A0B` grid) | `X.09W7` (`section` = `X.08UW`) |
| Clips viewer fragment | Strings `"Argument not found for ClipsViewerLauncher.KEY_CONFIG"`, `"clipsViewerViewPager"` | `X.0AJC` (`ClipsViewerFragment`) |
| Clips `ViewPager2` controller | Class in `X` holding `ViewPager2` + `ClipsViewerConfig`, with 0-arg `boolean` method reading `ClipsViewerConfig` | `X.0Cgr` (`Ef2()Z`) |
| DM source metadata | Unobfuscated `com.instagram.clips.intf.ClipsViewerConfig` & `ClipsViewerSource` (`DIRECT`, `SHARED_REELS_INBOX`, `BLEND`, etc.) | Unobfuscated |

</details>

## Building

Requires JDK 17+ and Android SDK 35 (`minSdk = 28`, `targetSdk = 35`).

```bash
git clone https://github.com/shivamparmar007/Instakalmcan.git
cd Instakalmcan
./gradlew assembleRelease
```

APKs are output to `app/build/outputs/apk/`. Note that the cold-start DexKit scan takes around 2 seconds the very first time Instagram opens after an install or update, then uses the cached targets after that.

## Troubleshooting

If a hook stops filtering after an Instagram update, clear Instagram's app cache or force-stop and reopen it so DexKit scans the new APK cleanly (`instakalmcan_targets_v2`), then check `adb logcat` for `[Instakalmcan]`.

## Disclaimer & Credits

This is a personal hobby project and is not affiliated with Meta or Instagram. Use at your own risk. Only module source code and resources live here, with no Instagram APKs or binaries included.

Built with [LuckyPray/DexKit](https://github.com/LuckyPray/DexKit) and the [XposedBridge API](https://github.com/rovo89/XposedBridge). Licensed under the [MIT License](LICENSE).
