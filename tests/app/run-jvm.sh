#!/bin/bash
# tests/app/run-jvm.sh ANDROID_JAR: compiles the app's Java against android.jar and runs the plain-JVM tests (no phone, no emulator)
set -euo pipefail
J=${1:?usage: run-jvm.sh ANDROID_JAR}; H=$(cd "$(dirname "$0")/../.." && pwd); T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/gen/org/nixbox" "$T/gen/com/termux/view" "$T/c"
python3 "$H/tests/app/fake-r.py" "$H/app/res" "$T/gen" org.nixbox com.termux.view
javac --release 11 -nowarn -encoding UTF-8 -classpath "$J" -d "$T/c" $(find "$H/app/src" "$T/gen" -name '*.java') "$H/tests/app/ExtrasTest.java"
java -cp "$T/c:$J" org.nixbox.ExtrasTest
