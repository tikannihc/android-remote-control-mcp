#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REPORT_DIR="$HOME/.local/state/arcmcp/reports"
STAMP="$(date '+%Y%m%d-%H%M%S')"
REPORT="$REPORT_DIR/termux-runcommand-preflight-$STAMP.txt"
mkdir -p "$REPORT_DIR"
exec > >(tee "$REPORT") 2>&1

echo "=== TERMUX RUN_COMMAND PREFLIGHT ==="
date -Iseconds
echo "ROOT=$ROOT"
cd "$ROOT"

echo
echo "=== PLATFORM ==="
echo "UNAME_S=$(uname -s)"
echo "UNAME_M=$(uname -m)"
if [[ -n "${PREFIX-}" ]]; then echo "TERMUX_PREFIX=SET"; else echo "TERMUX_PREFIX=UNSET"; fi
if [[ "$(uname -s)" == Linux && "$(uname -m)" == aarch64 && -n "${PREFIX-}" ]]; then
  echo "TERMUX_ARM64=PASS"
else
  echo "TERMUX_ARM64=FAIL"
fi

echo
echo "=== TERMUX CONFIG (SINGLE SETTING ONLY) ==="
PROPERTIES="$HOME/.termux/termux.properties"
if [[ -f "$PROPERTIES" ]] && grep -Eq '^[[:space:]]*allow-external-apps[[:space:]]*=[[:space:]]*true([[:space:]]*(#.*)?)?$' "$PROPERTIES"; then
  echo "ALLOW_EXTERNAL_APPS=TRUE"
else
  echo "ALLOW_EXTERNAL_APPS=NOT_CONFIRMED"
fi

echo
echo "=== CALLER MANIFEST ==="
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
if grep -q 'com.termux.permission.RUN_COMMAND' "$MANIFEST"; then
  echo "MANIFEST_RUN_COMMAND_PERMISSION=DECLARED"
else
  echo "MANIFEST_RUN_COMMAND_PERMISSION=MISSING"
fi
if grep -q 'com.termux' "$MANIFEST"; then
  echo "MANIFEST_TERMUX_PACKAGE_REFERENCE=PRESENT"
else
  echo "MANIFEST_TERMUX_PACKAGE_REFERENCE=MISSING"
fi

echo
echo "=== TERMUX TRANSPORT SOURCE ==="
find "$ROOT/app/src/main/kotlin" -type f -path '*/services/termux/*' -print | sort
if grep -Rqs 'TermuxRunCommandClient' "$ROOT/app/src/main/kotlin"; then
  echo "TERMUX_CLIENT_SOURCE=PRESENT"
else
  echo "TERMUX_CLIENT_SOURCE=MISSING"
fi

echo
echo "=== ARM64 BUILD ENTRYPOINTS ==="
for f in scripts/termux-arm64-gradle.sh scripts/termux-arm64-test.sh scripts/termux-arm64-prepare.sh; do
  if [[ -x "$ROOT/$f" ]]; then echo "EXECUTABLE=$f"; else echo "MISSING_OR_NOT_EXECUTABLE=$f"; fi
done

echo
echo "=== RUNTIME PERMISSION ==="
echo "RUN_COMMAND_RUNTIME_GRANT=UNKNOWN"
echo "Verify manually for the exact active ARCMCP package in Android App Info > Permissions > Additional permissions."
echo "Do not infer GRANTED from the Termux property or manifest declaration."

echo
echo "=== GIT BASELINE ==="
git status --short --branch
git rev-parse HEAD
if git diff --check; then echo "DIFF_CHECK=PASS"; else echo "DIFF_CHECK=FAIL"; fi
echo
echo "REPORT=$REPORT"
