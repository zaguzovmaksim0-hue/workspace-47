# Workspace-47 agent instructions

## Agent skills

Use the Matt Pocock engineering workflow for planning, implementation, debugging, research, and review. See `docs/agents/matt-pocock-workflow.md`.

Legacy `superpowers:*` requirements in historical plans are superseded by that workflow. They are not automatic or mandatory for this repository unless the operator explicitly requests them.

## Verification / Android / Gradle

GitHub Actions is the canonical broad verification environment. See `docs/agents/github-actions-verification.md`.

Agents may use narrowly scoped local tests during implementation when they shorten the RED/GREEN loop, but must not routinely run the full Android unit/lint/assembly gate on the phone. Commit and push the candidate, open/update the pull request, and use the GitHub Actions checks on the exact PR head SHA as the required broad integration evidence.

Codex Cloud and `w47-cloud` are not the default path and are not an automatic fallback. Use them only when the operator explicitly requests that environment for a specific task. If GitHub Actions is unavailable, diagnose/report the blocker instead of silently moving the full gate to the phone or Codex Cloud.

## APK signing

Daily-use APKs come only from the `Signed daily APK` workflow and carry the pinned daily key; see `docs/daily-apk-signing.md`. Do not install APKs signed with the legacy release key, a debug key or a new key on the maintainer's devices: Android then refuses later updates, and the only fix is uninstalling, which erases app data. Never print, commit or upload keystores, `credentials.json` or signing passwords.

## Public language

Write for someone doing a task on a phone. Use real service names, not internal counts or per-site test labels. Use short sentences, familiar words and the actual button labels. Explain what happens, what leaves the phone and what the user must check. Keep build details in developer docs. Never imply official status or guaranteed acceptance. Update all five UI languages together.

## Agent metadata

GitHub is the issue tracker. Domain documentation is single-context. The current branch/PR lifecycle is defined in `CONTEXT.md`; public contribution expectations are in `CONTRIBUTING.md`. See `docs/agents/issue-tracker.md`, `docs/agents/triage-labels.md`, and `docs/agents/domain.md`.

## Feature placement

Follow [the feature placement guide](docs/ux-feature-placement-guide.md) before introducing production code.
Wire a real entry point and test its journey. CI rejects disconnected packages; only
`l10nparity` and `scaleaudit` are approved as QA-only.
