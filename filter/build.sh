# builds helper.jar (the TV half); needs the Android SDK and the onnxruntime classes in ort/
set -e
cd "$(dirname "$0")"
SDK="$USERPROFILE/dev/android-sdk"; J="/c/Program Files/Java/jdk-21/bin"
rm -rf build
"$J/javac" --release 11 -encoding UTF-8 -cp "$SDK/platforms/android-35/android.jar;ort/classes.jar" -d build Helper.java Gtcrn.java
"$J/java" -cp "$SDK/build-tools/35.0.0/lib/d8.jar" com.android.tools.r8.D8 --min-api 26 --lib "$SDK/platforms/android-35/android.jar" --output helper.jar build/*.class ort/classes.jar
