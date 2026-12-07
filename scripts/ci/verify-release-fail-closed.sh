#!/usr/bin/env bash
set -euo pipefail

[[ $# -eq 0 ]] || { echo "Usage: $0 (negative signing check; no arguments)" >&2; exit 64; }
cd "$(dirname "$0")/../.."
umask 077
log_file=$(mktemp)
trap 'rm -f -- "$log_file"' EXIT

# app-release.apk is only one possible AGP output; unsigned, split, or renamed
# APKs are equally unacceptable. Never delete an existing signed artifact.
output=app/build/outputs/apk/release
require_no_release_apk() {
  local first
  if [[ -L "$output" || ( -e "$output" && ! -d "$output" ) ]]; then
    echo "$1: release output is not a regular directory" >&2; exit 1
  fi
  if [[ -d "$output" ]]; then
    first=$(find "$output" \( -iname '*.apk' -o -type l \) -print -quit)
    [[ -z "$first" ]] || { echo "$1: APK or symlink in release output: $first" >&2; exit 1; }
  fi
}
require_no_release_apk "Use a clean release output directory"

# Empty command-line project properties override local gradle.properties as
# well as ORG_GRADLE_PROJECT_* and plain environment secrets. Never echo values.
unset JFM_RELEASE_STORE_FILE JFM_RELEASE_STORE_PASSWORD JFM_RELEASE_KEY_ALIAS JFM_RELEASE_KEY_PASSWORD
status=0
./gradlew assembleRelease --no-daemon --console=plain \
  -PJFM_RELEASE_STORE_FILE= -PJFM_RELEASE_STORE_PASSWORD= \
  -PJFM_RELEASE_KEY_ALIAS= -PJFM_RELEASE_KEY_PASSWORD= >"$log_file" 2>&1 || status=$?

require_no_release_apk "assembleRelease without private signing"
if [[ $status != 1 ]] || ! grep -Eq "^Execution failed for task ':app:verifyReleaseSigning'(\\.| \\()" "$log_file" ||
   ! grep -Eq '^> Private release signing is required\.' "$log_file"; then
  echo "Expected :app:verifyReleaseSigning to reject missing signing credentials; Gradle exit=$status" >&2
  grep -E '^(> Task |Execution failed|> |FAILURE:)' "$log_file" | head -n 20 >&2 || true
  exit 1
fi
echo "Release signing fail-closed verification passed"
