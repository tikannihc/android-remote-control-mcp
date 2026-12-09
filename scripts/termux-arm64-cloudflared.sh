#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/vendor/cloudflared"
OUTPUT=""

die() {
    echo "ERROR: $*" >&2
    exit 1
}

usage() {
    cat <<'USAGE'
Usage: scripts/termux-arm64-cloudflared.sh --output ABSOLUTE_PATH

Build and validate the Termux ARM64 Cloudflared executable.
The destination must not already exist. No Android NDK or tunnel is used.
USAGE
}

while [ "$#" -gt 0 ]; do
    case "$1" in
        --output)
            [ "$#" -ge 2 ] || die "--output requires a path."
            OUTPUT="$2"
            shift 2
            ;;
        --help|-h)
            usage
            exit 0
            ;;
        *)
            die "Unknown argument: $1"
            ;;
    esac
done

[ -n "$OUTPUT" ] || { usage >&2; die "--output is required."; }
case "$OUTPUT" in
    /*) ;;
    *) die "Output path must be absolute: $OUTPUT" ;;
esac
[ ! -e "$OUTPUT" ] && [ ! -L "$OUTPUT" ] || die "Refusing to overwrite existing output: $OUTPUT"
[ ! -e "$OUTPUT.original" ] && [ ! -L "$OUTPUT.original" ] || die "Refusing to overwrite existing original: $OUTPUT.original"

[ "$(uname -s)" = "Linux" ] || die "Linux is required."
[ "$(uname -m)" = "aarch64" ] || die "Termux ARM64 is required (detected: $(uname -m))."
[ "${PREFIX:-}" = "/data/data/com.termux/files/usr" ] || die "Termux environment not detected."

for tool in git go clang patchelf readelf awk sed sort sha256sum mktemp wc tr; do
    command -v "$tool" >/dev/null 2>&1 || die "Required tool not found: $tool"
done

[ -f "$SRC/cmd/cloudflared/main.go" ] || die "Cloudflared submodule source is missing."
[ -f "$SRC/go.mod" ] || die "Cloudflared go.mod is missing."

EXPECTED_SUBMODULE="$(git -C "$ROOT" ls-tree HEAD vendor/cloudflared | awk '{print $3}')"
ACTUAL_SUBMODULE="$(git -C "$SRC" rev-parse HEAD)"
[ -n "$EXPECTED_SUBMODULE" ] || die "Could not resolve the parent repository Cloudflared gitlink."
[ "$ACTUAL_SUBMODULE" = "$EXPECTED_SUBMODULE" ] || {
    die "Cloudflared submodule HEAD differs from the parent gitlink: expected $EXPECTED_SUBMODULE, found $ACTUAL_SUBMODULE"
}
[ -z "$(git -C "$SRC" status --porcelain)" ] || die "Cloudflared submodule worktree is dirty; refusing to build."

VERSION="$(git -C "$SRC" describe --tags --always --match '[0-9][0-9][0-9][0-9].*.*')"
BUILD_TIME="$(TZ=UTC git -C "$SRC" log -1 --format=%ad --date=format-local:'%Y-%m-%d-%H:%M UTC' -- RELEASE_NOTES)"
[ -n "$VERSION" ] || die "Could not determine Cloudflared version."
[ -n "$BUILD_TIME" ] || die "Could not determine Cloudflared build timestamp."

OUTPUT_PARENT="$(dirname "$OUTPUT")"
mkdir -p "$OUTPUT_PARENT"

BUILD_TMP="$(mktemp -d "${TMPDIR:-$PREFIX/tmp}/arcmcp-cloudflared-build.XXXXXX")"
trap 'rm -rf "$BUILD_TMP"' EXIT
WRAPPER="$BUILD_TMP/android-clang"
BINARY="$BUILD_TMP/libcloudflared.so"

cat > "$WRAPPER" <<'CLANG_WRAPPER'
#!/data/data/com.termux/files/usr/bin/sh
exec clang --target=aarch64-linux-android21 "$@"
CLANG_WRAPPER
chmod 700 "$WRAPPER"

echo "=== Cloudflared Termux ARM64 build ==="
echo "Source revision: $ACTUAL_SUBMODULE"
echo "Version: $VERSION"
echo "Build time: $BUILD_TIME"
echo "Go: $(go version)"
echo "Clang: $(clang --version | head -n 1)"
echo "patchelf: $(patchelf --version)"
echo "Android NDK: not used"

LDFLAGS="-s -w -X main.Version=$VERSION -X \"main.BuildTime=$BUILD_TIME\" -extldflags=-Wl,-z,max-page-size=16384"

cd "$SRC"
CGO_ENABLED=1 GOOS=android GOARCH=arm64 CC="$WRAPPER" \
    go build -a -installsuffix cgo -ldflags="$LDFLAGS" \
    -o "$BINARY" ./cmd/cloudflared
[ -s "$BINARY" ] || die "Go build did not produce a non-empty Cloudflared binary."

cp "$BINARY" "$OUTPUT.original"
patchelf --remove-rpath "$BINARY"

HEADER="$(readelf -h "$BINARY")"
printf '%s\n' "$HEADER" | grep -Eq 'Class:[[:space:]]+ELF64' || die "Expected ELF64 output."
printf '%s\n' "$HEADER" | grep -Eq 'Type:[[:space:]]+DYN' || die "Expected DYN/PIE executable."
printf '%s\n' "$HEADER" | grep -Eq 'Machine:[[:space:]]+AArch64' || die "Expected AArch64 machine."

PROGRAM_HEADERS="$(readelf -lW "$BINARY")"
printf '%s\n' "$PROGRAM_HEADERS" | grep -Fq '/system/bin/linker64' || die "Expected Android interpreter /system/bin/linker64."
printf '%s\n' "$PROGRAM_HEADERS" | awk '$1 == "LOAD" { count++ } END { if (count == 0) exit 1 }' || die "No ELF LOAD segments found."
printf '%s\n' "$PROGRAM_HEADERS" | awk '$1 == "LOAD" && $NF != "0x4000" { bad = 1 } END { if (bad) exit 1 }' || die "At least one LOAD segment is not 16 KB aligned."

DYNAMIC="$(readelf -dW "$BINARY")"
if printf '%s\n' "$DYNAMIC" | grep -Eq '\((RPATH|RUNPATH)\)'; then
    die "RPATH/RUNPATH remains after patchelf cleanup."
fi
printf '%s\n' "$DYNAMIC" | grep -Eq 'FLAGS_1.*PIE' || die "ELF dynamic flags do not identify a PIE executable."

NEEDED="$(printf '%s\n' "$DYNAMIC" | sed -n 's/.*Shared library: \[\(.*\)\].*/\1/p' | sort)"
EXPECTED_NEEDED="$(printf '%s\n' libc.so libdl.so | sort)"
[ "$NEEDED" = "$EXPECTED_NEEDED" ] || die "Unexpected NEEDED libraries. Found: ${NEEDED:-none}"

"$BINARY" --version
"$BINARY" --help >/dev/null

cp "$BINARY" "$OUTPUT"
chmod 755 "$OUTPUT"
[ -s "$OUTPUT" ] || die "Final output is missing or empty."
[ -x "$OUTPUT" ] || die "Final output is not executable."

SHA256="$(sha256sum "$OUTPUT" | awk '{print $1}')"
SIZE="$(wc -c < "$OUTPUT" | tr -d ' ')"

echo "ELF validation: PASS"
echo "RPATH/RUNPATH: absent"
echo "NEEDED: $NEEDED"
echo "LOAD alignment: 0x4000"
echo "Output size: $SIZE"
echo "SHA-256: $SHA256"
echo "CLOUDFLARED_BINARY=$OUTPUT"
