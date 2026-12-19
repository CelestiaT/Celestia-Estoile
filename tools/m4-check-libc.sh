#!/usr/bin/env bash
# dpkg and NativeGuest may have already applied the Android ELF fixes.
# Verify their exact output against an independently patched locked archive.
set -euo pipefail
cd "$(dirname "$0")/.."
lib=${1:?candidate root}/usr/lib/aarch64-linux-gnu
reference=$(mktemp -d)
trap 'rm -rf "$reference"' EXIT
awk '$1=="libc6" {print $2 "  build/m4/debs/libc6.deb"}' desktop/m4-system.lock | sha256sum -c -
ar p build/m4/debs/libc6.deb data.tar.xz | tar -xJf - -C "$reference" --strip-components=4 \
    ./usr/lib/aarch64-linux-gnu/{ld-linux-aarch64.so.1,libc.so.6}
stdlib=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-2*.jar' -print -quit)
java -cp "app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes:$stdlib" tests/PatchTest.java "$reference/ld-linux-aarch64.so.1" "$reference/libc.so.6"
for file in ld-linux-aarch64.so.1 libc.so.6; do cmp "$reference/$file" "$lib/$file"; done
