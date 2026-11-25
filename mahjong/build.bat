@echo off
rem Build and run all self-tests. Requires JDK 17+.
cd /d "%~dp0"

if exist out rmdir /s /q out
mkdir out
if exist sources.txt del sources.txt
dir /s /b src\*.java > sources.txt

javac -encoding UTF-8 -d out @sources.txt
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

echo.
echo ===== rule engine =====
java -Dstdout.encoding=UTF-8 -cp out mahjong.test.SelfTest
if errorlevel 1 exit /b 1

echo.
echo ===== AI =====
java -Dstdout.encoding=UTF-8 -cp out mahjong.test.AiTest
if errorlevel 1 exit /b 1

echo.
echo ===== table =====
java -Dstdout.encoding=UTF-8 -cp out mahjong.test.TableTest
if errorlevel 1 exit /b 1