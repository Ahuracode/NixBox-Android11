#!/bin/bash
# Builds the APK without Gradle and without the NDK: aapt2, javac, D8, zipalign, apksigner, and the static native runtime from core/.
# No JNI library: the terminal talks to libnbpty.so through pipes, so no phone libraries are needed either.
#   ANDROID_JAR   android.jar to compile against (default: newest platform in $ANDROID_HOME/platforms)
#   BUILD_TOOLS   folder with aapt2, d8, zipalign, apksigner (default: newest in $ANDROID_HOME/build-tools); AAPT2/ZIPALIGN override single tools
#   KEYSTORE, KS_PASS, KS_ALIAS   signing key (default: a debug key made in $NIX_WORK/debug.keystore)
#   DEBUG=1       a debuggable APK (NixBox-CLI-A31-debug.apk) for adb run-as and tests/android11/run.sh; the normal one is not
#                 debuggable (a debuggable app retries a debugger connection every 2 s, which wakes the phone)
#   ROOTFS=1      also put $NIX_WORK/out/rootfs-cli.tar.zst into the APK (an offline install)
# Result: $NIX_WORK/out/NixBox-CLI-A31.apk (application id org.nixbox.cli.a31)
set -euo pipefail
cd "$(dirname "$0")"; W=${NIX_WORK:-$HOME/nixbox-work}; B=$W/build/apk; L=$B/lib/arm64-v8a; N=NixBox-CLI-A31; ID=org.nixbox.cli.a31
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
J=${ANDROID_JAR:-$(ls -d "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)}
BT=${BUILD_TOOLS:-$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)}
AAPT2=${AAPT2:-$BT/aapt2}; ZIPALIGN=${ZIPALIGN:-$BT/zipalign}
for f in libnixbox.so libunpack.so libnbpty.so; do [ -e "$W/out/$f" ] || { echo "build.sh: $W/out/$f missing; run core/build.sh first" >&2; exit 1; }; done
rm -rf "$B"; mkdir -p "$B"/{gen,classes,dex} "$L"
"$AAPT2" compile --dir res -o "$B/res.zip"
DBG=; [ -n "${DEBUG:-}" ] && { DBG=--debug-mode; N=$N-debug; }
"$AAPT2" link $DBG --rename-manifest-package $ID --extra-packages com.termux.view --min-sdk-version 30 -o "$B/base.apk" -I "$J" --manifest AndroidManifest.xml --java "$B/gen" "$B/res.zip"
# java.* is checked against the JDK here; tests/api30-check.py then checks every Android and java.* call against Android 11 (API 30)
javac --release 11 -classpath "$J" -encoding UTF-8 -nowarn -Xlint:-options -d "$B/classes" $(find src "$B/gen" -name '*.java')
"$BT/d8" --release --min-api 30 --lib "$J" --output "$B/dex" $(find "$B/classes" -name '*.class')
cp "$W/out/libnixbox.so" "$W/out/libunpack.so" "$W/out/libnbpty.so" "$L/"
cp "$B/base.apk" "$B/un.apk"; (cd "$B/dex" && zip -qX ../un.apk classes.dex); (cd "$B" && zip -qXr un.apk lib)
if [ -n "${ROOTFS:-}" ]; then mkdir -p "$B/assets"; cp "$W/out/rootfs-cli.tar.zst" "$B/assets/rootfs.tar.zst"; (cd "$B" && zip -qX0 un.apk assets/rootfs.tar.zst); N=$N-offline; fi
"$ZIPALIGN" -f -p 4 "$B/un.apk" "$B/al.apk"
KS=${KEYSTORE:-$W/debug.keystore}; KP=${KS_PASS:-android}; KA=${KS_ALIAS:-nixbox}
[ -e "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass "$KP" -keypass "$KP" -alias "$KA" -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=NixBox CLI debug" >/dev/null 2>&1
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KP" --ks-key-alias "$KA" --out "$W/out/$N.apk" "$B/al.apk"
"$BT/apksigner" verify "$W/out/$N.apk"; ls -l "$W/out/$N.apk"
