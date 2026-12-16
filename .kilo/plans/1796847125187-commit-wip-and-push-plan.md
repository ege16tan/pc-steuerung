# Plan: Commit WIP and Push

## Context

- Branch `main` is 2 commits ahead of `origin/main`:
  - `34f9774` feat: Wake & Login (ADR-002)
  - `5b8fcdf` test: SettingsTest reset-area update
- Working tree has 36 modified/untracked files (~1090 insertions) — appears to be follow-up work on the same feature batch (AgentController, MainForm, routes, steam, Android Core/Models/Warnings, docs).
- Both Rust and Android debug builds pass locally.

## Goal

Commit the WIP as a coherent follow-up commit, then push all 3 commits to origin.

## Steps

1. **Review WIP diff** — inspect `git diff` to confirm the changes are coherent and contain no accidental edits, secrets, or debug leftovers.
2. **Stage WIP** — `git add` the modified tracked files plus new files (`WindowsAutoStart.cs`, `mini-agent.rs`, new plan/docs if intended). Exclude generated artifacts (`Microsoft/`, `.kilo/plans/` unless desired).
3. **Commit WIP** — create a commit with a descriptive message summarizing the follow-up batch (bind-address setting + mini-agent + related UI/docs).
4. **Verify builds** — run Rust `cargo build` and Android `gradlew assembleDebug` once more on the committed state.
5. **Push** — `git push origin main` (all 3 commits).

## Risks / Checks

- Ensure no secrets (credentials.json, token.json) are staged — they are gitignored, but verify.
- Confirm `.kilo/plans/` and `Microsoft/` are not accidentally committed unless intended.
- The WIP touches version-sensitive files (Cargo.toml, build.gradle.kts); confirm versions stay consistent or are intentionally bumped.

## Out of Scope

- Version synchronization across components (noted in STATUS.md, separate task).
- New feature work beyond committing/pushing.
