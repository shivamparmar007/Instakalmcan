## Summary

<!-- Describe what this PR changes and why. -->

## Related Issue

<!-- Fixes #(issue) -->

## Checklist

- [ ] Tested `./gradlew assembleRelease` with R8 enabled (`isMinifyEnabled = true`)
- [ ] New hooks use `HookSafe` / `try-catch` fallbacks so updates cannot crash Instagram
- [ ] No obfuscated `X.*` symbols hardcoded without DexKit dynamic queries
- [ ] No APKs, keystores, or proprietary files included in the diff
