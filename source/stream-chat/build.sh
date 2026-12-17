#!/bin/bash
# Builds StreamChat.jar.
# usage: ./build.sh <folder of a Paper 26.4 server that has been started once>
set -e
cd "$(dirname "$0")"
SERVER="${1:?give the folder of a Paper 26.4 server that has been run once}"
JDK=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home/bin
CP="$(find "$SERVER/libraries" "$SERVER/versions" -name '*.jar' | tr '\n' ':')"
rm -rf build && mkdir -p build/classes
"$JDK/javac" -proc:none --release 25 -Xlint:all -Xlint:-options -Xlint:-processing -Xlint:-classfile -cp "$CP" -d build/classes src/schappi/streamchat/*.java
cp resources/plugin.yml resources/config.yml build/classes/
printf 'Manifest-Version: 1.0\npaperweight-mappings-namespace: mojang\n' > build/MANIFEST.MF
"$JDK/jar" cfm ../StreamChat.jar build/MANIFEST.MF -C build/classes .
echo "built $(cd .. && pwd)/StreamChat.jar"
