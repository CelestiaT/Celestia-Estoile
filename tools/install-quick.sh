#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
device=${1:?Pass the ADB serial of the target tablet}
image=app/build/images/quick.zip
apk=app/build/outputs/apk/debug/app-debug.apk
read -r digest size < <(unzip -p "$apk" assets/quick.sha256)
echo "$digest  $image" | sha256sum -c -
app=org.celestia.estoile
target=files/m3/$digest.zip
adb -s "$device" shell run-as "$app" mkdir -p files/m3
adb -s "$device" shell -T "run-as $app sh -c 'cat > $target.part'" < "$image"
actual=$(adb -s "$device" shell run-as "$app" sha256sum "$target.part")
[[ ${actual%% *} == "$digest" ]]
adb -s "$device" shell run-as "$app" mv "$target.part" "$target"
echo "Qt Quick extension staged ($size uncompressed bytes)"
