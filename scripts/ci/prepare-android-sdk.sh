#!/usr/bin/env bash
# The hosted SDK may contain root-owned directories. Cache only packages
# installed in this job's private SDK root, never the preinstalled SDK tree.
set -euo pipefail
sdk_root="${RUNNER_TEMP:?}/firmamobile-android-sdk"
mkdir -p "$sdk_root"

# setup-android supplies sdkmanager on PATH. Explicitly select our SDK root
# for both license acceptance and installation, including on cache hits.
set +o pipefail
yes | sdkmanager --sdk_root="$sdk_root" --licenses >/dev/null
set -o pipefail

packages=(platform-tools)
if [[ ! -f "$sdk_root/platforms/android-37.0/android.jar" ]]; then
  packages+=("platforms;android-37.0")
fi
if [[ ! -x "$sdk_root/build-tools/36.0.0/aapt2" ||
      ! -x "$sdk_root/build-tools/36.0.0/apksigner" ||
      ! -x "$sdk_root/build-tools/36.0.0/zipalign" ]]; then
  packages+=("build-tools;36.0.0")
fi
sdkmanager --sdk_root="$sdk_root" "${packages[@]}"

# Gradle and the APK verification scripts must use the same SDK.
printf 'ANDROID_HOME=%s\nANDROID_SDK_ROOT=%s\n' "$sdk_root" "$sdk_root" >> "${GITHUB_ENV:?}"
printf '%s\n' "$sdk_root/platform-tools" >> "${GITHUB_PATH:?}"
