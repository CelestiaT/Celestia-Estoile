#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
classes=app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes
stdlib=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}" -name 'kotlin-stdlib-2*.jar' -print -quit)
java -cp "$classes:$stdlib:$ANDROID_HOME/platforms/android-36/android.jar" tests/ScaleModes.java
java -ea -cp "$classes:$stdlib" tests/FirefoxModeTest.java
