#!/bin/bash
# tests/app/run-jvm.sh ANDROID_JAR: compiles the app's Java against android.jar and runs the plain-JVM tests (no phone, no emulator)
set -euo pipefail
J=${1:?usage: run-jvm.sh ANDROID_JAR}; H=$(cd "$(dirname "$0")/../.." && pwd); T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/gen/org/nixbox" "$T/gen/com/termux/view" "$T/c"
for p in org.nixbox com.termux.view; do cat > "$T/gen/${p//./\/}/R.java" <<J
package $p; public final class R { public static final class drawable { public static final int icon = 1, text_select_handle_left_material = 2, text_select_handle_right_material = 3; }
 public static final class string { public static final int paste_text = 4, copy_text = 5, text_selection_more = 6; } public static final class style { public static final int Term = 7; } }
J
done
javac --release 11 -nowarn -encoding UTF-8 -classpath "$J" -d "$T/c" $(find "$H/app/src" "$T/gen" -name '*.java') "$H/tests/app/ExtrasTest.java"
java -cp "$T/c:$J" org.nixbox.ExtrasTest
