#!/usr/bin/env bash
set -euo pipefail

if (( $# == 0 )); then
  echo "Usage: scripts/ci/gradle-with-retry.sh <gradle-args...>" >&2
  exit 64
fi

max_attempts="${GRADLE_RETRY_MAX_ATTEMPTS:-3}"
base_delay="${GRADLE_RETRY_BASE_DELAY_SECONDS:-15}"
gradle_bin="${GRADLE_WRAPPER:-./gradlew}"

# Validate finite canonical base-10 integers BEFORE any Bash arithmetic to prevent
# both octal interpretation (e.g. 08) and 64-bit signed integer wraparound.
if [[ ! "$max_attempts" =~ ^([1-9]|10)$ ]]; then
  echo "Invalid GRADLE_RETRY_MAX_ATTEMPTS: expected canonical integer 1 through 10." >&2
  exit 64
fi
if [[ ! "$base_delay" =~ ^(0|[1-9][0-9]{0,2})$ ]] || (( 10#$base_delay > 300 )); then
  echo "Invalid GRADLE_RETRY_BASE_DELAY_SECONDS: expected canonical integer 0 through 300." >&2
  exit 64
fi

work_dir="$(mktemp -d)"
stdout_file="$work_dir/stdout.log"
stderr_file="$work_dir/stderr.log"
combined_file="$work_dir/combined.log"
cleanup() {
  rm -rf "$work_dir"
}
trap cleanup EXIT

is_transient_resolution_failure() {
  local log_path="$1"
  PYTHONDONTWRITEBYTECODE=1 python3 - "$log_path" <<'PY'
import re
import sys
from pathlib import Path

text = Path(sys.argv[1]).read_text(encoding="utf-8", errors="replace")

ALLOWED_TRANSIENT_HTTP_CODES = {"429", "500", "502", "503", "504"}

# Any explicit HTTP status code outside the transient allowlist fails closed.
HTTP_STATUS_RE = re.compile(
    r"(?:received status code\s+|status code:\s*|http/(?:1\.[01]|2)\s+)([1-5]\d\d)\b",
    re.IGNORECASE,
)

# Global permanent vetoes anywhere in the full log always fail closed.
PERMANENT_VETO_RE = re.compile(
    r"("
    r"dependency lock state|which is part of the dependency lock state|"
    r"which is not part of the dependency lock state|locking strict mode|"
    r"there were failing tests|lint found errors|compilation error|"
    r"compilation failed|e: file://|unresolved reference|"
    r"android resource linking failed|manifest merger failed|"
    r"signing config|keystore|"
    r"dependency verification failed|checksum verification|expected checksum|"
    r"no matching variant|no matching configuration|incompatible because|"
    r"no cached version available for offline mode|offline mode|"
    r"could not find\b|outofmemoryerror|stackoverflowerror|metaspace|"
    r"\b(?:400 bad request|401 unauthorized|403 forbidden|404 not found|"
    r"409 conflict|412 precondition failed|422 unprocessable)\b"
    r")",
    re.IGNORECASE,
)

RESOLUTION_CONTEXT_RE = re.compile(
    r"("
    r"plugins\.gradle\.org|repo\.maven\.apache\.org|dl\.google\.com|"
    r"maven\.google\.com|gradle plugin portal|"
    r"could not (?:get|head) 'https://|"
    r"could not resolve all (?:artifacts|files|dependencies)|"
    r"could not download\b|failed to apply plugin|plugin \[id:"
    r")",
    re.IGNORECASE,
)

TRANSIENT_ERROR_RE = re.compile(
    r"("
    r"received status code (?:429|500|502|503|504) from server|"
    r"status code:\s*(?:429|500|502|503|504)\b|"
    r"http/(?:1\.[01]|2)\s+(?:429|500|502|503|504)\b|"
    r"\b(?:502 bad gateway|503 service unavailable|504 gateway timeout|"
    r"500 internal server error|429 too many requests)\b|"
    r"read timed out|connect timed out|connection reset|"
    r"sockettimeoutexception|unknownhostexception|"
    r"remote host terminated the handshake|"
    r"unexpected end of file from server|premature end of content-length|"
    r"temporary failure in name resolution"
    r")",
    re.IGNORECASE,
)

# Internal '>' wrapper nodes allowed ONLY when they have child '>' nodes.
WRAPPER_CAUSE_RE = re.compile(
    r"^\s*>\s*("
    r"could not resolve\b|could not download\b|"
    r"could not (?:get|head) 'https://|"
    r"could not (?:get|head) resource 'https://[^']+'\.?$|"
    r"could not transfer artifact\b|failed to (?:download|resolve|apply plugin)\b|"
    r"cannot resolve external dependency\b|plugin \[id:|"
    r"a problem occurred (?:configuring|evaluating|resolving)\b|"
    r"there (?:was|were) \d+ failures? while resolving"
    r")",
    re.IGNORECASE,
)

METADATA_CAUSE_RE = re.compile(
    r"^\s*>\s*(?:searched in the following locations:|required by:)",
    re.IGNORECASE,
)

REQUIRED_BY_HEADER_RE = re.compile(r"^\s*(?:>\s*)?required by:\s*$", re.IGNORECASE)
SEARCHED_HEADER_RE = re.compile(
    r"^\s*(?:>\s*)?searched in the following locations:\s*$", re.IGNORECASE
)

# Bounded Gradle 'Required by:' project/dependency path lines.
REQUIRED_BY_ENTRY_RE = re.compile(
    r"^\s*(?:"
    r"(?:root\s+)?project\s+(?:'[^']+'|:\S*)(?:\s+>\s+[^\s>]+)*|"
    r"[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+(?::[A-Za-z0-9_.+-]+)?(?:\s+>\s+[^\s>]+)*"
    r")$",
    re.IGNORECASE,
)

SEARCHED_URL_ENTRY_RE = re.compile(r"^\s*-\s+https://\S+$", re.IGNORECASE)

# Narrow direct HTTP GET/HEAD line allowed for 1- or 2-line headerless fallback.
DIRECT_HTTP_GET_RE = re.compile(
    r"^\s*could not (?:get|head) 'https://[^']+'\.?$",
    re.IGNORECASE,
)

BLOCK_START_RE = re.compile(
    r"^(?:\d+:\s+Task failed with an exception\.|"
    r"Execution failed for task\b|"
    r"A problem occurred (?:configuring|evaluating)\b|"
    r"Plugin \[id:)"
)

MAVEN_DISABLED = "> Repository MavenRepo is disabled due to earlier error below:"


def ends_in_central_429(lines):
    return (
        len(lines) >= 2
        and re.fullmatch(
            r"> Could not (?:GET|HEAD) 'https://repo\.maven\.apache\.org/maven2/[\w./+-]+'\.",
            lines[-2].strip(),
        )
        and lines[-1].strip() == "> Received status code 429 from server: Too Many Requests"
    )


def has_manifest_throttle(block):
    # A single failed QA manifest dependency has no "identical causes" summary.
    return (
        len(block) >= 6
        and re.fullmatch(
            r"Execution failed for task ':app:mergeQaAndroidTestManifest'"
            r"(?: \(registered by plugin 'com\.android\.internal\.application'\))?\.",
            block[0].strip(),
        )
        and block[1].strip() == "> Could not resolve all files for configuration ':app:qaAndroidTestRuntimeClasspath'."
        and ends_in_central_429(block)
    )


def has_maven_throttle_summary(block):
    # Gradle 9.8.2 may collapse repeated classpath failures after the first
    # Maven Central 429. The summary is not an independent cause, but it is
    # not proof of a retryable failure either. Require the concrete response.
    return (
        len(block) >= 6
        and re.fullmatch(r"A problem occurred configuring root project '[\w.-]+'\.", block[0].strip())
        and block[1].strip() == "> Could not resolve all artifacts for configuration 'classpath'."
        and any(line.strip() == MAVEN_DISABLED for line in block)
        and ends_in_central_429(block[:-1])
        and re.fullmatch(r"> There are [1-9][0-9]{0,5} more failures with identical causes\.", block[-1])
    )


if PERMANENT_VETO_RE.search(text):
    sys.exit(1)

for match in HTTP_STATUS_RE.finditer(text):
    if match.group(1) not in ALLOWED_TRANSIENT_HTTP_CODES:
        sys.exit(1)

# Extract all '* What went wrong:' sections; fail closed if any section is empty.
lines = text.splitlines()
sections = []
in_section = False
current = []
saw_what_went_wrong = False
for line in lines:
    stripped = line.strip()
    if stripped.startswith("* What went wrong:"):
        if in_section:
            if not any(ln.strip() for ln in current):
                sys.exit(1)
            sections.append(current)
            current = []
        saw_what_went_wrong = True
        in_section = True
        continue
    if in_section and (
        stripped.startswith("* Try:")
        or stripped.startswith("* Exception is:")
        or stripped.startswith("BUILD FAILED")
        or stripped.startswith("==========")
    ):
        if not any(ln.strip() for ln in current):
            sys.exit(1)
        sections.append(current)
        current = []
        in_section = False
        continue
    if in_section:
        current.append(line)
if in_section:
    if not any(ln.strip() for ln in current):
        sys.exit(1)
    sections.append(current)

# Headerless fallback (no '* What went wrong:' section): accept ONLY a single
# unambiguous direct transient HTTP/network diagnostic (1 line or 2-line GET+timeout).
if not saw_what_went_wrong:
    non_empty = [ln.strip() for ln in lines if ln.strip()]
    if len(non_empty) == 1:
        ln = non_empty[0]
        if (
            not ln.lower().startswith("warning:")
            and not ln.lower().startswith("could not resolve")
            and RESOLUTION_CONTEXT_RE.search(ln)
            and TRANSIENT_ERROR_RE.search(ln)
        ):
            sys.exit(0)
    elif len(non_empty) == 2:
        if (
            DIRECT_HTTP_GET_RE.match(non_empty[0])
            and RESOLUTION_CONTEXT_RE.search(non_empty[0])
            and TRANSIENT_ERROR_RE.search(non_empty[1])
            and not non_empty[1].lower().startswith("warning:")
        ):
            sys.exit(0)
    sys.exit(1)

# Split structured sections into independent top-level failure blocks.
blocks = []
for sec in sections:
    cur_block = []
    for line in sec:
        stripped = line.strip()
        if not stripped:
            continue
        if BLOCK_START_RE.match(stripped) and cur_block:
            if (
                len(cur_block) == 1
                and re.match(r"^\d+:\s+Task failed with an exception\.$", cur_block[0].strip())
                and stripped.startswith("Execution failed for task")
            ):
                cur_block.append(line)
                continue
            blocks.append(cur_block)
            cur_block = [line]
        else:
            cur_block.append(line)
    if cur_block:
        blocks.append(cur_block)

if not blocks:
    sys.exit(1)

# Validate EVERY failure block and EVERY terminal '>' cause branch strictly.
for block in blocks:
    block_text = "\n".join(block)
    if not (RESOLUTION_CONTEXT_RE.search(block_text) and TRANSIENT_ERROR_RE.search(block_text)):
        sys.exit(1)

    header_count = 1
    if (
        len(block) >= 2
        and re.match(r"^\d+:\s+Task failed with an exception\.$", block[0].strip())
        and block[1].strip().startswith("Execution failed for task")
    ):
        header_count = 2

    summarized = has_maven_throttle_summary(block)
    central_throttle = summarized or has_manifest_throttle(block)
    if summarized:
        block = block[:-1]  # Still validate every actual branch and terminal cause below.
    cause_nodes = []
    meta_mode = None  # None | "required_by" | "searched"
    for idx, line in enumerate(block):
        if idx < header_count:
            continue
        if line.lstrip().startswith(">"):
            if REQUIRED_BY_HEADER_RE.match(line):
                meta_mode = "required_by"
            elif SEARCHED_HEADER_RE.match(line):
                meta_mode = "searched"
            else:
                meta_mode = None
            indent = len(line) - len(line.lstrip())
            cause_nodes.append((indent, line))
        else:
            if REQUIRED_BY_HEADER_RE.match(line):
                meta_mode = "required_by"
                continue
            if SEARCHED_HEADER_RE.match(line):
                meta_mode = "searched"
                continue
            if summarized and meta_mode == "required_by":
                line = line.strip().removeprefix("buildscript of ")
            if meta_mode == "required_by" and REQUIRED_BY_ENTRY_RE.match(line):
                continue
            if meta_mode == "searched" and SEARCHED_URL_ENTRY_RE.match(line):
                continue
            if TRANSIENT_ERROR_RE.search(line) and not line.lstrip().lower().startswith("warning:"):
                continue
            sys.exit(1)

    if not cause_nodes:
        # Block had no '>' cause tree; allow only if the header itself is a direct
        # transient resolution failure.
        if not (
            len(block) == 1
            and RESOLUTION_CONTEXT_RE.search(block[0])
            and TRANSIENT_ERROR_RE.search(block[0])
        ):
            sys.exit(1)
        continue

    transient_leaf_count = 0
    for i, (indent, line) in enumerate(cause_nodes):
        if METADATA_CAUSE_RE.match(line):
            continue
        has_child = (i + 1 < len(cause_nodes)) and (cause_nodes[i + 1][0] > indent)
        if has_child:
            if central_throttle and indent > 0 and line.strip() == MAVEN_DISABLED:
                continue
            if not (WRAPPER_CAUSE_RE.match(line) or TRANSIENT_ERROR_RE.search(line)):
                sys.exit(1)
        else:
            if not TRANSIENT_ERROR_RE.search(line):
                sys.exit(1)
            transient_leaf_count += 1

    if transient_leaf_count == 0:
        sys.exit(1)

sys.exit(0)
PY
}

attempt=1
while :; do
  : > "$stdout_file"
  : > "$stderr_file"
  set +e
  "$gradle_bin" "$@" >"$stdout_file" 2>"$stderr_file"
  status=$?
  set -e

  if (( status == 0 )); then
    cat "$stdout_file"
    cat "$stderr_file" >&2
    exit 0
  fi

  # Never retry signal-terminated exits (128+N, e.g. SIGTERM 143 / SIGINT 130).
  if (( status >= 128 )); then
    cat "$stdout_file"
    cat "$stderr_file" >&2
    exit "$status"
  fi

  cat "$stdout_file" "$stderr_file" > "$combined_file"

  if (( attempt >= 10#$max_attempts )) || ! is_transient_resolution_failure "$combined_file"; then
    cat "$stdout_file"
    cat "$stderr_file" >&2
    exit "$status"
  fi

  delay=$(( 10#$base_delay * attempt ))
  cat "$stdout_file" >&2
  cat "$stderr_file" >&2
  echo "gradle-with-retry: transient repository/network resolution failure on attempt ${attempt}/${max_attempts} (exit ${status}); retrying in ${delay}s..." >&2
  if (( delay > 0 )); then
    sleep "$delay"
  fi
  attempt=$(( attempt + 1 ))
done
