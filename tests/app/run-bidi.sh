#!/bin/bash
# tests/app/run-bidi.sh ANDROID_JAR: the JUnit tests of the Persian/Arabic (BiDi, shaping) terminal renderer, taken from Termux PR #5179
# (muslim-kh09, Apache-2.0) and adapted to NixBox's terminal (its TerminalEmulator constructor; no sixel images, so those two tests are
# left out). Android classes come from a "mockable" android.jar (methods return defaults), made here as the Android Gradle plugin does.
set -euo pipefail
J=${1:?usage: run-bidi.sh ANDROID_JAR}; H=$(cd "$(dirname "$0")/../.." && pwd); C=${NIX_WORK:-$HOME/nixbox-work}/test-jars; mkdir -p "$C"
get() { [ -s "$C/$2" ] || curl -sSfL --retry 3 -o "$C/$2" "$1"; }
get https://repo1.maven.org/maven2/junit/junit/4.13.2/junit-4.13.2.jar junit.jar
get https://repo1.maven.org/maven2/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar hamcrest.jar
get https://dl.google.com/android/maven2/com/android/tools/build/builder/8.7.3/builder-8.7.3.jar builder.jar
get https://repo1.maven.org/maven2/org/ow2/asm/asm/9.7/asm-9.7.jar asm.jar
get https://repo1.maven.org/maven2/org/ow2/asm/asm-tree/9.7/asm-tree-9.7.jar asm-tree.jar
get https://repo1.maven.org/maven2/com/google/guava/guava/33.3.1-jre/guava-33.3.1-jre.jar guava.jar
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT; mkdir -p "$T/mk" "$T/c" "$T/t" "$T/gen/org/nixbox" "$T/gen/com/termux/view"
BC="$C/builder.jar:$C/asm.jar:$C/asm-tree.jar:$C/guava.jar"
printf '%s\n' 'public class Mk { public static void main(String[] a) throws Exception { new com.android.builder.testing.MockableJarGenerator(true).createMockableJar(new java.io.File(a[0]), new java.io.File(a[1])); } }' > "$T/mk/Mk.java"
javac -cp "$BC" -d "$T/mk" "$T/mk/Mk.java"; java -cp "$BC:$T/mk" Mk "$J" "$T/mockable.jar"
for p in org.nixbox com.termux.view; do cat > "$T/gen/${p//./\/}/R.java" <<R
package $p; public final class R { public static final class drawable { public static final int icon = 1, text_select_handle_left_material = 2, text_select_handle_right_material = 3; }
 public static final class string { public static final int paste_text = 4, copy_text = 5, text_selection_more = 6; } public static final class style { public static final int Term = 7; } }
R
done
javac --release 11 -nowarn -encoding UTF-8 -cp "$J" -d "$T/c" $(find "$H/app/src" "$T/gen" -name '*.java')
javac --release 11 -nowarn -encoding UTF-8 -cp "$J:$C/junit.jar:$T/c" -d "$T/t" "$H"/tests/app/bidi/*.java
java -cp "$T/t:$T/c:$T/mockable.jar:$C/junit.jar:$C/hamcrest.jar" org.junit.runner.JUnitCore \
    com.termux.view.BidiLayoutTest com.termux.view.TerminalRendererLogicTest com.termux.view.TextSelectionBiDiTest com.termux.view.TerminalCursorBlinkRateTest com.termux.terminal.TerminalRendererBufferTest
