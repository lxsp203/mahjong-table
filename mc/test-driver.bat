@echo off
rem Driver-layer self-test: seats / lobby / timeouts / queue / refund events.
rem Pure Java, no Minecraft classpath (same guard as test-logic.bat: imports of
rem net.minecraft.* under these packages fail the build).
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

if exist out-driver rmdir /s /q out-driver
mkdir out-driver
if exist sources-driver.txt del sources-driver.txt

for %%d in (core ai game economy test) do dir /s /b src\main\java\mahjong\%%d\*.java >> sources-driver.txt

javac -encoding UTF-8 -d out-driver @sources-driver.txt
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

echo.
echo ===== driver =====
java -Dstdout.encoding=UTF-8 -cp out-driver mahjong.test.TableDriverTest
if errorlevel 1 exit /b 1
