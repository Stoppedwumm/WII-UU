#!/usr/bin/env bash
# Builds with Java 17+ (javac + jar), Python 3 and Maven for the packaged RTC client.
# WIIUU_SKIP_JAVA_RTC=1 permits a development-only JDK build without RTC:
#   build/wiiuu-engine.jar  the WII-UU engine, the library WII-UU and Choccy Milk share (engine/)
#   build/wiiuu.jar         WII-UU (src/, with the engine inside)
#   build/WII-UU-Cleanup.jar  standalone tool for stale upgrade staging folders
#   build/ChoccyMilk.jar    Choccy Milk on its own (choccy-app/, with the engine inside)
set -euo pipefail
cd "$(dirname "$0")"
rm -rf build/classes build/engine build/choccy-classes build/cleanup-classes build/oem-classes build/disc-classes build/java-rtc-resources build/crossmatcha-classes
mkdir -p build/classes build/engine build/choccy-classes build/crossmatcha-classes build/cleanup-classes
python3 tools/build-version.py
APP_VERSION="$(python3 -c 'import json; print(json.load(open("build/version.json"))["version"])')"
# The cleanup tool is independent of the engine and the main app.
javac --release 17 -encoding UTF-8 -d build/cleanup-classes tools/cleanup/Cleanup.java
jar --create --file build/WII-UU-Cleanup.jar --main-class wiiuu.cleanup.Cleanup -C build/cleanup-classes .
echo "Built build/WII-UU-Cleanup.jar"
# OEM Creator and its generated deployer have no dependencies beyond Java 17.
mkdir -p build/oem-classes/oem
javac --release 17 -encoding UTF-8 -d build/oem-classes tools/oem/OemTool.java
cp tools/oem/provision.sh build/oem-classes/oem/
jar --create --file build/WII-UU-OEM-Creator.jar --main-class wiiuu.oem.OemTool -C build/oem-classes .
echo "Built build/WII-UU-OEM-Creator.jar"
# Disc Creator packages only the editor, authoring code and shared disc format.
javac --release 17 -encoding UTF-8 -d build/disc-classes \
  engine/src/wiiuu/core/{DiscManifest,GameSystem,Systems}.java tools/disc/{DiscTool,DiscAuthor}.java
jar --create --file build/WII-UU-Disc-Creator.jar --main-class wiiuu.disc.DiscTool -C build/disc-classes .
echo "Built build/WII-UU-Disc-Creator.jar"
# the engine first, on its own: so it can't come to depend on either program
find engine/src -name '*.java' > build/sources-engine.txt
javac --release 17 -encoding UTF-8 -d build/engine @build/sources-engine.txt
# Choccy Milk (WII-UU's own libretro frontend) uses Java 22's foreign function API; it runs in its own
# process on a Java 22+ that WII-UU looks for (or downloads), so WII-UU itself stays Java 17. Built with
# this JDK if it can, else with a newer one on this computer, else taken from the release zip in docs/.
JAVAC22=""
for c in javac "${JAVA_HOME:-/nonexistent}/bin/javac" /usr/lib/jvm/*/bin/javac /opt/java/*/bin/javac \
    /opt/homebrew/opt/openjdk*/bin/javac /usr/local/opt/openjdk*/bin/javac \
    /opt/homebrew/Cellar/openjdk*/*/bin/javac /usr/local/Cellar/openjdk*/*/bin/javac \
    /Library/Java/JavaVirtualMachines/*/Contents/Home/bin/javac "$HOME"/Library/Java/JavaVirtualMachines/*/Contents/Home/bin/javac \
    "$HOME"/.sdkman/candidates/java/*/bin/javac "$HOME"/.jdks/*/bin/javac; do
  if { [ "$c" = javac ] || [ -x "$c" ]; } && "$c" --release 22 -version >/dev/null 2>&1; then JAVAC22="$c"; break; fi
done
if [ -n "$JAVAC22" ]; then
  find engine/src-choccy -name '*.java' > build/sources-choccy.txt
  "$JAVAC22" --release 22 -encoding UTF-8 -cp build/engine -d build/engine @build/sources-choccy.txt
  [ "$JAVAC22" = javac ] || echo "(Choccy Milk built with $JAVAC22)"
elif [ -f docs/download/WII-UU-latest.zip ]; then
  rm -rf build/prebuilt && mkdir -p build/prebuilt
  (cd build/prebuilt && jar xf ../../docs/download/WII-UU-latest.zip)
  pre=$(ls build/prebuilt/*/wiiuu.jar 2>/dev/null | head -1)
  if [ -n "$pre" ]; then
    (cd build/engine && jar xf "../../$pre" wiiuu/choccy)
    echo "(this JDK is older than 22: Choccy Milk taken from the release in docs/download)"
  fi
  rm -rf build/prebuilt
else
  echo "(no JDK 22 or newer here: built without Choccy Milk)"
fi
jar --create --file build/wiiuu-engine.jar -C build/engine .
echo "Built build/wiiuu-engine.jar"
# WII-UU, on the engine
find src choccy-app/src -name '*.java' > build/sources.txt
javac --release 17 -encoding UTF-8 -cp build/engine -d build/classes @build/sources.txt
cp -r build/engine/. build/classes/
cp -r resources/. build/classes/
if [ "${WIIUU_SKIP_JAVA_RTC:-0}" != 1 ]; then
  mvn -B -q -f native/java-rtc/pom.xml -Puniversal clean package
  python3 tools/package-java-rtc.py native/java-rtc/target build/classes/xcloud/java-rtc
fi
[ ! -d choccy-app/resources ] || cp -r choccy-app/resources/. build/classes/
if [ -d build/cloudflared ]; then
  if [ "${WIIUU_SLIM_RELAY:-0}" = 1 ]; then
    for helper in build/cloudflared/*/sha256; do
      target="build/classes/${helper#build/}"
      mkdir -p "$(dirname "$target")"
      cp "$helper" "$target"
    done
  else
    cp -r build/cloudflared/. build/classes/cloudflared/
  fi
fi
cp build/wiiuu-build.properties build/classes/wiiuu-build.properties
# the release notes WII-UU shows after an update (Settings > General > What's new)
[ -f CHANGELOG.md ] && cp CHANGELOG.md build/classes/CHANGELOG.md
printf 'Main-Class: wiiuu.Main\nEnable-Native-Access: ALL-UNNAMED\nImplementation-Version: %s\n' "$APP_VERSION" > build/manifest.txt
jar --create --file build/wiiuu.jar --manifest build/manifest.txt -C build/classes .
echo "Built build/wiiuu.jar"
# the reactions editor (reaction mode's videos): the same classes, its own start
printf 'Main-Class: wiiuu.react.Editor\n' > build/manifest-reactions.txt
# (without WII-UU's example reaction packs or the large native RTC bundle)
# Remove the bundle before writing the standalone editor, then restore it for tests.
if [ -d build/classes/xcloud/java-rtc ]; then
  mv build/classes/xcloud/java-rtc build/java-rtc-resources
fi
jar --create --file build/WII-UU-Reactions.jar --manifest build/manifest-reactions.txt -C build/classes .
if [ -d build/java-rtc-resources ]; then
  mv build/java-rtc-resources build/classes/xcloud/java-rtc
fi
zip -q -d build/WII-UU-Reactions.jar 'reactions/*' 'cloudflared/*' >/dev/null || true
echo "Built build/WII-UU-Reactions.jar"
# Choccy Milk on its own, on the engine
find choccy-app/src -name '*.java' > build/sources-app.txt
javac --release 17 -encoding UTF-8 -cp build/engine -d build/choccy-classes @build/sources-app.txt
cp -r build/engine/. build/choccy-classes/
[ -d choccy-app/resources ] && cp -r choccy-app/resources/. build/choccy-classes/
cp build/wiiuu-build.properties build/choccy-classes/wiiuu-build.properties
printf 'Main-Class: choccymilk.App\nEnable-Native-Access: ALL-UNNAMED\nImplementation-Version: %s\n' "$APP_VERSION" > build/manifest-choccy.txt
jar --create --file build/ChoccyMilk.jar --manifest build/manifest-choccy.txt -C build/choccy-classes .
echo "Built build/ChoccyMilk.jar"

# CrossMatcha: standalone Xbox Cloud native RTC client, on the shared UI engine.
find crossmatcha-app/src -name '*.java' > build/sources-crossmatcha.txt
javac --release 17 -encoding UTF-8 -cp build/classes -d build/crossmatcha-classes @build/sources-crossmatcha.txt
# Include the shared engine, RTC loader and Xbox backend without the full WII-UU menu.
cp -r build/engine/. build/crossmatcha-classes/
mkdir -p build/crossmatcha-classes/wiiuu/ui build/crossmatcha-classes/wiiuu/core build/crossmatcha-classes/xcloud
cp build/classes/wiiuu/ui/NativeRtcBundle*.class build/classes/wiiuu/ui/NativeRtcSession*.class build/crossmatcha-classes/wiiuu/ui/
cp build/classes/wiiuu/core/XboxCloudRuntime*.class build/crossmatcha-classes/wiiuu/core/
# CrossMatcha deliberately excludes the main WII-UU plugin manager.
cp build/classes/wiiuu-build.properties build/crossmatcha-classes/wiiuu-build.properties
cp resources/xcloud/service.cjs build/crossmatcha-classes/xcloud/
if [ -d build/classes/xcloud/java-rtc ]; then
  mkdir -p build/crossmatcha-classes/xcloud/java-rtc
  cp -r build/classes/xcloud/java-rtc/. build/crossmatcha-classes/xcloud/java-rtc/
fi
printf 'Main-Class: crossmatcha.App\nImplementation-Version: %s\n' "$APP_VERSION" > build/manifest-crossmatcha.txt
jar --create --file build/CrossMatcha.jar --manifest build/manifest-crossmatcha.txt -C build/crossmatcha-classes .
echo "Built build/CrossMatcha.jar"
