#!/usr/bin/env bash
set -euo pipefail
module="${1:?module}"
test_class="${2:?test class}"
obs_file="${3:?observation file}"
./gradlew ":${module}:jvmTest" --tests "${test_class}" --quiet
cat "${obs_file}"
