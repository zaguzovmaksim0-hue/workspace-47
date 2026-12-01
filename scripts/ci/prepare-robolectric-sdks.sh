#!/usr/bin/env bash
set -euo pipefail
manifest="$PWD/scripts/ci/robolectric-sdks.sha256"
sdk_dir="$PWD/.gradle/robolectric-sdks"
mkdir -p "$sdk_dir"
cd "$sdk_dir"
while read -r digest name; do
  if [[ -f "$name" ]] && printf '%s  %s\n' "$digest" "$name" | sha256sum -c --status; then
    continue
  fi
  version="${name#android-all-instrumented-}"
  version="${version%.jar}"
  # Maven Central can return a long Retry-After on shared runners. Move to the
  # other repository immediately; both must deliver the locally pinned bytes.
  fetched=false
  for repository in https://maven-central.storage-download.googleapis.com/maven2 https://repo.maven.apache.org/maven2; do
    url="$repository/org/robolectric/android-all-instrumented/$version/$name"
    if curl --fail --show-error --silent --location --connect-timeout 8 --max-time 120 -o "$name.part" "$url" &&
       printf '%s  %s\n' "$digest" "$name.part" | sha256sum -c --status; then
      fetched=true
      break
    fi
  done
  if [[ "$fetched" != true ]]; then
    rm -f "$name.part"
    echo "Could not obtain checksum-verified $name" >&2
    exit 1
  fi
  mv "$name.part" "$name"
done < "$manifest"
printf 'W47_ROBOLECTRIC_DIR=%s\n' "$sdk_dir" >> "${GITHUB_ENV:?}"
