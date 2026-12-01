# Clear the Kotlin compiler warnings

- **ID:** 225
- **Created:** 2026-12-02
- **Depends on:** none

## Context

Found while doing ticket 206: compiling `main` from scratch
(`./gradlew --rerun-tasks :app:compileDebugKotlin
:app:compileDebugAndroidTestKotlin`) prints 21 warnings, where the build is
meant to end with none:

- 11 × `hiltViewModel` deprecated: moved to
  `androidx.hilt.lifecycle.viewmodel.compose` (every screen's entry point).
- 5 × unnecessary safe call on a non-null `ResponseBody` (`ChatApi.kt`,
  `ApiClient.kt`).
- 3 × unnecessary `!!` on a non-null list (`SessionListViewModel.kt`,
  `ArchivedSessionsScreen.kt`).
- 1 × `FlowPreview` API used without opt-in (`SessionListViewModel.kt`).
- 1 × `createEmptyComposeRule` deprecated in favour of the `v2` rule
  (`E2eTest.kt`). The v2 rule queues coroutines instead of running them at
  once, so it can change scenario timing.

An incremental build recompiles only touched files, so these show only on a
full compile.

## Description

- Import `hiltViewModel` from its new package.
- Drop the needless safe calls and `!!`.
- Opt in to `FlowPreview` where it is used, or replace the preview operator.
- Move `E2eTest` to the v2 `createEmptyComposeRule` only if the suite stays
  green; otherwise suppress that one warning with a sentence saying why.

## Acceptance criteria

- [ ] The full compile above prints no `w:` line.
- [ ] The scenarios that pass before the change still pass.

## Out of scope

- Lint warnings.
