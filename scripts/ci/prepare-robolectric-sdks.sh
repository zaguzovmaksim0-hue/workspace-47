#!/usr/bin/env bash
set -euo pipefail
manifest="$PWD/scripts/ci/robolectric-sdks.sha256"
sdk_dir="$PWD/.gradle/robolectric-sdks"
[[ -f "$manifest" && ! -L "$manifest" ]] || { echo "Missing Robolectric SDK manifest: $manifest" >&2; exit 1; }
mkdir -p "$sdk_dir"
cd "$sdk_dir"

declare -A expected=()
count=0
while IFS= read -r line || [[ -n "$line" ]]; do
  [[ -n "$line" ]] || { echo "Blank line in Robolectric SDK manifest" >&2; exit 1; }
  [[ "$line" =~ ^([0-9a-f]{64})[[:space:]]{2}(android-all-instrumented-[A-Za-z0-9._-]+\.jar)$ ]] || {
    echo "Malformed Robolectric SDK manifest entry: $line" >&2
    exit 1
  }
  digest="${BASH_REMATCH[1]}"
  name="${BASH_REMATCH[2]}"
  [[ "$name" != *..* ]] || { echo "Unsafe Robolectric SDK filename: $name" >&2; exit 1; }
  [[ -z "${expected[$name]+x}" ]] || { echo "Duplicate Robolectric SDK entry: $name" >&2; exit 1; }
  expected[$name]="$digest"
  count=$((count + 1))

  if [[ -L "$name" ]]; then
    rm -f "$name"
  fi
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
    if curl --proto '=https' --tlsv1.2 --fail --show-error --silent --location --connect-timeout 8 --max-time 120 -o "$name.part" "$url" &&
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

((count > 0)) || { echo "Empty Robolectric SDK manifest" >&2; exit 1; }

# Enforce exact allowlist: remove any stale, partial, symlink, or unexpected files.
shopt -s nullglob dotglob
for entry in *; do
  if [[ -z "${expected[$entry]+x}" || -L "$entry" || ! -f "$entry" ]]; then
    rm -rf -- "$entry"
  fi
done
shopt -u nullglob dotglob

for name in "${!expected[@]}"; do
  [[ ! -L "$name" && -f "$name" ]] && printf '%s  %s\n' "${expected[$name]}" "$name" | sha256sum -c --status
done

printf 'W47_ROBOLECTRIC_DIR=%s\n' "$sdk_dir" >> "${GITHUB_ENV:?}"
