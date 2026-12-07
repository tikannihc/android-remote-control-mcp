#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

fail() {
    echo "FAIL: $*" >&2
    exit 1
}

contains() {
    grep -Fq -- "$2" "$1" || fail "$1 is missing expected content: $2"
}

executable() {
    [ -x "$1" ] || fail "$1 is missing or not executable."
}

WRAPPER="scripts/termux-arm64-gradle.sh"
PREPARE="scripts/termux-arm64-prepare.sh"
RUNNER="scripts/termux-arm64-test.sh"
GUIDE="docs/development/TERMUX-ARM64-BUILD.md"
RUNCOMMAND_GUIDE="docs/development/TERMUX-RUNCOMMAND.md"

# All three Termux entry points must exist and remain executable.
executable "$WRAPPER"
executable "$PREPARE"
executable "$RUNNER"
[ -f "$GUIDE" ] || fail "Termux ARM64 build guide is missing."

# Central Gradle wrapper owns Termux/AAPT2 validation and the single override.
contains "$WRAPPER" 'uname -s'
contains "$WRAPPER" 'aarch64'
contains "$WRAPPER" 'com.termux/files/usr'
contains "$WRAPPER" 'command -v aapt2'
contains "$WRAPPER" 'AAPT2_MACHINE'
contains "$WRAPPER" '183'
contains "$WRAPPER" '-Pandroid.aapt2FromMavenOverride=$AAPT2'
contains "$WRAPPER" 'exec "$ROOT/gradlew"'

# Preparation owns AIDL compatibility and Java-only ngrok prerequisites.
contains "$PREPARE" 'AIDL34_MACHINE'
contains "$PREPARE" '183'
contains "$PREPARE" 'aidl.x86_64.backup'
contains "$PREPARE" 'JAVA_17_HOME'
contains "$PREPARE" 'mvn package'
contains "$PREPARE" 'ngrok-java-native'

# Test runner must prepare first, delegate Gradle through the wrapper,
# persist a log, and must not inject a second AAPT2 override.
contains "$RUNNER" 'scripts/termux-arm64-prepare.sh'
contains "$RUNNER" 'scripts/termux-arm64-gradle.sh'
contains "$RUNNER" '--stacktrace'
contains "$RUNNER" 'LOG_FILE=$LOG'
if grep -Fq -- 'aapt2FromMavenOverride' "$RUNNER"; then
    fail "Test runner must not inject a second AAPT2 override."
fi

# Documentation must describe current entry points and keep desktop workflow separate.
contains "$GUIDE" 'Central Gradle entry point'
contains "$GUIDE" 'Desktop Linux, macOS, and Windows workflows remain unchanged.'
contains "$GUIDE" 'No package ID 7f found'
contains "$GUIDE" 'Cloudflare integration test behavior remains unverified'
contains "$RUNCOMMAND_GUIDE" 'Do not invoke raw ./gradlew for Android Gradle tasks on Termux ARM64.'

# Desktop Makefile must retain its normal Gradle entry point.
contains "Makefile" 'GRADLE := ./gradlew'
if grep -Fq -- 'termux-arm64-gradle.sh' Makefile; then
    fail "Desktop Makefile must not use the Termux wrapper."
fi

bash -n "$WRAPPER" "$PREPARE" "$RUNNER" "$0" ||
    fail "Bash syntax validation failed."

echo "PASS: Termux ARM64 build workflow static regression checks"
