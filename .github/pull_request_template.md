## What changed

<!-- Short summary of the change. -->

## Checks

- [ ] `./gradlew assembleRelease` builds cleanly with R8 enabled
- [ ] Hooks guard against reflection/resolution failures without crashing Instagram
- [ ] Target discovery uses DexKit patterns (not hardcoded `X.*` names alone)
- [ ] No APKs, keystores, or proprietary files in the diff
