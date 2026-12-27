# Builds naqi.apk without Gradle (Git Bash on Windows). Needs the Android SDK (build-tools 35, platform 35), a JDK,
# and these files in ./libs (not in the repository):
#   onnxruntime-android .aar            -> libs/ort.aar
#   dev.rikka.shizuku api, provider, aidl, shared 13.1.5 .aar (Maven Central) -> libs/<name>.aar
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$USERPROFILE/dev/android-sdk}"; BT="$SDK/build-tools/35.0.0"; AJ="$SDK/platforms/android-35/android.jar"
J="${JAVA_HOME:?set JAVA_HOME}/bin"
rm -rf build; mkdir -p build/classes build/dex build/assets build/libs
cp ../filter/naqi-tv.onnx build/assets/
CP="$AJ"; JARS=""
for a in ort api provider aidl shared; do
  unzip -o -q -j "libs/$a.aar" classes.jar -d "build/libs/$a"
  CP="$CP;build/libs/$a/classes.jar"; JARS="$JARS build/libs/$a/classes.jar"
done
unzip -o -q "libs/ort.aar" 'jni/armeabi-v7a/*.so' 'jni/arm64-v8a/*.so' -d build/ort
mv build/ort/jni build/lib
"$BT/aapt2.exe" compile --dir res -o build/res.zip
"$BT/aapt2.exe" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml --min-sdk-version 30 --target-sdk-version 34 -A build/assets build/res.zip
"$J/javac" --release 11 -nowarn -encoding UTF-8 -cp "$CP" -d build/classes src/*.java src/com/aboumarai/naqi/*.java
"$J/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 30 --lib "$AJ" --output build/dex $(find build/classes -name '*.class') $JARS
(cd build/dex && "$BT/aapt.exe" add ../base.apk *.dex >/dev/null)
(cd build && "$BT/aapt.exe" add base.apk $(find lib -name '*.so') >/dev/null)
"$BT/zipalign.exe" -f 4 build/base.apk build/aligned.apk
[ -f build.keystore ] || "$J/keytool" -genkeypair -keystore build.keystore -storepass android -keypass android -alias naqi -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Naqi" >/dev/null 2>&1
"$J/java" -jar "$BT/lib/apksigner.jar" sign --ks build.keystore --ks-pass pass:android --out build/naqi.apk build/aligned.apk
echo build/naqi.apk
