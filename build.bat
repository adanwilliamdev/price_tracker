@echo off
rem Compila, testa e gera build\price-tracker.jar usando apenas o JDK (21+).
if exist out rmdir /s /q out
if exist build rmdir /s /q build
mkdir out build
javac -Xlint:all -d out src\main\java\tracker\*.java src\test\java\tracker\*.java || exit /b 1
xcopy /s /y /q src\main\resources\* out\ >nul
if not "%1"=="--skip-tests" (java -cp out tracker.AllTests || exit /b 1)
del /q out\tracker\AllTests*.class
jar --create --file build\price-tracker.jar --main-class tracker.Main -C out . || exit /b 1
echo OK: build\price-tracker.jar
