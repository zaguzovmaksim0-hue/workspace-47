#!/usr/bin/env bash
set -euo pipefail
manifest="$PWD/scripts/ci/robolectric-sdks.sha256"
sdk_dir="${RUNNER_TEMP:?}/w47-robolectric"
mkdir -p "$sdk_dir"
cd "$sdk_dir"
while read -r digest name; do
  if [[ -f "$name" ]] && printf '%s  %s\n' "$digest" "$name" | sha256sum -c --status; then
    continue
  fi
  version="${name#android-all-instrumented-}"
  version="${version%.jar}"
  url="https://repo.maven.apache.org/maven2/org/robolectric/android-all-instrumented/$version/$name"
  curl --fail --show-error --silent --location --retry 5 --retry-all-errors --max-time 180 -o "$name.part" "$url"
  printf '%s  %s\n' "$digest" "$name.part" | sha256sum -c --status
  mv "$name.part" "$name"
done < "$manifest"
printf 'W47_ROBOLECTRIC_DIR=%s\n' "$sdk_dir" >> "${GITHUB_ENV:?}"
