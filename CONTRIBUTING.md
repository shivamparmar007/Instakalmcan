# Contributing to Instakalmcan

Thank you for your interest in contributing to **Instakalmcan**!

## Development Setup

1. Install **JDK 17+** and **Android SDK Platform 35**.
2. Clone the repository and open it in Android Studio (or build from CLI with `./gradlew assembleDebug`).
3. Ensure `./gradlew assembleRelease` compiles cleanly with R8 minification enabled before opening a pull request.

## Code Guidelines

- Wrap every new Xposed hook and reflection call in `HookSafe.runSafe` / `HookSafe.hookMethodSafe` / `try-catch` so version mismatches degrade gracefully without crashing Instagram.
- Do not hardcode obfuscated `X.*` symbols outside fallback constants (`V460_FALLBACK` or equivalent) — always add a corresponding DexKit query in `TargetResolver.kt`.
- Never commit APKs, `.so` files, keystores, personal paths, or proprietary Instagram assets.
- Use [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `refactor:`, `chore:`).
