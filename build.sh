#!/bin/bash
set -e
cd "$(dirname "$0")"
export JAVA_HOME="$PWD/tools/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$PWD/tools/sdk/build-tools/34.0.0"
JAR="$PWD/tools/sdk/platforms/android-31/android.jar"
rm -rf build && mkdir -p build/res build/classes build/dex
"$BT/aapt2" compile --dir app/src/main/res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$JAR" --manifest app/src/main/AndroidManifest.xml build/res.zip --java build/gen
mkdir -p build/gen
"$BT/aapt2" link -o build/unsigned.apk -I "$JAR" --manifest app/src/main/AndroidManifest.xml build/res.zip --java build/gen
find app/src/main/java build/gen -name "*.java" > build/sources.txt
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 17 -target 17 -classpath "$JAR" -d build/classes @build/sources.txt
"$BT/d8" --lib "$JAR" --output build/dex $(find build/classes -name "*.class")
cd build/dex && zip -q ../unsigned.apk classes.dex && cd ../..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f sonny.keystore ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore sonny.keystore -alias sonny -keyalg RSA -keysize 2048 -validity 10000 -storepass sonny123 -keypass sonny123 -dname "CN=Sonny Launcher, O=Sonny, C=ID"
fi
"$BT/apksigner" sign --ks sonny.keystore --ks-pass pass:sonny123 --key-pass pass:sonny123 --out SonnyLauncher.apk build/aligned.apk
"$BT/apksigner" verify SonnyLauncher.apk
ls -lh SonnyLauncher.apk
