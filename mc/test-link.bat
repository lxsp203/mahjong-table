@echo off
rem Seam self-test: logic layer -> TableSnapshot -> Layout, no Minecraft needed.
rem Compiles the logic packages + the pure-math layout + the link adapter, all WITHOUT
rem the Forge/MC classpath: if anything here starts importing net.minecraft, this fails.
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

if exist out-link rmdir /s /q out-link
mkdir out-link
if exist sources-link.txt del sources-link.txt

for %%d in (core ai game) do dir /s /b src\main\java\mahjong\%%d\*.java >> sources-link.txt
dir /s /b src\main\java\mahjong\mc\layout\*.java >> sources-link.txt
dir /s /b src\main\java\mahjong\mc\link\*.java >> sources-link.txt
dir /s /b src\main\java\mahjong\mc\anim\*.java >> sources-link.txt

javac -encoding UTF-8 -d out-link @sources-link.txt
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

echo.
echo ===== layout =====
java -Dstdout.encoding=UTF-8 -cp out-link mahjong.mc.layout.LayoutTest
if errorlevel 1 exit /b 1

echo.
echo ===== logic -> snapshot -> layout =====
java -Dstdout.encoding=UTF-8 -cp out-link mahjong.mc.link.LinkTest
if errorlevel 1 exit /b 1

echo.
echo ===== animation =====
java -Dstdout.encoding=UTF-8 -cp out-link mahjong.mc.anim.AnimTest
if errorlevel 1 exit /b 1

