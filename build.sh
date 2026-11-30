#!/usr/bin/env sh
# Compila, testa e gera build/price-tracker.jar usando apenas o JDK (21+).
set -e
rm -rf out build && mkdir -p out build
javac -Xlint:all -d out src/main/java/tracker/*.java src/test/java/tracker/*.java
cp -r src/main/resources/* out/
[ "$1" = "--skip-tests" ] || java -cp out tracker.AllTests
rm -rf out/tracker/AllTests*.class
jar --create --file build/price-tracker.jar --main-class tracker.Main -C out .
echo "OK: build/price-tracker.jar"
