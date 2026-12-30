# Contributing

PRs and bug reports are welcome, especially updated DexKit patterns or fallback signatures when a newer Instagram build breaks a hook.

## Build check

Before opening a PR:

1. Build with JDK 17+ and Android SDK 35 (`./gradlew assembleRelease` with R8 enabled).
2. Wrap new hooks and reflection calls with `HookSafe` or `try/catch` so a mismatch in a future Instagram release logs cleanly instead of crashing the app.
3. Add a DexKit query in `TargetResolver.kt` rather than relying on hardcoded `X.*` names alone.
4. Keep commits clean (no APKs, `.so` libs, keystores, or personal paths).
