# GitHub Actions verification policy

## Canonical rule

GitHub Actions is the canonical broad verification environment for current `workspace-47` development.
Agents must not use Codex Cloud as the default Android/Gradle execution path and must not run the full Android gate on the phone by default.

The repository workflows execute on the exact pushed commit and are the required integration evidence before merge.

## Development feedback

During implementation, an agent may run a **narrow local check** when it materially shortens the RED/GREEN loop, for example one test class, one test method, `git diff --check`, or a focused Python test. Keep local Gradle work bounded; do not routinely run the full unit/lint/assembly matrix on the phone.

Examples of acceptable focused local feedback:

```bash
./gradlew testQaUnitTest --tests '*SiteDataCleanerTest*' --no-daemon --console=plain
python -m unittest tools.tests.test_generate_public_portal_catalog.PublicPortalCatalogGeneratorTest.test_junta_andalucia_vea_peg_profile_binds_exact_public_start -v
git diff --check
```

Local focused results are supporting evidence only. They do not replace the required GitHub Actions gate.

## Candidate sequence

1. Start a bounded change from current `origin/main` in an isolated branch/worktree.
2. Implement and use only focused local checks when useful.
3. Commit and push the candidate branch.
4. Open or update a pull request against `main`.
5. Treat the pull-request head SHA as the candidate SHA.
6. Wait for the repository GitHub Actions checks on that exact SHA.
7. Merge only when the applicable required checks pass and any required manual/physical acceptance has been completed.

Do not invoke `$HOME/bin/w47-cloud`, `tools/w47-cloud`, or `codex cloud` unless the operator explicitly requests Codex Cloud for a specific task.

## Compose plugin marker

Only the metadata-only [Kotlin Compose 2.4.21 marker POM](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/plugin/compose/org.jetbrains.kotlin.plugin.compose.gradle.plugin/2.4.21/org.jetbrains.kotlin.plugin.compose.gradle.plugin-2.4.21.pom)
is mirrored under `gradle/plugin-markers/` (Kotlin Team, JetBrains, Apache-2.0). Gradle verifies the same upstream bytes
against `gradle/verification-metadata.xml`. The local plugin repository accepts this single version and coordinate;
the compiler itself and runtime dependencies still use the normal verified repositories.

On a compiler upgrade, review the new upstream POM and SHA-256, replace the old marker, and update the
`includeVersion` filter, catalog, verification metadata and link together. Do not add binaries to this directory.
The CI policy test checks the path, checksum, marker coordinates and sole implementation dependency.

Gradle 9.8.2 can report a Maven Central HTTP 429 on the root buildscript as one request plus a count
of identical failures. This specific format uses the existing bounded backoff (by default, 15 s and 30 s).
A missing plugin alone is not evidence of rate limiting. Mixed failures, dependency verification errors,
compiler failures and test failures still fail the job.

## Gradle dependency cache retention

Debug, QA and optimized builds keep their Gradle cache between pushes to main. On consecutive
pushes with unchanged dependencies, automatic pruning alternated between two cache contents,
dropping more than 700 inactive entries on some builds. Reusing the retained cache can avoid
unnecessary downloads when the next build needs those entries again.

Pull requests still only read caches. A successful scheduled or manually dispatched build still
prunes unused items; release, R8 and instrumentation settings are unchanged. Keep the periodic
cleanup if changing the schedule. Never disable dependency verification or refresh dependencies
on every build to work around a network failure.

## Required automated checks

The current CI/security workflows provide the broad candidate gate:

- **Android unit, lint, APK** (required aggregate)
  - `android-scope` defaults to full verification. Only a PR diff proven safe by the base commit's policy may select `non-android`. The aggregate requires a successful classifier and all six downstream jobs to succeed for full scope, or all six to be skipped for a non-Android PR. Mixed results, cancellations and unknown scope fail.
  - `android-debug`, `android-qa`, `android-optimized`, `android-qa-apks`, `android-release-unit` and `android-release` run in parallel. Release unit tests are independent of release lint, shrinking and assembly.
  - Release runs the full unit suite. On PRs only, `scripts/ci/pr-variant-tests.sh` can select variant-sensitive tests for Debug, QA and Optimized instead of repeating common cases. Unreviewed overlays require full suites. Push, schedule and dispatch run all four full suites.
  - Test workers have 2 GiB each. Only GitHub-hosted runners with at least four available CPUs and 12 GiB of memory may use two test JVMs. Smaller or unknown environments stay at one.
  - `verifyResolvedCoreVersion`
  - `verifyPortableAapt2Configuration`
  - `testDebugUnitTest`
  - `testQaUnitTest`
  - `testOptimizedUnitTest`
  - `testReleaseUnitTest`
  - `lintDebug`, `lintQa`, `lintOptimized`, `lintRelease`
  - `assembleDebug`, `assembleQa`, `assembleQaAndroidTest`, `assembleOptimized`, `assembleRelease`
  - Android artifact verification
  - release-signing fail-closed verification
- **Android emulator instrumentation (nightly or explicit manual opt-in)**
  - API 36 x86_64 emulator on a standard GitHub-hosted Ubuntu runner
  - `android-qa-apks` shares a single verified QA APK and test APK pair from this run. Each of twelve shards checks the artifact digest, the 40-digit hexadecimal `VERIFY_REF` against `SOURCE_COMMIT.txt`, and the exact checksum manifest for both APKs before starting the emulator.
  - `scripts/run-android-instrumentation-ci.sh` installs those APKs and runs the synthetic selection via AndroidJUnitRunner on each device. Shards do not rebuild APKs or use a Gradle cache. The aggregate requires every shard to pass.
  - A successful shard must also produce a consistent QA XML report with at least one executed test. The step summary shows executed/skipped counts and timings summed from individual cases, not wall-clock runtime. XML and text diagnostics are kept for every shard; non-successful shards also retain the emulator screenshots.
  - Runs nightly at 02:23 UTC on the default branch, or when manually dispatched with `run_instrumentation: true`; skipped on ordinary PRs and pushes. This is not part of the default no-E2E gate. Scheduled and manual runs use separate concurrency groups from push verification so they cannot cancel its exact-SHA evidence. GitHub schedules can be delayed and run only after this configuration reaches the default branch.
  - synthetic/local instrumentation only; no real user certificate or administrative submission
- **Kotlin static analysis (detekt)**
  - checksum-pinned standalone CLI; fails on findings outside the reviewed baseline
  - source-level production Kotlin checks; see `docs/kotlin-static-analysis.md`
- **Python catalog and policy tests**
- **Go relay tests, race detector, vet, build and govulncheck**
- **Git history secret scan**
- **OSV source dependency scan**

The exact workflow result for the current PR head is authoritative. A pass from an older SHA is not sufficient after candidate changes.

## Emulator boundary

The emulator job is for repository instrumentation tests using synthetic fixtures, local WebView content and test doubles. It must not be extended to import a real user PKCS#12, authenticate to a private account, sign a real document, submit a government form, upload a real file, make a payment, or perform another administrative action.

The only exception is the separate operator-authorized `REAL E2E` workflow (`.github/workflows/real-e2e.yml`, re-authorized by the operator on 2026-11-05). It is manual and main-only, runs in the protected `real-e2e` environment with operator approval, and receives the operator's PKCS#12 and password only as environment secrets inside the emulator step. It stages them in app-private storage on a disposable emulator, signs only authentication challenges for the reviewed allowlist in `RealE2eInstrumentedTest`, cancels every other signing request at the confirmation boundary, and uploads only validated sanitized reports. It never files, registers, pays, uploads documents or submits forms.

The nightly/manual release R8 smoke launches the minified release APK on an API 36 emulator and checks startup/catalog initialization only; it does not exercise signing, BouncyCastle, or XML security paths.

Nightly CI also runs the ordinary automated gates and the release R8 startup smoke. It uses only disposable CI signing material, never the `daily-signing` environment or permanent distribution key. No final signed daily APK is produced or installed. Inspect the CI Actions run and its failed-job reports/diagnostic artifacts if a nightly check fails; do not mask a failure with retries or `continue-on-error`. The schedule itself cannot be demonstrated before merge; a manual opt-in run on the exact candidate SHA validates the same emulator jobs.

Physical-device E2E remains separate when a feature genuinely requires device KeyChain/WebView/provider behavior or an operator-controlled authenticated flow.

## Failure and fallback policy

If GitHub Actions is unavailable or a required job cannot start, diagnose the CI failure first. Do not automatically fall back to a full phone-local Gradle gate or Codex Cloud.

A different full-gate environment is an operator-authorized incident fallback only. The operator must explicitly request that fallback for the incident.

## Historical Codex Cloud tooling

`tools/w47-cloud`, `$HOME/bin/w47-cloud`, the saved `workspace-47-android` environment, and historical Cloud acceptance records remain repository history/tooling. They are not the current default verification route.
