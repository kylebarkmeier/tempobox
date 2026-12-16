# Contributing to TempoBox

Thanks for taking a look. This is a personal project, but issues and PRs are
welcome.

## Getting set up

See the [README](README.md#building) for build requirements and IDE setup.
`CLAUDE.md` is the condensed map of the codebase's rules (module boundaries,
where settings/tag-IO/playlists live); `docs/ARCHITECTURE.md` explains the
design in depth. Reading those two first will save you time.

## Ground rules

- **Tests accompany behavior.** Logic changes come with unit tests; UI flows
  with Compose tests where practical. `./gradlew test testDebugUnitTest` must
  pass before a PR.
- **Dependency versions live in `gradle/libs.versions.toml`.** Never inline a
  version in a build file.
- **Respect module boundaries** (CLAUDE.md "Hard rules"): UI → repositories
  only; tag writes through `core:tags`; settings reads/writes through
  `SettingsRepository`; playlists written as `.m3u8` only.
- **Style**: default Android Studio Kotlin style (`.editorconfig` is checked
  in), 4-space indent, ~120-column lines. Prefer small focused composables and
  pure, testable functions for logic.

## Pull requests

1. Fork/branch from `main`.
2. Make the change + tests; keep commits focused with imperative subjects.
3. Ensure CI passes (unit tests, lint, the debug build and the instrumented
   tests on an emulator run on every PR).
4. Describe *why* in the PR body; link an issue if one exists.
5. Ask CodeRabbit for a review when the change calls for one (below).

### CodeRabbit reviews

CodeRabbit does not review on its own (`.coderabbit.yaml` turns automatic
reviews off). Ask for a review by commenting `@coderabbitai review` on the
PR when the change is large or risky enough that a second reviewer is worth
the wait (it allows about one review an hour):

- roughly 300 or more changed lines outside tests, generated files and docs,
  or changes spread across several modules;
- anything in playback, the media session or Android Auto, queue
  persistence, the scanner, tag writes, file deletion or the database
  schema;
- new permissions, network calls, exported components or other
  security-relevant code;
- concurrency, coroutine or lifecycle changes, or a migration off an API
  whose behavior could quietly differ.

Skip it for dependency bumps with green CI, docs-only changes, test-only
changes and small, contained fixes. When unsure, ask.

Ask before enabling auto-merge, and enable it once the review is handled:
auto-merge does not wait for a review it does not know is coming. Fix the
valid findings and reply to the wrong ones with evidence; a
CHANGES_REQUESTED review blocks the merge until it is resolved. Pushes do
not trigger a re-review, so comment `@coderabbitai review` again if the
fixes need another look.

## Reporting bugs

Open an issue with device model, Android version, steps to reproduce, and,
for library/scan problems, the file format and a sample tag layout if
possible (never upload copyrighted audio).
