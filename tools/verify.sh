#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
apk=app/build/outputs/apk/debug/app-debug.apk
sdk=${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0
"$sdk/apksigner" verify "$apk"
"$sdk/aapt2" dump badging "$apk" | grep -E 'package:|launchable-activity:|native-code:'
python3 - "$apk" <<'PY'
import io, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as apk:
    assert 'lib/arm64-v8a/libddexec.so' in apk.namelist()
    root = zipfile.ZipFile(io.BytesIO(apk.read('assets/trixie.zip')))
    assert {'usr/bin/bash', 'usr/lib/libddnatv-hook.so'} <= set(root.namelist())
    for path in apk.namelist() + root.namelist():
        assert not any(s in path.lower() for s in ('proot', 'steam', 'proton', 'wine', 'qemu')), path
PY
bash tests/smoke.sh
