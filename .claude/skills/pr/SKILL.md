---
name: pr
description: Open a TempoBox pull request the way the maintainer wants it, from branch to auto-merge, including when to ask CodeRabbit for a review. Use whenever work is ready to go up as a PR.
---

# Opening a TempoBox pull request

CLAUDE.md's Workflow and Safety sections still apply; this is the order to do
it in.

1. **Branch from fresh main.** `git switch main`, `git pull`, then a new
   branch. Never commit to main, never force-push. One topic per PR unless
   the maintainer asked to batch fixes.
2. **Test what you touched.** Run the unit test task of every touched module
   (`:test` for core:model, core:common and core:playlist;
   `:testDebugUnitTest` for Android modules) and report the results as they
   are. Lint and the full build are CI's job.
3. **Review significant work locally first:** the multi-angle code review at
   max effort, with every finding fixed or rebutted before committing.
4. **Commit with no attribution trailers** (CLAUDE.md rule 8). Write
   multi-line messages to a file and use `git commit -F`.
5. **Open the PR** with `gh pr create --body-file <file>`. The title becomes
   the squash commit on main and feeds the release notes. No "Generated
   with" footer. Update ARCHITECTURE.md, the README and the wiki in the same
   change when behavior changes.
6. **Decide on CodeRabbit** (below), then `gh pr merge --auto --squash`.
7. **After the merge,** pull main, delete the branch, and check that the
   squash commit has no trailers.

## When to ask CodeRabbit

CodeRabbit does not review on its own (`.coderabbit.yaml` turns automatic
reviews off). Ask for a review when the change is large or risky enough that
a second reviewer is worth the wait (it allows about one review an hour):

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

To ask, open the PR, then comment before enabling auto-merge:

```
gh pr comment <number> --body "@coderabbitai review"
```

Enable auto-merge only after its review is in and handled: auto-merge does
not wait for a review it does not know is coming. Verify each finding
against the code, fix the valid ones and reply to the wrong ones with
evidence. A CHANGES_REQUESTED review blocks the merge until it is resolved.
Pushes do not trigger a re-review, so after fixing, comment
`@coderabbitai review` again if the fixes need another look.
